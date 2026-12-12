package com.sweet.nowbar.xposed

import android.animation.ArgbEvaluator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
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
 * Standalone, SystemUI-safe original biometric Face-ID-style scanner icon built with Canvas/Path.
 * Zero external libraries (no Lottie, no Compose), zero app resources, zero theme reliance.
 *
 * States:
 * - LOCKED:   Rounded scanner corner brackets + minimal face glyph (eyes, nose, gentle smile).
 * - SCANNING: Subtle breathing pulse + smooth face gaze sweep + soft scan sheen.
 * - SUCCESS:  Brackets morph into a green circle while a crisp checkmark draws itself.
 * - FAILURE:  Red tint + damped horizontal shake, then settles back to LOCKED.
 *
 * Springs (mass = 1f, dampingRatio = c / (2 * sqrt(k * m))):
 * - Circle Morph:   k = 280f, c = 24f -> dampingRatio ≈ 0.717
 * - Check Draw:     k = 180f, c = 20f -> dampingRatio ≈ 0.745
 * - Color Blend:    k = 240f, c = 28f -> dampingRatio ≈ 0.904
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

    var iconSizeDp: Float = 32f
        set(value) {
            field = value.coerceAtLeast(18f)
            requestLayout()
            invalidate()
        }

    var strokeWidthDp: Float = 2.45f
        set(value) {
            field = value.coerceAtLeast(1.4f)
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

    private val morphSpring = Spring(0f, 280f, 24f)
    private val checkSpring = Spring(0f, 180f, 20f)
    private val colorSpring = Spring(0f, 240f, 28f)
    private val allSprings = listOf(morphSpring, checkSpring, colorSpring)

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

    private val arcRect = RectF()
    private val cornerPath = Path()
    private val nosePath = Path()
    private val smilePath = Path()
    private val checkPath = Path()
    private val checkSegmentPath = Path()
    private val checkMeasure = PathMeasure()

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
                scanPhase = (scanPhase + dt * 3.1f) % (2f * PI.toFloat())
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
                morphSpring.t = 0f
                checkSpring.t = 0f
                shakeElapsed = -1f
            }
            State.SCANNING -> {
                targetColor = scanningColor
                morphSpring.t = 0f
                checkSpring.t = 0f
                shakeElapsed = -1f
            }
            State.SUCCESS -> {
                targetColor = successColor
                morphSpring.t = 1f
                checkSpring.t = 1f
                shakeElapsed = -1f
            }
            State.FAILURE -> {
                targetColor = failureColor
                morphSpring.t = 0f
                checkSpring.t = 0f
                shakeElapsed = 0f
                handler.postDelayed(resetFromFailureRunnable, 720L)
            }
        }
        ensureFrameLoop()
    }

    private fun currentBlendColor(): Int {
        val f = colorSpring.x.coerceIn(0f, 1f)
        return argbEvaluator.evaluate(f, fromColor, targetColor) as Int
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val size = dp(iconSizeDp + 2f).toInt()
        setMeasuredDimension(resolveSize(size, widthMeasureSpec), resolveSize(size, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val s = min(width, height).toFloat() * 0.88f
        val cx = width / 2f
        val cy = height / 2f
        val color = currentBlendColor()
        val sw = dp(strokeWidthDp)
        val morph = morphSpring.x.coerceIn(0f, 1f)

        val shakeX = if (shakeElapsed >= 0f) {
            val p = (shakeElapsed / 0.42f).coerceIn(0f, 1f)
            sin(p * PI.toFloat() * 6f) * (1f - p) * dp(5.5f)
        } else 0f

        val pulseScale = when (state) {
            State.SCANNING -> 1f + 0.045f * sin(scanPhase)
            State.SUCCESS -> 1f + 0.05f * sin(morph * PI.toFloat())
            else -> 1f
        }

        canvas.save()
        canvas.translate(cx + shakeX, cy)
        canvas.scale(pulseScale, pulseScale)

        strokePaint.color = color
        strokePaint.strokeWidth = sw
        fillPaint.color = color

        // 1. Scanner corner brackets (fade out as circle morphs in)
        val half = s * 0.48f
        val cornerAlpha = ((1f - morph) * 255f).toInt().coerceIn(0, 255)
        if (showFrameCorners && cornerAlpha > 3) {
            val arm = s * 0.24f
            val cr = s * 0.16f
            strokePaint.alpha = cornerAlpha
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

        // 2. Minimal Face glyph (eyes + nose + smile), fades smoothly during SUCCESS morph
        val faceAlpha = ((1f - morph * 1.45f).coerceIn(0f, 1f) * 255f).toInt()
        if (faceAlpha > 3) {
            val gazeX = if (state == State.SCANNING) sin(scanPhase) * (s * 0.045f) else 0f
            val gazeY = if (state == State.SCANNING) sin(scanPhase * 0.5f) * (s * 0.025f) else 0f
            val eyeY = -s * 0.12f + gazeY
            val eyeX = s * 0.19f
            val eyeH = s * 0.105f

            strokePaint.alpha = faceAlpha
            // Eyes
            canvas.drawLine(-eyeX + gazeX, eyeY - eyeH * 0.4f, -eyeX + gazeX, eyeY + eyeH * 0.6f, strokePaint)
            canvas.drawLine(eyeX + gazeX, eyeY - eyeH * 0.4f, eyeX + gazeX, eyeY + eyeH * 0.6f, strokePaint)

            // Nose curve
            nosePath.reset()
            nosePath.moveTo(gazeX * 0.6f, -s * 0.12f + gazeY)
            nosePath.lineTo(gazeX * 0.6f, s * 0.06f + gazeY * 0.7f)
            nosePath.quadTo(gazeX * 0.6f, s * 0.11f + gazeY * 0.7f, -s * 0.055f + gazeX * 0.6f, s * 0.11f + gazeY * 0.7f)
            canvas.drawPath(nosePath, strokePaint)

            // Smile arc
            arcRect.set(-s * 0.18f + gazeX * 0.5f, s * 0.09f + gazeY * 0.4f, s * 0.18f + gazeX * 0.5f, s * 0.27f + gazeY * 0.4f)
            smilePath.reset()
            smilePath.addArc(arcRect, 20f, 140f)
            canvas.drawPath(smilePath, strokePaint)

            // Subtle sweeping scan line while SCANNING
            if (state == State.SCANNING) {
                val scanY = sin(scanPhase) * (s * 0.30f)
                strokePaint.alpha = 110
                strokePaint.strokeWidth = sw * 0.6f
                canvas.drawLine(-s * 0.36f, scanY, s * 0.36f, scanY, strokePaint)
                strokePaint.strokeWidth = sw
            }
        }

        // 3. SUCCESS state: circle ring + self-drawing checkmark
        if (morph > 0.01f) {
            strokePaint.alpha = (morph * 255f).toInt().coerceIn(0, 255)
            val circleR = s * (0.44f + 0.04f * morph)
            canvas.drawCircle(0f, 0f, circleR, strokePaint)

            val drawFrac = checkSpring.x.coerceIn(0f, 1f)
            if (drawFrac > 0.01f) {
                checkPath.reset()
                checkPath.moveTo(-s * 0.20f, s * 0.02f)
                checkPath.lineTo(-s * 0.04f, s * 0.17f)
                checkPath.lineTo(s * 0.22f, -s * 0.14f)
                checkMeasure.setPath(checkPath, false)
                checkSegmentPath.reset()
                checkMeasure.getSegment(0f, checkMeasure.length * drawFrac, checkSegmentPath, true)
                strokePaint.strokeWidth = sw * 1.12f
                canvas.drawPath(checkSegmentPath, strokePaint)
                strokePaint.strokeWidth = sw
            }
        }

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
