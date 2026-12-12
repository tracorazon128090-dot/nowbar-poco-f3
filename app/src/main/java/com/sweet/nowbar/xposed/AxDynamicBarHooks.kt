package com.sweet.nowbar.xposed

import android.content.Context
import android.service.notification.StatusBarNotification
import android.view.View
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers

/**
 * Hides notifications from user-selected apps ONLY on the closed lock screen
 * so they appear in NowBar without duplicate copies — while keeping the
 * phone's original notifications fully visible when the shade is expanded
 * or the device is unlocked.
 *
 * Also supports optionally hiding SystemUI's native lock icon above the camera
 * button so the camera punch-hole Face ID capsule is the single clean lock indicator.
 */
object AxDynamicBarHooks {

    @Volatile
    var allowedApps: Set<String> = emptySet()

    @Volatile
    var hideLockDuplicates: Boolean = true

    @Volatile
    var hideNativeLockIcon: Boolean = false

    @Volatile
    private var shouldHideOnClosedLockScreen: () -> Boolean = { false }

    fun install(
        classLoader: ClassLoader,
        contextProvider: () -> Context?,
        isClosedLockScreen: () -> Boolean
    ) {
        shouldHideOnClosedLockScreen = isClosedLockScreen
        hookHideLockDuplicates(classLoader)
        hookHideNativeLockIcon(classLoader)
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
                        // Critical fix: NEVER hide original notifications when unlocked or when shade is open
                        if (!shouldHideOnClosedLockScreen()) return
                        val entry = param.args[0] ?: return
                        val sbn = runCatching {
                            XposedHelpers.getObjectField(entry, "mSbn") as? StatusBarNotification
                        }.getOrNull() ?: return
                        if (allowedApps.contains(sbn.packageName)) {
                            param.result = true
                        }
                    }
                }
            )
            XposedBridge.log("NowBar: Hooked KeyguardNotificationVisibilityProviderImpl.shouldHideNotification (lock-only)")
        }.onFailure {
            XposedBridge.log("NowBar: hideLockDuplicates hook skipped: ${it.message}")
        }
    }

    private fun hookHideNativeLockIcon(classLoader: ClassLoader) {
        val candidates = listOf(
            "com.android.keyguard.LockIconViewController",
            "com.android.systemui.keyguard.ui.view.LockIconView"
        )
        for (clsName in candidates) {
            val clazz = XposedHelpers.findClassIfExists(clsName, classLoader) ?: continue
            runCatching {
                XposedBridge.hookAllMethods(clazz, "updateVisibility", object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (!hideNativeLockIcon) return
                        val v = runCatching {
                            (param.thisObject as? View)
                                ?: (XposedHelpers.getObjectField(param.thisObject, "mView") as? View)
                        }.getOrNull() ?: return
                        v.visibility = View.GONE
                    }
                })
                XposedBridge.log("NowBar: Hooked $clsName.updateVisibility for optional native lock hide")
            }
        }
    }
}
