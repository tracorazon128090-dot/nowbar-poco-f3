package com.sweet.nowbar.xposed

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Merged native Face ID View for SystemUI:
 * - Combines the compact Dynamic Island pill + expressive Face ID brackets/glyph
 *   with Apple Face ID's 5 swirling ellipses, square morph, and 2-segment checkmark.
 * - Single checkmark in SUCCESS (no duplicate icon when collapsing back).
 * - Also supports `compactSquareMode = true` for 24dp card slots in NowBarPillView.
 */
class AppleFaceIdView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    enum class State { LOCKED, SCANNING, SUCCESS, FAILURE }

    companion object {
        const val DEFAULT_PILL_COLOR = 0xFF000000.toInt()
        const val DEFAULT_ACCENT_COLOR = 0xFF34D17A.toInt()
        const val FAILURE_COLOR = 0xFFFF5A5F.toInt()

        private val LINEAR = LinearInterpolator()
        private val BEZ_EASE_OUT_CUBIC = PathInterpolator(0.33f, 1.00f, 0.68f, 1.00f)
        private val BEZ_MORPH = PathInterpolator(0.63f, 0.00f, 0.64f, 0.88f)
    }

    var pillColor: Int = DEFAULT_PILL_COLOR
        set(value) {
            field = value
            invalidate()
        }

    var accentColor: Int = DEFAULT_ACCENT_COLOR
        set(value) {
            field = value
            invalidate()
        }

    var strokeWidthDp: Float = 0f
        set(value) {
            field = value
            invalidate()
        }

    var viewWidthDp: Float = 152f
        set(value) {
            field = max(20f, value)
            requestLayout()
            invalidate()
        }

    /** Scale multiplier for the camera overlay pill (1.0f = default). */
    var uiScale: Float = 1f
        set(value) {
            field = value.coerceIn(0.75f, 1.5f)
            requestLayout()
            invalidate()
        }

    /** When true, renders only the 24dp square icon (for NowBarPillView card). */
    var compactSquareMode: Boolean = false
        set(value) {
            field = value
            requestLayout()
            invalidate()
        }

    var showStatusText: Boolean = true
        set(value) {
            field = value
            invalidate()
        }

    var statusText: String? = null
        set(value) {
            field = value
            invalidate()
        }

    var onAnimationFinished: (() -> Unit)? = null

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private val rectF = RectF()
    private val ovalF = RectF()
    private val path = Path()

    private var currentState: State = State.LOCKED
    private var stateTimeSec: Float = 0f
    private var lastTickMs: Long = 0L

    // Morphing pill dimensions (in dp before uiScale)
    private var pillW = 64f
    private var pillH = 32f
    private var pillR = 16f
    private var targetW = 64f
    private var targetH = 32f
    private var targetR = 16f
    private var labelAlpha = 0f
    private var shakeX = 0f

    private var loopAnimator: ValueAnimator? = null

    fun setState(state: State) {
        if (currentState == state && loopAnimator?.isRunning == true) return
        currentState = state
        stateTimeSec = 0f
        lastTickMs = android.os.SystemClock.uptimeMillis()
        shakeX = 0f

        when (state) {
            State.LOCKED -> {
                targetW = 64f; targetH = 32f; targetR = 16f
                stopLoopIfSettled()
                startLoop(durationMs = 420L, infinite = false)
            }
            State.SCANNING -> {
                val hasText = showStatusText && !statusText.isNullOrBlank()
                targetW = if (hasText) 138f else 48f
                targetH = 36f; targetR = 18f
                startLoop(durationMs = 1000L, infinite = true)
            }
            State.SUCCESS -> {
                targetW = 108f; targetH = 108f; targetR = 30f
                startLoop(durationMs = 1850L, infinite = false)
            }
            State.FAILURE -> {
                val hasText = showStatusText && !statusText.isNullOrBlank()
                targetW = if (hasText) 134f else 48f
                targetH = 36f; targetR = 18f
                startLoop(durationMs = 600L, infinite = false)
            }
        }
        invalidate()
    }

    fun play(loop: Boolean = false) {
        setState(State.SCANNING)
        postDelayed({
            if (isAttachedToWindow) setState(State.SUCCESS)
        }, 1200L)
        if (loop) {
            onAnimationFinished = {
                postDelayed({ if (isAttachedToWindow) play(true) }, 600L)
            }
        }
    }

    fun reset() {
        loopAnimator?.cancel()
        loopAnimator = null
        currentState = State.LOCKED
        stateTimeSec = 0f
        pillW = 64f; pillH = 32f; pillR = 16f
        targetW = 64f; targetH = 32f; targetR = 16f
        labelAlpha = 0f
        shakeX = 0f
        invalidate()
    }

    fun isPlaying(): Boolean = loopAnimator?.isRunning == true

    private fun stopLoopIfSettled() {
        loopAnimator?.cancel()
        loopAnimator = null
    }

    private fun startLoop(durationMs: Long, infinite: Boolean) {
        loopAnimator?.cancel()
        lastTickMs = android.os.SystemClock.uptimeMillis()
        loopAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = LINEAR
            repeatCount = if (infinite) ValueAnimator.INFINITE else 0
            addUpdateListener {
                val now = android.os.SystemClock.uptimeMillis()
                val dt = ((now - lastTickMs) / 1000f).coerceIn(0.001f, 0.05f)
                lastTickMs = now
                stateTimeSec += dt
                stepPhysics(dt)
                invalidate()
            }
            if (!infinite) {
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) {
                        if (currentState == State.SUCCESS) {
                            onAnimationFinished?.invoke()
                        }
                    }
                })
            }
            start()
        }
    }

    private fun stepPhysics(dt: Float) {
        if (currentState == State.SUCCESS && stateTimeSec > 1.32f) {
            targetW = 64f; targetH = 32f; targetR = 16f
        }
        val speed = min(1f, 12f * dt)
        pillW += (targetW - pillW) * speed
        pillH += (targetH - pillH) * speed
        pillR += (targetR - pillR) * speed

        val showLbl = showStatusText && !statusText.isNullOrBlank() &&
            (currentState == State.SCANNING || currentState == State.FAILURE ||
                (currentState == State.SUCCESS && stateTimeSec <= 1.32f))
        labelAlpha += ((if (showLbl) 1f else 0f) - labelAlpha) * min(1f, 10f * dt)

        shakeX = if (currentState == State.FAILURE && stateTimeSec < 0.42f) {
            sin(stateTimeSec * 48f) * 6f * (1f - stateTimeSec / 0.42f)
        } else {
            0f
        }
    }

    override fun onDetachedFromWindow() {
        loopAnimator?.cancel()
        loopAnimator = null
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (compactSquareMode) {
            val s = dpToPx(viewWidthDp).toInt()
            setMeasuredDimension(resolveSize(s, widthMeasureSpec), resolveSize(s, heightMeasureSpec))
            return
        }
        val w = dpToPx(160f * uiScale).toInt()
        val h = dpToPx(134f * uiScale).toInt()
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(h, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        if (compactSquareMode) {
            drawCompactCardIcon(canvas)
            return
        }

        val scale = dpToPx(uiScale)
        val cx = width * 0.5f + shakeX * scale
        val topY = dpToPx(2f)
        val wPx = pillW * scale
        val hPx = pillH * scale
        val rPx = pillR * scale
        val left = cx - wPx * 0.5f
        val cy = topY + hPx * 0.5f

        // 1. Black Dynamic Island Pill
        bgPaint.color = pillColor
        rectF.set(left, topY, left + wPx, topY + hPx)
        canvas.drawRoundRect(rectF, rPx, rPx, bgPaint)

        // 2. Inner Icon(s)
        when (currentState) {
            State.LOCKED -> {
                drawBrackets(canvas, cx, cy, 18f * scale, Color.WHITE, 0.95f, scale)
                drawFaceGlyph(canvas, cx, cy, 18f * scale, Color.WHITE, 0.92f, false, scale)
            }
            State.SCANNING -> {
                val hasText = showStatusText && !statusText.isNullOrBlank()
                val iconX = if (hasText) left + 22f * scale else cx
                drawSwirlOrbs(canvas, iconX, cy, 10.5f * scale, stateTimeSec, accentColor, 0.92f, scale)
                drawFaceGlyph(canvas, iconX, cy, 14f * scale, Color.WHITE, 0.88f, false, scale)
            }
            State.SUCCESS -> {
                val checkProg = ((stateTimeSec - 0.12f) / 0.55f).coerceIn(0f, 1f)
                val fadeOut = if (stateTimeSec > 1.25f) (1f - (stateTimeSec - 1.25f) / 0.25f).coerceIn(0f, 1f) else 1f
                if (stateTimeSec < 0.25f) {
                    drawSwirlOrbs(canvas, cx, cy, 24f * scale, stateTimeSec, accentColor, 1f - stateTimeSec / 0.25f, scale)
                }
                if (fadeOut > 0.02f) {
                    drawAppleCheck(canvas, cx, cy, 24f * scale, checkProg, accentColor, fadeOut, scale)
                }
                if (stateTimeSec > 1.42f) {
                    val lockAlpha = ((stateTimeSec - 1.42f) / 0.25f).coerceIn(0f, 1f)
                    drawBrackets(canvas, cx, cy, 18f * scale, Color.WHITE, lockAlpha * 0.95f, scale)
                    drawFaceGlyph(canvas, cx, cy, 18f * scale, Color.WHITE, lockAlpha * 0.92f, false, scale)
                }
            }
            State.FAILURE -> {
                val hasText = showStatusText && !statusText.isNullOrBlank()
                val iconX = if (hasText) left + 22f * scale else cx
                drawBrackets(canvas, iconX, cy, 18f * scale, FAILURE_COLOR, 1f, scale)
                drawFaceGlyph(canvas, iconX, cy, 18f * scale, FAILURE_COLOR, 1f, true, scale)
            }
        }

        // 3. Status Text (inside wide pill for SCANNING/FAILURE, or centered below square for SUCCESS)
        val lbl = statusText
        if (labelAlpha > 0.02f && showStatusText && !lbl.isNullOrBlank()) {
            textPaint.textSize = 11.5f * scale
            textPaint.color = withAlpha(
                if (currentState == State.FAILURE) FAILURE_COLOR else Color.WHITE,
                labelAlpha
            )
            val fm = textPaint.fontMetrics
            val baselineOffset = -(fm.ascent + fm.descent) * 0.5f
            if (currentState == State.SUCCESS) {
                textPaint.textAlign = Paint.Align.CENTER
                val badgeY = topY + hPx + 14f * scale
                // Small dark pill behind "تم الفتح" so it's readable over any wallpaper
                val tw = textPaint.measureText(lbl)
                bgPaint.color = withAlpha(pillColor, labelAlpha * 0.82f)
                rectF.set(cx - tw * 0.5f - 10f * scale, badgeY - 10f * scale, cx + tw * 0.5f + 10f * scale, badgeY + 10f * scale)
                canvas.drawRoundRect(rectF, 999f, 999f, bgPaint)
                canvas.drawText(lbl, cx, badgeY + baselineOffset, textPaint)
            } else {
                textPaint.textAlign = Paint.Align.RIGHT
                canvas.drawText(lbl, left + wPx - 14f * scale, cy + baselineOffset, textPaint)
            }
        }
    }

    private fun drawCompactCardIcon(canvas: Canvas) {
        val cx = width * 0.5f
        val cy = height * 0.5f
        val s = min(width, height)
        val unit = s / 24f
        when (currentState) {
            State.LOCKED -> {
                drawBrackets(canvas, cx, cy, s * 0.78f, Color.WHITE, 0.95f, unit)
                drawFaceGlyph(canvas, cx, cy, s * 0.78f, Color.WHITE, 0.92f, false, unit)
            }
            State.SCANNING -> {
                drawSwirlOrbs(canvas, cx, cy, s * 0.42f, stateTimeSec, accentColor, 0.92f, unit)
                drawFaceGlyph(canvas, cx, cy, s * 0.62f, Color.WHITE, 0.88f, false, unit)
            }
            State.SUCCESS -> {
                val checkProg = ((stateTimeSec - 0.06f) / 0.48f).coerceIn(0f, 1f)
                drawAppleCheck(canvas, cx, cy, s * 0.40f, checkProg, accentColor, 1f, unit)
            }
            State.FAILURE -> {
                drawBrackets(canvas, cx, cy, s * 0.78f, FAILURE_COLOR, 1f, unit)
                drawFaceGlyph(canvas, cx, cy, s * 0.78f, FAILURE_COLOR, 1f, true, unit)
            }
        }
    }

    private fun drawBrackets(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        size: Float,
        color: Int,
        alpha: Float,
        scale: Float
    ) {
        if (alpha <= 0.01f) return
        strokePaint.color = withAlpha(color, alpha)
        strokePaint.strokeWidth = (if (strokeWidthDp > 0f) dpToPx(strokeWidthDp) else 2.2f * scale)
        val h = size * 0.5f
        val r = size * 0.22f
        val c = size * 0.28f

        val signs = arrayOf(-1f to -1f, 1f to -1f, 1f to 1f, -1f to 1f)
        for ((sx, sy) in signs) {
            path.reset()
            path.moveTo(cx + sx * h, cy + sy * (h - c))
            path.quadTo(cx + sx * h, cy + sy * h, cx + sx * (h - r), cy + sy * h)
            path.lineTo(cx + sx * (h - c), cy + sy * h)
            canvas.drawPath(path, strokePaint)
        }
    }

    private fun drawFaceGlyph(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        size: Float,
        color: Int,
        alpha: Float,
        frown: Boolean,
        scale: Float
    ) {
        if (alpha <= 0.01f) return
        val r = size * 0.26f
        dotPaint.color = withAlpha(color, alpha)
        val eyeR = 1.35f * scale
        canvas.drawCircle(cx - r * 0.65f, cy - r * 0.35f, eyeR, dotPaint)
        canvas.drawCircle(cx + r * 0.65f, cy - r * 0.35f, eyeR, dotPaint)

        strokePaint.color = withAlpha(color, alpha)
        strokePaint.strokeWidth = 1.9f * scale
        path.reset()
        path.moveTo(cx, cy - r * 0.3f)
        path.lineTo(cx, cy + r * 0.25f)
        path.lineTo(cx - r * 0.22f, cy + r * 0.25f)
        canvas.drawPath(path, strokePaint)

        path.reset()
        if (frown) {
            ovalF.set(cx - r * 0.45f, cy + r * 0.50f, cx + r * 0.45f, cy + r * 1.40f)
            path.addArc(ovalF, 212f, 116f)
        } else {
            ovalF.set(cx - r * 0.50f, cy - r * 0.15f, cx + r * 0.50f, cy + r * 0.85f)
            path.addArc(ovalF, 36f, 108f)
        }
        canvas.drawPath(path, strokePaint)
    }

    private fun drawSwirlOrbs(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        t: Float,
        color: Int,
        alpha: Float,
        scale: Float
    ) {
        if (alpha <= 0.01f) return
        for (i in 0 until 5) {
            val phase = t * (2.6f + i * 0.55f) + i * 1.25f
            val rx = radius * (0.78f + 0.22f * sin(phase * 1.3f))
            val ry = radius * (0.78f + 0.22f * cos(phase * 1.1f))
            canvas.save()
            canvas.translate(cx, cy)
            canvas.rotate((phase * 180f / PI.toFloat()))
            strokePaint.color = withAlpha(color, alpha * (0.28f + 0.14f * i))
            strokePaint.strokeWidth = (1.8f + if (i == 4) 0.8f else 0f) * scale
            ovalF.set(-rx, -ry, rx, ry)
            canvas.drawOval(ovalF, strokePaint)
            canvas.restore()
        }
    }

    private fun drawAppleCheck(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        progress: Float,
        color: Int,
        alpha: Float,
        scale: Float
    ) {
        if (alpha <= 0.01f) return
        strokePaint.color = withAlpha(color, alpha)
        strokePaint.strokeWidth = (if (strokeWidthDp > 0f) dpToPx(strokeWidthDp) else 3.0f * scale)
        canvas.drawCircle(cx, cy, radius, strokePaint)

        val p1 = BEZ_EASE_OUT_CUBIC.getInterpolation((progress / 0.35f).coerceIn(0f, 1f))
        val p2 = BEZ_EASE_OUT_CUBIC.getInterpolation(((progress - 0.30f) / 0.70f).coerceIn(0f, 1f))

        val x0 = cx - radius * 0.34f
        val y0 = cy + radius * 0.02f
        val x1 = cx - radius * 0.08f
        val y1 = cy + radius * 0.30f
        val x2 = cx + radius * 0.38f
        val y2 = cy - radius * 0.26f

        if (p1 > 0f) {
            path.reset()
            path.moveTo(x0, y0)
            path.lineTo(x0 + (x1 - x0) * p1, y0 + (y1 - y0) * p1)
            canvas.drawPath(path, strokePaint)
        }
        if (p2 > 0f) {
            path.reset()
            path.moveTo(x1, y1)
            path.lineTo(x1 + (x2 - x1) * p2, y1 + (y2 - y1) * p2)
            canvas.drawPath(path, strokePaint)
        }
    }

    private fun withAlpha(color: Int, alphaFraction: Float): Int {
        val baseA = (color ushr 24) and 0xFF
        val finalA = (baseA * alphaFraction.coerceIn(0f, 1f)).toInt().coerceIn(0, 255)
        return (color and 0x00FFFFFF) or (finalA shl 24)
    }

    private fun dpToPx(dp: Float): Float {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp,
            resources.displayMetrics
        )
    }
}
