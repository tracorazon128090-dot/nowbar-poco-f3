package com.sweet.nowbar.service

import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationManager
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.sweet.nowbar.model.NowBarActions
import java.util.concurrent.ConcurrentHashMap

class NowBarNotificationListener : NotificationListenerService() {

    private var mediaSessionManager: MediaSessionManager? = null
    private var activeController: MediaController? = null
    private val activeNotifs = ConcurrentHashMap<String, StatusBarNotification>()
    private val lastLiveSigs = ConcurrentHashMap<String, String>()
    private val activeCallKeys = ConcurrentHashMap.newKeySet<String>()
    private val appIconCache = ConcurrentHashMap<String, ByteArray>()
    private val recentlyRepliedKeys = ConcurrentHashMap<String, Long>()
    private val snoozedAppsUntil = ConcurrentHashMap<String, Long>()

    private val sessionListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        bindTopController(controllers)
    }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = pushMediaUpdate()
        override fun onMetadataChanged(metadata: MediaMetadata?) = pushMediaUpdate()
    }

    private val commandReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED -> {
                    val ignoreDnd = getSharedPreferences("nowbar_prefs", Context.MODE_PRIVATE)
                        .getBoolean("ignore_dnd", false)
                    if (ignoreDnd) {
                        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                        val filter = nm?.currentInterruptionFilter ?: NotificationManager.INTERRUPTION_FILTER_ALL
                        if (filter != NotificationManager.INTERRUPTION_FILTER_ALL) {
                            val keys = activeNotifs.keys.filter { !activeCallKeys.contains(it) }
                            for (k in keys) {
                                lastLiveSigs.remove(k)
                                sendBroadcast(Intent(NowBarActions.ACTION_LIVE_APP_UPDATE).apply {
                                    putExtra(NowBarActions.EXTRA_ACTIVE, false)
                                    putExtra(NowBarActions.EXTRA_NOTIF_KEY, k)
                                })
                            }
                        } else {
                            lastLiveSigs.clear()
                            scanLiveAppNotifications()
                        }
                    }
                }
                NowBarActions.ACTION_ALLOWED_APPS_CHANGED -> scanLiveAppNotifications()
                NowBarActions.ACTION_DISMISS_LIVE_APP -> {
                    val key = intent.getStringExtra(NowBarActions.EXTRA_NOTIF_KEY) ?: return
                    runCatching { cancelNotification(key) }
                    activeNotifs.remove(key)
                }
                NowBarActions.ACTION_CLEAR_ALL_LIVE -> {
                    val keys = activeNotifs.keys.filter { !activeCallKeys.contains(it) }
                    for (key in keys) {
                        runCatching { cancelNotification(key) }
                        activeNotifs.remove(key)
                    }
                }
                NowBarActions.ACTION_OPEN_LIVE_APP -> {
                    val key = intent.getStringExtra(NowBarActions.EXTRA_NOTIF_KEY) ?: return
                    val sbn = activeNotifs[key]
                    val pkg = sbn?.packageName ?: intent.getStringExtra(NowBarActions.EXTRA_PACKAGE)
                    val ci = sbn?.notification?.contentIntent
                    var opened = false
                    if (ci != null) {
                        opened = runCatching {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                                val opts = ActivityOptions.makeBasic()
                                    .setPendingIntentBackgroundActivityStartMode(
                                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                                    )
                                    .toBundle()
                                ci.send(context, 0, null, null, null, null, opts)
                            } else {
                                ci.send()
                            }
                            true
                        }.getOrDefault(false)
                    }
                    if (!opened && !pkg.isNullOrBlank()) {
                        packageManager.getLaunchIntentForPackage(pkg)?.let {
                            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            runCatching { startActivity(it) }
                        }
                    }
                }
                NowBarActions.ACTION_REPLY_LIVE_APP -> {
                    val key = intent.getStringExtra(NowBarActions.EXTRA_NOTIF_KEY) ?: return
                    val replyText = intent.getStringExtra(NowBarActions.EXTRA_REPLY_TEXT) ?: return
                    val sbn = activeNotifs[key] ?: return
                    sendInlineReply(sbn, replyText)
                    val autoDismiss = getSharedPreferences("nowbar_prefs", Context.MODE_PRIVATE)
                        .getBoolean("auto_dismiss_reply", true)
                    if (autoDismiss) {
                        val suppressUntil = System.currentTimeMillis() + 3200L
                        recentlyRepliedKeys[key] = suppressUntil
                        activeNotifs.remove(key)
                        lastLiveSigs.remove(key)
                        runCatching { cancelNotification(key) }
                        sendBroadcast(Intent(NowBarActions.ACTION_LIVE_APP_UPDATE).apply {
                            putExtra(NowBarActions.EXTRA_ACTIVE, false)
                            putExtra(NowBarActions.EXTRA_NOTIF_KEY, key)
                        })
                    }
                }
                NowBarActions.ACTION_MARK_READ_LIVE_APP -> {
                    val key = intent.getStringExtra(NowBarActions.EXTRA_NOTIF_KEY) ?: return
                    val sbn = activeNotifs[key] ?: return
                    sendMarkAsRead(sbn)
                    recentlyRepliedKeys[key] = System.currentTimeMillis() + 3200L
                    activeNotifs.remove(key)
                    lastLiveSigs.remove(key)
                    runCatching { cancelNotification(key) }
                    sendBroadcast(Intent(NowBarActions.ACTION_LIVE_APP_UPDATE).apply {
                        putExtra(NowBarActions.EXTRA_ACTIVE, false)
                        putExtra(NowBarActions.EXTRA_NOTIF_KEY, key)
                    })
                }
                NowBarActions.ACTION_SNOOZE_APP -> {
                    val pkg = intent.getStringExtra(NowBarActions.EXTRA_PACKAGE) ?: return
                    val durMs = intent.getLongExtra(NowBarActions.EXTRA_SNOOZE_MS, 15 * 60_000L).coerceAtLeast(60_000L)
                    snoozedAppsUntil[pkg] = System.currentTimeMillis() + durMs
                    val toRemove = activeNotifs.entries.filter { it.value.packageName == pkg }.map { it.key }
                    for (k in toRemove) {
                        activeNotifs.remove(k)
                        lastLiveSigs.remove(k)
                        sendBroadcast(Intent(NowBarActions.ACTION_LIVE_APP_UPDATE).apply {
                            putExtra(NowBarActions.EXTRA_ACTIVE, false)
                            putExtra(NowBarActions.EXTRA_NOTIF_KEY, k)
                        })
                    }
                }
                NowBarActions.ACTION_MEDIA_CONTROL -> {
                    val controller = activeController ?: return
                    val controls = controller.transportControls
                    when (intent.getStringExtra(NowBarActions.EXTRA_CMD)) {
                        "prev" -> controls.skipToPrevious()
                        "next" -> controls.skipToNext()
                        "toggle" -> {
                            val state = controller.playbackState?.state
                            if (state == PlaybackState.STATE_PLAYING) controls.pause() else controls.play()
                        }
                        "seek" -> {
                            val pos = intent.getLongExtra(NowBarActions.EXTRA_POSITION, -1L)
                            if (pos >= 0L) {
                                controls.seekTo(pos)
                                pushMediaUpdate()
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        mediaSessionManager = getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
        val component = ComponentName(this, NowBarNotificationListener::class.java)

        runCatching {
            mediaSessionManager?.addOnActiveSessionsChangedListener(sessionListener, component)
            bindTopController(mediaSessionManager?.getActiveSessions(component))
        }

        val filter = IntentFilter().apply {
            addAction(NowBarActions.ACTION_MEDIA_CONTROL)
            addAction(NowBarActions.ACTION_ALLOWED_APPS_CHANGED)
            addAction(NowBarActions.ACTION_DISMISS_LIVE_APP)
            addAction(NowBarActions.ACTION_CLEAR_ALL_LIVE)
            addAction(NowBarActions.ACTION_OPEN_LIVE_APP)
            addAction(NowBarActions.ACTION_REPLY_LIVE_APP)
            addAction(NowBarActions.ACTION_MARK_READ_LIVE_APP)
            addAction(NowBarActions.ACTION_SNOOZE_APP)
            addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(commandReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(commandReceiver, filter)
        }

        scanTimerNotifications()
        scanLiveAppNotifications()
    }

    override fun onListenerDisconnected() {
        runCatching { mediaSessionManager?.removeOnActiveSessionsChangedListener(sessionListener) }
        runCatching { activeController?.unregisterCallback(controllerCallback) }
        runCatching { unregisterReceiver(commandReceiver) }
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        scanTimerNotifications()
        scanCallNotifications()
        scanLiveAppNotifications()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        scanTimerNotifications()
        scanCallNotifications()
        scanLiveAppNotifications()
    }

    private fun bindTopController(controllers: List<MediaController>?) {
        activeController?.unregisterCallback(controllerCallback)
        activeController = controllers?.firstOrNull()
        activeController?.registerCallback(controllerCallback)
        pushMediaUpdate()
    }

    private fun pushMediaUpdate() {
        val controller = activeController
        val state = controller?.playbackState?.state
        val isActive = controller != null && (
            state == PlaybackState.STATE_PLAYING ||
                state == PlaybackState.STATE_PAUSED ||
                state == PlaybackState.STATE_BUFFERING
            )

        val intent = Intent(NowBarActions.ACTION_MEDIA_UPDATE).apply {
            putExtra(NowBarActions.EXTRA_ACTIVE, isActive)
            if (isActive && controller != null) {
                val meta = controller.metadata
                putExtra(NowBarActions.EXTRA_TITLE, meta?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "Media")
                putExtra(NowBarActions.EXTRA_ARTIST, meta?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: "")
                putExtra(NowBarActions.EXTRA_IS_PLAYING, state == PlaybackState.STATE_PLAYING)
                putExtra(NowBarActions.EXTRA_PACKAGE, controller.packageName)
                putExtra(NowBarActions.EXTRA_DURATION, meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L)
                putExtra(NowBarActions.EXTRA_POSITION, controller.playbackState?.position ?: 0L)

                val artBytes: ByteArray? = runCatching {
                    val bitmap = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                        ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                    bitmap?.let { b ->
                        val resized = Bitmap.createScaledBitmap(b, 96, 96, true)
                        val stream = java.io.ByteArrayOutputStream()
                        resized.compress(Bitmap.CompressFormat.JPEG, 75, stream)
                        stream.toByteArray()
                    }
                }.getOrNull()
                artBytes?.let { putExtra(NowBarActions.EXTRA_ART_BYTES, it) }
            }
        }
        sendBroadcast(intent)
    }

    private fun scanTimerNotifications() {
        val timerNotif = runCatching { activeNotifications }.getOrNull()?.firstOrNull { sbn ->
            val pkg = sbn.packageName
            val isClockApp = pkg.contains("deskclock") || pkg.contains("clock")
            val notif = sbn.notification
            val isTimerOrChrono = notif.category == Notification.CATEGORY_ALARM ||
                notif.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)
            isClockApp && isTimerOrChrono
        }

        val intent = Intent(NowBarActions.ACTION_TIMER_UPDATE).apply {
            if (timerNotif == null) {
                putExtra(NowBarActions.EXTRA_ACTIVE, false)
            } else {
                val extras = timerNotif.notification.extras
                val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: "Timer"
                val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: "Running"
                putExtra(NowBarActions.EXTRA_ACTIVE, true)
                putExtra(NowBarActions.EXTRA_LABEL, title)
                putExtra(NowBarActions.EXTRA_REMAINING, text)
                putExtra(NowBarActions.EXTRA_IS_PLAYING, true)
                putExtra(NowBarActions.EXTRA_PACKAGE, timerNotif.packageName)
            }
        }
        sendBroadcast(intent)
    }

    private fun scanCallNotifications() {
        val list = runCatching { activeNotifications }.getOrNull().orEmpty()
        val currentCalls = HashSet<String>()
        for (sbn in list) {
            val notif = sbn.notification
            if (notif.category != Notification.CATEGORY_CALL) continue
            currentCalls.add(sbn.key)
            activeCallKeys.add(sbn.key)
            activeNotifs[sbn.key] = sbn

            val extras = notif.extras
            val caller = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val status = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
            val startTime = if (notif.`when` > 0L) notif.`when` else System.currentTimeMillis()
            val iconBytes = getAppIconBytes(sbn.packageName)

            sendBroadcast(Intent(NowBarActions.ACTION_CALL_UPDATE).apply {
                putExtra(NowBarActions.EXTRA_ACTIVE, true)
                putExtra(NowBarActions.EXTRA_NOTIF_KEY, sbn.key)
                putExtra(NowBarActions.EXTRA_PACKAGE, sbn.packageName)
                putExtra(NowBarActions.EXTRA_TITLE, caller.ifBlank { "مكالمة جارية" })
                putExtra(NowBarActions.EXTRA_TEXT, status.ifBlank { "مكالمة نشطة" })
                putExtra(NowBarActions.EXTRA_START_TIME, startTime)
                notif.contentIntent?.let { putExtra(NowBarActions.EXTRA_CONTENT_INTENT, it) }
                iconBytes?.let { putExtra(NowBarActions.EXTRA_ART_BYTES, it) }
            })
        }

        val removedCalls = activeCallKeys.filter { !currentCalls.contains(it) }
        for (key in removedCalls) {
            activeCallKeys.remove(key)
            activeNotifs.remove(key)
            sendBroadcast(Intent(NowBarActions.ACTION_CALL_UPDATE).apply {
                putExtra(NowBarActions.EXTRA_ACTIVE, false)
                putExtra(NowBarActions.EXTRA_NOTIF_KEY, key)
            })
        }
    }

    private fun scanLiveAppNotifications() {
        val prefs = getSharedPreferences("nowbar_prefs", Context.MODE_PRIVATE)
        val allowed = prefs.getStringSet("allowed_apps", emptySet()) ?: emptySet()
        val ignoreDnd = prefs.getBoolean("ignore_dnd", false)
        val ignoreNonRemovable = prefs.getBoolean("ignore_non_removable", false)
        if (ignoreDnd) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            val filter = nm?.currentInterruptionFilter ?: NotificationManager.INTERRUPTION_FILTER_ALL
            if (filter != NotificationManager.INTERRUPTION_FILTER_ALL) {
                return
            }
        }
        val list = runCatching { activeNotifications }.getOrNull().orEmpty()
        val nowMs = System.currentTimeMillis()

        val currentKeys = HashSet<String>()
        for (sbn in list) {
            if (!allowed.contains(sbn.packageName)) continue
            val pkgLow = sbn.packageName.lowercase()
            if (pkgLow.contains("lsposed") || pkgLow.contains("xposed") || pkgLow.contains("vector")) continue
            val snoozeUntil = snoozedAppsUntil[sbn.packageName]
            if (snoozeUntil != null) {
                if (nowMs < snoozeUntil) continue
                snoozedAppsUntil.remove(sbn.packageName)
            }
            if (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) continue
            if (sbn.notification.category == Notification.CATEGORY_CALL) continue
            val extras = sbn.notification.extras
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            if (title.equals("Module updated", ignoreCase = true)) continue
            val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
            val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
            val bodyText = extractMultiMessageBody(extras, bigText.ifBlank { text })
            val otpCode = extractOtpCode("$title $bodyText")
            val progress = extras.getInt(Notification.EXTRA_PROGRESS, 0)
            val maxProgress = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
            val categoryTag = detectCategoryTag(sbn.packageName, "$title $bodyText", maxProgress)
            val isNonRemovable = sbn.isOngoing || (sbn.notification.flags and Notification.FLAG_NO_CLEAR) != 0
            if (ignoreNonRemovable && isNonRemovable && maxProgress <= 0 && categoryTag.isEmpty()) {
                continue
            }
            val suppressUntil = recentlyRepliedKeys[sbn.key]
            if (suppressUntil != null) {
                if (nowMs < suppressUntil) continue
                recentlyRepliedKeys.remove(sbn.key)
            }
            currentKeys.add(sbn.key)
            activeNotifs[sbn.key] = sbn
            val hasReply = findReplyAction(sbn.notification) != null
            val hasMarkRead = findMarkReadAction(sbn.notification) != null
            val appName = runCatching {
                val ai = packageManager.getApplicationInfo(sbn.packageName, 0)
                packageManager.getApplicationLabel(ai).toString()
            }.getOrDefault(sbn.packageName)

            val sig = "$title|$bodyText|$progress|$maxProgress|$otpCode|$categoryTag|$hasReply|$hasMarkRead"
            if (lastLiveSigs[sbn.key] == sig) continue
            lastLiveSigs[sbn.key] = sig

            val iconBytes = getAppIconBytes(sbn.packageName)
            sendBroadcast(Intent(NowBarActions.ACTION_LIVE_APP_UPDATE).apply {
                putExtra(NowBarActions.EXTRA_ACTIVE, true)
                putExtra(NowBarActions.EXTRA_NOTIF_KEY, sbn.key)
                putExtra(NowBarActions.EXTRA_PACKAGE, sbn.packageName)
                putExtra(NowBarActions.EXTRA_APP_NAME, appName)
                putExtra(NowBarActions.EXTRA_TITLE, title.ifBlank { appName })
                putExtra(NowBarActions.EXTRA_TEXT, bodyText)
                putExtra(NowBarActions.EXTRA_PROGRESS, progress)
                putExtra(NowBarActions.EXTRA_PROGRESS_MAX, maxProgress)
                putExtra(NowBarActions.EXTRA_HAS_REPLY, hasReply)
                putExtra(NowBarActions.EXTRA_HAS_MARK_READ, hasMarkRead)
                putExtra(NowBarActions.EXTRA_OTP_CODE, otpCode)
                putExtra(NowBarActions.EXTRA_CATEGORY_TAG, categoryTag)
                putExtra(NowBarActions.EXTRA_POSTED_AT, sbn.postTime)
                sbn.notification.contentIntent?.let { putExtra(NowBarActions.EXTRA_CONTENT_INTENT, it) }
                iconBytes?.let { putExtra(NowBarActions.EXTRA_ART_BYTES, it) }
            })
        }

        val removed = activeNotifs.keys.filter { !currentKeys.contains(it) && !activeCallKeys.contains(it) }
        for (key in removed) {
            activeNotifs.remove(key)
            lastLiveSigs.remove(key)
            sendBroadcast(Intent(NowBarActions.ACTION_LIVE_APP_UPDATE).apply {
                putExtra(NowBarActions.EXTRA_ACTIVE, false)
                putExtra(NowBarActions.EXTRA_NOTIF_KEY, key)
            })
        }
    }

    @Suppress("DEPRECATION")
    private fun extractMultiMessageBody(extras: Bundle, fallback: String): String {
        val msgArray = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        if (!msgArray.isNullOrEmpty()) {
            val lines = msgArray.takeLast(3).mapNotNull { item ->
                val b = item as? Bundle ?: return@mapNotNull null
                val txt = b.getCharSequence("text")?.toString()?.trim().orEmpty()
                if (txt.isBlank()) return@mapNotNull null
                val sender = b.getCharSequence("sender")?.toString()?.trim()
                if (!sender.isNullOrBlank()) "$sender: $txt" else txt
            }
            if (lines.isNotEmpty()) return lines.joinToString("\n")
        }
        val textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
        if (!textLines.isNullOrEmpty()) {
            val lines = textLines.takeLast(3).mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotBlank) }
            if (lines.isNotEmpty()) return lines.joinToString("\n")
        }
        return fallback
    }

    private fun extractOtpCode(input: String): String {
        val hasKeyword = Regex(
            "(code|otp|pin|verify|verification|passcode|كود|رمز|تأكيد|التحقق|تحقق)",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(input)
        if (!hasKeyword) return ""
        return Regex("\\b(\\d{4,8})\\b").find(input)?.groupValues?.getOrNull(1).orEmpty()
    }

    private fun detectCategoryTag(pkg: String, text: String, maxProgress: Int): String {
        val p = pkg.lowercase()
        val t = text.lowercase()
        if (p.contains("uber") || p.contains("indrive") || p.contains("careem") ||
            p.contains("talabat") || p.contains("mrsool") || p.contains("bolt") ||
            t.contains("في الطريق") || t.contains("الكابتن") || t.contains("arrive") || t.contains("delivery")
        ) {
            return "delivery"
        }
        if (maxProgress > 0 && (p.contains("chrome") || p.contains("idm") || p.contains("download") ||
                p.contains("vending") || t.contains("download") || t.contains("تنزيل") || t.contains("تحميل"))
        ) {
            return "download"
        }
        return ""
    }

    private fun findReplyAction(notif: Notification): Pair<Notification.Action, RemoteInput>? {
        val actions = notif.actions ?: return null
        for (action in actions) {
            val inputs = action.remoteInputs ?: continue
            val ri = inputs.firstOrNull { it.allowFreeFormInput } ?: inputs.firstOrNull()
            if (ri != null) return action to ri
        }
        return null
    }

    private fun findMarkReadAction(notif: Notification): Notification.Action? {
        val actions = notif.actions ?: return null
        for (action in actions) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                action.semanticAction == Notification.Action.SEMANTIC_ACTION_MARK_AS_READ
            ) {
                return action
            }
            val t = action.title?.toString()?.lowercase().orEmpty()
            if (t.contains("read") || t.contains("مقروء") || t.contains("قراءة")) {
                return action
            }
        }
        return null
    }

    private fun sendMarkAsRead(sbn: StatusBarNotification) {
        val action = findMarkReadAction(sbn.notification) ?: return
        runCatching {
            action.actionIntent.send()
        }
    }

    private fun sendInlineReply(sbn: StatusBarNotification, replyText: String) {
        val (action, remoteInput) = findReplyAction(sbn.notification) ?: return
        runCatching {
            val replyIntent = Intent()
            val bundle = Bundle().apply {
                putCharSequence(remoteInput.resultKey, replyText)
            }
            RemoteInput.addResultsToIntent(arrayOf(remoteInput), replyIntent, bundle)
            action.actionIntent.send(this, 0, replyIntent)
        }
    }

    private fun getAppIconBytes(pkg: String): ByteArray? {
        appIconCache[pkg]?.let { return it }
        return runCatching {
            val d = packageManager.getApplicationIcon(pkg)
            val bmp = if (d is BitmapDrawable && d.bitmap != null) {
                Bitmap.createScaledBitmap(d.bitmap, 64, 64, true)
            } else {
                Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).also { b ->
                    val c = Canvas(b)
                    d.setBounds(0, 0, 64, 64)
                    d.draw(c)
                }
            }
            val stream = java.io.ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.PNG, 90, stream)
            stream.toByteArray().also { appIconCache[pkg] = it }
        }.getOrNull()
    }
}
