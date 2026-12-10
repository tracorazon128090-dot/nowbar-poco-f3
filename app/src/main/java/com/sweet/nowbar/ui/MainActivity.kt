package com.sweet.nowbar.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.sweet.nowbar.model.NowBarActions
import com.sweet.nowbar.service.NowBarNotificationListener

class MainActivity : AppCompatActivity() {

    private val prefs by lazy { getSharedPreferences("nowbar_prefs", Context.MODE_PRIVATE) }
    private lateinit var notifStatusView: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val dp = { v: Int -> (v * resources.displayMetrics.density).toInt() }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(48), dp(24), dp(24))
        }

        val title = TextView(this).apply {
            text = "NowBar — Poco F3 (Infinity X)"
            textSize = 22f
            setPadding(0, 0, 0, dp(8))
        }

        val subtitle = TextView(this).apply {
            text = "تأكد من تفعيل الموديول في LSPosed على نطاق SystemUI ثم أعد تشغيل SystemUI."
            textSize = 14f
            setPadding(0, 0, 0, dp(24))
        }

        val enableSwitch = MaterialSwitch(this).apply {
            text = "تفعيل Now Bar"
            isChecked = prefs.getBoolean("enabled", true)
            setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("enabled", isChecked).apply()
                pushSettings()
            }
        }

        val homeSwitch = MaterialSwitch(this).apply {
            text = "إظهار الشريط في الشاشة الرئيسية والتطبيقات"
            isChecked = prefs.getBoolean("show_on_home", true)
            setPadding(0, dp(12), 0, dp(20))
            setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("show_on_home", isChecked).apply()
                pushSettings()
            }
        }

        notifStatusView = TextView(this).apply {
            textSize = 14f
            setPadding(0, 0, 0, dp(8))
        }

        val grantNotifBtn = MaterialButton(this).apply {
            text = "منح صلاحية قراءة الإشعارات (للميديا والمؤقت)"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
        }

        val testBtn = MaterialButton(this).apply {
            text = "تجربة عرض Now Bar الآن"
            setOnClickListener {
                sendBroadcast(Intent(NowBarActions.ACTION_MEDIA_UPDATE).apply {
                    putExtra(NowBarActions.EXTRA_ACTIVE, true)
                    putExtra(NowBarActions.EXTRA_TITLE, "NowBar Test Track")
                    putExtra(NowBarActions.EXTRA_ARTIST, "Poco F3 · Infinity X 4.1")
                    putExtra(NowBarActions.EXTRA_IS_PLAYING, true)
                    putExtra(NowBarActions.EXTRA_PACKAGE, packageName)
                })
            }
        }

        root.addView(title)
        root.addView(subtitle)
        root.addView(enableSwitch)
        root.addView(homeSwitch)
        root.addView(notifStatusView)
        root.addView(grantNotifBtn)
        root.addView(testBtn)

        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        val enabled = isNotificationServiceEnabled()
        notifStatusView.text = if (enabled) {
            "حالة صلاحية الإشعارات: مفعّلة ✓"
        } else {
            "حالة صلاحية الإشعارات: غير مفعّلة ✗"
        }
    }

    private fun pushSettings() {
        sendBroadcast(Intent(NowBarActions.ACTION_SETTINGS_CHANGED).apply {
            putExtra(NowBarActions.EXTRA_ENABLED, prefs.getBoolean("enabled", true))
            putExtra(NowBarActions.EXTRA_SHOW_ON_HOME, prefs.getBoolean("show_on_home", true))
        })
    }

    private fun isNotificationServiceEnabled(): Boolean {
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        val cn = ComponentName(this, NowBarNotificationListener::class.java).flattenToString()
        return flat.contains(cn)
    }
}
