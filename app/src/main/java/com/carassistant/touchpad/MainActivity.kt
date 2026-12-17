package com.carassistant.touchpad

import android.Manifest
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

class MainActivity : AppCompatActivity() {

    private lateinit var mainContent: LinearLayout
    private lateinit var topBar: LinearLayout
    private lateinit var viewStatusDot: View
    private lateinit var tvStatusShort: TextView
    private lateinit var tabTouchpad: TextView
    private lateinit var tabMirror: TextView
    private lateinit var surfaceHost: FrameLayout
    private lateinit var touchpadView: TouchpadView
    private var mirrorControlView: MirrorControlView? = null
    private lateinit var touchpadBottomBar: LinearLayout
    private lateinit var mirrorPortraitBar: LinearLayout
    private lateinit var inputBar: LinearLayout
    private lateinit var etCarInput: EditText
    private lateinit var floatingLandscapeControls: LinearLayout
    private lateinit var btnFloatInput: ImageView
    private lateinit var btnAirMouse: LinearLayout
    private lateinit var ivAirMouse: ImageView
    private lateinit var tvAirMouse: TextView

    private lateinit var airMouseController: AirMouseController
    private var isAirMouseEnabled: Boolean = false
    private var isAirMouseDragging: Boolean = false
    private var airDragMovedDistPx: Float = 0f
    private var isMirrorMode: Boolean = false
    private var isNaturalScroll: Boolean = true
    private var currentMirrorFps: Int = 0
    private var isForeground: Boolean = false

    private val reclaimImeRunnable = Runnable { reclaimPhoneIme() }
    private val airTapFallbackRunnable = Runnable {
        CarTouchpadAccessibilityService.instance?.dispatchTapAtCursor(50L)
    }

    private val serviceStateListener: () -> Unit = {
        if (!isFinishing && !isDestroyed) {
            updateStatusUi()
            syncTargetDisplaySize()
            if (isMirrorMode && isForeground && CarTouchpadAccessibilityService.instance != null) {
                startMirrorModeStream()
            }
        }
    }

    // Unified across Touchpad, Portrait Mirror, and Landscape Mirror:
    // When triggered by phone tap on a car search box, auto-pop phone input & IME
    // (stealing IME focus from the car display to automatically close the car-side keyboard).
    private val carInputFocusListener: (String) -> Unit = { existingText ->
        if (!isFinishing && !isDestroyed && isForeground && AppPreferences.isAutoPopupIme(this)) {
            showCarInputBar(existingText)
        }
    }

    companion object {
        private const val STATE_MIRROR_MODE = "state_mirror_mode"
        private const val STATE_AIR_MOUSE_ENABLED = "state_air_mouse_enabled"
        private var notificationPermissionRequestedInSession = false
    }

    private val requestNotificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        TouchpadLogger.log("通知权限授权结果: granted=$granted")
        if (granted) {
            CarKeepAliveService.syncState(this)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        setContentView(R.layout.activity_main)

        mainContent = findViewById(R.id.mainContent)
        topBar = findViewById(R.id.topBar)
        viewStatusDot = findViewById(R.id.viewStatusDot)
        tvStatusShort = findViewById(R.id.tvStatusShort)
        tabTouchpad = findViewById(R.id.tabTouchpad)
        tabMirror = findViewById(R.id.tabMirror)
        surfaceHost = findViewById(R.id.surfaceHost)
        touchpadView = findViewById(R.id.touchpadView)
        touchpadBottomBar = findViewById(R.id.touchpadBottomBar)
        mirrorPortraitBar = findViewById(R.id.mirrorPortraitBar)
        inputBar = findViewById(R.id.inputBar)
        etCarInput = findViewById(R.id.etCarInput)
        floatingLandscapeControls = findViewById(R.id.floatingLandscapeControls)
        btnFloatInput = findViewById(R.id.btnFloatInput)
        btnAirMouse = findViewById(R.id.btnAirMouse)
        ivAirMouse = findViewById(R.id.ivAirMouse)
        tvAirMouse = findViewById(R.id.tvAirMouse)

        if (savedInstanceState != null) {
            isMirrorMode = savedInstanceState.getBoolean(STATE_MIRROR_MODE, false)
            isAirMouseEnabled = savedInstanceState.getBoolean(STATE_AIR_MOUSE_ENABLED, false)
        }

        airMouseController = AirMouseController(this) { dx, dy ->
            val service = CarTouchpadAccessibilityService.instance ?: return@AirMouseController
            if (isAirMouseDragging) {
                airDragMovedDistPx += kotlin.math.hypot(dx, dy)
                val sign = if (isNaturalScroll) 1f else -1f
                service.updateDragBy(dx * sign, dy * sign)
            } else {
                service.moveCursorBy(dx, dy)
            }
        }

        setupWindowInsets()
        setupNavigation()
        setupBackNavigation()
        setupInputBar()
        setupTouchpadListener()

        CarTouchpadAccessibilityService.addStateListener(serviceStateListener)
        CarTouchpadAccessibilityService.addCarInputFocusListener(carInputFocusListener)

        applyUserPreferences()
        CarKeepAliveService.markAppOpened(this)
        refreshDisplaysSilently()
        handleIntent(intent)
        applyLayoutForModeAndOrientation()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.getBooleanExtra("mirror_mode", false) == true && !isMirrorMode) {
            setMirrorMode(true)
        }
        if (intent?.getBooleanExtra("landscape", false) == true && isMirrorMode) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    override fun onResume() {
        super.onResume()
        isForeground = true
        applyUserPreferences()
        updateStatusUi()
        syncTargetDisplaySize()
        applyLayoutForModeAndOrientation()
        if (isMirrorMode) {
            startMirrorModeStream()
        }
        syncAirMouseState()
        CarKeepAliveService.markAppOpened(this)
        requestNotificationPermissionIfNeeded()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (notificationPermissionRequestedInSession) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            notificationPermissionRequestedInSession = true
            requestNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_MIRROR_MODE, isMirrorMode)
        outState.putBoolean(STATE_AIR_MOUSE_ENABLED, isAirMouseEnabled)
    }

    override fun onPause() {
        super.onPause()
        isForeground = false
        etCarInput.removeCallbacks(reclaimImeRunnable)
        touchpadView.removeCallbacks(airTapFallbackRunnable)
        touchpadView.resetGestureState()
        if (isAirMouseDragging) {
            isAirMouseDragging = false
            airDragMovedDistPx = 0f
            CarTouchpadAccessibilityService.instance?.endDrag()
        }
        airMouseController.stop()
        if (isMirrorMode) {
            CarTouchpadAccessibilityService.instance?.stopMirroring()
            detachMirrorControlView()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        airMouseController.stop()
        etCarInput.removeCallbacks(reclaimImeRunnable)
        touchpadView.removeCallbacks(airTapFallbackRunnable)
        CarTouchpadAccessibilityService.instance?.stopMirroring()
        detachMirrorControlView()
        if (!isChangingConfigurations) {
            CarTouchpadAccessibilityService.instance?.setCursorVisible(true)
            if (isFinishing) {
                CarKeepAliveService.markAppClosed(this)
            }
        }
        CarTouchpadAccessibilityService.removeStateListener(serviceStateListener)
        CarTouchpadAccessibilityService.removeCarInputFocusListener(carInputFocusListener)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && inputBar.visibility == View.VISIBLE) {
            etCarInput.requestFocus()
            val imm = getSystemService(InputMethodManager::class.java)
            imm?.showSoftInput(etCarInput, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyLayoutForModeAndOrientation()
    }

    private fun isLandscapeNow(): Boolean =
        resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private fun isImmersiveLandscapeMirror(): Boolean = isMirrorMode && isLandscapeNow()

    private fun setupWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(mainContent) { view, insets ->
            if (isImmersiveLandscapeMirror()) {
                // Keep 0 padding when viewing full-bleed landscape mirror; add ONLY IME bottom inset while typing!
                val imeBottom = if (inputBar.visibility == View.VISIBLE) {
                    insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
                } else {
                    0
                }
                view.setPadding(0, 0, 0, imeBottom)
            } else {
                val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
                view.setPadding(sysBars.left, sysBars.top, sysBars.right, sysBars.bottom)
            }
            insets
        }
    }

    private fun applyUserPreferences() {
        if (AppPreferences.isKeepScreenOn(this)) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        isNaturalScroll = AppPreferences.isNaturalScroll(this)
        val haptic = AppPreferences.isHapticEnabled(this)
        touchpadView.naturalScroll = isNaturalScroll
        touchpadView.hapticEnabled = haptic
        mirrorControlView?.hapticEnabled = haptic
        airMouseController.setSensitivityLevel(AppPreferences.getAirMouseSensitivity(this))
    }

    private fun setupNavigation() {
        findViewById<LinearLayout>(R.id.statusPill).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        findViewById<View>(R.id.btnSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        tabTouchpad.setOnClickListener {
            if (isMirrorMode) setMirrorMode(false)
        }

        tabMirror.setOnClickListener {
            if (!isMirrorMode) setMirrorMode(true)
        }

        btnAirMouse.setOnClickListener {
            toggleAirMouse()
        }

        findViewById<View>(R.id.btnInputText).setOnClickListener {
            if (isMirrorMode) return@setOnClickListener
            toggleCarInputBar()
        }

        findViewById<View>(R.id.btnRecenter).setOnClickListener {
            CarTouchpadAccessibilityService.instance?.recenterCursor()
                ?: Toast.makeText(this, R.string.toast_enable_accessibility, Toast.LENGTH_SHORT).show()
        }

        findViewById<View>(R.id.btnEnterLandscape).setOnClickListener {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }

        findViewById<View>(R.id.btnMirrorPortraitInputContainer).setOnClickListener {
            toggleCarInputBar()
        }

        btnFloatInput.setOnClickListener {
            toggleCarInputBar()
        }

        findViewById<TextView>(R.id.btnFloatPortrait).setOnClickListener {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }

        findViewById<TextView>(R.id.btnFloatTouchpad).setOnClickListener {
            setMirrorMode(false)
        }
    }

    private fun setMirrorMode(enabled: Boolean) {
        isMirrorMode = enabled
        if (enabled) {
            // Strictly close and disable phone IME input when entering Direct Mirror Mode.
            hideCarInputBar()
            ensureMirrorControlView()
            startMirrorModeStream()
        } else {
            CarTouchpadAccessibilityService.instance?.stopMirroring()
            CarTouchpadAccessibilityService.instance?.setCursorVisible(true)
            detachMirrorControlView()
            currentMirrorFps = 0
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        applyLayoutForModeAndOrientation()
        syncAirMouseState()
        updateStatusUi()
    }

    private fun toggleAirMouse() {
        if (!airMouseController.isSupported) {
            Toast.makeText(this, R.string.toast_no_gyroscope, Toast.LENGTH_SHORT).show()
            return
        }
        if (CarTouchpadAccessibilityService.instance == null) {
            Toast.makeText(this, R.string.toast_enable_accessibility, Toast.LENGTH_SHORT).show()
            return
        }
        isAirMouseEnabled = !isAirMouseEnabled
        if (AppPreferences.isHapticEnabled(this)) {
            btnAirMouse.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
        }
        syncAirMouseState()
    }

    private fun syncAirMouseState() {
        val shouldRun = isAirMouseEnabled && isForeground && !isMirrorMode
        if (shouldRun) {
            if (!airMouseController.start()) {
                isAirMouseEnabled = false
            }
        } else {
            if (isAirMouseDragging) {
                isAirMouseDragging = false
                CarTouchpadAccessibilityService.instance?.endDrag()
            }
            airMouseController.stop()
        }
        touchpadView.airMouseActive = isAirMouseEnabled && !isMirrorMode
        updateAirMouseButtonUi()
    }

    private fun updateAirMouseButtonUi() {
        if (isAirMouseEnabled) {
            btnAirMouse.setBackgroundResource(R.drawable.bg_action_pill_active)
            ivAirMouse.setColorFilter(ContextCompat.getColor(this, R.color.accent_on_primary))
            tvAirMouse.setTextColor(ContextCompat.getColor(this, R.color.accent_on_primary))
            tvAirMouse.setText(R.string.action_air_mouse_on)
        } else {
            btnAirMouse.setBackgroundResource(R.drawable.bg_action_pill)
            ivAirMouse.setColorFilter(ContextCompat.getColor(this, R.color.accent_primary))
            tvAirMouse.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
            tvAirMouse.setText(R.string.action_air_mouse)
        }
    }

    private fun applyLayoutForModeAndOrientation() {
        val immersiveLandscape = isImmersiveLandscapeMirror()
        val controller = WindowInsetsControllerCompat(window, window.decorView)

        if (immersiveLandscape) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            topBar.visibility = View.GONE
            touchpadView.visibility = View.GONE
            touchpadBottomBar.visibility = View.GONE
            mirrorPortraitBar.visibility = View.GONE
            ensureMirrorControlView().visibility = View.VISIBLE
            floatingLandscapeControls.visibility = View.VISIBLE
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
            topBar.visibility = View.VISIBLE
            floatingLandscapeControls.visibility = View.GONE

            styleTab(tabTouchpad, !isMirrorMode)
            styleTab(tabMirror, isMirrorMode)

            if (isMirrorMode) {
                touchpadView.visibility = View.GONE
                touchpadBottomBar.visibility = View.GONE
                ensureMirrorControlView().visibility = View.VISIBLE
                mirrorPortraitBar.visibility = if (inputBar.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            } else {
                detachMirrorControlView()
                mirrorPortraitBar.visibility = View.GONE
                touchpadView.visibility = View.VISIBLE
                touchpadBottomBar.visibility = if (inputBar.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            }
        }
        ViewCompat.requestApplyInsets(mainContent)
    }

    private fun styleTab(tab: TextView, selected: Boolean) {
        if (selected) {
            tab.setBackgroundResource(R.drawable.bg_segmented_active)
            tab.setTextColor(ContextCompat.getColor(this, R.color.accent_on_primary))
            tab.paint.isFakeBoldText = true
        } else {
            tab.background = null
            tab.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
            tab.paint.isFakeBoldText = false
        }
        tab.invalidate()
    }

    private fun ensureMirrorControlView(): MirrorControlView {
        mirrorControlView?.let { return it }
        val view = MirrorControlView(this).apply {
            hapticEnabled = AppPreferences.isHapticEnabled(this@MainActivity)
            listener = mirrorControlListener
        }
        surfaceHost.addView(
            view,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        mirrorControlView = view
        return view
    }

    private fun detachMirrorControlView() {
        val view = mirrorControlView ?: return
        mirrorControlView = null
        view.listener = null
        view.clearFrame()
        surfaceHost.removeView(view)
    }

    private fun startMirrorModeStream() {
        val service = CarTouchpadAccessibilityService.instance ?: return
        val mirrorView = ensureMirrorControlView()
        service.setCursorVisible(false)
        service.startMirroring { bitmap, fps ->
            if (!isMirrorMode || !isForeground) {
                if (!bitmap.isRecycled) bitmap.recycle()
                return@startMirroring
            }
            mirrorView.updateFrame(bitmap)
            if (currentMirrorFps != fps) {
                currentMirrorFps = fps
                updateStatusUi()
            }
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isImmersiveLandscapeMirror()) {
                    if (inputBar.visibility == View.VISIBLE) {
                        hideCarInputBar()
                    }
                    requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                } else {
                    moveTaskToBack(true)
                }
            }
        })
    }

    private fun setupInputBar() {
        findViewById<Button>(R.id.btnSendInput).setOnClickListener {
            submitCompleteTextToCar(triggerSearch = false)
        }

        findViewById<View>(R.id.btnCloseInput).setOnClickListener {
            hideCarInputBar()
        }

        etCarInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                submitCompleteTextToCar(triggerSearch = true)
                true
            } else {
                false
            }
        }
    }

    private fun submitCompleteTextToCar(triggerSearch: Boolean) {
        val text = etCarInput.text?.toString() ?: ""
        val service = CarTouchpadAccessibilityService.instance
        if (service == null) {
            Toast.makeText(this, R.string.toast_enable_accessibility, Toast.LENGTH_SHORT).show()
            return
        }
        hideCarInputBar()
        val ok = service.injectTextToCarInput(text, triggerEnter = false)
        if (ok) {
            if (triggerSearch) {
                service.triggerCarSearchAction()
            }
        } else {
            Toast.makeText(this, R.string.toast_no_car_input_found, Toast.LENGTH_SHORT).show()
        }
    }

    private fun toggleCarInputBar() {
        if (inputBar.visibility == View.VISIBLE) {
            hideCarInputBar()
        } else {
            val existing = CarTouchpadAccessibilityService.instance?.getCurrentCarInputText() ?: ""
            showCarInputBar(existing)
        }
    }

    private fun showCarInputBar(prefill: String) {
        val wasVisible = inputBar.visibility == View.VISIBLE
        touchpadBottomBar.visibility = View.GONE
        mirrorPortraitBar.visibility = View.GONE
        inputBar.visibility = View.VISIBLE

        if (!wasVisible) {
            val carText = prefill.ifEmpty {
                CarTouchpadAccessibilityService.instance?.getCurrentCarInputText() ?: ""
            }
            etCarInput.setText(carText)
            etCarInput.setSelection(carText.length)
        }

        ViewCompat.requestApplyInsets(mainContent)
        // Force IME re-bind via tapping etCarInput on Display #0 when window focus is on the car display.
        etCarInput.removeCallbacks(reclaimImeRunnable)
        reclaimPhoneIme()
        etCarInput.postDelayed(reclaimImeRunnable, 160L)
        etCarInput.postDelayed(reclaimImeRunnable, 400L)
    }

    private fun reclaimPhoneIme() {
        if (inputBar.visibility != View.VISIBLE || !isForeground) return
        if (!hasWindowFocus()) {
            val loc = IntArray(2)
            etCarInput.getLocationOnScreen(loc)
            val cx = loc[0] + etCarInput.width / 2f
            val cy = loc[1] + etCarInput.height / 2f
            if (etCarInput.width > 0 && etCarInput.height > 0) {
                CarTouchpadAccessibilityService.instance?.tapPhoneDisplay(cx, cy)
            }
        }
        etCarInput.requestFocus()
        val imm = getSystemService(InputMethodManager::class.java)
        imm?.showSoftInput(etCarInput, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun hideCarInputBar() {
        etCarInput.removeCallbacks(reclaimImeRunnable)
        val imm = getSystemService(InputMethodManager::class.java)
        imm?.hideSoftInputFromWindow(etCarInput.windowToken, 0)
        etCarInput.clearFocus()
        inputBar.visibility = View.GONE
        applyLayoutForModeAndOrientation()
    }

    private fun setupTouchpadListener() {
        touchpadView.listener = object : TouchpadView.Listener {
            override fun onTouchDown() {
                if (airMouseController.isRunning) {
                    airMouseController.suppressBriefJolt(180L)
                }
            }

            override fun onMoveCursor(dx: Float, dy: Float) {
                CarTouchpadAccessibilityService.instance?.moveCursorBy(dx, dy)
            }

            override fun onSingleTap() {
                val service = CarTouchpadAccessibilityService.instance
                if (service == null) {
                    Toast.makeText(this@MainActivity, R.string.toast_enable_accessibility_top_right, Toast.LENGTH_SHORT).show()
                } else {
                    service.dispatchTapAtCursor(50L)
                }
            }

            override fun onDragStart() {
                CarTouchpadAccessibilityService.instance?.startDrag()
            }

            override fun onDragMove(dx: Float, dy: Float) {
                CarTouchpadAccessibilityService.instance?.updateDragBy(dx, dy)
            }

            override fun onDragEnd() {
                CarTouchpadAccessibilityService.instance?.endDrag()
            }

            override fun onAirDragStart() {
                isAirMouseDragging = true
                airDragMovedDistPx = 0f
                CarTouchpadAccessibilityService.instance?.startDrag(followCursor = true)
            }

            override fun onAirDragEnd() {
                if (isAirMouseDragging) {
                    val moved = airDragMovedDistPx
                    isAirMouseDragging = false
                    airDragMovedDistPx = 0f
                    val service = CarTouchpadAccessibilityService.instance
                    service?.endDrag()
                    // If the user barely moved the phone while holding (slow tap), treat it as a click
                    // instead of eating the tap!
                    if (moved < 24f) {
                        touchpadView.removeCallbacks(airTapFallbackRunnable)
                        touchpadView.postDelayed(airTapFallbackRunnable, 30L)
                    }
                }
            }

            override fun onPinchStart() {
                CarTouchpadAccessibilityService.instance?.startPinch()
            }

            override fun onPinchDelta(deltaRadius: Float) {
                CarTouchpadAccessibilityService.instance?.updatePinchBy(deltaRadius)
            }

            override fun onPinchEnd() {
                CarTouchpadAccessibilityService.instance?.endPinch()
            }

            override fun onGestureHintChanged(hint: String) = Unit
        }
    }

    private val mirrorControlListener = object : MirrorControlView.Listener {
        override fun onDirectTap(carX: Float, carY: Float, durationMs: Long) {
            val service = CarTouchpadAccessibilityService.instance
            if (service == null) {
                Toast.makeText(this@MainActivity, R.string.toast_enable_accessibility, Toast.LENGTH_SHORT).show()
            } else {
                service.dispatchTap(carX, carY, durationMs)
            }
        }

        override fun onDirectDragStart(startCarX: Float, startCarY: Float, currCarX: Float, currCarY: Float) {
            CarTouchpadAccessibilityService.instance?.startDirectDrag(startCarX, startCarY, currCarX, currCarY)
        }

        override fun onDirectDragMove(carX: Float, carY: Float) {
            CarTouchpadAccessibilityService.instance?.updateDirectDragTo(carX, carY)
        }

        override fun onDirectDragEnd() {
            CarTouchpadAccessibilityService.instance?.endDirectDrag()
        }

        override fun onDirectTwoStart(x1: Float, y1: Float, x2: Float, y2: Float) {
            CarTouchpadAccessibilityService.instance?.startDirectTwoFinger(x1, y1, x2, y2)
        }

        override fun onDirectTwoMove(x1: Float, y1: Float, x2: Float, y2: Float) {
            CarTouchpadAccessibilityService.instance?.updateDirectTwoFinger(x1, y1, x2, y2)
        }

        override fun onDirectTwoEnd() {
            CarTouchpadAccessibilityService.instance?.endDirectTwoFinger()
        }
    }

    private fun refreshDisplaysSilently() {
        CarTouchpadAccessibilityService.instance?.refreshTargetDisplay(recenter = false)
        syncTargetDisplaySize()
        updateStatusUi()
    }

    private fun syncTargetDisplaySize() {
        val target = CarTouchpadAccessibilityService.instance?.targetDisplayInfo
            ?: DisplayHelper.findTargetSecondaryDisplay(this)
        if (target != null) {
            touchpadView.setTargetDisplaySize(target.width, target.height)
            airMouseController.setTargetDisplaySize(target.width, target.height)
        }
    }

    private fun updateStatusUi() {
        val service = CarTouchpadAccessibilityService.instance
        val target = service?.targetDisplayInfo ?: DisplayHelper.findTargetSecondaryDisplay(this)

        val dotColorRes: Int
        val label: String
        when {
            service == null -> {
                dotColorRes = R.color.status_disconnected
                label = getString(R.string.status_unauthorized)
            }
            target == null -> {
                dotColorRes = R.color.status_waiting
                label = getString(R.string.status_waiting_car)
            }
            else -> {
                dotColorRes = R.color.status_connected
                label = if (isMirrorMode && currentMirrorFps > 0) {
                    getString(R.string.status_fps_format, currentMirrorFps)
                } else {
                    getString(R.string.status_connected)
                }
            }
        }

        val dotBg = viewStatusDot.background.mutate()
        if (dotBg is GradientDrawable) {
            dotBg.setColor(ContextCompat.getColor(this, dotColorRes))
        }
        tvStatusShort.text = label
    }
}
