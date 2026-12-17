package com.carassistant.touchpad

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View

class CursorOverlayView(context: Context) : View(context) {

    enum class Mode {
        NORMAL,
        DRAG,
        PINCH
    }

    private var mode: Mode = Mode.NORMAL

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(235, 255, 45, 45)
        style = Paint.Style.FILL
    }

    private val outerShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(125, 0, 0, 0)
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
    }

    private val centerDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }

    fun setMode(newMode: Mode) {
        if (mode == newMode) return
        mode = newMode
        fillPaint.color = when (newMode) {
            Mode.NORMAL -> Color.argb(235, 255, 45, 45)
            Mode.DRAG -> Color.argb(235, 41, 182, 246)
            Mode.PINCH -> Color.argb(235, 102, 187, 106)
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = minOf(width, height).toFloat()
        if (size <= 0f) return
        val cx = width / 2f
        val cy = height / 2f
        val stroke = (size * 0.08f).coerceIn(2.5f, 9f)
        val shadowStroke = (size * 0.06f).coerceIn(2f, 7f)
        outerShadowPaint.strokeWidth = shadowStroke
        strokePaint.strokeWidth = stroke
        val radius = (size / 2f) - stroke - shadowStroke
        if (radius <= 0f) return

        canvas.drawCircle(cx, cy, radius + shadowStroke * 0.6f, outerShadowPaint)
        canvas.drawCircle(cx, cy, radius, fillPaint)
        canvas.drawCircle(cx, cy, radius, strokePaint)
        canvas.drawCircle(cx, cy, (size * 0.07f).coerceIn(2.5f, 8f), centerDotPaint)
    }

    override fun onDetachedFromWindow() {
        animate().cancel()
        super.onDetachedFromWindow()
    }

    fun playClickPulse() {
        animate().cancel()
        scaleX = 1f
        scaleY = 1f
        animate()
            .scaleX(1.45f)
            .scaleY(1.45f)
            .setDuration(70)
            .withEndAction {
                animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(110)
                    .start()
            }
            .start()
    }
}
