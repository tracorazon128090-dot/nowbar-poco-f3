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
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.sweet.nowbar.model.NowBarActions
import com.sweet.nowbar.service.NowBarNotificationListener
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : AppCompatActivity() {

    private val prefs by lazy { getSharedPreferences("nowbar_prefs", Context.MODE_PRIVATE) }
    private lateinit var notifStatusView: TextView
    private lateinit var diagStatusView: TextView
    private var lastDiagnosticsReport: String = ""
    private var diagReplyReceived = false
    private val diagHandler = Handler(Looper.getMainLooper())

    private val exportSettingsLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        runCatching {
            val json = exportPrefsToJson()
            contentResolver.openOutputStream(uri)?.use { out ->
                out.write(json.toByteArray(Charsets.UTF_8))
            } ?: error("تعذر فتح الملف للكتابة")
            Toast.makeText(this, "تم تصدير الإعدادات بنجاح ✓", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(this, "فشل التصدير: ${it.message}", Toast.LENGTH_LONG).show()
        }
    }

    private val importSettingsLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        runCatching {
            val text = contentResolver.openInputStream(uri)?.use { inp ->
                inp.readBytes().toString(Charsets.UTF_8)
            } ?: error("تعذر قراءة الملف")
            importPrefsFromJson(text)
            pushSettings()
            Toast.makeText(this, "تم استيراد الإعدادات بنجاح ✓", Toast.LENGTH_SHORT).show()
            recreate()
        }.onFailure {
            Toast.makeText(this, "فشل الاستيراد: ${it.message}", Toast.LENGTH_LONG).show()
        }
    }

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

        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        window.decorView.setBackgroundColor(Color.BLACK)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(dp(18), dp(28), dp(18), dp(28))
        }

        val title = TextView(this).apply {
            text = "SweeT Lock"
            textSize = 31f
            setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
            setPadding(dp(4), 0, dp(4), dp(2))
        }

        val subtitle = TextView(this).apply {
            text = "Dynamic Island & Face ID  •  Poco F3"
            textSize = 13f
            setTextColor(Color.parseColor("#8E8E93"))
            setPadding(dp(4), 0, dp(4), dp(16))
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
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    pushSettings()
                }
            })
        }

        val themeNames = arrayOf("داكن معتم", "زجاجي شفاف", "ملون خفيف", "تلقائي مع الروم")
        val themeBtn = MaterialButton(this).apply {
            val curTheme = prefs.getInt("pill_theme", 0).coerceIn(0, 3)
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
            textSize = 12f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(Color.parseColor("#D1D1D6"))
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0D0D0F"))
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), Color.parseColor("#2C2C2E"))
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

        val exportBtn = MaterialButton(this).apply {
            text = "📤 تصدير الإعدادات (JSON)"
            setOnClickListener {
                exportSettingsLauncher.launch("nowbar_backup.json")
            }
        }

        val importBtn = MaterialButton(this).apply {
            text = "📥 استيراد الإعدادات (JSON)"
            setOnClickListener {
                importSettingsLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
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
                textSize = 12.5f
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
                setTextColor(Color.parseColor("#8E8E93"))
                setPadding(dp(4), dp(14), dp(4), dp(6))
            }
        }

        fun makeSwitch(label: String, key: String, defaultVal: Boolean): MaterialSwitch {
            return MaterialSwitch(this).apply {
                text = label
                isChecked = prefs.getBoolean(key, defaultVal)
                setPadding(0, 0, 0, dp(8))
                setOnCheckedChangeListener { _, isChecked ->
                    prefs.edit().putBoolean(key, isChecked).apply()
                    pushSettings()
                }
            }
        }

        fun makeIntSlider(
            container: LinearLayout,
            titlePrefix: String,
            key: String,
            minVal: Int,
            maxVal: Int,
            defaultVal: Int,
            suffix: String
        ) {
            val cur = prefs.getInt(key, defaultVal).coerceIn(minVal, maxVal)
            val lbl = TextView(this).apply {
                text = "$titlePrefix: $cur$suffix"
                textSize = 13.5f
                setPadding(0, dp(6), 0, dp(2))
            }
            val bar = SeekBar(this).apply {
                max = maxVal - minVal
                progress = cur - minVal
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, p: Int, fromUser: Boolean) {
                        val v = minVal + p
                        lbl.text = "$titlePrefix: $v$suffix"
                        if (fromUser) {
                            prefs.edit().putInt(key, v).apply()
                        }
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {
                        pushSettings()
                    }
                })
            }
            container.addView(lbl)
            container.addView(bar)
        }

        fun makeIosCard(): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(6), dp(14), dp(14))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1C1C1E"))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.parseColor("#2C2C2E"))
            }
        }
        val tabGeneral = makeIosCard()
        val tabPosition = makeIosCard().apply { visibility = android.view.View.GONE }
        val tabAppearance = makeIosCard().apply { visibility = android.view.View.GONE }
        val tabDiag = makeIosCard().apply { visibility = android.view.View.GONE }

        val tabs = listOf(tabGeneral, tabPosition, tabAppearance, tabDiag)
        val tabNames = listOf("عام", "الموضع", "المظهر", "التشخيص")
        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(3), dp(3), dp(3), dp(3))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1C1C1E"))
                cornerRadius = dp(12).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }
        val tabButtons = mutableListOf<TextView>()
        fun styleSegTab(tv: TextView, active: Boolean) {
            tv.setTextColor(if (active) Color.WHITE else Color.parseColor("#8E8E93"))
            tv.typeface = android.graphics.Typeface.create(
                "sans-serif-medium",
                if (active) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL
            )
            tv.background = if (active) GradientDrawable().apply {
                setColor(Color.parseColor("#3A3A3C"))
                cornerRadius = dp(9).toFloat()
            } else null
        }
        for (i in tabNames.indices) {
            val tv = TextView(this).apply {
                text = tabNames[i]
                textSize = 13f
                gravity = android.view.Gravity.CENTER
                setPadding(dp(4), dp(8), dp(4), dp(8))
                setOnClickListener {
                    tabs.forEachIndexed { idx, v -> v.visibility = if (idx == i) android.view.View.VISIBLE else android.view.View.GONE }
                    tabButtons.forEachIndexed { idx, b -> styleSegTab(b, idx == i) }
                }
            }
            styleSegTab(tv, i == 0)
            tabButtons.add(tv)
            tabBar.addView(tv, LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }

        val autoDismissReplySwitch = makeSwitch("إخفاء الإشعار تلقائياً بعد إرسال الرد", "auto_dismiss_reply", true)
        val smartPrivacySwitch = makeSwitch("الخصوصية الذكية (إخفاء نص التطبيقات المخفية دائماً)", "smart_privacy", false)
        val lockIconModeNames = arrayOf("فوق عند الكاميرا فقط", "داخل الكارت فقط", "فوق الكاميرا + داخل الكارت")
        val lockIconModeBtn = MaterialButton(this).apply {
            val cur = prefs.getInt("lock_icon_mode", 0).coerceIn(0, 2)
            text = "موضع أيقونة القفل: ${lockIconModeNames[cur]}"
            setOnClickListener {
                val next = (prefs.getInt("lock_icon_mode", 0) + 1) % lockIconModeNames.size
                prefs.edit().putInt("lock_icon_mode", next).apply()
                text = "موضع أيقونة القفل: ${lockIconModeNames[next]}"
                pushSettings()
            }
        }
        val hideNativeLockSwitch = makeSwitch("إخفاء أيقونة قفل النظام الأصلية على شاشة القفل", "hide_native_lock", false)
        val faceIdShowLabelSwitch = makeSwitch("إظهار نص (تم الفتح / فشل التعرف) جنب أيقونة Face ID", "faceid_show_label", true)
        val testFaceIdBtn = MaterialButton(this).apply {
            text = "🔐 تجربة الدورة الكاملة حول الكاميرا"
            setOnClickListener {
                sendBroadcast(Intent(NowBarActions.ACTION_TEST_FACE_ID).putExtra(NowBarActions.EXTRA_CMD, "demo"))
                Toast.makeText(this@MainActivity, "بص فوق عند الكاميرا: مقفول ← مسح ← نجاح ← فشل", Toast.LENGTH_SHORT).show()
            }
        }
        val testScanBtn = MaterialButton(this).apply {
            text = "🔍 Scan"
            setOnClickListener {
                sendBroadcast(Intent(NowBarActions.ACTION_TEST_FACE_ID).putExtra(NowBarActions.EXTRA_CMD, "scan"))
            }
        }
        val testOkBtn = MaterialButton(this).apply {
            text = "✅ Success"
            setOnClickListener {
                sendBroadcast(Intent(NowBarActions.ACTION_TEST_FACE_ID).putExtra(NowBarActions.EXTRA_CMD, "success"))
            }
        }
        val testFailBtn = MaterialButton(this).apply {
            text = "❌ Failure"
            setOnClickListener {
                sendBroadcast(Intent(NowBarActions.ACTION_TEST_FACE_ID).putExtra(NowBarActions.EXTRA_CMD, "failure"))
            }
        }

        val miniSizeNames = arrayOf("نحيف (144dp)", "متوسط (168dp)", "كامل (216dp)")
        val miniSizeBtn = MaterialButton(this).apply {
            val cur = prefs.getInt("mini_size_mode", 1).coerceIn(0, 2)
            text = "مقاس كبسولة الشاشة الرئيسية: ${miniSizeNames[cur]}"
            setOnClickListener {
                val next = (prefs.getInt("mini_size_mode", 1) + 1) % miniSizeNames.size
                prefs.edit().putInt("mini_size_mode", next).apply()
                text = "مقاس كبسولة الشاشة الرئيسية: ${miniSizeNames[next]}"
                pushSettings()
            }
        }

        val showAsNotchSwitch = makeSwitch("Show as Notch (ملتصق بالحافة العلوية)", "show_as_notch", false)
        val autoColorSwitch = makeSwitch("تلوين تلقائي من أيقونة التطبيق (Auto Color)", "auto_color", true)
        val monetAccentSwitch = makeSwitch("مزامنة لون الروم (Material You / Monet)", "use_monet_accent", false)
        val syncRomPrivacySwitch = makeSwitch("مزامنة خصوصية شاشة القفل مع إعدادات الروم", "sync_rom_privacy", true)
        val quickAnimSwitch = makeSwitch("أنيميشن سريع (Quick Animations)", "quick_anim", false)
        val autoExpandSwitch = makeSwitch("توسيع تلقائي للإشعار الجديد (Auto Expand)", "auto_expand", false)
        val hideInFgSwitch = makeSwitch("إخفاء داخل التطبيق نفسه (Hide in Foreground)", "hide_in_fg", false)
        val ignoreDndSwitch = makeSwitch("تجاهل في وضع عدم الإزعاج (DND)", "ignore_dnd", false)
        val ignoreNonRemSwitch = makeSwitch("تجاهل الإشعارات الثابتة (عدا المكالمات/الموسيقى)", "ignore_non_removable", false)
        val systemEventsSwitch = makeSwitch("أحداث النظام (الكل)", "system_events", true)
        val sysBtEventsSwitch = makeSwitch("البلوتوث والسماعة", "sys_bt_events", true)
        val sysRingerEventsSwitch = makeSwitch("وضع الصوت والصامت والاهتزاز", "sys_ringer_events", true)
        val sysBatEventsSwitch = makeSwitch("تنبيه البطارية المنخفضة", "sys_bat_events", true)
        val showCameraEventSwitch = makeSwitch("مؤشر استخدام الكاميرا في الشريط", "show_camera_event", true)
        val clearAllNowBtn = MaterialButton(this).apply {
            text = "🧹 مسح كل الكروت الحالية"
            setOnClickListener {
                sendBroadcast(Intent(NowBarActions.ACTION_CLEAR_ALL_LIVE))
                Toast.makeText(this@MainActivity, "تم مسح كل الكروت", Toast.LENGTH_SHORT).show()
            }
        }
        val hideFaceTextSwitch = makeSwitch("إخفاء نص Recognizing face الأصلي أسفل الشاشة", "hide_face_text", false)
        val faceIdHapticsSwitch = makeSwitch("اهتزاز خفيف (Haptics) عند نجاح أو فشل Face ID", "faceid_haptics", true)

        tabGeneral.addView(makeSection("شاشة القفل والتطبيقات"))
        tabGeneral.addView(enableSwitch)
        tabGeneral.addView(homeSwitch)
        tabGeneral.addView(hideDupSwitch)
        tabGeneral.addView(hideLockContentSwitch)
        tabGeneral.addView(smartPrivacySwitch)
        tabGeneral.addView(autoDismissReplySwitch)
        tabGeneral.addView(lockIconModeBtn)
        tabGeneral.addView(hideNativeLockSwitch)
        tabGeneral.addView(hideFaceTextSwitch)
        tabGeneral.addView(faceIdShowLabelSwitch)
        tabGeneral.addView(faceIdHapticsSwitch)
        tabGeneral.addView(aodPeekSwitch)
        tabGeneral.addView(notifStatusView)
        tabGeneral.addView(makeRow(grantNotifBtn, appPickerBtn))
        tabGeneral.addView(makeRow(testBtn, clearTestBtn))
        tabGeneral.addView(clearAllNowBtn)

        tabPosition.addView(makeSection("كبسولة شريط الحالة والأبعاد"))
        tabPosition.addView(statusBarPillSwitch)
        tabPosition.addView(miniSizeBtn)
        tabPosition.addView(showAsNotchSwitch)
        makeIntSlider(tabPosition, "الموضع الأفقي (X)", "home_offset_x", -60, 60, 0, "dp")
        makeIntSlider(tabPosition, "الموضع الرأسي (Y)", "home_offset_y", -15, 40, 0, "dp")
        makeIntSlider(tabPosition, "تدوير الحواف (Edge Rounding)", "edge_rounding", 20, 100, 100, "%")
        makeIntSlider(tabPosition, "عرض الكارت الموسّع", "max_width_pct", 70, 100, 100, "%")
        tabPosition.addView(scaleLabel)
        tabPosition.addView(scaleBar)
        tabPosition.addView(makeSection("كبسولة Face ID حول الكاميرا"))
        makeIntSlider(tabPosition, "حجم أيقونة Face ID", "faceid_size_dp", 18, 36, 24, "dp")
        makeIntSlider(tabPosition, "إزاحة رأسية لـ Face ID", "faceid_offset_y", 0, 80, 38, "dp")

        tabAppearance.addView(makeSection("المظهر والأنيميشن"))
        tabAppearance.addView(themeBtn)
        tabAppearance.addView(autoColorSwitch)
        tabAppearance.addView(monetAccentSwitch)
        tabAppearance.addView(syncRomPrivacySwitch)
        tabAppearance.addView(quickAnimSwitch)
        makeIntSlider(tabAppearance, "أقصى عدد سطور للنص", "max_text_lines", 2, 8, 3, " سطور")
        tabAppearance.addView(makeSection("الذكاء وقواعد التجاهل"))
        tabAppearance.addView(autoExpandSwitch)
        tabAppearance.addView(hideInFgSwitch)
        tabAppearance.addView(ignoreDndSwitch)
        tabAppearance.addView(ignoreNonRemSwitch)
        tabAppearance.addView(systemEventsSwitch)
        tabAppearance.addView(sysBtEventsSwitch)
        tabAppearance.addView(sysRingerEventsSwitch)
        tabAppearance.addView(sysBatEventsSwitch)
        tabAppearance.addView(showCameraEventSwitch)
        tabAppearance.addView(makeSection("تخصيص زمن الاختفاء"))
        makeIntSlider(tabAppearance, "إغلاق الكارت الموسّع بعد", "collapse_delay_sec", 2, 12, 4, "ث")
        makeIntSlider(tabAppearance, "مدة إشعارات النظام", "system_event_sec", 1, 8, 3, "ث")
        makeIntSlider(tabAppearance, "اختفاء Smart Peek بعد", "event_hide_sec", 2, 10, 4, "ث")
        makeIntSlider(tabAppearance, "اختفاء Face ID بعد الفتح (×0.1ث)", "faceid_hide_ds", 5, 30, 12, "")

        tabDiag.addView(makeSection("التشخيص والتحكم بالنظام"))
        tabDiag.addView(makeRow(diagBtn, copyDiagBtn))
        tabDiag.addView(testFaceIdBtn)
        val faceIdTestRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(2), 0, dp(4))
            addView(testScanBtn, LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(3) })
            addView(testOkBtn, LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(2); marginEnd = dp(2) })
            addView(testFailBtn, LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(3) })
        }
        tabDiag.addView(faceIdTestRow)
        tabDiag.addView(makeRow(exportBtn, importBtn))
        tabDiag.addView(makeRow(restartSysUiBtn, resetBtn))
        tabDiag.addView(diagStatusView)

        root.addView(title)
        root.addView(subtitle)
        root.addView(tabBar)
        root.addView(tabGeneral)
        root.addView(tabPosition)
        root.addView(tabAppearance)
        root.addView(tabDiag)

        val iosBlue = Color.parseColor("#0A84FF")
        val iosGreen = Color.parseColor("#34C759")
        val iosRed = Color.parseColor("#FF453A")
        val switchTrackColors = android.content.res.ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(iosGreen, Color.parseColor("#39393D"))
        )
        val thumbWhite = android.content.res.ColorStateList.valueOf(Color.WHITE)

        fun applyIosTheme(view: android.view.View) {
            when (view) {
                is MaterialSwitch -> {
                    view.setTextColor(Color.parseColor("#F5F5F7"))
                    view.textSize = 14f
                    view.trackTintList = switchTrackColors
                    view.thumbTintList = thumbWhite
                    view.trackDecorationTintList = android.content.res.ColorStateList.valueOf(Color.TRANSPARENT)
                    view.setPadding(0, dp(6), 0, dp(6))
                }
                is SeekBar -> {
                    view.progressTintList = android.content.res.ColorStateList.valueOf(iosBlue)
                    view.thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
                    view.progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#3A3A3C"))
                }
                is MaterialButton -> {
                    val label = view.text?.toString() ?: ""
                    val isDanger = label.contains("مسح") || label.contains("ضبط") || label.contains("Failure") || label.contains("إعادة تشغيل")
                    val isSuccess = label.contains("Success") || label.contains("تشغيل") || label.contains("تجربة الدورة")
                    val isAccent = label.contains("صلاحية") || label.contains("اختيار") || label.contains("تصدير") || label.contains("استيراد")
                    val bgColor = when {
                        isDanger -> Color.parseColor("#3A1D20")
                        isSuccess -> Color.parseColor("#163522")
                        isAccent -> Color.parseColor("#152A45")
                        else -> Color.parseColor("#2C2C2E")
                    }
                    val fgColor = when {
                        isDanger -> iosRed
                        isSuccess -> iosGreen
                        isAccent -> iosBlue
                        else -> Color.parseColor("#F5F5F7")
                    }
                    view.backgroundTintList = android.content.res.ColorStateList.valueOf(bgColor)
                    view.setTextColor(fgColor)
                    view.cornerRadius = dp(12)
                    view.elevation = 0f
                    view.stateListAnimator = null
                    view.textSize = 12.5f
                    view.isAllCaps = false
                    view.strokeWidth = 0
                }
                is TextView -> {
                    if (view !== title && view !== subtitle && view !== diagStatusView &&
                        view.currentTextColor != Color.parseColor("#8E8E93") && !tabButtons.contains(view)) {
                        view.setTextColor(Color.parseColor("#E5E5EA"))
                    }
                }
            }
            if (view is android.view.ViewGroup) {
                for (idx in 0 until view.childCount) {
                    applyIosTheme(view.getChildAt(idx))
                }
            }
        }
        tabs.forEach { applyIosTheme(it) }

        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            setBackgroundColor(Color.BLACK)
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
            putExtra(NowBarActions.EXTRA_HOME_OFFSET_X, prefs.getInt("home_offset_x", 0))
            putExtra(NowBarActions.EXTRA_HOME_OFFSET_Y, prefs.getInt("home_offset_y", 0))
            putExtra(NowBarActions.EXTRA_EDGE_ROUNDING, prefs.getInt("edge_rounding", 100))
            putExtra(NowBarActions.EXTRA_MAX_WIDTH_PCT, prefs.getInt("max_width_pct", 100))
            putExtra(NowBarActions.EXTRA_MAX_TEXT_LINES, prefs.getInt("max_text_lines", 3))
            putExtra(NowBarActions.EXTRA_SHOW_AS_NOTCH, prefs.getBoolean("show_as_notch", false))
            putExtra(NowBarActions.EXTRA_QUICK_ANIM, prefs.getBoolean("quick_anim", false))
            putExtra(NowBarActions.EXTRA_AUTO_COLOR, prefs.getBoolean("auto_color", true))
            putExtra(NowBarActions.EXTRA_AUTO_EXPAND, prefs.getBoolean("auto_expand", false))
            putExtra(NowBarActions.EXTRA_HIDE_IN_FG, prefs.getBoolean("hide_in_fg", false))
            putExtra(NowBarActions.EXTRA_SYSTEM_EVENTS, prefs.getBoolean("system_events", true))
            putExtra(NowBarActions.EXTRA_LOCK_ICON_MODE, prefs.getInt("lock_icon_mode", 0))
            putExtra(NowBarActions.EXTRA_AUTO_DISMISS_REPLY, prefs.getBoolean("auto_dismiss_reply", true))
            putExtra(NowBarActions.EXTRA_SMART_PRIVACY, prefs.getBoolean("smart_privacy", false))
            putExtra(NowBarActions.EXTRA_HIDE_NATIVE_LOCK, prefs.getBoolean("hide_native_lock", false))
            putExtra(NowBarActions.EXTRA_FACEID_SIZE_DP, prefs.getInt("faceid_size_dp", 24))
            putExtra(NowBarActions.EXTRA_FACEID_OFFSET_Y, prefs.getInt("faceid_offset_y", 38))
            putExtra(NowBarActions.EXTRA_FACEID_SHOW_LABEL, prefs.getBoolean("faceid_show_label", true))
            putExtra(NowBarActions.EXTRA_MINI_SIZE_MODE, prefs.getInt("mini_size_mode", 1))
            putExtra(NowBarActions.EXTRA_SHOW_CAMERA_EVENT, prefs.getBoolean("show_camera_event", true))
            putExtra(NowBarActions.EXTRA_SYSTEM_EVENT_SEC, prefs.getInt("system_event_sec", 3))
            putExtra(NowBarActions.EXTRA_SYS_BT_EVENTS, prefs.getBoolean("sys_bt_events", true))
            putExtra(NowBarActions.EXTRA_SYS_RINGER_EVENTS, prefs.getBoolean("sys_ringer_events", true))
            putExtra(NowBarActions.EXTRA_SYS_BAT_EVENTS, prefs.getBoolean("sys_bat_events", true))
            putExtra(NowBarActions.EXTRA_COLLAPSE_DELAY_SEC, prefs.getInt("collapse_delay_sec", 4))
            putExtra(NowBarActions.EXTRA_EVENT_HIDE_SEC, prefs.getInt("event_hide_sec", 4))
            putExtra(NowBarActions.EXTRA_FACEID_HIDE_DS, prefs.getInt("faceid_hide_ds", 12))
            putExtra(NowBarActions.EXTRA_HIDE_FACE_TEXT, prefs.getBoolean("hide_face_text", false))
            putExtra(NowBarActions.EXTRA_FACEID_HAPTICS, prefs.getBoolean("faceid_haptics", true))
            putExtra(NowBarActions.EXTRA_USE_MONET_ACCENT, prefs.getBoolean("use_monet_accent", false))
            putExtra(NowBarActions.EXTRA_SYNC_ROM_PRIVACY, prefs.getBoolean("sync_rom_privacy", true))
            val hideLockApps = prefs.getStringSet("hide_lock_apps", emptySet()) ?: emptySet()
            putStringArrayListExtra(NowBarActions.EXTRA_HIDE_LOCK_APPS, ArrayList(hideLockApps))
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

    private fun exportPrefsToJson(): String {
        val prefsObj = JSONObject()
        for ((k, v) in prefs.all) {
            val entry = JSONObject()
            when (v) {
                is Boolean -> entry.put("t", "b").put("v", v)
                is Int -> entry.put("t", "i").put("v", v)
                is Long -> entry.put("t", "l").put("v", v)
                is Float -> entry.put("t", "f").put("v", v.toDouble())
                is String -> entry.put("t", "s").put("v", v)
                is Set<*> -> {
                    val arr = JSONArray()
                    v.filterIsInstance<String>().forEach { arr.put(it) }
                    entry.put("t", "ss").put("v", arr)
                }
                else -> continue
            }
            prefsObj.put(k, entry)
        }
        return JSONObject()
            .put("version", 1)
            .put("prefs", prefsObj)
            .toString(2)
    }

    private fun importPrefsFromJson(jsonText: String) {
        val root = JSONObject(jsonText)
        val prefsObj = root.optJSONObject("prefs") ?: error("ملف JSON غير صالح")
        val editor = prefs.edit().clear()
        val keys = prefsObj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val entry = prefsObj.optJSONObject(k) ?: continue
            when (entry.optString("t")) {
                "b" -> editor.putBoolean(k, entry.optBoolean("v"))
                "i" -> editor.putInt(k, entry.optInt("v"))
                "l" -> editor.putLong(k, entry.optLong("v"))
                "f" -> editor.putFloat(k, entry.optDouble("v").toFloat())
                "s" -> editor.putString(k, entry.optString("v"))
                "ss" -> {
                    val arr = entry.optJSONArray("v") ?: JSONArray()
                    val set = mutableSetOf<String>()
                    for (i in 0 until arr.length()) {
                        set.add(arr.optString(i))
                    }
                    editor.putStringSet(k, set)
                }
            }
        }
        editor.apply()
    }

    private fun isNotificationServiceEnabled(): Boolean {
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        val cn = ComponentName(this, NowBarNotificationListener::class.java).flattenToString()
        return flat.contains(cn)
    }
}
