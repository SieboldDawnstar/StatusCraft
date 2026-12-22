package dev.statuscraft.oneui9.overlay

import android.Manifest
import android.animation.ValueAnimator
import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.app.WallpaperColors
import android.app.WallpaperManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import java.util.concurrent.ConcurrentHashMap
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.TrafficStats
import android.net.wifi.ScanResult
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.nfc.NfcAdapter
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.service.quicksettings.TileService
import android.telephony.SignalStrength
import android.telephony.SubscriptionManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import android.hardware.display.DisplayManager
import android.text.format.DateFormat
import android.view.Display
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import dev.statuscraft.oneui9.R
import dev.statuscraft.oneui9.model.BuiltInQsHeaderBanners
import dev.statuscraft.oneui9.model.ConfigStore
import dev.statuscraft.oneui9.model.MediaPlayerConfig
import dev.statuscraft.oneui9.model.PresetAutoSwitchEngine
import dev.statuscraft.oneui9.model.StatusBarConfig
import dev.statuscraft.oneui9.model.StatusBarFontManager
import dev.statuscraft.oneui9.render.LiveNotificationPill
import dev.statuscraft.oneui9.render.SimulationState
import dev.statuscraft.oneui9.render.StatusBarRenderer
import dev.statuscraft.oneui9.shizuku.ShizukuBridge
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet

object OverlayRenderBus {
    data class LivePillHitboxRect(
        val x: Int,
        val y: Int,
        val width: Int,
        val height: Int
    )

    data class Snapshot(
        val running: Boolean = false,
        val config: StatusBarConfig = StatusBarConfig(),
        val sim: SimulationState = SimulationState(),
        val chargePhase: Float = 0f
    )

    @Volatile
    var snapshot: Snapshot = Snapshot()
        private set

    @Volatile
    var protectedWindowActive: Boolean = false
        private set

    @Volatile
    var probeFullscreenActive: Boolean = false
        private set

    @Volatile
    var accessibilityFullscreenActive: Boolean = false
        private set

    val fullscreenActive: Boolean
        get() = probeFullscreenActive || accessibilityFullscreenActive

    @Volatile
    var dreamingActive: Boolean = false
        private set

    @Volatile
    var aodWindowActive: Boolean = false
        private set

    @Volatile
    var lockScreenActive: Boolean = false
        private set

    @Volatile
    var lastUnlockElapsedMs: Long = 0L
        private set

    @Volatile
    var screenOffOrDoze: Boolean = false
        private set

    @Volatile
    var lightStatusBarApp: Boolean? = null
        private set

    @Volatile
    var foregroundAppPackage: String? = null
        private set

    @Volatile
    var homeWallpaperAvgColor: Int? = null
        private set

    @Volatile
    var burnInOffsetXPx: Int = 0
        private set

    @Volatile
    var burnInOffsetYPx: Int = 0
        private set

    @Volatile
    var livePillHitbox: LivePillHitboxRect? = null
        private set

    @Volatile
    var activeCompactIslandHalfWidthPx: Int = 0
        private set

    @Volatile
    var flashlightActive: Boolean = false
        private set

    private val listeners = CopyOnWriteArraySet<(Boolean) -> Unit>()
    private val chargePhaseListeners = CopyOnWriteArraySet<() -> Unit>()
    private val livePillFrameListeners = CopyOnWriteArraySet<() -> Unit>()
    private val protectedListeners = CopyOnWriteArraySet<() -> Unit>()
    private val pixelWindowListeners = CopyOnWriteArraySet<() -> Unit>()

    fun addListener(listener: (layoutChanged: Boolean) -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: (layoutChanged: Boolean) -> Unit) {
        listeners.remove(listener)
    }

    fun addChargePhaseListener(listener: () -> Unit) {
        chargePhaseListeners.add(listener)
    }

    fun removeChargePhaseListener(listener: () -> Unit) {
        chargePhaseListeners.remove(listener)
    }

    fun addLivePillFrameListener(listener: () -> Unit) {
        livePillFrameListeners.add(listener)
    }

    fun removeLivePillFrameListener(listener: () -> Unit) {
        livePillFrameListeners.remove(listener)
    }

    fun notifyLivePillFrame() {
        livePillFrameListeners.forEach { it() }
    }

    fun addProtectedListener(listener: () -> Unit) {
        protectedListeners.add(listener)
    }

    fun removeProtectedListener(listener: () -> Unit) {
        protectedListeners.remove(listener)
    }

    fun addPixelWindowListener(listener: () -> Unit) {
        pixelWindowListeners.add(listener)
    }

    fun removePixelWindowListener(listener: () -> Unit) {
        pixelWindowListeners.remove(listener)
    }

    fun notifyPixelWindowTransition() {
        pixelWindowListeners.forEach { it() }
    }

    fun setProtectedWindowActive(active: Boolean) {
        if (protectedWindowActive == active) return
        protectedWindowActive = active
        protectedListeners.forEach { it() }
        listeners.forEach { it(true) }
    }

    fun setProbeFullscreenActive(active: Boolean) {
        if (probeFullscreenActive == active) return
        probeFullscreenActive = active
        protectedListeners.forEach { it() }
        listeners.forEach { it(true) }
    }

    fun setAccessibilityFullscreenActive(active: Boolean) {
        if (accessibilityFullscreenActive == active) return
        accessibilityFullscreenActive = active
        protectedListeners.forEach { it() }
        listeners.forEach { it(true) }
    }

    fun setFullscreenActive(active: Boolean) {
        setAccessibilityFullscreenActive(active)
    }

    fun setDreamingActive(active: Boolean) {
        if (dreamingActive == active) return
        dreamingActive = active
        protectedListeners.forEach { it() }
        listeners.forEach { it(true) }
    }

    fun setAodWindowActive(active: Boolean) {
        if (aodWindowActive == active) return
        aodWindowActive = active
        protectedListeners.forEach { it() }
        listeners.forEach { it(true) }
    }

    fun setLockScreenActive(active: Boolean, recordUnlockTimestamp: Boolean = true) {
        if (lockScreenActive == active) return
        val wasLocked = lockScreenActive
        lockScreenActive = active
        if (wasLocked && !active && recordUnlockTimestamp) {
            lastUnlockElapsedMs = android.os.SystemClock.elapsedRealtime()
        }
        protectedListeners.forEach { it() }
        listeners.forEach { it(true) }
    }

    fun markUnlockedNow() {
        lastUnlockElapsedMs = android.os.SystemClock.elapsedRealtime()
    }

    fun setScreenOffOrDoze(inactive: Boolean) {
        if (screenOffOrDoze == inactive) return
        screenOffOrDoze = inactive
        protectedListeners.forEach { it() }
        listeners.forEach { it(true) }
    }

    fun setLightStatusBarApp(light: Boolean?) {
        if (lightStatusBarApp == light) return
        lightStatusBarApp = light
        protectedListeners.forEach { it() }
        listeners.forEach { it(false) }
    }

    fun setForegroundAppPackage(pkg: String?) {
        val normalized = pkg?.trim()?.ifBlank { null }
        val previous = foregroundAppPackage
        if (previous == normalized) return
        foregroundAppPackage = normalized
        protectedListeners.forEach { it() }
        listeners.forEach { it(true) }
        if (StatusCraftNotificationListener.isConnected &&
            (StatusCraftNotificationListener.isKnownVideoMediaPackage(previous) ||
                StatusCraftNotificationListener.isKnownVideoMediaPackage(normalized) ||
                StatusCraftNotificationListener.activeLivePill?.notificationKey?.startsWith("audio:") == true)
        ) {
            StatusCraftNotificationListener.requestRefresh()
        }
    }

    fun setHomeWallpaperAvgColor(color: Int?) {
        if (homeWallpaperAvgColor == color) return
        homeWallpaperAvgColor = color
        listeners.forEach { it(false) }
    }

    fun setBurnInOffset(dxPx: Int, dyPx: Int) {
        if (burnInOffsetXPx == dxPx && burnInOffsetYPx == dyPx) return
        burnInOffsetXPx = dxPx
        burnInOffsetYPx = dyPx
        listeners.forEach { it(true) }
    }

    fun setLivePillHitbox(rect: LivePillHitboxRect?) {
        if (livePillHitbox == rect) return
        livePillHitbox = rect
        listeners.forEach { it(true) }
    }

    fun setCompactIslandHalfWidthPx(halfWidthPx: Int) {
        val clean = halfWidthPx.coerceAtLeast(0)
        if (activeCompactIslandHalfWidthPx == clean) return
        activeCompactIslandHalfWidthPx = clean
        listeners.forEach { it(true) }
    }

    fun setFlashlightActive(active: Boolean) {
        if (flashlightActive == active) return
        flashlightActive = active
        listeners.forEach { it(false) }
    }

    @Volatile
    var chargePhase: Float = 0f
        private set

    fun publish(next: Snapshot, layoutChanged: Boolean) {
        snapshot = next
        chargePhase = next.chargePhase
        listeners.forEach { it(layoutChanged) }
    }

    fun updateChargePhase(phase: Float) {
        if (chargePhase == phase) return
        chargePhase = phase
        chargePhaseListeners.forEach { it() }
    }

    fun updateConfig(nextConfig: StatusBarConfig) {
        snapshot = snapshot.copy(config = nextConfig)
        listeners.forEach { it(true) }
    }
}

data class NextAlarmDiagnostic(
    val hasSystemAlarm: Boolean = false,
    val triggerTimeMs: Long = 0L,
    val creatorPackage: String = "",
    val isClockApp: Boolean = false,
    val countsAsActive: Boolean = false
)

class StatusBarOverlayService : Service() {

    companion object {
        private val BURN_IN_STEPS = arrayOf(
            0 to 0,
            1 to 0,
            1 to 1,
            0 to 1,
            -1 to 1,
            -1 to 0,
            -1 to -1,
            0 to -1,
            1 to -1
        )
        private const val BURN_IN_INTERVAL_MS = 90_000L
        private const val CHARGE_FRAME_MIN_INTERVAL_MS = 34L
        private const val NOW_BAR_YIELD_EXIT_DELAY_MS = 650L

        private val _runningFlow = MutableStateFlow(false)
        val runningFlow: StateFlow<Boolean> = _runningFlow

        private val _yieldingToNativeNowBarFlow = MutableStateFlow(false)
        val yieldingToNativeNowBarFlow: StateFlow<Boolean> = _yieldingToNativeNowBarFlow

        val isRunning: Boolean
            get() = _runningFlow.value

        val isYieldingToNativeNowBar: Boolean
            get() = _yieldingToNativeNowBarFlow.value

        @Volatile
        private var instanceRef: java.lang.ref.WeakReference<StatusBarOverlayService>? = null

        fun toggleFallbackLiveActivityCard(): Boolean {
            val svc = instanceRef?.get() ?: return false
            svc.mainHandler.post {
                svc.handleToggleFallbackLiveActivityCard()
            }
            return true
        }

        fun dismissFallbackLiveActivityCard() {
            val svc = instanceRef?.get() ?: return
            svc.mainHandler.post {
                svc.dismissFallbackLiveActivityCard(animated = true)
            }
        }

        fun showFallbackTestDynamicIslandAlert(): Boolean {
            val svc = instanceRef?.get() ?: return false
            svc.mainHandler.post {
                val demo = StatusCraftNotificationListener.buildTestIslandAlert(svc)
                svc.showFallbackDynamicIslandAlert(demo, svc.config.dynamicIsland, forceShow = true)
            }
            return true
        }

        fun showFallbackTestDynamicIslandSystemEvent(eventType: String): Boolean {
            val svc = instanceRef?.get() ?: return false
            svc.mainHandler.post {
                val demo = StatusCraftNotificationListener.buildTestSystemEvent(svc, eventType)
                svc.showFallbackDynamicIslandAlert(demo, svc.config.dynamicIsland, forceShow = true)
            }
            return true
        }

        fun dismissFallbackDynamicIslandAlert() {
            val svc = instanceRef?.get() ?: return
            svc.mainHandler.post {
                svc.fallbackIslandAlertQueue.clear()
                svc.dismissFallbackDynamicIslandAlert(animated = true)
            }
        }

        private val KNOWN_CLOCK_PACKAGES = setOf(
            "com.sec.android.app.clockpackage",
            "com.google.android.deskclock",
            "com.android.deskclock",
            "com.oneplus.deskclock",
            "com.coloros.alarmclock",
            "com.oplus.alarmclock",
            "com.heytap.alarmclock",
            "com.huawei.deskclock",
            "com.hihonor.deskclock",
            "com.asus.deskclock",
            "com.sonyericsson.organizer",
            "com.lge.clock",
            "com.htc.android.worldclock",
            "com.miui.clock",
            "com.transsion.deskclock",
            "com.urbandroid.sleep",
            "droom.sleepifucan",
            "ch.bitspin.timely",
            "com.amdroidalarmclock.amdroid",
            "com.alarmclock.xtreme.free",
            "com.alarmclock.xtreme",
            "com.better.alarm",
            "com.simplemobiletools.clock",
            "org.fossify.clock",
            "com.best.deskclock"
        )

        private val NON_CLOCK_ALARM_TOKENS = listOf(
            "routine", "reminder", "calendar", "tasker", "macrodroid",
            "automate", "kustom", "widget", "wallpaper", "launcher",
            "bixby", "oneconnect", "homeassistant", "smartthings",
            "wellbeing", "health", "weather", "battery"
        )

        fun isLikelyClockPackage(packageName: String): Boolean {
            val lower = packageName.trim().lowercase(Locale.US)
            if (lower.isEmpty()) return false
            if (lower in KNOWN_CLOCK_PACKAGES) return true
            if (NON_CLOCK_ALARM_TOKENS.any { lower.contains(it) }) return false
            val tokens = lower.split('.', '_', '-')
            return tokens.any { tok ->
                tok == "clock" ||
                    tok == "deskclock" ||
                    tok == "alarmclock" ||
                    tok == "clockpackage" ||
                    tok == "alarm" ||
                    tok == "alarms" ||
                    tok.endsWith("clock") ||
                    tok.endsWith("alarm")
            }
        }

        fun inspectNextAlarm(context: Context, clockAppsOnly: Boolean): NextAlarmDiagnostic {
            return try {
                val alarmMgr = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
                val info = alarmMgr?.nextAlarmClock
                if (info == null || info.triggerTime <= 0L) {
                    NextAlarmDiagnostic()
                } else {
                    val pkg = try {
                        info.showIntent?.creatorPackage?.trim().orEmpty()
                    } catch (_: Throwable) {
                        ""
                    }
                    val clockApp = isLikelyClockPackage(pkg)
                    val active = if (clockAppsOnly) clockApp else true
                    NextAlarmDiagnostic(
                        hasSystemAlarm = true,
                        triggerTimeMs = info.triggerTime,
                        creatorPackage = pkg,
                        isClockApp = clockApp,
                        countsAsActive = active
                    )
                }
            } catch (_: Throwable) {
                NextAlarmDiagnostic()
            }
        }

        fun resolveWifiStandardBadge(wifiInfo: WifiInfo?): String {
            if (wifiInfo == null) return ""
            val std = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                wifiInfo.wifiStandard
            } else {
                ScanResult.WIFI_STANDARD_UNKNOWN
            }
            val freqMhz = wifiInfo.frequency
            return when (std) {
                ScanResult.WIFI_STANDARD_11BE -> "7"
                ScanResult.WIFI_STANDARD_11AX -> if (freqMhz in 5925..7125) "6E" else "6"
                ScanResult.WIFI_STANDARD_11AC -> "5"
                ScanResult.WIFI_STANDARD_11N -> "4"
                else -> ""
            }
        }

        fun inspectLiveWifiStandard(context: Context): String {
            return try {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
                if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) return ""
                val capInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    caps.transportInfo as? WifiInfo
                } else null
                val fromCaps = resolveWifiStandardBadge(capInfo)
                if (fromCaps.isNotEmpty()) return fromCaps
                val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                @Suppress("DEPRECATION")
                resolveWifiStandardBadge(wm?.connectionInfo)
            } catch (_: Throwable) {
                ""
            }
        }

        private const val ACTION_BT_BATTERY_LEVEL_CHANGED =
            "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
        private const val EXTRA_BT_BATTERY_LEVEL =
            "android.bluetooth.device.extra.BATTERY_LEVEL"
        private const val ACTION_BT_A2DP_STATE_CHANGED =
            "android.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED"
        private const val ACTION_BT_HEADSET_STATE_CHANGED =
            "android.bluetooth.headset.profile.action.CONNECTION_STATE_CHANGED"
        private const val ACTION_BT_LE_AUDIO_STATE_CHANGED =
            "android.bluetooth.action.LE_AUDIO_CONNECTION_STATE_CHANGED"
        private const val ACTION_BT_HID_HOST_STATE_CHANGED =
            "android.bluetooth.input.profile.action.CONNECTION_STATE_CHANGED"
        private const val PROFILE_HID_HOST = 4

        private val observedAclAddresses: MutableSet<String> = ConcurrentHashMap.newKeySet()
        private val observedBtBatteryByAddress: ConcurrentHashMap<String, Int> = ConcurrentHashMap()

        data class BluetoothStatusSnapshot(
            val connected: Boolean = false,
            val primaryBatteryPercent: Int = -1,
            val primaryDeviceName: String = "",
            val connectedDevices: List<Pair<String, Int>> = emptyList()
        )

        fun inspectLiveAutoRotate(context: Context): Boolean = try {
            Settings.System.getInt(
                context.contentResolver,
                Settings.System.ACCELEROMETER_ROTATION,
                0
            ) != 0
        } catch (_: Throwable) {
            false
        }

        private fun isDeviceConnectedViaReflection(device: BluetoothDevice): Boolean? = try {
            val method = device.javaClass.getMethod("isConnected")
            method.invoke(device) as? Boolean
        } catch (_: Throwable) {
            null
        }

        private fun readDeviceBatteryLevel(device: BluetoothDevice): Int = try {
            val method = device.javaClass.getMethod("getBatteryLevel")
            val raw = method.invoke(device) as? Int
            if (raw != null && raw in 0..100) raw else -1
        } catch (_: Throwable) {
            -1
        }

        @androidx.annotation.RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
        private fun bluetoothDevicePriority(device: BluetoothDevice): Int {
            val major = try {
                device.bluetoothClass?.majorDeviceClass ?: -1
            } catch (_: SecurityException) {
                -1
            } catch (_: Throwable) {
                -1
            }
            return when (major) {
                BluetoothClass.Device.Major.AUDIO_VIDEO -> 0
                BluetoothClass.Device.Major.WEARABLE -> 1
                BluetoothClass.Device.Major.PERIPHERAL -> 2
                else -> 3
            }
        }

        private data class RankedBtDevice(
            val name: String,
            val battery: Int,
            val priority: Int
        )

        fun inspectLiveBluetooth(context: Context): BluetoothStatusSnapshot {
            return try {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    return BluetoothStatusSnapshot()
                }
                val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
                val adapter = bm?.adapter ?: return BluetoothStatusSnapshot()
                if (!adapter.isEnabled) {
                    observedAclAddresses.clear()
                    observedBtBatteryByAddress.clear()
                    return BluetoothStatusSnapshot()
                }

                val profileIds = buildList {
                    add(BluetoothProfile.A2DP)
                    add(BluetoothProfile.HEADSET)
                    add(BluetoothProfile.HEARING_AID)
                    add(BluetoothProfile.HID_DEVICE)
                    add(PROFILE_HID_HOST)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        add(BluetoothProfile.LE_AUDIO)
                    }
                }
                val anyProfileConnected = profileIds.any { profileId ->
                    try {
                        adapter.getProfileConnectionState(profileId) == BluetoothAdapter.STATE_CONNECTED
                    } catch (_: Throwable) {
                        false
                    }
                }

                val connectedByAddress = LinkedHashMap<String, BluetoothDevice>()

                // 1. BLE GATT & GATT_SERVER connected bonded devices (watches, trackers, BLE mice/controllers, buds)
                for (gattProfile in intArrayOf(BluetoothProfile.GATT, BluetoothProfile.GATT_SERVER)) {
                    val gattDevices = try {
                        bm.getConnectedDevices(gattProfile).orEmpty()
                    } catch (_: Throwable) {
                        emptyList()
                    }
                    for (dev in gattDevices) {
                        val isBonded = try {
                            dev.bondState == BluetoothDevice.BOND_BONDED
                        } catch (_: Throwable) {
                            false
                        }
                        if (isBonded) {
                            connectedByAddress[dev.address] = dev
                        }
                    }
                }

                // 2. Bonded devices with active link via isConnected() reflection or observed ACL events
                val bonded = try {
                    adapter.bondedDevices.orEmpty()
                } catch (_: Throwable) {
                    emptySet()
                }
                for (dev in bonded) {
                    val reflected = isDeviceConnectedViaReflection(dev)
                    if (reflected == true) {
                        connectedByAddress[dev.address] = dev
                    } else if (reflected == false) {
                        observedAclAddresses.remove(dev.address)
                    } else if (dev.address in observedAclAddresses) {
                        connectedByAddress[dev.address] = dev
                    }
                }

                val ranked = connectedByAddress.values.map { dev ->
                    val name = try {
                        dev.name?.takeIf { it.isNotBlank() } ?: "Bluetooth Device"
                    } catch (_: Throwable) {
                        "Bluetooth Device"
                    }
                    val directBat = readDeviceBatteryLevel(dev)
                    val bat = if (directBat in 0..100) {
                        observedBtBatteryByAddress[dev.address] = directBat
                        directBat
                    } else {
                        observedBtBatteryByAddress[dev.address]?.takeIf { it in 0..100 } ?: -1
                    }
                    RankedBtDevice(
                        name = name,
                        battery = bat,
                        priority = bluetoothDevicePriority(dev)
                    )
                }.sortedWith(
                    compareBy<RankedBtDevice> { if (it.battery in 0..100) 0 else 1 }
                        .thenBy { it.priority }
                        .thenBy { if (it.battery in 0..100) it.battery else 999 }
                        .thenBy { it.name.lowercase() }
                )

                val primaryWithBat = ranked.firstOrNull { it.battery in 0..100 }
                val primaryDevice = primaryWithBat ?: ranked.firstOrNull()
                val connected = anyProfileConnected || ranked.isNotEmpty()
                BluetoothStatusSnapshot(
                    connected = connected,
                    primaryBatteryPercent = primaryWithBat?.battery ?: -1,
                    primaryDeviceName = primaryDevice?.name ?: "",
                    connectedDevices = ranked.map { it.name to it.battery }
                )
            } catch (_: Throwable) {
                BluetoothStatusSnapshot()
            }
        }
    }

    private lateinit var windowManager: WindowManager
    private lateinit var overlayView: CustomStatusBarView
    private lateinit var windowParams: WindowManager.LayoutParams
    private var overlayAttached: Boolean = false
    private var backdropOverlayView: StatusBarBackdropView? = null
    private var backdropWindowParams: WindowManager.LayoutParams? = null
    private var logoOverlayView: CustomLogoOverlayView? = null
    private var logoWindowParams: WindowManager.LayoutParams? = null
    private var centerClockOverlayView: CenterClockOverlayView? = null
    private var centerClockWindowParams: WindowManager.LayoutParams? = null
    private var pillHitboxView: LivePillTouchView? = null
    private var pillHitboxParams: WindowManager.LayoutParams? = null
    private var fallbackLiveCardView: FloatingLivePillCardView? = null
    private var fallbackLiveCardDialog: FloatingGlassOverlayDialog? = null
    private var fallbackLiveCardParams: WindowManager.LayoutParams? = null
    private var fallbackLiveCardDismissing: Boolean = false
    private var lastFallbackLiveCardOutsideDismissElapsedMs: Long = 0L
    private var fallbackIslandView: DynamicIslandAlertView? = null
    private var fallbackIslandDialog: FloatingGlassOverlayDialog? = null
    private var fallbackIslandParams: WindowManager.LayoutParams? = null
    private var fallbackIslandDismissing: Boolean = false
    private var fallbackIslandCurrent: IslandAlertEvent? = null
    private val fallbackIslandAlertQueue = ArrayDeque<IslandAlertEvent>()
    private var fallbackIslandLiveView: DynamicIslandLiveView? = null
    private var fallbackIslandLiveParams: WindowManager.LayoutParams? = null
    private var fallbackIslandLiveTickerActive: Boolean = false
    private var fallbackIslandLiveDismissing: Boolean = false
    private var hasInitializedBatteryState: Boolean = false
    private var hasInitializedBluetoothState: Boolean = false
    private var hasInitializedRingerState: Boolean = false
    private var lastObservedBtDeviceName: String = ""
    private val lastEmittedBtEventByAddress = HashMap<String, Long>()
    private var lastEmittedBtDeviceAddress: String = ""
    private var lastEmittedBtDeviceName: String = ""
    private var lastEmittedBtEventElapsedMs: Long = 0L
    private var lastEmittedBtBattery: Int = -1
    private var lastChargingEventElapsedMs: Long = 0L
    private var lastChargingEmittedWatts: Float = 0f
    private var pendingChargingEventAtMs: Long = 0L
    private val chargingWattRecheckRunnable = Runnable {
        if (!isCharging || isBatteryFull || !screenOn) return@Runnable
        val di = config.dynamicIsland
        if (!di.enabled || !di.showChargingEvent) return@Runnable
        val sampled = sampleChargingWatts(fullStatus = false)
        if (sampled > 0.5f && sampled > lastChargingEmittedWatts + 2.0f) {
            chargingWatts = sampled
            lastChargingEmittedWatts = sampled
            emitChargingIslandEvent(sampled)
        }
    }
    private var torchCameraId: String? = null
    private var torchCallbackRegistered: Boolean = false
    private val fallbackTorchCallback = object : android.hardware.camera2.CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (torchCameraId == null || cameraId == torchCameraId) {
                torchCameraId = cameraId
                OverlayRenderBus.setFlashlightActive(enabled)
                mainHandler.post { syncFallbackDynamicIslandLivePill() }
            }
        }
    }
    private val fallbackIslandAutoHideRunnable = Runnable {
        if (fallbackIslandView?.isReplyModeActive() == true) return@Runnable
        advanceOrDismissFallbackDynamicIslandAlert(animated = true)
    }
    private val fallbackIslandLiveTickerRunnable: Runnable = object : Runnable {
        override fun run() {
            val v = fallbackIslandLiveView
            if (v == null || !v.needsLiveTicker() || !screenOn) {
                fallbackIslandLiveTickerActive = false
                return
            }
            if (v.tickLiveAnimation()) {
                updateFallbackDynamicIslandLiveWindowPosition(v)
            }
            val p = StatusCraftNotificationListener.activeLivePill
            val delay = if (p != null && p.isMedia && p.isPlayingMedia) 190L else 500L
            mainHandler.postDelayed(this, delay)
        }
    }
    private val fallbackIslandAlertListener: (IslandAlertEvent) -> Unit = { alert ->
        mainHandler.post {
            if (!QuickSettingsOverlayService.isActive && config.dynamicIsland.enabled) {
                showFallbackDynamicIslandAlert(alert, config.dynamicIsland, forceShow = false)
            }
        }
    }
    private val fallbackIslandDismissListener: (String) -> Unit = { removedKey ->
        mainHandler.post {
            if (fallbackIslandAlertQueue.isNotEmpty()) {
                fallbackIslandAlertQueue.removeAll { it.key == removedKey }
                fallbackIslandView?.setQueuedCount(fallbackIslandAlertQueue.size)
            }
            if (fallbackIslandView?.currentAlertKey() == removedKey) {
                advanceOrDismissFallbackDynamicIslandAlert(animated = true)
            }
        }
    }
    private lateinit var prefs: SharedPreferences
    @Volatile
    private var serviceDestroyed: Boolean = false
    private var initializedSuccessfully: Boolean = false
    private var shizukuBridge: ShizukuBridge? = null
    private var yieldedToNativeNowBar: Boolean = false
    private var lastSentDisableSignature: String? = null
    private var lastSentShizukuFullSyncSignature: String? = null
    private var lastPixelDisableReassertMs: Long = 0L
    private var lastObservedFullscreenActive: Boolean = false
    private var yieldExitRunnable: Runnable? = null

    private var telephonyManager: TelephonyManager? = null
    private var signalCallback: Any? = null
    private var displayInfoCallback: Any? = null
    private var sim2TelephonyManager: TelephonyManager? = null
    private var sim2SignalCallback: Any? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var vpnCallback: ConnectivityManager.NetworkCallback? = null

    private var config: StatusBarConfig = StatusBarConfig()
    private var signalLevel = 4
    private var sim2Level = 3
    private var dualSim = false
    private var detectedNetworkType = "None"
    private var hasDisplayInfoBadge = false
    private var wifiLevel = 4
    private var wifiStandard = ""
    private var wifiConnected = false
    private var cellularConnected = false
    private var hasActiveNetwork = false
    private var batteryPct = 85
    private var isCharging = false
    private var isBatteryFull = false
    private var batteryTemperatureC = 32
    private var batteryVoltageMv = 0
    private var chargingWatts = 0f
    private var detectedCurrentMicroAmps = false
    private var wattageTickerActive = false
    private var chargePhase = 0f
    private var chargeAnimActive = false
    private var chargeAnimStartMs = 0L
    private val chargeAnimRunnable: Runnable = object : Runnable {
        override fun run() {
            if (!chargeAnimActive || serviceDestroyed) return
            if (!screenOn || !isCharging || isBatteryFull || isPowerSaving) {
                chargeAnimActive = false
                if (chargePhase != 0f) {
                    chargePhase = 0f
                    OverlayRenderBus.updateChargePhase(0f)
                }
                return
            }
            val elapsed = (SystemClock.uptimeMillis() - chargeAnimStartMs).coerceAtLeast(0L)
            chargePhase = (elapsed % 1650L) / 1650f
            OverlayRenderBus.updateChargePhase(chargePhase)
            if (overlayAttached) {
                overlayView.invalidate()
            }
            if (config.topBatteryBar.enabled) {
                backdropOverlayView?.invalidate()
            }
            mainHandler.postDelayed(this, CHARGE_FRAME_MIN_INTERVAL_MS)
        }
    }
    private val dateFormatCache = HashMap<String, SimpleDateFormat>()
    private var cachedIs24HourFormat: Boolean = false
    private var cachedDateDayKey: String = ""
    private var lastTickBtPollElapsedMs: Long = 0L

    private var volumeMode = "normal"
    private var vpnActive = false
    private var bluetoothConnected = false
    private var bluetoothBatteryLevel = -1
    private val btRecheckRunnable = Runnable {
        if (!screenOn || serviceDestroyed) return@Runnable
        refreshBluetoothState(applyAndPublish = true)
    }
    private var alarmActive = false
    private var dndActive = false
    private var nfcActive = false
    private var airplaneMode = false
    private var hotspotActive = false
    private var hotspotObservedViaBroadcast = false
    private var isPowerSaving = false
    private var autoRotateEnabled = false
    private var rotationSettingsObserver: android.database.ContentObserver? = null
    private var wallpaperManager: WallpaperManager? = null
    private var wallpaperColorsListener: WallpaperManager.OnColorsChangedListener? = null
    private var wallpaperContrastObserver: android.database.ContentObserver? = null
    private var homeWallpaperDark: Boolean? = null
    private var lockWallpaperDark: Boolean? = null
    private var cachedDefaultLauncherPkg: String? = null
    private var netSpeedKbps = 0f
    private var netSpeedDownKbps = 0f
    private var netSpeedUpKbps = 0f
    private var consecutiveIdleSpeedTicks = 0
    private var speedIdleSuppressed = false
    private var lastActiveSpeedMs = 0L
    private var speedDisplayAlpha = 1f
    private var speedFadeAnimator: ValueAnimator? = null

    private var screenOn = true
    private var pendingScreenOnRefresh = false
    private var lockScreenActive = false
    private var burnInStepIndex = 0
    private var burnInOffsetXPx = 0
    private var burnInOffsetYPx = 0
    private var fullscreenProbeView: View? = null
    private var observedNonZeroProbeTop = false
    private var displayManager: DisplayManager? = null
    private val lockStateRecheckRunnable = Runnable {
        if (serviceDestroyed) return@Runnable
        val prevScreenOn = screenOn
        val prevLock = lockScreenActive
        val offOrDoze = isDisplayOffOrDozeNow()
        screenOn = !offOrDoze
        OverlayRenderBus.setScreenOffOrDoze(offOrDoze)
        updateLockScreenState()
        if (!offOrDoze && !lockScreenActive) {
            OverlayRenderBus.setAodWindowActive(false)
        }
        if (screenOn != prevScreenOn || lockScreenActive != prevLock) {
            syncBackdropOverlay()
            syncOverlayHostVisibility()
            syncLeftLogoOverlay()
            syncContextTickers()
            syncChargeAnimator()
            publishRenderState(layoutChanged = true)
        }
    }
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (serviceDestroyed || displayId != Display.DEFAULT_DISPLAY) return
            val offOrDoze = isDisplayOffOrDozeNow()
            val prevLocked = lockScreenActive
            val screenChanged = (screenOn == offOrDoze) || (OverlayRenderBus.screenOffOrDoze != offOrDoze)
            if (!screenChanged && !prevLocked && !(pendingScreenOnRefresh && !offOrDoze)) return
            screenOn = !offOrDoze
            OverlayRenderBus.setScreenOffOrDoze(offOrDoze)
            updateLockScreenState()
            val lockChanged = lockScreenActive != prevLocked
            if (offOrDoze) {
                OverlayRenderBus.setProbeFullscreenActive(false)
            } else {
                if (!lockScreenActive) {
                    OverlayRenderBus.setAodWindowActive(false)
                }
                if (pendingScreenOnRefresh) {
                    pendingScreenOnRefresh = false
                    maybeApplyAutoSwitchPreset("screen_on")
                    maybeRotateQsHeaderBanner("screen_on")
                    refreshActiveConnectionState()
                    refreshSecondarySystemStates()
                    refreshFormattedClockAndDate()
                    rebuildCachedSimState()
                    applyWindowLayout()
                }
                if (screenChanged || lockChanged) {
                    fullscreenProbeView?.requestApplyInsets()
                }
            }
            if (screenChanged || lockChanged) {
                syncBackdropOverlay()
                syncOverlayHostVisibility()
                syncLeftLogoOverlay()
                syncContextTickers()
                syncChargeAnimator()
                publishRenderState(layoutChanged = true)
            }
        }
    }

    private var cachedTimeText = "09:41"
    private var cachedDateText = "Mon, Nov 23"
    private var cachedSimState: SimulationState = SimulationState()

    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastTrafficRxBytes = -1L
    private var lastTrafficTxBytes = -1L
    private var lastTrafficMs = 0L
    private var speedTickerActive = false
    private var livePillTickerActive = false
    private var secondsTickerActive = false
    private var burnInTickerActive = false
    private var weatherTickerActive = false
    private var lastWeatherLocationKey = ""
    private var lastWeatherIntervalMinutes = 0
    private var weatherRetryCount = 0

    private fun animateSpeedAlphaTo(target: Float, immediate: Boolean = false) {
        speedFadeAnimator?.cancel()
        speedFadeAnimator = null
        val clamped = target.coerceIn(0f, 1f)
        if (immediate || !screenOn) {
            speedDisplayAlpha = clamped
            return
        }
        val start = if (clamped == 0f && speedDisplayAlpha >= 0.99f) 0.98f else speedDisplayAlpha
        if (kotlin.math.abs(start - clamped) < 0.01f) {
            speedDisplayAlpha = clamped
            return
        }
        speedDisplayAlpha = start
        speedFadeAnimator = ValueAnimator.ofFloat(start, clamped).apply {
            duration = if (clamped > start) 200L else 260L
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { anim ->
                speedDisplayAlpha = (anim.animatedValue as Float).coerceIn(0f, 1f)
                rebuildCachedSimState()
                publishRenderState(layoutChanged = false)
                overlayView.invalidate()
            }
            start()
        }
    }

    private val speedTickRunnable = object : Runnable {
        override fun run() {
            if (!speedTickerActive) return
            if (!isOverlayEffectivelyVisibleForTickers()) {
                stopSpeedTicker()
                return
            }
            if (!hasActiveNetwork || (airplaneMode && !wifiConnected)) {
                netSpeedKbps = 0f
                netSpeedDownKbps = 0f
                netSpeedUpKbps = 0f
                consecutiveIdleSpeedTicks = 0
                lastActiveSpeedMs = 0L
                speedIdleSuppressed = true
                animateSpeedAlphaTo(0f, immediate = true)
                stopSpeedTicker()
                rebuildCachedSimState()
                applyWindowLayout()
                publishRenderState(layoutChanged = true)
                overlayView.invalidate()
                return
            }
            val nowMs = SystemClock.elapsedRealtime()
            val rx = TrafficStats.getTotalRxBytes()
            val tx = TrafficStats.getTotalTxBytes()
            val sp = config.systemIcons.speedStyle
            if (rx >= 0 && tx >= 0 && lastTrafficRxBytes >= 0 && lastTrafficTxBytes >= 0 && nowMs > lastTrafficMs) {
                val deltaRx = (rx - lastTrafficRxBytes).coerceAtLeast(0L)
                val deltaTx = (tx - lastTrafficTxBytes).coerceAtLeast(0L)
                val alreadyHiddenIdle = deltaRx == 0L &&
                    deltaTx == 0L &&
                    speedIdleSuppressed &&
                    speedDisplayAlpha <= 0.005f &&
                    speedFadeAnimator?.isRunning != true
                if (alreadyHiddenIdle) {
                    lastTrafficRxBytes = rx
                    lastTrafficTxBytes = tx
                    lastTrafficMs = nowMs
                    val idleIntervalMs = maxOf(sp.refreshIntervalMs.coerceIn(500, 3000).toLong(), 2500L)
                    mainHandler.postDelayed(this, idleIntervalMs)
                    return
                }
                val prevShowSpeed = StatusBarRenderer.shouldShowNetworkSpeed(config, cachedSimState)
                val deltaSec = (nowMs - lastTrafficMs) / 1000f
                val denom = deltaSec.coerceAtLeast(0.2f)
                val downKbps = (deltaRx / 1024f) / denom
                val upKbps = (deltaTx / 1024f) / denom
                val totalKbps = downKbps + upKbps
                netSpeedDownKbps = downKbps
                netSpeedUpKbps = upKbps
                netSpeedKbps = totalKbps

                val trackedKbps = when (sp.mode) {
                    "download_only" -> downKbps
                    "upload_only" -> upKbps
                    else -> totalKbps
                }
                val threshold = sp.idleThresholdKbps.coerceIn(0f, 50f)
                if (trackedKbps >= threshold && trackedKbps > 0.005f) {
                    lastActiveSpeedMs = nowMs
                    consecutiveIdleSpeedTicks = 0
                    speedIdleSuppressed = false
                } else {
                    consecutiveIdleSpeedTicks = (consecutiveIdleSpeedTicks + 1).coerceAtMost(8)
                    val idleElapsedMs = if (lastActiveSpeedMs > 0L) (nowMs - lastActiveSpeedMs) else 3000L
                    if (consecutiveIdleSpeedTicks >= 2 && idleElapsedMs >= 3000L) {
                        speedIdleSuppressed = true
                    }
                }
                rebuildCachedSimState()
                val nextShowSpeed = StatusBarRenderer.shouldShowNetworkSpeed(config, cachedSimState)
                val prevAlpha = speedDisplayAlpha
                // Overlay width stays reserved while online so idle hide/show never triggers
                // WindowManager.updateViewLayout() (eliminates horizontal status bar bounce).
                if (nextShowSpeed != prevShowSpeed) {
                    animateSpeedAlphaTo(if (nextShowSpeed) 1f else 0f)
                } else if (nextShowSpeed && speedDisplayAlpha < 0.99f && speedFadeAnimator?.isRunning != true) {
                    animateSpeedAlphaTo(1f)
                }
                if (speedDisplayAlpha != prevAlpha) {
                    rebuildCachedSimState()
                }
                val stillHiddenIdle = !nextShowSpeed &&
                    !prevShowSpeed &&
                    speedDisplayAlpha <= 0.005f &&
                    speedFadeAnimator?.isRunning != true
                if (!stillHiddenIdle) {
                    publishRenderState(layoutChanged = false)
                    if (overlayAttached) {
                        overlayView.invalidate()
                    }
                }
                lastTrafficRxBytes = rx
                lastTrafficTxBytes = tx
                lastTrafficMs = nowMs
                val baseIntervalMs = sp.refreshIntervalMs.coerceIn(500, 3000).toLong()
                val intervalMs = if (stillHiddenIdle) maxOf(baseIntervalMs, 2500L) else baseIntervalMs
                mainHandler.postDelayed(this, intervalMs)
                return
            }
            lastTrafficRxBytes = rx
            lastTrafficTxBytes = tx
            lastTrafficMs = nowMs
            val intervalMs = sp.refreshIntervalMs.coerceIn(500, 3000).toLong()
            mainHandler.postDelayed(this, intervalMs)
        }
    }

    private val livePillTickRunnable = object : Runnable {
        override fun run() {
            if (!livePillTickerActive) return
            if (yieldedToNativeNowBar || !isOverlayEffectivelyVisibleForTickers() || !config.usesStatusCraftLivePill()) {
                stopLivePillTicker()
                return
            }
            val pill = StatusCraftNotificationListener.activeLivePill
            if (pill == null) {
                stopLivePillTicker()
                return
            }
            logoOverlayView?.invalidate()
            if (isDelegatedToLockScreenAccessibility()) {
                OverlayRenderBus.notifyLivePillFrame()
            }
            val nextDelayMs = when {
                StatusBarRenderer.livePillNeedsSmoothTick(pill) -> 80L
                pill.chronometerBaseMs > 0L -> (1000L - (System.currentTimeMillis() % 1000L)).coerceIn(80L, 1000L)
                else -> 0L
            }
            if (nextDelayMs > 0L) {
                mainHandler.postDelayed(this, nextDelayMs)
            } else {
                stopLivePillTicker()
            }
        }
    }

    private val secondsTickRunnable = object : Runnable {
        override fun run() {
            if (!secondsTickerActive) return
            if (!isOverlayEffectivelyVisibleForTickers()) {
                stopSecondsTicker()
                return
            }
            val prevTimeLen = cachedTimeText.length
            refreshFormattedClockAndDate()
            rebuildCachedSimState()
            val timeLenChanged = cachedTimeText.length != prevTimeLen
            if (timeLenChanged) {
                if (config.isClockOnRight()) {
                    applyWindowLayout()
                }
                syncLeftLogoOverlay()
            }
            publishRenderState(layoutChanged = timeLenChanged)
            if (config.isClockOnRight()) {
                overlayView.invalidate()
            }
            logoOverlayView?.invalidate()
            centerClockOverlayView?.invalidate()
            val nextDelay = (1000L - (System.currentTimeMillis() % 1000L)).coerceIn(80L, 1000L)
            mainHandler.postDelayed(this, nextDelay)
        }
    }

    private val burnInTickRunnable = object : Runnable {
        override fun run() {
            if (!burnInTickerActive) return
            if (!isOverlayEffectivelyVisibleForTickers()) {
                stopBurnInTicker()
                return
            }
            burnInStepIndex = (burnInStepIndex + 1) % BURN_IN_STEPS.size
            val step = BURN_IN_STEPS[burnInStepIndex]
            val unitPx = dp(1).coerceAtLeast(1)
            burnInOffsetXPx = step.first * unitPx
            burnInOffsetYPx = step.second * unitPx
            OverlayRenderBus.setBurnInOffset(burnInOffsetXPx, burnInOffsetYPx)
            applyWindowLayout()
            syncLeftLogoOverlay()
            mainHandler.postDelayed(this, BURN_IN_INTERVAL_MS)
        }
    }

    private val qsHostListener: () -> Unit = {
        mainHandler.post {
            rebuildCachedSimState()
            syncBackdropOverlay()
            syncOverlayHostVisibility()
            syncLeftLogoOverlay()
            syncContextTickers()
            syncChargeAnimator()
            publishRenderState(layoutChanged = true)
            overlayView.invalidate()
            logoOverlayView?.invalidate()
            centerClockOverlayView?.invalidate()
        }
    }

    private val pixelDisableReassertRunnable = Runnable {
        if (!config.quickSettings.pixelCompat || !config.autoHideStockIcons) return@Runnable
        if (!screenOn || lockScreenActive || yieldedToNativeNowBar || QuickSettingsOverlayService.isShadeExpanded) return@Runnable
        val now = SystemClock.elapsedRealtime()
        if (now - lastPixelDisableReassertMs < 650L) return@Runnable
        lastPixelDisableReassertMs = now
        syncShizukuDisableFlagsForCurrentState(force = true)
    }

    private fun schedulePixelDisableFlagReassert(delayMs: Long = 260L) {
        if (!config.quickSettings.pixelCompat || !config.autoHideStockIcons) return
        if (!screenOn || lockScreenActive || yieldedToNativeNowBar) return
        mainHandler.removeCallbacks(pixelDisableReassertRunnable)
        mainHandler.postDelayed(pixelDisableReassertRunnable, delayMs)
    }

    private val pixelWindowListener: () -> Unit = {
        mainHandler.post {
            schedulePixelDisableFlagReassert(delayMs = 240L)
        }
    }

    private val protectedWindowListener: () -> Unit = {
        mainHandler.post {
            if (serviceDestroyed) return@post
            lockScreenActive = OverlayRenderBus.lockScreenActive
            screenOn = !OverlayRenderBus.screenOffOrDoze
            val wasFullscreen = lastObservedFullscreenActive
            val nowFullscreen = OverlayRenderBus.fullscreenActive
            lastObservedFullscreenActive = nowFullscreen
            rebuildCachedSimState()
            syncBackdropOverlay()
            syncOverlayHostVisibility()
            syncLeftLogoOverlay()
            syncContextTickers()
            syncChargeAnimator()
            publishRenderState(layoutChanged = false)
            overlayView.invalidate()
            logoOverlayView?.invalidate()
            if (wasFullscreen && !nowFullscreen) {
                schedulePixelDisableFlagReassert(delayMs = 280L)
            }
        }
    }

    private val fallbackLiveCardAutoDismissRunnable = Runnable {
        dismissFallbackLiveActivityCard(animated = true)
    }

    private val fallbackLiveCardChronoTicker = object : Runnable {
        override fun run() {
            if (!screenOn || serviceDestroyed) return
            val card = fallbackLiveCardView ?: return
            val pill = StatusCraftNotificationListener.activeLivePill
            if (pill == null) {
                dismissFallbackLiveActivityCard(animated = false)
                return
            }
            card.refreshChrono(pill)
            if (pill.chronometerBaseMs > 0L) {
                mainHandler.postDelayed(this, (1000L - (System.currentTimeMillis() % 1000L)).coerceIn(80L, 1000L))
            }
        }
    }

    private val notifHostListener: () -> Unit = {
        mainHandler.post {
            syncNativeNowBarYield(immediate = false)
            syncLeftLogoOverlay()
            syncLivePillTicker()
            logoOverlayView?.invalidate()
            val openFallbackCard = fallbackLiveCardView
            if (openFallbackCard != null && !fallbackLiveCardDismissing) {
                val pill = StatusCraftNotificationListener.activeLivePill
                if (pill == null || shouldHideOverlayByContext()) {
                    dismissFallbackLiveActivityCard(animated = true)
                } else {
                    openFallbackCard.bindPill(
                        pill,
                        config.mediaPlayer,
                        oneUi95Style = config.dynamicIsland.compactLiveStyle == "oneui95_now_island"
                    )
                    syncFallbackLiveCardChronoTicker(pill)
                }
            }
            syncFallbackDynamicIslandLivePill()
        }
    }

    private val weatherTickRunnable = object : Runnable {
        override fun run() {
            if (!weatherTickerActive) return
            if (config.weatherBadge.enabled && screenOn) {
                triggerWeatherFetchAndReschedule(force = false)
            } else {
                weatherTickerActive = false
            }
        }
    }

    private fun resolveWeatherRetryDelayMs(intervalMs: Long): Long {
        val backoffMs = when (weatherRetryCount) {
            0 -> 90_000L
            1 -> 3 * 60_000L
            2 -> 10 * 60_000L
            else -> intervalMs
        }
        return minOf(backoffMs, intervalMs)
    }

    private fun triggerWeatherFetchAndReschedule(force: Boolean) {
        val wb = config.weatherBadge
        if (!wb.enabled || !screenOn) {
            stopWeatherTicker()
            return
        }
        LiveWeatherRepository.fetchWeather(
            context = this@StatusBarOverlayService,
            weatherCfg = wb,
            force = force
        ) { result ->
            mainHandler.post {
                if (!weatherTickerActive || !config.weatherBadge.enabled || !screenOn) return@post
                val activeIntervalMs = config.weatherBadge.refreshIntervalMinutes.coerceIn(15, 120) * 60_000L
                val nextDelayMs = if (result.isSuccess) {
                    weatherRetryCount = 0
                    val snap = LiveWeatherRepository.current
                    val ageMs = if (snap.hasLiveData && snap.updatedAtMs > 0L) {
                        (System.currentTimeMillis() - snap.updatedAtMs).coerceAtLeast(0L)
                    } else {
                        0L
                    }
                    (activeIntervalMs - ageMs).coerceIn(15_000L, activeIntervalMs)
                } else {
                    val delay = resolveWeatherRetryDelayMs(activeIntervalMs)
                    weatherRetryCount = (weatherRetryCount + 1).coerceAtMost(4)
                    delay
                }
                mainHandler.removeCallbacks(weatherTickRunnable)
                mainHandler.postDelayed(weatherTickRunnable, nextDelayMs)
            }
        }
    }

    private val weatherListener: () -> Unit = {
        mainHandler.post {
            rebuildCachedSimState()
            applyWindowLayout()
            syncLeftLogoOverlay()
            publishRenderState(layoutChanged = true)
            overlayView.invalidate()
            logoOverlayView?.invalidate()
        }
    }

    private var suppressNextPrefsReload = false

    private fun maybeRotateQsHeaderBanner(trigger: String): Boolean {
        val hb = config.quickSettings.headerBanner
        if (!hb.enabled || hb.source != "image" || !hb.autoRotateEnabled) return false
        val now = System.currentTimeMillis()
        val lastMs = ConfigStore.getLastBannerRotationMs(this)
        val pool = BuiltInQsHeaderBanners.poolForCategory(hb.autoRotateCategory)
        if (pool.isEmpty()) return false
        val inPool = pool.any { it.builtInUri == hb.localFilePath }

        val shouldRotate = when (hb.autoRotateInterval) {
            "hourly" -> {
                if (lastMs <= 0L) {
                    if (!inPool) {
                        true
                    } else {
                        ConfigStore.setLastBannerRotationMs(this, now)
                        false
                    }
                } else {
                    val lastCal = Calendar.getInstance().apply { timeInMillis = lastMs }
                    val nowCal = Calendar.getInstance().apply { timeInMillis = now }
                    nowCal.get(Calendar.YEAR) != lastCal.get(Calendar.YEAR) ||
                        nowCal.get(Calendar.DAY_OF_YEAR) != lastCal.get(Calendar.DAY_OF_YEAR) ||
                        nowCal.get(Calendar.HOUR_OF_DAY) != lastCal.get(Calendar.HOUR_OF_DAY)
                }
            }
            "daily" -> {
                if (lastMs <= 0L) {
                    if (!inPool) {
                        true
                    } else {
                        ConfigStore.setLastBannerRotationMs(this, now)
                        false
                    }
                } else {
                    val lastCal = Calendar.getInstance().apply { timeInMillis = lastMs }
                    val nowCal = Calendar.getInstance().apply { timeInMillis = now }
                    nowCal.get(Calendar.YEAR) != lastCal.get(Calendar.YEAR) ||
                        nowCal.get(Calendar.DAY_OF_YEAR) != lastCal.get(Calendar.DAY_OF_YEAR)
                }
            }
            else -> {
                // "unlock"
                trigger == "unlock" && (now - lastMs) >= 3_000L
            }
        }
        if (!shouldRotate) return false

        val next = BuiltInQsHeaderBanners.pickNextBanner(
            category = hb.autoRotateCategory,
            currentLocalFilePath = hb.localFilePath,
            shuffle = hb.autoRotateShuffle
        )
        ConfigStore.setLastBannerRotationMs(this, now)
        if (next.builtInUri == hb.localFilePath && next.title == hb.imageName) return false

        val updatedConfig = config.copy(
            quickSettings = config.quickSettings.copy(
                headerBanner = hb.copy(
                    enabled = true,
                    source = "image",
                    localFilePath = next.builtInUri,
                    imageName = next.title,
                    imageDataUrl = "",
                    cropMode = next.recommendedCropMode
                )
            )
        )
        config = updatedConfig
        suppressNextPrefsReload = true
        try {
            ConfigStore.save(this, updatedConfig)
        } finally {
            suppressNextPrefsReload = false
        }
        return true
    }

    private fun maybeApplyAutoSwitchPreset(
        trigger: String,
        overrideConfig: Configuration? = null,
        force: Boolean = false
    ): Boolean {
        val switched = PresetAutoSwitchEngine.evaluateAndResolveSwitch(
            context = this,
            currentConfig = config,
            force = force,
            overrideConfig = overrideConfig
        ) ?: return false
        val (nextCfg, _) = switched
        config = nextCfg
        suppressNextPrefsReload = true
        try {
            ConfigStore.save(this, nextCfg)
        } finally {
            suppressNextPrefsReload = false
        }
        if (::overlayView.isInitialized) {
            applyCurrentConfigToOverlay()
        }
        return true
    }

    private fun applyCurrentConfigToOverlay() {
        refreshSecondarySystemStates()
        refreshDualSimListener()
        refreshFormattedClockAndDate()
        rebuildCachedSimState()
        syncSpeedTicker()
        syncWattageTicker()
        syncLivePillTicker()
        syncSecondsTicker()
        syncBurnInTicker()
        syncWeatherTicker(triggerImmediate = false)
        syncNativeNowBarYield(immediate = true)
        if (!syncShizukuFullConfigIfChanged()) {
            syncShizukuDisableFlagsForCurrentState(force = true)
        }
        syncBackdropOverlay()
        syncOverlayHostVisibility()
        applyWindowLayout()
        syncLeftLogoOverlay()
        syncFallbackDynamicIslandLivePill()
        overlayView.syncLayerMode()
        syncChargeAnimator()
        publishRenderState(layoutChanged = true)
        overlayView.postInvalidate()
        logoOverlayView?.postInvalidate()
        backdropOverlayView?.postInvalidate()
        schedulePixelDisableFlagReassert(delayMs = 200L)
    }

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == ConfigStore.KEY_CONFIG_JSON) {
            if (suppressNextPrefsReload) return@OnSharedPreferenceChangeListener
            config = ConfigStore.load(this)
            applyCurrentConfigToOverlay()
        } else if (key == ConfigStore.KEY_AUTO_SWITCH_PRESET_JSON) {
            mainHandler.post {
                maybeApplyAutoSwitchPreset("rule_update")
            }
        }
    }

    private fun sampleChargingWatts(fullStatus: Boolean = isBatteryFull): Float {
        if (!isCharging || fullStatus || batteryPct >= 100) return 0f
        return try {
            val bm = getSystemService(BATTERY_SERVICE) as? BatteryManager ?: return 0f
            var raw = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
            if (raw == 0L || raw == Long.MIN_VALUE || raw == Int.MIN_VALUE.toLong()) {
                raw = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE)
            }
            if (raw == 0L || raw == Long.MIN_VALUE || raw == Int.MIN_VALUE.toLong()) return 0f
            val absRaw = kotlin.math.abs(raw)
            val amps = when {
                absRaw >= 25_000L -> {
                    detectedCurrentMicroAmps = true
                    absRaw / 1_000_000f
                }
                !detectedCurrentMicroAmps &&
                    absRaw in 100L..24_999L &&
                    Build.MANUFACTURER.equals("samsung", ignoreCase = true) -> {
                    absRaw / 1_000f
                }
                else -> absRaw / 1_000_000f
            }
            val volts = when {
                batteryVoltageMv in 2500..25_000 -> batteryVoltageMv / 1000f
                batteryVoltageMv in 3..25 -> batteryVoltageMv.toFloat()
                else -> 4.2f
            }
            (amps * volts).coerceIn(0f, 150f)
        } catch (_: Throwable) {
            0f
        }
    }

    private val wattageTickRunnable = object : Runnable {
        override fun run() {
            if (!wattageTickerActive) return
            if (!isOverlayEffectivelyVisibleForTickers() || !isCharging || !config.batteryTelemetry.showChargingWattage) {
                stopWattageTicker()
                return
            }
            val prevShow = StatusBarRenderer.shouldShowChargingWattage(config, cachedSimState)
            val prevWatts = chargingWatts
            val nextWatts = sampleChargingWatts()
            chargingWatts = nextWatts
            rebuildCachedSimState()
            val nextShow = StatusBarRenderer.shouldShowChargingWattage(config, cachedSimState)
            val visChanged = prevShow != nextShow
            val displayChanged = kotlin.math.abs(nextWatts - prevWatts) >= 0.1f
            if (visChanged) {
                applyWindowLayout()
            }
            if (visChanged || displayChanged) {
                publishRenderState(layoutChanged = visChanged)
                if (overlayAttached) {
                    overlayView.invalidate()
                }
            }
            mainHandler.postDelayed(this, 2500L)
        }
    }

    private fun syncWattageTicker() {
        val shouldRun = isOverlayEffectivelyVisibleForTickers() &&
            isCharging &&
            !isBatteryFull &&
            config.batteryTelemetry.showChargingWattage
        if (shouldRun && !wattageTickerActive) {
            wattageTickerActive = true
            chargingWatts = sampleChargingWatts()
            mainHandler.removeCallbacks(wattageTickRunnable)
            mainHandler.postDelayed(wattageTickRunnable, 2500L)
        } else if (!shouldRun && wattageTickerActive) {
            stopWattageTicker()
            if (!isCharging || isBatteryFull) {
                chargingWatts = 0f
            }
        }
    }

    private fun stopWattageTicker() {
        wattageTickerActive = false
        mainHandler.removeCallbacks(wattageTickRunnable)
    }

    private fun emitChargingIslandEvent(watts: Float) {
        val pct = batteryPct.coerceIn(0, 100)
        val tierTitle = when {
            isBatteryFull -> "Fully Charged"
            watts >= 25f -> "Super Fast Charging"
            watts >= 15f -> "Fast Charging"
            else -> "Charging"
        }
        val subtitle = when {
            isBatteryFull -> "Battery at 100%"
            watts >= 1.5f -> "${watts.toInt()}W · Battery at $pct%"
            else -> "Battery at $pct%"
        }
        val accent = when {
            watts >= 25f -> Color.parseColor("#38BDF8")
            else -> Color.parseColor("#22C55E")
        }
        StatusCraftNotificationListener.emitSystemIslandEvent(
            IslandAlertEvent(
                key = "statuscraft_sys:charging",
                packageName = packageName,
                appName = "Charging",
                appIcon = null,
                smallIcon = null,
                senderAvatar = null,
                accentColor = accent,
                title = tierTitle,
                body = subtitle,
                contentIntent = null,
                isSystemEvent = true,
                systemEventType = "charging",
                progressFraction = pct / 100f,
                badgeText = "$pct%",
                autoHideOverrideMs = 3600L
            )
        )
    }

    private fun emitBluetoothIslandEvent(deviceName: String, batteryPercent: Int) {
        val cleanName = deviceName.trim().ifBlank { "Bluetooth Device" }
        val hasBat = batteryPercent in 0..100
        val subtitle = if (hasBat) "Connected · $batteryPercent% battery" else "Connected"
        StatusCraftNotificationListener.emitSystemIslandEvent(
            IslandAlertEvent(
                key = "statuscraft_sys:bluetooth",
                packageName = packageName,
                appName = "Bluetooth",
                appIcon = null,
                smallIcon = null,
                senderAvatar = null,
                accentColor = Color.parseColor("#60A5FA"),
                title = cleanName,
                body = subtitle,
                contentIntent = null,
                isSystemEvent = true,
                systemEventType = "bluetooth",
                progressFraction = if (hasBat) batteryPercent / 100f else -1f,
                badgeText = if (hasBat) "$batteryPercent%" else "BT",
                autoHideOverrideMs = 3600L
            )
        )
    }

    private fun emitRingerIslandEvent(mode: String) {
        val (title, subtitle, accent, badge) = when (mode) {
            "mute" -> arrayOf("Silent", "Ringtone muted", "#EF4444", "Muted")
            "vibrate" -> arrayOf("Vibrate", "Vibration alerts on", "#F59E0B", "Vibrate")
            else -> arrayOf("Sound", "Ringtone active", "#38BDF8", "Sound")
        }
        StatusCraftNotificationListener.emitSystemIslandEvent(
            IslandAlertEvent(
                key = "statuscraft_sys:ringer",
                packageName = packageName,
                appName = "Sound Mode",
                appIcon = null,
                smallIcon = null,
                senderAvatar = null,
                accentColor = Color.parseColor(accent),
                title = title,
                body = subtitle,
                contentIntent = null,
                isSystemEvent = true,
                systemEventType = "ringer",
                progressFraction = -1f,
                badgeText = badge,
                autoHideOverrideMs = 2400L
            )
        )
    }

    private fun triggerChargingIslandEventIfEligible(sampledWatts: Float) {
        if (!config.dynamicIsland.enabled || !config.dynamicIsland.showChargingEvent) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastChargingEventElapsedMs > 1800L) {
            lastChargingEventElapsedMs = now
            lastChargingEmittedWatts = sampledWatts
            emitChargingIslandEvent(sampledWatts)
            mainHandler.removeCallbacks(chargingWattRecheckRunnable)
            mainHandler.postDelayed(chargingWattRecheckRunnable, 1400L)
        }
    }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val prevShowTemp = StatusBarRenderer.shouldShowBatteryTemperature(config, cachedSimState)
            val prevShowWatts = StatusBarRenderer.shouldShowChargingWattage(config, cachedSimState)
            val wasCharging = isCharging
            val isPowerConnectedAction = intent.action == Intent.ACTION_POWER_CONNECTED
            if (isPowerConnectedAction) {
                isCharging = true
            } else {
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
                val tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1)
                val voltage = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)
                if (level >= 0 && scale > 0) {
                    batteryPct = (level * 100) / scale
                }
                if (tempTenths > 0) {
                    batteryTemperatureC = tempTenths / 10
                }
                if (voltage > 0) {
                    batteryVoltageMv = voltage
                }
                isBatteryFull = status == BatteryManager.BATTERY_STATUS_FULL
                isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    isBatteryFull ||
                    (plugged && status != BatteryManager.BATTERY_STATUS_DISCHARGING)
            }
            val firstInit = !hasInitializedBatteryState
            hasInitializedBatteryState = true
            if (!isCharging) {
                mainHandler.removeCallbacks(chargingWattRecheckRunnable)
                lastChargingEmittedWatts = 0f
                pendingChargingEventAtMs = 0L
            }
            val newlyPlugged = (!firstInit && !wasCharging && isCharging) || isPowerConnectedAction
            if (!screenOn) {
                if (newlyPlugged && config.dynamicIsland.enabled && config.dynamicIsland.showChargingEvent) {
                    pendingChargingEventAtMs = SystemClock.elapsedRealtime()
                }
                chargingWatts = 0f
                stopWattageTicker()
                pendingScreenOnRefresh = true
                return
            }
            val sampledNow = if (isCharging && !isBatteryFull) {
                sampleChargingWatts(fullStatus = isBatteryFull)
            } else {
                0f
            }
            chargingWatts = if (config.batteryTelemetry.showChargingWattage) sampledNow else 0f
            if (newlyPlugged) {
                pendingChargingEventAtMs = 0L
                triggerChargingIslandEventIfEligible(sampledNow)
            }
            syncWattageTicker()
            rebuildCachedSimState()
            val nextShowTemp = StatusBarRenderer.shouldShowBatteryTemperature(config, cachedSimState)
            val nextShowWatts = StatusBarRenderer.shouldShowChargingWattage(config, cachedSimState)
            val layoutChanged = prevShowTemp != nextShowTemp || prevShowWatts != nextShowWatts
            if (layoutChanged) {
                applyWindowLayout()
            }
            syncChargeAnimator()
            publishRenderState(layoutChanged = layoutChanged)
            overlayView.invalidate()
            backdropOverlayView?.invalidate()
        }
    }

    private val systemStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenOn = false
                    OverlayRenderBus.setScreenOffOrDoze(true)
                    OverlayRenderBus.setProbeFullscreenActive(false)
                    updateLockScreenState()
                    QuickSettingsOverlayService.dismissFloatingMediaCard()
                    fallbackIslandAlertQueue.clear()
                    detachFallbackDynamicIslandAlertImmediate()
                    detachFallbackLiveActivityCardImmediate()
                    stopSpeedTicker()
                    stopWattageTicker()
                    stopLivePillTicker()
                    stopSecondsTicker()
                    stopBurnInTicker()
                    stopWeatherTicker()
                    syncChargeAnimator()
                    syncBackdropOverlay()
                    syncOverlayHostVisibility()
                    syncLeftLogoOverlay()
                    publishRenderState(layoutChanged = true)
                    // Samsung One UI may flip isKeyguardLocked slightly after ACTION_SCREEN_OFF / AOD entry
                    mainHandler.removeCallbacks(lockStateRecheckRunnable)
                    mainHandler.postDelayed(lockStateRecheckRunnable, 250L)
                    mainHandler.postDelayed(lockStateRecheckRunnable, 1000L)
                }
                Intent.ACTION_SCREEN_ON -> {
                    val offOrDoze = isDisplayOffOrDozeNow()
                    screenOn = !offOrDoze
                    pendingScreenOnRefresh = false
                    OverlayRenderBus.setScreenOffOrDoze(offOrDoze)
                    if (!offOrDoze) {
                        OverlayRenderBus.setAodWindowActive(false)
                    }
                    updateLockScreenState()
                    maybeApplyAutoSwitchPreset("screen_on")
                    maybeRotateQsHeaderBanner("screen_on")
                    refreshActiveConnectionState()
                    refreshSecondarySystemStates()
                    refreshFormattedClockAndDate()
                    rebuildCachedSimState()
                    applyWindowLayout()
                    syncSpeedTicker()
                    syncWattageTicker()
                    syncLivePillTicker()
                    syncSecondsTicker()
                    syncBurnInTicker()
                    syncWeatherTicker(triggerImmediate = false)
                    syncChargeAnimator()
                    syncBackdropOverlay()
                    syncOverlayHostVisibility()
                    syncLeftLogoOverlay()
                    publishRenderState(layoutChanged = true)
                    fullscreenProbeView?.requestApplyInsets()
                    overlayView.invalidate()
                    logoOverlayView?.invalidate()
                    if (screenOn && isCharging && pendingChargingEventAtMs > 0L) {
                        val ageMs = SystemClock.elapsedRealtime() - pendingChargingEventAtMs
                        pendingChargingEventAtMs = 0L
                        if (ageMs in 0L..4500L) {
                            val sampledNow = if (!isBatteryFull) sampleChargingWatts(fullStatus = false) else 0f
                            triggerChargingIslandEventIfEligible(sampledNow)
                        }
                    }
                    mainHandler.removeCallbacks(lockStateRecheckRunnable)
                    mainHandler.postDelayed(lockStateRecheckRunnable, 300L)
                }
                Intent.ACTION_USER_PRESENT -> {
                    screenOn = true
                    pendingScreenOnRefresh = false
                    OverlayRenderBus.markUnlockedNow()
                    OverlayRenderBus.setScreenOffOrDoze(false)
                    OverlayRenderBus.setAodWindowActive(false)
                    OverlayRenderBus.setDreamingActive(false)
                    mainHandler.removeCallbacks(lockStateRecheckRunnable)
                    updateLockScreenState()
                    if (lockScreenActive) {
                        mainHandler.postDelayed(lockStateRecheckRunnable, 150L)
                        mainHandler.postDelayed(lockStateRecheckRunnable, 450L)
                    }
                    maybeApplyAutoSwitchPreset("unlock")
                    maybeRotateQsHeaderBanner("unlock")
                    refreshSecondarySystemStates()
                    refreshFormattedClockAndDate()
                    rebuildCachedSimState()
                    applyWindowLayout()
                    syncSpeedTicker()
                    syncWattageTicker()
                    syncLivePillTicker()
                    syncSecondsTicker()
                    syncBurnInTicker()
                    syncWeatherTicker(triggerImmediate = false)
                    syncBackdropOverlay()
                    syncOverlayHostVisibility()
                    syncLeftLogoOverlay()
                    syncChargeAnimator()
                    publishRenderState(layoutChanged = true)
                    overlayView.invalidate()
                    fullscreenProbeView?.requestApplyInsets()
                    schedulePixelDisableFlagReassert(delayMs = 250L)
                }
                Intent.ACTION_DREAMING_STARTED -> {
                    OverlayRenderBus.setDreamingActive(true)
                    syncBackdropOverlay()
                    syncOverlayHostVisibility()
                    syncLeftLogoOverlay()
                    syncContextTickers()
                    syncChargeAnimator()
                    publishRenderState(layoutChanged = true)
                }
                Intent.ACTION_DREAMING_STOPPED -> {
                    OverlayRenderBus.setDreamingActive(false)
                    updateLockScreenState()
                    syncBackdropOverlay()
                    syncOverlayHostVisibility()
                    syncLeftLogoOverlay()
                    syncContextTickers()
                    syncChargeAnimator()
                    publishRenderState(layoutChanged = true)
                    fullscreenProbeView?.requestApplyInsets()
                }
                Intent.ACTION_TIME_TICK,
                Intent.ACTION_TIME_CHANGED,
                Intent.ACTION_TIMEZONE_CHANGED,
                Intent.ACTION_DATE_CHANGED -> {
                    val action = intent.action
                    if (action == Intent.ACTION_TIME_CHANGED || action == Intent.ACTION_TIMEZONE_CHANGED) {
                        cachedIs24HourFormat = DateFormat.is24HourFormat(this@StatusBarOverlayService)
                        cachedDateDayKey = ""
                    } else if (action == Intent.ACTION_DATE_CHANGED) {
                        cachedDateDayKey = ""
                    }
                    if (action == Intent.ACTION_TIME_TICK && !screenOn) {
                        pendingScreenOnRefresh = true
                        return
                    }
                    val prevAlarm = alarmActive
                    if (action != Intent.ACTION_TIME_TICK) {
                        alarmActive = inspectNextAlarm(
                            context = this@StatusBarOverlayService,
                            clockAppsOnly = config.systemIcons.alarmClockAppsOnly
                        ).countsAsActive
                    }
                    val alarmChanged = alarmActive != prevAlarm
                    val prevBt = bluetoothConnected
                    val prevBtBat = bluetoothBatteryLevel
                    val nowElapsed = SystemClock.elapsedRealtime()
                    if (bluetoothConnected &&
                        config.systemIcons.showBluetooth &&
                        config.systemIcons.showBluetoothBattery &&
                        (action != Intent.ACTION_TIME_TICK || nowElapsed - lastTickBtPollElapsedMs >= 300_000L)
                    ) {
                        lastTickBtPollElapsedMs = nowElapsed
                        refreshBluetoothState(applyAndPublish = false)
                    }
                    val btChanged = bluetoothConnected != prevBt || bluetoothBatteryLevel != prevBtBat
                    val layoutChanged = alarmChanged || btChanged
                    val presetSwitched = maybeApplyAutoSwitchPreset("tick")
                    val bannerRotated = maybeRotateQsHeaderBanner("tick")
                    val prevTimeLen = cachedTimeText.length
                    val prevDateLen = cachedDateText.length
                    refreshFormattedClockAndDate()
                    rebuildCachedSimState()
                    val clockTextChanged = cachedTimeText.length != prevTimeLen || cachedDateText.length != prevDateLen
                    val rightClockActive = config.isClockOnRight()
                    if (layoutChanged || presetSwitched || (rightClockActive && clockTextChanged)) {
                        applyWindowLayout()
                        overlayView.invalidate()
                    } else if (rightClockActive) {
                        overlayView.invalidate()
                    }
                    syncLeftLogoOverlay()
                    publishRenderState(layoutChanged = layoutChanged || presetSwitched || bannerRotated || (rightClockActive && clockTextChanged))
                    logoOverlayView?.invalidate()
                    centerClockOverlayView?.invalidate()
                }
                BluetoothAdapter.ACTION_STATE_CHANGED,
                BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED,
                BluetoothDevice.ACTION_ACL_CONNECTED,
                BluetoothDevice.ACTION_ACL_DISCONNECTED,
                ACTION_BT_BATTERY_LEVEL_CHANGED,
                ACTION_BT_A2DP_STATE_CHANGED,
                ACTION_BT_HEADSET_STATE_CHANGED,
                ACTION_BT_LE_AUDIO_STATE_CHANGED,
                ACTION_BT_HID_HOST_STATE_CHANGED -> {
                    val btDev = try {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                        } else {
                            @Suppress("DEPRECATION")
                            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                        }
                    } catch (_: Throwable) {
                        null
                    }
                    var directConnectDevice: BluetoothDevice? = null
                    when (intent.action) {
                        BluetoothAdapter.ACTION_STATE_CHANGED -> {
                            val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                            if (state == BluetoothAdapter.STATE_OFF || state == BluetoothAdapter.STATE_TURNING_OFF) {
                                observedAclAddresses.clear()
                                observedBtBatteryByAddress.clear()
                                lastEmittedBtEventByAddress.clear()
                            }
                        }
                        BluetoothDevice.ACTION_ACL_CONNECTED -> {
                            btDev?.address?.let { addr ->
                                if (observedAclAddresses.size >= 64 && addr !in observedAclAddresses) {
                                    observedAclAddresses.iterator().let { iter ->
                                        if (iter.hasNext()) {
                                            val oldest = iter.next()
                                            iter.remove()
                                            observedBtBatteryByAddress.remove(oldest)
                                        }
                                    }
                                }
                                observedAclAddresses.add(addr)
                            }
                            directConnectDevice = btDev
                        }
                        BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                            btDev?.address?.let {
                                observedAclAddresses.remove(it)
                                observedBtBatteryByAddress.remove(it)
                                lastEmittedBtEventByAddress.remove(it)
                            }
                        }
                        ACTION_BT_A2DP_STATE_CHANGED,
                        ACTION_BT_HEADSET_STATE_CHANGED,
                        ACTION_BT_LE_AUDIO_STATE_CHANGED,
                        ACTION_BT_HID_HOST_STATE_CHANGED -> {
                            val profileState = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)
                            if (profileState == BluetoothProfile.STATE_CONNECTED && btDev != null) {
                                directConnectDevice = btDev
                            } else if (profileState == BluetoothProfile.STATE_DISCONNECTED) {
                                btDev?.address?.let { lastEmittedBtEventByAddress.remove(it) }
                            }
                        }
                        ACTION_BT_BATTERY_LEVEL_CHANGED -> {
                            val level = intent.getIntExtra(EXTRA_BT_BATTERY_LEVEL, -1)
                            btDev?.address?.let { addr ->
                                if (level in 0..100) {
                                    if (observedBtBatteryByAddress.size >= 64 && !observedBtBatteryByAddress.containsKey(addr)) {
                                        observedBtBatteryByAddress.keys.firstOrNull()?.let { observedBtBatteryByAddress.remove(it) }
                                    }
                                    observedBtBatteryByAddress[addr] = level
                                    val nowElapsed = SystemClock.elapsedRealtime()
                                    if (screenOn &&
                                        config.dynamicIsland.enabled &&
                                        config.dynamicIsland.showBluetoothEvent &&
                                        addr == lastEmittedBtDeviceAddress &&
                                        lastEmittedBtBattery !in 0..100 &&
                                        (nowElapsed - lastEmittedBtEventElapsedMs) in 0L..6000L
                                    ) {
                                        lastEmittedBtBattery = level
                                        emitBluetoothIslandEvent(
                                            deviceName = lastEmittedBtDeviceName.ifBlank { "Bluetooth Device" },
                                            batteryPercent = level
                                        )
                                    }
                                } else {
                                    observedBtBatteryByAddress.remove(addr)
                                }
                            }
                        }
                    }
                    if (!screenOn) {
                        pendingScreenOnRefresh = true
                        return
                    }
                    if (directConnectDevice != null &&
                        config.dynamicIsland.enabled &&
                        config.dynamicIsland.showBluetoothEvent
                    ) {
                        val hasBtPerm = ContextCompat.checkSelfPermission(
                            this@StatusBarOverlayService,
                            Manifest.permission.BLUETOOTH_CONNECT
                        ) == PackageManager.PERMISSION_GRANTED
                        val devAddr = try {
                            directConnectDevice.address?.takeIf { it.isNotBlank() }
                        } catch (_: Throwable) {
                            null
                        }
                        val devName = if (hasBtPerm) {
                            try {
                                directConnectDevice.name?.trim()?.takeIf { it.isNotBlank() }
                            } catch (_: Throwable) {
                                null
                            }
                        } else {
                            null
                        } ?: "Bluetooth Device"
                        val key = devAddr ?: devName.lowercase()
                        val nowElapsed = SystemClock.elapsedRealtime()
                        val prevEmit = lastEmittedBtEventByAddress[key] ?: 0L
                        if (nowElapsed - prevEmit > 10_000L) {
                            if (lastEmittedBtEventByAddress.size >= 32) {
                                lastEmittedBtEventByAddress.entries.removeIf { nowElapsed - it.value > 30_000L }
                            }
                            val directBat = readDeviceBatteryLevel(directConnectDevice).takeIf { it in 0..100 }
                                ?: devAddr?.let { observedBtBatteryByAddress[it] }?.takeIf { it in 0..100 }
                                ?: -1
                            lastEmittedBtEventByAddress[key] = nowElapsed
                            lastEmittedBtDeviceAddress = devAddr.orEmpty()
                            lastEmittedBtDeviceName = devName
                            lastEmittedBtEventElapsedMs = nowElapsed
                            lastEmittedBtBattery = directBat
                            emitBluetoothIslandEvent(deviceName = devName, batteryPercent = directBat)
                        }
                    }
                    refreshBluetoothState(applyAndPublish = true)
                    if (intent.action != ACTION_BT_BATTERY_LEVEL_CHANGED) {
                        mainHandler.removeCallbacks(btRecheckRunnable)
                        mainHandler.postDelayed(btRecheckRunnable, 500L)
                        mainHandler.postDelayed(btRecheckRunnable, 1800L)
                    }
                }
                AudioManager.RINGER_MODE_CHANGED_ACTION,
                "android.media.INTERNAL_RINGER_MODE_CHANGED_ACTION" -> {
                    if (!screenOn) {
                        pendingScreenOnRefresh = true
                        return
                    }
                    val prevMode = volumeMode
                    val wasInit = hasInitializedRingerState
                    val extraMode = intent.getIntExtra(AudioManager.EXTRA_RINGER_MODE, -1)
                    val resolvedRingerInt = if (extraMode in AudioManager.RINGER_MODE_SILENT..AudioManager.RINGER_MODE_NORMAL) {
                        extraMode
                    } else {
                        try {
                            (getSystemService(AUDIO_SERVICE) as? AudioManager)?.ringerMode
                                ?: AudioManager.RINGER_MODE_NORMAL
                        } catch (_: Throwable) {
                            AudioManager.RINGER_MODE_NORMAL
                        }
                    }
                    volumeMode = when (resolvedRingerInt) {
                        AudioManager.RINGER_MODE_SILENT -> "mute"
                        AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
                        else -> "normal"
                    }
                    hasInitializedRingerState = true
                    if (wasInit && prevMode != volumeMode &&
                        config.dynamicIsland.enabled && config.dynamicIsland.showRingerEvent
                    ) {
                        emitRingerIslandEvent(volumeMode)
                    }
                    syncSpeedTicker()
                    rebuildCachedSimState()
                    applyWindowLayout()
                    publishRenderState(layoutChanged = true)
                    overlayView.invalidate()
                }
                "android.net.wifi.WIFI_AP_STATE_CHANGED" -> {
                    val apState = intent.getIntExtra("wifi_state", -1)
                    if (apState == 13 || apState == 11) {
                        hotspotObservedViaBroadcast = true
                        hotspotActive = (apState == 13)
                    }
                    if (!screenOn) {
                        pendingScreenOnRefresh = true
                        return
                    }
                    rebuildCachedSimState()
                    applyWindowLayout()
                    publishRenderState(layoutChanged = true)
                    overlayView.invalidate()
                }
                else -> {
                    if (!screenOn) {
                        pendingScreenOnRefresh = true
                        return
                    }
                    refreshSecondarySystemStates()
                    hasInitializedRingerState = true
                    syncSpeedTicker()
                    rebuildCachedSimState()
                    applyWindowLayout()
                    publishRenderState(layoutChanged = true)
                    overlayView.invalidate()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        startForegroundNotification()
        if (!Settings.canDrawOverlays(this)) {
            _runningFlow.value = false
            stopSelf()
            return
        }
        instanceRef = java.lang.ref.WeakReference(this)
        StatusBarFontManager.ensureInitialized(this)
        _runningFlow.value = true
        ConfigStore.setOverlayDesired(this, true)
        requestTileSync()

        config = ConfigStore.load(this)
        maybeApplyAutoSwitchPreset("startup")
        maybeRotateQsHeaderBanner("startup")
        prefs = getSharedPreferences("statuscraft_oneui9_prefs", Context.MODE_PRIVATE)
        prefs.registerOnSharedPreferenceChangeListener(prefsListener)
        QuickSettingsOverlayService.addHostListener(qsHostListener)
        OverlayRenderBus.addProtectedListener(protectedWindowListener)
        OverlayRenderBus.addPixelWindowListener(pixelWindowListener)
        StatusCraftNotificationListener.addListener(notifHostListener)
        StatusCraftNotificationListener.addIslandAlertListener(fallbackIslandAlertListener)
        StatusCraftNotificationListener.addIslandDismissListener(fallbackIslandDismissListener)
        LiveWeatherRepository.ensureLoaded(this)
        LiveWeatherRepository.addListener(weatherListener)

        displayManager = getSystemService(DISPLAY_SERVICE) as? DisplayManager
        val initialOffOrDoze = isDisplayOffOrDozeNow()
        screenOn = !initialOffOrDoze
        OverlayRenderBus.setScreenOffOrDoze(initialOffOrDoze)
        updateLockScreenState()
        cachedDefaultLauncherPkg = resolveDefaultLauncherPackage()
        wallpaperManager = try {
            WallpaperManager.getInstance(this)
        } catch (_: Throwable) {
            null
        }
        refreshWallpaperBackdropState(notifyIfChanged = false)
        registerWallpaperContrastListeners()
        refreshSecondarySystemStates()
        cachedIs24HourFormat = DateFormat.is24HourFormat(this)
        refreshFormattedClockAndDate()
        rebuildCachedSimState()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        attachFullscreenProbe()
        try {
            displayManager?.registerDisplayListener(displayListener, mainHandler)
        } catch (_: Throwable) {
        }
        val rotObserver = object : android.database.ContentObserver(mainHandler) {
            override fun onChange(selfChange: Boolean) {
                val next = inspectLiveAutoRotate(this@StatusBarOverlayService)
                if (next != autoRotateEnabled) {
                    autoRotateEnabled = next
                    rebuildCachedSimState()
                    applyWindowLayout()
                    publishRenderState(layoutChanged = true)
                    overlayView.invalidate()
                }
            }
        }
        try {
            contentResolver.registerContentObserver(
                Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION),
                false,
                rotObserver
            )
            rotationSettingsObserver = rotObserver
        } catch (_: Throwable) {
        }
        overlayView = CustomStatusBarView(this)
        overlayView.syncLayerMode()

        windowParams = WindowManager.LayoutParams(
            measureOverlayWidth(),
            resolveOverlayHeightPx(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(config.overlayOffsetX) + burnInOffsetXPx
            y = dp(config.overlayOffsetY) + burnInOffsetYPx
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        }

        shizukuBridge = ShizukuBridge(this)
        syncNativeNowBarYield(immediate = true)
        lastSentShizukuFullSyncSignature = buildShizukuFullSyncSignature(config)
        syncBackdropOverlay()
        syncOverlayHostVisibility()
        syncLeftLogoOverlay()
        publishRenderState(layoutChanged = true)
        val batteryFilter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
        }
        ContextCompat.registerReceiver(
            this,
            batteryReceiver,
            batteryFilter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        val sysFilter = IntentFilter().apply {
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
            addAction("android.media.INTERNAL_RINGER_MODE_CHANGED_ACTION")
            addAction(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED)
            addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
            addAction(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED)
            addAction(BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(ACTION_BT_BATTERY_LEVEL_CHANGED)
            addAction(ACTION_BT_A2DP_STATE_CHANGED)
            addAction(ACTION_BT_HEADSET_STATE_CHANGED)
            addAction(ACTION_BT_LE_AUDIO_STATE_CHANGED)
            addAction(ACTION_BT_HID_HOST_STATE_CHANGED)
            addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            addAction("android.net.wifi.WIFI_AP_STATE_CHANGED")
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_DREAMING_STARTED)
            addAction(Intent.ACTION_DREAMING_STOPPED)
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_DATE_CHANGED)
        }
        ContextCompat.registerReceiver(
            this,
            systemStateReceiver,
            sysFilter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        registerSignalListeners()
        refreshDualSimListener()
        registerFallbackTorchCallback()
        syncChargeAnimator()
        syncSpeedTicker()
        syncWattageTicker()
        syncLivePillTicker()
        syncSecondsTicker()
        syncBurnInTicker()
        syncWeatherTicker(triggerImmediate = false)
        initializedSuccessfully = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundNotification()
        if (!Settings.canDrawOverlays(this) || !ConfigStore.isOverlayDesired(this)) {
            _runningFlow.value = false
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun requestTileSync() {
        try {
            TileService.requestListeningState(
                this,
                ComponentName(this, StatusCraftTileService::class.java)
            )
        } catch (_: Throwable) {
        }
    }

    private fun isDisplayOffOrDozeNow(): Boolean {
        val pm = getSystemService(POWER_SERVICE) as? PowerManager
        if (pm != null && !pm.isInteractive) return true
        val state = try {
            displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.state
        } catch (_: Throwable) {
            null
        }
        return state == Display.STATE_OFF ||
            state == Display.STATE_DOZE ||
            state == Display.STATE_DOZE_SUSPEND ||
            state == Display.STATE_ON_SUSPEND
    }

    private fun attachFullscreenProbe() {
        if (fullscreenProbeView != null) return
        val probe = View(this).apply {
            alpha = 0f
            setOnApplyWindowInsetsListener { v, insets ->
                evaluateFullscreenProbe(v, insets)
                insets
            }
            addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                evaluateFullscreenProbe(v, v.rootWindowInsets)
            }
        }
        val lp = WindowManager.LayoutParams(
            1,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            alpha = 0f
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fitInsetsTypes = WindowInsets.Type.statusBars()
                setFitInsetsIgnoringVisibility(false)
            }
        }
        try {
            windowManager.addView(probe, lp)
            fullscreenProbeView = probe
        } catch (_: Throwable) {
        }
    }

    private fun detachFullscreenProbe() {
        fullscreenProbeView?.let { v ->
            try {
                windowManager.removeView(v)
            } catch (_: Throwable) {
            }
        }
        fullscreenProbeView = null
        observedNonZeroProbeTop = false
        OverlayRenderBus.setProbeFullscreenActive(false)
    }

    private fun evaluateFullscreenProbe(view: View, insets: WindowInsets?) {
        if (!screenOn || OverlayRenderBus.screenOffOrDoze || lockScreenActive) {
            OverlayRenderBus.setProbeFullscreenActive(false)
            return
        }
        if (QuickSettingsOverlayService.isShadeExpanded) {
            return
        }
        val displayH = try {
            windowManager.currentWindowMetrics.bounds.height()
        } catch (_: Throwable) {
            resources.displayMetrics.heightPixels
        }
        if (view.height < (displayH * 0.45f).toInt()) return
        val expectedSbH = resolveStatusBarHeightPx()
        val minVisibleTopPx = (expectedSbH / 3).coerceAtLeast(dp(10))
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        val topY = loc[1]
        if (topY >= minVisibleTopPx) {
            observedNonZeroProbeTop = true
        }
        val statusBarVisible = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            insets?.isVisible(WindowInsets.Type.statusBars())
        } else {
            null
        }
        val insetsSaysHidden = statusBarVisible == false
        val frameSaysHidden = observedNonZeroProbeTop &&
            view.height >= (displayH * 0.72f).toInt() &&
            topY < minVisibleTopPx
        OverlayRenderBus.setProbeFullscreenActive(insetsSaysHidden || frameSaysHidden)
    }

    private fun updateLockScreenState() {
        val km = getSystemService(KEYGUARD_SERVICE) as? KeyguardManager
        val locked = try {
            km?.isKeyguardLocked == true
        } catch (_: Throwable) {
            false
        }
        lockScreenActive = locked
        OverlayRenderBus.setLockScreenActive(locked)
    }

    private fun shouldHideOverlayByContext(): Boolean {
        val behavior = config.overlayBehavior
        if (OverlayRenderBus.protectedWindowActive) return true
        val screenInactiveOrDoze = !screenOn ||
            OverlayRenderBus.screenOffOrDoze ||
            OverlayRenderBus.aodWindowActive ||
            isDisplayOffOrDozeNow()
        if (screenInactiveOrDoze &&
            (config.lockScreen.hideOnAlwaysOnDisplay || config.isLockScreenFullyHidden())
        ) {
            return true
        }
        if (OverlayRenderBus.dreamingActive &&
            (behavior.hideInFullscreen || config.lockScreen.hideOnAlwaysOnDisplay)
        ) {
            return true
        }
        if (!QuickSettingsOverlayService.isShadeExpanded &&
            behavior.hideInFullscreen &&
            OverlayRenderBus.fullscreenActive
        ) {
            return true
        }
        val fgPkg = OverlayRenderBus.foregroundAppPackage
        if (!QuickSettingsOverlayService.isShadeExpanded &&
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
        if (lockScreenActive && config.isLockScreenFullyHidden()) {
            return true
        }
        return false
    }

    private fun isDelegatedToLockScreenAccessibility(): Boolean =
        QuickSettingsOverlayService.isActive && (lockScreenActive || config.quickSettings.pixelCompat)

    private fun refreshSecondarySystemStates() {
        volumeMode = try {
            val am = getSystemService(AUDIO_SERVICE) as AudioManager
            when (am.ringerMode) {
                AudioManager.RINGER_MODE_SILENT -> "mute"
                AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
                else -> "normal"
            }
        } catch (_: Throwable) {
            "normal"
        }

        alarmActive = inspectNextAlarm(
            context = this,
            clockAppsOnly = config.systemIcons.alarmClockAppsOnly
        ).countsAsActive

        dndActive = try {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
        } catch (_: Throwable) {
            false
        }

        nfcActive = try {
            NfcAdapter.getDefaultAdapter(this)?.isEnabled == true
        } catch (_: Throwable) {
            false
        }

        airplaneMode = try {
            Settings.Global.getInt(contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) != 0
        } catch (_: Throwable) {
            false
        }
        if (airplaneMode && !wifiConnected) {
            cellularConnected = false
            hasActiveNetwork = false
            netSpeedKbps = 0f
            netSpeedDownKbps = 0f
            netSpeedUpKbps = 0f
            consecutiveIdleSpeedTicks = 0
            lastActiveSpeedMs = 0L
            speedIdleSuppressed = true
            animateSpeedAlphaTo(0f, immediate = true)
        }

        isPowerSaving = try {
            val pm = getSystemService(POWER_SERVICE) as? PowerManager
            pm?.isPowerSaveMode == true
        } catch (_: Throwable) {
            false
        }

        autoRotateEnabled = inspectLiveAutoRotate(this)

        hotspotActive = try {
            val wm = applicationContext.getSystemService(WIFI_SERVICE) as? WifiManager
            if (wm != null) {
                val isApEnabled = try {
                    val m = wm.javaClass.getDeclaredMethod("isWifiApEnabled")
                    m.isAccessible = true
                    (m.invoke(wm) as? Boolean) == true
                } catch (_: Throwable) {
                    val stateMethod = wm.javaClass.getDeclaredMethod("getWifiApState")
                    stateMethod.isAccessible = true
                    val apState = (stateMethod.invoke(wm) as? Int) ?: 0
                    apState == 13 || apState == 3
                }
                isApEnabled
            } else if (hotspotObservedViaBroadcast) {
                hotspotActive
            } else {
                false
            }
        } catch (_: Throwable) {
            if (hotspotObservedViaBroadcast) hotspotActive else false
        }

        refreshBluetoothState(applyAndPublish = false)
    }

    private fun refreshBluetoothState(applyAndPublish: Boolean) {
        val snap = inspectLiveBluetooth(this)
        val prevConnected = bluetoothConnected
        val prevBattery = bluetoothBatteryLevel
        val prevName = lastObservedBtDeviceName
        val wasInit = hasInitializedBluetoothState
        bluetoothConnected = snap.connected
        bluetoothBatteryLevel = snap.primaryBatteryPercent
        val currentName = snap.primaryDeviceName?.trim().orEmpty()
        lastObservedBtDeviceName = if (snap.connected) currentName else ""
        hasInitializedBluetoothState = true
        val nowElapsed = SystemClock.elapsedRealtime()
        val newlyConnected = wasInit && snap.connected && (
            !prevConnected ||
                (currentName.isNotBlank() && prevName.isNotBlank() && currentName != prevName)
            )
        if (screenOn && config.dynamicIsland.enabled && config.dynamicIsland.showBluetoothEvent) {
            if (newlyConnected && (nowElapsed - lastEmittedBtEventElapsedMs) > 5000L) {
                val resolvedName = currentName.ifBlank { "Bluetooth Audio" }
                lastEmittedBtDeviceAddress = ""
                lastEmittedBtDeviceName = resolvedName
                lastEmittedBtEventElapsedMs = nowElapsed
                lastEmittedBtBattery = snap.primaryBatteryPercent
                emitBluetoothIslandEvent(
                    deviceName = resolvedName,
                    batteryPercent = snap.primaryBatteryPercent
                )
            } else if (applyAndPublish &&
                lastEmittedBtBattery !in 0..100 &&
                lastEmittedBtDeviceName.isNotBlank() &&
                (nowElapsed - lastEmittedBtEventElapsedMs) in 0L..5000L
            ) {
                val matchedBat = snap.connectedDevices.firstOrNull { (name, bat) ->
                    bat in 0..100 && name.equals(lastEmittedBtDeviceName, ignoreCase = true)
                }?.second ?: -1
                if (matchedBat in 0..100) {
                    lastEmittedBtBattery = matchedBat
                    emitBluetoothIslandEvent(
                        deviceName = lastEmittedBtDeviceName,
                        batteryPercent = matchedBat
                    )
                }
            }
        }
        if (applyAndPublish && (prevConnected != bluetoothConnected || prevBattery != bluetoothBatteryLevel)) {
            mainHandler.post {
                val prevShowBat = StatusBarRenderer.shouldShowBluetoothBattery(config, cachedSimState)
                rebuildCachedSimState()
                val nextShowBat = StatusBarRenderer.shouldShowBluetoothBattery(config, cachedSimState)
                val layoutChanged = prevConnected != bluetoothConnected ||
                    prevShowBat != nextShowBat ||
                    (nextShowBat && (prevBattery >= 100) != (bluetoothBatteryLevel >= 100))
                if (layoutChanged) {
                    applyWindowLayout()
                }
                publishRenderState(layoutChanged = layoutChanged)
                overlayView.invalidate()
            }
        }
    }

    private fun refreshDualSimListener() {
        unregisterDualSimListener()
        if (!config.systemIcons.enabled || !config.systemIcons.showDualSim) {
            dualSim = false
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            dualSim = false
            return
        }
        try {
            val subMgr = getSystemService(TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager
            val subs = subMgr?.activeSubscriptionInfoList.orEmpty()
            if (subs.size < 2) {
                dualSim = false
                return
            }
            dualSim = true
            val defaultSubId = SubscriptionManager.getDefaultDataSubscriptionId()
            val secondarySub = subs.firstOrNull { it.subscriptionId != defaultSubId } ?: subs[1]
            val baseTm = telephonyManager ?: (getSystemService(TELEPHONY_SERVICE) as? TelephonyManager)
            val sub2Tm = baseTm?.createForSubscriptionId(secondarySub.subscriptionId)
            sim2TelephonyManager = sub2Tm
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && sub2Tm != null) {
                val cb = object : TelephonyCallback(), TelephonyCallback.SignalStrengthsListener {
                    override fun onSignalStrengthsChanged(signalStrength: SignalStrength) {
                        val rawLvl = signalStrength.level.coerceIn(0, 4)
                        val nextLvl = if (rawLvl == 0) 0 else rawLvl + 1
                        if (nextLvl != sim2Level) {
                            sim2Level = nextLvl
                            if (!screenOn) {
                                pendingScreenOnRefresh = true
                                return
                            }
                            rebuildCachedSimState()
                            publishRenderState(layoutChanged = false)
                            overlayView.postInvalidate()
                        }
                    }
                }
                sim2SignalCallback = cb
                sub2Tm.registerTelephonyCallback(mainExecutor, cb)
            }
        } catch (_: Throwable) {
            dualSim = false
        }
    }

    private fun unregisterDualSimListener() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && sim2SignalCallback is TelephonyCallback) {
            try {
                sim2TelephonyManager?.unregisterTelephonyCallback(sim2SignalCallback as TelephonyCallback)
            } catch (_: Throwable) {
            }
        }
        sim2SignalCallback = null
        sim2TelephonyManager = null
    }

    private fun isOverlayEffectivelyVisibleForTickers(): Boolean =
        screenOn && !shouldHideOverlayByContext()

    private fun syncContextTickers() {
        syncSpeedTicker()
        syncWattageTicker()
        syncLivePillTicker()
        syncSecondsTicker()
        syncBurnInTicker()
    }

    private fun syncSpeedTicker() {
        val networkAvailable = hasActiveNetwork && (!airplaneMode || wifiConnected)
        val shouldRun = config.systemIcons.enabled &&
            config.systemIcons.showSpeed &&
            isOverlayEffectivelyVisibleForTickers() &&
            networkAvailable
        if (shouldRun && !config.systemIcons.speedAutoHideIdle && speedDisplayAlpha < 0.99f) {
            speedIdleSuppressed = false
            animateSpeedAlphaTo(1f, immediate = true)
        }
        if (shouldRun && !speedTickerActive) {
            speedTickerActive = true
            consecutiveIdleSpeedTicks = 0
            lastActiveSpeedMs = SystemClock.elapsedRealtime()
            speedIdleSuppressed = false
            animateSpeedAlphaTo(1f, immediate = true)
            lastTrafficRxBytes = TrafficStats.getTotalRxBytes()
            lastTrafficTxBytes = TrafficStats.getTotalTxBytes()
            lastTrafficMs = SystemClock.elapsedRealtime()
            val firstDelayMs = config.systemIcons.speedStyle.refreshIntervalMs.coerceIn(500, 3000).toLong()
            mainHandler.postDelayed(speedTickRunnable, firstDelayMs)
        } else if (!shouldRun && speedTickerActive) {
            stopSpeedTicker()
            if (!networkAvailable) {
                netSpeedKbps = 0f
                netSpeedDownKbps = 0f
                netSpeedUpKbps = 0f
                lastActiveSpeedMs = 0L
                animateSpeedAlphaTo(0f, immediate = true)
            }
        }
    }

    private fun stopSpeedTicker() {
        speedTickerActive = false
        mainHandler.removeCallbacks(speedTickRunnable)
    }

    private fun syncLivePillTicker() {
        val pill = StatusCraftNotificationListener.activeLivePill
        val needsSmooth = StatusBarRenderer.livePillNeedsSmoothTick(pill)
        val needsChrono = pill != null && pill.chronometerBaseMs > 0L
        val shouldRun = !yieldedToNativeNowBar &&
            isOverlayEffectivelyVisibleForTickers() &&
            config.usesStatusCraftLivePill() &&
            pill != null &&
            (needsSmooth || needsChrono)
        if (shouldRun) {
            val targetDelay = if (needsSmooth) 80L else 1000L
            if (!livePillTickerActive) {
                livePillTickerActive = true
                mainHandler.postDelayed(livePillTickRunnable, targetDelay)
            } else if (needsSmooth) {
                // Re-anchor promptly if upgrading from 1000ms chronometer tick to smooth animation
                mainHandler.removeCallbacks(livePillTickRunnable)
                mainHandler.postDelayed(livePillTickRunnable, targetDelay)
            }
        } else if (livePillTickerActive) {
            stopLivePillTicker()
        }
    }

    private fun stopLivePillTicker() {
        livePillTickerActive = false
        mainHandler.removeCallbacks(livePillTickRunnable)
    }

    private fun syncSecondsTicker() {
        val hasCustomClock = config.usesAnyCustomClock()
        val shouldRun = isOverlayEffectivelyVisibleForTickers() &&
            hasCustomClock &&
            config.dualStatusBar.clockShowSeconds
        if (shouldRun && !secondsTickerActive) {
            secondsTickerActive = true
            mainHandler.postDelayed(secondsTickRunnable, 1000L)
        } else if (!shouldRun && secondsTickerActive) {
            stopSecondsTicker()
        }
    }

    private fun stopSecondsTicker() {
        secondsTickerActive = false
        mainHandler.removeCallbacks(secondsTickRunnable)
    }

    private fun syncBurnInTicker() {
        val enabled = config.overlayBehavior.burnInProtection
        if (!enabled) {
            stopBurnInTicker()
            if (burnInOffsetXPx != 0 || burnInOffsetYPx != 0) {
                burnInOffsetXPx = 0
                burnInOffsetYPx = 0
                burnInStepIndex = 0
                OverlayRenderBus.setBurnInOffset(0, 0)
            }
            return
        }
        val shouldRun = isOverlayEffectivelyVisibleForTickers() && enabled
        if (shouldRun && !burnInTickerActive) {
            burnInTickerActive = true
            mainHandler.postDelayed(burnInTickRunnable, BURN_IN_INTERVAL_MS)
        } else if (!shouldRun && burnInTickerActive) {
            stopBurnInTicker()
        }
    }

    private fun stopBurnInTicker() {
        burnInTickerActive = false
        mainHandler.removeCallbacks(burnInTickRunnable)
    }

    private fun syncWeatherTicker(triggerImmediate: Boolean = false) {
        val wb = config.weatherBadge
        val shouldRun = screenOn && wb.enabled
        if (!shouldRun) {
            stopWeatherTicker()
            return
        }
        val locKey = "${wb.locationMode}|${wb.manualCity}|${wb.latitude}|${wb.longitude}"
        val locationChanged = locKey != lastWeatherLocationKey
        val intervalMinutes = wb.refreshIntervalMinutes.coerceIn(15, 120)
        val intervalChanged = intervalMinutes != lastWeatherIntervalMinutes
        val intervalMs = intervalMinutes * 60_000L
        if (!weatherTickerActive || triggerImmediate || locationChanged || intervalChanged) {
            lastWeatherLocationKey = locKey
            lastWeatherIntervalMinutes = intervalMinutes
            mainHandler.removeCallbacks(weatherTickRunnable)
            weatherTickerActive = true
            val snap = LiveWeatherRepository.current
            val ageMs = if (snap.hasLiveData && snap.updatedAtMs > 0L) {
                (System.currentTimeMillis() - snap.updatedAtMs).coerceAtLeast(0L)
            } else {
                intervalMs
            }
            val needsFetchNow = triggerImmediate ||
                locationChanged ||
                !snap.hasLiveData ||
                snap.lastError.isNotBlank() ||
                ageMs >= (intervalMs - 15_000L)
            if (needsFetchNow) {
                triggerWeatherFetchAndReschedule(force = triggerImmediate || locationChanged)
            } else {
                val remainingMs = (intervalMs - ageMs).coerceIn(15_000L, intervalMs)
                mainHandler.postDelayed(weatherTickRunnable, remainingMs)
            }
        }
    }

    private fun stopWeatherTicker() {
        weatherTickerActive = false
        mainHandler.removeCallbacks(weatherTickRunnable)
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

    private fun resolveStockClockCenterYPx(): Float {
        val metrics = windowManager.currentWindowMetrics
        val baseH = resolveStatusBarHeightPx().toFloat()
        val cutout = metrics.windowInsets.displayCutout
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val cutoutPath = cutout?.cutoutPath
            if (cutoutPath != null && !cutoutPath.isEmpty) {
                val bounds = android.graphics.RectF()
                cutoutPath.computeBounds(bounds, true)
                if (bounds.top > 0f && bounds.height() > 0f && bounds.bottom <= baseH * 1.4f) {
                    return bounds.centerY()
                }
            }
        }
        return baseH / 2f + (2.5f * resources.displayMetrics.density)
    }

    private fun resolveLeftClusterMaxWidthPx(leftClusterXPx: Int): Int {
        return try {
            val metrics = windowManager.currentWindowMetrics
            val displayW = metrics.bounds.width().coerceAtLeast(resources.displayMetrics.widthPixels)
            val minLeft = (displayW * 0.30f).toInt()
            val maxLeft = (displayW * 0.60f).toInt()
            val maxTop = dp(24)
            val cutout = metrics.windowInsets.displayCutout
            var cutoutLeftPx: Int? = null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val cutoutPath = cutout?.cutoutPath
                if (cutoutPath != null && !cutoutPath.isEmpty) {
                    val bounds = android.graphics.RectF()
                    cutoutPath.computeBounds(bounds, true)
                    val leftInt = bounds.left.toInt()
                    if (bounds.top <= maxTop && leftInt in minLeft..maxLeft) {
                        cutoutLeftPx = leftInt
                    }
                }
            }
            if (cutoutLeftPx == null && cutout != null) {
                cutoutLeftPx = cutout.boundingRects
                    .firstOrNull { r -> r.top <= maxTop && r.left in minLeft..maxLeft }
                    ?.left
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

    private fun obtainDateFormat(pattern: String, locale: Locale, tz: java.util.TimeZone): SimpleDateFormat {
        val key = "$pattern|${locale.toLanguageTag()}|${tz.id}"
        val existing = dateFormatCache[key]
        if (existing != null) {
            existing.timeZone = tz
            return existing
        }
        if (dateFormatCache.size > 12) {
            dateFormatCache.clear()
        }
        return SimpleDateFormat(pattern, locale).also { sdf ->
            sdf.timeZone = tz
            dateFormatCache[key] = sdf
        }
    }

    private fun refreshFormattedClockAndDate() {
        val now = Date()
        val locale = Locale.getDefault()
        val tz = java.util.TimeZone.getDefault()
        val use24h = when (config.dualStatusBar.clock24HourMode) {
            "24h" -> true
            "12h" -> false
            else -> cachedIs24HourFormat
        }
        val dualClock = config.dualStatusBar.enabled && config.dualStatusBar.dualClockSide
        val showAmPm = !use24h && if (dualClock) {
            config.dualStatusBar.clockShowAmPm
        } else {
            config.usesAnyCustomClock() && config.dualStatusBar.singleRowShowAmPm
        }
        val showSec = config.dualStatusBar.clockShowSeconds
        val timeFmt = buildString {
            append(if (use24h) "HH:mm" else "h:mm")
            if (showSec) append(":ss")
            if (showAmPm) append(" a")
        }
        cachedTimeText = try {
            obtainDateFormat(timeFmt, locale, tz).format(now)
        } catch (_: Throwable) {
            if (showAmPm) "9:41 AM" else "09:41"
        }
        val datePattern = StatusBarRenderer.resolveDatePattern(
            config.dualStatusBar.clockDateFormat,
            config.dualStatusBar.clockCustomDatePattern
        )
        val cal = Calendar.getInstance(tz, locale)
        val dayKey = "${cal.get(Calendar.YEAR)}-${cal.get(Calendar.DAY_OF_YEAR)}|$datePattern|${locale.toLanguageTag()}|${tz.id}"
        if (dayKey != cachedDateDayKey) {
            cachedDateDayKey = dayKey
            cachedDateText = try {
                obtainDateFormat(datePattern, locale, tz).format(now).ifBlank {
                    obtainDateFormat("EEE, MMM d", locale, tz).format(now)
                }
            } catch (_: Throwable) {
                try {
                    obtainDateFormat("EEE, MMM d", locale, tz).format(now)
                } catch (_: Throwable) {
                    "Mon, Nov 23"
                }
            }
        }
    }

    private fun resolveDefaultLauncherPackage(): String? {
        return try {
            val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.resolveActivity(
                    homeIntent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
            }
            resolved?.activityInfo?.packageName?.trim()?.ifBlank { null }
        } catch (_: Throwable) {
            null
        }
    }

    private fun isHomeScreenPackage(pkg: String?): Boolean {
        val candidate = pkg?.trim()?.ifBlank { null } ?: return false
        if (cachedDefaultLauncherPkg != null && candidate.equals(cachedDefaultLauncherPkg, ignoreCase = true)) {
            return true
        }
        val lower = candidate.lowercase(Locale.US)
        if (lower == "com.sec.android.app.launcher" ||
            lower == "com.google.android.apps.nexuslauncher" ||
            lower == "com.teslacoilsw.launcher" ||
            lower == "app.lawnchair" ||
            lower == "ch.deletescape.lawnchair" ||
            lower == "com.niagara.launcher" ||
            lower == "bitpit.launcher" ||
            lower == "com.microsoft.launcher" ||
            lower == "com.nothing.launcher" ||
            lower == "com.oneplus.launcher" ||
            lower == "com.miui.home" ||
            lower == "com.oppo.launcher" ||
            lower == "com.huawei.android.launcher" ||
            lower == "com.asus.launcher" ||
            lower == "com.motorola.launcher3" ||
            lower == "com.android.launcher3"
        ) {
            return true
        }
        return lower.endsWith(".launcher") || lower.endsWith(".home")
    }

    private fun computeAverageWallpaperColor(colors: WallpaperColors?): Int? {
        if (colors == null) return null
        val p = colors.primaryColor.toArgb()
        val s = colors.secondaryColor?.toArgb()
        val t = colors.tertiaryColor?.toArgb()
        var wr = Color.red(p) * 0.65f
        var wg = Color.green(p) * 0.65f
        var wb = Color.blue(p) * 0.65f
        var total = 0.65f
        if (s != null) {
            wr += Color.red(s) * 0.25f
            wg += Color.green(s) * 0.25f
            wb += Color.blue(s) * 0.25f
            total += 0.25f
        }
        if (t != null) {
            wr += Color.red(t) * 0.10f
            wg += Color.green(t) * 0.10f
            wb += Color.blue(t) * 0.10f
            total += 0.10f
        }
        return Color.rgb(
            (wr / total).toInt().coerceIn(0, 255),
            (wg / total).toInt().coerceIn(0, 255),
            (wb / total).toInt().coerceIn(0, 255)
        )
    }

    private fun inferWallpaperIsDark(colors: WallpaperColors?): Boolean? {
        if (colors == null) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return (colors.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT) == 0
        }
        val p = colors.primaryColor.toArgb()
        val lum = (0.299 * Color.red(p) + 0.587 * Color.green(p) + 0.114 * Color.blue(p)) / 255.0
        return lum < 0.56
    }

    private fun refreshWallpaperBackdropState(notifyIfChanged: Boolean) {
        val samsungHomeNeedDarkIcons = try {
            Settings.System.getInt(contentResolver, "need_dark_statusbar", -1)
        } catch (_: Throwable) {
            -1
        }
        val samsungLockNeedDarkIcons = try {
            Settings.System.getInt(contentResolver, "white_lockscreen_statusbar", -1)
        } catch (_: Throwable) {
            -1
        }
        val homeColors = try {
            wallpaperManager?.getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
        } catch (_: Throwable) {
            null
        }
        val lockColors = try {
            wallpaperManager?.getWallpaperColors(WallpaperManager.FLAG_LOCK)
        } catch (_: Throwable) {
            null
        } ?: homeColors

        val nextHomeDark = when (samsungHomeNeedDarkIcons) {
            1 -> false
            0 -> true
            else -> inferWallpaperIsDark(homeColors)
        }
        val nextLockDark = when (samsungLockNeedDarkIcons) {
            1 -> false
            0 -> true
            else -> inferWallpaperIsDark(lockColors) ?: nextHomeDark
        }

        val prevHome = homeWallpaperDark
        val prevLock = lockWallpaperDark
        homeWallpaperDark = nextHomeDark
        lockWallpaperDark = nextLockDark
        OverlayRenderBus.setHomeWallpaperAvgColor(computeAverageWallpaperColor(homeColors))

        if (notifyIfChanged && (prevHome != nextHomeDark || prevLock != nextLockDark)) {
            rebuildCachedSimState()
            publishRenderState(layoutChanged = false)
            if (::overlayView.isInitialized) {
                overlayView.invalidate()
            }
            logoOverlayView?.invalidate()
        }
    }

    private fun registerWallpaperContrastListeners() {
        val wpListener = WallpaperManager.OnColorsChangedListener { _, _ ->
            mainHandler.post {
                refreshWallpaperBackdropState(notifyIfChanged = true)
            }
        }
        try {
            wallpaperManager?.addOnColorsChangedListener(wpListener, mainHandler)
            wallpaperColorsListener = wpListener
        } catch (_: Throwable) {
        }
        val contrastObs = object : android.database.ContentObserver(mainHandler) {
            override fun onChange(selfChange: Boolean) {
                refreshWallpaperBackdropState(notifyIfChanged = true)
            }
        }
        try {
            contentResolver.registerContentObserver(
                Settings.System.getUriFor("need_dark_statusbar"),
                false,
                contrastObs
            )
            contentResolver.registerContentObserver(
                Settings.System.getUriFor("white_lockscreen_statusbar"),
                false,
                contrastObs
            )
            wallpaperContrastObserver = contrastObs
        } catch (_: Throwable) {
        }
    }

    private fun resolvePerAppContrastOverride(): String? {
        if (lockScreenActive || QuickSettingsOverlayService.isShadeExpanded) return null
        val fgPkg = OverlayRenderBus.foregroundAppPackage ?: return null
        val overrides = config.overlayBehavior.perAppContrastOverrides
        if (overrides.isEmpty()) return null
        overrides[fgPkg]?.let { return it }
        return overrides.entries.firstOrNull { it.key.equals(fgPkg, ignoreCase = true) }?.value
    }

    private fun resolveDarkBackdrop(): Boolean {
        when (resolvePerAppContrastOverride()) {
            "light" -> return true
            "dark" -> return false
        }
        val bd = config.statusBarBackdrop
        if (bd.enabled && bd.forceLightIcons && bd.opacity >= 50 &&
            config.overlayBehavior.adaptiveContrastMode != "force_dark_icons"
        ) {
            return bd.isResolvedColorDark(this)
        }
        val nightMode = (resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        return when (config.overlayBehavior.adaptiveContrastMode) {
            "force_light_icons" -> true
            "force_dark_icons" -> false
            "system_theme" -> nightMode || config.colorMode == "custom"
            else -> when {
                lockScreenActive -> lockWallpaperDark ?: homeWallpaperDark ?: (nightMode || config.colorMode == "custom")
                OverlayRenderBus.lightStatusBarApp != null -> OverlayRenderBus.lightStatusBarApp == false
                isHomeScreenPackage(OverlayRenderBus.foregroundAppPackage) ->
                    homeWallpaperDark ?: (nightMode || config.colorMode == "custom")
                else -> nightMode || config.colorMode == "custom"
            }
        }
    }

    private fun rebuildCachedSimState(): SimulationState {
        val activeNetworkType = if (config.networkBadgeType.equals("Auto", ignoreCase = true)) {
            if (airplaneMode || (!cellularConnected && !wifiConnected)) {
                "None"
            } else {
                detectedNetworkType
            }
        } else {
            config.networkBadgeType
        }
        val weatherSnap = LiveWeatherRepository.current
        cachedSimState = SimulationState(
            timeText = cachedTimeText,
            dateText = cachedDateText,
            signalLevel = if (airplaneMode) 0 else signalLevel,
            networkType = activeNetworkType,
            wifiEnabled = wifiConnected,
            wifiLevel = wifiLevel,
            wifiStandard = wifiStandard,
            batteryLevel = batteryPct,
            isCharging = isCharging,
            batteryTemperatureC = batteryTemperatureC,
            chargingWatts = chargingWatts,
            darkBackdrop = resolveDarkBackdrop(),
            volumeMode = volumeMode,
            vpnActive = vpnActive,
            bluetoothConnected = bluetoothConnected,
            bluetoothBatteryLevel = bluetoothBatteryLevel,
            alarmActive = alarmActive,
            dndActive = dndActive,
            nfcActive = nfcActive,
            airplaneMode = airplaneMode,
            hotspotActive = hotspotActive,
            isPowerSaving = isPowerSaving,
            autoRotateEnabled = autoRotateEnabled,
            dualSim = dualSim,
            sim2Level = sim2Level,
            netSpeedKbps = netSpeedKbps,
            netSpeedDownKbps = netSpeedDownKbps,
            netSpeedUpKbps = netSpeedUpKbps,
            hasActiveNetwork = hasActiveNetwork && (!airplaneMode || wifiConnected),
            speedIdle = speedIdleSuppressed,
            speedAlpha = speedDisplayAlpha,
            showNotifications = false,
            weatherCondition = weatherSnap.condition,
            weatherTempC = weatherSnap.tempC
        )
        return cachedSimState
    }

    private fun measureOverlayWidth(): Int =
        StatusBarRenderer.measureWidthPx(
            density = resources.displayMetrics.density,
            config = config,
            sim = cachedSimState
        )

    private fun resolveOverlayHeightPx(): Int =
        StatusBarRenderer.measureHeightPx(
            density = resources.displayMetrics.density,
            config = config,
            baseStatusBarHeightPx = resolveStatusBarHeightPx()
        )

    private fun applyWindowLayout() {
        if (!::windowParams.isInitialized) return
        val nextW = measureOverlayWidth()
        val nextH = resolveOverlayHeightPx()
        val nextX = dp(config.overlayOffsetX) + burnInOffsetXPx
        val nextY = dp(config.overlayOffsetY) + burnInOffsetYPx
        if (windowParams.width == nextW &&
            windowParams.height == nextH &&
            windowParams.x == nextX &&
            windowParams.y == nextY
        ) {
            return
        }
        windowParams.width = nextW
        windowParams.height = nextH
        windowParams.x = nextX
        windowParams.y = nextY
        if (!overlayAttached) return
        try {
            windowManager.updateViewLayout(overlayView, windowParams)
        } catch (_: Throwable) {
        }
    }

    private fun syncNativeNowBarYield(immediate: Boolean = false) {
        val rawShouldYield = config.shouldYieldLeftToNativeNowBar(
            hasLiveActivity = StatusCraftNotificationListener.hasNativeNowBarActivity,
            hasScreenRecording = StatusCraftNotificationListener.hasActiveScreenRecording,
            hasScreenRecordingPill = StatusCraftNotificationListener.hasScreenRecordingPill
        )
        if (rawShouldYield) {
            yieldExitRunnable?.let { mainHandler.removeCallbacks(it) }
            yieldExitRunnable = null
            if (!yieldedToNativeNowBar) {
                yieldedToNativeNowBar = true
                _yieldingToNativeNowBarFlow.value = true
                syncLeftLogoOverlay()
                syncLivePillTicker()
            }
            syncShizukuDisableFlagsForCurrentState()
            return
        }

        if (!yieldedToNativeNowBar) {
            if (immediate) {
                syncShizukuDisableFlagsForCurrentState()
            }
            return
        }

        val applyExit = Runnable {
            yieldExitRunnable = null
            val stillShouldYield = config.shouldYieldLeftToNativeNowBar(
                hasLiveActivity = StatusCraftNotificationListener.hasNativeNowBarActivity,
                hasScreenRecording = StatusCraftNotificationListener.hasActiveScreenRecording,
                hasScreenRecordingPill = StatusCraftNotificationListener.hasScreenRecordingPill
            )
            if (stillShouldYield) return@Runnable
            yieldedToNativeNowBar = false
            _yieldingToNativeNowBarFlow.value = false
            syncShizukuDisableFlagsForCurrentState()
            syncLeftLogoOverlay()
            syncLivePillTicker()
            logoOverlayView?.invalidate()
        }

        yieldExitRunnable?.let { mainHandler.removeCallbacks(it) }
        if (immediate) {
            yieldExitRunnable = null
            applyExit.run()
        } else {
            yieldExitRunnable = applyExit
            mainHandler.postDelayed(applyExit, NOW_BAR_YIELD_EXIT_DELAY_MS)
        }
    }

    private fun buildShizukuFullSyncSignature(cfg: StatusBarConfig): String {
        return buildString {
            append("auto=").append(if (cfg.autoHideStockIcons) 1 else 0)
            append("|bl=").append(cfg.effectiveBlacklistString())
            append("|clk=").append(if (cfg.shouldHideStockClock()) 1 else 0)
            append("|notifs=").append(if (cfg.shouldReplaceStockNotifications()) 1 else 0)
            append("|batPct=").append(if (cfg.shouldHideStockBatteryPercentInQs()) 1 else 0)
            append("|px=").append(if (cfg.quickSettings.pixelCompat) 1 else 0)
        }
    }

    private fun syncShizukuFullConfigIfChanged(): Boolean {
        val signature = buildShizukuFullSyncSignature(config)
        if (signature == lastSentShizukuFullSyncSignature) return false
        lastSentShizukuFullSyncSignature = signature
        val bridge = shizukuBridge ?: return false
        if (!bridge.hasShizukuPermission()) return false
        if (config.autoHideStockIcons) {
            val hideClock = config.shouldHideStockClock() && !yieldedToNativeNowBar
            val hideNotifs = config.shouldReplaceStockNotifications() && !yieldedToNativeNowBar
            lastSentDisableSignature = "sys=1|clk=${if (hideClock) 1 else 0}|notifs=${if (hideNotifs) 1 else 0}"
            bridge.hideReplacedStockIcons(
                packageName = packageName,
                blacklist = config.effectiveBlacklistString(),
                hideClock = hideClock,
                replaceStockNotifications = hideNotifs,
                hideStockBatteryPercent = config.shouldHideStockBatteryPercentInQs(),
                includePixelBatteryKey = config.quickSettings.pixelCompat
            ) { }
        } else {
            lastSentDisableSignature = null
            bridge.restoreStockStatusBar { }
        }
        return true
    }

    private fun syncShizukuDisableFlagsForCurrentState(force: Boolean = false) {
        if (!config.autoHideStockIcons) {
            lastSentDisableSignature = null
            return
        }
        val bridge = shizukuBridge ?: return
        if (!bridge.hasShizukuPermission()) return
        val hideClock = config.shouldHideStockClock() && !yieldedToNativeNowBar
        val hideNotifs = config.shouldReplaceStockNotifications() && !yieldedToNativeNowBar
        val signature = "sys=1|clk=${if (hideClock) 1 else 0}|notifs=${if (hideNotifs) 1 else 0}"
        if (!force && signature == lastSentDisableSignature) return
        lastSentDisableSignature = signature
        bridge.syncStatusBarDisableFlags(
            hideSystemIcons = true,
            hideClock = hideClock,
            hideNotifications = hideNotifs
        )
    }

    private fun syncLeftLogoOverlay() {
        syncCenterClockOverlay()
        if (yieldedToNativeNowBar) {
            logoOverlayView?.let { v ->
                try {
                    windowManager.removeView(v)
                } catch (_: Throwable) {
                }
            }
            logoOverlayView = null
            logoWindowParams = null
            OverlayRenderBus.setLivePillHitbox(null)
            detachLivePillHitbox()
            return
        }

        val activeCfg = if (lockScreenActive) config.resolveForLockScreen() else config
        val dualClockActive = activeCfg.usesDualLeftClock()
        val clockOnLeft = activeCfg.isClockOnLeft()
        val hideAllAlerts = activeCfg.dualStatusBar.hideAllNotificationIcons
        val singleRowCustomClock = activeCfg.usesSingleRowCustomClock()
        val singleRowNotifsActive = !dualClockActive && !hideAllAlerts && activeCfg.dualStatusBar.customNotificationIcons
        val leftLogoOnly = !dualClockActive && !singleRowCustomClock && activeCfg.customLogo.enabled && activeCfg.customLogo.isLeftSide()
        val leftWeatherOnly = !dualClockActive && !singleRowCustomClock && activeCfg.weatherBadge.enabled && activeCfg.weatherBadge.isLeftSide()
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
            activeCfg.usesStatusCraftLivePill()
        ) {
            StatusCraftNotificationListener.activeLivePill
        } else {
            null
        }
        val singleRowHasNotifContent = liveNotifCount > 0 || livePill != null ||
            (activeCfg.customLogo.enabled && activeCfg.customLogo.isLeftSide() && (!clockOnLeft || activeCfg.customLogo.position != "left_of_clock")) ||
            (activeCfg.weatherBadge.enabled && activeCfg.weatherBadge.isLeftSide() && (!clockOnLeft || activeCfg.weatherBadge.position != "left_of_clock"))
        val hasLeftClusterContent = !shouldHideOverlayByContext() && (
            dualClockActive ||
                singleRowCustomClock ||
                (singleRowNotifsActive && (singleRowHasNotifContent || leftLogoOnly || leftWeatherOnly)) ||
                (!singleRowNotifsActive && (livePill != null || leftLogoOnly || leftWeatherOnly))
        )
        val delegatedLeftToAccessibility = isDelegatedToLockScreenAccessibility()
        val shouldShowLeftOverlay = hasLeftClusterContent && !delegatedLeftToAccessibility
        if (!shouldShowLeftOverlay) {
            logoOverlayView?.let { v ->
                try {
                    windowManager.removeView(v)
                } catch (_: Throwable) {
                }
            }
            logoOverlayView = null
            logoWindowParams = null
            if (hasLeftClusterContent && delegatedLeftToAccessibility && !lockScreenActive) {
                val simNow = cachedSimState
                val hPx = StatusBarRenderer.measureLeftClusterHeightPx(
                    density = resources.displayMetrics.density,
                    config = activeCfg,
                    baseStatusBarHeightPx = resolveStatusBarHeightPx()
                )
                val xPx = (dp(
                    when {
                        dualClockActive || singleRowCustomClock || !clockOnLeft -> activeCfg.dualStatusBar.clockOffsetX.coerceIn(0, 40)
                        leftWeatherOnly && activeCfg.weatherBadge.position == "left_of_clock" && !singleRowHasNotifContent -> 10
                        (singleRowNotifsActive || livePill != null) && singleRowHasNotifContent ->
                            activeCfg.dualStatusBar.singleRowNotifOffsetX.coerceIn(28, 120)
                        (activeCfg.customLogo.enabled && activeCfg.customLogo.isLeftSide() && activeCfg.customLogo.position != "left_of_clock") ||
                            (leftWeatherOnly && activeCfg.weatherBadge.position != "left_of_clock") ->
                            activeCfg.dualStatusBar.singleRowNotifOffsetX.coerceIn(28, 120)
                        else -> 10
                    }
                ) + burnInOffsetXPx).coerceAtLeast(0)
                val yPx = if (dualClockActive) {
                    dp(activeCfg.clockOverlayOffsetY + activeCfg.dualStatusBar.clockOffsetY.coerceIn(-12, 12)) + burnInOffsetYPx
                } else {
                    val stockCenterY = resolveStockClockCenterYPx()
                    Math.round(stockCenterY - hPx / 2f) +
                        dp(activeCfg.clockOverlayOffsetY + activeCfg.dualStatusBar.singleRowNotifOffsetY.coerceIn(-16, 16)) +
                        burnInOffsetYPx
                }
                val maxLeftWPx = resolveLeftClusterMaxWidthPx(xPx)
                syncLivePillHitbox(xPx, yPx, hPx, livePill, simNow, liveNotifCount, liveNotifOverflow, maxLeftWPx)
            } else {
                OverlayRenderBus.setLivePillHitbox(null)
                detachLivePillHitbox()
            }
            return
        }

        val simNow = cachedSimState
        val xPx = (dp(
            when {
                dualClockActive || singleRowCustomClock || !clockOnLeft -> activeCfg.dualStatusBar.clockOffsetX.coerceIn(0, 40)
                leftWeatherOnly && activeCfg.weatherBadge.position == "left_of_clock" && !singleRowHasNotifContent -> 10
                (singleRowNotifsActive || livePill != null) && singleRowHasNotifContent ->
                    activeCfg.dualStatusBar.singleRowNotifOffsetX.coerceIn(28, 120)
                (activeCfg.customLogo.enabled && activeCfg.customLogo.isLeftSide() && activeCfg.customLogo.position != "left_of_clock") ||
                    (leftWeatherOnly && activeCfg.weatherBadge.position != "left_of_clock") ->
                    activeCfg.dualStatusBar.singleRowNotifOffsetX.coerceIn(28, 120)
                else -> 10
            }
        ) + burnInOffsetXPx).coerceAtLeast(0)
        val maxLeftWPx = resolveLeftClusterMaxWidthPx(xPx)
        val wPx = StatusBarRenderer.measureLeftClusterWidthPx(
            density = resources.displayMetrics.density,
            config = activeCfg,
            sim = simNow,
            liveNotificationCount = liveNotifCount,
            liveNotificationOverflow = liveNotifOverflow,
            liveNotificationPill = livePill,
            maxWidthPx = maxLeftWPx
        )
        val hPx = StatusBarRenderer.measureLeftClusterHeightPx(
            density = resources.displayMetrics.density,
            config = activeCfg,
            baseStatusBarHeightPx = resolveStatusBarHeightPx()
        )
        val yPx = if (dualClockActive) {
            dp(activeCfg.clockOverlayOffsetY + activeCfg.dualStatusBar.clockOffsetY.coerceIn(-12, 12)) + burnInOffsetYPx
        } else {
            val stockCenterY = resolveStockClockCenterYPx()
            Math.round(stockCenterY - hPx / 2f) +
                dp(activeCfg.clockOverlayOffsetY + activeCfg.dualStatusBar.singleRowNotifOffsetY.coerceIn(-16, 16)) +
                burnInOffsetYPx
        }

        if (logoOverlayView == null) {
            val view = CustomLogoOverlayView(this)
            val lp = WindowManager.LayoutParams(
                wPx,
                hPx,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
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
                logoOverlayView = view
                logoWindowParams = lp
            } catch (_: Throwable) {
            }
        } else {
            val lp = logoWindowParams ?: return
            if (lp.width != wPx || lp.height != hPx || lp.x != xPx || lp.y != yPx) {
                lp.width = wPx
                lp.height = hPx
                lp.x = xPx
                lp.y = yPx
                try {
                    windowManager.updateViewLayout(logoOverlayView, lp)
                } catch (_: Throwable) {
                }
            }
            logoOverlayView?.postInvalidate()
        }

        syncLivePillHitbox(xPx, yPx, hPx, livePill, simNow, liveNotifCount, liveNotifOverflow, maxLeftWPx)
    }

    private fun syncCenterClockOverlay() {
        val activeCfg = if (lockScreenActive) config.resolveForLockScreen() else config
        val hasCenterClock = !shouldHideOverlayByContext() && activeCfg.isClockCentered()
        val delegatedToAccessibility = isDelegatedToLockScreenAccessibility()
        val shouldShowCenter = hasCenterClock && !delegatedToAccessibility
        if (!shouldShowCenter) {
            detachCenterClockOverlay()
            return
        }
        val simNow = cachedSimState
        val wPx = StatusBarRenderer.measureCenterClockWidthPx(
            density = resources.displayMetrics.density,
            config = activeCfg,
            sim = simNow
        )
        val hPx = StatusBarRenderer.measureCenterClockHeightPx(
            density = resources.displayMetrics.density,
            config = activeCfg,
            baseStatusBarHeightPx = resolveStatusBarHeightPx()
        )
        val xPx = dp(activeCfg.dualStatusBar.clockCenterOffsetX.coerceIn(-90, 90)) + burnInOffsetXPx
        val isDualCenter = activeCfg.dualStatusBar.enabled && activeCfg.dualStatusBar.dualClockSide
        val yPx = if (isDualCenter) {
            dp(activeCfg.clockOverlayOffsetY + activeCfg.dualStatusBar.clockOffsetY.coerceIn(-12, 12)) + burnInOffsetYPx
        } else {
            val stockCenterY = resolveStockClockCenterYPx()
            Math.round(stockCenterY - hPx / 2f) +
                dp(activeCfg.clockOverlayOffsetY + activeCfg.dualStatusBar.singleRowNotifOffsetY.coerceIn(-16, 16)) +
                burnInOffsetYPx
        }
        val targetAlpha = if (lockScreenActive) config.lockScreenAlpha() else 1f
        if (centerClockOverlayView == null) {
            val view = CenterClockOverlayView(this).apply { alpha = targetAlpha }
            val lp = WindowManager.LayoutParams(
                wPx,
                hPx,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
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
                centerClockOverlayView = view
                centerClockWindowParams = lp
            } catch (_: Throwable) {
            }
        } else {
            centerClockOverlayView?.alpha = targetAlpha
            val lp = centerClockWindowParams ?: return
            if (lp.width != wPx || lp.height != hPx || lp.x != xPx || lp.y != yPx) {
                lp.width = wPx
                lp.height = hPx
                lp.x = xPx
                lp.y = yPx
                try {
                    windowManager.updateViewLayout(centerClockOverlayView, lp)
                } catch (_: Throwable) {
                }
            }
            centerClockOverlayView?.postInvalidate()
        }
    }

    private fun detachCenterClockOverlay() {
        centerClockOverlayView?.let { v ->
            try {
                windowManager.removeView(v)
            } catch (_: Throwable) {
            }
        }
        centerClockOverlayView = null
        centerClockWindowParams = null
    }

    private fun syncLivePillHitbox(
        leftClusterXPx: Int,
        leftClusterYPx: Int,
        leftClusterHPx: Int,
        livePill: LiveNotificationPill?,
        simNow: SimulationState,
        liveNotificationCount: Int = 0,
        liveNotificationOverflow: Int = 0,
        maxLeftClusterWidthPx: Int = 0
    ) {
        val pillBounds = if (!shouldHideOverlayByContext() &&
            (StatusCraftNotificationListener.isConnected || StatusCraftNotificationListener.hasActiveAutomationPill) &&
            livePill != null
        ) {
            StatusBarRenderer.measureLivePillBoundsInLeftCluster(
                height = leftClusterHPx.toFloat(),
                density = resources.displayMetrics.density,
                config = config,
                liveNotificationPill = livePill,
                sim = simNow,
                liveNotificationCount = liveNotificationCount,
                liveNotificationOverflow = liveNotificationOverflow,
                maxWidthPx = maxLeftClusterWidthPx
            )
        } else {
            null
        }

        if (pillBounds == null) {
            OverlayRenderBus.setLivePillHitbox(null)
            detachLivePillHitbox()
            return
        }

        val padX = dp(6)
        val padY = dp(6)
        val rawTop = leftClusterYPx + pillBounds.top.toInt() - padY
        val hitX = (leftClusterXPx + pillBounds.left.toInt() - padX).coerceAtLeast(0)
        val hitY = if (rawTop <= dp(18)) 0 else rawTop
        val hitBottom = leftClusterYPx + pillBounds.bottom.toInt() + padY
        val hitW = (pillBounds.width().toInt() + padX * 2).coerceAtLeast(dp(38))
        val hitH = maxOf(hitBottom - hitY, resolveStatusBarHeightPx()).coerceAtLeast(dp(32))

        // Always publish the screen-space pill rect so QuickSettingsOverlayService can host
        // the clickable hitbox at TYPE_ACCESSIBILITY_OVERLAY Z-order (above SystemUI's status bar).
        OverlayRenderBus.setLivePillHitbox(
            OverlayRenderBus.LivePillHitboxRect(hitX, hitY, hitW, hitH)
        )

        if (QuickSettingsOverlayService.isActive) {
            detachLivePillHitbox()
            return
        }

        if (pillHitboxView == null) {
            val view = LivePillTouchView(this)
            val lp = WindowManager.LayoutParams(
                hitW,
                hitH,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = hitX
                y = hitY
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
            if (lp.width != hitW || lp.height != hitH || lp.x != hitX || lp.y != hitY) {
                lp.width = hitW
                lp.height = hitH
                lp.x = hitX
                lp.y = hitY
                try {
                    windowManager.updateViewLayout(pillHitboxView, lp)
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

    private fun handleToggleFallbackLiveActivityCard() {
        if (fallbackLiveCardView != null && !fallbackLiveCardDismissing) {
            dismissFallbackLiveActivityCard(animated = true)
            return
        }
        val sinceOutsideDismiss = SystemClock.elapsedRealtime() - lastFallbackLiveCardOutsideDismissElapsedMs
        if (lastFallbackLiveCardOutsideDismissElapsedMs > 0L && sinceOutsideDismiss in 0L..380L) {
            lastFallbackLiveCardOutsideDismissElapsedMs = 0L
            return
        }
        if (shouldHideOverlayByContext()) return
        val pill = StatusCraftNotificationListener.activeLivePill ?: return
        showFallbackLiveActivityCard(pill, config.mediaPlayer)
    }

    private fun showFallbackLiveActivityCard(pill: LiveNotificationPill, mp: MediaPlayerConfig) {
        detachFallbackDynamicIslandAlertImmediate()
        detachFallbackDynamicIslandLivePillImmediate()
        detachFallbackLiveActivityCardImmediate()
        fallbackLiveCardDismissing = false
        lastFallbackLiveCardOutsideDismissElapsedMs = 0L

        val displayW = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.currentWindowMetrics.bounds.width()
        } else {
            resources.displayMetrics.widthPixels
        }
        val cardW = (displayW - dp(24)).coerceIn(dp(276), dp(396))
        val topMargin = resolveStatusBarHeightPx() + dp(8)

        val card = FloatingLivePillCardView(
            context = this,
            onDismissRequested = { fromOutsideTouch ->
                if (fromOutsideTouch) {
                    lastFallbackLiveCardOutsideDismissElapsedMs = SystemClock.elapsedRealtime()
                }
                dismissFallbackLiveActivityCard(animated = true)
            },
            onOpenAppRequested = {
                dismissFallbackLiveActivityCard(animated = false)
                val opened = StatusCraftNotificationListener.openActiveLivePill(this)
                if (!opened) {
                    QuickSettingsOverlayService.expandNotificationsShade()
                }
            },
            onActionClicked = { pillKey, actionIndex, action ->
                scheduleFallbackLiveCardAutoDismiss(config.mediaPlayer)
                StatusCraftNotificationListener.triggerLivePillAction(
                    context = this,
                    action = action,
                    pillKey = pillKey,
                    actionIndex = actionIndex
                )
            },
            onCycleActivity = { next ->
                scheduleFallbackLiveCardAutoDismiss(config.mediaPlayer)
                StatusCraftNotificationListener.cycleActiveLivePill(next = next)
            },
            onUserInteraction = {
                scheduleFallbackLiveCardAutoDismiss(config.mediaPlayer)
            },
            onSwipeDismissStarted = {
                mainHandler.removeCallbacks(fallbackLiveCardChronoTicker)
                mainHandler.removeCallbacks(fallbackLiveCardAutoDismissRunnable)
                fallbackLiveCardDismissing = true
            },
            onSwipeDismissSports = { dismissedPill ->
                detachFallbackLiveActivityCardImmediate()
                StatusCraftNotificationListener.dismissLiveSportsPill(dismissedPill)
                syncFallbackDynamicIslandLivePill()
            }
        )
        card.bindPill(
            pill,
            mp,
            oneUi95Style = config.dynamicIsland.compactLiveStyle == "oneui95_now_island"
        )

        val shownViaBlurDialog = try {
            val dialog = FloatingGlassOverlayDialog(
                serviceContext = this,
                cardView = card,
                windowType = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                cardWidthPx = cardW,
                topMarginPx = topMargin,
                onOutsideTouch = {
                    lastFallbackLiveCardOutsideDismissElapsedMs = SystemClock.elapsedRealtime()
                    dismissFallbackLiveActivityCard(animated = true)
                }
            )
            dialog.show()
            fallbackLiveCardDialog = dialog
            fallbackLiveCardView = card
            fallbackLiveCardParams = dialog.window?.attributes
            true
        } catch (_: Throwable) {
            fallbackLiveCardDialog = null
            (card.parent as? ViewGroup)?.removeView(card)
            card.resetBlurWindowHost()
            false
        }

        if (!shownViaBlurDialog) {
            val lp = WindowManager.LayoutParams(
                cardW,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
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
                fallbackLiveCardView = card
                fallbackLiveCardParams = lp
            } catch (_: Throwable) {
                fallbackLiveCardView = null
                fallbackLiveCardParams = null
                return
            }
        }

        card.playEnterAnimation(fromDynamicIsland = config.usesDynamicIslandLiveActivities())
        syncFallbackLiveCardChronoTicker(pill)
        scheduleFallbackLiveCardAutoDismiss(mp)
    }

    private fun syncFallbackLiveCardChronoTicker(pill: LiveNotificationPill?) {
        mainHandler.removeCallbacks(fallbackLiveCardChronoTicker)
        if (fallbackLiveCardView != null && pill != null && pill.chronometerBaseMs > 0L) {
            mainHandler.postDelayed(fallbackLiveCardChronoTicker, 1000L)
        }
    }

    private fun scheduleFallbackLiveCardAutoDismiss(mp: MediaPlayerConfig) {
        mainHandler.removeCallbacks(fallbackLiveCardAutoDismissRunnable)
        val secs = mp.autoDismissSec.coerceIn(0, 30)
        val resolvedSecs = if (secs > 0) secs else 10
        if (fallbackLiveCardView != null) {
            mainHandler.postDelayed(fallbackLiveCardAutoDismissRunnable, resolvedSecs * 1000L)
        }
    }

    private fun dismissFallbackLiveActivityCard(animated: Boolean) {
        val card = fallbackLiveCardView ?: return
        mainHandler.removeCallbacks(fallbackLiveCardChronoTicker)
        mainHandler.removeCallbacks(fallbackLiveCardAutoDismissRunnable)
        if (!animated || fallbackLiveCardDismissing) {
            detachFallbackLiveActivityCardImmediate()
            syncFallbackDynamicIslandLivePill()
            return
        }
        fallbackLiveCardDismissing = true
        card.playExitAnimation(fromDynamicIsland = config.usesDynamicIslandLiveActivities()) {
            detachFallbackLiveActivityCardImmediate()
            syncFallbackDynamicIslandLivePill()
        }
    }

    private fun detachFallbackLiveActivityCardImmediate() {
        mainHandler.removeCallbacks(fallbackLiveCardChronoTicker)
        mainHandler.removeCallbacks(fallbackLiveCardAutoDismissRunnable)
        fallbackLiveCardDismissing = false
        val dlg = fallbackLiveCardDialog
        fallbackLiveCardDialog = null
        if (dlg != null) {
            try {
                dlg.window?.decorView?.animate()?.cancel()
                fallbackLiveCardView?.cancelAllAnimations()
                dlg.dismiss()
            } catch (_: Throwable) {
            }
        } else {
            fallbackLiveCardView?.let { v ->
                try {
                    v.cancelAllAnimations()
                    windowManager.removeView(v)
                } catch (_: Throwable) {
                }
            }
        }
        fallbackLiveCardView = null
        fallbackLiveCardParams = null
    }

    private fun ensureDisplayInfoListenerRegistered() {
        if (displayInfoCallback != null) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val displayCb = object : TelephonyCallback(), TelephonyCallback.DisplayInfoListener {
            override fun onDisplayInfoChanged(displayInfo: TelephonyDisplayInfo) {
                val nextBadge = resolveDisplayNetworkBadge(displayInfo)
                hasDisplayInfoBadge = true
                if (nextBadge != detectedNetworkType) {
                    detectedNetworkType = nextBadge
                    if (!screenOn || serviceDestroyed) {
                        pendingScreenOnRefresh = true
                        return
                    }
                    rebuildCachedSimState()
                    applyWindowLayout()
                    publishRenderState(layoutChanged = true)
                    overlayView.invalidate()
                }
            }
        }
        displayInfoCallback = displayCb
        try {
            telephonyManager?.registerTelephonyCallback(mainExecutor, displayCb)
        } catch (_: Throwable) {
            displayInfoCallback = null
        }
    }

    private fun refreshActiveConnectionState() {
        val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        val activeCaps = try {
            cm.getNetworkCapabilities(cm.activeNetwork)
        } catch (_: Throwable) {
            null
        }
        val hasWifi = activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val hasCellular = activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
        val hasEthernet = activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
        val nextHasActiveNetwork = (hasWifi || hasCellular || hasEthernet) && (!airplaneMode || hasWifi || hasEthernet)
        var nextWifiLevel = wifiLevel
        var nextWifiStandard = ""
        if (hasWifi && activeCaps != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rssi = activeCaps.signalStrength
            if (rssi != NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED) {
                nextWifiLevel = when {
                    rssi >= -55 -> 4
                    rssi >= -67 -> 3
                    rssi >= -78 -> 2
                    else -> 1
                }
            }
            val capWifiInfo = activeCaps.transportInfo as? WifiInfo
            nextWifiStandard = resolveWifiStandardBadge(capWifiInfo)
            if (nextWifiStandard.isEmpty()) {
                nextWifiStandard = try {
                    val wm = applicationContext.getSystemService(WIFI_SERVICE) as? WifiManager
                    @Suppress("DEPRECATION")
                    resolveWifiStandardBadge(wm?.connectionInfo)
                } catch (_: Throwable) {
                    ""
                }
            }
        }

        ensureDisplayInfoListenerRegistered()

        var nextBadge = detectedNetworkType
        if (!hasDisplayInfoBadge &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            val rawType = try {
                telephonyManager?.dataNetworkType ?: TelephonyManager.NETWORK_TYPE_UNKNOWN
            } catch (_: Throwable) {
                TelephonyManager.NETWORK_TYPE_UNKNOWN
            }
            val resolved = resolveNetworkTypeCode(rawType)
            if (resolved != "None" || !hasCellular) {
                nextBadge = resolved
            }
        } else if (hasCellular && nextBadge == "None") {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) ==
                PackageManager.PERMISSION_GRANTED
            ) {
                val rawType = try {
                    telephonyManager?.dataNetworkType ?: TelephonyManager.NETWORK_TYPE_UNKNOWN
                } catch (_: Throwable) {
                    TelephonyManager.NETWORK_TYPE_UNKNOWN
                }
                nextBadge = resolveNetworkTypeCode(rawType)
            }
        }

        val layoutChanged = hasWifi != wifiConnected ||
            hasCellular != cellularConnected ||
            nextHasActiveNetwork != hasActiveNetwork ||
            nextWifiStandard != wifiStandard ||
            nextBadge != detectedNetworkType
        val visualChanged = layoutChanged || nextWifiLevel != wifiLevel
        wifiConnected = hasWifi
        cellularConnected = hasCellular
        hasActiveNetwork = nextHasActiveNetwork
        if (!hasActiveNetwork) {
            netSpeedKbps = 0f
            netSpeedDownKbps = 0f
            netSpeedUpKbps = 0f
            consecutiveIdleSpeedTicks = 0
            lastActiveSpeedMs = 0L
            speedIdleSuppressed = true
            speedDisplayAlpha = 0f
        }
        wifiLevel = nextWifiLevel
        wifiStandard = nextWifiStandard
        detectedNetworkType = nextBadge

        if (visualChanged) {
            mainHandler.post {
                syncSpeedTicker()
                rebuildCachedSimState()
                if (layoutChanged) applyWindowLayout()
                publishRenderState(layoutChanged = layoutChanged)
                overlayView.invalidate()
            }
        }
    }

    private fun registerSignalListeners() {
        telephonyManager = getSystemService(TELEPHONY_SERVICE) as TelephonyManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val cb = object : TelephonyCallback(), TelephonyCallback.SignalStrengthsListener {
                override fun onSignalStrengthsChanged(signalStrength: SignalStrength) {
                    val rawLvl = signalStrength.level.coerceIn(0, 4)
                    val nextLvl = if (rawLvl == 0) 0 else rawLvl + 1
                    if (nextLvl != signalLevel) {
                        signalLevel = nextLvl
                        if (!screenOn || serviceDestroyed) {
                            pendingScreenOnRefresh = true
                            return
                        }
                        rebuildCachedSimState()
                        publishRenderState(layoutChanged = false)
                        overlayView.postInvalidate()
                    }
                }
            }
            signalCallback = cb
            try {
                telephonyManager?.registerTelephonyCallback(mainExecutor, cb)
            } catch (_: Throwable) {
            }
            ensureDisplayInfoListenerRegistered()
        }

        refreshActiveConnectionState()

        val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        val netCb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (serviceDestroyed) return
                if (!screenOn) {
                    pendingScreenOnRefresh = true
                    return
                }
                refreshActiveConnectionState()
                val snap = LiveWeatherRepository.current
                if (config.weatherBadge.enabled &&
                    (!snap.hasLiveData || snap.lastError.isNotBlank())
                ) {
                    syncWeatherTicker(triggerImmediate = true)
                }
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                if (serviceDestroyed) return
                if (!screenOn) {
                    pendingScreenOnRefresh = true
                    return
                }
                refreshActiveConnectionState()
            }

            override fun onLost(network: Network) {
                if (serviceDestroyed) return
                if (!screenOn) {
                    pendingScreenOnRefresh = true
                    return
                }
                mainHandler.postDelayed({
                    if (!serviceDestroyed && screenOn) refreshActiveConnectionState()
                }, 180L)
            }
        }
        networkCallback = netCb
        try {
            cm.registerDefaultNetworkCallback(netCb, mainHandler)
        } catch (_: Throwable) {
        }

        val vpnCb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (serviceDestroyed) return
                if (!vpnActive) {
                    vpnActive = true
                    if (!screenOn) {
                        pendingScreenOnRefresh = true
                        return
                    }
                    rebuildCachedSimState()
                    applyWindowLayout()
                    publishRenderState(layoutChanged = true)
                    overlayView.invalidate()
                }
            }

            override fun onLost(network: Network) {
                if (serviceDestroyed) return
                if (vpnActive) {
                    vpnActive = false
                    if (!screenOn) {
                        pendingScreenOnRefresh = true
                        return
                    }
                    rebuildCachedSimState()
                    applyWindowLayout()
                    publishRenderState(layoutChanged = true)
                    overlayView.invalidate()
                }
            }
        }
        vpnCallback = vpnCb
        try {
            val vpnRequest = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build()
            cm.registerNetworkCallback(vpnRequest, vpnCb, mainHandler)
        } catch (_: Throwable) {
        }
    }

    private fun startForegroundNotification() {
        val channelId = "statuscraft_overlay"
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(channelId, "StatusCraft Overlay", NotificationManager.IMPORTANCE_MIN)
        )
        val notification = Notification.Builder(this, channelId)
            .setContentTitle("StatusCraft Active")
            .setContentText("Custom status bar icons running")
            .setSmallIcon(R.drawable.ic_stat_statuscraft)
            .setOngoing(true)
            .build()
        startForeground(101, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
    }

    private fun syncChargeAnimator() {
        val hideLockCharge = lockScreenActive && config.shouldHideChargingOnLockScreen()
        val hasBatteryIconAnim = !config.hideBatteryIcon && config.batteryChargingAnimation != "none"
        val hasAncientBarAnim = config.dualStatusBar.enabled && config.dualStatusBar.ancientBatteryBar
        val hasTopBarAnim = config.topBatteryBar.enabled && config.topBatteryBar.chargingAnimation
        val active = screenOn &&
            isCharging &&
            !isBatteryFull &&
            !isPowerSaving &&
            !hideLockCharge &&
            (hasBatteryIconAnim || hasAncientBarAnim || hasTopBarAnim) &&
            !shouldHideOverlayByContext()
        if (active) {
            if (!chargeAnimActive) {
                chargeAnimActive = true
                chargeAnimStartMs = SystemClock.uptimeMillis()
                mainHandler.removeCallbacks(chargeAnimRunnable)
                mainHandler.post(chargeAnimRunnable)
            }
        } else {
            chargeAnimActive = false
            mainHandler.removeCallbacks(chargeAnimRunnable)
            if (chargePhase != 0f) {
                chargePhase = 0f
                OverlayRenderBus.updateChargePhase(0f)
            }
        }
    }

    private fun resolveBackdropAutoHeightPx(): Int {
        val baseH = resolveStatusBarHeightPx()
        val overlayH = resolveOverlayHeightPx()
        val extraOffsetY = dp(maxOf(config.overlayOffsetY, config.clockOverlayOffsetY).coerceAtLeast(0))
        return maxOf(baseH, overlayH + extraOffsetY)
    }

    private fun syncBackdropOverlay() {
        val activeCfg = if (lockScreenActive) config.resolveForLockScreen() else config
        val bd = activeCfg.statusBarBackdrop
        val hasBackdrop = bd.enabled && bd.opacity > 0
        val hasTopBar = activeCfg.topBatteryBar.enabled
        val shouldShow = (hasBackdrop || hasTopBar) &&
            !shouldHideOverlayByContext() && !isDelegatedToLockScreenAccessibility()
        if (!shouldShow) {
            detachBackdropOverlay()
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
        val targetH = if (hasBackdrop && bd.heightDp in 20..72) {
            dp(bd.heightDp)
        } else {
            resolveBackdropAutoHeightPx()
        }
        val targetX = marginPx
        val targetY = if (hasBackdrop) dp(bd.offsetYDp.coerceIn(-12, 24)) else 0

        val current = backdropOverlayView
        if (current == null) {
            val view = StatusBarBackdropView(this)
            val lp = WindowManager.LayoutParams(
                targetW,
                targetH,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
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
                backdropOverlayView = view
                backdropWindowParams = lp
                reattachForegroundOverlaysAboveBackdrop()
            } catch (_: Throwable) {
            }
        } else {
            val lp = backdropWindowParams ?: return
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

    private fun detachBackdropOverlay() {
        backdropOverlayView?.let { v ->
            try {
                windowManager.removeView(v)
            } catch (_: Throwable) {
            }
        }
        backdropOverlayView = null
        backdropWindowParams = null
    }

    private fun reattachForegroundOverlaysAboveBackdrop() {
        if (overlayAttached && ::overlayView.isInitialized && ::windowParams.isInitialized) {
            try {
                windowManager.removeView(overlayView)
                windowManager.addView(overlayView, windowParams)
            } catch (_: Throwable) {
            }
        }
        val leftView = logoOverlayView
        val leftLp = logoWindowParams
        if (leftView != null && leftLp != null) {
            try {
                windowManager.removeView(leftView)
                windowManager.addView(leftView, leftLp)
            } catch (_: Throwable) {
            }
        }
        val centerView = centerClockOverlayView
        val centerLp = centerClockWindowParams
        if (centerView != null && centerLp != null) {
            try {
                windowManager.removeView(centerView)
                windowManager.addView(centerView, centerLp)
            } catch (_: Throwable) {
            }
        }
        val hitView = pillHitboxView
        val hitLp = pillHitboxParams
        if (hitView != null && hitLp != null) {
            try {
                windowManager.removeView(hitView)
                windowManager.addView(hitView, hitLp)
            } catch (_: Throwable) {
            }
        }
    }

    private fun syncOverlayHostVisibility() {
        if (!::overlayView.isInitialized || !::windowParams.isInitialized) return
        val delegatedToQs = (config.quickSettings.enabled || lockScreenActive || config.quickSettings.pixelCompat) && QuickSettingsOverlayService.isActive
        val allowedOnLock = !lockScreenActive || config.showRightClusterOnLockScreen()
        val shouldAttach = !shouldHideOverlayByContext() && allowedOnLock && !delegatedToQs
        if (shouldAttach && !overlayAttached) {
            try {
                windowManager.addView(overlayView, windowParams)
                overlayAttached = true
            } catch (_: Throwable) {
            }
        } else if (!shouldAttach && overlayAttached) {
            try {
                windowManager.removeView(overlayView)
            } catch (_: Throwable) {
            }
            overlayAttached = false
        }
        if (shouldHideOverlayByContext() && fallbackLiveCardView != null) {
            detachFallbackLiveActivityCardImmediate()
        }
        overlayView.alpha = if (lockScreenActive) config.lockScreenAlpha() else 1f
        logoOverlayView?.alpha = if (lockScreenActive) config.lockScreenAlpha() else 1f
        centerClockOverlayView?.alpha = if (lockScreenActive) config.lockScreenAlpha() else 1f
        backdropOverlayView?.alpha = if (lockScreenActive) config.lockScreenAlpha() else 1f
        syncFallbackDynamicIslandLivePill()
    }

    private fun publishRenderState(layoutChanged: Boolean) {
        OverlayRenderBus.publish(
            OverlayRenderBus.Snapshot(
                running = _runningFlow.value,
                config = config,
                sim = cachedSimState,
                chargePhase = chargePhase
            ),
            layoutChanged = layoutChanged
        )
    }

    override fun onDestroy() {
        serviceDestroyed = true
        super.onDestroy()
        _runningFlow.value = false
        _yieldingToNativeNowBarFlow.value = false
        yieldedToNativeNowBar = false
        yieldExitRunnable?.let { mainHandler.removeCallbacks(it) }
        yieldExitRunnable = null
        OverlayRenderBus.setLivePillHitbox(null)
        OverlayRenderBus.setDreamingActive(false)
        OverlayRenderBus.setAodWindowActive(false)
        OverlayRenderBus.setFlashlightActive(false)
        fallbackIslandAlertQueue.clear()
        observedAclAddresses.clear()
        observedBtBatteryByAddress.clear()
        shizukuBridge?.release()
        shizukuBridge = null
        requestTileSync()
        if (initializedSuccessfully) {
            publishRenderState(layoutChanged = true)
        }
        QuickSettingsOverlayService.removeHostListener(qsHostListener)
        OverlayRenderBus.removeProtectedListener(protectedWindowListener)
        OverlayRenderBus.removePixelWindowListener(pixelWindowListener)
        mainHandler.removeCallbacks(pixelDisableReassertRunnable)
        mainHandler.removeCallbacks(btRecheckRunnable)
        StatusCraftNotificationListener.removeListener(notifHostListener)
        LiveWeatherRepository.removeListener(weatherListener)
        stopSpeedTicker()
        stopWattageTicker()
        stopLivePillTicker()
        stopSecondsTicker()
        stopBurnInTicker()
        stopWeatherTicker()
        if (::prefs.isInitialized) {
            try {
                prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
            } catch (_: Throwable) {
            }
        }
        chargeAnimActive = false
        mainHandler.removeCallbacks(chargeAnimRunnable)
        speedFadeAnimator?.cancel()
        speedFadeAnimator = null
        rotationSettingsObserver?.let { obs ->
            try {
                contentResolver.unregisterContentObserver(obs)
            } catch (_: Throwable) {
            }
        }
        rotationSettingsObserver = null
        wallpaperColorsListener?.let { listener ->
            try {
                wallpaperManager?.removeOnColorsChangedListener(listener)
            } catch (_: Throwable) {
            }
        }
        wallpaperColorsListener = null
        wallpaperContrastObserver?.let { obs ->
            try {
                contentResolver.unregisterContentObserver(obs)
            } catch (_: Throwable) {
            }
        }
        wallpaperContrastObserver = null
        unregisterDualSimListener()
        try {
            unregisterReceiver(batteryReceiver)
        } catch (_: Throwable) {
        }
        try {
            unregisterReceiver(systemStateReceiver)
        } catch (_: Throwable) {
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && signalCallback is TelephonyCallback) {
            try {
                telephonyManager?.unregisterTelephonyCallback(signalCallback as TelephonyCallback)
            } catch (_: Throwable) {
            }
        }
        signalCallback = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && displayInfoCallback is TelephonyCallback) {
            try {
                telephonyManager?.unregisterTelephonyCallback(displayInfoCallback as TelephonyCallback)
            } catch (_: Throwable) {
            }
        }
        displayInfoCallback = null
        val cm = getSystemService(CONNECTIVITY_SERVICE) as? ConnectivityManager
        networkCallback?.let {
            try {
                cm?.unregisterNetworkCallback(it)
            } catch (_: Throwable) {
            }
        }
        networkCallback = null
        vpnCallback?.let {
            try {
                cm?.unregisterNetworkCallback(it)
            } catch (_: Throwable) {
            }
        }
        vpnCallback = null
        try {
            displayManager?.unregisterDisplayListener(displayListener)
        } catch (_: Throwable) {
        }
        if (::windowManager.isInitialized) {
            detachFullscreenProbe()
            if (overlayAttached && ::overlayView.isInitialized) {
                try {
                    windowManager.removeView(overlayView)
                } catch (_: Throwable) {
                }
                overlayAttached = false
            }
            detachBackdropOverlay()
            logoOverlayView?.let { v ->
                try {
                    windowManager.removeView(v)
                } catch (_: Throwable) {
                }
            }
            logoOverlayView = null
            logoWindowParams = null
            detachCenterClockOverlay()
            detachLivePillHitbox()
            detachFallbackLiveActivityCardImmediate()
            detachFallbackDynamicIslandAlertImmediate()
            detachFallbackDynamicIslandLivePillImmediate()
        }
        unregisterFallbackTorchCallback()
        mainHandler.removeCallbacks(chargingWattRecheckRunnable)
        StatusCraftNotificationListener.removeIslandAlertListener(fallbackIslandAlertListener)
        StatusCraftNotificationListener.removeIslandDismissListener(fallbackIslandDismissListener)
        if (instanceRef?.get() === this) {
            instanceRef = null
        }
        mainHandler.removeCallbacksAndMessages(null)
    }

    private fun registerFallbackTorchCallback() {
        if (torchCallbackRegistered) return
        try {
            val cm = getSystemService(CAMERA_SERVICE) as? android.hardware.camera2.CameraManager ?: return
            torchCameraId = resolveFallbackFlashCameraId(cm)
            cm.registerTorchCallback(fallbackTorchCallback, mainHandler)
            torchCallbackRegistered = true
        } catch (_: Throwable) {
        }
    }

    private fun unregisterFallbackTorchCallback() {
        if (!torchCallbackRegistered) return
        try {
            val cm = getSystemService(CAMERA_SERVICE) as? android.hardware.camera2.CameraManager
            cm?.unregisterTorchCallback(fallbackTorchCallback)
        } catch (_: Throwable) {
        } finally {
            torchCallbackRegistered = false
        }
    }

    private fun resolveFallbackFlashCameraId(cm: android.hardware.camera2.CameraManager): String? {
        return try {
            var fallbackId: String? = null
            for (id in cm.cameraIdList) {
                val chars = cm.getCameraCharacteristics(id)
                if (chars.get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) != true) continue
                if (chars.get(android.hardware.camera2.CameraCharacteristics.LENS_FACING) ==
                    android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK
                ) {
                    return id
                }
                if (fallbackId == null) fallbackId = id
            }
            fallbackId
        } catch (_: Throwable) {
            null
        }
    }

    private fun turnOffFallbackFlashlight(): Boolean {
        return try {
            val cm = getSystemService(CAMERA_SERVICE) as? android.hardware.camera2.CameraManager ?: return false
            val camId = torchCameraId ?: resolveFallbackFlashCameraId(cm)?.also { torchCameraId = it } ?: return false
            cm.setTorchMode(camId, false)
            OverlayRenderBus.setFlashlightActive(false)
            mainHandler.post { syncFallbackDynamicIslandLivePill() }
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun enqueueFallbackDynamicIslandAlert(alert: IslandAlertEvent) {
        val existingIdx = fallbackIslandAlertQueue.indexOfFirst { it.key == alert.key }
        if (existingIdx >= 0) {
            fallbackIslandAlertQueue[existingIdx] = alert
        } else {
            while (fallbackIslandAlertQueue.size >= 6) {
                fallbackIslandAlertQueue.removeFirst()
            }
            fallbackIslandAlertQueue.addLast(alert)
        }
        fallbackIslandView?.setQueuedCount(fallbackIslandAlertQueue.size)
    }

    private fun advanceOrDismissFallbackDynamicIslandAlert(animated: Boolean) {
        val di = config.dynamicIsland
        if (fallbackIslandAlertQueue.isNotEmpty()) {
            val next = fallbackIslandAlertQueue.removeFirst()
            val existing = fallbackIslandView
            if (existing != null && !fallbackIslandDismissing) {
                val redactContent = OverlayRenderBus.lockScreenActive && di.hideContentOnLockScreen &&
                    !next.isTestDemo && !next.isSystemEvent
                fallbackIslandCurrent = next
                existing.bindAlert(next, di, redactContent, resetExpansion = true)
                existing.setQueuedCount(fallbackIslandAlertQueue.size)
                existing.playUpdatePulseAnimation()
                scheduleFallbackDynamicIslandAutoHide(next, di, extended = false)
                return
            }
            showFallbackDynamicIslandAlert(next, di, forceShow = true)
            return
        }
        dismissFallbackDynamicIslandAlert(animated = animated)
    }

    private fun showFallbackDynamicIslandAlert(
        alert: IslandAlertEvent,
        di: dev.statuscraft.oneui9.model.DynamicIslandConfig,
        forceShow: Boolean
    ) {
        if (!forceShow) {
            if (!screenOn) return
            if (OverlayRenderBus.lockScreenActive && di.hideOnLockScreen && !alert.isIncomingCall) return
            if (di.hideInFullscreen && OverlayRenderBus.fullscreenActive && !alert.isIncomingCall) return
            if (fallbackIslandView?.isIncomingCallActive() == true && !alert.isIncomingCall) return
        }
        detachFallbackLiveActivityCardImmediate()
        detachFallbackDynamicIslandLivePillImmediate()

        val redactContent = OverlayRenderBus.lockScreenActive && di.hideContentOnLockScreen &&
            !alert.isTestDemo && !alert.isSystemEvent
        val existing = fallbackIslandView
        if (existing != null && !fallbackIslandDismissing) {
            val current = fallbackIslandCurrent
            val sameSlot = current != null && (
                current.key == alert.key ||
                    (alert.isSystemEvent && current.isSystemEvent && alert.systemEventType == current.systemEventType)
                )
            // Never let a concurrent regular notification (e.g. Fast Pair or charging notification)
            // immediately clobber an active hardware system event pill.
            if (!forceShow && !alert.isIncomingCall && !sameSlot && current != null &&
                current.isSystemEvent && !alert.isSystemEvent
            ) {
                enqueueFallbackDynamicIslandAlert(alert)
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
                enqueueFallbackDynamicIslandAlert(alert)
                return
            }
            if (!forceShow && current != null && !current.isSystemEvent && !current.isIncomingCall &&
                alert.isSystemEvent && di.enableAlertQueue
            ) {
                if (fallbackIslandAlertQueue.none { it.key == current.key }) {
                    while (fallbackIslandAlertQueue.size >= 6) {
                        fallbackIslandAlertQueue.removeLast()
                    }
                    fallbackIslandAlertQueue.addFirst(current)
                }
            }
            fallbackIslandCurrent = alert
            existing.bindAlert(alert, di, redactContent, resetExpansion = true)
            existing.setQueuedCount(fallbackIslandAlertQueue.size)
            existing.playUpdatePulseAnimation()
            scheduleFallbackDynamicIslandAutoHide(alert, di, extended = false)
            return
        }

        detachFallbackDynamicIslandAlertImmediate()
        fallbackIslandDismissing = false
        fallbackIslandCurrent = alert

        val displayW = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.currentWindowMetrics.bounds.width()
        } else {
            resources.displayMetrics.widthPixels
        }
        val baseW = if (alert.isSystemEvent || (di.alertLayout == "compact_brief" && !alert.isIncomingCall)) {
            (displayW - dp(56)).coerceIn(dp(248), dp(352))
        } else {
            (displayW - dp(24)).coerceIn(dp(284), dp(404))
        }
        val scaledW = (baseW * di.widthScale.coerceIn(0.80f, 1.50f)).toInt()
            .coerceIn(dp(220), (displayW - dp(8)).coerceAtLeast(dp(240)))
        val cutoutTopPx = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val cutout = windowManager.currentWindowMetrics.windowInsets.displayCutout
                cutout?.boundingRects?.firstOrNull { r ->
                    r.top <= dp(24) && r.centerX() in (displayW * 0.30f).toInt()..(displayW * 0.70f).toInt()
                }?.top ?: dp(6)
            } else {
                dp(6)
            }
        } catch (_: Throwable) {
            dp(6)
        }
        val topAnchorY = (cutoutTopPx + dp(di.offsetYDp)).coerceAtLeast(0)

        val view = DynamicIslandAlertView(
            context = this,
            onCollapseRequested = {
                fallbackIslandAlertQueue.clear()
                dismissFallbackDynamicIslandAlert(animated = true)
            },
            onSwipeDismissRequested = { dismissedAlert ->
                if (di.swipeDismissCancelsNotification && !dismissedAlert.isSystemEvent) {
                    StatusCraftNotificationListener.dismissIslandAlertNotification(dismissedAlert.key)
                }
                if (di.enableAlertQueue && fallbackIslandAlertQueue.isNotEmpty()) {
                    val next = fallbackIslandAlertQueue.removeFirst()
                    detachFallbackDynamicIslandAlertImmediate()
                    showFallbackDynamicIslandAlert(next, di, forceShow = true)
                } else {
                    detachFallbackDynamicIslandAlertImmediate()
                    syncFallbackDynamicIslandLivePill()
                }
            },
            onOpenAlertRequested = { tappedAlert ->
                fallbackIslandAlertQueue.clear()
                dismissFallbackDynamicIslandAlert(animated = false)
                if (!tappedAlert.isSystemEvent) {
                    StatusCraftNotificationListener.openIslandAlert(this, tappedAlert)
                }
            },
            onActionClicked = { actionAlert, action ->
                fallbackIslandAlertQueue.clear()
                dismissFallbackDynamicIslandAlert(animated = false)
                StatusCraftNotificationListener.triggerIslandAlertAction(this, actionAlert.key, action)
            },
            onQuickReplySent = { replyAlert, replyText ->
                StatusCraftNotificationListener.sendIslandQuickReply(this, replyAlert, replyText)
                advanceOrDismissFallbackDynamicIslandAlert(animated = true)
            },
            onFocusModeChanged = { focusable ->
                setFallbackIslandAlertFocusable(focusable)
                if (focusable) {
                    mainHandler.removeCallbacks(fallbackIslandAutoHideRunnable)
                } else {
                    scheduleFallbackDynamicIslandAutoHide(fallbackIslandCurrent ?: alert, di, extended = true)
                }
            },
            onExpandedByUser = {
                scheduleFallbackDynamicIslandAutoHide(fallbackIslandCurrent ?: alert, di, extended = true)
            },
            onAdvanceQueuedAlert = {
                advanceOrDismissFallbackDynamicIslandAlert(animated = true)
            }
        )
        view.bindAlert(alert, di, redactContent, resetExpansion = true)
        view.setQueuedCount(fallbackIslandAlertQueue.size)

        val shownViaBlurDialog = if (DynamicIslandAlertView.prefersBlurWindowHost(di)) {
            try {
                val dialog = FloatingGlassOverlayDialog(
                    serviceContext = this,
                    cardView = view,
                    windowType = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    cardWidthPx = scaledW,
                    topMarginPx = topAnchorY,
                    onOutsideTouch = {
                        if (view.isReplyModeActive()) {
                            view.releaseFocusIfNeeded()
                        }
                        if (!view.isIncomingCallActive()) {
                            fallbackIslandAlertQueue.clear()
                            dismissFallbackDynamicIslandAlert(animated = true)
                        }
                    },
                    allowNoLimits = true
                )
                dialog.show()
                fallbackIslandDialog = dialog
                fallbackIslandView = view
                fallbackIslandParams = dialog.window?.attributes
                true
            } catch (_: Throwable) {
                fallbackIslandDialog = null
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
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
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
                fallbackIslandView = view
                fallbackIslandParams = lp
            } catch (_: Throwable) {
                fallbackIslandView = null
                fallbackIslandParams = null
                fallbackIslandCurrent = null
                return
            }
        }

        view.playEnterAnimation()
        scheduleFallbackDynamicIslandAutoHide(alert, di, extended = false)
    }

    private fun setFallbackIslandAlertFocusable(focusable: Boolean) {
        val dialog = fallbackIslandDialog
        if (dialog != null) {
            try {
                dialog.setFocusableForInput(focusable)
            } catch (_: Throwable) {
            }
            return
        }
        val view = fallbackIslandView ?: return
        val params = fallbackIslandParams ?: return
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

    private fun scheduleFallbackDynamicIslandAutoHide(
        alert: IslandAlertEvent,
        di: dev.statuscraft.oneui9.model.DynamicIslandConfig,
        extended: Boolean
    ) {
        mainHandler.removeCallbacks(fallbackIslandAutoHideRunnable)
        if (alert.isIncomingCall || fallbackIslandView?.isReplyModeActive() == true) return
        val delayMs = if (alert.autoHideOverrideMs > 0L && !extended) {
            alert.autoHideOverrideMs.coerceIn(1500L, 10000L)
        } else {
            val baseSec = di.autoHideSeconds.coerceIn(2, 10)
            val timeoutSec = if (extended) maxOf(baseSec, 10) else baseSec
            timeoutSec * 1000L
        }
        if (fallbackIslandView != null) {
            mainHandler.postDelayed(fallbackIslandAutoHideRunnable, delayMs)
        }
    }

    private fun dismissFallbackDynamicIslandAlert(animated: Boolean) {
        val view = fallbackIslandView ?: return
        mainHandler.removeCallbacks(fallbackIslandAutoHideRunnable)
        view.releaseFocusIfNeeded()
        if (!animated || fallbackIslandDismissing) {
            detachFallbackDynamicIslandAlertImmediate()
            syncFallbackDynamicIslandLivePill()
            return
        }
        fallbackIslandDismissing = true
        view.playCollapseAnimation {
            detachFallbackDynamicIslandAlertImmediate()
            syncFallbackDynamicIslandLivePill()
        }
    }

    private fun detachFallbackDynamicIslandAlertImmediate() {
        mainHandler.removeCallbacks(fallbackIslandAutoHideRunnable)
        fallbackIslandDismissing = false
        fallbackIslandCurrent = null
        val dialog = fallbackIslandDialog
        fallbackIslandDialog = null
        if (dialog != null) {
            try {
                fallbackIslandView?.releaseFocusIfNeeded()
                dialog.window?.decorView?.animate()?.cancel()
                fallbackIslandView?.animate()?.cancel()
                dialog.dismiss()
            } catch (_: Throwable) {
            }
        } else {
            fallbackIslandView?.let { v ->
                try {
                    v.releaseFocusIfNeeded()
                    v.animate().cancel()
                    windowManager.removeView(v)
                } catch (_: Throwable) {
                }
            }
        }
        fallbackIslandView = null
        fallbackIslandParams = null
    }

    private fun syncFallbackDynamicIslandLivePill() {
        val di = config.dynamicIsland
        val basePills = StatusCraftNotificationListener.activeLivePills
        val flashlightActive = di.enabled && di.showFlashlightEvent && OverlayRenderBus.flashlightActive
        val flashlightPill = if (flashlightActive) buildFlashlightLivePill() else null
        val pills = if (flashlightPill != null) basePills + flashlightPill else basePills
        val primary = StatusCraftNotificationListener.activeLivePill ?: pills.firstOrNull()
        val allowLiveOrFlashlight = config.usesDynamicIslandLiveActivities() ||
            (di.enabled && primary?.notificationKey == ISLAND_FLASHLIGHT_KEY)
        val shouldShow = !QuickSettingsOverlayService.isActive &&
            allowLiveOrFlashlight &&
            primary != null &&
            screenOn &&
            fallbackIslandView == null &&
            fallbackLiveCardView == null &&
            !shouldHideOverlayByContext() &&
            !(OverlayRenderBus.lockScreenActive && di.hideOnLockScreen) &&
            !(di.hideLivePillInFullscreen && OverlayRenderBus.fullscreenActive)

        if (!shouldShow || primary == null) {
            val animateCollapse = screenOn &&
                fallbackIslandView == null &&
                fallbackLiveCardView == null &&
                !QuickSettingsOverlayService.isActive
            dismissFallbackDynamicIslandLivePill(animated = animateCollapse)
            return
        }

        val isOneUi95 = di.compactLiveStyle == "oneui95_now_island"
        val secondary = when {
            flashlightPill != null && primary.notificationKey != ISLAND_FLASHLIGHT_KEY -> flashlightPill
            !isOneUi95 && di.showSplitBubble && pills.size >= 2 ->
                pills.firstOrNull { it.notificationKey != primary.notificationKey }
            else -> null
        }
        val cutoutRect = resolveFallbackCenterCutoutBoundsPx()
        val bridgeW = if (isOneUi95) {
            ((cutoutRect?.width() ?: dp(26)) + dp(6)).coerceIn(dp(26), dp(48))
        } else {
            ((cutoutRect?.width() ?: dp(26)) + dp(12)).coerceIn(dp(36), dp(64))
        }
        val pillHeightPx = (dp(if (isOneUi95) 27 else 28) * di.heightScale.coerceIn(0.85f, 1.60f)).toInt()
            .coerceIn(dp(23), dp(46))
        val baseTop = when {
            cutoutRect != null && cutoutRect.top > 0 ->
                cutoutRect.centerY() - (pillHeightPx / 2) - dp(1)
            cutoutRect != null && cutoutRect.bottom > pillHeightPx ->
                (cutoutRect.bottom - pillHeightPx - dp(1)).coerceIn(dp(4), dp(12))
            else -> dp(6)
        }
        val topAnchorY = (baseTop + dp(di.offsetYDp)).coerceAtLeast(0)
        val maxRightWingTextPx = try {
            val displayW = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                windowManager.currentWindowMetrics.bounds.width().coerceAtLeast(resources.displayMetrics.widthPixels)
            } else {
                resources.displayMetrics.widthPixels
            }
            val cutoutCenterX = cutoutRect?.centerX() ?: (displayW / 2)
            val rightClusterW = measureOverlayWidth()
            val rightOffsetX = dp(config.overlayOffsetX).coerceAtLeast(0)
            val rightClusterLeftPx = displayW - rightOffsetX - rightClusterW
            val rightChrome = dp(if (isOneUi95) 9 else 10) + dp(4)
            val clearanceGap = dp(8)
            (rightClusterLeftPx - cutoutCenterX - (bridgeW / 2) - rightChrome - clearanceGap).coerceAtLeast(dp(36))
        } catch (_: Throwable) {
            0
        }

        val existing = fallbackIslandLiveView
        if (existing != null && !fallbackIslandLiveDismissing) {
            existing.bindLiveActivities(primary, secondary, di, bridgeW, maxRightWingTextPx)
            updateFallbackDynamicIslandLiveWindowPosition(existing, topAnchorY)
            OverlayRenderBus.setCompactIslandHalfWidthPx(existing.computeReservedHalfWidthPx())
            syncFallbackDynamicIslandLiveTicker()
            return
        }
        if (fallbackIslandLiveDismissing) {
            detachFallbackDynamicIslandLivePillImmediate()
        }

        val view = DynamicIslandLiveView(
            context = this,
            onTapPrimary = { tappedPill ->
                if (tappedPill.notificationKey == ISLAND_FLASHLIGHT_KEY) {
                    turnOffFallbackFlashlight()
                } else {
                    handleToggleFallbackLiveActivityCard()
                }
            },
            onLongPressPrimary = { pressedPill ->
                if (pressedPill.notificationKey == ISLAND_FLASHLIGHT_KEY) {
                    turnOffFallbackFlashlight()
                } else {
                    StatusCraftNotificationListener.openActiveLivePill(this)
                }
            },
            onSwipeCycle = { next ->
                StatusCraftNotificationListener.cycleActiveLivePill(next = next)
            },
            onTapSecondaryBubble = {
                if (fallbackIslandLiveView?.currentSecondaryKey() == ISLAND_FLASHLIGHT_KEY) {
                    turnOffFallbackFlashlight()
                } else {
                    StatusCraftNotificationListener.cycleActiveLivePill(next = true)
                }
            },
            onLayoutMetricsChanged = {
                fallbackIslandLiveView?.let { v -> updateFallbackDynamicIslandLiveWindowPosition(v) }
            },
            onDoubleTapPrimary = { tappedPill ->
                if (tappedPill.notificationKey == ISLAND_FLASHLIGHT_KEY) {
                    turnOffFallbackFlashlight()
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
        view.bindLiveActivities(primary, secondary, di, bridgeW, maxRightWingTextPx)

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = resolveFallbackCenterCutoutCenterOffsetXPx() + view.computeCutoutAlignmentOffsetXPx()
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
            fallbackIslandLiveView = view
            fallbackIslandLiveParams = lp
            view.playEnterAnimation()
            OverlayRenderBus.setCompactIslandHalfWidthPx(view.computeReservedHalfWidthPx())
            syncFallbackDynamicIslandLiveTicker()
        } catch (_: Throwable) {
            fallbackIslandLiveView = null
            fallbackIslandLiveParams = null
            OverlayRenderBus.setCompactIslandHalfWidthPx(0)
        }
    }

    private fun resolveFallbackCenterCutoutBoundsPx(): android.graphics.Rect? {
        return try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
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

    private fun resolveFallbackCenterCutoutCenterOffsetXPx(): Int {
        return try {
            val displayW = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                windowManager.currentWindowMetrics.bounds.width().coerceAtLeast(resources.displayMetrics.widthPixels)
            } else {
                resources.displayMetrics.widthPixels
            }
            val rect = resolveFallbackCenterCutoutBoundsPx() ?: return 0
            rect.centerX() - (displayW / 2)
        } catch (_: Throwable) {
            0
        }
    }

    private fun updateFallbackDynamicIslandLiveWindowPosition(
        view: DynamicIslandLiveView,
        topAnchorY: Int? = null
    ) {
        val lp = fallbackIslandLiveParams ?: return
        val targetX = resolveFallbackCenterCutoutCenterOffsetXPx() + view.computeCutoutAlignmentOffsetXPx()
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

    private fun syncFallbackDynamicIslandLiveTicker() {
        val v = fallbackIslandLiveView
        val wantTicker = v != null && v.needsLiveTicker() && screenOn
        if (wantTicker && !fallbackIslandLiveTickerActive) {
            fallbackIslandLiveTickerActive = true
            mainHandler.removeCallbacks(fallbackIslandLiveTickerRunnable)
            mainHandler.postDelayed(fallbackIslandLiveTickerRunnable, 220L)
        } else if (!wantTicker && fallbackIslandLiveTickerActive) {
            fallbackIslandLiveTickerActive = false
            mainHandler.removeCallbacks(fallbackIslandLiveTickerRunnable)
        }
    }

    private fun dismissFallbackDynamicIslandLivePill(animated: Boolean) {
        val v = fallbackIslandLiveView ?: return
        fallbackIslandLiveTickerActive = false
        mainHandler.removeCallbacks(fallbackIslandLiveTickerRunnable)
        if (!animated || fallbackIslandLiveDismissing) {
            detachFallbackDynamicIslandLivePillImmediate()
            return
        }
        fallbackIslandLiveDismissing = true
        v.playCollapseAnimation {
            detachFallbackDynamicIslandLivePillImmediate()
        }
    }

    private fun detachFallbackDynamicIslandLivePillImmediate() {
        fallbackIslandLiveTickerActive = false
        fallbackIslandLiveDismissing = false
        mainHandler.removeCallbacks(fallbackIslandLiveTickerRunnable)
        fallbackIslandLiveView?.let { v ->
            try {
                v.animate().cancel()
                windowManager.removeView(v)
            } catch (_: Throwable) {
            }
        }
        fallbackIslandLiveView = null
        fallbackIslandLiveParams = null
        if (!QuickSettingsOverlayService.isActive) {
            OverlayRenderBus.setCompactIslandHalfWidthPx(0)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        observedNonZeroProbeTop = false
        fullscreenProbeView?.requestApplyInsets()
        cachedIs24HourFormat = DateFormat.is24HourFormat(this)
        cachedDateDayKey = ""
        maybeApplyAutoSwitchPreset("config_changed", overrideConfig = newConfig)
        refreshFormattedClockAndDate()
        rebuildCachedSimState()
        syncBackdropOverlay()
        syncOverlayHostVisibility()
        applyWindowLayout()
        syncLeftLogoOverlay()
        syncContextTickers()
        syncChargeAnimator()
        publishRenderState(layoutChanged = true)
        overlayView.invalidate()
        logoOverlayView?.invalidate()
        centerClockOverlayView?.invalidate()
        backdropOverlayView?.invalidate()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun resolveNrAdvancedCarrierBadge(): String {
        val op = try {
            (telephonyManager?.simOperatorName?.ifBlank { telephonyManager?.networkOperatorName } ?: "")
                .lowercase(Locale.US)
        } catch (_: Throwable) {
            ""
        }
        return when {
            op.contains("verizon") || op.contains("visible") || op.contains("vzw") -> "5G UW"
            op.contains("t-mobile") || op.contains("metro") || op.contains("mint") -> "5G UC"
            else -> "5G+"
        }
    }

    private fun resolveDisplayNetworkBadge(info: TelephonyDisplayInfo): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            when (info.overrideNetworkType) {
                TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED -> return resolveNrAdvancedCarrierBadge()
                TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA -> return "5G"
                TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_ADVANCED_PRO,
                TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_CA -> return "LTE+"
            }
        }
        return resolveNetworkTypeCode(info.networkType)
    }

    private fun resolveNetworkTypeCode(networkType: Int): String {
        return when (networkType) {
            TelephonyManager.NETWORK_TYPE_NR -> "5G"
            TelephonyManager.NETWORK_TYPE_LTE,
            TelephonyManager.NETWORK_TYPE_IWLAN -> "LTE"
            TelephonyManager.NETWORK_TYPE_HSPAP -> "H+"
            TelephonyManager.NETWORK_TYPE_HSPA,
            TelephonyManager.NETWORK_TYPE_HSDPA,
            TelephonyManager.NETWORK_TYPE_HSUPA -> "4G"
            TelephonyManager.NETWORK_TYPE_UMTS,
            TelephonyManager.NETWORK_TYPE_EVDO_0,
            TelephonyManager.NETWORK_TYPE_EVDO_A,
            TelephonyManager.NETWORK_TYPE_EVDO_B,
            TelephonyManager.NETWORK_TYPE_EHRPD,
            TelephonyManager.NETWORK_TYPE_1xRTT,
            TelephonyManager.NETWORK_TYPE_CDMA -> "3G"
            TelephonyManager.NETWORK_TYPE_EDGE -> "E"
            TelephonyManager.NETWORK_TYPE_GPRS -> "G"
            else -> "None"
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    inner class CustomStatusBarView(context: Context) : View(context) {
        fun syncLayerMode() {
            if (layerType != LAYER_TYPE_NONE) {
                setLayerType(LAYER_TYPE_NONE, null)
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val activeCfg = if (lockScreenActive) config.resolveForLockScreen() else config
            val hideCharge = lockScreenActive && config.shouldHideChargingOnLockScreen()
            val activeSim = if (hideCharge) cachedSimState.copy(isCharging = false) else cachedSimState
            StatusBarRenderer.drawStatusBar(
                canvas = canvas,
                width = width.toFloat(),
                height = height.toFloat(),
                density = resources.displayMetrics.density,
                config = activeCfg,
                sim = activeSim,
                chargePhase = if (hideCharge) 0f else chargePhase,
                drawBackdrop = true
            )
        }
    }

    inner class CustomLogoOverlayView(context: Context) : View(context) {
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val activeCfg = if (lockScreenActive) config.resolveForLockScreen() else config
            StatusBarRenderer.drawLeftClockCluster(
                canvas = canvas,
                width = width.toFloat(),
                height = height.toFloat(),
                density = resources.displayMetrics.density,
                config = activeCfg,
                sim = cachedSimState,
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

    inner class CenterClockOverlayView(context: Context) : View(context) {
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val activeCfg = if (lockScreenActive) config.resolveForLockScreen() else config
            StatusBarRenderer.drawCenterClock(
                canvas = canvas,
                width = width.toFloat(),
                height = height.toFloat(),
                density = resources.displayMetrics.density,
                config = activeCfg,
                sim = cachedSimState
            )
        }
    }

    private inner class StatusBarBackdropView(context: Context) : View(context) {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val clipPath = Path()
        private val boundsRect = RectF()
        private val cornerRadii = FloatArray(8)

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val activeCfg = if (lockScreenActive) config.resolveForLockScreen() else config
            val bd = activeCfg.statusBarBackdrop
            val hasBackdrop = bd.enabled && bd.opacity > 0
            val hasTopBar = activeCfg.topBatteryBar.enabled
            if (!hasBackdrop && !hasTopBar) return
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            if (hasBackdrop) {
                val baseColor = bd.resolveColorInt(context)
                val alpha = ((bd.opacity.coerceIn(0, 100) / 100f) * 255f).toInt().coerceIn(0, 255)
                fillPaint.color = Color.argb(alpha, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))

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
                    val borderAlpha = ((alpha / 255f) * (if (isDark) 48f else 36f)).toInt().coerceIn(0, 255)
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
                    sim = cachedSimState,
                    chargePhase = chargePhase
                )
            }
        }
    }

}

internal class LivePillTouchView(context: Context) : View(context) {
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat().coerceAtLeast(12f)
    private var downX = 0f
    private var downY = 0f
    private var gestureHandled = false

    private val longPressRunnable = Runnable {
        val pill = StatusCraftNotificationListener.activeLivePill ?: return@Runnable
        gestureHandled = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        if (pill.isMedia) {
            StatusCraftNotificationListener.toggleActiveMediaPlayPause()
        } else {
            val opened = StatusCraftNotificationListener.openActiveLivePill(context)
            if (!opened) {
                QuickSettingsOverlayService.expandNotificationsShade()
            }
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(longPressRunnable)
        super.onDetachedFromWindow()
    }

    override fun performClick(): Boolean {
        return super.performClick()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                gestureHandled = false
                removeCallbacks(longPressRunnable)
                postDelayed(longPressRunnable, 420L)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (gestureHandled) return true
                val dx = event.rawX - downX
                val dy = event.rawY - downY
                if (kotlin.math.abs(dx) > touchSlop || kotlin.math.abs(dy) > touchSlop) {
                    removeCallbacks(longPressRunnable)
                }
                if (dy > touchSlop * 1.4f && dy > kotlin.math.abs(dx) * 1.3f) {
                    gestureHandled = true
                    QuickSettingsOverlayService.expandNotificationsShade()
                    return true
                }
                val pill = StatusCraftNotificationListener.activeLivePill
                if (pill != null && kotlin.math.abs(dx) > touchSlop * 1.6f && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.4f) {
                    if (StatusCraftNotificationListener.activeLivePills.size > 1) {
                        gestureHandled = true
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        StatusCraftNotificationListener.cycleActiveLivePill(next = dx < 0f)
                        return true
                    }
                    if (pill.isMedia) {
                        gestureHandled = true
                        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        StatusCraftNotificationListener.skipActiveMedia(next = dx < 0f)
                        return true
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPressRunnable)
                if (!gestureHandled) {
                    val dx = kotlin.math.abs(event.rawX - downX)
                    val dy = kotlin.math.abs(event.rawY - downY)
                    if (dx <= touchSlop * 1.4f && dy <= touchSlop * 1.4f) {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        performClick()
                        val pill = StatusCraftNotificationListener.activeLivePill
                        val mediaCardEnabled = OverlayRenderBus.snapshot.config.mediaPlayer.enabled
                        if (mediaCardEnabled &&
                            pill != null &&
                            pill.isMedia &&
                            StatusCraftNotificationListener.activeMediaSnapshot != null
                        ) {
                            val toggled = QuickSettingsOverlayService.toggleFloatingMediaCard() ||
                                QuickSettingsOverlayService.toggleFloatingLiveActivityCard() ||
                                StatusBarOverlayService.toggleFallbackLiveActivityCard()
                            if (!toggled) {
                                val opened = StatusCraftNotificationListener.openActiveLivePill(context)
                                if (!opened) {
                                    QuickSettingsOverlayService.expandNotificationsShade()
                                }
                            }
                        } else if (pill != null) {
                            val toggled = QuickSettingsOverlayService.toggleFloatingLiveActivityCard() ||
                                StatusBarOverlayService.toggleFallbackLiveActivityCard()
                            if (!toggled) {
                                val opened = StatusCraftNotificationListener.openActiveLivePill(context)
                                if (!opened) {
                                    QuickSettingsOverlayService.expandNotificationsShade()
                                }
                            }
                        } else {
                            QuickSettingsOverlayService.expandNotificationsShade()
                        }
                    }
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPressRunnable)
                gestureHandled = false
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
