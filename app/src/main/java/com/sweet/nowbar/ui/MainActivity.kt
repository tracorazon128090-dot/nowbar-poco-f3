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
            text = "NowBar — Poco F3 (One UI 7)"
            textSize = 22f
            setPadding(0, 0, 0, dp(8))
        }

        val subtitle = TextView(this).apply {
            text = "فعّل الموديول في LSPosed على نطاق SystemUI ثم أعد تشغيل SystemUI."
            textSize = 14f
            setPadding(0, 0, 0, dp(20))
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
            setPadding(0, dp(10), 0, dp(10))
            setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("show_on_home", isChecked).apply()
                pushSettings()
            }
        }

        val homeTopSwitch = MaterialSwitch(this).apply {
            text = "وضع الشريط أعلى الشاشة الرئيسية (أسلوب One UI 7)"
            isChecked = prefs.getBoolean("home_top", true)
            setPadding(0, 0, 0, dp(10))
            setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("home_top", isChecked).apply()
                pushSettings()
            }
        }

        val customOverlaySwitch = MaterialSwitch(this).apply {
            text = "إظهار الشريط الإضافي (بدلاً من/بجانب شريط الروم المدمج)"
            isChecked = prefs.getBoolean("show_custom_overlay", false)
            setPadding(0, 0, 0, dp(18))
            setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("show_custom_overlay", isChecked).apply()
                pushSettings()
            }
        }

        val lockYLabel = TextView(this).apply {
            val v = prefs.getInt("lock_y", 180)
            text = "ارتفاع شاشة القفل (من الأسفل): $v px"
            textSize = 14f
        }
        val lockYSeek = SeekBar(this).apply {
            max = 500
            progress = prefs.getInt("lock_y", 180)
            setPadding(0, dp(6), 0, dp(16))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    lockYLabel.text = "ارتفاع شاشة القفل (من الأسفل): $p px"
                    if (fromUser) {
                        prefs.edit().putInt("lock_y", p).apply()
                        pushSettings()
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }

        val homeYLabel = TextView(this).apply {
            val v = prefs.getInt("home_y", 12)
            text = "إزاحة الشاشة الرئيسية: $v px"
            textSize = 14f
        }
        val homeYSeek = SeekBar(this).apply {
            max = 400
            progress = prefs.getInt("home_y", 12)
            setPadding(0, dp(6), 0, dp(16))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    homeYLabel.text = "إزاحة الشاشة الرئيسية: $p px"
                    if (fromUser) {
                        prefs.edit().putInt("home_y", p).apply()
                        pushSettings()
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }

        val scaleLabel = TextView(this).apply {
            val pct = prefs.getInt("pill_scale_pct", 100)
            text = "حجم الكبسولة: $pct%"
            textSize = 14f
        }
        val scaleSeek = SeekBar(this).apply {
            max = 55 // 75% to 130%
            progress = (prefs.getInt("pill_scale_pct", 100) - 75).coerceIn(0, 55)
            setPadding(0, dp(6), 0, dp(20))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val pct = 75 + p
                    scaleLabel.text = "حجم الكبسولة: $pct%"
                    if (fromUser) {
                        prefs.edit().putInt("pill_scale_pct", pct).apply()
                        pushSettings()
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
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

        val appPickerBtn = MaterialButton(this).apply {
            text = "اختيار التطبيقات (تفعيل أي تطبيق على Now Bar)"
            setOnClickListener {
                startActivity(Intent(this@MainActivity, AppPickerActivity::class.java))
            }
        }

        val testBtn = MaterialButton(this).apply {
            text = "تجربة عرض Now Bar الآن"
            setOnClickListener {
                pushSettings()
                sendBroadcast(Intent(NowBarActions.ACTION_MEDIA_UPDATE).apply {
                    putExtra(NowBarActions.EXTRA_ACTIVE, true)
                    putExtra(NowBarActions.EXTRA_TITLE, "NowBar One UI 7 Test")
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
        root.addView(homeTopSwitch)
        root.addView(customOverlaySwitch)
        root.addView(lockYLabel)
        root.addView(lockYSeek)
        root.addView(homeYLabel)
        root.addView(homeYSeek)
        root.addView(scaleLabel)
        root.addView(scaleSeek)
        root.addView(notifStatusView)
        root.addView(grantNotifBtn)
        root.addView(appPickerBtn)
        root.addView(testBtn)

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
            putExtra(NowBarActions.EXTRA_SHOW_ON_HOME, prefs.getBoolean("show_on_home", true))
            putExtra(NowBarActions.EXTRA_SHOW_CUSTOM_OVERLAY, prefs.getBoolean("show_custom_overlay", false))
            putExtra(NowBarActions.EXTRA_LOCK_Y, prefs.getInt("lock_y", 180))
            putExtra(NowBarActions.EXTRA_HOME_Y, prefs.getInt("home_y", 12))
            putExtra(NowBarActions.EXTRA_HOME_TOP, prefs.getBoolean("home_top", true))
            putExtra(NowBarActions.EXTRA_PILL_SCALE, prefs.getInt("pill_scale_pct", 100) / 100f)
        })
    }

    private fun isNotificationServiceEnabled(): Boolean {
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        val cn = ComponentName(this, NowBarNotificationListener::class.java).flattenToString()
        return flat.contains(cn)
    }
}
