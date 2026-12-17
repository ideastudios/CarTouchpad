package com.carassistant.touchpad

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot

class MirrorControlView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    interface Listener {
        fun onDirectTap(carX: Float, carY: Float, durationMs: Long = 50L)
        fun onDirectDragStart(startCarX: Float, startCarY: Float, currCarX: Float, currCarY: Float)
        fun onDirectDragMove(carX: Float, carY: Float)
        fun onDirectDragEnd()
        fun onDirectTwoStart(x1: Float, y1: Float, x2: Float, y2: Float)
        fun onDirectTwoMove(x1: Float, y1: Float, x2: Float, y2: Float)
        fun onDirectTwoEnd()
    }

    private enum class TouchMode {
        IDLE,
        SINGLE_DOWN,
        SINGLE_DRAG,
        TWO_FINGER,
        COOLDOWN
    }

    var listener: Listener? = null
    var hapticEnabled: Boolean = true

    private var currentBitmap: Bitmap? = null
    private var previousBitmap: Bitmap? = null
    private val recycleHandler = Handler(Looper.getMainLooper())
    private var carWidth: Int = 1920
    private var carHeight: Int = 1080
    private val displayRect = RectF()
    private val waitingFrameText: String = context.getString(R.string.mirror_waiting_frame)

    // Reusable mapped coordinate buffers (zero-allocation touch mapping)
    private var mappedX1 = 0f
    private var mappedY1 = 0f
    private var mappedX2 = 0f
    private var mappedY2 = 0f

    private var touchMode: TouchMode = TouchMode.IDLE
    private var activePointerId: Int = MotionEvent.INVALID_POINTER_ID
    private var downViewX = 0f
    private var downViewY = 0f
    private var downCarX = 0f
    private var downCarY = 0f
    private var downTimeMs = 0L

    private var feedbackViewX = -1f
    private var feedbackViewY = -1f

    private val density = resources.displayMetrics.density
    private val tapSlopPx = 8f * density
    private val tapTimeoutMs = 260L
    private val feedbackRadiusPx = 11f * density

    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val placeholderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#555555")
        textSize = 14f * density
        textAlign = Paint.Align.CENTER
    }
    private val touchFeedbackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(120, 255, 82, 82)
        style = Paint.Style.FILL
    }
    private val touchFeedbackRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(200, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }

    init {
        setBackgroundColor(Color.BLACK)
    }

    fun updateFrame(bitmap: Bitmap) {
        // N-2 deferred recycle: keep current + previous (N-1) alive so RenderThread is never
        // racing against a recycled HardwareBitmap, while capping live EGL textures to <= 2.
        val stale = previousBitmap
        previousBitmap = currentBitmap
        currentBitmap = bitmap
        if (stale != null && stale !== bitmap && stale !== previousBitmap && !stale.isRecycled) {
            scheduleSafeRecycle(stale)
        }
        if (bitmap.width > 0 && bitmap.height > 0) {
            if (carWidth != bitmap.width || carHeight != bitmap.height) {
                carWidth = bitmap.width
                carHeight = bitmap.height
                recomputeDisplayRect()
            }
        }
        invalidate()
    }

    fun clearFrame() {
        val b1 = currentBitmap
        val b2 = previousBitmap
        currentBitmap = null
        previousBitmap = null
        invalidate()
        if (b1 != null && !b1.isRecycled) scheduleSafeRecycle(b1)
        if (b2 != null && b2 !== b1 && !b2.isRecycled) scheduleSafeRecycle(b2)
    }

    private fun scheduleSafeRecycle(bitmap: Bitmap) {
        // Delay 64ms (~4 VSyncs at 60Hz) on the main looper so any in-flight RenderThread
        // draw command completes before the underlying GraphicBuffer is released.
        recycleHandler.postDelayed({
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
        }, 64L)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        recomputeDisplayRect()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        clearFrame()
    }

    private fun recomputeDisplayRect() {
        val vw = width.toFloat()
        val vh = height.toFloat()
        if (vw <= 0f || vh <= 0f || carWidth <= 0 || carHeight <= 0) return

        val carAspect = carWidth.toFloat() / carHeight.toFloat()
        val viewAspect = vw / vh

        val dstW: Float
        val dstH: Float
        if (viewAspect > carAspect) {
            dstH = vh
            dstW = dstH * carAspect
        } else {
            dstW = vw
            dstH = dstW / carAspect
        }
        val left = (vw - dstW) / 2f
        val top = (vh - dstH) / 2f
        displayRect.set(left, top, left + dstW, top + dstH)
    }

    private fun mapToCarCoords1(viewX: Float, viewY: Float): Boolean {
        if (displayRect.width() <= 0f || displayRect.height() <= 0f) return false
        if (!displayRect.contains(viewX, viewY)) return false
        val cx = ((viewX - displayRect.left) / displayRect.width()) * carWidth
        val cy = ((viewY - displayRect.top) / displayRect.height()) * carHeight
        mappedX1 = cx.coerceIn(0f, (carWidth - 1).toFloat())
        mappedY1 = cy.coerceIn(0f, (carHeight - 1).toFloat())
        return true
    }

    private fun mapToCarCoordsClamped1(viewX: Float, viewY: Float) {
        if (displayRect.width() <= 0f || displayRect.height() <= 0f) {
            mappedX1 = 0f
            mappedY1 = 0f
            return
        }
        val cx = ((viewX - displayRect.left) / displayRect.width()) * carWidth
        val cy = ((viewY - displayRect.top) / displayRect.height()) * carHeight
        mappedX1 = cx.coerceIn(0f, (carWidth - 1).toFloat())
        mappedY1 = cy.coerceIn(0f, (carHeight - 1).toFloat())
    }

    private fun mapToCarCoordsClamped2(viewX: Float, viewY: Float) {
        if (displayRect.width() <= 0f || displayRect.height() <= 0f) {
            mappedX2 = 0f
            mappedY2 = 0f
            return
        }
        val cx = ((viewX - displayRect.left) / displayRect.width()) * carWidth
        val cy = ((viewY - displayRect.top) / displayRect.height()) * carHeight
        mappedX2 = cx.coerceIn(0f, (carWidth - 1).toFloat())
        mappedY2 = cy.coerceIn(0f, (carHeight - 1).toFloat())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = currentBitmap
        if (bmp != null && !bmp.isRecycled) {
            if (displayRect.isEmpty) recomputeDisplayRect()
            canvas.drawBitmap(bmp, null, displayRect, bitmapPaint)
        } else {
            canvas.drawText(waitingFrameText, width / 2f, height / 2f, placeholderPaint)
        }

        if (feedbackViewX >= 0f && feedbackViewY >= 0f) {
            canvas.drawCircle(feedbackViewX, feedbackViewY, feedbackRadiusPx, touchFeedbackPaint)
            canvas.drawCircle(feedbackViewX, feedbackViewY, feedbackRadiusPx, touchFeedbackRingPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!mapToCarCoords1(event.x, event.y)) return false
                touchMode = TouchMode.SINGLE_DOWN
                activePointerId = event.getPointerId(0)
                downViewX = event.x
                downViewY = event.y
                downCarX = mappedX1
                downCarY = mappedY1
                downTimeMs = event.eventTime
                feedbackViewX = event.x
                feedbackViewY = event.y
                invalidate()
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.pointerCount == 2 && (touchMode == TouchMode.SINGLE_DOWN || touchMode == TouchMode.SINGLE_DRAG)) {
                    if (touchMode == TouchMode.SINGLE_DRAG) {
                        listener?.onDirectDragEnd()
                    }
                    touchMode = TouchMode.TWO_FINGER
                    mapToCarCoordsClamped1(event.getX(0), event.getY(0))
                    mapToCarCoordsClamped2(event.getX(1), event.getY(1))
                    feedbackViewX = -1f
                    feedbackViewY = -1f
                    invalidate()
                    listener?.onDirectTwoStart(mappedX1, mappedY1, mappedX2, mappedY2)
                } else if (event.pointerCount > 2) {
                    if (touchMode == TouchMode.SINGLE_DRAG) {
                        listener?.onDirectDragEnd()
                    } else if (touchMode == TouchMode.TWO_FINGER) {
                        listener?.onDirectTwoEnd()
                    }
                    touchMode = TouchMode.COOLDOWN
                    feedbackViewX = -1f
                    feedbackViewY = -1f
                    invalidate()
                }
            }

            MotionEvent.ACTION_MOVE -> {
                when (touchMode) {
                    TouchMode.SINGLE_DOWN -> {
                        val idx = event.findPointerIndex(activePointerId)
                        if (idx >= 0) {
                            val vx = event.getX(idx)
                            val vy = event.getY(idx)
                            if (abs(vx - feedbackViewX) >= 1f || abs(vy - feedbackViewY) >= 1f) {
                                feedbackViewX = vx
                                feedbackViewY = vy
                                invalidate()
                            }
                            if (hypot(vx - downViewX, vy - downViewY) > tapSlopPx) {
                                touchMode = TouchMode.SINGLE_DRAG
                                mapToCarCoordsClamped1(vx, vy)
                                listener?.onDirectDragStart(downCarX, downCarY, mappedX1, mappedY1)
                            }
                        }
                    }

                    TouchMode.SINGLE_DRAG -> {
                        val idx = event.findPointerIndex(activePointerId)
                        if (idx >= 0) {
                            val vx = event.getX(idx)
                            val vy = event.getY(idx)
                            if (abs(vx - feedbackViewX) >= 1f || abs(vy - feedbackViewY) >= 1f) {
                                feedbackViewX = vx
                                feedbackViewY = vy
                                invalidate()
                            }
                            mapToCarCoordsClamped1(vx, vy)
                            listener?.onDirectDragMove(mappedX1, mappedY1)
                        }
                    }

                    TouchMode.TWO_FINGER -> {
                        if (event.pointerCount >= 2) {
                            mapToCarCoordsClamped1(event.getX(0), event.getY(0))
                            mapToCarCoordsClamped2(event.getX(1), event.getY(1))
                            listener?.onDirectTwoMove(mappedX1, mappedY1, mappedX2, mappedY2)
                        }
                    }

                    TouchMode.IDLE, TouchMode.COOLDOWN -> Unit
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                if (touchMode == TouchMode.TWO_FINGER) {
                    listener?.onDirectTwoEnd()
                    touchMode = TouchMode.COOLDOWN
                }
            }

            MotionEvent.ACTION_UP -> {
                when (touchMode) {
                    TouchMode.SINGLE_DOWN -> {
                        val elapsed = event.eventTime - downTimeMs
                        if (elapsed <= tapTimeoutMs) {
                            if (hapticEnabled) {
                                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            }
                            listener?.onDirectTap(downCarX, downCarY, 50L)
                        } else {
                            if (hapticEnabled) {
                                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            }
                            listener?.onDirectTap(downCarX, downCarY, elapsed.coerceIn(300L, 1200L))
                        }
                    }
                    TouchMode.SINGLE_DRAG -> listener?.onDirectDragEnd()
                    TouchMode.TWO_FINGER -> listener?.onDirectTwoEnd()
                    TouchMode.IDLE, TouchMode.COOLDOWN -> Unit
                }
                touchMode = TouchMode.IDLE
                activePointerId = MotionEvent.INVALID_POINTER_ID
                feedbackViewX = -1f
                feedbackViewY = -1f
                invalidate()
            }

            MotionEvent.ACTION_CANCEL -> {
                if (touchMode == TouchMode.SINGLE_DRAG) {
                    listener?.onDirectDragEnd()
                } else if (touchMode == TouchMode.TWO_FINGER) {
                    listener?.onDirectTwoEnd()
                }
                touchMode = TouchMode.IDLE
                activePointerId = MotionEvent.INVALID_POINTER_ID
                feedbackViewX = -1f
                feedbackViewY = -1f
                invalidate()
            }
        }
        return true
    }
}
