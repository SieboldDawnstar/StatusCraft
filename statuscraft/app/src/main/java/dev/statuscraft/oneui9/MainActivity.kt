package dev.statuscraft.oneui9

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.OpenableColumns
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import dev.statuscraft.oneui9.automation.AutomationShortcutManager
import dev.statuscraft.oneui9.model.AutoSwitchPresetConfig
import dev.statuscraft.oneui9.model.BuiltInQsHeaderBanners
import dev.statuscraft.oneui9.model.ConfigShareManager
import dev.statuscraft.oneui9.model.ConfigShareOptions
import dev.statuscraft.oneui9.model.ConfigStore
import dev.statuscraft.oneui9.model.ParsedConfigImport
import dev.statuscraft.oneui9.model.PresetAutoSwitchEngine
import dev.statuscraft.oneui9.model.SetupHealthSnapshot
import dev.statuscraft.oneui9.model.StatusBarConfig
import dev.statuscraft.oneui9.model.UserSavedPreset
import dev.statuscraft.oneui9.overlay.LiveWeatherRepository
import dev.statuscraft.oneui9.overlay.OverlayRenderBus
import dev.statuscraft.oneui9.overlay.QsCutoutAligner
import dev.statuscraft.oneui9.overlay.QuickSettingsOverlayService
import dev.statuscraft.oneui9.overlay.StatusBarOverlayService
import dev.statuscraft.oneui9.overlay.StatusCraftNotificationListener
import dev.statuscraft.oneui9.shizuku.ShizukuBridge
import dev.statuscraft.oneui9.svg.SvgPathParser
import dev.statuscraft.oneui9.ui.StatusCraftScreen
import kotlinx.coroutines.flow.MutableStateFlow
import rikka.shizuku.Shizuku

class MainActivity : ComponentActivity() {
    private val viewModel: StatusCraftViewModel by lazy {
        ViewModelProvider(this)[StatusCraftViewModel::class.java]
    }
    private lateinit var shizukuBridge: ShizukuBridge
    private val shizukuReadyFlow = MutableStateFlow(false)
    private val setupHealthFlow = MutableStateFlow(SetupHealthSnapshot())
    private val mainUiHandler = Handler(Looper.getMainLooper())
    private var qsCutoutDetectRunnable: Runnable? = null

    private fun readBoundedTextFromUriSafe(uri: Uri, maxChars: Int): String {
        val sb = StringBuilder()
        contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
            val buf = CharArray(8192)
            while (true) {
                val n = reader.read(buf)
                if (n <= 0) break
                if (sb.length + n > maxChars) {
                    error("File exceeds maximum allowed size.")
                }
                sb.append(buf, 0, n)
            }
        } ?: error("Cannot read selected file")
        return sb.toString()
    }

    private fun handleIncomingIntent(incoming: Intent?) {
        if (incoming == null) return
        when (incoming.action) {
            Intent.ACTION_VIEW -> {
                val uri = incoming.data ?: return
                viewModel.runIo {
                    runCatching { readBoundedTextFromUriSafe(uri, 4 * 1024 * 1024) }
                        .onSuccess { text ->
                            if (text.isNotBlank()) {
                                viewModel.setIncomingImportPayload(text)
                            }
                        }
                }
            }
            Intent.ACTION_SEND -> {
                val streamUri = incoming.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                if (streamUri != null) {
                    viewModel.runIo {
                        runCatching { readBoundedTextFromUriSafe(streamUri, 4 * 1024 * 1024) }
                            .onSuccess { text ->
                                if (text.isNotBlank()) {
                                    viewModel.setIncomingImportPayload(text)
                                }
                            }
                    }
                } else {
                    val sharedText = incoming.getStringExtra(Intent.EXTRA_TEXT)
                    if (ConfigShareManager.looksLikeImportablePayload(sharedText)) {
                        viewModel.setIncomingImportPayload(sharedText)
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun isNotificationListenerGrantedNow(): Boolean {
        if (StatusCraftNotificationListener.isConnected) return true
        return try {
            val enabled = Settings.Secure.getString(contentResolver, "enabled_notification_listeners").orEmpty()
            enabled.split(':').any { entry ->
                entry.startsWith("$packageName/") || entry.contains(packageName)
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun buildSetupHealthSnapshot(): SetupHealthSnapshot {
        val pm = getSystemService(POWER_SERVICE) as? PowerManager
        val shizAuth = if (::shizukuBridge.isInitialized) shizukuBridge.hasShizukuPermission() else false
        val shizAvail = if (::shizukuBridge.isInitialized) shizukuBridge.isShizukuAvailable() else false
        val postNotifOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val phoneOk = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
        val btOk = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.BLUETOOTH_CONNECT
        ) == PackageManager.PERMISSION_GRANTED
        return SetupHealthSnapshot(
            canDrawOverlays = Settings.canDrawOverlays(this),
            shizukuAuthorized = shizAuth,
            shizukuAvailable = shizAvail,
            accessibilityActive = QuickSettingsOverlayService.isActive,
            notificationAccessGranted = isNotificationListenerGrantedNow(),
            batteryUnrestricted = pm?.isIgnoringBatteryOptimizations(packageName) == true,
            postNotificationsGranted = postNotifOk,
            readPhoneStateGranted = phoneOk,
            bluetoothGranted = btOk,
            locationGranted = LiveWeatherRepository.hasLocationPermission(this),
            overlayRunning = StatusBarOverlayService.isRunning
        )
    }

    private fun refreshSetupHealthNow() {
        setupHealthFlow.value = buildSetupHealthSnapshot()
    }

    override fun onResume() {
        super.onResume()
        if (::shizukuBridge.isInitialized) {
            shizukuReadyFlow.value = shizukuBridge.hasShizukuPermission()
        }
        refreshSetupHealthNow()
    }

    override fun onPause() {
        viewModel.flushPendingConfigSave()
        super.onPause()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val vm = viewModel
        val appCtx = applicationContext
        vm.runIo {
            dev.statuscraft.oneui9.model.StatusBarFontManager.ensureInitialized(appCtx)
            runCatching { AutomationShortcutManager.syncDynamicShortcuts(appCtx) }
        }
        enableEdgeToEdge()
        shizukuBridge = ShizukuBridge(this)
        shizukuReadyFlow.value = shizukuBridge.hasShizukuPermission()
        refreshSetupHealthNow()
        LiveWeatherRepository.ensureLoaded(this)
        handleIncomingIntent(intent)

        setContent {
            val config by vm.config.collectAsState()
            val userPresets by vm.userPresets.collectAsState()
            val autoSwitchConfig by vm.autoSwitchConfig.collectAsState()
            val autoSwitchLastName by vm.autoSwitchLastName.collectAsState()
            val autoSwitchLastMs by vm.autoSwitchLastMs.collectAsState()
            val setupChecklistDismissed by vm.setupChecklistDismissed.collectAsState()
            val shizukuReady by shizukuReadyFlow.collectAsState()
            val setupHealth by setupHealthFlow.collectAsState()
            val overlayRunning by StatusBarOverlayService.runningFlow.collectAsState()
            val qsAccessibilityActive by QuickSettingsOverlayService.activeFlow.collectAsState()
            val qsShadeExpanded by QuickSettingsOverlayService.shadeExpandedFlow.collectAsState()
            val liveWeather by LiveWeatherRepository.stateFlow.collectAsState()
            val statusMessage by vm.statusMessage.collectAsState()
            val shadeFeedbackMessage by vm.shadeFeedbackMessage.collectAsState()
            val shadeFeedbackSuccess by vm.shadeFeedbackSuccess.collectAsState()
            val shadeFeedbackNonce by vm.shadeFeedbackNonce.collectAsState()
            var qsCutoutDetectCountdownSec by remember { mutableStateOf(0) }
            var qsCutoutDetectStatus by remember { mutableStateOf<String?>(null) }
            val emitShadeFeedback: (String, Boolean) -> Unit = { msg, ok ->
                vm.emitShadeFeedback(msg, ok)
            }
            val pendingSvgSlot by vm.pendingSvgSlot.collectAsState()
            var hasBluetoothPerm by remember {
                mutableStateOf(
                    ContextCompat.checkSelfPermission(
                        this@MainActivity,
                        Manifest.permission.BLUETOOTH_CONNECT
                    ) == PackageManager.PERMISSION_GRANTED
                )
            }
            var hasLocationPerm by remember {
                mutableStateOf(LiveWeatherRepository.hasLocationPermission(this@MainActivity))
            }

            val currentConfig by rememberUpdatedState(config)

            val btPermLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { granted ->
                hasBluetoothPerm = granted
                vm.setStatusMessage(
                    if (granted) {
                        "Bluetooth status detection permission granted!"
                    } else {
                        "Bluetooth permission denied; other system icons remain active."
                    }
                )
            }

            val locationPermLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { granted ->
                hasLocationPerm = granted || LiveWeatherRepository.hasLocationPermission(this@MainActivity)
                if (hasLocationPerm) {
                    emitShadeFeedback("Location granted · fetching live weather...", true)
                    LiveWeatherRepository.fetchWeather(
                        context = this@MainActivity,
                        weatherCfg = currentConfig.weatherBadge,
                        force = true
                    ) { res ->
                        runOnUiThread {
                            res.fold(
                                onSuccess = { snap ->
                                    emitShadeFeedback("Weather updated (${snap.locationName.ifBlank { "Current Area" }})", true)
                                },
                                onFailure = { err ->
                                    emitShadeFeedback("Weather fetch failed: ${err.message}", false)
                                }
                            )
                        }
                    }
                } else {
                    emitShadeFeedback("Location denied · you can enter a Manual City instead.", false)
                }
            }

            val notifLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) {
                refreshSetupHealthNow()
                startOverlayFlow(currentConfig) { msg ->
                    vm.setStatusMessage(msg)
                }
            }

            val postNotifOnlyLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { granted ->
                refreshSetupHealthNow()
                emitShadeFeedback(
                    if (granted) "Notification posting permission granted!" else "Notification permission denied.",
                    granted
                )
            }

            val phoneStatePermLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { granted ->
                refreshSetupHealthNow()
                emitShadeFeedback(
                    if (granted) "Phone & signal state permission granted!" else "Phone state permission denied.",
                    granted
                )
            }

            LaunchedEffect(shizukuReady, overlayRunning, qsAccessibilityActive, hasBluetoothPerm, hasLocationPerm) {
                refreshSetupHealthNow()
            }

            val pendingImportPreview by vm.pendingImportPreview.collectAsState()
            val preImportBackupConfig by vm.preImportBackupConfig.collectAsState()
            val pendingSaveBundleJson by vm.pendingSaveBundleJson.collectAsState()
            val incomingPayload by vm.incomingImportPayload.collectAsState()

            val openImportPreview: (String) -> Boolean = { raw ->
                if (!ConfigShareManager.looksLikeImportablePayload(raw)) {
                    emitShadeFeedback("Could not parse StatusCraft config.", false)
                    false
                } else {
                    vm.runIo {
                        val res = ConfigShareManager.parseImportPayload(appCtx, raw)
                        vm.postMain {
                            res.fold(
                                onSuccess = { parsed -> vm.setPendingImportPreview(parsed) },
                                onFailure = { err ->
                                    emitShadeFeedback(err.message ?: "Could not parse StatusCraft config.", false)
                                }
                            )
                        }
                    }
                    true
                }
            }

            LaunchedEffect(incomingPayload) {
                val payload = incomingPayload ?: return@LaunchedEffect
                vm.setIncomingImportPayload(null)
                openImportPreview(payload)
            }

            val applyBulkConfig: (StatusBarConfig) -> Unit = { next ->
                val prev = vm.config.value
                vm.saveConfigAsync(next)
                OverlayRenderBus.updateConfig(next)
                if (next.weatherBadge.enabled && (
                        !prev.weatherBadge.enabled ||
                            next.weatherBadge.locationMode != prev.weatherBadge.locationMode ||
                            next.weatherBadge.manualCity != prev.weatherBadge.manualCity ||
                            next.weatherBadge.unit != prev.weatherBadge.unit
                    )
                ) {
                    LiveWeatherRepository.fetchWeather(
                        context = this@MainActivity,
                        weatherCfg = next.weatherBadge,
                        force = false
                    )
                }
                if (StatusBarOverlayService.isRunning && shizukuBridge.hasShizukuPermission()) {
                    val yielding = next.shouldYieldLeftToNativeNowBar(
                        hasLiveActivity = StatusCraftNotificationListener.hasNativeNowBarActivity,
                        hasScreenRecording = StatusCraftNotificationListener.hasActiveScreenRecording,
                        hasScreenRecordingPill = StatusCraftNotificationListener.hasScreenRecordingPill
                    )
                    if (next.autoHideStockIcons) {
                        shizukuBridge.hideReplacedStockIcons(
                            packageName = packageName,
                            blacklist = next.effectiveBlacklistString(),
                            hideClock = next.shouldHideStockClock() && !yielding,
                            replaceStockNotifications = next.shouldReplaceStockNotifications() && !yielding,
                            hideStockBatteryPercent = next.shouldHideStockBatteryPercentInQs(),
                            includePixelBatteryKey = next.quickSettings.pixelCompat
                        ) { }
                    } else if (prev.autoHideStockIcons) {
                        shizukuBridge.restoreStockStatusBar { }
                    }
                }
            }

            val createDocumentLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.CreateDocument("application/json")
            ) { uri ->
                val toWrite = pendingSaveBundleJson ?: vm.pendingSaveBundleJson.value
                vm.setPendingSaveBundleJson(null)
                if (uri != null && toWrite != null) {
                    vm.runIo {
                        val res = runCatching {
                            contentResolver.openOutputStream(uri)?.use { out ->
                                out.write(toWrite.toByteArray(Charsets.UTF_8))
                                out.flush()
                            } ?: error("Could not open destination file.")
                            resolveFileName(uri) ?: "StatusCraft config"
                        }
                        vm.postMain {
                            res.fold(
                                onSuccess = { savedName -> emitShadeFeedback("Saved $savedName!", true) },
                                onFailure = { err -> emitShadeFeedback("Save failed: ${err.message}", false) }
                            )
                        }
                    }
                }
            }

            val jsonPickerLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri ->
                if (uri != null) {
                    vm.runIo {
                        val res = runCatching {
                            val text = readBoundedTextFromUriSafe(uri, 4 * 1024 * 1024)
                            ConfigShareManager.parseImportPayload(appCtx, text).getOrThrow()
                        }
                        vm.postMain {
                            res.fold(
                                onSuccess = { parsed -> vm.setPendingImportPreview(parsed) },
                                onFailure = { err ->
                                    emitShadeFeedback("Could not open config file: ${err.message}", false)
                                }
                            )
                        }
                    }
                }
            }

            val svgPickerLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri ->
                val slot = pendingSvgSlot ?: vm.pendingSvgSlot.value
                vm.setPendingSvgSlot(null)
                if (uri != null && slot != null) {
                    val tintModeSnapshot = vm.config.value.customIconPack.tintMode
                    vm.runIo {
                        val res = runCatching {
                            val text = readBoundedTextFromUriSafe(uri, 512 * 1024)
                            val name = resolveFileName(uri) ?: "$slot.svg"
                            val parsed = SvgPathParser.parseSvg(text, name, tintModeSnapshot)
                            name to parsed
                        }
                        vm.postMain {
                            res.fold(
                                onSuccess = { (name, parsed) ->
                                    val latestCfg = vm.config.value
                                    val pack = latestCfg.customIconPack
                                    val updatedPack = when {
                                        slot.startsWith("signal_") -> {
                                            val lvl = slot.removePrefix("signal_").toIntOrNull() ?: 4
                                            val map = pack.signalByLevel.toMutableMap()
                                            map[lvl] = parsed
                                            pack.copy(useCustomSignal = true, signalByLevel = map)
                                        }
                                        slot == "battery_charging" -> pack.copy(useCustomBattery = true, batteryCharging = parsed)
                                        slot == "battery_low" -> pack.copy(useCustomBattery = true, batteryLow = parsed)
                                        else -> pack.copy(useCustomBattery = true, batteryDefault = parsed)
                                    }
                                    val nextCfg = latestCfg.copy(customIconPack = updatedPack)
                                    vm.saveConfigAsync(nextCfg)
                                    OverlayRenderBus.updateConfig(nextCfg)
                                    vm.setStatusMessage("Imported $name into $slot")
                                },
                                onFailure = {
                                    vm.setStatusMessage("SVG import failed: ${it.message}")
                                }
                            )
                        }
                    }
                }
            }

            DisposableEffect(Unit) {
                val listener = Shizuku.OnRequestPermissionResultListener { _, grantResult ->
                    val granted = grantResult == PackageManager.PERMISSION_GRANTED
                    shizukuReadyFlow.value = granted
                    if (granted) {
                        val cfg = currentConfig
                        if (StatusBarOverlayService.isRunning && cfg.autoHideStockIcons) {
                            val yielding = cfg.shouldYieldLeftToNativeNowBar(
                                hasLiveActivity = StatusCraftNotificationListener.hasNativeNowBarActivity,
                                hasScreenRecording = StatusCraftNotificationListener.hasActiveScreenRecording,
                                hasScreenRecordingPill = StatusCraftNotificationListener.hasScreenRecordingPill
                            )
                            shizukuBridge.hideReplacedStockIcons(
                                packageName = packageName,
                                blacklist = cfg.effectiveBlacklistString(),
                                hideClock = cfg.shouldHideStockClock() && !yielding,
                                replaceStockNotifications = cfg.shouldReplaceStockNotifications() && !yielding,
                                hideStockBatteryPercent = cfg.shouldHideStockBatteryPercentInQs(),
                                includePixelBatteryKey = cfg.quickSettings.pixelCompat
                            ) { res ->
                                runOnUiThread {
                                    vm.setStatusMessage(
                                        res.fold(
                                            onSuccess = { "Shizuku authorized · stock icons hidden automatically!" },
                                            onFailure = { "Shizuku authorized (auto-hide failed: ${it.message})" }
                                        )
                                    )
                                }
                            }
                        } else {
                            vm.setStatusMessage("Shizuku authorized!")
                        }
                    } else {
                        vm.setStatusMessage("Shizuku permission denied.")
                    }
                }
                Shizuku.addRequestPermissionResultListener(listener)
                onDispose { Shizuku.removeRequestPermissionResultListener(listener) }
            }

            val darkTheme = isSystemInDarkTheme()
            val colorScheme = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (darkTheme) dynamicDarkColorScheme(this@MainActivity)
                else dynamicLightColorScheme(this@MainActivity)
            } else {
                if (darkTheme) {
                    darkColorScheme(
                        primary = Color(0xFF3E95FF),
                        onPrimary = Color.White,
                        primaryContainer = Color(0xFF0E3A6E),
                        onPrimaryContainer = Color(0xFFD6E9FF),
                        background = Color(0xFF010102),
                        surface = Color(0xFF17171A),
                        surfaceVariant = Color(0xFF222228)
                    )
                } else {
                    lightColorScheme(
                        primary = Color(0xFF0381FE),
                        onPrimary = Color.White,
                        primaryContainer = Color(0xFFDCEBFF),
                        onPrimaryContainer = Color(0xFF002B5C),
                        background = Color(0xFFF2F4F7),
                        surface = Color(0xFFFFFFFF),
                        surfaceVariant = Color(0xFFE6EAF0)
                    )
                }
            }
            val oneUiShapes = remember {
                Shapes(
                    extraSmall = RoundedCornerShape(12.dp),
                    small = RoundedCornerShape(16.dp),
                    medium = RoundedCornerShape(22.dp),
                    large = RoundedCornerShape(28.dp),
                    extraLarge = RoundedCornerShape(32.dp)
                )
            }
            val expressiveTypography = remember {
                Typography(
                    displaySmall = TextStyle(
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 30.sp,
                        lineHeight = 36.sp,
                        letterSpacing = (-0.6).sp
                    ),
                    headlineMedium = TextStyle(
                        fontWeight = FontWeight.Bold,
                        fontSize = 24.sp,
                        lineHeight = 30.sp,
                        letterSpacing = (-0.4).sp
                    ),
                    titleLarge = TextStyle(
                        fontWeight = FontWeight.Bold,
                        fontSize = 19.sp,
                        lineHeight = 24.sp,
                        letterSpacing = (-0.25).sp
                    ),
                    titleMedium = TextStyle(
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 16.sp,
                        lineHeight = 22.sp,
                        letterSpacing = (-0.15).sp
                    ),
                    titleSmall = TextStyle(
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        lineHeight = 19.sp,
                        letterSpacing = (-0.1).sp
                    ),
                    bodyLarge = TextStyle(
                        fontWeight = FontWeight.Normal,
                        fontSize = 14.sp,
                        lineHeight = 19.sp,
                        letterSpacing = 0.sp
                    ),
                    bodyMedium = TextStyle(
                        fontWeight = FontWeight.Normal,
                        fontSize = 13.sp,
                        lineHeight = 17.sp,
                        letterSpacing = 0.sp
                    ),
                    bodySmall = TextStyle(
                        fontWeight = FontWeight.Normal,
                        fontSize = 11.5.sp,
                        lineHeight = 15.5.sp,
                        letterSpacing = 0.1.sp
                    ),
                    labelLarge = TextStyle(
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        letterSpacing = 0.1.sp
                    ),
                    labelMedium = TextStyle(
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        letterSpacing = 0.45.sp
                    )
                )
            }
            MaterialTheme(
                colorScheme = colorScheme,
                shapes = oneUiShapes,
                typography = expressiveTypography
            ) {
                StatusCraftScreen(
                    config = config,
                    userPresets = userPresets,
                    autoSwitchConfig = autoSwitchConfig,
                    autoSwitchLastName = autoSwitchLastName,
                    autoSwitchLastMs = autoSwitchLastMs,
                    shizukuReady = shizukuReady,
                    overlayRunning = overlayRunning,
                    qsAccessibilityActive = qsAccessibilityActive,
                    qsShadeExpanded = qsShadeExpanded,
                    hasBluetoothPerm = hasBluetoothPerm,
                    hasLocationPerm = hasLocationPerm,
                    liveWeather = liveWeather,
                    setupHealth = setupHealth,
                    setupChecklistDismissed = setupChecklistDismissed,
                    onDismissSetupChecklist = {
                        vm.setSetupChecklistDismissed(true)
                    },
                    onRefreshSetupHealth = {
                        if (::shizukuBridge.isInitialized) {
                            shizukuReadyFlow.value = shizukuBridge.hasShizukuPermission()
                        }
                        refreshSetupHealthNow()
                        emitShadeFeedback(
                            "Setup Health re-checked · ${setupHealthFlow.value.corePassedCount}/${setupHealthFlow.value.coreTotalCount} core ready",
                            true
                        )
                    },
                    onGrantOverlayPerm = {
                        if (Settings.canDrawOverlays(this@MainActivity)) {
                            refreshSetupHealthNow()
                            emitShadeFeedback("Appear on top permission is already active!", true)
                        } else if (shizukuBridge.hasShizukuPermission()) {
                            shizukuBridge.runShellAsync("appops set $packageName SYSTEM_ALERT_WINDOW allow") {
                                runOnUiThread {
                                    refreshSetupHealthNow()
                                    if (Settings.canDrawOverlays(this@MainActivity)) {
                                        emitShadeFeedback("Appear on top granted via Shizuku!", true)
                                    } else {
                                        startActivity(
                                            Intent(
                                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                                Uri.parse("package:$packageName")
                                            )
                                        )
                                    }
                                }
                            }
                        } else {
                            emitShadeFeedback("Enable 'Appear on top' for StatusCraft Studio.", true)
                            startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:$packageName")
                                )
                            )
                        }
                    },
                    onOpenNotificationAccess = {
                        emitShadeFeedback("Enable 'StatusCraft Studio' under Notification access.", true)
                        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    },
                    onFixBatteryOptimization = {
                        val pm = getSystemService(POWER_SERVICE) as? PowerManager
                        if (pm?.isIgnoringBatteryOptimizations(packageName) == true) {
                            refreshSetupHealthNow()
                            emitShadeFeedback("Unrestricted battery is already active!", true)
                        } else if (shizukuBridge.hasShizukuPermission()) {
                            shizukuBridge.runShellAsync("dumpsys deviceidle whitelist +$packageName") {
                                runOnUiThread {
                                    refreshSetupHealthNow()
                                    val nowOk = pm?.isIgnoringBatteryOptimizations(packageName) == true
                                    if (nowOk) {
                                        emitShadeFeedback("Added StatusCraft to Unrestricted Battery via Shizuku!", true)
                                    } else {
                                        emitShadeFeedback("Set Battery → Unrestricted for StatusCraft Studio.", true)
                                        startActivity(
                                            Intent(
                                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                Uri.parse("package:$packageName")
                                            )
                                        )
                                    }
                                }
                            }
                        } else {
                            emitShadeFeedback("Open Battery → set to Unrestricted so One UI doesn't put StatusCraft to sleep.", true)
                            runCatching {
                                startActivity(
                                    Intent(
                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.parse("package:$packageName")
                                    )
                                )
                            }.onFailure {
                                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                            }
                        }
                    },
                    onRequestPostNotificationsPerm = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            postNotifOnlyLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            refreshSetupHealthNow()
                        }
                    },
                    onRequestPhoneStatePerm = {
                        phoneStatePermLauncher.launch(Manifest.permission.READ_PHONE_STATE)
                    },
                    statusMessage = statusMessage,
                    shadeFeedbackMessage = shadeFeedbackMessage,
                    shadeFeedbackSuccess = shadeFeedbackSuccess,
                    shadeFeedbackNonce = shadeFeedbackNonce,
                    qsCutoutDetectCountdownSec = qsCutoutDetectCountdownSec,
                    qsCutoutDetectStatus = qsCutoutDetectStatus,
                    onStartQsCutoutDetect = {
                        if (qsCutoutDetectCountdownSec > 0) {
                            qsCutoutDetectRunnable?.let { mainUiHandler.removeCallbacks(it) }
                            qsCutoutDetectRunnable = null
                            qsCutoutDetectCountdownSec = 0
                            qsCutoutDetectStatus = "Button detection cancelled."
                        } else if (qsCutoutDetectCountdownSec == -1) {
                            // Scan already in progress
                        } else if (!shizukuBridge.hasShizukuPermission()) {
                            qsCutoutDetectStatus = "Authorize Shizuku first to auto-detect exact QS button bounds."
                            emitShadeFeedback("Authorize Shizuku first to detect exact QS button bounds.", false)
                        } else {
                            qsCutoutDetectRunnable?.let { mainUiHandler.removeCallbacks(it) }
                            qsCutoutDetectCountdownSec = 5
                            qsCutoutDetectStatus = "Pull down Quick Settings now — scanning in 5s…"
                            Toast.makeText(
                                this@MainActivity,
                                "Pull down full Quick Settings — scanning in 5s…",
                                Toast.LENGTH_SHORT
                            ).show()
                            var remaining = 5
                            val ticker = object : Runnable {
                                override fun run() {
                                    remaining -= 1
                                    if (remaining > 0) {
                                        qsCutoutDetectCountdownSec = remaining
                                        qsCutoutDetectStatus = "Pull down Quick Settings now — scanning in ${remaining}s…"
                                        mainUiHandler.postDelayed(this, 1000L)
                                    } else {
                                        qsCutoutDetectRunnable = null
                                        qsCutoutDetectCountdownSec = -1
                                        qsCutoutDetectStatus = "Scanning Quick Settings buttons via Shizuku…"
                                        shizukuBridge.dumpSystemUiHierarchy { res ->
                                            res.fold(
                                                onSuccess = { xmlOut ->
                                                    vm.runIo {
                                                        val parsed = QsCutoutAligner.parseSystemUiHierarchy(xmlOut, appCtx)
                                                        vm.postMain {
                                                            qsCutoutDetectCountdownSec = 0
                                                            val detected = parsed.metrics
                                                            if (detected != null) {
                                                                val latest = currentConfig
                                                                val nextHb = latest.quickSettings.headerBanner.copy(
                                                                    preserveActionButtons = true,
                                                                    autoAlignCutout = false,
                                                                    cutoutTopDp = detected.topDp,
                                                                    cutoutWidthDp = detected.widthDp,
                                                                    cutoutHeightDp = detected.heightDp,
                                                                    cutoutRightMarginDp = detected.rightMarginDp,
                                                                    leftCutoutLeftMarginDp = detected.leftMarginDp ?: latest.quickSettings.headerBanner.leftCutoutLeftMarginDp,
                                                                    leftCutoutWidthDp = detected.leftWidthDp ?: latest.quickSettings.headerBanner.leftCutoutWidthDp,
                                                                    leftCutoutHeightDp = detected.leftHeightDp ?: latest.quickSettings.headerBanner.leftCutoutHeightDp
                                                                )
                                                                val updated = latest.copy(
                                                                    quickSettings = latest.quickSettings.copy(headerBanner = nextHb)
                                                                )
                                                                vm.saveConfigAsync(updated)
                                                                OverlayRenderBus.updateConfig(updated)
                                                                val datePart = if (detected.leftMarginDp != null && detected.leftWidthDp != null) {
                                                                    " · Date L=${detected.leftMarginDp}dp W=${detected.leftWidthDp}dp"
                                                                } else {
                                                                    ""
                                                                }
                                                                val summary = "Aligned! Y=${detected.topDp}dp · W=${detected.widthDp}dp · H=${detected.heightDp}dp · R=${detected.rightMarginDp}dp$datePart"
                                                                qsCutoutDetectStatus = parsed.note?.let { "$summary ($it)" } ?: summary
                                                                emitShadeFeedback(summary, true)
                                                                Toast.makeText(this@MainActivity, summary, Toast.LENGTH_LONG).show()
                                                            } else {
                                                                val errMsg = parsed.errorMessage
                                                                    ?: "Could not detect Quick Settings buttons. Pull down Quick Panel before the 5s timer ends."
                                                                qsCutoutDetectStatus = errMsg
                                                                emitShadeFeedback(errMsg, false)
                                                                Toast.makeText(this@MainActivity, errMsg, Toast.LENGTH_LONG).show()
                                                            }
                                                        }
                                                    }
                                                },
                                                onFailure = { err ->
                                                    vm.postMain {
                                                        qsCutoutDetectCountdownSec = 0
                                                        val errMsg = "Shizuku scan failed: ${err.message ?: "Unknown error"}"
                                                        qsCutoutDetectStatus = errMsg
                                                        emitShadeFeedback(errMsg, false)
                                                        Toast.makeText(this@MainActivity, errMsg, Toast.LENGTH_LONG).show()
                                                    }
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                            qsCutoutDetectRunnable = ticker
                            mainUiHandler.postDelayed(ticker, 1000L)
                        }
                    },
                    onDismissShadeFeedback = { vm.dismissShadeFeedback() },
                    onSaveUserPreset = { name ->
                        vm.saveUserPreset(name, vm.config.value) { displayName ->
                            emitShadeFeedback("Saved preset '$displayName'!", true)
                        }
                    },
                    onApplyUserPreset = { preset ->
                        vm.runIo {
                            val res = runCatching { ConfigStore.fromJson(preset.configJson) }
                            vm.postMain {
                                res.fold(
                                    onSuccess = { parsed ->
                                        applyBulkConfig(parsed)
                                        emitShadeFeedback("Applied saved preset '${preset.name}'.", true)
                                    },
                                    onFailure = { err ->
                                        emitShadeFeedback("Could not apply preset: ${err.message}", false)
                                    }
                                )
                            }
                        }
                    },
                    onDeleteUserPreset = { id ->
                        vm.deleteUserPreset(id) {
                            emitShadeFeedback("Deleted saved preset.", true)
                        }
                    },
                    onUpdateAutoSwitchConfig = { nextRule ->
                        val prevRule = autoSwitchConfig
                        vm.updateAutoSwitchConfig(nextRule)
                        if (nextRule.enabled) {
                            val activeSlot = PresetAutoSwitchEngine.resolveActiveSlot(this@MainActivity, nextRule)
                            val prevActiveRef = if (activeSlot == "dark") prevRule.darkPresetRef else prevRule.lightPresetRef
                            val nextActiveRef = if (activeSlot == "dark") nextRule.darkPresetRef else nextRule.lightPresetRef
                            val shouldApplyNow = !prevRule.enabled ||
                                prevRule.mode != nextRule.mode ||
                                prevRule.dayStartMinute != nextRule.dayStartMinute ||
                                prevRule.nightStartMinute != nextRule.nightStartMinute ||
                                prevActiveRef != nextActiveRef
                            if (shouldApplyNow && nextActiveRef.isNotBlank()) {
                                val snapshotCfg = currentConfig
                                vm.runIo {
                                    val switched = PresetAutoSwitchEngine.evaluateAndResolveSwitch(
                                        context = appCtx,
                                        currentConfig = snapshotCfg,
                                        force = true
                                    )
                                    val appliedMs = if (switched != null) ConfigStore.getLastAutoSwitchAppliedMs(appCtx) else 0L
                                    vm.postMain {
                                        switched?.let { (switchedCfg, label) ->
                                            applyBulkConfig(switchedCfg)
                                            vm.updateAutoSwitchLast(label, appliedMs)
                                            emitShadeFeedback("Auto-Switch applied '$label'.", true)
                                        }
                                    }
                                }
                            }
                        }
                    },
                    onApplyAutoSwitchNow = {
                        val rule = autoSwitchConfig
                        val presetsSnapshot = userPresets
                        val snapshotCfg = currentConfig
                        val eval = PresetAutoSwitchEngine.evaluate(this@MainActivity, rule, presetsSnapshot)
                        if (eval.targetRef.isBlank()) {
                            emitShadeFeedback(
                                "No preset assigned for ${if (eval.activeSlot == "dark") "Dark / Night" else "Light / Day"} yet.",
                                false
                            )
                        } else {
                            vm.runIo {
                                val built = PresetAutoSwitchEngine.buildSwitchedConfig(
                                    ref = eval.targetRef,
                                    currentConfig = snapshotCfg,
                                    userPresets = presetsSnapshot,
                                    preserveCalibrationAndPersonal = rule.preserveCalibrationAndPersonal
                                )
                                val appliedMs = if (built != null) {
                                    val nowMs = System.currentTimeMillis()
                                    ConfigStore.recordAutoSwitchApplied(appCtx, eval.activeSlot, built.second, nowMs)
                                    nowMs
                                } else {
                                    0L
                                }
                                vm.postMain {
                                    if (built != null) {
                                        val (switchedCfg, label) = built
                                        applyBulkConfig(switchedCfg)
                                        vm.updateAutoSwitchLast(label, appliedMs)
                                        emitShadeFeedback("Applied matching preset '$label'!", true)
                                    } else {
                                        emitShadeFeedback("Selected preset could not be loaded.", false)
                                    }
                                }
                            }
                        }
                    },
                    onShareUserPreset = { preset ->
                        vm.runIo {
                            val res = runCatching {
                                val presetCfg = ConfigStore.fromJson(preset.configJson)
                                val opts = ConfigShareOptions(
                                    name = preset.name,
                                    includePersonalAndCalibration = false,
                                    embedCustomBanner = false
                                )
                                val bundle = ConfigShareManager.buildBundleJson(appCtx, presetCfg, opts)
                                ConfigShareManager.writeTempShareFile(appCtx, preset.name, bundle)
                            }
                            vm.postMain {
                                res.fold(
                                    onSuccess = { (file, uri) ->
                                        val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                            type = "application/json"
                                            putExtra(Intent.EXTRA_STREAM, uri)
                                            putExtra(Intent.EXTRA_SUBJECT, "StatusCraft Setup: ${preset.name}")
                                            putExtra(Intent.EXTRA_TEXT, "StatusCraft Studio preset '${preset.name}' — tap to import in StatusCraft Studio.")
                                            clipData = ClipData.newRawUri(file.name, uri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        startActivity(Intent.createChooser(sendIntent, "Share ${preset.name}"))
                                    },
                                    onFailure = { err ->
                                        emitShadeFeedback("Could not share preset: ${err.message}", false)
                                    }
                                )
                            }
                        }
                    },
                    pendingImportPreview = pendingImportPreview,
                    canUndoLastImport = preImportBackupConfig != null,
                    onDismissImportPreview = { vm.setPendingImportPreview(null) },
                    onConfirmApplyImport = { parsed, keepCalibration, keepPersonal ->
                        val backup = vm.config.value
                        vm.setPreImportBackupConfig(backup)
                        vm.setPendingImportPreview(null)
                        vm.runIo {
                            val merged = ConfigShareManager.materializeImportConfig(
                                context = appCtx,
                                parsed = parsed,
                                currentConfig = backup,
                                keepDeviceCalibration = keepCalibration,
                                keepPersonalSettings = keepPersonal
                            )
                            vm.postMain {
                                applyBulkConfig(merged)
                                emitShadeFeedback("Applied '${parsed.name}'! Tap Undo in Backup & Export to revert.", true)
                            }
                        }
                    },
                    onSaveImportAsPreset = { parsed, keepCalibration, keepPersonal ->
                        val currentCfg = vm.config.value
                        vm.setPendingImportPreview(null)
                        vm.runIo {
                            val merged = ConfigShareManager.materializeImportConfig(
                                context = appCtx,
                                parsed = parsed,
                                currentConfig = currentCfg,
                                keepDeviceCalibration = keepCalibration,
                                keepPersonalSettings = keepPersonal
                            )
                            val updated = ConfigStore.saveUserPreset(appCtx, parsed.name, merged)
                            runCatching { AutomationShortcutManager.syncDynamicShortcuts(appCtx) }
                            vm.postMain {
                                vm.setUserPresets(updated)
                                emitShadeFeedback("Saved '${parsed.name}' to My Saved Presets!", true)
                            }
                        }
                    },
                    onUndoLastImport = {
                        val prev = preImportBackupConfig
                        if (prev != null) {
                            applyBulkConfig(prev)
                            vm.setPreImportBackupConfig(null)
                            emitShadeFeedback("Restored your previous StatusCraft setup!", true)
                        }
                    },
                    onShareConfigFile = { options ->
                        val currentCfg = vm.config.value
                        val title = options.name.trim().ifBlank { "StatusCraft Setup" }
                        vm.runIo {
                            val res = runCatching {
                                val bundle = ConfigShareManager.buildBundleJson(appCtx, currentCfg, options)
                                ConfigShareManager.writeTempShareFile(appCtx, title, bundle)
                            }
                            vm.postMain {
                                res.fold(
                                    onSuccess = { (file, uri) ->
                                        val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                            type = "application/json"
                                            putExtra(Intent.EXTRA_STREAM, uri)
                                            putExtra(Intent.EXTRA_SUBJECT, "StatusCraft Setup: $title")
                                            putExtra(
                                                Intent.EXTRA_TEXT,
                                                "StatusCraft Studio setup '$title' — open this file with StatusCraft Studio to import."
                                            )
                                            clipData = ClipData.newRawUri(file.name, uri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        startActivity(Intent.createChooser(sendIntent, "Share $title"))
                                    },
                                    onFailure = { err ->
                                        emitShadeFeedback("Share file failed: ${err.message}", false)
                                    }
                                )
                            }
                        }
                    },
                    onSaveConfigFile = { options ->
                        val currentCfg = vm.config.value
                        vm.runIo {
                            val res = runCatching {
                                ConfigShareManager.buildBundleJson(appCtx, currentCfg, options)
                            }
                            vm.postMain {
                                res.fold(
                                    onSuccess = { bundle ->
                                        vm.setPendingSaveBundleJson(bundle)
                                        createDocumentLauncher.launch(ConfigShareManager.suggestedFileName(options.name))
                                    },
                                    onFailure = { err ->
                                        vm.setPendingSaveBundleJson(null)
                                        emitShadeFeedback("Could not start file save: ${err.message}", false)
                                    }
                                )
                            }
                        }
                    },
                    onCopyShareCode = { options ->
                        val currentCfg = vm.config.value
                        vm.runIo {
                            val res = runCatching { ConfigShareManager.buildCompactShareCode(currentCfg, options) }
                            vm.postMain {
                                res.fold(
                                    onSuccess = { code ->
                                        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("StatusCraft Share Code", code))
                                        emitShadeFeedback("Copied compact Share Code (${code.length} chars) to clipboard!", true)
                                    },
                                    onFailure = { err ->
                                        emitShadeFeedback("Could not build share code: ${err.message}", false)
                                    }
                                )
                            }
                        }
                    },
                    onShareShareCode = { options ->
                        val currentCfg = vm.config.value
                        val title = options.name.trim().ifBlank { "StatusCraft Setup" }
                        vm.runIo {
                            val res = runCatching { ConfigShareManager.buildShareCodeMessage(currentCfg, options) }
                            vm.postMain {
                                res.fold(
                                    onSuccess = { msg ->
                                        val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_SUBJECT, "StatusCraft Setup: $title")
                                            putExtra(Intent.EXTRA_TEXT, msg)
                                        }
                                        startActivity(Intent.createChooser(sendIntent, "Share Setup Code"))
                                    },
                                    onFailure = { err ->
                                        emitShadeFeedback("Could not share code: ${err.message}", false)
                                    }
                                )
                            }
                        }
                    },
                    onImportFromClipboard = {
                        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                        val clip = cm.primaryClip
                        val text = if (clip != null && clip.itemCount > 0) {
                            clip.getItemAt(0)?.coerceToText(this@MainActivity)?.toString().orEmpty()
                        } else {
                            ""
                        }
                        if (text.isBlank()) {
                            emitShadeFeedback("Clipboard is empty. Copy a Share Code (SC1:...) or config JSON first.", false)
                        } else {
                            openImportPreview(text)
                        }
                    },
                    onImportConfigJson = { jsonText ->
                        openImportPreview(jsonText)
                    },
                    onPickConfigJsonFile = {
                        jsonPickerLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream", "*/*"))
                    },
                    onRequestBluetoothPerm = {
                        btPermLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                    },
                    onRequestLocationPerm = {
                        locationPermLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                    },
                    onLookupWeatherCity = { cityQuery ->
                        val trimmed = cityQuery.trim()
                        if (trimmed.isEmpty()) {
                            emitShadeFeedback("Enter a city name or ZIP code first.", false)
                        } else {
                            emitShadeFeedback("Looking up '$trimmed'...", true)
                            LiveWeatherRepository.geocodeCityAsync(trimmed) { geoRes ->
                                runOnUiThread {
                                    geoRes.fold(
                                        onSuccess = { geo ->
                                            val updatedWb = currentConfig.weatherBadge.copy(
                                                locationMode = "manual",
                                                manualCity = trimmed,
                                                latitude = geo.latitude,
                                                longitude = geo.longitude,
                                                resolvedLocationName = geo.displayName
                                            )
                                            val nextCfg = currentConfig.copy(weatherBadge = updatedWb)
                                            vm.saveConfigAsync(nextCfg)
                                            OverlayRenderBus.updateConfig(nextCfg)
                                            LiveWeatherRepository.fetchWeather(
                                                context = this@MainActivity,
                                                weatherCfg = updatedWb,
                                                force = true
                                            ) { wRes ->
                                                runOnUiThread {
                                                    wRes.fold(
                                                        onSuccess = {
                                                            emitShadeFeedback("Live weather synced for ${geo.displayName}!", true)
                                                        },
                                                        onFailure = { err ->
                                                            emitShadeFeedback("Saved ${geo.displayName}, fetch failed: ${err.message}", false)
                                                        }
                                                    )
                                                }
                                            }
                                        },
                                        onFailure = { err ->
                                            emitShadeFeedback(err.message ?: "City lookup failed.", false)
                                        }
                                    )
                                }
                            }
                        }
                    },
                    onRefreshWeatherNow = {
                        emitShadeFeedback("Refreshing live weather...", true)
                        LiveWeatherRepository.fetchWeather(
                            context = this@MainActivity,
                            weatherCfg = currentConfig.weatherBadge,
                            force = true
                        ) { res ->
                            runOnUiThread {
                                res.fold(
                                    onSuccess = { snap ->
                                        emitShadeFeedback("Weather updated (${snap.locationName.ifBlank { "Live" }})", true)
                                    },
                                    onFailure = { err ->
                                        emitShadeFeedback(err.message ?: "Weather refresh failed.", false)
                                    }
                                )
                            }
                        }
                    },
                    onUpdateConfig = { next: StatusBarConfig ->
                        val prev = vm.config.value
                        vm.scheduleConfigSave(next)
                        OverlayRenderBus.updateConfig(next)
                        if (next.weatherBadge.enabled && (
                                !prev.weatherBadge.enabled ||
                                    next.weatherBadge.locationMode != prev.weatherBadge.locationMode
                            )
                        ) {
                            LiveWeatherRepository.fetchWeather(
                                context = this@MainActivity,
                                weatherCfg = next.weatherBadge,
                                force = false
                            )
                        }
                        if (next.quickSettings.enabled != prev.quickSettings.enabled) {
                            if (!next.quickSettings.enabled) {
                                emitShadeFeedback(
                                    "Stock shade restored · Native Quick Settings header active",
                                    true
                                )
                            } else if (QuickSettingsOverlayService.isActive) {
                                emitShadeFeedback(
                                    "Custom Quick Settings carry-over active · Icons float above shades",
                                    true
                                )
                            } else if (shizukuBridge.hasShizukuPermission()) {
                                shizukuBridge.enableQuickSettingsOverlayService(packageName) { res ->
                                    runOnUiThread {
                                        res.fold(
                                            onSuccess = {
                                                emitShadeFeedback(
                                                    "Quick Settings carry-over enabled via Shizuku!",
                                                    true
                                                )
                                            },
                                            onFailure = {
                                                emitShadeFeedback(
                                                    "Enable StatusCraft Quick Settings Overlay in Accessibility Settings.",
                                                    false
                                                )
                                            }
                                        )
                                    }
                                }
                            } else {
                                emitShadeFeedback(
                                    "Carry-over enabled · Turn on StatusCraft Quick Settings Overlay below",
                                    true
                                )
                            }
                        }
                        if (StatusBarOverlayService.isRunning && shizukuBridge.hasShizukuPermission()) {
                            val yielding = next.shouldYieldLeftToNativeNowBar(
                                hasLiveActivity = StatusCraftNotificationListener.hasNativeNowBarActivity,
                                hasScreenRecording = StatusCraftNotificationListener.hasActiveScreenRecording,
                                hasScreenRecordingPill = StatusCraftNotificationListener.hasScreenRecordingPill
                            )
                            if (next.autoHideStockIcons && !prev.autoHideStockIcons) {
                                shizukuBridge.hideReplacedStockIcons(
                                    packageName = packageName,
                                    blacklist = next.effectiveBlacklistString(),
                                    hideClock = next.shouldHideStockClock() && !yielding,
                                    replaceStockNotifications = next.shouldReplaceStockNotifications() && !yielding,
                                    hideStockBatteryPercent = next.shouldHideStockBatteryPercentInQs(),
                                    includePixelBatteryKey = next.quickSettings.pixelCompat
                                ) { res ->
                                    runOnUiThread {
                                        res.fold(
                                            onSuccess = { emitShadeFeedback("Auto-hid replaced stock icons.", true) },
                                            onFailure = { emitShadeFeedback("Auto-hide error: ${it.message}", false) }
                                        )
                                    }
                                }
                            } else if (!next.autoHideStockIcons && prev.autoHideStockIcons) {
                                shizukuBridge.restoreStockStatusBar { res ->
                                    runOnUiThread {
                                        res.fold(
                                            onSuccess = { emitShadeFeedback("Auto-hide off · stock icons restored.", true) },
                                            onFailure = { emitShadeFeedback("Restore error: ${it.message}", false) }
                                        )
                                    }
                                }
                            } else if (
                                next.autoHideStockIcons && (
                                    next.effectiveBlacklistString() != prev.effectiveBlacklistString() ||
                                        next.shouldHideStockClock() != prev.shouldHideStockClock() ||
                                        next.shouldReplaceStockNotifications() != prev.shouldReplaceStockNotifications() ||
                                        next.usesStatusCraftLivePill() != prev.usesStatusCraftLivePill() ||
                                        next.dualStatusBar.yieldScreenRecordingToNativeNowBar != prev.dualStatusBar.yieldScreenRecordingToNativeNowBar ||
                                        next.dualStatusBar.hideAllNotificationIcons != prev.dualStatusBar.hideAllNotificationIcons ||
                                        next.shouldHideStockBatteryPercentInQs() != prev.shouldHideStockBatteryPercentInQs() ||
                                        next.quickSettings.pixelCompat != prev.quickSettings.pixelCompat
                                )
                            ) {
                                shizukuBridge.hideReplacedStockIcons(
                                    packageName = packageName,
                                    blacklist = next.effectiveBlacklistString(),
                                    hideClock = next.shouldHideStockClock() && !yielding,
                                    replaceStockNotifications = next.shouldReplaceStockNotifications() && !yielding,
                                    hideStockBatteryPercent = next.shouldHideStockBatteryPercentInQs(),
                                    includePixelBatteryKey = next.quickSettings.pixelCompat
                                ) { }
                            }
                        }
                    },
                    onImportActiveBlacklistSlots = {
                        if (!shizukuBridge.hasShizukuPermission()) {
                            emitShadeFeedback("Authorize Shizuku first to import active QS icon slots.", false)
                        } else {
                            shizukuBridge.readCurrentIconBlacklist { res ->
                                runOnUiThread {
                                    res.fold(
                                        onSuccess = { found ->
                                            if (found.isEmpty()) {
                                                emitShadeFeedback(
                                                    "No slots found in icon_blacklist. Toggle a rogue icon off in QuickStar once, then tap Import.",
                                                    false
                                                )
                                            } else {
                                                val builtIn = StatusBarConfig.SAMSUNG_QS_INDICATOR_SLOTS.toSet()
                                                val latestCfg = vm.config.value
                                                val existingExtra = latestCfg.quickSettings.extraHiddenSlots
                                                    .map { it.trim().lowercase() }
                                                    .toSet()
                                                val newlyDiscovered = found.filter { it !in builtIn && it !in existingExtra }
                                                if (newlyDiscovered.isEmpty()) {
                                                    emitShadeFeedback(
                                                        "All ${found.size} active slots are already covered by StatusCraft!",
                                                        true
                                                    )
                                                } else {
                                                    val merged = (latestCfg.quickSettings.extraHiddenSlots + newlyDiscovered).distinct()
                                                    val updated = latestCfg.copy(
                                                        quickSettings = latestCfg.quickSettings.copy(extraHiddenSlots = merged)
                                                    )
                                                    vm.saveConfigAsync(updated)
                                                    OverlayRenderBus.updateConfig(updated)
                                                    if (StatusBarOverlayService.isRunning && updated.autoHideStockIcons) {
                                                        val yielding = updated.shouldYieldLeftToNativeNowBar(
                                                            hasLiveActivity = StatusCraftNotificationListener.hasNativeNowBarActivity,
                                                            hasScreenRecording = StatusCraftNotificationListener.hasActiveScreenRecording,
                                                            hasScreenRecordingPill = StatusCraftNotificationListener.hasScreenRecordingPill
                                                        )
                                                        shizukuBridge.hideReplacedStockIcons(
                                                            packageName = packageName,
                                                            blacklist = updated.effectiveBlacklistString(),
                                                            hideClock = updated.shouldHideStockClock() && !yielding,
                                                            replaceStockNotifications = updated.shouldReplaceStockNotifications() && !yielding,
                                                            hideStockBatteryPercent = updated.shouldHideStockBatteryPercentInQs(),
                                                            includePixelBatteryKey = updated.quickSettings.pixelCompat
                                                        ) { }
                                                    }
                                                    emitShadeFeedback(
                                                        "Saved ${newlyDiscovered.size} new slot(s): ${newlyDiscovered.joinToString(", ")}",
                                                        true
                                                    )
                                                }
                                            }
                                        },
                                        onFailure = { err ->
                                            emitShadeFeedback("Could not read icon_blacklist: ${err.message}", false)
                                        }
                                    )
                                }
                            }
                        }
                    },
                    onEnableQuickSettingsOverlay = {
                        if (shizukuBridge.hasShizukuPermission()) {
                            shizukuBridge.enableQuickSettingsOverlayService(packageName) { res ->
                                runOnUiThread {
                                    res.fold(
                                        onSuccess = {
                                            emitShadeFeedback(
                                                "Quick Settings Panel overlay active! Pull down Quick Settings to verify.",
                                                true
                                            )
                                        },
                                        onFailure = {
                                            emitShadeFeedback(
                                                "Shizuku QS setup failed: ${it.message}. Use Accessibility Settings below.",
                                                false
                                            )
                                        }
                                    )
                                }
                            }
                        } else {
                            emitShadeFeedback(
                                "Enable 'StatusCraft Quick Settings Overlay' in Accessibility → Installed apps.",
                                true
                            )
                            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        }
                    },
                    onOpenAccessibilitySettings = {
                        vm.setStatusMessage("Turn on 'StatusCraft Quick Settings Overlay' under Installed apps.")
                        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    },
                    onResetConfig = {
                        val defaultCfg = ConfigStore.defaultExportedConfig()
                        applyBulkConfig(defaultCfg)
                        vm.setStatusMessage("Reset settings to exported web studio configuration.")
                    },
                    onAuthorizeShizuku = {
                        if (!shizukuBridge.isShizukuAvailable()) {
                            vm.setStatusMessage("Start Shizuku via Wireless Debugging first.")
                        } else {
                            shizukuBridge.requestPermission()
                        }
                    },
                    onApplyBlacklist = {
                        if (!shizukuBridge.hasShizukuPermission()) {
                            vm.setStatusMessage("Authorize Shizuku first.")
                        } else {
                            val yielding = config.shouldYieldLeftToNativeNowBar(
                                hasLiveActivity = StatusCraftNotificationListener.hasNativeNowBarActivity,
                                hasScreenRecording = StatusCraftNotificationListener.hasActiveScreenRecording,
                                hasScreenRecordingPill = StatusCraftNotificationListener.hasScreenRecordingPill
                            )
                            shizukuBridge.applyOneUi9StatusBarBlacklist(
                                packageName = packageName,
                                blacklist = config.effectiveBlacklistString(),
                                hideClock = config.shouldHideStockClock() && !yielding,
                                replaceStockNotifications = config.shouldReplaceStockNotifications() && !yielding,
                                hideStockBatteryPercent = config.shouldHideStockBatteryPercentInQs(),
                                includePixelBatteryKey = config.quickSettings.pixelCompat
                            ) { res ->
                                runOnUiThread {
                                    vm.setStatusMessage(
                                        res.fold(
                                            onSuccess = { "Applied icon_blacklist via Shizuku!" },
                                            onFailure = { "Shizuku error: ${it.message}" }
                                        )
                                    )
                                }
                            }
                        }
                    },
                    onHideSystemIconsCmd = {
                        if (!shizukuBridge.hasShizukuPermission()) {
                            vm.setStatusMessage("Authorize Shizuku first.")
                        } else {
                            val yielding = config.shouldYieldLeftToNativeNowBar(
                                hasLiveActivity = StatusCraftNotificationListener.hasNativeNowBarActivity,
                                hasScreenRecording = StatusCraftNotificationListener.hasActiveScreenRecording,
                                hasScreenRecordingPill = StatusCraftNotificationListener.hasScreenRecordingPill
                            )
                            shizukuBridge.hideSystemIconsAndroid17(
                                hideClock = config.shouldHideStockClock() && !yielding,
                                hideNotifications = config.shouldReplaceStockNotifications() && !yielding
                            ) { res ->
                                runOnUiThread {
                                    vm.setStatusMessage(
                                        res.fold(
                                            onSuccess = { "Hidden stock status bar icons via cmd statusbar!" },
                                            onFailure = { "Shizuku error: ${it.message}" }
                                        )
                                    )
                                }
                            }
                        }
                    },
                    onRestoreSystemIconsCmd = {
                        if (!shizukuBridge.hasShizukuPermission()) {
                            vm.setStatusMessage("Authorize Shizuku first.")
                        } else {
                            shizukuBridge.restoreSystemIconsAndroid17 { res ->
                                runOnUiThread {
                                    vm.setStatusMessage(
                                        res.fold(
                                            onSuccess = { "Restored stock system icons via cmd statusbar." },
                                            onFailure = { "Shizuku error: ${it.message}" }
                                        )
                                    )
                                }
                            }
                        }
                    },
                    onToggleOverlay = {
                        if (StatusBarOverlayService.isRunning) {
                            vm.runIo { ConfigStore.setOverlayDesired(appCtx, false) }
                            stopService(Intent(this@MainActivity, StatusBarOverlayService::class.java))
                            if (config.autoHideStockIcons && shizukuBridge.hasShizukuPermission()) {
                                shizukuBridge.restoreStockStatusBar { res ->
                                    runOnUiThread {
                                        vm.setStatusMessage(
                                            res.fold(
                                                onSuccess = { "Overlay stopped · stock icons restored." },
                                                onFailure = { "Overlay stopped (restore error: ${it.message})" }
                                            )
                                        )
                                    }
                                }
                            } else {
                                vm.setStatusMessage("Overlay service stopped.")
                            }
                        } else if (
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            ContextCompat.checkSelfPermission(
                                this@MainActivity,
                                Manifest.permission.POST_NOTIFICATIONS
                            ) != PackageManager.PERMISSION_GRANTED
                        ) {
                            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            startOverlayFlow(config) { msg ->
                                vm.setStatusMessage(msg)
                            }
                        }
                    },
                    onRestoreStock = {
                        vm.runIo { ConfigStore.setOverlayDesired(appCtx, false) }
                        stopService(Intent(this@MainActivity, StatusBarOverlayService::class.java))
                        if (shizukuBridge.hasShizukuPermission()) {
                            shizukuBridge.restoreStockStatusBar { res ->
                                runOnUiThread {
                                    vm.setStatusMessage(
                                        res.fold(
                                            onSuccess = { "Restored stock status bar icons." },
                                            onFailure = { "Error restoring: ${it.message}" }
                                        )
                                    )
                                }
                            }
                        } else {
                            vm.setStatusMessage("Overlay stopped. Authorize Shizuku to restore icons.")
                        }
                    },
                    onPickSvgSlot = { slot ->
                        vm.setPendingSvgSlot(slot)
                        svgPickerLauncher.launch(arrayOf("image/svg+xml", "text/xml", "*/*"))
                    },
                    onShareText = { filename, text ->
                        val sendIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, filename)
                            putExtra(Intent.EXTRA_TEXT, text)
                        }
                        startActivity(Intent.createChooser(sendIntent, "Share $filename"))
                    },
                    onCopyText = { label, text ->
                        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText(label, text))
                        vm.setStatusMessage("Copied $label to clipboard.")
                    }
                )
            }
        }
    }

    private fun startOverlayFlow(cfg: StatusBarConfig, onStatus: (String) -> Unit) {
        if (!Settings.canDrawOverlays(this)) {
            if (shizukuBridge.hasShizukuPermission()) {
                shizukuBridge.runShellAsync("appops set $packageName SYSTEM_ALERT_WINDOW allow") {
                    runOnUiThread {
                        if (Settings.canDrawOverlays(this)) {
                            launchOverlayAndAutoHide(cfg, onStatus)
                        } else {
                            onStatus("Grant 'Appear on top' permission, then tap Start Overlay again.")
                            startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:$packageName")
                                )
                            )
                        }
                    }
                }
                return
            }
            onStatus("Grant 'Appear on top' permission, then tap Start Overlay again.")
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
            return
        }
        launchOverlayAndAutoHide(cfg, onStatus)
    }

    private fun launchOverlayAndAutoHide(cfg: StatusBarConfig, onStatus: (String) -> Unit) {
        startForegroundService(Intent(this, StatusBarOverlayService::class.java))
        if (cfg.quickSettings.enabled && !QuickSettingsOverlayService.isActive && shizukuBridge.hasShizukuPermission()) {
            shizukuBridge.enableQuickSettingsOverlayService(packageName) { }
        }
        if (cfg.autoHideStockIcons) {
            if (shizukuBridge.hasShizukuPermission()) {
                onStatus("Overlay started · hiding replaced stock icons...")
                val yielding = cfg.shouldYieldLeftToNativeNowBar(
                    hasLiveActivity = StatusCraftNotificationListener.hasNativeNowBarActivity,
                    hasScreenRecording = StatusCraftNotificationListener.hasActiveScreenRecording,
                    hasScreenRecordingPill = StatusCraftNotificationListener.hasScreenRecordingPill
                )
                shizukuBridge.hideReplacedStockIcons(
                    packageName = packageName,
                    blacklist = cfg.effectiveBlacklistString(),
                    hideClock = cfg.shouldHideStockClock() && !yielding,
                    replaceStockNotifications = cfg.shouldReplaceStockNotifications() && !yielding,
                    hideStockBatteryPercent = cfg.shouldHideStockBatteryPercentInQs(),
                    includePixelBatteryKey = cfg.quickSettings.pixelCompat
                ) { res ->
                    runOnUiThread {
                        onStatus(
                            res.fold(
                                onSuccess = {
                                    if (cfg.quickSettings.enabled) {
                                        "Overlay active (Status Bar + Quick Settings) · stock icons hidden."
                                    } else {
                                        "Overlay active · stock icons hidden automatically."
                                    }
                                },
                                onFailure = { "Overlay running (auto-hide failed: ${it.message})" }
                            )
                        )
                    }
                }
            } else if (shizukuBridge.isShizukuAvailable()) {
                onStatus("Overlay running! Authorize Shizuku to auto-hide stock icons & carry to Quick Settings.")
            } else {
                onStatus("Overlay running! Start Shizuku (or hide icons in QuickStar) to avoid overlap.")
            }
        } else {
            onStatus("StatusCraft overlay service running!")
        }
    }

    private fun resolveFileName(uri: Uri): String? {
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) {
                return cursor.getString(idx)
            }
        }
        return uri.lastPathSegment
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            BuiltInQsHeaderBanners.clearThumbnails()
        }
    }

    override fun onDestroy() {
        qsCutoutDetectRunnable?.let { mainUiHandler.removeCallbacks(it) }
        qsCutoutDetectRunnable = null
        viewModel.flushPendingConfigSave()
        mainUiHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
        shizukuBridge.release()
    }
}
