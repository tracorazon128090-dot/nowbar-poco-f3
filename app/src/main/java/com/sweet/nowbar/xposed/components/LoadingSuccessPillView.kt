package com.sweet.nowbar.xposed

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.View
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Standalone, SystemUI-safe native Canvas port of DesignBookmark's "Loading Success" motion study.
 * Zero external dependencies, zero app resources, zero theme reliance.
 *
 * Spring conversion (mass = 1f, dampingRatio = c / (2 * sqrt(k * m))):
 * - Width (W):        k = 300f, c = 22f  -> dampingRatio ≈ 0.635
 * - Idle Text (T):    k = 400f, c = 30f  -> dampingRatio = 0.750
 * - Spinner (P):      k = 300f, c = 28f  -> dampingRatio ≈ 0.808
 * - Done Group (D):   k = 220f, c = 20f  -> dampingRatio ≈ 0.674
 * - Green Mix (G):    k = 200f, c = 30f  -> dampingRatio ≈ 1.061
 * - Check Draw (K):   k = 120f, c = 20f  -> dampingRatio ≈ 0.913
 */
class LoadingSuccessPillView(context: Context) : View(context) {

    enum class State { IDLE, LOADING, SUCCESS }

    private class Spring(var x: Float, val k: Float, val c: Float) {
        var v: Float = 0f
        var t: Float = x

        fun step(dt: Float) {
            val a = -k * (x - t) - c * v
            v += a * dt
            x += v * dt
        }

        fun isSettled(): Boolean = kotlin.math.abs(x - t) < 0.002f && kotlin.math.abs(v) < 0.002f
    }

    // Configurable texts (no hardcoded demo strings)
    var idleText: String = ""
        set(value) {
            field = value
            invalidate()
        }

    var successText: String = ""
        set(value) {
            field = value
            invalidate()
        }

    // Configurable palette (defaults match NowBar / DesignBookmark dark tokens)
    var idleBackgroundColor: Int = Color.WHITE
        set(value) {
            field = value
            invalidate()
        }

    var idleContentColor: Int = Color.BLACK
        set(value) {
            field = value
            spinnerShader = null
            invalidate()
        }

    var successBackgroundColor: Int = Color.parseColor("#34D17A")
        set(value) {
            field = value
            invalidate()
        }

    var successContentColor: Int = Color.parseColor("#04140A")
        set(value) {
            field = value
            invalidate()
        }

    var pillHeightDp: Float = 44f
        set(value) {
            field = value.coerceAtLeast(28f)
            requestLayout()
            invalidate()
        }

    var idleWidthDp: Float = 148f
        set(value) {
            field = value.coerceAtLeast(pillHeightDp)
            if (state == State.IDLE) widthSpring.t = dp(field)
            requestLayout()
            invalidate()
        }

    var successWidthDp: Float = 128f
        set(value) {
            field = value.coerceAtLeast(pillHeightDp)
            if (state == State.SUCCESS) widthSpring.t = dp(field)
            requestLayout()
            invalidate()
        }

    /** Optional fixed corner radius in px. If < 0f, uses full pill radius (height / 2f). */
    var cornerRadiusPx: Float = -1f
        set(value) {
            field = value
            invalidate()
        }

    var textSizeSp: Float = 14f
        set(value) {
            field = value
            textPaint.textSize = sp(value)
            invalidate()
        }

    var onStateChanged: ((State) -> Unit)? = null

    private var state: State = State.IDLE
    private var spinnerAngleDeg: Float = 0f
    private var lastFrameNanos: Long = 0L
    private var frameLoopRunning = false

    private val handler = Handler(Looper.getMainLooper())
    private val pendingRunnables = mutableListOf<Runnable>()
    private val argbEvaluator = ArgbEvaluator()

    // Exact DesignBookmark spring constants
    private val widthSpring = Spring(dp(idleWidthDp), 300f, 22f)
    private val idleTextSpring = Spring(1f, 400f, 30f)
    private val spinnerSpring = Spring(0f, 300f, 28f)
    private val doneGroupSpring = Spring(0f, 220f, 20f)
    private val greenMixSpring = Spring(0f, 200f, 30f)
    private val checkDrawSpring = Spring(0f, 120f, 20f)

    private val allSprings = listOf(
        widthSpring, idleTextSpring, spinnerSpring, doneGroupSpring, greenMixSpring, checkDrawSpring
    )

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textSize = sp(textSizeSp)
        textAlign = Paint.Align.CENTER
    }
    private val spinnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val checkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val pillRect = RectF()
    private val clipPath = Path()
    private val checkPath = Path()
    private val checkSegmentPath = Path()
    private val checkMeasure = PathMeasure()
    private var spinnerShader: SweepGradient? = null

    private val choreographerCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!frameLoopRunning) return
            val dt = if (lastFrameNanos == 0L) {
                1f / 60f
            } else {
                min((frameTimeNanos - lastFrameNanos) / 1_000_000_000f, 1f / 30f)
            }
            lastFrameNanos = frameTimeNanos

            // 4 sub-steps per frame matching motion.js for rock-solid spring stability
            val subSteps = 4
            val subDt = dt / subSteps
            for (i in 0 until subSteps) {
                for (s in allSprings) s.step(subDt)
            }

            if (state == State.LOADING || spinnerSpring.x > 0.01f) {
                spinnerAngleDeg = (spinnerAngleDeg + dt * 360f * 1.4f) % 360f
            }

            invalidate()

            val settled = allSprings.all { it.isSettled() } && state != State.LOADING
            if (settled) {
                frameLoopRunning = false
                lastFrameNanos = 0L
            } else {
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
    }

    init {
        setWillNotDraw(false)
        setOnClickListener {
            if (state == State.IDLE) {
                playDemoCycle()
            }
        }
    }

    fun getState(): State = state

    fun startLoading() {
        cancelPending()
        if (state == State.LOADING) return
        state = State.LOADING
        idleTextSpring.t = 0f
        widthSpring.t = dp(pillHeightDp)
        spinnerSpring.t = 1f
        doneGroupSpring.t = 0f
        greenMixSpring.t = 0f
        checkDrawSpring.t = 0f
        onStateChanged?.invoke(state)
        ensureFrameLoop()
    }

    fun showSuccess(autoResetAfterMs: Long = 2000L) {
        cancelPending()
        state = State.SUCCESS
        spinnerSpring.t = 0f
        widthSpring.t = dp(successWidthDp)
        greenMixSpring.t = 1f
        doneGroupSpring.t = 1f
        schedule(150L) {
            checkDrawSpring.t = 1f
            ensureFrameLoop()
        }
        if (autoResetAfterMs > 0L) {
            schedule(autoResetAfterMs) {
                reset()
            }
        }
        onStateChanged?.invoke(state)
        ensureFrameLoop()
    }

    fun reset() {
        cancelPending()
        state = State.IDLE
        doneGroupSpring.t = 0f
        greenMixSpring.t = 0f
        checkDrawSpring.t = 0f
        spinnerSpring.t = 0f
        widthSpring.t = dp(idleWidthDp)
        schedule(120L) {
            idleTextSpring.t = 1f
            ensureFrameLoop()
        }
        onStateChanged?.invoke(state)
        ensureFrameLoop()
    }

    /** Convenience demo sequence matching the reference timing: 1.6s load -> 2.0s success -> idle. */
    fun playDemoCycle(loadDurationMs: Long = 1600L, successDurationMs: Long = 2000L) {
        startLoading()
        schedule(loadDurationMs) {
            showSuccess(autoResetAfterMs = successDurationMs)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val maxW = dp(max(idleWidthDp, successWidthDp) + 16f).toInt()
        val h = dp(pillHeightDp + 8f).toInt()
        setMeasuredDimension(resolveSize(maxW, widthMeasureSpec), resolveSize(h, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val h = dp(pillHeightDp)
        val w = max(h, widthSpring.x)
        val radius = if (cornerRadiusPx >= 0f) cornerRadiusPx else h / 2f

        pillRect.set(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)

        // Blend background from idleBackgroundColor -> successBackgroundColor
        val g = clamp01(greenMixSpring.x)
        bgPaint.color = if (g > 0.01f) {
            argbEvaluator.evaluate(g, idleBackgroundColor, successBackgroundColor) as Int
        } else {
            idleBackgroundColor
        }
        canvas.drawRoundRect(pillRect, radius, radius, bgPaint)

        canvas.save()
        clipPath.reset()
        clipPath.addRoundRect(pillRect, radius, radius, Path.Direction.CW)
        canvas.clipPath(clipPath)

        // 1. Idle text
        val tAlpha = clamp01(idleTextSpring.x)
        if (tAlpha > 0.01f && idleText.isNotEmpty()) {
            textPaint.color = withAlpha(idleContentColor, tAlpha)
            val ty = cy - (textPaint.descent() + textPaint.ascent()) / 2f + (1f - idleTextSpring.x) * dp(12f)
            canvas.drawText(idleText, cx, ty, textPaint)
        }

        // 2. Spinner arc
        val pAlpha = clamp01(spinnerSpring.x)
        if (pAlpha > 0.01f) {
            val scale = 0.6f + 0.4f * spinnerSpring.x.coerceIn(0f, 1.2f)
            val sr = dp(10f)
            spinnerPaint.strokeWidth = dp(2.6f)
            if (spinnerShader == null) {
                spinnerShader = SweepGradient(
                    0f, 0f,
                    intArrayOf(
                        Color.TRANSPARENT,
                        withAlpha(idleContentColor, 0.9f),
                        Color.TRANSPARENT
                    ),
                    floatArrayOf(0.10f, 0.85f, 0.99f)
                )
            }
            spinnerPaint.shader = spinnerShader
            spinnerPaint.alpha = (pAlpha * 255f).toInt().coerceIn(0, 255)
            canvas.save()
            canvas.translate(cx, cy)
            canvas.scale(scale, scale)
            canvas.rotate(spinnerAngleDeg)
            canvas.drawCircle(0f, 0f, sr, spinnerPaint)
            canvas.restore()
        }

        // 3. Success group: self-drawing checkmark + successText
        val dAlpha = clamp01(doneGroupSpring.x)
        if (dAlpha > 0.01f) {
            val dy = (1f - doneGroupSpring.x) * dp(10f)
            val iconSize = dp(18f)
            val gap = if (successText.isNotEmpty()) dp(6f) else 0f
            val txtW = if (successText.isNotEmpty()) textPaint.measureText(successText) else 0f
            val totalW = iconSize + gap + txtW
            val startX = cx - totalW / 2f

            // Checkmark path normalized to iconSize
            checkPath.reset()
            checkPath.moveTo(startX + iconSize * 0.18f, cy + dy + iconSize * 0.04f)
            checkPath.lineTo(startX + iconSize * 0.40f, cy + dy + iconSize * 0.26f)
            checkPath.lineTo(startX + iconSize * 0.84f, cy + dy - iconSize * 0.20f)

            val drawFraction = clamp01(checkDrawSpring.x)
            if (drawFraction > 0.01f) {
                checkMeasure.setPath(checkPath, false)
                checkSegmentPath.reset()
                checkMeasure.getSegment(0f, checkMeasure.length * drawFraction, checkSegmentPath, true)
                checkPaint.color = withAlpha(successContentColor, dAlpha)
                checkPaint.strokeWidth = dp(2.4f)
                canvas.drawPath(checkSegmentPath, checkPaint)
            }

            if (successText.isNotEmpty()) {
                textPaint.color = withAlpha(successContentColor, dAlpha)
                val textX = startX + iconSize + gap + txtW / 2f
                val textY = cy + dy - (textPaint.descent() + textPaint.ascent()) / 2f
                canvas.drawText(successText, textX, textY, textPaint)
            }
        }

        canvas.restore()
    }

    override fun onDetachedFromWindow() {
        cancelPending()
        frameLoopRunning = false
        Choreographer.getInstance().removeFrameCallback(choreographerCallback)
        super.onDetachedFromWindow()
    }

    private fun ensureFrameLoop() {
        if (!frameLoopRunning) {
            frameLoopRunning = true
            lastFrameNanos = 0L
            Choreographer.getInstance().postFrameCallback(choreographerCallback)
        }
    }

    private fun schedule(delayMs: Long, action: () -> Unit) {
        lateinit var r: Runnable
        r = Runnable {
            pendingRunnables.remove(r)
            action()
        }
        pendingRunnables.add(r)
        handler.postDelayed(r, delayMs)
    }

    private fun cancelPending() {
        for (r in pendingRunnables) handler.removeCallbacks(r)
        pendingRunnables.clear()
    }

    private fun withAlpha(color: Int, alpha: Float): Int {
        val a = (clamp01(alpha) * Color.alpha(color)).toInt().coerceIn(0, 255)
        return (color and 0x00FFFFFF) or (a shl 24)
    }

    private fun clamp01(v: Float): Float = v.coerceIn(0f, 1f)
    private fun dp(v: Float): Float = v * resources.displayMetrics.density
    private fun sp(v: Float): Float = v * resources.displayMetrics.scaledDensity
}
