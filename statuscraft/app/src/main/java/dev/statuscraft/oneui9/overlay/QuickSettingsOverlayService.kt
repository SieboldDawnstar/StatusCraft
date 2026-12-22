package dev.statuscraft.oneui9.overlay

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.Settings
import android.text.TextUtils
import android.util.Base64
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import dev.statuscraft.oneui9.MainActivity
import dev.statuscraft.oneui9.automation.TaskerDispatcher
import dev.statuscraft.oneui9.model.MediaPlayerConfig
import dev.statuscraft.oneui9.model.QuickTapActionsConfig
import dev.statuscraft.oneui9.model.QuickTapZone
import dev.statuscraft.oneui9.model.QuickTapZonePlanner
import dev.statuscraft.oneui9.model.StatusBarConfig
import dev.statuscraft.oneui9.render.LiveNotificationPill
import dev.statuscraft.oneui9.render.LivePillAction
import dev.statuscraft.oneui9.render.LivePillCategory
import dev.statuscraft.oneui9.render.QsHeaderClockRenderer
import dev.statuscraft.oneui9.render.SimulationState
import dev.statuscraft.oneui9.render.StatusBarRenderer
import java.io.File
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Accessibility overlay host (TYPE_ACCESSIBILITY_OVERLAY) that carries StatusCraft's
 * applied status bar icons above the One UI 9 Quick Settings & Notification panels
 * without requiring root, while automatically hiding over protected permission,
 * biometric, login, and fullscreen immersive screens.
 */
class QuickSettingsOverlayService : AccessibilityService() {

    companion object {
        private val PROTECTED_PACKAGES = setOf(
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "com.samsung.android.samsungpass",
            "com.samsung.android.samsungpassautofill",
            "com.android.credentialmanager"
        )

        private val PROTECTED_CLASS_KEYWORDS = listOf(
            "login",
            "signin",
            "sign_in",
            "authactivity",
            "oauth",
            "credential",
            "biometric",
            "passkey",
            "grantpermissions",
            "recaptcha",
            "customtab",
            "accountpicker",
            "challengeresponse"
        )

        private val ALWAYS_DARK_HEADER_PACKAGES = setOf(
            "com.sec.android.app.camera",
            "com.google.android.youtube",
            "com.netflix.mediaclient",
            "com.disney.disneyplus",
            "com.amazon.avod.thirdpartyclient",
            "com.spotify.music",
            "tv.twitch.android.app",
            "com.zhiliaoapp.musically"
        )

        private val AOD_PACKAGES = setOf(
            "com.samsung.android.app.aodservice",
            "com.samsung.android.app.clockpack"
        )

        private val CHARGING_SCREEN_PACKAGE_KEYWORDS = listOf(
            "ampereflow",
            "ampreflow",
            "trueamps",
            "charginganimation",
            "chargingshow",
            "batterycharginganimation",
            "chargeanimation"
        )

        private val SCREENSAVER_CLASS_KEYWORDS = listOf(
            "dream",
            "screensaver",
            "daydream",
            "chargingscreen",
            "chargeanimation",
            "charginganimation",
            "ambientdisplay",
            "aodactivity"
        )

        private val _activeFlow = MutableStateFlow(false)
        val activeFlow: StateFlow<Boolean> = _activeFlow

        private val _shadeExpandedFlow = MutableStateFlow(false)
        val shadeExpandedFlow: StateFlow<Boolean> = _shadeExpandedFlow

        val isActive: Boolean
            get() = _activeFlow.value

        val isShadeExpanded: Boolean
            get() = _shadeExpandedFlow.value

        @Volatile
        private var instanceRef: java.lang.ref.WeakReference<QuickSettingsOverlayService>? = null

        private val hostListeners = CopyOnWriteArraySet<() -> Unit>()

        fun addHostListener(listener: () -> Unit) {
            hostListeners.add(listener)
        }

        fun removeHostListener(listener: () -> Unit) {
            hostListeners.remove(listener)
        }

        fun expandNotificationsShade(): Boolean {
            return try {
                instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS) == true
            } catch (_: Throwable) {
                false
            }
        }

        fun expandQuickSettingsShade(): Boolean {
            return try {
                instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS) == true
            } catch (_: Throwable) {
                false
            }
        }

        fun lockScreenNow(): Boolean {
            return try {
                instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) == true
            } catch (_: Throwable) {
                false
            }
        }

        fun takeScreenshotNow(): Boolean {
            return try {
                instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT) == true
            } catch (_: Throwable) {
                false
            }
        }

        fun executeQuickTapAction(actionId: String, customAppPackage: String = ""): Boolean {
            val svc = instanceRef?.get() ?: return false
            svc.mainHandler.post {
                svc.executeQuickTapActionInternal(actionId, customAppPackage)
            }
            return true
        }

        fun toggleFloatingMediaCard(allowDemoPreview: Boolean = false): Boolean {
            val svc = instanceRef?.get() ?: return false
            svc.mainHandler.post {
                svc.handleToggleMediaCard(allowDemoPreview = allowDemoPreview)
            }
            return true
        }

        fun dismissFloatingMediaCard() {
            val svc = instanceRef?.get() ?: return
            svc.mainHandler.post {
                svc.dismissMediaCard(animated = true)
            }
        }

        fun toggleFloatingLiveActivityCard(): Boolean {
            val svc = instanceRef?.get() ?: return false
            svc.mainHandler.post {
                svc.handleToggleLiveActivityCard()
            }
            return true
        }

        fun dismissFloatingLiveActivityCard() {
            val svc = instanceRef?.get() ?: return
            svc.mainHandler.post {
                svc.dismissLiveActivityCard(animated = true)
            }
        }

        fun showTestDynamicIslandAlert(): Boolean {
            val svc = instanceRef?.get() ?: return false
            svc.mainHandler.post {
                val cfg = OverlayRenderBus.snapshot.config.dynamicIsland
                val demo = StatusCraftNotificationListener.buildTestIslandAlert(svc)
                svc.showDynamicIslandAlert(demo, cfg, forceShow = true)
            }
            return true
        }

        fun showTestDynamicIslandSystemEvent(eventType: String): Boolean {
            val svc = instanceRef?.get() ?: return false
            svc.mainHandler.post {
                val cfg = OverlayRenderBus.snapshot.config.dynamicIsland
                val demo = StatusCraftNotificationListener.buildTestSystemEvent(svc, eventType)
                svc.showDynamicIslandAlert(demo, cfg, forceShow = true)
            }
            return true
        }

        fun dismissDynamicIslandAlert() {
            val svc = instanceRef?.get() ?: return
            svc.mainHandler.post {
                svc.islandAlertQueue.clear()
                svc.dismissDynamicIslandAlert(animated = true)
            }
        }

        private fun notifyHostListeners() {
            hostListeners.forEach { it() }
        }
    }

    private lateinit var windowManager: WindowManager
    private var overlayView: QsStatusBarView? = null
    private var windowParams: WindowManager.LayoutParams? = null
    private var lockBackdropView: LockScreenBackdropView? = null
    private var lockBackdropParams: WindowManager.LayoutParams? = null
    private var qsHeaderBannerView: QsHeaderBannerView? = null
    private var qsHeaderBannerParams: WindowManager.LayoutParams? = null
    private var qsHeaderBannerShown: Boolean = false
    private var qsBannerAnimatingIn: Boolean = false
    private var qsPanelModeActive: Boolean = true
    private var lastBannerRenderSig: Int = 0
    private var qsClockSecondTickerActive: Boolean = false
    private var lockLeftView: LockScreenLeftOverlayView? = null
    private var lockLeftParams: WindowManager.LayoutParams? = null
    private var lockCenterClockView: LockScreenCenterClockView? = null
    private var lockCenterClockParams: WindowManager.LayoutParams? = null
    private var pillHitboxView: LivePillTouchView? = null
    private var pillHitboxParams: WindowManager.LayoutParams? = null
    private val quickTapZoneViews = LinkedHashMap<QuickTapZone, StatusBarQuickTapView>()
    private val quickTapZoneParams = LinkedHashMap<QuickTapZone, WindowManager.LayoutParams>()
    private var detectedNativePillBoundsPx: Pair<Int, Int>? = null
    private var lastNativePillProbeElapsedMs: Long = 0L
    private var torchCameraId: String? = null
    @Volatile
    private var torchEnabled: Boolean = false
    private var torchCallbackRegistered: Boolean = false
    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (torchCameraId == null || cameraId == torchCameraId) {
                torchCameraId = cameraId
                torchEnabled = enabled
                OverlayRenderBus.setFlashlightActive(enabled)
                mainHandler.post { restoreCompactIslandIfApplicable() }
            }
        }
    }
    private var mediaCardView: OneUiMediaCardView? = null
    private var mediaCardDialog: FloatingGlassOverlayDialog? = null
    private var mediaCardParams: WindowManager.LayoutParams? = null
    private var mediaCardDismissing: Boolean = false
    private var mediaCardShowingDemo: Boolean = false
    private var lastMediaCardOutsideDismissElapsedMs: Long = 0L
    private var liveCardView: FloatingLivePillCardView? = null
    private var liveCardDialog: FloatingGlassOverlayDialog? = null
    private var liveCardParams: WindowManager.LayoutParams? = null
    private var liveCardDismissing: Boolean = false
    private var lastLiveCardOutsideDismissElapsedMs: Long = 0L
    private var pendingStackFlipSwitch: Boolean = false
    private var islandAlertView: DynamicIslandAlertView? = null
    private var islandAlertDialog: FloatingGlassOverlayDialog? = null
    private var islandAlertParams: WindowManager.LayoutParams? = null
    private var islandAlertDismissing: Boolean = false
    private var islandAlertCurrent: IslandAlertEvent? = null
    private val islandAlertQueue = ArrayDeque<IslandAlertEvent>()
    private var islandLiveView: DynamicIslandLiveView? = null
    private var islandLiveParams: WindowManager.LayoutParams? = null
    private var islandLiveTickerActive: Boolean = false
    private var islandLiveDismissing: Boolean = false
    private var lastForegroundIsChargingOrDreamWindow: Boolean = false
    private var lastForegroundAppPkg: String? = null
    private var wasKeyguardLocked: Boolean = false
    private var lastLocalUnlockElapsedMs: Long = 0L
    private var bannerDecodeExecutor: ExecutorService? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private val qsClockSecondTickRunnable: Runnable = object : Runnable {
        override fun run() {
            val view = qsHeaderBannerView
            val snap = OverlayRenderBus.snapshot
            val hc = snap.config.quickSettings.headerBanner.headerClock
            if (!qsHeaderBannerShown || view == null || !QsHeaderClockRenderer.needsSecondTicker(hc)) {
                qsClockSecondTickerActive = false
                return
            }
            view.invalidate()
            val delayMs = (1000L - (System.currentTimeMillis() % 1000L)).coerceIn(80L, 1000L)
            mainHandler.postDelayed(this, delayMs)
        }
    }

    private fun startQsClockSecondTicker() {
        if (qsClockSecondTickerActive) return
        qsClockSecondTickerActive = true
        mainHandler.removeCallbacks(qsClockSecondTickRunnable)
        val delayMs = (1000L - (System.currentTimeMillis() % 1000L)).coerceIn(80L, 1000L)
        mainHandler.postDelayed(qsClockSecondTickRunnable, delayMs)
    }

    private fun stopQsClockSecondTicker() {
        if (!qsClockSecondTickerActive) return
        qsClockSecondTickerActive = false
        mainHandler.removeCallbacks(qsClockSecondTickRunnable)
    }

    private fun getOrCreateBannerDecodeExecutor(): ExecutorService {
        val current = bannerDecodeExecutor
        if (current != null && !current.isShutdown) return current
        return Executors.newSingleThreadExecutor().also { bannerDecodeExecutor = it }
    }

    private fun refreshUnlockTransitionTracker(isKeyguardLockedNow: Boolean) {
        if (isKeyguardLockedNow) {
            wasKeyguardLocked = true
        } else if (wasKeyguardLocked) {
            wasKeyguardLocked = false
            lastLocalUnlockElapsedMs = android.os.SystemClock.elapsedRealtime()
        }
    }

    private fun isWithinPostUnlockSettleWindow(): Boolean {
        val lastUnlock = maxOf(OverlayRenderBus.lastUnlockElapsedMs, lastLocalUnlockElapsedMs)
        if (lastUnlock <= 0L) return false
        val elapsed = android.os.SystemClock.elapsedRealtime() - lastUnlock
        return elapsed in 0L..750L
    }

    private var cachedPowerManager: PowerManager? = null
    private var cachedDisplayManager: DisplayManager? = null
    private var cachedKeyguardManager: KeyguardManager? = null
    private var lastActiveAppWindowId: Int = -1
    private val qsShadeVerifyStepDelaysMs = longArrayOf(45L, 65L, 100L, 140L, 200L)
    private var qsShadeVerifyStep = 0

    private val qsShadeVerifyRunnable: Runnable = object : Runnable {
        override fun run() {
            if (!_shadeExpandedFlow.value || OverlayRenderBus.screenOffOrDoze) {
                mainHandler.removeCallbacks(this)
                return
            }
            val cfg = OverlayRenderBus.snapshot.config
            if (!cfg.quickSettings.headerBanner.enabled &&
                !cfg.quickSettings.pixelCompat &&
                !cfg.quickSettings.maskBackdrop
            ) return
            val stillExpanded = if (OverlayRenderBus.lockScreenActive || isSystemKeyguardLocked()) {
                false
            } else {
                detectShadeFromInteractiveWindows() ?: _shadeExpandedFlow.value
            }
            if (!stillExpanded && _shadeExpandedFlow.value) {
                mainHandler.removeCallbacks(this)
                _shadeExpandedFlow.value = false
                syncOverlay(layoutChanged = true)
                OverlayRenderBus.notifyPixelWindowTransition()
                return
            }
            val nextStep = qsShadeVerifyStep + 1
            if (nextStep < qsShadeVerifyStepDelaysMs.size && _shadeExpandedFlow.value) {
                qsShadeVerifyStep = nextStep
                mainHandler.postDelayed(this, qsShadeVerifyStepDelaysMs[nextStep])
            }
        }
    }

    private val mediaAutoDismissRunnable = Runnable {
        dismissMediaCard(animated = true)
    }

    private val liveCardAutoDismissRunnable = Runnable {
        dismissLiveActivityCard(animated = true)
    }

    private val liveCardChronoTicker = object : Runnable {
        override fun run() {
            val card = liveCardView ?: return
            val pill = StatusCraftNotificationListener.activeLivePill
            if (pill == null) {
                dismissLiveActivityCard(animated = false)
                return
            }
            card.refreshChrono(pill)
            if (pill.chronometerBaseMs > 0L) {
                mainHandler.postDelayed(this, 1000L)
            }
        }
    }

    private val mediaProgressTicker = object : Runnable {
        override fun run() {
            val card = mediaCardView ?: return
            val snap = StatusCraftNotificationListener.activeMediaSnapshot
            if (snap == null) {
                if (!mediaCardShowingDemo) {
                    dismissMediaCard(animated = false)
                }
                return
            }
            val mp = OverlayRenderBus.snapshot.config.mediaPlayer
            card.refreshProgress(snap, mp)
            if (snap.isPlaying && snap.durationMs > 0L && mp.showProgressBar) {
                mainHandler.postDelayed(this, 500L)
            }
        }
    }

    private val mediaListener: () -> Unit = {
        mainHandler.post {
            val mp = OverlayRenderBus.snapshot.config.mediaPlayer
            val oneUi95Style = OverlayRenderBus.snapshot.config.dynamicIsland.compactLiveStyle == "oneui95_now_island"
            val openMediaCard = mediaCardView
            if (openMediaCard != null && !mediaCardDismissing) {
                val useFlip = pendingStackFlipSwitch
                if (useFlip) {
                    pendingStackFlipSwitch = false
                    val activePill = StatusCraftNotificationListener.activeLivePill
                    if (activePill != null && !activePill.isMedia) {
                        mediaCardDismissing = true
                        openMediaCard.playStackFlipExitAnimation {
                            detachMediaCardImmediate()
                            val latestSnap = OverlayRenderBus.snapshot
                            val latestPill = StatusCraftNotificationListener.activeLivePill
                            if (
                                latestSnap.running &&
                                !_shadeExpandedFlow.value &&
                                !isDisplayOffOrDozeNow() &&
                                latestPill != null &&
                                !latestPill.isMedia
                            ) {
                                showLiveActivityCard(latestPill, latestSnap.config.mediaPlayer, fromStackFlip = true)
                            } else {
                                restoreCompactIslandIfApplicable()
                            }
                        }
                    } else {
                        val snap = StatusCraftNotificationListener.activeMediaSnapshot
                        if (snap != null) {
                            mediaCardShowingDemo = false
                            openMediaCard.bindSnapshot(snap, mp)
                            syncMediaProgressTicker(snap, mp)
                        }
                    }
                } else {
                    val snap = StatusCraftNotificationListener.activeMediaSnapshot
                    if (snap == null) {
                        if (!mediaCardShowingDemo) {
                            dismissMediaCard(animated = true)
                        }
                    } else {
                        mediaCardShowingDemo = false
                        openMediaCard.bindSnapshot(snap, mp)
                        syncMediaProgressTicker(snap, mp)
                    }
                }
            }
            val openLiveCard = liveCardView
            if (openLiveCard != null && !liveCardDismissing) {
                val useFlip = pendingStackFlipSwitch
                pendingStackFlipSwitch = false
                val pill = StatusCraftNotificationListener.activeLivePill
                val mediaSnap = if (pill != null && pill.isMedia && mp.enabled) {
                    StatusCraftNotificationListener.activeMediaSnapshot
                } else {
                    null
                }
                if (pill == null) {
                    dismissLiveActivityCard(animated = true)
                } else if (mediaSnap != null) {
                    if (useFlip) {
                        liveCardDismissing = true
                        openLiveCard.playStackFlipExitAnimation {
                            detachLiveActivityCardImmediate()
                            val latestSnap = OverlayRenderBus.snapshot
                            val latestMedia = StatusCraftNotificationListener.activeMediaSnapshot
                            val latestMp = latestSnap.config.mediaPlayer
                            if (
                                latestSnap.running &&
                                !_shadeExpandedFlow.value &&
                                !isDisplayOffOrDozeNow() &&
                                latestMp.enabled &&
                                latestMedia != null
                            ) {
                                mediaCardShowingDemo = false
                                showMediaCard(latestMedia, latestMp, fromStackFlip = true)
                            } else {
                                restoreCompactIslandIfApplicable()
                            }
                        }
                    } else {
                        detachLiveActivityCardImmediate()
                        mediaCardShowingDemo = false
                        showMediaCard(mediaSnap, mp)
                    }
                } else {
                    openLiveCard.bindPill(pill, mp, oneUi95Style = oneUi95Style)
                    if (useFlip) {
                        openLiveCard.playInPlaceStackSwapAnimation()
                    }
                    syncLiveCardChronoTicker(pill)
                }
            }
            val snapNow = OverlayRenderBus.snapshot
            if (snapNow.running) {
                val isLocked = OverlayRenderBus.lockScreenActive
                val isKeyguardNow = isLocked || isSystemKeyguardLocked()
                val contextHidden = shouldHideOverlayByContext(snapNow.config)
                if (snapNow.config.quickTapActions.enabled) {
                    if (snapNow.config.quickTapActions.avoidNativeNowBarPill &&
                        !isKeyguardNow &&
                        !contextHidden &&
                        !_shadeExpandedFlow.value
                    ) {
                        refreshNativeNowBarPillBounds(force = false)
                    }
                    syncQuickTapStrip(snapNow, contextHidden, isKeyguardNow)
                }
                syncLivePillHitbox(snapNow, contextHidden || isLocked)
                syncDynamicIslandLivePill(snapNow, contextHidden, isKeyguardNow)
            }
        }
    }

    private val busListener: (Boolean) -> Unit = { layoutChanged ->
        mainHandler.post {
            syncOverlay(layoutChanged)
        }
    }

    private val chargePhaseListener: () -> Unit = {
        overlayView?.postInvalidate()
        if (OverlayRenderBus.snapshot.config.topBatteryBar.enabled) {
            lockBackdropView?.postInvalidate()
        }
    }

    private val livePillFrameListener: () -> Unit = {
        lockLeftView?.postInvalidate()
    }

    private val islandAutoHideRunnable = Runnable {
        if (islandAlertView?.isReplyModeActive() == true) return@Runnable
        advanceOrDismissDynamicIslandAlert(animated = true)
    }

    private val islandLiveTickerRunnable: Runnable = object : Runnable {
        override fun run() {
            val v = islandLiveView
            if (v == null || !v.needsLiveTicker() || OverlayRenderBus.screenOffOrDoze) {
                islandLiveTickerActive = false
                return
            }
            if (v.tickLiveAnimation()) {
                updateDynamicIslandLiveWindowPosition(v)
            }
            val p = StatusCraftNotificationListener.activeLivePill
            val delay = when {
                p != null && p.isMedia && p.isPlayingMedia -> 190L
                p != null && p.chronometerBaseMs > 0L -> (1000L - (System.currentTimeMillis() % 1000L)).coerceIn(80L, 1000L)
                else -> 500L
            }
            mainHandler.postDelayed(this, delay)
        }
    }

    private val islandAlertListener: (IslandAlertEvent) -> Unit = { alert ->
        mainHandler.post {
            val snap = OverlayRenderBus.snapshot
            val di = snap.config.dynamicIsland
            if (snap.running && di.enabled) {
                showDynamicIslandAlert(alert, di, forceShow = false)
            }
        }
    }

    private val islandDismissListener: (String) -> Unit = { removedKey ->
        mainHandler.post {
            if (islandAlertQueue.isNotEmpty()) {
                islandAlertQueue.removeAll { it.key == removedKey }
                islandAlertView?.setQueuedCount(islandAlertQueue.size)
            }
            if (islandAlertView?.currentAlertKey() == removedKey) {
                advanceOrDismissDynamicIslandAlert(animated = true)
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = java.lang.ref.WeakReference(this)
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        cachedPowerManager = getSystemService(POWER_SERVICE) as? PowerManager
        cachedDisplayManager = getSystemService(DISPLAY_SERVICE) as? DisplayManager
        cachedKeyguardManager = getSystemService(KEYGUARD_SERVICE) as? KeyguardManager
        _activeFlow.value = true
        OverlayRenderBus.setProtectedWindowActive(false)
        OverlayRenderBus.setFullscreenActive(false)
        OverlayRenderBus.setLightStatusBarApp(null)
        OverlayRenderBus.setForegroundAppPackage(resolveActiveForegroundAppPackage(null))
        OverlayRenderBus.addListener(busListener)
        OverlayRenderBus.addChargePhaseListener(chargePhaseListener)
        OverlayRenderBus.addLivePillFrameListener(livePillFrameListener)
        StatusCraftNotificationListener.addListener(mediaListener)
        StatusCraftNotificationListener.addIslandAlertListener(islandAlertListener)
        StatusCraftNotificationListener.addIslandDismissListener(islandDismissListener)
        registerTorchStateCallback()
        notifyHostListeners()
        mainHandler.post {
            syncOverlay(layoutChanged = true)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (!OverlayRenderBus.snapshot.running) {
            if (_shadeExpandedFlow.value) {
                _shadeExpandedFlow.value = false
                syncOverlay(layoutChanged = true)
            }
            return
        }
        val pkg = event.packageName?.toString()
        val cls = event.className?.toString()

        // Skip background window churn while the display is off/dozing (including null-pkg TYPE_WINDOWS_CHANGED), while still allowing AOD packages through.
        val displayOffNow = isDisplayOffOrDozeNow()
        if (OverlayRenderBus.screenOffOrDoze) {
            if (!displayOffNow) {
                OverlayRenderBus.setScreenOffOrDoze(false)
            } else if (pkg == null || !AOD_PACKAGES.contains(pkg)) {
                return
            }
        }
        val sysKeyguardLocked = isSystemKeyguardLocked()
        if (OverlayRenderBus.lockScreenActive && !sysKeyguardLocked) {
            OverlayRenderBus.setLockScreenActive(false, recordUnlockTimestamp = false)
            if (!displayOffNow) {
                OverlayRenderBus.setAodWindowActive(false)
            }
        }

        if (pkg == packageName) {
            OverlayRenderBus.setProtectedWindowActive(false)
            if (!displayOffNow) {
                OverlayRenderBus.setAodWindowActive(false)
            }
            OverlayRenderBus.setLightStatusBarApp(null)
        } else if (pkg != null) {
            if (AOD_PACKAGES.contains(pkg)) {
                if (displayOffNow || sysKeyguardLocked) {
                    OverlayRenderBus.setAodWindowActive(true)
                } else {
                    OverlayRenderBus.setAodWindowActive(false)
                }
            } else if (pkg != "com.android.systemui") {
                if (!displayOffNow) {
                    OverlayRenderBus.setAodWindowActive(false)
                }
                val isProtected = isProtectedAuthOrPermissionWindow(pkg, cls)
                OverlayRenderBus.setProtectedWindowActive(isProtected)
                lastForegroundIsChargingOrDreamWindow = isScreensaverOrChargingScreenWindow(pkg, cls)
                if (ALWAYS_DARK_HEADER_PACKAGES.contains(pkg)) {
                    OverlayRenderBus.setLightStatusBarApp(false)
                } else {
                    OverlayRenderBus.setLightStatusBarApp(null)
                }
                if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && pkg != lastForegroundAppPkg) {
                    lastForegroundAppPkg = pkg
                    OverlayRenderBus.notifyPixelWindowTransition()
                }
            }
        }

        // Snapshot interactive windows lazily at most once per event across shade, foreground app, and fullscreen checks.
        var windowsQueried = false
        var cachedWindowsSnapshot: List<AccessibilityWindowInfo>? = null
        val getEventWindows: () -> List<AccessibilityWindowInfo>? = {
            if (!windowsQueried) {
                windowsQueried = true
                cachedWindowsSnapshot = try {
                    windows
                } catch (_: Throwable) {
                    null
                }
            }
            cachedWindowsSnapshot
        }

        val prevPanelMode = qsPanelModeActive
        val prevExpanded = _shadeExpandedFlow.value
        val nextExpanded = detectQuickSettingsOrShadeExpanded(event, getEventWindows)
        if (nextExpanded != prevExpanded) {
            _shadeExpandedFlow.value = nextExpanded
            // Run synchronously on the AccessibilityService main thread (zero extra handler frame hop)
            syncOverlay(layoutChanged = true)
            if (prevExpanded && !nextExpanded) {
                OverlayRenderBus.notifyPixelWindowTransition()
            }
        } else if (nextExpanded && qsPanelModeActive != prevPanelMode) {
            val hb = OverlayRenderBus.snapshot.config.quickSettings.headerBanner
            if (hb.enabled && hb.preserveActionButtons) {
                qsHeaderBannerView?.animateCutoutWidthDp(resolveEffectiveCutoutWidthDp(hb))
            }
        }
        val hbOrPixelActive = OverlayRenderBus.snapshot.config.quickSettings.let {
            it.headerBanner.enabled || it.pixelCompat || it.maskBackdrop
        }
        qsShadeVerifyStep = 0
        mainHandler.removeCallbacks(qsShadeVerifyRunnable)
        if (hbOrPixelActive && _shadeExpandedFlow.value && !OverlayRenderBus.screenOffOrDoze) {
            mainHandler.postDelayed(qsShadeVerifyRunnable, qsShadeVerifyStepDelaysMs[0])
        }
        val shouldResolveFg = if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            true
        } else if (!nextExpanded) {
            val winId = getEventWindows()?.firstOrNull {
                it.type == AccessibilityWindowInfo.TYPE_APPLICATION && (it.isFocused || it.isActive)
            }?.id ?: -1
            if (winId != -1 && winId != lastActiveAppWindowId) {
                lastActiveAppWindowId = winId
                true
            } else {
                false
            }
        } else {
            false
        }
        if (shouldResolveFg) {
            val activeFgPkg = resolveActiveForegroundAppPackage(event, getEventWindows)
            if (!activeFgPkg.isNullOrBlank()) {
                OverlayRenderBus.setForegroundAppPackage(activeFgPkg)
            }
        }
        val fullscreen = if (nextExpanded) {
            false
        } else {
            lastForegroundIsChargingOrDreamWindow || detectFullscreenImmersiveState(getEventWindows)
        }
        OverlayRenderBus.setAccessibilityFullscreenActive(fullscreen)

        if (!nextExpanded && !fullscreen && pkg == "com.android.systemui") {
            val snapNow = OverlayRenderBus.snapshot
            val qtNow = snapNow.config.quickTapActions
            if (snapNow.running && qtNow.enabled && qtNow.avoidNativeNowBarPill) {
                val boundsChanged = refreshNativeNowBarPillBounds(
                    force = false,
                    cachedWindowsProvider = getEventWindows
                )
                if (boundsChanged) {
                    val isLocked = OverlayRenderBus.lockScreenActive
                    val isKeyguardNow = isLocked || isSystemKeyguardLocked()
                    val contextHidden = shouldHideOverlayByContext(snapNow.config)
                    syncQuickTapStrip(snapNow, contextHidden, isKeyguardNow)
                    syncLivePillHitbox(snapNow, contextHidden || isLocked)
                }
            }
        }
    }

    private fun resolveActiveForegroundAppPackage(
        event: AccessibilityEvent?,
        cachedWindowsProvider: (() -> List<AccessibilityWindowInfo>?)? = null
    ): String? {
        val currentWindows = if (cachedWindowsProvider != null) {
            cachedWindowsProvider()
        } else {
            try {
                windows
            } catch (_: Throwable) {
                null
            }
        }
        if (!currentWindows.isNullOrEmpty()) {
            // Rank TYPE_APPLICATION windows by focus/active/layer first so we only invoke win.root IPC on the top candidate.
            val appWindows = ArrayList<Pair<Int, AccessibilityWindowInfo>>(currentWindows.size)
            for (win in currentWindows) {
                if (win.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
                val score = (if (win.isActive) 10_000 else 0) + (if (win.isFocused) 5_000 else 0) + win.layer
                appWindows.add(score to win)
            }
            if (appWindows.size > 1) {
                appWindows.sortByDescending { it.first }
            }
            for ((_, win) in appWindows) {
                val winPkg = try {
                    win.root?.packageName?.toString()?.trim()
                } catch (_: Throwable) {
                    null
                }
                if (winPkg.isNullOrBlank()) continue
                if (winPkg == "com.android.systemui" || AOD_PACKAGES.contains(winPkg)) continue
                return winPkg
            }
        }
        if (event != null && event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val eventPkg = event.packageName?.toString()?.trim()
            if (!eventPkg.isNullOrBlank() &&
                eventPkg != "com.android.systemui" &&
                !AOD_PACKAGES.contains(eventPkg)
            ) {
                val lower = eventPkg.lowercase(Locale.US)
                val looksLikeIme = lower.contains("inputmethod") ||
                    lower.contains("honeyboard") ||
                    lower.contains("swiftkey") ||
                    lower.contains("gboard")
                if (!looksLikeIme) return eventPkg
            }
        }
        return null
    }

    private fun isScreensaverOrChargingScreenWindow(pkg: String, className: String?): Boolean {
        val lowerPkg = pkg.lowercase(Locale.US)
        val lowerCls = className?.lowercase(Locale.US).orEmpty()
        if (lowerPkg.startsWith("com.android.dreams")) return true
        if (SCREENSAVER_CLASS_KEYWORDS.any { lowerCls.contains(it) }) return true
        if (CHARGING_SCREEN_PACKAGE_KEYWORDS.any { lowerPkg.contains(it) }) {
            // Hide inside charging-screen apps (e.g. AmpereFlow) when charging or showing their display/overlay screen
            val isChargingNow = OverlayRenderBus.snapshot.sim.isCharging
            val looksLikeSettings = lowerCls.contains("setting") || lowerCls.contains("pref")
            if (isChargingNow || !looksLikeSettings) {
                return true
            }
        }
        return false
    }

    private fun detectFullscreenImmersiveState(
        cachedWindowsProvider: (() -> List<AccessibilityWindowInfo>?)? = null
    ): Boolean {
        val currentWindows = if (cachedWindowsProvider != null) {
            cachedWindowsProvider()
        } else {
            try {
                windows
            } catch (_: Throwable) {
                null
            }
        } ?: return false
        if (currentWindows.isEmpty()) return false

        val displayBounds = windowManager.currentWindowMetrics.bounds
        val displayH = displayBounds.height()
        val displayW = displayBounds.width()
        val maxStatusBarBottom = maxOf(dp(96), resolveStatusBarHeightPx() + dp(24))
        val rect = Rect()
        var sawAnySystemWindow = false
        var hasTopSystemStatusBar = false
        var hasFullHeightApp = false

        for (win in currentWindows) {
            try {
                win.getBoundsInScreen(rect)
                when (win.type) {
                    AccessibilityWindowInfo.TYPE_SYSTEM -> {
                        sawAnySystemWindow = true
                        val title = win.title?.toString()?.lowercase(Locale.US).orEmpty()
                        if (title.contains("shade") ||
                            title.contains("quick settings") ||
                            title.contains("quicksettings") ||
                            title.contains("notification")
                        ) {
                            return false
                        }
                        if (title.contains("edge") ||
                            title.contains("cocktail") ||
                            title.contains("onehand") ||
                            title.contains("cutout") ||
                            title.contains("overlay") ||
                            title.contains("screen decor") ||
                            title.contains("screendecor")
                        ) {
                            continue
                        }
                        if (rect.top <= dp(4) && rect.bottom in dp(16)..maxStatusBarBottom && rect.width() >= displayW - dp(16)) {
                            hasTopSystemStatusBar = true
                        }
                    }
                    AccessibilityWindowInfo.TYPE_APPLICATION -> {
                        if (rect.top <= dp(2) && rect.bottom >= displayH - dp(24) && rect.width() >= displayW - dp(8)) {
                            hasFullHeightApp = true
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }
        return sawAnySystemWindow && hasFullHeightApp && !hasTopSystemStatusBar
    }

    override fun onInterrupt() {
        // No-op: passive overlay host
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        mainHandler.post {
            dismissMediaCard(animated = false)
            dismissLiveActivityCard(animated = false)
            syncOverlay(layoutChanged = true)
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        teardown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        teardown()
        super.onDestroy()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL && !qsHeaderBannerShown) {
            qsHeaderBannerView?.clearCachedBitmapForTrim()
            cachedDemoArtwork = null
        }
    }

    private fun teardown() {
        instanceRef = null
        mainHandler.removeCallbacksAndMessages(null)
        OverlayRenderBus.removeListener(busListener)
        OverlayRenderBus.removeChargePhaseListener(chargePhaseListener)
        OverlayRenderBus.removeLivePillFrameListener(livePillFrameListener)
        StatusCraftNotificationListener.removeListener(mediaListener)
        StatusCraftNotificationListener.removeIslandAlertListener(islandAlertListener)
        StatusCraftNotificationListener.removeIslandDismissListener(islandDismissListener)
        OverlayRenderBus.setProtectedWindowActive(false)
        OverlayRenderBus.setAccessibilityFullscreenActive(false)
        OverlayRenderBus.setAodWindowActive(false)
        OverlayRenderBus.setLightStatusBarApp(null)
        OverlayRenderBus.setForegroundAppPackage(null)
        lastForegroundIsChargingOrDreamWindow = false
        lastForegroundAppPkg = null
        islandAlertQueue.clear()
        cachedDemoArtwork = null
        detachMediaCardImmediate()
        detachLiveActivityCardImmediate()
        detachDynamicIslandAlertImmediate()
        detachDynamicIslandLivePillImmediate()
        detachQsHeaderBannerView()
        detachLockBackdropView()
        detachLockLeftView()
        detachLockCenterClockView()
        detachOverlayView()
        detachQuickTapStrip()
        detachLivePillHitbox()
        unregisterTorchStateCallback()
        try {
            bannerDecodeExecutor?.shutdownNow()
        } catch (_: Throwable) {
        }
        bannerDecodeExecutor = null
        wasKeyguardLocked = false
        lastLocalUnlockElapsedMs = 0L
        _shadeExpandedFlow.value = false
        _activeFlow.value = false
        notifyHostListeners()
    }

    private fun isDisplayOffOrDozeNow(): Boolean {
        val pm = cachedPowerManager ?: (getSystemService(POWER_SERVICE) as? PowerManager)?.also {
            cachedPowerManager = it
        }
        if (pm != null && !pm.isInteractive) return true
        val state = try {
            val dm = cachedDisplayManager ?: (getSystemService(DISPLAY_SERVICE) as? DisplayManager)?.also {
                cachedDisplayManager = it
            }
            dm?.getDisplay(Display.DEFAULT_DISPLAY)?.state
        } catch (_: Throwable) {
            null
        }
        return state == Display.STATE_OFF ||
            state == Display.STATE_DOZE ||
            state == Display.STATE_DOZE_SUSPEND ||
            state == Display.STATE_ON_SUSPEND
    }

    private fun shouldHideOverlayByContext(cfg: StatusBarConfig): Boolean {
        val behavior = cfg.overlayBehavior
        if (OverlayRenderBus.protectedWindowActive) return true
        val screenInactiveOrDoze = OverlayRenderBus.screenOffOrDoze ||
            OverlayRenderBus.aodWindowActive ||
            isDisplayOffOrDozeNow()
        if (screenInactiveOrDoze &&
            (cfg.lockScreen.hideOnAlwaysOnDisplay || cfg.isLockScreenFullyHidden())
        ) {
            return true
        }
        if (OverlayRenderBus.dreamingActive &&
            (behavior.hideInFullscreen || cfg.lockScreen.hideOnAlwaysOnDisplay)
        ) {
            return true
        }
        if (!_shadeExpandedFlow.value && behavior.hideInFullscreen && OverlayRenderBus.fullscreenActive) {
            return true
        }
        val fgPkg = OverlayRenderBus.foregroundAppPackage
        if (!_shadeExpandedFlow.value &&
            !fgPkg.isNullOrBlank() &&
            behavior.excludedAppPackages.isNotEmpty() &&
            behavior.excludedAppPackages.any { it.equals(fgPkg, ignoreCase = true) }
        ) {
            return true
        }
        if (behavior.hideInLandscape &&
            resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        ) {
            return true
        }
        val isLockedNow = OverlayRenderBus.lockScreenActive || isSystemKeyguardLocked()
        if (isLockedNow && cfg.isLockScreenFullyHidden()) {
            return true
        }
        return false
    }

    private fun syncOverlay(layoutChanged: Boolean) {
        val snap = OverlayRenderBus.snapshot
        val sysLocked = isSystemKeyguardLocked()
        val displayOffNow = isDisplayOffOrDozeNow()
        if (OverlayRenderBus.lockScreenActive && !sysLocked) {
            OverlayRenderBus.setLockScreenActive(false, recordUnlockTimestamp = false)
            if (!displayOffNow) {
                OverlayRenderBus.setAodWindowActive(false)
            }
        } else if (OverlayRenderBus.aodWindowActive && !sysLocked && !displayOffNow) {
            OverlayRenderBus.setAodWindowActive(false)
        }
        val contextHidden = shouldHideOverlayByContext(snap.config)
        val isLocked = OverlayRenderBus.lockScreenActive
        val isKeyguardNow = isLocked || sysLocked
        refreshUnlockTransitionTracker(isKeyguardNow)
        val settlingAfterUnlock = !isKeyguardNow && isWithinPostUnlockSettleWindow()
        if ((isKeyguardNow || settlingAfterUnlock) && _shadeExpandedFlow.value) {
            _shadeExpandedFlow.value = false
        }
        val effCfg = if (isLocked) snap.config.resolveForLockScreen() else snap.config
        val targetAlpha = if (isLocked) snap.config.lockScreenAlpha() else 1f
        val effSnap = if (effCfg === snap.config) snap else snap.copy(config = effCfg)

        val openCard = mediaCardView
        if (openCard != null) {
            if (!snap.running || contextHidden || _shadeExpandedFlow.value || (!snap.config.mediaPlayer.enabled && !mediaCardShowingDemo)) {
                dismissMediaCard(animated = false)
            } else {
                val activeMedia = StatusCraftNotificationListener.activeMediaSnapshot ?: buildDemoMediaSnapshot()
                openCard.bindSnapshot(activeMedia, snap.config.mediaPlayer)
                syncMediaProgressTicker(activeMedia, snap.config.mediaPlayer)
            }
        }
        val openLiveCard = liveCardView
        if (openLiveCard != null) {
            val activePill = StatusCraftNotificationListener.activeLivePill
            if (!snap.running || contextHidden || _shadeExpandedFlow.value || activePill == null) {
                dismissLiveActivityCard(animated = false)
            } else {
                val oneUi95Style = snap.config.dynamicIsland.compactLiveStyle == "oneui95_now_island"
                openLiveCard.bindPill(activePill, snap.config.mediaPlayer, oneUi95Style = oneUi95Style)
                syncLiveCardChronoTicker(activePill)
            }
        }
        val openIsland = islandAlertView
        if (openIsland != null) {
            val di = snap.config.dynamicIsland
            val current = islandAlertCurrent
            val isDemo = current?.isTestDemo == true
            val isSysEvent = current?.isSystemEvent == true
            val shouldYieldIsland = (_shadeExpandedFlow.value && !isSysEvent && !isDemo) ||
                (!snap.running && !isDemo) ||
                (!di.enabled && !isDemo) ||
                (isKeyguardNow && di.hideOnLockScreen && !isDemo) ||
                (di.hideInFullscreen && OverlayRenderBus.fullscreenActive && !isDemo)
            if (shouldYieldIsland) {
                dismissDynamicIslandAlert(animated = false)
            } else if (current != null && !isSysEvent) {
                openIsland.bindAlert(
                    alert = current,
                    cfg = di,
                    redactSensitiveContent = isKeyguardNow && di.hideContentOnLockScreen && !current.isTestDemo && !current.isSystemEvent,
                    resetExpansion = false,
                    queuedCount = islandAlertQueue.size
                )
            }
        }
        syncQuickTapStrip(effSnap, contextHidden, isKeyguardNow)
        syncLivePillHitbox(effSnap, contextHidden || isLocked)
        syncDynamicIslandLivePill(effSnap, contextHidden, isKeyguardNow)
        syncQsHeaderBannerOverlay(effSnap, isKeyguardNow, contextHidden)
        syncLockBackdropOverlay(effSnap, isLocked, contextHidden, targetAlpha)

        val shouldShowRight = snap.running &&
            !contextHidden &&
            (if (isLocked) snap.config.showRightClusterOnLockScreen() else (snap.config.quickSettings.enabled || snap.config.quickSettings.pixelCompat))

        if (!shouldShowRight) {
            detachOverlayView()
        } else {
            val currentView = overlayView
            if (currentView == null) {
                val view = QsStatusBarView(this).apply { alpha = targetAlpha }
                val lp = buildWindowParams(effSnap)
                try {
                    windowManager.addView(view, lp)
                    overlayView = view
                    windowParams = lp
                } catch (_: Throwable) {
                }
            } else {
                currentView.alpha = targetAlpha
                val lp = windowParams
                if (layoutChanged && lp != null) {
                    val nextW = measureOverlayWidth(effSnap)
                    val nextH = resolveOverlayHeightPx(effCfg)
                    val nextX = dp(resolveEffectiveOffsetX(effCfg)) + OverlayRenderBus.burnInOffsetXPx
                    val nextY = dp(resolveEffectiveOffsetY(effCfg)) + OverlayRenderBus.burnInOffsetYPx
                    if (lp.width != nextW || lp.height != nextH || lp.x != nextX || lp.y != nextY) {
                        lp.width = nextW
                        lp.height = nextH
                        lp.x = nextX
                        lp.y = nextY
                        try {
                            windowManager.updateViewLayout(currentView, lp)
                        } catch (_: Throwable) {
                        }
                    }
                }
                currentView.postInvalidate()
            }
        }

        syncLockLeftOverlay(effSnap, isLocked, contextHidden, targetAlpha)
        syncLockCenterClockOverlay(effSnap, isLocked, contextHidden, targetAlpha)
    }

    private fun syncLockBackdropOverlay(
        effSnap: OverlayRenderBus.Snapshot,
        isLocked: Boolean,
        contextHidden: Boolean,
        targetAlpha: Float
    ) {
        val bd = effSnap.config.statusBarBackdrop
        val hasBackdrop = bd.enabled && bd.opacity > 0
        val hasTopBar = effSnap.config.topBatteryBar.enabled
        val hostBackdropHere = isLocked || effSnap.config.quickSettings.pixelCompat
        val shouldShow = effSnap.running && hostBackdropHere && !contextHidden && !_shadeExpandedFlow.value &&
            (hasBackdrop || hasTopBar)
        if (!shouldShow) {
            detachLockBackdropView()
            return
        }
        val displayW = try {
            windowManager.currentWindowMetrics.bounds.width()
        } catch (_: Throwable) {
            resources.displayMetrics.widthPixels
        }
        val marginPx = if (hasBackdrop) dp(bd.horizontalMarginDp.coerceIn(0, 24)) else 0
        val targetW = if (marginPx <= 0) {
            WindowManager.LayoutParams.MATCH_PARENT
        } else {
            (displayW - marginPx * 2).coerceAtLeast(dp(120))
        }
        val autoH = maxOf(
            resolveStatusBarHeightPx(),
            resolveOverlayHeightPx(effSnap.config) +
                dp(maxOf(effSnap.config.overlayOffsetY, effSnap.config.clockOverlayOffsetY).coerceAtLeast(0))
        )
        val targetH = if (hasBackdrop && bd.heightDp in 20..72) dp(bd.heightDp) else autoH
        val targetX = marginPx
        val targetY = if (hasBackdrop) dp(bd.offsetYDp.coerceIn(-12, 24)) else 0

        val current = lockBackdropView
        if (current == null) {
            val view = LockScreenBackdropView(this).apply { alpha = targetAlpha }
            val lp = WindowManager.LayoutParams(
                targetW,
                targetH,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = targetX
                y = targetY
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                }
            }
            try {
                windowManager.addView(view, lp)
                lockBackdropView = view
                lockBackdropParams = lp
                reattachLockForegroundAboveBackdrop()
            } catch (_: Throwable) {
            }
        } else {
            current.alpha = targetAlpha
            val lp = lockBackdropParams ?: return
            if (lp.width != targetW || lp.height != targetH || lp.x != targetX || lp.y != targetY) {
                lp.width = targetW
                lp.height = targetH
                lp.x = targetX
                lp.y = targetY
                try {
                    windowManager.updateViewLayout(current, lp)
                } catch (_: Throwable) {
                }
            }
            current.postInvalidate()
        }
    }

    private fun isSystemKeyguardLocked(): Boolean {
        return try {
            val km = cachedKeyguardManager ?: (getSystemService(KEYGUARD_SERVICE) as? KeyguardManager)?.also {
                cachedKeyguardManager = it
            }
            km?.isKeyguardLocked == true
        } catch (_: Throwable) {
            false
        }
    }

    private fun resolveEffectiveCutoutWidthDp(hb: dev.statuscraft.oneui9.model.QuickSettingsHeaderBannerConfig): Int {
        val resolved = QsCutoutAligner.resolveEffectiveCutout(this, hb)
        val fullW = resolved.widthDp.coerceIn(60, 280)
        return if (hb.adaptiveShadeCutout && !qsPanelModeActive) {
            // Match heightDp so the Notification Shade cutout forms a snug centered circle around the Settings gear
            minOf(fullW, resolved.heightDp.coerceIn(28, 52)).coerceIn(32, 56)
        } else {
            fullW
        }
    }

    private fun computeBannerRenderSig(
        qs: dev.statuscraft.oneui9.model.QuickSettingsOverlayConfig,
        effectiveCutoutW: Int
    ): Int {
        val hb = qs.headerBanner
        val resolved = QsCutoutAligner.resolveEffectiveCutout(this, hb)
        val nightMode = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        var h = hb.hashCode()
        h = 31 * h + qs.backdropTheme.hashCode()
        h = 31 * h + if (qs.pixelCompat) 1 else 0
        h = 31 * h + if (nightMode) 1 else 0
        h = 31 * h + effectiveCutoutW
        h = 31 * h + resolved.topDp
        h = 31 * h + resolved.heightDp
        h = 31 * h + resolved.rightMarginDp
        h = 31 * h + resources.displayMetrics.densityDpi
        if (hb.headerClock.enabled) {
            val bucketMs = if (QsHeaderClockRenderer.needsSecondTicker(hb.headerClock)) 1_000L else 60_000L
            h = 31 * h + (System.currentTimeMillis() / bucketMs).toInt()
        }
        return h
    }

    private fun syncQsHeaderBannerOverlay(
        effSnap: OverlayRenderBus.Snapshot,
        isKeyguardNow: Boolean,
        contextHidden: Boolean
    ) {
        val qs = effSnap.config.quickSettings
        val hb = qs.headerBanner
        val featureActive = effSnap.running && qs.enabled && hb.enabled && hb.opacity > 0
        if (!featureActive) {
            detachQsHeaderBannerView()
            return
        }

        val displayW = try {
            windowManager.currentWindowMetrics.bounds.width()
        } catch (_: Throwable) {
            resources.displayMetrics.widthPixels
        }
        val marginPx = dp(hb.horizontalMarginDp.coerceIn(0, 24))
        val targetW = if (marginPx <= 0) {
            WindowManager.LayoutParams.MATCH_PARENT
        } else {
            (displayW - marginPx * 2).coerceAtLeast(dp(120))
        }
        val targetH = dp(hb.heightDp.coerceIn(24, 220))
        val targetX = marginPx
        val targetY = dp(hb.offsetYDp.coerceIn(0, 40))
        val effectiveCutoutW = resolveEffectiveCutoutWidthDp(hb)
        val renderSig = computeBannerRenderSig(qs, effectiveCutoutW)

        val settlingAfterUnlock = !isKeyguardNow && isWithinPostUnlockSettleWindow()
        val shouldShow = !isKeyguardNow && !settlingAfterUnlock && !contextHidden && _shadeExpandedFlow.value

        var view = qsHeaderBannerView
        var layoutSizeChanged = false
        if (view == null) {
            // Attach ONCE while feature is enabled and keep pre-warmed (GONE when shade is closed)
            // so opening/closing the shade never flickers status icons or re-decodes WebP on UI thread.
            val created = QsHeaderBannerView(this).apply {
                alpha = 0f
                visibility = View.GONE
            }
            val lp = WindowManager.LayoutParams(
                targetW,
                targetH,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = targetX
                y = targetY
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                }
            }
            try {
                windowManager.addView(created, lp)
                qsHeaderBannerView = created
                qsHeaderBannerParams = lp
                qsHeaderBannerShown = false
                qsBannerAnimatingIn = false
                lastBannerRenderSig = 0
                view = created
                // Guarantee custom QS status icons stay strictly ABOVE the banner (only once on attach)
                reattachLockForegroundAboveBackdrop()
            } catch (_: Throwable) {
                return
            }
        } else {
            val lp = qsHeaderBannerParams
            if (lp != null && (lp.width != targetW || lp.height != targetH || lp.x != targetX || lp.y != targetY)) {
                lp.width = targetW
                lp.height = targetH
                lp.x = targetX
                lp.y = targetY
                layoutSizeChanged = true
                try {
                    windowManager.updateViewLayout(view, lp)
                } catch (_: Throwable) {
                }
            }
        }

        val bannerView = view ?: return
        bannerView.updateMaskFilters(hb.stockClockMaskFeatherDp)
        if (hb.source == "image") {
            bannerView.preloadImageAsync(hb.localFilePath, hb.imageDataUrl)
        }

        if (shouldShow) {
            if (!qsHeaderBannerShown) {
                qsHeaderBannerShown = true
                qsBannerAnimatingIn = true
                bannerView.animate().cancel()
                bannerView.setCutoutWidthImmediateDp(effectiveCutoutW)
                if (bannerView.visibility != View.VISIBLE) {
                    bannerView.alpha = 0f
                    bannerView.translationY = -dp(10).toFloat()
                    bannerView.visibility = View.VISIBLE
                }
                if (renderSig != lastBannerRenderSig || layoutSizeChanged) {
                    lastBannerRenderSig = renderSig
                    bannerView.invalidate()
                }
                bannerView.animate()
                    .withLayer()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(105L)
                    .setInterpolator(DecelerateInterpolator(1.8f))
                    .withEndAction {
                        qsBannerAnimatingIn = false
                    }
                    .start()
            } else {
                bannerView.animateCutoutWidthDp(effectiveCutoutW)
                if (!qsBannerAnimatingIn) {
                    if (bannerView.visibility != View.VISIBLE) {
                        bannerView.visibility = View.VISIBLE
                    }
                    if (bannerView.translationY != 0f) {
                        bannerView.translationY = 0f
                    }
                    if (abs(bannerView.alpha - 1f) > 0.005f) {
                        bannerView.alpha = 1f
                    }
                }
                if (renderSig != lastBannerRenderSig || layoutSizeChanged) {
                    lastBannerRenderSig = renderSig
                    bannerView.invalidate()
                }
            }
            if (QsHeaderClockRenderer.needsSecondTicker(hb.headerClock)) {
                startQsClockSecondTicker()
            } else {
                stopQsClockSecondTicker()
            }
        } else {
            stopQsClockSecondTicker()
            if (qsHeaderBannerShown || bannerView.visibility == View.VISIBLE) {
                qsHeaderBannerShown = false
                qsBannerAnimatingIn = false
                bannerView.animate().cancel()
                // Dismiss immediately when the shade collapses (or on lockscreen/fullscreen) so the
                // banner never lingers over the home screen or foreground app after the shade closes.
                bannerView.alpha = 0f
                bannerView.translationY = 0f
                bannerView.visibility = View.GONE
            }
        }
    }

    private fun reattachLockForegroundAboveBackdrop() {
        val rightView = overlayView
        val rightLp = windowParams
        if (rightView != null && rightLp != null) {
            try {
                windowManager.removeView(rightView)
                windowManager.addView(rightView, rightLp)
            } catch (_: Throwable) {
            }
        }
        val leftView = lockLeftView
        val leftLp = lockLeftParams
        if (leftView != null && leftLp != null) {
            try {
                windowManager.removeView(leftView)
                windowManager.addView(leftView, leftLp)
            } catch (_: Throwable) {
            }
        }
        val centerView = lockCenterClockView
        val centerLp = lockCenterClockParams
        if (centerView != null && centerLp != null) {
            try {
                windowManager.removeView(centerView)
                windowManager.addView(centerView, centerLp)
            } catch (_: Throwable) {
            }
        }
    }

    private fun syncLockLeftOverlay(
        effSnap: OverlayRenderBus.Snapshot,
        isLocked: Boolean,
        contextHidden: Boolean,
        targetAlpha: Float
    ) {
        val hostLeftHere = isLocked || effSnap.config.quickSettings.pixelCompat
        val yieldedNowBar = !isLocked && StatusBarOverlayService.yieldingToNativeNowBarFlow.value
        if (!effSnap.running || !hostLeftHere || yieldedNowBar || contextHidden || _shadeExpandedFlow.value) {
            detachLockLeftView()
            return
        }
        val cfg = effSnap.config
        val dualClockActive = cfg.usesDualLeftClock()
        val clockOnLeft = cfg.isClockOnLeft()
        val hideAllAlerts = cfg.dualStatusBar.hideAllNotificationIcons
        val singleRowCustomClock = cfg.usesSingleRowCustomClock()
        val singleRowNotifsActive = !dualClockActive && !hideAllAlerts && cfg.dualStatusBar.customNotificationIcons
        val leftLogoOnly = !dualClockActive && !singleRowCustomClock && cfg.customLogo.enabled && cfg.customLogo.isLeftSide()
        val leftWeatherOnly = !dualClockActive && !singleRowCustomClock && cfg.weatherBadge.enabled && cfg.weatherBadge.isLeftSide()
        val liveNotifCount = if (!hideAllAlerts && StatusCraftNotificationListener.isConnected) {
            StatusCraftNotificationListener.activeIcons.size
        } else {
            0
        }
        val liveNotifOverflow = if (!hideAllAlerts && StatusCraftNotificationListener.isConnected) {
            StatusCraftNotificationListener.overflowCount
        } else {
            0
        }
        val livePill = if (
            (StatusCraftNotificationListener.isConnected || StatusCraftNotificationListener.hasActiveAutomationPill) &&
            cfg.usesStatusCraftLivePill()
        ) {
            StatusCraftNotificationListener.activeLivePill
        } else {
            null
        }
        val singleRowHasNotifContent = liveNotifCount > 0 || livePill != null ||
            (cfg.customLogo.enabled && cfg.customLogo.isLeftSide() && (!clockOnLeft || cfg.customLogo.position != "left_of_clock")) ||
            (cfg.weatherBadge.enabled && cfg.weatherBadge.isLeftSide() && (!clockOnLeft || cfg.weatherBadge.position != "left_of_clock"))
        val shouldShowLeft = dualClockActive ||
            singleRowCustomClock ||
            (singleRowNotifsActive && (singleRowHasNotifContent || leftLogoOnly || leftWeatherOnly)) ||
            (!singleRowNotifsActive && (livePill != null || leftLogoOnly || leftWeatherOnly))

        if (!shouldShowLeft) {
            detachLockLeftView()
            return
        }

        val xPx = (dp(
            when {
                dualClockActive || singleRowCustomClock || !clockOnLeft -> cfg.dualStatusBar.clockOffsetX.coerceIn(0, 40)
                leftWeatherOnly && cfg.weatherBadge.position == "left_of_clock" && !singleRowHasNotifContent -> 10
                (singleRowNotifsActive || livePill != null) && singleRowHasNotifContent ->
                    cfg.dualStatusBar.singleRowNotifOffsetX.coerceIn(28, 120)
                (cfg.customLogo.enabled && cfg.customLogo.isLeftSide() && cfg.customLogo.position != "left_of_clock") ||
                    (leftWeatherOnly && cfg.weatherBadge.position != "left_of_clock") ->
                    cfg.dualStatusBar.singleRowNotifOffsetX.coerceIn(28, 120)
                else -> 10
            }
        ) + OverlayRenderBus.burnInOffsetXPx).coerceAtLeast(0)
        val maxLeftWPx = resolveLeftClusterMaxWidthPx(xPx)
        val wPx = StatusBarRenderer.measureLeftClusterWidthPx(
            density = resources.displayMetrics.density,
            config = cfg,
            sim = resolveEffectiveSim(effSnap),
            liveNotificationCount = liveNotifCount,
            liveNotificationOverflow = liveNotifOverflow,
            liveNotificationPill = livePill,
            maxWidthPx = maxLeftWPx
        )
        val hPx = StatusBarRenderer.measureLeftClusterHeightPx(
            density = resources.displayMetrics.density,
            config = cfg,
            baseStatusBarHeightPx = resolveStatusBarHeightPx()
        )
        val yPx = if (dualClockActive) {
            dp(cfg.clockOverlayOffsetY + cfg.dualStatusBar.clockOffsetY.coerceIn(-12, 12)) + OverlayRenderBus.burnInOffsetYPx
        } else {
            val statusBarH = resolveStatusBarHeightPx()
            Math.round(statusBarH / 2f - hPx / 2f) +
                dp(cfg.clockOverlayOffsetY + cfg.dualStatusBar.singleRowNotifOffsetY.coerceIn(-16, 16)) +
                OverlayRenderBus.burnInOffsetYPx
        }

        val current = lockLeftView
        if (current == null) {
            val view = LockScreenLeftOverlayView(this).apply { alpha = targetAlpha }
            val lp = WindowManager.LayoutParams(
                wPx,
                hPx,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = xPx
                y = yPx
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                }
            }
            try {
                windowManager.addView(view, lp)
                lockLeftView = view
                lockLeftParams = lp
            } catch (_: Throwable) {
            }
        } else {
            current.alpha = targetAlpha
            val lp = lockLeftParams ?: return
            if (lp.width != wPx || lp.height != hPx || lp.x != xPx || lp.y != yPx) {
                lp.width = wPx
                lp.height = hPx
                lp.x = xPx
                lp.y = yPx
                try {
                    windowManager.updateViewLayout(current, lp)
                } catch (_: Throwable) {
                }
            }
            current.postInvalidate()
        }
    }

    private fun detachQsHeaderBannerView() {
        stopQsClockSecondTicker()
        qsHeaderBannerShown = false
        qsBannerAnimatingIn = false
        lastBannerRenderSig = 0
        qsHeaderBannerView?.let { v ->
            try {
                v.animate().cancel()
                windowManager.removeView(v)
            } catch (_: Throwable) {
            }
        }
        qsHeaderBannerView = null
        qsHeaderBannerParams = null
    }

    private fun detachLockBackdropView() {
        lockBackdropView?.let { v ->
            try {
                windowManager.removeView(v)
            } catch (_: Throwable) {
            }
        }
        lockBackdropView = null
        lockBackdropParams = null
    }

    private fun detachLockLeftView() {
        lockLeftView?.let { v ->
            try {
                windowManager.removeView(v)
            } catch (_: Throwable) {
            }
        }
        lockLeftView = null
        lockLeftParams = null
    }

    private fun syncLockCenterClockOverlay(
        effSnap: OverlayRenderBus.Snapshot,
        isLocked: Boolean,
        contextHidden: Boolean,
        targetAlpha: Float
    ) {
        val hostCenterHere = isLocked || effSnap.config.quickSettings.pixelCompat
        val cfg = effSnap.config
        if (!effSnap.running || !hostCenterHere || contextHidden || _shadeExpandedFlow.value || !cfg.isClockCentered()) {
            detachLockCenterClockView()
            return
        }
        val simNow = resolveEffectiveSim(effSnap)
        val wPx = StatusBarRenderer.measureCenterClockWidthPx(
            density = resources.displayMetrics.density,
            config = cfg,
            sim = simNow
        )
        val hPx = StatusBarRenderer.measureCenterClockHeightPx(
            density = resources.displayMetrics.density,
            config = cfg,
            baseStatusBarHeightPx = resolveStatusBarHeightPx()
        )
        val xPx = dp(cfg.dualStatusBar.clockCenterOffsetX.coerceIn(-90, 90)) + OverlayRenderBus.burnInOffsetXPx
        val isDualCenter = cfg.dualStatusBar.enabled && cfg.dualStatusBar.dualClockSide
        val yPx = if (isDualCenter) {
            dp(cfg.clockOverlayOffsetY + cfg.dualStatusBar.clockOffsetY.coerceIn(-12, 12)) + OverlayRenderBus.burnInOffsetYPx
        } else {
            val statusBarH = resolveStatusBarHeightPx()
            Math.round(statusBarH / 2f - hPx / 2f) +
                dp(cfg.clockOverlayOffsetY + cfg.dualStatusBar.singleRowNotifOffsetY.coerceIn(-16, 16)) +
                OverlayRenderBus.burnInOffsetYPx
        }
        val current = lockCenterClockView
        if (current == null) {
            val view = LockScreenCenterClockView(this).apply { alpha = targetAlpha }
            val lp = WindowManager.LayoutParams(
                wPx,
                hPx,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                x = xPx
                y = yPx
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                }
            }
            try {
                windowManager.addView(view, lp)
                lockCenterClockView = view
                lockCenterClockParams = lp
            } catch (_: Throwable) {
            }
        } else {
            current.alpha = targetAlpha
            val lp = lockCenterClockParams ?: return
            if (lp.width != wPx || lp.height != hPx || lp.x != xPx || lp.y != yPx) {
                lp.width = wPx
                lp.height = hPx
                lp.x = xPx
                lp.y = yPx
                try {
                    windowManager.updateViewLayout(current, lp)
                } catch (_: Throwable) {
                }
            }
            current.postInvalidate()
        }
    }

    private fun detachLockCenterClockView() {
        lockCenterClockView?.let { v ->
            try {
                windowManager.removeView(v)
            } catch (_: Throwable) {
            }
        }
        lockCenterClockView = null
        lockCenterClockParams = null
    }

    private fun syncLivePillHitbox(snap: OverlayRenderBus.Snapshot, contextHidden: Boolean) {
        val rect = OverlayRenderBus.livePillHitbox
        val shouldShowHitbox = snap.running &&
            !contextHidden &&
            !_shadeExpandedFlow.value &&
            rect != null
        if (!shouldShowHitbox || rect == null) {
            detachLivePillHitbox()
            return
        }
        val current = pillHitboxView
        if (current == null) {
            val view = LivePillTouchView(this)
            val lp = WindowManager.LayoutParams(
                rect.width,
                rect.height,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = rect.x
                y = rect.y
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    fitInsetsTypes = 0
                }
            }
            try {
                windowManager.addView(view, lp)
                pillHitboxView = view
                pillHitboxParams = lp
            } catch (_: Throwable) {
            }
        } else {
            val lp = pillHitboxParams ?: return
            if (lp.width != rect.width || lp.height != rect.height || lp.x != rect.x || lp.y != rect.y) {
                lp.width = rect.width
                lp.height = rect.height
                lp.x = rect.x
                lp.y = rect.y
                try {
                    windowManager.updateViewLayout(current, lp)
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun detachLivePillHitbox() {
        pillHitboxView?.let { v ->
            try {
                windowManager.removeView(v)
            } catch (_: Throwable) {
            }
        }
        pillHitboxView = null
        pillHitboxParams = null
    }

    private fun registerTorchStateCallback() {
        if (torchCallbackRegistered) return
        try {
            val cm = getSystemService(CAMERA_SERVICE) as? CameraManager ?: return
            torchCameraId = resolveFlashCameraId(cm)
            cm.registerTorchCallback(torchCallback, mainHandler)
            torchCallbackRegistered = true
        } catch (_: Throwable) {
        }
    }

    private fun unregisterTorchStateCallback() {
        if (!torchCallbackRegistered) return
        try {
            val cm = getSystemService(CAMERA_SERVICE) as? CameraManager
            cm?.unregisterTorchCallback(torchCallback)
        } catch (_: Throwable) {
        } finally {
            torchCallbackRegistered = false
        }
    }

    private fun resolveFlashCameraId(cm: CameraManager): String? {
        return try {
            var fallbackId: String? = null
            for (id in cm.cameraIdList) {
                val chars = cm.getCameraCharacteristics(id)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                if (!hasFlash) continue
                val facing = chars.get(CameraCharacteristics.LENS_FACING)
                if (facing == CameraCharacteristics.LENS_FACING_BACK) {
                    return id
                }
                if (fallbackId == null) fallbackId = id
            }
            fallbackId
        } catch (_: Throwable) {
            null
        }
    }

    private fun toggleFlashlight(): Boolean {
        return try {
            val cm = getSystemService(CAMERA_SERVICE) as? CameraManager ?: return false
            val camId = torchCameraId ?: resolveFlashCameraId(cm)?.also { torchCameraId = it } ?: return false
            val next = !torchEnabled
            cm.setTorchMode(camId, next)
            torchEnabled = next
            OverlayRenderBus.setFlashlightActive(next)
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun turnOffFlashlight(): Boolean {
        return try {
            val cm = getSystemService(CAMERA_SERVICE) as? CameraManager ?: return false
            val camId = torchCameraId ?: resolveFlashCameraId(cm)?.also { torchCameraId = it } ?: return false
            cm.setTorchMode(camId, false)
            torchEnabled = false
            OverlayRenderBus.setFlashlightActive(false)
            mainHandler.post { restoreCompactIslandIfApplicable() }
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun resolveCenterCutoutLeftPx(displayW: Int): Int? {
        return try {
            val cutout = windowManager.currentWindowMetrics.windowInsets.displayCutout ?: return null
            val minLeft = (displayW * 0.34f).toInt()
            val maxLeft = (displayW * 0.56f).toInt()
            val maxTop = dp(24)
            cutout.boundingRects
                .firstOrNull { r -> r.top <= maxTop && r.left in minLeft..maxLeft }
                ?.left
        } catch (_: Throwable) {
            null
        }
    }

    private fun resolveLeftClusterMaxWidthPx(leftClusterXPx: Int): Int {
        return try {
            val metrics = windowManager.currentWindowMetrics
            val displayW = metrics.bounds.width().coerceAtLeast(resources.displayMetrics.widthPixels)
            var cutoutLeftPx: Int? = null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val cutoutPath = metrics.windowInsets.displayCutout?.cutoutPath
                if (cutoutPath != null && !cutoutPath.isEmpty) {
                    val bounds = android.graphics.RectF()
                    cutoutPath.computeBounds(bounds, true)
                    val leftInt = bounds.left.toInt()
                    val minLeft = (displayW * 0.30f).toInt()
                    val maxLeft = (displayW * 0.60f).toInt()
                    if (bounds.top <= dp(24) && leftInt in minLeft..maxLeft) {
                        cutoutLeftPx = leftInt
                    }
                }
            }
            if (cutoutLeftPx == null) {
                cutoutLeftPx = resolveCenterCutoutLeftPx(displayW)
            }
            val islandReservedLeftPx = if (OverlayRenderBus.activeCompactIslandHalfWidthPx > 0) {
                (displayW / 2) - OverlayRenderBus.activeCompactIslandHalfWidthPx
            } else {
                Int.MAX_VALUE
            }
            val safeRightEdgePx = minOf(
                cutoutLeftPx ?: (displayW * 0.46f).toInt(),
                islandReservedLeftPx
            ) - dp(6)
            (safeRightEdgePx - leftClusterXPx).coerceAtLeast(dp(56))
        } catch (_: Throwable) {
            val displayW = resources.displayMetrics.widthPixels
            ((displayW * 0.46f).toInt() - dp(6) - leftClusterXPx).coerceAtLeast(dp(56))
        }
    }

    private fun refreshNativeNowBarPillBounds(
        force: Boolean = false,
        cachedWindowsProvider: (() -> List<AccessibilityWindowInfo>?)? = null
    ): Boolean {
        val nowMs = SystemClock.elapsedRealtime()
        if (!force && (nowMs - lastNativePillProbeElapsedMs) < 350L) {
            return false
        }
        lastNativePillProbeElapsedMs = nowMs

        val nextBounds = detectNativeNowBarPillBoundsPx(cachedWindowsProvider)
        if (nextBounds == detectedNativePillBoundsPx) {
            return false
        }
        detectedNativePillBoundsPx = nextBounds
        return true
    }

    private fun detectNativeNowBarPillBoundsPx(
        cachedWindowsProvider: (() -> List<AccessibilityWindowInfo>?)? = null
    ): Pair<Int, Int>? {
        val currentWindows = if (cachedWindowsProvider != null) {
            cachedWindowsProvider()
        } else {
            try {
                windows
            } catch (_: Throwable) {
                null
            }
        } ?: return null

        val displayW = try {
            windowManager.currentWindowMetrics.bounds.width()
        } catch (_: Throwable) {
            resources.displayMetrics.widthPixels
        }.coerceAtLeast(1)
        val statusBarH = resolveStatusBarHeightPx().coerceAtLeast(dp(24))
        val maxWindowBottom = maxOf(statusBarH * 2, dp(72))
        val minPillLeft = dp(32)
        val maxPillRight = (displayW * 0.56f).toInt()
        val maxPillWidth = (displayW * 0.44f).toInt()
        val minPillWidth = dp(26)
        val minPillHeight = dp(14)

        val winBounds = Rect()
        val nodeRect = Rect()
        var bestBounds: Pair<Int, Int>? = null
        var bestScore = -1

        for (win in currentWindows) {
            if (win.type != AccessibilityWindowInfo.TYPE_SYSTEM) continue
            try {
                win.getBoundsInScreen(winBounds)
            } catch (_: Throwable) {
                continue
            }
            if (winBounds.top > dp(8) || winBounds.bottom > maxWindowBottom || winBounds.height() <= 0) {
                continue
            }
            val root = try {
                win.root
            } catch (_: Throwable) {
                null
            } ?: continue
            val rootPkg = try {
                root.packageName?.toString()
            } catch (_: Throwable) {
                null
            }
            if (rootPkg != null && rootPkg != "com.android.systemui") {
                try {
                    root.recycle()
                } catch (_: Throwable) {
                }
                continue
            }

            val stack = ArrayDeque<AccessibilityNodeInfo>()
            stack.addLast(root)
            var visited = 0
            while (stack.isNotEmpty() && visited < 120) {
                val node = stack.removeFirst()
                visited++
                try {
                    if (!node.isVisibleToUser) continue
                    node.getBoundsInScreen(nodeRect)
                    val w = nodeRect.width()
                    val h = nodeRect.height()

                    val inHorizontalPillBand = nodeRect.left >= minPillLeft &&
                        nodeRect.right <= maxPillRight &&
                        w in minPillWidth..maxPillWidth &&
                        h >= minPillHeight &&
                        nodeRect.top <= statusBarH

                    if (inHorizontalPillBand) {
                        val resId = node.viewIdResourceName?.lowercase(Locale.US).orEmpty()
                        val cls = node.className?.toString()?.lowercase(Locale.US).orEmpty()
                        val isExplicitPillId = resId.contains("now_bar") ||
                            resId.contains("nowbar") ||
                            resId.contains("ongoing") ||
                            resId.contains("live_notif") ||
                            resId.contains("live_activity") ||
                            resId.contains("call_chip") ||
                            resId.contains("screen_record") ||
                            resId.contains("status_bar_chip") ||
                            resId.contains("capsule") ||
                            resId.contains("pill") ||
                            resId.contains("chronometer") ||
                            resId.contains("timer") ||
                            resId.contains("media_chip")
                        val isClockNode = resId.contains("clock") || resId.contains("date")
                        val isClickableChip = !isClockNode &&
                            node.isClickable &&
                            nodeRect.left >= dp(44) &&
                            !cls.contains("statusbar")

                        val score = when {
                            isExplicitPillId && !isClockNode -> 100 + w
                            isClickableChip -> 50 + w
                            else -> -1
                        }
                        if (score > bestScore) {
                            bestScore = score
                            bestBounds = nodeRect.left to nodeRect.right
                        }
                    }

                    val childCount = node.childCount
                    for (i in 0 until childCount) {
                        val child = node.getChild(i) ?: continue
                        stack.addLast(child)
                    }
                } catch (_: Throwable) {
                } finally {
                    try {
                        node.recycle()
                    } catch (_: Throwable) {
                    }
                }
            }
            while (stack.isNotEmpty()) {
                try {
                    stack.removeLast().recycle()
                } catch (_: Throwable) {
                }
            }
        }
        return bestBounds
    }

    private fun syncQuickTapStrip(
        snap: OverlayRenderBus.Snapshot,
        contextHidden: Boolean,
        isKeyguardNow: Boolean
    ) {
        val qt = snap.config.quickTapActions
        val shouldShow = snap.running &&
            qt.enabled &&
            qt.hasAnyAssignedAction() &&
            !contextHidden &&
            !_shadeExpandedFlow.value &&
            !(isKeyguardNow && qt.disableOnLockScreen)
        if (!shouldShow) {
            detachQuickTapStrip()
            return
        }
        val displayW = try {
            windowManager.currentWindowMetrics.bounds.width()
        } catch (_: Throwable) {
            resources.displayMetrics.widthPixels
        }.coerceAtLeast(1)
        val stripH = dp(qt.touchHeightDp.coerceIn(24, 56)).coerceAtLeast(dp(24))

        val cfg = snap.config
        val hasLiveActivity = StatusCraftNotificationListener.hasNativeNowBarActivity
        val hasScreenRec = StatusCraftNotificationListener.hasActiveScreenRecording
        val hasScreenRecPill = StatusCraftNotificationListener.hasScreenRecordingPill
        val hasActiveMedia = StatusCraftNotificationListener.activeMediaSnapshot != null
        val yieldingToNative = cfg.shouldYieldLeftToNativeNowBar(
            hasLiveActivity = hasLiveActivity,
            hasScreenRecording = hasScreenRec,
            hasScreenRecordingPill = hasScreenRecPill
        )
        val usingOwnPill = cfg.usesStatusCraftLivePill() && !yieldingToNative
        val nativePillLikelyActive = hasLiveActivity ||
            hasScreenRec ||
            hasScreenRecPill ||
            hasActiveMedia ||
            detectedNativePillBoundsPx != null
        val carveNativeNowBarGap = qt.avoidNativeNowBarPill &&
            !usingOwnPill &&
            (qt.nativeNowBarGapMode == "always" || nativePillLikelyActive)

        val pillBounds = if (carveNativeNowBarGap) detectedNativePillBoundsPx else null
        val bands = QuickTapZonePlanner.computeBands(
            qt = qt,
            displayWidthPx = displayW,
            density = resources.displayMetrics.density,
            carveNativeNowBarGap = carveNativeNowBarGap,
            detectedPillLeftPx = pillBounds?.first,
            detectedPillRightPx = pillBounds?.second,
            centerCutoutLeftPx = if (carveNativeNowBarGap) resolveCenterCutoutLeftPx(displayW) else null,
            singleRowHasDate = cfg.dualStatusBar.singleRowShowDate && cfg.usesSingleRowCustomClock(),
            singleRowHasAmPm = cfg.dualStatusBar.singleRowShowAmPm && cfg.usesSingleRowCustomClock(),
            clockOnLeft = cfg.isClockOnLeft()
        )

        val activeZones = bands.mapTo(HashSet(bands.size)) { it.zone }
        val zonesToRemove = quickTapZoneViews.keys.filter { it !in activeZones }
        for (zone in zonesToRemove) {
            detachQuickTapZone(zone)
        }

        var addedAnyWindow = false
        for (band in bands) {
            val existingView = quickTapZoneViews[band.zone]
            if (existingView == null) {
                val view = StatusBarQuickTapView(this, band.zone)
                val lp = WindowManager.LayoutParams(
                    band.width,
                    stripH,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = band.x
                    y = 0
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        layoutInDisplayCutoutMode =
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    }
                }
                try {
                    windowManager.addView(view, lp)
                    quickTapZoneViews[band.zone] = view
                    quickTapZoneParams[band.zone] = lp
                    addedAnyWindow = true
                } catch (_: Throwable) {
                }
            } else {
                val lp = quickTapZoneParams[band.zone] ?: continue
                if (lp.x != band.x || lp.width != band.width || lp.height != stripH) {
                    lp.x = band.x
                    lp.width = band.width
                    lp.height = stripH
                    try {
                        windowManager.updateViewLayout(existingView, lp)
                    } catch (_: Throwable) {
                    }
                }
            }
        }

        // Ensure StatusCraft's own Live Pill hitbox always stays stacked ABOVE any newly added quick-tap zone window
        if (addedAnyWindow && pillHitboxView != null) {
            detachLivePillHitbox()
        }
    }

    private fun detachQuickTapZone(zone: QuickTapZone) {
        quickTapZoneViews.remove(zone)?.let { v ->
            v.cancelPendingGestures()
            try {
                windowManager.removeView(v)
            } catch (_: Throwable) {
            }
        }
        quickTapZoneParams.remove(zone)
    }

    private fun detachQuickTapStrip() {
        val existing = quickTapZoneViews.keys.toList()
        for (zone in existing) {
            detachQuickTapZone(zone)
        }
    }

    private fun startActivitySafely(intent: Intent): Boolean {
        return try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun openClockApp(): Boolean {
        val showAlarms = Intent(AlarmClock.ACTION_SHOW_ALARMS)
        if (startActivitySafely(showAlarms)) return true
        val candidates = listOf(
            "com.sec.android.app.clockpackage",
            "com.google.android.deskclock",
            "com.android.deskclock"
        )
        for (pkg in candidates) {
            val launch = packageManager.getLaunchIntentForPackage(pkg)
            if (launch != null && startActivitySafely(launch)) return true
        }
        return false
    }

    private fun openBatterySettings(): Boolean {
        if (startActivitySafely(Intent(Intent.ACTION_POWER_USAGE_SUMMARY))) return true
        return startActivitySafely(Intent(Settings.ACTION_SETTINGS))
    }

    private fun executeQuickTapActionInternal(actionId: String, customAppPackage: String = ""): Boolean {
        return when (actionId) {
            "none", "" -> false
            "lock_screen" -> {
                try {
                    performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
                } catch (_: Throwable) {
                    false
                }
            }
            "screenshot" -> {
                try {
                    performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
                } catch (_: Throwable) {
                    false
                }
            }
            "expand_notifications" -> {
                try {
                    performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
                } catch (_: Throwable) {
                    false
                }
            }
            "expand_qs" -> {
                try {
                    performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
                } catch (_: Throwable) {
                    false
                }
            }
            "toggle_flashlight" -> toggleFlashlight()
            "toggle_media_card" -> {
                if (StatusCraftNotificationListener.activeMediaSnapshot != null) {
                    handleToggleMediaCard(allowDemoPreview = false)
                    true
                } else {
                    try {
                        Toast.makeText(applicationContext, "No active media playing", Toast.LENGTH_SHORT).show()
                    } catch (_: Throwable) {
                    }
                    false
                }
            }
            "play_pause_media" -> StatusCraftNotificationListener.toggleActiveMediaPlayPause()
            "open_clock" -> openClockApp()
            "open_battery" -> openBatterySettings()
            "refresh_weather" -> {
                val cfg = OverlayRenderBus.snapshot.config.weatherBadge
                LiveWeatherRepository.fetchWeather(applicationContext, cfg, force = true)
                try {
                    Toast.makeText(applicationContext, "Refreshing live weather…", Toast.LENGTH_SHORT).show()
                } catch (_: Throwable) {
                }
                true
            }
            "open_statuscraft" -> {
                val intent = Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                startActivitySafely(intent)
            }
            "launch_app" -> {
                val pkg = customAppPackage.trim()
                if (pkg.isEmpty()) {
                    false
                } else {
                    val launch = packageManager.getLaunchIntentForPackage(pkg)
                    if (launch != null) {
                        startActivitySafely(launch)
                    } else {
                        false
                    }
                }
            }
            "run_tasker_task" -> {
                val taskName = customAppPackage.trim()
                if (taskName.isEmpty()) {
                    Toast.makeText(
                        this,
                        "Set a Tasker task name in Quick Tap Actions first",
                        Toast.LENGTH_SHORT
                    ).show()
                    false
                } else {
                    TaskerDispatcher.runTask(
                        context = applicationContext,
                        rawTaskName = taskName,
                        sourceSlot = "quick_tap"
                    )
                }
            }
            else -> false
        }
    }

    private fun detachOverlayView() {
        overlayView?.let { v ->
            try {
                windowManager.removeView(v)
            } catch (_: Throwable) {
            }
        }
        overlayView = null
        windowParams = null
    }

    private fun buildWindowParams(snap: OverlayRenderBus.Snapshot): WindowManager.LayoutParams {
        return WindowManager.LayoutParams(
            measureOverlayWidth(snap),
            resolveOverlayHeightPx(snap.config),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(resolveEffectiveOffsetX(snap.config)) + OverlayRenderBus.burnInOffsetXPx
            y = dp(resolveEffectiveOffsetY(snap.config)) + OverlayRenderBus.burnInOffsetYPx
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        }
    }

    private fun resolveEffectiveOffsetX(cfg: StatusBarConfig): Int =
        if (_shadeExpandedFlow.value && cfg.quickSettings.useCustomPosition) {
            cfg.quickSettings.offsetX
        } else {
            cfg.overlayOffsetX
        }

    private fun resolveEffectiveOffsetY(cfg: StatusBarConfig): Int =
        if (_shadeExpandedFlow.value && cfg.quickSettings.useCustomPosition) {
            cfg.quickSettings.offsetY
        } else {
            cfg.overlayOffsetY
        }

    private fun resolveEffectiveSim(snap: OverlayRenderBus.Snapshot): SimulationState {
        var base = snap.sim
        if (OverlayRenderBus.lockScreenActive && snap.config.shouldHideChargingOnLockScreen()) {
            base = base.copy(isCharging = false)
        }
        if (!_shadeExpandedFlow.value) return base
        return when (snap.config.quickSettings.backdropTheme) {
            "dark" -> base.copy(darkBackdrop = true)
            "light" -> base.copy(darkBackdrop = false)
            else -> base
        }
    }

    private fun resolveQsMaskColor(snap: OverlayRenderBus.Snapshot, sim: SimulationState): Int? {
        if (!_shadeExpandedFlow.value || !snap.config.quickSettings.maskBackdrop) return null
        val qs = snap.config.quickSettings
        val alpha = ((qs.maskOpacity.coerceIn(50, 100) / 100f) * 255f).toInt().coerceIn(0, 255)
        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val darkShade = when (qs.backdropTheme) {
            "dark" -> true
            "light" -> false
            else -> if (qs.maskColorMode == "material_you") systemDark else sim.darkBackdrop
        }
        val baseRgb = when (qs.maskColorMode) {
            "black" -> Color.BLACK
            "material_you" -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    try {
                        val resId = if (darkShade) {
                            android.R.color.system_neutral1_900
                        } else {
                            android.R.color.system_neutral1_50
                        }
                        getColor(resId)
                    } catch (_: Throwable) {
                        if (darkShade) Color.parseColor("#1B1B1F") else Color.parseColor("#F4F4F6")
                    }
                } else {
                    if (darkShade) Color.parseColor("#1B1B1F") else Color.parseColor("#F4F4F6")
                }
            }
            "custom" -> try {
                Color.parseColor(qs.maskCustomColor.ifBlank { "#000000" })
            } catch (_: Throwable) {
                Color.BLACK
            }
            else -> {
                if (qs.maskOpacity == 92) return null
                if (darkShade) Color.rgb(11, 15, 24) else Color.rgb(241, 245, 249)
            }
        }
        return Color.argb(alpha, Color.red(baseRgb), Color.green(baseRgb), Color.blue(baseRgb))
    }

    private fun measureOverlayWidth(snap: OverlayRenderBus.Snapshot): Int {
        val baseW = StatusBarRenderer.measureWidthPx(
            density = resources.displayMetrics.density,
            config = snap.config,
            sim = resolveEffectiveSim(snap)
        )
        val qs = snap.config.quickSettings
        val extraW = if (_shadeExpandedFlow.value && qs.maskBackdrop && qs.maskExtraWidth > 0) {
            dp(qs.maskExtraWidth.coerceIn(0, 180))
        } else {
            0
        }
        return baseW + extraW
    }

    private fun resolveOverlayHeightPx(cfg: StatusBarConfig): Int {
        val baseH = StatusBarRenderer.measureHeightPx(
            density = resources.displayMetrics.density,
            config = cfg,
            baseStatusBarHeightPx = resolveStatusBarHeightPx()
        )
        val qs = cfg.quickSettings
        return if (_shadeExpandedFlow.value && qs.maskBackdrop && qs.maskHeight > 0) {
            maxOf(baseH, dp(qs.maskHeight.coerceIn(18, 84)))
        } else {
            baseH
        }
    }

    private fun resolveStatusBarHeightPx(): Int {
        val metrics = windowManager.currentWindowMetrics
        val sysBarTop = metrics.windowInsets
            .getInsetsIgnoringVisibility(WindowInsets.Type.statusBars())
            .top
        val cutoutTop = metrics.windowInsets.displayCutout?.safeInsetTop ?: 0
        val inset = maxOf(sysBarTop, cutoutTop)
        return if (inset > 0) inset else dp(38)
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun isProtectedAuthOrPermissionWindow(pkg: String, className: String?): Boolean {
        if (PROTECTED_PACKAGES.contains(pkg)) return true
        val cls = className?.lowercase().orEmpty()
        if (cls.isBlank()) return false
        return PROTECTED_CLASS_KEYWORDS.any { cls.contains(it) }
    }

    private fun detectShadeFromInteractiveWindows(
        cachedWindowsProvider: (() -> List<AccessibilityWindowInfo>?)? = null
    ): Boolean? {
        val keyguardLocked = OverlayRenderBus.lockScreenActive || isSystemKeyguardLocked()
        refreshUnlockTransitionTracker(keyguardLocked)
        if (keyguardLocked || isWithinPostUnlockSettleWindow()) return false
        val currentWindows = if (cachedWindowsProvider != null) {
            cachedWindowsProvider()
        } else {
            try {
                windows
            } catch (_: Throwable) {
                null
            }
        } ?: return null
        if (currentWindows.isEmpty()) return null
        val displayBounds = windowManager.currentWindowMetrics.bounds
        val displayH = displayBounds.height()
        val displayW = displayBounds.width()
        val statusBarMaxH = maxOf(dp(96), resolveStatusBarHeightPx() + dp(24))
        val rect = Rect()
        var hasFocusedOrActiveAppWindow = false
        var hasFocusedOrActiveNonShadeSystemWindow = false
        var hasFocusedTransientSystemWindow = false
        var hasAnyAppWindow = false
        var shadeWindowFound = false
        var shadeWindowFocusedOrActive = false
        var detectedPanelMode: Boolean? = null

        for (win in currentWindows) {
            try {
                val title = win.title?.toString()?.lowercase(Locale.US).orEmpty()
                val isOwnOverlay = title.contains("statuscraft") || title.contains("oneui9")
                if (isOwnOverlay) continue

                val explicitShadeTitle = title.contains("notification shade") ||
                    title.contains("notificationshade") ||
                    title.contains("quick settings") ||
                    title.contains("quicksettings") ||
                    title.contains("control center")

                if (win.type == AccessibilityWindowInfo.TYPE_APPLICATION) {
                    if (explicitShadeTitle) {
                        win.getBoundsInScreen(rect)
                        val rootPkg = try {
                            win.root?.packageName?.toString()?.lowercase(Locale.US)?.takeIf { it.isNotBlank() }
                        } catch (_: Throwable) {
                            null
                        }
                        val isKnownNonSystemUiWindow = rootPkg != null && rootPkg != "com.android.systemui"
                        if (!isKnownNonSystemUiWindow && rect.height() >= statusBarMaxH) {
                            shadeWindowFound = true
                            if (win.isFocused || win.isActive) {
                                shadeWindowFocusedOrActive = true
                            }
                            if (title.contains("quick") || title.contains("control center")) {
                                detectedPanelMode = true
                            } else if (title.contains("notification")) {
                                detectedPanelMode = false
                            }
                            continue
                        }
                    }
                    hasAnyAppWindow = true
                    if (win.isFocused || win.isActive) {
                        hasFocusedOrActiveAppWindow = true
                    }
                    continue
                }

                if (win.type != AccessibilityWindowInfo.TYPE_SYSTEM) continue
                val isKeepShadeTransientWindow = title.contains("volume") ||
                    title.contains("keyboard") ||
                    title.contains("ime") ||
                    title.contains("edge") ||
                    title.contains("cocktail") ||
                    title.contains("screenshot")
                if (isKeepShadeTransientWindow ||
                    title.contains("navigation") ||
                    title.contains("keyguard") ||
                    title.contains("lock screen") ||
                    title.contains("lockscreen") ||
                    title.contains("one hand") ||
                    title.contains("onehand") ||
                    title.contains("smart select") ||
                    title.contains("ai select") ||
                    title.contains("bixby") ||
                    title.contains("gemini") ||
                    title.contains("assistant") ||
                    title.contains("power") ||
                    title.contains("globalactions") ||
                    title.contains("global actions") ||
                    title.contains("screen decor") ||
                    title.contains("screendecor") ||
                    title.contains("display cutout") ||
                    title.contains("rounded corner") ||
                    title.contains("taskbar") ||
                    title.contains("bubble") ||
                    title.contains("pip") ||
                    title.contains("magnification") ||
                    title.contains("accessibility") ||
                    title.contains("biometric") ||
                    title.contains("fingerprint") ||
                    title.contains("clipboard")
                ) {
                    if (isKeepShadeTransientWindow && (win.isFocused || win.isActive)) {
                        hasFocusedTransientSystemWindow = true
                    }
                    continue
                }
                win.getBoundsInScreen(rect)
                if ((title == "status bar" || title == "statusbar") && rect.height() <= statusBarMaxH) {
                    continue
                }
                val rootPkg = try {
                    win.root?.packageName?.toString()?.lowercase(Locale.US)?.takeIf { it.isNotBlank() }
                } catch (_: Throwable) {
                    null
                }
                val isSystemUiWindow = rootPkg == "com.android.systemui"
                val isKnownNonSystemUiWindow = rootPkg != null && !isSystemUiWindow
                if (isKnownNonSystemUiWindow) {
                    if (win.isFocused || win.isActive) {
                        hasFocusedOrActiveNonShadeSystemWindow = true
                    }
                    continue
                }
                val isLargeTopSystemWindow = rect.top <= dp(80) &&
                    rect.width() >= (displayW * 0.42f).toInt() &&
                    rect.height() >= (displayH * 0.22f).toInt()
                val titleLooksLikeShade = explicitShadeTitle ||
                    title.contains("shade") ||
                    title.contains("quick") ||
                    title.contains("notification") ||
                    title == "qs" ||
                    title.contains("qs_") ||
                    title.contains("qs ")
                if ((isSystemUiWindow && isLargeTopSystemWindow) || (titleLooksLikeShade && rect.height() >= statusBarMaxH)) {
                    shadeWindowFound = true
                    if (win.isFocused || win.isActive) {
                        shadeWindowFocusedOrActive = true
                    }
                    if (title.contains("quick") || title.contains("control center") || title == "qs") {
                        detectedPanelMode = true
                    } else if (title.contains("notification")) {
                        detectedPanelMode = false
                    }
                }
            } catch (_: Throwable) {
            }
        }
        if (shadeWindowFound) {
            // On One UI, collapsing the shade returns input focus to the underlying app/launcher
            // while SystemUI's exiting shade window is still finishing its dismiss animation.
            if (hasFocusedOrActiveAppWindow && !shadeWindowFocusedOrActive) {
                return false
            }
            detectedPanelMode?.let { qsPanelModeActive = it }
            return true
        }
        if (hasFocusedOrActiveAppWindow || hasFocusedOrActiveNonShadeSystemWindow) return false
        if (hasFocusedTransientSystemWindow && _shadeExpandedFlow.value) return true
        if (hasAnyAppWindow) return false
        return null
    }

    private fun detectQuickSettingsOrShadeExpanded(
        event: AccessibilityEvent,
        cachedWindowsProvider: (() -> List<AccessibilityWindowInfo>?)? = null
    ): Boolean {
        val keyguardLocked = OverlayRenderBus.lockScreenActive || isSystemKeyguardLocked()
        refreshUnlockTransitionTracker(keyguardLocked)
        if (keyguardLocked || isWithinPostUnlockSettleWindow()) {
            return false
        }
        val pkg = event.packageName?.toString()
        val cls = event.className?.toString()?.lowercase(Locale.US).orEmpty()
        val qsCfg = OverlayRenderBus.snapshot.config.quickSettings
        val useWindowCheck = qsCfg.pixelCompat || qsCfg.headerBanner.enabled || qsCfg.maskBackdrop

        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            if (useWindowCheck) {
                detectShadeFromInteractiveWindows(cachedWindowsProvider)?.let { return it }
            }
            return _shadeExpandedFlow.value
        }
        if (pkg == "com.android.systemui") {
            if (cls.contains("volume") ||
                cls.contains("navigation") ||
                cls.contains("edge") ||
                cls.contains("cocktail") ||
                cls.contains("globalactions") ||
                cls.contains("power") ||
                cls.contains("screenshot") ||
                cls.contains("biometric") ||
                cls.contains("pip") ||
                cls.contains("bubble") ||
                cls.contains("taskbar")
            ) {
                return _shadeExpandedFlow.value
            }
            if (cls.contains("keyguard") || cls.contains("lockscreen") || cls.contains("bouncer")) {
                return false
            }
            val desc = buildString {
                append(cls)
                event.contentDescription?.let { append(' ').append(it.toString().lowercase(Locale.US)) }
                event.text?.forEach { append(' ').append(it.toString().lowercase(Locale.US)) }
            }
            if (desc.contains("keyguard") || desc.contains("lock screen")) {
                return false
            }
            if (desc.contains("edge") ||
                desc.contains("cocktail") ||
                desc.contains("volume") ||
                desc.contains("power off") ||
                desc.contains("restart") ||
                desc.contains("emergency") ||
                desc.contains("screenshot")
            ) {
                return _shadeExpandedFlow.value
            }
            if (desc.contains("shade") ||
                desc.contains("quick") ||
                desc.contains("panel") ||
                desc.contains("notification") ||
                desc.contains("control center") ||
                desc.contains("edit tiles") ||
                desc.contains("clear all") ||
                desc.contains("no notifications") ||
                desc.contains("qs_")
            ) {
                if (useWindowCheck && _shadeExpandedFlow.value &&
                    detectShadeFromInteractiveWindows(cachedWindowsProvider) == false
                ) {
                    return false
                }
                if (desc.contains("quick") || desc.contains("control center") || desc.contains("edit tiles")) {
                    qsPanelModeActive = true
                } else if (desc.contains("notification") || desc.contains("clear all")) {
                    qsPanelModeActive = false
                } else if (!_shadeExpandedFlow.value) {
                    qsPanelModeActive = true
                }
                return true
            }
            if (useWindowCheck || cls.contains("compose") || cls.contains("qs")) {
                detectShadeFromInteractiveWindows(cachedWindowsProvider)?.let { return it }
            }
        } else if (pkg != null && pkg != packageName) {
            if (useWindowCheck && _shadeExpandedFlow.value) {
                if (detectShadeFromInteractiveWindows(cachedWindowsProvider) == true) {
                    return true
                }
            }
            return false
        } else if (pkg == packageName && useWindowCheck) {
            detectShadeFromInteractiveWindows(cachedWindowsProvider)?.let { return it }
        }
        return _shadeExpandedFlow.value
    }

    private var cachedDemoArtwork: Bitmap? = null

    private fun getOrCreateDemoArtwork(): Bitmap {
        cachedDemoArtwork?.takeIf { !it.isRecycled }?.let { return it }
        val w = 420
        val h = 240
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                intArrayOf(
                    Color.parseColor("#4C1D24"),
                    Color.parseColor("#7F1D1D"),
                    Color.parseColor("#1E1B2E")
                ),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bg)
        val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.28f, h * 0.34f, w * 0.52f,
                intArrayOf(Color.argb(145, 244, 63, 94), Color.argb(0, 244, 63, 94)),
                null,
                Shader.TileMode.CLAMP
            )
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), glow)
        val glow2 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.80f, h * 0.28f, w * 0.44f,
                intArrayOf(Color.argb(120, 251, 146, 60), Color.argb(0, 251, 146, 60)),
                null,
                Shader.TileMode.CLAMP
            )
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), glow2)
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            color = Color.argb(52, 255, 255, 255)
        }
        c.drawCircle(w * 0.5f, h * 0.48f, 76f, ringPaint)
        c.drawCircle(w * 0.5f, h * 0.48f, 118f, ringPaint)
        cachedDemoArtwork = bmp
        return bmp
    }

    private fun buildDemoMediaSnapshot(): ActiveMediaSnapshot {
        return ActiveMediaSnapshot(
            packageName = "com.spotify.music",
            appName = "Spotify",
            appIcon = null,
            artwork = getOrCreateDemoArtwork(),
            title = "Midnight Horizon · Live Session Mix",
            artist = "Neon Pulse",
            accentColor = Color.parseColor("#EF4444"),
            isPlaying = true,
            positionMs = 1_373_000L,
            durationMs = 3_652_000L,
            playbackSpeed = 1f,
            positionUpdateTimeElapsedMs = android.os.SystemClock.elapsedRealtime(),
            canSeek = true,
            canSkipPrev = true,
            canSkipNext = true,
            contentIntent = null,
            sessionCount = 1,
            activeSessionIndex = 0,
            outputDeviceName = "This phone",
            canRewindFastForward = true,
            hasCustomAction = false
        )
    }

    private fun handleToggleMediaCard(allowDemoPreview: Boolean = false) {
        if (mediaCardView != null && !mediaCardDismissing) {
            dismissMediaCard(animated = true)
            return
        }
        val sinceOutsideDismiss = SystemClock.elapsedRealtime() - lastMediaCardOutsideDismissElapsedMs
        if (!allowDemoPreview && lastMediaCardOutsideDismissElapsedMs > 0L && sinceOutsideDismiss in 0L..380L) {
            lastMediaCardOutsideDismissElapsedMs = 0L
            return
        }
        val liveSnap = StatusCraftNotificationListener.activeMediaSnapshot
        val mp = OverlayRenderBus.snapshot.config.mediaPlayer
        if (liveSnap != null) {
            mediaCardShowingDemo = false
            showMediaCard(liveSnap, mp)
        } else if (allowDemoPreview) {
            mediaCardShowingDemo = true
            showMediaCard(buildDemoMediaSnapshot(), mp)
        }
    }

    private fun showMediaCard(
        mediaSnap: ActiveMediaSnapshot,
        mp: MediaPlayerConfig,
        fromStackFlip: Boolean = false
    ) {
        detachDynamicIslandAlertImmediate()
        detachDynamicIslandLivePillImmediate()
        detachLiveActivityCardImmediate()
        detachMediaCardImmediate()
        mediaCardDismissing = false
        pendingStackFlipSwitch = false
        lastMediaCardOutsideDismissElapsedMs = 0L

        val displayW = windowManager.currentWindowMetrics.bounds.width()
        val cardW = (displayW - dp(24)).coerceIn(dp(280), dp(412))
        val topMargin = resolveStatusBarHeightPx() + dp(8)

        val card = OneUiMediaCardView(
            context = this,
            onDismissRequested = { fromOutsideTouch ->
                if (fromOutsideTouch) {
                    lastMediaCardOutsideDismissElapsedMs = SystemClock.elapsedRealtime()
                }
                dismissMediaCard(animated = true)
            },
            onOpenAppRequested = {
                val isDemo = mediaCardShowingDemo
                dismissMediaCard(animated = false)
                if (!isDemo) {
                    StatusCraftNotificationListener.openActiveMediaApp(this)
                }
            },
            onCycleActivity = { next ->
                if (!mediaCardShowingDemo && StatusCraftNotificationListener.activeLivePills.size > 1) {
                    scheduleMediaAutoDismiss(OverlayRenderBus.snapshot.config.mediaPlayer)
                    pendingStackFlipSwitch = true
                    StatusCraftNotificationListener.cycleActiveLivePill(next = next)
                }
            },
            onUserInteraction = {
                scheduleMediaAutoDismiss(OverlayRenderBus.snapshot.config.mediaPlayer)
            }
        )
        card.bindSnapshot(mediaSnap, mp)

        val shownViaBlurDialog = try {
            val dialog = FloatingGlassOverlayDialog(
                serviceContext = this,
                cardView = card,
                windowType = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                cardWidthPx = cardW,
                topMarginPx = topMargin,
                onOutsideTouch = {
                    lastMediaCardOutsideDismissElapsedMs = SystemClock.elapsedRealtime()
                    dismissMediaCard(animated = true)
                }
            )
            dialog.show()
            mediaCardDialog = dialog
            mediaCardView = card
            mediaCardParams = dialog.window?.attributes
            true
        } catch (_: Throwable) {
            mediaCardDialog = null
            (card.parent as? ViewGroup)?.removeView(card)
            card.resetBlurWindowHost()
            false
        }

        if (!shownViaBlurDialog) {
            val lp = WindowManager.LayoutParams(
                cardW,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = topMargin
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    fitInsetsTypes = 0
                }
            }
            try {
                windowManager.addView(card, lp)
                mediaCardView = card
                mediaCardParams = lp
            } catch (_: Throwable) {
                mediaCardView = null
                mediaCardParams = null
                mediaCardShowingDemo = false
                return
            }
        }

        if (fromStackFlip) {
            card.playStackFlipEnterAnimation()
        } else {
            card.playEnterAnimation(
                fromDynamicIsland = OverlayRenderBus.snapshot.config.usesDynamicIslandLiveActivities()
            )
        }
        syncMediaProgressTicker(mediaSnap, mp)
        scheduleMediaAutoDismiss(mp)
    }

    private fun syncMediaProgressTicker(mediaSnap: ActiveMediaSnapshot?, mp: MediaPlayerConfig) {
        mainHandler.removeCallbacks(mediaProgressTicker)
        if (mediaCardView != null &&
            !mediaCardShowingDemo &&
            mediaSnap != null &&
            mediaSnap.isPlaying &&
            mediaSnap.durationMs > 0L &&
            mp.showProgressBar
        ) {
            mainHandler.postDelayed(mediaProgressTicker, 500L)
        }
    }

    private fun scheduleMediaAutoDismiss(mp: MediaPlayerConfig) {
        mainHandler.removeCallbacks(mediaAutoDismissRunnable)
        val secs = mp.autoDismissSec.coerceIn(0, 30)
        if (mediaCardView != null && secs > 0) {
            mainHandler.postDelayed(mediaAutoDismissRunnable, secs * 1000L)
        }
    }

    private fun dismissMediaCard(animated: Boolean) {
        val card = mediaCardView ?: return
        mainHandler.removeCallbacks(mediaProgressTicker)
        mainHandler.removeCallbacks(mediaAutoDismissRunnable)
        if (!animated || mediaCardDismissing) {
            detachMediaCardImmediate()
            restoreCompactIslandIfApplicable()
            return
        }
        mediaCardDismissing = true
        val fromIsland = OverlayRenderBus.snapshot.config.usesDynamicIslandLiveActivities()
        card.playExitAnimation(fromDynamicIsland = fromIsland) {
            detachMediaCardImmediate()
            restoreCompactIslandIfApplicable()
        }
    }

    private fun detachMediaCardImmediate() {
        mainHandler.removeCallbacks(mediaProgressTicker)
        mainHandler.removeCallbacks(mediaAutoDismissRunnable)
        mediaCardDismissing = false
        mediaCardShowingDemo = false
        val dialog = mediaCardDialog
        mediaCardDialog = null
        if (dialog != null) {
            try {
                dialog.window?.decorView?.animate()?.cancel()
                mediaCardView?.cancelAllAnimations()
                dialog.dismiss()
            } catch (_: Throwable) {
            }
        } else {
            mediaCardView?.let { v ->
                try {
                    v.cancelAllAnimations()
                    windowManager.removeView(v)
                } catch (_: Throwable) {
                }
            }
        }
        mediaCardView = null
        mediaCardParams = null
    }

    private fun handleToggleLiveActivityCard() {
        if (liveCardView != null && !liveCardDismissing) {
            dismissLiveActivityCard(animated = true)
            return
        }
        val sinceOutsideDismiss = SystemClock.elapsedRealtime() - lastLiveCardOutsideDismissElapsedMs
        if (lastLiveCardOutsideDismissElapsedMs > 0L && sinceOutsideDismiss in 0L..380L) {
            lastLiveCardOutsideDismissElapsedMs = 0L
            return
        }
        val pill = StatusCraftNotificationListener.activeLivePill ?: return
        val mp = OverlayRenderBus.snapshot.config.mediaPlayer
        showLiveActivityCard(pill, mp)
    }

    private fun showLiveActivityCard(
        pill: LiveNotificationPill,
        mp: MediaPlayerConfig,
        fromStackFlip: Boolean = false
    ) {
        detachDynamicIslandAlertImmediate()
        detachDynamicIslandLivePillImmediate()
        detachMediaCardImmediate()
        detachLiveActivityCardImmediate()
        liveCardDismissing = false
        pendingStackFlipSwitch = false
        lastLiveCardOutsideDismissElapsedMs = 0L

        val displayW = windowManager.currentWindowMetrics.bounds.width()
        val cardW = (displayW - dp(24)).coerceIn(dp(276), dp(396))
        val topMargin = resolveStatusBarHeightPx() + dp(8)
        val oneUi95Style = OverlayRenderBus.snapshot.config.dynamicIsland.compactLiveStyle == "oneui95_now_island"

        val card = FloatingLivePillCardView(
            context = this,
            onDismissRequested = { fromOutsideTouch ->
                if (fromOutsideTouch) {
                    lastLiveCardOutsideDismissElapsedMs = SystemClock.elapsedRealtime()
                }
                dismissLiveActivityCard(animated = true)
            },
            onOpenAppRequested = {
                dismissLiveActivityCard(animated = false)
                val opened = StatusCraftNotificationListener.openActiveLivePill(this)
                if (!opened) {
                    expandNotificationsShade()
                }
            },
            onActionClicked = { pillKey, actionIndex, action ->
                scheduleLiveCardAutoDismiss(OverlayRenderBus.snapshot.config.mediaPlayer)
                StatusCraftNotificationListener.triggerLivePillAction(
                    context = this,
                    action = action,
                    pillKey = pillKey,
                    actionIndex = actionIndex
                )
            },
            onCycleActivity = { next ->
                scheduleLiveCardAutoDismiss(OverlayRenderBus.snapshot.config.mediaPlayer)
                pendingStackFlipSwitch = true
                StatusCraftNotificationListener.cycleActiveLivePill(next = next)
            },
            onUserInteraction = {
                scheduleLiveCardAutoDismiss(OverlayRenderBus.snapshot.config.mediaPlayer)
            },
            onSwipeDismissStarted = {
                mainHandler.removeCallbacks(liveCardChronoTicker)
                mainHandler.removeCallbacks(liveCardAutoDismissRunnable)
                liveCardDismissing = true
            },
            onSwipeDismissSports = { dismissedPill ->
                detachLiveActivityCardImmediate()
                StatusCraftNotificationListener.dismissLiveSportsPill(dismissedPill)
                restoreCompactIslandIfApplicable()
            }
        )
        card.bindPill(pill, mp, oneUi95Style = oneUi95Style)

        val shownViaBlurDialog = try {
            val dialog = FloatingGlassOverlayDialog(
                serviceContext = this,
                cardView = card,
                windowType = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                cardWidthPx = cardW,
                topMarginPx = topMargin,
                onOutsideTouch = {
                    lastLiveCardOutsideDismissElapsedMs = SystemClock.elapsedRealtime()
                    dismissLiveActivityCard(animated = true)
                }
            )
            dialog.show()
            liveCardDialog = dialog
            liveCardView = card
            liveCardParams = dialog.window?.attributes
            true
        } catch (_: Throwable) {
            liveCardDialog = null
            (card.parent as? ViewGroup)?.removeView(card)
            card.resetBlurWindowHost()
            false
        }

        if (!shownViaBlurDialog) {
            val lp = WindowManager.LayoutParams(
                cardW,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = topMargin
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    fitInsetsTypes = 0
                }
            }
            try {
                windowManager.addView(card, lp)
                liveCardView = card
                liveCardParams = lp
            } catch (_: Throwable) {
                liveCardView = null
                liveCardParams = null
                return
            }
        }

        if (fromStackFlip) {
            card.playStackFlipEnterAnimation()
        } else {
            card.playEnterAnimation(
                fromDynamicIsland = OverlayRenderBus.snapshot.config.usesDynamicIslandLiveActivities()
            )
        }
        syncLiveCardChronoTicker(pill)
        scheduleLiveCardAutoDismiss(mp)
    }

    private fun syncLiveCardChronoTicker(pill: LiveNotificationPill?) {
        mainHandler.removeCallbacks(liveCardChronoTicker)
        if (liveCardView != null && pill != null && pill.chronometerBaseMs > 0L) {
            mainHandler.postDelayed(liveCardChronoTicker, 1000L)
        }
    }

    private fun scheduleLiveCardAutoDismiss(mp: MediaPlayerConfig) {
        mainHandler.removeCallbacks(liveCardAutoDismissRunnable)
        val secs = mp.autoDismissSec.coerceIn(0, 30)
        val resolvedSecs = if (secs > 0) secs else 10
        if (liveCardView != null) {
            mainHandler.postDelayed(liveCardAutoDismissRunnable, resolvedSecs * 1000L)
        }
    }

    private fun dismissLiveActivityCard(animated: Boolean) {
        val card = liveCardView ?: return
        mainHandler.removeCallbacks(liveCardChronoTicker)
        mainHandler.removeCallbacks(liveCardAutoDismissRunnable)
        if (!animated || liveCardDismissing) {
            detachLiveActivityCardImmediate()
            restoreCompactIslandIfApplicable()
            return
        }
        liveCardDismissing = true
        val fromIsland = OverlayRenderBus.snapshot.config.usesDynamicIslandLiveActivities()
        card.playExitAnimation(fromDynamicIsland = fromIsland) {
            detachLiveActivityCardImmediate()
            restoreCompactIslandIfApplicable()
        }
    }

    private fun detachLiveActivityCardImmediate() {
        mainHandler.removeCallbacks(liveCardChronoTicker)
        mainHandler.removeCallbacks(liveCardAutoDismissRunnable)
        liveCardDismissing = false
        val dlg = liveCardDialog
        liveCardDialog = null
        if (dlg != null) {
            try {
                dlg.window?.decorView?.animate()?.cancel()
                liveCardView?.cancelAllAnimations()
                dlg.dismiss()
            } catch (_: Throwable) {
            }
        } else {
            liveCardView?.let { v ->
                try {
                    v.cancelAllAnimations()
                    windowManager.removeView(v)
                } catch (_: Throwable) {
                }
            }
        }
        liveCardView = null
        liveCardParams = null
    }

    private fun computeIslandAlertWidthPx(
        alert: IslandAlertEvent,
        di: dev.statuscraft.oneui9.model.DynamicIslandConfig
    ): Int {
        val displayW = windowManager.currentWindowMetrics.bounds.width()
        val baseW = if (alert.isSystemEvent || (di.alertLayout == "compact_brief" && !alert.isIncomingCall)) {
            (displayW - dp(56)).coerceIn(dp(248), dp(352))
        } else {
            (displayW - dp(24)).coerceIn(dp(284), dp(404))
        }
        return (baseW * di.widthScale.coerceIn(0.80f, 1.50f)).toInt()
            .coerceIn(dp(220), (displayW - dp(8)).coerceAtLeast(dp(240)))
    }

    private fun updateIslandAlertWindowWidth(
        alert: IslandAlertEvent,
        di: dev.statuscraft.oneui9.model.DynamicIslandConfig
    ) {
        val scaledW = computeIslandAlertWidthPx(alert, di)
        val topAnchorY = resolveDynamicIslandAnchorY(di)
        val dialog = islandAlertDialog
        if (dialog != null) {
            try {
                dialog.updateWidth(scaledW, topAnchorY)
                islandAlertParams = dialog.window?.attributes
            } catch (_: Throwable) {
            }
            return
        }
        val view = islandAlertView ?: return
        val lp = islandAlertParams ?: return
        if (lp.width != scaledW || lp.y != topAnchorY) {
            lp.width = scaledW
            lp.y = topAnchorY
            try {
                windowManager.updateViewLayout(view, lp)
            } catch (_: Throwable) {
            }
        }
    }

    private fun resolveDynamicIslandAnchorY(di: dev.statuscraft.oneui9.model.DynamicIslandConfig): Int {
        val cutoutTopPx = try {
            val metrics = windowManager.currentWindowMetrics
            val displayW = metrics.bounds.width().coerceAtLeast(resources.displayMetrics.widthPixels)
            val cutout = metrics.windowInsets.displayCutout
            val centerRect = cutout?.boundingRects?.firstOrNull { r ->
                r.top <= dp(24) && r.centerX() in (displayW * 0.30f).toInt()..(displayW * 0.70f).toInt()
            }
            centerRect?.top ?: dp(6)
        } catch (_: Throwable) {
            dp(6)
        }
        return (cutoutTopPx + dp(di.offsetYDp)).coerceAtLeast(0)
    }

    private fun enqueueDynamicIslandAlert(alert: IslandAlertEvent) {
        val existingIdx = islandAlertQueue.indexOfFirst { it.key == alert.key }
        if (existingIdx >= 0) {
            islandAlertQueue[existingIdx] = alert
        } else {
            while (islandAlertQueue.size >= 6) {
                islandAlertQueue.removeFirst()
            }
            islandAlertQueue.addLast(alert)
        }
        islandAlertView?.setQueuedCount(islandAlertQueue.size)
    }

    private fun advanceOrDismissDynamicIslandAlert(animated: Boolean) {
        val di = OverlayRenderBus.snapshot.config.dynamicIsland
        if (islandAlertQueue.isNotEmpty()) {
            val next = if (_shadeExpandedFlow.value) {
                val idx = islandAlertQueue.indexOfFirst { it.isSystemEvent || it.isIncomingCall }
                if (idx >= 0) {
                    islandAlertQueue.removeAt(idx)
                } else {
                    islandAlertQueue.clear()
                    null
                }
            } else if (di.enableAlertQueue) {
                islandAlertQueue.removeFirst()
            } else {
                // Even if user disabled general alert queueing, flush a notification deferred solely
                // so it wouldn't clobber an active system event pill.
                islandAlertQueue.removeFirst()
            }
            if (next != null) {
                val existing = islandAlertView
                if (existing != null && !islandAlertDismissing) {
                    val isKeyguardNow = OverlayRenderBus.lockScreenActive || isSystemKeyguardLocked()
                    val redactContent = isKeyguardNow && di.hideContentOnLockScreen && !next.isTestDemo && !next.isSystemEvent
                    islandAlertCurrent = next
                    updateIslandAlertWindowWidth(next, di)
                    existing.bindAlert(next, di, redactContent, resetExpansion = true, queuedCount = islandAlertQueue.size)
                    existing.playUpdatePulseAnimation()
                    scheduleDynamicIslandAutoHide(next, di, extended = false)
                    return
                }
                showDynamicIslandAlert(next, di, forceShow = true)
                return
            }
        }
        dismissDynamicIslandAlert(animated = animated)
    }

    private fun showDynamicIslandAlert(
        alert: IslandAlertEvent,
        di: dev.statuscraft.oneui9.model.DynamicIslandConfig,
        forceShow: Boolean
    ) {
        if (!forceShow) {
            if (isDisplayOffOrDozeNow()) return
            // Hardware system events (Ringer / Bluetooth / Charging) are compact cutout pills
            // that should still surface when toggled from Quick Settings tiles or while shade is open.
            if (_shadeExpandedFlow.value && !alert.isSystemEvent && !alert.isIncomingCall) return
            val isKeyguardNow = OverlayRenderBus.lockScreenActive || isSystemKeyguardLocked()
            if (isKeyguardNow && di.hideOnLockScreen && !alert.isIncomingCall) return
            if (di.hideInFullscreen && OverlayRenderBus.fullscreenActive && !alert.isIncomingCall) return
            if (islandAlertView?.isIncomingCallActive() == true && !alert.isIncomingCall) return
        }

        detachMediaCardImmediate()
        detachLiveActivityCardImmediate()
        detachDynamicIslandLivePillImmediate()

        val isKeyguardNow = OverlayRenderBus.lockScreenActive || isSystemKeyguardLocked()
        val redactContent = isKeyguardNow && di.hideContentOnLockScreen && !alert.isTestDemo && !alert.isSystemEvent

        val existing = islandAlertView
        if (existing != null && !islandAlertDismissing) {
            val current = islandAlertCurrent
            val sameSlot = current != null && (
                current.key == alert.key ||
                    (alert.isSystemEvent && current.isSystemEvent && alert.systemEventType == current.systemEventType)
                )
            // Never let a concurrent regular notification (e.g. Google Fast Pair or charging
            // notification) immediately overwrite an active hardware system event pill.
            if (!forceShow && !alert.isIncomingCall && !sameSlot && current != null &&
                current.isSystemEvent && !alert.isSystemEvent
            ) {
                enqueueDynamicIslandAlert(alert)
                return
            }
            val shouldQueue = !forceShow &&
                !alert.isIncomingCall &&
                !sameSlot &&
                di.enableAlertQueue &&
                current != null &&
                !current.isSystemEvent &&
                !alert.isSystemEvent
            if (shouldQueue) {
                enqueueDynamicIslandAlert(alert)
                return
            }
            if (!forceShow && current != null && !current.isSystemEvent && !current.isIncomingCall &&
                alert.isSystemEvent && di.enableAlertQueue
            ) {
                if (islandAlertQueue.none { it.key == current.key }) {
                    while (islandAlertQueue.size >= 6) {
                        islandAlertQueue.removeLast()
                    }
                    islandAlertQueue.addFirst(current)
                }
            }
            islandAlertCurrent = alert
            updateIslandAlertWindowWidth(alert, di)
            existing.bindAlert(alert, di, redactContent, resetExpansion = true, queuedCount = islandAlertQueue.size)
            existing.playUpdatePulseAnimation()
            scheduleDynamicIslandAutoHide(alert, di, extended = false)
            return
        }

        detachDynamicIslandAlertImmediate()
        islandAlertDismissing = false
        islandAlertCurrent = alert

        val scaledW = computeIslandAlertWidthPx(alert, di)
        val topAnchorY = resolveDynamicIslandAnchorY(di)

        val view = DynamicIslandAlertView(
            context = this,
            onCollapseRequested = {
                islandAlertQueue.clear()
                dismissDynamicIslandAlert(animated = true)
            },
            onSwipeDismissRequested = { dismissedAlert ->
                val latestDi = OverlayRenderBus.snapshot.config.dynamicIsland
                if (latestDi.swipeDismissCancelsNotification && !dismissedAlert.isSystemEvent) {
                    StatusCraftNotificationListener.dismissIslandAlertNotification(dismissedAlert.key)
                }
                if (latestDi.enableAlertQueue && islandAlertQueue.isNotEmpty()) {
                    val next = islandAlertQueue.removeFirst()
                    detachDynamicIslandAlertImmediate()
                    showDynamicIslandAlert(next, latestDi, forceShow = true)
                } else {
                    detachDynamicIslandAlertImmediate()
                    restoreCompactIslandIfApplicable()
                }
            },
            onOpenAlertRequested = { tappedAlert ->
                islandAlertQueue.clear()
                dismissDynamicIslandAlert(animated = false)
                if (!tappedAlert.isSystemEvent) {
                    StatusCraftNotificationListener.openIslandAlert(this, tappedAlert)
                }
            },
            onActionClicked = { actionAlert, action ->
                islandAlertQueue.clear()
                dismissDynamicIslandAlert(animated = false)
                StatusCraftNotificationListener.triggerIslandAlertAction(this, actionAlert.key, action)
            },
            onQuickReplySent = { replyAlert, replyText ->
                StatusCraftNotificationListener.sendIslandQuickReply(this, replyAlert, replyText)
                advanceOrDismissDynamicIslandAlert(animated = true)
            },
            onFocusModeChanged = { focusable ->
                setIslandAlertFocusable(focusable)
                if (focusable) {
                    mainHandler.removeCallbacks(islandAutoHideRunnable)
                } else {
                    val latestDi = OverlayRenderBus.snapshot.config.dynamicIsland
                    scheduleDynamicIslandAutoHide(islandAlertCurrent ?: alert, latestDi, extended = true)
                }
            },
            onExpandedByUser = {
                val latestDi = OverlayRenderBus.snapshot.config.dynamicIsland
                scheduleDynamicIslandAutoHide(islandAlertCurrent ?: alert, latestDi, extended = true)
            },
            onAdvanceQueuedAlert = {
                advanceOrDismissDynamicIslandAlert(animated = true)
            }
        )
        view.bindAlert(alert, di, redactContent, resetExpansion = true)
        view.setQueuedCount(islandAlertQueue.size)

        val shownViaBlurDialog = if (DynamicIslandAlertView.prefersBlurWindowHost(di)) {
            try {
                val dialog = FloatingGlassOverlayDialog(
                    serviceContext = this,
                    cardView = view,
                    windowType = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    cardWidthPx = scaledW,
                    topMarginPx = topAnchorY,
                    onOutsideTouch = {
                        if (view.isReplyModeActive()) {
                            view.dismissQuickReplyBar()
                        } else if (!view.isIncomingCallActive()) {
                            islandAlertQueue.clear()
                            dismissDynamicIslandAlert(animated = true)
                        }
                    },
                    allowNoLimits = true
                )
                dialog.show()
                islandAlertDialog = dialog
                islandAlertView = view
                islandAlertParams = dialog.window?.attributes
                true
            } catch (_: Throwable) {
                islandAlertDialog = null
                (view.parent as? ViewGroup)?.removeView(view)
                view.resetBlurWindowHost()
                false
            }
        } else {
            false
        }

        if (!shownViaBlurDialog) {
            val lp = WindowManager.LayoutParams(
                scaledW,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = topAnchorY
                softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    fitInsetsTypes = 0
                }
            }

            try {
                windowManager.addView(view, lp)
                islandAlertView = view
                islandAlertParams = lp
            } catch (_: Throwable) {
                islandAlertView = null
                islandAlertParams = null
                islandAlertCurrent = null
                return
            }
        }

        view.playEnterAnimation()
        scheduleDynamicIslandAutoHide(alert, di, extended = false)
    }

    private fun setIslandAlertFocusable(focusable: Boolean) {
        val dialog = islandAlertDialog
        if (dialog != null) {
            try {
                dialog.setFocusableForInput(focusable)
            } catch (_: Throwable) {
            }
            return
        }
        val view = islandAlertView ?: return
        val params = islandAlertParams ?: return
        val flag = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        val newFlags = if (focusable) {
            params.flags and flag.inv()
        } else {
            params.flags or flag
        }
        if (newFlags != params.flags) {
            params.flags = newFlags
            params.softInputMode = if (focusable) {
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or
                    WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
            } else {
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
            }
            try {
                windowManager.updateViewLayout(view, params)
            } catch (_: Throwable) {
            }
        }
    }

    private fun scheduleDynamicIslandAutoHide(
        alert: IslandAlertEvent,
        di: dev.statuscraft.oneui9.model.DynamicIslandConfig,
        extended: Boolean
    ) {
        mainHandler.removeCallbacks(islandAutoHideRunnable)
        if (alert.isIncomingCall || islandAlertView?.isReplyModeActive() == true) return
        val delayMs = if (alert.autoHideOverrideMs > 0L && !extended) {
            alert.autoHideOverrideMs.coerceIn(1500L, 10000L)
        } else {
            val baseSec = di.autoHideSeconds.coerceIn(2, 10)
            val timeoutSec = if (extended) maxOf(baseSec, 10) else baseSec
            timeoutSec * 1000L
        }
        if (islandAlertView != null) {
            mainHandler.postDelayed(islandAutoHideRunnable, delayMs)
        }
    }

    private fun dismissDynamicIslandAlert(animated: Boolean) {
        val view = islandAlertView ?: return
        mainHandler.removeCallbacks(islandAutoHideRunnable)
        view.releaseFocusIfNeeded()
        if (!animated || islandAlertDismissing) {
            detachDynamicIslandAlertImmediate()
            restoreCompactIslandIfApplicable()
            return
        }
        islandAlertDismissing = true
        view.playCollapseAnimation {
            detachDynamicIslandAlertImmediate()
            restoreCompactIslandIfApplicable()
        }
    }

    private fun detachDynamicIslandAlertImmediate() {
        mainHandler.removeCallbacks(islandAutoHideRunnable)
        islandAlertDismissing = false
        islandAlertCurrent = null
        val dialog = islandAlertDialog
        islandAlertDialog = null
        if (dialog != null) {
            try {
                islandAlertView?.releaseFocusIfNeeded()
                dialog.window?.decorView?.animate()?.cancel()
                islandAlertView?.cancelAllAnimations()
                dialog.dismiss()
            } catch (_: Throwable) {
            }
        } else {
            islandAlertView?.let { v ->
                try {
                    v.releaseFocusIfNeeded()
                    v.cancelAllAnimations()
                    windowManager.removeView(v)
                } catch (_: Throwable) {
                }
            }
        }
        islandAlertView = null
        islandAlertParams = null
    }

    private fun restoreCompactIslandIfApplicable() {
        val snap = OverlayRenderBus.snapshot
        if (!snap.running) return
        val isLocked = OverlayRenderBus.lockScreenActive
        val isKeyguardNow = isLocked || isSystemKeyguardLocked()
        val contextHidden = shouldHideOverlayByContext(snap.config)
        syncDynamicIslandLivePill(snap, contextHidden, isKeyguardNow)
    }

    private fun resolveCenterCutoutBoundsPx(): android.graphics.Rect? {
        return try {
            val metrics = windowManager.currentWindowMetrics
            val displayW = metrics.bounds.width().coerceAtLeast(resources.displayMetrics.widthPixels)
            val cutout = metrics.windowInsets.displayCutout ?: return null
            val minCenter = (displayW * 0.30f).toInt()
            val maxCenter = (displayW * 0.70f).toInt()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val path = cutout.cutoutPath
                if (path != null && !path.isEmpty) {
                    val f = android.graphics.RectF()
                    path.computeBounds(f, true)
                    val cx = f.centerX().toInt()
                    if (f.top <= dp(24) && cx in minCenter..maxCenter && f.width() > 0f) {
                        return android.graphics.Rect(
                            f.left.toInt(),
                            f.top.toInt(),
                            kotlin.math.ceil(f.right.toDouble()).toInt(),
                            kotlin.math.ceil(f.bottom.toDouble()).toInt()
                        )
                    }
                }
            }
            cutout.boundingRects.firstOrNull { r ->
                r.top <= dp(24) && r.centerX() in minCenter..maxCenter
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun resolveCenterCutoutWidthPx(): Int {
        val rect = resolveCenterCutoutBoundsPx()
        return (rect?.width() ?: dp(26)).coerceIn(dp(22), dp(52))
    }

    private fun resolveCenterCutoutCenterOffsetXPx(): Int {
        return try {
            val metrics = windowManager.currentWindowMetrics
            val displayW = metrics.bounds.width().coerceAtLeast(resources.displayMetrics.widthPixels)
            val rect = resolveCenterCutoutBoundsPx() ?: return 0
            rect.centerX() - (displayW / 2)
        } catch (_: Throwable) {
            0
        }
    }

    private fun resolveDynamicIslandLiveAnchorY(
        di: dev.statuscraft.oneui9.model.DynamicIslandConfig,
        pillHeightPx: Int
    ): Int {
        val rect = resolveCenterCutoutBoundsPx()
        val baseTop = when {
            rect != null && rect.top > 0 ->
                rect.centerY() - (pillHeightPx / 2) - dp(1)
            rect != null && rect.bottom > pillHeightPx ->
                (rect.bottom - pillHeightPx - dp(1)).coerceIn(dp(4), dp(12))
            else -> dp(6)
        }
        return (baseTop + dp(di.offsetYDp)).coerceAtLeast(0)
    }

    private fun resolveDynamicIslandMaxRightTextWidthPx(
        snap: OverlayRenderBus.Snapshot,
        bridgeWidthPx: Int,
        isOneUi95: Boolean
    ): Int {
        return try {
            val metrics = windowManager.currentWindowMetrics
            val displayW = metrics.bounds.width().coerceAtLeast(resources.displayMetrics.widthPixels)
            val cutoutCenterX = resolveCenterCutoutBoundsPx()?.centerX() ?: (displayW / 2)
            val rightClusterW = StatusBarRenderer.measureWidthPx(
                density = resources.displayMetrics.density,
                config = snap.config,
                sim = resolveEffectiveSim(snap)
            )
            val rightOffsetX = dp(snap.config.overlayOffsetX).coerceAtLeast(0)
            val rightClusterLeftPx = displayW - rightOffsetX - rightClusterW
            val rightChrome = dp(if (isOneUi95) 9 else 10) + dp(4)
            val clearanceGap = dp(8)
            val available = rightClusterLeftPx - cutoutCenterX - (bridgeWidthPx / 2) - rightChrome - clearanceGap
            available.coerceAtLeast(dp(36))
        } catch (_: Throwable) {
            0
        }
    }

    private fun updateDynamicIslandLiveWindowPosition(
        view: DynamicIslandLiveView,
        topAnchorY: Int? = null,
        precomputedAlignmentOffsetXPx: Int? = null
    ) {
        val lp = islandLiveParams ?: return
        val alignOffsetX = precomputedAlignmentOffsetXPx ?: view.computeCutoutAlignmentOffsetXPx()
        val targetX = resolveCenterCutoutCenterOffsetXPx() + alignOffsetX
        val targetY = topAnchorY ?: lp.y
        if (lp.x != targetX || lp.y != targetY) {
            lp.x = targetX
            lp.y = targetY
            try {
                windowManager.updateViewLayout(view, lp)
            } catch (_: Throwable) {
            }
        }
    }

    private fun syncDynamicIslandLivePill(
        snap: OverlayRenderBus.Snapshot,
        contextHidden: Boolean,
        isKeyguardNow: Boolean
    ) {
        val cfg = snap.config
        val di = cfg.dynamicIsland
        val basePills = StatusCraftNotificationListener.activeLivePills
        val flashlightActive = di.enabled && di.showFlashlightEvent && (torchEnabled || OverlayRenderBus.flashlightActive)
        val flashlightPill = if (flashlightActive) buildFlashlightLivePill() else null
        val pills = if (flashlightPill != null) basePills + flashlightPill else basePills
        val primary = StatusCraftNotificationListener.activeLivePill ?: pills.firstOrNull()
        val allowLiveOrFlashlight = cfg.usesDynamicIslandLiveActivities() ||
            (di.enabled && primary?.notificationKey == ISLAND_FLASHLIGHT_KEY)
        val shouldShow = snap.running &&
            allowLiveOrFlashlight &&
            primary != null &&
            islandAlertView == null &&
            mediaCardView == null &&
            liveCardView == null &&
            !_shadeExpandedFlow.value &&
            !contextHidden &&
            !isDisplayOffOrDozeNow() &&
            !(isKeyguardNow && di.hideOnLockScreen) &&
            !(di.hideLivePillInFullscreen && OverlayRenderBus.fullscreenActive)

        if (!shouldShow || primary == null) {
            val animateCollapse = !isDisplayOffOrDozeNow() &&
                islandAlertView == null &&
                mediaCardView == null &&
                liveCardView == null &&
                !_shadeExpandedFlow.value
            dismissDynamicIslandLivePill(animated = animateCollapse)
            return
        }

        val isOneUi95 = di.compactLiveStyle == "oneui95_now_island"
        val secondary = when {
            flashlightPill != null && primary.notificationKey != ISLAND_FLASHLIGHT_KEY -> flashlightPill
            !isOneUi95 && di.showSplitBubble && pills.size >= 2 ->
                pills.firstOrNull { it.notificationKey != primary.notificationKey }
            else -> null
        }
        val bridgeWidthPx = if (isOneUi95) {
            (resolveCenterCutoutWidthPx() + dp(6)).coerceIn(dp(26), dp(48))
        } else {
            (resolveCenterCutoutWidthPx() + dp(12)).coerceIn(dp(36), dp(64))
        }
        val pillHeightPx = (dp(if (isOneUi95) 27 else 28) * di.heightScale.coerceIn(0.85f, 1.60f)).toInt()
            .coerceIn(dp(23), dp(46))
        val topAnchorY = resolveDynamicIslandLiveAnchorY(di, pillHeightPx)
        val maxRightWingTextPx = resolveDynamicIslandMaxRightTextWidthPx(snap, bridgeWidthPx, isOneUi95)

        val existing = islandLiveView
        if (existing != null && !islandLiveDismissing) {
            existing.bindLiveActivities(primary, secondary, di, bridgeWidthPx, maxRightWingTextPx)
            val (alignOffsetX, reservedHalfW) = existing.measureCutoutMetrics()
            updateDynamicIslandLiveWindowPosition(existing, topAnchorY, alignOffsetX)
            OverlayRenderBus.setCompactIslandHalfWidthPx(reservedHalfW)
            syncDynamicIslandLiveTicker()
            return
        }
        if (islandLiveDismissing) {
            detachDynamicIslandLivePillImmediate()
        }

        val view = DynamicIslandLiveView(
            context = this,
            onTapPrimary = { tappedPill ->
                if (tappedPill.notificationKey == ISLAND_FLASHLIGHT_KEY) {
                    turnOffFlashlight()
                } else if (tappedPill.isMedia && OverlayRenderBus.snapshot.config.mediaPlayer.enabled &&
                    StatusCraftNotificationListener.activeMediaSnapshot != null
                ) {
                    handleToggleMediaCard(allowDemoPreview = false)
                } else {
                    handleToggleLiveActivityCard()
                }
            },
            onLongPressPrimary = { pressedPill ->
                if (pressedPill.notificationKey == ISLAND_FLASHLIGHT_KEY) {
                    turnOffFlashlight()
                } else {
                    StatusCraftNotificationListener.openActiveLivePill(this)
                }
            },
            onSwipeCycle = { next ->
                StatusCraftNotificationListener.cycleActiveLivePill(next = next)
            },
            onTapSecondaryBubble = {
                if (islandLiveView?.currentSecondaryKey() == ISLAND_FLASHLIGHT_KEY) {
                    turnOffFlashlight()
                } else {
                    StatusCraftNotificationListener.cycleActiveLivePill(next = true)
                }
            },
            onLayoutMetricsChanged = {
                islandLiveView?.let { v -> updateDynamicIslandLiveWindowPosition(v) }
            },
            onDoubleTapPrimary = { tappedPill ->
                if (tappedPill.notificationKey == ISLAND_FLASHLIGHT_KEY) {
                    turnOffFlashlight()
                } else if (tappedPill.isMedia) {
                    StatusCraftNotificationListener.toggleActiveMediaPlayPause()
                } else if (tappedPill.actions.isNotEmpty()) {
                    StatusCraftNotificationListener.triggerLivePillAction(
                        this,
                        tappedPill.actions.first(),
                        pillKey = tappedPill.notificationKey,
                        actionIndex = 0
                    )
                }
            },
            onSwipeMediaTrack = { next ->
                StatusCraftNotificationListener.skipActiveMedia(next = next)
            }
        )
        view.bindLiveActivities(primary, secondary, di, bridgeWidthPx, maxRightWingTextPx)
        val (alignOffsetX, reservedHalfW) = view.measureCutoutMetrics()

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = resolveCenterCutoutCenterOffsetXPx() + alignOffsetX
            y = topAnchorY
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fitInsetsTypes = 0
            }
        }

        try {
            windowManager.addView(view, lp)
            islandLiveView = view
            islandLiveParams = lp
            view.playEnterAnimation()
            OverlayRenderBus.setCompactIslandHalfWidthPx(reservedHalfW)
            syncDynamicIslandLiveTicker()
        } catch (_: Throwable) {
            islandLiveView = null
            islandLiveParams = null
            OverlayRenderBus.setCompactIslandHalfWidthPx(0)
        }
    }

    private fun syncDynamicIslandLiveTicker() {
        val v = islandLiveView
        val wantTicker = v != null && v.needsLiveTicker() && !isDisplayOffOrDozeNow()
        if (wantTicker && !islandLiveTickerActive) {
            islandLiveTickerActive = true
            mainHandler.removeCallbacks(islandLiveTickerRunnable)
            mainHandler.postDelayed(islandLiveTickerRunnable, 220L)
        } else if (!wantTicker && islandLiveTickerActive) {
            islandLiveTickerActive = false
            mainHandler.removeCallbacks(islandLiveTickerRunnable)
        }
    }

    private fun dismissDynamicIslandLivePill(animated: Boolean) {
        val v = islandLiveView ?: return
        islandLiveTickerActive = false
        mainHandler.removeCallbacks(islandLiveTickerRunnable)
        if (!animated || islandLiveDismissing) {
            detachDynamicIslandLivePillImmediate()
            return
        }
        islandLiveDismissing = true
        v.playCollapseAnimation {
            detachDynamicIslandLivePillImmediate()
        }
    }

    private fun detachDynamicIslandLivePillImmediate() {
        islandLiveTickerActive = false
        islandLiveDismissing = false
        mainHandler.removeCallbacks(islandLiveTickerRunnable)
        islandLiveView?.let { v ->
            try {
                v.cancelAllAnimations()
                windowManager.removeView(v)
            } catch (_: Throwable) {
            }
        }
        islandLiveView = null
        islandLiveParams = null
        OverlayRenderBus.setCompactIslandHalfWidthPx(0)
    }

    private fun formatMediaTime(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0L) / 1000L)
        val hours = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, mins, secs)
        } else {
            String.format(Locale.US, "%d:%02d", mins, secs)
        }
    }

    private fun safeParseColor(hex: String?, fallback: Int): Int {
        val raw = hex?.trim().orEmpty()
        if (raw.isBlank()) return fallback
        return try {
            Color.parseColor(raw)
        } catch (_: Throwable) {
            fallback
        }
    }

    private fun withAlpha(color: Int, alphaByte: Int): Int {
        return Color.argb(
            alphaByte.coerceIn(0, 255),
            Color.red(color),
            Color.green(color),
            Color.blue(color)
        )
    }

    private fun blendColors(baseColor: Int, tintColor: Int, ratio: Float, alphaByte: Int = 0xF5): Int {
        val r = ratio.coerceIn(0f, 1f)
        val inv = 1f - r
        val red = (Color.red(baseColor) * inv + Color.red(tintColor) * r).toInt().coerceIn(0, 255)
        val green = (Color.green(baseColor) * inv + Color.green(tintColor) * r).toInt().coerceIn(0, 255)
        val blue = (Color.blue(baseColor) * inv + Color.blue(tintColor) * r).toInt().coerceIn(0, 255)
        return Color.argb(alphaByte.coerceIn(0, 255), red, green, blue)
    }

    private fun isLightColor(color: Int): Boolean {
        val lum = 0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color)
        return lum > 168.0
    }

    private inner class MediaCardContainerLayout(context: Context) : LinearLayout(context) {
        private var artwork: Bitmap? = null
        private var useFullBleedArt: Boolean = false
        private var startColor: Int = Color.parseColor("#181D26")
        private var endColor: Int = Color.parseColor("#10131A")
        private var strokeColor: Int = Color.argb(38, 255, 255, 255)
        private var cornerRadiusPx: Float = 28f * resources.displayMetrics.density
        private var cardAlphaByte: Int = 245
        private var scrimStrength: Float = 0.54f
        private var skipFillForLiveBlur: Boolean = false

        private val clipPath = Path()
        private val rectF = RectF()
        private val dstArtRect = RectF()
        private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var cachedScrimShader: LinearGradient? = null
        private var cachedScrimH: Float = -1f
        private var cachedScrimStrength: Float = -1f
        private var cachedFillShader: LinearGradient? = null
        private var cachedFillW: Float = -1f
        private var cachedFillH: Float = -1f
        private var cachedFillStart: Int = 0
        private var cachedFillEnd: Int = 0
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (1f * resources.displayMetrics.density).coerceAtLeast(1f)
        }

        init {
            orientation = VERTICAL
            setWillNotDraw(false)
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    if (view.width > 0 && view.height > 0) {
                        outline.setRoundRect(0, 0, view.width, view.height, cornerRadiusPx)
                    }
                }
            }
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            cachedScrimH = -1f
            cachedFillW = -1f
            cachedFillH = -1f
        }

        fun updateBackdrop(
            art: Bitmap?,
            fullBleedArt: Boolean,
            startBg: Int,
            endBg: Int,
            borderColor: Int,
            cornerPx: Float,
            alphaByte: Int,
            scrimPct: Int,
            skipFillForBlur: Boolean = false
        ) {
            artwork = if (art != null && !art.isRecycled) art else null
            useFullBleedArt = fullBleedArt
            if (startColor != startBg || endColor != endBg) {
                cachedFillW = -1f
                cachedFillH = -1f
            }
            startColor = startBg
            endColor = endBg
            strokeColor = borderColor
            cornerRadiusPx = cornerPx
            cardAlphaByte = alphaByte.coerceIn(96, 255)
            val nextScrim = (scrimPct.coerceIn(20, 85) / 100f)
            if (scrimStrength != nextScrim) {
                cachedScrimStrength = -1f
            }
            scrimStrength = nextScrim
            skipFillForLiveBlur = skipFillForBlur
            invalidateOutline()
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            rectF.set(0f, 0f, w, h)
            clipPath.reset()
            clipPath.addRoundRect(rectF, cornerRadiusPx, cornerRadiusPx, Path.Direction.CW)

            val save = canvas.save()
            canvas.clipPath(clipPath)

            val bmp = artwork
            if (useFullBleedArt && bmp != null && !bmp.isRecycled && bmp.width > 0 && bmp.height > 0) {
                bmpPaint.alpha = cardAlphaByte
                val scale = maxOf(w / bmp.width.toFloat(), h / bmp.height.toFloat())
                val dstW = bmp.width * scale
                val dstH = bmp.height * scale
                val left = (w - dstW) / 2f
                val top = (h - dstH) / 2f
                dstArtRect.set(left, top, left + dstW, top + dstH)
                canvas.drawBitmap(bmp, null, dstArtRect, bmpPaint)

                // Authentic One UI 9 3-stop dark wash scrim: crisp text & frosted controls over any artwork
                if (cachedScrimShader == null || cachedScrimH != h || cachedScrimStrength != scrimStrength) {
                    val topA = ((scrimStrength * 0.72f) * 255f).toInt().coerceIn(55, 190)
                    val midA = ((scrimStrength * 0.96f) * 255f).toInt().coerceIn(80, 215)
                    val botA = ((scrimStrength * 1.56f).coerceAtMost(0.95f) * 255f).toInt().coerceIn(135, 242)
                    cachedScrimShader = LinearGradient(
                        0f, 0f, 0f, h,
                        intArrayOf(
                            Color.argb(topA, 10, 11, 15),
                            Color.argb(midA, 8, 9, 13),
                            Color.argb(botA, 6, 7, 10)
                        ),
                        floatArrayOf(0f, 0.45f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    cachedScrimH = h
                    cachedScrimStrength = scrimStrength
                }
                scrimPaint.shader = cachedScrimShader
                canvas.drawRect(rectF, scrimPaint)
            } else if (!skipFillForLiveBlur) {
                if (cachedFillShader == null || cachedFillW != w || cachedFillH != h ||
                    cachedFillStart != startColor || cachedFillEnd != endColor
                ) {
                    cachedFillShader = LinearGradient(
                        0f, 0f, w, h,
                        startColor,
                        endColor,
                        Shader.TileMode.CLAMP
                    )
                    cachedFillW = w
                    cachedFillH = h
                    cachedFillStart = startColor
                    cachedFillEnd = endColor
                }
                fillPaint.shader = cachedFillShader
                canvas.drawRect(rectF, fillPaint)
            }

            canvas.restoreToCount(save)

            val inset = strokePaint.strokeWidth * 0.5f
            rectF.set(inset, inset, w - inset, h - inset)
            strokePaint.color = strokeColor
            canvas.drawRoundRect(rectF, cornerRadiusPx, cornerRadiusPx, strokePaint)
            super.onDraw(canvas)
        }
    }

    private inner class OneUiMediaCardView(
        context: Context,
        private val onDismissRequested: (Boolean) -> Unit,
        private val onOpenAppRequested: () -> Unit,
        private val onCycleActivity: ((Boolean) -> Unit)? = null,
        private val onUserInteraction: () -> Unit
    ) : FrameLayout(context), BlurHostableOverlayView {
        private val cardContainer: MediaCardContainerLayout
        private val headerRow: LinearLayout
        private val appIconView: RoundedBitmapView
        private val appNameView: TextView
        private val stateBadgeView: TextView
        private val sessionSwitchChip: TextView
        private val outputBtn: VectorIconButton
        private val closeBtn: VectorIconButton
        private val trackRow: LinearLayout
        private val albumArtView: RoundedBitmapView
        private val metaCol: LinearLayout
        private val titleView: TextView
        private val artistView: TextView
        private val tapHintView: TextView
        private val inlineControlsRow: LinearLayout
        private val inlinePrevBtn: VectorIconButton
        private val inlinePlayPauseBtn: VectorIconButton
        private val inlineNextBtn: VectorIconButton
        private val progressRow: LinearLayout
        private val seekBar: MediaSeekBarView
        private val timesRow: LinearLayout
        private val elapsedView: TextView
        private val durationView: TextView
        private val controlsRow: LinearLayout
        private val speedBtn: TextView
        private val prevBtn: VectorIconButton
        private val playPauseBtn: VectorIconButton
        private val nextBtn: VectorIconButton
        private val extraRightBtn: VectorIconButton

        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat().coerceAtLeast(12f)
        private var swipeStartX = 0f
        private var swipeStartY = 0f
        private var touchStartedInSeekBar = false
        private val seekBarLoc = IntArray(2)
        private var currentSnap: ActiveMediaSnapshot? = null
        private var currentMp: MediaPlayerConfig = MediaPlayerConfig()
        private var useSeek15Mode: Boolean = false
        private var demoSpeed: Float = 1f
        private var hostedInBlurWindow: Boolean = false
        private var liveHardwareBlurEnabled: Boolean = false
        private var animationTargetView: View? = null
        private var onGlassSurfaceChanged: ((Drawable, Int) -> Unit)? = null
        private var lastSurfaceDrawable: Drawable? = null
        private var lastSurfaceBlurRadiusPx: Int = 0
        private var pendingEnterRunnable: Runnable? = null
        private var pendingStackFlipRunnable: Runnable? = null

        fun cancelAllAnimations() {
            pendingEnterRunnable?.let { removeCallbacks(it) }
            pendingEnterRunnable = null
            pendingStackFlipRunnable?.let { removeCallbacks(it) }
            pendingStackFlipRunnable = null
            animate().setListener(null).cancel()
            cardContainer.animate().setListener(null).cancel()
            animationTargetView?.animate()?.setListener(null)?.cancel()
        }

        override fun onDetachedFromWindow() {
            cancelAllAnimations()
            super.onDetachedFromWindow()
        }

        override fun configureBlurWindowHost(
            liveBlurEnabled: Boolean,
            animTarget: View?,
            onSurfaceChanged: (Drawable, Int) -> Unit
        ) {
            hostedInBlurWindow = true
            liveHardwareBlurEnabled = liveBlurEnabled
            animationTargetView = animTarget
            onGlassSurfaceChanged = onSurfaceChanged
            setPadding(0, 0, 0, 0)
            cardContainer.elevation = 0f
            val snap = currentSnap
            if (snap != null) {
                bindSnapshot(snap, currentMp)
            } else {
                val cached = lastSurfaceDrawable
                if (cached != null) {
                    onSurfaceChanged(cached, lastSurfaceBlurRadiusPx)
                }
            }
        }

        override fun resetBlurWindowHost() {
            hostedInBlurWindow = false
            liveHardwareBlurEnabled = false
            animationTargetView = null
            onGlassSurfaceChanged = null
            setPadding(dp(4), dp(2), dp(4), dp(10))
            cardContainer.elevation = dp(16).toFloat()
            val snap = currentSnap
            if (snap != null) {
                bindSnapshot(snap, currentMp)
            }
        }

        init {
            clipToPadding = false
            clipChildren = false
            setPadding(dp(4), dp(2), dp(4), dp(10))

            cardContainer = MediaCardContainerLayout(context).apply {
                setPadding(dp(18), dp(14), dp(18), dp(14))
                elevation = dp(16).toFloat()
            }

            // Header row: Output device ("This phone") OR App icon + name + status + Session chip + Media Output + Close
            headerRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            appIconView = RoundedBitmapView(context, cornerRadiusDp = 5f, showMusicFallback = false)
            headerRow.addView(appIconView, LinearLayout.LayoutParams(dp(18), dp(18)))

            appNameView = TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(Color.argb(242, 255, 255, 255))
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setOnClickListener {
                    onUserInteraction()
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    if (currentMp.showOutputHeader || currentMp.layout == "oneui9") {
                        StatusCraftNotificationListener.openMediaOutputSwitcher(this@QuickSettingsOverlayService)
                    } else {
                        onOpenAppRequested()
                    }
                }
            }
            headerRow.addView(
                appNameView,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dp(7) }
            )

            stateBadgeView = TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(Color.argb(175, 255, 255, 255))
                typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                maxLines = 1
            }
            headerRow.addView(
                stateBadgeView,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(6)
                }
            )

            sessionSwitchChip = TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setTextColor(Color.WHITE)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(dp(8), dp(3), dp(8), dp(3))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(99).toFloat()
                    setColor(Color.argb(46, 255, 255, 255))
                }
                visibility = View.GONE
                setOnClickListener {
                    onUserInteraction()
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    StatusCraftNotificationListener.cycleActiveMediaSession()
                }
            }
            headerRow.addView(
                sessionSwitchChip,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
            )

            outputBtn = VectorIconButton(context, IconKind.MEDIA_OUTPUT).apply {
                setOnClickListener {
                    onUserInteraction()
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    StatusCraftNotificationListener.openMediaOutputSwitcher(this@QuickSettingsOverlayService)
                }
            }
            headerRow.addView(
                outputBtn,
                LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(4) }
            )

            closeBtn = VectorIconButton(context, IconKind.CLOSE).apply {
                setColors(bgColor = Color.argb(34, 255, 255, 255), fgColor = Color.argb(215, 255, 255, 255))
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onDismissRequested(false)
                }
            }
            headerRow.addView(closeBtn, LinearLayout.LayoutParams(dp(26), dp(26)))

            cardContainer.addView(
                headerRow,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )

            // Main track row: Optional album art thumbnail + Marquee Title & Artist + optional compact inline controls
            trackRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            albumArtView = RoundedBitmapView(context, cornerRadiusDp = 14f, showMusicFallback = true).apply {
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onOpenAppRequested()
                }
            }
            trackRow.addView(albumArtView, LinearLayout.LayoutParams(dp(58), dp(58)))

            metaCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onOpenAppRequested()
                }
            }

            titleView = TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setTextColor(Color.WHITE)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                isSingleLine = true
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.MARQUEE
                marqueeRepeatLimit = -1
                setHorizontallyScrolling(true)
                isSelected = true
            }
            metaCol.addView(titleView)

            artistView = TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(Color.argb(188, 255, 255, 255))
                typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            metaCol.addView(
                artistView,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(2) }
            )

            tapHintView = TextView(context).apply {
                text = "Tap to open app"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                setTextColor(Color.argb(110, 255, 255, 255))
            }
            metaCol.addView(
                tapHintView,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(4) }
            )

            trackRow.addView(
                metaCol,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(13)
                }
            )

            // Compact-mode inline transport controls
            inlineControlsRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                visibility = View.GONE
            }
            inlinePrevBtn = VectorIconButton(context, IconKind.PREV).apply {
                setOnClickListener {
                    onUserInteraction()
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    if (useSeek15Mode) {
                        StatusCraftNotificationListener.seekRelativeMedia(-15_000L)
                    } else {
                        StatusCraftNotificationListener.skipActiveMedia(next = false)
                    }
                }
            }
            inlinePlayPauseBtn = VectorIconButton(context, IconKind.PAUSE).apply {
                setOnClickListener {
                    onUserInteraction()
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    StatusCraftNotificationListener.toggleActiveMediaPlayPause()
                }
            }
            inlineNextBtn = VectorIconButton(context, IconKind.NEXT).apply {
                setOnClickListener {
                    onUserInteraction()
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    if (useSeek15Mode) {
                        StatusCraftNotificationListener.seekRelativeMedia(15_000L)
                    } else {
                        StatusCraftNotificationListener.skipActiveMedia(next = true)
                    }
                }
            }
            inlineControlsRow.addView(inlinePrevBtn, LinearLayout.LayoutParams(dp(32), dp(32)))
            inlineControlsRow.addView(
                inlinePlayPauseBtn,
                LinearLayout.LayoutParams(dp(38), dp(38)).apply {
                    marginStart = dp(6)
                    marginEnd = dp(6)
                }
            )
            inlineControlsRow.addView(inlineNextBtn, LinearLayout.LayoutParams(dp(32), dp(32)))

            trackRow.addView(
                inlineControlsRow,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dp(8) }
            )

            cardContainer.addView(
                trackRow,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            )

            // Live scrubbing progress bar + elapsed / duration timestamps
            progressRow = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
            }

            seekBar = MediaSeekBarView(
                context = context,
                onScrubPreview = { previewMs ->
                    onUserInteraction()
                    elapsedView.text = formatMediaTime(previewMs)
                },
                onSeekCommit = { targetMs ->
                    onUserInteraction()
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    StatusCraftNotificationListener.seekActiveMedia(targetMs)
                }
            )
            progressRow.addView(
                seekBar,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(26))
            )

            timesRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            elapsedView = TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(Color.argb(200, 255, 255, 255))
                typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                fontFeatureSettings = "tnum"
            }
            durationView = TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(Color.argb(200, 255, 255, 255))
                typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                fontFeatureSettings = "tnum"
                gravity = Gravity.END
            }
            timesRow.addView(elapsedView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            timesRow.addView(durationView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            progressRow.addView(
                timesRow,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            )

            cardContainer.addView(
                progressRow,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            )

            // Bottom Controls Row: [Speed 1x] · [Rewind 15 / Prev] · [Play/Pause] · [Forward 15 / Next] · [Add/Custom/App]
            controlsRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            speedBtn = TextView(context).apply {
                text = "1×"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setTextColor(Color.WHITE)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                fontFeatureSettings = "tnum"
                gravity = Gravity.CENTER
                isClickable = true
                setOnClickListener { v ->
                    onUserInteraction()
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    v.animate().scaleX(0.90f).scaleY(0.90f).setDuration(70L).withEndAction {
                        v.animate().scaleX(1f).scaleY(1f).setDuration(100L).start()
                    }.start()
                    val nextSpeed = if (mediaCardShowingDemo) {
                        val steps = floatArrayOf(1.0f, 1.25f, 1.5f, 2.0f, 0.75f)
                        val idx = steps.indexOfFirst { kotlin.math.abs(it - demoSpeed) < 0.05f }.coerceAtLeast(0)
                        demoSpeed = steps[(idx + 1) % steps.size]
                        demoSpeed
                    } else {
                        StatusCraftNotificationListener.cycleActiveMediaSpeed()
                    }
                    text = formatSpeedLabel(nextSpeed)
                }
            }

            prevBtn = VectorIconButton(context, IconKind.PREV).apply {
                setOnClickListener {
                    onUserInteraction()
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    if (useSeek15Mode) {
                        StatusCraftNotificationListener.seekRelativeMedia(-15_000L)
                    } else {
                        StatusCraftNotificationListener.skipActiveMedia(next = false)
                    }
                }
            }
            playPauseBtn = VectorIconButton(context, IconKind.PAUSE).apply {
                setOnClickListener {
                    onUserInteraction()
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    StatusCraftNotificationListener.toggleActiveMediaPlayPause()
                }
            }
            nextBtn = VectorIconButton(context, IconKind.NEXT).apply {
                setOnClickListener {
                    onUserInteraction()
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    if (useSeek15Mode) {
                        StatusCraftNotificationListener.seekRelativeMedia(15_000L)
                    } else {
                        StatusCraftNotificationListener.skipActiveMedia(next = true)
                    }
                }
            }
            extraRightBtn = VectorIconButton(context, IconKind.ADD_CIRCLE).apply {
                setOnClickListener {
                    onUserInteraction()
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    val handled = if (!mediaCardShowingDemo) {
                        if (currentSnap?.hasCustomAction == true) {
                            StatusCraftNotificationListener.triggerActiveMediaCustomAction()
                        } else if ((currentSnap?.sessionCount ?: 1) > 1) {
                            StatusCraftNotificationListener.cycleActiveMediaSession()
                        } else {
                            false
                        }
                    } else {
                        false
                    }
                    if (!handled) {
                        onOpenAppRequested()
                    }
                }
            }

            fun wrapSlot(child: View, sizeDp: Int): FrameLayout = FrameLayout(context).apply {
                addView(child, LayoutParams(dp(sizeDp), dp(sizeDp), Gravity.CENTER))
            }

            controlsRow.addView(wrapSlot(speedBtn, 44), LinearLayout.LayoutParams(0, dp(56), 1f))
            controlsRow.addView(wrapSlot(prevBtn, 48), LinearLayout.LayoutParams(0, dp(56), 1f))
            controlsRow.addView(wrapSlot(playPauseBtn, 56), LinearLayout.LayoutParams(0, dp(56), 1.15f))
            controlsRow.addView(wrapSlot(nextBtn, 48), LinearLayout.LayoutParams(0, dp(56), 1f))
            controlsRow.addView(wrapSlot(extraRightBtn, 44), LinearLayout.LayoutParams(0, dp(56), 1f))

            cardContainer.addView(
                controlsRow,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(6) }
            )

            addView(
                cardContainer,
                LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            )
        }

        private fun formatSpeedLabel(speed: Float): String {
            val s = if (speed <= 0.05f) 1f else speed
            val rounded = kotlin.math.round(s * 100f) / 100f
            return when {
                kotlin.math.abs(rounded - kotlin.math.round(rounded)) < 0.01f -> "${rounded.toInt()}×"
                kotlin.math.abs(rounded * 10f - kotlin.math.round(rounded * 10f)) < 0.05f ->
                    String.format(Locale.US, "%.1f×", rounded)
                else -> String.format(Locale.US, "%.2f×", rounded)
            }
        }

        fun bindSnapshot(snap: ActiveMediaSnapshot, mp: MediaPlayerConfig) {
            currentSnap = snap
            currentMp = mp

            val isOneUi9Layout = mp.layout == "oneui9"
            val isCompact = mp.layout == "compact"
            val isFullBleedArt = mp.theme == "oneui9_artwork"
            val hasFullBleedBitmap = isFullBleedArt && mp.showAlbumArt && snap.artwork != null && !snap.artwork.isRecycled
            val isLightTheme = mp.theme == "light_glass"
            val isM3Expressive = mp.theme == "m3_expressive"
            val m3Palette = if (isM3Expressive) MaterialExpressivePalette.resolve(context) else null
            val useLiveGlassBlur = hostedInBlurWindow &&
                liveHardwareBlurEnabled &&
                mp.theme != "amoled_black" &&
                !isM3Expressive &&
                !hasFullBleedBitmap
            val userOpacityFrac = ((mp.opacity.coerceIn(70, 100) - 70f) / 30f).coerceIn(0f, 1f)
            val alphaByte = if (useLiveGlassBlur) {
                // Consistent One UI translucent frosted glass curve matching FloatingLivePillCardView
                val minA = if (isLightTheme) 130 else 108
                val maxA = if (isLightTheme) 172 else 148
                (minA + (maxA - minA) * userOpacityFrac).toInt().coerceIn(96, 185)
            } else {
                (mp.opacity.coerceIn(70, 100) * 255 / 100).coerceIn(178, 255)
            }
            val cornerDp = if (isM3Expressive) mp.cornerRadiusDp.coerceIn(22, 34) else mp.cornerRadiusDp.coerceIn(12, 34)
            val cornerPx = dp(cornerDp).toFloat()
            val accent = when {
                isM3Expressive && m3Palette != null -> m3Palette.primaryContainer
                mp.theme == "custom_tint" -> safeParseColor(mp.customAccentColor, snap.accentColor)
                else -> snap.accentColor
            }

            val glassTopAlpha = (alphaByte - 12).coerceIn(88, 255)
            val glassMidAlpha = alphaByte.coerceIn(96, 255)
            val glassBotAlpha = (alphaByte + 18).coerceIn(108, 255)

            val (glassColors, strokeColor) = when {
                isM3Expressive && m3Palette != null -> Pair(
                    intArrayOf(
                        withAlpha(m3Palette.surfaceContainerHighest, alphaByte),
                        withAlpha(m3Palette.surfaceContainerHigh, alphaByte)
                    ),
                    m3Palette.outlineVariant
                )
                mp.theme == "oneui9_artwork" && useLiveGlassBlur -> Pair(
                    intArrayOf(
                        blendColors(Color.parseColor("#202632"), accent, 0.22f, glassTopAlpha),
                        blendColors(Color.parseColor("#131720"), accent, 0.12f, glassMidAlpha),
                        blendColors(Color.parseColor("#0B0E15"), accent, 0.06f, glassBotAlpha)
                    ),
                    Color.argb(46, 255, 255, 255)
                )
                mp.theme == "oneui9_artwork" -> Pair(
                    intArrayOf(
                        blendColors(Color.parseColor("#141923"), accent, 0.34f, alphaByte),
                        blendColors(Color.parseColor("#0A0D13"), accent, 0.14f, alphaByte)
                    ),
                    Color.argb(44, 255, 255, 255)
                )
                mp.theme == "light_glass" -> Pair(
                    intArrayOf(
                        withAlpha(Color.parseColor("#FAFDFE"), glassTopAlpha),
                        withAlpha(Color.parseColor("#EEF4FB"), glassMidAlpha),
                        withAlpha(Color.parseColor("#E2ECF8"), glassBotAlpha)
                    ),
                    if (useLiveGlassBlur) Color.argb(72, 255, 255, 255) else Color.argb(34, 15, 23, 42)
                )
                mp.theme == "amoled_black" -> Pair(
                    intArrayOf(
                        withAlpha(Color.BLACK, alphaByte),
                        withAlpha(Color.parseColor("#06070A"), alphaByte)
                    ),
                    Color.argb(46, 255, 255, 255)
                )
                mp.theme == "dark_glass" && useLiveGlassBlur -> Pair(
                    // Matches native One UI frosted glass Live Sports card
                    intArrayOf(
                        withAlpha(Color.parseColor("#202632"), glassTopAlpha),
                        withAlpha(Color.parseColor("#131720"), glassMidAlpha),
                        withAlpha(Color.parseColor("#0B0E15"), glassBotAlpha)
                    ),
                    Color.argb(46, 255, 255, 255)
                )
                mp.theme == "dark_glass" -> Pair(
                    intArrayOf(
                        withAlpha(Color.parseColor("#181D26"), alphaByte),
                        withAlpha(Color.parseColor("#10131A"), alphaByte)
                    ),
                    Color.argb(44, 255, 255, 255)
                )
                mp.theme == "custom_tint" -> Pair(
                    intArrayOf(
                        blendColors(Color.parseColor("#181E2B"), accent, if (useLiveGlassBlur) 0.24f else 0.34f, glassTopAlpha),
                        blendColors(Color.parseColor("#11151F"), accent, if (useLiveGlassBlur) 0.14f else 0.22f, glassMidAlpha),
                        blendColors(Color.parseColor("#0C0F16"), accent, if (useLiveGlassBlur) 0.08f else 0.14f, glassBotAlpha)
                    ),
                    Color.argb(52, 255, 255, 255)
                )
                useLiveGlassBlur -> Pair(
                    // Album Tint over real One UI frosted glass blur
                    intArrayOf(
                        blendColors(Color.parseColor("#1E2432"), snap.accentColor, 0.22f, glassTopAlpha),
                        blendColors(Color.parseColor("#131720"), snap.accentColor, 0.12f, glassMidAlpha),
                        blendColors(Color.parseColor("#0B0E15"), snap.accentColor, 0.06f, glassBotAlpha)
                    ),
                    Color.argb(46, 255, 255, 255)
                )
                else -> Pair(
                    intArrayOf(
                        blendColors(Color.parseColor("#141923"), snap.accentColor, 0.30f, alphaByte),
                        blendColors(Color.parseColor("#0F1219"), snap.accentColor, 0.13f, alphaByte)
                    ),
                    Color.argb(44, 255, 255, 255)
                )
            }
            val startBg = glassColors.first()
            val endBg = glassColors.last()

            if (hostedInBlurWindow) {
                val desiredBlurPx = if (useLiveGlassBlur) dp(40).coerceIn(48, 150) else 0
                val hostDrawable = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    if (hasFullBleedBitmap) intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT) else glassColors
                ).apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = cornerPx
                }
                lastSurfaceDrawable = hostDrawable
                lastSurfaceBlurRadiusPx = desiredBlurPx
                onGlassSurfaceChanged?.invoke(hostDrawable, desiredBlurPx)
            }

            val padV = when {
                isCompact -> dp(11)
                isOneUi9Layout -> dp(15)
                else -> dp(14)
            }
            val padH = when {
                isCompact -> dp(14)
                isOneUi9Layout -> dp(18)
                else -> dp(16)
            }
            cardContainer.setPadding(padH, padV, padH, padV)

            cardContainer.updateBackdrop(
                art = snap.artwork,
                fullBleedArt = isFullBleedArt && mp.showAlbumArt,
                startBg = startBg,
                endBg = endBg,
                borderColor = strokeColor,
                cornerPx = cornerPx,
                alphaByte = alphaByte,
                scrimPct = mp.artworkScrimOpacity,
                skipFillForBlur = hostedInBlurWindow && !hasFullBleedBitmap
            )

            val primaryFg = when {
                isM3Expressive && m3Palette != null -> m3Palette.onSurface
                isLightTheme -> Color.parseColor("#0F172A")
                else -> Color.WHITE
            }
            val secondaryFg = when {
                isM3Expressive && m3Palette != null -> m3Palette.onSurfaceVariant
                isLightTheme -> Color.argb(180, 15, 23, 42)
                else -> Color.argb(200, 255, 255, 255)
            }
            val hintFg = when {
                isM3Expressive && m3Palette != null -> withAlpha(m3Palette.onSurfaceVariant, 175)
                isLightTheme -> Color.argb(120, 15, 23, 42)
                else -> Color.argb(125, 255, 255, 255)
            }
            val subtleBtnBg = when {
                isM3Expressive && m3Palette != null -> m3Palette.secondaryContainer
                isLightTheme -> Color.argb(24, 15, 23, 42)
                else -> Color.argb(34, 255, 255, 255)
            }
            val chipBg = when {
                isM3Expressive && m3Palette != null -> m3Palette.secondaryContainer
                isLightTheme -> Color.argb(26, 15, 23, 42)
                else -> Color.argb(46, 255, 255, 255)
            }

            // Decide Skip vs Rewind/Forward 15s mode
            useSeek15Mode = when (mp.transportMode) {
                "seek_15" -> true
                "skip" -> false
                else -> snap.durationMs >= 12 * 60_000L || (snap.canRewindFastForward && !snap.canSkipPrev)
            }

            // Header row visibility & content
            val showHeader = !isCompact && (mp.showOutputHeader || !isOneUi9Layout)
            headerRow.visibility = if (showHeader) View.VISIBLE else View.GONE

            val outputHeaderMode = mp.showOutputHeader && (isOneUi9Layout || isFullBleedArt)
            if (outputHeaderMode) {
                appIconView.visibility = View.GONE
                (appNameView.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                    if (lp.marginStart != 0) {
                        lp.marginStart = 0
                        appNameView.layoutParams = lp
                    }
                }
                appNameView.text = snap.outputDeviceName.ifBlank { "This phone" }
                appNameView.setTextColor(primaryFg)
                appNameView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                stateBadgeView.visibility = View.INVISIBLE
                outputBtn.visibility = View.VISIBLE
                outputBtn.setColors(bgColor = Color.TRANSPARENT, fgColor = primaryFg)
                outputBtn.setGlassRim(false, Color.TRANSPARENT)
                closeBtn.visibility = if (isOneUi9Layout || isFullBleedArt) View.GONE else View.VISIBLE
            } else {
                appIconView.visibility = View.VISIBLE
                (appNameView.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                    val target = dp(7)
                    if (lp.marginStart != target) {
                        lp.marginStart = target
                        appNameView.layoutParams = lp
                    }
                }
                appIconView.setBitmap(snap.appIcon, accent)
                appNameView.text = snap.appName
                appNameView.setTextColor(primaryFg)
                appNameView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                stateBadgeView.visibility = View.VISIBLE
                stateBadgeView.text = if (snap.isPlaying) "· Playing" else "· Paused"
                stateBadgeView.setTextColor(
                    if (snap.isPlaying) {
                        if (isLightTheme) Color.parseColor("#047857") else Color.argb(215, 167, 243, 208)
                    } else {
                        secondaryFg
                    }
                )
                outputBtn.visibility = if (mp.showOutputHeader) View.VISIBLE else View.GONE
                outputBtn.setColors(bgColor = Color.TRANSPARENT, fgColor = primaryFg)
                outputBtn.setGlassRim(false, Color.TRANSPARENT)
                closeBtn.visibility = View.VISIBLE
            }

            if (snap.sessionCount > 1 && !isCompact) {
                sessionSwitchChip.visibility = View.VISIBLE
                sessionSwitchChip.setTextColor(primaryFg)
                sessionSwitchChip.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(99).toFloat()
                    setColor(chipBg)
                }
                sessionSwitchChip.text = String.format(
                    Locale.US,
                    "%d/%d ▸",
                    snap.activeSessionIndex + 1,
                    snap.sessionCount
                )
            } else {
                sessionSwitchChip.visibility = View.GONE
            }
            closeBtn.setColors(bgColor = subtleBtnBg, fgColor = primaryFg)
            closeBtn.setGlassRim(false, Color.TRANSPARENT)

            // Hide duplicate square thumbnail whenever full-bleed album artwork already fills the card
            val showThumbInRow = mp.showAlbumArt && !isFullBleedArt
            (trackRow.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                val targetTop = when {
                    isCompact -> 0
                    isOneUi9Layout || isFullBleedArt -> dp(5)
                    else -> dp(12)
                }
                if (lp.topMargin != targetTop) {
                    lp.topMargin = targetTop
                    trackRow.layoutParams = lp
                }
            }
            val artSizePx = when {
                isCompact -> dp(42)
                isOneUi9Layout -> dp(46)
                else -> dp(58)
            }
            albumArtView.visibility = if (showThumbInRow) View.VISIBLE else View.GONE
            albumArtView.setCornerRadiusDp(if (isCompact || isOneUi9Layout) 11f else 14f)
            (albumArtView.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                if (lp.width != artSizePx || lp.height != artSizePx) {
                    lp.width = artSizePx
                    lp.height = artSizePx
                    albumArtView.layoutParams = lp
                }
            }
            (metaCol.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                val targetMargin = if (showThumbInRow) (if (isCompact) dp(10) else dp(13)) else 0
                if (lp.marginStart != targetMargin) {
                    lp.marginStart = targetMargin
                    metaCol.layoutParams = lp
                }
            }

            albumArtView.setBitmap(snap.artwork ?: snap.appIcon, accent)
            if (titleView.text?.toString() != snap.title) {
                titleView.text = snap.title
            }
            titleView.setTextColor(primaryFg)
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isCompact) 14f else 16.5f)
            titleView.isSelected = true

            val showArtist = mp.showArtistSubtitle && snap.artist.isNotBlank() && snap.artist != snap.title
            artistView.visibility = if (showArtist) View.VISIBLE else View.GONE
            artistView.text = snap.artist
            artistView.setTextColor(secondaryFg)
            artistView.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isCompact) 11.5f else 12.5f)
            tapHintView.visibility = if (!isCompact && !isOneUi9Layout && !isFullBleedArt) View.VISIBLE else View.GONE
            tapHintView.setTextColor(hintFg)

            inlineControlsRow.visibility = if (isCompact) View.VISIBLE else View.GONE
            controlsRow.visibility = if (isCompact) View.GONE else View.VISIBLE

            // Extra 5-slot buttons (Speed 1x on left, Add/Custom/App on right)
            val showExtras = mp.showExtraControls && !isCompact
            (speedBtn.parent as? View)?.visibility = if (showExtras) View.VISIBLE else View.GONE
            (extraRightBtn.parent as? View)?.visibility = if (showExtras) View.VISIBLE else View.GONE
            speedBtn.setTextColor(primaryFg)
            speedBtn.text = formatSpeedLabel(if (mediaCardShowingDemo) demoSpeed else snap.playbackSpeed)
            extraRightBtn.setColors(bgColor = Color.TRANSPARENT, fgColor = primaryFg)
            extraRightBtn.setGlassRim(false, Color.TRANSPARENT)

            // Resolve transport button icons + silky One UI 9 frosted glass / accent / solid / minimal disc styling
            val leftKind = if (useSeek15Mode) IconKind.REWIND_15 else IconKind.PREV
            val rightKind = if (useSeek15Mode) IconKind.FORWARD_15 else IconKind.NEXT
            val ppKind = if (snap.isPlaying) IconKind.PAUSE else IconKind.PLAY

            val glassDiscBg = if (isLightTheme) Color.argb(30, 15, 23, 42) else Color.argb(44, 255, 255, 255)
            val glassCenterBg = if (isLightTheme) Color.argb(44, 15, 23, 42) else Color.argb(54, 255, 255, 255)
            val glassRim = if (isLightTheme) Color.argb(20, 15, 23, 42) else Color.argb(24, 255, 255, 255)
            val accentBtnFg = if (isM3Expressive && m3Palette != null) {
                m3Palette.onPrimaryContainer
            } else if (isLightColor(accent)) {
                Color.parseColor("#0F172A")
            } else {
                Color.WHITE
            }
            val solidBg = if (isLightTheme) Color.parseColor("#0F172A") else Color.WHITE
            val solidFg = if (isLightTheme) Color.WHITE else Color.parseColor("#0F172A")

            val (sideBg, sideFg, centerBg, centerFg, useGlassRim) = when (mp.controlButtonStyle) {
                "accent_pill" -> Tuple5(subtleBtnBg, primaryFg, accent, accentBtnFg, false)
                "solid_contrast" -> Tuple5(subtleBtnBg, primaryFg, solidBg, solidFg, false)
                "minimal_bare" -> Tuple5(Color.TRANSPARENT, primaryFg, Color.TRANSPARENT, primaryFg, false)
                else -> if (isM3Expressive && m3Palette != null) {
                    Tuple5(
                        m3Palette.secondaryContainer,
                        m3Palette.onSecondaryContainer,
                        m3Palette.primaryContainer,
                        m3Palette.onPrimaryContainer,
                        false
                    )
                } else {
                    Tuple5(glassDiscBg, primaryFg, glassCenterBg, primaryFg, true) // oneui9_glass
                }
            }

            val leftEnabled = useSeek15Mode || snap.canSkipPrev
            val rightEnabled = useSeek15Mode || snap.canSkipNext

            prevBtn.setKind(leftKind)
            nextBtn.setKind(rightKind)
            playPauseBtn.setKind(ppKind)
            prevBtn.alpha = if (leftEnabled) 1f else 0.42f
            nextBtn.alpha = if (rightEnabled) 1f else 0.42f
            prevBtn.setColors(bgColor = sideBg, fgColor = sideFg)
            nextBtn.setColors(bgColor = sideBg, fgColor = sideFg)
            playPauseBtn.setColors(bgColor = centerBg, fgColor = centerFg)
            prevBtn.setGlassRim(useGlassRim, glassRim)
            nextBtn.setGlassRim(useGlassRim, glassRim)
            playPauseBtn.setGlassRim(useGlassRim, glassRim)
            playPauseBtn.setSquircle(isM3Expressive && snap.isPlaying)

            inlinePrevBtn.setKind(leftKind)
            inlineNextBtn.setKind(rightKind)
            inlinePlayPauseBtn.setKind(ppKind)
            inlinePrevBtn.alpha = if (leftEnabled) 1f else 0.42f
            inlineNextBtn.alpha = if (rightEnabled) 1f else 0.42f
            inlinePrevBtn.setColors(bgColor = sideBg, fgColor = sideFg)
            inlineNextBtn.setColors(bgColor = sideBg, fgColor = sideFg)
            inlinePlayPauseBtn.setColors(bgColor = centerBg, fgColor = centerFg)
            inlinePrevBtn.setGlassRim(useGlassRim, glassRim)
            inlineNextBtn.setGlassRim(useGlassRim, glassRim)
            inlinePlayPauseBtn.setGlassRim(useGlassRim, glassRim)
            inlinePlayPauseBtn.setSquircle(isM3Expressive && snap.isPlaying)

            elapsedView.setTextColor(secondaryFg)
            durationView.setTextColor(secondaryFg)

            refreshProgress(snap, mp)
        }

        fun refreshProgress(snap: ActiveMediaSnapshot, mp: MediaPlayerConfig) {
            if (mp.showProgressBar && snap.durationMs > 0L) {
                progressRow.visibility = View.VISIBLE
                timesRow.visibility = if (mp.showProgressTimestamps) View.VISIBLE else View.GONE
                val pos = snap.currentPositionMs()
                val isLightTheme = mp.theme == "light_glass"
                val accent = when (mp.theme) {
                    "m3_expressive" -> MaterialExpressivePalette.resolve(context).primaryContainer
                    "custom_tint" -> safeParseColor(mp.customAccentColor, snap.accentColor)
                    else -> snap.accentColor
                }
                seekBar.updateProgress(
                    posMs = pos,
                    durMs = snap.durationMs,
                    accent = accent,
                    seekable = snap.canSeek,
                    isLightTheme = isLightTheme,
                    playing = snap.isPlaying,
                    mp = mp
                )
                if (!seekBar.isDragging) {
                    elapsedView.text = formatMediaTime(pos)
                }
                durationView.text = formatMediaTime(snap.durationMs)
            } else {
                seekBar.stopAnimation()
                progressRow.visibility = View.GONE
            }
        }

        fun playEnterAnimation(fromDynamicIsland: Boolean = false) {
            val target = animationTargetView ?: cardContainer
            pendingEnterRunnable?.let { removeCallbacks(it) }
            pendingEnterRunnable = null
            target.animate().setListener(null).cancel()
            if (fromDynamicIsland) {
                target.alpha = 0f
                target.translationY = -dp(10).toFloat()
                target.scaleX = 0.28f
                target.scaleY = 0.20f
                val runnable = Runnable {
                    pendingEnterRunnable = null
                    target.pivotX = (target.width / 2f).coerceAtLeast(1f)
                    target.pivotY = 0f
                    target.animate()
                        .alpha(1f)
                        .translationY(0f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(320L)
                        .setInterpolator(PathInterpolator(0.20f, 1.12f, 0.34f, 1.0f))
                        .start()
                }
                pendingEnterRunnable = runnable
                post(runnable)
                return
            }
            target.alpha = 0f
            target.translationY = -dp(18).toFloat()
            target.scaleX = 0.96f
            target.scaleY = 0.96f
            target.animate()
                .alpha(1f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(210L)
                .setInterpolator(DecelerateInterpolator(1.8f))
                .start()
        }

        fun playExitAnimation(fromDynamicIsland: Boolean = false, onDone: () -> Unit) {
            val target = animationTargetView ?: cardContainer
            pendingEnterRunnable?.let { removeCallbacks(it) }
            pendingEnterRunnable = null
            pendingStackFlipRunnable?.let { removeCallbacks(it) }
            pendingStackFlipRunnable = null
            target.animate().setListener(null).cancel()
            if (fromDynamicIsland) {
                target.pivotX = (target.width / 2f).coerceAtLeast(1f)
                target.pivotY = 0f
                target.animate()
                    .alpha(0f)
                    .translationY(-dp(12).toFloat())
                    .scaleX(0.26f)
                    .scaleY(0.18f)
                    .setDuration(210L)
                    .setInterpolator(PathInterpolator(0.42f, 0.0f, 0.84f, 0.24f))
                    .withEndAction { onDone() }
                    .start()
                return
            }
            target.animate()
                .alpha(0f)
                .translationY(-dp(14).toFloat())
                .scaleX(0.97f)
                .scaleY(0.97f)
                .setDuration(150L)
                .setInterpolator(DecelerateInterpolator(1.4f))
                .withEndAction { onDone() }
                .start()
        }

        fun playStackFlipEnterAnimation() {
            val target = animationTargetView ?: cardContainer
            pendingStackFlipRunnable?.let { removeCallbacks(it) }
            pendingStackFlipRunnable = null
            target.animate().setListener(null).cancel()
            target.alpha = 0f
            target.translationY = dp(28).toFloat()
            target.scaleX = 0.92f
            target.scaleY = 0.92f
            val runnable = Runnable {
                pendingStackFlipRunnable = null
                target.pivotX = (target.width / 2f).coerceAtLeast(1f)
                target.pivotY = (target.height / 2f).coerceAtLeast(1f)
                target.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(250L)
                    .setInterpolator(PathInterpolator(0.20f, 1.08f, 0.34f, 1.0f))
                    .start()
            }
            pendingStackFlipRunnable = runnable
            post(runnable)
        }

        fun playStackFlipExitAnimation(onDone: () -> Unit) {
            val target = animationTargetView ?: cardContainer
            pendingEnterRunnable?.let { removeCallbacks(it) }
            pendingEnterRunnable = null
            pendingStackFlipRunnable?.let { removeCallbacks(it) }
            pendingStackFlipRunnable = null
            target.animate().setListener(null).cancel()
            target.pivotX = (target.width / 2f).coerceAtLeast(1f)
            target.pivotY = (target.height / 2f).coerceAtLeast(1f)
            target.animate()
                .alpha(0f)
                .translationY(dp(24).toFloat())
                .scaleX(0.93f)
                .scaleY(0.93f)
                .setDuration(145L)
                .setInterpolator(DecelerateInterpolator(1.5f))
                .withEndAction { onDone() }
                .start()
        }

        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            if (ev.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                onDismissRequested(true)
                return true
            }
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                onUserInteraction()
            }
            return super.dispatchTouchEvent(ev)
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    swipeStartX = ev.rawX
                    swipeStartY = ev.rawY
                    touchStartedInSeekBar = if (seekBar.visibility == View.VISIBLE && seekBar.height > 0) {
                        seekBar.getLocationOnScreen(seekBarLoc)
                        val pad = dp(10).toFloat()
                        ev.rawY >= seekBarLoc[1] - pad && ev.rawY <= seekBarLoc[1] + seekBar.height + pad
                    } else {
                        false
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - swipeStartX
                    val absDx = kotlin.math.abs(dx)
                    val dy = ev.rawY - swipeStartY
                    val absDy = kotlin.math.abs(dy)
                    if (dy < -touchSlop * 2.2f && absDy > absDx * 1.4f) {
                        onDismissRequested(false)
                        return true
                    }
                    val canCycleStack = onCycleActivity != null &&
                        !mediaCardShowingDemo &&
                        StatusCraftNotificationListener.activeLivePills.size > 1
                    if (canCycleStack && dy > touchSlop * 2.2f && absDy > absDx * 1.35f) {
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onCycleActivity.invoke(true)
                        swipeStartX = ev.rawX
                        swipeStartY = ev.rawY
                        return true
                    }
                    if (canCycleStack &&
                        !touchStartedInSeekBar &&
                        absDx > touchSlop * 2.4f &&
                        absDx > absDy * 1.5f
                    ) {
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onCycleActivity.invoke(dx < 0f)
                        swipeStartX = ev.rawX
                        swipeStartY = ev.rawY
                        return true
                    }
                }
            }
            return super.onInterceptTouchEvent(ev)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                onDismissRequested(true)
                return true
            }
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                return true
            }
            return super.onTouchEvent(event)
        }
    }

    private data class Tuple5<A, B, C, D, E>(
        val first: A,
        val second: B,
        val third: C,
        val fourth: D,
        val fifth: E
    )

    private enum class IconKind {
        PREV,
        PLAY,
        PAUSE,
        NEXT,
        REWIND_15,
        FORWARD_15,
        MEDIA_OUTPUT,
        ADD_CIRCLE,
        CLOSE
    }

    private inner class RoundedBitmapView(
        context: Context,
        private var cornerRadiusDp: Float,
        private val showMusicFallback: Boolean
    ) : View(context) {
        private var bitmap: Bitmap? = null
        private var accentColor: Int = Color.parseColor("#3B82F6")
        private val clipPath = Path()
        private val rectF = RectF()
        private val dstRectF = RectF()
        private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }

        fun setCornerRadiusDp(radiusDp: Float) {
            if (cornerRadiusDp != radiusDp) {
                cornerRadiusDp = radiusDp
                invalidate()
            }
        }

        fun setBitmap(bmp: Bitmap?, accent: Int) {
            bitmap = if (bmp != null && !bmp.isRecycled) bmp else null
            accentColor = accent
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val radius = cornerRadiusDp * resources.displayMetrics.density
            rectF.set(0f, 0f, w, h)
            clipPath.reset()
            clipPath.addRoundRect(rectF, radius, radius, Path.Direction.CW)

            val save = canvas.save()
            canvas.clipPath(clipPath)
            val bmp = bitmap
            if (bmp != null && !bmp.isRecycled && bmp.width > 0 && bmp.height > 0) {
                val scale = maxOf(w / bmp.width.toFloat(), h / bmp.height.toFloat())
                val dstW = bmp.width * scale
                val dstH = bmp.height * scale
                val left = (w - dstW) / 2f
                val top = (h - dstH) / 2f
                dstRectF.set(left, top, left + dstW, top + dstH)
                canvas.drawBitmap(bmp, null, dstRectF, bmpPaint)
            } else {
                bgPaint.color = accentColor
                canvas.drawRect(rectF, bgPaint)
                if (showMusicFallback) {
                    val cx = w / 2f
                    val cy = h / 2f
                    val r = w * 0.11f
                    glyphPaint.color = if (isLightColor(accentColor)) Color.parseColor("#0F172A") else Color.WHITE
                    canvas.drawCircle(cx - r * 0.7f, cy + r * 1.1f, r, glyphPaint)
                    canvas.drawRect(cx + r * 0.05f, cy - r * 1.8f, cx + r * 0.55f, cy + r * 1.1f, glyphPaint)
                    canvas.drawRect(cx + r * 0.05f, cy - r * 1.8f, cx + r * 1.8f, cy - r * 1.2f, glyphPaint)
                }
            }
            canvas.restoreToCount(save)
        }
    }

    private inner class MediaSeekBarView(
        context: Context,
        private val onScrubPreview: (Long) -> Unit,
        private val onSeekCommit: (Long) -> Unit
    ) : View(context) {
        private var positionMs: Long = 0L
        private var durationMs: Long = 0L
        private var accentColor: Int = Color.WHITE
        private var canSeek: Boolean = true
        private var lightSurface: Boolean = false
        private var isPlayingNow: Boolean = false
        private var cardTheme: String = "album_art"
        private var barStyle: String = "oneui_wave"
        private var thumbStyle: String = "pill"
        private var colorMode: String = "auto"
        private var customColorHex: String = "#38BDF8"
        private var barHeightDp: Int = 4
        var isDragging: Boolean = false
            private set
        private var dragFraction: Float = 0f

        private var wavePhase: Float = 0f
        private var waveAnimator: ValueAnimator? = null
        private var lastWaveFrameMs: Long = 0L
        private var cachedFillColor: Int = Color.WHITE
        private var cachedThumbColor: Int = Color.WHITE
        private val wavePath = Path()

        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val thumbShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)

        fun stopAnimation() {
            isPlayingNow = false
            syncWaveAnimator()
        }

        fun updateProgress(
            posMs: Long,
            durMs: Long,
            accent: Int,
            seekable: Boolean,
            isLightTheme: Boolean,
            playing: Boolean,
            mp: MediaPlayerConfig
        ) {
            positionMs = posMs
            durationMs = durMs
            accentColor = accent
            canSeek = seekable
            lightSurface = isLightTheme
            isPlayingNow = playing
            cardTheme = mp.theme
            barStyle = mp.progressBarStyle
            thumbStyle = mp.progressThumbStyle
            colorMode = mp.progressColorMode
            customColorHex = mp.progressCustomColor
            barHeightDp = mp.progressBarHeightDp.coerceIn(2, 8)
            cachedFillColor = resolveFillColor()
            cachedThumbColor = resolveThumbColor(cachedFillColor)
            syncWaveAnimator()
            if (!isDragging) {
                invalidate()
            }
        }

        private fun needsAnimation(): Boolean {
            return isAttachedToWindow &&
                isShown &&
                isPlayingNow &&
                (barStyle == "oneui_wave" || barStyle == "segmented_bars")
        }

        private fun syncWaveAnimator() {
            if (needsAnimation()) {
                if (waveAnimator == null) {
                    lastWaveFrameMs = 0L
                    waveAnimator = ValueAnimator.ofFloat(0f, (2.0 * Math.PI).toFloat()).apply {
                        duration = 1600L
                        repeatCount = ValueAnimator.INFINITE
                        interpolator = LinearInterpolator()
                        addUpdateListener { anim ->
                            val now = SystemClock.uptimeMillis()
                            if (now - lastWaveFrameMs < 16L) return@addUpdateListener
                            lastWaveFrameMs = now
                            wavePhase = anim.animatedValue as Float
                            invalidate()
                        }
                        start()
                    }
                } else if (waveAnimator?.isRunning != true) {
                    waveAnimator?.start()
                }
            } else {
                waveAnimator?.cancel()
                waveAnimator = null
            }
        }

        override fun onVisibilityChanged(changedView: View, visibility: Int) {
            super.onVisibilityChanged(changedView, visibility)
            syncWaveAnimator()
        }

        override fun onWindowVisibilityChanged(visibility: Int) {
            super.onWindowVisibilityChanged(visibility)
            syncWaveAnimator()
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            syncWaveAnimator()
        }

        override fun onDetachedFromWindow() {
            waveAnimator?.cancel()
            waveAnimator = null
            super.onDetachedFromWindow()
        }

        private fun resolveFillColor(): Int {
            return when (colorMode) {
                "white" -> if (lightSurface) Color.parseColor("#0F172A") else Color.WHITE
                "accent" -> accentColor
                "custom" -> safeParseColor(customColorHex, accentColor)
                else -> {
                    if (lightSurface) {
                        if (isLightColor(accentColor)) Color.parseColor("#0F172A") else accentColor
                    } else if (cardTheme == "m3_expressive") {
                        accentColor
                    } else if (cardTheme == "oneui9_artwork") {
                        if (Color.red(accentColor) + Color.green(accentColor) + Color.blue(accentColor) < 115) {
                            Color.parseColor("#EF4444")
                        } else {
                            accentColor
                        }
                    } else if (cardTheme == "dark_glass" || cardTheme == "amoled_black") {
                        Color.WHITE
                    } else if (barStyle == "oneui_wave") {
                        if (isLightColor(accentColor)) accentColor else blendColors(Color.WHITE, accentColor, 0.25f, 255)
                    } else {
                        if (isLightColor(accentColor)) accentColor else Color.WHITE
                    }
                }
            }
        }

        private fun resolveThumbColor(fillColor: Int): Int {
            return when (colorMode) {
                "custom" -> fillColor
                "accent" -> fillColor
                else -> if (lightSurface) Color.parseColor("#0F172A") else Color.WHITE
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val d = resources.displayMetrics.density
            val padH = 7f * d
            val trackLeft = padH
            val trackRight = (w - padH).coerceAtLeast(trackLeft + 1f)
            val trackW = trackRight - trackLeft
            val cy = h / 2f

            val baseStroke = (barHeightDp.coerceIn(2, 8).toFloat() + if (isDragging) 0.9f else 0f) * d
            val halfH = baseStroke / 2f

            val frac = if (isDragging) {
                dragFraction
            } else if (durationMs > 0L) {
                (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
            val fillRight = (trackLeft + trackW * frac).coerceIn(trackLeft, trackRight)

            val trackColor = if (lightSurface) Color.argb(42, 15, 23, 42) else Color.argb(62, 255, 255, 255)
            val fillColor = cachedFillColor
            val thumbColor = cachedThumbColor

            trackPaint.color = trackColor
            fillPaint.color = fillColor
            thumbPaint.color = thumbColor
            thumbShadowPaint.color = if (lightSurface) Color.argb(38, 15, 23, 42) else Color.argb(64, 0, 0, 0)

            val showThumbNow = canSeek && (thumbStyle != "hidden" || isDragging)
            val effectiveThumbStyle = if (thumbStyle == "hidden" && isDragging) "pill" else thumbStyle
            val thumbGap = if (showThumbNow && effectiveThumbStyle == "pill") 4.2f * d else 0f

            when (barStyle) {
                "oneui_wave" -> {
                    val unplayedStroke = (baseStroke * 0.78f).coerceAtLeast(2.2f * d)
                    val unplayedHalf = unplayedStroke / 2f
                    val unplayedStart = (fillRight + thumbGap).coerceAtMost(trackRight)
                    if (trackRight - unplayedStart > 1f) {
                        canvas.drawRoundRect(
                            unplayedStart,
                            cy - unplayedHalf,
                            trackRight,
                            cy + unplayedHalf,
                            unplayedHalf,
                            unplayedHalf,
                            trackPaint
                        )
                    }

                    val waveEnd = (fillRight - thumbGap).coerceAtLeast(trackLeft)
                    val waveSpan = waveEnd - trackLeft
                    if (waveSpan > 1f) {
                        strokePaint.color = fillColor
                        strokePaint.strokeWidth = (baseStroke * 0.92f).coerceAtLeast(2.4f * d)
                        val waveLenPx = (18f + barHeightDp * 1.4f) * d
                        val maxAmp = if (isPlayingNow) {
                            (2.8f + barHeightDp * 0.28f).coerceAtMost(4.8f) * d
                        } else {
                            0f
                        }

                        wavePath.reset()
                        if (maxAmp <= 0.05f) {
                            wavePath.moveTo(trackLeft, cy)
                            wavePath.lineTo(waveEnd, cy)
                        } else {
                            val stepPx = (4.5f * d).coerceAtLeast(4f)
                            val taperZone = (10f * d).coerceAtMost(waveSpan * 0.4f)
                            val twoPi = 2.0 * Math.PI
                            var x = trackLeft
                            var prevX = x
                            var prevY = cy
                            var first = true
                            while (true) {
                                val distStart = x - trackLeft
                                val distEnd = waveEnd - x
                                val edgeTaper = if (taperZone > 0.5f) {
                                    (minOf(distStart, distEnd) / taperZone).coerceIn(0f, 1f)
                                } else {
                                    1f
                                }
                                val angle = ((x - trackLeft) / waveLenPx) * twoPi - wavePhase
                                val y = cy + (kotlin.math.sin(angle).toFloat() * maxAmp * edgeTaper)
                                if (first) {
                                    wavePath.moveTo(x, y)
                                    first = false
                                } else if (x == waveEnd) {
                                    wavePath.quadTo(prevX, prevY, x, y)
                                } else {
                                    val midX = (prevX + x) * 0.5f
                                    val midY = (prevY + y) * 0.5f
                                    wavePath.quadTo(prevX, prevY, midX, midY)
                                }
                                prevX = x
                                prevY = y
                                if (x >= waveEnd) break
                                x = (x + stepPx).coerceAtMost(waveEnd)
                            }
                        }
                        canvas.drawPath(wavePath, strokePaint)
                    }
                }
                "capsule_thick" -> {
                    val capH = (baseStroke * 1.75f).coerceIn(6.5f * d, 13.5f * d)
                    val capHalf = capH / 2f
                    canvas.drawRoundRect(trackLeft, cy - capHalf, trackRight, cy + capHalf, capHalf, capHalf, trackPaint)
                    val filledEnd = fillRight.coerceAtLeast(trackLeft + capH.coerceAtMost(trackW))
                    if (frac > 0.002f) {
                        canvas.drawRoundRect(trackLeft, cy - capHalf, filledEnd, cy + capHalf, capHalf, capHalf, fillPaint)
                    }
                }
                "segmented_bars" -> {
                    val count = (trackW / (6.8f * d)).toInt().coerceIn(18, 36)
                    val slotW = trackW / count.toFloat()
                    val segW = (slotW * 0.54f).coerceIn(2.0f * d, (barHeightDp * 0.9f + 1.5f) * d)
                    val segR = segW / 2f
                    val baseMaxH = (11f + barHeightDp * 0.7f).coerceAtMost(17f) * d
                    for (i in 0 until count) {
                        val segFrac = (i + 0.5f) / count.toFloat()
                        val cx = trackLeft + (i + 0.5f) * slotW
                        val shapeEnv = 0.42f + 0.58f * kotlin.math.abs(kotlin.math.sin(i * 0.72 + 0.4)).toFloat()
                        val liveBoost = if (isPlayingNow && segFrac <= frac) {
                            0.84f + 0.24f * kotlin.math.sin((wavePhase * 1.5f + i * 0.65f).toDouble()).toFloat()
                        } else {
                            1f
                        }
                        val segH = (baseMaxH * shapeEnv * liveBoost).coerceIn(4f * d, h - 4f * d)
                        val segPaint = if (segFrac <= frac) fillPaint else trackPaint
                        canvas.drawRoundRect(
                            cx - segW / 2f,
                            cy - segH / 2f,
                            cx + segW / 2f,
                            cy + segH / 2f,
                            segR,
                            segR,
                            segPaint
                        )
                    }
                }
                "dotted_track" -> {
                    val count = (trackW / (8.5f * d)).toInt().coerceIn(16, 34)
                    val step = trackW / (count - 1).coerceAtLeast(1).toFloat()
                    val idleR = (baseStroke * 0.42f).coerceIn(1.5f * d, 3.4f * d)
                    val activeR = (idleR * 1.24f).coerceAtMost(4.2f * d)
                    for (i in 0 until count) {
                        val cx = trackLeft + i * step
                        val played = cx <= fillRight + 0.5f
                        canvas.drawCircle(cx, cy, if (played) activeR else idleR, if (played) fillPaint else trackPaint)
                    }
                }
                else -> {
                    // classic_bar
                    canvas.drawRoundRect(trackLeft, cy - halfH, trackRight, cy + halfH, halfH, halfH, trackPaint)
                    canvas.drawRoundRect(
                        trackLeft,
                        cy - halfH,
                        fillRight.coerceAtLeast(trackLeft + halfH),
                        cy + halfH,
                        halfH,
                        halfH,
                        fillPaint
                    )
                }
            }

            if (showThumbNow) {
                when (effectiveThumbStyle) {
                    "oneui9_ring" -> {
                        val outerR = (if (isDragging) 8.4f else 6.8f) * d
                        val ringStroke = (if (isDragging) 2.8f else 2.4f) * d
                        val coreR = (outerR - ringStroke * 0.7f).coerceAtLeast(2.2f * d)
                        canvas.drawCircle(fillRight, cy + 0.9f * d, outerR + 0.8f * d, thumbShadowPaint)
                        thumbPaint.style = Paint.Style.FILL
                        thumbPaint.color = fillColor
                        canvas.drawCircle(fillRight, cy, coreR, thumbPaint)
                        strokePaint.color = if (lightSurface) Color.parseColor("#0F172A") else Color.WHITE
                        strokePaint.strokeWidth = ringStroke
                        canvas.drawCircle(fillRight, cy, outerR - ringStroke * 0.5f, strokePaint)
                        thumbPaint.color = thumbColor
                    }
                    "pill" -> {
                        val pillW = (if (isDragging) 4.8f else 3.8f) * d
                        val pillH = (if (isDragging) 17.5f else 14.5f) * d
                        val pillR = pillW / 2f
                        canvas.drawRoundRect(
                            fillRight - pillW / 2f - 0.8f * d,
                            cy - pillH / 2f + 0.8f * d,
                            fillRight + pillW / 2f + 0.8f * d,
                            cy + pillH / 2f + 0.8f * d,
                            pillR + d,
                            pillR + d,
                            thumbShadowPaint
                        )
                        canvas.drawRoundRect(
                            fillRight - pillW / 2f,
                            cy - pillH / 2f,
                            fillRight + pillW / 2f,
                            cy + pillH / 2f,
                            pillR,
                            pillR,
                            thumbPaint
                        )
                    }
                    "dot" -> {
                        val thumbR = (if (isDragging) 6.6f else 5.0f) * d
                        canvas.drawCircle(fillRight, cy + 0.8f * d, thumbR + 0.7f * d, thumbShadowPaint)
                        canvas.drawCircle(fillRight, cy, thumbR, thumbPaint)
                    }
                }
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (!canSeek || durationMs <= 0L) return false
            val d = resources.displayMetrics.density
            val padH = 7f * d
            val trackW = (width - padH * 2f).coerceAtLeast(1f)
            val frac = ((event.x - padH) / trackW).coerceIn(0f, 1f)
            val previewMs = (frac * durationMs).toLong()
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    isDragging = true
                    dragFraction = frac
                    onScrubPreview(previewMs)
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (isDragging) {
                        dragFraction = frac
                        onScrubPreview(previewMs)
                        invalidate()
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    if (isDragging) {
                        isDragging = false
                        positionMs = previewMs
                        invalidate()
                        onSeekCommit(previewMs)
                    }
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    isDragging = false
                    invalidate()
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }

    private inner class VectorIconButton(
        context: Context,
        private var kind: IconKind
    ) : View(context) {
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (1.1f * resources.displayMetrics.density).coerceAtLeast(1f)
        }
        private val fgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        private val path = Path()
        private val arcRect = RectF()
        private var drawGlassRim = false
        private var useSquircleShape = false

        init {
            isClickable = true
        }

        fun setKind(newKind: IconKind) {
            if (kind != newKind) {
                kind = newKind
                invalidate()
            }
        }

        fun setColors(bgColor: Int, fgColor: Int) {
            bgPaint.color = bgColor
            fgPaint.color = fgColor
            textPaint.color = fgColor
            invalidate()
        }

        fun setGlassRim(enabled: Boolean, rimColor: Int) {
            drawGlassRim = enabled
            rimPaint.color = rimColor
            invalidate()
        }

        fun setSquircle(enabled: Boolean) {
            if (useSquircleShape != enabled) {
                useSquircleShape = enabled
                invalidate()
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    animate().scaleX(0.91f).scaleY(0.91f).setDuration(80L).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    animate().scaleX(1f).scaleY(1f).setDuration(110L).start()
                }
            }
            return super.onTouchEvent(event)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val cx = w / 2f
            val cy = h / 2f
            val r = minOf(w, h) / 2f
            if (Color.alpha(bgPaint.color) > 0) {
                if (useSquircleShape) {
                    arcRect.set(cx - r, cy - r, cx + r, cy + r)
                    val corner = r * 0.62f
                    canvas.drawRoundRect(arcRect, corner, corner, bgPaint)
                } else {
                    canvas.drawCircle(cx, cy, r, bgPaint)
                }
            }
            if (drawGlassRim && Color.alpha(rimPaint.color) > 0) {
                val inset = rimPaint.strokeWidth * 0.6f
                if (useSquircleShape) {
                    arcRect.set(cx - r + inset, cy - r + inset, cx + r - inset, cy + r - inset)
                    val corner = (r - inset) * 0.62f
                    canvas.drawRoundRect(arcRect, corner, corner, rimPaint)
                } else {
                    canvas.drawCircle(cx, cy, r - inset, rimPaint)
                }
            }

            val s = r * 0.48f
            when (kind) {
                IconKind.PLAY -> {
                    fgPaint.style = Paint.Style.FILL
                    path.reset()
                    path.moveTo(cx - s * 0.56f, cy - s * 0.84f)
                    path.lineTo(cx + s * 0.94f, cy)
                    path.lineTo(cx - s * 0.56f, cy + s * 0.84f)
                    path.close()
                    canvas.drawPath(path, fgPaint)
                }
                IconKind.PAUSE -> {
                    fgPaint.style = Paint.Style.FILL
                    val barW = s * 0.42f
                    val barH = s * 1.50f
                    val gap = s * 0.32f
                    val cr = barW * 0.35f
                    canvas.drawRoundRect(cx - gap - barW, cy - barH / 2f, cx - gap, cy + barH / 2f, cr, cr, fgPaint)
                    canvas.drawRoundRect(cx + gap, cy - barH / 2f, cx + gap + barW, cy + barH / 2f, cr, cr, fgPaint)
                }
                IconKind.PREV -> {
                    fgPaint.style = Paint.Style.FILL
                    val barW = s * 0.24f
                    val barH = s * 1.24f
                    canvas.drawRoundRect(cx - s * 0.88f, cy - barH / 2f, cx - s * 0.88f + barW, cy + barH / 2f, barW / 2f, barW / 2f, fgPaint)
                    path.reset()
                    path.moveTo(cx + s * 0.82f, cy - s * 0.66f)
                    path.lineTo(cx - s * 0.42f, cy)
                    path.lineTo(cx + s * 0.82f, cy + s * 0.66f)
                    path.close()
                    canvas.drawPath(path, fgPaint)
                }
                IconKind.NEXT -> {
                    fgPaint.style = Paint.Style.FILL
                    val barW = s * 0.24f
                    val barH = s * 1.24f
                    canvas.drawRoundRect(cx + s * 0.88f - barW, cy - barH / 2f, cx + s * 0.88f, cy + barH / 2f, barW / 2f, barW / 2f, fgPaint)
                    path.reset()
                    path.moveTo(cx - s * 0.82f, cy - s * 0.66f)
                    path.lineTo(cx + s * 0.42f, cy)
                    path.lineTo(cx - s * 0.82f, cy + s * 0.66f)
                    path.close()
                    canvas.drawPath(path, fgPaint)
                }
                IconKind.REWIND_15, IconKind.FORWARD_15 -> {
                    val isRewind = kind == IconKind.REWIND_15
                    val arcR = r * 0.45f
                    val arcCy = cy + r * 0.06f
                    val strokeW = (r * 0.082f).coerceAtLeast(1.8f * resources.displayMetrics.density)
                    fgPaint.style = Paint.Style.STROKE
                    fgPaint.strokeWidth = strokeW
                    arcRect.set(cx - arcR, arcCy - arcR, cx + arcR, arcCy + arcR)
                    val arrowS = arcR * 0.28f
                    if (isRewind) {
                        // Clean open top-left rewind loop with neat counter-clockwise chevron at top
                        canvas.drawArc(arcRect, -90f, 278f, false, fgPaint)
                        val ax = cx - arcR * 0.06f
                        val ay = arcRect.top
                        canvas.drawLine(ax, ay, ax + arrowS * 1.05f, ay - arrowS * 0.72f, fgPaint)
                        canvas.drawLine(ax, ay, ax + arrowS * 1.05f, ay + arrowS * 0.58f, fgPaint)
                    } else {
                        // Clean open top-right forward loop with neat clockwise chevron at top
                        canvas.drawArc(arcRect, -90f, -278f, false, fgPaint)
                        val ax = cx + arcR * 0.06f
                        val ay = arcRect.top
                        canvas.drawLine(ax, ay, ax - arrowS * 1.05f, ay - arrowS * 0.72f, fgPaint)
                        canvas.drawLine(ax, ay, ax - arrowS * 1.05f, ay + arrowS * 0.58f, fgPaint)
                    }
                    textPaint.textSize = r * 0.39f
                    val fm = textPaint.fontMetrics
                    val textY = arcCy - (fm.ascent + fm.descent) * 0.5f + r * 0.04f
                    canvas.drawText("15", cx, textY, textPaint)
                }
                IconKind.MEDIA_OUTPUT -> {
                    val strokeW = (r * 0.125f).coerceAtLeast(1.65f * resources.displayMetrics.density)
                    fgPaint.style = Paint.Style.FILL
                    val triL = cx - r * 0.54f
                    val triR = cx - r * 0.06f
                    val triH = r * 0.36f
                    path.reset()
                    path.moveTo(triL, cy - triH)
                    path.lineTo(triR, cy)
                    path.lineTo(triL, cy + triH)
                    path.close()
                    canvas.drawPath(path, fgPaint)
                    fgPaint.style = Paint.Style.STROKE
                    fgPaint.strokeWidth = strokeW
                    val innerR = r * 0.32f
                    arcRect.set(cx - innerR * 0.45f, cy - innerR, cx + innerR * 1.55f, cy + innerR)
                    canvas.drawArc(arcRect, -55f, 110f, false, fgPaint)
                    val outerR = r * 0.58f
                    arcRect.set(cx - outerR * 0.45f, cy - outerR, cx + outerR * 1.55f, cy + outerR)
                    canvas.drawArc(arcRect, -62f, 124f, false, fgPaint)
                }
                IconKind.ADD_CIRCLE -> {
                    val strokeW = (r * 0.088f).coerceAtLeast(1.75f * resources.displayMetrics.density)
                    val ringR = r * 0.45f
                    fgPaint.style = Paint.Style.STROKE
                    fgPaint.strokeWidth = strokeW
                    canvas.drawCircle(cx, cy, ringR, fgPaint)
                    val plusArm = ringR * 0.44f
                    canvas.drawLine(cx - plusArm, cy, cx + plusArm, cy, fgPaint)
                    canvas.drawLine(cx, cy - plusArm, cx, cy + plusArm, fgPaint)
                }
                IconKind.CLOSE -> {
                    fgPaint.style = Paint.Style.STROKE
                    fgPaint.strokeWidth = (r * 0.16f).coerceAtLeast(2f)
                    val x = s * 0.72f
                    canvas.drawLine(cx - x, cy - x, cx + x, cy + x, fgPaint)
                    canvas.drawLine(cx + x, cy - x, cx - x, cy + x, fgPaint)
                }
            }
        }
    }

    private inner class QsStatusBarView(context: Context) : View(context) {
        private val bannerShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            colorFilter = PorterDuffColorFilter(Color.argb(165, 0, 0, 0), PorterDuff.Mode.SRC_IN)
        }
        private val bannerCushionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val cushionRect = RectF()
        private var cachedCushionWidth: Float = -1f
        private var cachedCushionShader: LinearGradient? = null

        init {
            setWillNotDraw(false)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val snap = OverlayRenderBus.snapshot
            if (!snap.running) return
            val shadeOpen = _shadeExpandedFlow.value
            val activeCfg = if (OverlayRenderBus.lockScreenActive) snap.config.resolveForLockScreen() else snap.config
            val hideCharge = OverlayRenderBus.lockScreenActive && snap.config.shouldHideChargingOnLockScreen()
            val effSim = resolveEffectiveSim(snap)
            val qsMaskActive = shadeOpen && activeCfg.quickSettings.maskBackdrop
            val hb = activeCfg.quickSettings.headerBanner
            val bannerShadowActive = shadeOpen &&
                !OverlayRenderBus.lockScreenActive &&
                !qsMaskActive &&
                activeCfg.quickSettings.enabled &&
                hb.enabled &&
                hb.iconReadabilityShadow &&
                effSim.darkBackdrop

            val w = width.toFloat()
            val h = height.toFloat()
            val d = resources.displayMetrics.density

            if (bannerShadowActive && w > 0f && h > 0f) {
                // Ultra-soft feathered dark cushion behind icons so white glyphs stay crisp over bright banner art
                val padY = (h * 0.14f).coerceAtMost(dp(6).toFloat())
                val pillH = (h - padY * 2f).coerceAtLeast(dp(18).toFloat())
                cushionRect.set(0f, (h - pillH) / 2f, w, (h + pillH) / 2f)
                if (cachedCushionShader == null || cachedCushionWidth != w) {
                    cachedCushionWidth = w
                    cachedCushionShader = LinearGradient(
                        0f, 0f, w, 0f,
                        intArrayOf(
                            Color.TRANSPARENT,
                            Color.argb(64, 0, 0, 0),
                            Color.argb(64, 0, 0, 0),
                            Color.TRANSPARENT
                        ),
                        floatArrayOf(0f, 0.12f, 0.90f, 1f),
                        Shader.TileMode.CLAMP
                    )
                }
                bannerCushionPaint.shader = cachedCushionShader
                canvas.drawRoundRect(cushionRect, pillH / 2f, pillH / 2f, bannerCushionPaint)
                bannerCushionPaint.shader = null

                // Crisp GPU-accelerated silhouette drop shadow right behind every custom icon
                val shadowSave = canvas.saveLayer(0f, 0f, w, h, bannerShadowPaint)
                canvas.translate(0.65f * d, 1.1f * d)
                StatusBarRenderer.drawStatusBar(
                    canvas = canvas,
                    width = w,
                    height = h,
                    density = d,
                    config = activeCfg,
                    sim = effSim,
                    chargePhase = if (hideCharge) 0f else OverlayRenderBus.chargePhase,
                    drawBackdrop = false,
                    forceMaskBackdrop = false
                )
                canvas.restoreToCount(shadowSave)
            }

            StatusBarRenderer.drawStatusBar(
                canvas = canvas,
                width = w,
                height = h,
                density = d,
                config = activeCfg,
                sim = effSim,
                chargePhase = if (hideCharge) 0f else OverlayRenderBus.chargePhase,
                drawBackdrop = true,
                forceMaskBackdrop = qsMaskActive,
                maskColorOverride = if (qsMaskActive) resolveQsMaskColor(snap, effSim) else null,
                maskHeightOverridePx = if (qsMaskActive && activeCfg.quickSettings.maskHeight > 0) {
                    dp(activeCfg.quickSettings.maskHeight.coerceIn(18, 84)).toFloat()
                } else {
                    null
                },
                maskCornerRadiusOverride = if (qsMaskActive) {
                    activeCfg.quickSettings.maskCornerRadius.coerceIn(0, 99)
                } else {
                    null
                }
            )
        }
    }

    private inner class LockScreenLeftOverlayView(context: Context) : View(context) {
        init {
            setWillNotDraw(false)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val snap = OverlayRenderBus.snapshot
            val isLocked = OverlayRenderBus.lockScreenActive
            if (!snap.running || _shadeExpandedFlow.value || (!isLocked && !snap.config.quickSettings.pixelCompat)) return
            val activeCfg = if (isLocked) snap.config.resolveForLockScreen() else snap.config
            StatusBarRenderer.drawLeftClockCluster(
                canvas = canvas,
                width = width.toFloat(),
                height = height.toFloat(),
                density = resources.displayMetrics.density,
                config = activeCfg,
                sim = resolveEffectiveSim(snap),
                drawBackdrop = true,
                liveNotificationIcons = if (activeCfg.dualStatusBar.hideAllNotificationIcons) emptyList() else StatusCraftNotificationListener.activeIcons,
                liveNotificationOverflow = if (activeCfg.dualStatusBar.hideAllNotificationIcons) 0 else StatusCraftNotificationListener.overflowCount,
                liveNotificationsBound = StatusCraftNotificationListener.isConnected,
                liveNotificationPill = if (activeCfg.usesStatusCraftLivePill()) {
                    StatusCraftNotificationListener.activeLivePill
                } else {
                    null
                }
            )
        }
    }

    private inner class LockScreenCenterClockView(context: Context) : View(context) {
        init {
            setWillNotDraw(false)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val snap = OverlayRenderBus.snapshot
            val isLocked = OverlayRenderBus.lockScreenActive
            if (!snap.running || _shadeExpandedFlow.value || (!isLocked && !snap.config.quickSettings.pixelCompat)) return
            val activeCfg = if (isLocked) snap.config.resolveForLockScreen() else snap.config
            StatusBarRenderer.drawCenterClock(
                canvas = canvas,
                width = width.toFloat(),
                height = height.toFloat(),
                density = resources.displayMetrics.density,
                config = activeCfg,
                sim = resolveEffectiveSim(snap)
            )
        }
    }

    private inner class LockScreenBackdropView(context: Context) : View(context) {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val clipPath = Path()
        private val boundsRect = RectF()
        private val cornerRadii = FloatArray(8)

        init {
            setWillNotDraw(false)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val snap = OverlayRenderBus.snapshot
            val isLocked = OverlayRenderBus.lockScreenActive
            if (!snap.running || _shadeExpandedFlow.value || (!isLocked && !snap.config.quickSettings.pixelCompat)) return
            val activeCfg = if (isLocked) snap.config.resolveForLockScreen() else snap.config
            val bd = activeCfg.statusBarBackdrop
            val hasBackdrop = bd.enabled && bd.opacity > 0
            val hasTopBar = activeCfg.topBatteryBar.enabled
            if (!hasBackdrop && !hasTopBar) return
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            if (hasBackdrop) {
                val baseColor = bd.resolveColorInt(context)
                val barAlpha = ((bd.opacity.coerceIn(0, 100) / 100f) * 255f).toInt().coerceIn(0, 255)
                fillPaint.color = Color.argb(barAlpha, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))

                val r = dp(bd.bottomCornerRadiusDp.coerceIn(0, 28)).toFloat().coerceAtMost(minOf(w / 2f, h))
                val topR = if (bd.horizontalMarginDp > 0 && bd.offsetYDp > 0) r else 0f
                cornerRadii[0] = topR
                cornerRadii[1] = topR
                cornerRadii[2] = topR
                cornerRadii[3] = topR
                cornerRadii[4] = r
                cornerRadii[5] = r
                cornerRadii[6] = r
                cornerRadii[7] = r
                boundsRect.set(0f, 0f, w, h)
                clipPath.reset()
                clipPath.addRoundRect(
                    boundsRect,
                    cornerRadii,
                    Path.Direction.CW
                )
                canvas.drawPath(clipPath, fillPaint)

                if (bd.bottomBorderEnabled) {
                    val strokePx = (1f * resources.displayMetrics.density).coerceAtLeast(1f)
                    borderPaint.strokeWidth = strokePx
                    val lum = (0.299f * Color.red(baseColor) + 0.587f * Color.green(baseColor) + 0.114f * Color.blue(baseColor)) / 255f
                    val isDark = lum < 0.55f
                    val borderAlpha = ((barAlpha / 255f) * (if (isDark) 48f else 36f)).toInt().coerceIn(0, 255)
                    borderPaint.color = if (isDark) {
                        Color.argb(borderAlpha, 255, 255, 255)
                    } else {
                        Color.argb(borderAlpha, 15, 23, 42)
                    }
                    if (r <= 1f) {
                        canvas.drawLine(0f, h - strokePx / 2f, w, h - strokePx / 2f, borderPaint)
                    } else {
                        val inset = strokePx / 2f
                        boundsRect.set(inset, inset, w - inset, h - inset)
                        clipPath.reset()
                        clipPath.addRoundRect(
                            boundsRect,
                            cornerRadii,
                            Path.Direction.CW
                        )
                        canvas.drawPath(clipPath, borderPaint)
                    }
                }
            }

            if (hasTopBar) {
                StatusBarRenderer.drawTopBatteryBar(
                    canvas = canvas,
                    width = w,
                    height = h,
                    density = resources.displayMetrics.density,
                    config = activeCfg,
                    sim = snap.sim,
                    chargePhase = OverlayRenderBus.chargePhase
                )
            }
        }
    }

    private inner class QsHeaderBannerView(context: Context) : View(context) {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val fadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        }
        private val cutoutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
        }
        private val stockMaskCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val stockMaskHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val stockMaskBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (0.85f * resources.displayMetrics.density).coerceAtLeast(1f)
        }
        private var cachedMaskFeatherDp: Int = -1
        private var cachedOuterMaskFilter: BlurMaskFilter? = null
        private var cachedInnerMaskFilter: BlurMaskFilter? = null
        private var cachedSampledBmpKey: String? = null
        private var cachedSampledBmpColor: Int? = null
        private val clipPath = Path()
        private val boundsRect = RectF()
        private val cutoutRect = RectF()
        private val stockMaskRect = RectF()
        private val stockMaskCoreRect = RectF()
        private val srcRect = Rect()
        private val dstRectF = RectF()
        private val cornerRadii = FloatArray(8)
        private var cachedKey: String? = null
        private var failedKey: String? = null
        @Volatile
        private var cachedBitmap: Bitmap? = null
        @Volatile
        private var loadingKey: String? = null

        private var cachedFallbackKey: Long = 0L
        private var cachedFallbackShader: LinearGradient? = null
        private var cachedGradKey: Long = 0L
        private var cachedGradShader: LinearGradient? = null
        private var cachedScrimKey: Long = 0L
        private var cachedScrimShader: LinearGradient? = null
        private var cachedFadeKey: Long = 0L
        private var cachedFadeShader: LinearGradient? = null
        private val clockRenderer = QsHeaderClockRenderer(context)

        init {
            setWillNotDraw(false)
        }

        fun clearCachedBitmapForTrim() {
            cachedKey = null
            failedKey = null
            loadingKey = null
            cachedBitmap = null
            invalidate()
        }

        fun updateMaskFilters(rawFeatherDp: Int) {
            val featherDp = rawFeatherDp.coerceIn(0, 24)
            if (featherDp == cachedMaskFeatherDp) return
            cachedMaskFeatherDp = featherDp
            if (featherDp > 0) {
                val outerPx = dp(featherDp).toFloat().coerceAtLeast(2f)
                val innerPx = (outerPx * 0.45f).coerceAtLeast(1.5f)
                cachedOuterMaskFilter = BlurMaskFilter(outerPx, BlurMaskFilter.Blur.NORMAL)
                cachedInnerMaskFilter = BlurMaskFilter(innerPx, BlurMaskFilter.Blur.NORMAL)
            } else {
                cachedOuterMaskFilter = null
                cachedInnerMaskFilter = null
            }
        }

        private fun computeImageKey(localFilePath: String, imageDataUrl: String): String? {
            return if (localFilePath.isNotBlank()) {
                "file:$localFilePath"
            } else if (imageDataUrl.isNotBlank()) {
                "data:${imageDataUrl.hashCode()}_${imageDataUrl.length}"
            } else {
                null
            }
        }

        private fun resolveSafeBannerFile(localFilePath: String): File? {
            if (localFilePath.isBlank()) return null
            return try {
                val baseDir = context.filesDir.canonicalFile
                val candidate = File(localFilePath).canonicalFile
                val basePrefix = baseDir.path + File.separator
                if (!candidate.path.startsWith(basePrefix)) return null
                if (!candidate.name.startsWith("qs_header_banner_")) return null
                if (!candidate.exists() || !candidate.isFile) return null
                if (candidate.length() !in 1L..(10L * 1024L * 1024L)) return null
                candidate
            } catch (_: Throwable) {
                null
            }
        }

        private fun decodeSampledFile(file: File, maxW: Int, maxH: Int): Bitmap? {
            if (maxW <= 0 || maxH <= 0) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while ((bounds.outWidth / (sample * 2)) >= maxW || (bounds.outHeight / (sample * 2)) >= maxH) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            return BitmapFactory.decodeFile(file.absolutePath, opts)
        }

        private fun decodeSampledBytes(bytes: ByteArray, maxW: Int, maxH: Int): Bitmap? {
            if (maxW <= 0 || maxH <= 0) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while ((bounds.outWidth / (sample * 2)) >= maxW || (bounds.outHeight / (sample * 2)) >= maxH) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        }

        fun preloadImageAsync(localFilePath: String, imageDataUrl: String) {
            val nextKey = computeImageKey(localFilePath, imageDataUrl)
            if (nextKey == null) {
                cachedKey = null
                failedKey = null
                loadingKey = null
                cachedBitmap = null
                return
            }
            if (nextKey == cachedKey && cachedBitmap?.isRecycled == false) return
            if (nextKey == failedKey) return
            if (nextKey == loadingKey) return
            loadingKey = nextKey
            val targetMaxW = (width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels).coerceIn(1, 1280)
            val targetMaxH = (height.takeIf { it > 0 } ?: dp(260)).coerceIn(1, 720)
            try {
                getOrCreateBannerDecodeExecutor().execute {
                    val decoded = try {
                        val builtInAsset = dev.statuscraft.oneui9.model.BuiltInQsHeaderBanners.resolveSafeAssetPath(localFilePath)
                        if (builtInAsset != null) {
                            dev.statuscraft.oneui9.model.BuiltInQsHeaderBanners.decodeSampledAsset(
                                context = context,
                                assetPath = builtInAsset,
                                maxW = targetMaxW,
                                maxH = targetMaxH
                            )
                        } else {
                            val safeFile = resolveSafeBannerFile(localFilePath)
                            if (safeFile != null) {
                                decodeSampledFile(safeFile, targetMaxW, targetMaxH)
                            } else {
                                null
                            }
                        }
                    } catch (_: Throwable) {
                        null
                    } ?: try {
                        if (imageDataUrl.isNotBlank() && imageDataUrl.length <= 4_000_000) {
                            val commaIdx = imageDataUrl.indexOf(',')
                            val payload = if (commaIdx >= 0) imageDataUrl.substring(commaIdx + 1) else imageDataUrl
                            val bytes = Base64.decode(payload, Base64.DEFAULT)
                            if (bytes.size <= 3_000_000) {
                                decodeSampledBytes(bytes, targetMaxW, targetMaxH)
                            } else {
                                null
                            }
                        } else {
                            null
                        }
                    } catch (_: Throwable) {
                        null
                    }
                    mainHandler.post {
                        if (loadingKey != nextKey) {
                            return@post
                        }
                        if (qsHeaderBannerView !== this@QsHeaderBannerView) {
                            loadingKey = null
                            return@post
                        }
                        val old = cachedBitmap
                        cachedBitmap = decoded
                        cachedKey = nextKey
                        failedKey = if (decoded == null) nextKey else null
                        loadingKey = null
                        if (decoded !== old) {
                            invalidate()
                        }
                    }
                }
            } catch (_: Throwable) {
                loadingKey = null
                failedKey = nextKey
            }
        }

        private fun resolveBannerBitmap(localFilePath: String, imageDataUrl: String): Bitmap? {
            val nextKey = computeImageKey(localFilePath, imageDataUrl) ?: return null
            if (nextKey == failedKey) return null
            if (nextKey == cachedKey) {
                val bmp = cachedBitmap
                if (bmp != null && !bmp.isRecycled) return bmp
            }
            preloadImageAsync(localFilePath, imageDataUrl)
            return cachedBitmap?.takeUnless { it.isRecycled }
        }

        private fun resolveMaterialYouSurfaceColor(isDark: Boolean): Int {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                try {
                    context.getColor(
                        if (isDark) android.R.color.system_neutral1_900
                        else android.R.color.system_neutral1_50
                    )
                } catch (_: Throwable) {
                    if (isDark) 0xFF1B1E24.toInt() else 0xFFE9EDF5.toInt()
                }
            } else {
                if (isDark) 0xFF1B1E24.toInt() else 0xFFE9EDF5.toInt()
            }
        }

        private fun blendRgb(c1: Int, c2: Int, ratio2: Float): Int {
            val t = ratio2.coerceIn(0f, 1f)
            val r = (Color.red(c1) * (1f - t) + Color.red(c2) * t).toInt().coerceIn(0, 255)
            val g = (Color.green(c1) * (1f - t) + Color.green(c2) * t).toInt().coerceIn(0, 255)
            val b = (Color.blue(c1) * (1f - t) + Color.blue(c2) * t).toInt().coerceIn(0, 255)
            return Color.rgb(r, g, b)
        }

        /**
         * Estimates Samsung One UI's translucent frosted shade surface color by blending
         * One UI's light/dark frost veil over the user's live wallpaper average color.
         * Prevents a harsh white sticker pill over dark wallpapers in Light Theme.
         */
        private fun resolveAdaptiveShadeBackingColor(isDarkShade: Boolean, useMaterialYou: Boolean): Int {
            val wpColor = OverlayRenderBus.homeWallpaperAvgColor
            val baseShade = if (isDarkShade) {
                val darkFrost = 0xFF161920.toInt()
                if (wpColor != null) blendRgb(darkFrost, wpColor, 0.18f) else darkFrost
            } else {
                val lightFrost = 0xFFDFE4EC.toInt()
                if (wpColor != null) blendRgb(lightFrost, wpColor, 0.46f) else 0xFFB8C0CA.toInt()
            }
            return if (useMaterialYou) {
                blendRgb(baseShade, resolveMaterialYouSurfaceColor(isDarkShade), 0.35f)
            } else {
                baseShade
            }
        }

        private fun sampleBannerRegionColor(
            hb: dev.statuscraft.oneui9.model.QuickSettingsHeaderBannerConfig,
            w: Float,
            h: Float,
            maskCx: Float,
            maskCy: Float,
            isDarkShade: Boolean
        ): Int {
            return when (hb.source) {
                "solid" -> parseSafeColor(hb.solidColor, Color.BLACK)
                "material_you" -> resolveMaterialYouSurfaceColor(isDarkShade)
                "image" -> {
                    val bmp = resolveBannerBitmap(hb.localFilePath, hb.imageDataUrl)
                    val key = cachedKey
                    if (bmp != null && !bmp.isRecycled && bmp.width > 0 && bmp.height > 0) {
                        if (key != null && key == cachedSampledBmpKey && cachedSampledBmpColor != null) {
                            cachedSampledBmpColor!!
                        } else {
                            var tempSoft: Bitmap? = null
                            val sampled = try {
                                val readable = if (bmp.config == Bitmap.Config.HARDWARE) {
                                    bmp.copy(Bitmap.Config.ARGB_8888, false)?.also { tempSoft = it }
                                } else {
                                    bmp
                                }
                                var rSum = 0L
                                var gSum = 0L
                                var bSum = 0L
                                var count = 0
                                if (readable != null && !readable.isRecycled && readable.width > 0 && readable.height > 0) {
                                    val nx = (maskCx / w.coerceAtLeast(1f)).coerceIn(0.05f, 0.95f)
                                    val ny = (maskCy / h.coerceAtLeast(1f)).coerceIn(0.05f, 0.95f)
                                    for (dx in -2..2) {
                                        for (dy in -1..1) {
                                            val px = ((nx + dx * 0.05f).coerceIn(0f, 0.99f) * (readable.width - 1)).toInt()
                                            val py = ((ny + dy * 0.05f).coerceIn(0f, 0.99f) * (readable.height - 1)).toInt()
                                            val c = readable.getPixel(px, py)
                                            if (Color.alpha(c) >= 40) {
                                                rSum += Color.red(c)
                                                gSum += Color.green(c)
                                                bSum += Color.blue(c)
                                                count++
                                            }
                                        }
                                    }
                                }
                                if (count > 0) {
                                    Color.rgb((rSum / count).toInt(), (gSum / count).toInt(), (bSum / count).toInt())
                                } else {
                                    resolveAdaptiveShadeBackingColor(isDarkShade, useMaterialYou = false)
                                }
                            } catch (_: Throwable) {
                                resolveAdaptiveShadeBackingColor(isDarkShade, useMaterialYou = false)
                            } finally {
                                val t = tempSoft
                                if (t != null && !t.isRecycled) t.recycle()
                            }
                            cachedSampledBmpKey = key
                            cachedSampledBmpColor = sampled
                            sampled
                        }
                    } else {
                        resolveAdaptiveShadeBackingColor(isDarkShade, useMaterialYou = false)
                    }
                }
                else -> {
                    val cStart = parseSafeColor(hb.gradientStartColor, 0xFF0F172A.toInt())
                    val cEnd = parseSafeColor(hb.gradientEndColor, 0xFF1D4ED8.toInt())
                    val rad = (hb.gradientAngle.coerceIn(0, 360) - 90.0) * PI / 180.0
                    val dx = cos(rad).toFloat()
                    val dy = sin(rad).toFloat()
                    val halfSpan = ((abs(w * dx) + abs(h * dy)) / 2f).coerceAtLeast(1f)
                    val proj = (maskCx - w / 2f) * dx + (maskCy - h / 2f) * dy
                    val frac = ((proj + halfSpan) / (2f * halfSpan)).coerceIn(0f, 1f)
                    blendRgb(cStart, cEnd, frac)
                }
            }
        }

        private fun parseSafeColor(hex: String, fallback: Int): Int {
            return try {
                Color.parseColor(hex)
            } catch (_: Throwable) {
                fallback
            }
        }

        private var currentCutoutWidthDp: Float = 115f
        private var targetCutoutWidthDp: Int = 115
        private var cutoutAnimator: ValueAnimator? = null

        fun setCutoutWidthImmediateDp(widthDp: Int) {
            cutoutAnimator?.cancel()
            cutoutAnimator = null
            targetCutoutWidthDp = widthDp
            currentCutoutWidthDp = widthDp.toFloat()
        }

        fun animateCutoutWidthDp(widthDp: Int) {
            if (widthDp == targetCutoutWidthDp) return
            targetCutoutWidthDp = widthDp
            cutoutAnimator?.cancel()
            val start = currentCutoutWidthDp
            val end = widthDp.toFloat()
            if (visibility != View.VISIBLE || abs(end - start) < 1f) {
                currentCutoutWidthDp = end
                invalidate()
                return
            }
            cutoutAnimator = ValueAnimator.ofFloat(start, end).apply {
                duration = 130L
                interpolator = DecelerateInterpolator(1.6f)
                addUpdateListener { anim ->
                    currentCutoutWidthDp = anim.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        override fun onDetachedFromWindow() {
            cutoutAnimator?.cancel()
            cutoutAnimator = null
            loadingKey = null
            failedKey = null
            cachedBitmap = null
            cachedKey = null
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val snap = OverlayRenderBus.snapshot
            if (!snap.running || visibility != View.VISIBLE) return
            val qs = snap.config.quickSettings
            val hb = qs.headerBanner
            if (!qs.enabled || !hb.enabled || hb.opacity <= 0) return

            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val nightMode = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            val isDarkShade = when (qs.backdropTheme) {
                "dark" -> true
                "light" -> false
                else -> nightMode
            }

            val fadePct = hb.bottomFadePercent.coerceIn(0, 80)
            val bannerAlphaByte = ((hb.opacity.coerceIn(20, 100) / 100f) * 255f).toInt().coerceIn(0, 255)
            val applyActionCutout = hb.preserveActionButtons && !(qs.pixelCompat && hb.autoAlignCutout)
            val applyStockClockMask = hb.maskStockClockDate &&
                !qs.pixelCompat &&
                (hb.headerClock.enabled || !hb.preserveLeftClockDate)

            val r = dp(hb.cornerRadiusDp.coerceIn(0, 36)).toFloat().coerceAtMost(minOf(w / 2f, h))
            val topR = if (hb.horizontalMarginDp > 0 && hb.offsetYDp > 0) r else 0f
            boundsRect.set(0f, 0f, w, h)
            cornerRadii[0] = topR
            cornerRadii[1] = topR
            cornerRadii[2] = topR
            cornerRadii[3] = topR
            cornerRadii[4] = r
            cornerRadii[5] = r
            cornerRadii[6] = r
            cornerRadii[7] = r
            clipPath.reset()
            clipPath.addRoundRect(boundsRect, cornerRadii, Path.Direction.CW)

            val resolvedCutout = if (applyActionCutout || applyStockClockMask) {
                QsCutoutAligner.resolveEffectiveCutout(this@QuickSettingsOverlayService, hb)
            } else {
                null
            }
            val cutTop = if (resolvedCutout != null) {
                (dp(resolvedCutout.topDp.coerceIn(28, 120)) - dp(hb.offsetYDp.coerceIn(0, 40))).toFloat()
            } else {
                0f
            }
            val cutH = if (resolvedCutout != null) {
                dp(resolvedCutout.heightDp.coerceIn(24, 80)).toFloat()
            } else {
                0f
            }
            val cutW = (currentCutoutWidthDp * resources.displayMetrics.density).coerceAtMost(w)
            val sideInset = if (resolvedCutout != null) {
                (dp(resolvedCutout.rightMarginDp.coerceIn(0, 40)) - dp(hb.horizontalMarginDp.coerceIn(0, 24))).coerceAtLeast(0).toFloat()
            } else {
                0f
            }
            val cutRight = (w - sideInset).coerceAtMost(w)
            val cutLeft = (cutRight - cutW).coerceAtLeast(0f)
            val cutBottom = cutTop + cutH

            // Step 1: Seamless wallpaper-adaptive feathered under-patch over Samsung's stock QS clock/date.
            // Drawn BEFORE the banner opacity & bottom-fade layer so the banner artwork still feathers
            // smoothly across the bottom while blocking stock text without leaving a harsh white pill.
            if (applyStockClockMask && resolvedCutout != null) {
                val maskH = dp(hb.stockClockMaskHeightDp.coerceIn(18, 64)).toFloat()
                val maskTop = cutTop + (cutH - maskH) / 2f + dp(hb.stockClockMaskOffsetYDp.coerceIn(-24, 24)).toFloat()
                val maskBottom = maskTop + maskH
                val maskLeft = (dp(hb.stockClockMaskOffsetXDp.coerceIn(0, 80)) - dp(hb.horizontalMarginDp.coerceIn(0, 24)))
                    .coerceAtLeast(0)
                    .toFloat()
                val maxMaskRight = if (applyActionCutout) {
                    (cutLeft - dp(12).toFloat()).coerceAtLeast(maskLeft)
                } else {
                    w
                }
                val maskRight = (maskLeft + dp(hb.stockClockMaskWidthDp.coerceIn(80, 280)).toFloat())
                    .coerceAtMost(maxMaskRight)
                    .coerceAtMost(w)
                if (maskRight > maskLeft + dp(20).toFloat() && maskBottom > 0f && maskTop < h) {
                    val maskCx = (maskLeft + maskRight) / 2f
                    val maskCy = (maskTop + maskBottom) / 2f
                    val shadeAdaptive = resolveAdaptiveShadeBackingColor(
                        isDarkShade = isDarkShade,
                        useMaterialYou = hb.source == "material_you"
                    )
                    val backingBase = when (hb.stockClockMaskStyle) {
                        "banner_match" -> sampleBannerRegionColor(hb, w, h, maskCx, maskCy, isDarkShade)
                        "frosted_pill" -> blendRgb(
                            shadeAdaptive,
                            if (isDarkShade) 0xFF282D38.toInt() else 0xFFFFFFFF.toInt(),
                            if (isDarkShade) 0.28f else 0.34f
                        )
                        "custom" -> parseSafeColor(hb.stockClockMaskCustomColor, shadeAdaptive)
                        else -> shadeAdaptive
                    }
                    val br = Color.red(backingBase)
                    val bg = Color.green(backingBase)
                    val bb = Color.blue(backingBase)
                    val opacityFactor = (hb.stockClockMaskOpacity.coerceIn(50, 100) / 100f)
                    val featherDp = cachedMaskFeatherDp.coerceAtLeast(0)

                    val maskPillR = (maskH / 2f).coerceAtLeast(dp(10).toFloat())
                    val maskClipSave = canvas.save()
                    canvas.clipPath(clipPath)
                    stockMaskRect.set(maskLeft, maskTop, maskRight, maskBottom)

                    if (hb.stockClockMaskStyle == "frosted_pill") {
                        stockMaskHaloPaint.maskFilter = cachedInnerMaskFilter
                        stockMaskHaloPaint.color = Color.argb((215f * opacityFactor).toInt().coerceIn(0, 255), br, bg, bb)
                        canvas.drawRoundRect(stockMaskRect, maskPillR, maskPillR, stockMaskHaloPaint)
                        stockMaskBorderPaint.color = if (isDarkShade) {
                            Color.argb((42f * opacityFactor).toInt().coerceIn(0, 255), 255, 255, 255)
                        } else {
                            Color.argb((76f * opacityFactor).toInt().coerceIn(0, 255), 255, 255, 255)
                        }
                        canvas.drawRoundRect(stockMaskRect, maskPillR, maskPillR, stockMaskBorderPaint)
                    } else if (featherDp > 0 && cachedOuterMaskFilter != null) {
                        val featherPx = dp(featherDp).toFloat()
                        val expand = featherPx * 0.22f
                        stockMaskCoreRect.set(
                            (maskLeft - expand).coerceAtLeast(0f),
                            maskTop - expand * 0.5f,
                            (maskRight + expand).coerceAtMost(w),
                            maskBottom + expand * 0.5f
                        )
                        stockMaskHaloPaint.maskFilter = cachedOuterMaskFilter
                        stockMaskHaloPaint.color = Color.argb((242f * opacityFactor).toInt().coerceIn(0, 255), br, bg, bb)
                        canvas.drawRoundRect(stockMaskCoreRect, maskPillR + expand, maskPillR + expand, stockMaskHaloPaint)

                        // Inset solid core with softer feather so stock digits are 100% blocked with zero sharp pill border
                        val insetX = minOf(featherPx * 0.45f, (maskRight - maskLeft) * 0.16f)
                        val insetY = minOf(featherPx * 0.38f, maskH * 0.25f)
                        stockMaskCoreRect.set(
                            maskLeft + insetX,
                            maskTop + insetY,
                            maskRight - insetX,
                            maskBottom - insetY
                        )
                        if (stockMaskCoreRect.width() > 4f && stockMaskCoreRect.height() > 4f) {
                            stockMaskCorePaint.maskFilter = cachedInnerMaskFilter
                            stockMaskCorePaint.color = Color.argb((255f * opacityFactor).toInt().coerceIn(0, 255), br, bg, bb)
                            val innerR = (stockMaskCoreRect.height() / 2f).coerceAtLeast(dp(6).toFloat())
                            canvas.drawRoundRect(stockMaskCoreRect, innerR, innerR, stockMaskCorePaint)
                        }
                    } else {
                        stockMaskCorePaint.maskFilter = null
                        stockMaskCorePaint.color = Color.argb((255f * opacityFactor).toInt().coerceIn(0, 255), br, bg, bb)
                        canvas.drawRoundRect(stockMaskRect, maskPillR, maskPillR, stockMaskCorePaint)
                    }
                    canvas.restoreToCount(maskClipSave)
                }
            }

            // Step 2: Banner artwork layer with opacity, bottom fade, and right/left action cutouts
            val needsLayer = bannerAlphaByte < 255 || fadePct > 0 || applyActionCutout
            val layerSave = if (needsLayer) {
                canvas.saveLayerAlpha(0f, 0f, w, h, bannerAlphaByte)
            } else {
                -1
            }

            val clipSave = canvas.save()
            canvas.clipPath(clipPath)

            when (hb.source) {
                "image" -> {
                    val bmp = resolveBannerBitmap(hb.localFilePath, hb.imageDataUrl)
                    if (bmp != null && bmp.width > 0 && bmp.height > 0) {
                        val viewRatio = w / h
                        val bmpRatio = bmp.width.toFloat() / bmp.height.toFloat()
                        if (bmpRatio > viewRatio) {
                            val cropW = (bmp.height * viewRatio).toInt().coerceIn(1, bmp.width)
                            val left = ((bmp.width - cropW) / 2).coerceAtLeast(0)
                            srcRect.set(left, 0, left + cropW, bmp.height)
                        } else {
                            val cropH = (bmp.width / viewRatio).toInt().coerceIn(1, bmp.height)
                            val maxTop = (bmp.height - cropH).coerceAtLeast(0)
                            val top = when (hb.cropMode) {
                                "top" -> 0
                                "bottom" -> maxTop
                                else -> maxTop / 2
                            }
                            srcRect.set(0, top, bmp.width, top + cropH)
                        }
                        dstRectF.set(0f, 0f, w, h)
                        canvas.drawBitmap(bmp, srcRect, dstRectF, bitmapPaint)
                    } else {
                        val fbKey = (w.toBits().toLong() shl 32) xor h.toBits().toLong()
                        if (cachedFallbackShader == null || cachedFallbackKey != fbKey) {
                            cachedFallbackKey = fbKey
                            cachedFallbackShader = LinearGradient(
                                0f, 0f, w, h,
                                0xFF1E293B.toInt(), 0xFF0F172A.toInt(),
                                Shader.TileMode.CLAMP
                            )
                        }
                        fillPaint.shader = cachedFallbackShader
                        canvas.drawRect(0f, 0f, w, h, fillPaint)
                        fillPaint.shader = null
                    }
                }
                "solid" -> {
                    fillPaint.shader = null
                    fillPaint.color = parseSafeColor(hb.solidColor, Color.BLACK)
                    canvas.drawRect(0f, 0f, w, h, fillPaint)
                }
                "material_you" -> {
                    fillPaint.shader = null
                    fillPaint.color = resolveMaterialYouSurfaceColor(isDarkShade)
                    canvas.drawRect(0f, 0f, w, h, fillPaint)
                }
                else -> {
                    val cStart = parseSafeColor(hb.gradientStartColor, 0xFF0F172A.toInt())
                    val cEnd = parseSafeColor(hb.gradientEndColor, 0xFF1D4ED8.toInt())
                    val angle = hb.gradientAngle.coerceIn(0, 360)
                    var gk = w.toBits().toLong()
                    gk = gk * 31L + h.toBits().toLong()
                    gk = gk * 31L + cStart.toLong()
                    gk = gk * 31L + cEnd.toLong()
                    gk = gk * 31L + angle.toLong()
                    if (cachedGradShader == null || cachedGradKey != gk) {
                        cachedGradKey = gk
                        val rad = (angle - 90.0) * PI / 180.0
                        val dx = cos(rad).toFloat()
                        val dy = sin(rad).toFloat()
                        val halfSpan = (abs(w * dx) + abs(h * dy)) / 2f
                        val cx = w / 2f
                        val cy = h / 2f
                        cachedGradShader = LinearGradient(
                            cx - dx * halfSpan,
                            cy - dy * halfSpan,
                            cx + dx * halfSpan,
                            cy + dy * halfSpan,
                            cStart,
                            cEnd,
                            Shader.TileMode.CLAMP
                        )
                    }
                    fillPaint.shader = cachedGradShader
                    canvas.drawRect(0f, 0f, w, h, fillPaint)
                    fillPaint.shader = null
                }
            }

            val scrimPct = hb.darkScrimOpacity.coerceIn(0, 70)
            if (scrimPct > 0) {
                val scrimAlpha = ((scrimPct / 100f) * 255f).toInt().coerceIn(0, 255)
                val midAlpha = (scrimAlpha * 0.42f).toInt().coerceIn(0, 255)
                val scrimH = minOf(h, dp(56).toFloat())
                val sk = (scrimH.toBits().toLong() shl 16) xor scrimAlpha.toLong()
                if (cachedScrimShader == null || cachedScrimKey != sk) {
                    cachedScrimKey = sk
                    cachedScrimShader = LinearGradient(
                        0f, 0f, 0f, scrimH,
                        intArrayOf(
                            Color.argb(scrimAlpha, 0, 0, 0),
                            Color.argb(midAlpha, 0, 0, 0),
                            Color.TRANSPARENT
                        ),
                        floatArrayOf(0f, 0.55f, 1f),
                        Shader.TileMode.CLAMP
                    )
                }
                scrimPaint.shader = cachedScrimShader
                canvas.drawRect(0f, 0f, w, scrimH, scrimPaint)
                scrimPaint.shader = null
            }

            canvas.restoreToCount(clipSave)

            if (layerSave >= 0) {
                if (fadePct > 0) {
                    val fadeStartY = (h * (1f - fadePct / 100f)).coerceIn(0f, h)
                    val fk = (fadeStartY.toBits().toLong() shl 32) xor h.toBits().toLong()
                    if (cachedFadeShader == null || cachedFadeKey != fk) {
                        cachedFadeKey = fk
                        cachedFadeShader = LinearGradient(
                            0f, fadeStartY, 0f, h,
                            Color.BLACK,
                            Color.TRANSPARENT,
                            Shader.TileMode.CLAMP
                        )
                    }
                    fadePaint.shader = cachedFadeShader
                    canvas.drawRect(0f, 0f, w, h, fadePaint)
                    fadePaint.shader = null
                }

                if (applyActionCutout && resolvedCutout != null) {
                    val feather = dp(4).toFloat()
                    val pillR = (cutH / 2f).coerceAtLeast(dp(12).toFloat())
                    if (cutBottom > 0f && cutTop < h && cutRight > cutLeft) {
                        cutoutPaint.color = Color.argb(115, 0, 0, 0)
                        cutoutRect.set(cutLeft - feather, cutTop - feather, cutRight + feather, cutBottom + feather)
                        canvas.drawRoundRect(cutoutRect, pillR + feather, pillR + feather, cutoutPaint)

                        cutoutPaint.color = Color.BLACK
                        cutoutRect.set(cutLeft, cutTop, cutRight, cutBottom)
                        canvas.drawRoundRect(cutoutRect, pillR, pillR, cutoutPaint)
                    }

                    // When Custom Header Clock is enabled, skip the stock left cutout so the banner
                    // cleanly covers Samsung's stock QS clock/date underneath our custom clock.
                    if (hb.preserveLeftClockDate && !hb.headerClock.enabled && cutBottom > 0f && cutTop < h) {
                        val leftStart = (dp(hb.leftCutoutLeftMarginDp.coerceIn(0, 140)) - dp(hb.horizontalMarginDp.coerceIn(0, 24)))
                            .coerceAtLeast(0)
                            .toFloat()
                            .coerceAtMost(w)
                        val maxLeftEnd = (cutLeft - dp(8).toFloat()).coerceAtLeast(leftStart)
                        val desiredLeftW = dp(hb.leftCutoutWidthDp.coerceIn(44, 220)).toFloat()
                        val leftEnd = (leftStart + desiredLeftW).coerceAtMost(maxLeftEnd)
                        val leftH = dp(hb.leftCutoutHeightDp.coerceIn(18, 52)).toFloat()
                        val leftTop = cutTop + (cutH - leftH) / 2f
                        val leftBottom = leftTop + leftH
                        val leftFeather = 2.5f * resources.displayMetrics.density
                        val leftPillR = (leftH / 2f).coerceAtLeast(dp(9).toFloat())
                        if (leftEnd > leftStart + dp(20).toFloat() && leftBottom > 0f && leftTop < h) {
                            cutoutPaint.color = Color.argb(110, 0, 0, 0)
                            cutoutRect.set(
                                leftStart - leftFeather,
                                leftTop - leftFeather,
                                leftEnd + leftFeather,
                                leftBottom + leftFeather
                            )
                            canvas.drawRoundRect(cutoutRect, leftPillR + leftFeather, leftPillR + leftFeather, cutoutPaint)

                            cutoutPaint.color = Color.BLACK
                            cutoutRect.set(leftStart, leftTop, leftEnd, leftBottom)
                            canvas.drawRoundRect(cutoutRect, leftPillR, leftPillR, cutoutPaint)
                        }
                    }
                }

                canvas.restoreToCount(layerSave)
            }

            // Step 3: Draw Custom QS Header Clock cleanly on top at full crispness
            if (hb.headerClock.enabled) {
                val clockClip = canvas.save()
                canvas.clipPath(clipPath)
                clockRenderer.draw(
                    canvas = canvas,
                    bannerWidthPx = w,
                    bannerHeightPx = h,
                    density = resources.displayMetrics.density,
                    hc = hb.headerClock,
                    isDarkShade = isDarkShade
                )
                canvas.restoreToCount(clockClip)
            }
        }
    }

    /**
     * Invisible top status-bar gesture strip for Quick Tap Actions.
     * Supports Left / Center / Right single-tap zones, Double-Tap anywhere, Long-Press,
     * and native downward swipe pass-through so Notification & Quick Settings pull-downs
     * always remain instant and natural.
     */
    private inner class StatusBarQuickTapView(
        context: Context,
        private val zone: QuickTapZone
    ) : View(context) {
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private val doubleTapMaxDistPx = 44f * resources.displayMetrics.density
        private val doubleTapTimeoutMs = 250L
        private val longPressTimeoutMs = 430L

        private var downX = 0f
        private var downY = 0f
        private var downRawX = 0f
        private var downRawY = 0f
        private var movedBeyondSlop = false
        private var swipeHandled = false
        private var longPressTriggered = false
        private var touchInsideLivePill = false

        private var lastTapUpMs = 0L
        private var lastTapX = 0f
        private var pendingSingleTapAction: String = "none"
        private var pendingSingleTapPackage: String = ""

        private val pendingSingleTapRunnable = Runnable {
            val act = pendingSingleTapAction
            val pkg = pendingSingleTapPackage
            pendingSingleTapAction = "none"
            pendingSingleTapPackage = ""
            lastTapUpMs = 0L
            if (act != "none") {
                val qt = OverlayRenderBus.snapshot.config.quickTapActions
                if (qt.hapticFeedback) {
                    try {
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    } catch (_: Throwable) {
                    }
                }
                executeQuickTapActionInternal(act, pkg)
            }
        }

        private val longPressRunnable = Runnable {
            val qt = OverlayRenderBus.snapshot.config.quickTapActions
            if (qt.enabled && qt.longPressAction != "none" && !movedBeyondSlop && !swipeHandled && !touchInsideLivePill) {
                longPressTriggered = true
                cancelPendingSingleTap()
                if (qt.hapticFeedback) {
                    try {
                        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    } catch (_: Throwable) {
                    }
                }
                executeQuickTapActionInternal(qt.longPressAction, qt.longPressCustomAppPackage)
            }
        }

        fun cancelPendingGestures() {
            removeCallbacks(longPressRunnable)
            cancelPendingSingleTap()
        }

        private fun cancelPendingSingleTap() {
            removeCallbacks(pendingSingleTapRunnable)
            pendingSingleTapAction = "none"
            pendingSingleTapPackage = ""
        }

        private fun isPointInsideLivePill(rawX: Float, rawY: Float): Boolean {
            val pill = OverlayRenderBus.livePillHitbox ?: return false
            return rawX >= pill.x &&
                rawX <= (pill.x + pill.width) &&
                rawY >= pill.y &&
                rawY <= (pill.y + pill.height)
        }

        private fun resolveZoneAction(qt: QuickTapActionsConfig): Pair<String, String> = when (zone) {
            QuickTapZone.LEFT -> qt.leftTapAction to qt.leftCustomAppPackage
            QuickTapZone.CENTER -> qt.centerTapAction to qt.centerCustomAppPackage
            QuickTapZone.RIGHT -> qt.rightTapAction to qt.rightCustomAppPackage
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val qt = OverlayRenderBus.snapshot.config.quickTapActions
            if (!qt.enabled) return false

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    downRawX = event.rawX
                    downRawY = event.rawY
                    movedBeyondSlop = false
                    swipeHandled = false
                    longPressTriggered = false
                    touchInsideLivePill = isPointInsideLivePill(downRawX, downRawY)
                    removeCallbacks(longPressRunnable)
                    if (!touchInsideLivePill && qt.longPressAction != "none") {
                        postDelayed(longPressRunnable, longPressTimeoutMs)
                    }
                    return true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.x - downX
                    val dy = event.y - downY
                    if (!movedBeyondSlop && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        movedBeyondSlop = true
                        removeCallbacks(longPressRunnable)
                    }
                    if (!swipeHandled && dy > touchSlop * 1.35f && dy > abs(dx) * 1.2f) {
                        swipeHandled = true
                        cancelPendingGestures()
                        val isRightEdge = zone == QuickTapZone.RIGHT
                        if (qt.swipeDownRightOpensQs && isRightEdge) {
                            if (!expandQuickSettingsShade()) {
                                expandNotificationsShade()
                            }
                        } else {
                            expandNotificationsShade()
                        }
                    }
                    return true
                }

                MotionEvent.ACTION_UP -> {
                    removeCallbacks(longPressRunnable)
                    if (swipeHandled || longPressTriggered || movedBeyondSlop) {
                        return true
                    }
                    if (touchInsideLivePill) {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        val pill = StatusCraftNotificationListener.activeLivePill
                        val mp = OverlayRenderBus.snapshot.config.mediaPlayer
                        if (mp.enabled &&
                            pill != null &&
                            pill.isMedia &&
                            StatusCraftNotificationListener.activeMediaSnapshot != null
                        ) {
                            handleToggleMediaCard()
                        } else if (pill != null) {
                            handleToggleLiveActivityCard()
                        }
                        return true
                    }
                    val now = SystemClock.uptimeMillis()
                    val hasDoubleTap = qt.doubleTapAction != "none"
                    val (zoneAction, zonePkg) = resolveZoneAction(qt)

                    if (hasDoubleTap) {
                        val isSecondTap = lastTapUpMs > 0L &&
                            (now - lastTapUpMs) <= doubleTapTimeoutMs &&
                            abs(downX - lastTapX) <= doubleTapMaxDistPx
                        if (isSecondTap) {
                            cancelPendingSingleTap()
                            lastTapUpMs = 0L
                            if (qt.hapticFeedback) {
                                try {
                                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                } catch (_: Throwable) {
                                }
                            }
                            executeQuickTapActionInternal(qt.doubleTapAction, qt.doubleTapCustomAppPackage)
                        } else {
                            lastTapUpMs = now
                            lastTapX = downX
                            cancelPendingSingleTap()
                            if (zoneAction != "none") {
                                pendingSingleTapAction = zoneAction
                                pendingSingleTapPackage = zonePkg
                                postDelayed(pendingSingleTapRunnable, doubleTapTimeoutMs)
                            }
                        }
                    } else if (zoneAction != "none") {
                        if (qt.hapticFeedback) {
                            try {
                                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            } catch (_: Throwable) {
                            }
                        }
                        executeQuickTapActionInternal(zoneAction, zonePkg)
                    }
                    return true
                }

                MotionEvent.ACTION_CANCEL -> {
                    removeCallbacks(longPressRunnable)
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }

}
