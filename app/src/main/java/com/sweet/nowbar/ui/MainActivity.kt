package com.sweet.nowbar.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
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
            setPadding(dp(24), dp(42), dp(24), dp(24))
        }

        val title = TextView(this).apply {
            text = "Dynamic Bar Enhancer — Poco F3"
            textSize = 21f
            setPadding(0, 0, 0, dp(8))
        }

        val subtitle = TextView(this).apply {
            text = "تخصيص وتطوير الـ Dynamic Bar المدمج في روم Infinity X 4.1 عبر LSPosed."
            textSize = 14f
            setPadding(0, 0, 0, dp(20))
        }

        val bottomSwitch = MaterialSwitch(this).apply {
            text = "تحريك لوحة Dynamic Bar لأسفل الشاشة"
            isChecked = !prefs.getBoolean("home_top", true)
            setPadding(0, 0, 0, dp(10))
            setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("home_top", !isChecked).apply()
                pushSettings()
            }
        }

        val longAlertsSwitch = MaterialSwitch(this).apply {
            text = "إبقاء إشعارات Dynamic Bar ظاهرة 30 ثانية"
            isChecked = prefs.getBoolean("keep_long_alerts", true)
            setPadding(0, 0, 0, dp(10))
            setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("keep_long_alerts", isChecked).apply()
                pushSettings()
            }
        }

        val hideDupSwitch = MaterialSwitch(this).apply {
            text = "إخفاء الإشعارات المكررة من شاشة القفل (تظهر في الشيبس فقط)"
            isChecked = prefs.getBoolean("hide_lock_duplicates", true)
            setPadding(0, 0, 0, dp(14))
            setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("hide_lock_duplicates", isChecked).apply()
                pushSettings()
            }
        }

        val lockYLabel = TextView(this).apply {
            val v = prefs.getInt("lock_y", 160)
            text = "إزاحة لوحة Dynamic Bar: $v px"
            textSize = 14f
        }
        val lockYSeek = SeekBar(this).apply {
            max = 500
            progress = prefs.getInt("lock_y", 160)
            setPadding(0, dp(6), 0, dp(20))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    lockYLabel.text = "إزاحة لوحة Dynamic Bar: $p px"
                    if (fromUser) {
                        prefs.edit().putInt("lock_y", p).apply()
                        pushSettings()
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }

        notifStatusView = TextView(this).apply {
            textSize = 14f
            setPadding(0, 0, 0, dp(10))
        }

        val grantNotifBtn = MaterialButton(this).apply {
            text = "منح صلاحية قراءة الإشعارات"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
        }

        val appPickerBtn = MaterialButton(this).apply {
            text = "اختيار التطبيقات (تفعيل أي تطبيق في Dynamic Bar)"
            setOnClickListener {
                startActivity(Intent(this@MainActivity, AppPickerActivity::class.java))
            }
        }

        root.addView(title)
        root.addView(subtitle)
        root.addView(bottomSwitch)
        root.addView(longAlertsSwitch)
        root.addView(hideDupSwitch)
        root.addView(lockYLabel)
        root.addView(lockYSeek)
        root.addView(notifStatusView)
        root.addView(grantNotifBtn)
        root.addView(appPickerBtn)

        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() {
        super.onResume()
        pushSettings()
        val enabled = isNotificationServiceEnabled()
        notifStatusView.text = if (enabled) {
            "حالة صلاحية الإشعارات: مفعّلة ✓"
        } else {
            "حالة صلاحية الإشعارات: غير مفعّلة ✗"
        }
    }

    private fun pushSettings() {
        sendBroadcast(Intent(NowBarActions.ACTION_SETTINGS_CHANGED).apply {
            putExtra(NowBarActions.EXTRA_ENABLED, true)
            putExtra(NowBarActions.EXTRA_SHOW_ON_HOME, true)
            putExtra(NowBarActions.EXTRA_SHOW_CUSTOM_OVERLAY, false)
            putExtra(NowBarActions.EXTRA_LOCK_Y, prefs.getInt("lock_y", 160))
            putExtra(NowBarActions.EXTRA_HOME_TOP, prefs.getBoolean("home_top", true))
            putExtra(NowBarActions.EXTRA_KEEP_LONG_ALERTS, prefs.getBoolean("keep_long_alerts", true))
            putExtra(NowBarActions.EXTRA_HIDE_LOCK_DUPLICATES, prefs.getBoolean("hide_lock_duplicates", true))
        })
    }

    private fun isNotificationServiceEnabled(): Boolean {
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        val cn = ComponentName(this, NowBarNotificationListener::class.java).flattenToString()
        return flat.contains(cn)
    }
}
