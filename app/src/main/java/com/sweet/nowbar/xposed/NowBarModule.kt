package com.sweet.nowbar.xposed

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.sweet.nowbar.model.NowBarActions
import com.sweet.nowbar.model.NowBarCard
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import kotlin.math.abs

class NowBarModule : IXposedHookLoadPackage {

    private var pillView: NowBarPillView? = null
    private var windowManager: WindowManager? = null
    private var windowParams: WindowManager.LayoutParams? = null
    private var isKeyguardShowing = false
    private var moduleEnabled = true
    private var showOnHome = true
    private var lockX = 0
    private var lockY = 180
    private var homeX = 0
    private var homeY = 12
    private var homeTop = true

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName != "com.android.systemui") return
        XposedBridge.log("NowBar: Loaded inside com.android.systemui")

        hookSystemUIStart(lpparam.classLoader)
        hookKeyguardState(lpparam.classLoader)
    }

    private fun hookSystemUIStart(classLoader: ClassLoader) {
        val candidates = listOf(
            "com.android.systemui.SystemUIApplication",
            "com.android.systemui.statusbar.phone.CentralSurfacesImpl"
        )
        for (className in candidates) {
            try {
                val clazz = XposedHelpers.findClassIfExists(className, classLoader) ?: continue
                val methodName = if (className.endsWith("SystemUIApplication")) "onCreate" else "start"
                XposedHelpers.findAndHookMethod(clazz, methodName, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val ctx = when (val obj = param.thisObject) {
                            is Context -> obj
                            else -> runCatching {
                                XposedHelpers.getObjectField(obj, "mContext") as? Context
                            }.getOrNull()
                        } ?: return
                        Handler(Looper.getMainLooper()).post {
                            attachOverlay(ctx.applicationContext)
                        }
                    }
                })
                XposedBridge.log("NowBar: Hooked $className.$methodName")
                break
            } catch (t: Throwable) {
                XposedBridge.log("NowBar: Failed hook $className: ${t.message}")
            }
        }
    }

    private fun hookKeyguardState(classLoader: ClassLoader) {
        // Handled reliably via KeyguardManager + screen/unlock broadcasts in registerReceivers()
    }

    private fun attachOverlay(context: Context) {
        if (pillView != null) return
        try {
            val prefs = context.getSharedPreferences("nowbar_pos", Context.MODE_PRIVATE)
            lockX = prefs.getInt("lock_x", 0)
            lockY = prefs.getInt("lock_y", 180)
            homeX = prefs.getInt("home_x", 0)
            homeY = prefs.getInt("home_y", 12)
            homeTop = prefs.getBoolean("home_top", true)

            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val view = NowBarPillView(context).apply {
                onPositionDragged = { dx, dy, finished ->
                    val lp = windowParams
                    if (lp != null) {
                        lp.x += dx
                        val isBottom = isKeyguardShowing || !homeTop
                        lp.y = if (isBottom) lp.y - dy else lp.y + dy
                        runCatching { wm.updateViewLayout(this, lp) }
                        if (finished) {
                            if (isKeyguardShowing) {
                                lockX = lp.x
                                lockY = lp.y
                                prefs.edit().putInt("lock_x", lockX).putInt("lock_y", lockY).apply()
                            } else {
                                homeX = lp.x
                                homeY = lp.y
                                prefs.edit().putInt("home_x", homeX).putInt("home_y", homeY).apply()
                            }
                        }
                    }
                }
            }
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                2024, // TYPE_NAVIGATION_BAR_PANEL (system window inside SystemUI)
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                y = 140
            }

            wm.addView(view, lp)
            windowManager = wm
            windowParams = lp
            pillView = view
            applyWindowPosition()
            registerReceivers(context)
            XposedBridge.log("NowBar: Overlay attached cleanly")
        } catch (t: Throwable) {
            XposedBridge.log("NowBar: Overlay attach error: ${t.message}")
        }
    }

    private fun registerReceivers(context: Context) {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(NowBarActions.ACTION_MEDIA_UPDATE)
            addAction(NowBarActions.ACTION_TIMER_UPDATE)
            addAction(NowBarActions.ACTION_SETTINGS_CHANGED)
        }

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val view = pillView ?: return
                when (intent.action) {
                    Intent.ACTION_SCREEN_ON,
                    Intent.ACTION_SCREEN_OFF,
                    Intent.ACTION_USER_PRESENT -> {
                        val km = ctx.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                        val locked = km?.isKeyguardLocked ?: false
                        if (isKeyguardShowing != locked) {
                            isKeyguardShowing = locked
                            updateVisibility()
                        }
                    }

                    Intent.ACTION_BATTERY_CHANGED -> {
                        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                            status == BatteryManager.BATTERY_STATUS_FULL
                        if (!isCharging) {
                            view.removeCard("charging")
                            return
                        }
                        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 0)
                        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                        val pct = (level * 100) / scale
                        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
                        val isFast = plugged == BatteryManager.BATTERY_PLUGGED_AC
                        
                        // Calculate approximate wattage from BatteryManager current (uA) and voltage (mV)
                        val wattText = runCatching {
                            val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
                            val currentUa = abs(bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW))
                            val voltageMv = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)
                            if (currentUa > 0 && voltageMv > 0) {
                                val watts = (currentUa / 1_000_000.0) * (voltageMv / 1_000.0)
                                String.format(java.util.Locale.US, "%.1fW", watts)
                            } else {
                                ""
                            }
                        }.getOrDefault("")
                        
                        val text = if (pct >= 100) "Full" else if (isFast) "Turbo" else "Charging"
                        view.updateCard(
                            NowBarCard.Charging(pct, true, isFast, text, wattText)
                        )
                    }

                    NowBarActions.ACTION_MEDIA_UPDATE -> {
                        val active = intent.getBooleanExtra(NowBarActions.EXTRA_ACTIVE, false)
                        if (!active) {
                            view.removeCard("media")
                            return
                        }
                        view.updateCard(
                            NowBarCard.Media(
                                title = intent.getStringExtra(NowBarActions.EXTRA_TITLE) ?: "",
                                artist = intent.getStringExtra(NowBarActions.EXTRA_ARTIST) ?: "",
                                isPlaying = intent.getBooleanExtra(NowBarActions.EXTRA_IS_PLAYING, false),
                                packageName = intent.getStringExtra(NowBarActions.EXTRA_PACKAGE) ?: "",
                                artBytes = intent.getByteArrayExtra(NowBarActions.EXTRA_ART_BYTES)
                            )
                        )
                    }

                    NowBarActions.ACTION_TIMER_UPDATE -> {
                        val active = intent.getBooleanExtra(NowBarActions.EXTRA_ACTIVE, false)
                        if (!active) {
                            view.removeCard("timer")
                            return
                        }
                        view.updateCard(
                            NowBarCard.Timer(
                                label = intent.getStringExtra(NowBarActions.EXTRA_LABEL) ?: "Timer",
                                remainingText = intent.getStringExtra(NowBarActions.EXTRA_REMAINING) ?: "",
                                isRunning = intent.getBooleanExtra(NowBarActions.EXTRA_IS_PLAYING, true),
                                packageName = intent.getStringExtra(NowBarActions.EXTRA_PACKAGE) ?: ""
                            )
                        )
                    }

                    NowBarActions.ACTION_SETTINGS_CHANGED -> {
                        moduleEnabled = intent.getBooleanExtra(NowBarActions.EXTRA_ENABLED, true)
                        showOnHome = intent.getBooleanExtra(NowBarActions.EXTRA_SHOW_ON_HOME, true)
                        lockY = intent.getIntExtra(NowBarActions.EXTRA_LOCK_Y, lockY)
                        homeY = intent.getIntExtra(NowBarActions.EXTRA_HOME_Y, homeY)
                        homeTop = intent.getBooleanExtra(NowBarActions.EXTRA_HOME_TOP, homeTop)
                        applyWindowPosition()
                        updateVisibility()
                    }
                }
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            context.registerReceiver(receiver, filter)
        }
    }

    private fun applyWindowPosition() {
        val wm = windowManager ?: return
        val view = pillView ?: return
        val lp = windowParams ?: return
        runCatching {
            if (isKeyguardShowing) {
                lp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                lp.x = lockX
                lp.y = lockY
            } else {
                lp.gravity = if (homeTop) {
                    Gravity.TOP or Gravity.CENTER_HORIZONTAL
                } else {
                    Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                }
                lp.x = homeX
                lp.y = homeY
            }
            wm.updateViewLayout(view, lp)
        }
    }

    private fun updateVisibility() {
        val view = pillView ?: return
        val shouldShow = moduleEnabled && (isKeyguardShowing || showOnHome)
        applyWindowPosition()
        view.setAllowedVisible(shouldShow)
        if (!isKeyguardShowing) {
            view.collapse()
        }
    }
}
