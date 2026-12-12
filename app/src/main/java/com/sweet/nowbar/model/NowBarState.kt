package com.sweet.nowbar.model

import android.app.PendingIntent

sealed class NowBarCard(val id: String) {
    data class Media(
        val title: String,
        val artist: String,
        val isPlaying: Boolean,
        val packageName: String,
        val artBytes: ByteArray? = null,
        val durationMs: Long = 0L,
        val positionMs: Long = 0L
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
        val wattText: String = "",
        val voltageText: String = "",
        val currentMaText: String = "",
        val tempText: String = "",
        val timeLeftText: String = ""
    ) : NowBarCard("charging")

    data class Call(
        val notifKey: String,
        val callerName: String,
        val statusText: String,
        val startTimeMs: Long = 0L,
        val packageName: String = "",
        val iconBytes: ByteArray? = null,
        val contentIntent: PendingIntent? = null
    ) : NowBarCard("call_$notifKey")

    data class SystemEvent(
        val eventId: String,
        val title: String,
        val subtitle: String,
        val iconType: String
    ) : NowBarCard("sys_$eventId")

    data class LiveApp(
        val notifKey: String,
        val packageName: String,
        val appName: String,
        val title: String,
        val text: String,
        val progress: Int = 0,
        val maxProgress: Int = 0,
        val hasReply: Boolean = false,
        val iconBytes: ByteArray? = null,
        val otpCode: String = "",
        val categoryTag: String = "",
        val postedAtMs: Long = 0L,
        val contentIntent: PendingIntent? = null,
        val hasMarkRead: Boolean = false
    ) : NowBarCard("live_$notifKey")
}

object NowBarActions {
    const val ACTION_MEDIA_UPDATE = "com.sweet.nowbar.ACTION_MEDIA_UPDATE"
    const val ACTION_TIMER_UPDATE = "com.sweet.nowbar.ACTION_TIMER_UPDATE"
    const val ACTION_CALL_UPDATE = "com.sweet.nowbar.ACTION_CALL_UPDATE"
    const val ACTION_LIVE_APP_UPDATE = "com.sweet.nowbar.ACTION_LIVE_APP_UPDATE"
    const val ACTION_DISMISS_LIVE_APP = "com.sweet.nowbar.ACTION_DISMISS_LIVE_APP"
    const val ACTION_CLEAR_ALL_LIVE = "com.sweet.nowbar.ACTION_CLEAR_ALL_LIVE"
    const val ACTION_OPEN_LIVE_APP = "com.sweet.nowbar.ACTION_OPEN_LIVE_APP"
    const val ACTION_REPLY_LIVE_APP = "com.sweet.nowbar.ACTION_REPLY_LIVE_APP"
    const val ACTION_MARK_READ_LIVE_APP = "com.sweet.nowbar.ACTION_MARK_READ_LIVE_APP"
    const val ACTION_SNOOZE_APP = "com.sweet.nowbar.ACTION_SNOOZE_APP"
    const val ACTION_TEST_FACE_ID = "com.sweet.nowbar.ACTION_TEST_FACE_ID"
    const val ACTION_ALLOWED_APPS_CHANGED = "com.sweet.nowbar.ACTION_ALLOWED_APPS_CHANGED"
    const val ACTION_MEDIA_CONTROL = "com.sweet.nowbar.ACTION_MEDIA_CONTROL"
    const val ACTION_SETTINGS_CHANGED = "com.sweet.nowbar.ACTION_SETTINGS_CHANGED"
    const val ACTION_PING_DIAGNOSTICS = "com.sweet.nowbar.ACTION_PING_DIAGNOSTICS"
    const val ACTION_DIAGNOSTICS_REPLY = "com.sweet.nowbar.ACTION_DIAGNOSTICS_REPLY"
    const val EXTRA_DIAGNOSTICS_TEXT = "diagnostics_text"

    const val EXTRA_TITLE = "title"
    const val EXTRA_ARTIST = "artist"
    const val EXTRA_IS_PLAYING = "is_playing"
    const val EXTRA_PACKAGE = "package_name"
    const val EXTRA_ACTIVE = "active"
    const val EXTRA_ART_BYTES = "art_bytes"
    const val EXTRA_DURATION = "duration_ms"
    const val EXTRA_POSITION = "position_ms"
    const val EXTRA_WATT = "watt_text"
    const val EXTRA_VOLTAGE_TEXT = "voltage_text"
    const val EXTRA_CURRENT_MA = "current_ma"
    const val EXTRA_TEMP_TEXT = "temp_text"
    const val EXTRA_TIME_LEFT = "time_left"
    const val EXTRA_LABEL = "label"
    const val EXTRA_REMAINING = "remaining"
    const val EXTRA_APP_NAME = "app_name"
    const val EXTRA_TEXT = "text"
    const val EXTRA_PROGRESS = "progress"
    const val EXTRA_PROGRESS_MAX = "progress_max"
    const val EXTRA_NOTIF_KEY = "notif_key"
    const val EXTRA_CONTENT_INTENT = "content_intent"
    const val EXTRA_HAS_REPLY = "has_reply"
    const val EXTRA_HAS_MARK_READ = "has_mark_read"
    const val EXTRA_SNOOZE_MS = "snooze_ms"
    const val EXTRA_OTP_CODE = "otp_code"
    const val EXTRA_CATEGORY_TAG = "category_tag"
    const val EXTRA_POSTED_AT = "posted_at_ms"
    const val EXTRA_START_TIME = "start_time_ms"
    const val EXTRA_REPLY_TEXT = "reply_text"
    const val EXTRA_ALLOWED_APPS = "allowed_apps_list"
    const val EXTRA_CMD = "cmd"
    const val EXTRA_ENABLED = "enabled"
    const val EXTRA_SHOW_ON_HOME = "show_on_home"
    const val EXTRA_SHOW_CUSTOM_OVERLAY = "show_custom_overlay"
    const val EXTRA_KEEP_LONG_ALERTS = "keep_long_alerts"
    const val EXTRA_HIDE_LOCK_DUPLICATES = "hide_lock_duplicates"
    const val EXTRA_HIDE_LOCK_CONTENT = "hide_lock_content"
    const val EXTRA_LOCK_Y = "lock_y"
    const val EXTRA_HOME_Y = "home_y"
    const val EXTRA_HOME_TOP = "home_top"
    const val EXTRA_PILL_SCALE = "pill_scale"
    const val EXTRA_PILL_THEME = "pill_theme"
    const val EXTRA_STATUS_BAR_PILL = "status_bar_pill"
    const val EXTRA_AOD_PEEK = "aod_peek"
    const val EXTRA_HOME_OFFSET_X = "home_offset_x"
    const val EXTRA_HOME_OFFSET_Y = "home_offset_y"
    const val EXTRA_EDGE_ROUNDING = "edge_rounding"
    const val EXTRA_MAX_WIDTH_PCT = "max_width_pct"
    const val EXTRA_MAX_TEXT_LINES = "max_text_lines"
    const val EXTRA_SHOW_AS_NOTCH = "show_as_notch"
    const val EXTRA_QUICK_ANIM = "quick_anim"
    const val EXTRA_AUTO_COLOR = "auto_color"
    const val EXTRA_AUTO_EXPAND = "auto_expand"
    const val EXTRA_HIDE_IN_FG = "hide_in_fg"
    const val EXTRA_SYSTEM_EVENTS = "system_events"
    const val EXTRA_HIDE_LOCK_APPS = "hide_lock_apps"
    const val EXTRA_LOCK_ICON_MODE = "lock_icon_mode"
    const val EXTRA_AUTO_DISMISS_REPLY = "auto_dismiss_reply"
    const val EXTRA_SMART_PRIVACY = "smart_privacy"
    const val EXTRA_HIDE_NATIVE_LOCK = "hide_native_lock"
    const val EXTRA_FACEID_SIZE_DP = "faceid_size_dp"
    const val EXTRA_FACEID_OFFSET_Y = "faceid_offset_y"
    const val EXTRA_FACEID_SHOW_LABEL = "faceid_show_label"
    const val EXTRA_MINI_SIZE_MODE = "mini_size_mode"
    const val EXTRA_SHOW_CAMERA_EVENT = "show_camera_event"
    const val EXTRA_COLLAPSE_DELAY_SEC = "collapse_delay_sec"
    const val EXTRA_EVENT_HIDE_SEC = "event_hide_sec"
    const val EXTRA_FACEID_HIDE_DS = "faceid_hide_ds"
    const val EXTRA_HIDE_FACE_TEXT = "hide_face_text"
    const val EXTRA_FACEID_HAPTICS = "faceid_haptics"
    const val EXTRA_USE_MONET_ACCENT = "use_monet_accent"
    const val EXTRA_SYNC_ROM_PRIVACY = "sync_rom_privacy"
    const val EXTRA_SYSTEM_EVENT_SEC = "system_event_sec"
    const val EXTRA_SYS_BT_EVENTS = "sys_bt_events"
    const val EXTRA_SYS_RINGER_EVENTS = "sys_ringer_events"
    const val EXTRA_SYS_BAT_EVENTS = "sys_bat_events"
}
