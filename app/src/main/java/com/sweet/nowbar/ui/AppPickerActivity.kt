package com.sweet.nowbar.ui

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.materialswitch.MaterialSwitch
import com.sweet.nowbar.model.NowBarActions

class AppPickerActivity : AppCompatActivity() {

    private data class AppEntry(
        val label: String,
        val packageName: String,
        var enabled: Boolean
    )

    private val prefs by lazy { getSharedPreferences("nowbar_prefs", Context.MODE_PRIVATE) }
    private var allApps: List<AppEntry> = emptyList()
    private var filteredApps: List<AppEntry> = emptyList()
    private lateinit var adapter: AppAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val dp = { v: Int -> (v * resources.displayMetrics.density).toInt() }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(36), dp(16), dp(16))
        }

        val header = TextView(this).apply {
            text = "تطبيقات Now Bar (أسلوب LiveBridge)"
            textSize = 20f
            setTextColor(Color.WHITE)
            setPadding(dp(4), 0, dp(4), dp(12))
        }

        val searchBox = EditText(this).apply {
            hint = "ابحث عن أي تطبيق (واتساب، أوبر، كروم...)"
            setSingleLine(true)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    filterApps(s?.toString().orEmpty())
                }
            })
        }

        adapter = AppAdapter()
        val listView = ListView(this).apply {
            dividerHeight = 0
            this.adapter = this@AppPickerActivity.adapter
        }

        root.addView(header)
        root.addView(searchBox)
        root.addView(listView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        loadApps()
    }

    private fun loadApps() {
        val enabledSet = prefs.getStringSet("allowed_apps", emptySet())?.toSet() ?: emptySet()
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
                filteredApps = list
                adapter.notifyDataSetChanged()
            }
        }.start()
    }

    private fun filterApps(query: String) {
        val q = query.trim().lowercase()
        filteredApps = if (q.isEmpty()) {
            allApps
        } else {
            allApps.filter { it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q) }
        }
        adapter.notifyDataSetChanged()
    }

    private fun toggleApp(entry: AppEntry, enabled: Boolean) {
        entry.enabled = enabled
        val updated = allApps.filter { it.enabled }.map { it.packageName }.toSet()
        prefs.edit().putStringSet("allowed_apps", updated).apply()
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

            row.findViewWithTag<TextView>("title").text = entry.label
            row.findViewWithTag<TextView>("pkg").text = entry.packageName
            val sw = row.findViewWithTag<MaterialSwitch>("sw")
            sw.setOnCheckedChangeListener(null)
            sw.isChecked = entry.enabled
            sw.setOnCheckedChangeListener { _, isChecked -> toggleApp(entry, isChecked) }
            return row
        }
    }
}
