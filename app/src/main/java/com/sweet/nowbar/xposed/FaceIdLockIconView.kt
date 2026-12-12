package com.sweet.nowbar.xposed

import android.animation.ArgbEvaluator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin

/**
 * Standalone, SystemUI-safe original animated biometric lock icon built with Canvas/Path.
 * Zero external libraries (no Lottie, no Compose), zero app resources, zero theme reliance.
 *
 * Springs (mass = 1f, dampingRatio = c / (2 * sqrt(k * m))):
 * - Shackle Lift:   k = 320f, c = 20f -> dampingRatio ≈ 0.559
 * - Shackle Open:   k = 260f, c = 16f -> dampingRatio ≈ 0.496
 * - Color Blend:    k = 220f, c = 28f -> dampingRatio ≈ 0.944
 * - Failure Shake:  damped sine oscillation over 420ms, then settles back to LOCKED.
 */
class FaceIdLockIconView(context: Context) : View(context) {

    enum class State { LOCKED, SCANNING, SUCCESS, FAILURE }

    private class Spring(var x: Float, val k: Float, val c: Float) {
        var v: Float = 0f
        var t: Float = x

        fun step(dt: Float) {
            val a = -k * (x - t) - c * v
            v += a * dt
            x += v * dt
        }

        fun isSettled(): Boolean = abs(x - t) < 0.002f && abs(v) < 0.002f
    }

    // Configurable appearance (defaults match NowBar dark card palette)
    var idleColor: Int = Color.WHITE
        set(value) {
            field = value
            invalidate()
        }

    var scanningColor: Int = Color.parseColor("#3EC9FF")
        set(value) {
            field = value
            invalidate()
        }

    var successColor: Int = Color.parseColor("#34D17A")
        set(value) {
            field = value
            invalidate()
        }

    var failureColor: Int = Color.parseColor("#FF5A5F")
        set(value) {
            field = value
            invalidate()
        }

    var iconSizeDp: Float = 44f
        set(value) {
            field = value.coerceAtLeast(18f)
            requestLayout()
            invalidate()
        }

    var strokeWidthDp: Float = 2.4f
        set(value) {
            field = value.coerceAtLeast(1.2f)
            invalidate()
        }

    var showFrameCorners: Boolean = true
        set(value) {
            field = value
            invalidate()
        }

    private var state: State = State.LOCKED
    private var scanPhase: Float = 0f
    private var shakeElapsed: Float = -1f
    private var lastFrameNanos: Long = 0L
    private var frameLoopRunning = false

    private val shackleLiftSpring = Spring(0f, 320f, 20f)
    private val shackleOpenSpring = Spring(0f, 260f, 16f)
    private val colorSpring = Spring(0f, 220f, 28f)
    private val allSprings = listOf(shackleLiftSpring, shackleOpenSpring, colorSpring)

    private var fromColor: Int = idleColor
    private var targetColor: Int = idleColor

    private val handler = Handler(Looper.getMainLooper())
    private val argbEvaluator = ArgbEvaluator()
    private val resetFromFailureRunnable = Runnable { setState(State.LOCKED) }

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val bodyRect = RectF()
    private val shacklePath = Path()
    private val cornerPath = Path()

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!frameLoopRunning) return
            val dt = if (lastFrameNanos == 0L) 1f / 60f else min((frameTimeNanos - lastFrameNanos) / 1_000_000_000f, 1f / 30f)
            lastFrameNanos = frameTimeNanos

            val sub = 4
            val subDt = dt / sub
            for (i in 0 until sub) {
                for (s in allSprings) s.step(subDt)
            }

            if (state == State.SCANNING) {
                scanPhase = (scanPhase + dt * 2.4f) % (2f * PI.toFloat())
            }

            if (shakeElapsed >= 0f) {
                shakeElapsed += dt
                if (shakeElapsed >= 0.42f) {
                    shakeElapsed = -1f
                }
            }

            invalidate()

            val needsMore = state == State.SCANNING || shakeElapsed >= 0f || !allSprings.all { it.isSettled() }
            if (needsMore) {
                Choreographer.getInstance().postFrameCallback(this)
            } else {
                frameLoopRunning = false
                lastFrameNanos = 0L
            }
        }
    }

    init {
        setWillNotDraw(false)
    }

    fun getState(): State = state

    fun setState(newState: State) {
        handler.removeCallbacks(resetFromFailureRunnable)
        val prevColor = currentBlendColor()
        state = newState
        fromColor = prevColor
        colorSpring.x = 0f
        colorSpring.v = 0f
        colorSpring.t = 1f

        when (newState) {
            State.LOCKED -> {
                targetColor = idleColor
                shackleLiftSpring.t = 0f
                shackleOpenSpring.t = 0f
                shakeElapsed = -1f
            }
            State.SCANNING -> {
                targetColor = scanningColor
                shackleLiftSpring.t = 0f
                shackleOpenSpring.t = 0f
                shakeElapsed = -1f
            }
            State.SUCCESS -> {
                targetColor = successColor
                shackleLiftSpring.t = 1f
                shackleOpenSpring.t = 1f
                shakeElapsed = -1f
            }
            State.FAILURE -> {
                targetColor = failureColor
                shackleLiftSpring.t = 0f
                shackleOpenSpring.t = 0f
                shakeElapsed = 0f
                handler.postDelayed(resetFromFailureRunnable, 680L)
            }
        }
        ensureFrameLoop()
    }

    private fun currentBlendColor(): Int {
        val f = colorSpring.x.coerceIn(0f, 1f)
        return argbEvaluator.evaluate(f, fromColor, targetColor) as Int
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val size = dp(iconSizeDp + 10f).toInt()
        setMeasuredDimension(resolveSize(size, widthMeasureSpec), resolveSize(size, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val s = min(width, height).toFloat() * 0.80f
        val cx = width / 2f
        val cy = height / 2f
        val color = currentBlendColor()
        val sw = dp(strokeWidthDp)

        val shakeX = if (shakeElapsed >= 0f) {
            val p = (shakeElapsed / 0.42f).coerceIn(0f, 1f)
            sin(p * PI.toFloat() * 6f) * (1f - p) * dp(6f)
        } else 0f

        val pulseScale = if (state == State.SCANNING) {
            1f + 0.04f * sin(scanPhase)
        } else 1f

        canvas.save()
        canvas.translate(cx + shakeX, cy)
        canvas.scale(pulseScale, pulseScale)

        strokePaint.color = color
        strokePaint.strokeWidth = sw
        fillPaint.color = color

        // 1. Original rounded scanner corner brackets (subtle frame)
        if (showFrameCorners) {
            val half = s * 0.50f
            val arm = s * 0.20f
            val cr = s * 0.12f
            strokePaint.alpha = if (state == State.SCANNING) 245 else 115
            cornerPath.reset()
            // Top-left
            cornerPath.moveTo(-half, -half + arm)
            cornerPath.lineTo(-half, -half + cr)
            cornerPath.quadTo(-half, -half, -half + cr, -half)
            cornerPath.lineTo(-half + arm, -half)
            // Top-right
            cornerPath.moveTo(half - arm, -half)
            cornerPath.lineTo(half - cr, -half)
            cornerPath.quadTo(half, -half, half, -half + cr)
            cornerPath.lineTo(half, -half + arm)
            // Bottom-left
            cornerPath.moveTo(-half, half - arm)
            cornerPath.lineTo(-half, half - cr)
            cornerPath.quadTo(-half, half, -half + cr, half)
            cornerPath.lineTo(-half + arm, half)
            // Bottom-right
            cornerPath.moveTo(half - arm, half)
            cornerPath.lineTo(half - cr, half)
            cornerPath.quadTo(half, half, half, half - cr)
            cornerPath.lineTo(half, half - arm)
            canvas.drawPath(cornerPath, strokePaint)
        }

        // Subtle sweeping scan line when SCANNING
        if (state == State.SCANNING) {
            val scanY = sin(scanPhase) * (s * 0.26f)
            strokePaint.alpha = 130
            strokePaint.strokeWidth = sw * 0.7f
            canvas.drawLine(-s * 0.30f, scanY, s * 0.30f, scanY, strokePaint)
            strokePaint.strokeWidth = sw
        }

        strokePaint.alpha = 255

        // 2. Padlock body
        val bw = s * 0.44f
        val bh = s * 0.32f
        val bodyTop = s * 0.02f
        bodyRect.set(-bw / 2f, bodyTop, bw / 2f, bodyTop + bh)
        canvas.drawRoundRect(bodyRect, s * 0.08f, s * 0.08f, strokePaint)

        // Minimal keyhole dot + stem
        val khY = bodyTop + bh * 0.44f
        canvas.drawCircle(0f, khY, s * 0.04f, fillPaint)
        canvas.drawLine(0f, khY, 0f, khY + s * 0.085f, strokePaint)

        // 3. Shackle (lifts and pivots open on SUCCESS with spring settle)
        val liftY = -shackleLiftSpring.x * (s * 0.09f)
        val openDeg = shackleOpenSpring.x * 34f
        val shackleHalfW = bw * 0.30f
        val shackleTopY = bodyTop - s * 0.21f
        val pivotX = shackleHalfW
        val pivotY = bodyTop

        canvas.save()
        canvas.translate(0f, liftY)
        canvas.rotate(openDeg, pivotX, pivotY)
        shacklePath.reset()
        shacklePath.moveTo(-shackleHalfW, bodyTop)
        shacklePath.lineTo(-shackleHalfW, shackleTopY + shackleHalfW)
        shacklePath.arcTo(
            RectF(-shackleHalfW, shackleTopY, shackleHalfW, shackleTopY + shackleHalfW * 2f),
            180f, 180f, false
        )
        shacklePath.lineTo(shackleHalfW, bodyTop)
        canvas.drawPath(shacklePath, strokePaint)
        canvas.restore()

        canvas.restore()
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacks(resetFromFailureRunnable)
        frameLoopRunning = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        super.onDetachedFromWindow()
    }

    private fun ensureFrameLoop() {
        if (!frameLoopRunning) {
            frameLoopRunning = true
            lastFrameNanos = 0L
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }
    }

    private fun dp(v: Float): Float = v * resources.displayMetrics.density
}
