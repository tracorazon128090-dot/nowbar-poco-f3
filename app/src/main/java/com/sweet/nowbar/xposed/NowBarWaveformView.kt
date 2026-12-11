package com.sweet.nowbar.xposed

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.sin

/**
 * Lightweight 4-bar live audio equalizer animation for One UI 7 Media Now Bar.
 */
class NowBarWaveformView(context: Context) : View(context) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#4ECCA3")
        style = Paint.Style.FILL
    }

    private var phase = 0f
    private var playing = false

    private val animator = ValueAnimator.ofFloat(0f, (Math.PI * 2).toFloat()).apply {
        duration = 1100L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }

    fun setAccentColor(color: Int) {
        paint.color = color
        invalidate()
    }

    fun setPlaying(isPlaying: Boolean) {
        if (playing == isPlaying) return
        playing = isPlaying
        if (playing) {
            if (!animator.isStarted) animator.start()
        } else {
            animator.cancel()
            invalidate()
        }
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val bars = 4
        val gap = w * 0.12f
        val barW = (w - gap * (bars - 1)) / bars
        val radius = barW / 2f

        for (i in 0 until bars) {
            val factor = if (playing) {
                0.30f + 0.65f * ((sin(phase + i * 1.15f) + 1f) / 2f)
            } else {
                0.28f
            }
            val barH = (h * factor).coerceAtLeast(barW)
            val left = i * (barW + gap)
            val top = (h - barH) / 2f
            canvas.drawRoundRect(RectF(left, top, left + barW, top + barH), radius, radius, paint)
        }
    }
}
