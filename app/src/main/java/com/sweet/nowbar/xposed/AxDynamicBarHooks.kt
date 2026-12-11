package com.sweet.nowbar.xposed

import android.content.Context
import android.service.notification.StatusBarNotification
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers

/**
 * Hides notifications from user-selected apps in the middle Lock Screen shade
 * so they appear only in our bottom NowBar without duplicate copies.
 */
object AxDynamicBarHooks {

    @Volatile
    var allowedApps: Set<String> = emptySet()

    @Volatile
    var hideLockDuplicates: Boolean = true

    fun install(classLoader: ClassLoader, contextProvider: () -> Context?) {
        hookHideLockDuplicates(classLoader)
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
                            XposedHelpers.getObjectField(entry, "mSbn") as? StatusBarNotification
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
