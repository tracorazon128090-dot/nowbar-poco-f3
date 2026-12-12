package com.sweet.nowbar.xposed

import android.animation.ArgbEvaluator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Standalone, SystemUI-safe native Canvas "Copy button" animated pill built from
 * DesignBookmark's shared Motion Studies tokens (saved in design-references/loading-success.html).
 * Zero external dependencies, zero app resources, zero theme reliance.
 *
 * Note: designbookmark.com/motion-src/copy-button returned HTTP 403, so this uses the
 * shared DesignBookmark tokens already in the repo:
 * - Width (W):        k = 300f, c = 22f  -> dampingRatio ≈ 0.635
 * - Icon Pop (P):     k = 520f, c = 16f  -> dampingRatio ≈ 0.351 (--spring-pop)
 * - Label Fade (F):   k = 420f, c = 32f  -> dampingRatio ≈ 0.781 (--spring-fade)
 * - Green Mix (G):    k = 200f, c = 30f  -> dampingRatio ≈ 1.061
 * - Check Draw (K):   k = 180f, c = 20f  -> dampingRatio ≈ 0.745
 */
class CopyButtonPillView(context: Context) : View(context) {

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

    // Configurable texts (no hardcoded demo strings)
    var idleText: String = ""
        set(value) {
            field = value
            requestLayout()
            invalidate()
        }

    var copiedText: String = ""
        set(value) {
            field = value
            requestLayout()
            invalidate()
        }

    /** Optional text copied to clipboard automatically when tapped. */
    var textToCopy: String = ""

    // Configurable colors (defaults match NowBar / DesignBookmark dark tokens)
    var idleBackgroundColor: Int = Color.parseColor("#2AFFFFFF")
        set(value) {
            field = value
            invalidate()
        }

    var idleContentColor: Int = Color.WHITE
        set(value) {
            field = value
            invalidate()
        }

    var copiedBackgroundColor: Int = Color.parseColor("#34D17A")
        set(value) {
            field = value
            invalidate()
        }

    var copiedContentColor: Int = Color.parseColor("#04140A")
        set(value) {
            field = value
            invalidate()
        }

    var pillHeightDp: Float = 36f
        set(value) {
            field = value.coerceAtLeast(28f)
            requestLayout()
            invalidate()
        }

    var horizontalPaddingDp: Float = 14f
        set(value) {
            field = value.coerceAtLeast(8f)
            requestLayout()
            invalidate()
        }

    /** Fixed corner radius in px. If < 0f, uses full pill radius (height / 2f). */
    var cornerRadiusPx: Float = -1f
        set(value) {
            field = value
            invalidate()
        }

    var textSizeSp: Float = 12.5f
        set(value) {
            field = value
            textPaint.textSize = sp(value)
            requestLayout()
            invalidate()
        }

    var autoResetMs: Long = 1800L
    var onCopied: (() -> Unit)? = null

    private var isCopied = false
    private var lastFrameNanos = 0L
    private var frameLoopRunning = false
    private val handler = Handler(Looper.getMainLooper())
    private val argbEvaluator = ArgbEvaluator()
    private val resetRunnable = Runnable { reset() }

    private val widthSpring = Spring(0f, 300f, 22f)
    private val popSpring = Spring(1f, 520f, 16f)
    private val fadeSpring = Spring(0f, 420f, 32f)   // 0 = idle, 1 = copied
    private val greenSpring = Spring(0f, 200f, 30f)
    private val checkSpring = Spring(0f, 180f, 20f)
    private val allSprings = listOf(widthSpring, popSpring, fadeSpring, greenSpring, checkSpring)

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textSize = sp(textSizeSp)
        textAlign = Paint.Align.LEFT
    }

    private val pillRect = RectF()
    private val clipPath = Path()
    private val docRect = RectF()
    private val checkPath = Path()
    private val checkSeg = Path()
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

            invalidate()
            if (allSprings.all { it.isSettled() }) {
                frameLoopRunning = false
                lastFrameNanos = 0L
            } else {
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
    }

    init {
        setWillNotDraw(false)
        val initialW = computeTargetWidth(false)
        widthSpring.x = initialW
        widthSpring.t = initialW
        setOnClickListener { triggerCopied() }
    }

    fun triggerCopied() {
        if (textToCopy.isNotEmpty()) {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("Copied", textToCopy))
        }
        handler.removeCallbacks(resetRunnable)
        isCopied = true
        widthSpring.t = computeTargetWidth(true)
        fadeSpring.t = 1f
        greenSpring.t = 1f
        checkSpring.t = 1f
        popSpring.x = 0.86f
        popSpring.t = 1f
        onCopied?.invoke()
        if (autoResetMs > 0L) {
            handler.postDelayed(resetRunnable, autoResetMs)
        }
        ensureFrameLoop()
    }

    fun reset() {
        handler.removeCallbacks(resetRunnable)
        if (!isCopied) return
        isCopied = false
        widthSpring.t = computeTargetWidth(false)
        fadeSpring.t = 0f
        greenSpring.t = 0f
        checkSpring.t = 0f
        popSpring.x = 0.94f
        popSpring.t = 1f
        ensureFrameLoop()
    }

    private fun computeTargetWidth(copied: Boolean): Float {
        val label = if (copied) copiedText else idleText
        val iconSize = dp(16f)
        val gap = if (label.isNotEmpty()) dp(6f) else 0f
        val textW = if (label.isNotEmpty()) textPaint.measureText(label) else 0f
        return max(dp(pillHeightDp), iconSize + gap + textW + dp(horizontalPaddingDp) * 2f)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val maxW = (max(computeTargetWidth(false), computeTargetWidth(true)) + dp(12f)).toInt()
        val h = dp(pillHeightDp + 6f).toInt()
        setMeasuredDimension(resolveSize(maxW, widthMeasureSpec), resolveSize(h, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val h = dp(pillHeightDp)
        val w = max(h, widthSpring.x)
        val r = if (cornerRadiusPx >= 0f) cornerRadiusPx else h / 2f
        val popScale = popSpring.x.coerceIn(0.8f, 1.15f)

        canvas.save()
        canvas.scale(popScale, popScale, cx, cy)

        pillRect.set(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
        val g = clamp01(greenSpring.x)
        bgPaint.color = if (g > 0.01f) {
            argbEvaluator.evaluate(g, idleBackgroundColor, copiedBackgroundColor) as Int
        } else {
            idleBackgroundColor
        }
        canvas.drawRoundRect(pillRect, r, r, bgPaint)

        clipPath.reset()
        clipPath.addRoundRect(pillRect, r, r, Path.Direction.CW)
        canvas.clipPath(clipPath)

        val f = clamp01(fadeSpring.x)
        val idleAlpha = 1f - f
        val copiedAlpha = f

        // Idle state: two overlapping rounded squares (copy icon) + idleText
        if (idleAlpha > 0.01f) {
            val iconSize = dp(15f)
            val gap = if (idleText.isNotEmpty()) dp(6f) else 0f
            val txtW = if (idleText.isNotEmpty()) textPaint.measureText(idleText) else 0f
            val startX = cx - (iconSize + gap + txtW) / 2f
            val dy = -f * dp(8f)

            iconPaint.color = withAlpha(idleContentColor, idleAlpha)
            iconPaint.strokeWidth = dp(1.7f)
            val cr = dp(2.2f)
            // Back rectangle
            docRect.set(startX, cy + dy - iconSize * 0.48f, startX + iconSize * 0.66f, cy + dy + iconSize * 0.24f)
            canvas.drawRoundRect(docRect, cr, cr, iconPaint)
            // Front rectangle
            docRect.set(startX + iconSize * 0.30f, cy + dy - iconSize * 0.20f, startX + iconSize, cy + dy + iconSize * 0.50f)
            bgPaint.color = withAlpha(idleBackgroundColor, idleAlpha)
            canvas.drawRoundRect(docRect, cr, cr, bgPaint)
            canvas.drawRoundRect(docRect, cr, cr, iconPaint)

            if (idleText.isNotEmpty()) {
                textPaint.color = withAlpha(idleContentColor, idleAlpha)
                val ty = cy + dy - (textPaint.descent() + textPaint.ascent()) / 2f
                canvas.drawText(idleText, startX + iconSize + gap, ty, textPaint)
            }
        }

        // Copied state: self-drawing checkmark + copiedText
        if (copiedAlpha > 0.01f) {
            val iconSize = dp(16f)
            val gap = if (copiedText.isNotEmpty()) dp(6f) else 0f
            val txtW = if (copiedText.isNotEmpty()) textPaint.measureText(copiedText) else 0f
            val startX = cx - (iconSize + gap + txtW) / 2f
            val dy = (1f - f) * dp(8f)

            checkPath.reset()
            checkPath.moveTo(startX + iconSize * 0.14f, cy + dy + iconSize * 0.05f)
            checkPath.lineTo(startX + iconSize * 0.40f, cy + dy + iconSize * 0.30f)
            checkPath.lineTo(startX + iconSize * 0.88f, cy + dy - iconSize * 0.24f)

            val drawFrac = clamp01(checkSpring.x)
            if (drawFrac > 0.01f) {
                checkMeasure.setPath(checkPath, false)
                checkSeg.reset()
                checkMeasure.getSegment(0f, checkMeasure.length * drawFrac, checkSeg, true)
                iconPaint.color = withAlpha(copiedContentColor, copiedAlpha)
                iconPaint.strokeWidth = dp(2.2f)
                canvas.drawPath(checkSeg, iconPaint)
            }

            if (copiedText.isNotEmpty()) {
                textPaint.color = withAlpha(copiedContentColor, copiedAlpha)
                val ty = cy + dy - (textPaint.descent() + textPaint.ascent()) / 2f
                canvas.drawText(copiedText, startX + iconSize + gap, ty, textPaint)
            }
        }

        canvas.restore()
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacks(resetRunnable)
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

    private fun withAlpha(color: Int, alpha: Float): Int {
        val a = (clamp01(alpha) * Color.alpha(color)).toInt().coerceIn(0, 255)
        return (color and 0x00FFFFFF) or (a shl 24)
    }

    private fun clamp01(v: Float): Float = v.coerceIn(0f, 1f)
    private fun dp(v: Float): Float = v * resources.displayMetrics.density
    private fun sp(v: Float): Float = v * resources.displayMetrics.scaledDensity
}
