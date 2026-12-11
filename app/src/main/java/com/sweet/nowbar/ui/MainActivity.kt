package com.sweet.nowbar.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.ScrollView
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
            text = "NowBar Lock Screen — Poco F3"
            textSize = 21f
            setPadding(0, 0, 0, dp(8))
        }

        val subtitle = TextView(this).apply {
            text = "اضغط مطولاً على الكبسولة واسحبها لأي مكان لتثبيتها. اقفل Dynamic Bar بتاع الروم من إعدادات شاشة القفل عشان يظهر شريط واحد بس."
            textSize = 13.5f
            setPadding(0, 0, 0, dp(20))
        }

        val enableSwitch = MaterialSwitch(this).apply {
            text = "تفعيل NowBar"
            isChecked = prefs.getBoolean("enabled", true)
            setPadding(0, 0, 0, dp(10))
            setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("enabled", isChecked).apply()
                pushSettings()
            }
        }

        val homeSwitch = MaterialSwitch(this).apply {
            text = "إظهار NowBar في الشاشة الرئيسية والتطبيقات"
            isChecked = prefs.getBoolean("show_on_home", false)
            setPadding(0, 0, 0, dp(10))
            setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("show_on_home", isChecked).apply()
                pushSettings()
            }
        }

        val hideDupSwitch = MaterialSwitch(this).apply {
            text = "إخفاء الإشعارات المكررة من شاشة القفل"
            isChecked = prefs.getBoolean("hide_lock_duplicates", true)
            setPadding(0, 0, 0, dp(20))
            setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("hide_lock_duplicates", isChecked).apply()
                pushSettings()
            }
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
            text = "اختيار التطبيقات (تظهر في NowBar)"
            setOnClickListener {
                startActivity(Intent(this@MainActivity, AppPickerActivity::class.java))
            }
        }

        root.addView(title)
        root.addView(subtitle)
        root.addView(enableSwitch)
        root.addView(homeSwitch)
        root.addView(hideDupSwitch)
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
            putExtra(NowBarActions.EXTRA_ENABLED, prefs.getBoolean("enabled", true))
            putExtra(NowBarActions.EXTRA_SHOW_ON_HOME, prefs.getBoolean("show_on_home", false))
            putExtra(NowBarActions.EXTRA_SHOW_CUSTOM_OVERLAY, true)
            putExtra(NowBarActions.EXTRA_HIDE_LOCK_DUPLICATES, prefs.getBoolean("hide_lock_duplicates", true))
        })
        val allowed = prefs.getStringSet("allowed_apps", emptySet()) ?: emptySet()
        sendBroadcast(Intent(NowBarActions.ACTION_ALLOWED_APPS_CHANGED).apply {
            putStringArrayListExtra(NowBarActions.EXTRA_ALLOWED_APPS, ArrayList(allowed))
        })
    }

    private fun isNotificationServiceEnabled(): Boolean {
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        val cn = ComponentName(this, NowBarNotificationListener::class.java).flattenToString()
        return flat.contains(cn)
    }
}
