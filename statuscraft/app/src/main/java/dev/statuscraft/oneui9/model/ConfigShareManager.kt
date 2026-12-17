package dev.statuscraft.oneui9.model

import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.core.content.FileProvider
import dev.statuscraft.oneui9.BuildConfig
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

data class ConfigShareOptions(
    val name: String = "",
    val author: String = "",
    val notes: String = "",
    val includePersonalAndCalibration: Boolean = false,
    val embedCustomBanner: Boolean = false
)

data class ParsedConfigImport(
    val name: String,
    val author: String,
    val notes: String,
    val appVersion: String,
    val exportedAt: Long,
    val includesCalibration: Boolean,
    val includesPersonal: Boolean,
    val sourceFormat: String, // "bundle" | "share_code" | "legacy_json"
    val config: StatusBarConfig,
    val embeddedBannerBase64: String? = null,
    val embeddedBannerExt: String = "webp"
)

data class ConfigSummaryInfo(
    val batteryStyle: String,
    val iconPack: String,
    val clockSummary: String,
    val qsBannerSummary: String,
    val activeSystemIconsCount: Int,
    val hasEmbeddedBanner: Boolean
)

object ConfigShareManager {
    private const val BUNDLE_VERSION = 1
    private const val SHARE_CODE_PREFIX = "SC1:"
    private const val MAX_DECOMPRESSED_BYTES = 4 * 1024 * 1024
    private const val MAX_EMBEDDED_BANNER_BYTES = 1200 * 1024
    private const val SHARED_DIR_NAME = "shared_configs"

    private val SHARE_CODE_REGEX = Regex("""SC1:[A-Za-z0-9\-_]{24,}""")

    fun sanitizeFileBaseName(raw: String, fallback: String = "StatusCraft_Setup"): String {
        val cleaned = raw.trim()
            .replace(Regex("""[^A-Za-z0-9._\-\s]"""), "")
            .replace(Regex("""\s+"""), "_")
            .trim('_', '.', '-')
            .take(48)
        return cleaned.ifBlank { fallback }
    }

    fun suggestedFileName(setupName: String): String {
        val base = if (setupName.isNotBlank()) {
            sanitizeFileBaseName(setupName)
        } else {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
            "StatusCraft_$stamp"
        }
        return "$base.statuscraft.json"
    }

    fun hasShareableCustomLocalBanner(context: Context, config: StatusBarConfig): Boolean {
        val path = config.quickSettings.headerBanner.localFilePath
        if (config.quickSettings.headerBanner.source != "image" || path.isBlank()) return false
        if (BuiltInQsHeaderBanners.resolveSafeAssetPath(path) != null) return false
        val file = resolveSafeLocalBannerFile(context, path) ?: return false
        return file.length() in 1L..MAX_EMBEDDED_BANNER_BYTES.toLong()
    }

    private fun resolveSafeLocalBannerFile(context: Context, path: String): File? {
        return try {
            val baseDir = context.filesDir.canonicalFile
            val candidate = File(path).canonicalFile
            val prefix = baseDir.path + File.separator
            if (candidate.path.startsWith(prefix) &&
                candidate.name.startsWith("qs_header_banner_") &&
                candidate.exists() &&
                candidate.isFile
            ) {
                candidate
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun prepareExportConfig(
        config: StatusBarConfig,
        includePersonalAndCalibration: Boolean
    ): StatusBarConfig {
        if (includePersonalAndCalibration) return config
        val defaults = StatusBarConfig()
        val hb = config.quickSettings.headerBanner
        val safePath = if (BuiltInQsHeaderBanners.resolveSafeAssetPath(hb.localFilePath) != null) {
            hb.localFilePath
        } else {
            ""
        }
        val sbf = config.statusBarFont
        val cleanedFont = sbf.copy(
            fontFamily = if (sbf.fontFamily == "custom_file") "system" else sbf.fontFamily,
            customFontPath = "",
            customFontName = "",
            clockFontOverride = if (sbf.clockFontOverride.startsWith("file:")) "" else sbf.clockFontOverride,
            batteryFontOverride = if (sbf.batteryFontOverride.startsWith("file:")) "" else sbf.batteryFontOverride,
            weatherFontOverride = if (sbf.weatherFontOverride.startsWith("file:")) "" else sbf.weatherFontOverride,
            networkSpeedFontOverride = if (sbf.networkSpeedFontOverride.startsWith("file:")) "" else sbf.networkSpeedFontOverride
        )
        return config.copy(
            weatherBadge = config.weatherBadge.copy(
                locationMode = "auto",
                manualCity = "",
                latitude = null,
                longitude = null,
                resolvedLocationName = ""
            ),
            dualStatusBar = config.dualStatusBar.copy(
                ignoredNotificationPackages = emptyList()
            ),
            dynamicIsland = config.dynamicIsland.copy(
                mutedPackages = emptyList()
            ),
            overlayBehavior = config.overlayBehavior.copy(
                excludedAppPackages = emptyList(),
                perAppContrastOverrides = emptyMap()
            ),
            quickSettings = config.quickSettings.copy(
                headerBanner = hb.copy(
                    localFilePath = safePath,
                    imageDataUrl = "",
                    headerClock = hb.headerClock.copy(customFontPath = "", customFontName = "")
                )
            ),
            statusBarFont = cleanedFont,
            quickTapActions = defaults.quickTapActions,
            // Keep theme aesthetics while stripping personal RRO package overrides
            overlayPackageName = defaults.overlayPackageName
        )
    }

    fun buildBundleJson(
        context: Context,
        config: StatusBarConfig,
        options: ConfigShareOptions
    ): String {
        val prepared = prepareExportConfig(config, options.includePersonalAndCalibration)
        val cfgObj = JSONObject(ConfigStore.toJson(prepared))
        val root = JSONObject().apply {
            put("statuscraftBundleVersion", BUNDLE_VERSION)
            put("appVersion", BuildConfig.VERSION_NAME)
            put("name", options.name.trim().ifBlank { "StatusCraft Setup" })
            if (options.author.trim().isNotEmpty()) {
                put("author", options.author.trim().take(40))
            }
            if (options.notes.trim().isNotEmpty()) {
                put("notes", options.notes.trim().take(240))
            }
            put("exportedAt", System.currentTimeMillis())
            put("includesCalibration", options.includePersonalAndCalibration)
            put("includesPersonal", options.includePersonalAndCalibration)
            put("config", cfgObj)
        }

        if (options.embedCustomBanner && hasShareableCustomLocalBanner(context, config)) {
            val file = resolveSafeLocalBannerFile(context, config.quickSettings.headerBanner.localFilePath)
            if (file != null) {
                runCatching {
                    val bytes = file.readBytes()
                    if (bytes.size <= MAX_EMBEDDED_BANNER_BYTES) {
                        val ext = file.extension.lowercase(Locale.US).ifBlank { "webp" }
                        val safeExt = if (ext in setOf("webp", "png", "jpg", "jpeg")) ext else "webp"
                        root.put(
                            "embeddedBanner",
                            JSONObject().apply {
                                put("ext", safeExt)
                                put("base64", Base64.encodeToString(bytes, Base64.NO_WRAP))
                            }
                        )
                    }
                }
            }
        }
        return root.toString(2)
    }

    fun buildCompactShareCode(
        config: StatusBarConfig,
        options: ConfigShareOptions
    ): String {
        val prepared = prepareExportConfig(config, options.includePersonalAndCalibration)
        // Strip heavy inline data URLs from compact chat share codes so they fit in Telegram/Discord
        val compactCfg = prepared.copy(
            quickSettings = prepared.quickSettings.copy(
                headerBanner = prepared.quickSettings.headerBanner.copy(imageDataUrl = "")
            )
        )
        val root = JSONObject().apply {
            put("statuscraftBundleVersion", BUNDLE_VERSION)
            put("appVersion", BuildConfig.VERSION_NAME)
            put("name", options.name.trim().ifBlank { "StatusCraft Setup" })
            if (options.author.trim().isNotEmpty()) put("author", options.author.trim().take(40))
            if (options.notes.trim().isNotEmpty()) put("notes", options.notes.trim().take(200))
            put("exportedAt", System.currentTimeMillis())
            put("includesCalibration", options.includePersonalAndCalibration)
            put("includesPersonal", options.includePersonalAndCalibration)
            put("config", JSONObject(ConfigStore.toJson(compactCfg)))
        }
        val rawBytes = root.toString().toByteArray(StandardCharsets.UTF_8)
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { gz ->
            gz.write(rawBytes)
        }
        val encoded = Base64.encodeToString(
            baos.toByteArray(),
            Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING
        )
        return "$SHARE_CODE_PREFIX$encoded"
    }

    fun buildShareCodeMessage(
        config: StatusBarConfig,
        options: ConfigShareOptions
    ): String {
        val code = buildCompactShareCode(config, options)
        val title = options.name.trim().ifBlank { "My StatusCraft Setup" }
        val authorLine = options.author.trim().takeIf { it.isNotEmpty() }?.let { " by $it" }.orEmpty()
        val notesLine = options.notes.trim().takeIf { it.isNotEmpty() }?.let { "\n$it" }.orEmpty()
        return buildString {
            append("StatusCraft Studio Setup: $title$authorLine$notesLine\n")
            append("Copy this message and tap \"Import from Clipboard\" in StatusCraft Studio:\n\n")
            append(code)
        }
    }

    fun writeTempShareFile(
        context: Context,
        setupName: String,
        bundleJson: String
    ): Pair<File, Uri> {
        val dir = File(context.cacheDir, SHARED_DIR_NAME).apply { mkdirs() }
        // Clean up older temporary share files to keep cache tidy
        dir.listFiles()?.forEach { old ->
            if (System.currentTimeMillis() - old.lastModified() > 24L * 60L * 60L * 1000L) {
                runCatching { old.delete() }
            }
        }
        val fileName = suggestedFileName(setupName)
        val outFile = File(dir, fileName)
        outFile.writeText(bundleJson, StandardCharsets.UTF_8)
        val authority = "${context.packageName}.fileprovider"
        val uri = FileProvider.getUriForFile(context, authority, outFile)
        return outFile to uri
    }

    fun looksLikeImportablePayload(raw: String?): Boolean {
        if (raw.isNullOrBlank()) return false
        val trimmed = raw.trim()
        if (SHARE_CODE_REGEX.containsMatchIn(trimmed)) return true
        return trimmed.startsWith("{") && trimmed.endsWith("}") &&
            (trimmed.contains("\"statuscraftBundleVersion\"") ||
                trimmed.contains("\"batteryStyle\"") ||
                trimmed.contains("\"signalStyle\""))
    }

    fun parseImportPayload(context: Context, raw: String): Result<ParsedConfigImport> {
        return runCatching {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) error("Nothing to import.")

            val codeMatch = SHARE_CODE_REGEX.find(trimmed)
            if (codeMatch != null) {
                val payload = codeMatch.value.removePrefix(SHARE_CODE_PREFIX)
                val compressed = Base64.decode(payload, Base64.URL_SAFE or Base64.NO_WRAP)
                val decompressed = gunzipBounded(compressed, MAX_DECOMPRESSED_BYTES)
                return@runCatching parseJsonText(context, decompressed, "share_code")
            }

            if (trimmed.startsWith("{")) {
                return@runCatching parseJsonText(context, trimmed, "bundle")
            }

            error("Not a valid StatusCraft share code (SC1:...) or config JSON.")
        }
    }

    private fun gunzipBounded(compressed: ByteArray, maxBytes: Int): String {
        val out = ByteArrayOutputStream()
        GZIPInputStream(ByteArrayInputStream(compressed)).use { gzis ->
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val n = gzis.read(buf)
                if (n <= 0) break
                total += n
                if (total > maxBytes) error("Share code exceeds maximum safe size.")
                out.write(buf, 0, n)
            }
        }
        return out.toString(StandardCharsets.UTF_8.name())
    }

    private fun parseJsonText(
        context: Context,
        jsonText: String,
        sourceHint: String
    ): ParsedConfigImport {
        val obj = JSONObject(jsonText)
        if (obj.has("statuscraftBundleVersion") && obj.has("config")) {
            val cfgObj = obj.optJSONObject("config") ?: error("Bundle is missing config payload.")
            val parsedCfg = sanitizeImportedPaths(context, ConfigStore.fromJson(cfgObj.toString()))
            val bannerObj = obj.optJSONObject("embeddedBanner")
            val bannerB64 = bannerObj?.optString("base64", "")?.takeIf { it.isNotBlank() }
            val bannerExt = bannerObj?.optString("ext", "webp")
                ?.lowercase(Locale.US)
                ?.takeIf { it in setOf("webp", "png", "jpg", "jpeg") }
                ?: "webp"
            return ParsedConfigImport(
                name = obj.optString("name", "Imported Setup").ifBlank { "Imported Setup" },
                author = obj.optString("author", ""),
                notes = obj.optString("notes", ""),
                appVersion = obj.optString("appVersion", ""),
                exportedAt = obj.optLong("exportedAt", 0L),
                includesCalibration = obj.optBoolean("includesCalibration", false),
                includesPersonal = obj.optBoolean("includesPersonal", false),
                sourceFormat = sourceHint,
                config = parsedCfg,
                embeddedBannerBase64 = bannerB64,
                embeddedBannerExt = bannerExt
            )
        }
        // Legacy raw StatusBarConfig JSON
        val parsedCfg = sanitizeImportedPaths(context, ConfigStore.fromJson(jsonText))
        return ParsedConfigImport(
            name = "StatusCraft Backup",
            author = "",
            notes = "",
            appVersion = "",
            exportedAt = 0L,
            includesCalibration = true,
            includesPersonal = true,
            sourceFormat = "legacy_json",
            config = parsedCfg
        )
    }

    private fun sanitizeImportedPaths(context: Context, parsedRaw: StatusBarConfig): StatusBarConfig {
        val hb = parsedRaw.quickSettings.headerBanner
        val safeLocalPath = if (hb.localFilePath.isNotBlank()) {
            if (BuiltInQsHeaderBanners.resolveSafeAssetPath(hb.localFilePath) != null) {
                hb.localFilePath
            } else {
                resolveSafeLocalBannerFile(context, hb.localFilePath)?.path ?: ""
            }
        } else {
            ""
        }
        val safeFontPath = if (hb.headerClock.customFontPath.isNotBlank()) {
            runCatching {
                val baseDir = context.filesDir.canonicalFile
                val candidate = File(hb.headerClock.customFontPath).canonicalFile
                if (candidate.path.startsWith(baseDir.path + File.separator) && candidate.exists()) {
                    candidate.path
                } else {
                    ""
                }
            }.getOrDefault("")
        } else {
            ""
        }
        val sbf = parsedRaw.statusBarFont
        val safeGlobalFontPath = StatusBarFontManager.resolveSafeFontFile(context, sbf.customFontPath)?.path ?: ""
        val safeGlobalFamily = if (sbf.fontFamily == "custom_file" && safeGlobalFontPath.isEmpty()) {
            "system"
        } else {
            sbf.fontFamily
        }
        val safeGlobalFontName = if (safeGlobalFontPath.isEmpty()) "" else sbf.customFontName
        val safeClockOverride = StatusBarFontManager.sanitizeFontSpec(context, sbf.clockFontOverride)
        val safeBatteryOverride = StatusBarFontManager.sanitizeFontSpec(context, sbf.batteryFontOverride)
        val safeWeatherOverride = StatusBarFontManager.sanitizeFontSpec(context, sbf.weatherFontOverride)
        val safeSpeedOverride = StatusBarFontManager.sanitizeFontSpec(context, sbf.networkSpeedFontOverride)

        val cleanedStatusBarFont = sbf.copy(
            fontFamily = safeGlobalFamily,
            customFontPath = safeGlobalFontPath,
            customFontName = safeGlobalFontName,
            clockFontOverride = safeClockOverride,
            batteryFontOverride = safeBatteryOverride,
            weatherFontOverride = safeWeatherOverride,
            networkSpeedFontOverride = safeSpeedOverride
        )

        return if (
            safeLocalPath != hb.localFilePath ||
            safeFontPath != hb.headerClock.customFontPath ||
            cleanedStatusBarFont != sbf
        ) {
            parsedRaw.copy(
                quickSettings = parsedRaw.quickSettings.copy(
                    headerBanner = hb.copy(
                        localFilePath = safeLocalPath,
                        headerClock = hb.headerClock.copy(
                            customFontPath = safeFontPath,
                            customFontName = if (safeFontPath.isEmpty()) "" else hb.headerClock.customFontName
                        )
                    )
                ),
                statusBarFont = cleanedStatusBarFont
            )
        } else {
            parsedRaw
        }
    }

    fun materializeImportConfig(
        context: Context,
        parsed: ParsedConfigImport,
        currentConfig: StatusBarConfig,
        keepDeviceCalibration: Boolean,
        keepPersonalSettings: Boolean
    ): StatusBarConfig {
        var result = parsed.config

        // Restore embedded custom banner if present
        if (!parsed.embeddedBannerBase64.isNullOrBlank()) {
            runCatching {
                val bytes = Base64.decode(parsed.embeddedBannerBase64, Base64.DEFAULT)
                if (bytes.size in 1..MAX_EMBEDDED_BANNER_BYTES) {
                    val outFile = File(
                        context.filesDir,
                        "qs_header_banner_import_${System.currentTimeMillis()}.${parsed.embeddedBannerExt}"
                    )
                    outFile.writeBytes(bytes)
                    result = result.copy(
                        quickSettings = result.quickSettings.copy(
                            headerBanner = result.quickSettings.headerBanner.copy(
                                source = "image",
                                localFilePath = outFile.absolutePath,
                                imageDataUrl = ""
                            )
                        )
                    )
                }
            }
        }

        if (keepDeviceCalibration) {
            val curQs = currentConfig.quickSettings
            val curHb = curQs.headerBanner
            val impQs = result.quickSettings
            val impHb = impQs.headerBanner
            result = result.copy(
                overlayOffsetX = currentConfig.overlayOffsetX,
                overlayOffsetY = currentConfig.overlayOffsetY,
                clockOverlayOffsetY = currentConfig.clockOverlayOffsetY,
                dualStatusBar = result.dualStatusBar.copy(
                    clockOffsetX = currentConfig.dualStatusBar.clockOffsetX,
                    clockOffsetY = currentConfig.dualStatusBar.clockOffsetY,
                    clockCenterOffsetX = currentConfig.dualStatusBar.clockCenterOffsetX,
                    singleRowNotifOffsetX = currentConfig.dualStatusBar.singleRowNotifOffsetX,
                    singleRowNotifOffsetY = currentConfig.dualStatusBar.singleRowNotifOffsetY
                ),
                dynamicIsland = result.dynamicIsland.copy(
                    offsetYDp = currentConfig.dynamicIsland.offsetYDp
                ),
                quickSettings = impQs.copy(
                    useCustomPosition = curQs.useCustomPosition,
                    offsetX = curQs.offsetX,
                    offsetY = curQs.offsetY,
                    pixelCompat = curQs.pixelCompat,
                    headerBanner = impHb.copy(
                        autoAlignCutout = curHb.autoAlignCutout,
                        cutoutTopDp = curHb.cutoutTopDp,
                        cutoutHeightDp = curHb.cutoutHeightDp,
                        cutoutWidthDp = curHb.cutoutWidthDp,
                        cutoutRightMarginDp = curHb.cutoutRightMarginDp,
                        leftCutoutLeftMarginDp = curHb.leftCutoutLeftMarginDp,
                        leftCutoutWidthDp = curHb.leftCutoutWidthDp,
                        leftCutoutHeightDp = curHb.leftCutoutHeightDp,
                        stockClockMaskWidthDp = curHb.stockClockMaskWidthDp,
                        stockClockMaskHeightDp = curHb.stockClockMaskHeightDp,
                        stockClockMaskOffsetXDp = curHb.stockClockMaskOffsetXDp,
                        stockClockMaskOffsetYDp = curHb.stockClockMaskOffsetYDp
                    )
                )
            )
        }

        if (keepPersonalSettings) {
            result = result.copy(
                weatherBadge = result.weatherBadge.copy(
                    locationMode = currentConfig.weatherBadge.locationMode,
                    manualCity = currentConfig.weatherBadge.manualCity,
                    latitude = currentConfig.weatherBadge.latitude,
                    longitude = currentConfig.weatherBadge.longitude,
                    resolvedLocationName = currentConfig.weatherBadge.resolvedLocationName,
                    unit = currentConfig.weatherBadge.unit
                ),
                dualStatusBar = result.dualStatusBar.copy(
                    ignoredNotificationPackages = currentConfig.dualStatusBar.ignoredNotificationPackages
                ),
                dynamicIsland = result.dynamicIsland.copy(
                    mutedPackages = currentConfig.dynamicIsland.mutedPackages
                ),
                overlayBehavior = result.overlayBehavior.copy(
                    excludedAppPackages = currentConfig.overlayBehavior.excludedAppPackages,
                    perAppContrastOverrides = currentConfig.overlayBehavior.perAppContrastOverrides
                ),
                quickTapActions = currentConfig.quickTapActions,
                overlayPackageName = currentConfig.overlayPackageName
            )
        }

        return result
    }

    fun summarize(parsed: ParsedConfigImport): ConfigSummaryInfo {
        val c = parsed.config
        val pack = when {
            c.customIconPack.useCustomSignal || c.customIconPack.useCustomBattery ->
                c.customIconPack.packName.ifBlank { "Custom SVG Pack" }
            c.systemIcons.iconStyle != "default" ->
                c.systemIcons.iconStyle.replace("_", " ").replaceFirstChar { it.uppercase() }
            else ->
                c.signalStyle.replace("_", " ").replaceFirstChar { it.uppercase() }
        }
        val bat = if (c.hideBatteryIcon) {
            "Hidden"
        } else {
            c.batteryStyle.replace("_", " ").replaceFirstChar { it.uppercase() }
        }
        val clk = when {
            c.dualStatusBar.enabled && c.dualStatusBar.dualClockSide -> "Dual Status Bar Clock"
            c.usesSingleRowCustomClock() -> "Custom Status Bar Clock"
            else -> "Stock Status Bar Clock"
        }
        val hb = c.quickSettings.headerBanner
        val banner = when {
            !c.quickSettings.enabled -> "QS Overlay Off"
            !hb.enabled -> "QS Status Strip Only"
            hb.headerClock.enabled -> "Banner + Custom QS Clock"
            else -> "QS Header Banner (${hb.source.replace("_", " ")})"
        }
        val sys = c.systemIcons
        val activeIcons = listOf(
            sys.showVolume,
            sys.showVpn,
            sys.showBluetooth,
            sys.showAlarm,
            sys.showDnd,
            sys.showNfc,
            sys.showAirplane,
            sys.showHotspot,
            sys.showBatterySaver,
            sys.showRotation,
            sys.showSpeed
        ).count { it }
        return ConfigSummaryInfo(
            batteryStyle = bat,
            iconPack = pack,
            clockSummary = clk,
            qsBannerSummary = banner,
            activeSystemIconsCount = activeIcons,
            hasEmbeddedBanner = !parsed.embeddedBannerBase64.isNullOrBlank()
        )
    }
}
