package com.sweet.nowbar.xposed

import android.app.ActivityManager
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.app.PendingIntent
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.hardware.camera2.CameraManager
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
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
    private var cameraLockOverlay: android.widget.FrameLayout? = null
    private var cameraLockIcon: AppleFaceIdView? = null
    private var cameraStatusLabel: android.widget.TextView? = null
    private var cameraRingView: View? = null
    private var cameraLockParams: WindowManager.LayoutParams? = null
    private var wasPrivacyLockedForCam = false
    private var lockIconMode = 0
    private var faceIdSizeDp = 24
    private var faceIdOffsetY = 38
    private var faceIdShowLabel = true
    private var faceHooksMatched = 0
    private var isBiometricScanning = false
    private var isShowingBiometricResult = false
    private var lastBiometricFailMs = 0L
    private var isBiometricDialogVisible = false
    private var biometricDialogFailed = false
    private var canSkipBouncer = false
    private var keyguardStateControllerRef: Any? = null
    private var collapseDelaySec = 4
    private var eventHideSec = 4
    private var faceIdHideDs = 12 // deciseconds: 12 = 1.2s
    private var hideFaceText = false
    private var faceIdHaptics = true
    private var useMonetAccent = false
    private var syncRomPrivacy = true
    private var isPowerSave = false
    private var lastFaceEvent = "none"
    private var miniSizeMode = 1
    private var smartPopUntilMs = 0L
    private var smartPrivacyEnabled = false
    private var isKeyguardShowing = false
    private var isDozing = false
    private var dozeAmount = 0f
    private var statusBarState = 0
    private var isKeyguardOccluded = false
    private var isBouncerShowing = false
    private var isShadeExpanded = false
    private var isQsExpanded = false
    private var isShadeWinExpanded = false
    private var shadeHooksMatched = 0
    private var temporarilyHidden = false
    private var smartPeekUntilMs = 0L
    private var isCardExpanded = false
    private var isReplyFocusActive = false
    private var wasImeVisible = false
    private var hideLockContent = true
    private var statusBarPill = true
    private var aodPeek = false
    private var homeOffsetX = 0
    private var homeOffsetY = 0
    private var edgeRounding = 100
    private var maxWidthPct = 100
    private var maxTextLines = 3
    private var showAsNotch = false
    private var quickAnim = false
    private var autoColor = true
    private var autoExpand = false
    private var hideInFg = false
    private var systemEvents = true
    private var showCameraEvent = true
    private var sysBtEvents = true
    private var sysRingerEvents = true
    private var sysBatEvents = true
    private var systemEventSec = 3
    private var lastRingerEventMs = 0L
    private var hideLockApps: Set<String> = emptySet()
    private var lastRingerMode = -1
    private var lastUserActivityMs = 0L
    private var lastLpGravity = -1
    private var lastLpX = Int.MIN_VALUE
    private var lastLpY = Int.MIN_VALUE
    private var lastLpFlags = Int.MIN_VALUE
    private var wasChargingPlugged = false
    private var moduleEnabled = true
    private var showOnHome = true
    private var showCustomOverlay = true
    private var lockX = 0
    private var lockY = 180
    private var homeX = 0
    private var homeY = 12
    private var homeTop = true
    private var systemContext: Context? = null
    private var lastError: String = "none"
    private var lastShouldShow: Boolean = false
    private val mainHandler by lazy(LazyThreadSafetyMode.NONE) { Handler(Looper.getMainLooper()) }
    private val smartPeekClearRunnable = Runnable { updateVisibility() }
    private val lockPrivacyPollRunnable = object : Runnable {
        override fun run() {
            val ctx = systemContext ?: return
            val view = pillView ?: return
            if (isKeyguardShowing && isDisplayInteractiveAndOn(ctx)) {
                val km = ctx.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                val kscCanDismiss = keyguardStateControllerRef?.let { ref ->
                    runCatching { XposedHelpers.callMethod(ref, "canDismissLockScreen") as? Boolean }.getOrNull()
                } ?: false
                if (kscCanDismiss && !canSkipBouncer) {
                    canSkipBouncer = true
                    onFaceUnlockResult(success = true)
                }
                val locked = (km?.isDeviceLocked ?: false) && !canSkipBouncer
                view.setPrivacyLocked(hideLockContent && locked)
                if (locked) {
                    mainHandler.postDelayed(this, if (isPowerSave) 500L else 160L)
                }
            }
        }
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName == "com.sweet.nowbar") {
            runCatching {
                XposedHelpers.findAndHookMethod(
                    "com.sweet.nowbar.ui.MainActivity",
                    lpparam.classLoader,
                    "isModuleActive",
                    object : XC_MethodHook() {
                        override fun beforeHookedMethod(param: MethodHookParam) {
                            param.result = true
                        }
                    }
                )
            }
            return
        }
        if (lpparam.packageName != "com.android.systemui") return
        XposedBridge.log("NowBar: Loaded inside com.android.systemui")

        AxDynamicBarHooks.install(
            lpparam.classLoader,
            { systemContext },
            { isKeyguardShowing && !isShadeExpanded && statusBarState != 2 }
        )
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
        try {
            val sbsc = XposedHelpers.findClassIfExists(
                "com.android.systemui.statusbar.StatusBarStateControllerImpl",
                classLoader
            )
            if (sbsc != null) {
                runCatching {
                    XposedHelpers.findAndHookMethod(sbsc, "setDozing", Boolean::class.javaPrimitiveType, object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            val dozing = param.args[0] as? Boolean ?: false
                            if (isDozing != dozing) {
                                isDozing = dozing
                                mainHandler.post { updateVisibility() }
                            }
                        }
                    })
                }
                runCatching {
                    XposedHelpers.findAndHookMethod(sbsc, "setState", Int::class.javaPrimitiveType, object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            val st = param.args[0] as? Int ?: 0
                            if (statusBarState != st) {
                                statusBarState = st
                                mainHandler.post { updateVisibility() }
                            }
                        }
                    })
                }
                runCatching {
                    XposedHelpers.findAndHookMethod(
                        sbsc,
                        "setDozeAmount",
                        "setDozeAmountInternal",
                        Float::class.javaPrimitiveType,
                        Boolean::class.javaPrimitiveType,
                        object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                val amt = param.args[0] as? Float ?: 0f
                                val wasHigh = dozeAmount > 0.15f
                                dozeAmount = amt
                                if (wasHigh != (amt > 0.15f)) {
                                    mainHandler.post { updateVisibility() }
                                }
                            }
                        }
                    )
                }
                XposedBridge.log("NowBar: Hooked StatusBarStateControllerImpl for AOD/LockScreen accuracy")
            }

            val ksc = XposedHelpers.findClassIfExists(
                "com.android.systemui.statusbar.policy.KeyguardStateControllerImpl",
                classLoader
            )
            if (ksc != null) {
                runCatching {
                    XposedHelpers.findAndHookMethod(
                        ksc,
                        "notifyKeyguardState",
                        Boolean::class.javaPrimitiveType,
                        Boolean::class.javaPrimitiveType,
                        object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                keyguardStateControllerRef = param.thisObject
                                val showing = param.args[0] as? Boolean ?: false
                                val occluded = param.args[1] as? Boolean ?: false
                                if (isKeyguardShowing != showing || isKeyguardOccluded != occluded) {
                                    isKeyguardShowing = showing
                                    isKeyguardOccluded = occluded
                                    mainHandler.post { updateVisibility() }
                                }
                            }
                        }
                    )
                }
                for (m in listOf("notifyKeyguardChanged", "setCanDismissLockScreen")) {
                    runCatching {
                        XposedBridge.hookAllMethods(ksc, m, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                keyguardStateControllerRef = param.thisObject
                                val canDismiss = runCatching {
                                    XposedHelpers.callMethod(param.thisObject, "canDismissLockScreen") as? Boolean
                                }.getOrNull() ?: false
                                if (canSkipBouncer != canDismiss) {
                                    canSkipBouncer = canDismiss
                                    mainHandler.post {
                                        if (canDismiss && isKeyguardShowing) {
                                            onFaceUnlockResult(success = true)
                                        }
                                        updateVisibility()
                                    }
                                }
                            }
                        })
                    }
                }
                XposedBridge.log("NowBar: Hooked KeyguardStateControllerImpl for occlusion + unlock")
            }

            val bouncerClass = XposedHelpers.findClassIfExists(
                "com.android.systemui.statusbar.phone.StatusBarKeyguardViewManager",
                classLoader
            )
            if (bouncerClass != null) {
                for (method in listOf("showPrimaryBouncer", "showBouncer")) {
                    runCatching {
                        XposedBridge.hookAllMethods(bouncerClass, method, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                if (!isBouncerShowing) {
                                    isBouncerShowing = true
                                    mainHandler.post { updateVisibility() }
                                }
                            }
                        })
                    }
                }
                for (method in listOf("hideBouncer", "onKeyguardFadedAway", "reset")) {
                    runCatching {
                        XposedBridge.hookAllMethods(bouncerClass, method, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                val showing = runCatching {
                                    XposedHelpers.callMethod(param.thisObject, "primaryBouncerIsOrWillBeShowing") as? Boolean
                                }.getOrNull() ?: false
                                if (isBouncerShowing != showing) {
                                    isBouncerShowing = showing
                                    mainHandler.post { updateVisibility() }
                                }
                            }
                        })
                    }
                }
                XposedBridge.log("NowBar: Hooked StatusBarKeyguardViewManager for PIN/Bouncer hide")
            }

            val secContainer = XposedHelpers.findClassIfExists(
                "com.android.keyguard.KeyguardSecurityContainerController",
                classLoader
            )
            if (secContainer != null) {
                runCatching {
                    XposedBridge.hookAllMethods(secContainer, "startAppearAnimation", object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            if (!isBouncerShowing) {
                                isBouncerShowing = true
                                mainHandler.post { updateVisibility() }
                            }
                        }
                    })
                }
                runCatching {
                    XposedBridge.hookAllMethods(secContainer, "startDisappearAnimation", object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            if (isBouncerShowing) {
                                isBouncerShowing = false
                                mainHandler.post { updateVisibility() }
                            }
                        }
                    })
                }
            }

            val shadeMgr = XposedHelpers.findClassIfExists(
                "com.android.systemui.shade.ShadeExpansionStateManager",
                classLoader
            )
            if (shadeMgr != null) {
                runCatching {
                    XposedBridge.hookAllMethods(shadeMgr, "onPanelExpansionChanged", object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            val first = param.args.firstOrNull()
                            var fraction = 0f
                            var expanded = false
                            if (first is Float) {
                                fraction = first
                                expanded = (param.args.getOrNull(1) as? Boolean) ?: false
                            } else if (first != null) {
                                fraction = runCatching { XposedHelpers.getFloatField(first, "fraction") }.getOrDefault(0f)
                                expanded = runCatching { XposedHelpers.getBooleanField(first, "expanded") }.getOrDefault(false)
                            }
                            val shadeOpen = expanded || fraction > 0.04f
                            if (isShadeExpanded != shadeOpen) {
                                isShadeExpanded = shadeOpen
                                mainHandler.post { updateVisibility() }
                            }
                        }
                    })
                    shadeHooksMatched++
                }
            }

            // Extra QS / Shade hooks for Android 15/16 / Infinity X / HyperOS
            val npvc = XposedHelpers.findClassIfExists(
                "com.android.systemui.shade.NotificationPanelViewController",
                classLoader
            )
            if (npvc != null) {
                runCatching {
                    XposedBridge.hookAllMethods(npvc, "setQsExpansion", object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            val f = param.args.firstOrNull() as? Float ?: return
                            val open = f > 0.03f
                            if (isQsExpanded != open) {
                                isQsExpanded = open
                                mainHandler.post { updateVisibility() }
                            }
                        }
                    })
                    shadeHooksMatched++
                }
                for (m in listOf("expandWithQs", "expandWithoutQs", "onPanelExpansionChanged")) {
                    runCatching {
                        XposedBridge.hookAllMethods(npvc, m, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                val open = when (m) {
                                    "expandWithQs" -> true
                                    "expandWithoutQs" -> true
                                    else -> {
                                        val first = param.args.firstOrNull()
                                        if (first is Float) first > 0.04f else isShadeExpanded
                                    }
                                }
                                if (isShadeExpanded != open) {
                                    isShadeExpanded = open
                                    mainHandler.post { updateVisibility() }
                                }
                            }
                        })
                    }
                }
            }

            for (qsClsName in listOf("com.android.systemui.qs.QSImpl", "com.android.systemui.qs.QSFragment")) {
                val qsCls = XposedHelpers.findClassIfExists(qsClsName, classLoader) ?: continue
                runCatching {
                    XposedBridge.hookAllMethods(qsCls, "setQsExpansion", object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            val f = param.args.firstOrNull() as? Float ?: return
                            val open = f > 0.03f
                            if (isQsExpanded != open) {
                                isQsExpanded = open
                                mainHandler.post { updateVisibility() }
                            }
                        }
                    })
                    shadeHooksMatched++
                }
            }

            // Extra Shade / QS window-level hooks for Android 15-17 / Infinity X (each isolated in runCatching)
            val nswci = XposedHelpers.findClassIfExists(
                "com.android.systemui.shade.NotificationShadeWindowControllerImpl",
                classLoader
            )
            if (nswci != null) {
                runCatching {
                    XposedBridge.hookAllMethods(nswci, "onShadeOrQsExpanded", object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            val exp = param.args.firstOrNull() as? Boolean ?: return
                            if (isQsExpanded != exp) {
                                isQsExpanded = exp
                                mainHandler.post { updateVisibility() }
                            }
                        }
                    })
                    shadeHooksMatched++
                }
                runCatching {
                    XposedBridge.hookAllMethods(nswci, "setKeyguardFadingAway", object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            val fading = param.args.firstOrNull() as? Boolean ?: return
                            if (fading) {
                                mainHandler.post { onFaceUnlockResult(success = true) }
                            }
                        }
                    })
                    shadeHooksMatched++
                }
                runCatching {
                    XposedBridge.hookAllMethods(nswci, "apply", object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            val st = param.args.firstOrNull() ?: return
                            val panelExp = runCatching { XposedHelpers.getBooleanField(st, "panelExpanded") }.getOrDefault(false)
                            val qsExp = runCatching { XposedHelpers.getBooleanField(st, "qsExpanded") }.getOrDefault(false)
                            val newVal = panelExp || qsExp
                            if (isShadeWinExpanded != newVal) {
                                isShadeWinExpanded = newVal
                                mainHandler.post { updateVisibility() }
                            }
                        }
                    })
                    shadeHooksMatched++
                }
            }

            val sci = XposedHelpers.findClassIfExists(
                "com.android.systemui.shade.ShadeControllerImpl",
                classLoader
            )
            if (sci != null) {
                for (m in listOf("makeExpandedVisible", "expandToNotifications", "expandToQs", "postAnimateExpandQs", "postOnShadeExpanded")) {
                    runCatching {
                        XposedBridge.hookAllMethods(sci, m, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                val changed = if (m.contains("Qs", ignoreCase = true)) {
                                    val c = !isQsExpanded; isQsExpanded = true; isShadeWinExpanded = true; c
                                } else {
                                    val c = !isShadeWinExpanded; isShadeWinExpanded = true; c
                                }
                                if (changed) mainHandler.post { updateVisibility() }
                            }
                        })
                        shadeHooksMatched++
                    }
                }
                for (m in listOf("makeExpandedInvisible", "closeShadeIfOpen", "collapseOnMainThread")) {
                    runCatching {
                        XposedBridge.hookAllMethods(sci, m, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                if (isShadeWinExpanded || isShadeExpanded || isQsExpanded) {
                                    isShadeWinExpanded = false
                                    isShadeExpanded = false
                                    isQsExpanded = false
                                    mainHandler.post { updateVisibility() }
                                }
                            }
                        })
                        shadeHooksMatched++
                    }
                }
            }

            // Real Face Unlock / Biometric hooks on KeyguardUpdateMonitor (Android 17 / Infinity-X DEX verified)
            val kum = XposedHelpers.findClassIfExists("com.android.keyguard.KeyguardUpdateMonitor", classLoader)
            if (kum != null) {
                for (m in listOf("onFaceAuthenticated", "onFingerprintAuthenticated")) {
                    runCatching {
                        XposedBridge.hookAllMethods(kum, m, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                mainHandler.post { onFaceUnlockResult(success = true) }
                            }
                        })
                        faceHooksMatched++
                    }
                }
                runCatching {
                    XposedBridge.hookAllMethods(kum, "handleFaceHelp", object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            mainHandler.post { onFaceUnlockScanning() }
                        }
                    })
                    faceHooksMatched++
                }
                runCatching {
                    XposedBridge.hookAllMethods(kum, "onAlternateBouncerVisibilityChange", object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            val vis = param.args.firstOrNull() as? Boolean ?: return
                            if (vis) mainHandler.post { onFaceUnlockScanning() }
                        }
                    })
                    faceHooksMatched++
                }
                for (m in listOf("handleFaceAcquired", "onBiometricAcquired", "handleFaceAuthenticated")) {
                    runCatching {
                        XposedBridge.hookAllMethods(kum, m, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                mainHandler.post {
                                    if (m == "handleFaceAuthenticated") {
                                        onFaceUnlockResult(success = true)
                                    } else {
                                        onFaceUnlockScanning()
                                    }
                                }
                            }
                        })
                        faceHooksMatched++
                    }
                }
                for (m in listOf("handleBiometricAuthenticated", "onBiometricAuthenticated")) {
                    runCatching {
                        XposedBridge.hookAllMethods(kum, m, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                mainHandler.post { onFaceUnlockResult(success = true) }
                            }
                        })
                        faceHooksMatched++
                    }
                }
                for (m in listOf("handleFaceAuthFailed", "handleBiometricAuthFailed", "handleFaceError", "onBiometricAuthFailed", "onBiometricError")) {
                    runCatching {
                        XposedBridge.hookAllMethods(kum, m, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                mainHandler.post { onFaceUnlockResult(success = false) }
                            }
                        })
                        faceHooksMatched++
                    }
                }
                for (m in listOf("setFaceRunningState", "handleFaceRunningStateChanged")) {
                    runCatching {
                        XposedBridge.hookAllMethods(kum, m, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                val arg = param.args.firstOrNull()
                                val running = when (arg) {
                                    is Boolean -> arg
                                    is Int -> arg != 0
                                    else -> false
                                }
                                mainHandler.post {
                                    if (running) onFaceUnlockScanning()
                                    else onFaceUnlockStopped()
                                }
                            }
                        })
                        faceHooksMatched++
                    }
                }
                XposedBridge.log("NowBar: Hooked KeyguardUpdateMonitor face callbacks ($faceHooksMatched)")
            }

            // Direct sync to KeyguardIndicationController / KeyguardIndicationTextView ("Recognizing face..." / "not recognized")
            val handleIndicationText: (String, XC_MethodHook.MethodHookParam, Boolean) -> Unit = { txt, param, isView ->
                val low = txt.lowercase()
                val isFaceScan = low.contains("recognizing") || low.contains("scanning") || low.contains("looking for") || txt.contains("جاري التعرف")
                val isFaceFail = low.contains("not recognized") || low.contains("didn't recognize") || low.contains("failed") || low.contains("try again") || txt.contains("فشل") || txt.contains("لم يتم التعرف")
                if (isFaceScan || isFaceFail) {
                    lastFaceEvent = "ind: ${txt.take(36)}"
                    mainHandler.post {
                        if (!isKeyguardShowing && !isBiometricDialogVisible) return@post
                        if (isFaceScan) onFaceUnlockScanning() else onFaceUnlockResult(success = false)
                    }
                    if (hideFaceText && isView) {
                        param.result = null
                    }
                } else if (isBiometricScanning && isKeyguardShowing && !isBiometricDialogVisible) {
                    // Exact ROM sync: indication text cleared/changed away from "Recognizing face..."
                    mainHandler.post { onFaceUnlockStopped() }
                }
            }

            val kic = XposedHelpers.findClassIfExists("com.android.systemui.statusbar.KeyguardIndicationController", classLoader)
            if (kic != null) {
                for (m in listOf("showBiometricMessage", "showTransientIndication")) {
                    runCatching {
                        XposedBridge.hookAllMethods(kic, m, object : XC_MethodHook() {
                            override fun beforeHookedMethod(param: MethodHookParam) {
                                val cs = param.args.firstOrNull { it is CharSequence } as? CharSequence ?: return
                                handleIndicationText(cs.toString(), param, false)
                            }
                        })
                        faceHooksMatched++
                    }
                }
            }

            val kitv = XposedHelpers.findClassIfExists("com.android.systemui.statusbar.phone.KeyguardIndicationTextView", classLoader)
            if (kitv != null) {
                runCatching {
                    XposedBridge.hookAllMethods(kitv, "switchIndication", object : XC_MethodHook() {
                        override fun beforeHookedMethod(param: MethodHookParam) {
                            val cs = param.args.firstOrNull { it is CharSequence } as? CharSequence ?: return
                            handleIndicationText(cs.toString(), param, true)
                        }
                    })
                    faceHooksMatched++
                }
            }

            // Extra biometric unlock & prompt dialog hooks (works both on lock screen AND inside apps like InstaPay)
            val buc = XposedHelpers.findClassIfExists("com.android.systemui.statusbar.phone.BiometricUnlockController", classLoader)
            if (buc != null) {
                runCatching {
                    XposedBridge.hookAllMethods(buc, "startWakeAndUnlock", object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            mainHandler.post { onFaceUnlockResult(success = true) }
                        }
                    })
                }
            }

            val authCtrl = XposedHelpers.findClassIfExists("com.android.systemui.biometrics.AuthController", classLoader)
            if (authCtrl != null) {
                runCatching {
                    XposedBridge.hookAllMethods(authCtrl, "showAuthenticationDialog", object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            isBiometricDialogVisible = true
                            biometricDialogFailed = false
                            mainHandler.post {
                                pillView?.removeCard("sys_cam")
                                onFaceUnlockScanning()
                            }
                        }
                    })
                    XposedBridge.hookAllMethods(authCtrl, "onBiometricAuthenticated", object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            biometricDialogFailed = false
                            mainHandler.post { onFaceUnlockResult(success = true) }
                        }
                    })
                    for (m in listOf("onBiometricError", "onBiometricHelp")) {
                        XposedBridge.hookAllMethods(authCtrl, m, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                mainHandler.post {
                                    if (m == "onBiometricError") {
                                        biometricDialogFailed = true
                                        onFaceUnlockResult(success = false)
                                    } else if (!biometricDialogFailed) {
                                        onFaceUnlockScanning()
                                    }
                                }
                            }
                        })
                    }
                    for (m in listOf("hideAuthenticationDialog", "closeDialog")) {
                        XposedBridge.hookAllMethods(authCtrl, m, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                isBiometricDialogVisible = false
                                biometricDialogFailed = false
                                mainHandler.post { onFaceUnlockStopped() }
                            }
                        })
                    }
                    faceHooksMatched++
                }
            }

            // Android 13-16 BiometricPrompt view hooks (works in ALL apps outside lock screen)
            val acv = XposedHelpers.findClassIfExists("com.android.systemui.biometrics.AuthContainerView", classLoader)
            if (acv != null) {
                runCatching {
                    for (m in listOf("onAttachedToWindow", "onDialogAnimatedIn")) {
                        XposedBridge.hookAllMethods(acv, m, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                isBiometricDialogVisible = true
                                lastFaceEvent = "app: dialog_show"
                                mainHandler.post {
                                    pillView?.removeCard("sys_cam")
                                    if (!biometricDialogFailed) onFaceUnlockScanning()
                                }
                            }
                        })
                    }
                    for (m in listOf("animateAway", "dismissWithoutCallback", "sendEarlyUserCanceled", "onDetachedFromWindow")) {
                        XposedBridge.hookAllMethods(acv, m, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                isBiometricDialogVisible = false
                                biometricDialogFailed = false
                                mainHandler.post { onFaceUnlockStopped() }
                            }
                        })
                    }
                    XposedBridge.hookAllMethods(acv, "onCredentialMatched", object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            biometricDialogFailed = false
                            lastFaceEvent = "app: cred_success"
                            mainHandler.post { onFaceUnlockResult(success = true) }
                        }
                    })
                    faceHooksMatched++
                }
            }

            val abv = XposedHelpers.findClassIfExists("com.android.systemui.biometrics.AuthBiometricView", classLoader)
            if (abv != null) {
                runCatching {
                    XposedBridge.hookAllMethods(abv, "onAuthenticationSucceeded", object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            biometricDialogFailed = false
                            lastFaceEvent = "app: auth_success"
                            mainHandler.post { onFaceUnlockResult(success = true) }
                        }
                    })
                    for (m in listOf("onAuthenticationFailed", "onError")) {
                        XposedBridge.hookAllMethods(abv, m, object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                biometricDialogFailed = true
                                lastFaceEvent = "app: auth_fail"
                                mainHandler.post { onFaceUnlockResult(success = false) }
                            }
                        })
                    }
                    XposedBridge.hookAllMethods(abv, "onHelp", object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            mainHandler.post {
                                if (isBiometricDialogVisible && !biometricDialogFailed) onFaceUnlockScanning()
                            }
                        }
                    })
                    XposedBridge.hookAllMethods(abv, "updateState", object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            val newState = param.args.firstOrNull() as? Int ?: return
                            mainHandler.post {
                                when (newState) {
                                    2 -> { // STATE_AUTHENTICATING
                                        biometricDialogFailed = false
                                        onFaceUnlockScanning()
                                    }
                                    4 -> { // STATE_ERROR
                                        biometricDialogFailed = true
                                        onFaceUnlockResult(success = false)
                                    }
                                    6 -> { // STATE_AUTHENTICATED
                                        biometricDialogFailed = false
                                        onFaceUnlockResult(success = true)
                                    }
                                    0, 5 -> { // STATE_IDLE / STATE_PENDING_CONFIRMATION
                                        biometricDialogFailed = false
                                        onFaceUnlockStopped()
                                    }
                                }
                            }
                        }
                    })
                    faceHooksMatched++
                }
            }

            val pvm = XposedHelpers.findClassIfExists("com.android.systemui.biometrics.ui.viewmodel.PromptViewModel", classLoader)
            if (pvm != null) {
                runCatching {
                    // Android 17 / Infinity-X R8 names verified directly from device SystemUI.apk DEX:
                    // showAuthenticating$default, showTemporaryError$default, showAuthenticated,
                    // confirmAuthenticated, showHelp, onSwitchToCredential
                    for (m in listOf("showAuthenticating", "showAuthenticating\$default")) {
                        runCatching {
                            XposedBridge.hookAllMethods(pvm, m, object : XC_MethodHook() {
                                override fun afterHookedMethod(param: MethodHookParam) {
                                    isBiometricDialogVisible = true
                                    biometricDialogFailed = false
                                    lastFaceEvent = "pvm: scan"
                                    mainHandler.post {
                                        pillView?.removeCard("sys_cam")
                                        onFaceUnlockScanning()
                                    }
                                }
                            })
                        }
                    }
                    runCatching {
                        XposedBridge.hookAllMethods(pvm, "showHelp", object : XC_MethodHook() {
                            override fun afterHookedMethod(param: MethodHookParam) {
                                isBiometricDialogVisible = true
                                mainHandler.post {
                                    if (!biometricDialogFailed) onFaceUnlockScanning()
                                }
                            }
                        })
                    }
                    for (m in listOf("showAuthenticated", "confirmAuthenticated")) {
                        runCatching {
                            XposedBridge.hookAllMethods(pvm, m, object : XC_MethodHook() {
                                override fun afterHookedMethod(param: MethodHookParam) {
                                    biometricDialogFailed = false
                                    lastFaceEvent = "pvm: success"
                                    mainHandler.post { onFaceUnlockResult(success = true) }
                                }
                            })
                        }
                    }
                    for (m in listOf("showTemporaryError", "showTemporaryError\$default", "showError")) {
                        runCatching {
                            XposedBridge.hookAllMethods(pvm, m, object : XC_MethodHook() {
                                override fun afterHookedMethod(param: MethodHookParam) {
                                    biometricDialogFailed = true
                                    lastFaceEvent = "pvm: fail"
                                    mainHandler.post { onFaceUnlockResult(success = false) }
                                }
                            })
                        }
                    }
                    for (m in listOf("onSwitchToCredential", "hidePrompt")) {
                        runCatching {
                            XposedBridge.hookAllMethods(pvm, m, object : XC_MethodHook() {
                                override fun afterHookedMethod(param: MethodHookParam) {
                                    isBiometricDialogVisible = false
                                    biometricDialogFailed = false
                                    mainHandler.post { onFaceUnlockStopped() }
                                }
                            })
                        }
                    }
                    faceHooksMatched++
                }
            }

            // Hook IBiometricSysuiReceiver proxy onTryAgainPressed (exact event fired by "Try again" button)
            val sysuiReceiverProxy = XposedHelpers.findClassIfExists(
                "android.hardware.biometrics.IBiometricSysuiReceiver\$Stub\$Proxy",
                classLoader
            )
            if (sysuiReceiverProxy != null) {
                runCatching {
                    XposedBridge.hookAllMethods(sysuiReceiverProxy, "onTryAgainPressed", object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            biometricDialogFailed = false
                            lastFaceEvent = "app: try_again"
                            mainHandler.post { onFaceUnlockScanning() }
                        }
                    })
                    faceHooksMatched++
                }
            }
        } catch (t: Throwable) {
            XposedBridge.log("NowBar: hookKeyguardState warning: ${t.message}")
        }
    }

    private fun attachOverlay(context: Context) {
        systemContext = context
        if (pillView != null) return
        try {
            val prefs = context.getSharedPreferences("nowbar_pos", Context.MODE_PRIVATE)
            AxDynamicBarHooks.allowedApps = prefs.getStringSet("allowed_apps", emptySet())?.toSet() ?: emptySet()
            showCustomOverlay = prefs.getBoolean("show_custom_overlay", true)
            hideLockContent = prefs.getBoolean("hide_lock_content", true)
            statusBarPill = prefs.getBoolean("status_bar_pill", true)
            aodPeek = prefs.getBoolean("aod_peek", false)
            homeOffsetX = prefs.getInt("home_offset_x", 0)
            homeOffsetY = prefs.getInt("home_offset_y", 0)
            edgeRounding = prefs.getInt("edge_rounding", 100)
            maxWidthPct = prefs.getInt("max_width_pct", 100)
            maxTextLines = prefs.getInt("max_text_lines", 3)
            showAsNotch = prefs.getBoolean("show_as_notch", false)
            quickAnim = prefs.getBoolean("quick_anim", false)
            autoColor = prefs.getBoolean("auto_color", true)
            autoExpand = prefs.getBoolean("auto_expand", false)
            hideInFg = prefs.getBoolean("hide_in_fg", false)
            systemEvents = prefs.getBoolean("system_events", true)
            showCameraEvent = prefs.getBoolean("show_camera_event", true)
            sysBtEvents = prefs.getBoolean("sys_bt_events", true)
            sysRingerEvents = prefs.getBoolean("sys_ringer_events", true)
            sysBatEvents = prefs.getBoolean("sys_bat_events", true)
            systemEventSec = prefs.getInt("system_event_sec", 3).coerceIn(1, 8)
            collapseDelaySec = prefs.getInt("collapse_delay_sec", 4).coerceIn(2, 12)
            eventHideSec = prefs.getInt("event_hide_sec", 4).coerceIn(2, 10)
            faceIdHideDs = prefs.getInt("faceid_hide_ds", 12).coerceIn(5, 30)
            hideFaceText = prefs.getBoolean("hide_face_text", false)
            faceIdHaptics = prefs.getBoolean("faceid_haptics", true)
            useMonetAccent = prefs.getBoolean("use_monet_accent", false)
            syncRomPrivacy = prefs.getBoolean("sync_rom_privacy", true)
            lockIconMode = prefs.getInt("lock_icon_mode", 0)
            smartPrivacyEnabled = prefs.getBoolean("smart_privacy", false)
            AxDynamicBarHooks.hideNativeLockIcon = prefs.getBoolean("hide_native_lock", false)
            faceIdSizeDp = prefs.getInt("faceid_size_dp", 24)
            faceIdOffsetY = prefs.getInt("faceid_offset_y", 38)
            faceIdShowLabel = prefs.getBoolean("faceid_show_label", true)
            miniSizeMode = prefs.getInt("mini_size_mode", 1)
            hideLockApps = prefs.getStringSet("hide_lock_apps", emptySet())?.toSet() ?: emptySet()
            lockX = prefs.getInt("lock_x", 0)
            lockY = prefs.getInt("lock_y", 180)
            homeX = prefs.getInt("home_x", 0)
            homeY = prefs.getInt("home_y", 12)
            homeTop = prefs.getBoolean("home_top", true)

            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val view = NowBarPillView(context).apply {
                setAllowedVisible(showCustomOverlay)
                onFocusRequested = { needsFocus ->
                    isReplyFocusActive = needsFocus
                    val lp = windowParams
                    if (lp != null) {
                        lp.flags = if (needsFocus) {
                            lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
                        } else {
                            lp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        }
                        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                        if (needsFocus) {
                            wasImeVisible = false
                            val imeBottom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                rootWindowInsets?.getInsets(WindowInsets.Type.ime())?.bottom ?: 0
                            } else 0
                            val fallbackLift = (context.resources.displayMetrics.heightPixels * 0.39f).toInt()
                            val targetY = if (imeBottom > 0) imeBottom + (14 * context.resources.displayMetrics.density).toInt() else fallbackLift
                            val isBottom = isKeyguardShowing || !homeTop
                            if (isBottom) {
                                lp.y = maxOf(lp.y, targetY)
                            }
                            runCatching { wm.updateViewLayout(this, lp) }
                        } else {
                            wasImeVisible = false
                            runCatching { wm.updateViewLayout(this, lp) }
                            applyWindowPosition()
                        }
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    setOnApplyWindowInsetsListener { v, insets ->
                        if (isReplyFocusActive) {
                            val imeBottom = insets.getInsets(WindowInsets.Type.ime()).bottom
                            if (imeBottom > 0) {
                                wasImeVisible = true
                                val lp = windowParams
                                val isBottom = isKeyguardShowing || !homeTop
                                if (lp != null && isBottom) {
                                    val desiredY = imeBottom + (14 * v.resources.displayMetrics.density).toInt()
                                    if (lp.y != desiredY) {
                                        lp.y = desiredY
                                        runCatching { wm.updateViewLayout(v, lp) }
                                    }
                                }
                            } else if (wasImeVisible) {
                                wasImeVisible = false
                                v.post { closeReplyBox() }
                            }
                        }
                        insets
                    }
                }
                onUserInteraction = {
                    val now = SystemClock.uptimeMillis()
                    if (now - lastUserActivityMs > 250L) {
                        lastUserActivityMs = now
                        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                        if (pm != null) {
                            runCatching {
                                XposedHelpers.callMethod(pm, "userActivity", now, 2, 0)
                            }
                        }
                    }
                }
                onExpandedChanged = { expanded ->
                    isCardExpanded = expanded
                    val lp = windowParams
                    if (lp != null) {
                        lp.flags = if (expanded) {
                            lp.flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                        } else {
                            lp.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON.inv()
                        }
                        runCatching { wm.updateViewLayout(this, lp) }
                    }
                    applyWindowPosition()
                    if (!isKeyguardShowing && showOnHome) {
                        if (expanded) {
                            mainHandler.removeCallbacks(smartPeekClearRunnable)
                        } else {
                            smartPeekUntilMs = SystemClock.elapsedRealtime() + 2500L
                            mainHandler.removeCallbacks(smartPeekClearRunnable)
                            mainHandler.postDelayed(smartPeekClearRunnable, 2600L)
                        }
                    }
                }
                onDismissRequested = {
                    temporarilyHidden = true
                    updateVisibility()
                }
                onOpenCardRequested = { pi, key, pkg ->
                    var opened = false
                    if (pi != null) {
                        opened = runCatching {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                                val opts = ActivityOptions.makeBasic()
                                    .setPendingIntentBackgroundActivityStartMode(
                                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                                    )
                                    .toBundle()
                                pi.send(context, 0, null, null, null, null, opts)
                            } else {
                                pi.send()
                            }
                            true
                        }.getOrDefault(false)
                    }
                    if (!opened) {
                        context.sendBroadcast(Intent(NowBarActions.ACTION_OPEN_LIVE_APP).apply {
                            putExtra(NowBarActions.EXTRA_NOTIF_KEY, key)
                            putExtra(NowBarActions.EXTRA_PACKAGE, pkg)
                        })
                        if (pkg.isNotBlank()) {
                            context.packageManager.getLaunchIntentForPackage(pkg)?.let { launch ->
                                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                runCatching { context.startActivity(launch) }
                            }
                        }
                    }
                }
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
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                y = 140
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }

            wm.addView(view, lp)
            windowManager = wm
            windowParams = lp
            pillView = view
            view.setLockIconMode(lockIconMode)
            view.setMiniSizeMode(miniSizeMode)
            view.setAutoCollapseDelayMs(collapseDelaySec * 1000L)
            view.setUseMonetAccent(useMonetAccent)
            syncRomRuntimeState(context, view)
            view.setSmartPrivacy(smartPrivacyEnabled, hideLockApps)
            view.setAppearancePrefs(edgeRounding, maxWidthPct, maxTextLines, showAsNotch, quickAnim, autoColor)
            attachCameraLockOverlay(context, wm)
            val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            isKeyguardShowing = km?.isKeyguardLocked ?: false
            applyWindowPosition()
            registerDisplayListener(context)
            registerCameraCallback(context)
            registerReceivers(context)
            updateVisibility()
            XposedBridge.log("NowBar: Overlay attached cleanly (locked=$isKeyguardShowing)")
        } catch (t: Throwable) {
            lastError = "attach: ${t.message}"
            XposedBridge.log("NowBar: Overlay attach error: ${t.message}")
        }
    }

    private fun registerReceivers(context: Context) {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_CONFIGURATION_CHANGED)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
            addAction(Intent.ACTION_HEADSET_PLUG)
            addAction(Intent.ACTION_BATTERY_LOW)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(NowBarActions.ACTION_MEDIA_UPDATE)
            addAction(NowBarActions.ACTION_TIMER_UPDATE)
            addAction(NowBarActions.ACTION_CALL_UPDATE)
            addAction(NowBarActions.ACTION_LIVE_APP_UPDATE)
            addAction(NowBarActions.ACTION_ALLOWED_APPS_CHANGED)
            addAction(NowBarActions.ACTION_SETTINGS_CHANGED)
            addAction(NowBarActions.ACTION_TEST_FACE_ID)
            addAction(NowBarActions.ACTION_PING_DIAGNOSTICS)
        }

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val view = pillView ?: return
                when (intent.action) {
                    Intent.ACTION_SCREEN_ON,
                    Intent.ACTION_SCREEN_OFF,
                    Intent.ACTION_USER_PRESENT -> {
                        val km = ctx.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                        isKeyguardShowing = km?.isKeyguardLocked ?: false
                        if (intent.action == Intent.ACTION_SCREEN_OFF || intent.action == Intent.ACTION_USER_PRESENT || !isKeyguardShowing) {
                            isBouncerShowing = false
                            if (!isBiometricDialogVisible && !isShowingBiometricResult) {
                                onFaceUnlockStopped()
                            }
                        }
                        if (intent.action == Intent.ACTION_SCREEN_ON || intent.action == Intent.ACTION_SCREEN_OFF) {
                            isShadeExpanded = false
                            isQsExpanded = false
                            isShadeWinExpanded = false
                        }
                        if (intent.action == Intent.ACTION_SCREEN_ON) {
                            temporarilyHidden = false
                        }
                        updateVisibility()
                    }

                    Intent.ACTION_CONFIGURATION_CHANGED,
                    PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> {
                        syncRomRuntimeState(ctx, view)
                        updateVisibility()
                    }

                    AudioManager.RINGER_MODE_CHANGED_ACTION -> {
                        if (!systemEvents || !sysRingerEvents) return
                        val mode = intent.getIntExtra(AudioManager.EXTRA_RINGER_MODE, -1)
                        if (lastRingerMode == -1) {
                            lastRingerMode = mode
                            return
                        }
                        if (mode == lastRingerMode) return
                        val nowUp = SystemClock.elapsedRealtime()
                        if (nowUp - lastRingerEventMs < 800L) return
                        lastRingerEventMs = nowUp
                        lastRingerMode = mode
                        val label = when (mode) {
                            AudioManager.RINGER_MODE_SILENT -> "وضع الصامت"
                            AudioManager.RINGER_MODE_VIBRATE -> "وضع الاهتزاز"
                            else -> "وضع الرنين"
                        }
                        showTransientSystemEvent("ringer", label, "", "ringer")
                    }

                    Intent.ACTION_HEADSET_PLUG -> {
                        if (!systemEvents || !sysBtEvents) return
                        if (intent.getIntExtra("state", 0) == 1) {
                            showTransientSystemEvent("headset", "سماعة متصلة", "", "bt")
                        }
                    }

                    BluetoothDevice.ACTION_ACL_CONNECTED -> {
                        if (!systemEvents || !sysBtEvents) return
                        val dev = runCatching {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                            } else {
                                @Suppress("DEPRECATION")
                                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                            }
                        }.getOrNull()
                        val name = runCatching { dev?.name }.getOrNull().orEmpty().ifBlank { "Bluetooth" }
                        showTransientSystemEvent("bt", "$name متصل", "", "bt")
                    }

                    BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                        if (!systemEvents || !sysBtEvents) return
                        val dev = runCatching {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                            } else {
                                @Suppress("DEPRECATION")
                                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                            }
                        }.getOrNull()
                        val name = runCatching { dev?.name }.getOrNull().orEmpty().ifBlank { "Bluetooth" }
                        showTransientSystemEvent("bt", "$name فصل", "", "bt")
                    }

                    Intent.ACTION_BATTERY_LOW -> {
                        if (!systemEvents || !sysBatEvents) return
                        showTransientSystemEvent("batlow", "بطارية منخفضة", "", "ringer")
                    }

                    Intent.ACTION_BATTERY_CHANGED -> {
                        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                            status == BatteryManager.BATTERY_STATUS_FULL
                        if (!isCharging) {
                            wasChargingPlugged = false
                            view.removeCard("charging")
                            return
                        }
                        if (!wasChargingPlugged) {
                            wasChargingPlugged = true
                            triggerSmartPeek()
                        }
                        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 0)
                        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                        val pct = (level * 100) / scale
                        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
                        val isFast = plugged == BatteryManager.BATTERY_PLUGGED_AC

                        val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
                        val currentUa = abs(bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW))
                        val voltageMv = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)
                        val tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)

                        val wattText = if (currentUa > 0 && voltageMv > 0) {
                            val watts = (currentUa / 1_000_000.0) * (voltageMv / 1_000.0)
                            String.format(java.util.Locale.US, "%.1fW", watts)
                        } else ""
                        val voltageText = if (voltageMv > 0) {
                            String.format(java.util.Locale.US, "%.2fV", voltageMv / 1000.0)
                        } else ""
                        val currentMaText = if (currentUa > 0) "${currentUa / 1000}mA" else ""
                        val tempText = if (tempTenths > 0) {
                            String.format(java.util.Locale.US, "%.1f°C", tempTenths / 10.0)
                        } else ""

                        val remainingMs = runCatching { bm.computeChargeTimeRemaining() }.getOrDefault(-1L)
                        val timeLeftText = if (remainingMs > 0 && pct < 100) {
                            val mins = (remainingMs / 60_000L).toInt().coerceAtLeast(1)
                            val hrs = mins / 60
                            val rem = mins % 60
                            if (hrs > 0) "باقي ${hrs}س ${rem}د" else "باقي ${mins}د"
                        } else ""

                        val text = if (pct >= 100) "Full" else if (isFast) "Turbo" else "Charging"
                        view.updateCard(
                            NowBarCard.Charging(
                                level = pct,
                                isCharging = true,
                                isFastCharging = isFast,
                                statusText = text,
                                wattText = wattText,
                                voltageText = voltageText,
                                currentMaText = currentMaText,
                                tempText = tempText,
                                timeLeftText = timeLeftText
                            )
                        )
                    }

                    NowBarActions.ACTION_MEDIA_UPDATE -> {
                        val active = intent.getBooleanExtra(NowBarActions.EXTRA_ACTIVE, false)
                        if (!active) {
                            view.removeCard("media")
                            return
                        }
                        temporarilyHidden = false
                        view.updateCard(
                            NowBarCard.Media(
                                title = intent.getStringExtra(NowBarActions.EXTRA_TITLE) ?: "",
                                artist = intent.getStringExtra(NowBarActions.EXTRA_ARTIST) ?: "",
                                isPlaying = intent.getBooleanExtra(NowBarActions.EXTRA_IS_PLAYING, false),
                                packageName = intent.getStringExtra(NowBarActions.EXTRA_PACKAGE) ?: "",
                                artBytes = intent.getByteArrayExtra(NowBarActions.EXTRA_ART_BYTES),
                                durationMs = intent.getLongExtra(NowBarActions.EXTRA_DURATION, 0L),
                                positionMs = intent.getLongExtra(NowBarActions.EXTRA_POSITION, 0L)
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

                    NowBarActions.ACTION_CALL_UPDATE -> {
                        val key = intent.getStringExtra(NowBarActions.EXTRA_NOTIF_KEY) ?: return
                        val active = intent.getBooleanExtra(NowBarActions.EXTRA_ACTIVE, false)
                        if (!active) {
                            view.removeCard("call_$key")
                            return
                        }
                        temporarilyHidden = false
                        val pi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            intent.getParcelableExtra(NowBarActions.EXTRA_CONTENT_INTENT, PendingIntent::class.java)
                        } else {
                            @Suppress("DEPRECATION")
                            intent.getParcelableExtra(NowBarActions.EXTRA_CONTENT_INTENT)
                        }
                        view.updateCard(
                            NowBarCard.Call(
                                notifKey = key,
                                callerName = intent.getStringExtra(NowBarActions.EXTRA_TITLE) ?: "مكالمة جارية",
                                statusText = intent.getStringExtra(NowBarActions.EXTRA_TEXT) ?: "مكالمة نشطة",
                                startTimeMs = intent.getLongExtra(NowBarActions.EXTRA_START_TIME, System.currentTimeMillis()),
                                packageName = intent.getStringExtra(NowBarActions.EXTRA_PACKAGE) ?: "",
                                iconBytes = intent.getByteArrayExtra(NowBarActions.EXTRA_ART_BYTES),
                                contentIntent = pi
                            )
                        )
                        triggerSmartPeek()
                    }

                    NowBarActions.ACTION_LIVE_APP_UPDATE -> {
                        val key = intent.getStringExtra(NowBarActions.EXTRA_NOTIF_KEY) ?: return
                        val pkg = intent.getStringExtra(NowBarActions.EXTRA_PACKAGE) ?: ""
                        val active = intent.getBooleanExtra(NowBarActions.EXTRA_ACTIVE, false)
                        if (!active) {
                            view.removeCard("live_$key")
                            return
                        }
                        temporarilyHidden = false
                        val categoryTag = intent.getStringExtra(NowBarActions.EXTRA_CATEGORY_TAG) ?: ""
                        val pi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            intent.getParcelableExtra(NowBarActions.EXTRA_CONTENT_INTENT, PendingIntent::class.java)
                        } else {
                            @Suppress("DEPRECATION")
                            intent.getParcelableExtra(NowBarActions.EXTRA_CONTENT_INTENT)
                        }
                        view.updateCard(
                            NowBarCard.LiveApp(
                                notifKey = key,
                                packageName = pkg,
                                appName = intent.getStringExtra(NowBarActions.EXTRA_APP_NAME) ?: pkg,
                                title = intent.getStringExtra(NowBarActions.EXTRA_TITLE) ?: "",
                                text = intent.getStringExtra(NowBarActions.EXTRA_TEXT) ?: "",
                                progress = intent.getIntExtra(NowBarActions.EXTRA_PROGRESS, 0),
                                maxProgress = intent.getIntExtra(NowBarActions.EXTRA_PROGRESS_MAX, 0),
                                hasReply = intent.getBooleanExtra(NowBarActions.EXTRA_HAS_REPLY, false),
                                iconBytes = intent.getByteArrayExtra(NowBarActions.EXTRA_ART_BYTES),
                                otpCode = intent.getStringExtra(NowBarActions.EXTRA_OTP_CODE) ?: "",
                                categoryTag = categoryTag,
                                postedAtMs = intent.getLongExtra(NowBarActions.EXTRA_POSTED_AT, System.currentTimeMillis()),
                                contentIntent = pi,
                                hasMarkRead = intent.getBooleanExtra(NowBarActions.EXTRA_HAS_MARK_READ, false)
                            )
                        )
                        val glow = when {
                            pkg.contains("whatsapp") -> android.graphics.Color.parseColor("#25D366")
                            pkg.contains("telegram") -> android.graphics.Color.parseColor("#2AABEE")
                            categoryTag == "delivery" -> android.graphics.Color.parseColor("#30D158")
                            else -> android.graphics.Color.parseColor("#0A84FF")
                        }
                        view.triggerEdgeGlow(glow)
                        if (autoExpand && !(isKeyguardShowing && hideLockContent && (ctx.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.isDeviceLocked == true)) {
                            view.expandIfCollapsed()
                        }
                        if (!isKeyguardShowing) {
                            smartPopUntilMs = SystemClock.elapsedRealtime() + 2600L
                            mainHandler.removeCallbacks(smartPeekClearRunnable)
                            mainHandler.postDelayed(smartPeekClearRunnable, 2700L)
                        }
                        triggerSmartPeek()
                    }

                    NowBarActions.ACTION_ALLOWED_APPS_CHANGED -> {
                        val list = intent.getStringArrayListExtra(NowBarActions.EXTRA_ALLOWED_APPS)
                        if (list != null) {
                            val set = list.toSet()
                            AxDynamicBarHooks.allowedApps = set
                            ctx.getSharedPreferences("nowbar_pos", Context.MODE_PRIVATE)
                                .edit().putStringSet("allowed_apps", set).apply()
                        }
                    }

                    NowBarActions.ACTION_SETTINGS_CHANGED -> {
                        moduleEnabled = intent.getBooleanExtra(NowBarActions.EXTRA_ENABLED, true)
                        showOnHome = intent.getBooleanExtra(NowBarActions.EXTRA_SHOW_ON_HOME, true)
                        showCustomOverlay = intent.getBooleanExtra(NowBarActions.EXTRA_SHOW_CUSTOM_OVERLAY, true)
                        AxDynamicBarHooks.hideLockDuplicates = intent.getBooleanExtra(NowBarActions.EXTRA_HIDE_LOCK_DUPLICATES, true)
                        hideLockContent = intent.getBooleanExtra(NowBarActions.EXTRA_HIDE_LOCK_CONTENT, true)
                        statusBarPill = intent.getBooleanExtra(NowBarActions.EXTRA_STATUS_BAR_PILL, true)
                        aodPeek = intent.getBooleanExtra(NowBarActions.EXTRA_AOD_PEEK, false)
                        homeOffsetX = intent.getIntExtra(NowBarActions.EXTRA_HOME_OFFSET_X, homeOffsetX)
                        homeOffsetY = intent.getIntExtra(NowBarActions.EXTRA_HOME_OFFSET_Y, homeOffsetY)
                        edgeRounding = intent.getIntExtra(NowBarActions.EXTRA_EDGE_ROUNDING, edgeRounding)
                        maxWidthPct = intent.getIntExtra(NowBarActions.EXTRA_MAX_WIDTH_PCT, maxWidthPct)
                        maxTextLines = intent.getIntExtra(NowBarActions.EXTRA_MAX_TEXT_LINES, maxTextLines)
                        showAsNotch = intent.getBooleanExtra(NowBarActions.EXTRA_SHOW_AS_NOTCH, showAsNotch)
                        quickAnim = intent.getBooleanExtra(NowBarActions.EXTRA_QUICK_ANIM, quickAnim)
                        autoColor = intent.getBooleanExtra(NowBarActions.EXTRA_AUTO_COLOR, autoColor)
                        autoExpand = intent.getBooleanExtra(NowBarActions.EXTRA_AUTO_EXPAND, autoExpand)
                        hideInFg = intent.getBooleanExtra(NowBarActions.EXTRA_HIDE_IN_FG, hideInFg)
                        systemEvents = intent.getBooleanExtra(NowBarActions.EXTRA_SYSTEM_EVENTS, systemEvents)
                        showCameraEvent = intent.getBooleanExtra(NowBarActions.EXTRA_SHOW_CAMERA_EVENT, showCameraEvent)
                        sysBtEvents = intent.getBooleanExtra(NowBarActions.EXTRA_SYS_BT_EVENTS, sysBtEvents)
                        sysRingerEvents = intent.getBooleanExtra(NowBarActions.EXTRA_SYS_RINGER_EVENTS, sysRingerEvents)
                        sysBatEvents = intent.getBooleanExtra(NowBarActions.EXTRA_SYS_BAT_EVENTS, sysBatEvents)
                        systemEventSec = intent.getIntExtra(NowBarActions.EXTRA_SYSTEM_EVENT_SEC, systemEventSec).coerceIn(1, 8)
                        collapseDelaySec = intent.getIntExtra(NowBarActions.EXTRA_COLLAPSE_DELAY_SEC, collapseDelaySec).coerceIn(2, 12)
                        eventHideSec = intent.getIntExtra(NowBarActions.EXTRA_EVENT_HIDE_SEC, eventHideSec).coerceIn(2, 10)
                        faceIdHideDs = intent.getIntExtra(NowBarActions.EXTRA_FACEID_HIDE_DS, faceIdHideDs).coerceIn(5, 30)
                        hideFaceText = intent.getBooleanExtra(NowBarActions.EXTRA_HIDE_FACE_TEXT, hideFaceText)
                        faceIdHaptics = intent.getBooleanExtra(NowBarActions.EXTRA_FACEID_HAPTICS, faceIdHaptics)
                        useMonetAccent = intent.getBooleanExtra(NowBarActions.EXTRA_USE_MONET_ACCENT, useMonetAccent)
                        syncRomPrivacy = intent.getBooleanExtra(NowBarActions.EXTRA_SYNC_ROM_PRIVACY, syncRomPrivacy)
                        lockIconMode = intent.getIntExtra(NowBarActions.EXTRA_LOCK_ICON_MODE, lockIconMode).coerceIn(0, 2)
                        smartPrivacyEnabled = intent.getBooleanExtra(NowBarActions.EXTRA_SMART_PRIVACY, smartPrivacyEnabled)
                        AxDynamicBarHooks.hideNativeLockIcon = intent.getBooleanExtra(NowBarActions.EXTRA_HIDE_NATIVE_LOCK, AxDynamicBarHooks.hideNativeLockIcon)
                        faceIdSizeDp = intent.getIntExtra(NowBarActions.EXTRA_FACEID_SIZE_DP, faceIdSizeDp).coerceIn(18, 36)
                        faceIdOffsetY = intent.getIntExtra(NowBarActions.EXTRA_FACEID_OFFSET_Y, faceIdOffsetY).coerceIn(0, 80)
                        faceIdShowLabel = intent.getBooleanExtra(NowBarActions.EXTRA_FACEID_SHOW_LABEL, faceIdShowLabel)
                        miniSizeMode = intent.getIntExtra(NowBarActions.EXTRA_MINI_SIZE_MODE, miniSizeMode).coerceIn(0, 2)
                        applyCameraOverlayAppearance()
                        intent.getStringArrayListExtra(NowBarActions.EXTRA_HIDE_LOCK_APPS)?.let {
                            hideLockApps = it.toSet()
                            ctx.getSharedPreferences("nowbar_pos", Context.MODE_PRIVATE)
                                .edit().putStringSet("hide_lock_apps", hideLockApps).apply()
                        }
                        temporarilyHidden = false
                        lockY = intent.getIntExtra(NowBarActions.EXTRA_LOCK_Y, lockY)
                        homeY = intent.getIntExtra(NowBarActions.EXTRA_HOME_Y, homeY)
                        homeTop = intent.getBooleanExtra(NowBarActions.EXTRA_HOME_TOP, homeTop)
                        ctx.getSharedPreferences("nowbar_pos", Context.MODE_PRIVATE)
                            .edit()
                            .putBoolean("show_custom_overlay", showCustomOverlay)
                            .putBoolean("hide_lock_content", hideLockContent)
                            .putBoolean("status_bar_pill", statusBarPill)
                            .putBoolean("aod_peek", aodPeek)
                            .putInt("home_offset_x", homeOffsetX)
                            .putInt("home_offset_y", homeOffsetY)
                            .putInt("edge_rounding", edgeRounding)
                            .putInt("max_width_pct", maxWidthPct)
                            .putInt("max_text_lines", maxTextLines)
                            .putBoolean("show_as_notch", showAsNotch)
                            .putBoolean("quick_anim", quickAnim)
                            .putBoolean("auto_color", autoColor)
                            .putBoolean("auto_expand", autoExpand)
                            .putBoolean("hide_in_fg", hideInFg)
                            .putBoolean("system_events", systemEvents)
                            .putBoolean("show_camera_event", showCameraEvent)
                            .putBoolean("sys_bt_events", sysBtEvents)
                            .putBoolean("sys_ringer_events", sysRingerEvents)
                            .putBoolean("sys_bat_events", sysBatEvents)
                            .putInt("system_event_sec", systemEventSec)
                            .putInt("collapse_delay_sec", collapseDelaySec)
                            .putInt("event_hide_sec", eventHideSec)
                            .putInt("faceid_hide_ds", faceIdHideDs)
                            .putBoolean("hide_face_text", hideFaceText)
                            .putBoolean("faceid_haptics", faceIdHaptics)
                            .putBoolean("use_monet_accent", useMonetAccent)
                            .putBoolean("sync_rom_privacy", syncRomPrivacy)
                            .putInt("lock_icon_mode", lockIconMode)
                            .putBoolean("smart_privacy", smartPrivacyEnabled)
                            .putBoolean("hide_native_lock", AxDynamicBarHooks.hideNativeLockIcon)
                            .putInt("faceid_size_dp", faceIdSizeDp)
                            .putInt("faceid_offset_y", faceIdOffsetY)
                            .putBoolean("faceid_show_label", faceIdShowLabel)
                            .putInt("mini_size_mode", miniSizeMode)
                            .apply()
                        val scale = intent.getFloatExtra(NowBarActions.EXTRA_PILL_SCALE, 1.0f)
                        view.setPillScale(scale)
                        val theme = intent.getIntExtra(NowBarActions.EXTRA_PILL_THEME, 0)
                        view.setPillTheme(theme)
                        view.setLockIconMode(lockIconMode)
                        view.setMiniSizeMode(miniSizeMode)
                        view.setAutoCollapseDelayMs(collapseDelaySec * 1000L)
                        view.setUseMonetAccent(useMonetAccent)
                        syncRomRuntimeState(ctx, view)
                        view.setSmartPrivacy(smartPrivacyEnabled, hideLockApps)
                        view.setAppearancePrefs(edgeRounding, maxWidthPct, maxTextLines, showAsNotch, quickAnim, autoColor)
                        applyWindowPosition()
                        updateVisibility()
                    }

                    NowBarActions.ACTION_TEST_FACE_ID -> {
                        val mode = intent.getStringExtra(NowBarActions.EXTRA_CMD) ?: "demo"
                        playCameraFaceIdDemo(mode)
                    }

                    NowBarActions.ACTION_PING_DIAGNOSTICS -> {
                        val dispState = (ctx.getSystemService(Context.DISPLAY_SERVICE) as? android.hardware.display.DisplayManager)
                            ?.getDisplay(Display.DEFAULT_DISPLAY)?.state ?: -1
                        val report = buildString {
                            append("SystemUI Hook: ACTIVE ✓\n")
                            append("Overlay Attached: ${pillView != null}\n")
                            append("Cards Count: ${view.getCardCount()}\n")
                            append("Should Show: $lastShouldShow\n")
                            append("Keyguard: $isKeyguardShowing | Occluded: $isKeyguardOccluded\n")
                            append("Dozing: $isDozing | DozeAmt: $dozeAmount | DispState: $dispState\n")
                            append("ShadeState: $statusBarState | Expanded: $isCardExpanded\n")
                            append("ShadeOpen: $isShadeExpanded | QsOpen: $isQsExpanded | ShadeWin: $isShadeWinExpanded | Hooks: $shadeHooksMatched | FaceHooks: $faceHooksMatched | CanSkip: $canSkipBouncer\n")
                            append("LastFaceEvent: $lastFaceEvent\n")
                            append("Allowed Apps: ${AxDynamicBarHooks.allowedApps.size}\n")
                            append("Last Error: $lastError")
                        }
                        ctx.sendBroadcast(Intent(NowBarActions.ACTION_DIAGNOSTICS_REPLY).apply {
                            putExtra(NowBarActions.EXTRA_DIAGNOSTICS_TEXT, report)
                        })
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
        if (isReplyFocusActive) return
        runCatching {
            if (isKeyguardShowing) {
                lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS.inv()
                lp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                lp.x = lockX
                lp.y = lockY
            } else if (statusBarPill) {
                val density = view.resources.displayMetrics.density
                lp.flags = if (isCardExpanded) {
                    lp.flags and WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS.inv()
                } else {
                    lp.flags or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                }
                lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                lp.x = (homeOffsetX * density).toInt()
                val baseTop = if (showAsNotch) 0 else 6
                lp.y = if (isCardExpanded) (32 * density).toInt() else ((baseTop + homeOffsetY) * density).toInt()
            } else {
                lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS.inv()
                lp.gravity = if (homeTop) {
                    Gravity.TOP or Gravity.CENTER_HORIZONTAL
                } else {
                    Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                }
                lp.x = homeX
                lp.y = homeY
            }
            if (lp.gravity != lastLpGravity || lp.x != lastLpX || lp.y != lastLpY || lp.flags != lastLpFlags) {
                lastLpGravity = lp.gravity
                lastLpX = lp.x
                lastLpY = lp.y
                lastLpFlags = lp.flags
                wm.updateViewLayout(view, lp)
            }
        }
    }

    private fun registerCameraCallback(context: Context) {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return
        runCatching {
            cm.registerAvailabilityCallback(object : CameraManager.AvailabilityCallback() {
                override fun onCameraUnavailable(cameraId: String) {
                    if (systemEvents && showCameraEvent && !isKeyguardShowing && !isBiometricScanning && !isBiometricDialogVisible && isDisplayInteractiveAndOn(context)) {
                        mainHandler.post {
                            showTransientSystemEvent("cam", "الكاميرا نشطة", "", "cam")
                        }
                    }
                }
            }, mainHandler)
        }
    }

    private fun registerDisplayListener(context: Context) {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager ?: return
        dm.registerDisplayListener(object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) {}
            override fun onDisplayRemoved(displayId: Int) {}
            override fun onDisplayChanged(displayId: Int) {
                if (displayId == Display.DEFAULT_DISPLAY) {
                    mainHandler.post { updateVisibility() }
                }
            }
        }, mainHandler)
    }

    private fun isDisplayInteractiveAndOn(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (pm?.isInteractive == false) return false
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        val state = dm?.getDisplay(Display.DEFAULT_DISPLAY)?.state ?: Display.STATE_ON
        return state != Display.STATE_OFF &&
            state != Display.STATE_DOZE &&
            state != Display.STATE_DOZE_SUSPEND
    }

    private fun showTransientSystemEvent(id: String, title: String, subtitle: String, iconType: String) {
        val view = pillView ?: return
        val durMs = systemEventSec * 1000L
        temporarilyHidden = false
        view.updateCard(NowBarCard.SystemEvent(id, title, subtitle, iconType))
        smartPeekUntilMs = SystemClock.elapsedRealtime() + durMs
        mainHandler.removeCallbacks(smartPeekClearRunnable)
        mainHandler.postDelayed({
            view.removeCard("sys_$id")
            updateVisibility()
        }, durMs + 100L)
        updateVisibility()
    }

    @Suppress("DEPRECATION")
    private fun isTopAppMatchingCard(ctx: Context, view: NowBarPillView): Boolean {
        if (!hideInFg) return false
        val cardPkg = view.getTopCardPackage() ?: return false
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
        val topPkg = runCatching { am.getRunningTasks(1)?.firstOrNull()?.topActivity?.packageName }.getOrNull()
        return topPkg == cardPkg
    }

    private fun triggerSmartPeek() {
        if (!isKeyguardShowing && showOnHome) {
            val durMs = eventHideSec * 1000L
            smartPeekUntilMs = SystemClock.elapsedRealtime() + durMs
            mainHandler.removeCallbacks(smartPeekClearRunnable)
            mainHandler.postDelayed(smartPeekClearRunnable, durMs + 100L)
            updateVisibility()
        }
    }

    private fun syncRomRuntimeState(ctx: Context, view: NowBarPillView) {
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
        isPowerSave = pm?.isPowerSaveMode ?: false
        view.setPowerSaveMode(isPowerSave)
        val animScale = runCatching {
            android.provider.Settings.Global.getFloat(
                ctx.contentResolver,
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
                1.0f
            )
        }.getOrDefault(1.0f)
        view.setRomAnimScale(animScale)
    }

    private fun updateVisibility() {
        val view = pillView ?: return
        val ctx = systemContext ?: view.context
        val km = ctx.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (km != null) {
            isKeyguardShowing = km.isKeyguardLocked
        }
        val isLandscape = view.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val displayOn = isDisplayInteractiveAndOn(ctx)
        val dm = ctx.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        val dispState = dm?.getDisplay(Display.DEFAULT_DISPLAY)?.state ?: Display.STATE_ON
        val isAodScreen = isKeyguardShowing && (
            isDozing || dozeAmount > 0.5f ||
                dispState == Display.STATE_DOZE || dispState == Display.STATE_DOZE_SUSPEND
            )
        val isAodOrOff = !displayOn || isAodScreen
        val romAodOn = runCatching {
            android.provider.Settings.Secure.getInt(ctx.contentResolver, "doze_always_on", 1) == 1
        }.getOrDefault(true)
        val allowAodPeek = aodPeek && romAodOn && isAodScreen && !isBouncerShowing && view.getCardCount() > 0 && !temporarilyHidden

        val hiddenForFg = !isKeyguardShowing && isTopAppMatchingCard(ctx, view)
        val hiddenForLockApp = isKeyguardShowing && (view.getTopCardPackage()?.let { hideLockApps.contains(it) } == true)
        val anyShadeOpen = isShadeExpanded || isQsExpanded || isShadeWinExpanded || statusBarState == 2
        val isRealLockScreen = isKeyguardShowing && !isAodOrOff && !isKeyguardOccluded && !isBouncerShowing && !hiddenForLockApp && !anyShadeOpen && !temporarilyHidden
        val isUnlockedStatusBar = !isKeyguardShowing && !isAodOrOff && !anyShadeOpen && !hiddenForFg && statusBarPill && view.hasStatusBarOngoingCard() && !temporarilyHidden
        val isSmartUnlocked = !isKeyguardShowing && !isAodOrOff && !anyShadeOpen && !hiddenForFg && (showOnHome || statusBarPill) && !temporarilyHidden &&
            (isCardExpanded || SystemClock.elapsedRealtime() < smartPeekUntilMs)

        val shouldShow = moduleEnabled && showCustomOverlay && !isLandscape &&
            (isRealLockScreen || allowAodPeek || isUnlockedStatusBar || isSmartUnlocked)
        lastShouldShow = shouldShow
        val isSmartPop = !isKeyguardShowing && SystemClock.elapsedRealtime() < smartPopUntilMs
        view.setAodMode(allowAodPeek && !isRealLockScreen)
        view.setMiniMode(!isKeyguardShowing && isUnlockedStatusBar && !isCardExpanded && !isSmartPop)

        val kscUnlocked = keyguardStateControllerRef?.let { ref ->
            runCatching { XposedHelpers.callMethod(ref, "canDismissLockScreen") as? Boolean }.getOrNull()
        } ?: false
        if (kscUnlocked) canSkipBouncer = true
        else if (!isKeyguardShowing) canSkipBouncer = false

        val romHidesPrivate = syncRomPrivacy && runCatching {
            android.provider.Settings.Secure.getInt(ctx.contentResolver, "lock_screen_allow_private_notifications", 1) == 0
        }.getOrDefault(false)
        val deviceActuallyLocked = (km?.isDeviceLocked ?: false) && !canSkipBouncer
        val privacyLocked = isKeyguardShowing && (hideLockContent || romHidesPrivate) && deviceActuallyLocked
        view.setPrivacyLocked(privacyLocked)
        updateCameraLockOverlay(isKeyguardShowing && deviceActuallyLocked, displayOn && !isAodScreen)
        mainHandler.removeCallbacks(lockPrivacyPollRunnable)
        if (privacyLocked && displayOn) {
            mainHandler.postDelayed(lockPrivacyPollRunnable, 800L)
        }

        applyWindowPosition()
        view.setAllowedVisible(shouldShow)
        if (!shouldShow) {
            view.closeReplyBox()
            view.collapse()
        }
    }

    private fun attachCameraLockOverlay(context: Context, wm: WindowManager) {
        if (cameraLockOverlay != null) return
        val density = context.resources.displayMetrics.density
        val iconView = AppleFaceIdView(context).apply {
            uiScale = (faceIdSizeDp / 24f).coerceIn(0.8f, 1.45f)
            pillColor = android.graphics.Color.BLACK
            accentColor = android.graphics.Color.parseColor("#34D17A")
            compactSquareMode = false
            showStatusText = faceIdShowLabel
            setState(AppleFaceIdView.State.LOCKED)
        }
        val root = android.widget.FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
            addView(iconView, android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL or Gravity.TOP
            ))
            visibility = View.GONE
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            2024,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (faceIdOffsetY * density).toInt()
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        runCatching {
            wm.addView(root, lp)
            cameraLockOverlay = root
            cameraLockIcon = iconView
            cameraStatusLabel = null
            cameraRingView = null
            cameraLockParams = lp
        }
    }

    private fun applyCameraOverlayAppearance() {
        val overlay = cameraLockOverlay ?: return
        val icon = cameraLockIcon ?: return
        val lp = cameraLockParams ?: return
        val wm = windowManager ?: return
        val density = overlay.resources.displayMetrics.density
        icon.uiScale = (faceIdSizeDp / 24f).coerceIn(0.8f, 1.45f)
        icon.showStatusText = faceIdShowLabel
        lp.y = (faceIdOffsetY * density).toInt()
        runCatching { wm.updateViewLayout(overlay, lp) }
    }

    private fun setCameraStatusLabel(text: String?) {
        val icon = cameraLockIcon ?: return
        icon.showStatusText = faceIdShowLabel
        icon.statusText = if (faceIdShowLabel && !text.isNullOrBlank()) text else null
    }

    private fun triggerCameraRingPulse(colorHex: String) {
        val ring = cameraRingView ?: return
        (ring.background as? android.graphics.drawable.GradientDrawable)?.setStroke(
            (3f * ring.resources.displayMetrics.density).toInt().coerceAtLeast(2),
            android.graphics.Color.parseColor(colorHex)
        )
        ring.animate().cancel()
        ring.scaleX = 0.70f
        ring.scaleY = 0.70f
        ring.alpha = 0.95f
        ring.animate()
            .scaleX(1.52f)
            .scaleY(1.52f)
            .alpha(0f)
            .setDuration(700L)
            .start()
    }

    private val hideCameraOverlayRunnable = Runnable {
        isShowingBiometricResult = false
        val ov = cameraLockOverlay
        if (ov != null && ov.visibility == View.VISIBLE) {
            ov.animate().cancel()
            ov.animate().alpha(0f).setDuration(180L).withEndAction {
                setCameraStatusLabel(null)
                ov.visibility = View.GONE
                ov.alpha = 1f
            }.start()
        } else {
            setCameraStatusLabel(null)
            ov?.visibility = View.GONE
        }
    }

    private fun onFaceUnlockStopped() {
        if (!isBiometricScanning || isShowingBiometricResult) return
        isBiometricScanning = false
        setCameraStatusLabel(null)
        if (isKeyguardShowing && !isBouncerShowing && !canSkipBouncer) {
            cameraLockIcon?.setState(AppleFaceIdView.State.LOCKED)
            cameraLockOverlay?.visibility = View.VISIBLE
        } else {
            cameraLockOverlay?.visibility = View.GONE
        }
    }

    private fun onFaceUnlockScanning() {
        val overlay = cameraLockOverlay ?: return
        val icon = cameraLockIcon ?: return
        if (!moduleEnabled || (lockIconMode != 0 && lockIconMode != 2)) return
        // Event-driven only: no artificial timeout; strictly follows ROM lockscreen or BiometricPrompt state
        if (!isKeyguardShowing && !isBiometricDialogVisible) return
        if (isBouncerShowing) return
        if (isShowingBiometricResult) return
        if (biometricDialogFailed && isBiometricDialogVisible) return
        if (SystemClock.elapsedRealtime() - lastBiometricFailMs < 500L) return
        isBiometricScanning = true
        mainHandler.removeCallbacks(hideCameraOverlayRunnable)
        overlay.animate().cancel()
        overlay.alpha = 1f
        overlay.visibility = View.VISIBLE
        setCameraStatusLabel("جاري التعرف...")
        icon.setState(AppleFaceIdView.State.SCANNING)
    }

    private fun onFaceUnlockResult(success: Boolean) {
        val overlay = cameraLockOverlay ?: return
        val icon = cameraLockIcon ?: return
        if (!moduleEnabled || (lockIconMode != 0 && lockIconMode != 2)) return
        if (success && isShowingBiometricResult) return
        isBiometricScanning = false
        isShowingBiometricResult = true
        mainHandler.removeCallbacks(hideCameraOverlayRunnable)
        overlay.animate().cancel()
        overlay.alpha = 1f
        overlay.visibility = View.VISIBLE
        if (success) {
            wasPrivacyLockedForCam = false
            lastFaceEvent = "result: SUCCESS"
            setCameraStatusLabel("تم الفتح")
            icon.setState(AppleFaceIdView.State.SUCCESS)
            triggerCameraRingPulse("#34D17A")
            if (faceIdHaptics) overlay.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            mainHandler.postDelayed(hideCameraOverlayRunnable, faceIdHideDs * 100L)
        } else {
            lastBiometricFailMs = SystemClock.elapsedRealtime()
            lastFaceEvent = "result: FAILURE"
            setCameraStatusLabel("فشل التعرف")
            icon.setState(AppleFaceIdView.State.FAILURE)
            triggerCameraRingPulse("#FF5A5F")
            if (faceIdHaptics) overlay.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            mainHandler.postDelayed({
                isShowingBiometricResult = false
                if (isKeyguardShowing && !isBiometricScanning) {
                    setCameraStatusLabel(null)
                    icon.setState(AppleFaceIdView.State.LOCKED)
                } else if (!isKeyguardShowing) {
                    setCameraStatusLabel(null)
                    overlay.visibility = View.GONE
                }
            }, 900L)
        }
    }

    private fun updateCameraLockOverlay(privacyLocked: Boolean, screenAwake: Boolean) {
        val overlay = cameraLockOverlay ?: return
        val icon = cameraLockIcon ?: return
        val showAtCamera = lockIconMode == 0 || lockIconMode == 2
        if (!showAtCamera || !moduleEnabled) {
            wasPrivacyLockedForCam = privacyLocked
            isShowingBiometricResult = false
            setCameraStatusLabel(null)
            overlay.visibility = View.GONE
            return
        }
        // If user switched to PIN bouncer, immediately clear any stuck scanning label
        if (isBouncerShowing && isBiometricScanning) {
            isBiometricScanning = false
            setCameraStatusLabel(null)
        }
        // Critical fix: NEVER let polling overwrite an active SCANNING/SUCCESS/FAILURE animation
        if (isBiometricScanning || isShowingBiometricResult) return

        mainHandler.removeCallbacks(hideCameraOverlayRunnable)
        if (privacyLocked && screenAwake && isKeyguardShowing && !isBouncerShowing) {
            wasPrivacyLockedForCam = true
            setCameraStatusLabel(null)
            overlay.visibility = View.VISIBLE
            icon.setState(AppleFaceIdView.State.LOCKED)
        } else if (isBouncerShowing) {
            setCameraStatusLabel(null)
            overlay.visibility = View.GONE
        } else if (wasPrivacyLockedForCam && !privacyLocked && screenAwake) {
            onFaceUnlockResult(success = true)
        } else if (!privacyLocked) {
            setCameraStatusLabel(null)
            overlay.visibility = View.GONE
        }
    }

    private fun playCameraFaceIdDemo(mode: String = "demo") {
        val overlay = cameraLockOverlay ?: return
        val icon = cameraLockIcon ?: return
        mainHandler.removeCallbacks(hideCameraOverlayRunnable)
        overlay.visibility = View.VISIBLE
        when (mode) {
            "scan" -> {
                setCameraStatusLabel("جاري الفحص...")
                icon.setState(AppleFaceIdView.State.SCANNING)
                mainHandler.postDelayed(hideCameraOverlayRunnable, 2200L)
            }
            "success" -> {
                setCameraStatusLabel("تم الفتح")
                icon.setState(AppleFaceIdView.State.SUCCESS)
                triggerCameraRingPulse("#34D17A")
                mainHandler.postDelayed(hideCameraOverlayRunnable, 1800L)
            }
            "failure" -> {
                setCameraStatusLabel("فشل التعرف")
                icon.setState(AppleFaceIdView.State.FAILURE)
                triggerCameraRingPulse("#FF5A5F")
                mainHandler.postDelayed(hideCameraOverlayRunnable, 1400L)
            }
            else -> {
                setCameraStatusLabel(null)
                icon.setState(AppleFaceIdView.State.LOCKED)
                mainHandler.postDelayed({
                    setCameraStatusLabel("جاري الفحص...")
                    icon.setState(AppleFaceIdView.State.SCANNING)
                }, 550L)
                mainHandler.postDelayed({
                    setCameraStatusLabel("تم الفتح")
                    icon.setState(AppleFaceIdView.State.SUCCESS)
                    triggerCameraRingPulse("#34D17A")
                }, 1650L)
                mainHandler.postDelayed({
                    setCameraStatusLabel("فشل التعرف")
                    icon.setState(AppleFaceIdView.State.FAILURE)
                    triggerCameraRingPulse("#FF5A5F")
                }, 2850L)
                mainHandler.postDelayed(hideCameraOverlayRunnable, 4100L)
            }
        }
    }
}
