package com.aircapsule.hyperos.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.sin

/**
 * Lightweight AMOLED equalizer wave indicator for the collapsed Music capsule pill.
 */
class WaveformView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.FILL
    }
    private val barRect = RectF()
    private val barCount = 4
    private val phaseOffsets = floatArrayOf(0f, 1.3f, 2.5f, 3.8f)

    private var phase = 0f
    private var animator: ValueAnimator? = null
    private var isAnimating = false

    fun setBarColor(color: Int) {
        barPaint.color = color
        invalidate()
    }

    fun startAnimation() {
        if (isAnimating) return
        isAnimating = true
        animator = ValueAnimator.ofFloat(0f, (Math.PI * 2).toFloat()).apply {
            duration = 1200L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun stopAnimation() {
        isAnimating = false
        animator?.cancel()
        animator = null
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (visibility == VISIBLE) {
            startAnimation()
        }
    }

    override fun onDetachedFromWindow() {
        stopAnimation()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && isAttachedToWindow) {
            startAnimation()
        } else {
            stopAnimation()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val gap = w * 0.14f
        val totalGap = gap * (barCount - 1)
        val barWidth = ((w - totalGap) / barCount).coerceAtLeast(1f)
        val corner = barWidth / 2f
        val minHeight = h * 0.28f

        for (i in 0 until barCount) {
            val wave = if (isAnimating) {
                (sin(phase + phaseOffsets[i]) * 0.5f + 0.5f)
            } else {
                0.45f
            }
            val barHeight = minHeight + (h - minHeight) * wave
            val left = i * (barWidth + gap)
            val top = (h - barHeight) / 2f
            barRect.set(left, top, left + barWidth, top + barHeight)
            canvas.drawRoundRect(barRect, corner, corner, barPaint)
        }
    }
}
