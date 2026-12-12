package com.sweet.nowbar.xposed

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.media.audiofx.Visualizer
import android.os.SystemClock
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Lightweight 4-bar live audio equalizer animation for One UI 7 Media Now Bar.
 * Uses Android's Visualizer FFT on the global output mix when permitted, with a
 * seamless sine-wave fallback if unavailable or denied in SystemUI.
 */
class NowBarWaveformView(context: Context) : View(context) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#4ECCA3")
        style = Paint.Style.FILL
    }
    private val barRect = RectF()

    private var phase = 0f
    private var playing = false

    private var visualizer: Visualizer? = null
    private val fftLevels = FloatArray(4) { 0.28f }
    private var lastFftTimeMs = 0L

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
            startVisualizerSafe()
            if (!animator.isStarted) animator.start()
        } else {
            stopVisualizerSafe()
            animator.cancel()
            fftLevels.fill(0.28f)
            invalidate()
        }
    }

    private fun startVisualizerSafe() {
        if (visualizer != null) return
        runCatching {
            val v = Visualizer(0)
            val range = Visualizer.getCaptureSizeRange()
            if (range.size >= 2) {
                v.captureSize = range[0].coerceAtLeast(128).coerceAtMost(range[1])
            }
            val rate = (Visualizer.getMaxCaptureRate() / 2).coerceAtLeast(1000)
            v.setDataCaptureListener(object : Visualizer.OnDataCaptureListener {
                override fun onWaveFormDataCapture(
                    visualizer: Visualizer?,
                    waveform: ByteArray?,
                    samplingRate: Int
                ) {}

                override fun onFftDataCapture(
                    visualizer: Visualizer?,
                    fft: ByteArray?,
                    samplingRate: Int
                ) {
                    if (fft == null || fft.size < 16 || !playing) return
                    val bandCount = 4
                    val binsPerBand = ((fft.size / 2) - 1).coerceAtLeast(bandCount) / bandCount
                    var anyEnergy = false
                    for (b in 0 until bandCount) {
                        var sum = 0f
                        val startBin = 1 + b * binsPerBand
                        val endBin = (startBin + binsPerBand).coerceAtMost(fft.size / 2)
                        for (k in startBin until endBin) {
                            val idx = k * 2
                            if (idx + 1 < fft.size) {
                                val re = fft[idx].toFloat()
                                val im = fft[idx + 1].toFloat()
                                sum += hypot(re, im)
                            }
                        }
                        val avg = if (endBin > startBin) sum / (endBin - startBin) else 0f
                        if (avg > 0.5f) anyEnergy = true
                        val norm = (avg / 48f).coerceIn(0f, 1f)
                        val target = 0.24f + 0.72f * norm
                        fftLevels[b] = fftLevels[b] * 0.55f + target * 0.45f
                    }
                    if (anyEnergy) {
                        lastFftTimeMs = SystemClock.uptimeMillis()
                        postInvalidateOnAnimation()
                    }
                }
            }, rate, false, true)
            v.enabled = true
            visualizer = v
        }.onFailure {
            stopVisualizerSafe()
        }
    }

    private fun stopVisualizerSafe() {
        val v = visualizer ?: return
        visualizer = null
        runCatching {
            v.enabled = false
            v.release()
        }
    }

    override fun onDetachedFromWindow() {
        stopVisualizerSafe()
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
        val useFft = playing && (SystemClock.uptimeMillis() - lastFftTimeMs) < 700L

        for (i in 0 until bars) {
            val factor = when {
                !playing -> 0.28f
                useFft -> fftLevels[i]
                else -> 0.30f + 0.65f * ((sin(phase + i * 1.15f) + 1f) / 2f)
            }
            val barH = (h * factor).coerceAtLeast(barW)
            val left = i * (barW + gap)
            val top = (h - barH) / 2f
            barRect.set(left, top, left + barW, top + barH)
            canvas.drawRoundRect(barRect, radius, radius, paint)
        }
    }
}
