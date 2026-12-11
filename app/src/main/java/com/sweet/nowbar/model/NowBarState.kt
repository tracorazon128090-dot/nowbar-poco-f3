package com.sweet.nowbar.model

sealed class NowBarCard(val id: String) {
    data class Media(
        val title: String,
        val artist: String,
        val isPlaying: Boolean,
        val packageName: String,
        val artBytes: ByteArray? = null
    ) : NowBarCard("media")

    data class Timer(
        val label: String,
        val remainingText: String,
        val isRunning: Boolean,
        val packageName: String
    ) : NowBarCard("timer")

    data class Charging(
        val level: Int,
        val isCharging: Boolean,
        val isFastCharging: Boolean,
        val statusText: String,
        val wattText: String = ""
    ) : NowBarCard("charging")
}

object NowBarActions {
    const val ACTION_MEDIA_UPDATE = "com.sweet.nowbar.ACTION_MEDIA_UPDATE"
    const val ACTION_TIMER_UPDATE = "com.sweet.nowbar.ACTION_TIMER_UPDATE"
    const val ACTION_MEDIA_CONTROL = "com.sweet.nowbar.ACTION_MEDIA_CONTROL"
    const val ACTION_SETTINGS_CHANGED = "com.sweet.nowbar.ACTION_SETTINGS_CHANGED"

    const val EXTRA_TITLE = "title"
    const val EXTRA_ARTIST = "artist"
    const val EXTRA_IS_PLAYING = "is_playing"
    const val EXTRA_PACKAGE = "package_name"
    const val EXTRA_ACTIVE = "active"
    const val EXTRA_ART_BYTES = "art_bytes"
    const val EXTRA_WATT = "watt_text"
    const val EXTRA_LABEL = "label"
    const val EXTRA_REMAINING = "remaining"
    const val EXTRA_CMD = "cmd"
    const val EXTRA_ENABLED = "enabled"
    const val EXTRA_SHOW_ON_HOME = "show_on_home"
    const val EXTRA_LOCK_Y = "lock_y"
    const val EXTRA_HOME_Y = "home_y"
    const val EXTRA_HOME_TOP = "home_top"
}
