package com.sweet.nowbar.xposed

import android.app.Notification
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Bundle
import android.service.notification.StatusBarNotification
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import kotlin.math.abs

/**
 * Hooks Infinity X 4.1's native Jetpack Compose `axdynamicbar` inside com.android.systemui:
 * 1. Allows user-selected apps (from AppPickerActivity) to appear in NotificationIslandManager.
 * 2. Enriches KeyguardBatteryInfo with live Watts, Voltage, Current (mA), and Temperature (°C).
 */
object AxDynamicBarHooks {

    @Volatile
    var allowedApps: Set<String> = emptySet()

    @Volatile
    var lockYOffset: Int = 0

    @Volatile
    var moveLockToBottom: Boolean = false

    @Volatile
    var keepLongAlerts: Boolean = true

    @Volatile
    var hideLockDuplicates: Boolean = true

    @Volatile
    private var appContext: Context? = null

    fun install(classLoader: ClassLoader, contextProvider: () -> Context?) {
        hookNotificationIsland(classLoader, contextProvider)
        hookKeyguardBatteryInfo(classLoader, contextProvider)
        hookSettings(classLoader)
        hookAutoDismiss(classLoader)
        hookHideLockDuplicates(classLoader)
        hookExpandedPanelWindow(classLoader)
    }

    private fun hookNotificationIsland(classLoader: ClassLoader, contextProvider: () -> Context?) {
        val mgrClass = XposedHelpers.findClassIfExists(
            "com.android.systemui.axdynamicbar.data.source.NotificationIslandManager",
            classLoader
        ) ?: run {
            XposedBridge.log("NowBar: NotificationIslandManager not found")
            return
        }

        // Force-enable promoted/ongoing notifications in axdynamicbar
        runCatching {
            XposedHelpers.findAndHookMethod(
                mgrClass,
                "access\$isPromotedOngoingAllowed",
                mgrClass,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (allowedApps.isNotEmpty()) {
                            param.result = true
                        }
                    }
                }
            )
            XposedBridge.log("NowBar: Hooked NotificationIslandManager.access\$isPromotedOngoingAllowed")
        }

        // Route notifications from user-selected apps into handlePromotedOngoing
        val listenerClass = XposedHelpers.findClassIfExists(
            "com.android.systemui.axdynamicbar.data.source.NotificationIslandManager\$scrimListener\$1",
            classLoader
        ) ?: return

        runCatching {
            XposedHelpers.findAndHookMethod(
                listenerClass,
                "onNotificationPosted",
                StatusBarNotification::class.java,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val sbn = param.args[0] as? StatusBarNotification ?: return
                        if (!allowedApps.contains(sbn.packageName)) return

                        val notif = sbn.notification ?: return
                        val extras = notif.extras ?: Bundle()
                        // Only route progress/ongoing notifications to PromotedOngoing;
                        // normal messages stay in IslandEvent.Notification so Reply/Group/Dismiss work natively!
                        val hasProgress = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0) > 0
                        if (!hasProgress) return

                        val outer = runCatching {
                            XposedHelpers.getObjectField(param.thisObject, "this\$0")
                        }.getOrNull() ?: return

                        runCatching {
                            XposedHelpers.callStaticMethod(
                                mgrClass,
                                "access\$handlePromotedOngoing",
                                outer,
                                sbn,
                                extras,
                                sbn.key
                            )
                        }
                    }
                }
            )
            XposedBridge.log("NowBar: Hooked NotificationIslandManager.onNotificationPosted")
        }.onFailure {
            XposedBridge.log("NowBar: onNotificationPosted hook skipped: ${it.message}")
        }
    }

    private fun hookKeyguardBatteryInfo(classLoader: ClassLoader, contextProvider: () -> Context?) {
        val batteryInfoClass = XposedHelpers.findClassIfExists(
            "com.android.systemui.axdynamicbar.ui.KeyguardBatteryInfo",
            classLoader
        ) ?: run {
            XposedBridge.log("NowBar: KeyguardBatteryInfo not found")
            return
        }

        runCatching {
            XposedHelpers.findAndHookConstructor(
                batteryInfoClass,
                Int::class.javaPrimitiveType,
                String::class.java,
                Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val isCharging = param.args[2] as? Boolean ?: false
                        if (!isCharging) return
                        val ctx = appContext ?: contextProvider()?.also { appContext = it } ?: return
                        val extra = readChargingTelemetry(ctx)
                        if (extra.isNotBlank()) {
                            val orig = (param.args[1] as? String).orEmpty()
                            param.args[1] = if (orig.isNotBlank()) "$orig · $extra" else extra
                        }
                    }
                }
            )
            XposedBridge.log("NowBar: Hooked KeyguardBatteryInfo constructor")
        }.onFailure {
            XposedBridge.log("NowBar: KeyguardBatteryInfo hook failed: ${it.message}")
        }
    }

    private fun readChargingTelemetry(ctx: Context): String {
        return runCatching {
            val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            val batteryIntent = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val voltageMv = batteryIntent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
            val tempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
            val currentUa = abs(bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW))

            val parts = mutableListOf<String>()
            if (currentUa > 0 && voltageMv > 0) {
                val watts = (currentUa / 1_000_000.0) * (voltageMv / 1_000.0)
                parts.add(String.format(java.util.Locale.US, "%.1fW", watts))
            }
            if (voltageMv > 0) {
                parts.add(String.format(java.util.Locale.US, "%.2fV", voltageMv / 1000.0))
            }
            if (tempTenths > 0) {
                parts.add(String.format(java.util.Locale.US, "%.1f°C", tempTenths / 10.0))
            }
            parts.joinToString(" · ")
        }.getOrDefault("")
    }

    private fun hookSettings(classLoader: ClassLoader) {
        val settingsClass = XposedHelpers.findClassIfExists(
            "com.android.systemui.axdynamicbar.domain.AxDynamicBarSettings",
            classLoader
        ) ?: return

        runCatching {
            XposedHelpers.findAndHookMethod(
                settingsClass,
                "isNotificationEventsActive",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (allowedApps.isNotEmpty()) {
                            param.result = true
                        }
                    }
                }
            )
            XposedBridge.log("NowBar: Hooked AxDynamicBarSettings.isNotificationEventsActive")
        }
    }

    private fun hookExpandedPanelWindow(classLoader: ClassLoader) {
        val wmImpl = XposedHelpers.findClassIfExists(
            "android.view.WindowManagerImpl",
            classLoader
        ) ?: return

        val hook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (!moveLockToBottom && lockYOffset == 0) return
                val view = param.args[0] as? View ?: return
                val lp = param.args[1] as? WindowManager.LayoutParams ?: return
                val stackHasDynamicBar = Thread.currentThread().stackTrace.any {
                    it.className.contains("axdynamicbar", ignoreCase = true)
                }
                if (!stackHasDynamicBar) return

                if (moveLockToBottom) {
                    lp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                    lp.y = if (lockYOffset > 0) lockYOffset else 160
                } else if (lockYOffset != 0) {
                    lp.y += lockYOffset
                }
            }
        }

        runCatching {
            XposedHelpers.findAndHookMethod(wmImpl, "addView", View::class.java, ViewGroup.LayoutParams::class.java, hook)
            XposedHelpers.findAndHookMethod(wmImpl, "updateViewLayout", View::class.java, ViewGroup.LayoutParams::class.java, hook)
            XposedBridge.log("NowBar: Hooked WindowManagerImpl for axdynamicbar positioning")
        }
    }

    private fun hookAutoDismiss(classLoader: ClassLoader) {
        val interactorClass = XposedHelpers.findClassIfExists(
            "com.android.systemui.axdynamicbar.domain.AxDynamicBarInteractor",
            classLoader
        ) ?: return
        val eventClass = XposedHelpers.findClassIfExists(
            "com.android.systemui.axdynamicbar.model.IslandEvent",
            classLoader
        ) ?: return

        runCatching {
            XposedHelpers.findAndHookMethod(
                interactorClass,
                "scheduleAutoDismiss",
                eventClass,
                java.lang.Long::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (keepLongAlerts) {
                            param.args[1] = 30_000L
                        }
                    }
                }
            )
            XposedBridge.log("NowBar: Hooked AxDynamicBarInteractor.scheduleAutoDismiss")
        }.onFailure {
            XposedBridge.log("NowBar: scheduleAutoDismiss hook skipped: ${it.message}")
        }
    }

    private fun hookHideLockDuplicates(classLoader: ClassLoader) {
        val providerClass = XposedHelpers.findClassIfExists(
            "com.android.systemui.statusbar.notification.interruption.KeyguardNotificationVisibilityProviderImpl",
            classLoader
        ) ?: return
        val entryClass = XposedHelpers.findClassIfExists(
            "com.android.systemui.statusbar.notification.collection.NotificationEntry",
            classLoader
        ) ?: return

        runCatching {
            XposedHelpers.findAndHookMethod(
                providerClass,
                "shouldHideNotification",
                entryClass,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!hideLockDuplicates || allowedApps.isEmpty()) return
                        val entry = param.args[0] ?: return
                        val sbn = runCatching {
                            XposedHelpers.callMethod(entry, "getSbn") as? StatusBarNotification
                        }.getOrNull() ?: return
                        if (allowedApps.contains(sbn.packageName)) {
                            param.result = true
                        }
                    }
                }
            )
            XposedBridge.log("NowBar: Hooked KeyguardNotificationVisibilityProviderImpl.shouldHideNotification")
        }.onFailure {
            XposedBridge.log("NowBar: hideLockDuplicates hook skipped: ${it.message}")
        }
    }
}
