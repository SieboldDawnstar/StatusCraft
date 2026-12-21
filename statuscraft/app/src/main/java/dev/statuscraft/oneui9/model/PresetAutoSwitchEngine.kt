package dev.statuscraft.oneui9.model

import android.content.Context
import android.content.res.Configuration
import android.text.format.DateFormat
import java.util.Calendar
import java.util.Locale

data class AutoSwitchEvaluation(
    val activeSlot: String, // "light" | "dark"
    val targetRef: String,
    val targetLabel: String?,
    val contextLabel: String
)

/**
 * Evaluates and applies Auto-Switch Preset rules driven either by Android's
 * System Light / Dark Theme or by a daily Day / Night time schedule.
 */
object PresetAutoSwitchEngine {

    fun isSystemDarkMode(context: Context, overrideConfig: Configuration? = null): Boolean {
        val cfg = overrideConfig ?: context.resources.configuration
        return (cfg.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }

    fun isScheduleDarkNow(
        dayStartMinute: Int,
        nightStartMinute: Int,
        nowCal: Calendar = Calendar.getInstance()
    ): Boolean {
        val day = dayStartMinute.coerceIn(0, 1439)
        val night = nightStartMinute.coerceIn(0, 1439)
        if (day == night) return false
        val nowMin = nowCal.get(Calendar.HOUR_OF_DAY) * 60 + nowCal.get(Calendar.MINUTE)
        return if (day < night) {
            nowMin !in day until night
        } else {
            nowMin in night until day
        }
    }

    fun formatMinuteOfDay(minuteOfDay: Int, use24Hour: Boolean): String {
        val clamped = ((minuteOfDay % 1440) + 1440) % 1440
        val hour24 = clamped / 60
        val minute = clamped % 60
        return if (use24Hour) {
            String.format(Locale.US, "%02d:%02d", hour24, minute)
        } else {
            val isPm = hour24 >= 12
            val hour12 = when {
                hour24 == 0 -> 12
                hour24 > 12 -> hour24 - 12
                else -> hour24
            }
            val suffix = if (isPm) "PM" else "AM"
            String.format(Locale.US, "%d:%02d %s", hour12, minute, suffix)
        }
    }

    fun resolveActiveSlot(
        context: Context,
        rule: AutoSwitchPresetConfig,
        overrideConfig: Configuration? = null,
        nowCal: Calendar = Calendar.getInstance()
    ): String {
        val isDark = if (rule.mode == "schedule") {
            isScheduleDarkNow(rule.dayStartMinute, rule.nightStartMinute, nowCal)
        } else {
            isSystemDarkMode(context, overrideConfig)
        }
        return if (isDark) "dark" else "light"
    }

    fun resolvePresetLabel(ref: String, userPresets: List<UserSavedPreset>): String? {
        if (ref.isBlank()) return null
        return when {
            ref.startsWith("user:") -> {
                val id = ref.removePrefix("user:")
                userPresets.firstOrNull { it.id == id }?.name
            }
            ref.startsWith("builtin:") -> {
                val id = ref.removePrefix("builtin:")
                BUILTIN_PRESETS.firstOrNull { it.id == id }?.name
            }
            else -> null
        }
    }

    fun evaluate(
        context: Context,
        rule: AutoSwitchPresetConfig,
        userPresets: List<UserSavedPreset>,
        overrideConfig: Configuration? = null,
        nowCal: Calendar = Calendar.getInstance()
    ): AutoSwitchEvaluation {
        val activeSlot = resolveActiveSlot(context, rule, overrideConfig, nowCal)
        val targetRef = if (activeSlot == "dark") rule.darkPresetRef else rule.lightPresetRef
        val targetLabel = resolvePresetLabel(targetRef, userPresets)
        val use24h = try {
            DateFormat.is24HourFormat(context)
        } catch (_: Throwable) {
            false
        }
        val contextLabel = if (rule.mode == "schedule") {
            val dayStr = formatMinuteOfDay(rule.dayStartMinute, use24h)
            val nightStr = formatMinuteOfDay(rule.nightStartMinute, use24h)
            if (activeSlot == "dark") {
                "Night schedule active ($nightStr – $dayStr)"
            } else {
                "Day schedule active ($dayStr – $nightStr)"
            }
        } else {
            if (activeSlot == "dark") "System Dark Mode active" else "System Light Mode active"
        }
        return AutoSwitchEvaluation(
            activeSlot = activeSlot,
            targetRef = targetRef,
            targetLabel = targetLabel,
            contextLabel = contextLabel
        )
    }

    fun buildSwitchedConfig(
        ref: String,
        currentConfig: StatusBarConfig,
        userPresets: List<UserSavedPreset>,
        preserveCalibrationAndPersonal: Boolean
    ): Pair<StatusBarConfig, String>? {
        if (ref.isBlank()) return null
        return when {
            ref.startsWith("builtin:") -> {
                val id = ref.removePrefix("builtin:")
                val builtin = BUILTIN_PRESETS.firstOrNull { it.id == id } ?: return null
                builtin.apply(currentConfig) to builtin.name
            }
            ref.startsWith("user:") -> {
                val id = ref.removePrefix("user:")
                val saved = userPresets.firstOrNull { it.id == id } ?: return null
                val parsed = runCatching { ConfigStore.fromJson(saved.configJson) }.getOrNull() ?: return null
                val merged = if (preserveCalibrationAndPersonal) {
                    preserveCalibrationAndPersonalSettings(
                        target = parsed,
                        currentConfig = currentConfig
                    )
                } else {
                    parsed
                }
                merged to saved.name
            }
            else -> null
        }
    }

    private fun preserveCalibrationAndPersonalSettings(
        target: StatusBarConfig,
        currentConfig: StatusBarConfig
    ): StatusBarConfig {
        val curQs = currentConfig.quickSettings
        val curHb = curQs.headerBanner
        val impQs = target.quickSettings
        val impHb = impQs.headerBanner
        return target.copy(
            overlayOffsetX = currentConfig.overlayOffsetX,
            overlayOffsetY = currentConfig.overlayOffsetY,
            clockOverlayOffsetY = currentConfig.clockOverlayOffsetY,
            dualStatusBar = target.dualStatusBar.copy(
                clockOffsetX = currentConfig.dualStatusBar.clockOffsetX,
                clockOffsetY = currentConfig.dualStatusBar.clockOffsetY,
                clockCenterOffsetX = currentConfig.dualStatusBar.clockCenterOffsetX,
                singleRowNotifOffsetX = currentConfig.dualStatusBar.singleRowNotifOffsetX,
                singleRowNotifOffsetY = currentConfig.dualStatusBar.singleRowNotifOffsetY,
                ignoredNotificationPackages = currentConfig.dualStatusBar.ignoredNotificationPackages
            ),
            dynamicIsland = target.dynamicIsland.copy(
                offsetYDp = currentConfig.dynamicIsland.offsetYDp,
                mutedPackages = currentConfig.dynamicIsland.mutedPackages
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
            ),
            weatherBadge = target.weatherBadge.copy(
                locationMode = currentConfig.weatherBadge.locationMode,
                manualCity = currentConfig.weatherBadge.manualCity,
                latitude = currentConfig.weatherBadge.latitude,
                longitude = currentConfig.weatherBadge.longitude,
                resolvedLocationName = currentConfig.weatherBadge.resolvedLocationName,
                unit = currentConfig.weatherBadge.unit
            ),
            overlayBehavior = target.overlayBehavior.copy(
                excludedAppPackages = currentConfig.overlayBehavior.excludedAppPackages,
                perAppContrastOverrides = currentConfig.overlayBehavior.perAppContrastOverrides
            ),
            quickTapActions = currentConfig.quickTapActions,
            overlayPackageName = currentConfig.overlayPackageName
        )
    }

    /**
     * Checks if the active slot has changed (or [force] is true) and computes the target
     * StatusBarConfig to apply. Records the applied slot in ConfigStore so subsequent ticks
     * inside the same window don't overwrite manual tweaks.
     */
    fun evaluateAndResolveSwitch(
        context: Context,
        currentConfig: StatusBarConfig,
        force: Boolean = false,
        overrideConfig: Configuration? = null
    ): Pair<StatusBarConfig, String>? {
        val rule = ConfigStore.loadAutoSwitchConfig(context)
        if (!rule.enabled) return null
        val activeSlot = resolveActiveSlot(context, rule, overrideConfig)
        val lastSlot = ConfigStore.getLastAutoSwitchSlot(context)
        if (!force && activeSlot == lastSlot) {
            return null
        }
        val targetRef = if (activeSlot == "dark") rule.darkPresetRef else rule.lightPresetRef
        if (targetRef.isBlank()) {
            ConfigStore.recordAutoSwitchApplied(context, activeSlot, "Unchanged")
            return null
        }
        val userPresets = if (targetRef.startsWith("user:")) {
            ConfigStore.loadUserPresets(context)
        } else {
            emptyList()
        }
        val built = buildSwitchedConfig(
            ref = targetRef,
            currentConfig = currentConfig,
            userPresets = userPresets,
            preserveCalibrationAndPersonal = rule.preserveCalibrationAndPersonal
        )
        if (built == null) {
            // Referenced preset no longer exists; record slot so we don't loop
            ConfigStore.recordAutoSwitchApplied(context, activeSlot, "Missing preset")
            return null
        }
        ConfigStore.recordAutoSwitchApplied(context, activeSlot, built.second)
        return built
    }
}
