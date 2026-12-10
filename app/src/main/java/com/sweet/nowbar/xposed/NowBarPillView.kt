package com.sweet.nowbar.xposed

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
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

    private val container = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(16), dp(10), dp(16), dp(10))
        background = createPillBackground(false)
        elevation = dp(10).toFloat()
    }

    private val compactRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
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
        maxWidth = dp(200)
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
        setTextColor(Color.parseColor("#B3FFFFFF"))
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
            if (abs(dx) > dp(36) && abs(velocityX) > 150) {
                currentIndex = if (dx < 0) {
                    (currentIndex + 1) % cards.size
                } else {
                    (currentIndex - 1 + cards.size) % cards.size
                }
                render()
                return true
            }
            return false
        }
    })

    init {
        compactRow.addView(iconView)
        compactRow.addView(compactTitle)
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
        if (isExpanded) {
            isExpanded = false
            render()
        }
    }

    private fun toggleExpanded() {
        TransitionManager.beginDelayedTransition(this, AutoTransition().apply { duration = 220 })
        isExpanded = !isExpanded
        render()
    }

    private fun render() {
        if (!allowedVisible || cards.isEmpty()) {
            visibility = View.GONE
            return
        }
        visibility = View.VISIBLE
        val card = cards[currentIndex]
        container.background = createPillBackground(isExpanded)
        dotsIndicator.text = if (cards.size > 1) "${currentIndex + 1}/${cards.size}" else ""
        dotsIndicator.visibility = if (cards.size > 1) View.VISIBLE else View.GONE

        when (card) {
            is NowBarCard.Media -> {
                iconView.text = if (card.isPlaying) "🎵" else "⏸"
                compactTitle.text = card.title.ifBlank { "Media Playing" }
                expandedSubtitle.text = card.artist.ifBlank { card.packageName }
                buildMediaControls(card)
            }
            is NowBarCard.Timer -> {
                iconView.text = "⏱"
                compactTitle.text = "${card.label}: ${card.remainingText}"
                expandedSubtitle.text = if (card.isRunning) "Timer Running" else "Timer Paused"
                buildOpenAppControl(card.packageName, "Open Clock")
            }
            is NowBarCard.Charging -> {
                iconView.text = if (card.isFastCharging) "⚡" else "🔋"
                compactTitle.text = "${card.level}% · ${card.statusText}"
                expandedSubtitle.text = if (card.isFastCharging) "Turbo / Fast Charging" else "Charging"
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
            setOnClickListener { onClick() }
        }
    }

    private fun sendMediaCmd(cmd: String) {
        val intent = Intent(NowBarActions.ACTION_MEDIA_CONTROL).apply {
            putExtra(NowBarActions.EXTRA_CMD, cmd)
        }
        context.sendBroadcast(intent)
    }

    private fun createPillBackground(expanded: Boolean): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor("#E616181F"))
            cornerRadius = dp(if (expanded) 26 else 32).toFloat()
            setStroke(dp(1), Color.parseColor("#38FFFFFF"))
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
