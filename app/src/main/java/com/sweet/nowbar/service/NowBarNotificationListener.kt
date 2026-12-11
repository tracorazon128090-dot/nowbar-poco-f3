package com.sweet.nowbar.service

import android.app.Notification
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
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.sweet.nowbar.model.NowBarActions

class NowBarNotificationListener : NotificationListenerService() {

    private var mediaSessionManager: MediaSessionManager? = null
    private var activeController: MediaController? = null
    private val activeLivePackages = HashSet<String>()
    private val appIconCache = HashMap<String, ByteArray>()

    private val sessionListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        bindTopController(controllers)
    }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            pushMediaUpdate()
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            pushMediaUpdate()
        }
    }

    private val mediaControlReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                NowBarActions.ACTION_ALLOWED_APPS_CHANGED -> scanLiveAppNotifications()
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
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(mediaControlReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(mediaControlReceiver, filter)
        }

        scanTimerNotifications()
        scanLiveAppNotifications()
    }

    override fun onListenerDisconnected() {
        runCatching { mediaSessionManager?.removeOnActiveSessionsChangedListener(sessionListener) }
        runCatching { activeController?.unregisterCallback(controllerCallback) }
        runCatching { unregisterReceiver(mediaControlReceiver) }
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        scanTimerNotifications()
        scanLiveAppNotifications()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        scanTimerNotifications()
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
                putExtra(
                    NowBarActions.EXTRA_TITLE,
                    meta?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "Media"
                )
                putExtra(
                    NowBarActions.EXTRA_ARTIST,
                    meta?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""
                )
                putExtra(NowBarActions.EXTRA_IS_PLAYING, state == PlaybackState.STATE_PLAYING)
                putExtra(NowBarActions.EXTRA_PACKAGE, controller.packageName)
                putExtra(
                    NowBarActions.EXTRA_DURATION,
                    meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
                )
                putExtra(
                    NowBarActions.EXTRA_POSITION,
                    controller.playbackState?.position ?: 0L
                )

                // Extract and compress album art to 96x96 JPEG
                val artBytes: ByteArray? = runCatching {
                    val bitmap = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                        ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                    bitmap?.let { b ->
                        val resized = android.graphics.Bitmap.createScaledBitmap(b, 96, 96, true)
                        val stream = java.io.ByteArrayOutputStream()
                        resized.compress(android.graphics.Bitmap.CompressFormat.JPEG, 75, stream)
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

    private fun scanLiveAppNotifications() {
        val prefs = getSharedPreferences("nowbar_prefs", Context.MODE_PRIVATE)
        val allowed = prefs.getStringSet("allowed_apps", emptySet()) ?: emptySet()
        val list = runCatching { activeNotifications }.getOrNull().orEmpty()

        val latestByPkg = HashMap<String, StatusBarNotification>()
        for (sbn in list) {
            if (!allowed.contains(sbn.packageName)) continue
            val prev = latestByPkg[sbn.packageName]
            val hasProgress = sbn.notification.extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0) > 0
            val prevProgress = prev?.notification?.extras?.getInt(Notification.EXTRA_PROGRESS_MAX, 0) ?: 0
            if (prev == null || (hasProgress && prevProgress == 0) || sbn.postTime > prev.postTime) {
                latestByPkg[sbn.packageName] = sbn
            }
        }

        // Remove cards for packages that no longer have notifications or were disabled
        val toRemove = activeLivePackages.filter { !latestByPkg.containsKey(it) }
        for (pkg in toRemove) {
            activeLivePackages.remove(pkg)
            sendBroadcast(Intent(NowBarActions.ACTION_LIVE_APP_UPDATE).apply {
                putExtra(NowBarActions.EXTRA_ACTIVE, false)
                putExtra(NowBarActions.EXTRA_PACKAGE, pkg)
            })
        }

        for ((pkg, sbn) in latestByPkg) {
            activeLivePackages.add(pkg)
            val extras = sbn.notification.extras
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
            val progress = extras.getInt(Notification.EXTRA_PROGRESS, 0)
            val maxProgress = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
            val appName = runCatching {
                val ai = packageManager.getApplicationInfo(pkg, 0)
                packageManager.getApplicationLabel(ai).toString()
            }.getOrDefault(pkg)

            val iconBytes = getAppIconBytes(pkg)
            sendBroadcast(Intent(NowBarActions.ACTION_LIVE_APP_UPDATE).apply {
                putExtra(NowBarActions.EXTRA_ACTIVE, true)
                putExtra(NowBarActions.EXTRA_PACKAGE, pkg)
                putExtra(NowBarActions.EXTRA_APP_NAME, appName)
                putExtra(NowBarActions.EXTRA_TITLE, title.ifBlank { appName })
                putExtra(NowBarActions.EXTRA_TEXT, text)
                putExtra(NowBarActions.EXTRA_PROGRESS, progress)
                putExtra(NowBarActions.EXTRA_PROGRESS_MAX, maxProgress)
                iconBytes?.let { putExtra(NowBarActions.EXTRA_ART_BYTES, it) }
            })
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
