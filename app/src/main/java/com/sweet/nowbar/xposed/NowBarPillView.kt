package com.sweet.nowbar.xposed

import android.animation.ObjectAnimator
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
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
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.transition.ChangeBounds
import android.transition.Fade
import android.transition.TransitionManager
import android.transition.TransitionSet
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.sweet.nowbar.model.NowBarActions
import com.sweet.nowbar.model.NowBarCard
import kotlin.math.abs

/**
 * Samsung Galaxy S25 One UI 7 style Now Bar pill + stacked card peek + expandable card.
 */
class NowBarPillView(context: Context) : FrameLayout(context) {

    private val cards = mutableListOf<NowBarCard>()
    private var currentIndex = 0
    private var isExpanded = false
    private var allowedVisible = true
    private var isPrivacyLocked = false
    private var lockIconMode = 0 // 0 = camera only, 1 = card only, 2 = both
    private var smartPrivacyEnabled = false
    private var smartPrivacyApps: Set<String> = emptySet()
    private var autoCollapseDelayMs = 4000L
    private var activeReplyNotifKey: String = ""
    private var miniMode = false
    private var miniSizeMode = 1 // 0 = slim (144dp), 1 = medium (168dp), 2 = full (216dp)
    private var isAodMode = false
    private var pillTheme = 0 // 0=dark, 1=glass, 2=tinted, 3=follow system
    private var useMonetAccent = false
    private var romAnimScale = 1.0f
    private var isPowerSaveMode = false
    private var edgeRoundingPct = 100
    private var maxWidthPct = 100
    private var showAsNotch = false
    private var quickAnim = false
    private var autoColor = true
    private var wasChargingActive = false
    private var isDraggingPosition = false
    private var lastRawX = 0f
    private var lastRawY = 0f

    var onPositionDragged: ((dx: Int, dy: Int, finished: Boolean) -> Unit)? = null
    var onFocusRequested: ((Boolean) -> Unit)? = null
    var onUserInteraction: (() -> Unit)? = null
    var onExpandedChanged: ((Boolean) -> Unit)? = null
    var onDismissRequested: (() -> Unit)? = null
    var onOpenCardRequested: ((PendingIntent?, String, String) -> Unit)? = null

    private val autoCollapseHandler = Handler(Looper.getMainLooper())
    private val autoCollapseRunnable = Runnable { collapse() }
    private val bitmapCache = object : android.util.LruCache<Int, Bitmap>(16) {}
    private val accentCache = HashMap<Int, Int>()
    private val callTickRunnable = object : Runnable {
        override fun run() {
            val call = cards.getOrNull(currentIndex) as? NowBarCard.Call ?: return
            if (visibility == View.VISIBLE) {
                val elapsedSec = ((System.currentTimeMillis() - call.startTimeMs) / 1000L).coerceAtLeast(0L)
                val timerStr = String.format("%02d:%02d", elapsedSec / 60L, elapsedSec % 60L)
                val isSlimMini = miniMode && !isExpanded
                compactTitle.text = if (isSlimMini) timerStr else call.callerName
                compactSub.text = if (isExpanded) "${call.statusText} • $timerStr" else timerStr
                autoCollapseHandler.postDelayed(this, 1000L)
            }
        }
    }

    private fun decodeCachedBitmap(bytes: ByteArray?): Bitmap? {
        if (bytes == null || bytes.isEmpty()) return null
        val key = bytes.contentHashCode()
        bitmapCache.get(key)?.let { return it }
        val bmp = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull() ?: return null
        bitmapCache.put(key, bmp)
        return bmp
    }

    private fun getCachedAccent(bytes: ByteArray?, bmp: Bitmap): Int {
        if (bytes == null || bytes.isEmpty()) return extractDarkAccentColor(bmp)
        val key = bytes.contentHashCode()
        accentCache[key]?.let { return it }
        val col = extractDarkAccentColor(bmp)
        if (accentCache.size > 32) accentCache.clear()
        accentCache[key] = col
        return col
    }

    // Subtle 2-layer stacked card peek underneath when multiple cards are active (One UI 7 Now Bar depth)
    private val stackPeek2 = View(context).apply {
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#3D1C1E26"))
            cornerRadius = dp(26).toFloat()
            setStroke(dp(1), Color.parseColor("#18FFFFFF"))
        }
        visibility = View.GONE
    }
    private val stackPeek = View(context).apply {
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#661C1E26"))
            cornerRadius = dp(28).toFloat()
            setStroke(dp(1), Color.parseColor("#22FFFFFF"))
        }
        visibility = View.GONE
    }

    private val container = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        minimumWidth = dp(200)
        setPadding(dp(12), dp(7), dp(12), dp(7))
        background = createPillBackground(false, Color.parseColor("#FF12141A"))
        elevation = dp(12).toFloat()
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val r = dp(if (isExpanded) 24 else 30).toFloat()
                outline.setRoundRect(0, 0, view.width, view.height, r)
            }
        }
        clipToOutline = true
    }

    private val compactRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private val artView = makeRoundedArtView(context, dp(34), dp(17).toFloat()).apply {
        visibility = View.GONE
    }

    private val iconBadge = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(6), dp(6), dp(6), dp(6))
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#24FFFFFF"))
            shape = GradientDrawable.OVAL
        }
    }

    private val textColumn = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private val compactTitle = TextView(context).apply {
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        maxWidth = dp(175)
    }

    private val compactSub = TextView(context).apply {
        setTextColor(Color.parseColor("#B3FFFFFF"))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        maxWidth = dp(175)
    }

    private val waveformView = NowBarWaveformView(context).apply {
        visibility = View.GONE
    }

    private val quickPlayBtn = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(6), dp(6), dp(6), dp(6))
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#22FFFFFF"))
            shape = GradientDrawable.OVAL
        }
        visibility = View.GONE
        setOnClickListener { sendMediaCmd("toggle") }
    }

    private val privacyLockIcon = AppleFaceIdView(context).apply {
        viewWidthDp = 24f
        compactSquareMode = true
        pillColor = Color.TRANSPARENT
        accentColor = Color.parseColor("#34D17A")
        visibility = View.GONE
    }
    private var unlockAnimActive = false
    private val hideUnlockIconRunnable = Runnable {
        unlockAnimActive = false
        if (!isPrivacyLocked) {
            privacyLockIcon.visibility = View.GONE
        }
    }

    private val dotsIndicator = TextView(context).apply {
        setTextColor(Color.parseColor("#99FFFFFF"))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
        setPadding(dp(8), 0, dp(2), 0)
        visibility = View.GONE
    }

    // One UI 7 vertical capsule dots indicator (active dot stretches vertically)
    private val verticalDots = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(8), 0, dp(2), 0)
        visibility = View.GONE
    }

    // Slim 2.5dp bottom progress bar for collapsed Media / Charging cards
    private val miniProgressBar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100
        progress = 0
        progressTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#34D17A"))
        progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#28FFFFFF"))
        visibility = View.GONE
    }

    private val expandedSection = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        visibility = View.GONE
        setPadding(0, dp(10), 0, dp(4))
    }

    private val expandedInfoText = TextView(context).apply {
        setTextColor(Color.parseColor("#E6FFFFFF"))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        maxLines = 3
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER
        setPadding(dp(4), 0, dp(4), dp(4))
        visibility = View.GONE
    }

    private val replyInput = EditText(context).apply {
        hint = "اكتب ردك هنا..."
        setHintTextColor(Color.parseColor("#88FFFFFF"))
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setSingleLine(true)
        setPadding(dp(12), dp(8), dp(12), dp(8))
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#26FFFFFF"))
            cornerRadius = dp(18).toFloat()
        }
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                onUserInteraction?.invoke()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    private val replySendBtn = LoadingSuccessPillView(context).apply {
        idleText = "إرسال"
        successText = "تم"
        idleBackgroundColor = Color.parseColor("#30D158")
        idleContentColor = Color.BLACK
        successBackgroundColor = Color.parseColor("#34D17A")
        successContentColor = Color.parseColor("#04140A")
        pillHeightDp = 34f
        idleWidthDp = 72f
        successWidthDp = 76f
        textSizeSp = 12.5f
    }

    private val quickRepliesRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        visibility = View.GONE
        setPadding(dp(2), 0, dp(2), dp(6))
    }

    private val replyRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        visibility = View.GONE
        setPadding(dp(4), dp(4), dp(4), dp(8))
    }

    private var isSeekingMedia = false
    private val mediaProgressBar = SeekBar(context).apply {
        max = 1000
        progressTintList = ColorStateList.valueOf(Color.parseColor("#30D158"))
        progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#33FFFFFF"))
        thumbTintList = ColorStateList.valueOf(Color.parseColor("#30D158"))
        setPadding(dp(4), 0, dp(4), 0)
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    onUserInteraction?.invoke()
                    val m = cards.getOrNull(currentIndex) as? NowBarCard.Media ?: return
                    if (m.durationMs > 0L) {
                        val targetMs = ((progress / 1000.0) * m.durationMs).toLong()
                        mediaTimeText.text = "${formatMs(targetMs)} / ${formatMs(m.durationMs)}"
                    }
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isSeekingMedia = true
                autoCollapseHandler.removeCallbacks(autoCollapseRunnable)
            }
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                isSeekingMedia = false
                val m = cards.getOrNull(currentIndex) as? NowBarCard.Media ?: return
                if (m.durationMs > 0L && seekBar != null) {
                    val targetMs = ((seekBar.progress / 1000.0) * m.durationMs).toLong()
                    context.sendBroadcast(Intent(NowBarActions.ACTION_MEDIA_CONTROL).apply {
                        putExtra(NowBarActions.EXTRA_CMD, "seek")
                        putExtra(NowBarActions.EXTRA_POSITION, targetMs)
                    })
                }
                scheduleAutoCollapseIfExpanded()
            }
        })
    }

    private val mediaTimeText = TextView(context).apply {
        setTextColor(Color.parseColor("#B3FFFFFF"))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
        setPadding(dp(8), 0, 0, 0)
    }

    private val mediaProgressRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        visibility = View.GONE
        setPadding(dp(4), 0, dp(4), dp(10))
    }

    private val controlsRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
    }

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onLongPress(e: MotionEvent) {
            if (replyRow.visibility == View.VISIBLE) return
            isDraggingPosition = true
            lastRawX = e.rawX
            lastRawY = e.rawY
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            container.animate().scaleX(1.06f).scaleY(1.06f).setDuration(120L).start()
        }

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            onUserInteraction?.invoke()
            toggleExpanded()
            return true
        }

        override fun onFling(
            e1: MotionEvent?,
            e2: MotionEvent,
            velocityX: Float,
            velocityY: Float
        ): Boolean {
            if (e1 == null) return false
            val dx = e2.x - e1.x
            val dy = e2.y - e1.y
            val horizontal = abs(dx) > abs(dy) && abs(dx) > dp(28) && abs(velocityX) > 120
            if (horizontal) {
                onUserInteraction?.invoke()
                animateSlideDismiss(dx > 0)
                return true
            }
            val vertical = abs(dy) > abs(dx) && abs(dy) > dp(24) && abs(velocityY) > 110
            if (vertical && cards.size > 1) {
                // Smart gesture guard: avoid interfering with lock-screen bottom unlock swipe
                if (e1.rawY > resources.displayMetrics.heightPixels - dp(42) && dy < 0) {
                    return false
                }
                onUserInteraction?.invoke()
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                val forward = dy < 0
                currentIndex = if (forward) {
                    (currentIndex + 1) % cards.size
                } else {
                    (currentIndex - 1 + cards.size) % cards.size
                }
                scheduleAutoCollapseIfExpanded()
                animateCardSwitch(forward)
                return true
            }
            if (isExpanded && vertical && dy > dp(24)) {
                onUserInteraction?.invoke()
                collapse()
                return true
            }
            return false
        }
    })

    init {
        val artLp = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(10) }
        val badgeLp = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(10) }
        val textLp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(6)
        }
        val waveLp = LinearLayout.LayoutParams(dp(18), dp(16)).apply { marginStart = dp(8) }
        val playLp = LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginStart = dp(8) }

        val lockLp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = dp(6) }

        textColumn.addView(compactTitle)
        textColumn.addView(compactSub)

        compactRow.addView(artView, artLp)
        compactRow.addView(iconBadge, badgeLp)
        compactRow.addView(textColumn, textLp)
        compactRow.addView(privacyLockIcon, lockLp)
        compactRow.addView(waveformView, waveLp)
        compactRow.addView(quickPlayBtn, playLp)
        compactRow.addView(dotsIndicator)
        compactRow.addView(verticalDots)

        mediaProgressRow.addView(
            mediaProgressBar,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        mediaProgressRow.addView(mediaTimeText)

        replyRow.addView(replyInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(8)
        })
        replyRow.addView(replySendBtn)

        expandedSection.addView(expandedInfoText)
        expandedSection.addView(mediaProgressRow)
        expandedSection.addView(quickRepliesRow)
        expandedSection.addView(replyRow)
        expandedSection.addView(controlsRow)

        container.addView(compactRow)
        container.addView(
            miniProgressBar,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)).apply {
                topMargin = dp(4)
                marginStart = dp(6)
                marginEnd = dp(6)
            }
        )
        container.addView(expandedSection)

        val peek2Lp = LayoutParams(dp(190), dp(38), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = dp(11)
        }
        addView(stackPeek2, peek2Lp)

        val peekLp = LayoutParams(dp(208), dp(42), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = dp(6)
        }
        addView(stackPeek, peekLp)

        val mainLp = LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        ).apply {
            bottomMargin = dp(5)
        }
        addView(container, mainLp)

        setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                closeReplyBox()
                collapse()
                return@setOnTouchListener false
            }
            if (isDraggingPosition) {
                when (event.actionMasked) {
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - lastRawX).toInt()
                        val dy = (event.rawY - lastRawY).toInt()
                        if (dx != 0 || dy != 0) {
                            lastRawX = event.rawX
                            lastRawY = event.rawY
                            onPositionDragged?.invoke(dx, dy, false)
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        isDraggingPosition = false
                        container.animate().scaleX(1f).scaleY(1f).setDuration(140L).start()
                        onPositionDragged?.invoke(0, 0, true)
                    }
                }
                return@setOnTouchListener true
            }
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                onUserInteraction?.invoke()
                scheduleAutoCollapseIfExpanded()
                container.animate()
                    .scaleX(0.965f)
                    .scaleY(0.965f)
                    .setDuration(85L)
                    .start()
            } else if (event.actionMasked == MotionEvent.ACTION_MOVE) {
                onUserInteraction?.invoke()
            } else if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                container.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(160L)
                    .setInterpolator(OvershootInterpolator(1.2f))
                    .start()
            }
            gestureDetector.onTouchEvent(event)
            true
        }
        visibility = View.GONE
    }

    private fun cardPriority(card: NowBarCard): Int = when (card) {
        is NowBarCard.Call -> 0
        is NowBarCard.Media -> if (card.isPlaying) 1 else 4
        is NowBarCard.Charging -> 2
        is NowBarCard.Timer -> 2
        is NowBarCard.LiveApp -> 3
        is NowBarCard.SystemEvent -> 5
    }

    private fun updateVerticalDots(total: Int, active: Int) {
        verticalDots.removeAllViews()
        if (total <= 1) {
            verticalDots.visibility = View.GONE
            return
        }
        val count = total.coerceAtMost(5)
        val activeIdx = if (total <= 5) active else ((active * (count - 1)) / (total - 1).coerceAtLeast(1))
        for (i in 0 until count) {
            val isSel = i == activeIdx
            val dot = View(context).apply {
                background = GradientDrawable().apply {
                    setColor(if (isSel) Color.WHITE else Color.parseColor("#55FFFFFF"))
                    cornerRadius = 999f
                }
            }
            verticalDots.addView(
                dot,
                LinearLayout.LayoutParams(dp(4), dp(if (isSel) 11 else 4)).apply {
                    topMargin = if (i == 0) 0 else dp(3)
                }
            )
        }
        verticalDots.visibility = View.VISIBLE
    }

    fun updateCard(card: NowBarCard) {
        val activeId = cards.getOrNull(currentIndex)?.id
        val idx = cards.indexOfFirst { it.id == card.id }
        val isNew = idx < 0
        if (idx >= 0) {
            cards[idx] = card
        } else {
            cards.add(card)
        }
        cards.sortBy { cardPriority(it) }
        currentIndex = if (isNew && card !is NowBarCard.Charging) {
            cards.indexOfFirst { it.id == card.id }.coerceAtLeast(0)
        } else if (activeId != null) {
            cards.indexOfFirst { it.id == activeId }.coerceAtLeast(0)
        } else {
            0
        }
        render()
    }

    fun removeCard(id: String) {
        cards.removeAll { it.id == id }
        if (currentIndex >= cards.size) currentIndex = 0
        render()
    }

    fun setAllowedVisible(allowed: Boolean) {
        if (allowedVisible == allowed) return
        allowedVisible = allowed
        if (romAnimScale <= 0.05f || isPowerSaveMode) {
            animate().cancel()
            alpha = 1f
            render()
            return
        }
        val fadeOutMs = (130L * romAnimScale).toLong().coerceIn(40L, 260L)
        val fadeInMs = (160L * romAnimScale).toLong().coerceIn(40L, 320L)
        if (!allowed) {
            animate().cancel()
            animate()
                .alpha(0f)
                .setDuration(fadeOutMs)
                .withEndAction {
                    if (!allowedVisible) {
                        alpha = 1f
                        render()
                    }
                }
                .start()
        } else {
            animate().cancel()
            alpha = 0f
            render()
            animate().alpha(1f).setDuration(fadeInMs).start()
        }
    }

    fun getCardCount(): Int = cards.size

    fun hasNonChargingCard(): Boolean = cards.any { it !is NowBarCard.Charging }

    fun hasStatusBarOngoingCard(): Boolean = cards.any {
        it is NowBarCard.Call || it is NowBarCard.Timer || it is NowBarCard.Media ||
            (it is NowBarCard.LiveApp && (it.maxProgress > 0 || it.categoryTag == "delivery" || it.categoryTag == "download"))
    }

    fun setLockIconMode(mode: Int) {
        val clamped = mode.coerceIn(0, 2)
        if (lockIconMode != clamped) {
            lockIconMode = clamped
            render()
        }
    }

    fun setAutoCollapseDelayMs(ms: Long) {
        autoCollapseDelayMs = ms.coerceIn(2000L, 12000L)
    }

    fun setSmartPrivacy(enabled: Boolean, apps: Set<String>) {
        if (smartPrivacyEnabled != enabled || smartPrivacyApps != apps) {
            smartPrivacyEnabled = enabled
            smartPrivacyApps = apps
            render()
        }
    }

    fun setPrivacyLocked(locked: Boolean) {
        if (isPrivacyLocked != locked) {
            val wasLocked = isPrivacyLocked
            isPrivacyLocked = locked
            autoCollapseHandler.removeCallbacks(hideUnlockIconRunnable)
            val showInCard = lockIconMode == 1 || lockIconMode == 2
            if (locked) {
                unlockAnimActive = false
                if (showInCard) privacyLockIcon.setState(AppleFaceIdView.State.LOCKED)
                closeReplyBox()
            } else if (wasLocked && showInCard) {
                unlockAnimActive = true
                privacyLockIcon.visibility = View.VISIBLE
                privacyLockIcon.setState(AppleFaceIdView.State.SUCCESS)
                autoCollapseHandler.postDelayed(hideUnlockIconRunnable, 1500L)
            }
            render()
        }
    }

    fun setMiniMode(mini: Boolean) {
        if (miniMode != mini) {
            miniMode = mini
            render()
        }
    }

    fun setMiniSizeMode(mode: Int) {
        val clamped = mode.coerceIn(0, 2)
        if (miniSizeMode != clamped) {
            miniSizeMode = clamped
            render()
        }
    }

    fun setPillTheme(theme: Int) {
        if (pillTheme != theme) {
            pillTheme = theme
            render()
        }
    }

    fun setUseMonetAccent(enabled: Boolean) {
        if (useMonetAccent != enabled) {
            useMonetAccent = enabled
            render()
        }
    }

    fun setRomAnimScale(scale: Float) {
        romAnimScale = scale.coerceIn(0f, 2f)
    }

    fun setPowerSaveMode(enabled: Boolean) {
        if (isPowerSaveMode != enabled) {
            isPowerSaveMode = enabled
            if (enabled) waveformView.setPlaying(false)
            render()
        }
    }

    private fun isSystemLightTheme(): Boolean {
        val mode = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        return mode != android.content.res.Configuration.UI_MODE_NIGHT_YES
    }

    private fun getEffectiveAccentColor(fallback: Int): Int {
        if (!useMonetAccent) return fallback
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            return runCatching {
                context.getColor(android.R.color.system_accent1_500)
            }.getOrDefault(fallback)
        }
        return fallback
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration?) {
        super.onConfigurationChanged(newConfig)
        if (newConfig != null) {
            layoutDirection = newConfig.layoutDirection
        }
        render()
    }

    fun setAodMode(aod: Boolean) {
        if (isAodMode != aod) {
            isAodMode = aod
            if (aod) {
                isExpanded = false
                alpha = 0.34f
                val shiftX = (((System.currentTimeMillis() / 60_000L) % 5) - 2) * dp(2).toFloat()
                val shiftY = (((System.currentTimeMillis() / 60_000L) % 3) - 1) * dp(2).toFloat()
                container.translationX = shiftX
                container.translationY = shiftY
            } else {
                alpha = 1f
                container.translationX = 0f
                container.translationY = 0f
            }
            render()
        }
    }

    private fun animateSlideDismiss(toRight: Boolean) {
        container.animate().cancel()
        container.animate()
            .translationX(dp(if (toRight) 120 else -120).toFloat())
            .alpha(0f)
            .scaleX(0.9f)
            .scaleY(0.9f)
            .setDuration(190L)
            .setInterpolator(oneUiInterpolator)
            .withEndAction {
                container.translationX = 0f
                container.scaleX = 1f
                container.scaleY = 1f
                container.alpha = 1f
                onDismissRequested?.invoke()
            }
            .start()
    }

    private var glowColor: Int = 0

    fun triggerEdgeGlow(color: Int) {
        glowColor = color
        render()
        autoCollapseHandler.postDelayed({
            glowColor = 0
            render()
        }, 950L)
    }

    private fun setProgressSmooth(target: Int) {
        val clamped = target.coerceIn(0, 1000)
        if (abs(mediaProgressBar.progress - clamped) < 8) {
            mediaProgressBar.progress = clamped
            return
        }
        ObjectAnimator.ofInt(mediaProgressBar, "progress", mediaProgressBar.progress, clamped).apply {
            duration = 280L
            interpolator = oneUiInterpolator
            start()
        }
    }

    fun setPillScale(scale: Float) {
        val s = scale.coerceIn(0.75f, 1.35f)
        scaleX = s
        scaleY = s
    }

    fun setAppearancePrefs(
        edgePct: Int,
        widthPct: Int,
        textLines: Int,
        notch: Boolean,
        quick: Boolean,
        autoCol: Boolean
    ) {
        val newEdge = edgePct.coerceIn(20, 100)
        val newWidth = widthPct.coerceIn(70, 100)
        val newLines = textLines.coerceIn(2, 8)
        if (edgeRoundingPct == newEdge && maxWidthPct == newWidth &&
            expandedInfoText.maxLines == newLines && showAsNotch == notch &&
            quickAnim == quick && autoColor == autoCol
        ) return
        edgeRoundingPct = newEdge
        maxWidthPct = newWidth
        expandedInfoText.maxLines = newLines
        showAsNotch = notch
        quickAnim = quick
        autoColor = autoCol
        render()
    }

    fun expandIfCollapsed() {
        if (!isExpanded && cards.isNotEmpty()) {
            toggleExpanded()
        }
    }

    fun getTopCardPackage(): String? = when (val c = cards.getOrNull(currentIndex)) {
        is NowBarCard.LiveApp -> c.packageName
        is NowBarCard.Media -> c.packageName
        is NowBarCard.Call -> c.packageName
        is NowBarCard.Timer -> c.packageName
        else -> null
    }

    private val oneUiInterpolator = PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f)

    private fun buildMorphTransition(expanding: Boolean): TransitionSet {
        // Stagger & timing matched to MorphIslandView tokens, scaled by ROM ANIMATOR_DURATION_SCALE
        val scale = if (isPowerSaveMode) 0f else romAnimScale
        val baseBounds = if (quickAnim) (if (expanding) 165L else 120L) else (if (expanding) 300L else 220L)
        val durBounds = (baseBounds * scale).toLong().coerceAtLeast(0L)
        val durFadeOut = ((if (quickAnim) 55L else 100L) * scale).toLong().coerceAtLeast(0L)
        val durFadeIn = ((if (quickAnim) 95L else 180L) * scale).toLong().coerceAtLeast(0L)
        return TransitionSet().apply {
            ordering = TransitionSet.ORDERING_TOGETHER
            addTransition(ChangeBounds().apply {
                duration = durBounds
                interpolator = oneUiInterpolator
            })
            addTransition(Fade(Fade.OUT).apply {
                duration = durFadeOut
            })
            addTransition(Fade(Fade.IN).apply {
                startDelay = if (scale <= 0.05f) 0L else if (expanding) (if (quickAnim) 20L else 45L) else 15L
                duration = durFadeIn
            })
        }
    }

    fun collapse() {
        autoCollapseHandler.removeCallbacks(autoCollapseRunnable)
        closeReplyBox()
        if (isExpanded) {
            TransitionManager.beginDelayedTransition(this, buildMorphTransition(false))
            isExpanded = false
            onExpandedChanged?.invoke(false)
            render()
        }
    }

    private fun toggleExpanded() {
        val expanding = !isExpanded
        if (!expanding) {
            closeReplyBox()
        }
        TransitionManager.beginDelayedTransition(this, buildMorphTransition(expanding))
        isExpanded = expanding
        onExpandedChanged?.invoke(expanding)
        scheduleAutoCollapseIfExpanded()
        render()
        container.scaleX = if (expanding) 0.96f else 1.02f
        container.scaleY = if (expanding) 0.96f else 1.02f
        container.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(260L)
            .setInterpolator(oneUiInterpolator)
            .start()
        if (expanding) {
            if (expandedInfoText.visibility == View.VISIBLE) {
                expandedInfoText.alpha = 0f
                expandedInfoText.animate().alpha(1f).setStartDelay(45L).setDuration(180L).start()
            }
            controlsRow.alpha = 0f
            controlsRow.translationY = dp(8).toFloat()
            controlsRow.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(85L)
                .setDuration(210L)
                .setInterpolator(oneUiInterpolator)
                .start()
        }
    }

    fun closeReplyBox() {
        if (replyRow.visibility == View.VISIBLE || quickRepliesRow.visibility == View.VISIBLE) {
            replyRow.visibility = View.GONE
            quickRepliesRow.visibility = View.GONE
            replyInput.setText("")
            replySendBtn.reset()
            replySendBtn.isEnabled = true
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(replyInput.windowToken, 0)
            onFocusRequested?.invoke(false)
            scheduleAutoCollapseIfExpanded()
        }
    }

    private fun dispatchReply(notifKey: String, txt: String) {
        if (txt.isEmpty() || replySendBtn.getState() != LoadingSuccessPillView.State.IDLE) return
        replySendBtn.isEnabled = false
        replySendBtn.startLoading()
        context.sendBroadcast(Intent(NowBarActions.ACTION_REPLY_LIVE_APP).apply {
            putExtra(NowBarActions.EXTRA_NOTIF_KEY, notifKey)
            putExtra(NowBarActions.EXTRA_REPLY_TEXT, txt)
        })
        replyInput.postDelayed({
            replySendBtn.showSuccess(autoResetAfterMs = 900L)
        }, 280L)
        replyInput.postDelayed({
            replySendBtn.reset()
            replySendBtn.isEnabled = true
            closeReplyBox()
            scheduleAutoCollapseIfExpanded()
        }, 1050L)
    }

    private fun openReplyBox(notifKey: String) {
        activeReplyNotifKey = notifKey
        onFocusRequested?.invoke(true)
        replySendBtn.reset()
        replySendBtn.isEnabled = true
        quickRepliesRow.removeAllViews()
        val presets = listOf("تمام", "ثواني", "مشغول", "هكلمك")
        for (p in presets) {
            val chip = TextView(context).apply {
                text = p
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(dp(10), dp(5), dp(10), dp(5))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#24FFFFFF"))
                    cornerRadius = dp(14).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginStart = dp(3)
                    marginEnd = dp(3)
                }
                setOnClickListener {
                    dispatchReply(activeReplyNotifKey, p)
                }
            }
            quickRepliesRow.addView(chip)
        }
        quickRepliesRow.visibility = View.VISIBLE
        replyRow.visibility = View.VISIBLE
        replyInput.requestFocus()
        replyInput.postDelayed({
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(replyInput, InputMethodManager.SHOW_IMPLICIT)
        }, 120L)
        replySendBtn.setOnClickListener {
            val txt = replyInput.text?.toString()?.trim().orEmpty()
            dispatchReply(activeReplyNotifKey, txt)
        }
    }

    private fun scheduleAutoCollapseIfExpanded() {
        autoCollapseHandler.removeCallbacks(autoCollapseRunnable)
        if (isExpanded && replyRow.visibility != View.VISIBLE) {
            autoCollapseHandler.postDelayed(autoCollapseRunnable, autoCollapseDelayMs)
        }
    }

    private fun animateCardSwitch(forward: Boolean) {
        val shift = dp(if (forward) -18 else 18).toFloat()
        container.animate().cancel()
        container.animate()
            .translationY(shift)
            .scaleX(0.90f)
            .scaleY(0.90f)
            .alpha(0.25f)
            .setDuration(115L)
            .setInterpolator(oneUiInterpolator)
            .withEndAction {
                render()
                container.translationY = -shift
                container.scaleX = 0.92f
                container.scaleY = 0.92f
                container.alpha = 0.25f
                container.animate()
                    .translationY(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .alpha(1f)
                    .setDuration(220L)
                    .setInterpolator(oneUiInterpolator)
                    .start()
                if (stackPeek.visibility == View.VISIBLE) {
                    stackPeek.scaleX = 0.94f
                    stackPeek.translationY = dp(4).toFloat()
                    stackPeek.animate()
                        .scaleX(1f)
                        .translationY(0f)
                        .setDuration(220L)
                        .setInterpolator(oneUiInterpolator)
                        .start()
                }
            }
            .start()
    }

    private fun playChargingPop() {
        container.scaleX = 0.86f
        container.scaleY = 0.86f
        container.alpha = 0.7f
        container.animate()
            .scaleX(1f)
            .scaleY(1f)
            .alpha(1f)
            .setDuration(340L)
            .setInterpolator(OvershootInterpolator(1.15f))
            .start()
        iconBadge.scaleX = 1.25f
        iconBadge.scaleY = 1.25f
        iconBadge.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(420L)
            .setInterpolator(OvershootInterpolator(1.4f))
            .start()
    }

    private fun render() {
        if (!allowedVisible || cards.isEmpty()) {
            waveformView.setPlaying(false)
            visibility = View.GONE
            return
        }
        val wasHidden = visibility != View.VISIBLE
        visibility = View.VISIBLE
        if (wasHidden) {
            container.alpha = 0f
            container.translationY = dp(14).toFloat()
            container.scaleX = 0.92f
            container.scaleY = 0.92f
            container.animate()
                .alpha(1f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(280L)
                .setInterpolator(oneUiInterpolator)
                .start()
        }
        val card = cards[currentIndex]
        if (card !is NowBarCard.Charging && cards.none { it is NowBarCard.Charging }) {
            wasChargingActive = false
        }

        val isSlimMini = miniMode && !isExpanded
        val expandedWidthDp = (292 * maxWidthPct / 100f).toInt().coerceIn(210, 320)
        val miniWidthDp = when (miniSizeMode) {
            0 -> 144
            2 -> 216
            else -> 168
        }
        val miniMaxTextDp = when (miniSizeMode) {
            0 -> 108
            2 -> 170
            else -> 132
        }
        container.minimumWidth = dp(if (isExpanded) expandedWidthDp else if (isSlimMini) miniWidthDp else 232)
        if (isSlimMini) {
            container.setPadding(dp(12), dp(5), dp(12), dp(5))
            // Use DIP-based text size inside miniMode so large ROM fontScale never collides with status bar icons
            compactTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f)
            compactTitle.maxWidth = dp(miniMaxTextDp)
        } else {
            container.setPadding(dp(14), dp(8), dp(14), dp(8))
            compactTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            compactTitle.maxWidth = dp(168)
            compactSub.maxWidth = dp(168)
        }
        val followLight = pillTheme == 3 && isSystemLightTheme() && !isSlimMini
        compactTitle.setTextColor(if (followLight) Color.parseColor("#14161D") else Color.WHITE)
        compactSub.setTextColor(if (followLight) Color.parseColor("#B314161D") else Color.parseColor("#B3FFFFFF"))
        expandedInfoText.setTextColor(if (followLight) Color.parseColor("#E614161D") else Color.parseColor("#E6FFFFFF"))
        val isSysEventTop = card is NowBarCard.SystemEvent
        stackPeek.visibility = if (!isExpanded && !isSlimMini && !isSysEventTop && cards.size > 1) View.VISIBLE else View.GONE
        stackPeek2.visibility = if (!isExpanded && !isSlimMini && !isSysEventTop && cards.size > 2) View.VISIBLE else View.GONE
        dotsIndicator.visibility = View.GONE
        if (!isSysEventTop && cards.size > 1 && !isSlimMini) {
            updateVerticalDots(cards.size, currentIndex)
        } else {
            verticalDots.visibility = View.GONE
        }
        // Slim bottom progress bar for collapsed Media / Charging cards
        if (!isExpanded && !isSlimMini && card is NowBarCard.Media && card.durationMs > 0L) {
            miniProgressBar.progress = ((card.positionMs * 100L) / card.durationMs).toInt().coerceIn(0, 100)
            miniProgressBar.progressTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#34D17A"))
            miniProgressBar.visibility = View.VISIBLE
        } else if (!isExpanded && !isSlimMini && card is NowBarCard.Charging) {
            miniProgressBar.progress = card.level.coerceIn(0, 100)
            miniProgressBar.progressTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#34C759"))
            miniProgressBar.visibility = View.VISIBLE
        } else {
            miniProgressBar.visibility = View.GONE
        }

        autoCollapseHandler.removeCallbacks(callTickRunnable)
        if (card !is NowBarCard.LiveApp && !unlockAnimActive) {
            privacyLockIcon.visibility = View.GONE
        }
        when (card) {
            is NowBarCard.SystemEvent -> {
                artView.visibility = View.GONE
                iconBadge.visibility = View.VISIBLE
                val badgeDrawable = when (card.iconType) {
                    "cam" -> NowBarIcons.cameraDot(Color.parseColor("#34D17A"))
                    "bt" -> NowBarIcons.bluetooth(Color.parseColor("#0A84FF"))
                    else -> NowBarIcons.bell(Color.parseColor("#FFD60A"))
                }
                iconBadge.setImageDrawable(badgeDrawable)
                waveformView.setPlaying(false)
                waveformView.visibility = View.GONE
                quickPlayBtn.visibility = View.GONE
                mediaProgressRow.visibility = View.GONE
                container.background = createPillBackground(isExpanded, Color.parseColor("#FF14161D"))
                compactTitle.text = card.title
                compactSub.text = ""
                // Always slim 1-line pill for SystemEvent so it never covers status bar/prayer widgets
                compactSub.visibility = View.GONE
                dotsIndicator.setPadding(dp(10), 0, dp(2), 0)
                expandedInfoText.visibility = View.GONE
                controlsRow.removeAllViews()
            }

            is NowBarCard.Call -> {
                val bmp = card.iconBytes?.let {
                    runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull()
                }
                if (bmp != null) {
                    val iconSize = dp(if (isExpanded) 42 else if (isSlimMini) 22 else 30)
                    artView.layoutParams = (artView.layoutParams as LinearLayout.LayoutParams).apply {
                        width = iconSize
                        height = iconSize
                        marginEnd = dp(if (isSlimMini) 6 else 10)
                    }
                    artView.setImageBitmap(bmp)
                    artView.visibility = View.VISIBLE
                    iconBadge.visibility = View.GONE
                } else {
                    artView.visibility = View.GONE
                    iconBadge.visibility = View.VISIBLE
                    iconBadge.setImageDrawable(NowBarIcons.bolt(Color.parseColor("#30D158")))
                }
                waveformView.setAccentColor(Color.parseColor("#30D158"))
                waveformView.setPlaying(true)
                waveformView.visibility = View.VISIBLE
                quickPlayBtn.visibility = View.GONE
                mediaProgressRow.visibility = View.GONE
                container.background = createPillBackground(isExpanded, Color.parseColor("#FF12261A"))

                val elapsedSec = ((System.currentTimeMillis() - card.startTimeMs) / 1000L).coerceAtLeast(0L)
                val mm = elapsedSec / 60L
                val ss = elapsedSec % 60L
                val timerStr = String.format("%02d:%02d", mm, ss)

                compactTitle.text = if (isSlimMini) timerStr else card.callerName
                compactSub.text = if (isExpanded) "${card.statusText} • $timerStr" else timerStr
                compactSub.visibility = if (isSlimMini) View.GONE else View.VISIBLE

                expandedInfoText.visibility = View.GONE

                controlsRow.removeAllViews()
                if (cards.size > 1) {
                    controlsRow.addView(createTextChip("‹") {
                        closeReplyBox()
                        currentIndex = (currentIndex - 1 + cards.size) % cards.size
                        animateCardSwitch(false)
                    })
                }
                controlsRow.addView(createTextChip("فتح المكالمة") {
                    closeReplyBox()
                    val handler = onOpenCardRequested
                    if (handler != null) {
                        handler.invoke(card.contentIntent, card.notifKey, card.packageName)
                    } else {
                        context.sendBroadcast(Intent(NowBarActions.ACTION_OPEN_LIVE_APP).apply {
                            putExtra(NowBarActions.EXTRA_NOTIF_KEY, card.notifKey)
                            putExtra(NowBarActions.EXTRA_PACKAGE, card.packageName)
                        })
                    }
                    collapse()
                })
                if (cards.size > 1) {
                    controlsRow.addView(createTextChip("›") {
                        closeReplyBox()
                        currentIndex = (currentIndex + 1) % cards.size
                        animateCardSwitch(true)
                    })
                }
                autoCollapseHandler.postDelayed(callTickRunnable, 1000L)
            }
            is NowBarCard.Media -> {
                val bmp = decodeCachedBitmap(card.artBytes)
                if (bmp != null) {
                    val artSize = dp(if (isExpanded) 58 else 34)
                    artView.layoutParams = (artView.layoutParams as LinearLayout.LayoutParams).apply {
                        width = artSize
                        height = artSize
                        marginEnd = dp(10)
                    }
                    artView.setImageBitmap(bmp)
                    artView.visibility = View.VISIBLE
                    iconBadge.visibility = View.GONE
                    val accent = getCachedAccent(card.artBytes, bmp)
                    waveformView.setAccentColor(accent)
                    container.background = createMediaGradientBackground(isExpanded, accent)
                } else {
                    artView.visibility = View.GONE
                    iconBadge.visibility = View.VISIBLE
                    iconBadge.setImageDrawable(NowBarIcons.musicNote())
                    waveformView.setAccentColor(Color.parseColor("#4ECCA3"))
                    container.background = createPillBackground(isExpanded, Color.parseColor("#FF14161D"))
                }

                compactTitle.text = card.title.ifBlank { "Media Playing" }
                compactSub.text = card.artist.ifBlank { card.packageName }
                compactSub.visibility = View.VISIBLE
                waveformView.visibility = View.VISIBLE
                waveformView.setPlaying(card.isPlaying && !isPowerSaveMode)
                quickPlayBtn.setImageDrawable(if (card.isPlaying) NowBarIcons.pause() else NowBarIcons.play())
                quickPlayBtn.visibility = if (isExpanded) View.GONE else View.VISIBLE
                expandedInfoText.visibility = View.GONE
                if (card.durationMs > 0L) {
                    mediaProgressBar.isEnabled = true
                    if (!isSeekingMedia) {
                        val ratio = ((card.positionMs.toDouble() / card.durationMs.toDouble()) * 1000.0).toInt().coerceIn(0, 1000)
                        setProgressSmooth(ratio)
                        mediaTimeText.text = "${formatMs(card.positionMs)} / ${formatMs(card.durationMs)}"
                    }
                    mediaProgressRow.visibility = View.VISIBLE
                } else {
                    mediaProgressRow.visibility = View.GONE
                }
                buildMediaControls(card)
            }

            is NowBarCard.Timer -> {
                artView.visibility = View.GONE
                iconBadge.visibility = View.VISIBLE
                iconBadge.setImageDrawable(NowBarIcons.timer())
                waveformView.setPlaying(false)
                waveformView.visibility = View.GONE
                quickPlayBtn.visibility = View.GONE
                expandedInfoText.visibility = View.GONE
                mediaProgressRow.visibility = View.GONE
                container.background = createPillBackground(isExpanded, Color.parseColor("#FF241B12"))
                compactTitle.text = card.remainingText.ifBlank { "00:00" }
                compactSub.text = card.label.ifBlank { "Timer" }
                compactSub.visibility = View.VISIBLE
                buildOpenAppControl(card.packageName, "Open Clock")
            }

            is NowBarCard.Charging -> {
                artView.visibility = View.GONE
                iconBadge.visibility = View.VISIBLE
                iconBadge.setImageDrawable(NowBarIcons.bolt())
                waveformView.setPlaying(false)
                waveformView.visibility = View.GONE
                quickPlayBtn.visibility = View.GONE
                val radius = dp(if (isExpanded) 26 else 32).toFloat()
                if (isExpanded) {
                    container.background = createPillBackground(true, Color.parseColor("#FF14161D"))
                    mediaProgressBar.isEnabled = false
                    setProgressSmooth(card.level * 10)
                    mediaTimeText.text = "${card.level}%"
                    mediaProgressRow.visibility = View.VISIBLE
                } else {
                    container.background = createChargingProgressBackground(card.level, radius)
                    mediaProgressRow.visibility = View.GONE
                }
                val compactMetrics = listOf(card.wattText, card.timeLeftText).filter { it.isNotBlank() }.joinToString(" · ")
                compactTitle.text = "${card.level}% ${card.statusText}"
                compactSub.text = if (isExpanded) "تفاصيل الشحن" else compactMetrics.ifBlank { "Battery" }
                compactSub.visibility = View.VISIBLE

                val metricsLine = listOf(
                    card.wattText,
                    card.voltageText,
                    card.currentMaText,
                    card.tempText
                ).filter { it.isNotBlank() }.joinToString(" • ")
                val fullDetails = listOf(metricsLine, card.timeLeftText)
                    .filter { it.isNotBlank() }
                    .joinToString("\n")
                expandedInfoText.text = fullDetails
                expandedInfoText.visibility = if (fullDetails.isNotBlank()) View.VISIBLE else View.GONE

                controlsRow.removeAllViews()
                if (cards.size > 1) {
                    controlsRow.addView(createTextChip("‹") {
                        closeReplyBox()
                        currentIndex = (currentIndex - 1 + cards.size) % cards.size
                        animateCardSwitch(false)
                    })
                    controlsRow.addView(createTextChip("›") {
                        closeReplyBox()
                        currentIndex = (currentIndex + 1) % cards.size
                        animateCardSwitch(true)
                    })
                }
                if (!wasChargingActive) {
                    wasChargingActive = true
                    playChargingPop()
                }
            }

            is NowBarCard.LiveApp -> {
                val bmp = decodeCachedBitmap(card.iconBytes)
                if (bmp != null) {
                    val iconSize = dp(if (isExpanded) 42 else if (isSlimMini) 22 else 30)
                    artView.layoutParams = (artView.layoutParams as LinearLayout.LayoutParams).apply {
                        width = iconSize
                        height = iconSize
                        marginEnd = dp(if (isSlimMini) 6 else 10)
                    }
                    artView.setImageBitmap(bmp)
                    artView.visibility = View.VISIBLE
                    iconBadge.visibility = View.GONE
                    if (autoColor) {
                        val accent = getCachedAccent(card.iconBytes, bmp)
                        container.background = createMediaGradientBackground(isExpanded, accent)
                    } else {
                        container.background = createPillBackground(isExpanded, Color.parseColor("#FF14161D"))
                    }
                } else {
                    artView.visibility = View.GONE
                    iconBadge.visibility = View.VISIBLE
                    iconBadge.setImageDrawable(NowBarIcons.bolt(Color.parseColor("#0A84FF")))
                    container.background = createPillBackground(isExpanded, Color.parseColor("#FF14161D"))
                }

                waveformView.setPlaying(false)
                waveformView.visibility = View.GONE
                quickPlayBtn.visibility = View.GONE
                val hideForSmartPrivacy = smartPrivacyEnabled && smartPrivacyApps.contains(card.packageName)
                val maskBody = isPrivacyLocked || hideForSmartPrivacy
                val showLockInCard = lockIconMode == 1 && (isPrivacyLocked || unlockAnimActive) && !isSlimMini
                privacyLockIcon.visibility = if (showLockInCard) View.VISIBLE else View.GONE
                if (showLockInCard && isPrivacyLocked && !unlockAnimActive) {
                    privacyLockIcon.setState(AppleFaceIdView.State.LOCKED)
                }

                val prefix = when (card.categoryTag) {
                    "delivery" -> "🚗 "
                    "download" -> "⬇️ "
                    else -> ""
                }
                compactTitle.text = if (maskBody) card.appName else "$prefix${card.title.ifBlank { card.appName }}"
                val relTime = formatRelativeTime(card.postedAtMs)
                val appWithTime = if (relTime.isNotEmpty()) "${card.appName} • $relTime" else card.appName
                compactSub.text = when {
                    isPrivacyLocked -> "افتح القفل لعرض الرسالة"
                    hideForSmartPrivacy -> "محتوى مخفي (خصوصية)"
                    isExpanded -> appWithTime
                    else -> card.text.ifBlank { card.appName }
                }
                compactSub.visibility = if (isSlimMini) View.GONE else View.VISIBLE

                expandedInfoText.text = when {
                    isPrivacyLocked -> "افتح القفل بالبصمة أو الوجه لعرض الرسالة والرد"
                    hideForSmartPrivacy -> "المحتوى مخفي حسب وضع الخصوصية الذكية"
                    else -> card.text.ifBlank { card.appName }
                }
                expandedInfoText.visibility = View.VISIBLE
                expandedInfoText.isClickable = true
                expandedInfoText.setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    it.animate().scaleX(0.97f).scaleY(0.97f).alpha(0.75f).setDuration(80L).withEndAction {
                        it.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(110L).start()
                    }.start()
                    closeReplyBox()
                    val handler = onOpenCardRequested
                    if (handler != null) {
                        handler.invoke(card.contentIntent, card.notifKey, card.packageName)
                    } else {
                        context.sendBroadcast(Intent(NowBarActions.ACTION_OPEN_LIVE_APP).apply {
                            putExtra(NowBarActions.EXTRA_NOTIF_KEY, card.notifKey)
                            putExtra(NowBarActions.EXTRA_PACKAGE, card.packageName)
                        })
                    }
                    collapse()
                }

                if (!maskBody && card.maxProgress > 0) {
                    mediaProgressBar.isEnabled = false
                    val ratio = ((card.progress.toDouble() / card.maxProgress.toDouble()) * 1000.0).toInt().coerceIn(0, 1000)
                    setProgressSmooth(ratio)
                    val pct = (ratio / 10).coerceIn(0, 100)
                    mediaTimeText.text = "$pct%"
                    mediaProgressRow.visibility = View.VISIBLE
                } else {
                    mediaProgressRow.visibility = View.GONE
                }

                controlsRow.removeAllViews()
                if (cards.size > 1) {
                    controlsRow.addView(createTextChip("‹") {
                        closeReplyBox()
                        currentIndex = (currentIndex - 1 + cards.size) % cards.size
                        animateCardSwitch(false)
                    })
                }
                if (card.hasReply && !isPrivacyLocked) {
                    controlsRow.addView(createTextChip("رد") {
                        autoCollapseHandler.removeCallbacks(autoCollapseRunnable)
                        openReplyBox(card.notifKey)
                    })
                }
                if (card.hasMarkRead && !isPrivacyLocked) {
                    controlsRow.addView(createTextChip("مقروء") {
                        closeReplyBox()
                        context.sendBroadcast(Intent(NowBarActions.ACTION_MARK_READ_LIVE_APP).apply {
                            putExtra(NowBarActions.EXTRA_NOTIF_KEY, card.notifKey)
                        })
                        removeCard(card.id)
                    })
                }
                if (card.otpCode.isNotBlank() && !maskBody) {
                    val otpBtn = CopyButtonPillView(context).apply {
                        idleText = card.otpCode
                        copiedText = "تم"
                        textToCopy = card.otpCode
                        pillHeightDp = 32f
                        horizontalPaddingDp = 12f
                        textSizeSp = 12f
                        onCopied = {
                            onUserInteraction?.invoke()
                            scheduleAutoCollapseIfExpanded()
                        }
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply {
                            marginStart = dp(4)
                            marginEnd = dp(4)
                        }
                    }
                    controlsRow.addView(otpBtn)
                }
                if (cards.size > 1) {
                    controlsRow.addView(createTextChip("›") {
                        closeReplyBox()
                        currentIndex = (currentIndex + 1) % cards.size
                        animateCardSwitch(true)
                    })
                }
            }
        }

        if (isSlimMini || (miniMode && !isExpanded)) {
            compactSub.visibility = View.GONE
        }
        expandedSection.visibility = if (isExpanded) View.VISIBLE else View.GONE
    }

    private fun buildMediaControls(card: NowBarCard.Media) {
        controlsRow.removeAllViews()
        controlsRow.addView(createIconButton(NowBarIcons.prev(), false) { sendMediaCmd("prev") })
        controlsRow.addView(
            createIconButton(if (card.isPlaying) NowBarIcons.pause() else NowBarIcons.play(), true) {
                sendMediaCmd("toggle")
            }
        )
        controlsRow.addView(createIconButton(NowBarIcons.next(), false) { sendMediaCmd("next") })
    }

    private fun buildOpenAppControl(pkg: String, label: String) {
        controlsRow.removeAllViews()
        controlsRow.addView(createTextChip(label) {
            val launch = context.packageManager.getLaunchIntentForPackage(pkg)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launch)
            }
        })
    }

    private fun createTextChip(label: String, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = label
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(16), dp(7), dp(16), dp(7))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#2AFFFFFF"))
                cornerRadius = dp(20).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(6)
                marginEnd = dp(6)
            }
            setOnClickListener {
                scheduleAutoCollapseIfExpanded()
                onClick()
            }
        }
    }

    private fun createIconButton(drawable: Drawable, primary: Boolean, onClick: () -> Unit): ImageView {
        val size = dp(if (primary) 42 else 36)
        val pad = dp(if (primary) 10 else 9)
        return ImageView(context).apply {
            setImageDrawable(drawable)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                setColor(Color.parseColor(if (primary) "#3DFFFFFF" else "#20FFFFFF"))
                shape = GradientDrawable.OVAL
            }
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                marginStart = dp(8)
                marginEnd = dp(8)
            }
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
        val isMiniNow = miniMode && !expanded
        val followLight = pillTheme == 3 && isSystemLightTheme() && !isMiniNow
        val themedColor = when {
            isMiniNow && color == Color.parseColor("#FF14161D") -> Color.BLACK
            followLight -> Color.parseColor("#F5F2F4F8")
            pillTheme == 1 -> (color and 0x00FFFFFF) or (0xBF shl 24)
            pillTheme == 2 -> if (color == Color.parseColor("#FF14161D")) Color.parseColor("#FF162136") else color
            else -> color
        }
        val baseRadius = dp(if (expanded) 26 else 32).toFloat() * (edgeRoundingPct / 100f)
        return GradientDrawable().apply {
            setColor(themedColor)
            if (showAsNotch && miniMode && !expanded) {
                cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, baseRadius, baseRadius, baseRadius, baseRadius)
            } else {
                cornerRadius = baseRadius
            }
            if (glowColor != 0) {
                setStroke(dp(2), getEffectiveAccentColor(glowColor))
            } else if (!isMiniNow) {
                setStroke(dp(1), Color.parseColor(if (followLight) "#22000000" else "#38FFFFFF"))
            }
        }
    }

    private fun formatRelativeTime(postedAtMs: Long): String {
        if (postedAtMs <= 0L) return ""
        val diffMin = ((System.currentTimeMillis() - postedAtMs) / 60_000L).coerceAtLeast(0L)
        return when {
            diffMin < 1L -> "الآن"
            diffMin < 60L -> "منذ ${diffMin}د"
            else -> "منذ ${diffMin / 60L}س"
        }
    }

    private fun createMediaGradientBackground(expanded: Boolean, accentColor: Int): GradientDrawable {
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(accentColor, Color.parseColor("#FF14161D"))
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
                255,
                ((rSum / count) * 0.55f).toInt().coerceIn(14, 255),
                ((gSum / count) * 0.55f).toInt().coerceIn(14, 255),
                ((bSum / count) * 0.55f).toInt().coerceIn(14, 255)
            )
        } else {
            Color.parseColor("#FF1E2433")
        }
    }

    private fun createChargingProgressBackground(level: Int, radiusPx: Float): Drawable {
        val background = GradientDrawable().apply {
            setColor(Color.parseColor("#FF12141A"))
            cornerRadius = radiusPx
            setStroke(dp(1), Color.parseColor("#38FFFFFF"))
        }

        val innerGradient = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(
                Color.parseColor("#4D30D158"),
                Color.parseColor("#7A34C759")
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

    override fun onDetachedFromWindow() {
        autoCollapseHandler.removeCallbacksAndMessages(null)
        waveformView.setPlaying(false)
        super.onDetachedFromWindow()
    }

    private fun formatMs(ms: Long): String {
        if (ms <= 0L) return "00:00"
        val totalSeconds = ms / 1000L
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return String.format(java.util.Locale.US, "%02d:%02d", minutes, seconds)
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }
}
