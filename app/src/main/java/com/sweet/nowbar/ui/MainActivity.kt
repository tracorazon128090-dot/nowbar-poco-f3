package com.sweet.nowbar.ui

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.sweet.nowbar.model.NowBarActions
import com.sweet.nowbar.service.NowBarNotificationListener

class MainActivity : AppCompatActivity() {

    private val prefs by lazy { getSharedPreferences("nowbar_prefs", Context.MODE_PRIVATE) }
    private lateinit var notifStatusView: TextView
    private lateinit var diagStatusView: TextView
    private var lastDiagnosticsReport: String = ""
    private var diagReplyReceived = false
    private val diagHandler = Handler(Looper.getMainLooper())

    private val diagReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == NowBarActions.ACTION_DIAGNOSTICS_REPLY) {
                diagReplyReceived = true
                val sysReport = intent.getStringExtra(NowBarActions.EXTRA_DIAGNOSTICS_TEXT) ?: ""
                updateDiagnosticsUi(sysReport)
            }
        }
    }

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
            setPadding(0, 0, 0, dp(10))
            setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("hide_lock_duplicates", isChecked).apply()
                pushSettings()
            }
        }

        val hideLockContentSwitch = MaterialSwitch(this).apply {
            text = "إخفاء محتوى الرسائل ومنع الرد قبل فتح القفل (بصمة/وجه)"
            isChecked = prefs.getBoolean("hide_lock_content", true)
            setPadding(0, 0, 0, dp(10))
            setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("hide_lock_content", isChecked).apply()
                pushSettings()
            }
        }

        val statusBarPillSwitch = MaterialSwitch(this).apply {
            text = "كبسولة شريط الحالة بعد القفل (حول الكاميرا)"
            isChecked = prefs.getBoolean("status_bar_pill", true)
            setPadding(0, 0, 0, dp(10))
            setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("status_bar_pill", isChecked).apply()
                pushSettings()
            }
        }

        val aodPeekSwitch = MaterialSwitch(this).apply {
            text = "وضع AOD خفيف لحماية الشاشة (إظهار باهت)"
            isChecked = prefs.getBoolean("aod_peek", false)
            setPadding(0, 0, 0, dp(14))
            setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("aod_peek", isChecked).apply()
                pushSettings()
            }
        }

        val scaleLabel = TextView(this).apply {
            val cur = prefs.getFloat("pill_scale", 1.0f)
            text = "حجم الكبسولة: ${String.format("%.2fx", cur)}"
            textSize = 13.5f
            setPadding(0, dp(4), 0, dp(4))
        }

        val scaleBar = SeekBar(this).apply {
            max = 40
            progress = ((prefs.getFloat("pill_scale", 1.0f) - 0.80f) * 100f).toInt().coerceIn(0, 40)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, p: Int, fromUser: Boolean) {
                    val scale = 0.80f + (p / 100f)
                    scaleLabel.text = "حجم الكبسولة: ${String.format("%.2fx", scale)}"
                    if (fromUser) {
                        prefs.edit().putFloat("pill_scale", scale).apply()
                        pushSettings()
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }

        val themeNames = arrayOf("داكن معتم", "زجاجي شفاف", "ملون خفيف")
        val themeBtn = MaterialButton(this).apply {
            val curTheme = prefs.getInt("pill_theme", 0).coerceIn(0, 2)
            text = "نمط الكبسولة: ${themeNames[curTheme]}"
            setOnClickListener {
                val next = (prefs.getInt("pill_theme", 0) + 1) % themeNames.size
                prefs.edit().putInt("pill_theme", next).apply()
                text = "نمط الكبسولة: ${themeNames[next]}"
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

        val testBtn = MaterialButton(this).apply {
            text = "🧪 تشغيل تجربة متعددة (شاشة القفل)"
            setOnClickListener {
                sendTestCards(active = true)
                Toast.makeText(
                    this@MainActivity,
                    "تم إرسال 4 بطاقات تجريبية — اقفل الشاشة وجرّب التقليب!",
                    Toast.LENGTH_LONG
                ).show()
            }
        }

        val clearTestBtn = MaterialButton(this).apply {
            text = "🧹 مسح بطاقات التجربة"
            setOnClickListener {
                sendTestCards(active = false)
                Toast.makeText(this@MainActivity, "تم مسح بطاقات التجربة", Toast.LENGTH_SHORT).show()
            }
        }

        diagStatusView = TextView(this).apply {
            textSize = 12.5f
            setTextColor(Color.parseColor("#E6FFFFFF"))
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1E222D"))
                cornerRadius = dp(12).toFloat()
            }
        }

        val diagBtn = MaterialButton(this).apply {
            text = "🔍 فحص وتشخيص الأعطال"
            setOnClickListener { runDiagnostics() }
        }

        val copyDiagBtn = MaterialButton(this).apply {
            text = "📋 نسخ تقرير التشخيص"
            setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("NowBar Diagnostics", lastDiagnosticsReport))
                Toast.makeText(this@MainActivity, "تم نسخ التقرير", Toast.LENGTH_SHORT).show()
            }
        }

        val restartSysUiBtn = MaterialButton(this).apply {
            text = "🔄 إعادة تشغيل SystemUI (بالروت)"
            setOnClickListener {
                Thread {
                    val ok = runCatching {
                        val proc = Runtime.getRuntime().exec(arrayOf("su", "-c", "killall com.android.systemui || pkill -f com.android.systemui"))
                        proc.waitFor() == 0
                    }.getOrDefault(false)
                    runOnUiThread {
                        Toast.makeText(
                            this@MainActivity,
                            if (ok) "جاري إعادة تشغيل SystemUI..." else "تعذر الحصول على صلاحية الروت (su)",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }.start()
            }
        }

        val resetBtn = MaterialButton(this).apply {
            text = "↺ إعادة ضبط الإعدادات والموقع الافتراضي"
            setOnClickListener {
                prefs.edit()
                    .putBoolean("enabled", true)
                    .putBoolean("show_on_home", false)
                    .putBoolean("hide_lock_duplicates", true)
                    .putBoolean("hide_lock_content", true)
                    .putBoolean("status_bar_pill", true)
                    .putBoolean("aod_peek", false)
                    .putFloat("pill_scale", 1.0f)
                    .putInt("pill_theme", 0)
                    .apply()
                recreate()
                Toast.makeText(this@MainActivity, "تمت إعادة الضبط", Toast.LENGTH_SHORT).show()
            }
        }

        fun makeRow(left: android.view.View, right: android.view.View): LinearLayout {
            return LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(2), 0, dp(4))
                addView(left, LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(4)
                })
                addView(right, LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(4)
                })
            }
        }

        fun makeSection(label: String): TextView {
            return TextView(this).apply {
                text = label
                textSize = 13f
                setTextColor(Color.parseColor("#80CBC4"))
                setPadding(0, dp(12), 0, dp(4))
            }
        }

        root.addView(title)
        root.addView(subtitle)
        root.addView(makeSection("إعدادات شاشة القفل والحماية"))
        root.addView(enableSwitch)
        root.addView(homeSwitch)
        root.addView(hideDupSwitch)
        root.addView(hideLockContentSwitch)
        root.addView(aodPeekSwitch)
        root.addView(makeSection("شريط الحالة والمظهر"))
        root.addView(statusBarPillSwitch)
        root.addView(scaleLabel)
        root.addView(scaleBar)
        root.addView(themeBtn)
        root.addView(makeSection("التطبيقات والاختبار"))
        root.addView(notifStatusView)
        root.addView(makeRow(grantNotifBtn, appPickerBtn))
        root.addView(makeRow(testBtn, clearTestBtn))
        root.addView(makeSection("التشخيص والنظام"))
        root.addView(makeRow(diagBtn, copyDiagBtn))
        root.addView(makeRow(restartSysUiBtn, resetBtn))
        root.addView(diagStatusView)

        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            addView(root)
        })
    }

    override fun onResume() {
        super.onResume()
        val filter = IntentFilter(NowBarActions.ACTION_DIAGNOSTICS_REPLY)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(diagReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(diagReceiver, filter)
        }
        pushSettings()
        val enabled = isNotificationServiceEnabled()
        notifStatusView.text = if (enabled) {
            "حالة صلاحية الإشعارات: مفعّلة ✓"
        } else {
            "حالة صلاحية الإشعارات: غير مفعّلة ✗"
        }
        runDiagnostics()
    }

    override fun onPause() {
        super.onPause()
        diagHandler.removeCallbacksAndMessages(null)
        runCatching { unregisterReceiver(diagReceiver) }
    }

    fun isModuleActive(): Boolean = false

    private fun runDiagnostics() {
        diagReplyReceived = false
        updateDiagnosticsUi("جاري فحص SystemUI...")
        sendBroadcast(Intent(NowBarActions.ACTION_PING_DIAGNOSTICS))
        diagHandler.removeCallbacksAndMessages(null)
        diagHandler.postDelayed({
            if (!diagReplyReceived) {
                updateDiagnosticsUi("SystemUI Hook: NO REPLY ✗\n(فعّل الموديول في LSPosed + اختر System UI + أعد تشغيل النظام)")
            }
        }, 1200L)
    }

    private fun updateDiagnosticsUi(systemUiPart: String) {
        val lspActive = isModuleActive()
        val notifOk = isNotificationServiceEnabled()
        val allowedCount = prefs.getStringSet("allowed_apps", emptySet())?.size ?: 0
        val report = buildString {
            append("LSPosed Module: ${if (lspActive) "ACTIVE ✓" else "INACTIVE ✗ (افتح LSPosed وفعّل الزرار الرئيسي!)"}\n")
            append("Notification Listener: ${if (notifOk) "ENABLED ✓" else "DISABLED ✗"}\n")
            append("Selected Apps: $allowedCount\n")
            append("---\n")
            append(systemUiPart)
        }
        lastDiagnosticsReport = report
        diagStatusView.text = report
    }

    private fun pushSettings() {
        sendBroadcast(Intent(NowBarActions.ACTION_SETTINGS_CHANGED).apply {
            putExtra(NowBarActions.EXTRA_ENABLED, prefs.getBoolean("enabled", true))
            putExtra(NowBarActions.EXTRA_SHOW_ON_HOME, prefs.getBoolean("show_on_home", false))
            putExtra(NowBarActions.EXTRA_SHOW_CUSTOM_OVERLAY, true)
            putExtra(NowBarActions.EXTRA_HIDE_LOCK_DUPLICATES, prefs.getBoolean("hide_lock_duplicates", true))
            putExtra(NowBarActions.EXTRA_HIDE_LOCK_CONTENT, prefs.getBoolean("hide_lock_content", true))
            putExtra(NowBarActions.EXTRA_STATUS_BAR_PILL, prefs.getBoolean("status_bar_pill", true))
            putExtra(NowBarActions.EXTRA_AOD_PEEK, prefs.getBoolean("aod_peek", false))
            putExtra(NowBarActions.EXTRA_PILL_SCALE, prefs.getFloat("pill_scale", 1.0f))
            putExtra(NowBarActions.EXTRA_PILL_THEME, prefs.getInt("pill_theme", 0))
        })
        val allowed = prefs.getStringSet("allowed_apps", emptySet()) ?: emptySet()
        sendBroadcast(Intent(NowBarActions.ACTION_ALLOWED_APPS_CHANGED).apply {
            putStringArrayListExtra(NowBarActions.EXTRA_ALLOWED_APPS, ArrayList(allowed))
        })
    }

    private fun sendTestCards(active: Boolean) {
        val samples = listOf(
            Triple("test_wa", "com.whatsapp", Triple("WhatsApp", "Ahmed", "ازيك يا بطل، فاضي النهاردة؟")),
            Triple("test_tg", "org.telegram.messenger", Triple("Telegram", "Tech Channel", "تحديث جديد متاح للتحميل الآن 🚀")),
            Triple("test_uber", "com.ubercab", Triple("Uber", "الكابتن في الطريق", "يصل خلال 3 دقائق - سيارة بيضاء"))
        )
        for ((key, pkg, info) in samples) {
            sendBroadcast(Intent(NowBarActions.ACTION_LIVE_APP_UPDATE).apply {
                putExtra(NowBarActions.EXTRA_NOTIF_KEY, key)
                putExtra(NowBarActions.EXTRA_PACKAGE, pkg)
                putExtra(NowBarActions.EXTRA_ACTIVE, active)
                if (active) {
                    putExtra(NowBarActions.EXTRA_APP_NAME, info.first)
                    putExtra(NowBarActions.EXTRA_TITLE, info.second)
                    putExtra(NowBarActions.EXTRA_TEXT, info.third)
                    putExtra(NowBarActions.EXTRA_HAS_REPLY, key != "test_uber")
                    if (key == "test_uber") {
                        putExtra(NowBarActions.EXTRA_PROGRESS, 65)
                        putExtra(NowBarActions.EXTRA_PROGRESS_MAX, 100)
                    }
                }
            })
        }
        sendBroadcast(Intent(NowBarActions.ACTION_MEDIA_UPDATE).apply {
            putExtra(NowBarActions.EXTRA_ACTIVE, active)
            if (active) {
                putExtra(NowBarActions.EXTRA_TITLE, "Starboy")
                putExtra(NowBarActions.EXTRA_ARTIST, "The Weeknd")
                putExtra(NowBarActions.EXTRA_IS_PLAYING, true)
                putExtra(NowBarActions.EXTRA_PACKAGE, "com.spotify.music")
                putExtra(NowBarActions.EXTRA_DURATION, 230000L)
                putExtra(NowBarActions.EXTRA_POSITION, 95000L)
            }
        })
    }

    private fun isNotificationServiceEnabled(): Boolean {
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        val cn = ComponentName(this, NowBarNotificationListener::class.java).flattenToString()
        return flat.contains(cn)
    }
}
