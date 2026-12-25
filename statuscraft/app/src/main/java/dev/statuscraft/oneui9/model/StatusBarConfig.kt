package dev.statuscraft.oneui9.model

import android.content.Context
import android.util.Base64
import dev.statuscraft.oneui9.svg.BuiltInIconPacks
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class IconBlacklistConfig(
    val mobile: Boolean = true,
    val wifi: Boolean = true,
    val battery: Boolean = true,
    val bluetooth: Boolean = false,
    val alarmClock: Boolean = false,
    val volume: Boolean = false,
    val nfc: Boolean = false,
    val vpn: Boolean = false
) {
    fun toBlacklistString(): String {
        val keys = mutableListOf<String>()
        if (mobile) keys.add("mobile")
        if (wifi) keys.add("wifi")
        if (battery) keys.add("battery")
        if (bluetooth) keys.add("bluetooth")
        if (alarmClock) keys.add("alarm_clock")
        if (volume) keys.add("volume")
        if (nfc) keys.add("nfc")
        if (vpn) keys.add("vpn")
        return keys.joinToString(",")
    }
}

/** Theme migration: legacy Tailwind-green charging colors become ember #FF5A26. */
private fun migrateChargingGreen(value: String?): String {
    val v = value?.trim().orEmpty()
    return if (v.isEmpty() || v.equals("#22C55E", ignoreCase = true)) "#FF5A26" else v
}

data class BatteryColorRules(
    val enabled: Boolean = false,
    val highThreshold: Int = 60,
    val midThreshold: Int = 30,
    val lowThreshold: Int = 15,
    val highColor: String = "#E5383B",
    val midColor: String = "#FF8A3D",
    val midLowColor: String = "#FF5A26",
    val lowColor: String = "#EF4444"
)

data class BatteryNeonGlowConfig(
    val enabled: Boolean = false,
    val intensity: Int = 8,
    val colorMode: String = "match_rules",
    val customColor: String = "#38BDF8"
)

data class IconAxisGeometry(
    val widthScale: Float = 1f,
    val heightScale: Float = 1f,
    val strokeScale: Float = 1f
)

data class IconGeometryConfig(
    val signal: IconAxisGeometry = IconAxisGeometry(),
    val battery: IconAxisGeometry = IconAxisGeometry()
)

data class IconVerticalAlignConfig(
    val signal: String = "center",
    val wifi: String = "center",
    val battery: String = "center"
)

data class QuickSettingsHeaderClockConfig(
    val enabled: Boolean = false,
    val layoutStyle: String = "stacked", // "stacked" | "split_divider" | "accent_inline" | "analog_dial" | "dot_seconds" | "italic_overlap"
    val style: String = "cyber_gradient", // "cyber_gradient" | "oneui_clean" | "stacked_bold" | "editorial_serif" | "minimal_mono"
    val use24Hour: Boolean = false,
    val showAmPm: Boolean = true,
    val showDate: Boolean = true,
    val dateFormat: String = "eee_mmm_d", // "eee_mmm_d" | "eeee_mmm_d" | "mmm_d" | "eee_d_mmm" | "d_mmmm"
    val alignment: String = "left", // "left" | "center" | "right"
    val colorMode: String = "gradient", // "gradient" | "solid" | "material_you"
    val colorStart: String = "#9AA4C4",
    val colorEnd: String = "#FFFFFF",
    val dateUseGradient: Boolean = true,
    val dateColor: String = "#CBD5E1",
    val clockSizeSp: Int = 34,
    val dateSizeSp: Int = 14,
    val fontWeight: Int = 500,
    val letterSpacingEm: Float = 0.02f,
    val offsetXDp: Int = 20,
    val offsetYDp: Int = 46,
    val dateGapDp: Int = 2,
    val dateIndentDp: Int = 6,
    val dropShadow: Boolean = true,
    val customFontPath: String = "",
    val customFontName: String = ""
)

data class QuickSettingsHeaderBannerConfig(
    val enabled: Boolean = false,
    val source: String = "gradient", // "image" | "solid" | "gradient" | "material_you"
    val imageDataUrl: String = "",
    val imageName: String = "",
    val localFilePath: String = "",
    val solidColor: String = "#000000",
    val gradientStartColor: String = "#0F172A",
    val gradientEndColor: String = "#1D4ED8",
    val gradientAngle: Int = 135,
    val heightDp: Int = 104,
    val opacity: Int = 100,
    val bottomFadePercent: Int = 35,
    val cornerRadiusDp: Int = 0,
    val horizontalMarginDp: Int = 0,
    val offsetYDp: Int = 0,
    val darkScrimOpacity: Int = 20,
    val cropMode: String = "center", // "cover" | "top" | "center" | "bottom"
    val preserveActionButtons: Boolean = true,
    val autoAlignCutout: Boolean = true,
    val cutoutTopDp: Int = 72,
    val cutoutHeightDp: Int = 40,
    val cutoutWidthDp: Int = 115,
    val cutoutRightMarginDp: Int = 19,
    val adaptiveShadeCutout: Boolean = true,
    val preserveLeftClockDate: Boolean = true,
    val leftCutoutLeftMarginDp: Int = 62,
    val leftCutoutWidthDp: Int = 86,
    val leftCutoutHeightDp: Int = 28,
    val maskStockClockDate: Boolean = true,
    val stockClockMaskStyle: String = "auto_blend", // "auto_blend" | "banner_match" | "frosted_pill" | "custom"
    val stockClockMaskFeatherDp: Int = 12, // 0..24 soft edge blend radius
    val stockClockMaskOpacity: Int = 100, // 50..100
    val stockClockMaskCustomColor: String = "#8E96A4",
    val stockClockMaskWidthDp: Int = 196,
    val stockClockMaskHeightDp: Int = 34,
    val stockClockMaskOffsetXDp: Int = 10,
    val stockClockMaskOffsetYDp: Int = 0,
    val iconReadabilityShadow: Boolean = true,
    val autoRotateEnabled: Boolean = false,
    val autoRotateInterval: String = "unlock", // "unlock" | "hourly" | "daily"
    val autoRotateCategory: String = "All", // "All" | BuiltInQsHeaderBanners.categories
    val autoRotateShuffle: Boolean = false,
    val headerClock: QuickSettingsHeaderClockConfig = QuickSettingsHeaderClockConfig()
)

data class QuickSettingsOverlayConfig(
    val enabled: Boolean = true,
    val hideAllStockQsIcons: Boolean = true,
    val hideStockBatteryPercent: Boolean = true,
    val extraHiddenSlots: List<String> = emptyList(),
    val maskBackdrop: Boolean = false,
    val useCustomPosition: Boolean = false,
    val offsetX: Int = 14,
    val offsetY: Int = 0,
    val backdropTheme: String = "auto",
    val pixelCompat: Boolean = false,
    val maskColorMode: String = "auto_theme",
    val maskCustomColor: String = "#000000",
    val maskOpacity: Int = 92,
    val maskExtraWidth: Int = 0,
    val maskHeight: Int = 0,
    val maskCornerRadius: Int = 99,
    val headerBanner: QuickSettingsHeaderBannerConfig = QuickSettingsHeaderBannerConfig()
)

data class OverlayBehaviorConfig(
    val hideInFullscreen: Boolean = true,
    val hideInLandscape: Boolean = false,
    val hideOnLockScreen: Boolean = false,
    val autoStartOnBoot: Boolean = true,
    val burnInProtection: Boolean = true,
    val adaptiveContrastMode: String = "auto",
    val excludedAppPackages: List<String> = emptyList(),
    /** Per-app icon contrast overrides: packageName -> "light" (white icons) | "dark" (black icons) */
    val perAppContrastOverrides: Map<String, String> = emptyMap()
)

data class LockScreenVisibilityConfig(
    val mode: String = "show_all", // "show_all" | "custom" | "hide_all"
    val showRightCluster: Boolean = true,
    val showLeftClock: Boolean = true,
    val showCustomLogo: Boolean = true,
    val showWeatherBadge: Boolean = true,
    val showNotifications: Boolean = false,
    val showBackdropBar: Boolean = true,
    val opacity: Int = 100, // 35..100
    val hideOnAlwaysOnDisplay: Boolean = true,
    val hideChargingEffects: Boolean = false
)

data class MediaPlayerConfig(
    val enabled: Boolean = true,
    val theme: String = "oneui9_artwork", // "oneui9_artwork" | "album_art" | "dark_glass" | "light_glass" | "amoled_black" | "custom_tint" | "m3_expressive"
    val customAccentColor: String = "#E11D48",
    val layout: String = "oneui9", // "oneui9" | "expanded" | "compact"
    val cornerRadiusDp: Int = 28,
    val opacity: Int = 96,
    val artworkScrimOpacity: Int = 52, // 20..85
    val showAlbumArt: Boolean = true,
    val showArtistSubtitle: Boolean = true,
    val showOutputHeader: Boolean = true,
    val showExtraControls: Boolean = true,
    val controlButtonStyle: String = "oneui9_glass", // "oneui9_glass" | "accent_pill" | "solid_contrast" | "minimal_bare"
    val transportMode: String = "auto", // "auto" | "skip" | "seek_15"
    val showProgressBar: Boolean = true,
    val progressBarStyle: String = "classic_bar", // "classic_bar" | "oneui_wave" | "capsule_thick" | "segmented_bars" | "dotted_track"
    val progressThumbStyle: String = "oneui9_ring", // "oneui9_ring" | "pill" | "dot" | "hidden"
    val progressColorMode: String = "accent", // "auto" | "white" | "accent" | "custom"
    val progressCustomColor: String = "#EF4444",
    val progressBarHeightDp: Int = 5,
    val showProgressTimestamps: Boolean = true,
    val autoDismissSec: Int = 0
)

data class UserSavedPreset(
    val id: String,
    val name: String,
    val createdAt: Long,
    val configJson: String
)

data class AutoSwitchPresetConfig(
    val enabled: Boolean = false,
    val mode: String = "theme", // "theme" (System Light/Dark) | "schedule" (Time Schedule)
    val lightPresetRef: String = "", // "" | "user:<id>" | "builtin:<id>"
    val darkPresetRef: String = "", // "" | "user:<id>" | "builtin:<id>"
    val dayStartMinute: Int = 7 * 60, // 0..1439 (default 7:00 AM)
    val nightStartMinute: Int = 19 * 60, // 0..1439 (default 7:00 PM)
    val preserveCalibrationAndPersonal: Boolean = true
)

data class DualStatusBarConfig(
    val enabled: Boolean = false,
    val layout: String = "core_top",
    val rowGap: Int = 2,
    val rowScale: Float = 0.78f,
    val extraHeight: Int = 6,
    val dualClockSide: Boolean = true,
    val hideAllNotificationIcons: Boolean = false,
    val customNotificationIcons: Boolean = true,
    val singleRowShowAmPm: Boolean = false,
    val singleRowShowDate: Boolean = false,
    val clockShowAmPm: Boolean = false,
    val clockShowSeconds: Boolean = false,
    val clock24HourMode: String = "system",
    val ignoredNotificationPackages: List<String> = emptyList(),
    val singleRowNotifOffsetX: Int = 58,
    val singleRowNotifOffsetY: Int = 0,
    val clockLayout: String = "clock_top_date_bottom",
    val clockDateFormat: String = "short_day_date",
    val clockCustomDatePattern: String = "EEE, MMM d",
    val clockNotificationColorMode: String = "app_tinted", // "app_tinted" | "app_icon" | "monochrome" | "adaptive_monochrome"
    val showLiveNotificationPill: Boolean = true,
    val singleRowLivePill: Boolean = false,
    val yieldScreenRecordingToNativeNowBar: Boolean = true,
    val clockFontSize: Float = 13.5f,
    val clockNotifIconSize: Float = 15.0f,
    val clockOffsetX: Int = 14,
    val clockOffsetY: Int = 0,
    // Clock & Date Color Customization
    val clockColorMode: String = "adaptive", // "adaptive" | "solid" | "gradient"
    val clockCustomColor: String = "#38BDF8",
    val clockGradientEndColor: String = "#A855F7",
    val dateColorMode: String = "match_clock", // "match_clock" | "adaptive" | "custom"
    val dateCustomColor: String = "#94A3B8",
    val singleRowDateOrder: String = "time_first", // "time_first" | "date_first"
    val clockChip: ClockChipConfig = ClockChipConfig(),
    // Clock Position (Single-Line & Dual Status Bar)
    val clockPosition: String = "left", // "left" | "center" | "right_before_icons" | "right_before_battery" | "right_far_end" | "hidden"
    val clockRightRow: String = "top", // "top" | "bottom" | "stacked" (when dualStatusBar.enabled && clock is on right)
    val clockCenterOffsetX: Int = 0, // -90..90 dp horizontal nudge for centered clock
    // AncientOS Dual Status Bar preset options (Credit: AncientOS)
    val ancientTrafficPill: Boolean = true,
    val ancientBatteryBar: Boolean = false,
    val ancientBigDayColorMode: String = "custom",
    val ancientBigDayColor: String = "#7A82B8"
)

data class ClockChipConfig(
    val enabled: Boolean = false,
    val style: String = "neon_outline", // "neon_outline" | "solid_fill" | "frosted_glass" | "double_ring" | "accent_glow" | "cyber_brackets" | "split_accent" | "outline_clean" | "gradient_mesh" | "tactile_bevel"
    val shape: String = "pill", // "pill" | "rounded" | "chamfer" | "leaf" | "ticket" | "sharp"
    val fillMode: String = "solid", // "none" | "adaptive" | "solid" | "gradient"
    val fillColor: String = "#0B1626",
    val fillGradientEndColor: String = "#12284A",
    val fillGradientAngle: Int = 0, // 0 | 45 | 90 | 135
    val fillAlpha: Int = 78, // 0..100
    val borderMode: String = "solid", // "none" | "adaptive" | "solid" | "gradient"
    val borderColor: String = "#38BDF8",
    val borderGradientEndColor: String = "#6366F1",
    val borderGradientAngle: Int = 0, // 0 | 45 | 90 | 135
    val borderWidthDp: Float = 1.6f, // 0.6..3.2
    val glowEnabled: Boolean = true,
    val glowIntensity: Float = 0.72f, // 0.1..1.0
    val cornerRadiusDp: Float = 10f, // 2..16 (for rounded shape)
    val paddingHorizontalDp: Float = 7.5f, // 3..14
    val paddingVerticalDp: Float = 2.5f // 1..6
)

data class StatusBarLogoConfig(
    val enabled: Boolean = false,
    val logoId: String = "batman",
    val position: String = "left_of_clock",
    val size: Int = 16,
    val colorMode: String = "adaptive",
    val customColor: String = "#FACC15",
    val customImageDataUrl: String? = null,
    val customImageName: String? = null,
    val customBadgeText: String = ""
) {
    fun isLeftSide(): Boolean =
        position == "left_of_clock" || position == "right_of_clock" || position == "left_bottom_row"

    fun isRightSide(): Boolean = !isLeftSide()
}

data class IconRenderingConfig(
    val showDebugWireframes: Boolean = false,
    val showBoundingBoxes: Boolean = true,
    val showAlignmentGuides: Boolean = true,
    val showFontMetrics: Boolean = true,
    val showDimensionLabels: Boolean = true,
    val referenceFontSizeDp: Float = 13.0f,
    val densityScale: Float = 1.0f,
    val scope: String = "all"
)

val DEFAULT_SYSTEM_ICON_ORDER: List<String> = listOf(
    "speed",
    "nfc",
    "alarm",
    "rotation",
    "bluetooth",
    "dnd",
    "volume",
    "vpn",
    "battery_saver",
    "hotspot",
    "airplane"
)

fun normalizeSystemIconOrder(order: List<String>?): List<String> {
    val valid = DEFAULT_SYSTEM_ICON_ORDER.toSet()
    val seen = LinkedHashSet<String>()
    if (order != null) {
        for (item in order) {
            if (item in valid) seen.add(item)
        }
    }
    for (fallback in DEFAULT_SYSTEM_ICON_ORDER) {
        seen.add(fallback)
    }
    return seen.toList()
}

data class NetworkSpeedConfig(
    val mode: String = "combined", // "combined" | "split_stacked" | "download_only" | "upload_only" | "dynamic"
    val layout: String = "stacked", // "stacked" | "single_line"
    val unitFormat: String = "bytes_short", // "bytes_short" | "bytes_full" | "bits"
    val showArrows: Boolean = false,
    val showPillBackdrop: Boolean = false,
    val fontSizeScale: Float = 1.0f, // 0.75..1.35
    val fontWeight: Int = 0, // 0 = match system icons, else 400..800
    val lineSpacingDp: Float = 0.0f, // -1.5..2.5
    val offsetYDp: Int = 0, // -4..4
    val colorMode: String = "adaptive", // "adaptive" | "custom" | "activity_tint"
    val customColor: String = "#38BDF8",
    val refreshIntervalMs: Int = 1500, // 500..3000
    val idleThresholdKbps: Float = 0.25f // 0.0..50.0
)

data class IconStyleOverride(
    val scale: Float = 1.0f, // 0.65..1.50
    val offsetXDp: Int = 0, // -16..16
    val offsetYDp: Int = 0, // -6..6
    val colorMode: String = "adaptive", // "adaptive" | "custom"
    val customColor: String = "#FFFFFF"
) {
    fun isDefault(): Boolean =
        kotlin.math.abs(scale - 1.0f) < 0.005f &&
            offsetXDp == 0 &&
            offsetYDp == 0 &&
            colorMode == "adaptive"
}

data class BatteryPercentStyleConfig(
    val sizeScale: Float = 1.0f, // 0.70..1.50
    val fontWeight: Int = 0, // 0 = Auto, else 300..900
    val letterSpacingEm: Float = 0.0f, // -0.06..0.12
    val offsetXDp: Int = 0, // -16..16
    val offsetYDp: Int = 0, // -6..6
    val showPercentSign: Boolean = true,
    val showChargingBolt: Boolean = true,
    val colorMode: String = "adaptive", // "adaptive" | "battery_level" | "custom" | "gradient"
    val customColor: String = "#38BDF8",
    val gradientEndColor: String = "#A855F7"
) {
    fun isDefault(): Boolean =
        kotlin.math.abs(sizeScale - 1.0f) < 0.005f &&
            fontWeight == 0 &&
            kotlin.math.abs(letterSpacingEm) < 0.002f &&
            offsetXDp == 0 &&
            offsetYDp == 0 &&
            showPercentSign &&
            showChargingBolt &&
            colorMode == "adaptive"
}

data class SystemIconsConfig(
    val enabled: Boolean = true,
    val showSpeed: Boolean = true,
    val speedAutoHideIdle: Boolean = false,
    val speedStyle: NetworkSpeedConfig = NetworkSpeedConfig(),
    val showVpn: Boolean = true,
    val showVolume: Boolean = true,
    val showBluetooth: Boolean = true,
    val showBluetoothBattery: Boolean = true,
    val bluetoothBatteryStyle: String = "bar", // "bar" | "ring" | "percent" | "bar_percent"
    val showAlarm: Boolean = true,
    val alarmClockAppsOnly: Boolean = true,
    val showDnd: Boolean = true,
    val showNfc: Boolean = false,
    val showAirplane: Boolean = true,
    val showHotspot: Boolean = true,
    val showBatterySaver: Boolean = true,
    val showRotation: Boolean = false,
    val rotationMode: String = "lock_only", // "lock_only" | "auto_only" | "both"
    val showDualSim: Boolean = false,
    val fontWeight: Int = 500,
    val strokeWidth: Float = 1.5f,
    val baseSizeScale: Float = 1.0f, // 0.70..1.40 uniform baseline scale across all system icons
    val offsetYDp: Int = 0, // -6..6 global vertical offset for system icons
    val colorMode: String = "adaptive", // "adaptive" | "custom"
    val customColor: String = "#FFFFFF",
    val perIconStyles: Map<String, IconStyleOverride> = emptyMap(),
    val iconOrder: List<String> = DEFAULT_SYSTEM_ICON_ORDER,
    val iconStyle: String = "default" // "default" | built-in pack id ("velo", "plush", "halo", "slate", "pulse", ...)
)

data class WeatherBadgeConfig(
    val enabled: Boolean = false,
    val iconStyle: String = "color_dynamic", // "outline" | "filled" | "color_dynamic" | "oneui_soft"
    val displayMode: String = "icon_temp", // "icon_temp" | "icon_only" | "temp_only"
    val position: String = "right_status", // "right_status" | "right_top_row" | "right_bottom_row" | "right_far_end" | "left_of_clock" | "left_next_to_clock" | "left_bottom_row"
    val unit: String = "f", // "f" | "c"
    val showUnitLetter: Boolean = false,
    val locationMode: String = "auto", // "auto" | "manual"
    val manualCity: String = "",
    val latitude: Double? = null,
    val longitude: Double? = null,
    val resolvedLocationName: String = "",
    val refreshIntervalMinutes: Int = 30,
    val sizeDp: Int = 14, // 9..24
    val tempFontSizeDp: Int = 0, // 0 = Auto, else 8..20
    val iconTempGapDp: Int = 2, // 0..8
    val iconSide: String = "icon_first", // "icon_first" | "temp_first"
    val offsetYDp: Int = 0, // -6..6
    val colorMode: String = "adaptive",
    val customColor: String = "#38BDF8"
) {
    fun isLeftSide(): Boolean =
        position == "left_of_clock" || position == "left_next_to_clock" || position == "left_bottom_row"

    fun isRightSide(): Boolean = !isLeftSide()
}

data class StatusBarBackdropConfig(
    val enabled: Boolean = false,
    val colorMode: String = "custom", // "system_match" | "custom"
    val color: String = "#000000",
    val opacity: Int = 100, // 0..100
    val heightDp: Int = 0, // 0 = Auto (matches status bar height), else 20..72
    val offsetYDp: Int = 0, // -12..24
    val bottomCornerRadiusDp: Int = 0, // 0..28
    val horizontalMarginDp: Int = 0, // 0..24
    val bottomBorderEnabled: Boolean = false,
    val forceLightIcons: Boolean = true
) {
    fun resolveColorInt(context: Context): Int {
        if (colorMode == "system_match") {
            val isDark = (context.resources.configuration.uiMode and
                android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
            return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                try {
                    val resId = if (isDark) {
                        android.R.color.system_neutral1_900
                    } else {
                        android.R.color.system_neutral1_50
                    }
                    context.getColor(resId)
                } catch (_: Throwable) {
                    if (isDark) android.graphics.Color.parseColor("#12141A")
                    else android.graphics.Color.parseColor("#F4F5F8")
                }
            } else {
                if (isDark) android.graphics.Color.parseColor("#12141A")
                else android.graphics.Color.parseColor("#F4F5F8")
            }
        }
        return try {
            android.graphics.Color.parseColor(color.ifBlank { "#000000" })
        } catch (_: Throwable) {
            android.graphics.Color.BLACK
        }
    }

    fun isResolvedColorDark(context: Context): Boolean {
        val c = resolveColorInt(context)
        val lum = (0.299 * android.graphics.Color.red(c) +
            0.587 * android.graphics.Color.green(c) +
            0.114 * android.graphics.Color.blue(c)) / 255.0
        return lum < 0.55
    }
}

data class SvgVectorPath(
    val d: String,
    val fill: String? = null,
    val stroke: String? = null,
    val strokeWidth: String? = null,
    val opacity: String? = null
)

data class ImportedSvgIcon(
    val id: String,
    val filename: String,
    val viewBox: String,
    val viewportWidth: Float,
    val viewportHeight: Float,
    val paths: List<SvgVectorPath>,
    val rawVectorXml: String,
    val tintMode: String = "monochrome"
)

data class CustomIconPack(
    val packName: String = "Custom SVG Pack",
    val useCustomSignal: Boolean = false,
    val useCustomBattery: Boolean = false,
    val tintMode: String = "monochrome",
    val signalByLevel: Map<Int, ImportedSvgIcon> = emptyMap(),
    val batteryDefault: ImportedSvgIcon? = null,
    val batteryCharging: ImportedSvgIcon? = null,
    val batteryLow: ImportedSvgIcon? = null,
    val sourceUrl: String? = null,
    val iconifyPrefix: String? = null,
    val upstreamVersion: String? = null,
    val fingerprint: String? = null,
    val totalVariations: Int = 0
)

data class BatteryTelemetryConfig(
    val showTemperature: Boolean = false,
    val temperatureUnit: String = "c", // "c" | "f"
    val temperatureVisibility: String = "always", // "always" | "charging" | "warm" | "charging_or_warm"
    val thermalBatteryTint: Boolean = false,
    val showChargingWattage: Boolean = false,
    val temperaturePosition: String = "left_of_battery", // "left_of_battery" | "right_of_battery" | "stacked_left" | "above_battery" | "below_battery"
    val temperatureSizeDp: Float = 10.2f, // 7.0..15.0
    val temperatureColorMode: String = "thermal", // "thermal" | "adaptive" | "custom"
    val temperatureCustomColor: String = "#38BDF8",
    val temperatureOffsetXDp: Int = 0, // -16..16
    val temperatureOffsetYDp: Int = 0, // -10..10
    val wattagePosition: String = "left_of_battery", // "left_of_battery" | "right_of_battery" | "stacked_left" | "above_battery" | "below_battery"
    val wattageSizeDp: Float = 10.2f, // 7.0..15.0
    val wattageColorMode: String = "charging_accent", // "charging_accent" | "adaptive" | "custom"
    val wattageCustomColor: String = "#FF5A26",
    val wattageOffsetXDp: Int = 0, // -16..16
    val wattageOffsetYDp: Int = 0, // -10..10
    val telemetryOrder: String = "watts_near_battery" // "watts_near_battery" | "temp_near_battery"
)

data class TopBatteryBarConfig(
    val enabled: Boolean = false,
    val thicknessDp: Float = 2.0f, // 1.0..5.0
    val position: String = "top", // "top" | "bottom"
    val alignment: String = "left", // "left" | "center" | "right"
    val colorMode: String = "level", // "level" | "thermal" | "rainbow" | "custom"
    val customColor: String = "#38BDF8",
    val chargingColor: String = "#FF5A26",
    val chargingAnimation: Boolean = true,
    val roundedEnds: Boolean = true,
    val showTrack: Boolean = false,
    val opacity: Int = 95 // 30..100
)

data class StatusBarFontConfig(
    val enabled: Boolean = false,
    /** Global family: "system" | "sans_serif" | "condensed" | "monospace" | "serif" | "custom_file" */
    val fontFamily: String = "system",
    /** Absolute path inside filesDir/status_fonts/ when fontFamily == "custom_file" */
    val customFontPath: String = "",
    /** Friendly name of active custom font file */
    val customFontName: String = "",
    /** Optional per-element overrides: "" = inherit global, or "system"|"sans_serif"|"condensed"|"monospace"|"serif"|"file:<path>" */
    val clockFontOverride: String = "",
    val batteryFontOverride: String = "",
    val weatherFontOverride: String = "",
    val networkSpeedFontOverride: String = "",
    /** Apply font scale compensation (0.85f..1.20f) to normalize custom font cap heights */
    val textScaleMultiplier: Float = 1.0f,
    /** Additional letter spacing offset (-0.06f..0.12f em) */
    val letterSpacingOffsetEm: Float = 0f,
    /** Whether Android weight synthesis / variable axis is applied to custom .ttf/.otf files */
    val respectFontWeight: Boolean = true,
    /** Also apply active status bar font to Live Notification Pill text */
    val applyToLivePill: Boolean = true
)

data class QuickTapActionOption(
    val id: String,
    val label: String,
    val shortLabel: String,
    val description: String
)

object QuickTapActions {
    val ALL: List<QuickTapActionOption> = listOf(
        QuickTapActionOption("none", "Disabled (Pass Through)", "Off", "Do nothing on this gesture"),
        QuickTapActionOption("lock_screen", "Lock Screen", "Lock", "Instantly lock the screen without pressing Power"),
        QuickTapActionOption("screenshot", "Take Screenshot", "Shot", "Capture a screenshot using Accessibility action"),
        QuickTapActionOption("expand_notifications", "Open Notification Shade", "Notifs", "Pull down the Notification panel"),
        QuickTapActionOption("expand_qs", "Open Quick Settings", "QS", "Pull down the Quick Settings panel"),
        QuickTapActionOption("toggle_flashlight", "Toggle Flashlight", "Torch", "Turn rear camera flashlight on or off"),
        QuickTapActionOption("toggle_media_card", "Toggle Floating Media Card", "Media", "Show or hide StatusCraft's floating media player"),
        QuickTapActionOption("play_pause_media", "Play / Pause Media", "Play/Pause", "Toggle playback for the active music or video app"),
        QuickTapActionOption("open_clock", "Open Clock / Alarms", "Clock", "Launch the system Clock & Alarms app"),
        QuickTapActionOption("open_battery", "Open Battery Settings", "Battery", "Jump straight to Device Care / Battery usage"),
        QuickTapActionOption("refresh_weather", "Refresh Live Weather", "Weather", "Force-refresh StatusCraft's live weather badge"),
        QuickTapActionOption("open_statuscraft", "Open StatusCraft Studio", "Studio", "Open StatusCraft Studio settings"),
        QuickTapActionOption("launch_app", "Launch Custom App…", "App", "Open any installed app of your choice"),
        QuickTapActionOption("run_tasker_task", "Run Tasker Task / Routine…", "Tasker", "Trigger a named Tasker task or automation broadcast")
    )

    val VALID_IDS: Set<String> = ALL.map { it.id }.toSet()

    fun sanitize(raw: String?, fallback: String = "none"): String {
        val cleaned = raw?.trim().orEmpty()
        return if (cleaned in VALID_IDS) cleaned else fallback
    }

    fun labelFor(id: String): String = ALL.firstOrNull { it.id == id }?.label ?: "Disabled (Pass Through)"

    fun shortLabelFor(id: String): String = ALL.firstOrNull { it.id == id }?.shortLabel ?: "Off"
}

data class QuickTapActionsConfig(
    val enabled: Boolean = false,
    val leftTapAction: String = "open_clock",
    val centerTapAction: String = "none",
    val rightTapAction: String = "open_battery",
    val doubleTapAction: String = "lock_screen",
    val longPressAction: String = "none",
    val leftCustomAppPackage: String = "",
    val centerCustomAppPackage: String = "",
    val rightCustomAppPackage: String = "",
    val doubleTapCustomAppPackage: String = "",
    val longPressCustomAppPackage: String = "",
    val hapticFeedback: Boolean = true,
    val swipeDownRightOpensQs: Boolean = true,
    val disableOnLockScreen: Boolean = true,
    val touchHeightDp: Int = 38, // 24..56
    val avoidNativeNowBarPill: Boolean = true,
    val nativeNowBarGapMode: String = "auto" // "auto" | "always"
) {
    fun hasAnyAssignedAction(): Boolean =
        leftTapAction != "none" ||
            centerTapAction != "none" ||
            rightTapAction != "none" ||
            doubleTapAction != "none" ||
            longPressAction != "none"
}

enum class QuickTapZone {
    LEFT,
    CENTER,
    RIGHT
}

data class QuickTapZoneBand(
    val zone: QuickTapZone,
    val x: Int,
    val width: Int
)

/**
 * Computes non-overlapping horizontal touch-window bands for active Quick Tap zones.
 * Unassigned zones get no touch window when global gestures aren't active, and when a
 * native Samsung Now Bar pill cutout [cutoutStartPx, cutoutEndPx) is active, the region
 * over the pill is physically left uncovered so touches pass straight to One UI natively.
 */
object QuickTapZonePlanner {
    fun computeBands(
        qt: QuickTapActionsConfig,
        displayWidthPx: Int,
        density: Float,
        carveNativeNowBarGap: Boolean,
        detectedPillLeftPx: Int? = null,
        detectedPillRightPx: Int? = null,
        centerCutoutLeftPx: Int? = null,
        singleRowHasDate: Boolean = false,
        singleRowHasAmPm: Boolean = false,
        clockOnLeft: Boolean = true
    ): List<QuickTapZoneBand> {
        if (!qt.enabled || !qt.hasAnyAssignedAction() || displayWidthPx <= 0) return emptyList()

        val d = density.coerceAtLeast(1f)
        fun dpPx(v: Float): Int = kotlin.math.round(v * d).toInt()

        val minBandW = dpPx(20f).coerceAtLeast(16)
        val hasGlobalGesture = qt.doubleTapAction != "none" || qt.longPressAction != "none"

        val leftEnd = kotlin.math.round(displayWidthPx * 0.35f).toInt().coerceIn(0, displayWidthPx)
        val centerEnd = kotlin.math.round(displayWidthPx * 0.65f).toInt().coerceIn(leftEnd, displayWidthPx)

        // Resolve the physical touch-through gap [gapStart, gapEnd) when avoiding native Now Bar pill
        var gapStart = -1
        var gapEnd = -1
        if (carveNativeNowBarGap && qt.avoidNativeNowBarPill) {
            val cushionPx = dpPx(6f)
            val hasExplicitBounds = detectedPillLeftPx != null &&
                detectedPillRightPx != null &&
                detectedPillRightPx > detectedPillLeftPx &&
                (detectedPillRightPx - detectedPillLeftPx) >= dpPx(22f)

            if (hasExplicitBounds) {
                gapStart = (detectedPillLeftPx!! - cushionPx).coerceIn(0, displayWidthPx)
                gapEnd = (detectedPillRightPx!! + cushionPx).coerceIn(gapStart, (displayWidthPx * 0.58f).toInt())
            } else {
                // Calibrated fallback: leave the clock (left edge) tappable when clock is on left,
                // or open right from the left edge when clock has been moved right / center / hidden.
                val estClockDp = when {
                    !clockOnLeft -> 6f
                    singleRowHasDate -> 84f
                    singleRowHasAmPm -> 64f
                    else -> 54f
                }
                val fallbackStart = minOf(dpPx(estClockDp), (displayWidthPx * 0.16f).toInt())
                val validCenterCutout = centerCutoutLeftPx != null &&
                    centerCutoutLeftPx in (displayWidthPx * 0.34f).toInt()..(displayWidthPx * 0.56f).toInt()
                val fallbackEnd = if (validCenterCutout) {
                    (centerCutoutLeftPx!! - dpPx(2f)).coerceAtLeast(fallbackStart + dpPx(36f))
                } else {
                    (displayWidthPx * 0.45f).toInt()
                }
                gapStart = fallbackStart.coerceIn(0, displayWidthPx)
                gapEnd = fallbackEnd.coerceIn(gapStart, (displayWidthPx * 0.56f).toInt())
            }
        }

        val bands = ArrayList<QuickTapZoneBand>(3)

        // 1. LEFT zone: [0, leftEnd) — shrinks to clock-only [0, gapStart) when native pill gap is active
        val wantLeft = qt.leftTapAction != "none" || (hasGlobalGesture && gapStart < 0)
        if (wantLeft) {
            val lEnd = if (gapStart >= 0) minOf(leftEnd, gapStart) else leftEnd
            if (lEnd >= minBandW) {
                bands.add(QuickTapZoneBand(QuickTapZone.LEFT, 0, lEnd))
            }
        }

        // 2. CENTER zone: [leftEnd, centerEnd) — starts after gapEnd when pill extends into center
        val wantCenter = qt.centerTapAction != "none" || hasGlobalGesture
        if (wantCenter) {
            val cStart = if (gapEnd > 0) maxOf(leftEnd, gapEnd) else leftEnd
            val cWidth = centerEnd - cStart
            if (cWidth >= minBandW) {
                bands.add(QuickTapZoneBand(QuickTapZone.CENTER, cStart, cWidth))
            }
        }

        // 3. RIGHT zone: [centerEnd, displayWidthPx) — always clear of left-side native pill
        val wantRight = qt.rightTapAction != "none" || hasGlobalGesture
        if (wantRight) {
            val rStart = if (gapEnd > 0) maxOf(centerEnd, gapEnd) else centerEnd
            val rWidth = displayWidthPx - rStart
            if (rWidth >= minBandW) {
                bands.add(QuickTapZoneBand(QuickTapZone.RIGHT, rStart, rWidth))
            }
        }

        return bands
    }
}

data class DynamicIslandConfig(
    val enabled: Boolean = false,
    val mode: String = "hybrid_alerts", // "hybrid_alerts" | "full_island"
    val visualStyle: String = "oled_seamless", // "oled_seamless" | "oneui_frosted" | "app_tinted" | "m3_expressive"
    val alertLayout: String = "detailed_card", // "compact_brief" | "detailed_card"
    val autoHideSeconds: Int = 5, // 2..10
    val showActionButtons: Boolean = true,
    val enableInlineQuickReply: Boolean = true,
    val showSplitBubble: Boolean = true,
    val compactLiveStyle: String = "oneui_capsule", // "oneui_capsule" | "oled_dot_wrap" | "oneui95_now_island"
    val hideLivePillInFullscreen: Boolean = true,
    val swipeDismissCancelsNotification: Boolean = true,
    val hideInFullscreen: Boolean = true,
    val hideOnLockScreen: Boolean = false,
    val hideContentOnLockScreen: Boolean = false,
    val offsetYDp: Int = 0, // -12..64
    val widthScale: Float = 1.0f, // 0.80..1.50
    val heightScale: Float = 1.0f, // 0.85..1.60
    val mutedPackages: List<String> = emptyList(),
    val borderStyle: String = "subtle_hairline", // "subtle_hairline" | "auto_accent" | "solid_color" | "gradient" | "neon_glow" | "none"
    val borderColor: String = "#38BDF8",
    val borderColorEnd: String = "#A855F7",
    val glowIntensity: Float = 0.65f, // 0.0..1.0
    val showCutoutProgressRing: Boolean = true,
    val showSportsSplitLayout: Boolean = true,
    val showChargingEvent: Boolean = true,
    val showBluetoothEvent: Boolean = true,
    val showRingerEvent: Boolean = true,
    val showFlashlightEvent: Boolean = true,
    val enableCompactGestures: Boolean = true,
    val mediaSwipeSkipsTracks: Boolean = true,
    val enableAlertQueue: Boolean = true
)

data class SetupHealthSnapshot(
    val canDrawOverlays: Boolean = false,
    val shizukuAuthorized: Boolean = false,
    val shizukuAvailable: Boolean = false,
    val accessibilityActive: Boolean = false,
    val notificationAccessGranted: Boolean = false,
    val batteryUnrestricted: Boolean = false,
    val postNotificationsGranted: Boolean = false,
    val readPhoneStateGranted: Boolean = false,
    val bluetoothGranted: Boolean = false,
    val locationGranted: Boolean = false,
    val overlayRunning: Boolean = false
) {
    val corePassedCount: Int
        get() = listOf(
            canDrawOverlays,
            shizukuAuthorized,
            accessibilityActive,
            notificationAccessGranted,
            batteryUnrestricted
        ).count { it }

    val coreTotalCount: Int
        get() = 5

    val optionalPassedCount: Int
        get() = listOf(
            postNotificationsGranted,
            readPhoneStateGranted,
            bluetoothGranted,
            locationGranted
        ).count { it }

    val optionalTotalCount: Int
        get() = 4

    val allCoreReady: Boolean
        get() = corePassedCount == coreTotalCount
}

data class StatusBarConfig(
    val presetId: String = "oneui9_clean",
    val signalStyle: String = "oneui9",
    val wifiStyle: String = "oneui9_arc",
    val batteryStyle: String = "oneui9_pill",
    val batteryPercentMode: String = "inside",
    val hideBatteryIcon: Boolean = false,
    val iconScale: Float = 1f,
    val cornerRadius: Int = 80,
    val iconSpacing: Int = 6,
    val colorMode: String = "adaptive",
    val customTintColor: String = "#38BDF8",
    val chargingAccentColor: String = "#FF5A26",
    val lowBatteryColor: String = "#EF4444",
    val batteryFillStyle: String = "solid",
    val batteryChargingAnimation: String = "pulse_bolt",
    val batteryPercentColorMode: String = "adaptive",
    val batteryPercentColor: String = "#38BDF8",
    val batteryPercentStyle: BatteryPercentStyleConfig = BatteryPercentStyleConfig(),
    val batteryColorRules: BatteryColorRules = BatteryColorRules(),
    val batteryNeonGlow: BatteryNeonGlowConfig = BatteryNeonGlowConfig(),
    val batteryDropShadowIntensity: Int = 0,
    val iconGeometry: IconGeometryConfig = IconGeometryConfig(),
    val iconVerticalAlign: IconVerticalAlignConfig = IconVerticalAlignConfig(),
    val systemIcons: SystemIconsConfig = SystemIconsConfig(),
    val customIconPack: CustomIconPack = CustomIconPack(),
    val showNetworkBadge: Boolean = true,
    val hideNetworkBadgeOnWifi: Boolean = true,
    val networkBadgeType: String = "Auto",
    val showWifiActivity: Boolean = false,
    val showWifiStandard: Boolean = true,
    val wifiStandardMinGen: String = "all", // "all" | "6_plus"
    val deploymentMethod: String = "shizuku_overlay",
    val appPackageName: String = "dev.statuscraft.oneui9",
    val overlayPackageName: String = "dev.statuscraft.oneui9.systemui.rro",
    val blacklist: IconBlacklistConfig = IconBlacklistConfig(),
    val autoHideStockIcons: Boolean = true,
    val overlayOffsetX: Int = 14,
    val overlayOffsetY: Int = 0,
    val clockOverlayOffsetY: Int = 0,
    val overlayMaskBackground: Boolean = false,
    val quickSettings: QuickSettingsOverlayConfig = QuickSettingsOverlayConfig(),
    val dualStatusBar: DualStatusBarConfig = DualStatusBarConfig(),
    val customLogo: StatusBarLogoConfig = StatusBarLogoConfig(),
    val iconRendering: IconRenderingConfig = IconRenderingConfig(),
    val overlayBehavior: OverlayBehaviorConfig = OverlayBehaviorConfig(),
    val mediaPlayer: MediaPlayerConfig = MediaPlayerConfig(),
    val weatherBadge: WeatherBadgeConfig = WeatherBadgeConfig(),
    val statusBarBackdrop: StatusBarBackdropConfig = StatusBarBackdropConfig(),
    val lockScreen: LockScreenVisibilityConfig = LockScreenVisibilityConfig(),
    val batteryTelemetry: BatteryTelemetryConfig = BatteryTelemetryConfig(),
    val topBatteryBar: TopBatteryBarConfig = TopBatteryBarConfig(),
    val signalStyleOverride: IconStyleOverride = IconStyleOverride(),
    val networkBadgeStyle: IconStyleOverride = IconStyleOverride(),
    val wifiStyleOverride: IconStyleOverride = IconStyleOverride(),
    val wifiBadgeStyle: IconStyleOverride = IconStyleOverride(),
    val statusBarFont: StatusBarFontConfig = StatusBarFontConfig(),
    val quickTapActions: QuickTapActionsConfig = QuickTapActionsConfig(),
    val dynamicIsland: DynamicIslandConfig = DynamicIslandConfig()
) {
    companion object {
        val SAMSUNG_QS_INDICATOR_SLOTS: List<String> = listOf(
            "mobile",
            "mobile2",
            "wifi",
            "battery",
            "alarm_clock",
            "volume",
            "mute",
            "vibrate",
            "bluetooth",
            "nfc",
            "vpn",
            "airplane",
            "hotspot",
            "location",
            "gps",
            "lbs",
            "power_saver",
            "data_saver",
            "zen",
            "headset",
            "rotate",
            "cast",
            "ims_volte",
            "ims_volte2",
            "wifi_calling",
            "wifi_calling2",
            "femtoicon",
            "ethernet",
            "tty",
            "speakerphone",
            "sync_active",
            "sync_failing",
            "managed_profile",
            "call_strength",
            "no_calling",
            "private_mode",
            "knox_container",
            "smart_network",
            "safezone",
            "handsfree",
            "dmb",
            "felica_lock",
            "glove",
            "gesture",
            "smart_scroll",
            "face"
        )

        val AOSP_PIXEL_QS_INDICATOR_SLOTS: List<String> = listOf(
            "satellite",
            "sensors_off",
            "work",
            "secure",
            "alarm",
            "dnd",
            "cdma_eri",
            "phone_evdo_signal",
            "phone_signal",
            "data_connection",
            "battery_defender",
            "call_redirect",
            "screen_share"
        )

        val PROTECTED_BLACKLIST_SLOTS: Set<String> = setOf(
            "clock",
            "screen_record",
            "ongoing_activity",
            "notification_icons"
        )
    }

    fun shouldHideStockBatteryPercentInQs(): Boolean =
        quickSettings.enabled && quickSettings.hideStockBatteryPercent

    fun effectiveBlacklistString(): String {
        val keys = linkedSetOf<String>()
        if (blacklist.mobile) keys.add("mobile")
        if (blacklist.wifi) keys.add("wifi")
        if (blacklist.battery) keys.add("battery")
        if (blacklist.bluetooth || (systemIcons.enabled && systemIcons.showBluetooth)) keys.add("bluetooth")
        if (blacklist.alarmClock || (systemIcons.enabled && systemIcons.showAlarm)) keys.add("alarm_clock")
        if (blacklist.volume || (systemIcons.enabled && systemIcons.showVolume)) keys.add("volume")
        if (blacklist.nfc || (systemIcons.enabled && systemIcons.showNfc)) keys.add("nfc")
        if (blacklist.vpn || (systemIcons.enabled && systemIcons.showVpn)) keys.add("vpn")
        if (systemIcons.enabled && systemIcons.showAirplane) keys.add("airplane")
        if (systemIcons.enabled && systemIcons.showHotspot) keys.add("hotspot")
        if (systemIcons.enabled && systemIcons.showRotation) keys.add("rotate")
        if (quickSettings.enabled && quickSettings.hideAllStockQsIcons) {
            // Samsung's Quick Settings header ignores send-disable-flag system-icons and only
            // obeys secure icon_blacklist — expand to the full Samsung right-side slot list
            // (same slots Good Lock QuickStar toggles off) while leaving clock & privacy chips untouched.
            keys.addAll(SAMSUNG_QS_INDICATOR_SLOTS)
            if (quickSettings.pixelCompat) {
                keys.addAll(AOSP_PIXEL_QS_INDICATOR_SLOTS)
            }
            quickSettings.extraHiddenSlots.forEach { raw ->
                val clean = raw.trim().lowercase()
                if (clean.isNotEmpty() && !PROTECTED_BLACKLIST_SLOTS.contains(clean)) {
                    keys.add(clean)
                }
            }
        }
        // Note: stock clock visibility is controlled exclusively via cmd statusbar send-disable-flag
        // so Native One UI Now Bar Auto-Yield can hand back the left side instantaneously with zero flicker.
        return keys.joinToString(",")
    }

    fun isClockOnLeft(): Boolean = dualStatusBar.clockPosition == "left"

    fun isClockOnRight(): Boolean =
        dualStatusBar.clockPosition == "right_far_end" ||
            dualStatusBar.clockPosition == "right_before_battery" ||
            dualStatusBar.clockPosition == "right_before_icons"

    fun isClockCentered(): Boolean = dualStatusBar.clockPosition == "center"

    fun isClockHidden(): Boolean = dualStatusBar.clockPosition == "hidden"

    fun usesDualLeftClock(): Boolean =
        dualStatusBar.enabled && dualStatusBar.dualClockSide && isClockOnLeft()

    fun usesSingleRowCustomClock(): Boolean {
        if (!isClockOnLeft()) return false
        val dualClock = dualStatusBar.enabled && dualStatusBar.dualClockSide
        return !dualClock && (
            dualStatusBar.singleRowShowAmPm ||
                dualStatusBar.singleRowShowDate ||
                dualStatusBar.clockShowSeconds ||
                dualStatusBar.clock24HourMode != "system" ||
                dualStatusBar.clockColorMode != "adaptive" ||
                dualStatusBar.clockChip.enabled ||
                StatusBarFontManager.isSlotCustomized(this, StatusBarFontSlot.CLOCK)
            )
    }

    fun usesAnyCustomClock(): Boolean =
        usesDualLeftClock() || usesSingleRowCustomClock() || isClockOnRight() || isClockCentered()

    fun shouldHideStockClock(): Boolean =
        !isClockOnLeft() || usesDualLeftClock() || usesSingleRowCustomClock()

    fun usesDynamicIslandLiveActivities(): Boolean =
        dynamicIsland.enabled && dynamicIsland.mode == "full_island"

    fun shouldReplaceStockNotifications(): Boolean {
        if (dualStatusBar.hideAllNotificationIcons) return true
        val dualClock = dualStatusBar.enabled && dualStatusBar.dualClockSide
        return dualClock ||
            dualStatusBar.customNotificationIcons ||
            usesStatusCraftLivePill() ||
            usesDynamicIslandLiveActivities()
    }

    fun usesStatusCraftLivePill(): Boolean {
        if (usesDynamicIslandLiveActivities()) return false
        if (!dualStatusBar.showLiveNotificationPill) return false
        val dualClock = dualStatusBar.enabled && dualStatusBar.dualClockSide
        if (dualClock) {
            // Supported across every Dual Clock layout (and stays active on the left when clock moves right/center)
            return true
        }
        return dualStatusBar.singleRowLivePill
    }

    fun shouldYieldLeftToNativeNowBar(
        hasLiveActivity: Boolean,
        hasScreenRecording: Boolean = false,
        hasScreenRecordingPill: Boolean = false
    ): Boolean {
        val handlesLiveActivity = usesStatusCraftLivePill() || usesDynamicIslandLiveActivities()
        val screenRecordNeedsYield = hasScreenRecording && (
            dualStatusBar.yieldScreenRecordingToNativeNowBar ||
                !handlesLiveActivity ||
                !hasScreenRecordingPill
            )
        return screenRecordNeedsYield ||
            (hasLiveActivity && !dualStatusBar.hideAllNotificationIcons && !handlesLiveActivity)
    }

    fun effectiveLockScreenMode(): String =
        if (overlayBehavior.hideOnLockScreen || lockScreen.mode == "hide_all") "hide_all" else lockScreen.mode

    fun isLockScreenFullyHidden(): Boolean = effectiveLockScreenMode() == "hide_all"

    fun showRightClusterOnLockScreen(): Boolean {
        val m = effectiveLockScreenMode()
        return m == "show_all" || (m == "custom" && lockScreen.showRightCluster)
    }

    fun lockScreenAlpha(): Float = lockScreen.opacity.coerceIn(35, 100) / 100f

    fun shouldHideChargingOnLockScreen(): Boolean =
        effectiveLockScreenMode() != "hide_all" && lockScreen.hideChargingEffects

    fun resolveForLockScreen(): StatusBarConfig {
        val m = effectiveLockScreenMode()
        if (m == "show_all") return this
        if (m == "hide_all") {
            return copy(
                customLogo = customLogo.copy(enabled = false),
                weatherBadge = weatherBadge.copy(enabled = false),
                statusBarBackdrop = statusBarBackdrop.copy(enabled = false),
                topBatteryBar = topBatteryBar.copy(enabled = false),
                dualStatusBar = dualStatusBar.copy(
                    dualClockSide = false,
                    clockPosition = "hidden",
                    singleRowShowAmPm = false,
                    singleRowShowDate = false,
                    clockShowSeconds = false,
                    clock24HourMode = "system",
                    hideAllNotificationIcons = true,
                    customNotificationIcons = false,
                    showLiveNotificationPill = false
                )
            )
        }
        val ls = lockScreen
        return copy(
            customLogo = customLogo.copy(enabled = customLogo.enabled && ls.showCustomLogo),
            weatherBadge = weatherBadge.copy(enabled = weatherBadge.enabled && ls.showWeatherBadge),
            statusBarBackdrop = statusBarBackdrop.copy(enabled = statusBarBackdrop.enabled && ls.showBackdropBar),
            topBatteryBar = topBatteryBar.copy(
                enabled = topBatteryBar.enabled && ls.showRightCluster,
                chargingAnimation = topBatteryBar.chargingAnimation && !ls.hideChargingEffects
            ),
            dualStatusBar = dualStatusBar.copy(
                dualClockSide = dualStatusBar.dualClockSide && ls.showLeftClock,
                clockPosition = if (ls.showLeftClock) dualStatusBar.clockPosition else "hidden",
                singleRowShowAmPm = dualStatusBar.singleRowShowAmPm && ls.showLeftClock,
                singleRowShowDate = dualStatusBar.singleRowShowDate && ls.showLeftClock,
                clockShowSeconds = dualStatusBar.clockShowSeconds && ls.showLeftClock,
                clock24HourMode = if (ls.showLeftClock) dualStatusBar.clock24HourMode else "system",
                hideAllNotificationIcons = dualStatusBar.hideAllNotificationIcons || !ls.showNotifications,
                customNotificationIcons = dualStatusBar.customNotificationIcons && ls.showNotifications,
                showLiveNotificationPill = dualStatusBar.showLiveNotificationPill && ls.showNotifications
            )
        )
    }
}

data class PresetMeta(
    val id: String,
    val name: String,
    val category: String,
    val summary: String,
    val apply: (StatusBarConfig) -> StatusBarConfig
)

val PRESET_CATEGORIES: List<String> = listOf("All", "Icon Packs", "OneUI Stock", "Minimalist", "Neon", "Industrial")

val BUILTIN_PRESETS: List<PresetMeta> = listOf(
    PresetMeta("sanguine_pack", "Sanguine Sigils", "Icon Packs", "Daemon-theme sigils: chamfered rune bars, angular wifi, leviathan-cross ember battery & pentagram emblem") { c ->
        c.copy(
            presetId = "sanguine_pack",
            signalStyle = "sanguine",
            wifiStyle = "sanguine",
            batteryStyle = "sanguine_leviathan",
            chargingAccentColor = "#FF5A26",
            batteryPercentMode = "outside_left",
            cornerRadius = 85,
            iconSpacing = 6,
            colorMode = "adaptive",
            batteryPercentColorMode = "adaptive",
            batteryFillStyle = "solid",
            batteryChargingAnimation = "energy_sweep",
            batteryNeonGlow = BatteryNeonGlowConfig(enabled = false),
            batteryColorRules = BatteryColorRules(enabled = false),
            systemIcons = c.systemIcons.copy(iconStyle = "sanguine"),
            customIconPack = c.customIconPack.copy(useCustomSignal = false, useCustomBattery = false)
        )
    },
    PresetMeta("velo_pack", "Velo Icon Pack", "Icon Packs", "Rounded-stroke Wi-Fi shield, curved wedge signal bars, soft capsule battery & system icons") { c ->
        c.copy(
            presetId = "velo_pack",
            signalStyle = "velo",
            wifiStyle = "velo",
            batteryStyle = "velo_capsule",
            batteryPercentMode = "outside_left",
            cornerRadius = 85,
            iconSpacing = 6,
            colorMode = "adaptive",
            batteryPercentColorMode = "adaptive",
            batteryFillStyle = "solid",
            batteryChargingAnimation = "pulse_bolt",
            batteryNeonGlow = BatteryNeonGlowConfig(enabled = false),
            batteryColorRules = BatteryColorRules(enabled = false),
            systemIcons = c.systemIcons.copy(iconStyle = "velo"),
            customIconPack = c.customIconPack.copy(useCustomSignal = false, useCustomBattery = false)
        )
    },
    PresetMeta("plush_pack", "Plush Icon Pack", "Icon Packs", "Chunky duotone Wi-Fi arcs, rounded pill signal bars, cushioned capsule battery & system icons") { c ->
        c.copy(
            presetId = "plush_pack",
            signalStyle = "plush",
            wifiStyle = "plush",
            batteryStyle = "plush_capsule",
            batteryPercentMode = "outside_left",
            cornerRadius = 85,
            iconSpacing = 6,
            colorMode = "adaptive",
            batteryPercentColorMode = "adaptive",
            batteryFillStyle = "solid",
            batteryChargingAnimation = "pulse_bolt",
            batteryNeonGlow = BatteryNeonGlowConfig(enabled = false),
            batteryColorRules = BatteryColorRules(enabled = false),
            systemIcons = c.systemIcons.copy(iconStyle = "plush"),
            customIconPack = c.customIconPack.copy(useCustomSignal = false, useCustomBattery = false)
        )
    },
    PresetMeta("halo_pack", "Halo Icon Pack", "Icon Packs", "Ultra-thin stacked Wi-Fi arcs, sleek signal stems, floating-cap vertical battery & system icons") { c ->
        c.copy(
            presetId = "halo_pack",
            signalStyle = "halo",
            wifiStyle = "halo",
            batteryStyle = "halo_capsule",
            batteryPercentMode = "outside_left",
            cornerRadius = 85,
            iconSpacing = 6,
            colorMode = "adaptive",
            batteryPercentColorMode = "adaptive",
            batteryFillStyle = "solid",
            batteryChargingAnimation = "pulse_bolt",
            batteryNeonGlow = BatteryNeonGlowConfig(enabled = false),
            batteryColorRules = BatteryColorRules(enabled = false),
            systemIcons = c.systemIcons.copy(iconStyle = "halo"),
            customIconPack = c.customIconPack.copy(useCustomSignal = false, useCustomBattery = false)
        )
    },
    PresetMeta("slate_pack", "Slate Icon Pack", "Icon Packs", "Vertical alpha-fade shaded Wi-Fi bands, smooth rounded signal bars, horizontal pill battery & system icons") { c ->
        c.copy(
            presetId = "slate_pack",
            signalStyle = "slate",
            wifiStyle = "slate",
            batteryStyle = "slate_pill",
            batteryPercentMode = "outside_left",
            cornerRadius = 85,
            iconSpacing = 6,
            colorMode = "adaptive",
            batteryPercentColorMode = "adaptive",
            batteryFillStyle = "solid",
            batteryChargingAnimation = "pulse_bolt",
            batteryNeonGlow = BatteryNeonGlowConfig(enabled = false),
            batteryColorRules = BatteryColorRules(enabled = false),
            systemIcons = c.systemIcons.copy(iconStyle = "slate"),
            customIconPack = c.customIconPack.copy(useCustomSignal = false, useCustomBattery = false)
        )
    },
    PresetMeta("pulse_pack", "Pulse Icon Pack", "Icon Packs", "Broken-line geometric system icons, bold rounded Wi-Fi arcs, waveform signal bars & horizontal battery") { c ->
        c.copy(
            presetId = "pulse_pack",
            signalStyle = "pulse",
            wifiStyle = "pulse",
            batteryStyle = "pulse_pill",
            batteryPercentMode = "outside_left",
            cornerRadius = 85,
            iconSpacing = 6,
            colorMode = "adaptive",
            batteryPercentColorMode = "adaptive",
            batteryFillStyle = "solid",
            batteryChargingAnimation = "pulse_bolt",
            batteryNeonGlow = BatteryNeonGlowConfig(enabled = false),
            batteryColorRules = BatteryColorRules(enabled = false),
            systemIcons = c.systemIcons.copy(iconStyle = "pulse"),
            customIconPack = c.customIconPack.copy(useCustomSignal = false, useCustomBattery = false)
        )
    },
    PresetMeta("prism_pack", "Prism Icon Pack", "Icon Packs", "Duotone layered-glass signal, Wi-Fi arcs, frosted pill battery & soft translucent system icons") { c ->
        c.copy(
            presetId = "prism_pack",
            signalStyle = "prism",
            wifiStyle = "prism",
            batteryStyle = "prism_pill",
            batteryPercentMode = "outside_left",
            cornerRadius = 85,
            iconSpacing = 6,
            colorMode = "adaptive",
            batteryPercentColorMode = "adaptive",
            batteryFillStyle = "solid",
            batteryChargingAnimation = "pulse_bolt",
            batteryNeonGlow = BatteryNeonGlowConfig(enabled = false),
            batteryColorRules = BatteryColorRules(enabled = false),
            systemIcons = c.systemIcons.copy(iconStyle = "prism"),
            customIconPack = c.customIconPack.copy(useCustomSignal = false, useCustomBattery = false)
        )
    },
    PresetMeta("glyph_pack", "Glyph Icon Pack", "Icon Packs", "Precision micro-dot matrix signal, dotted Wi-Fi fan, dot-grid battery & matrix system icons") { c ->
        c.copy(
            presetId = "glyph_pack",
            signalStyle = "glyph",
            wifiStyle = "glyph",
            batteryStyle = "glyph_pill",
            batteryPercentMode = "outside_left",
            cornerRadius = 85,
            iconSpacing = 6,
            colorMode = "adaptive",
            batteryPercentColorMode = "adaptive",
            batteryFillStyle = "solid",
            batteryChargingAnimation = "pulse_bolt",
            batteryNeonGlow = BatteryNeonGlowConfig(enabled = false),
            batteryColorRules = BatteryColorRules(enabled = false),
            systemIcons = c.systemIcons.copy(iconStyle = "glyph"),
            customIconPack = c.customIconPack.copy(useCustomSignal = false, useCustomBattery = false)
        )
    },
    PresetMeta("chip_pack", "Chip Icon Pack", "Icon Packs", "Tactile solid squircle badges with clean negative-space cutouts across signal, Wi-Fi & system icons") { c ->
        c.copy(
            presetId = "chip_pack",
            signalStyle = "chip",
            wifiStyle = "chip",
            batteryStyle = "chip_badge",
            batteryPercentMode = "outside_left",
            cornerRadius = 85,
            iconSpacing = 6,
            colorMode = "adaptive",
            batteryPercentColorMode = "adaptive",
            batteryFillStyle = "solid",
            batteryChargingAnimation = "pulse_bolt",
            batteryNeonGlow = BatteryNeonGlowConfig(enabled = false),
            batteryColorRules = BatteryColorRules(enabled = false),
            systemIcons = c.systemIcons.copy(iconStyle = "chip"),
            customIconPack = c.customIconPack.copy(useCustomSignal = false, useCustomBattery = false)
        )
    },
    PresetMeta("apex_pack", "Apex Icon Pack", "Icon Packs", "45° chamfered technical geometry with beveled octagons, angled signal bars & industrial battery") { c ->
        c.copy(
            presetId = "apex_pack",
            signalStyle = "apex",
            wifiStyle = "apex",
            batteryStyle = "apex_bar",
            batteryPercentMode = "outside_left",
            cornerRadius = 25,
            iconSpacing = 6,
            colorMode = "adaptive",
            batteryPercentColorMode = "adaptive",
            batteryFillStyle = "solid",
            batteryChargingAnimation = "pulse_bolt",
            batteryNeonGlow = BatteryNeonGlowConfig(enabled = false),
            batteryColorRules = BatteryColorRules(enabled = false),
            systemIcons = c.systemIcons.copy(iconStyle = "apex"),
            customIconPack = c.customIconPack.copy(useCustomSignal = false, useCustomBattery = false)
        )
    },
    PresetMeta("air_pack", "Air Icon Pack", "Icon Packs", "Ultra-minimal open hairline strokes with rounded caps across signal, Wi-Fi, battery & system icons") { c ->
        c.copy(
            presetId = "air_pack",
            signalStyle = "air",
            wifiStyle = "air",
            batteryStyle = "air_capsule",
            batteryPercentMode = "outside_left",
            cornerRadius = 90,
            iconSpacing = 6,
            colorMode = "adaptive",
            batteryPercentColorMode = "adaptive",
            batteryFillStyle = "solid",
            batteryChargingAnimation = "pulse_bolt",
            batteryNeonGlow = BatteryNeonGlowConfig(enabled = false),
            batteryColorRules = BatteryColorRules(enabled = false),
            systemIcons = c.systemIcons.copy(iconStyle = "air"),
            customIconPack = c.customIconPack.copy(useCustomSignal = false, useCustomBattery = false)
        )
    },
    PresetMeta("pixel8_pack", "8-Bit Icon Pack", "Icon Packs", "Retro pixel-grid snapped blocks for signal stairs, stepped Wi-Fi waves, segmented battery & system icons") { c ->
        c.copy(
            presetId = "pixel8_pack",
            signalStyle = "pixel8",
            wifiStyle = "pixel8",
            batteryStyle = "pixel8_bar",
            batteryPercentMode = "outside_left",
            cornerRadius = 10,
            iconSpacing = 6,
            colorMode = "adaptive",
            batteryPercentColorMode = "adaptive",
            batteryFillStyle = "solid",
            batteryChargingAnimation = "pulse_bolt",
            batteryNeonGlow = BatteryNeonGlowConfig(enabled = false),
            batteryColorRules = BatteryColorRules(enabled = false),
            systemIcons = c.systemIcons.copy(iconStyle = "pixel8"),
            customIconPack = c.customIconPack.copy(useCustomSignal = false, useCustomBattery = false)
        )
    },
    PresetMeta("oneui9_refined", "One UI 9 Refined", "OneUI Stock", "Stock-refined pill battery and tapered 5-bar signal") { c ->
        c.copy(
            presetId = "oneui9_refined",
            signalStyle = "oneui9",
            wifiStyle = "oneui9_arc",
            batteryStyle = "oneui9_pill",
            batteryPercentMode = "inside",
            cornerRadius = 85,
            iconSpacing = 6,
            colorMode = "adaptive",
            batteryPercentColorMode = "adaptive",
            batteryFillStyle = "solid",
            batteryChargingAnimation = "pulse_bolt",
            batteryNeonGlow = BatteryNeonGlowConfig(enabled = false),
            batteryColorRules = BatteryColorRules(enabled = false),
            systemIcons = c.systemIcons.copy(iconStyle = "default"),
            customIconPack = c.customIconPack.copy(useCustomSignal = false, useCustomBattery = false)
        )
    },
    PresetMeta("ios_clean", "iOS Capsule Clean", "OneUI Stock", "Rounded capsule signal bars with wide Dynamic pill battery") { c ->
        c.copy(
            presetId = "ios_clean",
            signalStyle = "ios_capsule",
            wifiStyle = "ios_solid",
            batteryStyle = "ios_dynamic",
            batteryPercentMode = "inside",
            cornerRadius = 95,
            iconSpacing = 7,
            colorMode = "adaptive",
            batteryFillStyle = "solid",
            batteryNeonGlow = BatteryNeonGlowConfig(enabled = false),
            batteryColorRules = BatteryColorRules(enabled = false),
            customIconPack = c.customIconPack.copy(useCustomSignal = false, useCustomBattery = false)
        )
    },
    PresetMeta("pixel_material", "Pixel Material", "OneUI Stock", "AOSP triangle wedge, solid radar fan, and vertical cell") { c ->
        c.copy(
            presetId = "pixel_material",
            signalStyle = "aosp_wedge",
            wifiStyle = "pixel_fan",
            batteryStyle = "vertical_classic",
            batteryPercentMode = "outside_left",
            cornerRadius = 35,
            iconSpacing = 6,
            colorMode = "adaptive",
            batteryFillStyle = "solid",
            batteryNeonGlow = BatteryNeonGlowConfig(enabled = false),
            batteryColorRules = BatteryColorRules(enabled = false),
            customIconPack = c.customIconPack.copy(useCustomSignal = false, useCustomBattery = false)
        )
    },
    PresetMeta("stealth_dots", "Stealth Circular", "Minimalist", "Minimal signal dots with compact radial battery ring") { c ->
        c.copy(
            presetId = "stealth_dots",
            signalStyle = "minimal_dots",
            wifiStyle = "minimal_bars",
            batteryStyle = "circular_ring",
            batteryPercentMode = "inside",
            cornerRadius = 100,
            iconSpacing = 8,
            colorMode = "adaptive",
            batteryFillStyle = "solid",
            batteryNeonGlow = BatteryNeonGlowConfig(enabled = false),
            batteryColorRules = BatteryColorRules(enabled = false),
            customIconPack = c.customIconPack.copy(useCustomSignal = false, useCustomBattery = false)
        )
    },
    PresetMeta("dotted_halo", "Dotted Halo", "Minimalist", "12-node dotted ring paired with minimalist dot arrays") { c ->
        c.copy(
            presetId = "dotted_halo",
            signalStyle = "minimal_dots",
            wifiStyle = "dot_matrix",
            batteryStyle = "dotted_ring",
            batteryPercentMode = "outside_left",
            cornerRadius = 100,
            iconSpacing = 7,
            colorMode = "adaptive",
            batteryFillStyle = "solid",
            batteryNeonGlow = BatteryNeonGlowConfig(enabled = false),
            batteryColorRules = BatteryColorRules(enabled = false),
            customIconPack = c.customIconPack.copy(useCustomSignal = false, useCustomBattery = false)
        )
    },
    PresetMeta("typo_minimal", "Minimalist Text", "Minimalist", "Stacked micro signal with pure typographic battery readout") { c ->
        c.copy(
            presetId = "typo_minimal",
            signalStyle = "stacked_dual",
            wifiStyle = "minimal_bars",
            batteryStyle = "text_only",
            batteryPercentMode = "outside_right",
            cornerRadius = 60,
            iconSpacing = 6,
            colorMode = "adaptive",
            batteryFillStyle = "solid",
            batteryNeonGlow = BatteryNeonGlowConfig(enabled = false),
            batteryColorRules = BatteryColorRules(enabled = false),
            customIconPack = c.customIconPack.copy(useCustomSignal = false, useCustomBattery = false)
        )
    },
    PresetMeta("cyber_cyan", "Cyber Neon Cyan", "Neon", "Matrix signal bars with electric cyan neon glow") { c ->
        c.copy(
            presetId = "cyber_cyan",
            signalStyle = "matrix_blocks",
            wifiStyle = "sharp_chevron",
            batteryStyle = "segmented_4",
            batteryPercentMode = "outside_right",
            cornerRadius = 35,
            iconSpacing = 7,
            colorMode = "custom",
            customTintColor = "#38BDF8",
            batteryFillStyle = "gradient",
            batteryChargingAnimation = "energy_sweep",
            batteryColorRules = BatteryColorRules(enabled = false),
            batteryNeonGlow = BatteryNeonGlowConfig(enabled = true, intensity = 11, colorMode = "custom", customColor = "#38BDF8"),
            customIconPack = c.customIconPack.copy(useCustomSignal = false, useCustomBattery = false)
        )
    },
    PresetMeta("emerald_pulse", "Emerald Pulse", "Neon", "Slanted split capsule bathed in vivid OLED emerald glow") { c ->
        c.copy(
            presetId = "emerald_pulse",
            signalStyle = "ios_capsule",
            wifiStyle = "ring_beacon",
            batteryStyle = "liquid_capsule",
            batteryPercentMode = "inside",
            cornerRadius = 95,
            iconSpacing = 7,
            colorMode = "custom",
            customTintColor = "#22C55E",
            batteryFillStyle = "gradient",
            batteryChargingAnimation = "fill_wave",
            batteryColorRules = BatteryColorRules(enabled = false),
            batteryNeonGlow = BatteryNeonGlowConfig(enabled = true, intensity = 10, colorMode = "custom", customColor = "#22C55E"),
            customIconPack = c.customIconPack.copy(useCustomSignal = false, useCustomBattery = false)
        )
    },
    PresetMeta("ultraviolet_arc", "Ultraviolet Arc", "Neon", "Dial arc gauge with luminous violet neon bloom") { c ->
        c.copy(
            presetId = "ultraviolet_arc",
            signalStyle = "oneui9",
            wifiStyle = "capsule_stack",
            batteryStyle = "dash_gauge",
            batteryPercentMode = "outside_right",
            cornerRadius = 85,
            iconSpacing = 7,
            colorMode = "custom",
            customTintColor = "#A855F7",
            batteryFillStyle = "gradient",
            batteryChargingAnimation = "pulse_bolt",
            batteryColorRules = BatteryColorRules(enabled = false),
            batteryNeonGlow = BatteryNeonGlowConfig(enabled = true, intensity = 12, colorMode = "custom", customColor = "#A855F7"),
            customIconPack = c.customIconPack.copy(useCustomSignal = false, useCustomBattery = false)
        )
    },
    PresetMeta("nothing_matrix", "Matrix Industrial", "Industrial", "Segmented blocks, angular radar, and 4-cell battery bar") { c ->
        c.copy(
            presetId = "nothing_matrix",
            signalStyle = "matrix_blocks",
            wifiStyle = "sharp_chevron",
            batteryStyle = "segmented_4",
            batteryPercentMode = "outside_right",
            cornerRadius = 15,
            iconSpacing = 7,
            colorMode = "adaptive",
            batteryFillStyle = "solid",
            batteryNeonGlow = BatteryNeonGlowConfig(enabled = false),
            batteryColorRules = BatteryColorRules(enabled = false),
            customIconPack = c.customIconPack.copy(useCustomSignal = false, useCustomBattery = false)
        )
    },
    PresetMeta("health_gauge", "Telemetry Dial Gauge", "Industrial", "Level-aware green/amber/red arc gauge with gradient fill") { c ->
        c.copy(
            presetId = "health_gauge",
            signalStyle = "oneui9",
            wifiStyle = "ring_beacon",
            batteryStyle = "dash_gauge",
            batteryPercentMode = "outside_right",
            cornerRadius = 65,
            iconSpacing = 6,
            colorMode = "adaptive",
            batteryFillStyle = "gradient",
            batteryNeonGlow = BatteryNeonGlowConfig(enabled = false),
            batteryColorRules = BatteryColorRules(
                enabled = true,
                highThreshold = 60,
                midThreshold = 30,
                lowThreshold = 15,
                highColor = "#22C55E",
                midColor = "#FACC15",
                midLowColor = "#F97316",
                lowColor = "#EF4444"
            ),
            customIconPack = c.customIconPack.copy(useCustomSignal = false, useCustomBattery = false)
        )
    }
)

object ConfigStore {
    private const val PREFS_NAME = "statuscraft_oneui9_prefs"
    const val KEY_CONFIG_JSON = "config_json_v1"

    private val DEFAULT_EXPORTED_CONFIG_B64 = """
eyJwcmVzZXRJZCI6Im9uZXVpOV9yZWZpbmVkIiwic2lnbmFsU3R5bGUiOiJvbmV1aTkiLCJ3aWZpU3R5
bGUiOiJvbmV1aTlfYXJjIiwiYmF0dGVyeVN0eWxlIjoib25ldWk5X3BpbGwiLCJiYXR0ZXJ5UGVyY2Vu
dE1vZGUiOiJpbnNpZGUiLCJpY29uU2NhbGUiOjEsImNvcm5lclJhZGl1cyI6ODAsImljb25TcGFjaW5n
Ijo2LCJjb2xvck1vZGUiOiJhZGFwdGl2ZSIsImN1c3RvbVRpbnRDb2xvciI6IiMzOEJERjgiLCJjaGFy
Z2luZ0FjY2VudENvbG9yIjoiIzIyQzU1RSIsImxvd0JhdHRlcnlDb2xvciI6IiNFRjQ0NDQiLCJiYXR0
ZXJ5RmlsbFN0eWxlIjoic29saWQiLCJiYXR0ZXJ5Q2hhcmdpbmdBbmltYXRpb24iOiJlbmVyZ3lfc3dl
ZXAiLCJiYXR0ZXJ5UGVyY2VudENvbG9yTW9kZSI6ImFkYXB0aXZlIiwiYmF0dGVyeVBlcmNlbnRDb2xv
ciI6IiNGOEZBRkMiLCJiYXR0ZXJ5Q29sb3JSdWxlcyI6eyJlbmFibGVkIjpmYWxzZSwiaGlnaFRocmVz
aG9sZCI6NjAsIm1pZFRocmVzaG9sZCI6MzAsImxvd1RocmVzaG9sZCI6MTUsImhpZ2hDb2xvciI6IiMy
MkM1NUUiLCJtaWRDb2xvciI6IiNFQUIzMDgiLCJtaWRMb3dDb2xvciI6IiNGOTczMTYiLCJsb3dDb2xv
ciI6IiNFRjQ0NDQifSwiYmF0dGVyeU5lb25HbG93Ijp7ImVuYWJsZWQiOmZhbHNlLCJpbnRlbnNpdHki
OjgsImNvbG9yTW9kZSI6Im1hdGNoX3J1bGVzIiwiY3VzdG9tQ29sb3IiOiIjMzhCREY4In0sImJhdHRl
cnlEcm9wU2hhZG93SW50ZW5zaXR5IjowLCJpY29uR2VvbWV0cnkiOnsic2lnbmFsIjp7IndpZHRoU2Nh
bGUiOjEsImhlaWdodFNjYWxlIjoxLCJzdHJva2VTY2FsZSI6MX0sImJhdHRlcnkiOnsid2lkdGhTY2Fs
ZSI6MSwiaGVpZ2h0U2NhbGUiOjEsInN0cm9rZVNjYWxlIjoxfX0sImljb25WZXJ0aWNhbEFsaWduIjp7
InNpZ25hbCI6ImNlbnRlciIsIndpZmkiOiJjZW50ZXIiLCJiYXR0ZXJ5IjoiY2VudGVyIn0sInN5c3Rl
bUljb25zIjp7ImVuYWJsZWQiOnRydWUsInNob3dTcGVlZCI6dHJ1ZSwic2hvd1ZwbiI6dHJ1ZSwic2hv
d1ZvbHVtZSI6dHJ1ZSwic2hvd0JsdWV0b290aCI6dHJ1ZSwic2hvd0FsYXJtIjp0cnVlLCJzaG93RG5k
Ijp0cnVlLCJzaG93TmZjIjpmYWxzZSwic2hvd0FpcnBsYW5lIjp0cnVlLCJzaG93SG90c3BvdCI6dHJ1
ZSwic2hvd0JhdHRlcnlTYXZlciI6dHJ1ZSwic2hvd0R1YWxTaW0iOmZhbHNlLCJmb250V2VpZ2h0Ijo1
MDAsInN0cm9rZVdpZHRoIjoxLjUsImljb25PcmRlciI6WyJzcGVlZCIsIm5mYyIsImFsYXJtIiwiYmx1
ZXRvb3RoIiwiZG5kIiwidm9sdW1lIiwidnBuIiwiYmF0dGVyeV9zYXZlciIsImhvdHNwb3QiLCJhaXJw
bGFuZSJdfSwiY3VzdG9tSWNvblBhY2siOnsicGFja05hbWUiOiJNeSBDdXN0b20gU1ZHIFBhY2siLCJ1
c2VDdXN0b21TaWduYWwiOmZhbHNlLCJ1c2VDdXN0b21CYXR0ZXJ5IjpmYWxzZSwidGludE1vZGUiOiJt
b25vY2hyb21lIiwic2lnbmFsQnlMZXZlbCI6e319LCJzaG93TmV0d29ya0JhZGdlIjp0cnVlLCJoaWRl
TmV0d29ya0JhZGdlT25XaWZpIjp0cnVlLCJuZXR3b3JrQmFkZ2VUeXBlIjoiQXV0byIsInNob3dXaWZp
QWN0aXZpdHkiOnRydWUsImRlcGxveW1lbnRNZXRob2QiOiJzaGl6dWt1X292ZXJsYXkiLCJhcHBQYWNr
YWdlTmFtZSI6ImRldi5zdGF0dXNjcmFmdC5vbmV1aTkiLCJvdmVybGF5UGFja2FnZU5hbWUiOiJkZXYu
c3RhdHVzY3JhZnQub25ldWk5LnN5c3RlbXVpLnJybyIsImFwcFZlcnNpb25Db2RlIjoxLCJibGFja2xp
c3QiOnsibW9iaWxlIjp0cnVlLCJ3aWZpIjp0cnVlLCJiYXR0ZXJ5Ijp0cnVlLCJibHVldG9vdGgiOmZh
bHNlLCJhbGFybV9jbG9jayI6ZmFsc2UsInZvbHVtZSI6ZmFsc2UsIm5mYyI6ZmFsc2UsInZwbiI6ZmFs
c2V9LCJhdXRvSGlkZVN0b2NrSWNvbnMiOnRydWUsInF1aWNrU2V0dGluZ3MiOnsiZW5hYmxlZCI6dHJ1
ZSwiaGlkZUFsbFN0b2NrUXNJY29ucyI6dHJ1ZSwiaGlkZVN0b2NrQmF0dGVyeVBlcmNlbnQiOnRydWUs
ImV4dHJhSGlkZGVuU2xvdHMiOltdLCJtYXNrQmFja2Ryb3AiOmZhbHNlLCJ1c2VDdXN0b21Qb3NpdGlv
biI6ZmFsc2UsIm9mZnNldFgiOjE0LCJvZmZzZXRZIjowLCJiYWNrZHJvcFRoZW1lIjoiYXV0byIsInBp
eGVsQ29tcGF0IjpmYWxzZSwibWFza0NvbG9yTW9kZSI6ImF1dG9fdGhlbWUiLCJtYXNrQ3VzdG9tQ29s
b3IiOiIjMDAwMDAwIiwibWFza09wYWNpdHkiOjkyLCJtYXNrRXh0cmFXaWR0aCI6MCwibWFza0hlaWdo
dCI6MCwibWFza0Nvcm5lclJhZGl1cyI6OTksImhlYWRlckJhbm5lciI6eyJlbmFibGVkIjpmYWxzZSwi
c291cmNlIjoiZ3JhZGllbnQiLCJpbWFnZURhdGFVcmwiOiIiLCJpbWFnZU5hbWUiOiIiLCJzb2xpZENv
bG9yIjoiIzAwMDAwMCIsImdyYWRpZW50U3RhcnRDb2xvciI6IiMwRjE3MkEiLCJncmFkaWVudEVuZENv
bG9yIjoiIzFENEVEOCIsImdyYWRpZW50QW5nbGUiOjEzNSwiaGVpZ2h0RHAiOjEwNCwib3BhY2l0eSI6
MTAwLCJib3R0b21GYWRlUGVyY2VudCI6MzUsImNvcm5lclJhZGl1c0RwIjowLCJob3Jpem9udGFsTWFy
Z2luRHAiOjAsIm9mZnNldFlEcCI6MCwiZGFya1NjcmltT3BhY2l0eSI6MjAsImNyb3BNb2RlIjoiY2Vu
dGVyIiwicHJlc2VydmVBY3Rpb25CdXR0b25zIjp0cnVlLCJjdXRvdXRUb3BEcCI6NDYsImN1dG91dEhl
aWdodERwIjo0OCwiY3V0b3V0V2lkdGhEcCI6MTYwLCJjdXRvdXRSaWdodE1hcmdpbkRwIjoxMiwiYWRh
cHRpdmVTaGFkZUN1dG91dCI6dHJ1ZX19LCJkdWFsU3RhdHVzQmFyIjp7ImVuYWJsZWQiOmZhbHNlLCJs
YXlvdXQiOiJjb3JlX3RvcCIsInJvd0dhcCI6Miwicm93U2NhbGUiOjAuNzgsImV4dHJhSGVpZ2h0Ijo2
LCJkdWFsQ2xvY2tTaWRlIjp0cnVlLCJoaWRlQWxsTm90aWZpY2F0aW9uSWNvbnMiOmZhbHNlLCJjdXN0
b21Ob3RpZmljYXRpb25JY29ucyI6dHJ1ZSwic2luZ2xlUm93U2hvd0FtUG0iOmZhbHNlLCJzaW5nbGVS
b3dTaG93RGF0ZSI6ZmFsc2UsImNsb2NrU2hvd0FtUG0iOmZhbHNlLCJjbG9ja1Nob3dTZWNvbmRzIjpm
YWxzZSwiY2xvY2syNEhvdXJNb2RlIjoic3lzdGVtIiwiaWdub3JlZE5vdGlmaWNhdGlvblBhY2thZ2Vz
IjpbXSwic2luZ2xlUm93Tm90aWZPZmZzZXRYIjo1OCwic2luZ2xlUm93Tm90aWZPZmZzZXRZIjowLCJj
bG9ja0xheW91dCI6ImNsb2NrX3RvcF9kYXRlX2JvdHRvbSIsImNsb2NrRGF0ZUZvcm1hdCI6InNob3J0
X2RheV9kYXRlIiwiY2xvY2tDdXN0b21EYXRlUGF0dGVybiI6IkVFRSwgTU1NIGQiLCJjbG9ja05vdGlm
aWNhdGlvbkNvbG9yTW9kZSI6ImFwcF90aW50ZWQiLCJzaG93TGl2ZU5vdGlmaWNhdGlvblBpbGwiOnRy
dWUsImNsb2NrRm9udFNpemUiOjEzLjUsImNsb2NrTm90aWZJY29uU2l6ZSI6MTUsImNsb2NrT2Zmc2V0
WCI6MTQsImNsb2NrT2Zmc2V0WSI6MH0sImN1c3RvbUxvZ28iOnsiZW5hYmxlZCI6ZmFsc2UsImxvZ29J
ZCI6ImJhdG1hbiIsInBvc2l0aW9uIjoibGVmdF9vZl9jbG9jayIsInNpemUiOjE2LCJjb2xvck1vZGUi
OiJhZGFwdGl2ZSIsImN1c3RvbUNvbG9yIjoiI0ZBQ0MxNSJ9LCJpY29uUmVuZGVyaW5nIjp7InNob3dE
ZWJ1Z1dpcmVmcmFtZXMiOmZhbHNlLCJzaG93Qm91bmRpbmdCb3hlcyI6dHJ1ZSwic2hvd0FsaWdubWVu
dEd1aWRlcyI6dHJ1ZSwic2hvd0ZvbnRNZXRyaWNzIjp0cnVlLCJzaG93RGltZW5zaW9uTGFiZWxzIjp0
cnVlLCJyZWZlcmVuY2VGb250U2l6ZURwIjoxMywiZGVuc2l0eVNjYWxlIjoxLCJzY29wZSI6ImFsbCJ9
LCJvdmVybGF5QmVoYXZpb3IiOnsiaGlkZUluRnVsbHNjcmVlbiI6dHJ1ZSwiaGlkZUluTGFuZHNjYXBl
IjpmYWxzZSwiaGlkZU9uTG9ja1NjcmVlbiI6ZmFsc2UsImF1dG9TdGFydE9uQm9vdCI6dHJ1ZSwiYnVy
bkluUHJvdGVjdGlvbiI6dHJ1ZSwiYWRhcHRpdmVDb250cmFzdE1vZGUiOiJhdXRvIn0sIm1lZGlhUGxh
eWVyIjp7ImVuYWJsZWQiOnRydWUsInRoZW1lIjoiYWxidW1fYXJ0IiwiY3VzdG9tQWNjZW50Q29sb3Ii
OiIjM0I4MkY2IiwibGF5b3V0IjoiZXhwYW5kZWQiLCJjb3JuZXJSYWRpdXNEcCI6MjgsIm9wYWNpdHki
Ojk2LCJzaG93QWxidW1BcnQiOnRydWUsInNob3dQcm9ncmVzc0JhciI6dHJ1ZSwicHJvZ3Jlc3NCYXJT
dHlsZSI6Im9uZXVpX3dhdmUiLCJwcm9ncmVzc1RodW1iU3R5bGUiOiJwaWxsIiwicHJvZ3Jlc3NDb2xv
ck1vZGUiOiJhdXRvIiwicHJvZ3Jlc3NDdXN0b21Db2xvciI6IiMzOEJERjgiLCJwcm9ncmVzc0Jhckhl
aWdodERwIjo0LCJzaG93UHJvZ3Jlc3NUaW1lc3RhbXBzIjp0cnVlLCJhdXRvRGlzbWlzc1NlYyI6MH0s
IndlYXRoZXJCYWRnZSI6eyJlbmFibGVkIjpmYWxzZSwiaWNvblN0eWxlIjoiY29sb3JfZHluYW1pYyIs
ImRpc3BsYXlNb2RlIjoiaWNvbl90ZW1wIiwicG9zaXRpb24iOiJyaWdodF9zdGF0dXMiLCJ1bml0Ijoi
ZiIsInNob3dVbml0TGV0dGVyIjpmYWxzZSwibG9jYXRpb25Nb2RlIjoiYXV0byIsIm1hbnVhbENpdHki
OiIiLCJsYXRpdHVkZSI6bnVsbCwibG9uZ2l0dWRlIjpudWxsLCJyZXNvbHZlZExvY2F0aW9uTmFtZSI6
IiIsInJlZnJlc2hJbnRlcnZhbE1pbnV0ZXMiOjMwLCJzaXplRHAiOjE0LCJ0ZW1wRm9udFNpemVEcCI6
MCwiaWNvblRlbXBHYXBEcCI6MiwiaWNvblNpZGUiOiJpY29uX2ZpcnN0Iiwib2Zmc2V0WURwIjowLCJj
b2xvck1vZGUiOiJhZGFwdGl2ZSIsImN1c3RvbUNvbG9yIjoiIzM4QkRGOCJ9LCJzdGF0dXNCYXJCYWNr
ZHJvcCI6eyJlbmFibGVkIjpmYWxzZSwiY29sb3IiOiIjMDAwMDAwIiwib3BhY2l0eSI6MTAwLCJoZWln
aHREcCI6MCwib2Zmc2V0WURwIjowLCJib3R0b21Db3JuZXJSYWRpdXNEcCI6MCwiaG9yaXpvbnRhbE1h
cmdpbkRwIjowLCJib3R0b21Cb3JkZXJFbmFibGVkIjpmYWxzZSwiZm9yY2VMaWdodEljb25zIjp0cnVl
fSwibG9ja1NjcmVlbiI6eyJtb2RlIjoic2hvd19hbGwiLCJzaG93UmlnaHRDbHVzdGVyIjp0cnVlLCJz
aG93TGVmdENsb2NrIjp0cnVlLCJzaG93Q3VzdG9tTG9nbyI6dHJ1ZSwic2hvd1dlYXRoZXJCYWRnZSI6
dHJ1ZSwic2hvd05vdGlmaWNhdGlvbnMiOmZhbHNlLCJzaG93QmFja2Ryb3BCYXIiOnRydWUsIm9wYWNp
dHkiOjEwMCwiaGlkZU9uQWx3YXlzT25EaXNwbGF5Ijp0cnVlLCJoaWRlQ2hhcmdpbmdFZmZlY3RzIjpm
YWxzZX19
""".trimIndent()

    private val cachedDefaultExportedConfig: StatusBarConfig by lazy {
        try {
            val raw = String(
                Base64.decode(DEFAULT_EXPORTED_CONFIG_B64, Base64.DEFAULT),
                Charsets.UTF_8
            )
            fromJson(raw)
        } catch (_: Throwable) {
            StatusBarConfig()
        }
    }

    fun defaultExportedConfig(): StatusBarConfig = cachedDefaultExportedConfig

    @Volatile
    private var cachedConfigEntry: Pair<String, StatusBarConfig>? = null

    fun load(context: Context): StatusBarConfig {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_CONFIG_JSON, null)
        return if (saved.isNullOrBlank()) {
            defaultExportedConfig()
        } else {
            val cached = cachedConfigEntry
            if (cached != null && cached.first == saved) {
                return cached.second
            }
            try {
                fromJson(saved).also { parsed ->
                    cachedConfigEntry = saved to parsed
                }
            } catch (_: Throwable) {
                defaultExportedConfig()
            }
        }
    }

    private const val KEY_USER_PRESETS_JSON = "user_saved_presets_json"
    private const val USER_PRESETS_FILE_NAME = "statuscraft_user_presets_v1.json"
    private val presetsLock = Any()
    @Volatile
    private var cachedUserPresets: List<UserSavedPreset>? = null
    @Volatile
    private var cachedAutoSwitchEntry: Pair<String, AutoSwitchPresetConfig>? = null
    private const val KEY_OVERLAY_DESIRED = "overlay_desired_running"
    private const val KEY_QS_BANNER_LAST_ROTATED_MS = "qs_banner_last_rotated_ms"
    const val KEY_AUTO_SWITCH_PRESET_JSON = "auto_switch_preset_json"
    const val KEY_AUTO_SWITCH_LAST_APPLIED_MS = "auto_switch_last_applied_ms"
    private const val KEY_AUTO_SWITCH_LAST_SLOT = "auto_switch_last_slot"
    private const val KEY_AUTO_SWITCH_LAST_NAME = "auto_switch_last_name"
    private const val KEY_SETUP_CHECKLIST_DISMISSED = "setup_health_checklist_dismissed_v1"
    private const val KEY_AUTOMATION_ENABLED = "automation_external_enabled_v1"
    private const val KEY_AUTOMATION_TOAST = "automation_show_toast_v1"
    private const val KEY_AUTOMATION_KEEP_CAL = "automation_keep_calibration_v1"
    private const val KEY_AUTOMATION_LAST_EVENT = "automation_last_event_v1"
    const val KEY_AUTOMATION_LAST_EVENT_MS = "automation_last_event_ms_v1"
    private val SAFE_PACKAGE_NAME_REGEX = Regex("^[A-Za-z][A-Za-z0-9_.]*$")

    fun sanitizePackageName(raw: String?, fallback: String): String {
        val trimmed = raw?.trim().orEmpty()
        return if (trimmed.length in 1..128 && SAFE_PACKAGE_NAME_REGEX.matches(trimmed)) {
            trimmed
        } else {
            fallback
        }
    }

    fun save(context: Context, config: StatusBarConfig) {
        val json = toJson(config)
        cachedConfigEntry = json to config
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_CONFIG_JSON, json).apply()
    }

    fun isAutomationEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_AUTOMATION_ENABLED, true)
    }

    fun setAutomationEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_AUTOMATION_ENABLED, enabled).apply()
    }

    fun isAutomationToastEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_AUTOMATION_TOAST, true)
    }

    fun setAutomationToastEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_AUTOMATION_TOAST, enabled).apply()
    }

    fun isAutomationKeepCalibration(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_AUTOMATION_KEEP_CAL, true)
    }

    fun setAutomationKeepCalibration(context: Context, keep: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_AUTOMATION_KEEP_CAL, keep).apply()
    }

    fun getLastAutomationEvent(context: Context): Pair<String, Long> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val summary = prefs.getString(KEY_AUTOMATION_LAST_EVENT, "") ?: ""
        val ts = prefs.getLong(KEY_AUTOMATION_LAST_EVENT_MS, 0L)
        return summary to ts
    }

    fun recordLastAutomationEvent(context: Context, summary: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_AUTOMATION_LAST_EVENT, summary.take(160))
            .putLong(KEY_AUTOMATION_LAST_EVENT_MS, System.currentTimeMillis())
            .apply()
    }

    fun isSetupChecklistDismissed(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_SETUP_CHECKLIST_DISMISSED, false)
    }

    fun setSetupChecklistDismissed(context: Context, dismissed: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_SETUP_CHECKLIST_DISMISSED, dismissed).apply()
    }

    fun isOverlayDesired(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_OVERLAY_DESIRED, false)
    }

    fun setOverlayDesired(context: Context, desired: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_OVERLAY_DESIRED, desired).apply()
    }

    fun getLastBannerRotationMs(context: Context): Long {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getLong(KEY_QS_BANNER_LAST_ROTATED_MS, 0L)
    }

    fun setLastBannerRotationMs(context: Context, timeMs: Long) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putLong(KEY_QS_BANNER_LAST_ROTATED_MS, timeMs).apply()
    }

    private fun parseUserPresetsJson(raw: String): List<UserSavedPreset> {
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id", "")
                    val name = o.optString("name", "")
                    val cfgJson = o.optString("configJson", "")
                    if (id.isBlank() || name.isBlank() || cfgJson.isBlank()) continue
                    add(
                        UserSavedPreset(
                            id = id,
                            name = name,
                            createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                            configJson = cfgJson
                        )
                    )
                }
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun writeUserPresetsFileLocked(file: File, serialized: String) {
        val tmp = File(file.parentFile, "$USER_PRESETS_FILE_NAME.tmp")
        try {
            tmp.writeText(serialized, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(serialized, Charsets.UTF_8)
                runCatching { tmp.delete() }
            }
        } catch (_: Throwable) {
            runCatching { tmp.delete() }
            runCatching { file.writeText(serialized, Charsets.UTF_8) }
        }
    }

    fun loadUserPresets(context: Context): List<UserSavedPreset> {
        cachedUserPresets?.let { return it }
        synchronized(presetsLock) {
            cachedUserPresets?.let { return it }
            val appCtx = context.applicationContext
            val file = File(appCtx.filesDir, USER_PRESETS_FILE_NAME)
            if (file.exists() && file.isFile) {
                val parsed = runCatching { file.readText(Charsets.UTF_8) }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?.let(::parseUserPresetsJson)
                    ?: emptyList()
                cachedUserPresets = parsed
                return parsed
            }
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val legacyRaw = prefs.getString(KEY_USER_PRESETS_JSON, null)
            if (!legacyRaw.isNullOrBlank()) {
                val parsed = parseUserPresetsJson(legacyRaw)
                writeUserPresetsFileLocked(file, legacyRaw)
                prefs.edit().remove(KEY_USER_PRESETS_JSON).apply()
                cachedUserPresets = parsed
                return parsed
            }
            cachedUserPresets = emptyList()
            return emptyList()
        }
    }

    fun saveUserPreset(context: Context, name: String, config: StatusBarConfig): List<UserSavedPreset> {
        val trimmed = name.trim().ifBlank { "My Preset" }
        val existing = loadUserPresets(context).toMutableList()
        val entry = UserSavedPreset(
            id = "user_${System.currentTimeMillis()}",
            name = trimmed,
            createdAt = System.currentTimeMillis(),
            configJson = toJson(config)
        )
        existing.add(0, entry)
        val trimmedList = existing.take(20)
        persistUserPresets(context, trimmedList)
        return trimmedList
    }

    fun deleteUserPreset(context: Context, id: String): List<UserSavedPreset> {
        val next = loadUserPresets(context).filterNot { it.id == id }
        persistUserPresets(context, next)
        val deletedRef = "user:$id"
        val autoCfg = loadAutoSwitchConfig(context)
        if (autoCfg.lightPresetRef == deletedRef || autoCfg.darkPresetRef == deletedRef) {
            saveAutoSwitchConfig(
                context,
                autoCfg.copy(
                    lightPresetRef = if (autoCfg.lightPresetRef == deletedRef) "" else autoCfg.lightPresetRef,
                    darkPresetRef = if (autoCfg.darkPresetRef == deletedRef) "" else autoCfg.darkPresetRef
                )
            )
        }
        return next
    }

    fun loadAutoSwitchConfig(context: Context): AutoSwitchPresetConfig {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_AUTO_SWITCH_PRESET_JSON, null) ?: return AutoSwitchPresetConfig()
        val cached = cachedAutoSwitchEntry
        if (cached != null && cached.first == raw) {
            return cached.second
        }
        return try {
            val o = JSONObject(raw)
            val mode = when (o.optString("mode", "theme")) {
                "schedule" -> "schedule"
                else -> "theme"
            }
            AutoSwitchPresetConfig(
                enabled = o.optBoolean("enabled", false),
                mode = mode,
                lightPresetRef = o.optString("lightPresetRef", ""),
                darkPresetRef = o.optString("darkPresetRef", ""),
                dayStartMinute = o.optInt("dayStartMinute", 7 * 60).coerceIn(0, 1439),
                nightStartMinute = o.optInt("nightStartMinute", 19 * 60).coerceIn(0, 1439),
                preserveCalibrationAndPersonal = o.optBoolean("preserveCalibrationAndPersonal", true)
            ).also { parsed ->
                cachedAutoSwitchEntry = raw to parsed
            }
        } catch (_: Throwable) {
            AutoSwitchPresetConfig()
        }
    }

    fun saveAutoSwitchConfig(context: Context, cfg: AutoSwitchPresetConfig) {
        val obj = JSONObject().apply {
            put("enabled", cfg.enabled)
            put("mode", cfg.mode)
            put("lightPresetRef", cfg.lightPresetRef)
            put("darkPresetRef", cfg.darkPresetRef)
            put("dayStartMinute", cfg.dayStartMinute.coerceIn(0, 1439))
            put("nightStartMinute", cfg.nightStartMinute.coerceIn(0, 1439))
            put("preserveCalibrationAndPersonal", cfg.preserveCalibrationAndPersonal)
        }
        val jsonStr = obj.toString()
        cachedAutoSwitchEntry = jsonStr to cfg
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit().putString(KEY_AUTO_SWITCH_PRESET_JSON, jsonStr)
        if (!cfg.enabled) {
            editor.remove(KEY_AUTO_SWITCH_LAST_SLOT)
        }
        editor.apply()
    }

    fun getLastAutoSwitchSlot(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_AUTO_SWITCH_LAST_SLOT, "") ?: ""
    }

    fun getLastAutoSwitchName(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_AUTO_SWITCH_LAST_NAME, "") ?: ""
    }

    fun getLastAutoSwitchAppliedMs(context: Context): Long {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getLong(KEY_AUTO_SWITCH_LAST_APPLIED_MS, 0L)
    }

    fun recordAutoSwitchApplied(
        context: Context,
        slot: String,
        presetName: String,
        timeMs: Long = System.currentTimeMillis()
    ) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_AUTO_SWITCH_LAST_SLOT, slot)
            .putString(KEY_AUTO_SWITCH_LAST_NAME, presetName)
            .putLong(KEY_AUTO_SWITCH_LAST_APPLIED_MS, timeMs)
            .apply()
    }

    fun clearAutoSwitchState(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .remove(KEY_AUTO_SWITCH_LAST_SLOT)
            .remove(KEY_AUTO_SWITCH_LAST_NAME)
            .remove(KEY_AUTO_SWITCH_LAST_APPLIED_MS)
            .apply()
    }

    private fun persistUserPresets(context: Context, presets: List<UserSavedPreset>) {
        val arr = JSONArray()
        presets.forEach { p ->
            arr.put(JSONObject().apply {
                put("id", p.id)
                put("name", p.name)
                put("createdAt", p.createdAt)
                put("configJson", p.configJson)
            })
        }
        val serialized = arr.toString()
        val appCtx = context.applicationContext
        synchronized(presetsLock) {
            cachedUserPresets = presets
            val file = File(appCtx.filesDir, USER_PRESETS_FILE_NAME)
            writeUserPresetsFileLocked(file, serialized)
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (prefs.contains(KEY_USER_PRESETS_JSON)) {
                prefs.edit().remove(KEY_USER_PRESETS_JSON).apply()
            }
        }
    }

    fun resetToExported(context: Context): StatusBarConfig {
        val cfg = defaultExportedConfig()
        save(context, cfg)
        return cfg
    }

    fun toJson(c: StatusBarConfig): String {
        val root = JSONObject()
        root.put("presetId", c.presetId)
        root.put("signalStyle", c.signalStyle)
        root.put("wifiStyle", c.wifiStyle)
        root.put("batteryStyle", c.batteryStyle)
        root.put("batteryPercentMode", c.batteryPercentMode)
        root.put("hideBatteryIcon", c.hideBatteryIcon)
        root.put("iconScale", c.iconScale.toDouble())
        root.put("cornerRadius", c.cornerRadius)
        root.put("iconSpacing", c.iconSpacing)
        root.put("colorMode", c.colorMode)
        root.put("customTintColor", c.customTintColor)
        root.put("chargingAccentColor", c.chargingAccentColor)
        root.put("lowBatteryColor", c.lowBatteryColor)
        root.put("batteryFillStyle", c.batteryFillStyle)
        root.put("batteryChargingAnimation", c.batteryChargingAnimation)
        root.put("batteryPercentColorMode", c.batteryPercentColorMode)
        root.put("batteryPercentColor", c.batteryPercentColor)
        root.put("batteryDropShadowIntensity", c.batteryDropShadowIntensity)
        root.put("showNetworkBadge", c.showNetworkBadge)
        root.put("hideNetworkBadgeOnWifi", c.hideNetworkBadgeOnWifi)
        root.put("networkBadgeType", c.networkBadgeType)
        root.put("showWifiActivity", c.showWifiActivity)
        root.put("showWifiStandard", c.showWifiStandard)
        root.put("wifiStandardMinGen", c.wifiStandardMinGen)
        root.put("deploymentMethod", c.deploymentMethod)
        root.put("appPackageName", c.appPackageName)
        root.put("overlayPackageName", c.overlayPackageName)
        root.put("overlayOffsetX", c.overlayOffsetX)
        root.put("overlayOffsetY", c.overlayOffsetY)
        root.put("clockOverlayOffsetY", c.clockOverlayOffsetY)
        root.put("overlayMaskBackground", c.overlayMaskBackground)
        root.put("autoHideStockIcons", c.autoHideStockIcons)

        root.put("batteryColorRules", JSONObject().apply {
            put("enabled", c.batteryColorRules.enabled)
            put("highThreshold", c.batteryColorRules.highThreshold)
            put("midThreshold", c.batteryColorRules.midThreshold)
            put("lowThreshold", c.batteryColorRules.lowThreshold)
            put("highColor", c.batteryColorRules.highColor)
            put("midColor", c.batteryColorRules.midColor)
            put("midLowColor", c.batteryColorRules.midLowColor)
            put("lowColor", c.batteryColorRules.lowColor)
        })

        root.put("batteryPercentStyle", JSONObject().apply {
            put("sizeScale", c.batteryPercentStyle.sizeScale.toDouble())
            put("fontWeight", c.batteryPercentStyle.fontWeight)
            put("letterSpacingEm", c.batteryPercentStyle.letterSpacingEm.toDouble())
            put("offsetXDp", c.batteryPercentStyle.offsetXDp)
            put("offsetYDp", c.batteryPercentStyle.offsetYDp)
            put("showPercentSign", c.batteryPercentStyle.showPercentSign)
            put("showChargingBolt", c.batteryPercentStyle.showChargingBolt)
            put("colorMode", c.batteryPercentStyle.colorMode)
            put("customColor", c.batteryPercentStyle.customColor)
            put("gradientEndColor", c.batteryPercentStyle.gradientEndColor)
        })

        root.put("batteryNeonGlow", JSONObject().apply {
            put("enabled", c.batteryNeonGlow.enabled)
            put("intensity", c.batteryNeonGlow.intensity)
            put("colorMode", c.batteryNeonGlow.colorMode)
            put("customColor", c.batteryNeonGlow.customColor)
        })

        root.put("iconGeometry", JSONObject().apply {
            put("signal", JSONObject().apply {
                put("widthScale", c.iconGeometry.signal.widthScale.toDouble())
                put("heightScale", c.iconGeometry.signal.heightScale.toDouble())
                put("strokeScale", c.iconGeometry.signal.strokeScale.toDouble())
            })
            put("battery", JSONObject().apply {
                put("widthScale", c.iconGeometry.battery.widthScale.toDouble())
                put("heightScale", c.iconGeometry.battery.heightScale.toDouble())
                put("strokeScale", c.iconGeometry.battery.strokeScale.toDouble())
            })
        })

        root.put("iconVerticalAlign", JSONObject().apply {
            put("signal", c.iconVerticalAlign.signal)
            put("wifi", c.iconVerticalAlign.wifi)
            put("battery", c.iconVerticalAlign.battery)
        })

        root.put("systemIcons", JSONObject().apply {
            put("enabled", c.systemIcons.enabled)
            put("showSpeed", c.systemIcons.showSpeed)
            put("speedAutoHideIdle", c.systemIcons.speedAutoHideIdle)
            put("speedStyle", JSONObject().apply {
                val sp = c.systemIcons.speedStyle
                put("mode", sp.mode)
                put("layout", sp.layout)
                put("unitFormat", sp.unitFormat)
                put("showArrows", sp.showArrows)
                put("showPillBackdrop", sp.showPillBackdrop)
                put("fontSizeScale", sp.fontSizeScale.toDouble())
                put("fontWeight", sp.fontWeight)
                put("lineSpacingDp", sp.lineSpacingDp.toDouble())
                put("offsetYDp", sp.offsetYDp)
                put("colorMode", sp.colorMode)
                put("customColor", sp.customColor)
                put("refreshIntervalMs", sp.refreshIntervalMs)
                put("idleThresholdKbps", sp.idleThresholdKbps.toDouble())
            })
            put("showVpn", c.systemIcons.showVpn)
            put("showVolume", c.systemIcons.showVolume)
            put("showBluetooth", c.systemIcons.showBluetooth)
            put("showBluetoothBattery", c.systemIcons.showBluetoothBattery)
            put("bluetoothBatteryStyle", c.systemIcons.bluetoothBatteryStyle)
            put("showAlarm", c.systemIcons.showAlarm)
            put("alarmClockAppsOnly", c.systemIcons.alarmClockAppsOnly)
            put("showDnd", c.systemIcons.showDnd)
            put("showNfc", c.systemIcons.showNfc)
            put("showAirplane", c.systemIcons.showAirplane)
            put("showHotspot", c.systemIcons.showHotspot)
            put("showBatterySaver", c.systemIcons.showBatterySaver)
            put("showRotation", c.systemIcons.showRotation)
            put("rotationMode", c.systemIcons.rotationMode)
            put("showDualSim", c.systemIcons.showDualSim)
            put("fontWeight", c.systemIcons.fontWeight)
            put("strokeWidth", c.systemIcons.strokeWidth.toDouble())
            put("baseSizeScale", c.systemIcons.baseSizeScale.toDouble())
            put("offsetYDp", c.systemIcons.offsetYDp)
            put("colorMode", c.systemIcons.colorMode)
            put("customColor", c.systemIcons.customColor)
            val perIconObj = JSONObject()
            c.systemIcons.perIconStyles.forEach { (k, ov) ->
                if (!ov.isDefault()) {
                    perIconObj.put(k, iconStyleOverrideToJson(ov))
                }
            }
            put("perIconStyles", perIconObj)
            put("iconOrder", JSONArray().apply {
                normalizeSystemIconOrder(c.systemIcons.iconOrder).forEach { put(it) }
            })
            put("iconStyle", c.systemIcons.iconStyle)
        })

        root.put("quickSettings", JSONObject().apply {
            put("enabled", c.quickSettings.enabled)
            put("hideAllStockQsIcons", c.quickSettings.hideAllStockQsIcons)
            put("hideStockBatteryPercent", c.quickSettings.hideStockBatteryPercent)
            put("extraHiddenSlots", JSONArray().apply {
                c.quickSettings.extraHiddenSlots.forEach { put(it) }
            })
            put("maskBackdrop", c.quickSettings.maskBackdrop)
            put("useCustomPosition", c.quickSettings.useCustomPosition)
            put("offsetX", c.quickSettings.offsetX)
            put("offsetY", c.quickSettings.offsetY)
            put("backdropTheme", c.quickSettings.backdropTheme)
            put("pixelCompat", c.quickSettings.pixelCompat)
            put("maskColorMode", c.quickSettings.maskColorMode)
            put("maskCustomColor", c.quickSettings.maskCustomColor)
            put("maskOpacity", c.quickSettings.maskOpacity)
            put("maskExtraWidth", c.quickSettings.maskExtraWidth)
            put("maskHeight", c.quickSettings.maskHeight)
            put("maskCornerRadius", c.quickSettings.maskCornerRadius)
            put("headerBanner", JSONObject().apply {
                val hb = c.quickSettings.headerBanner
                put("enabled", hb.enabled)
                put("source", hb.source)
                put("imageDataUrl", hb.imageDataUrl)
                put("imageName", hb.imageName)
                put("localFilePath", hb.localFilePath)
                put("solidColor", hb.solidColor)
                put("gradientStartColor", hb.gradientStartColor)
                put("gradientEndColor", hb.gradientEndColor)
                put("gradientAngle", hb.gradientAngle)
                put("heightDp", hb.heightDp)
                put("opacity", hb.opacity)
                put("bottomFadePercent", hb.bottomFadePercent)
                put("cornerRadiusDp", hb.cornerRadiusDp)
                put("horizontalMarginDp", hb.horizontalMarginDp)
                put("offsetYDp", hb.offsetYDp)
                put("darkScrimOpacity", hb.darkScrimOpacity)
                put("cropMode", hb.cropMode)
                put("preserveActionButtons", hb.preserveActionButtons)
                put("autoAlignCutout", hb.autoAlignCutout)
                put("cutoutTopDp", hb.cutoutTopDp)
                put("cutoutHeightDp", hb.cutoutHeightDp)
                put("cutoutWidthDp", hb.cutoutWidthDp)
                put("cutoutRightMarginDp", hb.cutoutRightMarginDp)
                put("adaptiveShadeCutout", hb.adaptiveShadeCutout)
                put("preserveLeftClockDate", hb.preserveLeftClockDate)
                put("leftCutoutLeftMarginDp", hb.leftCutoutLeftMarginDp)
                put("leftCutoutWidthDp", hb.leftCutoutWidthDp)
                put("leftCutoutHeightDp", hb.leftCutoutHeightDp)
                put("maskStockClockDate", hb.maskStockClockDate)
                put("stockClockMaskStyle", hb.stockClockMaskStyle)
                put("stockClockMaskFeatherDp", hb.stockClockMaskFeatherDp)
                put("stockClockMaskOpacity", hb.stockClockMaskOpacity)
                put("stockClockMaskCustomColor", hb.stockClockMaskCustomColor)
                put("stockClockMaskWidthDp", hb.stockClockMaskWidthDp)
                put("stockClockMaskHeightDp", hb.stockClockMaskHeightDp)
                put("stockClockMaskOffsetXDp", hb.stockClockMaskOffsetXDp)
                put("stockClockMaskOffsetYDp", hb.stockClockMaskOffsetYDp)
                put("iconReadabilityShadow", hb.iconReadabilityShadow)
                put("autoRotateEnabled", hb.autoRotateEnabled)
                put("autoRotateInterval", hb.autoRotateInterval)
                put("autoRotateCategory", hb.autoRotateCategory)
                put("autoRotateShuffle", hb.autoRotateShuffle)
                put("headerClock", JSONObject().apply {
                    val hc = hb.headerClock
                    put("enabled", hc.enabled)
                    put("layoutStyle", hc.layoutStyle)
                    put("style", hc.style)
                    put("use24Hour", hc.use24Hour)
                    put("showAmPm", hc.showAmPm)
                    put("showDate", hc.showDate)
                    put("dateFormat", hc.dateFormat)
                    put("alignment", hc.alignment)
                    put("colorMode", hc.colorMode)
                    put("colorStart", hc.colorStart)
                    put("colorEnd", hc.colorEnd)
                    put("dateUseGradient", hc.dateUseGradient)
                    put("dateColor", hc.dateColor)
                    put("clockSizeSp", hc.clockSizeSp)
                    put("dateSizeSp", hc.dateSizeSp)
                    put("fontWeight", hc.fontWeight)
                    put("letterSpacingEm", hc.letterSpacingEm.toDouble())
                    put("offsetXDp", hc.offsetXDp)
                    put("offsetYDp", hc.offsetYDp)
                    put("dateGapDp", hc.dateGapDp)
                    put("dateIndentDp", hc.dateIndentDp)
                    put("dropShadow", hc.dropShadow)
                    put("customFontPath", hc.customFontPath)
                    put("customFontName", hc.customFontName)
                })
            })
        })

        root.put("dualStatusBar", JSONObject().apply {
            put("enabled", c.dualStatusBar.enabled)
            put("layout", c.dualStatusBar.layout)
            put("rowGap", c.dualStatusBar.rowGap)
            put("rowScale", c.dualStatusBar.rowScale.toDouble())
            put("extraHeight", c.dualStatusBar.extraHeight)
            put("dualClockSide", c.dualStatusBar.dualClockSide)
            put("hideAllNotificationIcons", c.dualStatusBar.hideAllNotificationIcons)
            put("customNotificationIcons", c.dualStatusBar.customNotificationIcons)
            put("singleRowShowAmPm", c.dualStatusBar.singleRowShowAmPm)
            put("singleRowShowDate", c.dualStatusBar.singleRowShowDate)
            put("clockShowAmPm", c.dualStatusBar.clockShowAmPm)
            put("clockShowSeconds", c.dualStatusBar.clockShowSeconds)
            put("clock24HourMode", c.dualStatusBar.clock24HourMode)
            val ignoredArr = JSONArray()
            c.dualStatusBar.ignoredNotificationPackages.forEach { ignoredArr.put(it) }
            put("ignoredNotificationPackages", ignoredArr)
            put("singleRowNotifOffsetX", c.dualStatusBar.singleRowNotifOffsetX)
            put("singleRowNotifOffsetY", c.dualStatusBar.singleRowNotifOffsetY)
            put("clockLayout", c.dualStatusBar.clockLayout)
            put("clockDateFormat", c.dualStatusBar.clockDateFormat)
            put("clockCustomDatePattern", c.dualStatusBar.clockCustomDatePattern)
            put("clockNotificationColorMode", c.dualStatusBar.clockNotificationColorMode)
            put("showLiveNotificationPill", c.dualStatusBar.showLiveNotificationPill)
            put("singleRowLivePill", c.dualStatusBar.singleRowLivePill)
            put("yieldScreenRecordingToNativeNowBar", c.dualStatusBar.yieldScreenRecordingToNativeNowBar)
            put("clockFontSize", c.dualStatusBar.clockFontSize.toDouble())
            put("clockNotifIconSize", c.dualStatusBar.clockNotifIconSize.toDouble())
            put("clockOffsetX", c.dualStatusBar.clockOffsetX)
            put("clockOffsetY", c.dualStatusBar.clockOffsetY)
            put("clockColorMode", c.dualStatusBar.clockColorMode)
            put("clockCustomColor", c.dualStatusBar.clockCustomColor)
            put("clockGradientEndColor", c.dualStatusBar.clockGradientEndColor)
            put("dateColorMode", c.dualStatusBar.dateColorMode)
            put("dateCustomColor", c.dualStatusBar.dateCustomColor)
            put("singleRowDateOrder", c.dualStatusBar.singleRowDateOrder)
            put("clockChip", JSONObject().apply {
                val chip = c.dualStatusBar.clockChip
                put("enabled", chip.enabled)
                put("style", chip.style)
                put("shape", chip.shape)
                put("fillMode", chip.fillMode)
                put("fillColor", chip.fillColor)
                put("fillGradientEndColor", chip.fillGradientEndColor)
                put("fillGradientAngle", chip.fillGradientAngle)
                put("fillAlpha", chip.fillAlpha)
                put("borderMode", chip.borderMode)
                put("borderColor", chip.borderColor)
                put("borderGradientEndColor", chip.borderGradientEndColor)
                put("borderGradientAngle", chip.borderGradientAngle)
                put("borderWidthDp", chip.borderWidthDp.toDouble())
                put("glowEnabled", chip.glowEnabled)
                put("glowIntensity", chip.glowIntensity.toDouble())
                put("cornerRadiusDp", chip.cornerRadiusDp.toDouble())
                put("paddingHorizontalDp", chip.paddingHorizontalDp.toDouble())
                put("paddingVerticalDp", chip.paddingVerticalDp.toDouble())
            })
            put("clockPosition", c.dualStatusBar.clockPosition)
            put("clockRightRow", c.dualStatusBar.clockRightRow)
            put("clockCenterOffsetX", c.dualStatusBar.clockCenterOffsetX)
            put("ancientTrafficPill", c.dualStatusBar.ancientTrafficPill)
            put("ancientBatteryBar", c.dualStatusBar.ancientBatteryBar)
            put("ancientBigDayColorMode", c.dualStatusBar.ancientBigDayColorMode)
            put("ancientBigDayColor", c.dualStatusBar.ancientBigDayColor)
        })

        root.put("customLogo", JSONObject().apply {
            put("enabled", c.customLogo.enabled)
            put("logoId", c.customLogo.logoId)
            put("position", c.customLogo.position)
            put("size", c.customLogo.size)
            put("colorMode", c.customLogo.colorMode)
            put("customColor", c.customLogo.customColor)
            c.customLogo.customImageDataUrl?.let { put("customImageDataUrl", it) }
            c.customLogo.customImageName?.let { put("customImageName", it) }
            if (c.customLogo.customBadgeText.isNotBlank()) {
                put("customBadgeText", c.customLogo.customBadgeText.take(18))
            }
        })

        root.put("iconRendering", JSONObject().apply {
            put("showDebugWireframes", c.iconRendering.showDebugWireframes)
            put("showBoundingBoxes", c.iconRendering.showBoundingBoxes)
            put("showAlignmentGuides", c.iconRendering.showAlignmentGuides)
            put("showFontMetrics", c.iconRendering.showFontMetrics)
            put("showDimensionLabels", c.iconRendering.showDimensionLabels)
            put("referenceFontSizeDp", c.iconRendering.referenceFontSizeDp.toDouble())
            put("densityScale", c.iconRendering.densityScale.toDouble())
            put("scope", c.iconRendering.scope)
        })

        root.put("overlayBehavior", JSONObject().apply {
            put("hideInFullscreen", c.overlayBehavior.hideInFullscreen)
            put("hideInLandscape", c.overlayBehavior.hideInLandscape)
            put("hideOnLockScreen", c.overlayBehavior.hideOnLockScreen)
            put("autoStartOnBoot", c.overlayBehavior.autoStartOnBoot)
            put("burnInProtection", c.overlayBehavior.burnInProtection)
            put("adaptiveContrastMode", c.overlayBehavior.adaptiveContrastMode)
            put("excludedAppPackages", JSONArray().apply {
                c.overlayBehavior.excludedAppPackages
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                    .forEach { put(it) }
            })
            put("perAppContrastOverrides", JSONObject().apply {
                c.overlayBehavior.perAppContrastOverrides.forEach { (rawPkg, rawMode) ->
                    val pkg = rawPkg.trim()
                    val mode = rawMode.trim().lowercase()
                    if (pkg.isNotEmpty() && (mode == "light" || mode == "dark")) {
                        put(pkg, mode)
                    }
                }
            })
        })

        root.put("mediaPlayer", JSONObject().apply {
            put("enabled", c.mediaPlayer.enabled)
            put("theme", c.mediaPlayer.theme)
            put("customAccentColor", c.mediaPlayer.customAccentColor)
            put("layout", c.mediaPlayer.layout)
            put("cornerRadiusDp", c.mediaPlayer.cornerRadiusDp)
            put("opacity", c.mediaPlayer.opacity)
            put("artworkScrimOpacity", c.mediaPlayer.artworkScrimOpacity)
            put("showAlbumArt", c.mediaPlayer.showAlbumArt)
            put("showArtistSubtitle", c.mediaPlayer.showArtistSubtitle)
            put("showOutputHeader", c.mediaPlayer.showOutputHeader)
            put("showExtraControls", c.mediaPlayer.showExtraControls)
            put("controlButtonStyle", c.mediaPlayer.controlButtonStyle)
            put("transportMode", c.mediaPlayer.transportMode)
            put("showProgressBar", c.mediaPlayer.showProgressBar)
            put("progressBarStyle", c.mediaPlayer.progressBarStyle)
            put("progressThumbStyle", c.mediaPlayer.progressThumbStyle)
            put("progressColorMode", c.mediaPlayer.progressColorMode)
            put("progressCustomColor", c.mediaPlayer.progressCustomColor)
            put("progressBarHeightDp", c.mediaPlayer.progressBarHeightDp)
            put("showProgressTimestamps", c.mediaPlayer.showProgressTimestamps)
            put("autoDismissSec", c.mediaPlayer.autoDismissSec)
        })

        root.put("weatherBadge", JSONObject().apply {
            put("enabled", c.weatherBadge.enabled)
            put("iconStyle", c.weatherBadge.iconStyle)
            put("displayMode", c.weatherBadge.displayMode)
            put("position", c.weatherBadge.position)
            put("unit", c.weatherBadge.unit)
            put("showUnitLetter", c.weatherBadge.showUnitLetter)
            put("locationMode", c.weatherBadge.locationMode)
            put("manualCity", c.weatherBadge.manualCity)
            c.weatherBadge.latitude?.let { put("latitude", it) }
            c.weatherBadge.longitude?.let { put("longitude", it) }
            put("resolvedLocationName", c.weatherBadge.resolvedLocationName)
            put("refreshIntervalMinutes", c.weatherBadge.refreshIntervalMinutes)
            put("sizeDp", c.weatherBadge.sizeDp)
            put("tempFontSizeDp", c.weatherBadge.tempFontSizeDp)
            put("iconTempGapDp", c.weatherBadge.iconTempGapDp)
            put("iconSide", c.weatherBadge.iconSide)
            put("offsetYDp", c.weatherBadge.offsetYDp)
            put("colorMode", c.weatherBadge.colorMode)
            put("customColor", c.weatherBadge.customColor)
        })

        root.put("statusBarBackdrop", JSONObject().apply {
            put("enabled", c.statusBarBackdrop.enabled)
            put("colorMode", c.statusBarBackdrop.colorMode)
            put("color", c.statusBarBackdrop.color)
            put("opacity", c.statusBarBackdrop.opacity)
            put("heightDp", c.statusBarBackdrop.heightDp)
            put("offsetYDp", c.statusBarBackdrop.offsetYDp)
            put("bottomCornerRadiusDp", c.statusBarBackdrop.bottomCornerRadiusDp)
            put("horizontalMarginDp", c.statusBarBackdrop.horizontalMarginDp)
            put("bottomBorderEnabled", c.statusBarBackdrop.bottomBorderEnabled)
            put("forceLightIcons", c.statusBarBackdrop.forceLightIcons)
        })

        root.put("lockScreen", JSONObject().apply {
            put("mode", c.lockScreen.mode)
            put("showRightCluster", c.lockScreen.showRightCluster)
            put("showLeftClock", c.lockScreen.showLeftClock)
            put("showCustomLogo", c.lockScreen.showCustomLogo)
            put("showWeatherBadge", c.lockScreen.showWeatherBadge)
            put("showNotifications", c.lockScreen.showNotifications)
            put("showBackdropBar", c.lockScreen.showBackdropBar)
            put("opacity", c.lockScreen.opacity)
            put("hideOnAlwaysOnDisplay", c.lockScreen.hideOnAlwaysOnDisplay)
            put("hideChargingEffects", c.lockScreen.hideChargingEffects)
        })

        root.put("batteryTelemetry", JSONObject().apply {
            put("showTemperature", c.batteryTelemetry.showTemperature)
            put("temperatureUnit", c.batteryTelemetry.temperatureUnit)
            put("temperatureVisibility", c.batteryTelemetry.temperatureVisibility)
            put("thermalBatteryTint", c.batteryTelemetry.thermalBatteryTint)
            put("showChargingWattage", c.batteryTelemetry.showChargingWattage)
            put("temperaturePosition", c.batteryTelemetry.temperaturePosition)
            put("temperatureSizeDp", c.batteryTelemetry.temperatureSizeDp.toDouble())
            put("temperatureColorMode", c.batteryTelemetry.temperatureColorMode)
            put("temperatureCustomColor", c.batteryTelemetry.temperatureCustomColor)
            put("temperatureOffsetXDp", c.batteryTelemetry.temperatureOffsetXDp)
            put("temperatureOffsetYDp", c.batteryTelemetry.temperatureOffsetYDp)
            put("wattagePosition", c.batteryTelemetry.wattagePosition)
            put("wattageSizeDp", c.batteryTelemetry.wattageSizeDp.toDouble())
            put("wattageColorMode", c.batteryTelemetry.wattageColorMode)
            put("wattageCustomColor", c.batteryTelemetry.wattageCustomColor)
            put("wattageOffsetXDp", c.batteryTelemetry.wattageOffsetXDp)
            put("wattageOffsetYDp", c.batteryTelemetry.wattageOffsetYDp)
            put("telemetryOrder", c.batteryTelemetry.telemetryOrder)
        })

        root.put("topBatteryBar", JSONObject().apply {
            put("enabled", c.topBatteryBar.enabled)
            put("thicknessDp", c.topBatteryBar.thicknessDp.toDouble())
            put("position", c.topBatteryBar.position)
            put("alignment", c.topBatteryBar.alignment)
            put("colorMode", c.topBatteryBar.colorMode)
            put("customColor", c.topBatteryBar.customColor)
            put("chargingColor", c.topBatteryBar.chargingColor)
            put("chargingAnimation", c.topBatteryBar.chargingAnimation)
            put("roundedEnds", c.topBatteryBar.roundedEnds)
            put("showTrack", c.topBatteryBar.showTrack)
            put("opacity", c.topBatteryBar.opacity)
        })

        root.put("blacklist", JSONObject().apply {
            put("mobile", c.blacklist.mobile)
            put("wifi", c.blacklist.wifi)
            put("battery", c.blacklist.battery)
            put("bluetooth", c.blacklist.bluetooth)
            put("alarm_clock", c.blacklist.alarmClock)
            put("volume", c.blacklist.volume)
            put("nfc", c.blacklist.nfc)
            put("vpn", c.blacklist.vpn)
        })

        root.put("customIconPack", JSONObject().apply {
            put("packName", c.customIconPack.packName)
            put("useCustomSignal", c.customIconPack.useCustomSignal)
            put("useCustomBattery", c.customIconPack.useCustomBattery)
            put("tintMode", c.customIconPack.tintMode)
            val sigMap = JSONObject()
            c.customIconPack.signalByLevel.forEach { (lvl, icon) ->
                sigMap.put(lvl.toString(), iconToJson(icon))
            }
            put("signalByLevel", sigMap)
            c.customIconPack.batteryDefault?.let { put("batteryDefault", iconToJson(it)) }
            c.customIconPack.batteryCharging?.let { put("batteryCharging", iconToJson(it)) }
            c.customIconPack.batteryLow?.let { put("batteryLow", iconToJson(it)) }
            c.customIconPack.sourceUrl?.let { put("sourceUrl", it) }
            c.customIconPack.iconifyPrefix?.let { put("iconifyPrefix", it) }
            c.customIconPack.upstreamVersion?.let { put("upstreamVersion", it) }
            c.customIconPack.fingerprint?.let { put("fingerprint", it) }
            put("totalVariations", c.customIconPack.totalVariations)
        })

        root.put("signalStyleOverride", iconStyleOverrideToJson(c.signalStyleOverride))
        root.put("networkBadgeStyle", iconStyleOverrideToJson(c.networkBadgeStyle))
        root.put("wifiStyleOverride", iconStyleOverrideToJson(c.wifiStyleOverride))
        root.put("wifiBadgeStyle", iconStyleOverrideToJson(c.wifiBadgeStyle))

        root.put("statusBarFont", JSONObject().apply {
            val f = c.statusBarFont
            put("enabled", f.enabled)
            put("fontFamily", f.fontFamily)
            put("customFontPath", f.customFontPath)
            put("customFontName", f.customFontName)
            put("clockFontOverride", f.clockFontOverride)
            put("batteryFontOverride", f.batteryFontOverride)
            put("weatherFontOverride", f.weatherFontOverride)
            put("networkSpeedFontOverride", f.networkSpeedFontOverride)
            put("textScaleMultiplier", f.textScaleMultiplier.toDouble())
            put("letterSpacingOffsetEm", f.letterSpacingOffsetEm.toDouble())
            put("respectFontWeight", f.respectFontWeight)
            put("applyToLivePill", f.applyToLivePill)
        })

        root.put("quickTapActions", JSONObject().apply {
            val qt = c.quickTapActions
            put("enabled", qt.enabled)
            put("leftTapAction", QuickTapActions.sanitize(qt.leftTapAction, "open_clock"))
            put("centerTapAction", QuickTapActions.sanitize(qt.centerTapAction, "none"))
            put("rightTapAction", QuickTapActions.sanitize(qt.rightTapAction, "open_battery"))
            put("doubleTapAction", QuickTapActions.sanitize(qt.doubleTapAction, "lock_screen"))
            put("longPressAction", QuickTapActions.sanitize(qt.longPressAction, "none"))
            put("leftCustomAppPackage", qt.leftCustomAppPackage.trim())
            put("centerCustomAppPackage", qt.centerCustomAppPackage.trim())
            put("rightCustomAppPackage", qt.rightCustomAppPackage.trim())
            put("doubleTapCustomAppPackage", qt.doubleTapCustomAppPackage.trim())
            put("longPressCustomAppPackage", qt.longPressCustomAppPackage.trim())
            put("hapticFeedback", qt.hapticFeedback)
            put("swipeDownRightOpensQs", qt.swipeDownRightOpensQs)
            put("disableOnLockScreen", qt.disableOnLockScreen)
            put("touchHeightDp", qt.touchHeightDp.coerceIn(24, 56))
            put("avoidNativeNowBarPill", qt.avoidNativeNowBarPill)
            put("nativeNowBarGapMode", if (qt.nativeNowBarGapMode == "always") "always" else "auto")
        })

        root.put("dynamicIsland", JSONObject().apply {
            val di = c.dynamicIsland
            put("enabled", di.enabled)
            put("mode", when (di.mode) {
                "full_island" -> "full_island"
                else -> "hybrid_alerts"
            })
            put("visualStyle", when (di.visualStyle) {
                "oneui_frosted", "app_tinted", "m3_expressive" -> di.visualStyle
                else -> "oled_seamless"
            })
            put("alertLayout", when (di.alertLayout) {
                "compact_brief" -> "compact_brief"
                else -> "detailed_card"
            })
            put("autoHideSeconds", di.autoHideSeconds.coerceIn(2, 10))
            put("showActionButtons", di.showActionButtons)
            put("enableInlineQuickReply", di.enableInlineQuickReply)
            put("showSplitBubble", di.showSplitBubble)
            put("compactLiveStyle", when (di.compactLiveStyle) {
                "oled_dot_wrap" -> "oled_dot_wrap"
                "oneui95_now_island" -> "oneui95_now_island"
                else -> "oneui_capsule"
            })
            put("hideLivePillInFullscreen", di.hideLivePillInFullscreen)
            put("swipeDismissCancelsNotification", di.swipeDismissCancelsNotification)
            put("hideInFullscreen", di.hideInFullscreen)
            put("hideOnLockScreen", di.hideOnLockScreen)
            put("hideContentOnLockScreen", di.hideContentOnLockScreen)
            put("offsetYDp", di.offsetYDp.coerceIn(-12, 64))
            put("widthScale", di.widthScale.coerceIn(0.80f, 1.50f).toDouble())
            put("heightScale", di.heightScale.coerceIn(0.85f, 1.60f).toDouble())
            val mutedArr = JSONArray()
            di.mutedPackages.map { it.trim() }.filter { it.isNotEmpty() }.distinct().forEach {
                mutedArr.put(it)
            }
            put("mutedPackages", mutedArr)
            put("borderStyle", when (di.borderStyle) {
                "auto_accent", "solid_color", "gradient", "neon_glow", "none" -> di.borderStyle
                else -> "subtle_hairline"
            })
            put("borderColor", di.borderColor)
            put("borderColorEnd", di.borderColorEnd)
            put("glowIntensity", di.glowIntensity.coerceIn(0f, 1f).toDouble())
            put("showCutoutProgressRing", di.showCutoutProgressRing)
            put("showSportsSplitLayout", di.showSportsSplitLayout)
            put("showChargingEvent", di.showChargingEvent)
            put("showBluetoothEvent", di.showBluetoothEvent)
            put("showRingerEvent", di.showRingerEvent)
            put("showFlashlightEvent", di.showFlashlightEvent)
            put("enableCompactGestures", di.enableCompactGestures)
            put("mediaSwipeSkipsTracks", di.mediaSwipeSkipsTracks)
            put("enableAlertQueue", di.enableAlertQueue)
        })

        return root.toString(2)
    }

    private fun iconStyleOverrideToJson(ov: IconStyleOverride): JSONObject = JSONObject().apply {
        put("scale", ov.scale.toDouble())
        put("offsetXDp", ov.offsetXDp)
        put("offsetYDp", ov.offsetYDp)
        put("colorMode", ov.colorMode)
        put("customColor", ov.customColor)
    }

    private fun parseIconStyleOverride(obj: JSONObject?): IconStyleOverride {
        if (obj == null) return IconStyleOverride()
        val cMode = when (obj.optString("colorMode", "adaptive")) {
            "custom" -> "custom"
            else -> "adaptive"
        }
        return IconStyleOverride(
            scale = obj.optDouble("scale", 1.0).toFloat().coerceIn(0.65f, 1.50f),
            offsetXDp = obj.optInt("offsetXDp", 0).coerceIn(-16, 16),
            offsetYDp = obj.optInt("offsetYDp", 0).coerceIn(-6, 6),
            colorMode = cMode,
            customColor = obj.optString("customColor", "#FFFFFF").ifBlank { "#FFFFFF" }
        )
    }

    private fun iconToJson(icon: ImportedSvgIcon): JSONObject {
        val arr = JSONArray()
        icon.paths.forEach { p ->
            arr.put(JSONObject().apply {
                put("d", p.d)
                p.fill?.let { put("fill", it) }
                p.stroke?.let { put("stroke", it) }
                p.strokeWidth?.let { put("strokeWidth", it) }
                p.opacity?.let { put("opacity", it) }
            })
        }
        return JSONObject().apply {
            put("id", icon.id)
            put("filename", icon.filename)
            put("viewBox", icon.viewBox)
            put("viewportWidth", icon.viewportWidth.toDouble())
            put("viewportHeight", icon.viewportHeight.toDouble())
            put("paths", arr)
            put("rawVectorXml", icon.rawVectorXml)
            put("tintMode", icon.tintMode)
        }
    }

    fun fromJson(jsonStr: String): StatusBarConfig {
        val o = JSONObject(jsonStr)
        val rulesObj = o.optJSONObject("batteryColorRules")
        val glowObj = o.optJSONObject("batteryNeonGlow")
        val geomObj = o.optJSONObject("iconGeometry")
        val sigGeom = geomObj?.optJSONObject("signal")
        val batGeom = geomObj?.optJSONObject("battery")
        val alignObj = o.optJSONObject("iconVerticalAlign")
        val sysIconsObj = o.optJSONObject("systemIcons")
        val qsObj = o.optJSONObject("quickSettings")
        val dualObj = o.optJSONObject("dualStatusBar")
        val logoObj = o.optJSONObject("customLogo")
        val blObj = o.optJSONObject("blacklist")
        val packObj = o.optJSONObject("customIconPack")
        val sourceMetaObj = packObj?.optJSONObject("sourceMeta")

        val signalByLevel = mutableMapOf<Int, ImportedSvgIcon>()
        val sigLevelObj = packObj?.optJSONObject("signalByLevel")
        if (sigLevelObj != null) {
            val keys = sigLevelObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val lvl = k.toIntOrNull() ?: continue
                val iconObj = sigLevelObj.optJSONObject(k) ?: continue
                signalByLevel[lvl] = jsonToIcon(iconObj)
            }
        }

        return StatusBarConfig(
            presetId = BuiltInIconPacks.normalizePresetId(o.optString("presetId", "oneui9_clean")),
            signalStyle = BuiltInIconPacks.normalizePackId(o.optString("signalStyle", "oneui9")),
            wifiStyle = BuiltInIconPacks.normalizePackId(o.optString("wifiStyle", "oneui9_arc")),
            batteryStyle = BuiltInIconPacks.normalizeBatteryStyleId(o.optString("batteryStyle", "oneui9_pill")),
            batteryPercentMode = o.optString("batteryPercentMode", "inside"),
            hideBatteryIcon = o.optBoolean("hideBatteryIcon", false),
            iconScale = o.optDouble("iconScale", 1.0).toFloat(),
            cornerRadius = o.optInt("cornerRadius", 80),
            iconSpacing = o.optInt("iconSpacing", 6),
            colorMode = o.optString("colorMode", "adaptive"),
            customTintColor = o.optString("customTintColor", "#38BDF8"),
            chargingAccentColor = migrateChargingGreen(o.optString("chargingAccentColor", "#FF5A26")),
            lowBatteryColor = o.optString("lowBatteryColor", "#EF4444"),
            batteryFillStyle = o.optString("batteryFillStyle", "solid"),
            batteryChargingAnimation = o.optString("batteryChargingAnimation", "pulse_bolt"),
            batteryPercentColorMode = o.optString("batteryPercentColorMode", "adaptive"),
            batteryPercentColor = o.optString("batteryPercentColor", "#38BDF8"),
            batteryPercentStyle = run {
                val pctObj = o.optJSONObject("batteryPercentStyle")
                val legacyMode = o.optString("batteryPercentColorMode", "adaptive")
                val legacyColor = o.optString("batteryPercentColor", "#38BDF8").ifBlank { "#38BDF8" }
                val fallbackMode = if (legacyMode == "custom") "custom" else "adaptive"
                val parsedMode = when (pctObj?.optString("colorMode", fallbackMode)) {
                    "battery_level", "custom", "gradient" -> pctObj.optString("colorMode", fallbackMode)
                    else -> if (pctObj == null) fallbackMode else "adaptive"
                }
                val rawWeight = pctObj?.optInt("fontWeight", 0) ?: 0
                val safeWeight = if (rawWeight <= 0) 0 else rawWeight.coerceIn(300, 900)
                BatteryPercentStyleConfig(
                    sizeScale = pctObj?.optDouble("sizeScale", 1.0)?.toFloat()?.coerceIn(0.70f, 1.50f) ?: 1.0f,
                    fontWeight = safeWeight,
                    letterSpacingEm = pctObj?.optDouble("letterSpacingEm", 0.0)?.toFloat()?.coerceIn(-0.06f, 0.12f) ?: 0.0f,
                    offsetXDp = pctObj?.optInt("offsetXDp", 0)?.coerceIn(-16, 16) ?: 0,
                    offsetYDp = pctObj?.optInt("offsetYDp", 0)?.coerceIn(-6, 6) ?: 0,
                    showPercentSign = pctObj?.optBoolean("showPercentSign", true) ?: true,
                    showChargingBolt = pctObj?.optBoolean("showChargingBolt", true) ?: true,
                    colorMode = parsedMode,
                    customColor = pctObj?.optString("customColor", legacyColor)?.ifBlank { legacyColor } ?: legacyColor,
                    gradientEndColor = pctObj?.optString("gradientEndColor", "#A855F7")?.ifBlank { "#A855F7" } ?: "#A855F7"
                )
            },
            batteryColorRules = run {
                val parsedHigh = (rulesObj?.optInt("highThreshold", 60) ?: 60).coerceIn(10, 95)
                val parsedLow = (rulesObj?.optInt("lowThreshold", 15) ?: 15).coerceIn(5, parsedHigh)
                val defaultMid = ((parsedHigh + parsedLow) / 2).coerceIn(parsedLow, parsedHigh)
                val parsedMid = if (rulesObj != null && rulesObj.has("midThreshold")) {
                    rulesObj.optInt("midThreshold", defaultMid).coerceIn(parsedLow, parsedHigh)
                } else {
                    defaultMid
                }
                BatteryColorRules(
                    enabled = rulesObj?.optBoolean("enabled", false) ?: false,
                    highThreshold = parsedHigh,
                    midThreshold = parsedMid,
                    lowThreshold = parsedLow,
                    highColor = migrateChargingGreen(rulesObj?.optString("highColor", "#E5383B") ?: "#E5383B"),
                    midColor = rulesObj?.optString("midColor", "#FACC15") ?: "#FACC15",
                    midLowColor = rulesObj?.optString("midLowColor", "#F97316") ?: "#F97316",
                    lowColor = rulesObj?.optString("lowColor", "#EF4444") ?: "#EF4444"
                )
            },
            batteryNeonGlow = BatteryNeonGlowConfig(
                enabled = glowObj?.optBoolean("enabled", false) ?: false,
                intensity = glowObj?.optInt("intensity", 8) ?: 8,
                colorMode = glowObj?.optString("colorMode", "match_rules") ?: "match_rules",
                customColor = glowObj?.optString("customColor", "#38BDF8") ?: "#38BDF8"
            ),
            batteryDropShadowIntensity = o.optInt("batteryDropShadowIntensity", 0),
            iconGeometry = IconGeometryConfig(
                signal = IconAxisGeometry(
                    widthScale = sigGeom?.optDouble("widthScale", 1.0)?.toFloat() ?: 1f,
                    heightScale = sigGeom?.optDouble("heightScale", 1.0)?.toFloat() ?: 1f,
                    strokeScale = sigGeom?.optDouble("strokeScale", 1.0)?.toFloat() ?: 1f
                ),
                battery = IconAxisGeometry(
                    widthScale = batGeom?.optDouble("widthScale", 1.0)?.toFloat() ?: 1f,
                    heightScale = batGeom?.optDouble("heightScale", 1.0)?.toFloat() ?: 1f,
                    strokeScale = batGeom?.optDouble("strokeScale", 1.0)?.toFloat() ?: 1f
                )
            ),
            iconVerticalAlign = IconVerticalAlignConfig(
                signal = alignObj?.optString("signal", "center") ?: "center",
                wifi = alignObj?.optString("wifi", "center") ?: "center",
                battery = alignObj?.optString("battery", "center") ?: "center"
            ),
            systemIcons = SystemIconsConfig(
                enabled = sysIconsObj?.optBoolean("enabled", true) ?: true,
                showSpeed = sysIconsObj?.optBoolean("showSpeed", true) ?: true,
                speedAutoHideIdle = sysIconsObj?.optBoolean("speedAutoHideIdle", false) ?: false,
                speedStyle = run {
                    val spObj = sysIconsObj?.optJSONObject("speedStyle")
                    NetworkSpeedConfig(
                        mode = when (spObj?.optString("mode", "combined")) {
                            "split_stacked" -> "split_stacked"
                            "download_only" -> "download_only"
                            "upload_only" -> "upload_only"
                            "dynamic" -> "dynamic"
                            else -> "combined"
                        },
                        layout = when (spObj?.optString("layout", "stacked")) {
                            "single_line" -> "single_line"
                            else -> "stacked"
                        },
                        unitFormat = when (spObj?.optString("unitFormat", "bytes_short")) {
                            "bytes_full" -> "bytes_full"
                            "bits" -> "bits"
                            else -> "bytes_short"
                        },
                        showArrows = spObj?.optBoolean("showArrows", false) ?: false,
                        showPillBackdrop = spObj?.optBoolean("showPillBackdrop", false) ?: false,
                        fontSizeScale = spObj?.optDouble("fontSizeScale", 1.0)?.toFloat()?.coerceIn(0.75f, 1.35f) ?: 1.0f,
                        fontWeight = spObj?.optInt("fontWeight", 0)?.let { if (it <= 0) 0 else it.coerceIn(300, 800) } ?: 0,
                        lineSpacingDp = spObj?.optDouble("lineSpacingDp", 0.0)?.toFloat()?.coerceIn(-1.5f, 2.5f) ?: 0.0f,
                        offsetYDp = spObj?.optInt("offsetYDp", 0)?.coerceIn(-4, 4) ?: 0,
                        colorMode = when (spObj?.optString("colorMode", "adaptive")) {
                            "custom" -> "custom"
                            "activity_tint" -> "activity_tint"
                            else -> "adaptive"
                        },
                        customColor = spObj?.optString("customColor", "#38BDF8")?.ifBlank { "#38BDF8" } ?: "#38BDF8",
                        refreshIntervalMs = spObj?.optInt("refreshIntervalMs", 1500)?.coerceIn(500, 3000) ?: 1500,
                        idleThresholdKbps = spObj?.optDouble("idleThresholdKbps", 0.25)?.toFloat()?.coerceIn(0f, 50f) ?: 0.25f
                    )
                },
                showVpn = sysIconsObj?.optBoolean("showVpn", true) ?: true,
                showVolume = sysIconsObj?.optBoolean("showVolume", true) ?: true,
                showBluetooth = sysIconsObj?.optBoolean("showBluetooth", true) ?: true,
                showBluetoothBattery = sysIconsObj?.optBoolean("showBluetoothBattery", true) ?: true,
                bluetoothBatteryStyle = when (sysIconsObj?.optString("bluetoothBatteryStyle", "bar")) {
                    "ring" -> "ring"
                    "percent" -> "percent"
                    "bar_percent" -> "bar_percent"
                    else -> "bar"
                },
                showAlarm = sysIconsObj?.optBoolean("showAlarm", true) ?: true,
                alarmClockAppsOnly = sysIconsObj?.optBoolean("alarmClockAppsOnly", true) ?: true,
                showDnd = sysIconsObj?.optBoolean("showDnd", true) ?: true,
                showNfc = sysIconsObj?.optBoolean("showNfc", false) ?: false,
                showAirplane = sysIconsObj?.optBoolean("showAirplane", true) ?: true,
                showHotspot = sysIconsObj?.optBoolean("showHotspot", true) ?: true,
                showBatterySaver = sysIconsObj?.optBoolean("showBatterySaver", true) ?: true,
                showRotation = sysIconsObj?.optBoolean("showRotation", false) ?: false,
                rotationMode = when (sysIconsObj?.optString("rotationMode", "lock_only")) {
                    "auto_only" -> "auto_only"
                    "both" -> "both"
                    else -> "lock_only"
                },
                showDualSim = sysIconsObj?.optBoolean("showDualSim", false) ?: false,
                fontWeight = sysIconsObj?.optInt("fontWeight", 500)?.coerceIn(300, 800) ?: 500,
                strokeWidth = sysIconsObj?.optDouble("strokeWidth", 1.5)?.toFloat()?.coerceIn(0.8f, 2.6f) ?: 1.5f,
                baseSizeScale = sysIconsObj?.optDouble("baseSizeScale", 1.0)?.toFloat()?.coerceIn(0.70f, 1.40f) ?: 1.0f,
                offsetYDp = sysIconsObj?.optInt("offsetYDp", 0)?.coerceIn(-6, 6) ?: 0,
                colorMode = when (sysIconsObj?.optString("colorMode", "adaptive")) {
                    "custom" -> "custom"
                    else -> "adaptive"
                },
                customColor = sysIconsObj?.optString("customColor", "#FFFFFF")?.ifBlank { "#FFFFFF" } ?: "#FFFFFF",
                perIconStyles = run {
                    val mapObj = sysIconsObj?.optJSONObject("perIconStyles")
                    if (mapObj == null) emptyMap() else buildMap {
                        val keys = mapObj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            val parsed = parseIconStyleOverride(mapObj.optJSONObject(k))
                            if (!parsed.isDefault()) put(k, parsed)
                        }
                    }
                },
                iconOrder = run {
                    val arr = sysIconsObj?.optJSONArray("iconOrder")
                    val parsed: List<String>? = if (arr == null) null else buildList<String> {
                        for (i in 0 until arr.length()) {
                            val id = arr.optString(i, "").trim()
                            if (id.isNotEmpty()) add(id)
                        }
                    }
                    normalizeSystemIconOrder(parsed)
                },
                iconStyle = BuiltInIconPacks.normalizePackId(
                    sysIconsObj?.optString("iconStyle", "default")?.trim()?.lowercase()?.ifBlank { "default" } ?: "default"
                )
            ),
            customIconPack = CustomIconPack(
                packName = packObj?.optString("packName", "Custom SVG Pack") ?: "Custom SVG Pack",
                useCustomSignal = packObj?.optBoolean("useCustomSignal", false) ?: false,
                useCustomBattery = packObj?.optBoolean("useCustomBattery", false) ?: false,
                tintMode = packObj?.optString("tintMode", "monochrome") ?: "monochrome",
                signalByLevel = signalByLevel,
                batteryDefault = packObj?.optJSONObject("batteryDefault")?.let { jsonToIcon(it) },
                batteryCharging = packObj?.optJSONObject("batteryCharging")?.let { jsonToIcon(it) },
                batteryLow = packObj?.optJSONObject("batteryLow")?.let { jsonToIcon(it) },
                sourceUrl = packObj?.optString("sourceUrl", "")?.ifBlank { null }
                    ?: sourceMetaObj?.optString("sourceUrl", "")?.ifBlank { null },
                iconifyPrefix = packObj?.optString("iconifyPrefix", "")?.ifBlank { null }
                    ?: sourceMetaObj?.optString("iconifyPrefix", "")?.ifBlank { null },
                upstreamVersion = packObj?.optString("upstreamVersion", "")?.ifBlank { null }
                    ?: sourceMetaObj?.optString("upstreamVersion", "")?.ifBlank { null },
                fingerprint = packObj?.optString("fingerprint", "")?.ifBlank { null }
                    ?: sourceMetaObj?.optString("fingerprint", "")?.ifBlank { null },
                totalVariations = (packObj?.optInt("totalVariations", 0) ?: 0).let {
                    if (it > 0) it else (sourceMetaObj?.optInt("totalAvailableVariations", 0) ?: 0)
                }
            ),
            showNetworkBadge = o.optBoolean("showNetworkBadge", true),
            hideNetworkBadgeOnWifi = o.optBoolean("hideNetworkBadgeOnWifi", true),
            networkBadgeType = o.optString("networkBadgeType", "Auto").ifBlank { "Auto" },
            showWifiActivity = o.optBoolean("showWifiActivity", false),
            showWifiStandard = o.optBoolean("showWifiStandard", true),
            wifiStandardMinGen = when (o.optString("wifiStandardMinGen", "all")) {
                "6_plus" -> "6_plus"
                else -> "all"
            },
            deploymentMethod = o.optString("deploymentMethod", "shizuku_overlay"),
            appPackageName = sanitizePackageName(o.optString("appPackageName", "dev.statuscraft.oneui9"), "dev.statuscraft.oneui9"),
            overlayPackageName = sanitizePackageName(o.optString("overlayPackageName", "dev.statuscraft.oneui9.systemui.rro"), "dev.statuscraft.oneui9.systemui.rro"),
            blacklist = IconBlacklistConfig(
                mobile = blObj?.optBoolean("mobile", true) ?: true,
                wifi = blObj?.optBoolean("wifi", true) ?: true,
                battery = blObj?.optBoolean("battery", true) ?: true,
                bluetooth = blObj?.optBoolean("bluetooth", false) ?: false,
                alarmClock = blObj?.optBoolean("alarm_clock", false) ?: false,
                volume = blObj?.optBoolean("volume", false) ?: false,
                nfc = blObj?.optBoolean("nfc", false) ?: false,
                vpn = blObj?.optBoolean("vpn", false) ?: false
            ),
            overlayOffsetX = o.optInt("overlayOffsetX", 14),
            overlayOffsetY = o.optInt("overlayOffsetY", 0).coerceIn(-20, 20),
            clockOverlayOffsetY = run {
                if (o.has("clockOverlayOffsetY")) {
                    o.optInt("clockOverlayOffsetY", 0).coerceIn(-20, 20)
                } else {
                    val legacyDualClock = (dualObj?.optBoolean("enabled", false) ?: false) &&
                        (dualObj?.optBoolean("dualClockSide", true) ?: true)
                    if (legacyDualClock) o.optInt("overlayOffsetY", 0).coerceIn(-20, 20) else 0
                }
            },
            overlayMaskBackground = o.optBoolean("overlayMaskBackground", false),
            autoHideStockIcons = o.optBoolean("autoHideStockIcons", true),
            quickSettings = QuickSettingsOverlayConfig(
                enabled = qsObj?.optBoolean("enabled", true) ?: true,
                hideAllStockQsIcons = qsObj?.optBoolean("hideAllStockQsIcons", true) ?: true,
                hideStockBatteryPercent = qsObj?.optBoolean("hideStockBatteryPercent", true) ?: true,
                extraHiddenSlots = run {
                    val arr = qsObj?.optJSONArray("extraHiddenSlots")
                    if (arr == null) emptyList() else buildList {
                        for (i in 0 until arr.length()) {
                            val slot = arr.optString(i, "").trim().lowercase()
                            if (slot.isNotEmpty() && !StatusBarConfig.PROTECTED_BLACKLIST_SLOTS.contains(slot)) {
                                add(slot)
                            }
                        }
                    }
                },
                maskBackdrop = qsObj?.optBoolean("maskBackdrop", false) ?: false,
                useCustomPosition = qsObj?.optBoolean("useCustomPosition", false) ?: false,
                offsetX = qsObj?.optInt("offsetX", 14) ?: 14,
                offsetY = qsObj?.optInt("offsetY", 0) ?: 0,
                backdropTheme = qsObj?.optString("backdropTheme", "auto")?.ifBlank { "auto" } ?: "auto",
                pixelCompat = qsObj?.optBoolean("pixelCompat", false) ?: false,
                maskColorMode = qsObj?.optString("maskColorMode", "auto_theme")?.ifBlank { "auto_theme" } ?: "auto_theme",
                maskCustomColor = qsObj?.optString("maskCustomColor", "#000000")?.ifBlank { "#000000" } ?: "#000000",
                maskOpacity = qsObj?.optInt("maskOpacity", 92)?.coerceIn(50, 100) ?: 92,
                maskExtraWidth = qsObj?.optInt("maskExtraWidth", 0)?.coerceIn(0, 180) ?: 0,
                maskHeight = qsObj?.optInt("maskHeight", 0)?.coerceIn(0, 84) ?: 0,
                maskCornerRadius = qsObj?.optInt("maskCornerRadius", 99)?.coerceIn(0, 99) ?: 99,
                headerBanner = run {
                    val hbObj = qsObj?.optJSONObject("headerBanner")
                    val rawSource = hbObj?.optString("source", "gradient")?.ifBlank { "gradient" } ?: "gradient"
                    val safeSource = when (rawSource) {
                        "image", "solid", "gradient", "material_you" -> rawSource
                        else -> "gradient"
                    }
                    val rawCrop = hbObj?.optString("cropMode", "center")?.ifBlank { "center" } ?: "center"
                    val safeCrop = when (rawCrop) {
                        "cover", "top", "center", "bottom" -> rawCrop
                        else -> "center"
                    }
                    QuickSettingsHeaderBannerConfig(
                        enabled = hbObj?.optBoolean("enabled", false) ?: false,
                        source = safeSource,
                        imageDataUrl = hbObj?.optString("imageDataUrl", "") ?: "",
                        imageName = hbObj?.optString("imageName", "") ?: "",
                        localFilePath = hbObj?.optString("localFilePath", "") ?: "",
                        solidColor = hbObj?.optString("solidColor", "#000000")?.ifBlank { "#000000" } ?: "#000000",
                        gradientStartColor = hbObj?.optString("gradientStartColor", "#0F172A")?.ifBlank { "#0F172A" } ?: "#0F172A",
                        gradientEndColor = hbObj?.optString("gradientEndColor", "#1D4ED8")?.ifBlank { "#1D4ED8" } ?: "#1D4ED8",
                        gradientAngle = hbObj?.optInt("gradientAngle", 135)?.coerceIn(0, 360) ?: 135,
                        heightDp = hbObj?.optInt("heightDp", 104)?.coerceIn(24, 220) ?: 104,
                        opacity = hbObj?.optInt("opacity", 100)?.coerceIn(20, 100) ?: 100,
                        bottomFadePercent = hbObj?.optInt("bottomFadePercent", 35)?.coerceIn(0, 80) ?: 35,
                        cornerRadiusDp = hbObj?.optInt("cornerRadiusDp", 0)?.coerceIn(0, 36) ?: 0,
                        horizontalMarginDp = hbObj?.optInt("horizontalMarginDp", 0)?.coerceIn(0, 24) ?: 0,
                        offsetYDp = hbObj?.optInt("offsetYDp", 0)?.coerceIn(0, 40) ?: 0,
                        darkScrimOpacity = hbObj?.optInt("darkScrimOpacity", 20)?.coerceIn(0, 70) ?: 20,
                        cropMode = safeCrop,
                        preserveActionButtons = hbObj?.optBoolean("preserveActionButtons", true) ?: true,
                        autoAlignCutout = run {
                            if (hbObj == null) {
                                true
                            } else if (hbObj.has("autoAlignCutout")) {
                                hbObj.optBoolean("autoAlignCutout", true)
                            } else {
                                val rawTop = hbObj.optInt("cutoutTopDp", 72)
                                val rawH = hbObj.optInt("cutoutHeightDp", 40)
                                val rawW = hbObj.optInt("cutoutWidthDp", 115)
                                val rawR = hbObj.optInt("cutoutRightMarginDp", 19)
                                val isLegacyDefault = rawTop == 46 && rawH == 48 && rawW == 160 && rawR == 12
                                val isCurrentDefault = rawTop == 72 && rawH == 40 && rawW == 115 && rawR == 19
                                isLegacyDefault || isCurrentDefault
                            }
                        },
                        cutoutTopDp = hbObj?.optInt("cutoutTopDp", 72)?.coerceIn(28, 120) ?: 72,
                        cutoutHeightDp = hbObj?.optInt("cutoutHeightDp", 40)?.coerceIn(24, 80) ?: 40,
                        cutoutWidthDp = hbObj?.optInt("cutoutWidthDp", 115)?.coerceIn(60, 280) ?: 115,
                        cutoutRightMarginDp = hbObj?.optInt("cutoutRightMarginDp", 19)?.coerceIn(0, 40) ?: 19,
                        adaptiveShadeCutout = hbObj?.optBoolean("adaptiveShadeCutout", true) ?: true,
                        preserveLeftClockDate = hbObj?.optBoolean("preserveLeftClockDate", true) ?: true,
                        leftCutoutLeftMarginDp = hbObj?.optInt("leftCutoutLeftMarginDp", 62)?.coerceIn(0, 140) ?: 62,
                        leftCutoutWidthDp = run {
                            val rawLeftW = hbObj?.optInt("leftCutoutWidthDp", 86) ?: 86
                            val isLegacyDefault = hbObj != null && !hbObj.has("leftCutoutLeftMarginDp") && rawLeftW == 152
                            (if (isLegacyDefault) 86 else rawLeftW).coerceIn(44, 220)
                        },
                        leftCutoutHeightDp = hbObj?.optInt("leftCutoutHeightDp", 28)?.coerceIn(18, 52) ?: 28,
                        maskStockClockDate = hbObj?.optBoolean("maskStockClockDate", true) ?: true,
                        stockClockMaskStyle = when (hbObj?.optString("stockClockMaskStyle", "auto_blend")) {
                            "banner_match" -> "banner_match"
                            "frosted_pill" -> "frosted_pill"
                            "custom" -> "custom"
                            else -> "auto_blend"
                        },
                        stockClockMaskFeatherDp = hbObj?.optInt("stockClockMaskFeatherDp", 12)?.coerceIn(0, 24) ?: 12,
                        stockClockMaskOpacity = hbObj?.optInt("stockClockMaskOpacity", 100)?.coerceIn(50, 100) ?: 100,
                        stockClockMaskCustomColor = hbObj?.optString("stockClockMaskCustomColor", "#8E96A4")?.ifBlank { "#8E96A4" } ?: "#8E96A4",
                        stockClockMaskWidthDp = hbObj?.optInt("stockClockMaskWidthDp", 196)?.coerceIn(80, 280) ?: 196,
                        stockClockMaskHeightDp = hbObj?.optInt("stockClockMaskHeightDp", 34)?.coerceIn(18, 64) ?: 34,
                        stockClockMaskOffsetXDp = hbObj?.optInt("stockClockMaskOffsetXDp", 10)?.coerceIn(0, 80) ?: 10,
                        stockClockMaskOffsetYDp = hbObj?.optInt("stockClockMaskOffsetYDp", 0)?.coerceIn(-24, 24) ?: 0,
                        iconReadabilityShadow = hbObj?.optBoolean("iconReadabilityShadow", true) ?: true,
                        autoRotateEnabled = hbObj?.optBoolean("autoRotateEnabled", false) ?: false,
                        autoRotateInterval = when (hbObj?.optString("autoRotateInterval", "unlock")) {
                            "hourly" -> "hourly"
                            "daily" -> "daily"
                            else -> "unlock"
                        },
                        autoRotateCategory = run {
                            val rawCat = hbObj?.optString("autoRotateCategory", "All")?.trim().orEmpty()
                            BuiltInQsHeaderBanners.categories.firstOrNull {
                                it.equals(rawCat, ignoreCase = true)
                            } ?: "All"
                        },
                        autoRotateShuffle = hbObj?.optBoolean("autoRotateShuffle", false) ?: false,
                        headerClock = run {
                            val hcObj = hbObj?.optJSONObject("headerClock")
                            val rawLayoutStyle = hcObj?.optString("layoutStyle", "stacked")?.ifBlank { "stacked" } ?: "stacked"
                            val safeLayoutStyle = when (rawLayoutStyle) {
                                "stacked", "split_divider", "accent_inline", "analog_dial", "dot_seconds", "italic_overlap" -> rawLayoutStyle
                                else -> "stacked"
                            }
                            val rawStyle = hcObj?.optString("style", "cyber_gradient")?.ifBlank { "cyber_gradient" } ?: "cyber_gradient"
                            val safeStyle = when (rawStyle) {
                                "cyber_gradient", "oneui_clean", "stacked_bold", "editorial_serif", "minimal_mono" -> rawStyle
                                else -> "cyber_gradient"
                            }
                            val rawDateFmt = hcObj?.optString("dateFormat", "eee_mmm_d")?.ifBlank { "eee_mmm_d" } ?: "eee_mmm_d"
                            val safeDateFmt = when (rawDateFmt) {
                                "eee_mmm_d", "eeee_mmm_d", "mmm_d", "eee_d_mmm", "d_mmmm" -> rawDateFmt
                                else -> "eee_mmm_d"
                            }
                            val rawAlign = hcObj?.optString("alignment", "left")?.ifBlank { "left" } ?: "left"
                            val safeAlign = when (rawAlign) {
                                "left", "center", "right" -> rawAlign
                                else -> "left"
                            }
                            val rawColorMode = hcObj?.optString("colorMode", "gradient")?.ifBlank { "gradient" } ?: "gradient"
                            val safeColorMode = when (rawColorMode) {
                                "gradient", "solid", "material_you" -> rawColorMode
                                else -> "gradient"
                            }
                            QuickSettingsHeaderClockConfig(
                                enabled = hcObj?.optBoolean("enabled", false) ?: false,
                                layoutStyle = safeLayoutStyle,
                                style = safeStyle,
                                use24Hour = hcObj?.optBoolean("use24Hour", false) ?: false,
                                showAmPm = hcObj?.optBoolean("showAmPm", true) ?: true,
                                showDate = hcObj?.optBoolean("showDate", true) ?: true,
                                dateFormat = safeDateFmt,
                                alignment = safeAlign,
                                colorMode = safeColorMode,
                                colorStart = hcObj?.optString("colorStart", "#9AA4C4")?.ifBlank { "#9AA4C4" } ?: "#9AA4C4",
                                colorEnd = hcObj?.optString("colorEnd", "#FFFFFF")?.ifBlank { "#FFFFFF" } ?: "#FFFFFF",
                                dateUseGradient = hcObj?.optBoolean("dateUseGradient", true) ?: true,
                                dateColor = hcObj?.optString("dateColor", "#CBD5E1")?.ifBlank { "#CBD5E1" } ?: "#CBD5E1",
                                clockSizeSp = hcObj?.optInt("clockSizeSp", 34)?.coerceIn(18, 56) ?: 34,
                                dateSizeSp = hcObj?.optInt("dateSizeSp", 14)?.coerceIn(10, 24) ?: 14,
                                fontWeight = hcObj?.optInt("fontWeight", 500)?.coerceIn(300, 800) ?: 500,
                                letterSpacingEm = hcObj?.optDouble("letterSpacingEm", 0.02)?.toFloat()?.coerceIn(-0.04f, 0.16f) ?: 0.02f,
                                offsetXDp = hcObj?.optInt("offsetXDp", 20)?.coerceIn(0, 160) ?: 20,
                                offsetYDp = hcObj?.optInt("offsetYDp", 46)?.coerceIn(4, 160) ?: 46,
                                dateGapDp = hcObj?.optInt("dateGapDp", 2)?.coerceIn(-4, 24) ?: 2,
                                dateIndentDp = hcObj?.optInt("dateIndentDp", 6)?.coerceIn(0, 32) ?: 6,
                                dropShadow = hcObj?.optBoolean("dropShadow", true) ?: true,
                                customFontPath = hcObj?.optString("customFontPath", "") ?: "",
                                customFontName = hcObj?.optString("customFontName", "") ?: ""
                            )
                        }
                    )
                }
            ),
            dualStatusBar = DualStatusBarConfig(
                enabled = dualObj?.optBoolean("enabled", false) ?: false,
                layout = dualObj?.optString("layout", "core_top")?.ifBlank { "core_top" } ?: "core_top",
                rowGap = dualObj?.optInt("rowGap", 2)?.coerceIn(0, 8) ?: 2,
                rowScale = dualObj?.optDouble("rowScale", 0.78)?.toFloat()?.coerceIn(0.6f, 0.95f) ?: 0.78f,
                extraHeight = dualObj?.optInt("extraHeight", 6)?.coerceIn(0, 18) ?: 6,
                dualClockSide = dualObj?.optBoolean("dualClockSide", true) ?: true,
                hideAllNotificationIcons = dualObj?.optBoolean("hideAllNotificationIcons", false) ?: false,
                customNotificationIcons = dualObj?.optBoolean("customNotificationIcons", true) ?: true,
                singleRowShowAmPm = dualObj?.optBoolean("singleRowShowAmPm", false) ?: false,
                singleRowShowDate = dualObj?.optBoolean("singleRowShowDate", false) ?: false,
                clockShowAmPm = dualObj?.optBoolean("clockShowAmPm", false) ?: false,
                clockShowSeconds = dualObj?.optBoolean("clockShowSeconds", false) ?: false,
                clock24HourMode = dualObj?.optString("clock24HourMode", "system")?.ifBlank { "system" } ?: "system",
                ignoredNotificationPackages = run {
                    val arr = dualObj?.optJSONArray("ignoredNotificationPackages")
                    if (arr == null) emptyList() else buildList {
                        for (i in 0 until arr.length()) {
                            val pkg = arr.optString(i, "").trim()
                            if (pkg.isNotEmpty()) add(pkg)
                        }
                    }
                },
                singleRowNotifOffsetX = dualObj?.optInt("singleRowNotifOffsetX", 58)?.coerceIn(28, 120) ?: 58,
                singleRowNotifOffsetY = dualObj?.optInt("singleRowNotifOffsetY", 0)?.coerceIn(-16, 16) ?: 0,
                clockLayout = dualObj?.optString("clockLayout", "clock_top_date_bottom")?.ifBlank { "clock_top_date_bottom" } ?: "clock_top_date_bottom",
                clockDateFormat = dualObj?.optString("clockDateFormat", "short_day_date")?.ifBlank { "short_day_date" } ?: "short_day_date",
                clockCustomDatePattern = (dualObj?.optString("clockCustomDatePattern", "EEE, MMM d")?.ifBlank { "EEE, MMM d" } ?: "EEE, MMM d").take(32),
                clockNotificationColorMode = dualObj?.optString("clockNotificationColorMode", "app_tinted")?.ifBlank { "app_tinted" } ?: "app_tinted",
                showLiveNotificationPill = dualObj?.optBoolean("showLiveNotificationPill", true) ?: true,
                singleRowLivePill = dualObj?.optBoolean("singleRowLivePill", false) ?: false,
                yieldScreenRecordingToNativeNowBar = dualObj?.optBoolean("yieldScreenRecordingToNativeNowBar", true) ?: true,
                clockFontSize = dualObj?.optDouble("clockFontSize", 13.5)?.toFloat()?.coerceIn(9f, 20f) ?: 13.5f,
                clockNotifIconSize = dualObj?.optDouble("clockNotifIconSize", 15.0)?.toFloat()?.coerceIn(10f, 22f) ?: 15.0f,
                clockOffsetX = dualObj?.optInt("clockOffsetX", 14)?.coerceIn(0, 40) ?: 14,
                clockOffsetY = dualObj?.optInt("clockOffsetY", 0)?.coerceIn(-12, 12) ?: 0,
                clockColorMode = when (dualObj?.optString("clockColorMode", "adaptive")) {
                    "solid" -> "solid"
                    "gradient" -> "gradient"
                    else -> "adaptive"
                },
                clockCustomColor = dualObj?.optString("clockCustomColor", "#38BDF8")?.ifBlank { "#38BDF8" } ?: "#38BDF8",
                clockGradientEndColor = dualObj?.optString("clockGradientEndColor", "#A855F7")?.ifBlank { "#A855F7" } ?: "#A855F7",
                dateColorMode = when (dualObj?.optString("dateColorMode", "match_clock")) {
                    "adaptive" -> "adaptive"
                    "custom" -> "custom"
                    else -> "match_clock"
                },
                dateCustomColor = dualObj?.optString("dateCustomColor", "#94A3B8")?.ifBlank { "#94A3B8" } ?: "#94A3B8",
                singleRowDateOrder = when (dualObj?.optString("singleRowDateOrder", "time_first")) {
                    "date_first" -> "date_first"
                    else -> "time_first"
                },
                clockChip = dualObj?.optJSONObject("clockChip")?.let { chipObj ->
                    ClockChipConfig(
                        enabled = chipObj.optBoolean("enabled", false),
                        style = when (chipObj.optString("style", "neon_outline")) {
                            "neon_outline", "solid_fill", "frosted_glass", "double_ring",
                            "accent_glow", "cyber_brackets", "split_accent", "outline_clean",
                            "gradient_mesh", "tactile_bevel" -> chipObj.optString("style", "neon_outline")
                            else -> "neon_outline"
                        },
                        shape = when (chipObj.optString("shape", "pill")) {
                            "pill", "rounded", "chamfer", "leaf", "ticket", "sharp" -> chipObj.optString("shape", "pill")
                            else -> "pill"
                        },
                        fillMode = when (chipObj.optString("fillMode", "solid")) {
                            "none", "adaptive", "solid", "gradient" -> chipObj.optString("fillMode", "solid")
                            else -> "solid"
                        },
                        fillColor = chipObj.optString("fillColor", "#0B1626").ifBlank { "#0B1626" },
                        fillGradientEndColor = chipObj.optString("fillGradientEndColor", "#12284A").ifBlank { "#12284A" },
                        fillGradientAngle = when (chipObj.optInt("fillGradientAngle", 0)) {
                            45, 90, 135 -> chipObj.optInt("fillGradientAngle", 0)
                            else -> 0
                        },
                        fillAlpha = chipObj.optInt("fillAlpha", 78).coerceIn(0, 100),
                        borderMode = when (chipObj.optString("borderMode", "solid")) {
                            "none", "adaptive", "solid", "gradient" -> chipObj.optString("borderMode", "solid")
                            else -> "solid"
                        },
                        borderColor = chipObj.optString("borderColor", "#38BDF8").ifBlank { "#38BDF8" },
                        borderGradientEndColor = chipObj.optString("borderGradientEndColor", "#6366F1").ifBlank { "#6366F1" },
                        borderGradientAngle = when (chipObj.optInt("borderGradientAngle", 0)) {
                            45, 90, 135 -> chipObj.optInt("borderGradientAngle", 0)
                            else -> 0
                        },
                        borderWidthDp = chipObj.optDouble("borderWidthDp", 1.6).toFloat().coerceIn(0.6f, 3.2f),
                        glowEnabled = chipObj.optBoolean("glowEnabled", true),
                        glowIntensity = chipObj.optDouble("glowIntensity", 0.72).toFloat().coerceIn(0.1f, 1.0f),
                        cornerRadiusDp = chipObj.optDouble("cornerRadiusDp", 10.0).toFloat().coerceIn(2f, 16f),
                        paddingHorizontalDp = chipObj.optDouble("paddingHorizontalDp", 7.5).toFloat().coerceIn(3f, 14f),
                        paddingVerticalDp = chipObj.optDouble("paddingVerticalDp", 2.5).toFloat().coerceIn(1f, 6f)
                    )
                } ?: ClockChipConfig(),
                clockPosition = when (dualObj?.optString("clockPosition", "left")) {
                    "center", "right_before_icons", "right_before_battery", "right_far_end", "hidden" ->
                        dualObj.optString("clockPosition", "left")
                    else -> "left"
                },
                clockRightRow = when (dualObj?.optString("clockRightRow", "top")) {
                    "bottom", "stacked" -> dualObj.optString("clockRightRow", "top")
                    else -> "top"
                },
                clockCenterOffsetX = dualObj?.optInt("clockCenterOffsetX", 0)?.coerceIn(-90, 90) ?: 0,
                ancientTrafficPill = dualObj?.optBoolean("ancientTrafficPill", true) ?: true,
                ancientBatteryBar = dualObj?.optBoolean("ancientBatteryBar", false) ?: false,
                ancientBigDayColorMode = dualObj?.optString("ancientBigDayColorMode", "custom")?.ifBlank { "custom" } ?: "custom",
                ancientBigDayColor = dualObj?.optString("ancientBigDayColor", "#7A82B8")?.ifBlank { "#7A82B8" } ?: "#7A82B8"
            ),
            customLogo = StatusBarLogoConfig(
                enabled = logoObj?.optBoolean("enabled", false) ?: false,
                logoId = BuiltInIconPacks.normalizePackId(
                    logoObj?.optString("logoId", "batman")?.ifBlank { "batman" } ?: "batman"
                ),
                position = logoObj?.optString("position", "left_of_clock")?.ifBlank { "left_of_clock" } ?: "left_of_clock",
                size = logoObj?.optInt("size", 16)?.coerceIn(12, 26) ?: 16,
                colorMode = logoObj?.optString("colorMode", "adaptive")?.ifBlank { "adaptive" } ?: "adaptive",
                customColor = logoObj?.optString("customColor", "#FACC15")?.ifBlank { "#FACC15" } ?: "#FACC15",
                customImageDataUrl = logoObj?.optString("customImageDataUrl", "")?.ifBlank { null },
                customImageName = logoObj?.optString("customImageName", "")?.ifBlank { null },
                customBadgeText = (logoObj?.optString("customBadgeText", "") ?: "").trim().take(18)
            ),
            iconRendering = run {
                val irObj = o.optJSONObject("iconRendering")
                IconRenderingConfig(
                    showDebugWireframes = irObj?.optBoolean("showDebugWireframes", false) ?: false,
                    showBoundingBoxes = irObj?.optBoolean("showBoundingBoxes", true) ?: true,
                    showAlignmentGuides = irObj?.optBoolean("showAlignmentGuides", true) ?: true,
                    showFontMetrics = irObj?.optBoolean("showFontMetrics", true) ?: true,
                    showDimensionLabels = irObj?.optBoolean("showDimensionLabels", true) ?: true,
                    referenceFontSizeDp = irObj?.optDouble("referenceFontSizeDp", 13.0)?.toFloat()?.coerceIn(10f, 18f) ?: 13.0f,
                    densityScale = irObj?.optDouble("densityScale", 1.0)?.toFloat()?.coerceIn(0.5f, 1.8f) ?: 1.0f,
                    scope = irObj?.optString("scope", "all")?.ifBlank { "all" } ?: "all"
                )
            },
            overlayBehavior = run {
                val obObj = o.optJSONObject("overlayBehavior")
                OverlayBehaviorConfig(
                    hideInFullscreen = obObj?.optBoolean("hideInFullscreen", true) ?: true,
                    hideInLandscape = obObj?.optBoolean("hideInLandscape", false) ?: false,
                    hideOnLockScreen = obObj?.optBoolean("hideOnLockScreen", false) ?: false,
                    autoStartOnBoot = obObj?.optBoolean("autoStartOnBoot", true) ?: true,
                    burnInProtection = obObj?.optBoolean("burnInProtection", true) ?: true,
                    adaptiveContrastMode = obObj?.optString("adaptiveContrastMode", "auto")?.ifBlank { "auto" } ?: "auto",
                    excludedAppPackages = run {
                        val arr = obObj?.optJSONArray("excludedAppPackages")
                        if (arr == null) {
                            emptyList()
                        } else {
                            buildList {
                                val seen = HashSet<String>()
                                for (i in 0 until arr.length()) {
                                    val pkg = arr.optString(i, "").trim()
                                    if (pkg.isNotEmpty() && seen.add(pkg)) add(pkg)
                                }
                            }
                        }
                    },
                    perAppContrastOverrides = run {
                        val mapObj = obObj?.optJSONObject("perAppContrastOverrides")
                        if (mapObj == null) {
                            emptyMap()
                        } else {
                            buildMap {
                                val keys = mapObj.keys()
                                while (keys.hasNext()) {
                                    val pkg = keys.next().trim()
                                    val mode = mapObj.optString(pkg, "").trim().lowercase()
                                    if (pkg.isNotEmpty() && (mode == "light" || mode == "dark")) {
                                        put(pkg, mode)
                                    }
                                }
                            }
                        }
                    }
                )
            },
            mediaPlayer = run {
                val mpObj = o.optJSONObject("mediaPlayer")
                MediaPlayerConfig(
                    enabled = mpObj?.optBoolean("enabled", true) ?: true,
                    theme = mpObj?.optString("theme", "oneui9_artwork")?.ifBlank { "oneui9_artwork" } ?: "oneui9_artwork",
                    customAccentColor = mpObj?.optString("customAccentColor", "#E11D48")?.ifBlank { "#E11D48" } ?: "#E11D48",
                    layout = mpObj?.optString("layout", "oneui9")?.ifBlank { "oneui9" } ?: "oneui9",
                    cornerRadiusDp = mpObj?.optInt("cornerRadiusDp", 28)?.coerceIn(12, 34) ?: 28,
                    opacity = mpObj?.optInt("opacity", 96)?.coerceIn(70, 100) ?: 96,
                    artworkScrimOpacity = mpObj?.optInt("artworkScrimOpacity", 52)?.coerceIn(20, 85) ?: 52,
                    showAlbumArt = mpObj?.optBoolean("showAlbumArt", true) ?: true,
                    showArtistSubtitle = mpObj?.optBoolean("showArtistSubtitle", true) ?: true,
                    showOutputHeader = mpObj?.optBoolean("showOutputHeader", true) ?: true,
                    showExtraControls = mpObj?.optBoolean("showExtraControls", true) ?: true,
                    controlButtonStyle = mpObj?.optString("controlButtonStyle", "oneui9_glass")?.ifBlank { "oneui9_glass" } ?: "oneui9_glass",
                    transportMode = mpObj?.optString("transportMode", "auto")?.ifBlank { "auto" } ?: "auto",
                    showProgressBar = mpObj?.optBoolean("showProgressBar", true) ?: true,
                    progressBarStyle = mpObj?.optString("progressBarStyle", "classic_bar")?.ifBlank { "classic_bar" } ?: "classic_bar",
                    progressThumbStyle = mpObj?.optString("progressThumbStyle", "oneui9_ring")?.ifBlank { "oneui9_ring" } ?: "oneui9_ring",
                    progressColorMode = mpObj?.optString("progressColorMode", "accent")?.ifBlank { "accent" } ?: "accent",
                    progressCustomColor = mpObj?.optString("progressCustomColor", "#EF4444")?.ifBlank { "#EF4444" } ?: "#EF4444",
                    progressBarHeightDp = mpObj?.optInt("progressBarHeightDp", 5)?.coerceIn(2, 8) ?: 5,
                    showProgressTimestamps = mpObj?.optBoolean("showProgressTimestamps", true) ?: true,
                    autoDismissSec = mpObj?.optInt("autoDismissSec", 0)?.coerceIn(0, 30) ?: 0
                )
            },
            weatherBadge = run {
                val wbObj = o.optJSONObject("weatherBadge")
                WeatherBadgeConfig(
                    enabled = wbObj?.optBoolean("enabled", false) ?: false,
                    iconStyle = wbObj?.optString("iconStyle", "color_dynamic")?.ifBlank { "color_dynamic" } ?: "color_dynamic",
                    displayMode = wbObj?.optString("displayMode", "icon_temp")?.ifBlank { "icon_temp" } ?: "icon_temp",
                    position = wbObj?.optString("position", "right_status")?.ifBlank { "right_status" } ?: "right_status",
                    unit = wbObj?.optString("unit", "f")?.ifBlank { "f" } ?: "f",
                    showUnitLetter = wbObj?.optBoolean("showUnitLetter", false) ?: false,
                    locationMode = wbObj?.optString("locationMode", "auto")?.ifBlank { "auto" } ?: "auto",
                    manualCity = wbObj?.optString("manualCity", "") ?: "",
                    latitude = if (wbObj != null && wbObj.has("latitude") && !wbObj.isNull("latitude")) wbObj.optDouble("latitude") else null,
                    longitude = if (wbObj != null && wbObj.has("longitude") && !wbObj.isNull("longitude")) wbObj.optDouble("longitude") else null,
                    resolvedLocationName = wbObj?.optString("resolvedLocationName", "") ?: "",
                    refreshIntervalMinutes = wbObj?.optInt("refreshIntervalMinutes", 30)?.coerceIn(15, 120) ?: 30,
                    sizeDp = wbObj?.optInt("sizeDp", 14)?.coerceIn(9, 24) ?: 14,
                    tempFontSizeDp = wbObj?.optInt("tempFontSizeDp", 0)?.let { if (it <= 0) 0 else it.coerceIn(8, 20) } ?: 0,
                    iconTempGapDp = wbObj?.optInt("iconTempGapDp", 2)?.coerceIn(0, 8) ?: 2,
                    iconSide = wbObj?.optString("iconSide", "icon_first")?.ifBlank { "icon_first" } ?: "icon_first",
                    offsetYDp = wbObj?.optInt("offsetYDp", 0)?.coerceIn(-6, 6) ?: 0,
                    colorMode = wbObj?.optString("colorMode", "adaptive")?.ifBlank { "adaptive" } ?: "adaptive",
                    customColor = wbObj?.optString("customColor", "#38BDF8")?.ifBlank { "#38BDF8" } ?: "#38BDF8"
                )
            },
            statusBarBackdrop = run {
                val bdObj = o.optJSONObject("statusBarBackdrop")
                val parsedColorMode = when (bdObj?.optString("colorMode", "custom")) {
                    "system_match" -> "system_match"
                    else -> "custom"
                }
                StatusBarBackdropConfig(
                    enabled = bdObj?.optBoolean("enabled", false) ?: false,
                    colorMode = parsedColorMode,
                    color = bdObj?.optString("color", "#000000")?.ifBlank { "#000000" } ?: "#000000",
                    opacity = bdObj?.optInt("opacity", 100)?.coerceIn(0, 100) ?: 100,
                    heightDp = bdObj?.optInt("heightDp", 0)?.let { if (it <= 0) 0 else it.coerceIn(20, 72) } ?: 0,
                    offsetYDp = bdObj?.optInt("offsetYDp", 0)?.coerceIn(-12, 24) ?: 0,
                    bottomCornerRadiusDp = bdObj?.optInt("bottomCornerRadiusDp", 0)?.coerceIn(0, 28) ?: 0,
                    horizontalMarginDp = bdObj?.optInt("horizontalMarginDp", 0)?.coerceIn(0, 24) ?: 0,
                    bottomBorderEnabled = bdObj?.optBoolean("bottomBorderEnabled", false) ?: false,
                    forceLightIcons = bdObj?.optBoolean("forceLightIcons", true) ?: true
                )
            },
            lockScreen = run {
                val lsObj = o.optJSONObject("lockScreen")
                val legacyHide = o.optJSONObject("overlayBehavior")?.optBoolean("hideOnLockScreen", false) ?: false
                val fallbackMode = if (legacyHide) "hide_all" else "show_all"
                val parsedMode = lsObj?.optString("mode", fallbackMode)?.ifBlank { fallbackMode } ?: fallbackMode
                val safeMode = when (parsedMode) {
                    "show_all", "custom", "hide_all" -> parsedMode
                    else -> fallbackMode
                }
                LockScreenVisibilityConfig(
                    mode = safeMode,
                    showRightCluster = lsObj?.optBoolean("showRightCluster", true) ?: true,
                    showLeftClock = lsObj?.optBoolean("showLeftClock", true) ?: true,
                    showCustomLogo = lsObj?.optBoolean("showCustomLogo", true) ?: true,
                    showWeatherBadge = lsObj?.optBoolean("showWeatherBadge", true) ?: true,
                    showNotifications = lsObj?.optBoolean("showNotifications", false) ?: false,
                    showBackdropBar = lsObj?.optBoolean("showBackdropBar", true) ?: true,
                    opacity = lsObj?.optInt("opacity", 100)?.coerceIn(35, 100) ?: 100,
                    hideOnAlwaysOnDisplay = lsObj?.optBoolean("hideOnAlwaysOnDisplay", true) ?: true,
                    hideChargingEffects = lsObj?.optBoolean("hideChargingEffects", false) ?: false
                )
            },
            batteryTelemetry = run {
                val btObj = o.optJSONObject("batteryTelemetry")
                val unit = when (btObj?.optString("temperatureUnit", "c")?.lowercase()) {
                    "f" -> "f"
                    else -> "c"
                }
                val vis = when (btObj?.optString("temperatureVisibility", "always")) {
                    "always", "charging", "warm", "charging_or_warm" -> btObj.optString("temperatureVisibility", "always")
                    else -> "always"
                }
                val validPositions = setOf("left_of_battery", "right_of_battery", "stacked_left", "above_battery", "below_battery")
                val tempPos = btObj?.optString("temperaturePosition", "left_of_battery")?.takeIf { it in validPositions } ?: "left_of_battery"
                val wattPos = btObj?.optString("wattagePosition", "left_of_battery")?.takeIf { it in validPositions } ?: "left_of_battery"
                val tempColorMode = when (btObj?.optString("temperatureColorMode", "thermal")) {
                    "thermal", "adaptive", "custom" -> btObj.optString("temperatureColorMode", "thermal")
                    else -> "thermal"
                }
                val wattColorMode = when (btObj?.optString("wattageColorMode", "charging_accent")) {
                    "charging_accent", "adaptive", "custom" -> btObj.optString("wattageColorMode", "charging_accent")
                    else -> "charging_accent"
                }
                val order = when (btObj?.optString("telemetryOrder", "watts_near_battery")) {
                    "temp_near_battery" -> "temp_near_battery"
                    else -> "watts_near_battery"
                }
                BatteryTelemetryConfig(
                    showTemperature = btObj?.optBoolean("showTemperature", false) ?: false,
                    temperatureUnit = unit,
                    temperatureVisibility = vis,
                    thermalBatteryTint = btObj?.optBoolean("thermalBatteryTint", false) ?: false,
                    showChargingWattage = btObj?.optBoolean("showChargingWattage", false) ?: false,
                    temperaturePosition = tempPos,
                    temperatureSizeDp = btObj?.optDouble("temperatureSizeDp", 10.2)?.toFloat()?.coerceIn(7.0f, 15.0f) ?: 10.2f,
                    temperatureColorMode = tempColorMode,
                    temperatureCustomColor = btObj?.optString("temperatureCustomColor", "#38BDF8")?.takeIf { it.isNotBlank() } ?: "#38BDF8",
                    temperatureOffsetXDp = btObj?.optInt("temperatureOffsetXDp", 0)?.coerceIn(-16, 16) ?: 0,
                    temperatureOffsetYDp = btObj?.optInt("temperatureOffsetYDp", 0)?.coerceIn(-10, 10) ?: 0,
                    wattagePosition = wattPos,
                    wattageSizeDp = btObj?.optDouble("wattageSizeDp", 10.2)?.toFloat()?.coerceIn(7.0f, 15.0f) ?: 10.2f,
                    wattageColorMode = wattColorMode,
                    wattageCustomColor = migrateChargingGreen(btObj?.optString("wattageCustomColor", "#FF5A26")?.takeIf { it.isNotBlank() } ?: "#FF5A26"),
                    wattageOffsetXDp = btObj?.optInt("wattageOffsetXDp", 0)?.coerceIn(-16, 16) ?: 0,
                    wattageOffsetYDp = btObj?.optInt("wattageOffsetYDp", 0)?.coerceIn(-10, 10) ?: 0,
                    telemetryOrder = order
                )
            },
            topBatteryBar = run {
                val tbObj = o.optJSONObject("topBatteryBar")
                val pos = when (tbObj?.optString("position", "top")) {
                    "bottom" -> "bottom"
                    else -> "top"
                }
                val align = when (tbObj?.optString("alignment", "left")) {
                    "center", "right" -> tbObj.optString("alignment", "left")
                    else -> "left"
                }
                val cMode = when (tbObj?.optString("colorMode", "level")) {
                    "level", "thermal", "rainbow", "custom" -> tbObj.optString("colorMode", "level")
                    else -> "level"
                }
                TopBatteryBarConfig(
                    enabled = tbObj?.optBoolean("enabled", false) ?: false,
                    thicknessDp = tbObj?.optDouble("thicknessDp", 2.0)?.toFloat()?.coerceIn(1.0f, 5.0f) ?: 2.0f,
                    position = pos,
                    alignment = align,
                    colorMode = cMode,
                    customColor = tbObj?.optString("customColor", "#38BDF8")?.ifBlank { "#38BDF8" } ?: "#38BDF8",
                    chargingColor = migrateChargingGreen(tbObj?.optString("chargingColor", "#FF5A26")?.ifBlank { "#FF5A26" } ?: "#FF5A26"),
                    chargingAnimation = tbObj?.optBoolean("chargingAnimation", true) ?: true,
                    roundedEnds = tbObj?.optBoolean("roundedEnds", true) ?: true,
                    showTrack = tbObj?.optBoolean("showTrack", false) ?: false,
                    opacity = tbObj?.optInt("opacity", 95)?.coerceIn(30, 100) ?: 95
                )
            },
            signalStyleOverride = parseIconStyleOverride(o.optJSONObject("signalStyleOverride")),
            networkBadgeStyle = parseIconStyleOverride(o.optJSONObject("networkBadgeStyle")),
            wifiStyleOverride = parseIconStyleOverride(o.optJSONObject("wifiStyleOverride")),
            wifiBadgeStyle = parseIconStyleOverride(o.optJSONObject("wifiBadgeStyle")),
            statusBarFont = run {
                val fObj = o.optJSONObject("statusBarFont")
                val rawFamily = fObj?.optString("fontFamily", "system")?.ifBlank { "system" } ?: "system"
                val safeFamily = when (rawFamily) {
                    "system", "sans_serif", "condensed", "monospace", "serif", "custom_file" -> rawFamily
                    else -> "system"
                }
                StatusBarFontConfig(
                    enabled = fObj?.optBoolean("enabled", false) ?: false,
                    fontFamily = safeFamily,
                    customFontPath = fObj?.optString("customFontPath", "") ?: "",
                    customFontName = (fObj?.optString("customFontName", "") ?: "").take(80),
                    clockFontOverride = fObj?.optString("clockFontOverride", "") ?: "",
                    batteryFontOverride = fObj?.optString("batteryFontOverride", "") ?: "",
                    weatherFontOverride = fObj?.optString("weatherFontOverride", "") ?: "",
                    networkSpeedFontOverride = fObj?.optString("networkSpeedFontOverride", "") ?: "",
                    textScaleMultiplier = fObj?.optDouble("textScaleMultiplier", 1.0)?.toFloat()?.coerceIn(0.85f, 1.20f) ?: 1.0f,
                    letterSpacingOffsetEm = fObj?.optDouble("letterSpacingOffsetEm", 0.0)?.toFloat()?.coerceIn(-0.06f, 0.12f) ?: 0f,
                    respectFontWeight = fObj?.optBoolean("respectFontWeight", true) ?: true,
                    applyToLivePill = fObj?.optBoolean("applyToLivePill", true) ?: true
                )
            },
            quickTapActions = run {
                val qObj = o.optJSONObject("quickTapActions")
                QuickTapActionsConfig(
                    enabled = qObj?.optBoolean("enabled", false) ?: false,
                    leftTapAction = QuickTapActions.sanitize(qObj?.optString("leftTapAction", "open_clock"), "open_clock"),
                    centerTapAction = QuickTapActions.sanitize(qObj?.optString("centerTapAction", "none"), "none"),
                    rightTapAction = QuickTapActions.sanitize(qObj?.optString("rightTapAction", "open_battery"), "open_battery"),
                    doubleTapAction = QuickTapActions.sanitize(qObj?.optString("doubleTapAction", "lock_screen"), "lock_screen"),
                    longPressAction = QuickTapActions.sanitize(qObj?.optString("longPressAction", "none"), "none"),
                    leftCustomAppPackage = (qObj?.optString("leftCustomAppPackage", "") ?: "").trim(),
                    centerCustomAppPackage = (qObj?.optString("centerCustomAppPackage", "") ?: "").trim(),
                    rightCustomAppPackage = (qObj?.optString("rightCustomAppPackage", "") ?: "").trim(),
                    doubleTapCustomAppPackage = (qObj?.optString("doubleTapCustomAppPackage", "") ?: "").trim(),
                    longPressCustomAppPackage = (qObj?.optString("longPressCustomAppPackage", "") ?: "").trim(),
                    hapticFeedback = qObj?.optBoolean("hapticFeedback", true) ?: true,
                    swipeDownRightOpensQs = qObj?.optBoolean("swipeDownRightOpensQs", true) ?: true,
                    disableOnLockScreen = qObj?.optBoolean("disableOnLockScreen", true) ?: true,
                    touchHeightDp = qObj?.optInt("touchHeightDp", 38)?.coerceIn(24, 56) ?: 38,
                    avoidNativeNowBarPill = qObj?.optBoolean("avoidNativeNowBarPill", true) ?: true,
                    nativeNowBarGapMode = when (qObj?.optString("nativeNowBarGapMode", "auto")?.trim()?.lowercase()) {
                        "always" -> "always"
                        else -> "auto"
                    }
                )
            },
            dynamicIsland = run {
                val diObj = o.optJSONObject("dynamicIsland")
                val mutedList = mutableListOf<String>()
                val mutedArr = diObj?.optJSONArray("mutedPackages")
                if (mutedArr != null) {
                    for (i in 0 until mutedArr.length()) {
                        val pkg = mutedArr.optString(i, "").trim()
                        if (pkg.isNotEmpty()) mutedList.add(pkg)
                    }
                }
                DynamicIslandConfig(
                    enabled = diObj?.optBoolean("enabled", false) ?: false,
                    mode = when (diObj?.optString("mode", "hybrid_alerts")?.trim()?.lowercase()) {
                        "full_island" -> "full_island"
                        else -> "hybrid_alerts"
                    },
                    visualStyle = when (diObj?.optString("visualStyle", "oled_seamless")?.trim()?.lowercase()) {
                        "oneui_frosted" -> "oneui_frosted"
                        "app_tinted" -> "app_tinted"
                        "m3_expressive" -> "m3_expressive"
                        else -> "oled_seamless"
                    },
                    alertLayout = when (diObj?.optString("alertLayout", "detailed_card")?.trim()?.lowercase()) {
                        "compact_brief" -> "compact_brief"
                        else -> "detailed_card"
                    },
                    autoHideSeconds = diObj?.optInt("autoHideSeconds", 5)?.coerceIn(2, 10) ?: 5,
                    showActionButtons = diObj?.optBoolean("showActionButtons", true) ?: true,
                    enableInlineQuickReply = diObj?.optBoolean("enableInlineQuickReply", true) ?: true,
                    showSplitBubble = diObj?.optBoolean("showSplitBubble", true) ?: true,
                    compactLiveStyle = when (diObj?.optString("compactLiveStyle", "oneui_capsule")?.trim()?.lowercase()) {
                        "oled_dot_wrap" -> "oled_dot_wrap"
                        "oneui95_now_island" -> "oneui95_now_island"
                        else -> "oneui_capsule"
                    },
                    hideLivePillInFullscreen = diObj?.optBoolean("hideLivePillInFullscreen", true) ?: true,
                    swipeDismissCancelsNotification = diObj?.optBoolean("swipeDismissCancelsNotification", true) ?: true,
                    hideInFullscreen = diObj?.optBoolean("hideInFullscreen", true) ?: true,
                    hideOnLockScreen = diObj?.optBoolean("hideOnLockScreen", false) ?: false,
                    hideContentOnLockScreen = diObj?.optBoolean("hideContentOnLockScreen", false) ?: false,
                    offsetYDp = diObj?.optInt("offsetYDp", 0)?.coerceIn(-12, 64) ?: 0,
                    widthScale = diObj?.optDouble("widthScale", 1.0)?.toFloat()?.coerceIn(0.80f, 1.50f) ?: 1.0f,
                    heightScale = diObj?.optDouble("heightScale", 1.0)?.toFloat()?.coerceIn(0.85f, 1.60f) ?: 1.0f,
                    mutedPackages = mutedList.distinct(),
                    borderStyle = when (diObj?.optString("borderStyle", "subtle_hairline")?.trim()?.lowercase()) {
                        "auto_accent" -> "auto_accent"
                        "solid_color" -> "solid_color"
                        "gradient" -> "gradient"
                        "neon_glow" -> "neon_glow"
                        "none" -> "none"
                        else -> "subtle_hairline"
                    },
                    borderColor = diObj?.optString("borderColor", "#38BDF8")?.takeIf { it.isNotBlank() } ?: "#38BDF8",
                    borderColorEnd = diObj?.optString("borderColorEnd", "#A855F7")?.takeIf { it.isNotBlank() } ?: "#A855F7",
                    glowIntensity = diObj?.optDouble("glowIntensity", 0.65)?.toFloat()?.coerceIn(0f, 1f) ?: 0.65f,
                    showCutoutProgressRing = diObj?.optBoolean("showCutoutProgressRing", true) ?: true,
                    showSportsSplitLayout = diObj?.optBoolean("showSportsSplitLayout", true) ?: true,
                    showChargingEvent = diObj?.optBoolean("showChargingEvent", true) ?: true,
                    showBluetoothEvent = diObj?.optBoolean("showBluetoothEvent", true) ?: true,
                    showRingerEvent = diObj?.optBoolean("showRingerEvent", true) ?: true,
                    showFlashlightEvent = diObj?.optBoolean("showFlashlightEvent", true) ?: true,
                    enableCompactGestures = diObj?.optBoolean("enableCompactGestures", true) ?: true,
                    mediaSwipeSkipsTracks = diObj?.optBoolean("mediaSwipeSkipsTracks", true) ?: true,
                    enableAlertQueue = diObj?.optBoolean("enableAlertQueue", true) ?: true
                )
            }
        )
    }

    private fun jsonToIcon(o: JSONObject): ImportedSvgIcon {
        val arr = o.optJSONArray("paths") ?: JSONArray()
        val paths = mutableListOf<SvgVectorPath>()
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            val d = p.optString("d", "")
            if (d.isNotBlank()) {
                paths.add(
                    SvgVectorPath(
                        d = d,
                        fill = if (p.has("fill")) p.optString("fill") else null,
                        stroke = if (p.has("stroke")) p.optString("stroke") else null,
                        strokeWidth = if (p.has("strokeWidth")) p.optString("strokeWidth") else null,
                        opacity = if (p.has("opacity")) p.optString("opacity") else null
                    )
                )
            }
        }
        return ImportedSvgIcon(
            id = o.optString("id", "custom_svg"),
            filename = o.optString("filename", "icon.svg"),
            viewBox = o.optString("viewBox", "0 0 24 24"),
            viewportWidth = o.optDouble("viewportWidth", 24.0).toFloat(),
            viewportHeight = o.optDouble("viewportHeight", 24.0).toFloat(),
            paths = paths,
            rawVectorXml = o.optString("rawVectorXml", ""),
            tintMode = o.optString("tintMode", "monochrome")
        )
    }
}
