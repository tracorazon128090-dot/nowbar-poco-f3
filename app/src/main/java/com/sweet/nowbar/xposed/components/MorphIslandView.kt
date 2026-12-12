package com.sweet.nowbar.xposed

import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Standalone, SystemUI-safe native "Morph Island" container View.
 * Zero external dependencies, zero app resources, zero theme reliance.
 *
 * Reference note: No React/TS files were attached to the request, so exact spring constants
 * come from the shared DesignBookmark Motion Studies tokens already saved in
 * design-references/loading-success.html:
 * - Width (growing/shrinking):  k = 380f, c = 24f  -> dampingRatio ≈ 0.616 (--island-w)
 * - Height (growing):           k = 300f, c = 22f  -> dampingRatio ≈ 0.635 (--island-h)
 * - Height (shrinking, stiffer):k = 420f, c = 28f  -> dampingRatio ≈ 0.683
 * - Squash kick:                k = 520f, c = 16f  -> dampingRatio ≈ 0.351 (--spring-pop)
 * - Fade / arrive stagger:      45ms (--stagger)
 * - Tall corner cap:            32dp (or 3x baseCornerRadiusDp, whichever is smaller)
 */
class MorphIslandView(context: Context) : FrameLayout(context) {

    private class Spring(var x: Float, var k: Float, var c: Float) {
        var v: Float = 0f
        var t: Float = x

        fun step(dt: Float) {
            val a = -k * (x - t) - c * v
            v += a * dt
            x += v * dt
        }

        fun snapToTarget() {
            x = t
            v = 0f
        }

        fun isSettled(): Boolean = abs(x - t) < 0.25f && abs(v) < 0.25f
    }

    // Configurable visual properties (defaults match NowBar dark card)
    var backgroundFillColor: Int = Color.parseColor("#FF14161D")
        set(value) {
            field = value
            bgDrawable.setColor(value)
            invalidate()
        }

    var strokeColor: Int = Color.parseColor("#38FFFFFF")
        set(value) {
            field = value
            bgDrawable.setStroke(dp(1f).toInt(), value)
            invalidate()
        }

    var baseCornerRadiusDp: Float = 10.67f
        set(value) {
            field = value.coerceAtLeast(4f)
            invalidateOutline()
        }

    var maxCornerRadiusDp: Float = 32f
        set(value) {
            field = value.coerceAtLeast(baseCornerRadiusDp)
            invalidateOutline()
        }

    private val bgDrawable = GradientDrawable().apply {
        setColor(backgroundFillColor)
        setStroke(dp(1f).toInt(), strokeColor)
    }

    private val slots = LinkedHashMap<String, View>()
    private var currentStateId: String? = null
    private var leavingStateId: String? = null

    private val widthSpring = Spring(0f, 380f, 24f)
    private val heightSpring = Spring(0f, 300f, 22f)
    private val squashXSpring = Spring(1f, 520f, 16f)
    private val squashYSpring = Spring(1f, 520f, 16f)
    private val allSprings = listOf(widthSpring, heightSpring, squashXSpring, squashYSpring)

    private var frameLoopRunning = false
    private var lastFrameNanos = 0L
    private var currentCornerRadius = dp(maxCornerRadiusDp)
    private val handler = Handler(Looper.getMainLooper())
    private var pendingArrive: Runnable? = null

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

            applyCurrentGeometry()

            val settled = allSprings.all { it.isSettled() }
            if (settled) {
                allSprings.forEach { it.snapToTarget() }
                applyCurrentGeometry()
                frameLoopRunning = false
                lastFrameNanos = 0L
            } else {
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
    }

    init {
        background = bgDrawable
        clipToOutline = true
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, currentCornerRadius)
            }
        }
        setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                kickSquash(0.03f)
            }
            false
        }
    }

    /** Registers a content slot for a given state id. */
    fun registerState(stateId: String, content: View) {
        slots.remove(stateId)?.let { removeView(it) }
        val lp = LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        )
        content.visibility = View.GONE
        content.alpha = 0f
        content.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        content.isFocusable = false
        content.isClickable = false
        slots[stateId] = content
        addView(content, lp)
    }

    fun getCurrentState(): String? = currentStateId

    /** Switches the active state slot and morphs the container to its measured size. */
    fun setState(stateId: String, statusAnnouncement: CharSequence? = null) {
        val nextView = slots[stateId] ?: return
        if (currentStateId == stateId) return

        val prevId = currentStateId
        val prevView = prevId?.let { slots[it] }
        currentStateId = stateId

        // Measure the target state content to get exact target pill dimensions
        val maxW = if (parent is View) (parent as View).width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels else resources.displayMetrics.widthPixels
        nextView.measure(
            MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(resources.displayMetrics.heightPixels, MeasureSpec.AT_MOST)
        )
        val targetW = max(dp(36f), nextView.measuredWidth.toFloat())
        val targetH = max(dp(32f), nextView.measuredHeight.toFloat())

        val reduceMotion = isReduceMotionEnabled()

        // Accessibility: immediately disable outgoing slot, enable incoming slot
        prevView?.let {
            it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            it.isFocusable = false
            it.isClickable = false
        }
        nextView.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        nextView.isFocusable = true
        nextView.isClickable = true
        if (!statusAnnouncement.isNullOrBlank()) {
            announceForAccessibility(statusAnnouncement)
        }

        // First state: snap without transition
        if (prevView == null) {
            widthSpring.t = targetW
            heightSpring.t = targetH
            widthSpring.snapToTarget()
            heightSpring.snapToTarget()
            nextView.visibility = View.VISIBLE
            nextView.alpha = 1f
            nextView.scaleX = 1f
            nextView.scaleY = 1f
            clearBlur(nextView)
            applyCurrentGeometry()
            return
        }

        // Cancel pending arrival if switching rapidly
        pendingArrive?.let { handler.removeCallbacks(it) }
        leavingStateId = prevId

        // Leaving state: fade out + shrink to 90% + subtle blur
        prevView.animate().cancel()
        if (!reduceMotion && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            prevView.setRenderEffect(RenderEffect.createBlurEffect(dp(3f), dp(3f), Shader.TileMode.CLAMP))
        }
        prevView.animate()
            .alpha(0f)
            .scaleX(if (reduceMotion) 1f else 0.90f)
            .scaleY(if (reduceMotion) 1f else 0.90f)
            .setDuration(if (reduceMotion) 90L else 120L)
            .withEndAction {
                if (currentStateId != prevId) {
                    prevView.visibility = View.GONE
                    clearBlur(prevView)
                }
            }
            .start()

        // Arriving state: a beat later (45ms stagger), fade in + grow from 90%
        nextView.animate().cancel()
        nextView.visibility = View.VISIBLE
        nextView.alpha = 0f
        nextView.scaleX = if (reduceMotion) 1f else 0.90f
        nextView.scaleY = if (reduceMotion) 1f else 0.90f
        clearBlur(nextView)
        val arrive = Runnable {
            if (currentStateId != stateId) return@Runnable
            nextView.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(if (reduceMotion) 110L else 180L)
                .start()
        }
        pendingArrive = arrive
        handler.postDelayed(arrive, if (reduceMotion) 0L else 45L)

        // Height is stiffer while shrinking (420/28) than while growing (300/22)
        val shrinkingH = targetH < heightSpring.x
        heightSpring.k = if (shrinkingH) 420f else 300f
        heightSpring.c = if (shrinkingH) 28f else 22f
        widthSpring.t = targetW
        heightSpring.t = targetH

        if (reduceMotion) {
            widthSpring.snapToTarget()
            heightSpring.snapToTarget()
            squashXSpring.snapToTarget()
            squashYSpring.snapToTarget()
            applyCurrentGeometry()
        } else {
            kickSquash(0.035f)
            ensureFrameLoop()
        }
    }

    private fun kickSquash(amount: Float) {
        if (isReduceMotionEnabled()) return
        squashXSpring.x = 1f + amount
        squashYSpring.x = 1f - amount
        squashXSpring.t = 1f
        squashYSpring.t = 1f
        ensureFrameLoop()
    }

    private fun applyCurrentGeometry() {
        val rawH = max(dp(32f), heightSpring.x)
        // Volume keeping: while height moves fast, width gives back up to 5%
        val hSpeedRatio = min(1f, abs(heightSpring.v) / 1400f)
        val volumeFactor = 1f - 0.05f * hSpeedRatio
        val rawW = max(dp(36f), widthSpring.x * volumeFactor)

        // Corners: full pill while short, capped at min(3x baseRadius, maxCornerRadius) when tall
        val capPx = min(dp(baseCornerRadiusDp * 3f), dp(maxCornerRadiusDp))
        currentCornerRadius = min(rawH / 2f, capPx)
        bgDrawable.cornerRadius = currentCornerRadius

        val lp = layoutParams
        if (lp != null) {
            val wInt = rawW.toInt()
            val hInt = rawH.toInt()
            if (lp.width != wInt || lp.height != hInt) {
                lp.width = wInt
                lp.height = hInt
                layoutParams = lp
            }
        }
        scaleX = squashXSpring.x.coerceIn(0.92f, 1.08f)
        scaleY = squashYSpring.x.coerceIn(0.92f, 1.08f)
        invalidateOutline()
    }

    private fun clearBlur(view: View) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            view.setRenderEffect(null)
        }
    }

    private fun isReduceMotionEnabled(): Boolean {
        return runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }

    private fun ensureFrameLoop() {
        if (!frameLoopRunning) {
            frameLoopRunning = true
            lastFrameNanos = 0L
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }
    }

    override fun onDetachedFromWindow() {
        pendingArrive?.let { handler.removeCallbacks(it) }
        frameLoopRunning = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        super.onDetachedFromWindow()
    }

    private fun dp(v: Float): Float = v * resources.displayMetrics.density
}
