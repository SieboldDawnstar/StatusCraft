package dev.statuscraft.oneui9.render

import android.app.PendingIntent
import android.graphics.*
import android.os.SystemClock
import android.util.Base64
import android.util.LruCache
import androidx.core.graphics.PathParser
import dev.statuscraft.oneui9.model.BatteryPercentStyleConfig
import dev.statuscraft.oneui9.model.ClockChipConfig
import dev.statuscraft.oneui9.model.IconStyleOverride
import dev.statuscraft.oneui9.model.ImportedSvgIcon
import dev.statuscraft.oneui9.model.NetworkSpeedConfig
import dev.statuscraft.oneui9.model.StatusBarConfig
import dev.statuscraft.oneui9.model.StatusBarFontManager
import dev.statuscraft.oneui9.model.StatusBarFontSlot
import dev.statuscraft.oneui9.model.WeatherBadgeConfig
import dev.statuscraft.oneui9.model.normalizeSystemIconOrder
import dev.statuscraft.oneui9.svg.BuiltInIconPacks
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.*

data class SimulationState(
    val timeText: String = "09:41",
    val dateText: String = "Mon, Nov 23",
    val signalLevel: Int = 4,
    val sim2Level: Int = 3,
    val dualSim: Boolean = false,
    val networkType: String = "5G UW",
    val wifiEnabled: Boolean = true,
    val wifiLevel: Int = 4,
    val wifiStandard: String = "7",
    val batteryLevel: Int = 84,
    val isCharging: Boolean = false,
    val showBatteryTemperature: Boolean = false,
    val batteryTemperatureC: Int = 32,
    val chargingWatts: Float = 25f,
    val darkBackdrop: Boolean = true,
    val volumeMode: String = "mute",
    val vpnActive: Boolean = true,
    val bluetoothConnected: Boolean = false,
    val bluetoothBatteryLevel: Int = 85,
    val alarmActive: Boolean = false,
    val dndActive: Boolean = false,
    val nfcActive: Boolean = false,
    val airplaneMode: Boolean = false,
    val hotspotActive: Boolean = false,
    val isPowerSaving: Boolean = false,
    val autoRotateEnabled: Boolean = false,
    val netSpeedKbps: Float = 0.32f,
    val netSpeedDownKbps: Float = 0.24f,
    val netSpeedUpKbps: Float = 0.08f,
    val hasActiveNetwork: Boolean = true,
    val speedIdle: Boolean = false,
    val speedAlpha: Float = 1f,
    val showNotifications: Boolean = true,
    val weatherCondition: String = "partly_cloudy",
    val weatherTempC: Float = 22f
)

data class LiveNotificationIcon(
    val smallIcon: Bitmap,
    val accentColor: Int = 0,
    val appIcon: Bitmap? = null
)

enum class LivePillCategory {
    SCREEN_RECORDING,
    CALL,
    TIMER,
    VOICE_RECORDER,
    NAVIGATION,
    SPORTS,
    MEDIA,
    GENERIC
}

data class LivePillAction(
    val title: String,
    val intent: PendingIntent
)

data class LiveSportsScore(
    val team1Name: String = "",
    val team1Abbrev: String = "",
    val team1Score: String = "",
    val team2Name: String = "",
    val team2Abbrev: String = "",
    val team2Score: String = "",
    val statusText: String = "",
    val leagueText: String = "",
    val detailText: String = "",
    val team1Logo: Bitmap? = null,
    val team2Logo: Bitmap? = null,
    val isLive: Boolean = true,
    val isFinal: Boolean = false,
    val kgMid: String = ""
) {
    val hasScores: Boolean
        get() = team1Score.isNotBlank() && team2Score.isNotBlank()
}

data class LiveNotificationPill(
    val smallIcon: Bitmap,
    val appIcon: Bitmap? = null,
    val bgColor: Int = 0,
    val text: String = "",
    val subText: String = "",
    val cardTitle: String = "",
    val detailText: String = "",
    val sportsScore: LiveSportsScore? = null,
    val chronometerBaseMs: Long = 0L,
    val chronometerCountDown: Boolean = false,
    val packageName: String = "",
    val notificationKey: String = "",
    val contentIntent: PendingIntent? = null,
    val actions: List<LivePillAction> = emptyList(),
    val isMedia: Boolean = false,
    val isPlayingMedia: Boolean = false,
    val category: LivePillCategory = LivePillCategory.GENERIC,
    val progress: Int = -1,
    val progressMax: Int = 0,
    val progressIndeterminate: Boolean = false,
    val stackIndex: Int = 0,
    val stackCount: Int = 1,
    val mergedNotificationKeys: List<String> = emptyList()
)

object StatusBarRenderer {
    private const val COLOR_CYAN_400 = 0xFF38BDF8.toInt()
    private const val COLOR_GREEN_500 = 0xFF22C55E.toInt()
    private const val COLOR_EMBER = 0xFFFF5A26.toInt()
    private const val COLOR_BLOOD = 0xFFB3121B.toInt()
    private const val COLOR_BLOOD_GRIM = 0x520E12.toInt()
    private const val COLOR_BLOOD_BRIGHT = 0xFFE5383B.toInt()
    private const val COLOR_AMBER_500 = 0xFFF59E0B.toInt()
    private const val COLOR_RED_500 = 0xFFEF4444.toInt()
    private const val COLOR_ORANGE_500 = 0xFFF97316.toInt()
    private const val COLOR_YELLOW_400 = 0xFFFACC15.toInt()
    private const val COLOR_PURPLE_500 = 0xFFA855F7.toInt()
    private const val COLOR_SLATE_900 = 0xFF0F172A.toInt()
    private const val COLOR_SUN_YELLOW = 0xFFFBBF24.toInt()
    private const val COLOR_MOON_LIGHT = 0xFFE2E8F0.toInt()
    private const val COLOR_MOON_INDIGO = 0xFF6366F1.toInt()
    private const val COLOR_CLOUD_LIGHT = 0xFFF1F5F9.toInt()
    private const val COLOR_CLOUD_SLATE = 0xFF64748B.toInt()
    private const val COLOR_SNOW_LIGHT = 0xFFBAE6FD.toInt()
    private const val COLOR_SNOW_BLUE = 0xFF0284C7.toInt()
    private const val COLOR_FOG_LIGHT = 0xFFCBD5E1.toInt()
    private const val COLOR_STAR_GOLD = 0xFFFDE68A.toInt()
    private const val COLOR_CLOUD_BACK = 0xFF94A3B8.toInt()
    private const val COLOR_BIG_DAY_DEFAULT = 0xFF7A82B8.toInt()

    private val RAINBOW_BAR_COLORS = intArrayOf(
        COLOR_RED_500,
        COLOR_ORANGE_500,
        COLOR_YELLOW_400,
        COLOR_GREEN_500,
        COLOR_CYAN_400,
        COLOR_PURPLE_500
    )

    private val colorCache = LruCache<String, Int>(128)
    private val svgPathCache = LruCache<String, Path>(256)

    private val threadLocalDateFormats = object : ThreadLocal<LinkedHashMap<String, SimpleDateFormat>>() {
        override fun initialValue(): LinkedHashMap<String, SimpleDateFormat> =
            object : LinkedHashMap<String, SimpleDateFormat>(16, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SimpleDateFormat>?): Boolean =
                    size > 16
            }
    }

    private val threadLocalDate = object : ThreadLocal<Date>() {
        override fun initialValue(): Date = Date()
    }

    private fun currentReusableDate(): Date {
        val d = threadLocalDate.get() ?: Date().also { threadLocalDate.set(it) }
        d.time = System.currentTimeMillis()
        return d
    }

    private val failedColorKeys = java.util.Collections.synchronizedSet(LinkedHashSet<String>())
    private val MULTI_SPACE_REGEX = Regex("\\s+")
    private val MEDIUM_BOLD_TYPEFACE: Typeface by lazy {
        Typeface.create("sans-serif-medium", Typeface.BOLD)
    }

    private fun formatDateWithPattern(pattern: String, date: Date): String {
        val locale = Locale.getDefault()
        val tz = java.util.TimeZone.getDefault()
        val key = "${locale.toLanguageTag()}|${tz.id}|$pattern"
        val map = threadLocalDateFormats.get() ?: LinkedHashMap<String, SimpleDateFormat>().also {
            threadLocalDateFormats.set(it)
        }
        val sdf = map[key] ?: SimpleDateFormat(pattern, locale).also { map[key] = it }
        sdf.timeZone = tz
        return sdf.format(date)
    }

    private fun getOrParseSvgPath(pathData: String, evenOdd: Boolean = false): Path? {
        if (pathData.isBlank()) return null
        val key = if (evenOdd) "eo:$pathData" else pathData
        synchronized(svgPathCache) {
            svgPathCache.get(key)?.let { return it }
        }
        val parsed = try {
            PathParser.createPathFromPathData(pathData)?.apply {
                if (evenOdd) fillType = Path.FillType.EVEN_ODD
            }
        } catch (_: Throwable) {
            null
        } ?: return null
        synchronized(svgPathCache) {
            svgPathCache.put(key, parsed)
        }
        return parsed
    }

    private val topBarTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val topBarFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val topBarSweepPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val topBarClipPath = Path()
    private val topBarClipRect = RectF()
    private val topBarSweepColors = IntArray(3)
    private var cachedTopBarRainbowWidth: Float = -1f
    private var cachedTopBarRainbowShader: LinearGradient? = null

    private val logoBmpSrcRect = Rect()
    private val logoBmpDstRect = RectF()
    private val logoBmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val logoClipPath = Path()
    private var cachedLogoTintColor: Int = 0
    private var cachedLogoColorFilter: PorterDuffColorFilter? = null
    private val logoFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val logoStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val importedFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val importedStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val weatherMeasurePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val weatherTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.LEFT }
    private val weatherHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val weatherGlyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val weatherCloudPath = Path()
    private val weatherBoltPath = Path().apply {
        moveTo(12.8f, 13.4f)
        lineTo(10.2f, 17.6f)
        lineTo(12.6f, 17.6f)
        lineTo(11.4f, 21.4f)
        lineTo(15.6f, 16.2f)
        lineTo(13.1f, 16.2f)
        close()
    }
    private const val WEATHER_CLOUD_OUTLINE_PATH =
        "M7.0,18.4 h10.0 a3.5,3.5 0 0,0 0.3,-6.98 a4.8,4.8 0 0,0 -9.3,-1.22 a3.9,3.9 0 0,0 -1.0,8.2 Z"
    private const val WEATHER_MOON_PATH =
        "M15.8,14.9 A6.8,6.8 0 0,1 9.1,5.2 A7.2,7.2 0 1,0 18.8,14.9 A6.8,6.8 0 0,1 15.8,14.9 Z"

    private fun safeColor(hex: String, fallback: Int): Int {
        if (hex.isBlank()) return fallback
        synchronized(colorCache) {
            colorCache.get(hex)?.let { return it }
        }
        if (failedColorKeys.contains(hex)) return fallback
        return try {
            val parsed = Color.parseColor(hex)
            synchronized(colorCache) {
                colorCache.put(hex, parsed)
            }
            parsed
        } catch (_: Throwable) {
            synchronized(failedColorKeys) {
                if (failedColorKeys.size >= 64) {
                    val it = failedColorKeys.iterator()
                    if (it.hasNext()) {
                        it.next()
                        it.remove()
                    }
                }
                failedColorKeys.add(hex)
            }
            fallback
        }
    }

    private fun dp(density: Float, value: Float): Float = value * density

    fun resolveBatteryThermalColor(tempC: Int): Int = when {
        tempC <= 15 -> COLOR_CYAN_400
        tempC <= 36 -> COLOR_GREEN_500
        tempC <= 42 -> COLOR_AMBER_500
        else -> COLOR_RED_500
    }

    fun shouldShowBatteryTemperature(config: StatusBarConfig, sim: SimulationState): Boolean {
        if (sim.showBatteryTemperature) return true
        val bt = config.batteryTelemetry
        if (!bt.showTemperature) return false
        return when (bt.temperatureVisibility) {
            "charging" -> sim.isCharging
            "warm" -> sim.batteryTemperatureC >= 38
            "charging_or_warm" -> sim.isCharging || sim.batteryTemperatureC >= 38
            else -> true
        }
    }

    fun shouldUseThermalBatteryTint(config: StatusBarConfig, sim: SimulationState): Boolean =
        sim.showBatteryTemperature ||
            (shouldShowBatteryTemperature(config, sim) && config.batteryTelemetry.thermalBatteryTint)

    fun formatBatteryTemperature(tempC: Int, unit: String): String =
        if (unit.equals("f", ignoreCase = true)) {
            "${(tempC * 9f / 5f + 32f).roundToInt()}°F"
        } else {
            "${tempC}°C"
        }

    fun shouldShowChargingWattage(config: StatusBarConfig, sim: SimulationState): Boolean =
        config.batteryTelemetry.showChargingWattage && sim.isCharging && sim.chargingWatts >= 0.5f

    fun formatChargingWattage(watts: Float): String {
        val clamped = watts.coerceIn(0f, 200f)
        return if (clamped >= 10f) {
            "${clamped.roundToInt()}W"
        } else {
            String.format(Locale.US, "%.1fW", clamped)
        }
    }

    fun shouldShowBluetoothBattery(config: StatusBarConfig, sim: SimulationState): Boolean {
        val sys = config.systemIcons
        return sys.enabled &&
            sys.showBluetooth &&
            sys.showBluetoothBattery &&
            sim.bluetoothConnected &&
            sim.bluetoothBatteryLevel in 0..100
    }

    private fun bluetoothBatteryExtraWidthDp(config: StatusBarConfig, sim: SimulationState): Float {
        if (!shouldShowBluetoothBattery(config, sim)) return 0f
        return when (config.systemIcons.bluetoothBatteryStyle) {
            "ring" -> 12.6f
            "percent" -> if (sim.bluetoothBatteryLevel >= 100) 21.5f else 17.5f
            "bar_percent" -> if (sim.bluetoothBatteryLevel >= 100) 27.0f else 23.0f
            else -> 6.8f // "bar"
        }
    }

    fun drawTopBatteryBar(
        canvas: Canvas,
        width: Float,
        height: Float,
        density: Float,
        config: StatusBarConfig,
        sim: SimulationState,
        chargePhase: Float
    ) {
        val bar = config.topBatteryBar
        if (!bar.enabled || width <= 0f || height <= 0f) return
        val barH = dp(density, bar.thicknessDp.coerceIn(1.0f, 5.0f)).coerceAtMost(height)
        val top = if (bar.position == "bottom") (height - barH).coerceAtLeast(0f) else 0f
        val bottom = top + barH
        val rad = if (bar.roundedEnds) barH / 2f else 0f
        val opacityFrac = (bar.opacity.coerceIn(30, 100) / 100f)
        val fillAlpha = (255f * opacityFrac).roundToInt().coerceIn(0, 255)

        if (bar.showTrack) {
            topBarTrackPaint.color = if (sim.darkBackdrop) {
                Color.argb((54f * opacityFrac).roundToInt().coerceIn(12, 90), 255, 255, 255)
            } else {
                Color.argb((44f * opacityFrac).roundToInt().coerceIn(12, 80), 15, 23, 42)
            }
            canvas.drawRoundRect(0f, top, width, bottom, rad, rad, topBarTrackPaint)
        }

        val pct = sim.batteryLevel.coerceIn(0, 100)
        val fillW = (width * (pct / 100f)).coerceIn(0f, width)
        if (fillW <= 0.5f) return

        val (left, right) = when (bar.alignment) {
            "right" -> (width - fillW) to width
            "center" -> {
                val half = fillW / 2f
                (width / 2f - half) to (width / 2f + half)
            }
            else -> 0f to fillW
        }

        when (bar.colorMode) {
            "rainbow" -> {
                val shader = if (cachedTopBarRainbowShader != null && cachedTopBarRainbowWidth == width) {
                    cachedTopBarRainbowShader
                } else {
                    LinearGradient(
                        0f, 0f, width, 0f,
                        RAINBOW_BAR_COLORS,
                        null,
                        Shader.TileMode.CLAMP
                    ).also {
                        cachedTopBarRainbowWidth = width
                        cachedTopBarRainbowShader = it
                    }
                }
                topBarFillPaint.shader = shader
                topBarFillPaint.alpha = fillAlpha
            }
            "thermal" -> {
                topBarFillPaint.shader = null
                val c = resolveBatteryThermalColor(sim.batteryTemperatureC)
                topBarFillPaint.color = Color.argb(fillAlpha, Color.red(c), Color.green(c), Color.blue(c))
            }
            "custom" -> {
                topBarFillPaint.shader = null
                val hex = if (sim.isCharging) bar.chargingColor else bar.customColor
                val c = safeColor(hex, COLOR_CYAN_400)
                topBarFillPaint.color = Color.argb(fillAlpha, Color.red(c), Color.green(c), Color.blue(c))
            }
            else -> {
                topBarFillPaint.shader = null
                val c = if (sim.isCharging) {
                    safeColor(bar.chargingColor, COLOR_EMBER)
                } else if (config.batteryColorRules.enabled) {
                    resolveBatteryFillColor(
                        config = config,
                        batteryPct = pct,
                        isCharging = false,
                        adaptiveFg = COLOR_GREEN_500
                    )
                } else {
                    when {
                        pct <= 15 -> safeColor(config.lowBatteryColor, COLOR_RED_500)
                        pct <= 35 -> COLOR_ORANGE_500
                        pct <= 60 -> COLOR_YELLOW_400
                        else -> COLOR_GREEN_500
                    }
                }
                topBarFillPaint.color = Color.argb(fillAlpha, Color.red(c), Color.green(c), Color.blue(c))
            }
        }
        canvas.drawRoundRect(left, top, right, bottom, rad, rad, topBarFillPaint)

        if (sim.isCharging && bar.chargingAnimation) {
            val shimmerSpan = max(dp(density, 36f), fillW * 0.28f)
            val sweepStart = left - shimmerSpan + (fillW + shimmerSpan * 2f) * chargePhase
            topBarSweepColors[0] = Color.TRANSPARENT
            topBarSweepColors[1] = Color.argb((195f * opacityFrac).roundToInt(), 255, 255, 255)
            topBarSweepColors[2] = Color.TRANSPARENT
            topBarSweepPaint.shader = LinearGradient(
                sweepStart - shimmerSpan / 2f, top,
                sweepStart + shimmerSpan / 2f, top,
                topBarSweepColors,
                null,
                Shader.TileMode.CLAMP
            )
            canvas.save()
            topBarClipRect.set(left, top, right, bottom)
            topBarClipPath.reset()
            topBarClipPath.addRoundRect(topBarClipRect, rad, rad, Path.Direction.CW)
            canvas.clipPath(topBarClipPath)
            canvas.drawRect(left, top, right, bottom, topBarSweepPaint)
            canvas.restore()
            topBarSweepPaint.shader = null
        }
    }

    fun resolveBatteryFillColor(
        config: StatusBarConfig,
        batteryPct: Int,
        isCharging: Boolean,
        adaptiveFg: Int,
        showBatteryTemperature: Boolean = false,
        batteryTemperatureC: Int = 32
    ): Int {
        if (showBatteryTemperature) {
            return resolveBatteryThermalColor(batteryTemperatureC)
        }
        if (isCharging) {
            return safeColor(config.chargingAccentColor, COLOR_EMBER)
        }
        if (config.batteryColorRules.enabled) {
            val rules = config.batteryColorRules
            val highT = rules.highThreshold.coerceIn(10, 95)
            val lowT = rules.lowThreshold.coerceIn(5, highT)
            val midT = rules.midThreshold.coerceIn(lowT, highT)
            return when {
                batteryPct > highT ->
                    safeColor(rules.highColor, COLOR_GREEN_500)
                batteryPct > midT ->
                    safeColor(rules.midColor, COLOR_YELLOW_400)
                batteryPct >= lowT ->
                    safeColor(rules.midLowColor, COLOR_ORANGE_500)
                else ->
                    safeColor(rules.lowColor, COLOR_RED_500)
            }
        }
        if (batteryPct <= 15) {
            return safeColor(config.lowBatteryColor, COLOR_RED_500)
        }
        return adaptiveFg
    }

    // Sanguine Sigils battery styles carry their own daemon palette: blood red
    // instead of adaptive white, unless charging / low battery / user color
    // rules should win (those already flow through baseColor).
    fun resolveSanguineAccent(
        config: StatusBarConfig,
        batteryPct: Int,
        isCharging: Boolean,
        baseColor: Int
    ): Int = if (config.batteryColorRules.enabled || isCharging || batteryPct <= 15) baseColor else COLOR_BLOOD

    private fun sanguineDeep(accent: Int): Int = Color.rgb(
        (Color.red(accent) * 0.42f).toInt(),
        (Color.green(accent) * 0.22f).toInt(),
        (Color.blue(accent) * 0.22f).toInt()
    )

    fun measureHeightPx(density: Float, config: StatusBarConfig, baseStatusBarHeightPx: Int): Int {
        if (!config.dualStatusBar.enabled) return baseStatusBarHeightPx
        val scale = config.iconScale.coerceIn(0.75f, 1.35f)
        val rowScale = (scale * config.dualStatusBar.rowScale.coerceIn(0.6f, 0.95f)).coerceIn(0.55f, 1.2f)
        val densityScale = config.iconRendering.densityScale.coerceIn(0.5f, 1.8f)
        val rowGapDp = (config.dualStatusBar.rowGap.coerceIn(0, 8) * densityScale).coerceIn(0f, 12f)
        val extraDp = config.dualStatusBar.extraHeight.coerceIn(0, 18).toFloat()
        val requiredDp = (17f * rowScale * 2f) + rowGapDp + 6f + extraDp
        return max(baseStatusBarHeightPx + dp(density, extraDp).roundToInt(), dp(density, requiredDp).roundToInt())
    }

    fun measureWidthPx(density: Float, config: StatusBarConfig, sim: SimulationState): Int {
        val scale = config.iconScale.coerceIn(0.75f, 1.35f)
        val batWScale = config.iconGeometry.battery.widthScale.coerceIn(0.6f, 1.5f)
        val sigWScale = config.iconGeometry.signal.widthScale.coerceIn(0.6f, 1.5f)
        val showBattery = !config.hideBatteryIcon
        val bps = config.batteryPercentStyle
        val pctSizeScale = bps.sizeScale.coerceIn(0.70f, 1.50f)
        val pctLeftShiftDp = (-bps.offsetXDp.coerceIn(-16, 16)).coerceAtLeast(0).toFloat()
        val batBaseW = if (showBattery) when (config.batteryStyle) {
            "dotted_ring" -> 18f * max(batWScale, config.iconGeometry.battery.heightScale.coerceIn(0.6f, 1.5f))
            "circular_ring", "dash_gauge" -> 17f * batWScale
            "vertical_classic" -> 11f * batWScale
            "velo_capsule", "plush_capsule", "halo_capsule" -> 13.5f * batWScale
            "sanguine_droplet" -> 14f * batWScale
            "sanguine_leviathan" -> 15f * batWScale
            "slate_pill", "pulse_pill", "prism_pill", "glyph_pill", "chip_badge", "apex_bar", "air_capsule", "pixel8_bar" -> 22.5f * batWScale
            "text_only" -> 32f * batWScale * pctSizeScale + pctLeftShiftDp
            else -> 30f * batWScale
        } else 0f
        val pctW = if (showBattery && (config.batteryPercentMode == "outside_left" || config.batteryPercentMode == "outside_right")) {
            39f * pctSizeScale + pctLeftShiftDp
        } else 0f
        val bt = config.batteryTelemetry
        val showTemp = showBattery && shouldShowBatteryTemperature(config, sim)
        val showWatts = showBattery && shouldShowChargingWattage(config, sim)
        val tempScale = bt.temperatureSizeDp.coerceIn(7.0f, 15.0f) / 10.2f
        val wattScale = bt.wattageSizeDp.coerceIn(7.0f, 15.0f) / 10.2f
        val rawTempW = if (showTemp) ((if (bt.temperatureUnit.equals("f", ignoreCase = true)) 34f else 30f) * tempScale) else 0f
        val rawWattW = if (showWatts) (30f * wattScale) else 0f
        val inlineTempW = if (showTemp && (bt.temperaturePosition == "left_of_battery" || bt.temperaturePosition == "right_of_battery")) {
            rawTempW + kotlin.math.abs(bt.temperatureOffsetXDp).coerceAtMost(16).toFloat() * 0.5f
        } else 0f
        val inlineWattW = if (showWatts && (bt.wattagePosition == "left_of_battery" || bt.wattagePosition == "right_of_battery")) {
            rawWattW + kotlin.math.abs(bt.wattageOffsetXDp).coerceAtMost(16).toFloat() * 0.5f
        } else 0f
        val stackedW = max(
            if (showTemp && bt.temperaturePosition == "stacked_left") rawTempW else 0f,
            if (showWatts && bt.wattagePosition == "stacked_left") rawWattW else 0f
        )
        val aboveW = (if (showTemp && bt.temperaturePosition == "above_battery") rawTempW else 0f) +
            (if (showWatts && bt.wattagePosition == "above_battery") rawWattW else 0f)
        val belowW = (if (showTemp && bt.temperaturePosition == "below_battery") rawTempW else 0f) +
            (if (showWatts && bt.wattagePosition == "below_battery") rawWattW else 0f)
        val overBatExtraW = if (showBattery) max(0f, max(aboveW, belowW) - batBaseW) else 0f
        val batTotalW = if (showBattery) batBaseW + pctW + inlineTempW + inlineWattW + stackedW + overBatExtraW else 0f
        val showSignal = !sim.airplaneMode
        val sigOvScale = config.signalStyleOverride.scale.coerceIn(0.65f, 1.50f)
        val sigLeftShiftDp = (-config.signalStyleOverride.offsetXDp.coerceIn(-16, 16)).coerceAtLeast(0).toFloat()
        val badgeOvScale = config.networkBadgeStyle.scale.coerceIn(0.65f, 1.50f)
        val showNetBadge = shouldShowNetworkBadge(config, sim)
        val badgeLeftShiftDp = if (showNetBadge) {
            (-config.networkBadgeStyle.offsetXDp.coerceIn(-16, 16)).coerceAtLeast(0).toFloat()
        } else 0f
        val badgeW = if (showNetBadge) {
            (sim.networkType.length * 7.4f + 5f) * badgeOvScale
        } else 0f
        val sigBaseDp = if (config.signalStyle == "compact_quad") 11.5f else 20f
        val sigTotalW = if (showSignal) (sigBaseDp * sigWScale * sigOvScale) + badgeW + max(sigLeftShiftDp, badgeLeftShiftDp) else 0f
        val wifiOvScale = config.wifiStyleOverride.scale.coerceIn(0.65f, 1.50f)
        val wifiOffsetXDp = config.wifiStyleOverride.offsetXDp.coerceIn(-16, 16)
        val wifiBadgeOvScale = config.wifiBadgeStyle.scale.coerceIn(0.65f, 1.50f)
        val wifiStd = resolveVisibleWifiStandard(config, sim)
        val wifiStdExtraW = when {
            wifiStd.isEmpty() -> 0f
            wifiStd.length >= 2 -> 6.5f * wifiBadgeOvScale
            else -> 4.0f * wifiBadgeOvScale
        }
        val wifiBadgeLeftShiftDp = if (wifiStd.isNotEmpty()) {
            (-(wifiOffsetXDp + config.wifiBadgeStyle.offsetXDp.coerceIn(-16, 16))).coerceAtLeast(0).toFloat()
        } else 0f
        val wifiLeftShiftDp = max((-wifiOffsetXDp).coerceAtLeast(0).toFloat(), wifiBadgeLeftShiftDp)
        val wifiBaseDp = if (config.wifiStyle == "compact_quad") 11.5f else 18f
        val wifiW = if (sim.wifiEnabled) (wifiBaseDp * wifiOvScale) + wifiStdExtraW + wifiLeftShiftDp else 0f
        var sysW = 0f
        var sysCount = 0
        val sys = config.systemIcons
        val sysBaseScale = sys.baseSizeScale.coerceIn(0.70f, 1.40f)
        val sysBaseDp = if (BuiltInIconPacks.findPack(sys.iconStyle) != null) PACK_ICON_BASELINE_DP else SYSTEM_ICON_BASELINE_DP
        fun sysIconMeasuredW(iconId: String, extraDp: Float = 0f): Float {
            val perOv = sys.perIconStyles[iconId]
            val perScale = (perOv?.scale ?: 1.0f).coerceIn(0.65f, 1.50f)
            val perLeftShiftDp = (-(perOv?.offsetXDp ?: 0).coerceIn(-16, 16)).coerceAtLeast(0).toFloat()
            return (sysBaseDp + 1.5f + extraDp) * sysBaseScale * perScale + perLeftShiftDp * 0.5f
        }
        // Reserve stable window width while online & speed is enabled so idle auto-hide
        // never resizes the right-anchored WindowManager surface (eliminates horizontal bounce).
        val showSpeed = shouldReserveNetworkSpeedWidth(config, sim)
        if (sys.enabled) {
            if (sys.showAirplane && sim.airplaneMode) { sysW += sysIconMeasuredW("airplane"); sysCount++ }
            if (sys.showHotspot && sim.hotspotActive) { sysW += sysIconMeasuredW("hotspot"); sysCount++ }
            if (sys.showBatterySaver && sim.isPowerSaving) { sysW += sysIconMeasuredW("battery_saver"); sysCount++ }
            if (sys.showVpn && sim.vpnActive) { sysW += sysIconMeasuredW("vpn"); sysCount++ }
            if (sys.showVolume && sim.volumeMode != "normal") { sysW += sysIconMeasuredW("volume"); sysCount++ }
            if (sys.showDnd && sim.dndActive) { sysW += sysIconMeasuredW("dnd"); sysCount++ }
            if (sys.showBluetooth && sim.bluetoothConnected) {
                sysW += sysIconMeasuredW("bluetooth", bluetoothBatteryExtraWidthDp(config, sim))
                sysCount++
            }
            if (sys.showAlarm && sim.alarmActive) { sysW += sysIconMeasuredW("alarm"); sysCount++ }
            if (shouldShowRotationIcon(config, sim)) { sysW += sysIconMeasuredW("rotation"); sysCount++ }
            if (sys.showNfc && sim.nfcActive) { sysW += sysIconMeasuredW("nfc"); sysCount++ }
            val speedMeasuredW = if (showSpeed) {
                measureNetworkSpeedWidthDp(config, sim, pillBackdrop = false)
            } else 0f
            if (showSpeed) { sysW += speedMeasuredW; sysCount++ }
        }
        val densityScale = config.iconRendering.densityScale.coerceIn(0.5f, 1.8f)
        val clampedSpacing = (config.iconSpacing.coerceIn(0, 16) * densityScale).coerceIn(0f, 22f)
        val sysGapDp = max(2.0f, clampedSpacing * 0.72f)
        val sysGaps = max(0, sysCount - 1)
        val sysClusterW = if (sys.enabled && sysCount > 0) sysW + sysGapDp * sysGaps else 0f
        val logoPos = config.customLogo.position
        val hasRightLogo = config.customLogo.enabled && config.customLogo.isRightSide()
        val inlineLogoW = if (hasRightLogo) {
            measureCustomLogoWidthDp(config) + clampedSpacing
        } else 0f
        val wbPos = config.weatherBadge.position
        val hasRightWeather = config.weatherBadge.enabled && config.weatherBadge.isRightSide()
        val weatherRightW = if (hasRightWeather) {
            measureWeatherBadgeWidthDp(config, sim) + clampedSpacing
        } else 0f

        val hasRightClock = config.isClockOnRight()
        val rightClockPos = config.dualStatusBar.clockPosition
        val rightClockRow = config.dualStatusBar.clockRightRow
        val rightClockInlineDp = if (hasRightClock) {
            measureRightClockWidthDp(config, sim, stacked = false, dateOnly = false) + clampedSpacing
        } else 0f

        if (config.dualStatusBar.enabled) {
            val rowScale = (scale * config.dualStatusBar.rowScale.coerceIn(0.6f, 0.95f)).coerceIn(0.55f, 1.2f)
            val connW = sigTotalW + (if (sim.wifiEnabled) wifiW + (if (showSignal) clampedSpacing else 0f) else 0f)
            val batAndSysW = if (showBattery) {
                batTotalW + (if (sysClusterW > 0f) sysClusterW + clampedSpacing else 0f)
            } else {
                sysClusterW
            }
            val coreItems = listOfNotNull(
                if (showBattery) batTotalW else null,
                if (showSignal) sigTotalW else null,
                if (sim.wifiEnabled) wifiW else null
            )
            val coreW = coreItems.sum() + clampedSpacing * max(0, coreItems.size - 1)
            val layout = config.dualStatusBar.layout
            val isAncientDual = layout == "ancient_dual"
            val isAncientLogoPctTop = layout == "ancient_logo_pct_top"
            val logoOnTop = hasRightLogo && (
                logoPos == "right_top_row" ||
                    logoPos == "right_cluster" ||
                    (logoPos == "right_far_end" && layout != "battery_bottom")
            )
            val logoOnBottom = hasRightLogo && !logoOnTop
            val weatherOnTop = hasRightWeather && (
                wbPos == "right_top_row" ||
                    (wbPos == "right_status" && (layout == "battery_bottom" || isAncientDual || isAncientLogoPctTop)) ||
                    (wbPos == "right_far_end" && layout != "battery_bottom")
            )
            val weatherOnBottom = hasRightWeather && !weatherOnTop
            val (baseRow1W, baseRow2W) = when (layout) {
                "ancient_logo_pct_top" -> {
                    // Modeled after AncientOS screenshot: Row 1 [Weather?] [Logo] [57%], Row 2 [Speed+System] [Wi-Fi] [Signal] [Battery Icon?] — Credit: AncientOS
                    val pctTopW = (if (sim.isCharging && bps.showChargingBolt) 40f else 33f) * pctSizeScale + pctLeftShiftDp
                    val r2Items = listOfNotNull(
                        if (showBattery) max(14f, batTotalW - pctW) else null,
                        if (showSignal) sigTotalW else null,
                        if (sim.wifiEnabled) wifiW else null,
                        if (sysClusterW > 0f) sysClusterW else null
                    )
                    val r2 = r2Items.sum() + clampedSpacing * max(0, r2Items.size - 1)
                    pctTopW to r2
                }
                "ancient_dual" -> {
                    // Modeled after AncientOS Dual Status Bar (system_icons_dual.xml) — Credit: AncientOS
                    val speedOnlyW = if (showSpeed) {
                        measureNetworkSpeedWidthDp(
                            config,
                            sim,
                            pillBackdrop = config.dualStatusBar.ancientTrafficPill
                        )
                    } else 0f
                    val sysNoSpeedCount = if (showSpeed) max(0, sysCount - 1) else sysCount
                    val speedBaseW = if (showSpeed) {
                        measureNetworkSpeedWidthDp(config, sim, pillBackdrop = false)
                    } else 0f
                    val sysNoSpeedRawW = if (showSpeed) max(0f, sysW - speedBaseW) else sysW
                    val sysNoSpeedClusterW = if (sys.enabled && sysNoSpeedCount > 0) {
                        sysNoSpeedRawW + sysGapDp * max(0, sysNoSpeedCount - 1)
                    } else 0f
                    val r1 = speedOnlyW + 4f // dual_margin_side top inset
                    val r2 = coreW + (if (sysNoSpeedClusterW > 0f) sysNoSpeedClusterW + (if (coreItems.isNotEmpty()) clampedSpacing else 0f) else 0f)
                    r1 to r2
                }
                "battery_bottom" -> connW to batAndSysW
                "network_bottom" -> batAndSysW to connW
                else -> coreW to sysClusterW
            }
            var row1W = baseRow1W + (if (logoOnTop) inlineLogoW else 0f) + (if (weatherOnTop) weatherRightW else 0f)
            var row2W = baseRow2W + (if (logoOnBottom) inlineLogoW else 0f) + (if (weatherOnBottom) weatherRightW else 0f)
            if (hasRightClock) {
                when (rightClockRow) {
                    "stacked" -> {
                        if (rightClockPos == "right_before_battery") {
                            val timeOnlyDp = measureRightClockWidthDp(config, sim, stacked = true, dateOnly = false) + clampedSpacing
                            val dateOnlyDp = measureRightClockWidthDp(config, sim, stacked = true, dateOnly = true) + clampedSpacing
                            row1W += timeOnlyDp
                            row2W += dateOnlyDp
                        } else {
                            val stackedBlockDp = measureRightClockWidthDp(config, sim, stacked = true, dateOnly = false) + clampedSpacing
                            row1W += stackedBlockDp
                            row2W += stackedBlockDp
                        }
                    }
                    "bottom" -> row2W += rightClockInlineDp
                    else -> row1W += rightClockInlineDp
                }
            }
            val totalDp = (max(row1W, row2W) + 14f) * rowScale
            val maxDualDp = if (hasRightClock) 390f else 320f
            return dp(density, totalDp.coerceIn(72f, maxDualDp)).roundToInt()
        }

        val mainCount = (if (showBattery) 1 else 0) +
            (if (showSignal) 1 else 0) +
            (if (sim.wifiEnabled) 1 else 0) +
            (if (sys.enabled && sysCount > 0) 1 else 0)
        val mainGaps = max(0, mainCount - 1)
        val spacingW = clampedSpacing * mainGaps + sysGapDp * sysGaps + 14f
        val totalDp = (batTotalW + sigTotalW + wifiW + sysW + inlineLogoW + weatherRightW + rightClockInlineDp + spacingW) * scale
        val maxSingleDp = if (hasRightClock) 430f else 380f
        return dp(density, totalDp.coerceIn(88f, maxSingleDp)).roundToInt()
    }

    private fun resolveStatusTypeface(
        config: StatusBarConfig,
        fontWeight: Int,
        slot: StatusBarFontSlot = StatusBarFontSlot.GENERAL
    ): Typeface = StatusBarFontManager.resolveTypeface(config, slot, fontWeight)

    private fun resolveFontScale(
        config: StatusBarConfig,
        slot: StatusBarFontSlot
    ): Float {
        val f = config.statusBarFont
        if (!f.enabled) return 1f
        if (slot == StatusBarFontSlot.LIVE_PILL && !f.applyToLivePill) return 1f
        return f.textScaleMultiplier.coerceIn(0.85f, 1.20f)
    }

    private fun resolveFontSpacing(
        config: StatusBarConfig,
        baseSpacing: Float,
        slot: StatusBarFontSlot
    ): Float {
        val f = config.statusBarFont
        if (!f.enabled) return baseSpacing
        if (slot == StatusBarFontSlot.LIVE_PILL && !f.applyToLivePill) return baseSpacing
        return (baseSpacing + f.letterSpacingOffsetEm.coerceIn(-0.06f, 0.12f)).coerceIn(-0.10f, 0.20f)
    }

    private fun centeredBaselineY(cy: Float, paint: Paint): Float =
        cy - (paint.descent() + paint.ascent()) / 2f

    private fun resolveDualRowMetrics(
        height: Float,
        density: Float,
        config: StatusBarConfig
    ): Triple<Float, Float, Float> {
        val scale = config.iconScale.coerceIn(0.75f, 1.35f)
        val rowScale = (scale * config.dualStatusBar.rowScale.coerceIn(0.6f, 0.95f)).coerceIn(0.55f, 1.2f)
        val densityScale = config.iconRendering.densityScale.coerceIn(0.5f, 1.8f)
        val rowH = dp(density, 17f) * rowScale
        val gapPx = dp(density, (config.dualStatusBar.rowGap.coerceIn(0, 8) * densityScale).coerceIn(0f, 12f))
        val halfSpan = (rowH + gapPx) / 2f
        return Triple(height / 2f - halfSpan, height / 2f + halfSpan, rowScale)
    }

    fun drawStatusBar(
        canvas: Canvas,
        width: Float,
        height: Float,
        density: Float,
        config: StatusBarConfig,
        sim: SimulationState,
        chargePhase: Float,
        drawBackdrop: Boolean = false,
        forceMaskBackdrop: Boolean = false,
        maskColorOverride: Int? = null,
        maskHeightOverridePx: Float? = null,
        maskCornerRadiusOverride: Int? = null
    ) {
        val showMaskPill = drawBackdrop && (config.overlayMaskBackground || forceMaskBackdrop)
        val scale = config.iconScale.coerceIn(0.75f, 1.35f)
        val densityScale = config.iconRendering.densityScale.coerceIn(0.5f, 1.8f)
        val dualEnabled = config.dualStatusBar.enabled

        if (showMaskPill) {
            val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = maskColorOverride
                    ?: if (sim.darkBackdrop) Color.argb(235, 11, 15, 24) else Color.argb(235, 241, 245, 249)
                style = Paint.Style.FILL
            }
            val defaultPillH = if (dualEnabled) {
                val rowScale = (scale * config.dualStatusBar.rowScale.coerceIn(0.6f, 0.95f)).coerceIn(0.55f, 1.2f)
                val rowH = dp(density, 17f) * rowScale
                val gapPx = dp(density, (config.dualStatusBar.rowGap.coerceIn(0, 8) * densityScale).coerceIn(0f, 12f))
                (rowH * 2f + gapPx + dp(density, 6f)).coerceAtMost(height - dp(density, 2f))
            } else {
                dp(density, 22f)
            }
            val pillH = maskHeightOverridePx?.coerceIn(dp(density, 16f), height) ?: defaultPillH
            val top = (height - pillH) / 2f
            val r = when {
                maskCornerRadiusOverride == null || maskCornerRadiusOverride >= 99 ->
                    if (dualEnabled) dp(density, 12f).coerceAtMost(pillH / 2f) else pillH / 2f
                maskCornerRadiusOverride <= 0 -> 0f
                else -> dp(density, maskCornerRadiusOverride.toFloat()).coerceAtMost(pillH / 2f)
            }
            val insetX = if (maskCornerRadiusOverride != null && maskCornerRadiusOverride <= 0) 0f else dp(density, 1f)
            canvas.drawRoundRect(insetX, top, width - insetX, top + pillH, r, r, pillPaint)
        }

        val adaptiveFg = if (config.colorMode == "custom") {
            safeColor(config.customTintColor, Color.WHITE)
        } else {
            if (sim.darkBackdrop) Color.WHITE else Color.parseColor("#0F172A")
        }
        val mutedColor = if (sim.darkBackdrop) {
            Color.argb(74, 255, 255, 255)
        } else {
            Color.argb(66, 15, 23, 42)
        }

        val fgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = adaptiveFg
            style = Paint.Style.FILL
        }
        val mutedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = mutedColor
            style = Paint.Style.FILL
        }

        val spacing = dp(density, (config.iconSpacing.coerceIn(0, 16) * densityScale).coerceIn(0f, 22f))
        val rightEdgeStart = width - dp(density, if (showMaskPill) 8f else 4f)

        val debugRight = config.iconRendering.showDebugWireframes &&
            config.iconRendering.scope != "left_only"

        if (dualEnabled) {
            val (topCenterY, bottomCenterY, rowScale) = resolveDualRowMetrics(height, density, config)
            if (debugRight) {
                drawDebugRowGuides(canvas, width, topCenterY, density, config, rowScale)
                drawDebugRowGuides(canvas, width, bottomCenterY, density, config, rowScale)
            }

            val logoPos = config.customLogo.position
            val hasRightLogo = config.customLogo.enabled && config.customLogo.isRightSide()
            val wbPos = config.weatherBadge.position
            val hasRightWeather = config.weatherBadge.enabled && config.weatherBadge.isRightSide()
            val layout = config.dualStatusBar.layout
            val isAncientDual = layout == "ancient_dual"
            val isAncientLogoPctTop = layout == "ancient_logo_pct_top"
            val logoTopLeft = hasRightLogo && (
                logoPos == "right_top_row" ||
                    logoPos == "right_cluster" ||
                    (isAncientLogoPctTop && logoPos == "right_far_end")
            )
            val logoBottomLeft = hasRightLogo && logoPos == "right_bottom_row"
            val logoFarTop = hasRightLogo && !isAncientLogoPctTop && logoPos == "right_far_end" && layout != "battery_bottom"
            val logoFarBottom = hasRightLogo && logoPos == "right_far_end" && layout == "battery_bottom"
            val weatherTopLeft = hasRightWeather && !isAncientDual && (
                wbPos == "right_top_row" ||
                    (wbPos == "right_status" && (layout == "battery_bottom" || isAncientLogoPctTop)) ||
                    (isAncientLogoPctTop && wbPos == "right_far_end")
            )
            val weatherBottomLeft = hasRightWeather && (
                wbPos == "right_bottom_row" ||
                    (wbPos == "right_status" && layout != "battery_bottom" && !isAncientDual && !isAncientLogoPctTop)
            )
            val weatherFarTop = hasRightWeather && !isAncientLogoPctTop && (
                (isAncientDual && wbPos != "right_bottom_row") ||
                    (wbPos == "right_far_end" && layout != "battery_bottom")
            )
            val weatherFarBottom = hasRightWeather && wbPos == "right_far_end" && layout == "battery_bottom"
            val hasRightClock = config.isClockOnRight()
            val rightClockPos = config.dualStatusBar.clockPosition
            val rightClockRow = config.dualStatusBar.clockRightRow
            val isStackedFarRight = hasRightClock && rightClockRow == "stacked" && rightClockPos == "right_far_end"
            val isStackedBeforeIcons = hasRightClock && rightClockRow == "stacked" && rightClockPos == "right_before_icons"
            val isStackedBeforeBat = hasRightClock && rightClockRow == "stacked" && rightClockPos == "right_before_battery"
            val isInlineTop = hasRightClock && rightClockRow == "top"
            val isInlineBottom = hasRightClock && rightClockRow == "bottom"

            var dualRowsRightEdge = rightEdgeStart
            if (isStackedFarRight) {
                val stackedW = drawRightStackedClockBlock(
                    canvas = canvas,
                    width = width,
                    height = height,
                    topCenterY = topCenterY,
                    bottomCenterY = bottomCenterY,
                    rowScale = rowScale,
                    rightEdge = rightEdgeStart,
                    density = density,
                    config = config,
                    sim = sim,
                    adaptiveFg = adaptiveFg
                )
                dualRowsRightEdge = rightEdgeStart - stackedW - spacing
            }

            val topClockFarRight = (isInlineTop && rightClockPos == "right_far_end")
            val bottomClockFarRight = (isInlineBottom && rightClockPos == "right_far_end")
            val topClockBeforeBat = (isInlineTop && rightClockPos == "right_before_battery") || isStackedBeforeBat
            val bottomClockBeforeBat = (isInlineBottom && rightClockPos == "right_before_battery") || isStackedBeforeBat
            val topClockBeforeIcons = (isInlineTop && rightClockPos == "right_before_icons")
            val bottomClockBeforeIcons = (isInlineBottom && rightClockPos == "right_before_icons")
            val topClockDateOnly = false
            val bottomClockDateOnly = isStackedBeforeBat

            val rowLeftEdges = when (layout) {
                "ancient_logo_pct_top" -> {
                    // Modeled after AncientOS Big-Day screenshot — Credit: AncientOS
                    // Row 1 (Top Right): [Weather?] [Custom Logo] [57%]
                    // Row 2 (Bottom Right): [Speed + System Icons] [Wi-Fi] [Signal + Badge] [Battery Icon (no duplicate %)]
                    val r1Left = drawStatusRow(
                        canvas, width, height, topCenterY, rowScale, dualRowsRightEdge, spacing,
                        density, config, sim, adaptiveFg, fgPaint, mutedPaint, chargePhase,
                        includeBattery = false, includeSignal = false, includeWifi = false, includeSystem = false,
                        includeLogo = logoTopLeft, includeWeather = weatherTopLeft,
                        includeWeatherFarRight = false, includeLogoFarRight = false,
                        includeBatteryPercentOnly = true,
                        includeClockFarRight = topClockFarRight,
                        includeClockBeforeBattery = topClockBeforeBat,
                        includeClockBeforeIcons = topClockBeforeIcons,
                        clockTimeOnly = isStackedBeforeBat,
                        clockDateOnly = topClockDateOnly
                    )
                    val r2Left = drawStatusRow(
                        canvas, width, height, bottomCenterY, rowScale, dualRowsRightEdge, spacing,
                        density, config, sim, adaptiveFg, fgPaint, mutedPaint, chargePhase,
                        includeBattery = true, includeSignal = true, includeWifi = true, includeSystem = true,
                        includeLogo = logoBottomLeft, includeWeather = weatherBottomLeft,
                        includeWeatherFarRight = false, includeLogoFarRight = false,
                        suppressBatteryPercent = true,
                        includeClockFarRight = bottomClockFarRight,
                        includeClockBeforeBattery = bottomClockBeforeBat,
                        includeClockBeforeIcons = bottomClockBeforeIcons,
                        clockTimeOnly = false,
                        clockDateOnly = bottomClockDateOnly
                    )
                    r1Left to r2Left
                }
                "ancient_dual" -> {
                    // Modeled after AncientOS Dual Status Bar (status_bar_dual.xml & system_icons_dual.xml) — Credit: AncientOS
                    // Row 1 (Top Right, inset by dual_margin_side): [Logo?] [Network Traffic Pill] [Weather]
                    // Row 2 (Bottom Right): [System Icons (no speed)] [Wi-Fi] [Signal + Badge] [Battery]
                    val ancientTopRightEdge = dualRowsRightEdge - dp(density, 4f)
                    val r1Left = drawStatusRow(
                        canvas, width, height, topCenterY, rowScale, ancientTopRightEdge, spacing,
                        density, config, sim, adaptiveFg, fgPaint, mutedPaint, chargePhase,
                        includeBattery = false, includeSignal = false, includeWifi = false, includeSystem = true,
                        includeLogo = logoTopLeft, includeWeather = weatherTopLeft,
                        includeWeatherFarRight = weatherFarTop, includeLogoFarRight = logoFarTop,
                        onlySpeed = true,
                        speedPillBackdrop = config.dualStatusBar.ancientTrafficPill,
                        includeClockFarRight = topClockFarRight,
                        includeClockBeforeBattery = topClockBeforeBat,
                        includeClockBeforeIcons = topClockBeforeIcons,
                        clockTimeOnly = isStackedBeforeBat,
                        clockDateOnly = topClockDateOnly
                    )
                    val r2Left = drawStatusRow(
                        canvas, width, height, bottomCenterY, rowScale, dualRowsRightEdge, spacing,
                        density, config, sim, adaptiveFg, fgPaint, mutedPaint, chargePhase,
                        includeBattery = true, includeSignal = true, includeWifi = true, includeSystem = true,
                        includeLogo = logoBottomLeft, includeWeather = weatherBottomLeft,
                        includeWeatherFarRight = weatherFarBottom, includeLogoFarRight = logoFarBottom,
                        excludeSpeed = true,
                        includeClockFarRight = bottomClockFarRight,
                        includeClockBeforeBattery = bottomClockBeforeBat,
                        includeClockBeforeIcons = bottomClockBeforeIcons,
                        clockTimeOnly = false,
                        clockDateOnly = bottomClockDateOnly
                    )
                    r1Left to r2Left
                }
                "battery_bottom" -> {
                    val r1Left = drawStatusRow(
                        canvas, width, height, topCenterY, rowScale, dualRowsRightEdge, spacing,
                        density, config, sim, adaptiveFg, fgPaint, mutedPaint, chargePhase,
                        includeBattery = false, includeSignal = true, includeWifi = true, includeSystem = false,
                        includeLogo = logoTopLeft, includeWeather = weatherTopLeft,
                        includeWeatherFarRight = weatherFarTop, includeLogoFarRight = logoFarTop,
                        includeClockFarRight = topClockFarRight,
                        includeClockBeforeBattery = topClockBeforeBat,
                        includeClockBeforeIcons = topClockBeforeIcons,
                        clockTimeOnly = isStackedBeforeBat,
                        clockDateOnly = topClockDateOnly
                    )
                    val r2Left = drawStatusRow(
                        canvas, width, height, bottomCenterY, rowScale, dualRowsRightEdge, spacing,
                        density, config, sim, adaptiveFg, fgPaint, mutedPaint, chargePhase,
                        includeBattery = true, includeSignal = false, includeWifi = false, includeSystem = true,
                        includeLogo = logoBottomLeft, includeWeather = weatherBottomLeft,
                        includeWeatherFarRight = weatherFarBottom, includeLogoFarRight = logoFarBottom,
                        includeClockFarRight = bottomClockFarRight,
                        includeClockBeforeBattery = bottomClockBeforeBat,
                        includeClockBeforeIcons = bottomClockBeforeIcons,
                        clockTimeOnly = false,
                        clockDateOnly = bottomClockDateOnly
                    )
                    r1Left to r2Left
                }
                "network_bottom" -> {
                    val r1Left = drawStatusRow(
                        canvas, width, height, topCenterY, rowScale, dualRowsRightEdge, spacing,
                        density, config, sim, adaptiveFg, fgPaint, mutedPaint, chargePhase,
                        includeBattery = true, includeSignal = false, includeWifi = false, includeSystem = true,
                        includeLogo = logoTopLeft, includeWeather = weatherTopLeft,
                        includeWeatherFarRight = weatherFarTop, includeLogoFarRight = logoFarTop,
                        includeClockFarRight = topClockFarRight,
                        includeClockBeforeBattery = topClockBeforeBat,
                        includeClockBeforeIcons = topClockBeforeIcons,
                        clockTimeOnly = isStackedBeforeBat,
                        clockDateOnly = topClockDateOnly
                    )
                    val r2Left = drawStatusRow(
                        canvas, width, height, bottomCenterY, rowScale, dualRowsRightEdge, spacing,
                        density, config, sim, adaptiveFg, fgPaint, mutedPaint, chargePhase,
                        includeBattery = false, includeSignal = true, includeWifi = true, includeSystem = false,
                        includeLogo = logoBottomLeft, includeWeather = weatherBottomLeft,
                        includeWeatherFarRight = weatherFarBottom, includeLogoFarRight = logoFarBottom,
                        includeClockFarRight = bottomClockFarRight,
                        includeClockBeforeBattery = bottomClockBeforeBat,
                        includeClockBeforeIcons = bottomClockBeforeIcons,
                        clockTimeOnly = false,
                        clockDateOnly = bottomClockDateOnly
                    )
                    r1Left to r2Left
                }
                else -> {
                    // core_top: Core [Logo][Wi-Fi][Badge][Signal][Battery] on Row 1, [Weather][System Icons] on Row 2
                    val r1Left = drawStatusRow(
                        canvas, width, height, topCenterY, rowScale, dualRowsRightEdge, spacing,
                        density, config, sim, adaptiveFg, fgPaint, mutedPaint, chargePhase,
                        includeBattery = true, includeSignal = true, includeWifi = true, includeSystem = false,
                        includeLogo = logoTopLeft, includeWeather = weatherTopLeft,
                        includeWeatherFarRight = weatherFarTop, includeLogoFarRight = logoFarTop,
                        includeClockFarRight = topClockFarRight,
                        includeClockBeforeBattery = topClockBeforeBat,
                        includeClockBeforeIcons = topClockBeforeIcons,
                        clockTimeOnly = isStackedBeforeBat,
                        clockDateOnly = topClockDateOnly
                    )
                    val r2Left = drawStatusRow(
                        canvas, width, height, bottomCenterY, rowScale, dualRowsRightEdge, spacing,
                        density, config, sim, adaptiveFg, fgPaint, mutedPaint, chargePhase,
                        includeBattery = false, includeSignal = false, includeWifi = false, includeSystem = true,
                        includeLogo = logoBottomLeft, includeWeather = weatherBottomLeft,
                        includeWeatherFarRight = weatherFarBottom, includeLogoFarRight = logoFarBottom,
                        includeClockFarRight = bottomClockFarRight,
                        includeClockBeforeBattery = bottomClockBeforeBat,
                        includeClockBeforeIcons = bottomClockBeforeIcons,
                        clockTimeOnly = false,
                        clockDateOnly = bottomClockDateOnly
                    )
                    r1Left to r2Left
                }
            }
            if (isStackedBeforeIcons) {
                val minLeftX = min(rowLeftEdges.first, rowLeftEdges.second)
                drawRightStackedClockBlock(
                    canvas = canvas,
                    width = width,
                    height = height,
                    topCenterY = topCenterY,
                    bottomCenterY = bottomCenterY,
                    rowScale = rowScale,
                    rightEdge = minLeftX - spacing,
                    density = density,
                    config = config,
                    sim = sim,
                    adaptiveFg = adaptiveFg
                )
            }
            if (config.dualStatusBar.ancientBatteryBar) {
                drawAncientBottomBatteryBar(
                    canvas = canvas,
                    left = dp(density, 4f),
                    right = rightEdgeStart,
                    height = height,
                    density = density,
                    config = config,
                    sim = sim,
                    adaptiveFg = adaptiveFg,
                    mutedPaint = mutedPaint,
                    chargePhase = chargePhase
                )
            }
            return
        }

        if (debugRight) {
            drawDebugRowGuides(canvas, width, height / 2f, density, config, scale)
        }
        val logoPos = config.customLogo.position
        val hasRightLogo = config.customLogo.enabled && config.customLogo.isRightSide()
        val wbPos = config.weatherBadge.position
        val hasRightWeather = config.weatherBadge.enabled && config.weatherBadge.isRightSide()
        val rightClockPos = config.dualStatusBar.clockPosition
        drawStatusRow(
            canvas, width, height, height / 2f, scale, rightEdgeStart, spacing,
            density, config, sim, adaptiveFg, fgPaint, mutedPaint, chargePhase,
            includeBattery = true, includeSignal = true, includeWifi = true, includeSystem = true,
            includeLogo = hasRightLogo && logoPos != "right_far_end",
            includeWeather = hasRightWeather && wbPos != "right_far_end",
            includeWeatherFarRight = hasRightWeather && wbPos == "right_far_end",
            includeLogoFarRight = hasRightLogo && logoPos == "right_far_end",
            includeClockFarRight = rightClockPos == "right_far_end",
            includeClockBeforeBattery = rightClockPos == "right_before_battery",
            includeClockBeforeIcons = rightClockPos == "right_before_icons"
        )
    }

    private fun drawDebugRowGuides(
        canvas: Canvas,
        width: Float,
        centerY: Float,
        density: Float,
        config: StatusBarConfig,
        scaleFactor: Float
    ) {
        val ir = config.iconRendering
        if (ir.showFontMetrics) {
            val capDp = ir.referenceFontSizeDp.coerceIn(10f, 18f) * 0.72f
            val capHalf = dp(density, capDp) * (if (config.dualStatusBar.enabled) config.dualStatusBar.rowScale.coerceIn(0.6f, 0.95f) else 1f) / 2f
            val bandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(40, 16, 185, 129)
                style = Paint.Style.FILL
            }
            val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(190, 52, 211, 153)
                style = Paint.Style.STROKE
                strokeWidth = dp(density, 0.75f)
            }
            canvas.drawRect(0f, centerY - capHalf, width, centerY + capHalf, bandPaint)
            canvas.drawLine(0f, centerY - capHalf, width, centerY - capHalf, edgePaint)
            canvas.drawLine(0f, centerY + capHalf, width, centerY + capHalf, edgePaint)
        }
        if (ir.showAlignmentGuides) {
            val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(210, 236, 72, 153)
                style = Paint.Style.STROKE
                strokeWidth = dp(density, 0.8f)
                pathEffect = DashPathEffect(floatArrayOf(dp(density, 3f), dp(density, 2.5f)), 0f)
            }
            canvas.drawLine(0f, centerY, width, centerY, guidePaint)
        }
    }

    private fun drawDebugBoundingBox(
        canvas: Canvas,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        density: Float,
        strokeColor: Int = Color.argb(235, 6, 182, 212),
        fillColor: Int = Color.argb(26, 6, 182, 212)
    ) {
        if (right <= left || bottom <= top) return
        val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = fillColor
            style = Paint.Style.FILL
        }
        val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = strokeColor
            style = Paint.Style.STROKE
            strokeWidth = dp(density, 0.85f)
            pathEffect = DashPathEffect(floatArrayOf(dp(density, 2.4f), dp(density, 1.8f)), 0f)
        }
        canvas.drawRect(left, top, right, bottom, fillP)
        canvas.drawRect(left, top, right, bottom, strokeP)
    }

    private fun drawAncientBottomBatteryBar(
        canvas: Canvas,
        left: Float,
        right: Float,
        height: Float,
        density: Float,
        config: StatusBarConfig,
        sim: SimulationState,
        adaptiveFg: Int,
        mutedPaint: Paint,
        chargePhase: Float
    ) {
        val barW = (right - left).coerceAtLeast(dp(density, 20f))
        val barH = dp(density, 1.6f)
        val barBottom = height - dp(density, 0.4f)
        val barTop = barBottom - barH
        val rad = barH / 2f
        val pct = sim.batteryLevel.coerceIn(0, 100)
        val fillColor = resolveBatteryFillColor(
            config = config,
            batteryPct = pct,
            isCharging = sim.isCharging,
            adaptiveFg = adaptiveFg,
            showBatteryTemperature = shouldUseThermalBatteryTint(config, sim),
            batteryTemperatureC = sim.batteryTemperatureC
        )
        val trackPaint = Paint(mutedPaint).apply {
            alpha = (Color.alpha(mutedPaint.color) * 0.7f).roundToInt().coerceIn(24, 96)
        }
        canvas.drawRoundRect(left, barTop, left + barW, barBottom, rad, rad, trackPaint)
        val fillW = (barW * (pct / 100f)).coerceIn(0f, barW)
        if (fillW > 0.5f) {
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = fillColor
                style = Paint.Style.FILL
            }
            canvas.drawRoundRect(left, barTop, left + fillW, barBottom, rad, rad, fillPaint)
            if (sim.isCharging) {
                val sx = left + fillW * chargePhase
                val sweep = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(
                        sx - dp(density, 12f), barTop,
                        sx + dp(density, 12f), barTop,
                        intArrayOf(Color.TRANSPARENT, Color.argb(185, 255, 255, 255), Color.TRANSPARENT),
                        floatArrayOf(0f, 0.5f, 1f),
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRoundRect(left, barTop, left + fillW, barBottom, rad, rad, sweep)
            }
        }
    }

    private fun drawStatusRow(
        canvas: Canvas,
        width: Float,
        height: Float,
        rowCenterY: Float,
        rowScale: Float,
        rightEdgeStart: Float,
        spacing: Float,
        density: Float,
        config: StatusBarConfig,
        sim: SimulationState,
        adaptiveFg: Int,
        fgPaint: Paint,
        mutedPaint: Paint,
        chargePhase: Float,
        includeBattery: Boolean,
        includeSignal: Boolean,
        includeWifi: Boolean,
        includeSystem: Boolean,
        includeLogo: Boolean = false,
        includeWeather: Boolean = false,
        includeWeatherFarRight: Boolean = false,
        includeLogoFarRight: Boolean = false,
        excludeSpeed: Boolean = false,
        onlySpeed: Boolean = false,
        speedPillBackdrop: Boolean = false,
        includeBatteryPercentOnly: Boolean = false,
        suppressBatteryPercent: Boolean = false,
        includeClockFarRight: Boolean = false,
        includeClockBeforeBattery: Boolean = false,
        includeClockBeforeIcons: Boolean = false,
        clockTimeOnly: Boolean = false,
        clockDateOnly: Boolean = false
    ): Float {
        canvas.save()
        canvas.translate(0f, rowCenterY - height / 2f)
        canvas.scale(rowScale, rowScale, width, height / 2f)

        var cursorX = rightEdgeStart
        val applyVAlign = !config.dualStatusBar.enabled
        val debugBoxes = config.iconRendering.showDebugWireframes &&
            config.iconRendering.showBoundingBoxes &&
            config.iconRendering.scope != "left_only"

        if (includeClockFarRight) {
            val clkW = drawRightInlineClock(
                canvas = canvas,
                rightEdge = cursorX,
                centerY = height / 2f,
                density = density,
                config = config,
                sim = sim,
                adaptiveFg = adaptiveFg,
                timeOnly = clockTimeOnly,
                dateOnly = clockDateOnly
            )
            if (clkW > 0f) {
                cursorX -= clkW + spacing
            }
        }

        if (includeWeatherFarRight && config.weatherBadge.enabled) {
            val weatherW = dp(density, measureWeatherBadgeWidthDp(config, sim))
            val weatherH = dp(density, config.weatherBadge.sizeDp.coerceIn(9, 24).toFloat())
            drawWeatherBadgeRightAnchored(
                canvas = canvas,
                rightEdge = cursorX,
                centerY = height / 2f,
                density = density,
                config = config,
                sim = sim,
                adaptiveFg = adaptiveFg
            )
            if (debugBoxes) {
                drawDebugBoundingBox(canvas, cursorX - weatherW, height / 2f - weatherH / 2f, cursorX, height / 2f + weatherH / 2f, density)
            }
            cursorX -= weatherW + spacing
        }

        if (includeLogoFarRight && config.customLogo.enabled) {
            val logoW = dp(density, measureCustomLogoWidthDp(config))
            val logoH = dp(density, config.customLogo.size.coerceIn(12, 26).toFloat())
            drawCustomLogoRightAnchored(
                canvas = canvas,
                rightEdge = cursorX,
                centerY = height / 2f,
                density = density,
                config = config,
                adaptiveFg = adaptiveFg
            )
            if (debugBoxes) {
                drawDebugBoundingBox(canvas, cursorX - logoW, height / 2f - logoH / 2f, cursorX, height / 2f + logoH / 2f, density)
            }
            cursorX -= logoW + spacing
        }

        if (includeBatteryPercentOnly) {
            val pct = sim.batteryLevel.coerceIn(0, 100)
            val bps = config.batteryPercentStyle
            val pctScale = bps.sizeScale.coerceIn(0.70f, 1.50f)
            val levelColor = resolveBatteryFillColor(
                config = config,
                batteryPct = pct,
                isCharging = sim.isCharging,
                adaptiveFg = adaptiveFg,
                showBatteryTemperature = shouldUseThermalBatteryTint(config, sim),
                batteryTemperatureC = sim.batteryTemperatureC
            )
            val pctColor = resolveEffectiveBatteryPercentColor(config, adaptiveFg, levelColor)
            val pctWeight = if (bps.fontWeight in 300..900) {
                bps.fontWeight
            } else {
                (config.systemIcons.fontWeight + 150).coerceIn(600, 800)
            }
            val batFontScale = resolveFontScale(config, StatusBarFontSlot.BATTERY)
            val pctPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = pctColor
                textSize = dp(density, 14.2f * pctScale * batFontScale)
                typeface = resolveStatusTypeface(config, pctWeight, StatusBarFontSlot.BATTERY)
                letterSpacing = resolveFontSpacing(
                    config,
                    (-0.02f + bps.letterSpacingEm.coerceIn(-0.06f, 0.12f)).coerceIn(-0.08f, 0.18f),
                    StatusBarFontSlot.BATTERY
                )
                textAlign = Paint.Align.RIGHT
            }
            val label = formatBatteryPercentLabel(pct, sim.isCharging, bps, allowChargingBolt = true)
            val tw = pctPaint.measureText(label)
            val drawRight = cursorX + dp(density, bps.offsetXDp.coerceIn(-16, 16).toFloat())
            val drawY = centeredBaselineY(height / 2f + dp(density, bps.offsetYDp.coerceIn(-6, 6).toFloat()), pctPaint)
            applyBatteryPercentGradient(pctPaint, config, drawRight - tw, drawRight)
            canvas.drawText(label, drawRight, drawY, pctPaint)
            if (debugBoxes) {
                val th = pctPaint.textSize
                drawDebugBoundingBox(canvas, drawRight - tw, height / 2f - th / 2f, drawRight, height / 2f + th / 2f, density)
            }
            cursorX -= tw + max(dp(density, 3.5f), spacing * 0.65f)
        }

        if (includeBattery && !config.hideBatteryIcon) {
            val batH = measureBatteryHeightPx(density, config)
            val batDy = if (applyVAlign) {
                resolveVerticalDeltaY(
                    align = config.iconVerticalAlign.battery,
                    iconHeight = batH,
                    containerHeight = height,
                    density = density
                )
            } else 0f
            val prevX = cursorX
            canvas.save()
            canvas.translate(0f, batDy)
            cursorX = drawBatteryCluster(
                canvas = canvas,
                rightEdge = cursorX,
                height = height,
                density = density,
                config = config,
                sim = sim,
                adaptiveFg = adaptiveFg,
                fgPaint = fgPaint,
                mutedPaint = mutedPaint,
                chargePhase = chargePhase,
                suppressPercentText = suppressBatteryPercent
            )
            if (debugBoxes) {
                drawDebugBoundingBox(canvas, cursorX, height / 2f - batH / 2f, prevX, height / 2f + batH / 2f, density)
            }
            canvas.restore()
            cursorX -= spacing
        }

        if (includeClockBeforeBattery) {
            val clkW = drawRightInlineClock(
                canvas = canvas,
                rightEdge = cursorX,
                centerY = height / 2f,
                density = density,
                config = config,
                sim = sim,
                adaptiveFg = adaptiveFg,
                timeOnly = clockTimeOnly,
                dateOnly = clockDateOnly
            )
            if (clkW > 0f) {
                cursorX -= clkW + spacing
            }
        }

        if (includeSignal && !sim.airplaneMode) {
            val sigH = measureSignalHeightPx(density, config)
            val sigDy = if (applyVAlign) {
                resolveVerticalDeltaY(
                    align = config.iconVerticalAlign.signal,
                    iconHeight = sigH,
                    containerHeight = height,
                    density = density
                )
            } else 0f
            val prevX = cursorX
            canvas.save()
            canvas.translate(0f, sigDy)
            cursorX = drawSignalCluster(
                canvas = canvas,
                rightEdge = cursorX,
                height = height,
                density = density,
                config = config,
                sim = sim,
                fgPaint = fgPaint,
                mutedPaint = mutedPaint
            )
            if (debugBoxes) {
                drawDebugBoundingBox(canvas, cursorX, height / 2f - sigH / 2f, prevX, height / 2f + sigH / 2f, density)
            }
            canvas.restore()
            cursorX -= spacing
        }

        if (includeWifi && sim.wifiEnabled) {
            val isBuiltInPackWifi = BuiltInIconPacks.findPack(config.wifiStyle) != null
            val wifiH = dp(density, if (isBuiltInPackWifi) PACK_ICON_BASELINE_DP else 15f)
            val wifiDy = if (applyVAlign) {
                resolveVerticalDeltaY(
                    align = config.iconVerticalAlign.wifi,
                    iconHeight = wifiH,
                    containerHeight = height,
                    density = density
                )
            } else 0f
            val prevX = cursorX
            canvas.save()
            canvas.translate(0f, wifiDy)
            cursorX = drawWifiCluster(
                canvas = canvas,
                rightEdge = cursorX,
                height = height,
                density = density,
                config = config,
                sim = sim,
                fgPaint = fgPaint,
                mutedPaint = mutedPaint
            )
            if (debugBoxes) {
                drawDebugBoundingBox(canvas, cursorX, height / 2f - wifiH / 2f, prevX, height / 2f + wifiH / 2f, density)
            }
            canvas.restore()
            cursorX -= spacing
        }

        if (includeSystem && config.systemIcons.enabled) {
            val prevX = cursorX
            val nextCursor = drawLeftSystemIconsCluster(
                canvas = canvas,
                rightEdge = cursorX,
                height = height,
                density = density,
                config = config,
                sim = sim,
                fgPaint = fgPaint,
                excludeSpeed = excludeSpeed,
                onlySpeed = onlySpeed,
                speedPillBackdrop = speedPillBackdrop
            )
            if (debugBoxes && nextCursor < prevX) {
                val sysH = dp(density, 14f)
                drawDebugBoundingBox(canvas, nextCursor, height / 2f - sysH / 2f, prevX, height / 2f + sysH / 2f, density)
            }
            cursorX = if (nextCursor < cursorX) nextCursor - spacing else cursorX
        }

        if (includeLogo && config.customLogo.enabled) {
            val logoW = dp(density, measureCustomLogoWidthDp(config))
            val logoH = dp(density, config.customLogo.size.coerceIn(12, 26).toFloat())
            drawCustomLogoRightAnchored(
                canvas = canvas,
                rightEdge = cursorX,
                centerY = height / 2f,
                density = density,
                config = config,
                adaptiveFg = adaptiveFg
            )
            if (debugBoxes) {
                drawDebugBoundingBox(canvas, cursorX - logoW, height / 2f - logoH / 2f, cursorX, height / 2f + logoH / 2f, density)
            }
            cursorX -= logoW + spacing
        }

        if (includeWeather && config.weatherBadge.enabled) {
            val weatherW = dp(density, measureWeatherBadgeWidthDp(config, sim))
            val weatherH = dp(density, config.weatherBadge.sizeDp.coerceIn(9, 24).toFloat())
            drawWeatherBadgeRightAnchored(
                canvas = canvas,
                rightEdge = cursorX,
                centerY = height / 2f,
                density = density,
                config = config,
                sim = sim,
                adaptiveFg = adaptiveFg
            )
            if (debugBoxes) {
                drawDebugBoundingBox(canvas, cursorX - weatherW, height / 2f - weatherH / 2f, cursorX, height / 2f + weatherH / 2f, density)
            }
            cursorX -= weatherW + spacing
        }

        if (includeClockBeforeIcons) {
            val clkW = drawRightInlineClock(
                canvas = canvas,
                rightEdge = cursorX,
                centerY = height / 2f,
                density = density,
                config = config,
                sim = sim,
                adaptiveFg = adaptiveFg,
                timeOnly = clockTimeOnly,
                dateOnly = clockDateOnly
            )
            if (clkW > 0f) {
                cursorX -= clkW + spacing
            }
        }

        canvas.restore()
        return cursorX
    }

    private fun measureRightClockWidthDp(
        config: StatusBarConfig,
        sim: SimulationState,
        stacked: Boolean,
        dateOnly: Boolean
    ): Float {
        val densityScale = config.iconRendering.densityScale.coerceIn(0.5f, 1.8f)
        val fontWeight = config.systemIcons.fontWeight.coerceIn(300, 800)
        val clockFontScale = resolveFontScale(config, StatusBarFontSlot.CLOCK)
        val clockSizeDp = (config.dualStatusBar.clockFontSize.coerceIn(9f, 20f) * clockFontScale).coerceIn(9f, 22f)
        val dateSizeDp = (clockSizeDp * 0.88f).coerceIn(8.5f, 20f)
        val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = clockSizeDp
            typeface = resolveStatusTypeface(config, (fontWeight + 100).coerceIn(500, 800), StatusBarFontSlot.CLOCK)
            letterSpacing = resolveFontSpacing(config, -0.02f, StatusBarFontSlot.CLOCK)
        }
        val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = dateSizeDp
            typeface = resolveStatusTypeface(config, (fontWeight + 50).coerceIn(450, 750), StatusBarFontSlot.CLOCK)
            letterSpacing = resolveFontSpacing(config, -0.01f, StatusBarFontSlot.CLOCK)
        }
        val timeStr = sim.timeText.ifBlank { "09:41" }
        val dateStr = sim.dateText.ifBlank {
            formatDateForPreview(config.dualStatusBar.clockDateFormat, config.dualStatusBar.clockCustomDatePattern)
        }
        val timeW = timePaint.measureText(timeStr)
        val dateW = datePaint.measureText(dateStr)
        val chipExtraDp = clockChipExtraWidthDp(config.dualStatusBar.clockChip)
        if (dateOnly) return dateW
        if (stacked) return max(timeW, dateW) + chipExtraDp
        val showDate = config.dualStatusBar.singleRowShowDate
        val textW = if (showDate) {
            timeW + (5.0f * densityScale) + dateW
        } else {
            timeW
        }
        return textW + chipExtraDp
    }

    private fun drawRightInlineClock(
        canvas: Canvas,
        rightEdge: Float,
        centerY: Float,
        density: Float,
        config: StatusBarConfig,
        sim: SimulationState,
        adaptiveFg: Int,
        timeOnly: Boolean = false,
        dateOnly: Boolean = false
    ): Float {
        val densityScale = config.iconRendering.densityScale.coerceIn(0.5f, 1.8f)
        val fontWeight = config.systemIcons.fontWeight.coerceIn(300, 800)
        val clockFontScale = resolveFontScale(config, StatusBarFontSlot.CLOCK)
        val clockSizeDp = (config.dualStatusBar.clockFontSize.coerceIn(9f, 20f) * clockFontScale).coerceIn(9f, 22f)
        val dateSizeDp = (clockSizeDp * 0.88f).coerceIn(8.5f, 20f)
        val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = adaptiveFg
            alpha = 255
            textSize = dp(density, clockSizeDp)
            typeface = resolveStatusTypeface(config, (fontWeight + 100).coerceIn(500, 800), StatusBarFontSlot.CLOCK)
            letterSpacing = resolveFontSpacing(config, -0.02f, StatusBarFontSlot.CLOCK)
            textAlign = Paint.Align.LEFT
        }
        val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = adaptiveFg
            alpha = 246
            textSize = dp(density, dateSizeDp)
            typeface = resolveStatusTypeface(config, (fontWeight + 50).coerceIn(450, 750), StatusBarFontSlot.CLOCK)
            letterSpacing = resolveFontSpacing(config, -0.01f, StatusBarFontSlot.CLOCK)
            textAlign = Paint.Align.LEFT
        }
        val dateStr = sim.dateText.ifBlank {
            formatDateForPreview(config.dualStatusBar.clockDateFormat, config.dualStatusBar.clockCustomDatePattern)
        }
        if (dateOnly) {
            val dw = datePaint.measureText(dateStr)
            val leftX = rightEdge - dw
            applyDateTextStyle(datePaint, config, adaptiveFg, leftX, dw, defaultAlpha = 246)
            canvas.drawText(dateStr, leftX, centeredBaselineY(centerY, datePaint), datePaint)
            return dw
        }
        val chip = config.dualStatusBar.clockChip
        val chipInsetPx = dp(density, clockChipInsetDp(chip))
        val timeStr = sim.timeText.ifBlank { "09:41" }
        val tw = timePaint.measureText(timeStr)
        val showInlineDate = !timeOnly && config.dualStatusBar.singleRowShowDate
        val gapPx = dp(density, 5.0f * densityScale)
        if (!showInlineDate) {
            val leftX = rightEdge - chipInsetPx - tw
            if (chip.enabled) {
                val halfH = timePaint.textSize * 0.50f
                drawClockChipBackground(
                    canvas = canvas,
                    contentLeft = leftX,
                    contentRight = leftX + tw,
                    contentTop = centerY - halfH,
                    contentBottom = centerY + halfH,
                    containerHeight = centerY * 2f,
                    density = density,
                    chip = chip,
                    adaptiveFg = adaptiveFg,
                    darkBackdrop = sim.darkBackdrop
                )
            }
            applyClockTextStyle(timePaint, config, adaptiveFg, leftX, tw)
            canvas.drawText(timeStr, leftX, centeredBaselineY(centerY, timePaint), timePaint)
            return tw + chipInsetPx * 2f
        }
        val dw = datePaint.measureText(dateStr)
        val contentW = tw + gapPx + dw
        val startX = rightEdge - chipInsetPx - contentW
        if (chip.enabled) {
            val halfH = max(timePaint.textSize, datePaint.textSize) * 0.50f
            drawClockChipBackground(
                canvas = canvas,
                contentLeft = startX,
                contentRight = startX + contentW,
                contentTop = centerY - halfH,
                contentBottom = centerY + halfH,
                containerHeight = centerY * 2f,
                density = density,
                chip = chip,
                adaptiveFg = adaptiveFg,
                darkBackdrop = sim.darkBackdrop
            )
        }
        if (config.dualStatusBar.singleRowDateOrder == "date_first") {
            applyDateTextStyle(datePaint, config, adaptiveFg, startX, dw, defaultAlpha = 246)
            canvas.drawText(dateStr, startX, centeredBaselineY(centerY, datePaint), datePaint)
            val timeX = startX + dw + gapPx
            applyClockTextStyle(timePaint, config, adaptiveFg, timeX, tw)
            canvas.drawText(timeStr, timeX, centeredBaselineY(centerY, timePaint), timePaint)
        } else {
            applyClockTextStyle(timePaint, config, adaptiveFg, startX, tw)
            canvas.drawText(timeStr, startX, centeredBaselineY(centerY, timePaint), timePaint)
            val dateX = startX + tw + gapPx
            applyDateTextStyle(datePaint, config, adaptiveFg, dateX, dw, defaultAlpha = 246)
            canvas.drawText(dateStr, dateX, centeredBaselineY(centerY, datePaint), datePaint)
        }
        return contentW + chipInsetPx * 2f
    }

    private fun drawRightStackedClockBlock(
        canvas: Canvas,
        width: Float,
        height: Float,
        topCenterY: Float,
        bottomCenterY: Float,
        rowScale: Float,
        rightEdge: Float,
        density: Float,
        config: StatusBarConfig,
        sim: SimulationState,
        adaptiveFg: Int
    ): Float {
        val fontWeight = config.systemIcons.fontWeight.coerceIn(300, 800)
        val clockFontScale = resolveFontScale(config, StatusBarFontSlot.CLOCK)
        val clockSizeDp = (config.dualStatusBar.clockFontSize.coerceIn(9f, 20f) * clockFontScale).coerceIn(9f, 22f)
        val dateSizeDp = (clockSizeDp * 0.88f).coerceIn(8.5f, 20f)
        val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = adaptiveFg
            alpha = 255
            textSize = dp(density, clockSizeDp)
            typeface = resolveStatusTypeface(config, (fontWeight + 100).coerceIn(500, 800), StatusBarFontSlot.CLOCK)
            letterSpacing = resolveFontSpacing(config, -0.02f, StatusBarFontSlot.CLOCK)
            textAlign = Paint.Align.LEFT
        }
        val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = adaptiveFg
            alpha = 246
            textSize = dp(density, dateSizeDp)
            typeface = resolveStatusTypeface(config, (fontWeight + 50).coerceIn(450, 750), StatusBarFontSlot.CLOCK)
            letterSpacing = resolveFontSpacing(config, -0.01f, StatusBarFontSlot.CLOCK)
            textAlign = Paint.Align.LEFT
        }
        val timeStr = sim.timeText.ifBlank { "09:41" }
        val dateStr = sim.dateText.ifBlank {
            formatDateForPreview(config.dualStatusBar.clockDateFormat, config.dualStatusBar.clockCustomDatePattern)
        }
        val chip = config.dualStatusBar.clockChip
        val chipInsetPx = dp(density, clockChipInsetDp(chip))
        val tw = timePaint.measureText(timeStr)
        val dw = datePaint.measureText(dateStr)
        val blockW = max(tw, dw)

        if (chip.enabled) {
            canvas.save()
            canvas.scale(rowScale, 1f, width, height / 2f)
            drawClockChipBackground(
                canvas = canvas,
                contentLeft = rightEdge - chipInsetPx - blockW,
                contentRight = rightEdge - chipInsetPx,
                contentTop = topCenterY - timePaint.textSize * rowScale * 0.48f,
                contentBottom = bottomCenterY + datePaint.textSize * rowScale * 0.48f,
                containerHeight = height,
                density = density,
                chip = chip,
                adaptiveFg = adaptiveFg,
                darkBackdrop = sim.darkBackdrop
            )
            canvas.restore()
        }

        // Draw Time on topCenterY inside the exact same rowScale coordinate space anchored at `width`
        canvas.save()
        canvas.translate(0f, topCenterY - height / 2f)
        canvas.scale(rowScale, rowScale, width, height / 2f)
        val timeLeft = rightEdge - chipInsetPx - tw
        applyClockTextStyle(timePaint, config, adaptiveFg, timeLeft, tw)
        canvas.drawText(timeStr, timeLeft, centeredBaselineY(height / 2f, timePaint), timePaint)
        canvas.restore()

        // Draw Date on bottomCenterY
        canvas.save()
        canvas.translate(0f, bottomCenterY - height / 2f)
        canvas.scale(rowScale, rowScale, width, height / 2f)
        val dateLeft = rightEdge - chipInsetPx - dw
        applyDateTextStyle(datePaint, config, adaptiveFg, dateLeft, dw, defaultAlpha = 246)
        canvas.drawText(dateStr, dateLeft, centeredBaselineY(height / 2f, datePaint), datePaint)
        canvas.restore()

        return blockW + chipInsetPx * 2f
    }

    fun measureCenterClockHeightPx(
        density: Float,
        config: StatusBarConfig,
        baseStatusBarHeightPx: Int
    ): Int {
        val isDualCenter = config.dualStatusBar.enabled && config.dualStatusBar.dualClockSide
        return if (isDualCenter) measureHeightPx(density, config, baseStatusBarHeightPx) else baseStatusBarHeightPx
    }

    fun measureCenterClockWidthPx(
        density: Float,
        config: StatusBarConfig,
        sim: SimulationState
    ): Int {
        val scale = config.iconScale.coerceIn(0.75f, 1.35f)
        val densityScale = config.iconRendering.densityScale.coerceIn(0.5f, 1.8f)
        val fontWeight = config.systemIcons.fontWeight.coerceIn(300, 800)
        val clockFontScale = resolveFontScale(config, StatusBarFontSlot.CLOCK)
        val isDualCenter = config.dualStatusBar.enabled && config.dualStatusBar.dualClockSide
        val effScale = if (isDualCenter) {
            (scale * config.dualStatusBar.rowScale.coerceIn(0.6f, 0.95f)).coerceIn(0.55f, 1.2f)
        } else {
            scale
        }
        val clockSizeDp = (config.dualStatusBar.clockFontSize.coerceIn(9f, 20f) * effScale * clockFontScale).coerceIn(9f, 24f)
        val dateSizeDp = (clockSizeDp * 0.88f).coerceIn(8.5f, 21f)
        val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = dp(density, clockSizeDp)
            typeface = resolveStatusTypeface(config, (fontWeight + 100).coerceIn(500, 800), StatusBarFontSlot.CLOCK)
            letterSpacing = resolveFontSpacing(config, -0.02f, StatusBarFontSlot.CLOCK)
        }
        val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = dp(density, dateSizeDp)
            typeface = resolveStatusTypeface(config, (fontWeight + 50).coerceIn(450, 750), StatusBarFontSlot.CLOCK)
            letterSpacing = resolveFontSpacing(config, -0.01f, StatusBarFontSlot.CLOCK)
        }
        val timeStr = sim.timeText.ifBlank { "09:41" }
        val dateStr = sim.dateText.ifBlank {
            formatDateForPreview(config.dualStatusBar.clockDateFormat, config.dualStatusBar.clockCustomDatePattern)
        }
        val tw = timePaint.measureText(timeStr)
        val dw = datePaint.measureText(dateStr)
        val chipExtraPx = clockChipExtraWidthPx(density, config.dualStatusBar.clockChip)
        val contentW = when {
            isDualCenter -> max(tw, dw) + chipExtraPx
            config.dualStatusBar.singleRowShowDate -> tw + dp(density, 5.5f * densityScale) + dw + chipExtraPx
            else -> tw + chipExtraPx
        }
        val padPx = dp(density, if (config.overlayMaskBackground) 18f else 10f)
        return (contentW + padPx).coerceIn(dp(density, 40f), dp(density, 236f)).roundToInt()
    }

    fun drawCenterClock(
        canvas: Canvas,
        width: Float,
        height: Float,
        density: Float,
        config: StatusBarConfig,
        sim: SimulationState,
        drawBackdrop: Boolean = false
    ) {
        val scale = config.iconScale.coerceIn(0.75f, 1.35f)
        val densityScale = config.iconRendering.densityScale.coerceIn(0.5f, 1.8f)
        val fontWeight = config.systemIcons.fontWeight.coerceIn(300, 800)
        val clockFontScale = resolveFontScale(config, StatusBarFontSlot.CLOCK)
        val isDualCenter = config.dualStatusBar.enabled && config.dualStatusBar.dualClockSide
        val chip = config.dualStatusBar.clockChip
        val adaptiveFg = if (config.colorMode == "custom") {
            safeColor(config.customTintColor, Color.WHITE)
        } else {
            if (sim.darkBackdrop) Color.WHITE else Color.parseColor("#0F172A")
        }
        val showMaskPill = drawBackdrop && config.overlayMaskBackground
        if (showMaskPill) {
            val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (sim.darkBackdrop) Color.argb(235, 11, 15, 24) else Color.argb(235, 241, 245, 249)
                style = Paint.Style.FILL
            }
            val pillH = if (isDualCenter) {
                (height - dp(density, 2f)).coerceAtLeast(dp(density, 20f))
            } else {
                dp(density, 22f).coerceAtMost(height - dp(density, 2f))
            }
            val top = (height - pillH) / 2f
            val r = dp(density, 12f).coerceAtMost(pillH / 2f)
            canvas.drawRoundRect(dp(density, 1f), top, width - dp(density, 1f), top + pillH, r, r, pillPaint)
        }

        val timeStr = sim.timeText.ifBlank { "09:41" }
        val dateStr = sim.dateText.ifBlank {
            formatDateForPreview(config.dualStatusBar.clockDateFormat, config.dualStatusBar.clockCustomDatePattern)
        }
        if (isDualCenter) {
            val (topCenterY, bottomCenterY, rowScale) = resolveDualRowMetrics(height, density, config)
            val clockSizeDp = (config.dualStatusBar.clockFontSize.coerceIn(9f, 20f) * rowScale * clockFontScale).coerceIn(9f, 24f)
            val dateSizeDp = (clockSizeDp * 0.88f).coerceIn(8.5f, 20f)
            val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = adaptiveFg
                alpha = 255
                textSize = dp(density, clockSizeDp)
                typeface = resolveStatusTypeface(config, (fontWeight + 100).coerceIn(500, 800), StatusBarFontSlot.CLOCK)
                letterSpacing = resolveFontSpacing(config, -0.02f, StatusBarFontSlot.CLOCK)
                textAlign = Paint.Align.LEFT
            }
            val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = adaptiveFg
                alpha = 246
                textSize = dp(density, dateSizeDp)
                typeface = resolveStatusTypeface(config, (fontWeight + 50).coerceIn(450, 750), StatusBarFontSlot.CLOCK)
                letterSpacing = resolveFontSpacing(config, -0.01f, StatusBarFontSlot.CLOCK)
                textAlign = Paint.Align.LEFT
            }
            val tw = timePaint.measureText(timeStr)
            val dw = datePaint.measureText(dateStr)
            if (chip.enabled) {
                val maxW = max(tw, dw)
                drawClockChipBackground(
                    canvas = canvas,
                    contentLeft = (width - maxW) / 2f,
                    contentRight = (width + maxW) / 2f,
                    contentTop = topCenterY - timePaint.textSize * 0.48f,
                    contentBottom = bottomCenterY + datePaint.textSize * 0.48f,
                    containerHeight = height,
                    density = density,
                    chip = chip,
                    adaptiveFg = adaptiveFg,
                    darkBackdrop = sim.darkBackdrop
                )
            }
            val tx = (width - tw) / 2f
            applyClockTextStyle(timePaint, config, adaptiveFg, tx, tw)
            canvas.drawText(timeStr, tx, centeredBaselineY(topCenterY, timePaint), timePaint)

            val dx = (width - dw) / 2f
            applyDateTextStyle(datePaint, config, adaptiveFg, dx, dw, defaultAlpha = 246)
            canvas.drawText(dateStr, dx, centeredBaselineY(bottomCenterY, datePaint), datePaint)
            return
        }

        val clockSizeDp = (config.dualStatusBar.clockFontSize.coerceIn(9f, 20f) * scale * clockFontScale).coerceIn(9f, 24f)
        val dateSizeDp = (clockSizeDp * 0.88f).coerceIn(8.5f, 21f)
        val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = adaptiveFg
            alpha = 255
            textSize = dp(density, clockSizeDp)
            typeface = resolveStatusTypeface(config, (fontWeight + 100).coerceIn(500, 800), StatusBarFontSlot.CLOCK)
            letterSpacing = resolveFontSpacing(config, -0.02f, StatusBarFontSlot.CLOCK)
            textAlign = Paint.Align.LEFT
        }
        val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = adaptiveFg
            alpha = 246
            textSize = dp(density, dateSizeDp)
            typeface = resolveStatusTypeface(config, (fontWeight + 50).coerceIn(450, 750), StatusBarFontSlot.CLOCK)
            letterSpacing = resolveFontSpacing(config, -0.01f, StatusBarFontSlot.CLOCK)
            textAlign = Paint.Align.LEFT
        }
        val centerY = height / 2f
        val tw = timePaint.measureText(timeStr)
        if (!config.dualStatusBar.singleRowShowDate) {
            val tx = (width - tw) / 2f
            if (chip.enabled) {
                val halfH = timePaint.textSize * 0.50f
                drawClockChipBackground(
                    canvas = canvas,
                    contentLeft = tx,
                    contentRight = tx + tw,
                    contentTop = centerY - halfH,
                    contentBottom = centerY + halfH,
                    containerHeight = height,
                    density = density,
                    chip = chip,
                    adaptiveFg = adaptiveFg,
                    darkBackdrop = sim.darkBackdrop
                )
            }
            applyClockTextStyle(timePaint, config, adaptiveFg, tx, tw)
            canvas.drawText(timeStr, tx, centeredBaselineY(centerY, timePaint), timePaint)
        } else {
            val gapPx = dp(density, 5.5f * densityScale)
            val dw = datePaint.measureText(dateStr)
            val totalW = tw + gapPx + dw
            val startX = (width - totalW) / 2f
            if (chip.enabled) {
                val halfH = max(timePaint.textSize, datePaint.textSize) * 0.50f
                drawClockChipBackground(
                    canvas = canvas,
                    contentLeft = startX,
                    contentRight = startX + totalW,
                    contentTop = centerY - halfH,
                    contentBottom = centerY + halfH,
                    containerHeight = height,
                    density = density,
                    chip = chip,
                    adaptiveFg = adaptiveFg,
                    darkBackdrop = sim.darkBackdrop
                )
            }
            if (config.dualStatusBar.singleRowDateOrder == "date_first") {
                applyDateTextStyle(datePaint, config, adaptiveFg, startX, dw, defaultAlpha = 246)
                canvas.drawText(dateStr, startX, centeredBaselineY(centerY, datePaint), datePaint)
                val tx = startX + dw + gapPx
                applyClockTextStyle(timePaint, config, adaptiveFg, tx, tw)
                canvas.drawText(timeStr, tx, centeredBaselineY(centerY, timePaint), timePaint)
            } else {
                applyClockTextStyle(timePaint, config, adaptiveFg, startX, tw)
                canvas.drawText(timeStr, startX, centeredBaselineY(centerY, timePaint), timePaint)
                val dx = startX + tw + gapPx
                applyDateTextStyle(datePaint, config, adaptiveFg, dx, dw, defaultAlpha = 246)
                canvas.drawText(dateStr, dx, centeredBaselineY(centerY, datePaint), datePaint)
            }
        }
    }

    private fun resolveVerticalDeltaY(
        align: String,
        iconHeight: Float,
        containerHeight: Float,
        density: Float
    ): Float {
        if (align != "top" && align != "bottom") return 0f
        val bandH = max(dp(density, 22f), iconHeight)
        val bandTop = (containerHeight - bandH) / 2f
        val bandBottom = bandTop + bandH
        val targetCenterY = if (align == "top") {
            bandTop + iconHeight / 2f
        } else {
            bandBottom - iconHeight / 2f
        }
        return targetCenterY - containerHeight / 2f
    }

    private fun measureBatteryHeightPx(density: Float, config: StatusBarConfig): Float {
        val batWScale = config.iconGeometry.battery.widthScale.coerceIn(0.6f, 1.5f)
        val batHScale = config.iconGeometry.battery.heightScale.coerceIn(0.6f, 1.5f)
        val batStrokeScale = config.iconGeometry.battery.strokeScale.coerceIn(0.5f, 2f)
        if (config.customIconPack.useCustomBattery &&
            (config.customIconPack.batteryDefault != null ||
                config.customIconPack.batteryCharging != null ||
                config.customIconPack.batteryLow != null)
        ) {
            return dp(density, 16f) * batHScale
        }
        return when (config.batteryStyle) {
            "text_only" -> dp(density, 12f) * batHScale
            "dotted_ring" -> dp(density, 18f) * max(batWScale, batHScale)
            "circular_ring", "dash_gauge" -> dp(density, 17f) * batHScale
            "minimal_bar" -> dp(density, 5.2f) * batHScale * batStrokeScale
            "vertical_classic" -> dp(density, 14.5f) * batHScale
            "velo_capsule", "plush_capsule", "halo_capsule" -> dp(density, 15.5f) * batHScale
            "sanguine_droplet" -> dp(density, 16f) * batHScale
            "sanguine_leviathan" -> dp(density, 17f) * batHScale
            "slate_pill", "pulse_pill", "prism_pill", "glyph_pill", "chip_badge", "apex_bar", "air_capsule", "pixel8_bar" -> dp(density, 13.5f) * batHScale
            "segmented_4" -> dp(density, 13.5f) * batHScale
            else -> dp(density, 14f) * batHScale
        }
    }

    private fun measureSignalHeightPx(density: Float, config: StatusBarConfig): Float {
        val sigHScale = config.iconGeometry.signal.heightScale.coerceIn(0.6f, 1.5f)
        val sigStrokeScale = config.iconGeometry.signal.strokeScale.coerceIn(0.5f, 2f)
        if (config.customIconPack.useCustomSignal && config.customIconPack.signalByLevel.isNotEmpty()) {
            return dp(density, 15f) * sigHScale
        }
        if (BuiltInIconPacks.findPack(config.signalStyle) != null) {
            return dp(density, PACK_ICON_BASELINE_DP) * sigHScale
        }
        return when (config.signalStyle) {
            "aosp_wedge", "split_wedge" -> dp(density, 15f) * sigHScale
            "compact_quad" -> dp(density, 12.0f) * sigHScale
            "minimal_dots" -> dp(density, 2.7f) * sigStrokeScale * sigHScale.coerceAtMost(1.25f)
            "stacked_dual" -> dp(density, 13.4f) * sigHScale
            else -> dp(density, 14.8f) * sigHScale
        }
    }

    private fun resolveBatteryTemperatureColor(
        config: StatusBarConfig,
        sim: SimulationState,
        adaptiveFg: Int
    ): Int {
        val bt = config.batteryTelemetry
        return when (bt.temperatureColorMode) {
            "custom" -> safeColor(bt.temperatureCustomColor, adaptiveFg)
            "adaptive" -> adaptiveFg
            else -> resolveBatteryThermalColor(sim.batteryTemperatureC)
        }
    }

    private fun resolveChargingWattageColor(
        config: StatusBarConfig,
        adaptiveFg: Int
    ): Int {
        val bt = config.batteryTelemetry
        return when (bt.wattageColorMode) {
            "custom" -> safeColor(bt.wattageCustomColor, adaptiveFg)
            "adaptive" -> adaptiveFg
            else -> safeColor(config.chargingAccentColor, Color.parseColor("#FF5A26"))
        }
    }

    private fun resolveEffectiveBatteryPercentColorMode(config: StatusBarConfig): String {
        val m = config.batteryPercentStyle.colorMode
        if (m == "adaptive" && config.batteryPercentColorMode == "custom") return "custom"
        return m
    }

    private fun resolveEffectiveBatteryPercentColor(
        config: StatusBarConfig,
        adaptiveFg: Int,
        batteryLevelColor: Int
    ): Int {
        val bps = config.batteryPercentStyle
        return when (resolveEffectiveBatteryPercentColorMode(config)) {
            "custom" -> safeColor(bps.customColor.ifBlank { config.batteryPercentColor }, adaptiveFg)
            "gradient" -> safeColor(bps.customColor.ifBlank { config.batteryPercentColor }, adaptiveFg)
            "battery_level" -> batteryLevelColor
            else -> adaptiveFg
        }
    }

    private fun applyBatteryPercentGradient(
        paint: Paint,
        config: StatusBarConfig,
        left: Float,
        right: Float
    ) {
        val bps = config.batteryPercentStyle
        if (bps.colorMode == "gradient") {
            val startC = safeColor(bps.customColor, Color.parseColor("#38BDF8"))
            val endC = safeColor(bps.gradientEndColor, Color.parseColor("#A855F7"))
            paint.shader = LinearGradient(
                left,
                0f,
                right.coerceAtLeast(left + 1f),
                0f,
                startC,
                endC,
                Shader.TileMode.CLAMP
            )
        } else {
            paint.shader = null
        }
    }

    private fun formatBatteryPercentLabel(
        pct: Int,
        isCharging: Boolean,
        bps: BatteryPercentStyleConfig,
        allowChargingBolt: Boolean
    ): String {
        val suffix = if (bps.showPercentSign) "%" else ""
        return if (allowChargingBolt && isCharging && bps.showChargingBolt) {
            "⚡$pct$suffix"
        } else {
            "$pct$suffix"
        }
    }

    private fun drawBatteryCluster(
        canvas: Canvas,
        rightEdge: Float,
        height: Float,
        density: Float,
        config: StatusBarConfig,
        sim: SimulationState,
        adaptiveFg: Int,
        fgPaint: Paint,
        mutedPaint: Paint,
        chargePhase: Float,
        suppressPercentText: Boolean = false
    ): Float {
        var cursorX = rightEdge
        val pct = sim.batteryLevel.coerceIn(0, 100)
        val baseColor = resolveBatteryFillColor(
            config = config,
            batteryPct = pct,
            isCharging = sim.isCharging,
            adaptiveFg = adaptiveFg,
            showBatteryTemperature = shouldUseThermalBatteryTint(config, sim),
            batteryTemperatureC = sim.batteryTemperatureC
        )

        val bps = config.batteryPercentStyle
        val pctScale = bps.sizeScale.coerceIn(0.70f, 1.50f)
        val pctOffsetXPx = dp(density, bps.offsetXDp.coerceIn(-16, 16).toFloat())
        val pctOffsetYPx = dp(density, bps.offsetYDp.coerceIn(-6, 6).toFloat())
        val pctColorMode = resolveEffectiveBatteryPercentColorMode(config)
        val pctHasCustomColor = pctColorMode != "adaptive"
        val pctTextColor = resolveEffectiveBatteryPercentColor(config, adaptiveFg, baseColor)

        val batFontScale = resolveFontScale(config, StatusBarFontSlot.BATTERY)
        val resolvedPctWeight = if (bps.fontWeight in 300..900) {
            bps.fontWeight
        } else {
            config.systemIcons.fontWeight
        }
        val statusTf = resolveStatusTypeface(config, resolvedPctWeight, StatusBarFontSlot.BATTERY)
        val outsideTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = pctTextColor
            textSize = dp(density, 12.5f * pctScale * batFontScale)
            typeface = statusTf
            letterSpacing = resolveFontSpacing(
                config,
                (-0.02f + bps.letterSpacingEm.coerceIn(-0.06f, 0.12f)).coerceIn(-0.08f, 0.18f),
                StatusBarFontSlot.BATTERY
            )
            textAlign = Paint.Align.RIGHT
        }

        val insideTextColor = if (pctHasCustomColor) {
            pctTextColor
        } else {
            if (sim.darkBackdrop) Color.parseColor("#090D16") else Color.WHITE
        }
        val insideTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = insideTextColor
            textSize = dp(density, 9.2f * pctScale.coerceIn(0.75f, 1.30f) * batFontScale.coerceIn(0.85f, 1.12f))
            typeface = statusTf
            letterSpacing = resolveFontSpacing(
                config,
                bps.letterSpacingEm.coerceIn(-0.06f, 0.12f),
                StatusBarFontSlot.BATTERY
            )
            textAlign = Paint.Align.CENTER
        }

        val bt = config.batteryTelemetry
        val showWatts = shouldShowChargingWattage(config, sim)
        val showTemp = shouldShowBatteryTemperature(config, sim)
        val wattLabel = if (showWatts) formatChargingWattage(sim.chargingWatts) else ""
        val tempLabel = if (showTemp) formatBatteryTemperature(sim.batteryTemperatureC, bt.temperatureUnit) else ""

        fun makeTelemetryPaint(colorInt: Int, sizeDp: Float, align: Paint.Align): Paint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = colorInt
                textSize = dp(density, sizeDp.coerceIn(7.0f, 15.0f) * batFontScale)
                typeface = resolveStatusTypeface(config, (config.systemIcons.fontWeight + 100).coerceAtMost(800), StatusBarFontSlot.BATTERY)
                letterSpacing = resolveFontSpacing(config, -0.02f, StatusBarFontSlot.BATTERY)
                textAlign = align
            }

        val wattPaint = if (showWatts) makeTelemetryPaint(
            resolveChargingWattageColor(config, adaptiveFg),
            bt.wattageSizeDp,
            Paint.Align.RIGHT
        ) else null
        val tempPaint = if (showTemp) makeTelemetryPaint(
            resolveBatteryTemperatureColor(config, sim, adaptiveFg),
            bt.temperatureSizeDp,
            Paint.Align.RIGHT
        ) else null

        fun drawRightInlineTelemetry(label: String, paint: Paint, offXDp: Int, offYDp: Int) {
            val tw = paint.measureText(label)
            canvas.drawText(
                label,
                cursorX + dp(density, offXDp.toFloat()),
                centeredBaselineY(height / 2f + dp(density, offYDp.toFloat()), paint),
                paint
            )
            cursorX -= (tw + dp(density, 4f))
        }

        // Telemetry positioned to the right of the battery (drawn right-to-left so farther-right item draws first)
        val tempRight = showTemp && bt.temperaturePosition == "right_of_battery" && tempPaint != null
        val wattRight = showWatts && bt.wattagePosition == "right_of_battery" && wattPaint != null
        if (bt.telemetryOrder == "temp_near_battery") {
            if (wattRight) drawRightInlineTelemetry(wattLabel, wattPaint!!, bt.wattageOffsetXDp, bt.wattageOffsetYDp)
            if (tempRight) drawRightInlineTelemetry(tempLabel, tempPaint!!, bt.temperatureOffsetXDp, bt.temperatureOffsetYDp)
        } else {
            if (tempRight) drawRightInlineTelemetry(tempLabel, tempPaint!!, bt.temperatureOffsetXDp, bt.temperatureOffsetYDp)
            if (wattRight) drawRightInlineTelemetry(wattLabel, wattPaint!!, bt.wattageOffsetXDp, bt.wattageOffsetYDp)
        }

        if (!suppressPercentText && config.batteryPercentMode == "outside_right" && config.batteryStyle != "text_only") {
            val label = formatBatteryPercentLabel(pct, sim.isCharging, bps, allowChargingBolt = false)
            val tw = outsideTextPaint.measureText(label)
            val drawRight = cursorX + pctOffsetXPx
            val drawY = centeredBaselineY(height / 2f + pctOffsetYPx, outsideTextPaint)
            applyBatteryPercentGradient(outsideTextPaint, config, drawRight - tw, drawRight)
            canvas.drawText(label, drawRight, drawY, outsideTextPaint)
            outsideTextPaint.shader = null
            cursorX -= (tw + dp(density, 4.5f))
        }

        val batWScale = config.iconGeometry.battery.widthScale.coerceIn(0.6f, 1.5f)
        val batHScale = config.iconGeometry.battery.heightScale.coerceIn(0.6f, 1.5f)
        val batStrokeScale = config.iconGeometry.battery.strokeScale.coerceIn(0.5f, 2f)

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = baseColor
            style = Paint.Style.FILL
            if (config.batteryNeonGlow.enabled) {
                val glowColor = if (config.batteryNeonGlow.colorMode == "custom") {
                    safeColor(config.batteryNeonGlow.customColor, baseColor)
                } else {
                    baseColor
                }
                setShadowLayer(dp(density, config.batteryNeonGlow.intensity.toFloat()), 0f, 0f, glowColor)
            } else if (config.batteryDropShadowIntensity > 0) {
                val s = config.batteryDropShadowIntensity / 100f
                setShadowLayer(
                    dp(density, 1.2f + s * 4.5f),
                    0f,
                    dp(density, 0.8f + s * 1.8f),
                    Color.argb((70 + (115 * s)).toInt().coerceIn(0, 255), 2, 6, 23)
                )
            }
        }

        val applyGradient = { left: Float, top: Float, right: Float, bottom: Float, paint: Paint ->
            if (config.batteryFillStyle == "gradient") {
                val hsv = FloatArray(3)
                Color.colorToHSV(baseColor, hsv)
                val cStart = Color.HSVToColor(floatArrayOf((hsv[0] + 10f) % 360f, hsv[1] * 0.9f, (hsv[2] * 1.12f).coerceAtMost(1f)))
                val cEnd = Color.HSVToColor(floatArrayOf((hsv[0] + 350f) % 360f, hsv[1], (hsv[2] * 0.84f).coerceAtLeast(0.18f)))
                paint.shader = LinearGradient(left, top, right, bottom, cStart, cEnd, Shader.TileMode.CLAMP)
            }
        }

        val customBat = if (config.customIconPack.useCustomBattery) {
            when {
                sim.isCharging && config.customIconPack.batteryCharging != null -> config.customIconPack.batteryCharging
                pct <= 15 && config.customIconPack.batteryLow != null -> config.customIconPack.batteryLow
                else -> config.customIconPack.batteryDefault
            }
        } else null

        val batBodyRight = cursorX
        var batLeft = cursorX

        if (customBat != null && customBat.paths.isNotEmpty()) {
            val w = dp(density, 22f) * batWScale
            val h = dp(density, 16f) * batHScale
            batLeft = cursorX - w
            val top = (height - h) / 2f
            drawImportedIcon(canvas, customBat, batLeft, top, w, h, fillPaint, config.customIconPack.tintMode)
        } else {
            when (config.batteryStyle) {
                "text_only" -> {
                    val label = formatBatteryPercentLabel(pct, sim.isCharging, bps, allowChargingBolt = true)
                    val textOnlyColor = if (pctColorMode == "adaptive" && !bps.isDefault()) {
                        adaptiveFg
                    } else if (pctHasCustomColor) {
                        pctTextColor
                    } else {
                        baseColor
                    }
                    val p = Paint(outsideTextPaint).apply {
                        color = textOnlyColor
                        textSize = dp(density, 12.8f * pctScale * batFontScale) * batHScale
                        textScaleX = batWScale
                        isFakeBoldText = bps.fontWeight == 0 && batStrokeScale >= 1.2f
                        if (config.batteryNeonGlow.enabled) {
                            val glowColor = if (config.batteryNeonGlow.colorMode == "custom") {
                                safeColor(config.batteryNeonGlow.customColor, textOnlyColor)
                            } else textOnlyColor
                            setShadowLayer(dp(density, config.batteryNeonGlow.intensity.toFloat()), 0f, 0f, glowColor)
                        }
                    }
                    val tw = p.measureText(label)
                    batLeft = cursorX - tw
                    val drawRight = cursorX + pctOffsetXPx
                    val drawY = centeredBaselineY(height / 2f + pctOffsetYPx, p)
                    applyBatteryPercentGradient(p, config, drawRight - tw, drawRight)
                    canvas.drawText(label, drawRight, drawY, p)
                }

                "dotted_ring" -> {
                    val ringSize = dp(density, 18f) * max(batWScale, batHScale)
                    batLeft = cursorX - ringSize
                    val cx = batLeft + ringSize / 2f
                    val cy = height / 2f
                    val orbitR = dp(density, 7f) * min(batWScale, batHScale)
                    val dotR = dp(density, 1.05f) * batStrokeScale
                    val activeDots = ((pct / 100f) * 12f).roundToInt()
                    applyGradient(batLeft, cy - orbitR, cursorX, cy + orbitR, fillPaint)
                    for (i in 0 until 12) {
                        val angle = Math.toRadians((i * 30.0) - 90.0)
                        val dx = cx + (orbitR * cos(angle)).toFloat()
                        val dy = cy + (orbitR * sin(angle)).toFloat()
                        canvas.drawCircle(dx, dy, dotR, if (i < activeDots) fillPaint else mutedPaint)
                    }
                    drawRingChargeAnim(canvas, cx, cy, orbitR, dotR, density, config, sim, fillPaint, chargePhase)
                }

                "circular_ring", "dash_gauge" -> {
                    val rw = dp(density, 17f) * batWScale
                    val rh = dp(density, 17f) * batHScale
                    batLeft = cursorX - rw
                    val cx = batLeft + rw / 2f
                    val cy = height / 2f
                    val rx = rw / 2f - dp(density, 2f)
                    val ry = rh / 2f - dp(density, 2f)
                    val sw = dp(density, 2.2f) * batStrokeScale
                    val ringMuted = Paint(mutedPaint).apply {
                        style = Paint.Style.STROKE
                        strokeWidth = sw
                        strokeCap = Paint.Cap.ROUND
                    }
                    val ringActive = Paint(fillPaint).apply {
                        style = Paint.Style.STROKE
                        strokeWidth = sw
                        strokeCap = Paint.Cap.ROUND
                    }
                    applyGradient(cx - rx, cy - ry, cx + rx, cy + ry, ringActive)
                    val startAngle = if (config.batteryStyle == "dash_gauge") 150f else -90f
                    val maxSweep = if (config.batteryStyle == "dash_gauge") 240f else 360f
                    canvas.drawArc(cx - rx, cy - ry, cx + rx, cy + ry, startAngle, maxSweep, false, ringMuted)
                    canvas.drawArc(cx - rx, cy - ry, cx + rx, cy + ry, startAngle, maxSweep * (pct / 100f), false, ringActive)
                    if (sim.isCharging) {
                        when (config.batteryChargingAnimation) {
                            "energy_sweep" -> {
                                val shimmer = Paint(ringActive).apply { color = Color.argb(195, 255, 255, 255); shader = null }
                                canvas.drawArc(cx - rx, cy - ry, cx + rx, cy + ry, startAngle + chargePhase * 360f, 44f, false, shimmer)
                            }
                            "fill_wave" -> {
                                val waveAlpha = (70 + 150 * sin(chargePhase * PI)).toInt().coerceIn(0, 255)
                                val wave = Paint(ringActive).apply { alpha = waveAlpha }
                                canvas.drawArc(cx - rx, cy - ry, cx + rx, cy + ry, startAngle, maxSweep, false, wave)
                            }
                        }
                    }
                    if (!suppressPercentText && config.batteryPercentMode == "inside") {
                        val centerTxt = Paint(insideTextPaint).apply {
                            color = if (pctHasCustomColor) pctTextColor else adaptiveFg
                            textSize = dp(density, 6.8f * pctScale.coerceIn(0.75f, 1.30f))
                        }
                        val label = "$pct"
                        val tw = centerTxt.measureText(label)
                        val drawCx = cx + pctOffsetXPx
                        applyBatteryPercentGradient(centerTxt, config, drawCx - tw / 2f, drawCx + tw / 2f)
                        canvas.drawText(label, drawCx, cy + dp(density, 2.3f) + pctOffsetYPx, centerTxt)
                    }
                }

                "minimal_bar" -> {
                    val bw = dp(density, 25f) * batWScale
                    val bh = dp(density, 5.2f) * batHScale * batStrokeScale
                    batLeft = cursorX - bw
                    val top = (height - bh) / 2f
                    val rad = bh / 2f
                    applyGradient(batLeft, top, cursorX, top + bh, fillPaint)
                    canvas.drawRoundRect(batLeft, top, cursorX, top + bh, rad, rad, mutedPaint)
                    val fillRight = batLeft + bw * (pct / 100f)
                    canvas.drawRoundRect(batLeft, top, fillRight, top + bh, rad, rad, fillPaint)
                    if (sim.isCharging && (config.batteryChargingAnimation == "energy_sweep" || config.batteryChargingAnimation == "fill_wave")) {
                        val sx = batLeft + bw * chargePhase
                        val beam = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            shader = LinearGradient(sx - dp(density, 6f), top, sx + dp(density, 6f), top,
                                Color.TRANSPARENT, Color.argb(165, 255, 255, 255), Shader.TileMode.CLAMP)
                        }
                        canvas.drawRoundRect(batLeft, top, fillRight, top + bh, rad, rad, beam)
                    }
                }

                "vertical_classic" -> {
                    val vw = dp(density, 10.5f) * batWScale
                    val vh = dp(density, 14.5f) * batHScale
                    batLeft = cursorX - vw
                    val top = (height - vh) / 2f + dp(density, 1f)
                    val nubW = vw * 0.45f
                    val nubH = dp(density, 1.8f)
                    canvas.drawRoundRect(batLeft + (vw - nubW) / 2f, top - nubH, batLeft + (vw + nubW) / 2f, top, dp(density, 0.8f), dp(density, 0.8f), mutedPaint)
                    val rect = RectF(batLeft, top, cursorX, top + vh)
                    val rad = dp(density, 2.2f) * (config.cornerRadius / 100f)
                    applyGradient(batLeft, top, cursorX, top + vh, fillPaint)
                    canvas.drawRoundRect(rect, rad, rad, mutedPaint)
                    val fillTop = rect.bottom - vh * (pct / 100f)
                    canvas.save()
                    val clip = Path().apply { addRoundRect(rect, rad, rad, Path.Direction.CW) }
                    canvas.clipPath(clip)
                    canvas.drawRect(batLeft, fillTop, cursorX, rect.bottom, fillPaint)
                    if (sim.isCharging && (config.batteryChargingAnimation == "energy_sweep" || config.batteryChargingAnimation == "fill_wave")) {
                        val sy = rect.bottom - vh * chargePhase
                        val beam = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            shader = LinearGradient(batLeft, sy + dp(density, 4f), batLeft, sy - dp(density, 4f),
                                Color.TRANSPARENT, Color.argb(160, 255, 255, 255), Shader.TileMode.CLAMP)
                        }
                        canvas.drawRect(batLeft, fillTop, cursorX, rect.bottom, beam)
                    }
                    canvas.restore()
                }

                "velo_capsule" -> {
                    val iconW = dp(density, 13.5f) * batWScale
                    val iconH = dp(density, 15.5f) * batHScale
                    batLeft = cursorX - iconW
                    val top = (height - iconH) / 2f
                    val bodyPath = BuiltInIconPacks.cachedPath(BuiltInIconPacks.VELO_BATTERY_BODY_PATH)
                    val capPath = BuiltInIconPacks.cachedPath(BuiltInIconPacks.VELO_BATTERY_CAP_PATH)
                    val boltPath = BuiltInIconPacks.cachedPath(BuiltInIconPacks.VELO_BATTERY_BOLT_PATH)
                    if (bodyPath != null) {
                        val sx = iconW / 24f
                        val sy = iconH / 24f
                        canvas.save()
                        canvas.translate(batLeft, top)
                        canvas.scale(sx, sy)
                        val innerMuted = Paint(mutedPaint).apply {
                            style = Paint.Style.FILL
                            alpha = (Color.alpha(mutedPaint.color) * 0.72f).roundToInt().coerceIn(22, 90)
                        }
                        canvas.drawPath(bodyPath, innerMuted)
                        val bodyTop = 5.25f
                        val bodyBottom = 20.50f
                        val bodySpan = bodyBottom - bodyTop
                        val fillTop = bodyBottom - bodySpan * (pct / 100f)
                        val levelFillPaint = Paint(fillPaint).apply {
                            style = Paint.Style.FILL
                        }
                        applyGradient(5.5f, bodyTop, 18.5f, bodyBottom, levelFillPaint)
                        canvas.save()
                        canvas.clipPath(bodyPath)
                        canvas.drawRect(4.5f, fillTop, 19.5f, bodyBottom + 0.5f, levelFillPaint)
                        if (sim.isCharging && (config.batteryChargingAnimation == "energy_sweep" || config.batteryChargingAnimation == "fill_wave")) {
                            val syWave = bodyBottom - bodySpan * chargePhase
                            val beam = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                shader = LinearGradient(
                                    5.5f, syWave + 4.5f, 5.5f, syWave - 4.5f,
                                    Color.TRANSPARENT, Color.argb(170, 255, 255, 255), Shader.TileMode.CLAMP
                                )
                            }
                            canvas.drawRect(4.5f, fillTop, 19.5f, bodyBottom + 0.5f, beam)
                        }
                        canvas.restore()
                        val outlinePaint = Paint(fgPaint).apply {
                            color = if (config.batteryColorRules.enabled || sim.isCharging || pct <= 15) baseColor else adaptiveFg
                            style = Paint.Style.STROKE
                            strokeWidth = 2.75f * batStrokeScale
                            strokeCap = Paint.Cap.ROUND
                            strokeJoin = Paint.Join.ROUND
                        }
                        canvas.drawPath(bodyPath, outlinePaint)
                        if (capPath != null) {
                            canvas.drawPath(capPath, outlinePaint)
                        }
                        if (sim.isCharging && boltPath != null) {
                            val pulseAlpha = if (config.batteryChargingAnimation == "pulse_bolt") {
                                (175 + 80 * sin(chargePhase * 2.0 * PI)).toInt().coerceIn(0, 255)
                            } else 245
                            val boltPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                color = if (pct >= 45) insideTextColor else adaptiveFg
                                style = Paint.Style.STROKE
                                strokeWidth = 2.30f * batStrokeScale
                                strokeCap = Paint.Cap.ROUND
                                strokeJoin = Paint.Join.ROUND
                                alpha = pulseAlpha
                            }
                            canvas.drawPath(boltPath, boltPaint)
                        }
                        canvas.restore()
                    }
                    if (!suppressPercentText && config.batteryPercentMode == "inside" && !sim.isCharging) {
                        val miniTxt = Paint(insideTextPaint).apply {
                            color = if (pctHasCustomColor) pctTextColor else if (pct >= 55) insideTextColor else adaptiveFg
                            textSize = dp(density, 6.4f)
                        }
                        canvas.drawText("$pct", batLeft + iconW / 2f, centeredBaselineY(height / 2f + dp(density, 0.8f), miniTxt), miniTxt)
                    }
                }

                "sanguine_droplet" -> {
                    val iconW = dp(density, 14f) * batWScale
                    val iconH = dp(density, 16f) * batHScale
                    batLeft = cursorX - iconW
                    val top = (height - iconH) / 2f
                    val bodyPath = BuiltInIconPacks.cachedPath(BuiltInIconPacks.SANGUINE_BATTERY_BODY_PATH)
                    val boltPath = BuiltInIconPacks.cachedPath(BuiltInIconPacks.SANGUINE_BATTERY_BOLT_PATH)
                    if (bodyPath != null) {
                        val sx = iconW / 24f
                        val sy = iconH / 24f
                        canvas.save()
                        canvas.translate(batLeft, top)
                        canvas.scale(sx, sy)
                        val sanguineAccent = resolveSanguineAccent(config, pct, sim.isCharging, baseColor)
                        val innerMuted = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            style = Paint.Style.FILL
                            color = Color.argb((Color.alpha(mutedPaint.color) * 0.55f).roundToInt().coerceIn(16, 70), Color.red(COLOR_BLOOD_GRIM), Color.green(COLOR_BLOOD_GRIM), Color.blue(COLOR_BLOOD_GRIM))
                        }
                        canvas.drawPath(bodyPath, innerMuted)
                        val bodyTop = 1.5f
                        val bodyBottom = 22.2f
                        val bodySpan = bodyBottom - bodyTop
                        val fillTop = bodyBottom - bodySpan * (pct / 100f)
                        val levelFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            style = Paint.Style.FILL
                            color = sanguineAccent
                            if (config.batteryFillStyle == "gradient") {
                                shader = LinearGradient(
                                    12f, bodyTop, 12f, bodyBottom,
                                    sanguineAccent, sanguineDeep(sanguineAccent), Shader.TileMode.CLAMP
                                )
                            }
                        }
                        canvas.save()
                        canvas.clipPath(bodyPath)
                        canvas.drawRect(4f, fillTop, 20f, bodyBottom + 1f, levelFillPaint)
                        if (sim.isCharging && (config.batteryChargingAnimation == "energy_sweep" || config.batteryChargingAnimation == "fill_wave")) {
                            val syWave = bodyBottom - bodySpan * chargePhase
                            val beam = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                shader = LinearGradient(
                                    12f, syWave + 4.5f, 12f, syWave - 4.5f,
                                    Color.TRANSPARENT, Color.argb(170, 255, 255, 255), Shader.TileMode.CLAMP
                                )
                            }
                            canvas.drawRect(4f, fillTop, 20f, bodyBottom + 1f, beam)
                        }
                        canvas.restore()
                        val outlinePaint = Paint(fgPaint).apply {
                            color = sanguineAccent
                            style = Paint.Style.STROKE
                            strokeWidth = 1.9f * batStrokeScale
                            strokeJoin = Paint.Join.MITER
                        }
                        canvas.drawPath(bodyPath, outlinePaint)
                        if (sim.isCharging && boltPath != null) {
                            val pulseAlpha = if (config.batteryChargingAnimation == "pulse_bolt") {
                                (175 + 80 * sin(chargePhase * 2.0 * PI)).toInt().coerceIn(0, 255)
                            } else 245
                            val boltPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                color = if (pct >= 45) insideTextColor else adaptiveFg
                                style = Paint.Style.FILL
                                alpha = pulseAlpha
                            }
                            canvas.drawPath(boltPath, boltPaint)
                        }
                        canvas.restore()
                    }
                    if (!suppressPercentText && config.batteryPercentMode == "inside" && !sim.isCharging) {
                        val miniTxt = Paint(insideTextPaint).apply {
                            color = if (pctHasCustomColor) pctTextColor else if (pct >= 55) insideTextColor else adaptiveFg
                            textSize = dp(density, 5.6f)
                        }
                        canvas.drawText("$pct", batLeft + iconW / 2f, centeredBaselineY(height / 2f + dp(density, 0.6f), miniTxt), miniTxt)
                    }
                }

                "sanguine_leviathan" -> {
                    val iconW = dp(density, 15f) * batWScale
                    val iconH = dp(density, 17f) * batHScale
                    batLeft = cursorX - iconW
                    val top = (height - iconH) / 2f
                    val sigilPath = BuiltInIconPacks.cachedPath(BuiltInIconPacks.SANGUINE_LEVIATHAN_PATH)
                    if (sigilPath != null) {
                        val sx = iconW / 24f
                        val sy = iconH / 24f
                        canvas.save()
                        canvas.translate(batLeft, top)
                        canvas.scale(sx, sy)
                        val sanguineAccent = resolveSanguineAccent(config, pct, sim.isCharging, baseColor)
                        val innerMuted = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            style = Paint.Style.FILL
                            color = Color.argb((Color.alpha(mutedPaint.color) * 0.55f).roundToInt().coerceIn(16, 70), Color.red(COLOR_BLOOD_GRIM), Color.green(COLOR_BLOOD_GRIM), Color.blue(COLOR_BLOOD_GRIM))
                        }
                        canvas.drawPath(sigilPath, innerMuted)
                        // Ember gauge: the sigil IS the battery — fill rises from the
                        // lemniscate up through the staff and bars. bodyTop/bodyBottom
                        // are the sigil's drawn extent in 24-unit path space.
                        val bodyTop = 2.9f
                        val bodyBottom = 20.7f
                        val bodySpan = bodyBottom - bodyTop
                        val fillTop = bodyBottom - bodySpan * (pct / 100f)
                        val levelFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            style = Paint.Style.FILL
                            color = sanguineAccent
                            if (config.batteryFillStyle == "gradient") {
                                shader = LinearGradient(
                                    12f, bodyTop, 12f, bodyBottom,
                                    sanguineAccent, sanguineDeep(sanguineAccent), Shader.TileMode.CLAMP
                                )
                            }
                        }
                        canvas.save()
                        canvas.clipPath(sigilPath)
                        canvas.drawRect(4f, fillTop, 20f, bodyBottom + 1f, levelFillPaint)
                        // Glowing ember surface at the fill line — makes the charge
                        // level readable at a glance on the thin-stroke sigil
                        canvas.drawRect(
                            4f, fillTop - 0.4f, 20f, fillTop + 0.4f,
                            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                color = COLOR_BLOOD_BRIGHT
                                alpha = 165
                            }
                        )
                        if (sim.isCharging && (config.batteryChargingAnimation == "energy_sweep" || config.batteryChargingAnimation == "fill_wave")) {
                            val syWave = bodyBottom - bodySpan * chargePhase
                            val beam = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                shader = LinearGradient(
                                    12f, syWave + 4.5f, 12f, syWave - 4.5f,
                                    Color.TRANSPARENT, Color.argb(170, 255, 255, 255), Shader.TileMode.CLAMP
                                )
                            }
                            canvas.drawRect(4f, fillTop, 20f, bodyBottom + 1f, beam)
                        }
                        canvas.restore()
                        val outlinePaint = Paint(fgPaint).apply {
                            // Grim silhouette: defines the sigil without masking the
                            // level fill — a bright outline over these thin strokes
                            // would paint the whole glyph and read as "always full"
                            color = Color.argb(150, Color.red(COLOR_BLOOD_GRIM), Color.green(COLOR_BLOOD_GRIM), Color.blue(COLOR_BLOOD_GRIM))
                            style = Paint.Style.STROKE
                            strokeWidth = 1.3f * batStrokeScale
                            strokeJoin = Paint.Join.MITER
                        }
                        canvas.drawPath(sigilPath, outlinePaint)
                        canvas.restore()
                    }
                    if (!suppressPercentText && config.batteryPercentMode == "inside" && !sim.isCharging) {
                        val miniTxt = Paint(insideTextPaint).apply {
                            color = if (pctHasCustomColor) pctTextColor else if (pct >= 55) insideTextColor else adaptiveFg
                            textSize = dp(density, 5.6f)
                        }
                        canvas.drawText("$pct", batLeft + iconW / 2f, centeredBaselineY(height / 2f + dp(density, 0.6f), miniTxt), miniTxt)
                    }
                }

                "plush_capsule" -> {
                    val iconW = dp(density, 13.5f) * batWScale
                    val iconH = dp(density, 15.5f) * batHScale
                    batLeft = cursorX - iconW
                    val top = (height - iconH) / 2f
                    val shellPath = BuiltInIconPacks.cachedPath(BuiltInIconPacks.PLUSH_BATTERY_SHELL_PATH, evenOdd = true)
                    val innerPath = BuiltInIconPacks.cachedPath(BuiltInIconPacks.PLUSH_BATTERY_INNER_PATH)
                    val capPath = BuiltInIconPacks.cachedPath(BuiltInIconPacks.PLUSH_BATTERY_CAP_PATH)
                    val boltPath = BuiltInIconPacks.cachedPath(BuiltInIconPacks.VELO_BATTERY_BOLT_PATH)
                    if (shellPath != null && innerPath != null) {
                        canvas.save()
                        canvas.translate(batLeft, top)
                        canvas.scale(iconW / 24f, iconH / 24f)
                        val innerMuted = Paint(mutedPaint).apply {
                            style = Paint.Style.FILL
                            alpha = (Color.alpha(mutedPaint.color) * 0.95f).roundToInt().coerceIn(36, 115)
                        }
                        canvas.drawPath(innerPath, innerMuted)
                        val bodyTop = 6.00f
                        val bodyBottom = 19.60f
                        val bodySpan = bodyBottom - bodyTop
                        val fillTop = bodyBottom - bodySpan * (pct / 100f)
                        val levelFillPaint = Paint(fillPaint).apply {
                            style = Paint.Style.FILL
                            alpha = 215
                        }
                        applyGradient(6.90f, bodyTop, 17.10f, bodyBottom, levelFillPaint)
                        canvas.save()
                        canvas.clipPath(innerPath)
                        canvas.drawRect(6.0f, fillTop, 18.0f, bodyBottom + 0.5f, levelFillPaint)
                        if (sim.isCharging && (config.batteryChargingAnimation == "energy_sweep" || config.batteryChargingAnimation == "fill_wave")) {
                            val syWave = bodyBottom - bodySpan * chargePhase
                            val beam = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                shader = LinearGradient(
                                    6.90f, syWave + 4.5f, 6.90f, syWave - 4.5f,
                                    Color.TRANSPARENT, Color.argb(175, 255, 255, 255), Shader.TileMode.CLAMP
                                )
                            }
                            canvas.drawRect(6.0f, fillTop, 18.0f, bodyBottom + 0.5f, beam)
                        }
                        canvas.restore()
                        val shellPaint = Paint(fgPaint).apply {
                            color = if (config.batteryColorRules.enabled || sim.isCharging || pct <= 15) baseColor else adaptiveFg
                            style = Paint.Style.FILL
                        }
                        canvas.drawPath(shellPath, shellPaint)
                        if (capPath != null) canvas.drawPath(capPath, shellPaint)
                        if (sim.isCharging && boltPath != null) {
                            val pulseAlpha = if (config.batteryChargingAnimation == "pulse_bolt") {
                                (175 + 80 * sin(chargePhase * 2.0 * PI)).toInt().coerceIn(0, 255)
                            } else 245
                            val boltPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                color = if (pct >= 45) insideTextColor else adaptiveFg
                                style = Paint.Style.STROKE
                                strokeWidth = 2.15f * batStrokeScale
                                strokeCap = Paint.Cap.ROUND
                                strokeJoin = Paint.Join.ROUND
                                alpha = pulseAlpha
                            }
                            canvas.drawPath(boltPath, boltPaint)
                        }
                        canvas.restore()
                    }
                    if (!suppressPercentText && config.batteryPercentMode == "inside" && !sim.isCharging) {
                        val miniTxt = Paint(insideTextPaint).apply {
                            color = if (pctHasCustomColor) pctTextColor else if (pct >= 55) insideTextColor else adaptiveFg
                            textSize = dp(density, 6.2f)
                        }
                        canvas.drawText("$pct", batLeft + iconW / 2f, centeredBaselineY(height / 2f + dp(density, 0.7f), miniTxt), miniTxt)
                    }
                }

                "halo_capsule" -> {
                    val iconW = dp(density, 13.5f) * batWScale
                    val iconH = dp(density, 15.5f) * batHScale
                    batLeft = cursorX - iconW
                    val top = (height - iconH) / 2f
                    val bodyPath = BuiltInIconPacks.cachedPath(BuiltInIconPacks.HALO_BATTERY_BODY_PATH)
                    val capPath = BuiltInIconPacks.cachedPath(BuiltInIconPacks.HALO_BATTERY_CAP_PATH)
                    val innerPath = BuiltInIconPacks.cachedPath(BuiltInIconPacks.HALO_BATTERY_INNER_PATH)
                    val boltPath = BuiltInIconPacks.cachedPath(BuiltInIconPacks.VELO_BATTERY_BOLT_PATH)
                    if (bodyPath != null && innerPath != null) {
                        canvas.save()
                        canvas.translate(batLeft, top)
                        canvas.scale(iconW / 24f, iconH / 24f)
                        val bodyTop = 7.4f
                        val bodyBottom = 19.0f
                        val bodySpan = bodyBottom - bodyTop
                        val fillTop = bodyBottom - bodySpan * (pct / 100f)
                        val levelFillPaint = Paint(fillPaint).apply {
                            style = Paint.Style.FILL
                            alpha = if (config.batteryColorRules.enabled || sim.isCharging || pct <= 15) 220 else 155
                        }
                        applyGradient(8.2f, bodyTop, 15.8f, bodyBottom, levelFillPaint)
                        canvas.save()
                        canvas.clipPath(innerPath)
                        canvas.drawRect(7.5f, fillTop, 16.5f, bodyBottom + 0.5f, levelFillPaint)
                        if (sim.isCharging && (config.batteryChargingAnimation == "energy_sweep" || config.batteryChargingAnimation == "fill_wave")) {
                            val syWave = bodyBottom - bodySpan * chargePhase
                            val beam = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                shader = LinearGradient(
                                    8.2f, syWave + 4.0f, 8.2f, syWave - 4.0f,
                                    Color.TRANSPARENT, Color.argb(175, 255, 255, 255), Shader.TileMode.CLAMP
                                )
                            }
                            canvas.drawRect(7.5f, fillTop, 16.5f, bodyBottom + 0.5f, beam)
                        }
                        canvas.restore()
                        val outlinePaint = Paint(fgPaint).apply {
                            color = if (config.batteryColorRules.enabled || sim.isCharging || pct <= 15) baseColor else adaptiveFg
                            style = Paint.Style.STROKE
                            strokeWidth = 1.95f * batStrokeScale
                            strokeCap = Paint.Cap.ROUND
                            strokeJoin = Paint.Join.ROUND
                        }
                        canvas.drawPath(bodyPath, outlinePaint)
                        if (capPath != null) {
                            val capPaint = Paint(outlinePaint).apply {
                                alpha = (outlinePaint.alpha * 0.45f).roundToInt().coerceIn(60, 140)
                            }
                            canvas.drawPath(capPath, capPaint)
                        }
                        if (sim.isCharging && boltPath != null) {
                            val pulseAlpha = if (config.batteryChargingAnimation == "pulse_bolt") {
                                (175 + 80 * sin(chargePhase * 2.0 * PI)).toInt().coerceIn(0, 255)
                            } else 245
                            val boltPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                color = if (pct >= 45) insideTextColor else adaptiveFg
                                style = Paint.Style.STROKE
                                strokeWidth = 1.95f * batStrokeScale
                                strokeCap = Paint.Cap.ROUND
                                strokeJoin = Paint.Join.ROUND
                                alpha = pulseAlpha
                            }
                            canvas.drawPath(boltPath, boltPaint)
                        }
                        canvas.restore()
                    }
                    if (!suppressPercentText && config.batteryPercentMode == "inside" && !sim.isCharging) {
                        val miniTxt = Paint(insideTextPaint).apply {
                            color = if (pctHasCustomColor) pctTextColor else if (pct >= 55) insideTextColor else adaptiveFg
                            textSize = dp(density, 6.2f)
                        }
                        canvas.drawText("$pct", batLeft + iconW / 2f, centeredBaselineY(height / 2f + dp(density, 0.8f), miniTxt), miniTxt)
                    }
                }

                "slate_pill" -> {
                    val iconW = dp(density, 21.5f) * batWScale
                    val iconH = dp(density, 13.5f) * batHScale
                    batLeft = cursorX - iconW
                    val top = (height - iconH) / 2f
                    val bodyPath = BuiltInIconPacks.cachedPath(BuiltInIconPacks.SLATE_BATTERY_BODY_PATH)
                    val capPath = BuiltInIconPacks.cachedPath(BuiltInIconPacks.SLATE_BATTERY_CAP_PATH)
                    val boltPath = BuiltInIconPacks.cachedPath(BuiltInIconPacks.SLATE_BATTERY_BOLT_PATH)
                    if (bodyPath != null) {
                        canvas.save()
                        canvas.translate(batLeft, top)
                        canvas.scale(iconW / 24f, iconH / 16f)
                        canvas.translate(0f, -4f)
                        val bodyCol = if (config.batteryColorRules.enabled || sim.isCharging || pct <= 15) baseColor else adaptiveFg
                        val cr = Color.red(bodyCol)
                        val cg = Color.green(bodyCol)
                        val cb = Color.blue(bodyCol)
                        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            style = Paint.Style.FILL
                            shader = LinearGradient(
                                10f, 4.80f, 10f, 19.20f,
                                Color.argb(92, cr, cg, cb),
                                Color.argb(36, cr, cg, cb),
                                Shader.TileMode.CLAMP
                            )
                        }
                        canvas.drawPath(bodyPath, trackPaint)
                        val bodyLeft = 1.90f
                        val bodyRight = 18.30f
                        val fillRight = bodyLeft + (bodyRight - bodyLeft) * (pct / 100f)
                        val gradFillPaint = Paint(fillPaint).apply {
                            style = Paint.Style.FILL
                            if (config.batteryFillStyle != "gradient") {
                                shader = LinearGradient(
                                    10f, 4.80f, 10f, 19.20f,
                                    Color.argb(255, cr, cg, cb),
                                    Color.argb(115, cr, cg, cb),
                                    Shader.TileMode.CLAMP
                                )
                            } else {
                                applyGradient(bodyLeft, 4.80f, bodyRight, 19.20f, this)
                            }
                        }
                        canvas.save()
                        canvas.clipPath(bodyPath)
                        canvas.drawRect(bodyLeft - 0.5f, 4.0f, fillRight, 20.0f, gradFillPaint)
                        if (sim.isCharging && (config.batteryChargingAnimation == "energy_sweep" || config.batteryChargingAnimation == "fill_wave")) {
                            val sxWave = bodyLeft + (bodyRight - bodyLeft) * chargePhase
                            val beam = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                shader = LinearGradient(
                                    sxWave - 4f, 12f, sxWave + 4f, 12f,
                                    Color.TRANSPARENT, Color.argb(170, 255, 255, 255), Shader.TileMode.CLAMP
                                )
                            }
                            canvas.drawRect(bodyLeft - 0.5f, 4.0f, fillRight, 20.0f, beam)
                        }
                        canvas.restore()
                        if (capPath != null) {
                            val capPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                style = Paint.Style.FILL
                                shader = LinearGradient(
                                    20.6f, 9.00f, 20.6f, 15.00f,
                                    Color.argb(230, cr, cg, cb),
                                    Color.argb(102, cr, cg, cb),
                                    Shader.TileMode.CLAMP
                                )
                            }
                            canvas.drawPath(capPath, capPaint)
                        }
                        if (sim.isCharging && boltPath != null) {
                            val pulseAlpha = if (config.batteryChargingAnimation == "pulse_bolt") {
                                (180 + 75 * sin(chargePhase * 2.0 * PI)).toInt().coerceIn(0, 255)
                            } else 245
                            val boltPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                color = if (pct >= 50) insideTextColor else adaptiveFg
                                style = Paint.Style.FILL
                                alpha = pulseAlpha
                            }
                            canvas.drawPath(boltPath, boltPaint)
                        }
                        canvas.restore()
                    }
                    if (!suppressPercentText && config.batteryPercentMode == "inside" && !sim.isCharging) {
                        val miniTxt = Paint(insideTextPaint).apply {
                            color = if (pctHasCustomColor) pctTextColor else if (pct >= 55) insideTextColor else adaptiveFg
                            textSize = dp(density, 7.2f)
                        }
                        canvas.drawText("$pct", batLeft + iconW * 0.43f, centeredBaselineY(height / 2f, miniTxt), miniTxt)
                    }
                }

                "pulse_pill" -> {
                    val iconW = dp(density, 21.5f) * batWScale
                    val iconH = dp(density, 13.5f) * batHScale
                    batLeft = cursorX - iconW
                    val top = (height - iconH) / 2f
                    val outlinePath = BuiltInIconPacks.cachedPath(BuiltInIconPacks.PULSE_BATTERY_OUTLINE_PATH)
                    val innerPath = BuiltInIconPacks.cachedPath(BuiltInIconPacks.PULSE_BATTERY_INNER_PATH)
                    val capPath = BuiltInIconPacks.cachedPath(BuiltInIconPacks.PULSE_BATTERY_CAP_PATH)
                    val boltPath = BuiltInIconPacks.cachedPath(BuiltInIconPacks.PULSE_BATTERY_BOLT_PATH)
                    if (outlinePath != null && innerPath != null) {
                        canvas.save()
                        canvas.translate(batLeft, top)
                        canvas.scale(iconW / 24f, iconH / 18f)
                        canvas.translate(0f, -3f)
                        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = adaptiveFg
                            alpha = 38
                            style = Paint.Style.FILL
                        }
                        canvas.drawPath(innerPath, trackPaint)
                        val innerLeft = 3.80f
                        val innerRight = 17.60f
                        val fillRight = innerLeft + (innerRight - innerLeft) * (pct / 100f)
                        val bodyFillPaint = Paint(fillPaint).apply {
                            style = Paint.Style.FILL
                            if (config.batteryFillStyle == "gradient") {
                                applyGradient(innerLeft, 6.00f, innerRight, 18.00f, this)
                            }
                        }
                        canvas.save()
                        canvas.clipPath(innerPath)
                        canvas.drawRect(innerLeft - 0.5f, 5.0f, fillRight, 19.0f, bodyFillPaint)
                        if (sim.isCharging && (config.batteryChargingAnimation == "energy_sweep" || config.batteryChargingAnimation == "fill_wave")) {
                            val sxWave = innerLeft + (innerRight - innerLeft) * chargePhase
                            val beam = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                shader = LinearGradient(
                                    sxWave - 4f, 12f, sxWave + 4f, 12f,
                                    Color.TRANSPARENT, Color.argb(170, 255, 255, 255), Shader.TileMode.CLAMP
                                )
                            }
                            canvas.drawRect(innerLeft - 0.5f, 5.0f, fillRight, 19.0f, beam)
                        }
                        canvas.restore()
                        val strokeCol = if (config.batteryColorRules.enabled || sim.isCharging || pct <= 15) baseColor else adaptiveFg
                        val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = strokeCol
                            style = Paint.Style.STROKE
                            strokeWidth = 2.35f * batStrokeScale
                            strokeCap = Paint.Cap.ROUND
                            strokeJoin = Paint.Join.ROUND
                        }
                        canvas.drawPath(outlinePath, outlinePaint)
                        if (capPath != null) {
                            canvas.drawPath(capPath, outlinePaint)
                        }
                        if (sim.isCharging && boltPath != null) {
                            val pulseAlpha = if (config.batteryChargingAnimation == "pulse_bolt") {
                                (180 + 75 * sin(chargePhase * 2.0 * PI)).toInt().coerceIn(0, 255)
                            } else 245
                            val boltPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                color = if (pct >= 50) insideTextColor else adaptiveFg
                                style = Paint.Style.STROKE
                                strokeWidth = 2.1f * batStrokeScale
                                strokeCap = Paint.Cap.ROUND
                                strokeJoin = Paint.Join.ROUND
                                alpha = pulseAlpha
                            }
                            canvas.drawPath(boltPath, boltPaint)
                        }
                        canvas.restore()
                    }
                    if (!suppressPercentText && config.batteryPercentMode == "inside" && !sim.isCharging) {
                        val miniTxt = Paint(insideTextPaint).apply {
                            color = if (pctHasCustomColor) pctTextColor else if (pct >= 55) insideTextColor else adaptiveFg
                            textSize = dp(density, 7.0f)
                        }
                        canvas.drawText("$pct", batLeft + iconW * 0.43f, centeredBaselineY(height / 2f, miniTxt), miniTxt)
                    }
                }

                "prism_pill" -> {
                    val iconW = dp(density, 22.5f) * batWScale
                    val iconH = dp(density, 13.5f) * batHScale
                    batLeft = cursorX - iconW
                    val top = (height - iconH) / 2f
                    val bodyPath = BuiltInIconPacks.cachedPath(BuiltInIconPacks.PRISM_BATTERY_BODY_PATH)
                    val innerPath = BuiltInIconPacks.cachedPath(BuiltInIconPacks.PRISM_BATTERY_INNER_PATH)
                    val capPath = BuiltInIconPacks.cachedPath(BuiltInIconPacks.PRISM_BATTERY_CAP_PATH)
                    if (bodyPath != null && innerPath != null) {
                        canvas.save()
                        canvas.translate(batLeft, top)
                        canvas.scale(iconW / 24f, iconH / 16.5f)
                        canvas.translate(0f, -3.75f)
                        val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = adaptiveFg
                            alpha = 52
                            style = Paint.Style.FILL
                        }
                        canvas.drawPath(bodyPath, glassPaint)
                        val innerLeft = 3.20f
                        val innerRight = 17.40f
                        val fillRight = innerLeft + (innerRight - innerLeft) * (pct / 100f)
                        val bodyFillPaint = Paint(fillPaint).apply {
                            style = Paint.Style.FILL
                            if (config.batteryFillStyle == "gradient") {
                                applyGradient(innerLeft, 6.60f, innerRight, 17.40f, this)
                            }
                        }
                        canvas.save()
                        canvas.clipPath(innerPath)
                        canvas.drawRect(innerLeft - 0.5f, 5.5f, fillRight, 18.5f, bodyFillPaint)
                        if (sim.isCharging && (config.batteryChargingAnimation == "energy_sweep" || config.batteryChargingAnimation == "fill_wave")) {
                            val sxWave = innerLeft + (innerRight - innerLeft) * chargePhase
                            val beam = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                shader = LinearGradient(
                                    sxWave - 4f, 12f, sxWave + 4f, 12f,
                                    Color.TRANSPARENT, Color.argb(180, 255, 255, 255), Shader.TileMode.CLAMP
                                )
                            }
                            canvas.drawRect(innerLeft - 0.5f, 5.5f, fillRight, 18.5f, beam)
                        }
                        canvas.restore()
                        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = adaptiveFg
                            alpha = 185
                            style = Paint.Style.STROKE
                            strokeWidth = 1.45f * batStrokeScale
                        }
                        canvas.drawPath(bodyPath, rimPaint)
                        if (capPath != null) {
                            val capPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                color = if (pct >= 98) baseColor else adaptiveFg
                                alpha = if (pct >= 98) 255 else 190
                                style = Paint.Style.FILL
                            }
                            canvas.drawPath(capPath, capPaint)
                        }
                        canvas.restore()
                    }
                    if (!suppressPercentText && config.batteryPercentMode == "inside" && !sim.isCharging) {
                        val miniTxt = Paint(insideTextPaint).apply {
                            color = if (pctHasCustomColor) pctTextColor else if (pct >= 55) insideTextColor else adaptiveFg
                            textSize = dp(density, 7.2f)
                        }
                        canvas.drawText("$pct", batLeft + iconW * 0.43f, centeredBaselineY(height / 2f, miniTxt), miniTxt)
                    }
                }

                "glyph_pill" -> {
                    // Micro-dot matrix horizontal battery (6 cols x 3 rows + 2-dot right cap)
                    val iconW = dp(density, 22.5f) * batWScale
                    val iconH = dp(density, 12.5f) * batHScale
                    batLeft = cursorX - iconW
                    val top = (height - iconH) / 2f
                    val cols = 6
                    val rows = 3
                    val bodyW = iconW * 0.84f
                    val dotR = min(bodyW / (cols * 2.55f), iconH / (rows * 2.55f)) * batStrokeScale.coerceIn(0.8f, 1.25f)
                    val activeCols = ((pct / 100f) * cols).roundToInt().coerceIn(if (pct > 0) 1 else 0, cols)
                    val cellW = bodyW / cols
                    val cellH = iconH / rows
                    for (c in 0 until cols) {
                        val active = c < activeCols
                        val p = if (active) fillPaint else mutedPaint
                        for (r in 0 until rows) {
                            val cxDot = batLeft + cellW * (c + 0.5f)
                            val cyDot = top + cellH * (r + 0.5f)
                            canvas.drawCircle(cxDot, cyDot, dotR, p)
                        }
                    }
                    // 2-dot micro terminal on the right
                    val capX = batLeft + bodyW + dp(density, 2.0f) * batWScale
                    val capPaint = if (pct >= 95) fillPaint else mutedPaint
                    canvas.drawCircle(capX, height / 2f - cellH * 0.52f, dotR * 0.88f, capPaint)
                    canvas.drawCircle(capX, height / 2f + cellH * 0.52f, dotR * 0.88f, capPaint)
                    if (sim.isCharging && (config.batteryChargingAnimation == "energy_sweep" || config.batteryChargingAnimation == "fill_wave")) {
                        val pulseCol = ((chargePhase * cols).toInt()).coerceIn(0, cols - 1)
                        val hiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(200, 255, 255, 255) }
                        for (r in 0 until rows) {
                            canvas.drawCircle(batLeft + cellW * (pulseCol + 0.5f), top + cellH * (r + 0.5f), dotR * 1.15f, hiPaint)
                        }
                    }
                }

                "chip_badge" -> {
                    val iconW = dp(density, 22.5f) * batWScale
                    val iconH = dp(density, 13.5f) * batHScale
                    batLeft = cursorX - iconW
                    val top = (height - iconH) / 2f
                    val bodyW = iconW * 0.88f
                    val rad = dp(density, 3.6f)
                    val shellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = adaptiveFg
                        alpha = 68
                        style = Paint.Style.FILL
                    }
                    canvas.drawRoundRect(batLeft, top, batLeft + bodyW, top + iconH, rad, rad, shellPaint)
                    val pad = dp(density, 2.0f)
                    val innerL = batLeft + pad
                    val innerR = batLeft + bodyW - pad
                    val innerT = top + pad
                    val innerB = top + iconH - pad
                    val fillR = innerL + (innerR - innerL) * (pct / 100f)
                    val innerRad = dp(density, 2.1f)
                    val bodyFillPaint = Paint(fillPaint).apply {
                        if (config.batteryFillStyle == "gradient") {
                            applyGradient(innerL, innerT, innerR, innerB, this)
                        }
                    }
                    if (fillR > innerL + 0.5f) {
                        canvas.drawRoundRect(innerL, innerT, fillR, innerB, innerRad, innerRad, bodyFillPaint)
                    }
                    val capW = dp(density, 1.8f) * batWScale
                    val capH = iconH * 0.42f
                    canvas.drawRoundRect(
                        batLeft + bodyW + dp(density, 1.0f),
                        height / 2f - capH / 2f,
                        batLeft + bodyW + dp(density, 1.0f) + capW,
                        height / 2f + capH / 2f,
                        dp(density, 0.9f), dp(density, 0.9f),
                        Paint(Paint.ANTI_ALIAS_FLAG).apply { color = adaptiveFg; alpha = 195 }
                    )
                    if (!suppressPercentText && config.batteryPercentMode == "inside" && !sim.isCharging) {
                        val miniTxt = Paint(insideTextPaint).apply {
                            color = if (pctHasCustomColor) pctTextColor else if (pct >= 55) insideTextColor else adaptiveFg
                            textSize = dp(density, 7.2f)
                        }
                        canvas.drawText("$pct", batLeft + bodyW / 2f, centeredBaselineY(height / 2f, miniTxt), miniTxt)
                    }
                }

                "apex_bar" -> {
                    val iconW = dp(density, 22.5f) * batWScale
                    val iconH = dp(density, 13.5f) * batHScale
                    batLeft = cursorX - iconW
                    val top = (height - iconH) / 2f
                    val outlinePath = BuiltInIconPacks.cachedPath(BuiltInIconPacks.APEX_BATTERY_OUTLINE_PATH)
                    val innerPath = BuiltInIconPacks.cachedPath(BuiltInIconPacks.APEX_BATTERY_INNER_PATH)
                    val capPath = BuiltInIconPacks.cachedPath(BuiltInIconPacks.APEX_BATTERY_CAP_PATH)
                    if (outlinePath != null && innerPath != null) {
                        canvas.save()
                        canvas.translate(batLeft, top)
                        canvas.scale(iconW / 24f, iconH / 16.5f)
                        canvas.translate(0f, -3.75f)
                        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = adaptiveFg
                            alpha = 36
                            style = Paint.Style.FILL
                        }
                        canvas.drawPath(innerPath, trackPaint)
                        val innerLeft = 4.20f
                        val innerRight = 17.30f
                        val fillRight = innerLeft + (innerRight - innerLeft) * (pct / 100f)
                        val bodyFillPaint = Paint(fillPaint).apply {
                            style = Paint.Style.FILL
                            if (config.batteryFillStyle == "gradient") {
                                applyGradient(innerLeft, 7.10f, innerRight, 16.90f, this)
                            }
                        }
                        canvas.save()
                        canvas.clipPath(innerPath)
                        canvas.drawRect(innerLeft - 0.5f, 6.0f, fillRight, 18.0f, bodyFillPaint)
                        if (sim.isCharging && (config.batteryChargingAnimation == "energy_sweep" || config.batteryChargingAnimation == "fill_wave")) {
                            val sxWave = innerLeft + (innerRight - innerLeft) * chargePhase
                            val beam = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                shader = LinearGradient(
                                    sxWave - 3.5f, 12f, sxWave + 3.5f, 12f,
                                    Color.TRANSPARENT, Color.argb(185, 255, 255, 255), Shader.TileMode.CLAMP
                                )
                            }
                            canvas.drawRect(innerLeft - 0.5f, 6.0f, fillRight, 18.0f, beam)
                        }
                        canvas.restore()
                        val strokeCol = if (config.batteryColorRules.enabled || sim.isCharging || pct <= 15) baseColor else adaptiveFg
                        val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = strokeCol
                            style = Paint.Style.STROKE
                            strokeWidth = 2.0f * batStrokeScale
                            strokeCap = Paint.Cap.SQUARE
                            strokeJoin = Paint.Join.MITER
                        }
                        canvas.drawPath(outlinePath, outlinePaint)
                        if (capPath != null) {
                            canvas.drawPath(capPath, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                color = strokeCol
                                style = Paint.Style.FILL
                            })
                        }
                        canvas.restore()
                    }
                    if (!suppressPercentText && config.batteryPercentMode == "inside" && !sim.isCharging) {
                        val miniTxt = Paint(insideTextPaint).apply {
                            color = if (pctHasCustomColor) pctTextColor else if (pct >= 55) insideTextColor else adaptiveFg
                            textSize = dp(density, 7.0f)
                        }
                        canvas.drawText("$pct", batLeft + iconW * 0.44f, centeredBaselineY(height / 2f, miniTxt), miniTxt)
                    }
                }

                "air_capsule" -> {
                    val iconW = dp(density, 22.5f) * batWScale
                    val iconH = dp(density, 13.5f) * batHScale
                    batLeft = cursorX - iconW
                    val top = (height - iconH) / 2f
                    val outlinePath = BuiltInIconPacks.cachedPath(BuiltInIconPacks.AIR_BATTERY_BODY_PATH)
                    val innerPath = BuiltInIconPacks.cachedPath(BuiltInIconPacks.AIR_BATTERY_INNER_PATH)
                    val capPath = BuiltInIconPacks.cachedPath(BuiltInIconPacks.AIR_BATTERY_CAP_PATH)
                    if (outlinePath != null && innerPath != null) {
                        canvas.save()
                        canvas.translate(batLeft, top)
                        canvas.scale(iconW / 24f, iconH / 16.5f)
                        canvas.translate(0f, -3.75f)
                        val innerLeft = 4.40f
                        val innerRight = 16.80f
                        val fillRight = innerLeft + (innerRight - innerLeft) * (pct / 100f)
                        val bodyFillPaint = Paint(fillPaint).apply {
                            style = Paint.Style.FILL
                            if (config.batteryFillStyle == "gradient") {
                                applyGradient(innerLeft, 7.40f, innerRight, 16.60f, this)
                            }
                        }
                        canvas.save()
                        canvas.clipPath(innerPath)
                        canvas.drawRect(innerLeft - 0.5f, 6.5f, fillRight, 17.5f, bodyFillPaint)
                        canvas.restore()
                        val strokeCol = if (config.batteryColorRules.enabled || sim.isCharging || pct <= 15) baseColor else adaptiveFg
                        val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = strokeCol
                            style = Paint.Style.STROKE
                            strokeWidth = 1.55f * batStrokeScale
                            strokeCap = Paint.Cap.ROUND
                            strokeJoin = Paint.Join.ROUND
                        }
                        canvas.drawPath(outlinePath, outlinePaint)
                        if (capPath != null) {
                            canvas.drawPath(capPath, outlinePaint)
                        }
                        canvas.restore()
                    }
                    if (!suppressPercentText && config.batteryPercentMode == "inside" && !sim.isCharging) {
                        val miniTxt = Paint(insideTextPaint).apply {
                            color = if (pctHasCustomColor) pctTextColor else if (pct >= 55) insideTextColor else adaptiveFg
                            textSize = dp(density, 7.0f)
                        }
                        canvas.drawText("$pct", batLeft + iconW * 0.44f, centeredBaselineY(height / 2f, miniTxt), miniTxt)
                    }
                }

                "pixel8_bar" -> {
                    val iconW = dp(density, 22.5f) * batWScale
                    val iconH = dp(density, 12.5f) * batHScale
                    batLeft = cursorX - iconW
                    val top = (height - iconH) / 2f
                    val px = dp(density, 1.55f) * min(batWScale, batHScale)
                    val bodyW = iconW - px * 1.8f
                    val strokeCol = if (config.batteryColorRules.enabled || sim.isCharging || pct <= 15) baseColor else adaptiveFg
                    val borderP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = strokeCol
                        style = Paint.Style.STROKE
                        strokeWidth = px
                        strokeCap = Paint.Cap.SQUARE
                        strokeJoin = Paint.Join.MITER
                    }
                    val inset = px / 2f
                    canvas.drawRect(batLeft + inset, top + inset, batLeft + bodyW - inset, top + iconH - inset, borderP)
                    // Pixel nub terminal
                    canvas.drawRect(
                        batLeft + bodyW,
                        height / 2f - px * 1.4f,
                        batLeft + bodyW + px * 1.4f,
                        height / 2f + px * 1.4f,
                        Paint(Paint.ANTI_ALIAS_FLAG).apply { color = strokeCol; style = Paint.Style.FILL }
                    )
                    // 5 crisp retro pixel blocks inside
                    val segs = 5
                    val activeSegs = ((pct / 100f) * segs).roundToInt().coerceIn(if (pct > 0) 1 else 0, segs)
                    val innerL = batLeft + px * 1.7f
                    val innerR = batLeft + bodyW - px * 1.7f
                    val gapPx = px * 0.75f
                    val segW = ((innerR - innerL) - gapPx * (segs - 1)) / segs
                    val innerT = top + px * 1.7f
                    val innerB = top + iconH - px * 1.7f
                    for (s in 0 until segs) {
                        val sx = innerL + s * (segW + gapPx)
                        canvas.drawRect(sx, innerT, sx + segW, innerB, if (s < activeSegs) fillPaint else mutedPaint)
                    }
                }

                "segmented_4" -> {
                    val bw = dp(density, 26f) * batWScale
                    val bh = dp(density, 13.5f) * batHScale
                    val capW = dp(density, 2f)
                    batLeft = cursorX - bw - capW
                    val top = (height - bh) / 2f
                    val bodyRight = cursorX - capW - dp(density, 1f)
                    val rad = dp(density, 3.2f) * (config.cornerRadius / 100f)
                    val framePaint = Paint(mutedPaint).apply {
                        style = Paint.Style.STROKE
                        strokeWidth = dp(density, 1.3f) * batStrokeScale
                    }
                    canvas.drawRoundRect(batLeft, top, bodyRight, top + bh, rad, rad, framePaint)
                    canvas.drawRoundRect(bodyRight + dp(density, 0.8f), top + bh * 0.28f, cursorX, top + bh * 0.72f, dp(density, 1f), dp(density, 1f), mutedPaint)
                    applyGradient(batLeft, top, bodyRight, top + bh, fillPaint)
                    val activeSegs = ceil(pct / 25f).toInt().coerceIn(0, 4)
                    val pad = dp(density, 2f)
                    val gap = dp(density, 1.5f)
                    val innerW = (bodyRight - batLeft) - pad * 2f - gap * 3f
                    val segW = innerW / 4f
                    for (i in 0 until 4) {
                        val sx = batLeft + pad + i * (segW + gap)
                        val p = if (i < activeSegs) fillPaint else mutedPaint
                        canvas.drawRoundRect(sx, top + pad, sx + segW, top + bh - pad, dp(density, 1f), dp(density, 1f), p)
                    }
                }

                else -> {
                    // oneui9_pill, ios_dynamic, android16_horizontal, liquid_capsule
                    val hasCap = config.batteryStyle == "ios_dynamic" || config.batteryStyle == "android16_horizontal"
                    val capW = if (hasCap) dp(density, 2.2f) else 0f
                    val baseW = when (config.batteryStyle) {
                        "ios_dynamic" -> 28f
                        "liquid_capsule" -> 27f
                        else -> 26f
                    }
                    val bw = dp(density, baseW) * batWScale
                    val bh = dp(density, 14f) * batHScale
                    val top = (height - bh) / 2f
                    batLeft = cursorX - bw - capW
                    val bodyRight = cursorX - capW
                    val rad = dp(density, 7f) * (config.cornerRadius / 100f)

                    val rect = RectF(batLeft, top, bodyRight, top + bh)
                    canvas.drawRoundRect(rect, rad, rad, mutedPaint)
                    if (hasCap) {
                        canvas.drawRoundRect(
                            bodyRight + dp(density, 0.8f),
                            top + bh * 0.3f,
                            cursorX,
                            top + bh * 0.7f,
                            dp(density, 1f),
                            dp(density, 1f),
                            mutedPaint
                        )
                    }

                    applyGradient(batLeft, top, bodyRight, top + bh, fillPaint)
                    val fillRight = batLeft + bw * (pct / 100f)
                    canvas.save()
                    val clip = Path().apply { addRoundRect(rect, rad, rad, Path.Direction.CW) }
                    canvas.clipPath(clip)
                    canvas.drawRect(batLeft, top, fillRight, top + bh, fillPaint)

                    if (config.batteryStyle == "liquid_capsule") {
                        val glossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(65, 255, 255, 255) }
                        canvas.drawRoundRect(batLeft + dp(density, 2f), top + dp(density, 1.5f), fillRight - dp(density, 2f), top + bh * 0.4f, rad, rad, glossPaint)
                    }

                    if (sim.isCharging) {
                        when (config.batteryChargingAnimation) {
                            "energy_sweep" -> {
                                val beamX = batLeft + (fillRight - batLeft) * chargePhase
                                val shimmer = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                    shader = LinearGradient(
                                        beamX - dp(density, 6f), top, beamX + dp(density, 6f), top,
                                        intArrayOf(Color.TRANSPARENT, Color.argb(160, 255, 255, 255), Color.TRANSPARENT),
                                        floatArrayOf(0f, 0.5f, 1f),
                                        Shader.TileMode.CLAMP
                                    )
                                }
                                canvas.drawRect(batLeft, top, fillRight, top + bh, shimmer)
                            }
                            "fill_wave" -> {
                                val waveRight = batLeft + bw * chargePhase
                                val wave = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                    shader = LinearGradient(
                                        waveRight - dp(density, 10f), top, waveRight, top,
                                        Color.TRANSPARENT, Color.argb(130, 255, 255, 255), Shader.TileMode.CLAMP
                                    )
                                }
                                canvas.drawRect(batLeft, top, waveRight, top + bh, wave)
                            }
                        }
                    }
                    canvas.restore()

                    if (config.batteryStyle == "android16_horizontal") {
                        val border = Paint(fgPaint).apply {
                            style = Paint.Style.STROKE
                            strokeWidth = dp(density, 1.1f) * batStrokeScale
                            alpha = 185
                        }
                        canvas.drawRoundRect(rect, rad, rad, border)
                    }

                    if (!suppressPercentText && config.batteryPercentMode == "inside") {
                        val label = "$pct"
                        val tw = insideTextPaint.measureText(label)
                        val drawCx = rect.centerX() + pctOffsetXPx
                        applyBatteryPercentGradient(insideTextPaint, config, drawCx - tw / 2f, drawCx + tw / 2f)
                        canvas.drawText(label, drawCx, rect.centerY() + dp(density, 3.1f) + pctOffsetYPx, insideTextPaint)
                        insideTextPaint.shader = null
                    }
                }
            }

            if (sim.isCharging && config.batteryChargingAnimation == "pulse_bolt" &&
                config.batteryStyle != "text_only" &&
                config.batteryStyle != "velo_capsule" &&
                config.batteryStyle != "sanguine_droplet" &&
                config.batteryStyle != "plush_capsule" &&
                config.batteryStyle != "halo_capsule" &&
                config.batteryStyle != "slate_pill" &&
                config.batteryStyle != "pulse_pill"
            ) {
                val pulseAlpha = (175 + 80 * sin(chargePhase * 2.0 * PI)).toInt().coerceIn(0, 255)
                val boltPaint = Paint(insideTextPaint).apply {
                    alpha = pulseAlpha
                    textSize = dp(density, 9f)
                }
                canvas.drawText("⚡", batLeft + dp(density, 5f), height / 2f + dp(density, 3f), boltPaint)
            }
        }

        val batCenterX = (batLeft + batBodyRight) / 2f
        val batH = measureBatteryHeightPx(density, config)
        fun drawOverOrUnderSlot(slotName: String, isAbove: Boolean) {
            val tempInSlot = showTemp && bt.temperaturePosition == slotName && tempPaint != null
            val wattInSlot = showWatts && bt.wattagePosition == slotName && wattPaint != null
            if (!tempInSlot && !wattInSlot) return
            val gapPx = dp(density, 3f)
            val items = mutableListOf<Triple<String, Paint, Pair<Int, Int>>>()
            if (bt.telemetryOrder == "temp_near_battery") {
                if (tempInSlot) items.add(Triple(tempLabel, tempPaint!!, bt.temperatureOffsetXDp to bt.temperatureOffsetYDp))
                if (wattInSlot) items.add(Triple(wattLabel, wattPaint!!, bt.wattageOffsetXDp to bt.wattageOffsetYDp))
            } else {
                if (wattInSlot) items.add(Triple(wattLabel, wattPaint!!, bt.wattageOffsetXDp to bt.wattageOffsetYDp))
                if (tempInSlot) items.add(Triple(tempLabel, tempPaint!!, bt.temperatureOffsetXDp to bt.temperatureOffsetYDp))
            }
            val widths = items.map { (lbl, p, _) -> p.measureText(lbl) }
            val totalW = widths.sum() + gapPx * (items.size - 1).coerceAtLeast(0)
            var itemLeft = batCenterX - totalW / 2f
            items.forEachIndexed { idx, (lbl, basePaint, offsets) ->
                val p = Paint(basePaint).apply { textAlign = Paint.Align.LEFT }
                val fm = p.fontMetrics
                val baseY = if (isAbove) {
                    height / 2f - batH / 2f - dp(density, 1.5f) - fm.descent
                } else {
                    height / 2f + batH / 2f + dp(density, 1.5f) - fm.ascent
                }
                canvas.drawText(
                    lbl,
                    itemLeft + dp(density, offsets.first.toFloat()),
                    baseY + dp(density, offsets.second.toFloat()),
                    p
                )
                itemLeft += widths[idx] + gapPx
            }
        }
        drawOverOrUnderSlot("above_battery", isAbove = true)
        drawOverOrUnderSlot("below_battery", isAbove = false)

        cursorX = batLeft
        if (!suppressPercentText && config.batteryPercentMode == "outside_left" && config.batteryStyle != "text_only") {
            val label = formatBatteryPercentLabel(pct, sim.isCharging, bps, allowChargingBolt = false)
            val tw = outsideTextPaint.measureText(label)
            val drawRight = cursorX - dp(density, 4.5f) + pctOffsetXPx
            val drawY = centeredBaselineY(height / 2f + pctOffsetYPx, outsideTextPaint)
            applyBatteryPercentGradient(outsideTextPaint, config, drawRight - tw, drawRight)
            canvas.drawText(label, drawRight, drawY, outsideTextPaint)
            outsideTextPaint.shader = null
            cursorX -= (tw + dp(density, 4.5f))
        }

        // Compact 2-line stacked telemetry to the left of the battery
        val tempStacked = showTemp && bt.temperaturePosition == "stacked_left" && tempPaint != null
        val wattStacked = showWatts && bt.wattagePosition == "stacked_left" && wattPaint != null
        if (tempStacked || wattStacked) {
            val stackedRight = cursorX - dp(density, 4f)
            if (tempStacked && wattStacked) {
                val topIsTemp = bt.telemetryOrder == "temp_near_battery"
                val topLabel = if (topIsTemp) tempLabel else wattLabel
                val topPaint = if (topIsTemp) tempPaint!! else wattPaint!!
                val topOffX = if (topIsTemp) bt.temperatureOffsetXDp else bt.wattageOffsetXDp
                val topOffY = if (topIsTemp) bt.temperatureOffsetYDp else bt.wattageOffsetYDp
                val botLabel = if (topIsTemp) wattLabel else tempLabel
                val botPaint = if (topIsTemp) wattPaint!! else tempPaint!!
                val botOffX = if (topIsTemp) bt.wattageOffsetXDp else bt.temperatureOffsetXDp
                val botOffY = if (topIsTemp) bt.wattageOffsetYDp else bt.temperatureOffsetYDp

                val topHalfH = (topPaint.textSize * 0.52f).coerceAtLeast(dp(density, 4.2f))
                val botHalfH = (botPaint.textSize * 0.52f).coerceAtLeast(dp(density, 4.2f))
                val topCy = height / 2f - topHalfH
                val botCy = height / 2f + botHalfH

                canvas.drawText(
                    topLabel,
                    stackedRight + dp(density, topOffX.toFloat()),
                    centeredBaselineY(topCy + dp(density, topOffY.toFloat()), topPaint),
                    topPaint
                )
                canvas.drawText(
                    botLabel,
                    stackedRight + dp(density, botOffX.toFloat()),
                    centeredBaselineY(botCy + dp(density, botOffY.toFloat()), botPaint),
                    botPaint
                )
                val maxW = max(topPaint.measureText(topLabel), botPaint.measureText(botLabel))
                cursorX -= (maxW + dp(density, 4f))
            } else if (tempStacked) {
                val tw = tempPaint!!.measureText(tempLabel)
                canvas.drawText(
                    tempLabel,
                    stackedRight + dp(density, bt.temperatureOffsetXDp.toFloat()),
                    centeredBaselineY(height / 2f + dp(density, bt.temperatureOffsetYDp.toFloat()), tempPaint),
                    tempPaint
                )
                cursorX -= (tw + dp(density, 4f))
            } else if (wattStacked) {
                val tw = wattPaint!!.measureText(wattLabel)
                canvas.drawText(
                    wattLabel,
                    stackedRight + dp(density, bt.wattageOffsetXDp.toFloat()),
                    centeredBaselineY(height / 2f + dp(density, bt.wattageOffsetYDp.toFloat()), wattPaint),
                    wattPaint
                )
                cursorX -= (tw + dp(density, 4f))
            }
        }

        fun drawLeftInlineTelemetry(label: String, paint: Paint, offXDp: Int, offYDp: Int) {
            val tw = paint.measureText(label)
            canvas.drawText(
                label,
                cursorX - dp(density, 4f) + dp(density, offXDp.toFloat()),
                centeredBaselineY(height / 2f + dp(density, offYDp.toFloat()), paint),
                paint
            )
            cursorX -= (tw + dp(density, 4f))
        }

        // Standard inline telemetry to the left of the battery (closer-to-battery item draws first)
        val tempLeft = showTemp && bt.temperaturePosition == "left_of_battery" && tempPaint != null
        val wattLeft = showWatts && bt.wattagePosition == "left_of_battery" && wattPaint != null
        if (bt.telemetryOrder == "temp_near_battery") {
            if (tempLeft) drawLeftInlineTelemetry(tempLabel, tempPaint!!, bt.temperatureOffsetXDp, bt.temperatureOffsetYDp)
            if (wattLeft) drawLeftInlineTelemetry(wattLabel, wattPaint!!, bt.wattageOffsetXDp, bt.wattageOffsetYDp)
        } else {
            if (wattLeft) drawLeftInlineTelemetry(wattLabel, wattPaint!!, bt.wattageOffsetXDp, bt.wattageOffsetYDp)
            if (tempLeft) drawLeftInlineTelemetry(tempLabel, tempPaint!!, bt.temperatureOffsetXDp, bt.temperatureOffsetYDp)
        }

        return cursorX
    }

    private fun drawRingChargeAnim(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        orbitR: Float,
        dotR: Float,
        density: Float,
        config: StatusBarConfig,
        sim: SimulationState,
        fillPaint: Paint,
        chargePhase: Float
    ) {
        if (!sim.isCharging) return
        when (config.batteryChargingAnimation) {
            "energy_sweep" -> {
                val orbitAngle = Math.toRadians((chargePhase * 360.0) - 90.0)
                val shimmer = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(225, 255, 255, 255) }
                canvas.drawCircle(
                    cx + (orbitR * cos(orbitAngle)).toFloat(),
                    cy + (orbitR * sin(orbitAngle)).toFloat(),
                    dotR * 1.45f,
                    shimmer
                )
            }
            "fill_wave" -> {
                val waveAlpha = (85 + 140 * sin(chargePhase * PI)).toInt().coerceIn(0, 255)
                val wave = Paint(fillPaint).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = dp(density, 1.1f)
                    alpha = waveAlpha
                }
                canvas.drawCircle(cx, cy, orbitR, wave)
            }
        }
    }

    private fun drawSignalCluster(
        canvas: Canvas,
        rightEdge: Float,
        height: Float,
        density: Float,
        config: StatusBarConfig,
        sim: SimulationState,
        fgPaint: Paint,
        mutedPaint: Paint
    ): Float {
        val sigOv = config.signalStyleOverride
        val sigScale = sigOv.scale.coerceIn(0.65f, 1.50f)
        val sigOffsetXPx = dp(density, sigOv.offsetXDp.coerceIn(-16, 16).toFloat())
        val sigOffsetYPx = dp(density, sigOv.offsetYDp.coerceIn(-6, 6).toFloat())
        val sigFgPaint = if (sigOv.colorMode == "custom") {
            Paint(fgPaint).apply { color = safeColor(sigOv.customColor, fgPaint.color) }
        } else fgPaint
        val sigMutedPaint = if (sigOv.colorMode == "custom") {
            val baseC = sigFgPaint.color
            Paint(mutedPaint).apply {
                color = Color.argb(82, Color.red(baseC), Color.green(baseC), Color.blue(baseC))
            }
        } else mutedPaint

        val rawSigLeft = if (kotlin.math.abs(sigScale - 1f) > 0.005f || sigOffsetXPx != 0f || sigOffsetYPx != 0f) {
            canvas.save()
            canvas.translate(sigOffsetXPx, sigOffsetYPx)
            canvas.scale(sigScale, sigScale, rightEdge, height / 2f)
            val l = drawSignalGlyph(
                canvas = canvas,
                rightEdge = rightEdge,
                height = height,
                density = density,
                config = config,
                sim = sim,
                fgPaint = sigFgPaint,
                mutedPaint = sigMutedPaint
            )
            canvas.restore()
            rightEdge - (rightEdge - l) * sigScale
        } else {
            drawSignalGlyph(
                canvas = canvas,
                rightEdge = rightEdge,
                height = height,
                density = density,
                config = config,
                sim = sim,
                fgPaint = sigFgPaint,
                mutedPaint = sigMutedPaint
            )
        }
        var leftEdge = rawSigLeft

        if (shouldShowNetworkBadge(config, sim)) {
            val badgeOv = config.networkBadgeStyle
            val badgeScale = badgeOv.scale.coerceIn(0.65f, 1.50f)
            val badgeOffsetXPx = dp(density, badgeOv.offsetXDp.coerceIn(-16, 16).toFloat())
            val badgeOffsetYPx = dp(density, badgeOv.offsetYDp.coerceIn(-6, 6).toFloat())
            leftEdge -= dp(density, 3.5f)
            val badgePaint = Paint(fgPaint).apply {
                if (badgeOv.colorMode == "custom") {
                    color = safeColor(badgeOv.customColor, fgPaint.color)
                }
                textSize = dp(density, 10.8f * badgeScale * resolveFontScale(config, StatusBarFontSlot.GENERAL))
                typeface = resolveStatusTypeface(config, config.systemIcons.fontWeight, StatusBarFontSlot.GENERAL)
                letterSpacing = resolveFontSpacing(config, -0.02f, StatusBarFontSlot.GENERAL)
                textScaleX = 0.94f
                textAlign = Paint.Align.RIGHT
            }
            val bw = badgePaint.measureText(sim.networkType)
            canvas.drawText(
                sim.networkType,
                leftEdge + badgeOffsetXPx,
                centeredBaselineY(height / 2f + badgeOffsetYPx, badgePaint),
                badgePaint
            )
            leftEdge -= bw
        }

        return leftEdge
    }

    private fun shouldShowNetworkBadge(config: StatusBarConfig, sim: SimulationState): Boolean {
        if (!config.showNetworkBadge) return false
        if (sim.airplaneMode) return false
        if (sim.signalLevel <= 0) return false
        if (sim.networkType.isBlank() || sim.networkType == "None") return false
        if (config.hideNetworkBadgeOnWifi && sim.wifiEnabled) return false
        return true
    }

    fun shouldReserveNetworkSpeedWidth(config: StatusBarConfig, sim: SimulationState): Boolean {
        val sys = config.systemIcons
        if (!sys.enabled || !sys.showSpeed) return false
        if (!sim.hasActiveNetwork) return false
        if (sim.airplaneMode && !sim.wifiEnabled) return false
        return true
    }

    fun shouldShowNetworkSpeed(config: StatusBarConfig, sim: SimulationState): Boolean {
        if (!shouldReserveNetworkSpeedWidth(config, sim)) return false
        if (config.systemIcons.speedAutoHideIdle && sim.speedIdle) return false
        return true
    }

    fun shouldShowRotationIcon(config: StatusBarConfig, sim: SimulationState): Boolean {
        val sys = config.systemIcons
        if (!sys.enabled || !sys.showRotation) return false
        return when (sys.rotationMode) {
            "auto_only" -> sim.autoRotateEnabled
            "both" -> true
            else -> !sim.autoRotateEnabled // "lock_only"
        }
    }

    private fun formatSpeedParts(kbpsRaw: Float, unitFormat: String): Pair<String, String> {
        val kbps = kbpsRaw.coerceAtLeast(0f)
        if (unitFormat == "bits") {
            val kbits = kbps * 8f
            return when {
                kbits >= 1_000_000f -> String.format(Locale.US, "%.1f", kbits / 1_000_000f) to "Gbps"
                kbits >= 100_000f -> (kbits / 1000f).roundToInt().toString() to "Mbps"
                kbits >= 1000f -> String.format(Locale.US, "%.1f", kbits / 1000f) to "Mbps"
                kbits >= 10f -> kbits.roundToInt().toString() to "Kbps"
                else -> String.format(Locale.US, "%.1f", kbits) to "Kbps"
            }
        }
        val mUnit = if (unitFormat == "bytes_full") "MB/s" else "M/s"
        val kUnit = if (unitFormat == "bytes_full") "KB/s" else "K/s"
        return when {
            kbps >= 100_000f -> (kbps / 1000f).roundToInt().toString() to mUnit
            kbps >= 1000f -> String.format(Locale.US, "%.1f", kbps / 1000f) to mUnit
            kbps >= 10f -> kbps.roundToInt().toString() to kUnit
            else -> String.format(Locale.US, "%.2f", kbps) to kUnit
        }
    }

    private fun formatCompactSplitSpeed(kbpsRaw: Float, unitFormat: String): String {
        val kbps = kbpsRaw.coerceAtLeast(0f)
        if (unitFormat == "bits") {
            val kbits = kbps * 8f
            return when {
                kbits >= 1_000_000f -> "${String.format(Locale.US, "%.1f", kbits / 1_000_000f)}Gb"
                kbits >= 100_000f -> "${(kbits / 1000f).roundToInt()}Mb"
                kbits >= 1000f -> "${String.format(Locale.US, "%.1f", kbits / 1000f)}Mb"
                kbits >= 10f -> "${kbits.roundToInt()}Kb"
                else -> "${String.format(Locale.US, "%.1f", kbits)}Kb"
            }
        }
        val mSuffix = if (unitFormat == "bytes_full") "MB" else "M"
        val kSuffix = if (unitFormat == "bytes_full") "KB" else "K"
        return when {
            kbps >= 100_000f -> "${(kbps / 1000f).roundToInt()}$mSuffix"
            kbps >= 1000f -> "${String.format(Locale.US, "%.1f", kbps / 1000f)}$mSuffix"
            kbps >= 10f -> "${kbps.roundToInt()}$kSuffix"
            else -> "${String.format(Locale.US, "%.1f", kbps)}$kSuffix"
        }
    }

    private fun measureNetworkSpeedWidthDp(
        config: StatusBarConfig,
        sim: SimulationState,
        pillBackdrop: Boolean
    ): Float {
        val sp = config.systemIcons.speedStyle
        val sizeScale = sp.fontSizeScale.coerceIn(0.75f, 1.35f) * resolveFontScale(config, StatusBarFontSlot.NETWORK_SPEED)
        val usePill = pillBackdrop || sp.showPillBackdrop
        val unitExtra = when (sp.unitFormat) {
            "bytes_full", "bits" -> 5.0f
            else -> 0f
        }
        val baseTextW = when {
            sp.mode == "split_stacked" -> {
                val arrowW = if (sp.showArrows) 6.5f else 0f
                (29f + unitExtra + arrowW) * sizeScale
            }
            sp.layout == "single_line" -> {
                val arrowW = if (sp.showArrows) 7.0f else 0f
                (44f + unitExtra + arrowW) * sizeScale
            }
            else -> {
                val arrowW = if (sp.showArrows) 6.5f else 0f
                (27f + unitExtra * 0.7f + arrowW) * sizeScale
            }
        }
        val pillPad = if (usePill) 9.5f else 2.5f
        return (baseTextW + pillPad).coerceIn(22f, 92f)
    }

    private fun resolveSpeedColor(
        sp: NetworkSpeedConfig,
        activeKbps: Float,
        defaultColor: Int
    ): Int = when (sp.colorMode) {
        "custom" -> safeColor(sp.customColor, defaultColor)
        "activity_tint" -> when {
            activeKbps >= 5000f -> Color.parseColor("#22C55E")
            activeKbps >= 500f -> Color.parseColor("#38BDF8")
            else -> defaultColor
        }
        else -> defaultColor
    }

    private fun drawSignalGlyph(
        canvas: Canvas,
        rightEdge: Float,
        height: Float,
        density: Float,
        config: StatusBarConfig,
        sim: SimulationState,
        fgPaint: Paint,
        mutedPaint: Paint
    ): Float {
        val sigWScale = config.iconGeometry.signal.widthScale.coerceIn(0.6f, 1.5f)
        val sigHScale = config.iconGeometry.signal.heightScale.coerceIn(0.6f, 1.5f)
        val sigStrokeScale = config.iconGeometry.signal.strokeScale.coerceIn(0.5f, 2f)

        val customSig = if (config.customIconPack.useCustomSignal) {
            config.customIconPack.signalByLevel[sim.signalLevel]
                ?: config.customIconPack.signalByLevel.values.firstOrNull()
        } else null

        if (customSig != null && customSig.paths.isNotEmpty()) {
            val w = dp(density, 18f) * sigWScale
            val h = dp(density, 15f) * sigHScale
            val left = rightEdge - w
            val top = (height - h) / 2f
            drawImportedIcon(canvas, customSig, left, top, w, h, fgPaint, config.customIconPack.tintMode)
            return left
        }

        val effectiveStyle = if (config.systemIcons.showDualSim && sim.dualSim) {
            "stacked_dual"
        } else {
            config.signalStyle
        }

        val builtInPack = BuiltInIconPacks.findPack(effectiveStyle)
        if (builtInPack != null) {
            val glyph = builtInPack.signalLevels[sim.signalLevel.coerceIn(0, 5)]
                ?: builtInPack.signalLevels[5]
                ?: builtInPack.signalLevels[4]
            val w = dp(density, 16f) * sigWScale
            val h = dp(density, PACK_ICON_BASELINE_DP) * sigHScale
            val left = rightEdge - w
            val top = (height - h) / 2f
            if (glyph != null) {
                BuiltInIconPacks.drawVectorGlyph(
                    canvas = canvas,
                    glyph = glyph,
                    left = left,
                    top = top,
                    targetW = w,
                    targetH = h,
                    tintPaint = BuiltInIconPacks.tintPaintFor(builtInPack, fgPaint),
                    strokeScale = sigStrokeScale
                )
            }
            return left
        }

        return when (effectiveStyle) {
            "aosp_wedge" -> {
                val w = dp(density, 16f) * sigWScale
                val h = dp(density, 15f) * sigHScale
                val left = rightEdge - w
                val bottom = (height + h) / 2f
                val bgPath = Path().apply {
                    moveTo(left, bottom)
                    lineTo(rightEdge, bottom - h)
                    lineTo(rightEdge, bottom)
                    close()
                }
                canvas.drawPath(bgPath, mutedPaint)
                val pct = (sim.signalLevel / 5f).coerceIn(0.15f, 1f)
                val fgPath = Path().apply {
                    moveTo(left, bottom)
                    lineTo(left + w * pct, bottom - h * pct)
                    lineTo(left + w * pct, bottom)
                    close()
                }
                canvas.drawPath(fgPath, fgPaint)
                left
            }

            "slanted_aero" -> {
                val barCount = 5
                val barW = dp(density, 2.25f) * sigWScale * sigStrokeScale
                val gap = dp(density, 1.55f) * sigWScale
                val skewPx = dp(density, 2.2f) * sigWScale
                val totalW = barCount * barW + (barCount - 1) * gap + skewPx
                val left = rightEdge - totalW
                val heights = floatArrayOf(4.2f, 6.8f, 9.4f, 12.0f, 14.6f)
                val maxH = heights.last() * sigHScale * density
                val baseBottom = (height + maxH) / 2f
                for (i in 0 until barCount) {
                    val bh = heights[i] * sigHScale * density
                    val bx = left + i * (barW + gap)
                    val topShift = skewPx * (bh / maxH)
                    val barPath = Path().apply {
                        moveTo(bx + topShift, baseBottom - bh)
                        lineTo(bx + topShift + barW, baseBottom - bh)
                        lineTo(bx + barW, baseBottom)
                        lineTo(bx, baseBottom)
                        close()
                    }
                    canvas.drawPath(barPath, if (i < sim.signalLevel) fgPaint else mutedPaint)
                }
                left
            }

            "center_eq" -> {
                val barCount = 5
                val barW = dp(density, 2.25f) * sigWScale * sigStrokeScale
                val gap = dp(density, 1.75f) * sigWScale
                val totalW = barCount * barW + (barCount - 1) * gap
                val left = rightEdge - totalW
                val heights = floatArrayOf(4.2f, 7.0f, 9.8f, 12.4f, 14.8f)
                val cy = height / 2f
                val rad = barW / 2f
                for (i in 0 until barCount) {
                    val halfH = (heights[i] * sigHScale * density) / 2f
                    val x = left + i * (barW + gap)
                    canvas.drawRoundRect(x, cy - halfH, x + barW, cy + halfH, rad, rad, if (i < sim.signalLevel) fgPaint else mutedPaint)
                }
                left
            }

            "wireframe_hollow" -> {
                val barCount = 5
                val barW = dp(density, 2.55f) * sigWScale
                val gap = dp(density, 1.65f) * sigWScale
                val totalW = barCount * barW + (barCount - 1) * gap
                val left = rightEdge - totalW
                val heights = floatArrayOf(4.8f, 7.2f, 9.7f, 12.2f, 14.8f)
                val maxH = heights.last() * sigHScale * density
                val baseBottom = (height + maxH) / 2f
                val rad = dp(density, 1.0f)
                val sw = dp(density, 1.0f) * sigStrokeScale
                val outlineP = Paint(fgPaint).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = sw
                    alpha = 210
                }
                for (i in 0 until barCount) {
                    val bh = heights[i] * sigHScale * density
                    val x = left + i * (barW + gap)
                    if (i < sim.signalLevel) {
                        canvas.drawRoundRect(x, baseBottom - bh, x + barW, baseBottom, rad, rad, fgPaint)
                    } else {
                        val ins = sw / 2f
                        canvas.drawRoundRect(x + ins, baseBottom - bh + ins, x + barW - ins, baseBottom - ins, rad, rad, outlineP)
                    }
                }
                left
            }

            "vu_segmented" -> {
                val cols = 4
                val colW = dp(density, 3.1f) * sigWScale
                val gapX = dp(density, 1.6f) * sigWScale
                val totalW = cols * colW + (cols - 1) * gapX
                val left = rightEdge - totalW
                val ticksPerCol = intArrayOf(2, 3, 4, 5)
                val tickH = dp(density, 1.85f) * sigHScale
                val gapY = dp(density, 1.25f) * sigHScale
                val maxH = 5 * tickH + 4 * gapY
                val baseBottom = (height + maxH) / 2f
                val rad = dp(density, 0.55f)
                val effLvl = ((sim.signalLevel * 4 + 4) / 5).coerceIn(0, 4)
                for (c in 0 until cols) {
                    val x = left + c * (colW + gapX)
                    val p = if (c < effLvl) fgPaint else mutedPaint
                    for (t in 0 until ticksPerCol[c]) {
                        val b = baseBottom - t * (tickH + gapY)
                        canvas.drawRoundRect(x, b - tickH, x + colW, b, rad, rad, p)
                    }
                }
                left
            }

            "compact_quad" -> {
                val cell = dp(density, 4.4f) * min(sigWScale, sigHScale)
                val gap = dp(density, 1.7f) * sigWScale
                val totalW = cell * 2f + gap
                val left = rightEdge - totalW
                val top = height / 2f - (cell * 2f + gap) / 2f
                val rad = dp(density, 1.2f)
                val effLvl = ((sim.signalLevel * 4 + 4) / 5).coerceIn(0, 4)
                // Fill bottom-left (1), bottom-right (2), top-left (3), top-right (4)
                val coords = arrayOf(
                    left to (top + cell + gap),
                    (left + cell + gap) to (top + cell + gap),
                    left to top,
                    (left + cell + gap) to top
                )
                for (i in 0 until 4) {
                    val (cx, cy) = coords[i]
                    canvas.drawRoundRect(cx, cy, cx + cell, cy + cell, rad, rad, if (i < effLvl) fgPaint else mutedPaint)
                }
                left
            }

            "split_wedge" -> {
                val segs = 4
                val w = dp(density, 16.5f) * sigWScale
                val h = dp(density, 14.6f) * sigHScale
                val gap = dp(density, 1.35f) * sigWScale
                val left = rightEdge - w
                val bottom = (height + h) / 2f
                val segW = (w - gap * (segs - 1)) / segs
                val effLvl = ((sim.signalLevel * 4 + 4) / 5).coerceIn(0, 4)
                for (i in 0 until segs) {
                    val x0 = left + i * (segW + gap)
                    val x1 = x0 + segW
                    val y0 = bottom - h * ((x0 - left) / w).coerceAtLeast(0.14f)
                    val y1 = bottom - h * ((x1 - left) / w).coerceAtMost(1f)
                    val p = Path().apply {
                        moveTo(x0, bottom)
                        lineTo(x0, y0)
                        lineTo(x1, y1)
                        lineTo(x1, bottom)
                        close()
                    }
                    canvas.drawPath(p, if (i < effLvl) fgPaint else mutedPaint)
                }
                left
            }

            "diamond_step" -> {
                val count = 4
                val sizes = floatArrayOf(2.4f, 3.2f, 4.1f, 5.0f)
                val gap = dp(density, 1.45f) * sigWScale
                val radii = FloatArray(count) { i -> dp(density, sizes[i]) * min(sigWScale, sigHScale) * 0.72f }
                val totalW = radii.sum() * 2f + gap * (count - 1)
                val left = rightEdge - totalW
                val cy = height / 2f
                val effLvl = ((sim.signalLevel * 4 + 4) / 5).coerceIn(0, 4)
                var xCur = left
                for (i in 0 until count) {
                    val r = radii[i]
                    val cx = xCur + r
                    val d = Path().apply {
                        moveTo(cx, cy - r)
                        lineTo(cx + r, cy)
                        lineTo(cx, cy + r)
                        lineTo(cx - r, cy)
                        close()
                    }
                    canvas.drawPath(d, if (i < effLvl) fgPaint else mutedPaint)
                    xCur += r * 2f + gap
                }
                left
            }

            "minimal_dots" -> {
                val dotD = dp(density, 2.7f) * sigStrokeScale
                val gap = dp(density, 1.7f) * sigWScale
                val totalW = 5 * dotD + 4 * gap
                val left = rightEdge - totalW
                val cy = height / 2f
                for (i in 0 until 5) {
                    val cx = left + dotD / 2f + i * (dotD + gap)
                    val r = (dotD / 2f) * (0.7f + 0.08f * i) * sigHScale.coerceAtMost(1.25f)
                    canvas.drawCircle(cx, cy, r, if (i < sim.signalLevel) fgPaint else mutedPaint)
                }
                left
            }

            "stacked_dual" -> {
                val colW = dp(density, 3.1f) * sigWScale * sigStrokeScale
                val gap = dp(density, 1.7f) * sigWScale
                val totalW = 4 * colW + 3 * gap
                val left = rightEdge - totalW
                val topH = dp(density, 6.2f) * sigHScale
                val botH = dp(density, 5.2f) * sigHScale
                val midY = height / 2f
                for (i in 0 until 4) {
                    val x = left + i * (colW + gap)
                    val h1 = topH * ((i + 1) / 4f)
                    val p1 = if (i < sim.signalLevel) fgPaint else mutedPaint
                    canvas.drawRoundRect(x, midY - dp(density, 1f) - h1, x + colW, midY - dp(density, 1f), dp(density, 0.8f), dp(density, 0.8f), p1)

                    val h2 = botH * ((i + 1) / 4f)
                    val p2 = if (i < sim.sim2Level) fgPaint else mutedPaint
                    canvas.drawRoundRect(x, midY + dp(density, 1f), x + colW, midY + dp(density, 1f) + h2, dp(density, 0.8f), dp(density, 0.8f), p2)
                }
                left
            }

            else -> {
                // oneui9, ios_capsule, matrix_blocks
                val barCount = 5
                val barW = dp(density, 2.2f) * sigWScale * sigStrokeScale
                val gap = dp(density, 1.8f) * sigWScale
                val totalW = barCount * barW + (barCount - 1) * gap
                val left = rightEdge - totalW
                val heights = floatArrayOf(4.2f, 6.8f, 9.5f, 12.2f, 14.8f)
                val maxH = heights.last() * sigHScale * density
                val baseBottom = (height + maxH) / 2f
                val rad = if (config.signalStyle == "matrix_blocks") dp(density, 0.4f) else dp(density, 1.1f) * (config.cornerRadius / 100f)
                for (i in 0 until barCount) {
                    val bh = heights[i] * sigHScale * density
                    val x = left + i * (barW + gap)
                    val p = if (i < sim.signalLevel) fgPaint else mutedPaint
                    canvas.drawRoundRect(x, baseBottom - bh, x + barW, baseBottom, rad, rad, p)
                }
                left
            }
        }
    }

    private fun drawWifiCluster(
        canvas: Canvas,
        rightEdge: Float,
        height: Float,
        density: Float,
        config: StatusBarConfig,
        sim: SimulationState,
        fgPaint: Paint,
        mutedPaint: Paint
    ): Float {
        val wifiOv = config.wifiStyleOverride
        val wifiScale = wifiOv.scale.coerceIn(0.65f, 1.50f)
        val wifiOffsetXPx = dp(density, wifiOv.offsetXDp.coerceIn(-16, 16).toFloat())
        val wifiOffsetYPx = dp(density, wifiOv.offsetYDp.coerceIn(-6, 6).toFloat())
        val wifiFgPaint = if (wifiOv.colorMode == "custom") {
            Paint(fgPaint).apply { color = safeColor(wifiOv.customColor, fgPaint.color) }
        } else fgPaint
        val wifiMutedPaint = if (wifiOv.colorMode == "custom") {
            val baseC = wifiFgPaint.color
            Paint(mutedPaint).apply {
                color = Color.argb(82, Color.red(baseC), Color.green(baseC), Color.blue(baseC))
            }
        } else mutedPaint

        val w = dp(density, if (config.wifiStyle == "compact_quad") 10.2f else 16f)
        val cx = rightEdge - w / 2f
        val cy = height / 2f + dp(density, 5f)
        val needsTransform = kotlin.math.abs(wifiScale - 1f) > 0.005f || wifiOffsetXPx != 0f || wifiOffsetYPx != 0f
        if (needsTransform) {
            canvas.save()
            canvas.translate(wifiOffsetXPx, wifiOffsetYPx)
            canvas.scale(wifiScale, wifiScale, rightEdge, height / 2f)
        }

        val wifiPack = BuiltInIconPacks.findPack(config.wifiStyle)
        if (wifiPack != null) {
            val glyph = wifiPack.wifiLevels[sim.wifiLevel.coerceIn(0, 4)]
                ?: wifiPack.wifiLevels[4]
            if (glyph != null) {
                val sizeW = dp(density, 16f)
                val sizeH = dp(density, PACK_ICON_BASELINE_DP)
                BuiltInIconPacks.drawVectorGlyph(
                    canvas = canvas,
                    glyph = glyph,
                    left = rightEdge - sizeW,
                    top = (height - sizeH) / 2f,
                    targetW = sizeW,
                    targetH = sizeH,
                    tintPaint = if (wifiOv.colorMode == "custom") wifiFgPaint else BuiltInIconPacks.tintPaintFor(wifiPack, wifiFgPaint)
                )
            }
        } else when (config.wifiStyle) {
            "slanted_aero" -> {
                canvas.save()
                canvas.translate(cx, cy)
                canvas.skew(-0.22f, 0f)
                canvas.translate(-cx, -cy)
                val sw = dp(density, 1.75f)
                val arcFg = Paint(wifiFgPaint).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = sw
                    strokeCap = Paint.Cap.ROUND
                }
                val arcMuted = Paint(wifiMutedPaint).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = sw
                    strokeCap = Paint.Cap.ROUND
                }
                for (arcIdx in 1..3) {
                    val r = dp(density, arcIdx * 3.05f + 0.85f)
                    val p = if (arcIdx < sim.wifiLevel) arcFg else arcMuted
                    canvas.drawArc(cx - r, cy - r, cx + r, cy + r, -138f, 96f, false, p)
                }
                canvas.drawCircle(cx, cy, dp(density, 1.35f), if (sim.wifiLevel >= 1) wifiFgPaint else wifiMutedPaint)
                canvas.restore()
            }

            "sonar_ripple" -> {
                val centerY = height / 2f + dp(density, 1.0f)
                val thinFg = Paint(wifiFgPaint).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = dp(density, 1.15f)
                    strokeCap = Paint.Cap.ROUND
                }
                val thinMuted = Paint(wifiMutedPaint).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = dp(density, 1.15f)
                    strokeCap = Paint.Cap.ROUND
                }
                val r1 = dp(density, 3.0f)
                val r2 = dp(density, 5.2f)
                val r3 = dp(density, 7.3f)
                canvas.drawCircle(cx, centerY, dp(density, 1.35f), if (sim.wifiLevel >= 1) wifiFgPaint else wifiMutedPaint)
                canvas.drawArc(cx - r1, centerY - r1, cx + r1, centerY + r1, -165f, 150f, false, if (sim.wifiLevel >= 2) thinFg else thinMuted)
                canvas.drawArc(cx - r2, centerY - r2, cx + r2, centerY + r2, -165f, 150f, false, if (sim.wifiLevel >= 3) thinFg else thinMuted)
                val outerP = Paint(if (sim.wifiLevel >= 4) thinFg else thinMuted).apply {
                    pathEffect = DashPathEffect(floatArrayOf(dp(density, 2.4f), dp(density, 1.8f)), 0f)
                }
                canvas.drawArc(cx - r3, centerY - r3, cx + r3, centerY + r3, -170f, 160f, false, outerP)
            }

            "wireframe_hollow" -> {
                val swSolid = dp(density, 1.85f)
                val swWire = dp(density, 0.85f)
                val arcFg = Paint(wifiFgPaint).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = swSolid
                    strokeCap = Paint.Cap.ROUND
                }
                val wireOutline = Paint(wifiFgPaint).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = swWire
                    strokeCap = Paint.Cap.ROUND
                    alpha = 205
                }
                for (arcIdx in 1..3) {
                    val r = dp(density, arcIdx * 3.15f + 0.9f)
                    if (arcIdx < sim.wifiLevel) {
                        canvas.drawArc(cx - r, cy - r, cx + r, cy + r, -135f, 90f, false, arcFg)
                    } else {
                        val ro = r + dp(density, 0.65f)
                        val ri = r - dp(density, 0.65f)
                        canvas.drawArc(cx - ro, cy - ro, cx + ro, cy + ro, -135f, 90f, false, wireOutline)
                        canvas.drawArc(cx - ri, cy - ri, cx + ri, cy + ri, -135f, 90f, false, wireOutline)
                    }
                }
                if (sim.wifiLevel >= 1) {
                    canvas.drawCircle(cx, cy, dp(density, 1.35f), wifiFgPaint)
                } else {
                    canvas.drawCircle(cx, cy, dp(density, 1.35f), wireOutline)
                }
            }

            "vu_segmented" -> {
                val sw = dp(density, 1.75f)
                val dashEff = DashPathEffect(floatArrayOf(dp(density, 2.1f), dp(density, 1.35f)), 0f)
                val arcFg = Paint(wifiFgPaint).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = sw
                    strokeCap = Paint.Cap.BUTT
                    pathEffect = dashEff
                }
                val arcMuted = Paint(wifiMutedPaint).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = sw
                    strokeCap = Paint.Cap.BUTT
                    pathEffect = dashEff
                }
                for (arcIdx in 1..3) {
                    val r = dp(density, arcIdx * 3.15f + 0.85f)
                    canvas.drawArc(cx - r, cy - r, cx + r, cy + r, -138f, 96f, false, if (arcIdx < sim.wifiLevel) arcFg else arcMuted)
                }
                val dotSz = dp(density, 2.2f)
                canvas.drawRect(cx - dotSz / 2f, cy - dotSz / 2f, cx + dotSz / 2f, cy + dotSz / 2f, if (sim.wifiLevel >= 1) wifiFgPaint else wifiMutedPaint)
            }

            "compact_quad" -> {
                // Ultra-narrow stacked vertical meter + micro top arc (~10dp wide for Dual Status Bar)
                val segW = dp(density, 7.6f)
                val segH = dp(density, 2.0f)
                val gap = dp(density, 1.35f)
                val totalH = 4 * segH + 3 * gap
                val topY = height / 2f - totalH / 2f
                val widths = floatArrayOf(1.0f, 0.80f, 0.58f, 0.34f)
                for (idx in 0 until 4) {
                    val pw = segW * widths[idx]
                    val y = topY + idx * (segH + gap)
                    val active = (4 - idx) <= sim.wifiLevel
                    canvas.drawRoundRect(cx - pw / 2f, y, cx + pw / 2f, y + segH, dp(density, 0.9f), dp(density, 0.9f), if (active) wifiFgPaint else wifiMutedPaint)
                }
            }

            "split_wedge" -> {
                // Wide, low-slung thick OxygenOS/HyperOS curved bands
                val sw = dp(density, 2.25f)
                val bandCy = height / 2f + dp(density, 5.4f)
                val arcFg = Paint(wifiFgPaint).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = sw
                    strokeCap = Paint.Cap.BUTT
                }
                val arcMuted = Paint(wifiMutedPaint).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = sw
                    strokeCap = Paint.Cap.BUTT
                }
                val radii = floatArrayOf(dp(density, 4.3f), dp(density, 7.6f), dp(density, 10.9f))
                for (idx in 0 until 3) {
                    val r = radii[idx]
                    val p = if ((idx + 2) <= sim.wifiLevel) arcFg else arcMuted
                    canvas.drawArc(cx - r, bandCy - r, cx + r, bandCy + r, -132f, 84f, false, p)
                }
                canvas.drawCircle(cx, bandCy - dp(density, 0.3f), dp(density, 1.55f), if (sim.wifiLevel >= 1) wifiFgPaint else wifiMutedPaint)
            }

            "diamond_step" -> {
                // Nested 45° diamond-chevron V-arcs above a rotated center diamond
                val sw = dp(density, 1.65f)
                val chevFg = Paint(wifiFgPaint).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = sw
                    strokeCap = Paint.Cap.SQUARE
                    strokeJoin = Paint.Join.MITER
                }
                val chevMuted = Paint(wifiMutedPaint).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = sw
                    strokeCap = Paint.Cap.SQUARE
                    strokeJoin = Paint.Join.MITER
                }
                val baseY = height / 2f + dp(density, 4.8f)
                val dr = dp(density, 1.65f)
                val diamond = Path().apply {
                    moveTo(cx, baseY - dr)
                    lineTo(cx + dr, baseY)
                    lineTo(cx, baseY + dr)
                    lineTo(cx - dr, baseY)
                    close()
                }
                canvas.drawPath(diamond, if (sim.wifiLevel >= 1) wifiFgPaint else wifiMutedPaint)
                val spans = floatArrayOf(dp(density, 3.6f), dp(density, 5.8f), dp(density, 7.8f))
                val peaks = floatArrayOf(dp(density, 4.2f), dp(density, 7.4f), dp(density, 10.6f))
                for (i in 0 until 3) {
                    val peakY = baseY - peaks[i]
                    val wingY = peakY + spans[i] * 0.58f
                    val ch = Path().apply {
                        moveTo(cx - spans[i], wingY)
                        lineTo(cx, peakY)
                        lineTo(cx + spans[i], wingY)
                    }
                    canvas.drawPath(ch, if ((i + 2) <= sim.wifiLevel) chevFg else chevMuted)
                }
            }

            "capsule_stack" -> {
                val widths = floatArrayOf(14f, 10.5f, 7f, 3.2f)
                val topBase = height / 2f - dp(density, 6.5f)
                for (idx in 0 until 4) {
                    val pw = dp(density, widths[idx])
                    val y = topBase + idx * dp(density, 3.4f)
                    val active = (4 - idx) <= sim.wifiLevel
                    canvas.drawRoundRect(cx - pw / 2f, y, cx + pw / 2f, y + dp(density, 2f), dp(density, 1f), dp(density, 1f), if (active) wifiFgPaint else wifiMutedPaint)
                }
            }

            "ring_beacon" -> {
                val centerY = height / 2f
                val strokeP = Paint(wifiFgPaint).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = dp(density, 1.5f)
                }
                val mutedStrokeP = Paint(wifiMutedPaint).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = dp(density, 1.5f)
                }
                canvas.drawCircle(cx, centerY, dp(density, 6.5f), if (sim.wifiLevel >= 4) strokeP else mutedStrokeP)
                canvas.drawCircle(cx, centerY, dp(density, 4.1f), if (sim.wifiLevel >= 3) strokeP else mutedStrokeP)
                canvas.drawCircle(cx, centerY, dp(density, 1.9f), if (sim.wifiLevel >= 1) wifiFgPaint else wifiMutedPaint)
            }

            "dot_matrix" -> {
                val r = dp(density, 1.15f)
                val centerY = height / 2f + dp(density, 4.5f)
                canvas.drawCircle(cx, centerY, r, if (sim.wifiLevel >= 1) wifiFgPaint else wifiMutedPaint)
                val p2 = if (sim.wifiLevel >= 2) wifiFgPaint else wifiMutedPaint
                canvas.drawCircle(cx - dp(density, 2.8f), centerY - dp(density, 3.3f), r, p2)
                canvas.drawCircle(cx + dp(density, 2.8f), centerY - dp(density, 3.3f), r, p2)
                val p3 = if (sim.wifiLevel >= 3) wifiFgPaint else wifiMutedPaint
                canvas.drawCircle(cx - dp(density, 5.2f), centerY - dp(density, 6.5f), r, p3)
                canvas.drawCircle(cx, centerY - dp(density, 7.2f), r, p3)
                canvas.drawCircle(cx + dp(density, 5.2f), centerY - dp(density, 6.5f), r, p3)
                val p4 = if (sim.wifiLevel >= 4) wifiFgPaint else wifiMutedPaint
                canvas.drawCircle(cx - dp(density, 7.2f), centerY - dp(density, 9.6f), r, p4)
                canvas.drawCircle(cx - dp(density, 2.6f), centerY - dp(density, 10.6f), r, p4)
                canvas.drawCircle(cx + dp(density, 2.6f), centerY - dp(density, 10.6f), r, p4)
                canvas.drawCircle(cx + dp(density, 7.2f), centerY - dp(density, 9.6f), r, p4)
            }

            "pixel_fan" -> {
                val fanPath = Path().apply {
                    moveTo(cx, cy)
                    lineTo(cx - dp(density, 7.5f), cy - dp(density, 9f))
                    quadTo(cx, cy - dp(density, 13.5f), cx + dp(density, 7.5f), cy - dp(density, 9f))
                    close()
                }
                canvas.drawPath(fanPath, wifiMutedPaint)
                val ratio = (sim.wifiLevel / 4f).coerceIn(0.2f, 1f)
                val activePath = Path().apply {
                    moveTo(cx, cy)
                    lineTo(cx - dp(density, 7.5f * ratio), cy - dp(density, 9f * ratio))
                    quadTo(cx, cy - dp(density, 13.5f * ratio), cx + dp(density, 7.5f * ratio), cy - dp(density, 9f * ratio))
                    close()
                }
                canvas.drawPath(activePath, wifiFgPaint)
            }

            else -> {
                val sw = when (config.wifiStyle) {
                    "ios_solid" -> dp(density, 2.1f)
                    "minimal_bars" -> dp(density, 1.3f)
                    else -> dp(density, 1.65f)
                }
                val arcFg = Paint(wifiFgPaint).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = sw
                    strokeCap = if (config.wifiStyle == "sharp_chevron") Paint.Cap.SQUARE else Paint.Cap.ROUND
                }
                val arcMuted = Paint(wifiMutedPaint).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = sw
                    strokeCap = arcFg.strokeCap
                }
                for (arcIdx in 1..3) {
                    val r = dp(density, arcIdx * 3.1f + 0.8f)
                    val p = if (arcIdx < sim.wifiLevel) arcFg else arcMuted
                    canvas.drawArc(cx - r, cy - r, cx + r, cy + r, -135f, 90f, false, p)
                }
                canvas.drawCircle(cx, cy, dp(density, 1.25f), if (sim.wifiLevel >= 1) wifiFgPaint else wifiMutedPaint)
            }
        }
        if (needsTransform) {
            canvas.restore()
        }
        val scaledW = w * wifiScale
        val wifiStd = resolveVisibleWifiStandard(config, sim)
        if (wifiStd.isNotEmpty()) {
            val wbOv = config.wifiBadgeStyle
            val wbScale = wbOv.scale.coerceIn(0.65f, 1.50f)
            val wbOffsetXPx = dp(density, wbOv.offsetXDp.coerceIn(-16, 16).toFloat())
            val wbOffsetYPx = dp(density, wbOv.offsetYDp.coerceIn(-6, 6).toFloat())
            val badgePaint = Paint(wifiFgPaint).apply {
                if (wbOv.colorMode == "custom") {
                    color = safeColor(wbOv.customColor, wifiFgPaint.color)
                }
                style = Paint.Style.FILL
                textSize = dp(density, (if (wifiStd.length >= 2) 6.2f else 7.1f) * wbScale * resolveFontScale(config, StatusBarFontSlot.GENERAL))
                typeface = resolveStatusTypeface(config, 800, StatusBarFontSlot.GENERAL)
                letterSpacing = resolveFontSpacing(config, -0.04f, StatusBarFontSlot.GENERAL)
                textAlign = Paint.Align.RIGHT
            }
            val badgeRight = rightEdge - scaledW + dp(density, 2.2f * wifiScale) + wifiOffsetXPx + wbOffsetXPx
            val badgeY = height / 2f - dp(density, 1.4f * wifiScale) + wifiOffsetYPx + wbOffsetYPx
            canvas.drawText(wifiStd, badgeRight, badgeY, badgePaint)
            val extraW = (if (wifiStd.length >= 2) dp(density, 6.2f) else dp(density, 3.6f)) * wbScale
            return rightEdge - scaledW - extraW
        }
        return rightEdge - scaledW
    }

    fun resolveVisibleWifiStandard(config: StatusBarConfig, sim: SimulationState): String {
        if (!config.showWifiStandard || !sim.wifiEnabled) return ""
        val std = sim.wifiStandard.trim().uppercase(Locale.US)
        if (std.isEmpty()) return ""
        if (config.wifiStandardMinGen == "6_plus" && std != "6" && std != "6E" && std != "7") {
            return ""
        }
        return std
    }

    private const val SYSTEM_ICON_BASELINE_DP = 13.5f
    private const val PACK_ICON_BASELINE_DP = 15.5f

    private fun drawLeftSystemIconsCluster(
        canvas: Canvas,
        rightEdge: Float,
        height: Float,
        density: Float,
        config: StatusBarConfig,
        sim: SimulationState,
        fgPaint: Paint,
        excludeSpeed: Boolean = false,
        onlySpeed: Boolean = false,
        speedPillBackdrop: Boolean = false
    ): Float {
        val sys = config.systemIcons
        val sysTf = resolveStatusTypeface(config, sys.fontWeight, StatusBarFontSlot.GENERAL)
        val sysFontScale = resolveFontScale(config, StatusBarFontSlot.GENERAL)
        val sysStroke = sys.strokeWidth.coerceIn(0.8f, 2.6f)
        val gap = dp(density, max(2.5f, config.iconSpacing.coerceIn(0, 16) * 0.72f))
        var cursorX = rightEdge
        val cy = height / 2f

        val baseSysColor = if (sys.colorMode == "custom") {
            safeColor(sys.customColor, fgPaint.color)
        } else {
            fgPaint.color
        }
        val sysBaseScale = sys.baseSizeScale.coerceIn(0.70f, 1.40f)
        val sysBaseOffsetYDp = sys.offsetYDp.coerceIn(-6, 6)

        val strokeP = Paint(fgPaint).apply {
            color = baseSysColor
            style = Paint.Style.STROKE
            strokeWidth = dp(density, sysStroke)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            alpha = 250
        }
        val solidP = Paint(fgPaint).apply {
            color = baseSysColor
            style = Paint.Style.FILL
            alpha = 250
        }

        // Order right-to-left (to the left of Wi-Fi / Signal / Battery) using the user's configured left-to-right iconOrder
        val resolvedOrder = normalizeSystemIconOrder(sys.iconOrder)
        var drewAny = false

        val activeIconPack = BuiltInIconPacks.findPack(sys.iconStyle)
        val packStrokeScale = (sysStroke / 1.5f).coerceIn(0.65f, 1.55f)

        fun drawStyledSystemIcon(
            iconId: String,
            drawBody: (
                rightAnchor: Float,
                iconStrokeP: Paint,
                iconSolidP: Paint,
                iconColor: Int,
                drawPackAt: (key: String, rightX: Float) -> Float
            ) -> Float
        ) {
            val perOv = sys.perIconStyles[iconId] ?: IconStyleOverride()
            val effScale = (sysBaseScale * perOv.scale.coerceIn(0.65f, 1.50f)).coerceIn(0.45f, 2.10f)
            val effOffsetXPx = dp(density, perOv.offsetXDp.coerceIn(-16, 16).toFloat())
            val effOffsetYPx = dp(density, (sysBaseOffsetYDp + perOv.offsetYDp.coerceIn(-6, 6)).toFloat())
            val iconColor = if (perOv.colorMode == "custom") {
                safeColor(perOv.customColor, baseSysColor)
            } else {
                baseSysColor
            }
            val iconStrokeP = if (iconColor == baseSysColor) strokeP else Paint(strokeP).apply {
                color = iconColor
                alpha = 250
            }
            val iconSolidP = if (iconColor == baseSysColor) solidP else Paint(solidP).apply {
                color = iconColor
                alpha = 250
            }
            val rightAnchor = cursorX
            val drawPackAt: (String, Float) -> Float = { key, rightX ->
                val pack = activeIconPack
                val glyph = pack?.systemIcons?.get(key)
                if (glyph != null) {
                    val boxPx = dp(density, PACK_ICON_BASELINE_DP)
                    val left = rightX - boxPx
                    BuiltInIconPacks.drawVectorGlyph(
                        canvas = canvas,
                        glyph = glyph,
                        left = left,
                        top = cy - boxPx / 2f,
                        targetW = boxPx,
                        targetH = boxPx,
                        tintPaint = if (perOv.colorMode == "custom" || sys.colorMode == "custom") {
                            iconSolidP
                        } else {
                            BuiltInIconPacks.tintPaintFor(pack, iconSolidP)
                        },
                        strokeScale = packStrokeScale
                    )
                    boxPx
                } else {
                    0f
                }
            }

            val needsTransform = abs(effScale - 1f) > 0.005f || abs(effOffsetXPx) > 0.25f || abs(effOffsetYPx) > 0.25f
            if (needsTransform) {
                canvas.save()
                canvas.translate(rightAnchor + effOffsetXPx, cy + effOffsetYPx)
                canvas.scale(effScale, effScale)
                canvas.translate(-rightAnchor, -cy)
            }
            val unscaledW = drawBody(rightAnchor, iconStrokeP, iconSolidP, iconColor, drawPackAt)
            if (needsTransform) {
                canvas.restore()
            }
            if (unscaledW > 0f) {
                cursorX = rightAnchor - unscaledW * effScale - gap
                drewAny = true
            }
        }

        for (iconId in resolvedOrder.asReversed()) {
            if (onlySpeed && iconId != "speed") continue
            if (excludeSpeed && iconId == "speed") continue
            when (iconId) {
                "airplane" -> if (sys.showAirplane && sim.airplaneMode) {
                    drawStyledSystemIcon("airplane") { rightAnchor, _, iconSolidP, _, drawPackAt ->
                        val packW = drawPackAt("airplane", rightAnchor)
                        if (packW > 0f) {
                            packW
                        } else {
                            val size = dp(density, SYSTEM_ICON_BASELINE_DP)
                            val left = rightAnchor - size
                            val cx = left + size / 2f
                            val planePath = Path().apply {
                                moveTo(cx, cy - dp(density, 5.8f))
                                lineTo(cx + dp(density, 1.3f), cy - dp(density, 1.4f))
                                lineTo(cx + dp(density, 6.2f), cy + dp(density, 1.2f))
                                lineTo(cx + dp(density, 6.2f), cy + dp(density, 2.6f))
                                lineTo(cx + dp(density, 1.2f), cy + dp(density, 1.1f))
                                lineTo(cx + dp(density, 1.0f), cy + dp(density, 4.3f))
                                lineTo(cx + dp(density, 2.8f), cy + dp(density, 5.4f))
                                lineTo(cx + dp(density, 2.8f), cy + dp(density, 6.3f))
                                lineTo(cx, cy + dp(density, 5.6f))
                                lineTo(cx - dp(density, 2.8f), cy + dp(density, 6.3f))
                                lineTo(cx - dp(density, 2.8f), cy + dp(density, 5.4f))
                                lineTo(cx - dp(density, 1.0f), cy + dp(density, 4.3f))
                                lineTo(cx - dp(density, 1.2f), cy + dp(density, 1.1f))
                                lineTo(cx - dp(density, 6.2f), cy + dp(density, 2.6f))
                                lineTo(cx - dp(density, 6.2f), cy + dp(density, 1.2f))
                                lineTo(cx - dp(density, 1.3f), cy - dp(density, 1.4f))
                                close()
                            }
                            canvas.drawPath(planePath, iconSolidP)
                            size
                        }
                    }
                }

                "hotspot" -> if (sys.showHotspot && sim.hotspotActive) {
                    drawStyledSystemIcon("hotspot") { rightAnchor, iconStrokeP, iconSolidP, _, drawPackAt ->
                        val packW = drawPackAt("hotspot", rightAnchor)
                        if (packW > 0f) {
                            packW
                        } else {
                            val size = dp(density, SYSTEM_ICON_BASELINE_DP)
                            val left = rightAnchor - size
                            val cx = left + size / 2f
                            canvas.drawCircle(cx, cy + dp(density, 0.5f), dp(density, 1.55f), iconSolidP)
                            val rInner = dp(density, 3.6f)
                            val rOuter = dp(density, 5.8f)
                            canvas.drawArc(cx - rInner, cy - rInner + dp(density, 0.5f), cx + rInner, cy + rInner + dp(density, 0.5f), 145f, 250f, false, iconStrokeP)
                            canvas.drawArc(cx - rOuter, cy - rOuter + dp(density, 0.5f), cx + rOuter, cy + rOuter + dp(density, 0.5f), 145f, 250f, false, iconStrokeP)
                            size
                        }
                    }
                }

                "battery_saver" -> if (sys.showBatterySaver && sim.isPowerSaving) {
                    drawStyledSystemIcon("battery_saver") { rightAnchor, iconStrokeP, _, _, drawPackAt ->
                        val packW = drawPackAt("battery_saver", rightAnchor)
                        if (packW > 0f) {
                            packW
                        } else {
                            val w = dp(density, 12.2f)
                            val h = dp(density, 13.0f)
                            val left = rightAnchor - w
                            val cx = left + w / 2f
                            val shield = Path().apply {
                                moveTo(cx, cy - h / 2f)
                                lineTo(left + w, cy - h * 0.28f)
                                lineTo(left + w, cy + h * 0.08f)
                                quadTo(left + w, cy + h * 0.44f, cx, cy + h / 2f)
                                quadTo(left, cy + h * 0.44f, left, cy + h * 0.08f)
                                lineTo(left, cy - h * 0.28f)
                                close()
                            }
                            canvas.drawPath(shield, iconStrokeP)
                            val plusR = dp(density, 2.5f)
                            canvas.drawLine(cx - plusR, cy, cx + plusR, cy, iconStrokeP)
                            canvas.drawLine(cx, cy - plusR, cx, cy + plusR, iconStrokeP)
                            w
                        }
                    }
                }

                "vpn" -> if (sys.showVpn && sim.vpnActive) {
                    drawStyledSystemIcon("vpn") { rightAnchor, iconStrokeP, _, _, drawPackAt ->
                        val packW = drawPackAt("vpn", rightAnchor)
                        if (packW > 0f) {
                            packW
                        } else {
                            val w = dp(density, SYSTEM_ICON_BASELINE_DP)
                            val left = rightAnchor - w
                            val ringR = dp(density, 3.0f)
                            val ringCx = left + ringR + dp(density, 0.5f)
                            canvas.drawCircle(ringCx, cy, ringR, iconStrokeP)
                            val shaftStart = ringCx + ringR
                            val shaftEnd = rightAnchor - dp(density, 0.5f)
                            canvas.drawLine(shaftStart, cy, shaftEnd, cy, iconStrokeP)
                            canvas.drawLine(shaftEnd - dp(density, 2.7f), cy, shaftEnd - dp(density, 2.7f), cy + dp(density, 2.8f), iconStrokeP)
                            canvas.drawLine(shaftEnd - dp(density, 0.4f), cy, shaftEnd - dp(density, 0.4f), cy + dp(density, 3.1f), iconStrokeP)
                            w
                        }
                    }
                }

                "volume" -> if (sys.showVolume && sim.volumeMode != "normal") {
                    drawStyledSystemIcon("volume") { rightAnchor, iconStrokeP, iconSolidP, _, drawPackAt ->
                        val volumeKey = if (sim.volumeMode == "mute") "volume_mute" else "volume_vibrate"
                        val packW = drawPackAt(volumeKey, rightAnchor)
                        if (packW > 0f) {
                            packW
                        } else {
                            val w = dp(density, SYSTEM_ICON_BASELINE_DP)
                            val left = rightAnchor - w
                            if (sim.volumeMode == "mute") {
                                val speaker = Path().apply {
                                    moveTo(left + dp(density, 1.2f), cy - dp(density, 2.6f))
                                    lineTo(left + dp(density, 4.1f), cy - dp(density, 2.6f))
                                    lineTo(left + dp(density, 7.6f), cy - dp(density, 5.4f))
                                    lineTo(left + dp(density, 7.6f), cy + dp(density, 5.4f))
                                    lineTo(left + dp(density, 4.1f), cy + dp(density, 2.6f))
                                    lineTo(left + dp(density, 1.2f), cy + dp(density, 2.6f))
                                    close()
                                }
                                canvas.drawPath(speaker, iconSolidP)
                                val sx1 = left + dp(density, 9.0f)
                                val sx2 = left + dp(density, 12.6f)
                                val sy1 = cy - dp(density, 2.1f)
                                val sy2 = cy + dp(density, 2.1f)
                                canvas.drawLine(sx1, sy1, sx2, sy2, iconStrokeP)
                                canvas.drawLine(sx2, sy1, sx1, sy2, iconStrokeP)
                            } else {
                                // Vibrate phone + crisp waves matching uniform 13.5dp baseline
                                val pw = dp(density, 5.0f)
                                val ph = dp(density, 11.4f)
                                val pLeft = left + (w - pw) / 2f
                                canvas.drawRoundRect(
                                    pLeft, cy - ph / 2f, pLeft + pw, cy + ph / 2f,
                                    dp(density, 1.15f), dp(density, 1.15f), iconSolidP
                                )
                                val vibOffset = dp(density, 2.55f)
                                canvas.drawLine(pLeft - vibOffset, cy - dp(density, 3.6f), pLeft - vibOffset, cy + dp(density, 3.6f), iconStrokeP)
                                canvas.drawLine(pLeft + pw + vibOffset, cy - dp(density, 3.6f), pLeft + pw + vibOffset, cy + dp(density, 3.6f), iconStrokeP)
                            }
                            w
                        }
                    }
                }

                "dnd" -> if (sys.showDnd && sim.dndActive) {
                    drawStyledSystemIcon("dnd") { rightAnchor, _, iconSolidP, _, drawPackAt ->
                        val packW = drawPackAt("dnd", rightAnchor)
                        if (packW > 0f) {
                            packW
                        } else {
                            val r = dp(density, 6.0f)
                            val left = rightAnchor - r * 2f
                            val cx = left + r
                            val dndPath = Path().apply {
                                fillType = Path.FillType.EVEN_ODD
                                addCircle(cx, cy, r, Path.Direction.CW)
                                addRoundRect(
                                    cx - dp(density, 3.4f), cy - dp(density, 0.95f),
                                    cx + dp(density, 3.4f), cy + dp(density, 0.95f),
                                    dp(density, 0.6f), dp(density, 0.6f),
                                    Path.Direction.CW
                                )
                            }
                            canvas.drawPath(dndPath, iconSolidP)
                            r * 2f
                        }
                    }
                }

                "bluetooth" -> if (sys.showBluetooth && sim.bluetoothConnected) {
                    drawStyledSystemIcon("bluetooth") { rightAnchor, iconStrokeP, iconSolidP, iconColor, drawPackAt ->
                        var localX = rightAnchor
                        if (shouldShowBluetoothBattery(config, sim)) {
                            val pct = sim.bluetoothBatteryLevel.coerceIn(0, 100)
                            val btBatColor = when {
                                pct <= 15 -> Color.parseColor("#EF4444")
                                pct <= 25 -> Color.parseColor("#F59E0B")
                                else -> iconColor
                            }
                            val style = sys.bluetoothBatteryStyle
                            val innerGap = dp(density, 1.8f)

                            fun drawMiniVerticalBar() {
                                val bodyW = dp(density, 4.6f)
                                val bodyH = dp(density, 9.6f)
                                val nubW = dp(density, 2.2f)
                                val nubH = dp(density, 1.1f)
                                val bodyLeft = localX - bodyW
                                val bodyTop = cy - bodyH / 2f + dp(density, 0.5f)
                                val bodyBottom = bodyTop + bodyH
                                val corner = dp(density, 1.0f)

                                val nubPaint = Paint(iconSolidP).apply {
                                    color = iconColor
                                    alpha = 215
                                }
                                canvas.drawRoundRect(
                                    bodyLeft + (bodyW - nubW) / 2f,
                                    bodyTop - nubH,
                                    bodyLeft + (bodyW + nubW) / 2f,
                                    bodyTop + dp(density, 0.25f),
                                    dp(density, 0.5f),
                                    dp(density, 0.5f),
                                    nubPaint
                                )

                                val trackPaint = Paint(iconSolidP).apply {
                                    color = iconColor
                                    alpha = 42
                                }
                                canvas.drawRoundRect(
                                    bodyLeft, bodyTop, localX, bodyBottom,
                                    corner, corner, trackPaint
                                )

                                val outlinePaint = Paint(iconStrokeP).apply {
                                    color = iconColor
                                    alpha = 210
                                    strokeWidth = dp(density, 0.95f)
                                }
                                canvas.drawRoundRect(
                                    bodyLeft, bodyTop, localX, bodyBottom,
                                    corner, corner, outlinePaint
                                )

                                val pad = dp(density, 1.05f)
                                val availH = (bodyH - pad * 2f).coerceAtLeast(1f)
                                val fillH = (availH * (pct / 100f)).coerceAtLeast(if (pct > 0) dp(density, 1.1f) else 0f)
                                if (fillH > 0f) {
                                    val fillPaint = Paint(iconSolidP).apply {
                                        color = btBatColor
                                        alpha = 255
                                    }
                                    canvas.drawRoundRect(
                                        bodyLeft + pad,
                                        bodyBottom - pad - fillH,
                                        localX - pad,
                                        bodyBottom - pad,
                                        dp(density, 0.5f),
                                        dp(density, 0.5f),
                                        fillPaint
                                    )
                                }
                                localX = bodyLeft - innerGap
                            }

                            fun drawCompactPercent() {
                                val label = "$pct%"
                                val txtPaint = Paint(iconSolidP).apply {
                                    color = btBatColor
                                    alpha = 248
                                    textSize = dp(density, 8.2f * sysFontScale)
                                    typeface = resolveStatusTypeface(config, max(sys.fontWeight, 600), StatusBarFontSlot.GENERAL)
                                    letterSpacing = resolveFontSpacing(config, -0.02f, StatusBarFontSlot.GENERAL)
                                    textAlign = Paint.Align.RIGHT
                                }
                                canvas.drawText(label, localX, centeredBaselineY(cy, txtPaint), txtPaint)
                                localX -= txtPaint.measureText(label) + dp(density, 1.6f)
                            }

                            when (style) {
                                "ring" -> {
                                    val ringDiameter = dp(density, 10.6f)
                                    val ringRadius = dp(density, 4.55f)
                                    val ringStroke = dp(density, 1.3f)
                                    val ringLeft = localX - ringDiameter
                                    val ringCx = ringLeft + ringDiameter / 2f
                                    val trackPaint = Paint(iconStrokeP).apply {
                                        color = iconColor
                                        alpha = 60
                                        strokeWidth = ringStroke
                                    }
                                    canvas.drawCircle(ringCx, cy, ringRadius, trackPaint)

                                    val arcPaint = Paint(iconStrokeP).apply {
                                        color = btBatColor
                                        alpha = 255
                                        strokeWidth = ringStroke
                                        strokeCap = Paint.Cap.ROUND
                                    }
                                    val sweep = 360f * (pct / 100f)
                                    if (sweep > 0.5f) {
                                        canvas.drawArc(
                                            ringCx - ringRadius,
                                            cy - ringRadius,
                                            ringCx + ringRadius,
                                            cy + ringRadius,
                                            -90f,
                                            sweep,
                                            false,
                                            arcPaint
                                        )
                                    }
                                    val innerTxt = Paint(iconSolidP).apply {
                                        color = btBatColor
                                        alpha = 248
                                        textSize = dp(density, (if (pct >= 100) 4.1f else 4.9f) * sysFontScale.coerceIn(0.85f, 1.10f))
                                        typeface = resolveStatusTypeface(config, 700, StatusBarFontSlot.GENERAL)
                                        letterSpacing = resolveFontSpacing(config, -0.05f, StatusBarFontSlot.GENERAL)
                                        textAlign = Paint.Align.CENTER
                                    }
                                    canvas.drawText(
                                        pct.toString(),
                                        ringCx,
                                        centeredBaselineY(cy, innerTxt),
                                        innerTxt
                                    )
                                    localX = ringLeft - innerGap
                                }
                                "percent" -> drawCompactPercent()
                                "bar_percent" -> {
                                    drawCompactPercent()
                                    drawMiniVerticalBar()
                                }
                                else -> drawMiniVerticalBar()
                            }
                        }
                        val packW = drawPackAt("bluetooth", localX)
                        if (packW > 0f) {
                            localX -= packW
                        } else {
                            val w = dp(density, 10.2f)
                            val left = localX - w
                            val cx = left + w / 2f
                            val halfH = dp(density, 6.0f)
                            val wing = dp(density, 3.7f)
                            val btPath = Path().apply {
                                moveTo(cx - wing, cy - halfH * 0.48f)
                                lineTo(cx + wing, cy + halfH * 0.48f)
                                lineTo(cx, cy + halfH)
                                lineTo(cx, cy - halfH)
                                lineTo(cx + wing, cy - halfH * 0.48f)
                                lineTo(cx - wing, cy + halfH * 0.48f)
                            }
                            canvas.drawPath(btPath, iconStrokeP)
                            localX = left
                        }
                        rightAnchor - localX
                    }
                }

                "alarm" -> if (sys.showAlarm && sim.alarmActive) {
                    drawStyledSystemIcon("alarm") { rightAnchor, iconStrokeP, _, _, drawPackAt ->
                        val packW = drawPackAt("alarm", rightAnchor)
                        if (packW > 0f) {
                            packW
                        } else {
                            val w = dp(density, 13.0f)
                            val r = dp(density, 5.1f)
                            val left = rightAnchor - w
                            val cx = left + w / 2f
                            val clockCy = cy + dp(density, 0.7f)
                            canvas.drawCircle(cx, clockCy, r, iconStrokeP)
                            canvas.drawLine(cx, clockCy, cx, clockCy - dp(density, 2.7f), iconStrokeP)
                            canvas.drawLine(cx, clockCy, cx + dp(density, 2.3f), clockCy + dp(density, 0.9f), iconStrokeP)
                            canvas.drawLine(cx - dp(density, 5.1f), clockCy - dp(density, 4.1f), cx - dp(density, 2.8f), clockCy - dp(density, 5.9f), iconStrokeP)
                            canvas.drawLine(cx + dp(density, 5.1f), clockCy - dp(density, 4.1f), cx + dp(density, 2.8f), clockCy - dp(density, 5.9f), iconStrokeP)
                            w
                        }
                    }
                }

                "rotation" -> if (shouldShowRotationIcon(config, sim)) {
                    drawStyledSystemIcon("rotation") { rightAnchor, iconStrokeP, iconSolidP, _, drawPackAt ->
                        val packW = drawPackAt("rotation", rightAnchor)
                        if (packW > 0f) {
                            packW
                        } else {
                        val boxW = dp(density, SYSTEM_ICON_BASELINE_DP)
                        val left = rightAnchor - boxW
                        val cx = left + boxW / 2f
                        val ringStroke = Paint(iconStrokeP).apply {
                            strokeWidth = max(dp(density, 1.15f), iconStrokeP.strokeWidth * 0.92f)
                            strokeCap = Paint.Cap.ROUND
                            strokeJoin = Paint.Join.ROUND
                        }
                        val detailStroke = Paint(iconStrokeP).apply {
                            strokeWidth = max(dp(density, 1.0f), iconStrokeP.strokeWidth * 0.78f)
                            strokeCap = Paint.Cap.ROUND
                            strokeJoin = Paint.Join.ROUND
                        }

                        fun drawArcArrowHead(angleDeg: Float, radiusPx: Float) {
                            val rad = Math.toRadians(angleDeg.toDouble())
                            val cosA = cos(rad).toFloat()
                            val sinA = sin(rad).toFloat()
                            val tipX = cx + radiusPx * cosA
                            val tipY = cy + radiusPx * sinA
                            val tx = -sinA
                            val ty = cosA
                            val back = dp(density, 2.55f)
                            val spread = dp(density, 1.75f)
                            val arrowPath = Path().apply {
                                moveTo(tipX + tx * dp(density, 0.55f), tipY + ty * dp(density, 0.55f))
                                lineTo(tipX - tx * back + cosA * spread, tipY - ty * back + sinA * spread)
                                lineTo(tipX - tx * back - cosA * spread, tipY - ty * back - sinA * spread)
                                close()
                            }
                            canvas.drawPath(arrowPath, iconSolidP)
                        }

                        if (!sim.autoRotateEnabled) {
                            // Rotation Lock: circular arrow arc enclosing a crisp centered padlock
                            val r = dp(density, 5.55f)
                            val arcRect = RectF(cx - r, cy - r, cx + r, cy + r)
                            canvas.drawArc(arcRect, -55f, 285f, false, ringStroke)
                            drawArcArrowHead(230f, r)

                            val bodyW = dp(density, 5.1f)
                            val bodyH = dp(density, 3.7f)
                            val bodyTop = cy - dp(density, 0.35f)
                            canvas.drawRoundRect(
                                cx - bodyW / 2f,
                                bodyTop,
                                cx + bodyW / 2f,
                                bodyTop + bodyH,
                                dp(density, 0.85f),
                                dp(density, 0.85f),
                                iconSolidP
                            )
                            val shackleR = dp(density, 1.45f)
                            val shackleRect = RectF(
                                cx - shackleR,
                                bodyTop - dp(density, 2.5f),
                                cx + shackleR,
                                bodyTop + dp(density, 0.45f)
                            )
                            canvas.drawArc(shackleRect, 180f, 180f, false, detailStroke)
                            canvas.drawLine(
                                cx - shackleR, bodyTop - dp(density, 1.0f),
                                cx - shackleR, bodyTop + dp(density, 0.25f),
                                detailStroke
                            )
                            canvas.drawLine(
                                cx + shackleR, bodyTop - dp(density, 1.0f),
                                cx + shackleR, bodyTop + dp(density, 0.25f),
                                detailStroke
                            )
                        } else {
                            // Auto-Rotate ON: dual circular opposing arrows around a crisp upright phone
                            val r = dp(density, 5.65f)
                            val arcRect = RectF(cx - r, cy - r, cx + r, cy + r)
                            canvas.drawArc(arcRect, -152f, 118f, false, ringStroke)
                            drawArcArrowHead(-34f, r)
                            canvas.drawArc(arcRect, 28f, 118f, false, ringStroke)
                            drawArcArrowHead(146f, r)

                            val phoneW = dp(density, 3.8f)
                            val phoneH = dp(density, 5.6f)
                            canvas.drawRoundRect(
                                cx - phoneW / 2f,
                                cy - phoneH / 2f,
                                cx + phoneW / 2f,
                                cy + phoneH / 2f,
                                dp(density, 0.85f),
                                dp(density, 0.85f),
                                detailStroke
                            )
                            canvas.drawCircle(cx, cy + phoneH / 2f - dp(density, 1.25f), dp(density, 0.52f), iconSolidP)
                        }
                        boxW
                        }
                    }
                }

                "nfc" -> if (sys.showNfc && sim.nfcActive) {
                    drawStyledSystemIcon("nfc") { rightAnchor, iconStrokeP, iconSolidP, _, drawPackAt ->
                        val packW = drawPackAt("nfc", rightAnchor)
                        if (packW > 0f) {
                            packW
                        } else {
                            val size = dp(density, 12.6f)
                            val left = rightAnchor - size
                            canvas.drawRoundRect(
                                left, cy - size / 2f, rightAnchor, cy + size / 2f,
                                dp(density, 2.4f), dp(density, 2.4f), iconStrokeP
                            )
                            val nTxt = Paint(iconSolidP).apply {
                                textSize = dp(density, 9.0f)
                                typeface = sysTf
                                textAlign = Paint.Align.CENTER
                            }
                            canvas.drawText("N", left + size / 2f, centeredBaselineY(cy, nTxt), nTxt)
                            size
                        }
                    }
                }

                "speed" -> {
                    val speedVisibleNow = shouldShowNetworkSpeed(config, sim)
                    val speedOnline = shouldReserveNetworkSpeedWidth(config, sim)
                    val effectiveSpeedAlpha = when {
                        speedVisibleNow -> sim.speedAlpha.coerceIn(0f, 1f)
                        speedOnline && sim.speedAlpha in 0.01f..0.985f -> sim.speedAlpha.coerceIn(0f, 1f)
                        else -> 0f
                    }
                    if (effectiveSpeedAlpha > 0.01f) {
                        fun scaleAlpha(baseAlpha: Int): Int =
                            (baseAlpha * effectiveSpeedAlpha).roundToInt().coerceIn(0, 255)

                        val sp = sys.speedStyle
                        val downKbps = sim.netSpeedDownKbps.coerceAtLeast(0f)
                        val upKbps = sim.netSpeedUpKbps.coerceAtLeast(0f)
                        val totalKbps = max(sim.netSpeedKbps.coerceAtLeast(0f), downKbps + upKbps)
                        val primaryKbps = when (sp.mode) {
                            "download_only" -> downKbps
                            "upload_only" -> upKbps
                            "dynamic" -> if (upKbps > downKbps) upKbps else downKbps
                            else -> totalKbps
                        }
                        val usePill = speedPillBackdrop || sp.showPillBackdrop
                        val speedFontScale = resolveFontScale(config, StatusBarFontSlot.NETWORK_SPEED)
                        val sizeScale = sp.fontSizeScale.coerceIn(0.75f, 1.35f) * speedFontScale
                        val speedTf = resolveStatusTypeface(
                            config,
                            if (sp.fontWeight in 300..800) sp.fontWeight else sys.fontWeight,
                            StatusBarFontSlot.NETWORK_SPEED
                        )
                        val speedColor = resolveSpeedColor(sp, primaryKbps, fgPaint.color)
                        val speedCy = cy + dp(density, sp.offsetYDp.coerceIn(-4, 4).toFloat())
                        val halfLineGap = dp(density, sp.lineSpacingDp.coerceIn(-1.5f, 2.5f) * 0.5f)

                        fun drawTinyTriangle(cxTri: Float, cyTri: Float, pointingUp: Boolean, active: Boolean) {
                            val halfW = dp(density, 2.15f * sizeScale)
                            val halfH = dp(density, 1.55f * sizeScale)
                            val triPath = Path().apply {
                                if (pointingUp) {
                                    moveTo(cxTri, cyTri - halfH)
                                    lineTo(cxTri + halfW, cyTri + halfH)
                                    lineTo(cxTri - halfW, cyTri + halfH)
                                } else {
                                    moveTo(cxTri, cyTri + halfH)
                                    lineTo(cxTri + halfW, cyTri - halfH)
                                    lineTo(cxTri - halfW, cyTri - halfH)
                                }
                                close()
                            }
                            val triPaint = Paint(solidP).apply {
                                color = speedColor
                                alpha = scaleAlpha(if (active) 248 else 82)
                            }
                            canvas.drawPath(triPath, triPaint)
                        }

                        val pillPadX = dp(density, 4.5f)
                        val pillH = dp(density, (14.6f * sizeScale).coerceIn(13.0f, 19.0f))

                        fun drawPillBackdropIfNeeded(contentWidth: Float): Float {
                            if (!usePill) return cursorX
                            val pillW = max(dp(density, 28f), contentWidth + pillPadX * 2f)
                            val pillLeft = cursorX - pillW
                            val pillTop = speedCy - pillH / 2f
                            val pillRad = dp(density, 5.5f)
                            val pillFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                color = if (sim.darkBackdrop) {
                                    Color.argb(scaleAlpha(48), 255, 255, 255)
                                } else {
                                    Color.argb(scaleAlpha(30), 15, 23, 42)
                                }
                                style = Paint.Style.FILL
                            }
                            val pillStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                color = if (sim.darkBackdrop) {
                                    Color.argb(scaleAlpha(46), 255, 255, 255)
                                } else {
                                    Color.argb(scaleAlpha(28), 15, 23, 42)
                                }
                                style = Paint.Style.STROKE
                                strokeWidth = dp(density, 0.65f)
                            }
                            canvas.drawRoundRect(pillLeft, pillTop, cursorX, pillTop + pillH, pillRad, pillRad, pillFill)
                            canvas.drawRoundRect(pillLeft, pillTop, cursorX, pillTop + pillH, pillRad, pillRad, pillStroke)
                            return pillLeft
                        }

                        val drawnWidth: Float = if (sp.mode == "split_stacked") {
                            val topStr = formatCompactSplitSpeed(downKbps, sp.unitFormat)
                            val botStr = formatCompactSplitSpeed(upKbps, sp.unitFormat)
                            val linePaint = Paint(solidP).apply {
                                color = speedColor
                                textSize = dp(density, (if (usePill) 6.9f else 7.2f) * sizeScale)
                                typeface = speedTf
                                letterSpacing = resolveFontSpacing(config, -0.03f, StatusBarFontSlot.NETWORK_SPEED)
                                textAlign = Paint.Align.RIGHT
                                alpha = scaleAlpha(248)
                            }
                            val botPaint = Paint(linePaint).apply {
                                alpha = scaleAlpha(if (upKbps >= 0.05f) 242 else 185)
                            }
                            val textW = max(linePaint.measureText(topStr), botPaint.measureText(botStr))
                            val arrowColW = if (sp.showArrows) dp(density, 5.6f * sizeScale) else 0f
                            val contentW = textW + arrowColW
                            val pillLeft = drawPillBackdropIfNeeded(contentW)
                            val rightContentEdge = if (usePill) {
                                pillLeft + ((cursorX - pillLeft) + contentW) / 2f
                            } else {
                                cursorX
                            }
                            val textRight = rightContentEdge - arrowColW
                            val topBaseline = speedCy - dp(density, 0.9f * sizeScale) - halfLineGap
                            val botBaseline = speedCy + dp(density, 5.7f * sizeScale) + halfLineGap
                            canvas.drawText(topStr, textRight, topBaseline, linePaint)
                            canvas.drawText(botStr, textRight, botBaseline, botPaint)
                            if (sp.showArrows) {
                                val triCx = rightContentEdge - dp(density, 2.3f * sizeScale)
                                drawTinyTriangle(
                                    cxTri = triCx,
                                    cyTri = topBaseline - dp(density, 2.4f * sizeScale),
                                    pointingUp = false,
                                    active = downKbps >= 0.05f
                                )
                                drawTinyTriangle(
                                    cxTri = triCx,
                                    cyTri = botBaseline - dp(density, 2.4f * sizeScale),
                                    pointingUp = true,
                                    active = upKbps >= 0.05f
                                )
                            }
                            if (usePill) (cursorX - pillLeft) else contentW
                        } else if (sp.layout == "single_line") {
                            val (numStr, unitStr) = formatSpeedParts(primaryKbps, sp.unitFormat)
                            val fullStr = "$numStr $unitStr"
                            val singlePaint = Paint(solidP).apply {
                                color = speedColor
                                textSize = dp(density, (if (usePill) 8.4f else 8.9f) * sizeScale)
                                typeface = speedTf
                                letterSpacing = resolveFontSpacing(config, -0.02f, StatusBarFontSlot.NETWORK_SPEED)
                                textAlign = Paint.Align.RIGHT
                                alpha = scaleAlpha(250)
                            }
                            val textW = singlePaint.measureText(fullStr)
                            val arrowColW = if (sp.showArrows) dp(density, 6.2f * sizeScale) else 0f
                            val contentW = textW + arrowColW
                            val pillLeft = drawPillBackdropIfNeeded(contentW)
                            val rightContentEdge = if (usePill) {
                                pillLeft + ((cursorX - pillLeft) + contentW) / 2f
                            } else {
                                cursorX
                            }
                            val textRight = rightContentEdge - arrowColW
                            canvas.drawText(fullStr, textRight, centeredBaselineY(speedCy, singlePaint), singlePaint)
                            if (sp.showArrows) {
                                val triCx = rightContentEdge - dp(density, 2.5f * sizeScale)
                                val upActive = when (sp.mode) {
                                    "download_only" -> false
                                    "upload_only" -> upKbps >= 0.05f
                                    "dynamic" -> upKbps > downKbps && upKbps >= 0.05f
                                    else -> upKbps >= 0.05f
                                }
                                val downActive = when (sp.mode) {
                                    "upload_only" -> false
                                    "download_only" -> downKbps >= 0.05f
                                    "dynamic" -> downKbps >= upKbps && downKbps >= 0.05f
                                    else -> downKbps >= 0.05f
                                }
                                drawTinyTriangle(triCx, speedCy - dp(density, 2.2f * sizeScale), pointingUp = true, active = upActive)
                                drawTinyTriangle(triCx, speedCy + dp(density, 2.2f * sizeScale), pointingUp = false, active = downActive)
                            }
                            if (usePill) (cursorX - pillLeft) else contentW
                        } else {
                            // Classic 2-line stacked: value on top, unit on bottom
                            val (topStr, unitStr) = formatSpeedParts(primaryKbps, sp.unitFormat)
                            val topPaint = Paint(solidP).apply {
                                color = speedColor
                                textSize = dp(density, (if (usePill) 7.8f else 8.2f) * sizeScale)
                                typeface = speedTf
                                letterSpacing = resolveFontSpacing(config, -0.02f, StatusBarFontSlot.NETWORK_SPEED)
                                textAlign = if (usePill && !sp.showArrows) Paint.Align.CENTER else Paint.Align.RIGHT
                                alpha = scaleAlpha(250)
                            }
                            val unitPaint = Paint(solidP).apply {
                                color = speedColor
                                textSize = dp(density, (if (usePill) 6.6f else 7.0f) * sizeScale)
                                typeface = speedTf
                                letterSpacing = resolveFontSpacing(config, 0f, StatusBarFontSlot.NETWORK_SPEED)
                                textAlign = if (usePill && !sp.showArrows) Paint.Align.CENTER else Paint.Align.RIGHT
                                alpha = scaleAlpha(225)
                            }
                            val textW = max(topPaint.measureText(topStr), unitPaint.measureText(unitStr))
                            val arrowColW = if (sp.showArrows) dp(density, 6.0f * sizeScale) else 0f
                            val contentW = textW + arrowColW
                            val pillLeft = drawPillBackdropIfNeeded(contentW)
                            val topBaseline = speedCy - dp(density, (if (usePill) 0.7f else 0.8f) * sizeScale) - halfLineGap
                            val botBaseline = speedCy + dp(density, (if (usePill) 5.8f else 6.2f) * sizeScale) + halfLineGap
                            if (usePill && !sp.showArrows) {
                                val pillCx = pillLeft + (cursorX - pillLeft) / 2f
                                canvas.drawText(topStr, pillCx, topBaseline, topPaint)
                                canvas.drawText(unitStr, pillCx, botBaseline, unitPaint)
                            } else {
                                val rightContentEdge = if (usePill) {
                                    pillLeft + ((cursorX - pillLeft) + contentW) / 2f
                                } else {
                                    cursorX
                                }
                                val textRight = rightContentEdge - arrowColW
                                canvas.drawText(topStr, textRight, topBaseline, topPaint)
                                canvas.drawText(unitStr, textRight, botBaseline, unitPaint)
                                if (sp.showArrows) {
                                    val triCx = rightContentEdge - dp(density, 2.4f * sizeScale)
                                    val upActive = when (sp.mode) {
                                        "download_only" -> false
                                        "upload_only" -> upKbps >= 0.05f
                                        "dynamic" -> upKbps > downKbps && upKbps >= 0.05f
                                        else -> upKbps >= 0.05f
                                    }
                                    val downActive = when (sp.mode) {
                                        "upload_only" -> false
                                        "download_only" -> downKbps >= 0.05f
                                        "dynamic" -> downKbps >= upKbps && downKbps >= 0.05f
                                        else -> downKbps >= 0.05f
                                    }
                                    drawTinyTriangle(triCx, speedCy - dp(density, 2.4f * sizeScale), pointingUp = true, active = upActive)
                                    drawTinyTriangle(triCx, speedCy + dp(density, 2.4f * sizeScale), pointingUp = false, active = downActive)
                                }
                            }
                            if (usePill) (cursorX - pillLeft) else contentW
                        }
                        cursorX -= (drawnWidth + gap) * effectiveSpeedAlpha
                        drewAny = true
                    }
                }
            }
        }
        return if (drewAny) cursorX + gap else cursorX
    }

    private data class BuiltInLogoDef(
        val vw: Float,
        val vh: Float,
        val aspectRatio: Float,
        val fillPaths: List<String>,
        val strokePaths: List<Pair<String, Float>>,
        val evenOdd: Boolean
    )

    private val BUILT_IN_LOGOS_MAP: Map<String, BuiltInLogoDef> = mapOf(
        "batman" to BuiltInLogoDef(24f, 14f, 1.72f, listOf("M 10.4 2.0 L 11.0 4.2 L 13.0 4.2 L 13.6 2.0 L 14.1 4.6 Q 18.2 5.4 23.4 2.4 C 21.8 6.0 20.8 8.2 18.6 9.8 Q 16.9 7.8 15.1 10.4 Q 13.5 8.5 12.0 12.4 Q 10.5 8.5 8.9 10.4 Q 7.1 7.8 5.4 9.8 C 3.2 8.2 2.2 6.0 0.6 2.4 Q 5.8 5.4 9.9 4.6 Z"), listOf(), false),
        "spiderman" to BuiltInLogoDef(24f, 24f, 1f, listOf("M 12 6.4 C 13.2 6.4 13.9 7.4 13.5 8.8 C 13.2 9.5 12.7 10.0 12 10.0 C 11.3 10.0 10.8 9.5 10.5 8.8 C 10.1 7.4 10.8 6.4 12 6.4 Z", "M 12 10.4 C 13.8 10.4 14.8 12.4 14.2 14.9 C 13.7 17.1 12.8 18.7 12 19.8 C 11.2 18.7 10.3 17.1 9.8 14.9 C 9.2 12.4 10.2 10.4 12 10.4 Z"), listOf(Pair("M 13.1 9.4 L 16.5 6.0 L 15.6 2.4", 1.55f), Pair("M 13.6 10.6 L 18.6 7.8 L 20.1 4.2", 1.55f), Pair("M 13.7 12.0 L 19.4 11.8 L 21.0 16.2", 1.55f), Pair("M 13.2 13.3 L 17.6 16.0 L 16.6 21.2", 1.55f), Pair("M 10.9 9.4 L 7.5 6.0 L 8.4 2.4", 1.55f), Pair("M 10.4 10.6 L 5.4 7.8 L 3.9 4.2", 1.55f), Pair("M 10.3 12.0 L 4.6 11.8 L 3.0 16.2", 1.55f), Pair("M 10.8 13.3 L 6.4 16.0 L 7.4 21.2", 1.55f)), false),
        "nike" to BuiltInLogoDef(24f, 14f, 1.72f, listOf("M 23.0 2.4 L 8.0 8.6 C 5.5 9.6 3.9 8.6 4.5 6.1 C 4.8 4.9 5.6 3.7 6.5 2.6 C 3.8 4.4 1.3 7.5 1.6 10.2 C 2.0 12.7 4.5 13.3 7.7 12.0 L 23.0 2.4 Z"), listOf(), false),
        "lightning" to BuiltInLogoDef(24f, 24f, 0.9f, listOf("M 14.2 1.8 L 4.8 13.4 L 11.2 13.4 L 9.6 22.2 L 19.2 10.4 L 12.8 10.4 Z"), listOf(), false),
        "crown" to BuiltInLogoDef(24f, 20f, 1.2f, listOf("M 2.8 14.8 L 1.8 5.2 L 7.4 9.2 L 12.0 2.6 L 16.6 9.2 L 22.2 5.2 L 21.2 14.8 Z", "M 3.2 16.4 L 20.8 16.4 L 20.8 18.4 L 3.2 18.4 Z"), listOf(), false),
        "flame" to BuiltInLogoDef(24f, 24f, 0.92f, listOf("M 12.5 2.0 C 12.5 2.0 19.0 6.8 19.0 13.2 C 19.0 17.6 15.9 21.2 12.0 21.2 C 8.1 21.2 5.0 17.6 5.0 13.2 C 5.0 10.1 6.7 7.6 8.2 5.9 C 8.2 8.2 9.4 9.7 10.5 9.7 C 10.0 7.2 10.6 4.3 12.5 2.0 Z"), listOf(), false),
        "skull" to BuiltInLogoDef(24f, 24f, 1f, listOf("M 12 2.6 C 6.9 2.6 3.6 6.0 3.6 10.6 C 3.6 13.4 5.1 15.6 7.3 16.8 L 7.3 19.8 C 7.3 20.7 8.0 21.4 8.9 21.4 L 15.1 21.4 C 16.0 21.4 16.7 20.7 16.7 19.8 L 16.7 16.8 C 18.9 15.6 20.4 13.4 20.4 10.6 C 20.4 6.0 17.1 2.6 12 2.6 Z M 9.0 9.4 C 10.1 9.4 11.0 10.3 11.0 11.4 C 11.0 12.5 10.1 13.4 9.0 13.4 C 7.9 13.4 7.0 12.5 7.0 11.4 C 7.0 10.3 7.9 9.4 9.0 9.4 Z M 15.0 9.4 C 16.1 9.4 17.0 10.3 17.0 11.4 C 17.0 12.5 16.1 13.4 15.0 13.4 C 13.9 13.4 13.0 12.5 13.0 11.4 C 13.0 10.3 13.9 9.4 15.0 9.4 Z M 12.0 13.8 L 13.3 16.0 L 10.7 16.0 Z"), listOf(), true),
        "star" to BuiltInLogoDef(24f, 24f, 1f, listOf("M 12 1.8 L 14.5 9.5 L 22.2 12 L 14.5 14.5 L 12 22.2 L 9.5 14.5 L 1.8 12 L 9.5 9.5 Z"), listOf(), false),
        "galaxy" to BuiltInLogoDef(24f, 18f, 1.34f, listOf("M 12 5.4 C 14.0 5.4 15.6 7.0 15.6 9.0 C 15.6 11.0 14.0 12.6 12.0 12.6 C 10.0 12.6 8.4 11.0 8.4 9.0 C 8.4 7.0 10.0 5.4 12.0 5.4 Z"), listOf(Pair("M 2.2 12.8 C 1.2 10.6 5.2 7.4 11.0 5.8 C 16.8 4.2 21.8 4.6 22.2 6.6 C 22.6 8.6 18.4 11.6 12.6 13.2 C 6.8 14.8 2.8 14.6 2.2 12.8 Z", 1.75f)), false),
        // AncientOS tri-node organic emblem (Credit: AncientOS)
        "ancient" to BuiltInLogoDef(
            24f, 22f, 1.08f,
            listOf(
                // Organic connected 3-lobe cluster (top, left, right-mid, bottom)
                "M 11.5 2.0 C 13.4 2.0 14.8 3.4 14.8 5.2 C 14.8 6.4 14.0 7.4 13.1 8.1 C 12.5 8.6 12.1 9.2 12.5 9.8 C 13.0 10.6 14.4 10.1 15.6 9.4 C 16.4 8.9 17.3 8.6 18.2 8.6 C 20.1 8.6 21.5 10.0 21.5 11.8 C 21.5 13.6 20.1 15.0 18.2 15.0 C 17.0 15.0 16.0 14.3 15.1 13.7 C 14.2 13.1 13.1 13.6 13.0 14.6 C 12.9 15.3 13.8 16.0 14.2 17.0 C 14.6 18.8 13.3 20.4 11.5 20.4 C 9.6 20.4 8.2 19.0 8.2 17.2 C 8.2 15.8 9.2 14.7 9.6 13.7 C 9.9 12.9 9.1 12.2 8.1 12.8 C 7.2 13.4 6.2 14.1 5.0 14.1 C 3.1 14.1 1.7 12.7 1.7 10.9 C 1.7 9.1 3.1 7.7 5.0 7.7 C 6.4 7.7 7.5 8.5 8.5 8.9 C 9.4 9.3 10.2 8.5 9.8 7.5 C 9.4 6.7 8.2 6.2 8.2 5.2 C 8.2 3.4 9.6 2.0 11.5 2.0 Z",
                // Crisp bottom-right satellite node
                "M 19.0 15.6 C 20.5 15.6 21.8 16.9 21.8 18.4 C 21.8 19.9 20.5 21.2 19.0 21.2 C 17.5 21.2 16.2 19.9 16.2 18.4 C 16.2 16.9 17.5 15.6 19.0 15.6 Z M 19.0 17.1 C 18.3 17.1 17.7 17.7 17.7 18.4 C 17.7 19.1 18.3 19.7 19.0 19.7 C 19.7 19.7 20.3 19.1 20.3 18.4 C 20.3 17.7 19.7 17.1 19.0 17.1 Z"
            ),
            listOf(),
            true
        )
    )

    private val customLogoCache = android.util.LruCache<String, Bitmap>(4)
    private val failedLogoKeys = java.util.Collections.synchronizedSet(LinkedHashSet<String>())

    private fun recordFailedLogoKey(key: String) {
        synchronized(failedLogoKeys) {
            if (failedLogoKeys.size >= 16) {
                val it = failedLogoKeys.iterator()
                if (it.hasNext()) {
                    it.next()
                    it.remove()
                }
            }
            failedLogoKeys.add(key)
        }
    }

    private fun decodeCustomLogoBitmap(dataUrl: String?): Bitmap? {
        if (dataUrl.isNullOrBlank() || dataUrl.length > 1_500_000) return null
        val cached = customLogoCache.get(dataUrl)
        if (cached != null && !cached.isRecycled) {
            return cached
        }
        if (failedLogoKeys.contains(dataUrl)) return null
        return try {
            val comma = dataUrl.indexOf(',')
            val b64 = if (comma >= 0) dataUrl.substring(comma + 1) else dataUrl
            val bytes = Base64.decode(b64, Base64.DEFAULT)
            if (bytes.size > 1_048_576) {
                recordFailedLogoKey(dataUrl)
                return null
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                recordFailedLogoKey(dataUrl)
                return null
            }
            var sample = 1
            while ((bounds.outWidth / sample) > 256 || (bounds.outHeight / sample) > 256) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            if (bmp != null) {
                customLogoCache.put(dataUrl, bmp)
            } else {
                recordFailedLogoKey(dataUrl)
            }
            bmp
        } catch (_: Throwable) {
            recordFailedLogoKey(dataUrl)
            null
        }
    }

    fun measureCustomLogoWidthDp(config: StatusBarConfig): Float {
        val sizeDp = config.customLogo.size.coerceIn(12, 26).toFloat()
        if (config.customLogo.logoId == "mode_text") {
            val label = config.customLogo.customBadgeText.trim().take(16)
            if (label.isNotEmpty()) {
                val estCharDp = (sizeDp * 0.44f).coerceIn(5.4f, 8.2f)
                return (label.length * estCharDp + 12f).coerceIn(22f, 96f)
            }
        }
        if (config.customLogo.logoId == "custom_image") {
            return sizeDp
        }
        val packEmblem = BuiltInIconPacks.findPack(config.customLogo.logoId)?.emblem
        if (packEmblem != null) {
            return sizeDp * (packEmblem.viewportWidth / max(1f, packEmblem.viewportHeight))
        }
        val def = BUILT_IN_LOGOS_MAP[config.customLogo.logoId] ?: BUILT_IN_LOGOS_MAP["batman"]!!
        return sizeDp * def.aspectRatio
    }

    fun measureStandaloneLogoWidthPx(density: Float, config: StatusBarConfig): Int {
        val wDp = measureCustomLogoWidthDp(config) + 8f
        val maxW = if (config.customLogo.logoId == "mode_text") 108f else 64f
        return dp(density, wDp.coerceIn(20f, maxW)).roundToInt()
    }

    fun resolveDatePattern(formatId: String, customPattern: String = "EEE, MMM d"): String = when (formatId) {
        "day_month_d" -> "EEE d MMM"
        "day_month" -> "d MMM"
        "month_day" -> "MMM d"
        "day_short_num" -> "EEE M/d"
        "numeric_date" -> "M/d"
        "numeric_eu" -> "d/M"
        "numeric_full" -> "MM/dd/yy"
        "iso_short" -> "yyyy-MM-dd"
        "day_short" -> "EEE"
        "day_only" -> "EEEE"
        "custom" -> customPattern.trim().take(32).ifBlank { "EEE, MMM d" }
        else -> "EEE, MMM d"
    }

    fun isValidDatePattern(pattern: String): Boolean {
        val trimmed = pattern.trim()
        if (trimmed.isEmpty()) return false
        return try {
            formatDateWithPattern(trimmed, currentReusableDate())
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun formatDateForPreview(formatId: String, customPattern: String = "EEE, MMM d"): String {
        val pattern = resolveDatePattern(formatId, customPattern)
        val now = currentReusableDate()
        return try {
            formatDateWithPattern(pattern, now).ifBlank { "Mon, Nov 23" }
        } catch (_: Throwable) {
            try {
                formatDateWithPattern("EEE, MMM d", now)
            } catch (_: Throwable) {
                "Mon, Nov 23"
            }
        }
    }

    fun measureLeftClusterHeightPx(
        density: Float,
        config: StatusBarConfig,
        baseStatusBarHeightPx: Int
    ): Int {
        val dualClock = config.usesDualLeftClock()
        if (!dualClock) return baseStatusBarHeightPx
        // Match the exact right-side dual overlay height so Row 1 and Row 2 share identical Y coordinates across both sides
        return measureHeightPx(density, config, baseStatusBarHeightPx)
    }

    private const val LIVE_PILL_TRANSITION_MS = 180L
    @Volatile
    private var lastRenderedPillSig: String = ""
    @Volatile
    private var lastPillChangeUptimeMs: Long = 0L
    @Volatile
    private var lastPillTextOverflowed: Boolean = false

    private fun livePillSignature(pill: LiveNotificationPill): String =
        "${pill.notificationKey}|${pill.packageName}|${pill.category.name}|${pill.stackIndex}|${pill.text.take(28)}|${pill.sportsScore?.statusText?.take(12).orEmpty()}"

    fun livePillNeedsSmoothTick(pill: LiveNotificationPill?): Boolean {
        if (pill == null) {
            lastRenderedPillSig = ""
            lastPillTextOverflowed = false
            return false
        }
        val now = SystemClock.uptimeMillis()
        val sig = livePillSignature(pill)
        if (sig != lastRenderedPillSig) {
            lastRenderedPillSig = sig
            lastPillChangeUptimeMs = now
            lastPillTextOverflowed = false
            return true
        }
        if (now - lastPillChangeUptimeMs < LIVE_PILL_TRANSITION_MS + 80L) return true
        if (pill.isMedia && pill.isPlayingMedia) return true
        if (hasPulsingLiveDot(pill)) return true
        if (pill.chronometerBaseMs == 0L && (lastPillTextOverflowed || pill.text.trim().length > 10)) return true
        return false
    }

    private fun hasPulsingLiveDot(pill: LiveNotificationPill): Boolean =
        pill.category == LivePillCategory.SCREEN_RECORDING ||
            pill.category == LivePillCategory.VOICE_RECORDER ||
            pill.category == LivePillCategory.CALL ||
            (pill.category == LivePillCategory.SPORTS && (pill.sportsScore?.isLive ?: true) && pill.sportsScore?.isFinal != true)

    private fun formatLivePillRawText(pill: LiveNotificationPill): String {
        if (pill.chronometerBaseMs > 0L) {
            val nowMs = System.currentTimeMillis()
            val deltaMs = if (pill.chronometerCountDown) {
                (pill.chronometerBaseMs - nowMs).coerceAtLeast(0L)
            } else {
                (nowMs - pill.chronometerBaseMs).coerceAtLeast(0L)
            }
            val totalSec = if (pill.chronometerCountDown) {
                (deltaMs + 999L) / 1000L
            } else {
                deltaMs / 1000L
            }
            val hrs = totalSec / 3600L
            val mins = (totalSec % 3600L) / 60L
            val secs = totalSec % 60L
            return if (hrs > 0L) {
                String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
            } else {
                String.format(Locale.US, "%02d:%02d", mins, secs)
            }
        }
        return pill.text.trim().replace('\n', ' ').replace(MULTI_SPACE_REGEX, " ")
    }

    private fun formatLivePillText(pill: LiveNotificationPill): String {
        val raw = formatLivePillRawText(pill)
        return if (raw.length > 20) raw.take(19).trimEnd() + "\u2026" else raw
    }

    private fun ensureReadablePillBg(color: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(color or 0xFF000000.toInt(), hsv)
        if (hsv[2] < 0.28f) hsv[2] = 0.42f
        if (hsv[1] < 0.18f && hsv[2] > 0.85f) hsv[2] = 0.78f
        return Color.HSVToColor(248, hsv)
    }

    private fun blendRgb(color: Int, target: Int, ratio: Float): Int {
        val r = ratio.coerceIn(0f, 1f)
        val inv = 1f - r
        val red = (Color.red(color) * inv + Color.red(target) * r).toInt().coerceIn(0, 255)
        val green = (Color.green(color) * inv + Color.green(target) * r).toInt().coerceIn(0, 255)
        val blue = (Color.blue(color) * inv + Color.blue(target) * r).toInt().coerceIn(0, 255)
        return Color.argb(Color.alpha(color), red, green, blue)
    }

    private fun measureLivePillWidthPx(
        density: Float,
        rowScale: Float,
        notifBaseDp: Float,
        fontWeight: Int,
        pill: LiveNotificationPill,
        densityScale: Float = 1.0f,
        config: StatusBarConfig = StatusBarConfig(),
        maxPillDp: Float = 156f
    ): Float {
        val pillDensity = densityScale.coerceIn(0.75f, 1.45f)
        val pillH = dp(density, (notifBaseDp * 1.10f).coerceIn(12.5f, 22.5f)) * rowScale
        val iconSz = pillH * 0.65f
        val padH = dp(density, 5.8f * pillDensity) * rowScale
        val innerGap = dp(density, 3.6f * pillDensity) * rowScale
        val hasEq = pill.isMedia && pill.isPlayingMedia
        val hasPulse = !hasEq && hasPulsingLiveDot(pill)
        val eqExtraW = if (hasEq) innerGap * 0.85f + dp(density, 8.2f * pillDensity) * rowScale else 0f
        val pulseExtraW = if (hasPulse) innerGap * 0.75f + dp(density, 4.8f * pillDensity) * rowScale else 0f
        val stackExtraW = if (pill.stackCount > 1) innerGap * 0.75f + dp(density, 3.2f * pillDensity) * rowScale else 0f
        val rawLabel = formatLivePillRawText(pill)
        if (rawLabel.isBlank()) {
            return (padH * 2f + iconSz + eqExtraW + pulseExtraW + stackExtraW)
                .coerceIn(pillH, dp(density, maxPillDp))
        }
        val pillFontScale = resolveFontScale(config, StatusBarFontSlot.LIVE_PILL)
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = dp(density, (notifBaseDp * 0.68f).coerceIn(8.5f, 14f) * pillFontScale) * rowScale
            typeface = resolveStatusTypeface(config, (fontWeight + 100).coerceIn(500, 800), StatusBarFontSlot.LIVE_PILL)
            letterSpacing = resolveFontSpacing(config, -0.01f, StatusBarFontSlot.LIVE_PILL)
        }
        val textW = textPaint.measureText(rawLabel)
        return (padH * 2f + iconSz + innerGap + textW + eqExtraW + pulseExtraW + stackExtraW)
            .coerceIn(pillH, dp(density, maxPillDp))
    }

    private data class LiveStripLayout(
        val pillWidthPx: Float,
        val showEqOrPulse: Boolean,
        val showStackDots: Boolean,
        val showText: Boolean,
        val visibleStaticCount: Int,
        val showOverflowDot: Boolean,
        val totalWidthPx: Float
    )

    private fun resolveLiveStripLayout(
        density: Float,
        rowScale: Float,
        notifBaseDp: Float,
        iconSpacingDp: Float,
        fontWeight: Int,
        densityScale: Float,
        config: StatusBarConfig,
        livePill: LiveNotificationPill?,
        staticCount: Int,
        overflowCount: Int,
        maxPillDp: Float,
        availableWidthPx: Float
    ): LiveStripLayout {
        val iconW = dp(density, notifBaseDp) * rowScale
        val gap = dp(density, max(2.5f, iconSpacingDp * 0.68f) * densityScale) * rowScale
        val dotDiam = dp(density, (notifBaseDp * 0.29f).coerceIn(3.6f, 6.0f)) * rowScale

        if (livePill == null) {
            if (staticCount <= 0 && overflowCount <= 0) {
                return LiveStripLayout(0f, false, false, false, 0, false, 0f)
            }
            if (!availableWidthPx.isFinite()) {
                val hasDot = overflowCount > 0
                val totalW = staticCount * iconW +
                    max(0, staticCount - 1) * gap +
                    (if (hasDot) (if (staticCount > 0) gap else 0f) + dotDiam else 0f)
                return LiveStripLayout(0f, false, false, false, staticCount, hasDot, totalW)
            }
            var chosenN = 0
            var chosenDot = overflowCount > 0 || staticCount > 0
            var chosenW = if (chosenDot) dotDiam else 0f
            for (n in staticCount downTo 0) {
                val hasDot = overflowCount > 0 || staticCount > n
                val w = n * iconW +
                    max(0, n - 1) * gap +
                    (if (hasDot) (if (n > 0) gap else 0f) + dotDiam else 0f)
                if (w <= availableWidthPx + 0.5f || n == 0) {
                    chosenN = n
                    chosenDot = hasDot
                    chosenW = w
                    break
                }
            }
            return LiveStripLayout(0f, false, false, false, chosenN, chosenDot, chosenW)
        }

        val pillDensity = densityScale.coerceIn(0.75f, 1.45f)
        val pillH = dp(density, (notifBaseDp * 1.10f).coerceIn(12.5f, 22.5f)) * rowScale
        val iconSz = pillH * 0.65f
        val padH = dp(density, 5.8f * pillDensity) * rowScale
        val innerGap = dp(density, 3.6f * pillDensity) * rowScale
        val hasEq = livePill.isMedia && livePill.isPlayingMedia
        val hasPulse = !hasEq && hasPulsingLiveDot(livePill)
        val hasStack = livePill.stackCount > 1
        val eqExtraW = if (hasEq) innerGap * 0.85f + dp(density, 8.2f * pillDensity) * rowScale else 0f
        val pulseExtraW = if (hasPulse) innerGap * 0.75f + dp(density, 4.8f * pillDensity) * rowScale else 0f
        val stackExtraW = if (hasStack) innerGap * 0.75f + dp(density, 3.2f * pillDensity) * rowScale else 0f

        val naturalPillW = measureLivePillWidthPx(
            density = density,
            rowScale = rowScale,
            notifBaseDp = notifBaseDp,
            fontWeight = fontWeight,
            pill = livePill,
            densityScale = densityScale,
            config = config,
            maxPillDp = maxPillDp
        )
        val rawLabel = formatLivePillRawText(livePill)
        val iconOnlyW = max(pillH, padH * 1.4f + iconSz)
        val compactEqW = max(iconOnlyW, padH * 2f + iconSz + eqExtraW + pulseExtraW)
        val compactEqStackW = compactEqW + stackExtraW
        val minTextPillW = compactEqStackW + innerGap + dp(density, 14f) * rowScale

        fun trailingWidth(n: Int, hasDot: Boolean): Float {
            return (if (n > 0) gap + n * iconW + max(0, n - 1) * gap else 0f) +
                (if (hasDot) gap + dotDiam else 0f)
        }

        val maxStaticWithPill = staticCount.coerceAtMost(3)
        if (!availableWidthPx.isFinite()) {
            val hasDot = overflowCount > 0 || staticCount > maxStaticWithPill
            val trailW = trailingWidth(maxStaticWithPill, hasDot)
            return LiveStripLayout(
                pillWidthPx = naturalPillW,
                showEqOrPulse = hasEq || hasPulse,
                showStackDots = hasStack,
                showText = rawLabel.isNotBlank(),
                visibleStaticCount = maxStaticWithPill,
                showOverflowDot = hasDot,
                totalWidthPx = naturalPillW + trailW
            )
        }

        // Fit as many notification icons (up to 3) as possible by dynamically shrinking the Live Pill,
        // stepping static icon count down only if even a compact icon-only pill wouldn't fit.
        var chosenN = 0
        var chosenDot = overflowCount > 0 || staticCount > 0
        var chosenTrailW = trailingWidth(0, chosenDot)
        var budgetForPill = (availableWidthPx - chosenTrailW).coerceAtLeast(0f)
        for (n in maxStaticWithPill downTo 0) {
            val hasDot = overflowCount > 0 || staticCount > n
            val trailW = trailingWidth(n, hasDot)
            val pillBudget = availableWidthPx - trailW
            if (pillBudget >= iconOnlyW - 0.5f || n == 0) {
                chosenN = n
                chosenDot = hasDot
                chosenTrailW = trailW
                budgetForPill = pillBudget.coerceAtLeast(0f)
                break
            }
        }

        val cappedPillW = min(naturalPillW, budgetForPill)
        val finalPillW: Float
        val showText: Boolean
        val showEqOrPulse: Boolean
        val showStackDots: Boolean

        if (rawLabel.isNotBlank() && cappedPillW >= minTextPillW) {
            finalPillW = cappedPillW
            showText = true
            showEqOrPulse = hasEq || hasPulse
            showStackDots = hasStack
        } else if ((hasEq || hasPulse || hasStack) && cappedPillW >= compactEqW) {
            val fitStack = hasStack && cappedPillW >= compactEqStackW
            finalPillW = min(
                naturalPillW,
                if (fitStack) compactEqStackW else compactEqW
            ).coerceAtMost(budgetForPill.coerceAtLeast(iconOnlyW))
            showText = false
            showEqOrPulse = hasEq || hasPulse
            showStackDots = fitStack
        } else {
            finalPillW = min(naturalPillW, iconOnlyW)
                .coerceAtMost(max(pillH * 0.92f, budgetForPill))
            showText = false
            showEqOrPulse = false
            showStackDots = false
        }

        return LiveStripLayout(
            pillWidthPx = finalPillW,
            showEqOrPulse = showEqOrPulse,
            showStackDots = showStackDots,
            showText = showText,
            visibleStaticCount = chosenN,
            showOverflowDot = chosenDot,
            totalWidthPx = finalPillW + chosenTrailW
        )
    }

    fun measureLeftClusterWidthPx(
        density: Float,
        config: StatusBarConfig,
        sim: SimulationState,
        liveNotificationCount: Int = 0,
        liveNotificationOverflow: Int = 0,
        liveNotificationPill: LiveNotificationPill? = null,
        maxWidthPx: Int = 0
    ): Int {
        val dualClock = config.usesDualLeftClock()
        val hideAllAlerts = config.dualStatusBar.hideAllNotificationIcons
        val singleRowCustomClock = config.usesSingleRowCustomClock()
        val singleRowNotifs = !dualClock && !hideAllAlerts && config.dualStatusBar.customNotificationIcons
        val singleRowPillActive = !dualClock && config.usesStatusCraftLivePill()
        val wbPos = config.weatherBadge.position
        val hasLeftWeather = config.weatherBadge.enabled && config.weatherBadge.isLeftSide()
        val hasOffLeftLogo = config.customLogo.enabled && config.customLogo.position == "left_of_clock" && !config.isClockOnLeft()
        if (!dualClock && !singleRowNotifs && !singleRowPillActive && !singleRowCustomClock && !hasLeftWeather && !hasOffLeftLogo) {
            return measureStandaloneLogoWidthPx(density, config)
        }
        val scale = config.iconScale.coerceIn(0.75f, 1.35f)
        val densityScale = config.iconRendering.densityScale.coerceIn(0.5f, 1.8f)
        val fontWeight = config.systemIcons.fontWeight.coerceIn(300, 800)
        val notifBaseDp = config.dualStatusBar.clockNotifIconSize.coerceIn(10f, 22f)

        if (!dualClock) {
            val singleScale = (scale * 0.85f).coerceIn(0.60f, 1.15f)
            val itemGapPx = dp(density, 5.5f * densityScale)
            val clockPrefixPx = measureSingleRowClockPrefixPx(density, config, sim) +
                (if (hasOffLeftLogo && !singleRowCustomClock) dp(density, measureCustomLogoWidthDp(config)) else 0f)
            val hasRightLogo = config.customLogo.enabled &&
                (config.customLogo.position == "right_of_clock" || config.customLogo.position == "left_bottom_row")
            val rightLogoWPx = if (hasRightLogo) dp(density, measureCustomLogoWidthDp(config)) else 0f
            val weatherWPx = if (hasLeftWeather) dp(density, measureWeatherBadgeWidthDp(config, sim)) else 0f
            val activePill = if (singleRowPillActive) liveNotificationPill else null
            val effectiveLiveCount = if (singleRowNotifs) liveNotificationCount else 0
            val effectiveLiveOverflow = if (singleRowNotifs) liveNotificationOverflow else 0
            val fallbackExtra = if (singleRowNotifs && activePill == null && liveNotificationPill != null) 1 else 0
            val effectiveStaticCount = effectiveLiveCount + fallbackExtra

            var prefixW = 0f
            if (clockPrefixPx > 0f) {
                prefixW += clockPrefixPx
            }
            if (hasRightLogo) {
                if (prefixW > 0f) prefixW += itemGapPx
                prefixW += rightLogoWPx
            }
            if (hasLeftWeather) {
                if (prefixW > 0f) prefixW += itemGapPx
                prefixW += weatherWPx
            }

            val padPx = dp(density, if (config.overlayMaskBackground) 16f else 8f)
            val startInsetPx = dp(density, if (config.overlayMaskBackground) 8f else 2f)
            val endPadPx = (padPx - startInsetPx).coerceAtLeast(dp(density, 4f))
            val stripPrefixGap = if (prefixW > 0f) itemGapPx else 0f
            val availStripW = if (maxWidthPx > 0) {
                (maxWidthPx.toFloat() - startInsetPx - prefixW - stripPrefixGap - endPadPx).coerceAtLeast(0f)
            } else {
                Float.POSITIVE_INFINITY
            }

            val notifStripWPx = if (!singleRowNotifs && activePill == null) {
                0f
            } else {
                resolveLiveStripLayout(
                    density = density,
                    rowScale = singleScale,
                    notifBaseDp = notifBaseDp,
                    iconSpacingDp = config.iconSpacing.toFloat(),
                    fontWeight = fontWeight,
                    densityScale = densityScale,
                    config = config,
                    livePill = activePill,
                    staticCount = if (activePill != null) effectiveLiveCount else effectiveStaticCount,
                    overflowCount = effectiveLiveOverflow,
                    maxPillDp = 132f,
                    availableWidthPx = availStripW
                ).totalWidthPx
            }
            if (clockPrefixPx <= 0f && notifStripWPx <= 0f && !hasRightLogo && !hasLeftWeather) {
                return measureStandaloneLogoWidthPx(density, config)
            }
            var contentW = prefixW
            if (notifStripWPx > 0f) {
                if (contentW > 0f) contentW += itemGapPx
                contentW += notifStripWPx
            }
            val maxClusterDp = if (singleRowCustomClock || hasLeftWeather) 272f else 206f
            val upperBoundPx = if (maxWidthPx > 0) {
                max(prefixW + padPx, min(dp(density, maxClusterDp), maxWidthPx.toFloat()))
            } else {
                dp(density, maxClusterDp)
            }
            return (contentW + padPx)
                .coerceIn(dp(density, 28f), upperBoundPx.coerceAtLeast(dp(density, 28f)))
                .roundToInt()
        }

        val rowScale = (scale * config.dualStatusBar.rowScale.coerceIn(0.6f, 0.95f)).coerceIn(0.55f, 1.2f)
        val clockFontScale = resolveFontScale(config, StatusBarFontSlot.CLOCK)
        val clockSizeDp = (config.dualStatusBar.clockFontSize.coerceIn(9f, 20f) * scale * clockFontScale).coerceIn(9f, 26f)
        val dateSizeDp = (clockSizeDp * 0.92f).coerceIn(8.5f, 22f)
        val timeWeight = (fontWeight + 100).coerceIn(500, 800)
        val dateWeight = (fontWeight + 50).coerceIn(450, 750)
        val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = dp(density, clockSizeDp)
            typeface = resolveStatusTypeface(config, timeWeight, StatusBarFontSlot.CLOCK)
            letterSpacing = resolveFontSpacing(config, -0.02f, StatusBarFontSlot.CLOCK)
        }
        val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = dp(density, dateSizeDp)
            typeface = resolveStatusTypeface(config, dateWeight, StatusBarFontSlot.CLOCK)
            letterSpacing = resolveFontSpacing(config, -0.01f, StatusBarFontSlot.CLOCK)
        }
        val logoPos = config.customLogo.position
        val hasLeftLogo = config.customLogo.enabled && logoPos == "left_of_clock"
        val hasRightLogo = config.customLogo.enabled && logoPos == "right_of_clock"
        val hasBottomLogo = config.customLogo.enabled && logoPos == "left_bottom_row"
        val hasClockLogo = hasLeftLogo || hasRightLogo || hasBottomLogo
        val logoWPx = if (hasClockLogo) dp(density, measureCustomLogoWidthDp(config)) else 0f
        val itemGapPx = dp(density, 6f * densityScale)
        val logoWithGapPx = if (hasClockLogo) logoWPx + itemGapPx else 0f
        val logoTopW = if (hasLeftLogo || hasRightLogo) logoWithGapPx else 0f
        val logoBottomW = if (hasBottomLogo) logoWithGapPx else 0f
        val weatherWithGapPx = if (hasLeftWeather) dp(density, measureWeatherBadgeWidthDp(config, sim)) * rowScale + itemGapPx else 0f
        val timeWPx = timePaint.measureText(sim.timeText)
        val dateStr = sim.dateText.ifBlank {
            formatDateForPreview(config.dualStatusBar.clockDateFormat, config.dualStatusBar.clockCustomDatePattern)
        }
        val dateWPx = datePaint.measureText(dateStr)

        val activePill = if (config.usesStatusCraftLivePill()) {
            liveNotificationPill
        } else {
            null
        }
        val effectiveLiveCount = if (hideAllAlerts) 0 else liveNotificationCount
        val effectiveLiveOverflow = if (hideAllAlerts) 0 else liveNotificationOverflow
        val fallbackExtra = if (!hideAllAlerts && activePill == null && liveNotificationPill != null) 1 else 0
        val effectiveStaticCount = effectiveLiveCount + fallbackExtra
        val isAlertsBottomLayout = config.dualStatusBar.clockLayout == "clock_date_top_notifs_bottom" ||
            config.dualStatusBar.clockLayout == "ancient_clock_top_alerts_bottom"
        val dualPillMaxDp = if (isAlertsBottomLayout) 156f else 128f

        val weatherBeforeClock = hasLeftWeather && wbPos == "left_of_clock"
        val weatherAfterClock = hasLeftWeather && wbPos == "left_next_to_clock"
        val weatherBottomRow = hasLeftWeather && wbPos == "left_bottom_row"
        val weatherTopW = if (weatherBeforeClock || weatherAfterClock) weatherWithGapPx else 0f
        val weatherBottomW = if (weatherBottomRow) weatherWithGapPx else 0f

        val chipExtraPx = clockChipExtraWidthPx(density, config.dualStatusBar.clockChip)
        val baseStackWPx = when (config.dualStatusBar.clockLayout) {
            "ancient_big_day_clock" -> {
                val now = currentReusableDate()
                val dayNumStr = formatDateWithPattern("dd", now)
                val weekdayStr = formatDateWithPattern("EEE", now)
                val bigDayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = dp(density, (clockSizeDp * 2.15f).coerceIn(21f, 34f))
                    typeface = resolveStatusTypeface(config, (fontWeight - 50).coerceIn(300, 500), StatusBarFontSlot.CLOCK)
                    letterSpacing = resolveFontSpacing(config, -0.04f, StatusBarFontSlot.CLOCK)
                }
                val bigDayW = bigDayPaint.measureText(dayNumStr)
                val weekdayW = datePaint.measureText(weekdayStr)
                val stackColW = max(weekdayW, timeWPx)
                val bigBlockW = bigDayW + dp(density, 5.5f * densityScale) + stackColW + chipExtraPx
                bigBlockW + logoTopW + logoBottomW + weatherTopW + weatherBottomW
            }
            "ancient_clock_top_alerts_bottom" -> max(timeWPx + chipExtraPx + logoTopW + weatherTopW + dp(density, 4f), dp(density, 56f))
            "clock_date_top_notifs_bottom" -> max(timeWPx + itemGapPx + dateWPx + chipExtraPx + logoTopW + weatherTopW, dp(density, 64f))
            "logo_top_clock_bottom" -> max(
                logoTopW + dateWPx + (if (weatherAfterClock) weatherWithGapPx else 0f),
                timeWPx + chipExtraPx + logoBottomW + (if (weatherBeforeClock || weatherBottomRow) weatherWithGapPx else 0f)
            )
            else -> max(timeWPx + chipExtraPx + logoTopW + weatherTopW, logoBottomW + dateWPx + chipExtraPx + weatherBottomW)
        }

        val padPx = dp(density, if (config.overlayMaskBackground) 18f else 10f)
        val startInsetPx = dp(density, if (config.overlayMaskBackground) 8f else 2f)
        val endPadPx = (padPx - startInsetPx).coerceAtLeast(dp(density, 4f))
        val stripStartOffsetPx = if (isAlertsBottomLayout) {
            startInsetPx + logoBottomW + weatherBottomW
        } else {
            startInsetPx + baseStackWPx + itemGapPx
        }
        val availStripW = if (maxWidthPx > 0) {
            (maxWidthPx.toFloat() - stripStartOffsetPx - endPadPx).coerceAtLeast(0f)
        } else {
            Float.POSITIVE_INFINITY
        }

        val notifStripWPx = if (hideAllAlerts && activePill == null) {
            0f
        } else {
            resolveLiveStripLayout(
                density = density,
                rowScale = rowScale,
                notifBaseDp = notifBaseDp,
                iconSpacingDp = config.iconSpacing.toFloat(),
                fontWeight = fontWeight,
                densityScale = densityScale,
                config = config,
                livePill = activePill,
                staticCount = if (activePill != null) effectiveLiveCount else effectiveStaticCount,
                overflowCount = effectiveLiveOverflow,
                maxPillDp = dualPillMaxDp,
                availableWidthPx = availStripW
            ).totalWidthPx
        }

        val sideNotifExtraW = if ((!hideAllAlerts || activePill != null) && notifStripWPx > 0f) itemGapPx + notifStripWPx else 0f
        val rowMaxWPx = if (isAlertsBottomLayout) {
            max(baseStackWPx, notifStripWPx + logoBottomW + weatherBottomW)
        } else {
            baseStackWPx + sideNotifExtraW
        }
        val upperBoundPx = if (maxWidthPx > 0) {
            max(baseStackWPx + padPx, min(dp(density, 296f), maxWidthPx.toFloat()))
        } else {
            dp(density, 296f)
        }
        return (rowMaxWPx + padPx)
            .coerceIn(dp(density, 56f), upperBoundPx.coerceAtLeast(dp(density, 56f)))
            .roundToInt()
    }

    private fun measureSingleRowClockPrefixPx(
        density: Float,
        config: StatusBarConfig,
        sim: SimulationState
    ): Float {
        if (!config.usesSingleRowCustomClock()) return 0f
        val scale = config.iconScale.coerceIn(0.75f, 1.35f)
        val densityScale = config.iconRendering.densityScale.coerceIn(0.5f, 1.8f)
        val fontWeight = config.systemIcons.fontWeight.coerceIn(300, 800)
        val clockFontScale = resolveFontScale(config, StatusBarFontSlot.CLOCK)
        val clockSizeDp = (config.dualStatusBar.clockFontSize.coerceIn(9f, 20f) * scale * clockFontScale).coerceIn(9f, 24f)
        val dateSizeDp = (clockSizeDp * 0.90f).coerceIn(8.5f, 21f)
        val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = dp(density, clockSizeDp)
            typeface = resolveStatusTypeface(config, (fontWeight + 100).coerceIn(500, 800), StatusBarFontSlot.CLOCK)
            letterSpacing = resolveFontSpacing(config, -0.02f, StatusBarFontSlot.CLOCK)
        }
        val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = dp(density, dateSizeDp)
            typeface = resolveStatusTypeface(config, (fontWeight + 50).coerceIn(450, 750), StatusBarFontSlot.CLOCK)
            letterSpacing = resolveFontSpacing(config, -0.01f, StatusBarFontSlot.CLOCK)
        }
        val itemGapPx = dp(density, 5.5f * densityScale)
        var total = 0f
        if (config.customLogo.enabled && config.customLogo.position == "left_of_clock") {
            total += dp(density, measureCustomLogoWidthDp(config)) + itemGapPx
        }
        total += timePaint.measureText(sim.timeText)
        if (config.dualStatusBar.singleRowShowDate) {
            val dateStr = sim.dateText.ifBlank {
                formatDateForPreview(config.dualStatusBar.clockDateFormat, config.dualStatusBar.clockCustomDatePattern)
            }
            total += itemGapPx + datePaint.measureText(dateStr)
        }
        total += clockChipExtraWidthPx(density, config.dualStatusBar.clockChip)
        return total
    }

    fun measureLivePillBoundsInLeftCluster(
        height: Float,
        density: Float,
        config: StatusBarConfig,
        liveNotificationPill: LiveNotificationPill?,
        sim: SimulationState = SimulationState(),
        liveNotificationCount: Int = 0,
        liveNotificationOverflow: Int = 0,
        maxWidthPx: Int = 0
    ): RectF? {
        if (liveNotificationPill == null) return null
        if (!config.usesStatusCraftLivePill()) return null

        val dualClock = config.usesDualLeftClock()
        val hideAllAlerts = config.dualStatusBar.hideAllNotificationIcons
        val densityScale = config.iconRendering.densityScale.coerceIn(0.5f, 1.8f)
        val notifBaseDp = config.dualStatusBar.clockNotifIconSize.coerceIn(10f, 22f)
        val fontWeight = config.systemIcons.fontWeight.coerceIn(300, 800)
        val staticCount = if (hideAllAlerts) 0 else liveNotificationCount
        val overflowCnt = if (hideAllAlerts) 0 else liveNotificationOverflow

        if (!dualClock) {
            val scale = config.iconScale.coerceIn(0.75f, 1.35f)
            val singleScale = (scale * 0.85f).coerceIn(0.60f, 1.15f)
            val itemGap = dp(density, 5.5f * densityScale)
            val wbPos = config.weatherBadge.position
            val hasLeftWeather = config.weatherBadge.enabled && config.weatherBadge.isLeftSide()
            val hasLeftBeforeClockWeather = hasLeftWeather && wbPos == "left_of_clock"
            val hasLeftAfterClockWeather = hasLeftWeather && (wbPos == "left_next_to_clock" || wbPos == "left_bottom_row")
            val hasLeftLeadingLogo = !config.isClockOnLeft() && config.customLogo.enabled && config.customLogo.position == "left_of_clock"
            val hasRightLogo = config.customLogo.enabled &&
                (config.customLogo.position == "right_of_clock" || config.customLogo.position == "left_bottom_row")
            var startX = dp(density, if (config.overlayMaskBackground) 8f else 2f)
            if (hasLeftBeforeClockWeather) {
                startX += dp(density, measureWeatherBadgeWidthDp(config, sim)) + itemGap
            }
            if (hasLeftLeadingLogo) {
                startX += dp(density, measureCustomLogoWidthDp(config)) + itemGap
            }
            val clockPrefix = measureSingleRowClockPrefixPx(density, config, sim)
            if (clockPrefix > 0f) {
                startX += clockPrefix + itemGap
            }
            if (hasRightLogo) {
                startX += dp(density, measureCustomLogoWidthDp(config)) + itemGap
            }
            if (hasLeftAfterClockWeather) {
                startX += dp(density, measureWeatherBadgeWidthDp(config, sim)) + itemGap
            }
            val centerY = height / 2f
            val pillH = dp(density, (notifBaseDp * 1.10f).coerceIn(12.5f, 22.5f)) * singleScale
            val endPadPx = dp(density, if (config.overlayMaskBackground) 8f else 6f)
            val availStripW = if (maxWidthPx > 0) (maxWidthPx.toFloat() - endPadPx - startX).coerceAtLeast(0f) else Float.POSITIVE_INFINITY
            val singleRowNotifs = !hideAllAlerts && config.dualStatusBar.customNotificationIcons
            val pillW = resolveLiveStripLayout(
                density = density,
                rowScale = singleScale,
                notifBaseDp = notifBaseDp,
                iconSpacingDp = config.iconSpacing.toFloat(),
                fontWeight = fontWeight,
                densityScale = densityScale,
                config = config,
                livePill = liveNotificationPill,
                staticCount = if (singleRowNotifs) staticCount else 0,
                overflowCount = if (singleRowNotifs) overflowCnt else 0,
                maxPillDp = 132f,
                availableWidthPx = availStripW
            ).pillWidthPx
            return RectF(
                startX,
                (centerY - pillH / 2f).coerceAtLeast(0f),
                startX + pillW,
                (centerY + pillH / 2f).coerceAtMost(height)
            )
        }

        val (topCenterY, bottomCenterY, rowScale) = resolveDualRowMetrics(height, density, config)
        val isAlertsBottomLayout = config.dualStatusBar.clockLayout == "clock_date_top_notifs_bottom" ||
            config.dualStatusBar.clockLayout == "ancient_clock_top_alerts_bottom"
        val startX = dp(density, if (config.overlayMaskBackground) 8f else 2f)
        val endPadPx = dp(density, if (config.overlayMaskBackground) 10f else 8f)
        val itemGap = dp(density, 6f * densityScale)
        val pillH = dp(density, (notifBaseDp * 1.10f).coerceIn(12.5f, 22.5f)) * rowScale

        if (isAlertsBottomLayout) {
            var pillStartX = startX
            if (config.customLogo.enabled && config.customLogo.position == "left_bottom_row") {
                pillStartX += dp(density, measureCustomLogoWidthDp(config)) + itemGap
            }
            if (config.weatherBadge.enabled && config.weatherBadge.position == "left_bottom_row") {
                pillStartX += dp(density, measureWeatherBadgeWidthDp(config, sim)) * rowScale + itemGap
            }
            val availStripW = if (maxWidthPx > 0) (maxWidthPx.toFloat() - endPadPx - pillStartX).coerceAtLeast(0f) else Float.POSITIVE_INFINITY
            val pillW = resolveLiveStripLayout(
                density = density,
                rowScale = rowScale,
                notifBaseDp = notifBaseDp,
                iconSpacingDp = config.iconSpacing.toFloat(),
                fontWeight = fontWeight,
                densityScale = densityScale,
                config = config,
                livePill = liveNotificationPill,
                staticCount = staticCount,
                overflowCount = overflowCnt,
                maxPillDp = 156f,
                availableWidthPx = availStripW
            ).pillWidthPx
            return RectF(
                pillStartX,
                (bottomCenterY - pillH / 2f).coerceAtLeast(0f),
                pillStartX + pillW,
                (bottomCenterY + pillH / 2f).coerceAtMost(height)
            )
        }

        // Side-alerts Dual Clock layouts: pill sits centered vertically beside the clock/date stack
        val scale = config.iconScale.coerceIn(0.75f, 1.35f)
        val clockFontScale = resolveFontScale(config, StatusBarFontSlot.CLOCK)
        val clockSizeDp = (config.dualStatusBar.clockFontSize.coerceIn(9f, 20f) * scale * clockFontScale).coerceIn(9f, 26f)
        val dateSizeDp = (clockSizeDp * 0.92f).coerceIn(8.5f, 22f)
        val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = dp(density, clockSizeDp)
            typeface = resolveStatusTypeface(config, (fontWeight + 100).coerceIn(500, 800), StatusBarFontSlot.CLOCK)
            letterSpacing = resolveFontSpacing(config, -0.02f, StatusBarFontSlot.CLOCK)
        }
        val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = dp(density, dateSizeDp)
            typeface = resolveStatusTypeface(config, (fontWeight + 50).coerceIn(450, 750), StatusBarFontSlot.CLOCK)
            letterSpacing = resolveFontSpacing(config, -0.01f, StatusBarFontSlot.CLOCK)
        }
        val hasLeftLogo = config.customLogo.enabled && config.customLogo.position == "left_of_clock"
        val hasRightLogo = config.customLogo.enabled && config.customLogo.position == "right_of_clock"
        val hasLeftBottomLogo = config.customLogo.enabled && config.customLogo.position == "left_bottom_row"
        val logoW = if (hasLeftLogo || hasRightLogo || hasLeftBottomLogo) dp(density, measureCustomLogoWidthDp(config)) else 0f
        val wbPos = config.weatherBadge.position
        val hasLeftWeather = config.weatherBadge.enabled && config.weatherBadge.isLeftSide()
        val hasLeftBeforeClockWeather = hasLeftWeather && wbPos == "left_of_clock"
        val hasLeftAfterClockWeather = hasLeftWeather && wbPos == "left_next_to_clock"
        val hasLeftBottomWeather = hasLeftWeather && wbPos == "left_bottom_row"
        val leftWeatherWPx = if (hasLeftWeather) dp(density, measureWeatherBadgeWidthDp(config, sim)) * rowScale else 0f
        val timeW = timePaint.measureText(sim.timeText)
        val dateStr = sim.dateText.ifBlank {
            formatDateForPreview(config.dualStatusBar.clockDateFormat, config.dualStatusBar.clockCustomDatePattern)
        }
        val dateW = datePaint.measureText(dateStr)

        val chipExtraPx = clockChipExtraWidthPx(density, config.dualStatusBar.clockChip)
        val stackWidthPx = when (config.dualStatusBar.clockLayout) {
            "ancient_big_day_clock" -> {
                val now = currentReusableDate()
                val dayNumStr = formatDateWithPattern("dd", now)
                val weekdayStr = formatDateWithPattern("EEE", now)
                val bigDaySpanPx = (bottomCenterY - topCenterY) + dp(density, clockSizeDp * 0.96f)
                val bigDaySizePx = (bigDaySpanPx * 1.15f).coerceIn(dp(density, 21f), dp(density, 36f))
                val bigDayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = bigDaySizePx
                    typeface = resolveStatusTypeface(config, (fontWeight - 50).coerceIn(300, 500), StatusBarFontSlot.CLOCK)
                    letterSpacing = resolveFontSpacing(config, -0.04f, StatusBarFontSlot.CLOCK)
                }
                val weekdayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = dp(density, (clockSizeDp * 0.90f).coerceIn(8.5f, 19f))
                    typeface = resolveStatusTypeface(config, fontWeight.coerceIn(400, 600), StatusBarFontSlot.CLOCK)
                    letterSpacing = resolveFontSpacing(config, -0.01f, StatusBarFontSlot.CLOCK)
                }
                val stackTimePaint = Paint(timePaint).apply {
                    typeface = resolveStatusTypeface(config, fontWeight.coerceIn(400, 650), StatusBarFontSlot.CLOCK)
                }
                var w = 0f
                if (hasLeftBeforeClockWeather) w += leftWeatherWPx + itemGap
                if (hasLeftLogo) w += logoW + itemGap
                w += bigDayPaint.measureText(dayNumStr) + dp(density, 5.5f * densityScale)
                w += max(weekdayPaint.measureText(weekdayStr), stackTimePaint.measureText(sim.timeText)) + chipExtraPx
                if (hasRightLogo || hasLeftBottomLogo) w += itemGap + logoW
                if (hasLeftAfterClockWeather || hasLeftBottomWeather) w += itemGap + leftWeatherWPx
                w
            }
            "logo_top_clock_bottom" -> {
                val row1W = (if (hasLeftLogo || hasRightLogo) logoW + itemGap else 0f) +
                    dateW +
                    (if (hasLeftAfterClockWeather) itemGap + leftWeatherWPx else 0f)
                val row2W = (if (hasLeftBeforeClockWeather) leftWeatherWPx + itemGap else 0f) +
                    timeW + chipExtraPx +
                    (if (hasLeftBottomLogo) itemGap + logoW else 0f) +
                    (if (hasLeftBottomWeather) itemGap + leftWeatherWPx else 0f)
                max(row1W, row2W)
            }
            else -> {
                val row1W = (if (hasLeftBeforeClockWeather) leftWeatherWPx + itemGap else 0f) +
                    (if (hasLeftLogo) logoW + itemGap else 0f) +
                    timeW + chipExtraPx +
                    (if (hasRightLogo) itemGap + logoW else 0f) +
                    (if (hasLeftAfterClockWeather) itemGap + leftWeatherWPx else 0f)
                val row2W = (if (hasLeftBottomLogo) logoW + itemGap else 0f) +
                    dateW + chipExtraPx +
                    (if (hasLeftBottomWeather) itemGap + leftWeatherWPx else 0f)
                max(row1W, row2W)
            }
        }

        val sideStartX = startX + stackWidthPx + itemGap
        val sideCenterY = (topCenterY + bottomCenterY) / 2f
        val availStripW = if (maxWidthPx > 0) (maxWidthPx.toFloat() - endPadPx - sideStartX).coerceAtLeast(0f) else Float.POSITIVE_INFINITY
        val pillW = resolveLiveStripLayout(
            density = density,
            rowScale = rowScale,
            notifBaseDp = notifBaseDp,
            iconSpacingDp = config.iconSpacing.toFloat(),
            fontWeight = fontWeight,
            densityScale = densityScale,
            config = config,
            livePill = liveNotificationPill,
            staticCount = staticCount,
            overflowCount = overflowCnt,
            maxPillDp = 128f,
            availableWidthPx = availStripW
        ).pillWidthPx
        return RectF(
            sideStartX,
            (sideCenterY - pillH / 2f).coerceAtLeast(0f),
            sideStartX + pillW,
            (sideCenterY + pillH / 2f).coerceAtMost(height)
        )
    }

    private fun applyClockTextStyle(
        paint: Paint,
        config: StatusBarConfig,
        adaptiveFg: Int,
        leftX: Float,
        textWidth: Float
    ) {
        val dual = config.dualStatusBar
        when (dual.clockColorMode) {
            "solid" -> {
                paint.shader = null
                paint.color = safeColor(dual.clockCustomColor, adaptiveFg)
                paint.alpha = 255
            }
            "gradient" -> {
                val startC = safeColor(dual.clockCustomColor, Color.parseColor("#38BDF8"))
                val endC = safeColor(dual.clockGradientEndColor, Color.parseColor("#A855F7"))
                paint.color = startC
                paint.alpha = 255
                paint.shader = LinearGradient(
                    leftX,
                    0f,
                    leftX + textWidth.coerceAtLeast(1f),
                    0f,
                    startC,
                    endC,
                    Shader.TileMode.CLAMP
                )
            }
            else -> {
                paint.shader = null
                paint.color = adaptiveFg
                paint.alpha = 255
            }
        }
    }

    private fun applyDateTextStyle(
        paint: Paint,
        config: StatusBarConfig,
        adaptiveFg: Int,
        leftX: Float,
        textWidth: Float,
        defaultAlpha: Int = 248
    ) {
        val dual = config.dualStatusBar
        when (dual.dateColorMode) {
            "custom" -> {
                paint.shader = null
                paint.color = safeColor(dual.dateCustomColor, adaptiveFg)
                paint.alpha = 252
            }
            "adaptive" -> {
                paint.shader = null
                paint.color = adaptiveFg
                paint.alpha = defaultAlpha
            }
            else -> {
                // "match_clock"
                applyClockTextStyle(paint, config, adaptiveFg, leftX, textWidth)
                paint.alpha = if (dual.clockColorMode == "adaptive") defaultAlpha else 250
            }
        }
    }

    private fun clockChipInsetDp(chip: ClockChipConfig): Float {
        if (!chip.enabled) return 0f
        val padH = chip.paddingHorizontalDp.coerceIn(3f, 14f)
        val outerMargin = if (chip.glowEnabled) 2.5f else 1.0f
        return padH + outerMargin
    }

    private fun clockChipExtraWidthDp(chip: ClockChipConfig): Float = clockChipInsetDp(chip) * 2f

    private fun clockChipExtraWidthPx(density: Float, chip: ClockChipConfig): Float =
        dp(density, clockChipExtraWidthDp(chip))

    private fun blendChipColors(c1: Int, c2: Int, ratio: Float): Int {
        val t = ratio.coerceIn(0f, 1f)
        val inv = 1f - t
        val a = (Color.alpha(c1) * inv + Color.alpha(c2) * t).roundToInt().coerceIn(0, 255)
        val r = (Color.red(c1) * inv + Color.red(c2) * t).roundToInt().coerceIn(0, 255)
        val g = (Color.green(c1) * inv + Color.green(c2) * t).roundToInt().coerceIn(0, 255)
        val b = (Color.blue(c1) * inv + Color.blue(c2) * t).roundToInt().coerceIn(0, 255)
        return Color.argb(a, r, g, b)
    }

    private fun createChipLinearGradient(
        rect: RectF,
        angleDeg: Int,
        startColor: Int,
        endColor: Int,
        midColor: Int? = null
    ): LinearGradient {
        val (x0, y0, x1, y1) = when (angleDeg) {
            45 -> floatArrayOf(rect.left, rect.top, rect.right, rect.bottom)
            90 -> floatArrayOf(rect.centerX(), rect.top, rect.centerX(), rect.bottom)
            135 -> floatArrayOf(rect.left, rect.bottom, rect.right, rect.top)
            else -> floatArrayOf(rect.left, rect.centerY(), rect.right, rect.centerY())
        }
        return if (midColor != null) {
            LinearGradient(
                x0, y0, x1, y1,
                intArrayOf(startColor, midColor, endColor),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        } else {
            LinearGradient(x0, y0, x1, y1, startColor, endColor, Shader.TileMode.CLAMP)
        }
    }

    private fun buildClockChipPath(
        rect: RectF,
        shape: String,
        cornerRadiusPx: Float,
        density: Float
    ): Path {
        val path = Path()
        val w = rect.width().coerceAtLeast(1f)
        val h = rect.height().coerceAtLeast(1f)
        val halfMin = min(w, h) / 2f
        when (shape) {
            "rounded" -> {
                val r = cornerRadiusPx.coerceIn(dp(density, 1.5f), halfMin)
                path.addRoundRect(rect, r, r, Path.Direction.CW)
            }
            "sharp" -> {
                val r = dp(density, 1.8f).coerceAtMost(halfMin)
                path.addRoundRect(rect, r, r, Path.Direction.CW)
            }
            "chamfer" -> {
                val cut = (min(w, h) * 0.28f).coerceIn(dp(density, 2.5f), halfMin * 0.85f)
                path.moveTo(rect.left + cut, rect.top)
                path.lineTo(rect.right - cut, rect.top)
                path.lineTo(rect.right, rect.top + cut)
                path.lineTo(rect.right, rect.bottom - cut)
                path.lineTo(rect.right - cut, rect.bottom)
                path.lineTo(rect.left + cut, rect.bottom)
                path.lineTo(rect.left, rect.bottom - cut)
                path.lineTo(rect.left, rect.top + cut)
                path.close()
            }
            "leaf" -> {
                val bigR = halfMin
                val smallR = (halfMin * 0.24f).coerceAtLeast(dp(density, 2.0f))
                path.addRoundRect(
                    rect,
                    floatArrayOf(bigR, bigR, smallR, smallR, bigR, bigR, smallR, smallR),
                    Path.Direction.CW
                )
            }
            "ticket" -> {
                val r = dp(density, 5.0f).coerceAtMost(halfMin * 0.65f)
                val notchR = (h * 0.20f).coerceIn(dp(density, 2.0f), dp(density, 4.5f))
                val cy = rect.centerY()
                path.moveTo(rect.left + r, rect.top)
                path.lineTo(rect.right - r, rect.top)
                path.quadTo(rect.right, rect.top, rect.right, rect.top + r)
                path.lineTo(rect.right, cy - notchR)
                path.arcTo(
                    RectF(rect.right - notchR, cy - notchR, rect.right + notchR, cy + notchR),
                    270f, -180f, false
                )
                path.lineTo(rect.right, rect.bottom - r)
                path.quadTo(rect.right, rect.bottom, rect.right - r, rect.bottom)
                path.lineTo(rect.left + r, rect.bottom)
                path.quadTo(rect.left, rect.bottom, rect.left, rect.bottom - r)
                path.lineTo(rect.left, cy + notchR)
                path.arcTo(
                    RectF(rect.left - notchR, cy - notchR, rect.left + notchR, cy + notchR),
                    90f, -180f, false
                )
                path.lineTo(rect.left, rect.top + r)
                path.quadTo(rect.left, rect.top, rect.left + r, rect.top)
                path.close()
            }
            else -> {
                // "pill"
                path.addRoundRect(rect, halfMin, halfMin, Path.Direction.CW)
            }
        }
        return path
    }

    private fun drawClockChipBackground(
        canvas: Canvas,
        contentLeft: Float,
        contentRight: Float,
        contentTop: Float,
        contentBottom: Float,
        containerHeight: Float,
        density: Float,
        chip: ClockChipConfig,
        adaptiveFg: Int,
        darkBackdrop: Boolean
    ) {
        if (!chip.enabled) return
        val padH = dp(density, chip.paddingHorizontalDp.coerceIn(3f, 14f))
        val padV = dp(density, chip.paddingVerticalDp.coerceIn(1f, 6f))
        val glowMargin = dp(density, if (chip.glowEnabled) 2.2f else 0.8f)
        val rawTop = contentTop - padV
        val rawBottom = contentBottom + padV
        val clampedTop = rawTop.coerceAtLeast(glowMargin)
        val clampedBottom = rawBottom.coerceAtMost((containerHeight - glowMargin).coerceAtLeast(clampedTop + dp(density, 10f)))
        val rect = RectF(
            contentLeft - padH,
            clampedTop,
            contentRight + padH,
            clampedBottom
        )
        val cornerPx = dp(density, chip.cornerRadiusDp.coerceIn(2f, 16f))
        val path = buildClockChipPath(rect, chip.shape, cornerPx, density)

        val fillAlphaInt = ((chip.fillAlpha.coerceIn(0, 100) / 100f) * 255f).roundToInt().coerceIn(0, 255)
        val fillStart = safeColor(chip.fillColor, Color.parseColor("#0B1626"))
        val fillEnd = safeColor(chip.fillGradientEndColor, Color.parseColor("#12284A"))
        val borderStart = safeColor(chip.borderColor, Color.parseColor("#38BDF8"))
        val borderEnd = safeColor(chip.borderGradientEndColor, Color.parseColor("#6366F1"))
        val borderW = dp(density, chip.borderWidthDp.coerceIn(0.6f, 3.2f))
        val glowStrength = chip.glowIntensity.coerceIn(0.1f, 1.0f)

        val adaptiveFillBase = if (darkBackdrop) Color.parseColor("#181A24") else Color.parseColor("#EEF2F7")
        val adaptiveBorderBase = adaptiveFg

        fun buildFillPaint(alphaOverride: Int = fillAlphaInt, auroraMid: Boolean = false): Paint? {
            if (chip.fillMode == "none" || alphaOverride <= 0) return null
            return Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                when (chip.fillMode) {
                    "adaptive" -> {
                        color = adaptiveFillBase
                        alpha = alphaOverride
                    }
                    "gradient" -> {
                        val mid = if (auroraMid) blendChipColors(blendChipColors(fillStart, fillEnd, 0.5f), Color.WHITE, 0.22f) else null
                        shader = createChipLinearGradient(rect, chip.fillGradientAngle, fillStart, fillEnd, mid)
                        alpha = alphaOverride
                    }
                    else -> {
                        color = fillStart
                        alpha = alphaOverride
                    }
                }
            }
        }

        fun buildBorderPaint(strokeW: Float, alphaOverride: Int = 255, fallbackToFill: Boolean = false): Paint? {
            val effectiveMode = if (chip.borderMode == "none" && fallbackToFill && chip.fillMode != "none") {
                chip.fillMode
            } else {
                chip.borderMode
            }
            if (effectiveMode == "none") return null
            val useFillColors = chip.borderMode == "none" && fallbackToFill
            val c0 = if (useFillColors) fillStart else borderStart
            val c1 = if (useFillColors) fillEnd else borderEnd
            val ang = if (useFillColors) chip.fillGradientAngle else chip.borderGradientAngle
            return Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = strokeW
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                when (effectiveMode) {
                    "adaptive" -> {
                        color = adaptiveBorderBase
                        alpha = alphaOverride
                    }
                    "gradient" -> {
                        shader = createChipLinearGradient(rect, ang, c0, c1)
                        alpha = alphaOverride
                    }
                    else -> {
                        color = c0
                        alpha = alphaOverride
                    }
                }
            }
        }

        fun drawLayeredGlow(targetPath: Path, strengthMult: Float = 1f) {
            if (!chip.glowEnabled) return
            val s = (glowStrength * strengthMult).coerceIn(0.05f, 1.25f)
            val passSpecs = arrayOf(
                Pair(borderW + dp(density, 4.4f * s), (42f * s).roundToInt().coerceIn(8, 95)),
                Pair(borderW + dp(density, 2.4f * s), (86f * s).roundToInt().coerceIn(14, 145)),
                Pair(borderW + dp(density, 1.0f * s), (138f * s).roundToInt().coerceIn(22, 195))
            )
            for ((wPx, a) in passSpecs) {
                buildBorderPaint(wPx, a, fallbackToFill = true)?.let { gp ->
                    canvas.drawPath(targetPath, gp)
                }
            }
        }

        when (chip.style) {
            "neon_outline" -> {
                // Screenshot-signature luminous neon outline pill with soft colored halo & incandescent inner filament
                buildFillPaint()?.let { canvas.drawPath(path, it) }
                drawLayeredGlow(path, 1.08f)
                buildBorderPaint(borderW, 255)?.let { bp ->
                    canvas.drawPath(path, bp)
                    // Bright inner filament core for authentic neon-tube luminance
                    val coreColor = when (chip.borderMode) {
                        "gradient" -> Color.WHITE
                        "adaptive" -> blendChipColors(adaptiveBorderBase, Color.WHITE, 0.55f)
                        else -> blendChipColors(borderStart, Color.WHITE, 0.62f)
                    }
                    val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE
                        strokeWidth = (borderW * 0.36f).coerceIn(dp(density, 0.45f), dp(density, 0.95f))
                        strokeCap = Paint.Cap.ROUND
                        strokeJoin = Paint.Join.ROUND
                        color = coreColor
                        alpha = (165 + 65 * glowStrength).roundToInt().coerceIn(140, 235)
                    }
                    canvas.drawPath(path, corePaint)
                }
            }
            "solid_fill" -> {
                drawLayeredGlow(path, 0.85f)
                val effectiveFill = buildFillPaint(alphaOverride = fillAlphaInt.coerceAtLeast(if (chip.fillMode == "none") 0 else 195))
                    ?: if (chip.borderMode != "none") {
                        Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            style = Paint.Style.FILL
                            if (chip.borderMode == "gradient") {
                                shader = createChipLinearGradient(rect, chip.borderGradientAngle, borderStart, borderEnd)
                            } else {
                                color = if (chip.borderMode == "adaptive") adaptiveBorderBase else borderStart
                            }
                            alpha = 230
                        }
                    } else null
                effectiveFill?.let { canvas.drawPath(path, it) }
                buildBorderPaint(borderW * 0.85f, 220)?.let { canvas.drawPath(path, it) }
            }
            "frosted_glass" -> {
                drawLayeredGlow(path, 0.60f)
                val glassAlpha = (fillAlphaInt * 0.58f).roundToInt().coerceIn(24, 150)
                val baseGlass = buildFillPaint(glassAlpha) ?: Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = if (darkBackdrop) Color.WHITE else Color.BLACK
                    alpha = 34
                }
                canvas.drawPath(path, baseGlass)
                // Top glass specular wash
                canvas.save()
                canvas.clipPath(path)
                val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    shader = LinearGradient(
                        rect.left, rect.top, rect.left, rect.top + rect.height() * 0.52f,
                        Color.argb(if (darkBackdrop) 58 else 92, 255, 255, 255),
                        Color.TRANSPARENT,
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRect(rect.left, rect.top, rect.right, rect.centerY(), sheenPaint)
                canvas.restore()
                buildBorderPaint(borderW * 0.78f, 195)?.let { canvas.drawPath(path, it) }
            }
            "double_ring" -> {
                buildFillPaint()?.let { canvas.drawPath(path, it) }
                drawLayeredGlow(path, 0.80f)
                buildBorderPaint(borderW * 0.92f, 248)?.let { canvas.drawPath(path, it) }
                val inset = (borderW + dp(density, 1.5f)).coerceAtMost(min(rect.width(), rect.height()) * 0.24f)
                val innerRect = RectF(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset)
                if (innerRect.width() > dp(density, 4f) && innerRect.height() > dp(density, 4f)) {
                    val innerPath = buildClockChipPath(innerRect, chip.shape, (cornerPx - inset).coerceAtLeast(dp(density, 1.5f)), density)
                    buildBorderPaint((borderW * 0.52f).coerceAtLeast(dp(density, 0.65f)), 165)?.let {
                        canvas.drawPath(innerPath, it)
                    }
                }
            }
            "accent_glow" -> {
                buildFillPaint()?.let { canvas.drawPath(path, it) }
                // Subtle hairline frame
                buildBorderPaint(dp(density, 0.75f), 85)?.let { canvas.drawPath(path, it) }
                // Glowing accent bar along the bottom edge clipped inside the chip
                canvas.save()
                canvas.clipPath(path)
                val barH = (borderW * 1.45f).coerceIn(dp(density, 1.8f), dp(density, 3.6f))
                val barMargin = rect.width() * 0.14f
                val barLeft = rect.left + barMargin
                val barRight = rect.right - barMargin
                val barY = rect.bottom - barH * 0.55f
                if (chip.glowEnabled) {
                    val glowRect = RectF(rect.left, rect.bottom - rect.height() * 0.52f, rect.right, rect.bottom)
                    val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.FILL
                        val gCol = if (chip.borderMode == "none") fillStart else borderStart
                        shader = LinearGradient(
                            rect.centerX(), rect.bottom, rect.centerX(), glowRect.top,
                            Color.argb((120 * glowStrength).roundToInt().coerceIn(25, 165), Color.red(gCol), Color.green(gCol), Color.blue(gCol)),
                            Color.TRANSPARENT,
                            Shader.TileMode.CLAMP
                        )
                    }
                    canvas.drawRect(glowRect, glowPaint)
                }
                buildBorderPaint(barH, 255, fallbackToFill = true)?.let { barPaint ->
                    canvas.drawLine(barLeft, barY, barRight, barY, barPaint)
                }
                canvas.restore()
            }
            "cyber_brackets" -> {
                buildFillPaint((fillAlphaInt * 0.68f).roundToInt())?.let { canvas.drawPath(path, it) }
                val wing = (min(rect.width() * 0.22f, dp(density, 7.5f))).coerceAtLeast(dp(density, 3.5f))
                val r = dp(density, 3.2f).coerceAtMost(rect.height() * 0.25f)
                val bracketPath = Path().apply {
                    // Left bracket [
                    moveTo(rect.left + wing, rect.top)
                    lineTo(rect.left + r, rect.top)
                    quadTo(rect.left, rect.top, rect.left, rect.top + r)
                    lineTo(rect.left, rect.bottom - r)
                    quadTo(rect.left, rect.bottom, rect.left + r, rect.bottom)
                    lineTo(rect.left + wing, rect.bottom)
                    // Right bracket ]
                    moveTo(rect.right - wing, rect.top)
                    lineTo(rect.right - r, rect.top)
                    quadTo(rect.right, rect.top, rect.right, rect.top + r)
                    lineTo(rect.right, rect.bottom - r)
                    quadTo(rect.right, rect.bottom, rect.right - r, rect.bottom)
                    lineTo(rect.right - wing, rect.bottom)
                }
                drawLayeredGlow(bracketPath, 0.92f)
                buildBorderPaint(borderW * 1.1f, 255, fallbackToFill = true)?.let { canvas.drawPath(bracketPath, it) }
            }
            "split_accent" -> {
                drawLayeredGlow(path, 0.55f)
                buildFillPaint()?.let { canvas.drawPath(path, it) }
                canvas.save()
                canvas.clipPath(path)
                val railW = (borderW * 1.9f).coerceIn(dp(density, 2.4f), dp(density, 4.4f))
                val railPadV = rect.height() * 0.16f
                val railRect = RectF(
                    rect.left + dp(density, 2.2f),
                    rect.top + railPadV,
                    rect.left + dp(density, 2.2f) + railW,
                    rect.bottom - railPadV
                )
                val railPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    when (chip.borderMode) {
                        "gradient" -> shader = createChipLinearGradient(railRect, 90, borderStart, borderEnd)
                        "adaptive" -> color = adaptiveBorderBase
                        "none" -> color = fillStart
                        else -> color = borderStart
                    }
                    alpha = 255
                }
                canvas.drawRoundRect(railRect, railW / 2f, railW / 2f, railPaint)
                canvas.restore()
                buildBorderPaint(dp(density, 0.85f), 115)?.let { canvas.drawPath(path, it) }
            }
            "outline_clean" -> {
                if (chip.fillMode != "none" && fillAlphaInt > 0) {
                    buildFillPaint((fillAlphaInt * 0.35f).roundToInt())?.let { canvas.drawPath(path, it) }
                }
                if (chip.glowEnabled) drawLayeredGlow(path, 0.42f)
                buildBorderPaint(borderW * 0.95f, 245, fallbackToFill = true)?.let { canvas.drawPath(path, it) }
            }
            "gradient_mesh" -> {
                drawLayeredGlow(path, 0.95f)
                val auroraPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    val c0 = if (chip.fillMode == "none") borderStart else fillStart
                    val c1 = when {
                        chip.fillMode == "gradient" -> fillEnd
                        chip.borderMode == "gradient" -> borderEnd
                        else -> blendChipColors(c0, borderStart, 0.65f)
                    }
                    val mid = blendChipColors(blendChipColors(c0, c1, 0.5f), Color.WHITE, 0.18f)
                    shader = createChipLinearGradient(rect, chip.fillGradientAngle, c0, c1, mid)
                    alpha = fillAlphaInt.coerceAtLeast(180)
                }
                canvas.drawPath(path, auroraPaint)
                canvas.save()
                canvas.clipPath(path)
                val topSheen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    shader = LinearGradient(
                        rect.left, rect.top, rect.left, rect.top + rect.height() * 0.45f,
                        Color.argb(72, 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRect(rect.left, rect.top, rect.right, rect.centerY(), topSheen)
                canvas.restore()
                buildBorderPaint(borderW * 0.85f, 215)?.let { canvas.drawPath(path, it) }
            }
            "tactile_bevel" -> {
                // Raised tactile keycap bevel with subtle drop shadow, top highlight rim & bottom edge shade
                val shadowPath = Path(path).apply { offset(0f, dp(density, 1.0f)) }
                canvas.drawPath(shadowPath, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = Color.argb(if (darkBackdrop) 125 else 55, 0, 0, 0)
                })
                buildFillPaint(fillAlphaInt.coerceAtLeast(165))?.let { canvas.drawPath(path, it) }
                canvas.save()
                canvas.clipPath(path)
                val bevelGrad = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    shader = LinearGradient(
                        rect.left, rect.top, rect.left, rect.bottom,
                        intArrayOf(Color.argb(54, 255, 255, 255), Color.TRANSPARENT, Color.argb(68, 0, 0, 0)),
                        floatArrayOf(0f, 0.45f, 1f),
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRect(rect, bevelGrad)
                canvas.restore()
                if (chip.glowEnabled) drawLayeredGlow(path, 0.50f)
                buildBorderPaint(borderW * 0.9f, 215)?.let { canvas.drawPath(path, it) }
            }
            else -> {
                buildFillPaint()?.let { canvas.drawPath(path, it) }
                drawLayeredGlow(path, 0.85f)
                buildBorderPaint(borderW, 245)?.let { canvas.drawPath(path, it) }
            }
        }
    }

    fun drawClockChipStylePreview(
        canvas: Canvas,
        width: Float,
        height: Float,
        density: Float,
        chip: ClockChipConfig,
        darkBackdrop: Boolean = true,
        sampleText: String = "23:14"
    ) {
        val adaptiveFg = if (darkBackdrop) Color.WHITE else Color.parseColor("#0F172A")
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = adaptiveFg
            textSize = dp(density, 11.5f)
            typeface = MEDIUM_BOLD_TYPEFACE
            textAlign = Paint.Align.CENTER
        }
        val tw = textPaint.measureText(sampleText)
        val cx = width / 2f
        val cy = height / 2f
        val previewChip = chip.copy(
            enabled = true,
            paddingHorizontalDp = chip.paddingHorizontalDp.coerceIn(6f, 10f),
            paddingVerticalDp = chip.paddingVerticalDp.coerceIn(2.5f, 4.5f)
        )
        val halfH = textPaint.textSize * 0.50f
        drawClockChipBackground(
            canvas = canvas,
            contentLeft = cx - tw / 2f,
            contentRight = cx + tw / 2f,
            contentTop = cy - halfH,
            contentBottom = cy + halfH,
            containerHeight = height,
            density = density,
            chip = previewChip,
            adaptiveFg = adaptiveFg,
            darkBackdrop = darkBackdrop
        )
        canvas.drawText(sampleText, cx, centeredBaselineY(cy, textPaint), textPaint)
    }

    fun drawLeftClockCluster(
        canvas: Canvas,
        width: Float,
        height: Float,
        density: Float,
        config: StatusBarConfig,
        sim: SimulationState,
        drawBackdrop: Boolean = false,
        liveNotificationIcons: List<LiveNotificationIcon> = emptyList(),
        liveNotificationOverflow: Int = 0,
        liveNotificationsBound: Boolean = false,
        liveNotificationPill: LiveNotificationPill? = null
    ) {
        val dualClock = config.usesDualLeftClock()
        val wbPos = config.weatherBadge.position
        val hasLeftWeather = config.weatherBadge.enabled && config.weatherBadge.isLeftSide()
        val hasLeftBeforeClockWeather = hasLeftWeather && wbPos == "left_of_clock"
        val hasLeftAfterClockWeather = hasLeftWeather && wbPos == "left_next_to_clock"
        val hasLeftBottomWeather = hasLeftWeather && wbPos == "left_bottom_row"
        if (!dualClock) {
            val singleRowCustomClock = config.usesSingleRowCustomClock()
            val singleRowNotifs = !config.dualStatusBar.hideAllNotificationIcons && config.dualStatusBar.customNotificationIcons
            val singleRowPillActive = config.usesStatusCraftLivePill()
            val hasLeftLeadingLogo = !config.isClockOnLeft() && config.customLogo.enabled && config.customLogo.position == "left_of_clock"
            if (!singleRowCustomClock && !singleRowNotifs && !singleRowPillActive && !hasLeftWeather && !hasLeftLeadingLogo) {
                drawStandaloneLogo(canvas, width, height, density, config, sim)
                return
            }

            val scale = config.iconScale.coerceIn(0.75f, 1.35f)
            val densityScale = config.iconRendering.densityScale.coerceIn(0.5f, 1.8f)
            val singleScale = (scale * 0.85f).coerceIn(0.60f, 1.15f)
            val centerY = height / 2f
            val notifBaseDp = config.dualStatusBar.clockNotifIconSize.coerceIn(10f, 22f)
            val fontWeight = config.systemIcons.fontWeight.coerceIn(300, 800)
            val adaptiveFg = if (config.colorMode == "custom") {
                safeColor(config.customTintColor, Color.WHITE)
            } else {
                if (sim.darkBackdrop) Color.WHITE else Color.parseColor("#0F172A")
            }
            val hasLeftLogo = (singleRowCustomClock || !config.isClockOnLeft()) &&
                config.customLogo.enabled && config.customLogo.position == "left_of_clock"
            val hasRightLogo = config.customLogo.enabled &&
                (config.customLogo.position == "right_of_clock" || config.customLogo.position == "left_bottom_row")
            val logoW = if (hasLeftLogo || hasRightLogo) dp(density, measureCustomLogoWidthDp(config)) else 0f
            val itemGap = dp(density, 5.5f * densityScale)
            val notifColorMode = config.dualStatusBar.clockNotificationColorMode
            val activeLivePill: LiveNotificationPill? = if (singleRowPillActive) liveNotificationPill else null
            val effectiveIcons = if (!singleRowNotifs) {
                emptyList()
            } else if (activeLivePill == null && liveNotificationPill != null) {
                listOf(
                    LiveNotificationIcon(
                        smallIcon = liveNotificationPill.smallIcon,
                        accentColor = liveNotificationPill.bgColor,
                        appIcon = liveNotificationPill.appIcon
                    )
                ) + liveNotificationIcons
            } else {
                liveNotificationIcons
            }

            if (!singleRowCustomClock && drawBackdrop && liveNotificationsBound && effectiveIcons.isEmpty() && activeLivePill == null && !hasRightLogo && !hasLeftWeather && !hasLeftLeadingLogo) {
                if (config.customLogo.enabled && config.customLogo.position == "left_of_clock") {
                    drawStandaloneLogo(canvas, width, height, density, config, sim)
                }
                return
            }

            val showMaskPill = drawBackdrop && config.overlayMaskBackground &&
                (singleRowCustomClock || effectiveIcons.isNotEmpty() || activeLivePill != null || hasRightLogo || hasLeftWeather || hasLeftLeadingLogo)
            if (showMaskPill) {
                val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = if (sim.darkBackdrop) Color.argb(235, 11, 15, 24) else Color.argb(235, 241, 245, 249)
                    style = Paint.Style.FILL
                }
                val basePillH = max(
                    dp(density, notifBaseDp * 1.16f) * singleScale + dp(density, 4f),
                    if (singleRowCustomClock || hasLeftWeather || hasLeftLeadingLogo) dp(density, 22f) else 0f
                )
                val pillH = basePillH.coerceAtMost(height - dp(density, 2f))
                val top = (height - pillH) / 2f
                val r = dp(density, 12f).coerceAtMost(pillH / 2f)
                canvas.drawRoundRect(dp(density, 1f), top, width - dp(density, 1f), top + pillH, r, r, pillPaint)
            }

            val debugLeft = config.iconRendering.showDebugWireframes &&
                config.iconRendering.scope != "right_only"
            val debugLeftBoxes = debugLeft && config.iconRendering.showBoundingBoxes
            if (debugLeft) {
                drawDebugRowGuides(canvas, width, centerY, density, config, singleScale)
            }

            var x = dp(density, if (showMaskPill) 8f else 2f)
            val amberStroke = Color.argb(235, 245, 158, 11)
            val amberFill = Color.argb(26, 245, 158, 11)

            if (hasLeftBeforeClockWeather) {
                val weatherW = dp(density, measureWeatherBadgeWidthDp(config, sim))
                drawWeatherBadgeLeftAnchored(canvas, x, centerY, density, config, sim, adaptiveFg, 1f)
                x += weatherW + itemGap
            }

            if (hasLeftLeadingLogo && !singleRowCustomClock) {
                drawCustomLogoRightAnchored(canvas, x + logoW, centerY, density, config, adaptiveFg)
                x += logoW + itemGap
            }

            if (singleRowCustomClock) {
                val clockFontScale = resolveFontScale(config, StatusBarFontSlot.CLOCK)
                val clockSizeDp = (config.dualStatusBar.clockFontSize.coerceIn(9f, 20f) * scale * clockFontScale).coerceIn(9f, 24f)
                val dateSizeDp = (clockSizeDp * 0.90f).coerceIn(8.5f, 21f)
                val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = adaptiveFg
                    alpha = 255
                    textSize = dp(density, clockSizeDp)
                    typeface = resolveStatusTypeface(config, (fontWeight + 100).coerceIn(500, 800), StatusBarFontSlot.CLOCK)
                    letterSpacing = resolveFontSpacing(config, -0.02f, StatusBarFontSlot.CLOCK)
                    textAlign = Paint.Align.LEFT
                }
                val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = adaptiveFg
                    alpha = 246
                    textSize = dp(density, dateSizeDp)
                    typeface = resolveStatusTypeface(config, (fontWeight + 50).coerceIn(450, 750), StatusBarFontSlot.CLOCK)
                    letterSpacing = resolveFontSpacing(config, -0.01f, StatusBarFontSlot.CLOCK)
                    textAlign = Paint.Align.LEFT
                }
                if (hasLeftLogo) {
                    drawCustomLogoRightAnchored(canvas, x + logoW, centerY, density, config, adaptiveFg)
                    x += logoW + itemGap
                }
                val chip = config.dualStatusBar.clockChip
                val chipInsetPx = dp(density, clockChipInsetDp(chip))
                val baselineY = centeredBaselineY(centerY, timePaint)
                val timeW = timePaint.measureText(sim.timeText)
                val showInlineDate = config.dualStatusBar.singleRowShowDate
                val dateStr = if (showInlineDate) {
                    sim.dateText.ifBlank {
                        formatDateForPreview(config.dualStatusBar.clockDateFormat, config.dualStatusBar.clockCustomDatePattern)
                    }
                } else ""
                val dateW = if (showInlineDate) datePaint.measureText(dateStr) else 0f
                val clockContentW = if (showInlineDate) timeW + itemGap + dateW else timeW
                val contentStartX = x + chipInsetPx
                if (chip.enabled) {
                    val halfH = (if (showInlineDate) max(timePaint.textSize, datePaint.textSize) else timePaint.textSize) * 0.50f
                    drawClockChipBackground(
                        canvas = canvas,
                        contentLeft = contentStartX,
                        contentRight = contentStartX + clockContentW,
                        contentTop = centerY - halfH,
                        contentBottom = centerY + halfH,
                        containerHeight = height,
                        density = density,
                        chip = chip,
                        adaptiveFg = adaptiveFg,
                        darkBackdrop = sim.darkBackdrop
                    )
                }
                if (showInlineDate && config.dualStatusBar.singleRowDateOrder == "date_first") {
                    applyDateTextStyle(datePaint, config, adaptiveFg, contentStartX, dateW, defaultAlpha = 246)
                    canvas.drawText(dateStr, contentStartX, centeredBaselineY(centerY, datePaint), datePaint)
                    if (debugLeftBoxes) {
                        val dh = datePaint.textSize
                        drawDebugBoundingBox(canvas, contentStartX, centerY - dh / 2f, contentStartX + dateW, centerY + dh / 2f, density, amberStroke, amberFill)
                    }
                    val timeX = contentStartX + dateW + itemGap
                    applyClockTextStyle(timePaint, config, adaptiveFg, timeX, timeW)
                    canvas.drawText(sim.timeText, timeX, baselineY, timePaint)
                    if (debugLeftBoxes) {
                        val th = timePaint.textSize
                        drawDebugBoundingBox(canvas, timeX, centerY - th / 2f, timeX + timeW, centerY + th / 2f, density, amberStroke, amberFill)
                    }
                } else {
                    applyClockTextStyle(timePaint, config, adaptiveFg, contentStartX, timeW)
                    canvas.drawText(sim.timeText, contentStartX, baselineY, timePaint)
                    if (debugLeftBoxes) {
                        val th = timePaint.textSize
                        drawDebugBoundingBox(canvas, contentStartX, centerY - th / 2f, contentStartX + timeW, centerY + th / 2f, density, amberStroke, amberFill)
                    }
                    if (showInlineDate) {
                        val dateX = contentStartX + timeW + itemGap
                        applyDateTextStyle(datePaint, config, adaptiveFg, dateX, dateW, defaultAlpha = 246)
                        canvas.drawText(dateStr, dateX, centeredBaselineY(centerY, datePaint), datePaint)
                        if (debugLeftBoxes) {
                            val dh = datePaint.textSize
                            drawDebugBoundingBox(canvas, dateX, centerY - dh / 2f, dateX + dateW, centerY + dh / 2f, density, amberStroke, amberFill)
                        }
                    }
                }
                x = contentStartX + clockContentW + chipInsetPx
                if (hasRightLogo || hasLeftAfterClockWeather || hasLeftBottomWeather || singleRowNotifs || singleRowPillActive) {
                    x += itemGap
                }
            }

            if (hasRightLogo) {
                drawCustomLogoRightAnchored(canvas, x + logoW, centerY, density, config, adaptiveFg)
                x += logoW + itemGap
            }

            if (hasLeftAfterClockWeather || hasLeftBottomWeather) {
                val weatherW = dp(density, measureWeatherBadgeWidthDp(config, sim))
                drawWeatherBadgeLeftAnchored(canvas, x, centerY, density, config, sim, adaptiveFg, 1f)
                x += weatherW + itemGap
            }

            if (singleRowNotifs || singleRowPillActive) {
                if (drawBackdrop && liveNotificationsBound) {
                    val singleEndPad = dp(density, if (showMaskPill) 8f else 6f)
                    val singleAvailW = (width - singleEndPad - x).coerceAtLeast(0f)
                    drawLiveNotificationBitmaps(
                        canvas = canvas,
                        startX = x,
                        centerY = centerY,
                        density = density,
                        rowScale = singleScale,
                        notifBaseDp = notifBaseDp,
                        iconSpacingDp = config.iconSpacing.toFloat(),
                        fgColor = adaptiveFg,
                        darkBackdrop = sim.darkBackdrop,
                        colorMode = notifColorMode,
                        icons = effectiveIcons,
                        overflowCount = if (singleRowNotifs) liveNotificationOverflow else 0,
                        livePill = activeLivePill,
                        fontWeight = fontWeight,
                        debugBoxes = debugLeftBoxes,
                        densityScale = densityScale,
                        config = config,
                        maxPillDp = 132f,
                        availableWidthPx = singleAvailW
                    )
                } else if (!drawBackdrop && (sim.showNotifications || singleRowPillActive)) {
                    val previewScale = singleScale * 1.12f * (notifBaseDp / 15.0f)
                    canvas.save()
                    canvas.translate(x, centerY)
                    canvas.scale(previewScale, previewScale)
                    drawLeftNotificationStrip(
                        canvas = canvas,
                        startX = 0f,
                        centerY = 0f,
                        density = density,
                        fgColor = adaptiveFg,
                        strokeDp = config.systemIcons.strokeWidth.coerceIn(0.8f, 2.6f),
                        colorMode = notifColorMode,
                        showLivePill = singleRowPillActive,
                        showStaticIcons = singleRowNotifs,
                        config = config,
                        darkBackdrop = sim.darkBackdrop
                    )
                    canvas.restore()
                }
            }
            return
        }

        val (topCenterY, bottomCenterY, rowScale) = resolveDualRowMetrics(height, density, config)
        val scale = config.iconScale.coerceIn(0.75f, 1.35f)
        val densityScale = config.iconRendering.densityScale.coerceIn(0.5f, 1.8f)
        val rowH = dp(density, 17f) * rowScale
        val gapPx = dp(density, (config.dualStatusBar.rowGap.coerceIn(0, 8) * densityScale).coerceIn(0f, 12f))
        val clockFontScale = resolveFontScale(config, StatusBarFontSlot.CLOCK)
        val clockSizeDp = (config.dualStatusBar.clockFontSize.coerceIn(9f, 20f) * scale * clockFontScale).coerceIn(9f, 26f)
        val dateSizeDp = (clockSizeDp * 0.92f).coerceIn(8.5f, 22f)
        val notifBaseDp = config.dualStatusBar.clockNotifIconSize.coerceIn(10f, 22f)
        val showMaskPill = drawBackdrop && config.overlayMaskBackground
        val isAlertsBottomLayout = config.dualStatusBar.clockLayout == "clock_date_top_notifs_bottom" ||
            config.dualStatusBar.clockLayout == "ancient_clock_top_alerts_bottom"

        val hasLeftBottomLogoForMask = config.customLogo.enabled && config.customLogo.position == "left_bottom_row"
        if (showMaskPill) {
            val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (sim.darkBackdrop) Color.argb(235, 11, 15, 24) else Color.argb(235, 241, 245, 249)
                style = Paint.Style.FILL
            }
            val maskTopOnly = isAlertsBottomLayout && !hasLeftBottomLogoForMask && !hasLeftBottomWeather && !liveNotificationsBound && !sim.showNotifications
            val pillH = if (maskTopOnly) {
                (rowH + dp(density, 4f)).coerceAtMost(height - dp(density, 2f))
            } else {
                (rowH * 2f + gapPx + dp(density, 6f)).coerceAtMost(height - dp(density, 2f))
            }
            val top = if (maskTopOnly) (topCenterY - pillH / 2f).coerceAtLeast(dp(density, 1f)) else (height - pillH) / 2f
            val r = dp(density, 12f).coerceAtMost(pillH / 2f)
            canvas.drawRoundRect(dp(density, 1f), top, width - dp(density, 1f), top + pillH, r, r, pillPaint)
        }

        val adaptiveFg = if (config.colorMode == "custom") {
            safeColor(config.customTintColor, Color.WHITE)
        } else {
            if (sim.darkBackdrop) Color.WHITE else Color.parseColor("#0F172A")
        }

        val fontWeight = config.systemIcons.fontWeight.coerceIn(300, 800)
        val timeWeight = (fontWeight + 100).coerceIn(500, 800)
        val dateWeight = (fontWeight + 50).coerceIn(450, 750)
        val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = adaptiveFg
            alpha = 255
            textSize = dp(density, clockSizeDp)
            typeface = resolveStatusTypeface(config, timeWeight, StatusBarFontSlot.CLOCK)
            letterSpacing = resolveFontSpacing(config, -0.02f, StatusBarFontSlot.CLOCK)
            textAlign = Paint.Align.LEFT
        }
        val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = adaptiveFg
            alpha = 248
            textSize = dp(density, dateSizeDp)
            typeface = resolveStatusTypeface(config, dateWeight, StatusBarFontSlot.CLOCK)
            letterSpacing = resolveFontSpacing(config, -0.01f, StatusBarFontSlot.CLOCK)
            textAlign = Paint.Align.LEFT
        }

        val startX = dp(density, if (showMaskPill) 8f else 2f)
        val itemGap = dp(density, 6f * densityScale)
        val hasLeftLogo = config.customLogo.enabled && config.customLogo.position == "left_of_clock"
        val hasRightLogo = config.customLogo.enabled && config.customLogo.position == "right_of_clock"
        val hasLeftBottomLogo = config.customLogo.enabled && config.customLogo.position == "left_bottom_row"
        val hasAnyClockLogo = hasLeftLogo || hasRightLogo || hasLeftBottomLogo
        val logoW = if (hasAnyClockLogo) dp(density, measureCustomLogoWidthDp(config)) else 0f
        val dateStr = sim.dateText.ifBlank {
            formatDateForPreview(config.dualStatusBar.clockDateFormat, config.dualStatusBar.clockCustomDatePattern)
        }

        val debugLeft = config.iconRendering.showDebugWireframes &&
            config.iconRendering.scope != "right_only"
        val debugLeftBoxes = debugLeft && config.iconRendering.showBoundingBoxes
        if (debugLeft) {
            drawDebugRowGuides(canvas, width, topCenterY, density, config, rowScale)
            drawDebugRowGuides(canvas, width, bottomCenterY, density, config, rowScale)
        }
        val amberStroke = Color.argb(235, 245, 158, 11)
        val amberFill = Color.argb(26, 245, 158, 11)

        val hideAllAlerts = config.dualStatusBar.hideAllNotificationIcons
        val notifColorMode = if (config.dualStatusBar.customNotificationIcons) {
            config.dualStatusBar.clockNotificationColorMode
        } else {
            "monochrome"
        }
        val activeLivePill = if (config.usesStatusCraftLivePill()) {
            liveNotificationPill
        } else {
            null
        }
        val effectiveIcons = if (hideAllAlerts) {
            emptyList()
        } else if (activeLivePill == null && liveNotificationPill != null) {
            listOf(
                LiveNotificationIcon(
                    smallIcon = liveNotificationPill.smallIcon,
                    accentColor = liveNotificationPill.bgColor,
                    appIcon = liveNotificationPill.appIcon
                )
            ) + liveNotificationIcons
        } else {
            liveNotificationIcons
        }
        val effectiveOverflow = if (hideAllAlerts) 0 else liveNotificationOverflow

        fun drawSideAlertsBesideStack(stackWidthPx: Float) {
            val pillAllowed = config.usesStatusCraftLivePill()
            if (hideAllAlerts && !pillAllowed) return
            val sideStartX = startX + stackWidthPx + itemGap
            val sideCenterY = (topCenterY + bottomCenterY) / 2f
            val sideEndPad = dp(density, if (showMaskPill) 10f else 8f)
            val sideAvailW = (width - sideEndPad - sideStartX).coerceAtLeast(0f)
            if (drawBackdrop && liveNotificationsBound) {
                if (activeLivePill != null || (!hideAllAlerts && (effectiveIcons.isNotEmpty() || effectiveOverflow > 0))) {
                    drawLiveNotificationBitmaps(
                        canvas = canvas,
                        startX = sideStartX,
                        centerY = sideCenterY,
                        density = density,
                        rowScale = rowScale,
                        notifBaseDp = notifBaseDp,
                        iconSpacingDp = config.iconSpacing.toFloat(),
                        fgColor = adaptiveFg,
                        darkBackdrop = sim.darkBackdrop,
                        colorMode = notifColorMode,
                        icons = if (hideAllAlerts) emptyList() else effectiveIcons,
                        overflowCount = if (hideAllAlerts) 0 else effectiveOverflow,
                        livePill = activeLivePill,
                        fontWeight = fontWeight,
                        debugBoxes = debugLeftBoxes,
                        densityScale = densityScale,
                        config = config,
                        maxPillDp = 128f,
                        availableWidthPx = sideAvailW
                    )
                }
            } else if (!drawBackdrop && (sim.showNotifications || pillAllowed)) {
                val previewScale = rowScale * 1.12f * (notifBaseDp / 15.0f)
                canvas.save()
                canvas.translate(sideStartX, sideCenterY)
                canvas.scale(previewScale, previewScale)
                drawLeftNotificationStrip(
                    canvas = canvas,
                    startX = 0f,
                    centerY = 0f,
                    density = density,
                    fgColor = adaptiveFg,
                    strokeDp = config.systemIcons.strokeWidth.coerceIn(0.8f, 2.6f),
                    colorMode = notifColorMode,
                    showLivePill = pillAllowed,
                    showStaticIcons = !hideAllAlerts,
                    config = config,
                    darkBackdrop = sim.darkBackdrop
                )
                canvas.restore()
            }
        }

        val leftWeatherWPx = if (hasLeftWeather) dp(density, measureWeatherBadgeWidthDp(config, sim)) * rowScale else 0f

        when (config.dualStatusBar.clockLayout) {
            "ancient_big_day_clock" -> {
                // Modeled after AncientOS Big-Day Clock screenshot — Credit: AncientOS
                // Left: Full-height 2-digit day number (e.g. "02") in accent/adaptive/battery color
                // Next to it: Centered 2-row stack of weekday ("Thu") over live time ("07:23")
                // Right of block: Notification alert icons
                val now = currentReusableDate()
                val dayNumStr = formatDateWithPattern("dd", now)
                val weekdayStr = formatDateWithPattern("EEE", now)
                val midY = (topCenterY + bottomCenterY) / 2f
                val bigDaySpanPx = (bottomCenterY - topCenterY) + dp(density, clockSizeDp * 0.96f)
                val bigDaySizePx = (bigDaySpanPx * 1.15f).coerceIn(dp(density, 21f), dp(density, 36f))
                val bigDayColor = when (config.dualStatusBar.ancientBigDayColorMode) {
                    "adaptive" -> Color.argb(190, Color.red(adaptiveFg), Color.green(adaptiveFg), Color.blue(adaptiveFg))
                    "match_battery" -> resolveBatteryFillColor(
                        config = config,
                        batteryPct = sim.batteryLevel.coerceIn(0, 100),
                        isCharging = sim.isCharging,
                        adaptiveFg = adaptiveFg,
                        showBatteryTemperature = shouldUseThermalBatteryTint(config, sim),
                        batteryTemperatureC = sim.batteryTemperatureC
                    )
                    else -> safeColor(config.dualStatusBar.ancientBigDayColor, COLOR_BIG_DAY_DEFAULT)
                }
                val bigDayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = bigDayColor
                    textSize = bigDaySizePx
                    typeface = resolveStatusTypeface(config, (fontWeight - 50).coerceIn(300, 500), StatusBarFontSlot.CLOCK)
                    letterSpacing = resolveFontSpacing(config, -0.04f, StatusBarFontSlot.CLOCK)
                    textAlign = Paint.Align.LEFT
                }
                val weekdayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = adaptiveFg
                    alpha = 245
                    textSize = dp(density, (clockSizeDp * 0.90f).coerceIn(8.5f, 19f))
                    typeface = resolveStatusTypeface(config, fontWeight.coerceIn(400, 600), StatusBarFontSlot.CLOCK)
                    letterSpacing = resolveFontSpacing(config, -0.01f, StatusBarFontSlot.CLOCK)
                    textAlign = Paint.Align.CENTER
                }
                val stackTimePaint = Paint(timePaint).apply {
                    typeface = resolveStatusTypeface(config, fontWeight.coerceIn(400, 650), StatusBarFontSlot.CLOCK)
                    textAlign = Paint.Align.CENTER
                }

                val chip = config.dualStatusBar.clockChip
                val chipInsetPx = dp(density, clockChipInsetDp(chip))
                var x = startX
                if (hasLeftBeforeClockWeather) {
                    drawWeatherBadgeLeftAnchored(canvas, x, midY, density, config, sim, adaptiveFg, rowScale)
                    x += leftWeatherWPx + itemGap
                }
                if (hasLeftLogo) {
                    drawCustomLogoRightAnchored(canvas, x + logoW, midY, density, config, adaptiveFg)
                    x += logoW + itemGap
                }

                val dayW = bigDayPaint.measureText(dayNumStr)
                val weekdayW = weekdayPaint.measureText(weekdayStr)
                val timeW = stackTimePaint.measureText(sim.timeText)
                val stackColW = max(weekdayW, timeW)
                val dayGap = dp(density, 5.5f * densityScale)
                val blockContentStartX = x + chipInsetPx
                val blockContentW = dayW + dayGap + stackColW
                if (chip.enabled) {
                    drawClockChipBackground(
                        canvas = canvas,
                        contentLeft = blockContentStartX,
                        contentRight = blockContentStartX + blockContentW,
                        contentTop = min(midY - bigDaySizePx * 0.44f, topCenterY - weekdayPaint.textSize * 0.48f),
                        contentBottom = max(midY + bigDaySizePx * 0.44f, bottomCenterY + stackTimePaint.textSize * 0.48f),
                        containerHeight = height,
                        density = density,
                        chip = chip,
                        adaptiveFg = adaptiveFg,
                        darkBackdrop = sim.darkBackdrop
                    )
                }
                canvas.drawText(dayNumStr, blockContentStartX, centeredBaselineY(midY, bigDayPaint), bigDayPaint)
                if (debugLeftBoxes) {
                    drawDebugBoundingBox(canvas, blockContentStartX, midY - bigDaySizePx / 2f, blockContentStartX + dayW, midY + bigDaySizePx / 2f, density, amberStroke, amberFill)
                }
                val stackLeft = blockContentStartX + dayW + dayGap
                val stackCx = stackLeft + stackColW / 2f
                applyDateTextStyle(weekdayPaint, config, adaptiveFg, stackCx - weekdayW / 2f, weekdayW, defaultAlpha = 245)
                applyClockTextStyle(stackTimePaint, config, adaptiveFg, stackCx - timeW / 2f, timeW)
                canvas.drawText(weekdayStr, stackCx, centeredBaselineY(topCenterY, weekdayPaint), weekdayPaint)
                canvas.drawText(sim.timeText, stackCx, centeredBaselineY(bottomCenterY, stackTimePaint), stackTimePaint)
                if (debugLeftBoxes) {
                    val wh = weekdayPaint.textSize
                    val th = stackTimePaint.textSize
                    drawDebugBoundingBox(canvas, stackLeft, topCenterY - wh / 2f, stackLeft + stackColW, topCenterY + wh / 2f, density, amberStroke, amberFill)
                    drawDebugBoundingBox(canvas, stackLeft, bottomCenterY - th / 2f, stackLeft + stackColW, bottomCenterY + th / 2f, density, amberStroke, amberFill)
                }
                x = blockContentStartX + blockContentW + chipInsetPx

                if (hasRightLogo || hasLeftBottomLogo) {
                    x += itemGap
                    drawCustomLogoRightAnchored(canvas, x + logoW, midY, density, config, adaptiveFg)
                    x += logoW
                }
                if (hasLeftAfterClockWeather || hasLeftBottomWeather) {
                    x += itemGap
                    drawWeatherBadgeLeftAnchored(canvas, x, midY, density, config, sim, adaptiveFg, rowScale)
                    x += leftWeatherWPx
                }
                drawSideAlertsBesideStack(x - startX)
            }
            "ancient_clock_top_alerts_bottom" -> {
                // Modeled after AncientOS status_bar_dual.xml — Credit: AncientOS
                // Row 1 (Top Left, indented by dual_margin_side): Single-line Clock
                // Row 2 (Bottom Left): Custom Logo (left_bottom_row) + Notification Alert Icons / Live Pill
                val chip = config.dualStatusBar.clockChip
                val chipInsetPx = dp(density, clockChipInsetDp(chip))
                val baselineY = centeredBaselineY(topCenterY, timePaint)
                var x = startX + dp(density, 4f)
                if (hasLeftBeforeClockWeather) {
                    drawWeatherBadgeLeftAnchored(canvas, x, topCenterY, density, config, sim, adaptiveFg, rowScale)
                    x += leftWeatherWPx + itemGap
                }
                if (hasLeftLogo) {
                    drawCustomLogoRightAnchored(canvas, x + logoW, topCenterY, density, config, adaptiveFg)
                    x += logoW + itemGap
                }
                val timeW = timePaint.measureText(sim.timeText)
                val timeStartX = x + chipInsetPx
                if (chip.enabled) {
                    val halfH = timePaint.textSize * 0.48f
                    drawClockChipBackground(
                        canvas = canvas,
                        contentLeft = timeStartX,
                        contentRight = timeStartX + timeW,
                        contentTop = topCenterY - halfH,
                        contentBottom = topCenterY + halfH,
                        containerHeight = height,
                        density = density,
                        chip = chip,
                        adaptiveFg = adaptiveFg,
                        darkBackdrop = sim.darkBackdrop
                    )
                }
                applyClockTextStyle(timePaint, config, adaptiveFg, timeStartX, timeW)
                canvas.drawText(sim.timeText, timeStartX, baselineY, timePaint)
                if (debugLeftBoxes) {
                    val th = timePaint.textSize
                    drawDebugBoundingBox(canvas, timeStartX, topCenterY - th / 2f, timeStartX + timeW, topCenterY + th / 2f, density, amberStroke, amberFill)
                }
                x = timeStartX + timeW + chipInsetPx
                if (hasRightLogo) {
                    x += itemGap
                    drawCustomLogoRightAnchored(canvas, x + logoW, topCenterY, density, config, adaptiveFg)
                    x += logoW
                }
                if (hasLeftAfterClockWeather) {
                    x += itemGap
                    drawWeatherBadgeLeftAnchored(canvas, x, topCenterY, density, config, sim, adaptiveFg, rowScale)
                }

                var bottomStartX = startX
                if (hasLeftBottomLogo) {
                    drawCustomLogoRightAnchored(canvas, bottomStartX + logoW, bottomCenterY, density, config, adaptiveFg)
                    bottomStartX += logoW + itemGap
                }
                if (hasLeftBottomWeather) {
                    drawWeatherBadgeLeftAnchored(canvas, bottomStartX, bottomCenterY, density, config, sim, adaptiveFg, rowScale)
                    bottomStartX += leftWeatherWPx + itemGap
                }

                if (drawBackdrop && liveNotificationsBound) {
                    if (effectiveIcons.isNotEmpty() || effectiveOverflow > 0 || activeLivePill != null) {
                        val bottomEndPad = dp(density, if (showMaskPill) 10f else 8f)
                        val bottomAvailW = (width - bottomEndPad - bottomStartX).coerceAtLeast(0f)
                        drawLiveNotificationBitmaps(
                            canvas = canvas,
                            startX = bottomStartX,
                            centerY = bottomCenterY,
                            density = density,
                            rowScale = rowScale,
                            notifBaseDp = notifBaseDp,
                            iconSpacingDp = config.iconSpacing.toFloat(),
                            fgColor = adaptiveFg,
                            darkBackdrop = sim.darkBackdrop,
                            colorMode = notifColorMode,
                            icons = effectiveIcons,
                            overflowCount = effectiveOverflow,
                            livePill = activeLivePill,
                            fontWeight = fontWeight,
                            debugBoxes = debugLeftBoxes,
                            densityScale = densityScale,
                            config = config,
                            availableWidthPx = bottomAvailW
                        )
                    }
                } else if (sim.showNotifications && (!hideAllAlerts || config.usesStatusCraftLivePill())) {
                    val previewScale = rowScale * 1.18f * (notifBaseDp / 15.0f)
                    canvas.save()
                    canvas.translate(bottomStartX, bottomCenterY)
                    canvas.scale(previewScale, previewScale)
                    drawLeftNotificationStrip(
                        canvas = canvas,
                        startX = 0f,
                        centerY = 0f,
                        density = density,
                        fgColor = adaptiveFg,
                        strokeDp = config.systemIcons.strokeWidth.coerceIn(0.8f, 2.6f),
                        colorMode = notifColorMode,
                        showLivePill = config.usesStatusCraftLivePill(),
                        showStaticIcons = !hideAllAlerts,
                        config = config,
                        darkBackdrop = sim.darkBackdrop
                    )
                    canvas.restore()
                }
            }
            "clock_date_top_notifs_bottom" -> {
                val chip = config.dualStatusBar.clockChip
                val chipInsetPx = dp(density, clockChipInsetDp(chip))
                val baselineY = centeredBaselineY(topCenterY, timePaint)
                var x = startX
                if (hasLeftBeforeClockWeather) {
                    drawWeatherBadgeLeftAnchored(canvas, x, topCenterY, density, config, sim, adaptiveFg, rowScale)
                    x += leftWeatherWPx + itemGap
                }
                if (hasLeftLogo) {
                    drawCustomLogoRightAnchored(canvas, x + logoW, topCenterY, density, config, adaptiveFg)
                    x += logoW + itemGap
                }
                val timeW = timePaint.measureText(sim.timeText)
                val dateW = datePaint.measureText(dateStr)
                val innerLogoExtra = if (hasRightLogo) logoW + itemGap else 0f
                val contentStartX = x + chipInsetPx
                val contentTotalW = timeW + itemGap + innerLogoExtra + dateW
                if (chip.enabled) {
                    val halfH = max(timePaint.textSize, datePaint.textSize) * 0.48f
                    drawClockChipBackground(
                        canvas = canvas,
                        contentLeft = contentStartX,
                        contentRight = contentStartX + contentTotalW,
                        contentTop = topCenterY - halfH,
                        contentBottom = topCenterY + halfH,
                        containerHeight = height,
                        density = density,
                        chip = chip,
                        adaptiveFg = adaptiveFg,
                        darkBackdrop = sim.darkBackdrop
                    )
                }
                var cx = contentStartX
                if (config.dualStatusBar.singleRowDateOrder == "date_first") {
                    applyDateTextStyle(datePaint, config, adaptiveFg, cx, dateW)
                    canvas.drawText(dateStr, cx, baselineY, datePaint)
                    if (debugLeftBoxes) {
                        val dh = datePaint.textSize
                        drawDebugBoundingBox(canvas, cx, topCenterY - dh / 2f, cx + dateW, topCenterY + dh / 2f, density, amberStroke, amberFill)
                    }
                    cx += dateW + itemGap
                    if (hasRightLogo) {
                        drawCustomLogoRightAnchored(canvas, cx + logoW, topCenterY, density, config, adaptiveFg)
                        cx += logoW + itemGap
                    }
                    applyClockTextStyle(timePaint, config, adaptiveFg, cx, timeW)
                    canvas.drawText(sim.timeText, cx, baselineY, timePaint)
                    if (debugLeftBoxes) {
                        val th = timePaint.textSize
                        drawDebugBoundingBox(canvas, cx, topCenterY - th / 2f, cx + timeW, topCenterY + th / 2f, density, amberStroke, amberFill)
                    }
                    cx += timeW
                } else {
                    applyClockTextStyle(timePaint, config, adaptiveFg, cx, timeW)
                    canvas.drawText(sim.timeText, cx, baselineY, timePaint)
                    if (debugLeftBoxes) {
                        val th = timePaint.textSize
                        drawDebugBoundingBox(canvas, cx, topCenterY - th / 2f, cx + timeW, topCenterY + th / 2f, density, amberStroke, amberFill)
                    }
                    cx += timeW + itemGap
                    if (hasRightLogo) {
                        drawCustomLogoRightAnchored(canvas, cx + logoW, topCenterY, density, config, adaptiveFg)
                        cx += logoW + itemGap
                    }
                    applyDateTextStyle(datePaint, config, adaptiveFg, cx, dateW)
                    canvas.drawText(dateStr, cx, baselineY, datePaint)
                    if (debugLeftBoxes) {
                        val dh = datePaint.textSize
                        drawDebugBoundingBox(canvas, cx, topCenterY - dh / 2f, cx + dateW, topCenterY + dh / 2f, density, amberStroke, amberFill)
                    }
                    cx += dateW
                }
                x = cx + chipInsetPx
                if (hasLeftAfterClockWeather) {
                    x += itemGap
                    drawWeatherBadgeLeftAnchored(canvas, x, topCenterY, density, config, sim, adaptiveFg, rowScale)
                }

                var bottomStartX = startX
                if (hasLeftBottomLogo) {
                    drawCustomLogoRightAnchored(canvas, bottomStartX + logoW, bottomCenterY, density, config, adaptiveFg)
                    bottomStartX += logoW + itemGap
                }
                if (hasLeftBottomWeather) {
                    drawWeatherBadgeLeftAnchored(canvas, bottomStartX, bottomCenterY, density, config, sim, adaptiveFg, rowScale)
                    bottomStartX += leftWeatherWPx + itemGap
                }

                if (drawBackdrop && liveNotificationsBound) {
                    if (effectiveIcons.isNotEmpty() || effectiveOverflow > 0 || activeLivePill != null) {
                        val bottomEndPad = dp(density, if (showMaskPill) 10f else 8f)
                        val bottomAvailW = (width - bottomEndPad - bottomStartX).coerceAtLeast(0f)
                        drawLiveNotificationBitmaps(
                            canvas = canvas,
                            startX = bottomStartX,
                            centerY = bottomCenterY,
                            density = density,
                            rowScale = rowScale,
                            notifBaseDp = notifBaseDp,
                            iconSpacingDp = config.iconSpacing.toFloat(),
                            fgColor = adaptiveFg,
                            darkBackdrop = sim.darkBackdrop,
                            colorMode = notifColorMode,
                            icons = effectiveIcons,
                            overflowCount = effectiveOverflow,
                            livePill = activeLivePill,
                            fontWeight = fontWeight,
                            debugBoxes = debugLeftBoxes,
                            densityScale = densityScale,
                            config = config,
                            availableWidthPx = bottomAvailW
                        )
                    }
                } else if (sim.showNotifications && (!hideAllAlerts || config.usesStatusCraftLivePill())) {
                    val previewScale = rowScale * 1.18f * (notifBaseDp / 15.0f)
                    canvas.save()
                    canvas.translate(bottomStartX, bottomCenterY)
                    canvas.scale(previewScale, previewScale)
                    drawLeftNotificationStrip(
                        canvas = canvas,
                        startX = 0f,
                        centerY = 0f,
                        density = density,
                        fgColor = adaptiveFg,
                        strokeDp = config.systemIcons.strokeWidth.coerceIn(0.8f, 2.6f),
                        colorMode = notifColorMode,
                        showLivePill = config.usesStatusCraftLivePill(),
                        showStaticIcons = !hideAllAlerts,
                        config = config,
                        darkBackdrop = sim.darkBackdrop
                    )
                    canvas.restore()
                }
            }
            "clock_top_notifs_bottom" -> {
                val chip = config.dualStatusBar.clockChip
                val chipInsetPx = dp(density, clockChipInsetDp(chip))
                val timeW = timePaint.measureText(sim.timeText)
                val dateW = datePaint.measureText(dateStr)
                val topLead = (if (hasLeftBeforeClockWeather) leftWeatherWPx + itemGap else 0f) +
                    (if (hasLeftLogo) logoW + itemGap else 0f)
                val botLead = if (hasLeftBottomLogo) logoW + itemGap else 0f
                val chipLeftContent = startX + min(topLead, botLead) + chipInsetPx
                val chipRightContent = max(startX + topLead + chipInsetPx + timeW, startX + botLead + chipInsetPx + dateW)
                if (chip.enabled) {
                    drawClockChipBackground(
                        canvas = canvas,
                        contentLeft = chipLeftContent,
                        contentRight = chipRightContent,
                        contentTop = topCenterY - timePaint.textSize * 0.48f,
                        contentBottom = bottomCenterY + datePaint.textSize * 0.48f,
                        containerHeight = height,
                        density = density,
                        chip = chip,
                        adaptiveFg = adaptiveFg,
                        darkBackdrop = sim.darkBackdrop
                    )
                }
                var topX = startX
                if (hasLeftBeforeClockWeather) {
                    drawWeatherBadgeLeftAnchored(canvas, topX, topCenterY, density, config, sim, adaptiveFg, rowScale)
                    topX += leftWeatherWPx + itemGap
                }
                if (hasLeftLogo) {
                    drawCustomLogoRightAnchored(canvas, topX + logoW, topCenterY, density, config, adaptiveFg)
                    topX += logoW + itemGap
                }
                topX += chipInsetPx
                applyClockTextStyle(timePaint, config, adaptiveFg, topX, timeW)
                canvas.drawText(sim.timeText, topX, centeredBaselineY(topCenterY, timePaint), timePaint)
                topX += timeW + chipInsetPx
                if (hasRightLogo) {
                    topX += itemGap
                    drawCustomLogoRightAnchored(canvas, topX + logoW, topCenterY, density, config, adaptiveFg)
                    topX += logoW
                }
                if (hasLeftAfterClockWeather) {
                    topX += itemGap
                    drawWeatherBadgeLeftAnchored(canvas, topX, topCenterY, density, config, sim, adaptiveFg, rowScale)
                    topX += leftWeatherWPx
                }
                val row1W = topX - startX

                var x = startX
                if (hasLeftBottomLogo) {
                    drawCustomLogoRightAnchored(canvas, x + logoW, bottomCenterY, density, config, adaptiveFg)
                    x += logoW + itemGap
                }
                x += chipInsetPx
                applyDateTextStyle(datePaint, config, adaptiveFg, x, dateW)
                canvas.drawText(dateStr, x, centeredBaselineY(bottomCenterY, datePaint), datePaint)
                x += dateW + chipInsetPx
                if (hasLeftBottomWeather) {
                    x += itemGap
                    drawWeatherBadgeLeftAnchored(canvas, x, bottomCenterY, density, config, sim, adaptiveFg, rowScale)
                    x += leftWeatherWPx
                }
                val row2W = x - startX
                drawSideAlertsBesideStack(max(row1W, row2W))
            }
            "logo_top_clock_bottom" -> {
                val chip = config.dualStatusBar.clockChip
                val chipInsetPx = dp(density, clockChipInsetDp(chip))
                var x = startX
                if (hasLeftLogo || hasRightLogo) {
                    drawCustomLogoRightAnchored(canvas, x + logoW, topCenterY, density, config, adaptiveFg)
                    x += logoW + itemGap
                }
                val dateW = datePaint.measureText(dateStr)
                applyDateTextStyle(datePaint, config, adaptiveFg, x, dateW)
                canvas.drawText(dateStr, x, centeredBaselineY(topCenterY, datePaint), datePaint)
                var row1W = (x - startX) + dateW
                if (hasLeftAfterClockWeather) {
                    drawWeatherBadgeLeftAnchored(canvas, startX + row1W + itemGap, topCenterY, density, config, sim, adaptiveFg, rowScale)
                    row1W += itemGap + leftWeatherWPx
                }
                var bx = startX
                if (hasLeftBeforeClockWeather) {
                    drawWeatherBadgeLeftAnchored(canvas, bx, bottomCenterY, density, config, sim, adaptiveFg, rowScale)
                    bx += leftWeatherWPx + itemGap
                }
                val timeW = timePaint.measureText(sim.timeText)
                val timeStartX = bx + chipInsetPx
                if (chip.enabled) {
                    val halfH = timePaint.textSize * 0.48f
                    drawClockChipBackground(
                        canvas = canvas,
                        contentLeft = timeStartX,
                        contentRight = timeStartX + timeW,
                        contentTop = bottomCenterY - halfH,
                        contentBottom = bottomCenterY + halfH,
                        containerHeight = height,
                        density = density,
                        chip = chip,
                        adaptiveFg = adaptiveFg,
                        darkBackdrop = sim.darkBackdrop
                    )
                }
                applyClockTextStyle(timePaint, config, adaptiveFg, timeStartX, timeW)
                canvas.drawText(sim.timeText, timeStartX, centeredBaselineY(bottomCenterY, timePaint), timePaint)
                bx = timeStartX + timeW + chipInsetPx
                if (hasLeftBottomLogo) {
                    bx += itemGap
                    drawCustomLogoRightAnchored(canvas, bx + logoW, bottomCenterY, density, config, adaptiveFg)
                    bx += logoW
                }
                if (hasLeftBottomWeather) {
                    bx += itemGap
                    drawWeatherBadgeLeftAnchored(canvas, bx, bottomCenterY, density, config, sim, adaptiveFg, rowScale)
                    bx += leftWeatherWPx
                }
                val row2W = bx - startX
                drawSideAlertsBesideStack(max(row1W, row2W))
            }
            else -> {
                // clock_top_date_bottom
                val chip = config.dualStatusBar.clockChip
                val chipInsetPx = dp(density, clockChipInsetDp(chip))
                val timeW = timePaint.measureText(sim.timeText)
                val dateW = datePaint.measureText(dateStr)
                val topLead = (if (hasLeftBeforeClockWeather) leftWeatherWPx + itemGap else 0f) +
                    (if (hasLeftLogo) logoW + itemGap else 0f)
                val botLead = if (hasLeftBottomLogo) logoW + itemGap else 0f
                val chipLeftContent = startX + min(topLead, botLead) + chipInsetPx
                val chipRightContent = max(startX + topLead + chipInsetPx + timeW, startX + botLead + chipInsetPx + dateW)
                if (chip.enabled) {
                    drawClockChipBackground(
                        canvas = canvas,
                        contentLeft = chipLeftContent,
                        contentRight = chipRightContent,
                        contentTop = topCenterY - timePaint.textSize * 0.48f,
                        contentBottom = bottomCenterY + datePaint.textSize * 0.48f,
                        containerHeight = height,
                        density = density,
                        chip = chip,
                        adaptiveFg = adaptiveFg,
                        darkBackdrop = sim.darkBackdrop
                    )
                }
                var x = startX
                if (hasLeftBeforeClockWeather) {
                    drawWeatherBadgeLeftAnchored(canvas, x, topCenterY, density, config, sim, adaptiveFg, rowScale)
                    x += leftWeatherWPx + itemGap
                }
                if (hasLeftLogo) {
                    drawCustomLogoRightAnchored(canvas, x + logoW, topCenterY, density, config, adaptiveFg)
                    x += logoW + itemGap
                }
                x += chipInsetPx
                applyClockTextStyle(timePaint, config, adaptiveFg, x, timeW)
                canvas.drawText(sim.timeText, x, centeredBaselineY(topCenterY, timePaint), timePaint)
                x += timeW + chipInsetPx
                if (hasRightLogo) {
                    x += itemGap
                    drawCustomLogoRightAnchored(canvas, x + logoW, topCenterY, density, config, adaptiveFg)
                    x += logoW
                }
                if (hasLeftAfterClockWeather) {
                    x += itemGap
                    drawWeatherBadgeLeftAnchored(canvas, x, topCenterY, density, config, sim, adaptiveFg, rowScale)
                    x += leftWeatherWPx
                }
                val row1W = x - startX
                var bx = startX
                if (hasLeftBottomLogo) {
                    drawCustomLogoRightAnchored(canvas, bx + logoW, bottomCenterY, density, config, adaptiveFg)
                    bx += logoW + itemGap
                }
                bx += chipInsetPx
                applyDateTextStyle(datePaint, config, adaptiveFg, bx, dateW)
                canvas.drawText(dateStr, bx, centeredBaselineY(bottomCenterY, datePaint), datePaint)
                bx += dateW + chipInsetPx
                if (hasLeftBottomWeather) {
                    bx += itemGap
                    drawWeatherBadgeLeftAnchored(canvas, bx, bottomCenterY, density, config, sim, adaptiveFg, rowScale)
                    bx += leftWeatherWPx
                }
                val row2W = bx - startX
                drawSideAlertsBesideStack(max(row1W, row2W))
            }
        }
    }

    private fun ensureReadableAccent(color: Int, darkBackdrop: Boolean): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(color or 0xFF000000.toInt(), hsv)
        if (darkBackdrop) {
            if (hsv[2] < 0.78f) hsv[2] = 0.92f
            if (hsv[1] > 0.15f && hsv[1] < 0.45f) hsv[1] = 0.55f
        } else {
            if (hsv[2] > 0.68f) hsv[2] = 0.58f
            if (hsv[1] > 0.12f && hsv[1] < 0.55f) hsv[1] = 0.68f
        }
        return Color.HSVToColor(255, hsv)
    }

    private fun drawLiveNotificationBitmaps(
        canvas: Canvas,
        startX: Float,
        centerY: Float,
        density: Float,
        rowScale: Float,
        notifBaseDp: Float,
        iconSpacingDp: Float,
        fgColor: Int,
        darkBackdrop: Boolean,
        colorMode: String,
        icons: List<LiveNotificationIcon>,
        overflowCount: Int,
        livePill: LiveNotificationPill? = null,
        fontWeight: Int = 600,
        debugBoxes: Boolean = false,
        densityScale: Float = 1.0f,
        config: StatusBarConfig = StatusBarConfig(),
        maxPillDp: Float = 156f,
        availableWidthPx: Float = Float.POSITIVE_INFINITY
    ) {
        if (livePill == null && icons.isEmpty() && overflowCount <= 0) return
        val stripLayout = resolveLiveStripLayout(
            density = density,
            rowScale = rowScale,
            notifBaseDp = notifBaseDp,
            iconSpacingDp = iconSpacingDp,
            fontWeight = fontWeight,
            densityScale = densityScale,
            config = config,
            livePill = livePill,
            staticCount = icons.size,
            overflowCount = overflowCount,
            maxPillDp = maxPillDp,
            availableWidthPx = availableWidthPx
        )
        val violetStroke = Color.argb(235, 168, 85, 247)
        val violetFill = Color.argb(30, 168, 85, 247)
        val smallIconSize = dp(density, notifBaseDp) * rowScale
        val fullAppIconSize = dp(density, notifBaseDp * 0.96f) * rowScale
        val gap = dp(density, max(2.5f, iconSpacingDp * 0.68f) * densityScale) * rowScale
        val rawBitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            alpha = 255
        }
        val tintedPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            alpha = 255
        }
        var x = startX
        val dst = RectF()

        if (livePill != null) {
            val nowUptime = SystemClock.uptimeMillis()
            val sig = livePillSignature(livePill)
            if (sig != lastRenderedPillSig) {
                lastRenderedPillSig = sig
                lastPillChangeUptimeMs = nowUptime
            }
            val animElapsed = (nowUptime - lastPillChangeUptimeMs).coerceIn(0L, LIVE_PILL_TRANSITION_MS)
            val animT = animElapsed.toFloat() / LIVE_PILL_TRANSITION_MS.toFloat()
            val eased = 1f - (1f - animT) * (1f - animT) * (1f - animT)
            val pillAlphaScale = (0.45f + 0.55f * eased).coerceIn(0f, 1f)
            val slideOffsetX = (1f - eased) * dp(density, 4.5f) * rowScale

            val pillDensity = densityScale.coerceIn(0.75f, 1.45f)
            val pillH = dp(density, (notifBaseDp * 1.10f).coerceIn(12.5f, 22.5f)) * rowScale
            val pillW = stripLayout.pillWidthPx
            val padH = dp(density, 5.8f * pillDensity) * rowScale
            val iconSz = pillH * 0.65f
            val innerGap = dp(density, 3.6f * pillDensity) * rowScale
            val pillBgColor = if (livePill.bgColor != 0) {
                ensureReadablePillBg(livePill.bgColor)
            } else {
                Color.parseColor("#2563EB")
            }
            val lum = 0.299f * Color.red(pillBgColor) +
                0.587f * Color.green(pillBgColor) +
                0.114f * Color.blue(pillBgColor)
            val pillFgColor = if (lum > 172f) Color.parseColor("#0F172A") else Color.WHITE

            val pillRect = RectF(x + slideOffsetX, centerY - pillH / 2f, x + slideOffsetX + pillW, centerY + pillH / 2f)
            val cornerR = pillH / 2f
            val capsulePath = Path().apply {
                addRoundRect(pillRect, cornerR, cornerR, Path.Direction.CW)
            }

            val layerAlpha = (255f * pillAlphaScale).toInt().coerceIn(0, 255)
            val pillSave = if (layerAlpha < 252) {
                canvas.saveLayerAlpha(
                    pillRect.left - dp(density, 2f),
                    pillRect.top - dp(density, 2f),
                    pillRect.right + dp(density, 2f),
                    pillRect.bottom + dp(density, 3f),
                    layerAlpha
                )
            } else {
                canvas.save()
            }

            // Subtle drop depth for One UI Now Bar elevation
            if (!darkBackdrop) {
                val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(34, 15, 23, 42)
                    style = Paint.Style.FILL
                }
                canvas.drawRoundRect(
                    pillRect.left,
                    pillRect.top + dp(density, 0.9f),
                    pillRect.right,
                    pillRect.bottom + dp(density, 0.9f),
                    cornerR,
                    cornerR,
                    shadowPaint
                )
            }

            // Satin One UI Now Bar capsule gradient
            val topColor = blendRgb(pillBgColor, Color.WHITE, 0.14f)
            val bottomColor = blendRgb(pillBgColor, Color.BLACK, 0.16f)
            val pillBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                shader = LinearGradient(
                    pillRect.left,
                    pillRect.top,
                    pillRect.left,
                    pillRect.bottom,
                    intArrayOf(topColor, pillBgColor, bottomColor),
                    floatArrayOf(0f, 0.45f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRoundRect(pillRect, cornerR, cornerR, pillBgPaint)

            // Optional bottom inline progress track clipped inside the capsule
            if (livePill.progressMax > 0 && livePill.progress >= 0) {
                val frac = (livePill.progress.toFloat() / livePill.progressMax.toFloat()).coerceIn(0f, 1f)
                val barH = dp(density, 1.8f) * rowScale
                val progSave = canvas.save()
                canvas.clipPath(capsulePath)
                val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(56, Color.red(pillFgColor), Color.green(pillFgColor), Color.blue(pillFgColor))
                    style = Paint.Style.FILL
                }
                canvas.drawRect(pillRect.left, pillRect.bottom - barH, pillRect.right, pillRect.bottom, trackPaint)
                val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(225, Color.red(pillFgColor), Color.green(pillFgColor), Color.blue(pillFgColor))
                    style = Paint.Style.FILL
                }
                canvas.drawRect(
                    pillRect.left,
                    pillRect.bottom - barH,
                    pillRect.left + pillRect.width() * frac,
                    pillRect.bottom,
                    fillPaint
                )
                canvas.restoreToCount(progSave)
            }

            // Crisp translucent inner specular glass border
            val borderStroke = dp(density, 0.7f)
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = borderStroke
                color = if (lum > 172f) Color.argb(38, 15, 23, 42) else Color.argb(62, 255, 255, 255)
            }
            val inset = borderStroke * 0.5f
            canvas.drawRoundRect(
                pillRect.left + inset,
                pillRect.top + inset,
                pillRect.right - inset,
                pillRect.bottom - inset,
                (cornerR - inset).coerceAtLeast(1f),
                (cornerR - inset).coerceAtLeast(1f),
                borderPaint
            )

            // Reserve right-side slots for stack dots and live equalizer / pulsing dot
            val hasEq = stripLayout.showEqOrPulse && livePill.isMedia && livePill.isPlayingMedia
            val hasPulse = stripLayout.showEqOrPulse && !hasEq && hasPulsingLiveDot(livePill)
            val hasStack = stripLayout.showStackDots && livePill.stackCount > 1
            var contentRight = pillRect.right - padH

            if (hasStack) {
                val dotR = dp(density, 1.05f * pillDensity) * rowScale
                val dotCount = livePill.stackCount.coerceIn(2, 3)
                val dotGap = dp(density, 1.35f * pillDensity) * rowScale
                val totalDotsH = dotCount * dotR * 2f + (dotCount - 1) * dotGap
                val dotCx = contentRight - dotR
                var dotCy = centerY - totalDotsH / 2f + dotR
                val activeDotIdx = livePill.stackIndex % dotCount
                val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
                for (i in 0 until dotCount) {
                    dotPaint.color = pillFgColor
                    dotPaint.alpha = if (i == activeDotIdx) 240 else 95
                    canvas.drawCircle(dotCx, dotCy, dotR, dotPaint)
                    dotCy += dotR * 2f + dotGap
                }
                contentRight -= (dotR * 2f + innerGap * 0.75f)
            }

            if (hasEq) {
                val eqTotalW = dp(density, 8.2f * pillDensity) * rowScale
                val eqBarW = dp(density, 1.55f * pillDensity) * rowScale
                val eqBarGap = (eqTotalW - eqBarW * 3f) / 2f
                val eqMaxH = pillH * 0.56f
                val eqMinH = pillH * 0.18f
                val eqStartX = contentRight - eqTotalW
                val eqPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = pillFgColor
                    alpha = 236
                    style = Paint.Style.FILL
                }
                val phases = floatArrayOf(
                    0.5f + 0.5f * sin(nowUptime / 165.0).toFloat(),
                    0.5f + 0.5f * sin(nowUptime / 130.0 + 1.9).toFloat(),
                    0.5f + 0.5f * sin(nowUptime / 195.0 + 3.7).toFloat()
                )
                for (i in 0 until 3) {
                    val barH = eqMinH + (eqMaxH - eqMinH) * phases[i]
                    val bx = eqStartX + i * (eqBarW + eqBarGap)
                    val br = eqBarW / 2f
                    canvas.drawRoundRect(
                        bx,
                        centerY - barH / 2f,
                        bx + eqBarW,
                        centerY + barH / 2f,
                        br,
                        br,
                        eqPaint
                    )
                }
                contentRight -= (eqTotalW + innerGap * 0.85f)
            } else if (hasPulse) {
                val pulseW = dp(density, 4.8f * pillDensity) * rowScale
                val pulseCx = contentRight - pulseW / 2f
                val pulseWave = 0.5f + 0.5f * sin(nowUptime / 330.0).toFloat()
                val coreR = dp(density, 1.65f * pillDensity) * rowScale
                val haloR = coreR * (1.25f + 0.45f * pulseWave)
                val pulsePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = pillFgColor
                    style = Paint.Style.FILL
                    alpha = (42 + 68 * pulseWave).toInt().coerceIn(0, 255)
                }
                canvas.drawCircle(pulseCx, centerY, haloR, pulsePaint)
                pulsePaint.alpha = (180 + 75 * pulseWave).toInt().coerceIn(0, 255)
                canvas.drawCircle(pulseCx, centerY, coreR, pulsePaint)
                contentRight -= (pulseW + innerGap * 0.75f)
            }

            val isIconOnlyPill = !stripLayout.showText && !hasEq && !hasPulse && !hasStack
            val iconLeft = if (isIconOnlyPill) {
                pillRect.centerX() - iconSz / 2f
            } else {
                pillRect.left + padH
            }
            dst.set(iconLeft, centerY - iconSz / 2f, iconLeft + iconSz, centerY + iconSz / 2f)
            val sportsLogoBmp = if (livePill.category == LivePillCategory.SPORTS) {
                livePill.sportsScore?.team1Logo?.takeUnless { it.isRecycled }
            } else {
                null
            }
            if (sportsLogoBmp != null) {
                canvas.drawBitmap(sportsLogoBmp, null, dst, rawBitmapPaint)
            } else if ((colorMode == "app_icon" || livePill.smallIcon === livePill.appIcon || livePill.category == LivePillCategory.SPORTS) &&
                livePill.appIcon != null &&
                !livePill.appIcon.isRecycled
            ) {
                canvas.drawBitmap(livePill.appIcon, null, dst, rawBitmapPaint)
            } else if (!livePill.smallIcon.isRecycled) {
                tintedPaint.colorFilter = PorterDuffColorFilter(pillFgColor, PorterDuff.Mode.SRC_IN)
                canvas.drawBitmap(livePill.smallIcon, null, dst, tintedPaint)
            }

            val rawLabel = formatLivePillRawText(livePill)
            if (stripLayout.showText && rawLabel.isNotBlank()) {
                val pillFontScale = resolveFontScale(config, StatusBarFontSlot.LIVE_PILL)
                val pillTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = pillFgColor
                    alpha = 255
                    textSize = dp(density, (notifBaseDp * 0.68f).coerceIn(8.5f, 14f) * pillFontScale) * rowScale
                    typeface = resolveStatusTypeface(config, (fontWeight + 100).coerceIn(500, 800), StatusBarFontSlot.LIVE_PILL)
                    letterSpacing = resolveFontSpacing(config, -0.01f, StatusBarFontSlot.LIVE_PILL)
                    textAlign = Paint.Align.LEFT
                }
                val textX = iconLeft + iconSz + innerGap
                val availTextW = (contentRight - textX).coerceAtLeast(0f)
                if (availTextW > dp(density, 6f)) {
                    val fullTextW = pillTextPaint.measureText(rawLabel)
                    val overflows = fullTextW > availTextW + dp(density, 1.5f)
                    lastPillTextOverflowed = overflows
                    val scrollOffsetX = if (overflows) {
                        val overflowPx = fullTextW - availTextW + dp(density, 4f)
                        val pauseStartMs = 1500L
                        val pauseEndMs = 1100L
                        val scrollSpeedPxPerSec = dp(density, 26f).coerceAtLeast(18f)
                        val scrollDurationMs = ((overflowPx / scrollSpeedPxPerSec) * 1000f).toLong().coerceAtLeast(650L)
                        val cycleMs = pauseStartMs + scrollDurationMs + pauseEndMs
                        val elapsedInCycle = (nowUptime - lastPillChangeUptimeMs).coerceAtLeast(0L) % cycleMs
                        when {
                            elapsedInCycle <= pauseStartMs -> 0f
                            elapsedInCycle >= pauseStartMs + scrollDurationMs -> overflowPx
                            else -> {
                                val frac = (elapsedInCycle - pauseStartMs).toFloat() / scrollDurationMs.toFloat()
                                overflowPx * frac
                            }
                        }
                    } else {
                        0f
                    }
                    canvas.save()
                    canvas.clipRect(textX, pillRect.top, contentRight, pillRect.bottom)
                    canvas.drawText(rawLabel, textX - scrollOffsetX, centeredBaselineY(centerY, pillTextPaint), pillTextPaint)
                    canvas.restore()
                } else {
                    lastPillTextOverflowed = false
                }
            } else {
                lastPillTextOverflowed = false
            }

            canvas.restoreToCount(pillSave)

            if (debugBoxes) {
                drawDebugBoundingBox(canvas, pillRect.left, pillRect.top, pillRect.right, pillRect.bottom, density, violetStroke, violetFill)
            }
            x += pillW + gap
        }

        val pureAdaptiveFg = if (darkBackdrop) Color.WHITE else Color.parseColor("#0F172A")
        val visibleIcons = icons.take(stripLayout.visibleStaticCount)
        for (item in visibleIcons) {
            if (colorMode == "app_icon" && item.appIcon != null && !item.appIcon.isRecycled) {
                dst.set(
                    x,
                    centerY - fullAppIconSize / 2f,
                    x + fullAppIconSize,
                    centerY + fullAppIconSize / 2f
                )
                canvas.drawBitmap(item.appIcon, null, dst, rawBitmapPaint)
                if (debugBoxes) {
                    drawDebugBoundingBox(canvas, dst.left, dst.top, dst.right, dst.bottom, density, violetStroke, violetFill)
                }
                x += fullAppIconSize + gap
                continue
            }
            if (item.smallIcon.isRecycled) continue
            val tint = when {
                colorMode == "adaptive_monochrome" -> pureAdaptiveFg
                colorMode == "monochrome" -> fgColor
                item.accentColor != 0 -> ensureReadableAccent(item.accentColor, darkBackdrop)
                else -> fgColor
            }
            tintedPaint.colorFilter = PorterDuffColorFilter(tint, PorterDuff.Mode.SRC_IN)
            dst.set(
                x,
                centerY - smallIconSize / 2f,
                x + smallIconSize,
                centerY + smallIconSize / 2f
            )
            canvas.drawBitmap(item.smallIcon, null, dst, tintedPaint)
            if (debugBoxes) {
                drawDebugBoundingBox(canvas, dst.left, dst.top, dst.right, dst.bottom, density, violetStroke, violetFill)
            }
            x += smallIconSize + gap
        }
        if (stripLayout.showOverflowDot) {
            val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (colorMode == "adaptive_monochrome") pureAdaptiveFg else fgColor
                alpha = 245
                style = Paint.Style.FILL
            }
            val r = dp(density, (notifBaseDp * 0.145f).coerceIn(1.8f, 3.0f)) * rowScale
            canvas.drawCircle(x + r, centerY, r, dotPaint)
        }
    }

    private fun drawLeftNotificationStrip(
        canvas: Canvas,
        startX: Float,
        centerY: Float,
        density: Float,
        fgColor: Int,
        strokeDp: Float,
        colorMode: String = "app_tinted",
        showLivePill: Boolean = true,
        showStaticIcons: Boolean = true,
        config: StatusBarConfig = StatusBarConfig(),
        darkBackdrop: Boolean = true
    ) {
        val pureAdaptiveFg = if (darkBackdrop) Color.WHITE else Color.parseColor("#0F172A")
        val isMono = colorMode == "monochrome" || colorMode == "adaptive_monochrome"
        val monoFg = if (colorMode == "adaptive_monochrome") pureAdaptiveFg else fgColor
        val bellColor = if (isMono) monoFg else Color.parseColor("#F59E0B")
        val msgColor = if (isMono) monoFg else Color.parseColor("#22C55E")
        val mailColor = if (isMono) monoFg else Color.parseColor("#EF4444")

        val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = fgColor
            alpha = 236
            style = Paint.Style.STROKE
            strokeWidth = dp(density, strokeDp * 0.85f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = fgColor
            alpha = 236
            style = Paint.Style.FILL
        }
        var x = startX
        val gap = dp(density, 6.2f)

        if (showLivePill) {
            val pillH = dp(density, 11.8f)
            val pillFontScale = resolveFontScale(config, StatusBarFontSlot.LIVE_PILL)
            val pillTextP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = dp(density, 7.2f * pillFontScale)
                typeface = resolveStatusTypeface(config, 700, StatusBarFontSlot.LIVE_PILL)
                letterSpacing = resolveFontSpacing(config, -0.02f, StatusBarFontSlot.LIVE_PILL)
            }
            val label = "04:23"
            val padH = dp(density, 4.4f)
            val iconD = dp(density, 6.2f)
            val innerGap = dp(density, 2.6f)
            val pulseD = dp(density, 3.2f)
            val pillW = padH * 2f + iconD + innerGap + pillTextP.measureText(label) + innerGap * 0.7f + pulseD
            val pillTop = centerY - pillH / 2f
            val pillBot = centerY + pillH / 2f
            val pillBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                shader = LinearGradient(
                    x, pillTop, x, pillBot,
                    intArrayOf(Color.parseColor("#3B82F6"), Color.parseColor("#2563EB"), Color.parseColor("#1D4ED8")),
                    floatArrayOf(0f, 0.45f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRoundRect(x, pillTop, x + pillW, pillBot, pillH / 2f, pillH / 2f, pillBg)
            val borderP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = dp(density, 0.65f)
                color = Color.argb(65, 255, 255, 255)
            }
            val bInset = dp(density, 0.35f)
            canvas.drawRoundRect(
                x + bInset, pillTop + bInset,
                x + pillW - bInset, pillBot - bInset,
                pillH / 2f - bInset, pillH / 2f - bInset, borderP
            )
            val iconCx = x + padH + iconD / 2f
            val miniStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.STROKE
                strokeWidth = dp(density, 1.05f)
                strokeCap = Paint.Cap.ROUND
            }
            canvas.drawCircle(iconCx, centerY, iconD * 0.42f, miniStroke)
            canvas.drawLine(iconCx, centerY, iconCx, centerY - iconD * 0.24f, miniStroke)
            canvas.drawLine(iconCx, centerY, iconCx + iconD * 0.18f, centerY + iconD * 0.1f, miniStroke)
            canvas.drawText(label, x + padH + iconD + innerGap, centeredBaselineY(centerY, pillTextP), pillTextP)
            val pulseCx = x + pillW - padH - pulseD / 2f
            val dotP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(90, 255, 255, 255)
                style = Paint.Style.FILL
            }
            canvas.drawCircle(pulseCx, centerY, pulseD * 0.5f, dotP)
            dotP.color = Color.WHITE
            canvas.drawCircle(pulseCx, centerY, pulseD * 0.3f, dotP)
            x += pillW + dp(density, 5.2f)
        }

        if (!showStaticIcons) return

        if (colorMode == "app_icon") {
            val badgeR = dp(density, 5.4f)
            val badgeBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            val glyphStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.STROKE
                strokeWidth = dp(density, 1.15f)
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            val glyphFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.FILL
            }

            if (!showLivePill) {
                // 1) Amber Alert Badge
                val cx1 = x + badgeR
                badgeBg.color = bellColor
                canvas.drawCircle(cx1, centerY, badgeR, badgeBg)
                val bp = Path().apply {
                    moveTo(cx1 - dp(density, 2.4f), centerY + dp(density, 1.6f))
                    lineTo(cx1 - dp(density, 1.8f), centerY - dp(density, 1.0f))
                    quadTo(cx1, centerY - dp(density, 3.2f), cx1 + dp(density, 1.8f), centerY - dp(density, 1.0f))
                    lineTo(cx1 + dp(density, 2.4f), centerY + dp(density, 1.6f))
                    close()
                }
                canvas.drawPath(bp, glyphStroke)
                canvas.drawCircle(cx1, centerY + dp(density, 2.7f), dp(density, 0.65f), glyphFill)
                x += badgeR * 2f + dp(density, 4.8f)
            }

            // 2) Green Messages Badge
            val cx2 = x + badgeR
            badgeBg.color = msgColor
            canvas.drawCircle(cx2, centerY, badgeR, badgeBg)
            canvas.drawRoundRect(
                cx2 - dp(density, 2.9f), centerY - dp(density, 2.3f),
                cx2 + dp(density, 2.9f), centerY + dp(density, 1.9f),
                dp(density, 1.2f), dp(density, 1.2f), glyphStroke
            )
            x += badgeR * 2f + dp(density, 4.8f)

            // 3) Red Mail Badge
            val cx3 = x + badgeR
            badgeBg.color = mailColor
            canvas.drawCircle(cx3, centerY, badgeR, badgeBg)
            val mTop = centerY - dp(density, 2.2f)
            val mBot = centerY + dp(density, 2.2f)
            canvas.drawRoundRect(cx3 - dp(density, 3.1f), mTop, cx3 + dp(density, 3.1f), mBot, dp(density, 1.0f), dp(density, 1.0f), glyphStroke)
            canvas.drawLine(cx3 - dp(density, 2.5f), mTop + dp(density, 0.6f), cx3, centerY + dp(density, 0.4f), glyphStroke)
            canvas.drawLine(cx3 + dp(density, 2.5f), mTop + dp(density, 0.6f), cx3, centerY + dp(density, 0.4f), glyphStroke)
            return
        }

        if (!showLivePill) {
            // 1) Alert Bell glyph
            strokeP.color = bellColor
            fillP.color = bellColor
            val bellW = dp(density, 9.2f)
            val bellCx = x + bellW / 2f
            val bellPath = Path().apply {
                moveTo(bellCx - dp(density, 3.6f), centerY + dp(density, 2.5f))
                lineTo(bellCx - dp(density, 2.8f), centerY - dp(density, 1.5f))
                quadTo(bellCx, centerY - dp(density, 5.2f), bellCx + dp(density, 2.8f), centerY - dp(density, 1.5f))
                lineTo(bellCx + dp(density, 3.6f), centerY + dp(density, 2.5f))
                close()
            }
            canvas.drawPath(bellPath, strokeP)
            canvas.drawCircle(bellCx, centerY + dp(density, 4.1f), dp(density, 0.9f), fillP)
            x += bellW + gap
        }

        // 2) Message bubble app icon
        strokeP.color = msgColor
        val msgW = dp(density, 9.6f)
        val msgH = dp(density, 7.6f)
        canvas.drawRoundRect(
            x, centerY - msgH / 2f - dp(density, 0.4f),
            x + msgW, centerY + msgH / 2f - dp(density, 0.4f),
            dp(density, 2.1f), dp(density, 2.1f), strokeP
        )
        canvas.drawLine(
            x + dp(density, 2.2f), centerY + msgH / 2f - dp(density, 0.4f),
            x + dp(density, 1.0f), centerY + msgH / 2f + dp(density, 1.8f),
            strokeP
        )
        x += msgW + gap

        // 3) Mail / App envelope icon
        strokeP.color = mailColor
        val mailW = dp(density, 10.2f)
        val mailH = dp(density, 7.4f)
        val mailTop = centerY - mailH / 2f
        canvas.drawRoundRect(x, mailTop, x + mailW, mailTop + mailH, dp(density, 1.6f), dp(density, 1.6f), strokeP)
        canvas.drawLine(x + dp(density, 1.0f), mailTop + dp(density, 1.0f), x + mailW / 2f, centerY + dp(density, 0.4f), strokeP)
        canvas.drawLine(x + mailW - dp(density, 1.0f), mailTop + dp(density, 1.0f), x + mailW / 2f, centerY + dp(density, 0.4f), strokeP)
    }

    fun drawStandaloneLogo(
        canvas: Canvas,
        width: Float,
        height: Float,
        density: Float,
        config: StatusBarConfig,
        sim: SimulationState
    ) {
        if (!config.customLogo.enabled) return
        val adaptiveFg = if (config.colorMode == "custom") {
            safeColor(config.customTintColor, Color.WHITE)
        } else {
            if (sim.darkBackdrop) Color.WHITE else Color.parseColor("#0F172A")
        }
        val drawW = dp(density, measureCustomLogoWidthDp(config))
        val rightEdge = (width + drawW) / 2f
        drawCustomLogoRightAnchored(
            canvas = canvas,
            rightEdge = rightEdge,
            centerY = height / 2f,
            density = density,
            config = config,
            adaptiveFg = adaptiveFg
        )
    }

    private fun drawCustomLogoRightAnchored(
        canvas: Canvas,
        rightEdge: Float,
        centerY: Float,
        density: Float,
        config: StatusBarConfig,
        adaptiveFg: Int
    ): Float {
        val logo = config.customLogo
        val hPx = dp(density, logo.size.coerceIn(12, 26).toFloat())
        val tintColor = if (logo.colorMode == "custom") {
            safeColor(logo.customColor, adaptiveFg)
        } else {
            adaptiveFg
        }

        if (logo.logoId == "mode_text") {
            val label = logo.customBadgeText.trim().take(16)
            if (label.isNotEmpty()) {
                val pillH = hPx.coerceIn(dp(density, 13f), dp(density, 22f))
                val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = (pillH * 0.64f).coerceIn(dp(density, 8.5f), dp(density, 13f))
                    typeface = MEDIUM_BOLD_TYPEFACE
                    color = tintColor
                }
                val textW = textPaint.measureText(label)
                val padH = dp(density, 5.5f)
                val pillW = (textW + padH * 2f).coerceIn(dp(density, 20f), dp(density, 96f))
                val left = rightEdge - pillW
                val top = centerY - pillH / 2f
                val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(46, Color.red(tintColor), Color.green(tintColor), Color.blue(tintColor))
                    style = Paint.Style.FILL
                }
                val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(128, Color.red(tintColor), Color.green(tintColor), Color.blue(tintColor))
                    style = Paint.Style.STROKE
                    strokeWidth = dp(density, 0.9f)
                }
                val r = pillH / 2f
                canvas.drawRoundRect(left, top, rightEdge, top + pillH, r, r, bgPaint)
                canvas.drawRoundRect(left, top, rightEdge, top + pillH, r, r, strokePaint)
                val fm = textPaint.fontMetrics
                val baseline = centerY - (fm.ascent + fm.descent) / 2f
                canvas.drawText(label, left + (pillW - textW) / 2f, baseline, textPaint)
                return left
            }
        }

        if (logo.logoId == "custom_image") {
            val bmp = decodeCustomLogoBitmap(logo.customImageDataUrl)
            if (bmp != null && !bmp.isRecycled && bmp.width > 0 && bmp.height > 0) {
                val left = rightEdge - hPx
                val top = centerY - hPx / 2f
                logoBmpDstRect.set(left, top, rightEdge, top + hPx)
                val crop = min(bmp.width, bmp.height)
                val sx = (bmp.width - crop) / 2
                val sy = (bmp.height - crop) / 2
                logoBmpSrcRect.set(sx, sy, sx + crop, sy + crop)
                logoBmpPaint.colorFilter = if (logo.colorMode != "original") {
                    if (cachedLogoColorFilter != null && cachedLogoTintColor == tintColor) {
                        cachedLogoColorFilter
                    } else {
                        PorterDuffColorFilter(tintColor, PorterDuff.Mode.SRC_IN).also {
                            cachedLogoTintColor = tintColor
                            cachedLogoColorFilter = it
                        }
                    }
                } else {
                    null
                }
                canvas.save()
                logoClipPath.reset()
                logoClipPath.addOval(logoBmpDstRect, Path.Direction.CW)
                canvas.clipPath(logoClipPath)
                canvas.drawBitmap(bmp, logoBmpSrcRect, logoBmpDstRect, logoBmpPaint)
                canvas.restore()
                return left
            }
        }

        val logoPack = BuiltInIconPacks.findPack(logo.logoId)
        val packEmblem = logoPack?.emblem
        if (packEmblem != null) {
            val wPx = hPx * (packEmblem.viewportWidth / max(1f, packEmblem.viewportHeight))
            val left = rightEdge - wPx
            val top = centerY - hPx / 2f
            logoFillPaint.color = if (logo.colorMode == "custom") tintColor else (logoPack?.glyphTint ?: tintColor)
            BuiltInIconPacks.drawVectorGlyph(
                canvas = canvas,
                glyph = packEmblem,
                left = left,
                top = top,
                targetW = wPx,
                targetH = hPx,
                tintPaint = logoFillPaint
            )
            return left
        }

        val def = BUILT_IN_LOGOS_MAP[logo.logoId] ?: BUILT_IN_LOGOS_MAP["batman"] ?: return rightEdge
        val wPx = hPx * def.aspectRatio
        val left = rightEdge - wPx
        val top = centerY - hPx / 2f

        canvas.save()
        canvas.translate(left, top)
        canvas.scale(wPx / max(1f, def.vw), hPx / max(1f, def.vh))
        logoFillPaint.color = tintColor
        def.fillPaths.forEach { d ->
            val path = getOrParseSvgPath(d, evenOdd = def.evenOdd) ?: return@forEach
            canvas.drawPath(path, logoFillPaint)
        }
        logoStrokePaint.color = tintColor
        def.strokePaths.forEach { (d, sw) ->
            val path = getOrParseSvgPath(d) ?: return@forEach
            logoStrokePaint.strokeWidth = sw
            canvas.drawPath(path, logoStrokePaint)
        }
        canvas.restore()
        return left
    }

    fun drawImportedIconPreview(
        canvas: Canvas,
        icon: ImportedSvgIcon,
        width: Float,
        height: Float,
        fgColor: Int
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fgColor }
        val pad = min(width, height) * 0.1f
        val size = min(width, height) - pad * 2f
        val aspect = icon.viewportWidth / max(1f, icon.viewportHeight)
        val drawW = if (aspect >= 1f) size else size * aspect
        val drawH = if (aspect >= 1f) size / aspect else size
        val left = (width - drawW) / 2f
        val top = (height - drawH) / 2f
        drawImportedIcon(canvas, icon, left, top, drawW, drawH, paint, icon.tintMode)
    }

    private fun drawImportedIcon(
        canvas: Canvas,
        icon: ImportedSvgIcon,
        left: Float,
        top: Float,
        targetW: Float,
        targetH: Float,
        tintPaint: Paint,
        tintMode: String
    ) {
        val sx = targetW / max(1f, icon.viewportWidth)
        val sy = targetH / max(1f, icon.viewportHeight)
        canvas.save()
        canvas.translate(left, top)
        canvas.scale(sx, sy)
        icon.paths.forEach { sp ->
            val path = getOrParseSvgPath(sp.d) ?: return@forEach
            val hasStroke = !sp.stroke.isNullOrBlank() && sp.stroke != "none"
            val drawFill = sp.fill != "none" && (!sp.fill.isNullOrBlank() || !hasStroke)
            if (drawFill) {
                importedFillPaint.set(tintPaint)
                importedFillPaint.style = Paint.Style.FILL
                if (tintMode == "preserve" && !sp.fill.isNullOrBlank()) {
                    importedFillPaint.color = safeColor(sp.fill, tintPaint.color)
                }
                canvas.drawPath(path, importedFillPaint)
            }
            if (hasStroke) {
                importedStrokePaint.set(tintPaint)
                importedStrokePaint.style = Paint.Style.STROKE
                importedStrokePaint.strokeCap = Paint.Cap.ROUND
                importedStrokePaint.strokeJoin = Paint.Join.ROUND
                importedStrokePaint.strokeWidth = sp.strokeWidth?.toFloatOrNull() ?: 1.8f
                if (tintMode == "preserve") {
                    importedStrokePaint.color = safeColor(sp.stroke!!, tintPaint.color)
                }
                canvas.drawPath(path, importedStrokePaint)
            }
        }
        canvas.restore()
    }

    fun formatWeatherTemp(tempC: Float, unit: String, showUnitLetter: Boolean): String {
        val value = if (unit == "c") {
            tempC.roundToInt()
        } else {
            (tempC * 9f / 5f + 32f).roundToInt()
        }
        return if (showUnitLetter) "${value}°${unit.uppercase()}" else "${value}°"
    }

    fun formatWeatherTemp(config: StatusBarConfig, sim: SimulationState): String {
        val wb = config.weatherBadge
        return formatWeatherTemp(sim.weatherTempC, wb.unit, wb.showUnitLetter)
    }

    private fun resolveWeatherTempSizeDp(wb: WeatherBadgeConfig): Float {
        val iconDp = wb.sizeDp.coerceIn(9, 24).toFloat()
        return if (wb.tempFontSizeDp in 8..20) {
            wb.tempFontSizeDp.toFloat()
        } else {
            max(8.5f, iconDp * 0.78f)
        }
    }

    fun measureWeatherBadgeWidthDp(config: StatusBarConfig, sim: SimulationState): Float {
        val wb = config.weatherBadge
        if (!wb.enabled) return 0f
        val iconDp = wb.sizeDp.coerceIn(9, 24).toFloat()
        val gapDp = wb.iconTempGapDp.coerceIn(0, 8).toFloat()
        val showIcon = wb.displayMode != "temp_only"
        val showTemp = wb.displayMode != "icon_only"
        var total = 0f
        if (showIcon) total += iconDp
        if (showTemp) {
            val text = formatWeatherTemp(config, sim)
            val weatherFontScale = resolveFontScale(config, StatusBarFontSlot.WEATHER)
            val textSizeDp = resolveWeatherTempSizeDp(wb) * weatherFontScale
            weatherMeasurePaint.textSize = textSizeDp
            weatherMeasurePaint.typeface = resolveStatusTypeface(config, (config.systemIcons.fontWeight + 50).coerceIn(450, 800), StatusBarFontSlot.WEATHER)
            weatherMeasurePaint.letterSpacing = resolveFontSpacing(config, -0.02f, StatusBarFontSlot.WEATHER)
            val tempW = max(weatherMeasurePaint.measureText(text) + 1.5f, text.length * textSizeDp * 0.52f)
            if (showIcon) total += gapDp
            total += tempW
        }
        return total
    }

    private fun drawWeatherBadgeRightAnchored(
        canvas: Canvas,
        rightEdge: Float,
        centerY: Float,
        density: Float,
        config: StatusBarConfig,
        sim: SimulationState,
        adaptiveFg: Int
    ) {
        val totalW = dp(density, measureWeatherBadgeWidthDp(config, sim))
        drawWeatherBadgeLeftAnchored(
            canvas = canvas,
            startX = rightEdge - totalW,
            centerY = centerY,
            density = density,
            config = config,
            sim = sim,
            adaptiveFg = adaptiveFg,
            scaleFactor = 1f
        )
    }

    private fun drawWeatherBadgeLeftAnchored(
        canvas: Canvas,
        startX: Float,
        centerY: Float,
        density: Float,
        config: StatusBarConfig,
        sim: SimulationState,
        adaptiveFg: Int,
        scaleFactor: Float
    ) {
        val wb = config.weatherBadge
        if (!wb.enabled) return
        val iconDp = wb.sizeDp.coerceIn(9, 24).toFloat()
        val iconPx = dp(density, iconDp) * scaleFactor
        val weatherFontScale = resolveFontScale(config, StatusBarFontSlot.WEATHER)
        val textSizePx = dp(density, resolveWeatherTempSizeDp(wb) * weatherFontScale) * scaleFactor
        val gapPx = dp(density, wb.iconTempGapDp.coerceIn(0, 8).toFloat()) * scaleFactor
        val offsetYPx = dp(density, wb.offsetYDp.coerceIn(-6, 6).toFloat()) * scaleFactor
        val cy = centerY + offsetYPx
        val effectiveFg = if (wb.colorMode == "custom") {
            safeColor(wb.customColor, adaptiveFg)
        } else {
            adaptiveFg
        }
        val showIcon = wb.displayMode != "temp_only"
        val showTemp = wb.displayMode != "icon_only"
        val tempFirst = wb.iconSide == "temp_first"
        val label = if (showTemp) formatWeatherTemp(config, sim) else ""
        val textPaint = if (showTemp) {
            weatherTextPaint.apply {
                color = effectiveFg
                textSize = textSizePx
                typeface = resolveStatusTypeface(config, (config.systemIcons.fontWeight + 50).coerceIn(450, 800), StatusBarFontSlot.WEATHER)
                letterSpacing = resolveFontSpacing(config, -0.02f, StatusBarFontSlot.WEATHER)
                textAlign = Paint.Align.LEFT
            }
        } else null

        var x = startX
        if (tempFirst && showTemp && textPaint != null) {
            canvas.drawText(label, x, centeredBaselineY(cy, textPaint), textPaint)
            x += textPaint.measureText(label) + gapPx
        }
        if (showIcon) {
            canvas.save()
            canvas.translate(x, cy - iconPx / 2f)
            drawWeatherGlyph(
                canvas = canvas,
                sizePx = iconPx,
                condition = sim.weatherCondition,
                iconStyle = wb.iconStyle,
                fgColor = effectiveFg,
                darkBackdrop = sim.darkBackdrop,
                strokeWidth = config.systemIcons.strokeWidth.coerceIn(1.1f, 2.2f)
            )
            canvas.restore()
            x += iconPx + gapPx
        }
        if (!tempFirst && showTemp && textPaint != null) {
            canvas.drawText(label, x, centeredBaselineY(cy, textPaint), textPaint)
        }
    }

    fun drawWeatherGlyph(
        canvas: Canvas,
        sizePx: Float,
        condition: String,
        iconStyle: String,
        fgColor: Int,
        darkBackdrop: Boolean,
        strokeWidth: Float = 1.65f
    ) {
        val s = sizePx / 24f
        val isColor = iconStyle == "color_dynamic" || iconStyle == "oneui_soft"
        val isOutline = iconStyle == "outline"
        val isSoft = iconStyle == "oneui_soft"

        val sunColor = if (isColor) COLOR_SUN_YELLOW else fgColor
        val sunRayColor = if (isColor) COLOR_AMBER_500 else fgColor
        val moonColor = if (isColor) {
            if (darkBackdrop) COLOR_MOON_LIGHT else COLOR_MOON_INDIGO
        } else fgColor
        val cloudColor = if (isColor) {
            if (darkBackdrop) COLOR_CLOUD_LIGHT else COLOR_CLOUD_SLATE
        } else fgColor
        val rainColor = if (isColor) COLOR_CYAN_400 else fgColor
        val boltColor = if (isColor) COLOR_YELLOW_400 else fgColor
        val snowColor = if (isColor) {
            if (darkBackdrop) COLOR_SNOW_LIGHT else COLOR_SNOW_BLUE
        } else fgColor
        val fogColor = if (isColor) {
            if (darkBackdrop) COLOR_FOG_LIGHT else COLOR_CLOUD_SLATE
        } else fgColor

        val sw = strokeWidth.coerceIn(1.2f, 2.3f)

        canvas.save()
        canvas.scale(s, s)

        if (isSoft) {
            weatherHaloPaint.color = when (condition) {
                "clear_day" -> Color.argb(58, 251, 191, 36)
                "clear_night", "partly_cloudy_night" -> Color.argb(54, 99, 102, 241)
                "rain", "storm" -> Color.argb(52, 56, 189, 248)
                "snow" -> Color.argb(58, 186, 230, 253)
                else -> if (darkBackdrop) Color.argb(38, 255, 255, 255) else Color.argb(24, 15, 23, 42)
            }
            canvas.drawCircle(12f, 12f, 10.6f, weatherHaloPaint)
        }

        fun paintFor(col: Int, outline: Boolean = isOutline, width: Float = sw): Paint =
            weatherGlyphPaint.apply {
                color = col
                style = if (outline) Paint.Style.STROKE else Paint.Style.FILL
                this.strokeWidth = width
            }

        fun drawCloudShape(cx: Float, bottomY: Float, scaleC: Float, col: Int, alphaVal: Int = 255) {
            val p = paintFor(col, isOutline, sw).apply { alpha = alphaVal }
            if (isOutline) {
                val outlinePath = getOrParseSvgPath(WEATHER_CLOUD_OUTLINE_PATH)
                if (outlinePath != null) {
                    canvas.save()
                    canvas.translate(cx - 12f * scaleC, bottomY - 18.4f * scaleC)
                    canvas.scale(scaleC, scaleC)
                    canvas.drawPath(outlinePath, p)
                    canvas.restore()
                    return
                }
            }
            weatherCloudPath.reset()
            val w = 13.6f * scaleC
            val left = cx - w / 2f
            val rLeft = 3.4f * scaleC
            val rMid = 4.6f * scaleC
            val rRight = 3.0f * scaleC
            weatherCloudPath.addCircle(left + rLeft, bottomY - rLeft, rLeft, Path.Direction.CW)
            weatherCloudPath.addCircle(cx - 0.6f * scaleC, bottomY - rMid - 1.2f * scaleC, rMid, Path.Direction.CW)
            weatherCloudPath.addCircle(left + w - rRight, bottomY - rRight, rRight, Path.Direction.CW)
            weatherCloudPath.addRect(left + rLeft, bottomY - rLeft * 1.6f, left + w - rRight, bottomY, Path.Direction.CW)
            canvas.drawPath(weatherCloudPath, p)
        }

        when (condition) {
            "clear_day" -> {
                canvas.drawCircle(12f, 12f, if (isOutline) 4.4f else 4.9f, paintFor(sunColor, isOutline, sw))
                val rayP = paintFor(sunRayColor, true, if (isSoft) 2.1f else sw)
                for (deg in 0 until 360 step 45) {
                    val rad = Math.toRadians(deg.toDouble())
                    val r1 = 7.3f
                    val r2 = if (isSoft) 9.2f else 9.7f
                    canvas.drawLine(
                        12f + (cos(rad) * r1).toFloat(),
                        12f + (sin(rad) * r1).toFloat(),
                        12f + (cos(rad) * r2).toFloat(),
                        12f + (sin(rad) * r2).toFloat(),
                        rayP
                    )
                }
            }
            "clear_night" -> {
                val moonPath = getOrParseSvgPath(WEATHER_MOON_PATH)
                if (moonPath != null) {
                    canvas.drawPath(moonPath, paintFor(moonColor, isOutline, sw))
                }
                if (!isOutline) {
                    val starColor = if (isColor) COLOR_STAR_GOLD else fgColor
                    canvas.drawCircle(17.5f, 7.2f, 1.15f, paintFor(starColor, false))
                }
            }
            "partly_cloudy" -> {
                canvas.drawCircle(15.4f, 8.6f, 3.4f, paintFor(sunColor, isOutline, sw))
                val rayP = paintFor(sunRayColor, true, max(1.3f, sw - 0.15f))
                for (deg in -90..45 step 45) {
                    val rad = Math.toRadians(deg.toDouble())
                    canvas.drawLine(
                        15.4f + (cos(rad) * 5.0f).toFloat(),
                        8.6f + (sin(rad) * 5.0f).toFloat(),
                        15.4f + (cos(rad) * 6.5f).toFloat(),
                        8.6f + (sin(rad) * 6.5f).toFloat(),
                        rayP
                    )
                }
                drawCloudShape(11.4f, 18.6f, 0.92f, cloudColor)
            }
            "partly_cloudy_night" -> {
                val moonPath = getOrParseSvgPath(WEATHER_MOON_PATH)
                if (moonPath != null) {
                    canvas.save()
                    canvas.translate(6.6f, 0.4f)
                    canvas.scale(0.68f, 0.68f)
                    canvas.drawPath(moonPath, paintFor(moonColor, isOutline, sw * 1.2f))
                    canvas.restore()
                }
                if (!isOutline) {
                    val starColor = if (isColor) COLOR_STAR_GOLD else fgColor
                    canvas.drawCircle(19.6f, 5.6f, 0.95f, paintFor(starColor, false))
                }
                drawCloudShape(11.4f, 18.6f, 0.92f, cloudColor)
            }
            "cloudy" -> {
                if (isColor) {
                    drawCloudShape(13.8f, 13.6f, 0.72f, COLOR_CLOUD_BACK, 190)
                }
                drawCloudShape(11.8f, 18.6f, 1.0f, cloudColor)
            }
            "fog" -> {
                drawCloudShape(12f, 13.8f, 0.88f, cloudColor)
                val fogP = paintFor(fogColor, true, sw)
                canvas.drawLine(5.5f, 16.8f, 18.5f, 16.8f, fogP)
                fogP.alpha = 200
                canvas.drawLine(7.5f, 19.8f, 16.5f, 19.8f, fogP)
            }
            "rain" -> {
                drawCloudShape(12f, 14.5f, 0.90f, cloudColor)
                val dropP = paintFor(rainColor, true, sw + 0.15f)
                canvas.drawLine(8.8f, 17.2f, 7.6f, 20.4f, dropP)
                canvas.drawLine(12.6f, 17.2f, 11.4f, 20.8f, dropP)
                canvas.drawLine(16.4f, 17.2f, 15.2f, 20.4f, dropP)
            }
            "storm" -> {
                drawCloudShape(12f, 14.2f, 0.90f, cloudColor)
                canvas.drawPath(weatherBoltPath, paintFor(boltColor, isOutline, max(1.2f, sw - 0.2f)))
            }
            "snow" -> {
                drawCloudShape(12f, 14.2f, 0.90f, cloudColor)
                val flakeP = paintFor(snowColor, false)
                canvas.drawCircle(8.6f, 17.8f, 1.25f, flakeP)
                canvas.drawCircle(12.2f, 19.6f, 1.25f, flakeP)
                canvas.drawCircle(15.8f, 17.8f, 1.25f, flakeP)
            }
            else -> {
                drawCloudShape(12f, 18.2f, 0.95f, cloudColor)
            }
        }
        canvas.restore()
    }

    private val previewMeasureCanvas: Canvas by lazy {
        Canvas(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888))
    }

    private fun makePreviewPaints(adaptiveFg: Int): Pair<Paint, Paint> {
        val fgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = adaptiveFg
            style = Paint.Style.FILL
        }
        val mutedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(82, Color.red(adaptiveFg), Color.green(adaptiveFg), Color.blue(adaptiveFg))
            style = Paint.Style.FILL
        }
        return fgPaint to mutedPaint
    }

    fun drawBatteryStylePreview(
        canvas: Canvas,
        width: Float,
        height: Float,
        density: Float,
        config: StatusBarConfig,
        styleId: String,
        sim: SimulationState,
        darkBackdrop: Boolean
    ) {
        if (width <= 2f || height <= 2f) return
        val adaptiveFg = if (darkBackdrop) Color.WHITE else Color.parseColor("#0F172A")
        val (fgPaint, mutedPaint) = makePreviewPaints(adaptiveFg)
        val previewCfg = config.copy(
            batteryStyle = styleId,
            batteryPercentMode = if (styleId == "text_only") "outside_left" else "inside",
            hideBatteryIcon = false,
            customIconPack = config.customIconPack.copy(useCustomBattery = false),
            batteryTelemetry = config.batteryTelemetry.copy(
                showTemperature = false,
                showChargingWattage = false
            ),
            batteryNeonGlow = config.batteryNeonGlow.copy(enabled = false),
            batteryDropShadowIntensity = 0
        )
        val previewSim = sim.copy(
            batteryLevel = sim.batteryLevel.coerceIn(15, 99),
            darkBackdrop = darkBackdrop,
            showBatteryTemperature = false
        )
        val measureRight = dp(density, 120f)
        val measuredLeft = drawBatteryCluster(
            canvas = previewMeasureCanvas,
            rightEdge = measureRight,
            height = height,
            density = density,
            config = previewCfg,
            sim = previewSim,
            adaptiveFg = adaptiveFg,
            fgPaint = fgPaint,
            mutedPaint = mutedPaint,
            chargePhase = 0.45f,
            suppressPercentText = false
        )
        val drawnW = (measureRight - measuredLeft).coerceAtLeast(dp(density, 12f))
        val targetScale = min(1.22f, (width * 0.84f) / drawnW).coerceIn(0.65f, 1.35f)
        canvas.save()
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(targetScale, targetScale)
        canvas.translate(drawnW / 2f - measureRight, -height / 2f)
        drawBatteryCluster(
            canvas = canvas,
            rightEdge = measureRight,
            height = height,
            density = density,
            config = previewCfg,
            sim = previewSim,
            adaptiveFg = adaptiveFg,
            fgPaint = fgPaint,
            mutedPaint = mutedPaint,
            chargePhase = 0.45f,
            suppressPercentText = false
        )
        canvas.restore()
    }

    fun drawSignalStylePreview(
        canvas: Canvas,
        width: Float,
        height: Float,
        density: Float,
        config: StatusBarConfig,
        styleId: String,
        darkBackdrop: Boolean
    ) {
        if (width <= 2f || height <= 2f) return
        val adaptiveFg = if (darkBackdrop) Color.WHITE else Color.parseColor("#0F172A")
        val (fgPaint, mutedPaint) = makePreviewPaints(adaptiveFg)
        val previewCfg = config.copy(
            signalStyle = styleId,
            customIconPack = config.customIconPack.copy(useCustomSignal = false),
            signalStyleOverride = IconStyleOverride()
        )
        val previewSim = SimulationState(
            signalLevel = if (styleId == "wireframe_hollow") 3 else 4,
            sim2Level = 3,
            dualSim = styleId == "stacked_dual",
            darkBackdrop = darkBackdrop
        )
        val measureRight = dp(density, 80f)
        val measuredLeft = drawSignalGlyph(
            canvas = previewMeasureCanvas,
            rightEdge = measureRight,
            height = height,
            density = density,
            config = previewCfg,
            sim = previewSim,
            fgPaint = fgPaint,
            mutedPaint = mutedPaint
        )
        val drawnW = (measureRight - measuredLeft).coerceAtLeast(dp(density, 12f))
        val targetScale = min(1.38f, (width * 0.72f) / drawnW).coerceIn(0.75f, 1.45f)
        canvas.save()
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(targetScale, targetScale)
        canvas.translate(drawnW / 2f - measureRight, -height / 2f)
        drawSignalGlyph(
            canvas = canvas,
            rightEdge = measureRight,
            height = height,
            density = density,
            config = previewCfg,
            sim = previewSim,
            fgPaint = fgPaint,
            mutedPaint = mutedPaint
        )
        canvas.restore()
    }

    fun drawWifiStylePreview(
        canvas: Canvas,
        width: Float,
        height: Float,
        density: Float,
        config: StatusBarConfig,
        styleId: String,
        darkBackdrop: Boolean
    ) {
        if (width <= 2f || height <= 2f) return
        val adaptiveFg = if (darkBackdrop) Color.WHITE else Color.parseColor("#0F172A")
        val (fgPaint, mutedPaint) = makePreviewPaints(adaptiveFg)
        val previewCfg = config.copy(
            wifiStyle = styleId,
            showWifiStandard = false,
            wifiStyleOverride = IconStyleOverride()
        )
        val previewSim = SimulationState(
            wifiEnabled = true,
            wifiLevel = if (styleId == "wireframe_hollow") 3 else 4,
            darkBackdrop = darkBackdrop
        )
        val measureRight = dp(density, 80f)
        val measuredLeft = drawWifiCluster(
            canvas = previewMeasureCanvas,
            rightEdge = measureRight,
            height = height,
            density = density,
            config = previewCfg,
            sim = previewSim,
            fgPaint = fgPaint,
            mutedPaint = mutedPaint
        )
        val drawnW = (measureRight - measuredLeft).coerceAtLeast(dp(density, 12f))
        val targetScale = min(1.35f, (width * 0.72f) / drawnW).coerceIn(0.75f, 1.45f)
        canvas.save()
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(targetScale, targetScale)
        canvas.translate(drawnW / 2f - measureRight, -height / 2f)
        drawWifiCluster(
            canvas = canvas,
            rightEdge = measureRight,
            height = height,
            density = density,
            config = previewCfg,
            sim = previewSim,
            fgPaint = fgPaint,
            mutedPaint = mutedPaint
        )
        canvas.restore()
    }

    fun drawSystemIconPackPreview(
        canvas: Canvas,
        width: Float,
        height: Float,
        density: Float,
        config: StatusBarConfig,
        styleId: String,
        darkBackdrop: Boolean
    ) {
        if (width <= 2f || height <= 2f) return
        val adaptiveFg = if (darkBackdrop) Color.WHITE else Color.parseColor("#0F172A")
        val (fgPaint, _) = makePreviewPaints(adaptiveFg)
        val previewCfg = config.copy(
            iconSpacing = 7,
            systemIcons = config.systemIcons.copy(
                enabled = true,
                iconStyle = styleId,
                showSpeed = false,
                showBluetooth = true,
                showAlarm = true,
                showVpn = true,
                showDnd = true,
                showVolume = false,
                showRotation = false,
                showNfc = false,
                showAirplane = false,
                showHotspot = false,
                showBatterySaver = false,
                showDualSim = false,
                showBluetoothBattery = false,
                baseSizeScale = 1.0f,
                offsetYDp = 0,
                perIconStyles = emptyMap()
            )
        )
        val previewSim = SimulationState(
            bluetoothConnected = true,
            alarmActive = true,
            vpnActive = true,
            dndActive = true,
            darkBackdrop = darkBackdrop
        )
        val measureRight = dp(density, 140f)
        val measuredLeft = drawLeftSystemIconsCluster(
            canvas = previewMeasureCanvas,
            rightEdge = measureRight,
            height = height,
            density = density,
            config = previewCfg,
            sim = previewSim,
            fgPaint = fgPaint,
            excludeSpeed = true
        )
        val drawnW = (measureRight - measuredLeft).coerceAtLeast(dp(density, 20f))
        val targetScale = min(1.12f, (width * 0.88f) / drawnW).coerceIn(0.65f, 1.25f)
        canvas.save()
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(targetScale, targetScale)
        canvas.translate(drawnW / 2f - measureRight, -height / 2f)
        drawLeftSystemIconsCluster(
            canvas = canvas,
            rightEdge = measureRight,
            height = height,
            density = density,
            config = previewCfg,
            sim = previewSim,
            fgPaint = fgPaint,
            excludeSpeed = true
        )
        canvas.restore()
    }

    fun drawPresetThemePreview(
        canvas: Canvas,
        width: Float,
        height: Float,
        density: Float,
        presetConfig: StatusBarConfig,
        darkBackdrop: Boolean
    ) {
        if (width <= 2f || height <= 2f) return
        val adaptiveFg = if (darkBackdrop) Color.WHITE else Color.parseColor("#0F172A")
        val resolvedFg = when (presetConfig.colorMode) {
            "custom" -> safeColor(presetConfig.customTintColor, adaptiveFg)
            else -> adaptiveFg
        }
        val (fgPaint, mutedPaint) = makePreviewPaints(resolvedFg)
        val previewCfg = presetConfig.copy(
            iconScale = 1.0f,
            iconSpacing = 7,
            showWifiStandard = false,
            showNetworkBadge = false,
            customIconPack = presetConfig.customIconPack.copy(
                useCustomBattery = false,
                useCustomSignal = false
            ),
            batteryTelemetry = presetConfig.batteryTelemetry.copy(
                showTemperature = false,
                showChargingWattage = false
            ),
            batteryNeonGlow = presetConfig.batteryNeonGlow.copy(enabled = false),
            batteryDropShadowIntensity = 0,
            signalStyleOverride = IconStyleOverride(),
            wifiStyleOverride = IconStyleOverride()
        )
        val previewSim = SimulationState(
            signalLevel = 4,
            sim2Level = 3,
            dualSim = presetConfig.signalStyle == "stacked_dual",
            wifiEnabled = true,
            wifiLevel = 4,
            batteryLevel = 84,
            isCharging = false,
            darkBackdrop = darkBackdrop,
            showBatteryTemperature = false
        )
        val spacingPx = dp(density, 7f)
        val measureRight = dp(density, 180f)

        fun drawMiniCluster(target: Canvas): Float {
            var cursor = measureRight
            if (!previewCfg.hideBatteryIcon) {
                cursor = drawBatteryCluster(
                    canvas = target,
                    rightEdge = cursor,
                    height = height,
                    density = density,
                    config = previewCfg,
                    sim = previewSim,
                    adaptiveFg = resolvedFg,
                    fgPaint = fgPaint,
                    mutedPaint = mutedPaint,
                    chargePhase = 0.45f,
                    suppressPercentText = false
                )
                cursor -= spacingPx
            }
            cursor = drawWifiCluster(
                canvas = target,
                rightEdge = cursor,
                height = height,
                density = density,
                config = previewCfg,
                sim = previewSim,
                fgPaint = fgPaint,
                mutedPaint = mutedPaint
            )
            cursor -= spacingPx
            cursor = drawSignalGlyph(
                canvas = target,
                rightEdge = cursor,
                height = height,
                density = density,
                config = previewCfg,
                sim = previewSim,
                fgPaint = fgPaint,
                mutedPaint = mutedPaint
            )
            return cursor
        }

        val measuredLeft = drawMiniCluster(previewMeasureCanvas)
        val drawnW = (measureRight - measuredLeft).coerceAtLeast(dp(density, 28f))
        val targetScale = min(1.16f, (width * 0.88f) / drawnW).coerceIn(0.62f, 1.25f)
        canvas.save()
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(targetScale, targetScale)
        canvas.translate(drawnW / 2f - measureRight, -height / 2f)
        drawMiniCluster(canvas)
        canvas.restore()
    }

    fun drawLogoStylePreview(
        canvas: Canvas,
        width: Float,
        height: Float,
        density: Float,
        config: StatusBarConfig,
        logoId: String,
        darkBackdrop: Boolean
    ) {
        if (width <= 2f || height <= 2f) return
        val adaptiveFg = if (darkBackdrop) Color.WHITE else Color.parseColor("#0F172A")
        val previewCfg = config.copy(
            customLogo = config.customLogo.copy(
                enabled = true,
                logoId = logoId,
                size = 18,
                colorMode = if (config.customLogo.colorMode == "original") "adaptive" else config.customLogo.colorMode
            )
        )
        val measureRight = dp(density, 64f)
        val measuredLeft = drawCustomLogoRightAnchored(
            canvas = previewMeasureCanvas,
            rightEdge = measureRight,
            centerY = height / 2f,
            density = density,
            config = previewCfg,
            adaptiveFg = adaptiveFg
        )
        val drawnW = (measureRight - measuredLeft).coerceAtLeast(dp(density, 14f))
        val targetScale = min(1.22f, (width * 0.66f) / drawnW).coerceIn(0.70f, 1.30f)
        canvas.save()
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(targetScale, targetScale)
        canvas.translate(drawnW / 2f - measureRight, -height / 2f)
        drawCustomLogoRightAnchored(
            canvas = canvas,
            rightEdge = measureRight,
            centerY = height / 2f,
            density = density,
            config = previewCfg,
            adaptiveFg = adaptiveFg
        )
        canvas.restore()
    }
}

