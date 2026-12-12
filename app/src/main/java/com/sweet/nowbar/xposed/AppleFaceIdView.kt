package com.sweet.nowbar.xposed

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import kotlin.math.max
import kotlin.math.min

/**
 * Standalone, SystemUI-safe native rebuild of the "Apple Face ID" Lottie animation.
 *
 * Reference specs (from reference/face-id/Apple Face ID.json):
 * - Coordinate space: 440 x 370
 * - Frame rate: 60 fps, total frames: 167.2 (duration: 2787 ms)
 * - Layers:
 *   1. Face BG (pill/square container morphing 345x74 -> 289x289 -> 345x74)
 *   2. Circle 2, Circle 1, Circle 1 a, Circle 1b, Circle 1c (5 swirling ellipses, f27..f72 -> f130)
 *   3. Tick_Small & Tick_Large (2-segment checkmark draw, f72..f94 -> f130)
 *
 * No external libraries, no Compose, no Lottie runtime, and no app-resource dependencies.
 */
class AppleFaceIdView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    companion object {
        private const val REF_WIDTH = 440f
        private const val REF_HEIGHT = 300f
        private const val REF_TOP_CROP = 39f
        private const val COMPACT_CROP_SIZE = 156f
        private const val FPS = 60f
        private const val TOTAL_FRAMES = 167.2f
        const val TOTAL_DURATION_MS = 2787L

        // Default colors from NowBar's card palette (not the Lottie file's raw colors)
        const val DEFAULT_PILL_COLOR = 0xFF12141A.toInt()
        const val DEFAULT_ACCENT_COLOR = 0xFF34D17A.toInt()
        private const val DEFAULT_VIEW_WIDTH_DP = 104f

        private val LINEAR = LinearInterpolator()
        private val BEZ_EASE_OUT_CUBIC = PathInterpolator(0.33f, 1.00f, 0.68f, 1.00f)
        private val BEZ_MORPH_IN = PathInterpolator(0.63f, 0.00f, 0.64f, 0.88f)
        private val BEZ_MORPH_OUT = PathInterpolator(0.63f, 0.00f, 0.43f, 0.97f)
        private val BEZ_SETTLE = PathInterpolator(0.77f, 0.20f, 0.29f, 0.88f)
    }

    /** Background pill/square color (defaults to NowBar card dark surface). */
    var pillColor: Int = DEFAULT_PILL_COLOR
        set(value) {
            field = value
            bgPaint.color = value
            invalidate()
        }

    /** Ring & checkmark color (defaults to NowBar accent green). */
    var accentColor: Int = DEFAULT_ACCENT_COLOR
        set(value) {
            field = value
            invalidate()
        }

    /**
     * Multiplier or explicit stroke width in dp for the ring & checkmark.
     * When <= 0f, uses the Lottie-proportional stroke width (9 / 440 * viewWidth).
     */
    var strokeWidthDp: Float = 0f
        set(value) {
            field = value
            invalidate()
        }

    /** Preferred width in dp when layout_width is wrap_content. */
    var viewWidthDp: Float = DEFAULT_VIEW_WIDTH_DP
        set(value) {
            field = max(20f, value)
            requestLayout()
            invalidate()
        }

    /** When true, crops tightly to the central 156x156 icon region (ideal for small notification card slots). */
    var compactSquareMode: Boolean = false
        set(value) {
            field = value
            requestLayout()
            invalidate()
        }

    /** Color of the minimalist lock glyph shown in LOCKED idle state. */
    var idleLockColor: Int = 0xFFFFFFFF.toInt()
        set(value) {
            field = value
            invalidate()
        }

    var onAnimationFinished: (() -> Unit)? = null

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = pillColor
    }

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val bgRect = RectF()
    private val ovalRect = RectF()
    private val tickPath = Path()

    enum class State { LOCKED, SCANNING, SUCCESS, FAILURE }

    private var currentFrame: Float = 0f
    private var currentState: State = State.LOCKED
    private var animator: ValueAnimator? = null
    private var shakeAnimator: ValueAnimator? = null
    private var isLooping: Boolean = false
    private var overrideAccentColor: Int? = null

    fun setState(state: State) {
        if (currentState == state && animator?.isRunning == true) return
        currentState = state
        shakeAnimator?.cancel()
        translationX = 0f
        overrideAccentColor = null

        when (state) {
            State.LOCKED -> {
                isLooping = false
                animator?.cancel()
                animator = null
                currentFrame = 0f
                invalidate()
            }
            State.SCANNING -> {
                isLooping = true
                animator?.cancel()
                val startFrame = if (currentFrame in 27f..66f) currentFrame else 0f
                if (startFrame < 27f) {
                    // Expand pill -> square (f0..f27), then loop swirling circles (f27..f66)
                    animator = ValueAnimator.ofFloat(startFrame, 27f).apply {
                        duration = ((27f - startFrame) / FPS * 1000f).toLong().coerceAtLeast(120L)
                        interpolator = LINEAR
                        addUpdateListener { anim ->
                            currentFrame = anim.animatedValue as Float
                            invalidate()
                        }
                        addListener(object : AnimatorListenerAdapter() {
                            override fun onAnimationEnd(animation: Animator) {
                                if (currentState == State.SCANNING) {
                                    startScanningLoop()
                                }
                            }
                        })
                        start()
                    }
                } else {
                    startScanningLoop()
                }
            }
            State.SUCCESS -> {
                isLooping = false
                animator?.cancel()
                val startFrame = if (currentFrame in 60f..72f) currentFrame else 66f
                animator = ValueAnimator.ofFloat(startFrame, TOTAL_FRAMES).apply {
                    duration = ((TOTAL_FRAMES - startFrame) / FPS * 1000f).toLong().coerceAtLeast(400L)
                    interpolator = LINEAR
                    addUpdateListener { anim ->
                        currentFrame = anim.animatedValue as Float
                        invalidate()
                    }
                    addListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            onAnimationFinished?.invoke()
                        }
                    })
                    start()
                }
            }
            State.FAILURE -> {
                isLooping = false
                animator?.cancel()
                currentFrame = 27f
                overrideAccentColor = 0xFFFF5A5F.toInt()
                invalidate()
                val amp = dpToPx(6f)
                shakeAnimator = ValueAnimator.ofFloat(0f, -amp, amp, -amp * 0.6f, amp * 0.6f, 0f).apply {
                    duration = 380L
                    addUpdateListener { anim ->
                        translationX = anim.animatedValue as Float
                    }
                    start()
                }
            }
        }
    }

    private fun startScanningLoop() {
        animator?.cancel()
        animator = ValueAnimator.ofFloat(27f, 66f).apply {
            duration = ((66f - 27f) / FPS * 1000f).toLong() // 650 ms
            interpolator = LINEAR
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { anim ->
                currentFrame = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun play(loop: Boolean = false) {
        isLooping = loop
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, TOTAL_FRAMES).apply {
            duration = TOTAL_DURATION_MS
            interpolator = LINEAR
            repeatCount = if (loop) ValueAnimator.INFINITE else 0
            addUpdateListener { anim ->
                currentFrame = anim.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (!isLooping) {
                        onAnimationFinished?.invoke()
                    }
                }
            })
            start()
        }
    }

    fun reset() {
        animator?.cancel()
        animator = null
        currentFrame = 0f
        invalidate()
    }

    fun isPlaying(): Boolean = animator?.isRunning == true

    /** Seek directly to a normalized progress [0f..1f] for deterministic inspection/testing. */
    fun setProgress(progress: Float) {
        val clamped = min(1f, max(0f, progress))
        currentFrame = clamped * TOTAL_FRAMES
        invalidate()
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        shakeAnimator?.cancel()
        shakeAnimator = null
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val defaultW = dpToPx(viewWidthDp).toInt()
        val desiredW = resolveSize(defaultW, widthMeasureSpec)
        val aspect = if (compactSquareMode) 1f else (REF_HEIGHT / REF_WIDTH)
        val desiredH = resolveSize((desiredW * aspect).toInt(), heightMeasureSpec)
        setMeasuredDimension(desiredW, desiredH)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        val scale: Float
        val offsetX: Float
        val offsetY: Float
        if (compactSquareMode) {
            scale = min(width / COMPACT_CROP_SIZE, height / COMPACT_CROP_SIZE)
            offsetX = width * 0.5f - 219.5f * scale
            offsetY = height * 0.5f - 184.5f * scale
        } else {
            scale = min(width / REF_WIDTH, height / REF_HEIGHT)
            offsetX = (width - REF_WIDTH * scale) * 0.5f
            offsetY = -REF_TOP_CROP * scale
        }

        val strokeScale = if (strokeWidthDp > 0f) {
            (dpToPx(strokeWidthDp) / scale) / 9f
        } else {
            1f
        }

        canvas.save()
        canvas.translate(offsetX, offsetY)
        canvas.scale(scale, scale)

        // 1. Face BG (pill -> square -> pill) - skipped in compactSquareMode when pillColor is transparent
        if (!compactSquareMode || (pillColor ushr 24) > 0) {
            drawFaceBg(canvas, currentFrame)
        }

        // 1b. Idle Lock glyph during LOCKED / early transition (f0..f15)
        if (currentFrame < 15f && currentState != State.FAILURE) {
            val lockAlpha = 1f - (currentFrame / 15f)
            val lockCx = 219.5f
            val lockCy = if (compactSquareMode) 184.5f else 76f
            val lockScale = if (compactSquareMode) 1.55f else 0.92f
            drawIdleLock(canvas, lockCx, lockCy, lockScale, lockAlpha)
        }

        // 2. Five swirling ellipse layers (f27..f130)
        if (currentFrame >= 27f && currentFrame < 130f) {
            for (layer in CIRCLE_LAYERS) {
                drawCircleLayer(canvas, currentFrame, layer, strokeScale)
            }
        }

        // 3. Checkmark (Tick_Small + Tick_Large, f72..f130)
        if (currentFrame >= 72f && currentFrame < 130f) {
            drawCheckmark(canvas, currentFrame, strokeScale)
        }

        canvas.restore()
    }

    private fun drawIdleLock(canvas: Canvas, cx: Float, cy: Float, s: Float, alpha: Float) {
        if (alpha <= 0.01f) return
        tickPaint.color = withAlpha(idleLockColor, alpha * 0.92f)
        tickPaint.strokeWidth = 4.2f * s

        // Shackle arc
        val sw = 18f * s
        val sh = 18f * s
        ovalRect.set(cx - sw * 0.5f, cy - 17f * s, cx + sw * 0.5f, cy - 17f * s + sh)
        canvas.drawArc(ovalRect, 180f, 180f, false, tickPaint)

        // Shackle legs
        canvas.drawLine(cx - sw * 0.5f, cy - 8f * s, cx - sw * 0.5f, cy - 3f * s, tickPaint)
        canvas.drawLine(cx + sw * 0.5f, cy - 8f * s, cx + sw * 0.5f, cy - 3f * s, tickPaint)

        // Lock body
        val bw = 28f * s
        val bh = 21f * s
        bgRect.set(cx - bw * 0.5f, cy - 3f * s, cx + bw * 0.5f, cy - 3f * s + bh)
        bgPaint.color = withAlpha(idleLockColor, alpha * 0.92f)
        canvas.drawRoundRect(bgRect, 5f * s, 5f * s, bgPaint)
    }

    // ---- Layer 8: Face BG ----
    private data class BgKeyframe(
        val f: Float,
        val w: Float,
        val h: Float,
        val r: Float,
        val cx: Float,
        val cy: Float,
        val interp: android.view.animation.Interpolator
    )

    private val bgKeyframes = arrayOf(
        BgKeyframe(0f, 345f, 74f, 37f, 219.5f, 76f, LINEAR),
        BgKeyframe(6f, 269f, 77f, 37f, 219.5f, 77.5f, BEZ_EASE_OUT_CUBIC),
        BgKeyframe(15f, 253f, 74f, 37f, 219.5f, 77f, BEZ_MORPH_IN),
        BgKeyframe(27f, 289f, 289f, 79f, 219.5f, 184.5f, LINEAR),
        BgKeyframe(118f, 289f, 289f, 79f, 219.5f, 184.5f, BEZ_MORPH_IN),
        BgKeyframe(130f, 289f, 66f, 33f, 219.5f, 73f, BEZ_MORPH_OUT),
        BgKeyframe(136f, 289f, 80f, 40f, 219.5f, 80f, BEZ_SETTLE),
        BgKeyframe(154f, 345f, 74f, 37f, 219.5f, 76f, LINEAR),
        BgKeyframe(TOTAL_FRAMES, 345f, 74f, 37f, 219.5f, 76f, LINEAR)
    )

    private fun drawFaceBg(canvas: Canvas, f: Float) {
        var idx = 0
        while (idx < bgKeyframes.size - 2 && f >= bgKeyframes[idx + 1].f) {
            idx++
        }
        val a = bgKeyframes[idx]
        val b = bgKeyframes[idx + 1]
        val span = max(0.0001f, b.f - a.f)
        val rawT = min(1f, max(0f, (f - a.f) / span))
        val t = a.interp.getInterpolation(rawT)

        val w = lerp(a.w, b.w, t)
        val h = lerp(a.h, b.h, t)
        val r = lerp(a.r, b.r, t)
        val cx = lerp(a.cx, b.cx, t)
        val cy = lerp(a.cy, b.cy, t)

        bgRect.set(cx - w * 0.5f, cy - h * 0.5f, cx + w * 0.5f, cy + h * 0.5f)
        bgPaint.color = pillColor
        canvas.drawRoundRect(bgRect, r, r, bgPaint)
    }

    // ---- Layers 3..7: Swirling Circles ----
    private data class CircleKf(
        val f: Float,
        val w: Float,
        val h: Float,
        val ax: Float,
        val ay: Float,
        val px: Float,
        val py: Float,
        val rotDeg: Float,
        val opacityPct: Float,
        val strokeW: Float
    )

    private fun drawCircleLayer(
        canvas: Canvas,
        f: Float,
        kfs: Array<CircleKf>,
        strokeScale: Float
    ) {
        var idx = 0
        while (idx < kfs.size - 2 && f >= kfs[idx + 1].f) {
            idx++
        }
        val a = kfs[idx]
        val b = kfs[idx + 1]
        val span = max(0.0001f, b.f - a.f)
        val rawT = min(1f, max(0f, (f - a.f) / span))
        val t = if (a.f >= 118f) BEZ_MORPH_IN.getInterpolation(rawT) else rawT

        val opacity = lerp(a.opacityPct, b.opacityPct, t) / 100f
        if (opacity <= 0.005f) return

        val w = lerp(a.w, b.w, t)
        val h = lerp(a.h, b.h, t)
        val ax = lerp(a.ax, b.ax, t)
        val ay = lerp(a.ay, b.ay, t)
        val px = lerp(a.px, b.px, t)
        val py = lerp(a.py, b.py, t)
        val rot = lerp(a.rotDeg, b.rotDeg, t)
        val sw = lerp(a.strokeW, b.strokeW, t) * strokeScale

        val activeAccent = overrideAccentColor ?: accentColor
        ringPaint.color = withAlpha(activeAccent, opacity)
        ringPaint.strokeWidth = sw

        canvas.save()
        canvas.translate(px, py)
        canvas.rotate(rot)
        canvas.translate(-ax, -ay)
        ovalRect.set(0f, 0f, w, h)
        canvas.drawOval(ovalRect, ringPaint)
        canvas.restore()
    }

    // ---- Layers 1..2: Checkmark (Tick_Small + Tick_Large) ----
    private fun drawCheckmark(canvas: Canvas, f: Float, strokeScale: Float) {
        val fadeAlpha = when {
            f < 118f -> 1f
            f >= 130f -> 0f
            else -> {
                val t = BEZ_MORPH_IN.getInterpolation((f - 118f) / 12f)
                1f - t
            }
        }
        if (fadeAlpha <= 0.005f) return

        tickPaint.strokeWidth = 9f * strokeScale

        // Tick_Small: draws from f72 -> f76 (easeOutCubic), local coords centered on anchor (9, 10.5) at pos (205, 198.5)
        // Start point in canvas: (196, 188), End point in canvas: (214, 209)
        val activeAccent = overrideAccentColor ?: accentColor
        if (f >= 72f) {
            val tSmall = if (f >= 76f) 1f else BEZ_EASE_OUT_CUBIC.getInterpolation((f - 72f) / 4f)
            tickPaint.color = withAlpha(activeAccent, tSmall * fadeAlpha)
            val x0 = 196f
            val y0 = 188f
            val x1 = lerp(x0, 214f, tSmall)
            val y1 = lerp(y0, 209f, tSmall)
            tickPath.reset()
            tickPath.moveTo(x0, y0)
            tickPath.lineTo(x1, y1)
            canvas.drawPath(tickPath, tickPaint)
        }

        // Tick_Large: draws from f76 -> f94 (easeOutCubic), local coords centered on anchor (15.25, 20.5) at pos (229.25, 188.5)
        // Start point in canvas: (214, 209), End point in canvas: (244.5, 168)
        if (f >= 76f) {
            val tLarge = if (f >= 94f) 1f else BEZ_EASE_OUT_CUBIC.getInterpolation((f - 76f) / 18f)
            tickPaint.color = withAlpha(activeAccent, tLarge * fadeAlpha)
            val x0 = 214f
            val y0 = 209f
            val x1 = lerp(x0, 244.5f, tLarge)
            val y1 = lerp(y0, 168f, tLarge)
            tickPath.reset()
            tickPath.moveTo(x0, y0)
            tickPath.lineTo(x1, y1)
            canvas.drawPath(tickPath, tickPaint)
        }
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    private fun withAlpha(color: Int, alphaFraction: Float): Int {
        val baseA = (color ushr 24) and 0xFF
        val finalA = (baseA * min(1f, max(0f, alphaFraction))).toInt().coerceIn(0, 255)
        return (color and 0x00FFFFFF) or (finalA shl 24)
    }

    private fun dpToPx(dp: Float): Float {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp,
            resources.displayMetrics
        )
    }

    // Exact per-frame keyframes extracted from Apple Face ID.json for Circle 2, 1, 1a, 1b, 1c
    private val CIRCLE_LAYERS: Array<Array<CircleKf>> = arrayOf(
        // Circle 2
        arrayOf(
            CircleKf(27f, 123.14f, 112.4f, 61.57f, 56.2f, 214.64f, 189.05f, -7.81f, 7f, 9f),
            CircleKf(33f, 74.28f, 130f, 37.14f, 65f, 213.63f, 194.45f, -7.81f, 42f, 9f),
            CircleKf(39f, 26f, 130f, 13f, 65f, 214.16f, 182.12f, 26f, 87f, 9f),
            CircleKf(45f, 107.12f, 130f, 53.56f, 65f, 216.95f, 179f, 63.39f, 87f, 9f),
            CircleKf(51f, 130f, 130f, 65f, 65f, 216.92f, 178.93f, 63.39f, 87f, 9f),
            CircleKf(60f, 130f, 100f, 65f, 50f, 206.24f, 184.34f, 96.05f, 21f, 16f),
            CircleKf(66f, 130f, 130f, 65f, 65f, 213f, 185f, 0f, 0f, 9f),
            CircleKf(130f, 130f, 130f, 65f, 65f, 213f, 185f, 0f, 0f, 9f)
        ),
        // Circle 1
        arrayOf(
            CircleKf(27f, 144f, 86f, 72f, 43f, 220f, 185f, 0f, 13f, 9f),
            CircleKf(33f, 130f, 54f, 65f, 27f, 220f, 193f, 0f, 42f, 9f),
            CircleKf(39f, 130f, 43.5f, 65f, 21.76f, 220.06f, 184.49f, -11.7f, 87f, 9f),
            CircleKf(45f, 130f, 34f, 65f, 17.03f, 220.06f, 184.49f, -86.79f, 38f, 9f),
            CircleKf(51f, 130f, 6.3f, 65f, 3.17f, 220.06f, 184.49f, -101.83f, 46f, 9f),
            CircleKf(60f, 131.4f, 133f, 65.7f, 66.49f, 216.58f, 186.7f, -83.91f, 23f, 9f),
            CircleKf(66f, 130f, 130f, 65f, 65f, 220f, 185f, 0f, 87f, 9f),
            CircleKf(118f, 130f, 130f, 65f, 65f, 220f, 185f, 0f, 87f, 9f),
            CircleKf(130f, 130f, 130f, 65f, 65f, 220f, 185f, 0f, 0f, 9f)
        ),
        // Circle 1 a
        arrayOf(
            CircleKf(27f, 144f, 64f, 72f, 32f, 220f, 185f, 0f, 58f, 9f),
            CircleKf(33f, 144f, 64f, 72f, 32f, 219.71f, 193.37f, 60.49f, 22f, 14f),
            CircleKf(39f, 134f, 55.5f, 67f, 27.77f, 220.29f, 183.86f, 103.66f, 100f, 4f),
            CircleKf(45f, 134f, 59.8f, 67f, 29.91f, 220.29f, 183.87f, 98.24f, 100f, 2f),
            CircleKf(51f, 134f, 36.6f, 67f, 18.31f, 220.29f, 183.87f, 79.26f, 100f, 2f),
            CircleKf(60f, 134f, 115.7f, 67f, 57.85f, 212.13f, 185.41f, 79.26f, 100f, 2f),
            CircleKf(66f, 134f, 131.2f, 67f, 65.58f, 220.29f, 183.87f, 79.26f, 100f, 5f),
            CircleKf(72f, 134f, 131.2f, 67f, 65.58f, 220.29f, 183.87f, 79.26f, 5f, 5f),
            CircleKf(118f, 134f, 131.2f, 67f, 65.58f, 220.29f, 183.87f, 79.26f, 5f, 5f),
            CircleKf(130f, 134f, 131.2f, 67f, 65.58f, 220.29f, 183.87f, 79.26f, 0f, 5f)
        ),
        // Circle 1b
        arrayOf(
            CircleKf(27f, 144f, 64f, 72f, 32f, 216.22f, 188.11f, -6.64f, 26f, 3f),
            CircleKf(33f, 144f, 64f, 72f, 32f, 219.71f, 193.37f, 60.49f, 22f, 14f),
            CircleKf(39f, 140.4f, 79.7f, 70.21f, 39.85f, 221.18f, 186.7f, 100.44f, 100f, 4f),
            CircleKf(45f, 140.4f, 88.3f, 70.21f, 44.18f, 221.18f, 186.69f, 100.44f, 100f, 4f),
            CircleKf(51f, 140.4f, 96f, 70.21f, 47.99f, 221.18f, 186.69f, 79.25f, 100f, 7f),
            CircleKf(60f, 136.4f, 115.2f, 68.2f, 57.61f, 216.57f, 185.52f, 79.25f, 78f, 7f),
            CircleKf(66f, 136.4f, 132.1f, 68.2f, 66.06f, 219.6f, 184.94f, 79.25f, 78f, 1f),
            CircleKf(72f, 136.4f, 132.1f, 68.2f, 66.06f, 219.6f, 184.94f, 79.25f, 0f, 1f),
            CircleKf(130f, 136.4f, 132.1f, 68.2f, 66.06f, 219.6f, 184.94f, 79.25f, 0f, 1f)
        ),
        // Circle 1c
        arrayOf(
            CircleKf(27f, 144f, 64f, 72f, 32f, 216.22f, 188.11f, 193.91f, 100f, 3f),
            CircleKf(33f, 144f, 64f, 72f, 32f, 216.22f, 188.11f, 210.14f, 100f, 4f),
            CircleKf(39f, 144f, 139.7f, 72f, 69.83f, 220.98f, 183.72f, 238.92f, 100f, 4f),
            CircleKf(45f, 133.2f, 109.6f, 66.58f, 54.8f, 220.98f, 183.72f, 254.95f, 100f, 4f),
            CircleKf(51f, 133.2f, 82.6f, 66.58f, 41.29f, 220.98f, 183.72f, 254.95f, 26f, 9f),
            CircleKf(60f, 133.2f, 127.5f, 66.58f, 63.76f, 206.87f, 185.86f, 254.95f, 10f, 9f),
            CircleKf(66f, 133.2f, 130.6f, 66.58f, 65.3f, 216.35f, 187.26f, 254.95f, 3f, 9f),
            CircleKf(118f, 133.2f, 130.6f, 66.58f, 65.3f, 216.35f, 187.26f, 254.95f, 3f, 9f),
            CircleKf(130f, 133.2f, 130.6f, 66.58f, 65.3f, 216.35f, 187.26f, 254.95f, 0f, 9f)
        )
    )
}
