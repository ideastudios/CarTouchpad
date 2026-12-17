package com.carassistant.touchpad

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow

class TouchpadView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    interface Listener {
        fun onTouchDown() {}
        fun onMoveCursor(dx: Float, dy: Float)
        fun onSingleTap()
        fun onDragStart()
        fun onDragMove(dx: Float, dy: Float)
        fun onDragEnd()
        fun onAirDragStart() {}
        fun onAirDragEnd() {}
        fun onPinchStart()
        fun onPinchDelta(deltaRadius: Float)
        fun onPinchEnd()
        fun onGestureHintChanged(hint: String)
    }

    private enum class State {
        IDLE,
        SINGLE,
        AIR_HOLD_DRAG,
        TWO_UNDECIDED,
        TWO_DRAG,
        TWO_PINCH,
        COOLDOWN_AFTER_MULTI
    }

    var listener: Listener? = null

    private var carDisplayWidth: Int = 1920
    private var carDisplayHeight: Int = 1080
    var naturalScroll: Boolean = true
    var hapticEnabled: Boolean = true
    var airMouseActive: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (!value) {
                cancelAirHoldDragIfNeeded()
            }
            if (state == State.IDLE) {
                updateHint(idleHint())
            }
        }

    private val airHoldDragTimeoutMs = 260L
    private val airHoldDragCancelSlopMm = 6.0f
    private val airHoldDragRunnable = Runnable {
        if (airMouseActive && state == State.SINGLE && !singleMovedTooFar) {
            state = State.AIR_HOLD_DRAG
            triggerHaptic(HapticFeedbackConstants.LONG_PRESS)
            listener?.onAirDragStart()
            updateHint(context.getString(R.string.hint_air_mouse_dragging))
        }
    }

    private fun cancelAirHoldDragIfNeeded() {
        removeCallbacks(airHoldDragRunnable)
        if (state == State.AIR_HOLD_DRAG) {
            listener?.onAirDragEnd()
            state = State.IDLE
        }
    }

    fun resetGestureState() {
        removeCallbacks(airHoldDragRunnable)
        when (state) {
            State.AIR_HOLD_DRAG -> listener?.onAirDragEnd()
            State.TWO_DRAG -> listener?.onDragEnd()
            State.TWO_PINCH -> listener?.onPinchEnd()
            else -> Unit
        }
        state = State.IDLE
        activePointerId = MotionEvent.INVALID_POINTER_ID
        updateHint(idleHint())
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(airHoldDragRunnable)
        super.onDetachedFromWindow()
    }

    private var state: State = State.IDLE
    private var activePointerId: Int = MotionEvent.INVALID_POINTER_ID

    // Physical DPI for hardware-adaptive Mac-style pointer acceleration
    private val pxPerMmX: Float = (resources.displayMetrics.xdpi.coerceIn(120f, 800f)) / 25.4f
    private val pxPerMmY: Float = (resources.displayMetrics.ydpi.coerceIn(120f, 800f)) / 25.4f

    // Single-finger tracking
    private var singleDownX = 0f
    private var singleDownY = 0f
    private var singleLastX = 0f
    private var singleLastY = 0f
    private var singleDownTimeMs = 0L
    private var singleLastTimeMs = 0L
    private var singleMovedTooFar = false
    private var smoothedSpeedMmPerSec = 0f

    // Two-finger tracking
    private var twoInitMidX = 0f
    private var twoInitMidY = 0f
    private var twoInitSpan = 0f
    private var twoLastMidX = 0f
    private var twoLastMidY = 0f
    private var twoLastSpan = 0f

    // Thresholds in physical millimeters (consistent across all phone densities)
    private val tapSlopMm = 2.4f
    private val twoFingerDisambiguateMm = 3.2f
    private val tapTimeoutMs = 260L
    private val multiTouchGraceMs = 45L

    private fun idleHint(): String = context.getString(
        if (airMouseActive) R.string.hint_air_mouse_idle else R.string.hint_touchpad_idle
    )

    private var currentHint: String = context.getString(R.string.hint_touchpad_idle)

    private val density = resources.displayMetrics.density
    private val surfaceRect = RectF()
    private val cornerRadiusPx = 20f * density
    private var gridDotPoints: FloatArray = FloatArray(0)
    private var tempOutDx = 0f
    private var tempOutDy = 0f

    private val surfacePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.bg_touchpad)
        style = Paint.Style.FILL
    }

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.border_subtle)
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
    }

    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.text_hint)
        textSize = 12f * density
        textAlign = Paint.Align.CENTER
    }

    private val gridDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.touchpad_grid_dot)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 2.5f * density
    }

    fun setTargetDisplaySize(width: Int, height: Int) {
        if (width > 0 && height > 0) {
            carDisplayWidth = width
            carDisplayHeight = height
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val inset = borderPaint.strokeWidth
        surfaceRect.set(inset, inset, w - inset, h - inset)
        rebuildGridDotPoints(w, h)
    }

    private fun rebuildGridDotPoints(w: Int, h: Int) {
        val spacing = 28f * density
        val padX = 24f * density
        val padTop = 24f * density
        val padBottom = 44f * density
        val usableW = w - padX * 2f
        val usableH = h - padTop - padBottom
        if (usableW <= 0f || usableH <= 0f || spacing <= 0f) {
            gridDotPoints = FloatArray(0)
            return
        }
        val cols = (usableW / spacing).toInt() + 1
        val rows = (usableH / spacing).toInt() + 1
        val pts = FloatArray(cols * rows * 2)
        var idx = 0
        var y = padTop
        while (y < h - padBottom) {
            var x = padX
            while (x < w - padX) {
                if (idx + 1 < pts.size) {
                    pts[idx++] = x
                    pts[idx++] = y
                }
                x += spacing
            }
            y += spacing
        }
        gridDotPoints = if (idx == pts.size) pts else pts.copyOf(idx)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRoundRect(surfaceRect, cornerRadiusPx, cornerRadiusPx, surfacePaint)

        // Single batched drawPoints call instead of ~300 individual drawCircle calls
        if (gridDotPoints.isNotEmpty()) {
            canvas.drawPoints(gridDotPoints, gridDotPaint)
        }

        canvas.drawRoundRect(surfaceRect, cornerRadiusPx, cornerRadiusPx, borderPaint)
        canvas.drawText(currentHint, width / 2f, height - 20f * density, hintPaint)
    }

    private fun updateHint(text: String) {
        if (currentHint != text) {
            currentHint = text
            invalidate()
            listener?.onGestureHintChanged(text)
        }
    }

    private fun triggerHaptic(constant: Int) {
        if (hapticEnabled) {
            performHapticFeedback(constant)
        }
    }

    /**
     * Mac-style hardware-adaptive pointer acceleration:
     * - Converts phone pixel delta into real physical millimeters (independent of phone resolution/DPI).
     * - Scales smoothly to the car display resolution (1920x1080, 1280x720, etc.).
     * - Slow finger movement => pinpoint precision; brisk flick => effortless full-screen traversal.
     */
    private fun computeAdaptiveCursorDelta(dxPx: Float, dyPx: Float, dtMs: Long) {
        val dxMm = dxPx / pxPerMmX
        val dyMm = dyPx / pxPerMmY
        val distMm = hypot(dxMm, dyMm)
        val dtSec = (dtMs.coerceIn(4L, 80L)) / 1000f
        val instantSpeedMmPerSec = distMm / dtSec

        smoothedSpeedMmPerSec = 0.6f * smoothedSpeedMmPerSec + 0.4f * instantSpeedMmPerSec

        val carLongEdge = max(carDisplayWidth, carDisplayHeight).toFloat()
        // At 1920px car screen: ~13.2 px/mm at slow precision speed.
        val basePxPerMm = carLongEdge / 145f
        val normalizedSpeed = (smoothedSpeedMmPerSec / 165f).coerceIn(0f, 2.8f)
        val accelMultiplier = 1.0f + 1.95f * normalizedSpeed.pow(1.25f)
        val effectivePxPerMm = basePxPerMm * accelMultiplier

        tempOutDx = dxMm * effectivePxPerMm
        tempOutDy = dyMm * effectivePxPerMm
    }

    private fun computeAdaptiveDragDelta(dxPx: Float, dyPx: Float) {
        val dxMm = dxPx / pxPerMmX
        val dyMm = dyPx / pxPerMmY
        val carLongEdge = max(carDisplayWidth, carDisplayHeight).toFloat()
        val dragPxPerMm = carLongEdge / 92f
        val sign = if (naturalScroll) 1f else -1f
        tempOutDx = dxMm * dragPxPerMm * sign
        tempOutDy = dyMm * dragPxPerMm * sign
    }

    private fun computeAdaptivePinchDelta(deltaSpanPx: Float): Float {
        val avgPxPerMm = (pxPerMmX + pxPerMmY) / 2f
        val deltaMm = deltaSpanPx / avgPxPerMm
        val carShortEdge = minOf(carDisplayWidth, carDisplayHeight).toFloat()
        val pinchPxPerMm = carShortEdge / 95f
        return deltaMm * pinchPxPerMm
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                listener?.onTouchDown()
                state = State.SINGLE
                activePointerId = event.getPointerId(0)
                singleDownX = event.x
                singleDownY = event.y
                singleLastX = event.x
                singleLastY = event.y
                singleDownTimeMs = event.eventTime
                singleLastTimeMs = event.eventTime
                singleMovedTooFar = false
                smoothedSpeedMmPerSec = 0f
                removeCallbacks(airHoldDragRunnable)
                if (airMouseActive) {
                    postDelayed(airHoldDragRunnable, airHoldDragTimeoutMs)
                    updateHint(context.getString(R.string.hint_air_mouse_down))
                } else {
                    updateHint(context.getString(R.string.hint_single_finger))
                }
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                removeCallbacks(airHoldDragRunnable)
                if (state == State.AIR_HOLD_DRAG) {
                    listener?.onAirDragEnd()
                    state = State.SINGLE
                }
                // Immediately freeze cursor on any multi-touch!
                if (event.pointerCount == 2 && (state == State.SINGLE || state == State.IDLE)) {
                    state = State.TWO_UNDECIDED
                    val midX = (event.getX(0) + event.getX(1)) / 2f
                    val midY = (event.getY(0) + event.getY(1)) / 2f
                    val span = hypot(event.getX(1) - event.getX(0), event.getY(1) - event.getY(0))
                    twoInitMidX = midX
                    twoInitMidY = midY
                    twoInitSpan = span
                    twoLastMidX = midX
                    twoLastMidY = midY
                    twoLastSpan = span
                    updateHint(context.getString(R.string.hint_two_finger))
                } else if (event.pointerCount > 2) {
                    // 3+ fingers: cleanly end any active 2-finger gesture & lock cursor until lift.
                    if (state == State.TWO_DRAG) listener?.onDragEnd()
                    if (state == State.TWO_PINCH) listener?.onPinchEnd()
                    state = State.COOLDOWN_AFTER_MULTI
                }
            }

            MotionEvent.ACTION_MOVE -> {
                when (state) {
                    State.SINGLE -> {
                        if (event.pointerCount > 1) return true
                        val idx = event.findPointerIndex(activePointerId)
                        if (idx >= 0) {
                            val x = event.getX(idx)
                            val y = event.getY(idx)
                            val dx = x - singleLastX
                            val dy = y - singleLastY
                            val dt = event.eventTime - singleLastTimeMs
                            singleLastX = x
                            singleLastY = y
                            singleLastTimeMs = event.eventTime

                            if (!singleMovedTooFar) {
                                val totalMm = hypot((x - singleDownX) / pxPerMmX, (y - singleDownY) / pxPerMmY)
                                // Brief grace window prevents micro-drift right before a 2nd finger lands.
                                val elapsed = event.eventTime - singleDownTimeMs
                                val effectiveSlop = if (airMouseActive) airHoldDragCancelSlopMm else tapSlopMm
                                if (totalMm > effectiveSlop && (elapsed >= multiTouchGraceMs || totalMm > effectiveSlop * 2.2f)) {
                                    singleMovedTooFar = true
                                    removeCallbacks(airHoldDragRunnable)
                                }
                            }
                            if (singleMovedTooFar && (dx != 0f || dy != 0f)) {
                                computeAdaptiveCursorDelta(dx, dy, dt)
                                listener?.onMoveCursor(tempOutDx, tempOutDy)
                            }
                        }
                    }

                    State.TWO_UNDECIDED -> {
                        if (event.pointerCount >= 2) {
                            val midX = (event.getX(0) + event.getX(1)) / 2f
                            val midY = (event.getY(0) + event.getY(1)) / 2f
                            val span = hypot(event.getX(1) - event.getX(0), event.getY(1) - event.getY(0))

                            val avgPxPerMm = (pxPerMmX + pxPerMmY) / 2f
                            val midMoveMm = hypot((midX - twoInitMidX) / pxPerMmX, (midY - twoInitMidY) / pxPerMmY)
                            val spanDeltaMm = abs(span - twoInitSpan) / avgPxPerMm

                            if (midMoveMm > twoFingerDisambiguateMm || spanDeltaMm > twoFingerDisambiguateMm) {
                                if (spanDeltaMm > midMoveMm * 1.15f) {
                                    state = State.TWO_PINCH
                                    triggerHaptic(HapticFeedbackConstants.CLOCK_TICK)
                                    updateHint(context.getString(R.string.hint_two_finger_pinch))
                                    listener?.onPinchStart()
                                    val initDelta = computeAdaptivePinchDelta(span - twoInitSpan)
                                    if (initDelta != 0f) listener?.onPinchDelta(initDelta)
                                } else {
                                    state = State.TWO_DRAG
                                    triggerHaptic(HapticFeedbackConstants.CLOCK_TICK)
                                    updateHint(context.getString(R.string.hint_two_finger_drag))
                                    listener?.onDragStart()
                                    computeAdaptiveDragDelta(midX - twoInitMidX, midY - twoInitMidY)
                                    if (tempOutDx != 0f || tempOutDy != 0f) listener?.onDragMove(tempOutDx, tempOutDy)
                                }
                                twoLastMidX = midX
                                twoLastMidY = midY
                                twoLastSpan = span
                            }
                        }
                    }

                    State.TWO_DRAG -> {
                        if (event.pointerCount >= 2) {
                            val midX = (event.getX(0) + event.getX(1)) / 2f
                            val midY = (event.getY(0) + event.getY(1)) / 2f
                            computeAdaptiveDragDelta(midX - twoLastMidX, midY - twoLastMidY)
                            twoLastMidX = midX
                            twoLastMidY = midY
                            if (tempOutDx != 0f || tempOutDy != 0f) {
                                listener?.onDragMove(tempOutDx, tempOutDy)
                            }
                        }
                    }

                    State.TWO_PINCH -> {
                        if (event.pointerCount >= 2) {
                            val span = hypot(event.getX(1) - event.getX(0), event.getY(1) - event.getY(0))
                            val delta = computeAdaptivePinchDelta(span - twoLastSpan)
                            twoLastSpan = span
                            if (delta != 0f) {
                                listener?.onPinchDelta(delta)
                            }
                        }
                    }

                    State.AIR_HOLD_DRAG -> Unit

                    State.IDLE, State.COOLDOWN_AFTER_MULTI -> Unit
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                if (state == State.TWO_DRAG) {
                    listener?.onDragEnd()
                    state = State.COOLDOWN_AFTER_MULTI
                    updateHint(idleHint())
                } else if (state == State.TWO_PINCH) {
                    listener?.onPinchEnd()
                    state = State.COOLDOWN_AFTER_MULTI
                    updateHint(idleHint())
                } else if (state == State.TWO_UNDECIDED) {
                    state = State.COOLDOWN_AFTER_MULTI
                    updateHint(idleHint())
                }
            }

            MotionEvent.ACTION_UP -> {
                removeCallbacks(airHoldDragRunnable)
                if (state == State.AIR_HOLD_DRAG) {
                    listener?.onAirDragEnd()
                } else if (state == State.SINGLE) {
                    val elapsed = event.eventTime - singleDownTimeMs
                    if (!singleMovedTooFar && elapsed <= tapTimeoutMs) {
                        triggerHaptic(HapticFeedbackConstants.KEYBOARD_TAP)
                        listener?.onSingleTap()
                    }
                } else if (state == State.TWO_DRAG) {
                    listener?.onDragEnd()
                } else if (state == State.TWO_PINCH) {
                    listener?.onPinchEnd()
                }
                state = State.IDLE
                activePointerId = MotionEvent.INVALID_POINTER_ID
                updateHint(idleHint())
            }

            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(airHoldDragRunnable)
                if (state == State.AIR_HOLD_DRAG) {
                    listener?.onAirDragEnd()
                } else if (state == State.TWO_DRAG) {
                    listener?.onDragEnd()
                } else if (state == State.TWO_PINCH) {
                    listener?.onPinchEnd()
                }
                state = State.IDLE
                activePointerId = MotionEvent.INVALID_POINTER_ID
                updateHint(idleHint())
            }
        }
        return true
    }
}
