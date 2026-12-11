package com.sweet.nowbar.service

import android.app.Notification
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
            if (intent.action != NowBarActions.ACTION_MEDIA_CONTROL) return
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

    override fun onListenerConnected() {
        super.onListenerConnected()
        mediaSessionManager = getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
        val component = ComponentName(this, NowBarNotificationListener::class.java)

        runCatching {
            mediaSessionManager?.addOnActiveSessionsChangedListener(sessionListener, component)
            bindTopController(mediaSessionManager?.getActiveSessions(component))
        }

        val filter = IntentFilter(NowBarActions.ACTION_MEDIA_CONTROL)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(mediaControlReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(mediaControlReceiver, filter)
        }

        scanTimerNotifications()
    }

    override fun onListenerDisconnected() {
        runCatching { mediaSessionManager?.removeOnActiveSessionsChangedListener(sessionListener) }
        runCatching { activeController?.unregisterCallback(controllerCallback) }
        runCatching { unregisterReceiver(mediaControlReceiver) }
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        scanTimerNotifications()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        scanTimerNotifications()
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
}
