package com.sweet.nowbar.ui

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.sweet.nowbar.model.NowBarActions
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

class AppPickerActivity : AppCompatActivity() {

    private data class AppEntry(
        val label: String,
        val packageName: String,
        var enabled: Boolean
    )

    private val prefs by lazy { getSharedPreferences("nowbar_prefs", Context.MODE_PRIVATE) }
    private var allApps: List<AppEntry> = emptyList()
    private var filteredApps: List<AppEntry> = emptyList()
    private var showSelectedOnly = false
    private var currentQuery = ""
    private var hideLockSet: MutableSet<String> = mutableSetOf()
    private val iconCache = ConcurrentHashMap<String, Drawable>()
    private val iconExecutor = Executors.newFixedThreadPool(2)
    private lateinit var headerView: TextView
    private lateinit var adapter: AppAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val dp = { v: Int -> (v * resources.displayMetrics.density).toInt() }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setPadding(dp(16), dp(14), dp(16), dp(12))
        }

        headerView = TextView(this).apply {
            text = "تطبيقات Now Bar"
            textSize = 20f
            setTextColor(Color.WHITE)
            setPadding(dp(4), 0, dp(4), dp(4))
        }

        val hintView = TextView(this).apply {
            text = "💡 اضغط مطولاً على أي تطبيق لإخفائه على شاشة القفل فقط"
            textSize = 12f
            setTextColor(Color.parseColor("#99FFFFFF"))
            setPadding(dp(4), 0, dp(4), dp(8))
        }

        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(8))
        }

        val selectedOnlyBtn = MaterialButton(this).apply {
            text = "المختارة فقط"
            textSize = 12f
            setOnClickListener {
                showSelectedOnly = !showSelectedOnly
                text = if (showSelectedOnly) "عرض الكل" else "المختارة فقط"
                filterApps(currentQuery)
            }
        }

        val smartSelectBtn = MaterialButton(this).apply {
            text = "✨ تحديد ذكي"
            textSize = 12f
            setOnClickListener {
                val smartKeywords = listOf(
                    "whatsapp", "telegram", "messenger", "uber", "indrive",
                    "careem", "talabat", "mrsool", "idm", "chrome", "discord"
                )
                var added = 0
                for (entry in allApps) {
                    if (!entry.enabled && smartKeywords.any { entry.packageName.lowercase().contains(it) }) {
                        entry.enabled = true
                        added++
                    }
                }
                val updated = allApps.filter { it.enabled }.map { it.packageName }.toSet()
                prefs.edit().putStringSet("allowed_apps", updated).apply()
                sendBroadcast(Intent(NowBarActions.ACTION_ALLOWED_APPS_CHANGED).apply {
                    putStringArrayListExtra(NowBarActions.EXTRA_ALLOWED_APPS, ArrayList(updated))
                })
                updateHeaderCount()
                filterApps(currentQuery)
                Toast.makeText(this@AppPickerActivity, "تم تفعيل $added تطبيق ذكي", Toast.LENGTH_SHORT).show()
            }
        }

        val allNoneBtn = MaterialButton(this).apply {
            text = "الكل / إلغاء"
            textSize = 12f
            setOnClickListener {
                val anyDisabled = allApps.any { !it.enabled }
                for (entry in allApps) {
                    entry.enabled = anyDisabled
                }
                val updated = allApps.filter { it.enabled }.map { it.packageName }.toSet()
                prefs.edit().putStringSet("allowed_apps", updated).apply()
                sendBroadcast(Intent(NowBarActions.ACTION_ALLOWED_APPS_CHANGED).apply {
                    putStringArrayListExtra(NowBarActions.EXTRA_ALLOWED_APPS, ArrayList(updated))
                })
                updateHeaderCount()
                filterApps(currentQuery)
                Toast.makeText(
                    this@AppPickerActivity,
                    if (anyDisabled) "تم تحديد الكل" else "تم إلغاء تحديد الكل",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        actionsRow.addView(selectedOnlyBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(4)
        })
        actionsRow.addView(smartSelectBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(4)
            marginEnd = dp(4)
        })
        actionsRow.addView(allNoneBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(4)
        })

        val searchBox = EditText(this).apply {
            hint = "ابحث عن أي تطبيق (واتساب، أوبر، كروم...)"
            setSingleLine(true)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    currentQuery = s?.toString().orEmpty()
                    filterApps(currentQuery)
                }
            })
        }

        adapter = AppAdapter()
        val listView = ListView(this).apply {
            dividerHeight = 0
            this.adapter = this@AppPickerActivity.adapter
        }

        root.addView(headerView)
        root.addView(hintView)
        root.addView(actionsRow)
        root.addView(searchBox)
        root.addView(listView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        loadApps()
    }

    private fun updateHeaderCount() {
        val count = allApps.count { it.enabled }
        headerView.text = "تطبيقات Now Bar ($count مختار)"
    }

    private fun loadApps() {
        val enabledSet = prefs.getStringSet("allowed_apps", emptySet())?.toSet() ?: emptySet()
        hideLockSet = prefs.getStringSet("hide_lock_apps", emptySet())?.toMutableSet() ?: mutableSetOf()
        Thread {
            val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolved = packageManager.queryIntentActivities(mainIntent, 0)
            val seen = HashSet<String>()
            val list = resolved.mapNotNull { ri ->
                val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == packageName || !seen.add(pkg)) return@mapNotNull null
                val label = ri.loadLabel(packageManager)?.toString() ?: pkg
                AppEntry(label, pkg, enabledSet.contains(pkg))
            }.sortedWith(compareByDescending<AppEntry> { it.enabled }.thenBy { it.label.lowercase() })

            runOnUiThread {
                allApps = list
                updateHeaderCount()
                filterApps(currentQuery)
            }
        }.start()
    }

    private fun filterApps(query: String) {
        val q = query.trim().lowercase()
        filteredApps = allApps.filter { entry ->
            val matchesQuery = q.isEmpty() ||
                entry.label.lowercase().contains(q) ||
                entry.packageName.lowercase().contains(q)
            val matchesSelected = !showSelectedOnly || entry.enabled
            matchesQuery && matchesSelected
        }
        adapter.notifyDataSetChanged()
    }

    private fun toggleApp(entry: AppEntry, enabled: Boolean) {
        entry.enabled = enabled
        val updated = allApps.filter { it.enabled }.map { it.packageName }.toSet()
        prefs.edit().putStringSet("allowed_apps", updated).apply()
        updateHeaderCount()
        sendBroadcast(Intent(NowBarActions.ACTION_ALLOWED_APPS_CHANGED).apply {
            putStringArrayListExtra(NowBarActions.EXTRA_ALLOWED_APPS, ArrayList(updated))
        })
    }

    private inner class AppAdapter : BaseAdapter() {
        override fun getCount(): Int = filteredApps.size
        override fun getItem(position: Int): Any = filteredApps[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val dp = { v: Int -> (v * resources.displayMetrics.density).toInt() }
            val entry = filteredApps[position]

            val row = (convertView as? LinearLayout) ?: LinearLayout(this@AppPickerActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(10), dp(8), dp(10))

                addView(ImageView(this@AppPickerActivity).apply {
                    tag = "icon"
                    scaleType = ImageView.ScaleType.FIT_CENTER
                }, LinearLayout.LayoutParams(dp(38), dp(38)).apply {
                    marginEnd = dp(12)
                })

                val textCol = LinearLayout(this@AppPickerActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(TextView(this@AppPickerActivity).apply {
                        tag = "title"
                        textSize = 15.5f
                        setTextColor(Color.WHITE)
                    })
                    addView(TextView(this@AppPickerActivity).apply {
                        tag = "pkg"
                        textSize = 11.5f
                        setTextColor(Color.parseColor("#99FFFFFF"))
                    })
                }
                addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(MaterialSwitch(this@AppPickerActivity).apply { tag = "sw" })
            }

            val iconView = row.findViewWithTag<ImageView>("icon")
            iconView.contentDescription = entry.packageName
            val cached = iconCache[entry.packageName]
            if (cached != null) {
                iconView.setImageDrawable(cached.constantState?.newDrawable(resources)?.mutate() ?: cached)
            } else {
                iconView.setImageResource(android.R.drawable.sym_def_app_icon)
                iconView.contentDescription = entry.packageName
                iconExecutor.execute {
                    val d = runCatching { packageManager.getApplicationIcon(entry.packageName) }.getOrNull()
                    if (d != null) {
                        iconCache[entry.packageName] = d
                        iconView.post {
                            if (iconView.contentDescription == entry.packageName) {
                                runCatching {
                                    iconView.setImageDrawable(d.constantState?.newDrawable(resources)?.mutate() ?: d)
                                }
                            }
                        }
                    }
                }
            }

            row.findViewWithTag<TextView>("title").text = entry.label
            val isHiddenOnLock = hideLockSet.contains(entry.packageName)
            row.findViewWithTag<TextView>("pkg").text = if (isHiddenOnLock) {
                "${entry.packageName}  •  🔒 مخفي في القفل"
            } else {
                entry.packageName
            }
            row.setOnLongClickListener {
                val nowHidden = if (hideLockSet.contains(entry.packageName)) {
                    hideLockSet.remove(entry.packageName)
                    false
                } else {
                    hideLockSet.add(entry.packageName)
                    true
                }
                prefs.edit().putStringSet("hide_lock_apps", HashSet(hideLockSet)).apply()
                sendBroadcast(Intent(NowBarActions.ACTION_SETTINGS_CHANGED).apply {
                    putStringArrayListExtra(NowBarActions.EXTRA_HIDE_LOCK_APPS, ArrayList(hideLockSet))
                })
                adapter.notifyDataSetChanged()
                Toast.makeText(
                    this@AppPickerActivity,
                    if (nowHidden) "🔒 تم إخفاء ${entry.label} في شاشة القفل فقط" else "تم إلغاء الإخفاء في شاشة القفل",
                    Toast.LENGTH_SHORT
                ).show()
                true
            }
            val sw = row.findViewWithTag<MaterialSwitch>("sw")
            sw.setOnCheckedChangeListener(null)
            sw.isChecked = entry.enabled
            sw.setOnCheckedChangeListener { _, isChecked -> toggleApp(entry, isChecked) }
            return row
        }
    }

    override fun onDestroy() {
        runCatching { iconExecutor.shutdownNow() }
        super.onDestroy()
    }
}
