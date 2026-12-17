package com.carassistant.touchpad

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.min
import kotlin.math.roundToInt

class CarTouchpadAccessibilityService : AccessibilityService() {

    companion object {
        private const val DRAG_SEGMENT_MS = 24L
        private const val PINCH_SEGMENT_MS = 28L
        private const val FINAL_RELEASE_MS = 16L
        private const val MIN_PINCH_RADIUS = 24f
        private const val MAX_PINCH_RADIUS = 420f
        private const val DEFAULT_PINCH_RADIUS = 170f

        private const val MAX_DRAG_CANCEL_RETRIES = 3

        @Volatile
        var instance: CarTouchpadAccessibilityService? = null
            private set

        private val sharedMainHandler = Handler(Looper.getMainLooper())
        private val stateListeners = CopyOnWriteArrayList<() -> Unit>()
        private val carInputFocusListeners = CopyOnWriteArrayList<(String) -> Unit>()

        fun addStateListener(listener: () -> Unit) {
            stateListeners.add(listener)
        }

        fun removeStateListener(listener: () -> Unit) {
            stateListeners.remove(listener)
        }

        fun addCarInputFocusListener(listener: (String) -> Unit) {
            carInputFocusListeners.add(listener)
        }

        fun removeCarInputFocusListener(listener: (String) -> Unit) {
            carInputFocusListeners.remove(listener)
        }

        private fun notifyCarInputFocused(existingText: String) {
            sharedMainHandler.post {
                for (listener in carInputFocusListeners) {
                    listener(existingText)
                }
            }
        }

        private fun notifyStateChanged() {
            sharedMainHandler.post {
                for (listener in stateListeners) {
                    listener()
                }
            }
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var displayManager: DisplayManager? = null

    @Volatile
    var targetDisplayInfo: DisplayInfoModel? = null
        private set

    @Volatile
    var cursorX: Float = 0f
        private set
    @Volatile
    var cursorY: Float = 0f
        private set

    private inline fun runOnMain(crossinline block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post { block() }
        }
    }

    private var overlayWindowManager: WindowManager? = null
    private var cursorContainer: FrameLayout? = null
    private var cursorView: CursorOverlayView? = null
    private var cursorLayoutParams: WindowManager.LayoutParams? = null
    private var cursorSizePx: Int = 44
    private var cursorWindowSizePx: Int = 72
    private var lastAppliedCursorX: Int = Int.MIN_VALUE
    private var lastAppliedCursorY: Int = Int.MIN_VALUE
    private var lastAppliedCursorVisible: Boolean? = null
    @Volatile
    private var cursorVisible: Boolean = true
    private var cursorFrameScheduled: Boolean = false
    private var cursorFrameDirty: Boolean = false
    private var lastCursorFrameTimeNs: Long = 0L
    private var cursorMinIntervalNs: Long = 15_500_000L // ~60Hz throttle for 60Hz car displays
    private val cursorFrameCallback: Choreographer.FrameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            cursorFrameScheduled = false
            if (frameTimeNanos - lastCursorFrameTimeNs < cursorMinIntervalNs) {
                if (cursorFrameDirty) {
                    cursorFrameScheduled = true
                    Choreographer.getInstance().postFrameCallback(this)
                }
                return
            }
            lastCursorFrameTimeNs = frameTimeNanos
            cursorFrameDirty = false
            applyCursorLayoutOnMainThread()
        }
    }

    // Synchronized cursor overlay on embedded app child display (supports both 1:1 like 1748x1080
    // and super-resolution parallel-window child displays like WeChat 2916x1800 inside 1920x1080!)
    private var childDisplayId: Int = Display.INVALID_DISPLAY
    private var childDisplayWidth: Int = 0
    private var childDisplayHeight: Int = 0
    private var childOffsetX: Int = 0
    private var childOffsetY: Int = 0
    private var childSlotWidth: Int = 0
    private var childSlotHeight: Int = 0
    private var childScaleX: Float = 1f
    private var childScaleY: Float = 1f
    private var childCursorSizePx: Int = 44
    private var childCursorWindowSizePx: Int = 72
    private var childOverlayWindowManager: WindowManager? = null
    private var childCursorContainer: FrameLayout? = null
    private var childCursorView: CursorOverlayView? = null
    private var childCursorLayoutParams: WindowManager.LayoutParams? = null
    private var lastAppliedChildCursorX: Int = Int.MIN_VALUE
    private var lastAppliedChildCursorY: Int = Int.MIN_VALUE
    private var lastAppliedChildCursorVisible: Boolean? = null

    // --- Live Mirroring state ---
    private var mirroringActive = false
    private var mirrorInFlight = false
    private var mirrorIntervalMs = 50L
    private var mirrorFrameCallback: ((Bitmap, Int) -> Unit)? = null
    private var mirrorFrameCount = 0
    private var mirrorFpsWindowStartMs = 0L
    private var mirrorCurrentFps = 0
    @Volatile
    private var lastMirrorInteractionMs = 0L

    // --- Direct single-finger absolute drag state (Mirror mode) ---
    private var directDragSessionId = 0L
    private var directDragActive = false
    private var directDragInFlight = false
    private var directDragEndRequested = false
    private var directDragDisplayId = Display.INVALID_DISPLAY
    private var directDragOffsetX = 0f
    private var directDragOffsetY = 0f
    private var directDragScaleX = 1f
    private var directDragScaleY = 1f
    private var directDragMaxX = 1918f
    private var directDragMaxY = 1078f
    private var directDragStroke: GestureDescription.StrokeDescription? = null
    private var directDragCurrX = 0f
    private var directDragCurrY = 0f
    private var directDragTargetX = 0f
    private var directDragTargetY = 0f

    // --- Direct two-finger absolute gesture state (Mirror mode) ---
    private var directTwoSessionId = 0L
    private var directTwoActive = false
    private var directTwoInFlight = false
    private var directTwoEndRequested = false
    private var directTwoDisplayId = Display.INVALID_DISPLAY
    private var directTwoOffsetX = 0f
    private var directTwoOffsetY = 0f
    private var directTwoScaleX = 1f
    private var directTwoScaleY = 1f
    private var directTwoMaxX = 1918f
    private var directTwoMaxY = 1078f
    private var directTwoStroke1: GestureDescription.StrokeDescription? = null
    private var directTwoStroke2: GestureDescription.StrokeDescription? = null
    private var directTwoCurrX1 = 0f
    private var directTwoCurrY1 = 0f
    private var directTwoCurrX2 = 0f
    private var directTwoCurrY2 = 0f
    private var directTwoTargetX1 = 0f
    private var directTwoTargetY1 = 0f
    private var directTwoTargetX2 = 0f
    private var directTwoTargetY2 = 0f

    // --- Continuous 2-finger / Air-Mouse drag state ---
    private var dragSessionId = 0L
    private var dragCancelRetries = 0
    private var dragActive = false
    private var dragInFlight = false
    private var dragEndRequested = false
    private var dragFollowCursor = false
    private var dragDisplayId = Display.INVALID_DISPLAY
    private var dragOffsetX = 0f
    private var dragOffsetY = 0f
    private var dragScaleX = 1f
    private var dragScaleY = 1f
    private var dragMaxX = 1918f
    private var dragMaxY = 1078f
    private var dragStroke: GestureDescription.StrokeDescription? = null
    private var dragCurrentX = 0f
    private var dragCurrentY = 0f
    private var dragPendingDx = 0f
    private var dragPendingDy = 0f

    // --- Continuous 2-finger pinch state ---
    private var pinchSessionId = 0L
    private var pinchActive = false
    private var pinchInFlight = false
    private var pinchEndRequested = false
    private var pinchDisplayId = Display.INVALID_DISPLAY
    private var pinchScale = 1f
    private var pinchStroke1: GestureDescription.StrokeDescription? = null
    private var pinchStroke2: GestureDescription.StrokeDescription? = null
    private var pinchCenterX = 0f
    private var pinchCenterY = 0f
    private var pinchCurrentRadius = DEFAULT_PINCH_RADIUS
    private var pinchMaxRadius = MAX_PINCH_RADIUS
    private var pinchPendingDelta = 0f

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {
            TouchpadLogger.log("系统回调 onDisplayAdded: displayId=$displayId")
            refreshTargetDisplay(recenter = false)
        }

        override fun onDisplayRemoved(displayId: Int) {
            TouchpadLogger.log("系统回调 onDisplayRemoved: displayId=$displayId")
            if (targetDisplayInfo?.displayId == displayId) {
                resetActiveGestures()
                removeCursorOverlay()
                targetDisplayInfo = null
            }
            refreshTargetDisplay(recenter = true)
        }

        override fun onDisplayChanged(displayId: Int) {
            if (targetDisplayInfo?.displayId == displayId || childDisplayId == displayId || displayId != Display.DEFAULT_DISPLAY) {
                refreshTargetDisplay(recenter = false)
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        TouchpadLogger.log("无障碍服务已连接 (canPerformGestures=true)")
        DeviceCompatibilityChecker.logEnvironment(this)
        displayManager = getSystemService(DisplayManager::class.java)
        displayManager?.registerDisplayListener(displayListener, mainHandler)
        refreshTargetDisplay(recenter = true)
        CarKeepAliveService.syncState(this)
        notifyStateChanged()
    }

    @Volatile
    private var lastInputPopupTimeMs = 0L
    @Volatile
    private var lastAppGestureTimeMs = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> {
                val now = SystemClock.elapsedRealtime()
                if ((now - lastAppGestureTimeMs) <= 2500L && (now - lastInputPopupTimeMs) > 250L) {
                    if (hasVisibleImeOnSecondaryDisplay()) {
                        lastInputPopupTimeMs = now
                        val existing = getCurrentCarInputText()
                        TouchpadLogger.log("检测到手机点击后副屏弹出输入法，立即收回至手机端 (existingLen=${existing.length})")
                        notifyCarInputFocused(existing)
                    }
                }
            }
            AccessibilityEvent.TYPE_VIEW_CLICKED,
            AccessibilityEvent.TYPE_VIEW_FOCUSED -> {
                val now = SystemClock.elapsedRealtime()
                // Early exit before IPC (event.source) when not triggered by a recent phone gesture
                if ((now - lastAppGestureTimeMs) > 2500L) return
                val pkg = event.packageName ?: "unknown"
                val cls = event.className ?: "unknown"
                if (event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
                    TouchpadLogger.log("收到点击事件反馈: pkg=$pkg cls=$cls")
                }
                if ((now - lastInputPopupTimeMs) <= 250L) return
                val source = event.source ?: return
                try {
                    val winDisplayId = source.window?.displayId ?: Display.DEFAULT_DISPLAY
                    if (winDisplayId != Display.DEFAULT_DISPLAY && isEditableNode(source)) {
                        lastInputPopupTimeMs = now
                        val hintOrText = source.text?.toString() ?: ""
                        val currentText = if (source.isShowingHintText) "" else hintOrText
                        TouchpadLogger.log("手机端触发车机输入框获焦: displayId=$winDisplayId pkg=$pkg cls=$cls")
                        notifyCarInputFocused(currentText)
                    }
                } finally {
                    source.recycle()
                }
            }
        }
    }

    private fun hasVisibleImeOnSecondaryDisplay(): Boolean {
        val allWindows = windowsOnAllDisplays
        for (i in 0 until allWindows.size()) {
            val displayId = allWindows.keyAt(i)
            if (displayId == Display.DEFAULT_DISPLAY) continue
            val windows = allWindows.valueAt(i) ?: continue
            for (win in windows) {
                if (win.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                    return true
                }
            }
        }
        return false
    }

    private fun isEditableNode(node: AccessibilityNodeInfo): Boolean {
        if (node.isEditable) return true
        val cls = node.className?.toString() ?: ""
        return cls.contains("EditText", ignoreCase = true)
    }

    fun getCurrentCarInputText(): String {
        val node = findCarEditableNode() ?: return ""
        return try {
            if (node.isShowingHintText) "" else (node.text?.toString() ?: "")
        } finally {
            node.recycle()
        }
    }

    fun triggerCarSearchAction() {
        mainHandler.postDelayed({
            // 1. Prefer semantic "搜索" button on secondary display (no coordinates).
            val searchNode = findCarSearchButtonNode()
            if (searchNode != null) {
                try {
                    val clicked = searchNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    TouchpadLogger.log("语义触发车机搜索按钮: clicked=$clicked pkg=${searchNode.packageName}")
                    if (clicked) return@postDelayed
                } finally {
                    searchNode.recycle()
                }
            }
            // 2. Fallback to native ACTION_IME_ENTER on editable node.
            val editNode = findCarEditableNode()
            if (editNode != null) {
                try {
                    val ok = editNode.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                    TouchpadLogger.log("兜底触发车机 ACTION_IME_ENTER: ok=$ok")
                } finally {
                    editNode.recycle()
                }
            }
        }, 160L)
    }

    private fun findCarSearchButtonNode(): AccessibilityNodeInfo? {
        val allWindows = windowsOnAllDisplays
        for (i in 0 until allWindows.size()) {
            val displayId = allWindows.keyAt(i)
            if (displayId == Display.DEFAULT_DISPLAY) continue
            val windows = allWindows.valueAt(i) ?: continue
            for (win in windows) {
                val root = win.root ?: continue
                try {
                    val queries = listOf("搜索", "Search")
                    for (query in queries) {
                        val matches = root.findAccessibilityNodeInfosByText(query)
                        if (!matches.isNullOrEmpty()) {
                            var chosen: AccessibilityNodeInfo? = null
                            for (candidate in matches) {
                                val txt = candidate.text?.toString()?.trim() ?: ""
                                val desc = candidate.contentDescription?.toString()?.trim() ?: ""
                                val isSearchLabel = txt.equals(query, ignoreCase = true) || desc.equals(query, ignoreCase = true)
                                if (chosen == null && isSearchLabel && candidate.isVisibleToUser && !isEditableNode(candidate) && candidate.isClickable) {
                                    chosen = candidate
                                } else {
                                    candidate.recycle()
                                }
                            }
                            if (chosen != null) return chosen
                        }
                    }
                } finally {
                    root.recycle()
                }
            }
        }
        return null
    }

    fun injectTextToCarInput(text: String, triggerEnter: Boolean): Boolean {
        val node = findCarEditableNode()
        if (node == null) {
            TouchpadLogger.error("输入失败：未在车机副屏找到可编辑输入框，请先点击车机搜索框")
            return false
        }

        try {
            val winDisplayId = node.window?.displayId ?: -1
            val pkg = node.packageName ?: "unknown"

            // 1. Primary native API: ACTION_SET_TEXT
            // IMPORTANT: Do NOT call ACTION_FOCUS before ACTION_SET_TEXT, otherwise the car display
            // steals global focus & pops up the car IME on every keystroke!
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            var injected = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            var method = "ACTION_SET_TEXT"

            // 2. Fallback native API: Focus + Select All + Clipboard + ACTION_PASTE (only if ACTION_SET_TEXT failed)
            if (!injected) {
                if (!node.isFocused) {
                    node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                }
                val existingLen = if (node.isShowingHintText) 0 else (node.text?.length ?: 0)
                if (existingLen > 0) {
                    val selArgs = Bundle().apply {
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, existingLen)
                    }
                    node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs)
                }
                val cm = getSystemService(ClipboardManager::class.java)
                cm?.setPrimaryClip(ClipData.newPlainText("CarTouchpadInput", text))
                injected = node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                method = "ACTION_PASTE"
            }

            var enterResult = false
            if (injected && triggerEnter) {
                enterResult = node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            }

            TouchpadLogger.log(
                "车机文字输入${if (injected) "成功" else "失败"}: displayId=$winDisplayId pkg=$pkg method=$method len=${text.length}" +
                    if (triggerEnter) " imeEnter=$enterResult" else ""
            )
            return injected
        } catch (t: Throwable) {
            TouchpadLogger.error("车机文字输入异常", t)
            return false
        } finally {
            node.recycle()
        }
    }

    private fun findCarEditableNode(): AccessibilityNodeInfo? {
        val allWindows = windowsOnAllDisplays
        var focusedFallback: AccessibilityNodeInfo? = null
        var anyEditableFallback: AccessibilityNodeInfo? = null

        for (i in 0 until allWindows.size()) {
            val displayId = allWindows.keyAt(i)
            if (displayId == Display.DEFAULT_DISPLAY) continue
            val windows = allWindows.valueAt(i) ?: continue
            for (win in windows) {
                val root = win.root ?: continue
                try {
                    // 1. Direct FOCUS_INPUT lookup (fastest & most accurate)
                    val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                    if (focused != null) {
                        if (isEditableNode(focused)) {
                            focusedFallback?.recycle()
                            anyEditableFallback?.recycle()
                            return focused
                        } else {
                            focused.recycle()
                        }
                    }

                    // 2. DFS scan for editable nodes on this secondary display
                    val found = findEditableInSubtree(root)
                    if (found != null) {
                        if (found.isFocused && focusedFallback == null) {
                            focusedFallback = found
                        } else if (anyEditableFallback == null) {
                            anyEditableFallback = found
                        } else {
                            found.recycle()
                        }
                    }
                } finally {
                    root.recycle()
                }
            }
        }

        if (focusedFallback != null) {
            anyEditableFallback?.recycle()
            return focusedFallback
        }
        return anyEditableFallback
    }

    private fun findEditableInSubtree(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (isEditableNode(node) && node.isVisibleToUser) {
            return AccessibilityNodeInfo.obtain(node)
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val result = try {
                findEditableInSubtree(child)
            } finally {
                child.recycle()
            }
            if (result != null) return result
        }
        return null
    }

    override fun onInterrupt() {
        TouchpadLogger.log("无障碍服务被中断 (onInterrupt)")
        resetActiveGestures()
    }

    override fun onDestroy() {
        super.onDestroy()
        stopMirroringNow()
        mainHandler.removeCallbacksAndMessages(null)
        displayManager?.unregisterDisplayListener(displayListener)
        resetActiveGestures()
        removeCursorOverlay()
        targetDisplayInfo = null
        instance = null
        CarKeepAliveService.syncState(this)
        TouchpadLogger.log("无障碍服务已销毁")
        notifyStateChanged()
    }

    fun refreshTargetDisplay(recenter: Boolean = true) {
        mainHandler.post {
            val allDisplays = DisplayHelper.listDisplays(this)
            val windowPackagesByDisplay = collectWindowPackagesByDisplay()
            TouchpadLogger.log("枚举屏幕共 ${allDisplays.size} 块:")
            allDisplays.forEach { info ->
                val pkgs = windowPackagesByDisplay[info.displayId]
                val pkgSuffix = if (pkgs.isNullOrEmpty()) "" else " pkgs=${pkgs.joinToString(",")}"
                TouchpadLogger.log("  • ${info.summary()}$pkgSuffix")
            }

            val target = DisplayHelper.findTargetSecondaryDisplay(this, windowPackagesByDisplay)
            if (target == null) {
                TouchpadLogger.log("未发现非默认副屏 (displayId != 0)")
                resetActiveGestures()
                removeCursorOverlay()
                targetDisplayInfo = null
                CarKeepAliveService.syncState(this)
                notifyStateChanged()
                return@post
            }

            val changedDisplay = targetDisplayInfo?.displayId != target.displayId ||
                targetDisplayInfo?.width != target.width ||
                targetDisplayInfo?.height != target.height

            targetDisplayInfo = target
            val hz = target.refreshRate.coerceIn(30f, 120f)
            cursorMinIntervalNs = ((1_000_000_000L / hz).toLong() - 1_000_000L).coerceAtLeast(7_500_000L)
            if (recenter || changedDisplay) {
                cursorX = target.width / 2f
                cursorY = target.height / 2f
            } else {
                cursorX = cursorX.coerceIn(0f, (target.width - 1).coerceAtLeast(0).toFloat())
                cursorY = cursorY.coerceIn(0f, (target.height - 1).coerceAtLeast(0).toFloat())
            }

            TouchpadLogger.log("锁定目标副屏: ${target.summary()}，光标坐标=(${cursorX.roundToInt()}, ${cursorY.roundToInt()})")
            if (cursorVisible) {
                if (changedDisplay || cursorView == null) {
                    attachOrUpdateCursorOverlay(target)
                } else {
                    applyCursorLayoutOnMainThread()
                }
                syncChildAppCursorOverlay(allDisplays, target)
            } else if (cursorView != null || childCursorView != null) {
                removeCursorOverlay()
            }
            CarKeepAliveService.syncState(this)
            notifyStateChanged()
        }
    }

    private fun collectWindowPackagesByDisplay(): Map<Int, Set<String>> {
        val result = mutableMapOf<Int, MutableSet<String>>()
        try {
            val allWindows = windowsOnAllDisplays
            for (i in 0 until allWindows.size()) {
                val displayId = allWindows.keyAt(i)
                if (displayId == Display.DEFAULT_DISPLAY) continue
                val windows = allWindows.valueAt(i) ?: continue
                val pkgSet = result.getOrPut(displayId) { linkedSetOf() }
                for (win in windows) {
                    val root = win.root ?: continue
                    try {
                        val pkg = root.packageName?.toString()
                        if (!pkg.isNullOrBlank()) {
                            pkgSet.add(pkg)
                        }
                    } finally {
                        root.recycle()
                    }
                }
            }
        } catch (_: Throwable) {
            // Ignore transient AccessibilityWindowInfo access failures.
        }
        return result
    }

    private fun syncChildAppCursorOverlay(allDisplays: List<DisplayInfoModel>, target: DisplayInfoModel) {
        if (!cursorVisible) {
            if (childCursorView != null) removeChildCursorOverlay()
            return
        }
        val profile = CarVendorProfile.select(AppPreferences.getVendorMode(this))
        // Find active embedded app sub-display (same vendor family, state == ON, supports both 1:1
        // e.g. 1748x1080 AND super-resolution parallel-window child displays e.g. WeChat 2916x1800!).
        val activeChild = allDisplays
            .filter { info ->
                !info.isDefault &&
                    info.displayId != target.displayId &&
                    info.state == Display.STATE_ON &&
                    DisplayHelper.isSameCarFamilyDisplay(info, target, profile) &&
                    info.width > 0 &&
                    info.height > 0
            }
            .maxByOrNull { it.displayId }

        if (activeChild == null) {
            if (childCursorView != null) {
                removeChildCursorOverlay()
            }
            return
        }

        // Compute the embedded content slot on the primary car display and dynamic scale factors.
        // Example A (1:1 Map): 1748x1080 inside 1920x1080 => slot=1748x1080, offset=(172,0), scale=(1.0, 1.0)
        // Example B (Super-Res WeChat): 2916x1800 inside 1920x1080 => slot=1750x1080, offset=(170,0), scale=(1.666, 1.666)
        val childAspect = activeChild.width.toFloat() / activeChild.height.toFloat()
        val targetAspect = target.width.toFloat() / target.height.toFloat()

        val newSlotWidth: Int
        val newSlotHeight: Int
        val newOffsetX: Int
        val newOffsetY: Int

        if (activeChild.width <= target.width && activeChild.height <= target.height &&
            (activeChild.width < target.width || activeChild.height < target.height)
        ) {
            // 1:1 native-resolution embedded child display (e.g. 1748x1080 right of Dock)
            newSlotWidth = activeChild.width
            newSlotHeight = activeChild.height
            newOffsetX = (target.width - newSlotWidth).coerceAtLeast(0)
            newOffsetY = (target.height - newSlotHeight).coerceAtLeast(0)
        } else if (childAspect < targetAspect) {
            // Scaled / super-resolution child narrower in aspect ratio than primary (e.g. 2916x1800 inside 1920x1080)
            newSlotHeight = target.height
            newSlotWidth = (newSlotHeight * childAspect).roundToInt().coerceIn(1, target.width)
            newOffsetY = 0
            newOffsetX = if (newSlotWidth >= target.width * 0.72f) {
                // Landscape/parallel app filling area right of Dock
                (target.width - newSlotWidth).coerceAtLeast(0)
            } else {
                // Narrow portrait app centered in the non-Dock area
                val dockEst = (target.width * 0.09f).roundToInt()
                (dockEst + (target.width - dockEst - newSlotWidth) / 2).coerceIn(0, target.width - newSlotWidth)
            }
        } else {
            // Full-width or wider-aspect scaled child
            newSlotWidth = target.width
            newSlotHeight = (newSlotWidth / childAspect).roundToInt().coerceIn(1, target.height)
            newOffsetX = 0
            newOffsetY = (target.height - newSlotHeight).coerceAtLeast(0)
        }

        val newScaleX = activeChild.width.toFloat() / newSlotWidth.coerceAtLeast(1).toFloat()
        val newScaleY = activeChild.height.toFloat() / newSlotHeight.coerceAtLeast(1).toFloat()
        val newChildCursorSizePx = (cursorSizePx * newScaleY).roundToInt().coerceIn(28, 160)
        val newChildWindowSizePx = (newChildCursorSizePx * 1.6f).roundToInt().coerceAtLeast(newChildCursorSizePx + 16)

        if (childDisplayId == activeChild.displayId &&
            childCursorView != null &&
            childDisplayWidth == activeChild.width &&
            childDisplayHeight == activeChild.height &&
            childSlotWidth == newSlotWidth &&
            childSlotHeight == newSlotHeight &&
            childOffsetX == newOffsetX &&
            childOffsetY == newOffsetY &&
            childCursorSizePx == newChildCursorSizePx
        ) {
            applyCursorLayoutOnMainThread()
            return
        }

        removeChildCursorOverlay()
        try {
            val childContext = createDisplayContext(activeChild.display)
            val childWm = childContext.getSystemService(WindowManager::class.java) ?: return
            val container = FrameLayout(childContext).apply {
                clipChildren = false
                clipToPadding = false
            }
            val initShow = cursorVisible && cursorX >= newOffsetX - cursorSizePx / 2f
            val view = CursorOverlayView(childContext).apply {
                visibility = if (initShow) android.view.View.VISIBLE else android.view.View.INVISIBLE
            }
            container.addView(view, FrameLayout.LayoutParams(newChildCursorSizePx, newChildCursorSizePx, Gravity.CENTER))

            val initWinX = ((cursorX - newOffsetX) * newScaleX - newChildWindowSizePx / 2f).roundToInt()
            val initWinY = ((cursorY - newOffsetY) * newScaleY - newChildWindowSizePx / 2f).roundToInt()
            val params = WindowManager.LayoutParams(
                newChildWindowSizePx,
                newChildWindowSizePx,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = initWinX
                y = initWinY
                windowAnimations = 0
                title = "CarTouchpadCursorChild"
            }
            childWm.addView(container, params)
            childDisplayId = activeChild.displayId
            childDisplayWidth = activeChild.width
            childDisplayHeight = activeChild.height
            childOffsetX = newOffsetX
            childOffsetY = newOffsetY
            childSlotWidth = newSlotWidth
            childSlotHeight = newSlotHeight
            childScaleX = newScaleX
            childScaleY = newScaleY
            childCursorSizePx = newChildCursorSizePx
            childCursorWindowSizePx = newChildWindowSizePx
            childOverlayWindowManager = childWm
            childCursorContainer = container
            childCursorView = view
            childCursorLayoutParams = params
            lastAppliedChildCursorX = initWinX
            lastAppliedChildCursorY = initWinY
            lastAppliedChildCursorVisible = initShow
            applyCursorLayoutOnMainThread()
            TouchpadLogger.log(
                "子应用屏同步光标已挂载(紧凑窗口 ${newChildWindowSizePx}x${newChildWindowSizePx}): displayId=${activeChild.displayId} (${activeChild.width}x${activeChild.height}), " +
                    "slot=${newSlotWidth}x${newSlotHeight}, offset=($newOffsetX,$newOffsetY), scale=(${"%.2f".format(newScaleX)},${"%.2f".format(newScaleY)})"
            )
        } catch (t: Throwable) {
            TouchpadLogger.error("子应用屏同步光标挂载失败 (displayId=${activeChild.displayId})", t)
        }
    }

    private fun removeChildCursorOverlay() {
        val wm = childOverlayWindowManager
        val container = childCursorContainer
        if (wm != null && container != null) {
            try {
                wm.removeViewImmediate(container)
            } catch (_: Throwable) {
                // Ignore if display was already removed.
            }
        }
        childDisplayId = Display.INVALID_DISPLAY
        childDisplayWidth = 0
        childDisplayHeight = 0
        childOffsetX = 0
        childOffsetY = 0
        childSlotWidth = 0
        childSlotHeight = 0
        childScaleX = 1f
        childScaleY = 1f
        childCursorSizePx = cursorSizePx
        childCursorWindowSizePx = cursorWindowSizePx
        childOverlayWindowManager = null
        childCursorContainer = null
        childCursorView = null
        childCursorLayoutParams = null
        lastAppliedChildCursorX = Int.MIN_VALUE
        lastAppliedChildCursorY = Int.MIN_VALUE
        lastAppliedChildCursorVisible = null
        applyCursorLayoutOnMainThread()
    }

    private fun attachOrUpdateCursorOverlay(target: DisplayInfoModel) {
        if (!cursorVisible) {
            removeCursorOverlay()
            return
        }
        try {
            if (cursorContainer != null && overlayWindowManager != null) {
                removeCursorOverlay()
            }

            val displayContext = createDisplayContext(target.display)
            val wm = displayContext.getSystemService(WindowManager::class.java)
            if (wm == null) {
                TouchpadLogger.error("获取虚拟屏 WindowManager 失败")
                return
            }

            val density = displayContext.resources.displayMetrics.density.coerceAtLeast(1f)
            val cursorDp = AppPreferences.getCursorSizeDp(this)
            cursorSizePx = (cursorDp * density).roundToInt().coerceIn(28, 96)
            cursorWindowSizePx = (cursorSizePx * 1.6f).roundToInt().coerceAtLeast(cursorSizePx + 16)

            val container = FrameLayout(displayContext).apply {
                clipChildren = false
                clipToPadding = false
            }
            val view = CursorOverlayView(displayContext).apply {
                visibility = android.view.View.VISIBLE
            }
            container.addView(view, FrameLayout.LayoutParams(cursorSizePx, cursorSizePx, Gravity.CENTER))

            val initWinX = (cursorX - cursorWindowSizePx / 2f).roundToInt()
            val initWinY = (cursorY - cursorWindowSizePx / 2f).roundToInt()
            val params = WindowManager.LayoutParams(
                cursorWindowSizePx,
                cursorWindowSizePx,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = initWinX
                y = initWinY
                windowAnimations = 0
                title = "CarTouchpadCursor"
            }

            wm.addView(container, params)
            overlayWindowManager = wm
            cursorContainer = container
            cursorView = view
            cursorLayoutParams = params
            lastAppliedCursorX = initWinX
            lastAppliedCursorY = initWinY
            lastAppliedCursorVisible = true
            TouchpadLogger.log(
                "副屏光标挂载成功(紧凑窗口 ${cursorWindowSizePx}x${cursorWindowSizePx}): displayId=${target.displayId}, size=${cursorSizePx}px, center=(${cursorX.roundToInt()}, ${cursorY.roundToInt()})"
            )
        } catch (t: Throwable) {
            TouchpadLogger.error("副屏光标绘制失败 (displayId=${target.displayId})", t)
        }
    }

    private fun removeCursorOverlay() {
        removeChildCursorOverlay()
        if (cursorFrameScheduled) {
            Choreographer.getInstance().removeFrameCallback(cursorFrameCallback)
            cursorFrameScheduled = false
        }
        cursorFrameDirty = false
        val wm = overlayWindowManager
        val container = cursorContainer
        if (wm != null && container != null) {
            try {
                wm.removeViewImmediate(container)
            } catch (_: Throwable) {
                // Ignore if display was already removed by the system.
            }
        }
        overlayWindowManager = null
        cursorContainer = null
        cursorView = null
        cursorLayoutParams = null
        lastAppliedCursorX = Int.MIN_VALUE
        lastAppliedCursorY = Int.MIN_VALUE
        lastAppliedCursorVisible = null
    }

    fun recenterCursor() {
        val target = targetDisplayInfo ?: return
        updateCursorPosition(target.width / 2f, target.height / 2f)
        TouchpadLogger.log("光标已居中: (${cursorX.roundToInt()}, ${cursorY.roundToInt()})")
        notifyStateChanged()
    }

    fun moveCursorBy(dx: Float, dy: Float) {
        val target = targetDisplayInfo ?: return
        val newX = (cursorX + dx).coerceIn(0f, (target.width - 1).coerceAtLeast(0).toFloat())
        val newY = (cursorY + dy).coerceIn(0f, (target.height - 1).coerceAtLeast(0).toFloat())
        cursorX = newX
        cursorY = newY
        scheduleCursorFrameUpdate()
    }

    fun updateCursorPosition(newX: Float, newY: Float) {
        val target = targetDisplayInfo ?: return
        cursorX = newX.coerceIn(0f, (target.width - 1).coerceAtLeast(0).toFloat())
        cursorY = newY.coerceIn(0f, (target.height - 1).coerceAtLeast(0).toFloat())
        scheduleCursorFrameUpdate()
    }

    private fun scheduleCursorFrameUpdate() {
        if (!cursorVisible) return
        runOnMain {
            cursorFrameDirty = true
            if (!cursorFrameScheduled) {
                cursorFrameScheduled = true
                Choreographer.getInstance().postFrameCallback(cursorFrameCallback)
            }
        }
    }

    private fun applyCursorLayoutOnMainThread() {
        val half = cursorSizePx / 2f
        val childView = childCursorView
        val hasChild = childView != null && childDisplayId != Display.INVALID_DISPLAY

        // Exclusive visibility over the embedded map/app area prevents two overlapping cursors
        // on parent & child virtual displays from desyncing and creating ghost trails.
        val childRight = childOffsetX + childSlotWidth
        val childBottom = childOffsetY + childSlotHeight
        val fullyInChildArea = hasChild &&
            cursorX >= childOffsetX + half && cursorX <= childRight - half &&
            cursorY >= childOffsetY + half && cursorY <= childBottom - half
        val touchesChildArea = hasChild &&
            cursorX >= childOffsetX - half && cursorX <= childRight + half &&
            cursorY >= childOffsetY - half && cursorY <= childBottom + half

        val view = cursorView
        val container = cursorContainer
        val wm = overlayWindowManager
        val params = cursorLayoutParams
        if (view != null && container != null && wm != null && params != null) {
            val showParent = cursorVisible && !fullyInChildArea
            if (lastAppliedCursorVisible != showParent) {
                view.visibility = if (showParent) android.view.View.VISIBLE else android.view.View.INVISIBLE
                lastAppliedCursorVisible = showParent
            }
            if (showParent) {
                val winX = (cursorX - cursorWindowSizePx / 2f).roundToInt()
                val winY = (cursorY - cursorWindowSizePx / 2f).roundToInt()
                if (winX != lastAppliedCursorX || winY != lastAppliedCursorY) {
                    params.x = winX
                    params.y = winY
                    lastAppliedCursorX = winX
                    lastAppliedCursorY = winY
                    try {
                        wm.updateViewLayout(container, params)
                    } catch (_: Throwable) {
                        // Ignore if display or window was removed concurrently.
                    }
                }
            }
        }

        val childContainer = childCursorContainer
        val childWm = childOverlayWindowManager
        val childParams = childCursorLayoutParams
        if (childView != null && childContainer != null && childWm != null && childParams != null) {
            val showChild = cursorVisible && touchesChildArea
            if (lastAppliedChildCursorVisible != showChild) {
                childView.visibility = if (showChild) android.view.View.VISIBLE else android.view.View.INVISIBLE
                lastAppliedChildCursorVisible = showChild
            }
            if (showChild) {
                val childWinX = ((cursorX - childOffsetX) * childScaleX - childCursorWindowSizePx / 2f).roundToInt()
                val childWinY = ((cursorY - childOffsetY) * childScaleY - childCursorWindowSizePx / 2f).roundToInt()
                if (childWinX != lastAppliedChildCursorX || childWinY != lastAppliedChildCursorY) {
                    childParams.x = childWinX
                    childParams.y = childWinY
                    lastAppliedChildCursorX = childWinX
                    lastAppliedChildCursorY = childWinY
                    try {
                        childWm.updateViewLayout(childContainer, childParams)
                    } catch (_: Throwable) {
                        // Ignore if child display was removed concurrently.
                    }
                }
            }
        }
    }

    private fun setCursorMode(mode: CursorOverlayView.Mode) {
        runOnMain {
            cursorView?.setMode(mode)
            childCursorView?.setMode(mode)
        }
    }

    private data class InjectionTarget(
        val displayId: Int,
        val offsetX: Float,
        val offsetY: Float,
        val scaleX: Float,
        val scaleY: Float,
        val width: Int,
        val height: Int
    ) {
        fun mapX(carX: Float): Float = (carX - offsetX) * scaleX
        fun mapY(carY: Float): Float = (carY - offsetY) * scaleY
    }

    /**
     * Routes touches inside an embedded app area directly to the child app virtual display
     * (supporting both 1:1 e.g. 1748x1080 and super-resolution e.g. WeChat 2916x1800) with dynamic
     * offset & aspect-ratio scaling. Touches outside (e.g. left Dock) stay on the primary display.
     */
    private fun resolveInjectionTarget(carX: Float, carY: Float): InjectionTarget? {
        val target = targetDisplayInfo ?: return null
        if (childDisplayId != Display.INVALID_DISPLAY &&
            childDisplayWidth > 0 &&
            childDisplayHeight > 0 &&
            childSlotWidth > 0 &&
            childSlotHeight > 0 &&
            carX >= childOffsetX &&
            carX <= childOffsetX + childSlotWidth &&
            carY >= childOffsetY &&
            carY <= childOffsetY + childSlotHeight
        ) {
            return InjectionTarget(
                displayId = childDisplayId,
                offsetX = childOffsetX.toFloat(),
                offsetY = childOffsetY.toFloat(),
                scaleX = childScaleX,
                scaleY = childScaleY,
                width = childDisplayWidth,
                height = childDisplayHeight
            )
        }
        return InjectionTarget(
            displayId = target.displayId,
            offsetX = 0f,
            offsetY = 0f,
            scaleX = 1f,
            scaleY = 1f,
            width = target.width,
            height = target.height
        )
    }

    // ==================== 1. Single Tap ====================

    fun dispatchClickAtCenter() {
        val target = targetDisplayInfo
        if (target == null) {
            TouchpadLogger.error("测试点击失败：当前未绑定目标副屏，请先点击“刷新屏幕列表”")
            return
        }
        val cx = target.width / 2f
        val cy = target.height / 2f
        updateCursorPosition(cx, cy)
        dispatchTap(cx, cy, durationMs = 50L)
    }

    fun dispatchTapAtCursor(durationMs: Long = 50L) {
        dispatchTap(cursorX, cursorY, durationMs)
    }

    fun tapPhoneDisplay(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 20L)
        val gesture = GestureDescription.Builder()
            .setDisplayId(Display.DEFAULT_DISPLAY)
            .addStroke(stroke)
            .build()
        dispatchGesture(gesture, null, null)
    }

    fun dispatchTap(x: Float, y: Float, durationMs: Long = 50L) {
        val route = resolveInjectionTarget(x, y)
        if (route == null) {
            TouchpadLogger.error("手势注入失败：未检测到副屏")
            return
        }
        lastAppGestureTimeMs = SystemClock.elapsedRealtime()
        lastMirrorInteractionMs = lastAppGestureTimeMs

        val tx = route.mapX(x).coerceIn(1f, (route.width - 2).coerceAtLeast(1).toFloat())
        val ty = route.mapY(y).coerceIn(1f, (route.height - 2).coerceAtLeast(1).toFloat())

        if (cursorVisible) {
            runOnMain {
                cursorView?.playClickPulse()
                childCursorView?.playClickPulse()
            }
        }

        val path = Path().apply { moveTo(tx, ty) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder()
            .setDisplayId(route.displayId)
            .addStroke(stroke)
            .build()

        TouchpadLogger.log(
            "准备注入点击手势: displayId=${route.displayId}, pos=(${tx.roundToInt()}, ${ty.roundToInt()}), duration=${durationMs}ms"
        )

        val accepted = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    TouchpadLogger.log("手势注入成功 (onCompleted): displayId=${route.displayId} (${tx.roundToInt()}, ${ty.roundToInt()})")
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    TouchpadLogger.error("手势注入被取消 (onCancelled): displayId=${route.displayId}")
                }
            },
            null
        )

        if (!accepted) {
            TouchpadLogger.error("dispatchGesture 返回 false：可能无障碍权限未生效或 displayId=${route.displayId} 不支持注入")
        }
    }

    // ==================== 2. Continuous Two-Finger Drag (willContinue = true) ====================

    fun startDrag(followCursor: Boolean = false) {
        runOnMain {
            val route = resolveInjectionTarget(cursorX, cursorY) ?: return@runOnMain
            resetActiveGestures()

            val edgeMargin = 28f
            val minX = edgeMargin.coerceAtMost(route.width / 4f)
            val minY = edgeMargin.coerceAtMost(route.height / 4f)
            val maxX = (route.width - minX).coerceAtLeast(minX + 1f)
            val maxY = (route.height - minY).coerceAtLeast(minY + 1f)

            dragSessionId++
            dragCancelRetries = 0
            dragActive = true
            dragEndRequested = false
            dragInFlight = false
            dragFollowCursor = followCursor
            dragDisplayId = route.displayId
            dragOffsetX = route.offsetX
            dragOffsetY = route.offsetY
            dragScaleX = route.scaleX
            dragScaleY = route.scaleY
            dragMaxX = maxX
            dragMaxY = maxY
            dragStroke = null
            dragCurrentX = route.mapX(cursorX).coerceIn(minX, maxX)
            dragCurrentY = route.mapY(cursorY).coerceIn(minY, maxY)
            dragPendingDx = 0f
            dragPendingDy = 0f

            setCursorMode(CursorOverlayView.Mode.DRAG)
            val tag = if (followCursor) "飞鼠按住拖拽" else "双指连续拖拽"
            TouchpadLogger.log("开始$tag: displayId=$dragDisplayId start=(${dragCurrentX.roundToInt()}, ${dragCurrentY.roundToInt()})")
            dispatchNextDragSegment()
        }
    }

    fun updateDragBy(dx: Float, dy: Float) {
        runOnMain {
            if (!dragActive) return@runOnMain
            dragPendingDx += dx * dragScaleX
            dragPendingDy += dy * dragScaleY
            if (!dragInFlight) {
                dispatchNextDragSegment()
            }
        }
    }

    fun endDrag() {
        runOnMain {
            if (!dragActive) return@runOnMain
            dragEndRequested = true
            if (!dragInFlight) {
                dispatchNextDragSegment()
            }
        }
    }

    private fun dispatchNextDragSegment() {
        if (dragDisplayId == Display.INVALID_DISPLAY || !dragActive) {
            resetDragState()
            return
        }

        val minX = 28f.coerceAtMost(dragMaxX - 1f).coerceAtLeast(1f)
        val minY = 28f.coerceAtMost(dragMaxY - 1f).coerceAtLeast(1f)
        val nextX = (dragCurrentX + dragPendingDx).coerceIn(minX, dragMaxX)
        val nextY = (dragCurrentY + dragPendingDy).coerceIn(minY, dragMaxY)
        dragPendingDx = 0f
        dragPendingDy = 0f

        val willContinue = !dragEndRequested
        val duration = if (willContinue) DRAG_SEGMENT_MS else FINAL_RELEASE_MS

        val path = Path().apply {
            moveTo(dragCurrentX, dragCurrentY)
            if (nextX != dragCurrentX || nextY != dragCurrentY) {
                lineTo(nextX, nextY)
            }
        }

        val nextStroke = try {
            val prev = dragStroke
            if (prev == null) {
                GestureDescription.StrokeDescription(path, 0L, duration, willContinue)
            } else {
                prev.continueStroke(path, 0L, duration, willContinue)
            }
        } catch (t: Throwable) {
            TouchpadLogger.error("构造连续拖拽手势失败", t)
            resetDragState()
            return
        }

        dragCurrentX = nextX
        dragCurrentY = nextY
        dragStroke = nextStroke
        dragInFlight = true

        // In Air-Mouse hold-drag mode, move the blue cursor dot along with the drag so it feels
        // 1:1 like grabbing & dragging the car screen with a real Air Mouse!
        if (dragFollowCursor) {
            val target = targetDisplayInfo
            if (target != null) {
                val invScaleX = if (dragScaleX > 0.001f) 1f / dragScaleX else 1f
                val invScaleY = if (dragScaleY > 0.001f) 1f / dragScaleY else 1f
                cursorX = (dragCurrentX * invScaleX + dragOffsetX).coerceIn(0f, (target.width - 1).coerceAtLeast(0).toFloat())
                cursorY = (dragCurrentY * invScaleY + dragOffsetY).coerceIn(0f, (target.height - 1).coerceAtLeast(0).toFloat())
                scheduleCursorFrameUpdate()
            }
        }

        val sessionId = dragSessionId
        val gesture = GestureDescription.Builder()
            .setDisplayId(dragDisplayId)
            .addStroke(nextStroke)
            .build()

        val accepted = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (sessionId != dragSessionId) return
                    dragInFlight = false
                    dragCancelRetries = 0
                    if (!willContinue || !dragActive) {
                        TouchpadLogger.log("结束连续拖拽: end=(${dragCurrentX.roundToInt()}, ${dragCurrentY.roundToInt()})")
                        resetDragState()
                    } else {
                        dispatchNextDragSegment()
                    }
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (sessionId != dragSessionId) return
                    dragInFlight = false
                    if (dragActive && !dragEndRequested && dragCancelRetries < MAX_DRAG_CANCEL_RETRIES) {
                        // Auto-recover stroke chain if the system momentarily cancelled at a boundary
                        dragCancelRetries++
                        dragStroke = null
                        TouchpadLogger.log("拖拽手势被系统打断，自动续接 ($dragCancelRetries/$MAX_DRAG_CANCEL_RETRIES)")
                        dispatchNextDragSegment()
                    } else {
                        if (dragCancelRetries >= MAX_DRAG_CANCEL_RETRIES) {
                            TouchpadLogger.error("拖拽手势连续被系统打断，已停止续接")
                        }
                        resetDragState()
                    }
                }
            },
            null
        )

        if (!accepted) {
            TouchpadLogger.error("拖拽 dispatchGesture 返回 false")
            resetDragState()
        }
    }

    private fun resetDragState() {
        dragSessionId++
        dragCancelRetries = 0
        dragActive = false
        dragInFlight = false
        dragEndRequested = false
        dragFollowCursor = false
        dragStroke = null
        dragPendingDx = 0f
        dragPendingDy = 0f
        if (!pinchActive) {
            setCursorMode(CursorOverlayView.Mode.NORMAL)
        }
    }

    // ==================== 3. Continuous Two-Finger Pinch (2 Symmetric Strokes) ====================

    fun startPinch() {
        runOnMain {
            val route = resolveInjectionTarget(cursorX, cursorY) ?: return@runOnMain
            resetActiveGestures()

            val margin = 20f
            val localX = route.mapX(cursorX)
            val localY = route.mapY(cursorY)
            pinchDisplayId = route.displayId
            pinchScale = (route.scaleX + route.scaleY) / 2f
            pinchCenterX = localX.coerceIn(margin + MIN_PINCH_RADIUS, (route.width - margin - MIN_PINCH_RADIUS).coerceAtLeast(margin + MIN_PINCH_RADIUS))
            pinchCenterY = localY.coerceIn(margin + MIN_PINCH_RADIUS, (route.height - margin - MIN_PINCH_RADIUS).coerceAtLeast(margin + MIN_PINCH_RADIUS))

            val maxHalfW = min(pinchCenterX - margin, route.width - margin - pinchCenterX)
            pinchMaxRadius = maxHalfW.coerceIn(MIN_PINCH_RADIUS + 20f, MAX_PINCH_RADIUS * pinchScale)
            pinchCurrentRadius = (DEFAULT_PINCH_RADIUS * pinchScale).coerceIn(MIN_PINCH_RADIUS + 10f, pinchMaxRadius)
            pinchSessionId++
            pinchPendingDelta = 0f
            pinchActive = true
            pinchInFlight = false
            pinchEndRequested = false
            pinchStroke1 = null
            pinchStroke2 = null

            setCursorMode(CursorOverlayView.Mode.PINCH)
            TouchpadLogger.log(
                "开始双指捏合缩放: displayId=$pinchDisplayId center=(${pinchCenterX.roundToInt()}, ${pinchCenterY.roundToInt()}) initR=${pinchCurrentRadius.roundToInt()}"
            )
            dispatchNextPinchSegment()
        }
    }

    fun updatePinchBy(deltaRadius: Float) {
        runOnMain {
            if (!pinchActive) return@runOnMain
            pinchPendingDelta += deltaRadius * pinchScale
            if (!pinchInFlight) {
                dispatchNextPinchSegment()
            }
        }
    }

    fun endPinch() {
        runOnMain {
            if (!pinchActive) return@runOnMain
            pinchEndRequested = true
            if (!pinchInFlight) {
                dispatchNextPinchSegment()
            }
        }
    }

    private fun dispatchNextPinchSegment() {
        if (pinchDisplayId == Display.INVALID_DISPLAY || !pinchActive) {
            resetPinchState()
            return
        }

        val prevR = pinchCurrentRadius
        val nextR = (prevR + pinchPendingDelta).coerceIn(MIN_PINCH_RADIUS, pinchMaxRadius)
        pinchPendingDelta = 0f

        val willContinue = !pinchEndRequested
        val duration = if (willContinue) PINCH_SEGMENT_MS else FINAL_RELEASE_MS

        // Two symmetric strokes centered around (pinchCenterX, pinchCenterY).
        val path1 = Path().apply {
            moveTo(pinchCenterX - prevR, pinchCenterY)
            if (nextR != prevR) {
                lineTo(pinchCenterX - nextR, pinchCenterY)
            }
        }
        val path2 = Path().apply {
            moveTo(pinchCenterX + prevR, pinchCenterY)
            if (nextR != prevR) {
                lineTo(pinchCenterX + nextR, pinchCenterY)
            }
        }

        val nextS1: GestureDescription.StrokeDescription
        val nextS2: GestureDescription.StrokeDescription
        try {
            val prevS1 = pinchStroke1
            val prevS2 = pinchStroke2
            if (prevS1 == null || prevS2 == null) {
                nextS1 = GestureDescription.StrokeDescription(path1, 0L, duration, willContinue)
                nextS2 = GestureDescription.StrokeDescription(path2, 0L, duration, willContinue)
            } else {
                nextS1 = prevS1.continueStroke(path1, 0L, duration, willContinue)
                nextS2 = prevS2.continueStroke(path2, 0L, duration, willContinue)
            }
        } catch (t: Throwable) {
            TouchpadLogger.error("构造双指捏合手势失败", t)
            resetPinchState()
            return
        }

        pinchCurrentRadius = nextR
        pinchStroke1 = nextS1
        pinchStroke2 = nextS2
        pinchInFlight = true

        val sessionId = pinchSessionId
        val gesture = GestureDescription.Builder()
            .setDisplayId(pinchDisplayId)
            .addStroke(nextS1)
            .addStroke(nextS2)
            .build()

        val accepted = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (sessionId != pinchSessionId) return
                    pinchInFlight = false
                    if (!willContinue || !pinchActive) {
                        TouchpadLogger.log("结束双指捏合缩放: finalR=${pinchCurrentRadius.roundToInt()}")
                        resetPinchState()
                    } else {
                        dispatchNextPinchSegment()
                    }
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (sessionId != pinchSessionId) return
                    TouchpadLogger.error("双指捏合手势被中断 (onCancelled)")
                    resetPinchState()
                }
            },
            null
        )

        if (!accepted) {
            TouchpadLogger.error("双指捏合 dispatchGesture 返回 false")
            resetPinchState()
        }
    }

    private fun resetPinchState() {
        pinchSessionId++
        pinchActive = false
        pinchInFlight = false
        pinchEndRequested = false
        pinchStroke1 = null
        pinchStroke2 = null
        pinchPendingDelta = 0f
        if (!dragActive) {
            setCursorMode(CursorOverlayView.Mode.NORMAL)
        }
    }

    private fun resetActiveGestures() {
        resetDragState()
        resetPinchState()
        resetDirectDragState()
        resetDirectTwoState()
    }

    fun setCursorVisible(visible: Boolean) {
        cursorVisible = visible
        runOnMain {
            if (!visible) {
                removeCursorOverlay()
            } else {
                val target = targetDisplayInfo ?: return@runOnMain
                if (cursorView == null) {
                    attachOrUpdateCursorOverlay(target)
                    val allDisplays = DisplayHelper.listDisplays(this)
                    syncChildAppCursorOverlay(allDisplays, target)
                } else {
                    applyCursorLayoutOnMainThread()
                }
            }
        }
    }

    fun reloadCursorSize() {
        runOnMain {
            val target = targetDisplayInfo ?: return@runOnMain
            if (!cursorVisible) return@runOnMain
            attachOrUpdateCursorOverlay(target)
            val allDisplays = DisplayHelper.listDisplays(this)
            syncChildAppCursorOverlay(allDisplays, target)
        }
    }

    // ==================== 4. Direct Mirror Mode Gestures (Absolute Coords) ====================

    fun startDirectDrag(startX: Float, startY: Float, nextX: Float, nextY: Float) {
        lastMirrorInteractionMs = SystemClock.elapsedRealtime()
        runOnMain {
            val route = resolveInjectionTarget(startX, startY) ?: return@runOnMain
            resetActiveGestures()

            directDragDisplayId = route.displayId
            directDragOffsetX = route.offsetX
            directDragOffsetY = route.offsetY
            directDragScaleX = route.scaleX
            directDragScaleY = route.scaleY
            directDragMaxX = (route.width - 2).coerceAtLeast(1).toFloat()
            directDragMaxY = (route.height - 2).coerceAtLeast(1).toFloat()
            directDragSessionId++
            directDragActive = true
            directDragInFlight = false
            directDragEndRequested = false
            directDragStroke = null
            directDragCurrX = route.mapX(startX).coerceIn(1f, directDragMaxX)
            directDragCurrY = route.mapY(startY).coerceIn(1f, directDragMaxY)
            directDragTargetX = route.mapX(nextX).coerceIn(1f, directDragMaxX)
            directDragTargetY = route.mapY(nextY).coerceIn(1f, directDragMaxY)

            dispatchNextDirectDragSegment()
        }
    }

    fun updateDirectDragTo(x: Float, y: Float) {
        lastMirrorInteractionMs = SystemClock.elapsedRealtime()
        runOnMain {
            if (!directDragActive) return@runOnMain
            directDragTargetX = ((x - directDragOffsetX) * directDragScaleX).coerceIn(1f, directDragMaxX)
            directDragTargetY = ((y - directDragOffsetY) * directDragScaleY).coerceIn(1f, directDragMaxY)
            if (!directDragInFlight) {
                dispatchNextDirectDragSegment()
            }
        }
    }

    fun endDirectDrag() {
        lastMirrorInteractionMs = SystemClock.elapsedRealtime()
        runOnMain {
            if (!directDragActive) return@runOnMain
            directDragEndRequested = true
            if (!directDragInFlight) {
                dispatchNextDirectDragSegment()
            }
        }
    }

    private fun dispatchNextDirectDragSegment() {
        if (directDragDisplayId == Display.INVALID_DISPLAY || !directDragActive) {
            resetDirectDragState()
            return
        }

        val willContinue = !directDragEndRequested
        val duration = if (willContinue) DRAG_SEGMENT_MS else FINAL_RELEASE_MS
        val nextX = directDragTargetX
        val nextY = directDragTargetY

        val path = Path().apply {
            moveTo(directDragCurrX, directDragCurrY)
            if (nextX != directDragCurrX || nextY != directDragCurrY) {
                lineTo(nextX, nextY)
            }
        }

        val nextStroke = try {
            val prev = directDragStroke
            if (prev == null) {
                GestureDescription.StrokeDescription(path, 0L, duration, willContinue)
            } else {
                prev.continueStroke(path, 0L, duration, willContinue)
            }
        } catch (t: Throwable) {
            TouchpadLogger.error("直控拖拽构造失败", t)
            resetDirectDragState()
            return
        }

        directDragCurrX = nextX
        directDragCurrY = nextY
        directDragStroke = nextStroke
        directDragInFlight = true

        val sessionId = directDragSessionId
        val gesture = GestureDescription.Builder()
            .setDisplayId(directDragDisplayId)
            .addStroke(nextStroke)
            .build()

        val accepted = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (sessionId != directDragSessionId) return
                    directDragInFlight = false
                    if (!willContinue || !directDragActive) {
                        resetDirectDragState()
                    } else {
                        dispatchNextDirectDragSegment()
                    }
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (sessionId != directDragSessionId) return
                    resetDirectDragState()
                }
            },
            null
        )

        if (!accepted) {
            resetDirectDragState()
        }
    }

    private fun resetDirectDragState() {
        directDragSessionId++
        directDragActive = false
        directDragInFlight = false
        directDragEndRequested = false
        directDragStroke = null
    }

    fun startDirectTwoFinger(x1: Float, y1: Float, x2: Float, y2: Float) {
        lastMirrorInteractionMs = SystemClock.elapsedRealtime()
        runOnMain {
            val route = resolveInjectionTarget((x1 + x2) / 2f, (y1 + y2) / 2f) ?: return@runOnMain
            resetActiveGestures()

            directTwoDisplayId = route.displayId
            directTwoOffsetX = route.offsetX
            directTwoOffsetY = route.offsetY
            directTwoScaleX = route.scaleX
            directTwoScaleY = route.scaleY
            directTwoMaxX = (route.width - 2).coerceAtLeast(1).toFloat()
            directTwoMaxY = (route.height - 2).coerceAtLeast(1).toFloat()
            directTwoSessionId++
            directTwoActive = true
            directTwoInFlight = false
            directTwoEndRequested = false
            directTwoStroke1 = null
            directTwoStroke2 = null
            directTwoCurrX1 = route.mapX(x1).coerceIn(1f, directTwoMaxX)
            directTwoCurrY1 = route.mapY(y1).coerceIn(1f, directTwoMaxY)
            directTwoCurrX2 = route.mapX(x2).coerceIn(1f, directTwoMaxX)
            directTwoCurrY2 = route.mapY(y2).coerceIn(1f, directTwoMaxY)
            directTwoTargetX1 = directTwoCurrX1
            directTwoTargetY1 = directTwoCurrY1
            directTwoTargetX2 = directTwoCurrX2
            directTwoTargetY2 = directTwoCurrY2

            dispatchNextDirectTwoSegment()
        }
    }

    fun updateDirectTwoFinger(x1: Float, y1: Float, x2: Float, y2: Float) {
        lastMirrorInteractionMs = SystemClock.elapsedRealtime()
        runOnMain {
            if (!directTwoActive) return@runOnMain
            directTwoTargetX1 = ((x1 - directTwoOffsetX) * directTwoScaleX).coerceIn(1f, directTwoMaxX)
            directTwoTargetY1 = ((y1 - directTwoOffsetY) * directTwoScaleY).coerceIn(1f, directTwoMaxY)
            directTwoTargetX2 = ((x2 - directTwoOffsetX) * directTwoScaleX).coerceIn(1f, directTwoMaxX)
            directTwoTargetY2 = ((y2 - directTwoOffsetY) * directTwoScaleY).coerceIn(1f, directTwoMaxY)
            if (!directTwoInFlight) {
                dispatchNextDirectTwoSegment()
            }
        }
    }

    fun endDirectTwoFinger() {
        lastMirrorInteractionMs = SystemClock.elapsedRealtime()
        runOnMain {
            if (!directTwoActive) return@runOnMain
            directTwoEndRequested = true
            if (!directTwoInFlight) {
                dispatchNextDirectTwoSegment()
            }
        }
    }

    private fun dispatchNextDirectTwoSegment() {
        if (directTwoDisplayId == Display.INVALID_DISPLAY || !directTwoActive) {
            resetDirectTwoState()
            return
        }

        val willContinue = !directTwoEndRequested
        val duration = if (willContinue) PINCH_SEGMENT_MS else FINAL_RELEASE_MS
        val nx1 = directTwoTargetX1
        val ny1 = directTwoTargetY1
        val nx2 = directTwoTargetX2
        val ny2 = directTwoTargetY2

        val p1 = Path().apply {
            moveTo(directTwoCurrX1, directTwoCurrY1)
            if (nx1 != directTwoCurrX1 || ny1 != directTwoCurrY1) lineTo(nx1, ny1)
        }
        val p2 = Path().apply {
            moveTo(directTwoCurrX2, directTwoCurrY2)
            if (nx2 != directTwoCurrX2 || ny2 != directTwoCurrY2) lineTo(nx2, ny2)
        }

        val nextS1: GestureDescription.StrokeDescription
        val nextS2: GestureDescription.StrokeDescription
        try {
            val prevS1 = directTwoStroke1
            val prevS2 = directTwoStroke2
            if (prevS1 == null || prevS2 == null) {
                nextS1 = GestureDescription.StrokeDescription(p1, 0L, duration, willContinue)
                nextS2 = GestureDescription.StrokeDescription(p2, 0L, duration, willContinue)
            } else {
                nextS1 = prevS1.continueStroke(p1, 0L, duration, willContinue)
                nextS2 = prevS2.continueStroke(p2, 0L, duration, willContinue)
            }
        } catch (_: Throwable) {
            resetDirectTwoState()
            return
        }

        directTwoCurrX1 = nx1
        directTwoCurrY1 = ny1
        directTwoCurrX2 = nx2
        directTwoCurrY2 = ny2
        directTwoStroke1 = nextS1
        directTwoStroke2 = nextS2
        directTwoInFlight = true

        val sessionId = directTwoSessionId
        val gesture = GestureDescription.Builder()
            .setDisplayId(directTwoDisplayId)
            .addStroke(nextS1)
            .addStroke(nextS2)
            .build()

        val accepted = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (sessionId != directTwoSessionId) return
                    directTwoInFlight = false
                    if (!willContinue || !directTwoActive) {
                        resetDirectTwoState()
                    } else {
                        dispatchNextDirectTwoSegment()
                    }
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (sessionId != directTwoSessionId) return
                    resetDirectTwoState()
                }
            },
            null
        )

        if (!accepted) {
            resetDirectTwoState()
        }
    }

    private fun resetDirectTwoState() {
        directTwoSessionId++
        directTwoActive = false
        directTwoInFlight = false
        directTwoEndRequested = false
        directTwoStroke1 = null
        directTwoStroke2 = null
    }

    // ==================== 5. Live GPU Mirroring Loop (takeScreenshot) ====================

    private val mirrorRunnable = Runnable {
        captureNextMirrorFrame()
    }

    private val mirrorScreenshotCallback = object : TakeScreenshotCallback {
        override fun onSuccess(screenshot: ScreenshotResult) {
            mirrorInFlight = false
            val hwBuffer = screenshot.hardwareBuffer
            val colorSpace = screenshot.colorSpace
            val hwBitmap = try {
                Bitmap.wrapHardwareBuffer(hwBuffer, colorSpace)
            } finally {
                hwBuffer.close()
            }

            if (!mirroringActive) {
                hwBitmap?.recycle()
                return
            }

            val now = SystemClock.elapsedRealtime()
            if (hwBitmap != null) {
                mirrorFrameCount++
                val elapsed = now - mirrorFpsWindowStartMs
                if (elapsed >= 1000L) {
                    mirrorCurrentFps = ((mirrorFrameCount * 1000L) / elapsed).toInt()
                    mirrorFrameCount = 0
                    mirrorFpsWindowStartMs = now
                }
                // Adaptive frame rate: smooth ~20fps while interacting, back off to ~10fps when idle >2.5s
                val isRecentlyActive = (now - lastMirrorInteractionMs) <= 2500L
                val minTargetInterval = if (isRecentlyActive) 40L else 100L
                if (mirrorIntervalMs > minTargetInterval) {
                    mirrorIntervalMs = (mirrorIntervalMs - 5L).coerceAtLeast(minTargetInterval)
                } else if (!isRecentlyActive && mirrorIntervalMs < minTargetInterval) {
                    mirrorIntervalMs = (mirrorIntervalMs + 10L).coerceAtMost(minTargetInterval)
                }
                mirrorFrameCallback?.invoke(hwBitmap, mirrorCurrentFps)
            }

            if (mirroringActive) {
                mainHandler.postDelayed(mirrorRunnable, mirrorIntervalMs)
            }
        }

        override fun onFailure(errorCode: Int) {
            mirrorInFlight = false
            if (!mirroringActive) return
            val nextDelay = if (errorCode == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
                mirrorIntervalMs = (mirrorIntervalMs + 35L).coerceAtMost(360L)
                mirrorIntervalMs
            } else {
                350L
            }
            mainHandler.postDelayed(mirrorRunnable, nextDelay)
        }
    }

    fun startMirroring(onFrame: (Bitmap, Int) -> Unit) {
        runOnMain {
            mirrorFrameCallback = onFrame
            lastMirrorInteractionMs = SystemClock.elapsedRealtime()
            if (mirroringActive) return@runOnMain
            mirroringActive = true
            mirrorInFlight = false
            mirrorIntervalMs = 45L
            mirrorFrameCount = 0
            mirrorCurrentFps = 0
            mirrorFpsWindowStartMs = SystemClock.elapsedRealtime()
            TouchpadLogger.log("开启同屏直控画面流")
            captureNextMirrorFrame()
        }
    }

    fun stopMirroring() {
        runOnMain { stopMirroringNow() }
    }

    private fun stopMirroringNow() {
        if (!mirroringActive && mirrorFrameCallback == null) return
        mirroringActive = false
        mirrorInFlight = false
        mirrorFrameCallback = null
        mainHandler.removeCallbacks(mirrorRunnable)
        TouchpadLogger.log("已停止同屏直控画面流")
    }

    private fun captureNextMirrorFrame() {
        if (!mirroringActive || mirrorInFlight) return
        val target = targetDisplayInfo
        if (target == null) {
            mainHandler.postDelayed(mirrorRunnable, 500L)
            return
        }

        mirrorInFlight = true
        takeScreenshot(
            target.displayId,
            mainExecutor,
            mirrorScreenshotCallback
        )
    }
}
