package com.sweet.nowbar.xposed

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.sweet.nowbar.model.NowBarActions
import com.sweet.nowbar.model.NowBarCard
import kotlin.math.abs

/**
 * Samsung One UI 7 style Now Bar pill + expandable card built programmatically
 * so it can run safely inside com.android.systemui without resource ID conflicts.
 */
class NowBarPillView(context: Context) : FrameLayout(context) {

    private val cards = mutableListOf<NowBarCard>()
    private var currentIndex = 0
    private var isExpanded = false
    private var allowedVisible = true

    private val autoCollapseHandler = Handler(Looper.getMainLooper())
    private val autoCollapseRunnable = Runnable { collapse() }

    private val container = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(14), dp(8), dp(14), dp(8))
        background = createPillBackground(false, Color.parseColor("#E616181F"))
        elevation = dp(10).toFloat()
    }

    private val compactRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private val artView = makeRoundedArtView(context, dp(28), dp(14).toFloat()).apply {
        visibility = View.GONE
    }

    private val iconView = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        setPadding(0, 0, dp(8), 0)
    }

    private val compactTitle = TextView(context).apply {
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        maxWidth = dp(185)
    }

    private val quickPlayBtn = TextView(context).apply {
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setPadding(dp(10), dp(2), dp(2), dp(2))
        visibility = View.GONE
        setOnClickListener { sendMediaCmd("toggle") }
    }

    private val dotsIndicator = TextView(context).apply {
        setTextColor(Color.parseColor("#99FFFFFF"))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        setPadding(dp(8), 0, 0, 0)
    }

    private val expandedSection = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        visibility = View.GONE
        setPadding(0, dp(10), 0, dp(4))
    }

    private val expandedSubtitle = TextView(context).apply {
        setTextColor(Color.parseColor("#CCFFFFFF"))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER
        setPadding(0, 0, 0, dp(10))
    }

    private val controlsRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
    }

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            toggleExpanded()
            return true
        }

        override fun onFling(
            e1: MotionEvent?,
            e2: MotionEvent,
            velocityX: Float,
            velocityY: Float
        ): Boolean {
            if (cards.size <= 1 || e1 == null) return false
            val dx = e2.x - e1.x
            val dy = e2.y - e1.y
            val horizontal = abs(dx) > abs(dy) && abs(dx) > dp(32) && abs(velocityX) > 120
            val vertical = abs(dy) > abs(dx) && abs(dy) > dp(24) && abs(velocityY) > 120
            if (horizontal || vertical) {
                val forward = if (abs(dx) > abs(dy)) dx < 0 else dy < 0
                currentIndex = if (forward) {
                    (currentIndex + 1) % cards.size
                } else {
                    (currentIndex - 1 + cards.size) % cards.size
                }
                scheduleAutoCollapseIfExpanded()
                render()
                return true
            }
            return false
        }
    })

    init {
        val artLp = LinearLayout.LayoutParams(dp(28), dp(28)).apply {
            marginEnd = dp(8)
        }
        compactRow.addView(artView, artLp)
        compactRow.addView(iconView)
        compactRow.addView(compactTitle)
        compactRow.addView(quickPlayBtn)
        compactRow.addView(dotsIndicator)

        expandedSection.addView(expandedSubtitle)
        expandedSection.addView(controlsRow)

        container.addView(compactRow)
        container.addView(expandedSection)

        val params = LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        )
        addView(container, params)

        setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_DOWN) {
                scheduleAutoCollapseIfExpanded()
            }
            gestureDetector.onTouchEvent(event)
            true
        }
        visibility = View.GONE
    }

    fun updateCard(card: NowBarCard) {
        val idx = cards.indexOfFirst { it.id == card.id }
        if (idx >= 0) {
            cards[idx] = card
        } else {
            cards.add(card)
        }
        if (currentIndex >= cards.size) currentIndex = 0
        render()
    }

    fun removeCard(id: String) {
        cards.removeAll { it.id == id }
        if (currentIndex >= cards.size) currentIndex = 0
        render()
    }

    fun setAllowedVisible(allowed: Boolean) {
        allowedVisible = allowed
        render()
    }

    fun collapse() {
        autoCollapseHandler.removeCallbacks(autoCollapseRunnable)
        if (isExpanded) {
            TransitionManager.beginDelayedTransition(
                this,
                AutoTransition().apply {
                    duration = 260L
                    interpolator = OvershootInterpolator(0.8f)
                }
            )
            isExpanded = false
            render()
        }
    }

    private fun toggleExpanded() {
        TransitionManager.beginDelayedTransition(
            this,
            AutoTransition().apply {
                duration = 260L
                interpolator = OvershootInterpolator(0.8f)
            }
        )
        isExpanded = !isExpanded
        scheduleAutoCollapseIfExpanded()
        render()
    }

    private fun scheduleAutoCollapseIfExpanded() {
        autoCollapseHandler.removeCallbacks(autoCollapseRunnable)
        if (isExpanded) {
            autoCollapseHandler.postDelayed(autoCollapseRunnable, 6000L)
        }
    }

    private fun render() {
        if (!allowedVisible || cards.isEmpty()) {
            visibility = View.GONE
            return
        }
        visibility = View.VISIBLE
        val card = cards[currentIndex]
        dotsIndicator.text = if (cards.size > 1) "${currentIndex + 1}/${cards.size}" else ""
        dotsIndicator.visibility = if (cards.size > 1) View.VISIBLE else View.GONE

        when (card) {
            is NowBarCard.Media -> {
                val bmp = card.artBytes?.let {
                    runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull()
                }
                if (bmp != null) {
                    val artSize = dp(if (isExpanded) 56 else 28)
                    artView.layoutParams = (artView.layoutParams as LinearLayout.LayoutParams).apply {
                        width = artSize
                        height = artSize
                        marginEnd = dp(10)
                    }
                    artView.setImageBitmap(bmp)
                    artView.visibility = View.VISIBLE
                    iconView.visibility = View.GONE
                    val accent = extractDarkAccentColor(bmp)
                    container.background = createMediaGradientBackground(isExpanded, accent)
                } else {
                    artView.visibility = View.GONE
                    iconView.visibility = View.VISIBLE
                    iconView.text = if (card.isPlaying) "🎵" else "⏸"
                    container.background = createPillBackground(isExpanded, Color.parseColor("#E616181F"))
                }

                compactTitle.text = card.title.ifBlank { "Media Playing" }
                quickPlayBtn.text = if (card.isPlaying) "⏸" else "▶"
                quickPlayBtn.visibility = if (isExpanded) View.GONE else View.VISIBLE
                expandedSubtitle.text = card.artist.ifBlank { card.packageName }
                buildMediaControls(card)
            }

            is NowBarCard.Timer -> {
                artView.visibility = View.GONE
                iconView.visibility = View.VISIBLE
                quickPlayBtn.visibility = View.GONE
                iconView.text = "⏱"
                container.background = createPillBackground(isExpanded, Color.parseColor("#E6241B12"))
                compactTitle.text = "${card.label}: ${card.remainingText}"
                expandedSubtitle.text = if (card.isRunning) "Timer Running" else "Timer Paused"
                buildOpenAppControl(card.packageName, "Open Clock")
            }

            is NowBarCard.Charging -> {
                artView.visibility = View.GONE
                iconView.visibility = View.VISIBLE
                quickPlayBtn.visibility = View.GONE
                iconView.text = if (card.isFastCharging) "⚡" else "🔋"
                val radius = dp(if (isExpanded) 26 else 32).toFloat()
                container.background = createChargingProgressBackground(card.level, radius)
                val wattSuffix = if (card.wattText.isNotBlank()) " · ${card.wattText}" else ""
                compactTitle.text = "${card.level}% · ${card.statusText}$wattSuffix"
                expandedSubtitle.text = if (card.isFastCharging) {
                    "Turbo / Fast Charging$wattSuffix"
                } else {
                    "Charging$wattSuffix"
                }
                controlsRow.removeAllViews()
            }
        }

        expandedSection.visibility = if (isExpanded) View.VISIBLE else View.GONE
    }

    private fun buildMediaControls(card: NowBarCard.Media) {
        controlsRow.removeAllViews()
        controlsRow.addView(createActionButton("⏮") { sendMediaCmd("prev") })
        controlsRow.addView(createActionButton(if (card.isPlaying) "⏸" else "▶") { sendMediaCmd("toggle") })
        controlsRow.addView(createActionButton("⏭") { sendMediaCmd("next") })
    }

    private fun buildOpenAppControl(pkg: String, label: String) {
        controlsRow.removeAllViews()
        controlsRow.addView(createActionButton(label) {
            val launch = context.packageManager.getLaunchIntentForPackage(pkg)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launch)
            }
        })
    }

    private fun createActionButton(text: String, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            this.text = text
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(dp(14), dp(6), dp(14), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#26FFFFFF"))
                cornerRadius = dp(18).toFloat()
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(6)
                marginEnd = dp(6)
            }
            layoutParams = lp
            setOnClickListener {
                scheduleAutoCollapseIfExpanded()
                onClick()
            }
        }
    }

    private fun sendMediaCmd(cmd: String) {
        val intent = Intent(NowBarActions.ACTION_MEDIA_CONTROL).apply {
            putExtra(NowBarActions.EXTRA_CMD, cmd)
        }
        context.sendBroadcast(intent)
    }

    private fun createPillBackground(expanded: Boolean, color: Int): GradientDrawable {
        return GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(if (expanded) 26 else 32).toFloat()
            setStroke(dp(1), Color.parseColor("#38FFFFFF"))
        }
    }

    private fun createMediaGradientBackground(expanded: Boolean, accentColor: Int): GradientDrawable {
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(accentColor, Color.parseColor("#E614161D"))
        ).apply {
            cornerRadius = dp(if (expanded) 26 else 32).toFloat()
            setStroke(dp(1), Color.parseColor("#44FFFFFF"))
        }
    }

    private fun extractDarkAccentColor(bitmap: Bitmap): Int {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)

        var rSum = 0f
        var gSum = 0f
        var bSum = 0f
        var count = 0

        for (i in pixels.indices step 4) {
            val pixel = pixels[i]
            val r = (pixel shr 16 and 0xFF).toFloat()
            val g = (pixel shr 8 and 0xFF).toFloat()
            val b = (pixel and 0xFF).toFloat()

            val brightness = (r + g + b) / 3f
            val max = maxOf(r, maxOf(g, b))
            val min = minOf(r, minOf(g, b))
            val saturation = if (max > 0f) (max - min) / max else 0f

            if (brightness < 140f && saturation > 0.2f) {
                rSum += r
                gSum += g
                bSum += b
                count++
            }
        }

        return if (count > 0) {
            Color.argb(
                235,
                ((rSum / count) * 0.65f).toInt().coerceIn(15, 255),
                ((gSum / count) * 0.65f).toInt().coerceIn(15, 255),
                ((bSum / count) * 0.65f).toInt().coerceIn(15, 255)
            )
        } else {
            Color.parseColor("#E61E2433")
        }
    }

    private fun createChargingProgressBackground(level: Int, radiusPx: Float): Drawable {
        val background = GradientDrawable().apply {
            setColor(Color.parseColor("#E616181F"))
            cornerRadius = radiusPx
            setStroke(dp(1), Color.parseColor("#38FFFFFF"))
        }

        val innerGradient = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(
                Color.parseColor("#554ECCA3"),
                Color.parseColor("#8822C55E")
            )
        ).apply {
            cornerRadius = radiusPx
        }

        val clipDrawable = ClipDrawable(
            innerGradient,
            Gravity.START,
            ClipDrawable.HORIZONTAL
        ).apply {
            setLevel(level.coerceIn(0, 100) * 100)
        }

        return LayerDrawable(arrayOf(background, clipDrawable))
    }

    private fun makeRoundedArtView(context: Context, sizePx: Int, cornerPx: Float): ImageView {
        return ImageView(context).apply {
            layoutParams = ViewGroup.LayoutParams(sizePx, sizePx)
            scaleType = ImageView.ScaleType.CENTER_CROP
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, cornerPx)
                }
            }
            clipToOutline = true
        }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }
}
