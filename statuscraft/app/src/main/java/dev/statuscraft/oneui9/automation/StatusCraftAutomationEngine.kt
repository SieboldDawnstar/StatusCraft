package dev.statuscraft.oneui9.automation

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.quicksettings.TileService
import android.widget.Toast
import dev.statuscraft.oneui9.R
import dev.statuscraft.oneui9.model.BUILTIN_PRESETS
import dev.statuscraft.oneui9.model.BuiltInQsHeaderBanners
import dev.statuscraft.oneui9.model.ConfigStore
import dev.statuscraft.oneui9.model.StatusBarConfig
import dev.statuscraft.oneui9.overlay.StatusBarOverlayService
import dev.statuscraft.oneui9.overlay.StatusCraftNotificationListener
import dev.statuscraft.oneui9.overlay.StatusCraftTileService
import dev.statuscraft.oneui9.render.LiveNotificationPill
import dev.statuscraft.oneui9.render.LivePillAction
import dev.statuscraft.oneui9.render.LivePillCategory
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

object StatusCraftAutomationContract {
    const val SCHEME = "statuscraft"

    // Broadcast & Shortcut Actions (External -> StatusCraft)
    const val ACTION_SET_OVERLAY = "dev.statuscraft.oneui9.ACTION_SET_OVERLAY"
    const val ACTION_START_OVERLAY = "dev.statuscraft.oneui9.ACTION_START_OVERLAY"
    const val ACTION_STOP_OVERLAY = "dev.statuscraft.oneui9.ACTION_STOP_OVERLAY"
    const val ACTION_TOGGLE_OVERLAY = "dev.statuscraft.oneui9.ACTION_TOGGLE_OVERLAY"
    const val ACTION_APPLY_PRESET = "dev.statuscraft.oneui9.ACTION_APPLY_PRESET"
    const val ACTION_SET_ACCENT = "dev.statuscraft.oneui9.ACTION_SET_ACCENT"
    const val ACTION_TOGGLE_MODULE = "dev.statuscraft.oneui9.ACTION_TOGGLE_MODULE"
    const val ACTION_ROTATE_BANNER = "dev.statuscraft.oneui9.ACTION_ROTATE_BANNER"
    const val ACTION_SHOW_LIVE_PILL = "dev.statuscraft.oneui9.ACTION_SHOW_LIVE_PILL"
    const val ACTION_DISMISS_LIVE_PILL = "dev.statuscraft.oneui9.ACTION_DISMISS_LIVE_PILL"
    const val ACTION_SET_MODE_BADGE = "dev.statuscraft.oneui9.ACTION_SET_MODE_BADGE"
    const val ACTION_RUN_TASKER_TASK = "dev.statuscraft.oneui9.ACTION_RUN_TASKER_TASK"

    // Outbound Event Broadcasts (StatusCraft -> Tasker / MacroDroid / Automate)
    const val EVENT_QUICK_TAP = "dev.statuscraft.oneui9.EVENT_QUICK_TAP"

    // Standard Tasker / Locale Plugin Protocol Constants
    const val ACTION_LOCALE_EDIT_SETTING = "com.twofortyfouram.locale.intent.action.EDIT_SETTING"
    const val ACTION_LOCALE_FIRE_SETTING = "com.twofortyfouram.locale.intent.action.FIRE_SETTING"
    const val EXTRA_LOCALE_BUNDLE = "com.twofortyfouram.locale.intent.extra.BUNDLE"
    const val EXTRA_LOCALE_BLURB = "com.twofortyfouram.locale.intent.extra.BLURB"
    const val PLUGIN_KEY_COMMAND_TYPE = "sc_cmd_type"

    // Standard Extras
    const val EXTRA_ENABLED = "enabled"
    const val EXTRA_STATE = "state" // "on" | "off" | "toggle"
    const val EXTRA_PRESET = "preset" // preset name or id
    const val EXTRA_KEEP_CALIBRATION = "keep_calibration"
    const val EXTRA_COLOR = "color" // "#RRGGBB" or "adaptive"
    const val EXTRA_GLOW = "glow" // boolean
    const val EXTRA_GLOW_COLOR = "glow_color"
    const val EXTRA_MODULE = "module"
    const val EXTRA_CATEGORY = "category"
    const val EXTRA_BANNER_ID = "banner_id"
    const val EXTRA_ID = "id"
    const val EXTRA_TEXT = "text"
    const val EXTRA_SUBTEXT = "subtext"
    const val EXTRA_ICON = "icon"
    const val EXTRA_DURATION_SEC = "duration_sec"
    const val EXTRA_COUNTDOWN_SEC = "countdown_sec"
    const val EXTRA_TAP_TASK = "tap_task"
    const val EXTRA_LOGO_ID = "logo_id"
    const val EXTRA_TASK_NAME = "task"
    const val EXTRA_SLOT = "slot"

    val VALID_MODULES: List<Pair<String, String>> = listOf(
        "dual_bar" to "Dual Status Bar",
        "top_battery_bar" to "Top Battery Bar",
        "qs_banner" to "QS Header Banner",
        "weather" to "Weather Badge",
        "backdrop" to "Status Bar Backdrop",
        "custom_logo" to "Custom Logo / Mode Badge",
        "hide_notifications" to "Hide All Notifications",
        "live_pill" to "StatusCraft Live Pill",
        "quick_tap" to "Quick Tap Actions"
    )

    val VALID_PILL_ICONS: List<Pair<String, String>> = listOf(
        "bolt" to "Bolt / Automation",
        "home" to "Home / Smart Home",
        "car" to "Car / Driving",
        "bell" to "Alert / Bell",
        "shield" to "Shield / VPN",
        "timer" to "Timer / Focus",
        "star" to "Star / Highlight",
        "heart" to "Heart / Health",
        "wifi" to "Wi-Fi / Network",
        "music" to "Music / Audio",
        "check" to "Check / Done",
        "fire" to "Fire / Urgent",
        "battery" to "Battery / EV",
        "mode" to "Mode / Routine"
    )

    fun buildDeepLink(command: AutomationCommand): String {
        val b = Uri.Builder().scheme(SCHEME)
        when (command) {
            is AutomationCommand.SetOverlay -> {
                b.authority("overlay").appendPath(command.state)
            }
            is AutomationCommand.ApplyPreset -> {
                b.authority("preset").appendQueryParameter("name", command.query)
                command.keepCalibration?.let {
                    b.appendQueryParameter("keep_calibration", it.toString())
                }
            }
            is AutomationCommand.SetAccent -> {
                b.authority("accent").appendQueryParameter("color", command.color)
                command.neonGlow?.let { b.appendQueryParameter("glow", it.toString()) }
                command.neonGlowColor?.let { b.appendQueryParameter("glow_color", it) }
            }
            is AutomationCommand.ToggleModule -> {
                b.authority("module").appendQueryParameter("name", command.module)
                command.enabled?.let { b.appendQueryParameter("enabled", it.toString()) }
            }
            is AutomationCommand.RotateBanner -> {
                b.authority("banner").appendPath("rotate")
                if (command.category.isNotBlank()) {
                    b.appendQueryParameter("category", command.category)
                }
                if (command.bannerId.isNotBlank()) {
                    b.appendQueryParameter("banner_id", command.bannerId)
                }
            }
            is AutomationCommand.ShowLivePill -> {
                b.authority("pill").appendPath("show")
                b.appendQueryParameter("text", command.text)
                if (command.subText.isNotBlank()) b.appendQueryParameter("subtext", command.subText)
                if (command.colorHex.isNotBlank()) b.appendQueryParameter("color", command.colorHex)
                if (command.icon.isNotBlank()) b.appendQueryParameter("icon", command.icon)
                if (command.id != "default") b.appendQueryParameter("id", command.id)
                if (command.durationSec > 0) b.appendQueryParameter("duration", command.durationSec.toString())
                if (command.countdownSec > 0) b.appendQueryParameter("countdown", command.countdownSec.toString())
                if (command.tapTask.isNotBlank()) b.appendQueryParameter("tap_task", command.tapTask)
            }
            is AutomationCommand.DismissLivePill -> {
                b.authority("pill").appendPath("dismiss")
                if (!command.id.isNullOrBlank()) b.appendQueryParameter("id", command.id)
            }
            is AutomationCommand.SetModeBadge -> {
                b.authority("mode")
                if (command.enabled == false) {
                    b.appendPath("clear")
                } else {
                    if (command.text.isNotBlank()) b.appendQueryParameter("text", command.text)
                    if (command.logoId.isNotBlank()) b.appendQueryParameter("logo_id", command.logoId)
                    if (command.colorHex.isNotBlank()) b.appendQueryParameter("color", command.colorHex)
                }
            }
        }
        return b.build().toString()
    }

    fun buildTaskerIntentSpec(command: AutomationCommand): String = when (command) {
        is AutomationCommand.SetOverlay -> {
            val action = when (command.state) {
                "on" -> ACTION_START_OVERLAY
                "off" -> ACTION_STOP_OVERLAY
                else -> ACTION_TOGGLE_OVERLAY
            }
            "Action: $action\nTarget: Broadcast Receiver\nPackage: dev.statuscraft.oneui9"
        }
        is AutomationCommand.ApplyPreset -> {
            "Action: $ACTION_APPLY_PRESET\nExtra: preset:${command.query}\nTarget: Broadcast Receiver\nPackage: dev.statuscraft.oneui9"
        }
        is AutomationCommand.SetAccent -> {
            val glowPart = command.neonGlow?.let { "\nExtra: glow:$it" }.orEmpty()
            "Action: $ACTION_SET_ACCENT\nExtra: color:${command.color}$glowPart\nTarget: Broadcast Receiver\nPackage: dev.statuscraft.oneui9"
        }
        is AutomationCommand.ToggleModule -> {
            val enPart = command.enabled?.let { "\nExtra: enabled:$it" }.orEmpty()
            "Action: $ACTION_TOGGLE_MODULE\nExtra: module:${command.module}$enPart\nTarget: Broadcast Receiver\nPackage: dev.statuscraft.oneui9"
        }
        is AutomationCommand.RotateBanner -> {
            val catPart = if (command.category.isNotBlank()) "\nExtra: category:${command.category}" else ""
            "Action: $ACTION_ROTATE_BANNER$catPart\nTarget: Broadcast Receiver\nPackage: dev.statuscraft.oneui9"
        }
        is AutomationCommand.ShowLivePill -> {
            val lines = mutableListOf(
                "Action: $ACTION_SHOW_LIVE_PILL",
                "Extra: text:${command.text}",
                "Extra: color:${command.colorHex.ifBlank { "#2563EB" }}",
                "Extra: icon:${command.icon.ifBlank { "bolt" }}"
            )
            if (command.subText.isNotBlank()) lines.add("Extra: subtext:${command.subText}")
            if (command.durationSec > 0) lines.add("Extra: duration_sec:${command.durationSec}")
            if (command.countdownSec > 0) lines.add("Extra: countdown_sec:${command.countdownSec}")
            if (command.tapTask.isNotBlank()) lines.add("Extra: tap_task:${command.tapTask}")
            lines.add("Target: Broadcast Receiver")
            lines.add("Package: dev.statuscraft.oneui9")
            lines.joinToString("\n")
        }
        is AutomationCommand.DismissLivePill -> {
            val idPart = if (!command.id.isNullOrBlank()) "\nExtra: id:${command.id}" else ""
            "Action: $ACTION_DISMISS_LIVE_PILL$idPart\nTarget: Broadcast Receiver\nPackage: dev.statuscraft.oneui9"
        }
        is AutomationCommand.SetModeBadge -> {
            if (command.enabled == false) {
                "Action: $ACTION_SET_MODE_BADGE\nExtra: enabled:false\nTarget: Broadcast Receiver\nPackage: dev.statuscraft.oneui9"
            } else {
                val colorPart = if (command.colorHex.isNotBlank()) "\nExtra: color:${command.colorHex}" else ""
                "Action: $ACTION_SET_MODE_BADGE\nExtra: text:${command.text}$colorPart\nTarget: Broadcast Receiver\nPackage: dev.statuscraft.oneui9"
            }
        }
    }

    fun toTaskerPluginBundle(command: AutomationCommand): Pair<Bundle, String> {
        val b = Bundle()
        val blurb = when (command) {
            is AutomationCommand.SetOverlay -> {
                b.putString(PLUGIN_KEY_COMMAND_TYPE, "overlay")
                b.putString(EXTRA_STATE, command.state)
                when (command.state) {
                    "on" -> "Turn StatusCraft On"
                    "off" -> "Turn StatusCraft Off"
                    else -> "Toggle StatusCraft On/Off"
                }
            }
            is AutomationCommand.ApplyPreset -> {
                b.putString(PLUGIN_KEY_COMMAND_TYPE, "preset")
                b.putString(EXTRA_PRESET, command.query)
                command.keepCalibration?.let { b.putBoolean(EXTRA_KEEP_CALIBRATION, it) }
                "Apply Preset: ${command.query}"
            }
            is AutomationCommand.SetAccent -> {
                b.putString(PLUGIN_KEY_COMMAND_TYPE, "accent")
                b.putString(EXTRA_COLOR, command.color)
                command.neonGlow?.let { b.putBoolean(EXTRA_GLOW, it) }
                command.neonGlowColor?.let { b.putString(EXTRA_GLOW_COLOR, it) }
                if (command.color.equals("adaptive", ignoreCase = true)) {
                    "Set Status Bar Tint: Adaptive"
                } else {
                    "Set Status Bar Tint: ${command.color}"
                }
            }
            is AutomationCommand.ToggleModule -> {
                b.putString(PLUGIN_KEY_COMMAND_TYPE, "module")
                b.putString(EXTRA_MODULE, command.module)
                command.enabled?.let { b.putBoolean(EXTRA_ENABLED, it) }
                val modLabel = VALID_MODULES.firstOrNull { it.first == command.module }?.second ?: command.module
                val stateLabel = when (command.enabled) {
                    true -> "On"
                    false -> "Off"
                    null -> "Toggle"
                }
                "$modLabel: $stateLabel"
            }
            is AutomationCommand.RotateBanner -> {
                b.putString(PLUGIN_KEY_COMMAND_TYPE, "banner")
                b.putString(EXTRA_CATEGORY, command.category)
                b.putString(EXTRA_BANNER_ID, command.bannerId)
                if (command.category.isNotBlank() && !command.category.equals("All", ignoreCase = true)) {
                    "Rotate QS Banner (${command.category})"
                } else {
                    "Rotate QS Header Banner"
                }
            }
            is AutomationCommand.ShowLivePill -> {
                b.putString(PLUGIN_KEY_COMMAND_TYPE, "pill_show")
                b.putString(EXTRA_ID, command.id)
                b.putString(EXTRA_TEXT, command.text)
                b.putString(EXTRA_SUBTEXT, command.subText)
                b.putString(EXTRA_COLOR, command.colorHex)
                b.putString(EXTRA_ICON, command.icon)
                b.putInt(EXTRA_DURATION_SEC, command.durationSec)
                b.putInt(EXTRA_COUNTDOWN_SEC, command.countdownSec)
                b.putString(EXTRA_TAP_TASK, command.tapTask)
                "Show Live Pill: ${command.text}"
            }
            is AutomationCommand.DismissLivePill -> {
                b.putString(PLUGIN_KEY_COMMAND_TYPE, "pill_dismiss")
                if (!command.id.isNullOrBlank()) b.putString(EXTRA_ID, command.id)
                "Dismiss Custom Live Pill"
            }
            is AutomationCommand.SetModeBadge -> {
                b.putString(PLUGIN_KEY_COMMAND_TYPE, "mode_badge")
                b.putString(EXTRA_TEXT, command.text)
                b.putString(EXTRA_LOGO_ID, command.logoId)
                b.putString(EXTRA_COLOR, command.colorHex)
                if (command.enabled != null) b.putBoolean(EXTRA_ENABLED, command.enabled)
                if (command.enabled == false) "Clear Mode Badge" else "Mode Badge: ${command.text.ifBlank { command.logoId }}"
            }
        }
        return b to blurb
    }
}

sealed class AutomationCommand {
    data class SetOverlay(val state: String) : AutomationCommand() // "on" | "off" | "toggle"
    data class ApplyPreset(val query: String, val keepCalibration: Boolean? = null) : AutomationCommand()
    data class SetAccent(
        val color: String,
        val neonGlow: Boolean? = null,
        val neonGlowColor: String? = null
    ) : AutomationCommand()
    data class ToggleModule(val module: String, val enabled: Boolean? = null) : AutomationCommand()
    data class RotateBanner(val category: String = "", val bannerId: String = "") : AutomationCommand()
    data class ShowLivePill(
        val id: String = "default",
        val text: String,
        val subText: String = "",
        val colorHex: String = "#2563EB",
        val icon: String = "bolt",
        val durationSec: Int = 0,
        val countdownSec: Int = 0,
        val tapTask: String = ""
    ) : AutomationCommand()
    data class DismissLivePill(val id: String? = null) : AutomationCommand()
    data class SetModeBadge(
        val text: String = "",
        val logoId: String = "",
        val colorHex: String = "",
        val enabled: Boolean? = null
    ) : AutomationCommand()
}

data class AutomationExecutionResult(
    val success: Boolean,
    val summary: String
)

object AutomationCommandParser {

    fun parseBooleanValue(raw: Any?): Boolean? = when (raw) {
        is Boolean -> raw
        is Number -> raw.toInt() != 0
        is String -> when (raw.trim().lowercase(Locale.US)) {
            "1", "true", "yes", "on", "enable", "enabled" -> true
            "0", "false", "no", "off", "disable", "disabled" -> false
            else -> null
        }
        else -> null
    }

    fun parseIntValue(raw: Any?, default: Int = 0): Int = when (raw) {
        is Number -> raw.toInt()
        is String -> raw.trim().toIntOrNull() ?: default
        else -> default
    }

    fun sanitizeHexColor(raw: String?): String? {
        val cleaned = raw?.trim().orEmpty()
        if (cleaned.isEmpty()) return null
        val withHash = if (cleaned.startsWith("#")) cleaned else "#$cleaned"
        if (!Regex("^#([0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})$").matches(withHash)) return null
        return withHash.uppercase(Locale.US)
    }

    fun parseBundle(bundle: Bundle?): AutomationCommand? {
        if (bundle == null) return null
        val type = bundle.getString(StatusCraftAutomationContract.PLUGIN_KEY_COMMAND_TYPE)
            ?.trim()?.lowercase(Locale.US).orEmpty()
        return when (type) {
            "overlay" -> {
                val st = normalizeOverlayState(
                    bundle.getString(StatusCraftAutomationContract.EXTRA_STATE),
                    parseBooleanValue(bundle.get(StatusCraftAutomationContract.EXTRA_ENABLED))
                )
                AutomationCommand.SetOverlay(st)
            }
            "preset" -> {
                val q = bundle.getString(StatusCraftAutomationContract.EXTRA_PRESET)?.trim().orEmpty()
                if (q.isEmpty()) null else AutomationCommand.ApplyPreset(
                    query = q.take(80),
                    keepCalibration = if (bundle.containsKey(StatusCraftAutomationContract.EXTRA_KEEP_CALIBRATION)) {
                        parseBooleanValue(bundle.get(StatusCraftAutomationContract.EXTRA_KEEP_CALIBRATION))
                    } else null
                )
            }
            "accent" -> {
                val c = bundle.getString(StatusCraftAutomationContract.EXTRA_COLOR)?.trim().orEmpty()
                if (c.isEmpty()) null else AutomationCommand.SetAccent(
                    color = c,
                    neonGlow = parseBooleanValue(bundle.get(StatusCraftAutomationContract.EXTRA_GLOW)),
                    neonGlowColor = sanitizeHexColor(bundle.getString(StatusCraftAutomationContract.EXTRA_GLOW_COLOR))
                )
            }
            "module" -> {
                val m = bundle.getString(StatusCraftAutomationContract.EXTRA_MODULE)?.trim()?.lowercase(Locale.US).orEmpty()
                if (m.isEmpty()) null else AutomationCommand.ToggleModule(
                    module = m,
                    enabled = if (bundle.containsKey(StatusCraftAutomationContract.EXTRA_ENABLED)) {
                        parseBooleanValue(bundle.get(StatusCraftAutomationContract.EXTRA_ENABLED))
                    } else null
                )
            }
            "banner" -> AutomationCommand.RotateBanner(
                category = bundle.getString(StatusCraftAutomationContract.EXTRA_CATEGORY)?.trim().orEmpty(),
                bannerId = bundle.getString(StatusCraftAutomationContract.EXTRA_BANNER_ID)?.trim().orEmpty()
            )
            "pill_show" -> {
                val txt = bundle.getString(StatusCraftAutomationContract.EXTRA_TEXT)?.trim().orEmpty().take(48)
                if (txt.isEmpty()) null else AutomationCommand.ShowLivePill(
                    id = bundle.getString(StatusCraftAutomationContract.EXTRA_ID)?.trim()?.ifBlank { "default" }?.take(32) ?: "default",
                    text = txt,
                    subText = bundle.getString(StatusCraftAutomationContract.EXTRA_SUBTEXT)?.trim().orEmpty().take(80),
                    colorHex = sanitizeHexColor(bundle.getString(StatusCraftAutomationContract.EXTRA_COLOR)) ?: "#2563EB",
                    icon = bundle.getString(StatusCraftAutomationContract.EXTRA_ICON)?.trim()?.lowercase(Locale.US)?.ifBlank { "bolt" } ?: "bolt",
                    durationSec = parseIntValue(bundle.get(StatusCraftAutomationContract.EXTRA_DURATION_SEC), 0).coerceIn(0, 86400),
                    countdownSec = parseIntValue(bundle.get(StatusCraftAutomationContract.EXTRA_COUNTDOWN_SEC), 0).coerceIn(0, 86400),
                    tapTask = bundle.getString(StatusCraftAutomationContract.EXTRA_TAP_TASK)?.trim().orEmpty().take(80)
                )
            }
            "pill_dismiss" -> AutomationCommand.DismissLivePill(
                id = bundle.getString(StatusCraftAutomationContract.EXTRA_ID)?.trim()?.ifBlank { null }?.take(32)
            )
            "mode_badge" -> AutomationCommand.SetModeBadge(
                text = bundle.getString(StatusCraftAutomationContract.EXTRA_TEXT)?.trim().orEmpty().take(18),
                logoId = bundle.getString(StatusCraftAutomationContract.EXTRA_LOGO_ID)?.trim().orEmpty().take(32),
                colorHex = sanitizeHexColor(bundle.getString(StatusCraftAutomationContract.EXTRA_COLOR)).orEmpty(),
                enabled = if (bundle.containsKey(StatusCraftAutomationContract.EXTRA_ENABLED)) {
                    parseBooleanValue(bundle.get(StatusCraftAutomationContract.EXTRA_ENABLED))
                } else null
            )
            else -> null
        }
    }

    fun parseDeepLinkUri(uri: Uri?): AutomationCommand? {
        if (uri == null || !uri.scheme.equals(StatusCraftAutomationContract.SCHEME, ignoreCase = true)) {
            return null
        }
        val host = uri.host?.trim()?.lowercase(Locale.US).orEmpty()
        val pathSeg = uri.pathSegments?.firstOrNull()?.trim()?.lowercase(Locale.US).orEmpty()

        return when (host) {
            "overlay", "app", "service" -> {
                val st = normalizeOverlayState(
                    pathSeg.ifBlank { uri.getQueryParameter("state") },
                    parseBooleanValue(uri.getQueryParameter("enabled"))
                )
                AutomationCommand.SetOverlay(st)
            }
            "on", "start" -> AutomationCommand.SetOverlay("on")
            "off", "stop" -> AutomationCommand.SetOverlay("off")
            "toggle" -> AutomationCommand.SetOverlay("toggle")
            "preset" -> {
                val query = uri.getQueryParameter("name")
                    ?: uri.getQueryParameter("id")
                    ?: uri.getQueryParameter("preset")
                    ?: pathSeg
                val cleaned = query.trim().take(80)
                if (cleaned.isEmpty()) null else AutomationCommand.ApplyPreset(
                    query = cleaned,
                    keepCalibration = parseBooleanValue(uri.getQueryParameter("keep_calibration"))
                )
            }
            "accent", "tint", "color" -> {
                val c = (uri.getQueryParameter("color") ?: pathSeg).trim()
                if (c.isEmpty()) null else AutomationCommand.SetAccent(
                    color = c,
                    neonGlow = parseBooleanValue(uri.getQueryParameter("glow")),
                    neonGlowColor = sanitizeHexColor(uri.getQueryParameter("glow_color"))
                )
            }
            "module" -> {
                val mod = (uri.getQueryParameter("name") ?: uri.getQueryParameter("module") ?: pathSeg)
                    .trim().lowercase(Locale.US)
                if (mod.isEmpty()) null else AutomationCommand.ToggleModule(
                    module = mod,
                    enabled = parseBooleanValue(uri.getQueryParameter("enabled") ?: uri.getQueryParameter("state"))
                )
            }
            "banner" -> AutomationCommand.RotateBanner(
                category = uri.getQueryParameter("category")?.trim().orEmpty(),
                bannerId = uri.getQueryParameter("banner_id")?.trim().orEmpty()
            )
            "pill", "livepill" -> {
                if (pathSeg == "dismiss" || pathSeg == "clear" || pathSeg == "hide") {
                    AutomationCommand.DismissLivePill(uri.getQueryParameter("id")?.trim()?.ifBlank { null })
                } else {
                    val txt = uri.getQueryParameter("text")?.trim().orEmpty().take(48)
                    if (txt.isEmpty()) null else AutomationCommand.ShowLivePill(
                        id = uri.getQueryParameter("id")?.trim()?.ifBlank { "default" }?.take(32) ?: "default",
                        text = txt,
                        subText = uri.getQueryParameter("subtext")?.trim().orEmpty().take(80),
                        colorHex = sanitizeHexColor(uri.getQueryParameter("color")) ?: "#2563EB",
                        icon = uri.getQueryParameter("icon")?.trim()?.lowercase(Locale.US)?.ifBlank { "bolt" } ?: "bolt",
                        durationSec = parseIntValue(uri.getQueryParameter("duration") ?: uri.getQueryParameter("duration_sec"), 0).coerceIn(0, 86400),
                        countdownSec = parseIntValue(uri.getQueryParameter("countdown") ?: uri.getQueryParameter("countdown_sec"), 0).coerceIn(0, 86400),
                        tapTask = uri.getQueryParameter("tap_task")?.trim().orEmpty().take(80)
                    )
                }
            }
            "mode", "badge" -> {
                if (pathSeg == "clear" || pathSeg == "off") {
                    AutomationCommand.SetModeBadge(enabled = false)
                } else {
                    AutomationCommand.SetModeBadge(
                        text = (uri.getQueryParameter("text") ?: pathSeg).trim().take(18),
                        logoId = uri.getQueryParameter("logo_id")?.trim().orEmpty().take(32),
                        colorHex = sanitizeHexColor(uri.getQueryParameter("color")).orEmpty(),
                        enabled = parseBooleanValue(uri.getQueryParameter("enabled")) ?: true
                    )
                }
            }
            else -> null
        }
    }

    fun parseIntent(intent: Intent?): AutomationCommand? {
        if (intent == null) return null
        val action = intent.action.orEmpty()
        if (action == StatusCraftAutomationContract.ACTION_LOCALE_FIRE_SETTING) {
            return parseBundle(intent.getBundleExtra(StatusCraftAutomationContract.EXTRA_LOCALE_BUNDLE))
        }
        val uriCmd = parseDeepLinkUri(intent.data)
        if (uriCmd != null) return uriCmd

        val extras = intent.extras
        return when (action) {
            StatusCraftAutomationContract.ACTION_START_OVERLAY -> AutomationCommand.SetOverlay("on")
            StatusCraftAutomationContract.ACTION_STOP_OVERLAY -> AutomationCommand.SetOverlay("off")
            StatusCraftAutomationContract.ACTION_TOGGLE_OVERLAY -> AutomationCommand.SetOverlay("toggle")
            StatusCraftAutomationContract.ACTION_SET_OVERLAY -> {
                val st = normalizeOverlayState(
                    intent.getStringExtra(StatusCraftAutomationContract.EXTRA_STATE),
                    parseBooleanValue(extras?.get(StatusCraftAutomationContract.EXTRA_ENABLED))
                )
                AutomationCommand.SetOverlay(st)
            }
            StatusCraftAutomationContract.ACTION_APPLY_PRESET -> {
                val q = (intent.getStringExtra(StatusCraftAutomationContract.EXTRA_PRESET)
                    ?: intent.getStringExtra("name")
                    ?: intent.getStringExtra("id")).orEmpty().trim().take(80)
                if (q.isEmpty()) null else AutomationCommand.ApplyPreset(
                    query = q,
                    keepCalibration = parseBooleanValue(extras?.get(StatusCraftAutomationContract.EXTRA_KEEP_CALIBRATION))
                )
            }
            StatusCraftAutomationContract.ACTION_SET_ACCENT -> {
                val c = intent.getStringExtra(StatusCraftAutomationContract.EXTRA_COLOR)?.trim().orEmpty()
                if (c.isEmpty()) null else AutomationCommand.SetAccent(
                    color = c,
                    neonGlow = parseBooleanValue(extras?.get(StatusCraftAutomationContract.EXTRA_GLOW)),
                    neonGlowColor = sanitizeHexColor(intent.getStringExtra(StatusCraftAutomationContract.EXTRA_GLOW_COLOR))
                )
            }
            StatusCraftAutomationContract.ACTION_TOGGLE_MODULE -> {
                val m = (intent.getStringExtra(StatusCraftAutomationContract.EXTRA_MODULE)
                    ?: intent.getStringExtra("name")).orEmpty().trim().lowercase(Locale.US)
                if (m.isEmpty()) null else AutomationCommand.ToggleModule(
                    module = m,
                    enabled = parseBooleanValue(
                        extras?.get(StatusCraftAutomationContract.EXTRA_ENABLED)
                            ?: extras?.get(StatusCraftAutomationContract.EXTRA_STATE)
                    )
                )
            }
            StatusCraftAutomationContract.ACTION_ROTATE_BANNER -> AutomationCommand.RotateBanner(
                category = intent.getStringExtra(StatusCraftAutomationContract.EXTRA_CATEGORY)?.trim().orEmpty(),
                bannerId = intent.getStringExtra(StatusCraftAutomationContract.EXTRA_BANNER_ID)?.trim().orEmpty()
            )
            StatusCraftAutomationContract.ACTION_SHOW_LIVE_PILL -> {
                val txt = intent.getStringExtra(StatusCraftAutomationContract.EXTRA_TEXT)?.trim().orEmpty().take(48)
                if (txt.isEmpty()) null else AutomationCommand.ShowLivePill(
                    id = intent.getStringExtra(StatusCraftAutomationContract.EXTRA_ID)?.trim()?.ifBlank { "default" }?.take(32) ?: "default",
                    text = txt,
                    subText = intent.getStringExtra(StatusCraftAutomationContract.EXTRA_SUBTEXT)?.trim().orEmpty().take(80),
                    colorHex = sanitizeHexColor(intent.getStringExtra(StatusCraftAutomationContract.EXTRA_COLOR)) ?: "#2563EB",
                    icon = intent.getStringExtra(StatusCraftAutomationContract.EXTRA_ICON)?.trim()?.lowercase(Locale.US)?.ifBlank { "bolt" } ?: "bolt",
                    durationSec = parseIntValue(extras?.get(StatusCraftAutomationContract.EXTRA_DURATION_SEC) ?: extras?.get("duration"), 0).coerceIn(0, 86400),
                    countdownSec = parseIntValue(extras?.get(StatusCraftAutomationContract.EXTRA_COUNTDOWN_SEC) ?: extras?.get("countdown"), 0).coerceIn(0, 86400),
                    tapTask = intent.getStringExtra(StatusCraftAutomationContract.EXTRA_TAP_TASK)?.trim().orEmpty().take(80)
                )
            }
            StatusCraftAutomationContract.ACTION_DISMISS_LIVE_PILL -> AutomationCommand.DismissLivePill(
                id = intent.getStringExtra(StatusCraftAutomationContract.EXTRA_ID)?.trim()?.ifBlank { null }?.take(32)
            )
            StatusCraftAutomationContract.ACTION_SET_MODE_BADGE -> AutomationCommand.SetModeBadge(
                text = intent.getStringExtra(StatusCraftAutomationContract.EXTRA_TEXT)?.trim().orEmpty().take(18),
                logoId = intent.getStringExtra(StatusCraftAutomationContract.EXTRA_LOGO_ID)?.trim().orEmpty().take(32),
                colorHex = sanitizeHexColor(intent.getStringExtra(StatusCraftAutomationContract.EXTRA_COLOR)).orEmpty(),
                enabled = parseBooleanValue(extras?.get(StatusCraftAutomationContract.EXTRA_ENABLED))
            )
            else -> null
        }
    }

    private fun normalizeOverlayState(stateStr: String?, enabledBool: Boolean?): String {
        val s = stateStr?.trim()?.lowercase(Locale.US).orEmpty()
        return when {
            s == "on" || s == "start" || s == "enable" || s == "true" || s == "1" -> "on"
            s == "off" || s == "stop" || s == "disable" || s == "false" || s == "0" -> "off"
            s == "toggle" -> "toggle"
            enabledBool == true -> "on"
            enabledBool == false -> "off"
            else -> "toggle"
        }
    }
}

object TaskerDispatcher {
    private const val ACTION_TASKER_RUN = "net.dinglisch.android.tasker.ACTION_TASK"
    private const val EXTRA_TASK_NAME = "task_name"
    private const val EXTRA_VERSION_NUMBER = "version_number"

    fun runTask(context: Context, rawTaskName: String, sourceSlot: String = "quick_tap"): Boolean {
        val taskName = rawTaskName.trim().take(100)
        if (taskName.isEmpty()) return false
        var sentAny = false

        // 1. Official Tasker external task execution broadcast (requires Allow External Access in Tasker)
        try {
            val taskerIntent = Intent(ACTION_TASKER_RUN).apply {
                putExtra(EXTRA_VERSION_NUMBER, "1.1")
                putExtra(EXTRA_TASK_NAME, taskName)
                putExtra("net.dinglisch.android.tasker.extras.TASK_NAME", taskName)
                addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
            }
            context.sendBroadcast(taskerIntent)
            sentAny = true
        } catch (_: Throwable) {
        }

        // 2. Companion StatusCraft broadcast event so MacroDroid, Automate, or Tasker Intent Received also catches it
        try {
            val eventIntent = Intent(StatusCraftAutomationContract.EVENT_QUICK_TAP).apply {
                putExtra(StatusCraftAutomationContract.EXTRA_TASK_NAME, taskName)
                putExtra(StatusCraftAutomationContract.EXTRA_SLOT, sourceSlot)
                addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
            }
            context.sendBroadcast(eventIntent)
            sentAny = true
        } catch (_: Throwable) {
        }

        return sentAny
    }
}

object CustomAutomationPillStore {
    private const val ICON_PX = 64
    private val mainHandler = Handler(Looper.getMainLooper())
    private val pills = ConcurrentHashMap<String, LiveNotificationPill>()
    private val expiryRunnables = ConcurrentHashMap<String, Runnable>()

    fun hasActivePills(): Boolean = pills.isNotEmpty()

    fun getActivePills(): List<LiveNotificationPill> = pills.values.toList()

    fun showPill(context: Context, cmd: AutomationCommand.ShowLivePill) {
        val appCtx = context.applicationContext
        val safeId = cmd.id.trim().ifBlank { "default" }.take(32)
        val colorInt = try {
            Color.parseColor(cmd.colorHex)
        } catch (_: Throwable) {
            Color.parseColor("#2563EB")
        }
        val iconBmp = renderGlyphBitmap(cmd.icon)
        val nowMs = System.currentTimeMillis()
        val chronoBase = if (cmd.countdownSec > 0) nowMs + cmd.countdownSec * 1000L else 0L

        val actions = mutableListOf<LivePillAction>()
        if (cmd.tapTask.isNotBlank()) {
            val runIntent = Intent(appCtx, InternalAutomationActionReceiver::class.java).apply {
                action = StatusCraftAutomationContract.ACTION_RUN_TASKER_TASK
                putExtra(StatusCraftAutomationContract.EXTRA_TASK_NAME, cmd.tapTask)
                putExtra(StatusCraftAutomationContract.EXTRA_SLOT, "live_pill")
            }
            val runPi = PendingIntent.getBroadcast(
                appCtx,
                ("run:$safeId").hashCode(),
                runIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            actions.add(LivePillAction(title = "Run", intent = runPi))
        }
        val dismissIntent = Intent(appCtx, AutomationCommandReceiver::class.java).apply {
            action = StatusCraftAutomationContract.ACTION_DISMISS_LIVE_PILL
            putExtra(StatusCraftAutomationContract.EXTRA_ID, safeId)
        }
        val dismissPi = PendingIntent.getBroadcast(
            appCtx,
            ("dismiss:$safeId").hashCode(),
            dismissIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        actions.add(LivePillAction(title = "Dismiss", intent = dismissPi))

        val pill = LiveNotificationPill(
            smallIcon = iconBmp,
            appIcon = iconBmp,
            bgColor = colorInt,
            text = cmd.text.take(48),
            subText = cmd.subText.ifBlank { "StatusCraft Automation" },
            chronometerBaseMs = chronoBase,
            chronometerCountDown = cmd.countdownSec > 0,
            packageName = appCtx.packageName,
            notificationKey = "automation:$safeId",
            contentIntent = if (cmd.tapTask.isNotBlank()) actions.firstOrNull()?.intent else null,
            actions = actions,
            isMedia = false,
            isPlayingMedia = false,
            category = if (cmd.countdownSec > 0) LivePillCategory.TIMER else LivePillCategory.GENERIC
        )

        pills[safeId] = pill

        expiryRunnables.remove(safeId)?.let { mainHandler.removeCallbacks(it) }
        val ttlSec = when {
            cmd.durationSec > 0 -> cmd.durationSec
            cmd.countdownSec > 0 -> cmd.countdownSec + 5
            else -> 0
        }
        if (ttlSec > 0) {
            val r = Runnable { dismissPill(safeId) }
            expiryRunnables[safeId] = r
            mainHandler.postDelayed(r, ttlSec * 1000L)
        }

        StatusCraftNotificationListener.refreshAutomationPills()
    }

    fun dismissPill(id: String? = null) {
        if (id.isNullOrBlank()) {
            expiryRunnables.values.forEach { mainHandler.removeCallbacks(it) }
            expiryRunnables.clear()
            pills.clear()
        } else {
            val safeId = id.trim()
            expiryRunnables.remove(safeId)?.let { mainHandler.removeCallbacks(it) }
            pills.remove(safeId)
        }
        StatusCraftNotificationListener.refreshAutomationPills()
    }

    private fun renderGlyphBitmap(iconName: String): Bitmap {
        val bmp = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = ICON_PX * 0.095f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val cx = ICON_PX / 2f
        val cy = ICON_PX / 2f

        when (iconName.lowercase(Locale.US)) {
            "home" -> {
                val p = Path().apply {
                    moveTo(cx, ICON_PX * 0.16f)
                    lineTo(ICON_PX * 0.84f, ICON_PX * 0.46f)
                    lineTo(ICON_PX * 0.74f, ICON_PX * 0.46f)
                    lineTo(ICON_PX * 0.74f, ICON_PX * 0.82f)
                    lineTo(ICON_PX * 0.56f, ICON_PX * 0.82f)
                    lineTo(ICON_PX * 0.56f, ICON_PX * 0.58f)
                    lineTo(ICON_PX * 0.44f, ICON_PX * 0.58f)
                    lineTo(ICON_PX * 0.44f, ICON_PX * 0.82f)
                    lineTo(ICON_PX * 0.26f, ICON_PX * 0.82f)
                    lineTo(ICON_PX * 0.26f, ICON_PX * 0.46f)
                    lineTo(ICON_PX * 0.16f, ICON_PX * 0.46f)
                    close()
                }
                c.drawPath(p, fillP)
            }
            "car" -> {
                val body = RectF(ICON_PX * 0.14f, ICON_PX * 0.44f, ICON_PX * 0.86f, ICON_PX * 0.72f)
                c.drawRoundRect(body, ICON_PX * 0.10f, ICON_PX * 0.10f, fillP)
                val roof = Path().apply {
                    moveTo(ICON_PX * 0.24f, ICON_PX * 0.46f)
                    lineTo(ICON_PX * 0.34f, ICON_PX * 0.24f)
                    lineTo(ICON_PX * 0.66f, ICON_PX * 0.24f)
                    lineTo(ICON_PX * 0.76f, ICON_PX * 0.46f)
                    close()
                }
                c.drawPath(roof, fillP)
                c.drawCircle(ICON_PX * 0.29f, ICON_PX * 0.74f, ICON_PX * 0.10f, fillP)
                c.drawCircle(ICON_PX * 0.71f, ICON_PX * 0.74f, ICON_PX * 0.10f, fillP)
            }
            "shield" -> {
                val p = Path().apply {
                    moveTo(cx, ICON_PX * 0.14f)
                    lineTo(ICON_PX * 0.80f, ICON_PX * 0.26f)
                    lineTo(ICON_PX * 0.80f, ICON_PX * 0.50f)
                    quadTo(ICON_PX * 0.80f, ICON_PX * 0.74f, cx, ICON_PX * 0.86f)
                    quadTo(ICON_PX * 0.20f, ICON_PX * 0.74f, ICON_PX * 0.20f, ICON_PX * 0.50f)
                    lineTo(ICON_PX * 0.20f, ICON_PX * 0.26f)
                    close()
                }
                c.drawPath(p, fillP)
            }
            "timer" -> {
                c.drawCircle(cx, cy + ICON_PX * 0.04f, ICON_PX * 0.30f, strokeP)
                c.drawLine(cx - ICON_PX * 0.12f, ICON_PX * 0.14f, cx + ICON_PX * 0.12f, ICON_PX * 0.14f, strokeP)
                c.drawLine(cx, cy + ICON_PX * 0.04f, cx, cy - ICON_PX * 0.14f, strokeP)
                c.drawLine(cx, cy + ICON_PX * 0.04f, cx + ICON_PX * 0.14f, cy + ICON_PX * 0.12f, strokeP)
            }
            "bell", "alert" -> {
                val p = Path().apply {
                    moveTo(cx, ICON_PX * 0.18f)
                    quadTo(ICON_PX * 0.74f, ICON_PX * 0.18f, ICON_PX * 0.74f, ICON_PX * 0.46f)
                    lineTo(ICON_PX * 0.82f, ICON_PX * 0.68f)
                    lineTo(ICON_PX * 0.18f, ICON_PX * 0.68f)
                    lineTo(ICON_PX * 0.26f, ICON_PX * 0.46f)
                    quadTo(ICON_PX * 0.26f, ICON_PX * 0.18f, cx, ICON_PX * 0.18f)
                    close()
                }
                c.drawPath(p, fillP)
                c.drawCircle(cx, ICON_PX * 0.79f, ICON_PX * 0.08f, fillP)
            }
            "check" -> {
                val p = Path().apply {
                    moveTo(ICON_PX * 0.20f, ICON_PX * 0.52f)
                    lineTo(ICON_PX * 0.41f, ICON_PX * 0.74f)
                    lineTo(ICON_PX * 0.82f, ICON_PX * 0.28f)
                }
                c.drawPath(p, strokeP)
            }
            "star" -> {
                val p = Path()
                for (i in 0 until 10) {
                    val r = if (i % 2 == 0) ICON_PX * 0.36f else ICON_PX * 0.16f
                    val ang = Math.toRadians((i * 36.0) - 90.0)
                    val x = cx + (r * kotlin.math.cos(ang)).toFloat()
                    val y = cy + (r * kotlin.math.sin(ang)).toFloat()
                    if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
                }
                p.close()
                c.drawPath(p, fillP)
            }
            "heart" -> {
                val p = Path().apply {
                    moveTo(cx, ICON_PX * 0.80f)
                    cubicTo(ICON_PX * 0.10f, ICON_PX * 0.56f, ICON_PX * 0.12f, ICON_PX * 0.20f, ICON_PX * 0.34f, ICON_PX * 0.22f)
                    cubicTo(ICON_PX * 0.44f, ICON_PX * 0.23f, cx, ICON_PX * 0.32f, cx, ICON_PX * 0.36f)
                    cubicTo(cx, ICON_PX * 0.32f, ICON_PX * 0.56f, ICON_PX * 0.23f, ICON_PX * 0.66f, ICON_PX * 0.22f)
                    cubicTo(ICON_PX * 0.88f, ICON_PX * 0.20f, ICON_PX * 0.90f, ICON_PX * 0.56f, cx, ICON_PX * 0.80f)
                    close()
                }
                c.drawPath(p, fillP)
            }
            "wifi" -> {
                c.drawCircle(cx, ICON_PX * 0.76f, ICON_PX * 0.08f, fillP)
                c.drawArc(RectF(ICON_PX * 0.26f, ICON_PX * 0.44f, ICON_PX * 0.74f, ICON_PX * 0.92f), -135f, 90f, false, strokeP)
                c.drawArc(RectF(ICON_PX * 0.12f, ICON_PX * 0.26f, ICON_PX * 0.88f, ICON_PX * 1.02f), -135f, 90f, false, strokeP)
            }
            "music" -> {
                c.drawCircle(ICON_PX * 0.34f, ICON_PX * 0.72f, ICON_PX * 0.11f, fillP)
                c.drawCircle(ICON_PX * 0.68f, ICON_PX * 0.64f, ICON_PX * 0.11f, fillP)
                c.drawLine(ICON_PX * 0.43f, ICON_PX * 0.70f, ICON_PX * 0.43f, ICON_PX * 0.24f, strokeP)
                c.drawLine(ICON_PX * 0.77f, ICON_PX * 0.62f, ICON_PX * 0.77f, ICON_PX * 0.18f, strokeP)
                c.drawLine(ICON_PX * 0.43f, ICON_PX * 0.24f, ICON_PX * 0.77f, ICON_PX * 0.18f, strokeP)
            }
            "battery" -> {
                val rect = RectF(ICON_PX * 0.16f, ICON_PX * 0.32f, ICON_PX * 0.78f, ICON_PX * 0.68f)
                c.drawRoundRect(rect, ICON_PX * 0.08f, ICON_PX * 0.08f, strokeP)
                c.drawRect(ICON_PX * 0.24f, ICON_PX * 0.40f, ICON_PX * 0.64f, ICON_PX * 0.60f, fillP)
                c.drawRect(ICON_PX * 0.82f, ICON_PX * 0.43f, ICON_PX * 0.89f, ICON_PX * 0.57f, fillP)
            }
            "fire" -> {
                val p = Path().apply {
                    moveTo(cx, ICON_PX * 0.14f)
                    cubicTo(ICON_PX * 0.76f, ICON_PX * 0.38f, ICON_PX * 0.82f, ICON_PX * 0.64f, cx, ICON_PX * 0.86f)
                    cubicTo(ICON_PX * 0.18f, ICON_PX * 0.64f, ICON_PX * 0.24f, ICON_PX * 0.38f, cx, ICON_PX * 0.14f)
                    close()
                }
                c.drawPath(p, fillP)
            }
            "mode" -> {
                c.drawCircle(cx, cy, ICON_PX * 0.28f, strokeP)
                c.drawCircle(cx, cy, ICON_PX * 0.10f, fillP)
            }
            else -> {
                // Crisp bolt (default automation icon)
                val p = Path().apply {
                    moveTo(ICON_PX * 0.56f, ICON_PX * 0.12f)
                    lineTo(ICON_PX * 0.24f, ICON_PX * 0.54f)
                    lineTo(ICON_PX * 0.47f, ICON_PX * 0.54f)
                    lineTo(ICON_PX * 0.42f, ICON_PX * 0.88f)
                    lineTo(ICON_PX * 0.76f, ICON_PX * 0.44f)
                    lineTo(ICON_PX * 0.53f, ICON_PX * 0.44f)
                    close()
                }
                c.drawPath(p, fillP)
            }
        }
        return bmp
    }
}

object AutomationShortcutManager {
    fun syncDynamicShortcuts(context: Context) {
        val sm = context.getSystemService(ShortcutManager::class.java) ?: return
        try {
            val shortcuts = mutableListOf<ShortcutInfo>()
            shortcuts.add(
                buildShortcut(
                    context = context,
                    id = "sc_overlay_on",
                    shortLabel = "StatusCraft On",
                    longLabel = "Turn StatusCraft On",
                    uri = StatusCraftAutomationContract.buildDeepLink(AutomationCommand.SetOverlay("on"))
                )
            )
            shortcuts.add(
                buildShortcut(
                    context = context,
                    id = "sc_overlay_off",
                    shortLabel = "StatusCraft Off",
                    longLabel = "Turn StatusCraft Off",
                    uri = StatusCraftAutomationContract.buildDeepLink(AutomationCommand.SetOverlay("off"))
                )
            )
            shortcuts.add(
                buildShortcut(
                    context = context,
                    id = "sc_overlay_toggle",
                    shortLabel = "Toggle Overlay",
                    longLabel = "Toggle StatusCraft On/Off",
                    uri = StatusCraftAutomationContract.buildDeepLink(AutomationCommand.SetOverlay("toggle"))
                )
            )
            val topPreset = ConfigStore.loadUserPresets(context).firstOrNull()
            if (topPreset != null) {
                shortcuts.add(
                    buildShortcut(
                        context = context,
                        id = "sc_preset_${topPreset.id.take(20)}",
                        shortLabel = topPreset.name.take(16),
                        longLabel = "Apply Preset: ${topPreset.name}",
                        uri = StatusCraftAutomationContract.buildDeepLink(
                            AutomationCommand.ApplyPreset(topPreset.name)
                        )
                    )
                )
            }
            sm.dynamicShortcuts = shortcuts.take(sm.maxShortcutCountPerActivity.coerceAtMost(4))
        } catch (_: Throwable) {
        }
    }

    fun pinActionShortcut(
        context: Context,
        id: String,
        shortLabel: String,
        longLabel: String,
        deepLinkUri: String
    ): Boolean {
        val sm = context.getSystemService(ShortcutManager::class.java) ?: return false
        if (!sm.isRequestPinShortcutSupported) return false
        return try {
            val info = buildShortcut(context, id, shortLabel, longLabel, deepLinkUri)
            sm.requestPinShortcut(info, null)
        } catch (_: Throwable) {
            false
        }
    }

    private fun buildShortcut(
        context: Context,
        id: String,
        shortLabel: String,
        longLabel: String,
        uri: String
    ): ShortcutInfo {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).apply {
            setClass(context, AutomationDispatchActivity::class.java)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        return ShortcutInfo.Builder(context, id)
            .setShortLabel(shortLabel.take(24))
            .setLongLabel(longLabel.take(48))
            .setIcon(Icon.createWithResource(context, R.drawable.ic_stat_statuscraft))
            .setIntent(intent)
            .build()
    }
}

object StatusCraftAutomationEngine {
    private val mainHandler = Handler(Looper.getMainLooper())

    fun execute(
        context: Context,
        command: AutomationCommand,
        source: String = "automation",
        bypassMasterToggle: Boolean = false
    ): AutomationExecutionResult {
        val appCtx = context.applicationContext
        if (!bypassMasterToggle && !ConfigStore.isAutomationEnabled(appCtx)) {
            return AutomationExecutionResult(false, "External automation is disabled in StatusCraft")
        }

        val result = when (command) {
            is AutomationCommand.SetOverlay -> handleSetOverlay(appCtx, command)
            is AutomationCommand.ApplyPreset -> handleApplyPreset(appCtx, command)
            is AutomationCommand.SetAccent -> handleSetAccent(appCtx, command)
            is AutomationCommand.ToggleModule -> handleToggleModule(appCtx, command)
            is AutomationCommand.RotateBanner -> handleRotateBanner(appCtx, command)
            is AutomationCommand.ShowLivePill -> {
                CustomAutomationPillStore.showPill(appCtx, command)
                AutomationExecutionResult(true, "Live Pill: ${command.text}")
            }
            is AutomationCommand.DismissLivePill -> {
                CustomAutomationPillStore.dismissPill(command.id)
                AutomationExecutionResult(true, "Custom Live Pill dismissed")
            }
            is AutomationCommand.SetModeBadge -> handleSetModeBadge(appCtx, command)
        }

        ConfigStore.recordLastAutomationEvent(appCtx, "${result.summary} ($source)")
        if (ConfigStore.isAutomationToastEnabled(appCtx)) {
            mainHandler.post {
                try {
                    Toast.makeText(appCtx, "StatusCraft: ${result.summary}", Toast.LENGTH_SHORT).show()
                } catch (_: Throwable) {
                }
            }
        }
        return result
    }

    private fun handleSetOverlay(context: Context, cmd: AutomationCommand.SetOverlay): AutomationExecutionResult {
        val targetOn = when (cmd.state) {
            "on" -> true
            "off" -> false
            else -> !StatusBarOverlayService.isRunning
        }
        return if (targetOn) {
            if (!Settings.canDrawOverlays(context)) {
                AutomationExecutionResult(false, "Overlay permission needed to start StatusCraft")
            } else {
                ConfigStore.setOverlayDesired(context, true)
                try {
                    context.startForegroundService(Intent(context, StatusBarOverlayService::class.java))
                    requestTileRefresh(context)
                    AutomationExecutionResult(true, "Overlay turned ON")
                } catch (_: Throwable) {
                    AutomationExecutionResult(false, "Could not start StatusCraft service")
                }
            }
        } else {
            ConfigStore.setOverlayDesired(context, false)
            try {
                context.stopService(Intent(context, StatusBarOverlayService::class.java))
                requestTileRefresh(context)
                AutomationExecutionResult(true, "Overlay turned OFF")
            } catch (_: Throwable) {
                AutomationExecutionResult(false, "Could not stop StatusCraft service")
            }
        }
    }

    private fun handleApplyPreset(context: Context, cmd: AutomationCommand.ApplyPreset): AutomationExecutionResult {
        val current = ConfigStore.load(context)
        val keepCal = cmd.keepCalibration ?: ConfigStore.isAutomationKeepCalibration(context)
        val q = cmd.query.trim()

        val userPresets = ConfigStore.loadUserPresets(context)
        val matchedUser = userPresets.firstOrNull { it.id.equals(q, ignoreCase = true) }
            ?: userPresets.firstOrNull { it.name.equals(q, ignoreCase = true) }
            ?: userPresets.firstOrNull { it.name.contains(q, ignoreCase = true) }

        val targetPair: Pair<StatusBarConfig, String>? = if (matchedUser != null) {
            try {
                val parsed = ConfigStore.fromJson(matchedUser.configJson)
                (if (keepCal) preserveCalibration(parsed, current) else parsed) to matchedUser.name
            } catch (_: Throwable) {
                null
            }
        } else {
            val matchedBuiltin = BUILTIN_PRESETS.firstOrNull { it.id.equals(q, ignoreCase = true) }
                ?: BUILTIN_PRESETS.firstOrNull { it.name.equals(q, ignoreCase = true) }
                ?: BUILTIN_PRESETS.firstOrNull { it.name.contains(q, ignoreCase = true) }
            if (matchedBuiltin != null) {
                val applied = matchedBuiltin.apply(current)
                (if (keepCal) preserveCalibration(applied, current) else applied) to matchedBuiltin.name
            } else {
                null
            }
        }

        if (targetPair == null) {
            return AutomationExecutionResult(false, "Preset \"$q\" not found")
        }
        ConfigStore.save(context, targetPair.first)
        return AutomationExecutionResult(true, "Applied preset \"${targetPair.second}\"")
    }

    private fun handleSetAccent(context: Context, cmd: AutomationCommand.SetAccent): AutomationExecutionResult {
        val current = ConfigStore.load(context)
        val isAdaptive = cmd.color.equals("adaptive", ignoreCase = true) ||
            cmd.color.equals("auto", ignoreCase = true)
        var next = if (isAdaptive) {
            current.copy(colorMode = "adaptive")
        } else {
            val safeHex = AutomationCommandParser.sanitizeHexColor(cmd.color)
                ?: return AutomationExecutionResult(false, "Invalid hex color: ${cmd.color}")
            current.copy(colorMode = "custom", customTintColor = safeHex)
        }
        if (cmd.neonGlow != null || cmd.neonGlowColor != null) {
            next = next.copy(
                batteryNeonGlow = next.batteryNeonGlow.copy(
                    enabled = cmd.neonGlow ?: next.batteryNeonGlow.enabled,
                    colorMode = if (cmd.neonGlowColor != null) "custom" else next.batteryNeonGlow.colorMode,
                    customColor = cmd.neonGlowColor ?: next.batteryNeonGlow.customColor
                )
            )
        }
        ConfigStore.save(context, next)
        val label = if (isAdaptive) "Adaptive tint" else "Accent ${next.customTintColor}"
        return AutomationExecutionResult(true, label)
    }

    private fun handleToggleModule(context: Context, cmd: AutomationCommand.ToggleModule): AutomationExecutionResult {
        val current = ConfigStore.load(context)
        val mod = cmd.module.trim().lowercase(Locale.US)
        val (next, desc) = when (mod) {
            "dual_bar", "dual" -> {
                val en = cmd.enabled ?: !current.dualStatusBar.enabled
                current.copy(dualStatusBar = current.dualStatusBar.copy(enabled = en)) to
                    "Dual Status Bar ${if (en) "ON" else "OFF"}"
            }
            "top_battery_bar", "battery_bar" -> {
                val en = cmd.enabled ?: !current.topBatteryBar.enabled
                current.copy(topBatteryBar = current.topBatteryBar.copy(enabled = en)) to
                    "Top Battery Bar ${if (en) "ON" else "OFF"}"
            }
            "qs_banner", "banner" -> {
                val en = cmd.enabled ?: !current.quickSettings.headerBanner.enabled
                current.copy(
                    quickSettings = current.quickSettings.copy(
                        headerBanner = current.quickSettings.headerBanner.copy(enabled = en)
                    )
                ) to "QS Header Banner ${if (en) "ON" else "OFF"}"
            }
            "weather", "weather_badge" -> {
                val en = cmd.enabled ?: !current.weatherBadge.enabled
                current.copy(weatherBadge = current.weatherBadge.copy(enabled = en)) to
                    "Weather Badge ${if (en) "ON" else "OFF"}"
            }
            "backdrop", "status_bar_backdrop" -> {
                val en = cmd.enabled ?: !current.statusBarBackdrop.enabled
                current.copy(statusBarBackdrop = current.statusBarBackdrop.copy(enabled = en)) to
                    "Status Bar Backdrop ${if (en) "ON" else "OFF"}"
            }
            "custom_logo", "logo", "mode_badge" -> {
                val en = cmd.enabled ?: !current.customLogo.enabled
                current.copy(customLogo = current.customLogo.copy(enabled = en)) to
                    "Custom Logo ${if (en) "ON" else "OFF"}"
            }
            "hide_notifications", "hide_notifs" -> {
                val en = cmd.enabled ?: !current.dualStatusBar.hideAllNotificationIcons
                current.copy(dualStatusBar = current.dualStatusBar.copy(hideAllNotificationIcons = en)) to
                    "Hide All Notifications ${if (en) "ON" else "OFF"}"
            }
            "live_pill", "pill" -> {
                val en = cmd.enabled ?: !current.dualStatusBar.showLiveNotificationPill
                current.copy(
                    dualStatusBar = current.dualStatusBar.copy(
                        showLiveNotificationPill = en,
                        singleRowLivePill = if (!current.dualStatusBar.enabled) en else current.dualStatusBar.singleRowLivePill
                    )
                ) to "Live Pill ${if (en) "ON" else "OFF"}"
            }
            "quick_tap", "quicktap" -> {
                val en = cmd.enabled ?: !current.quickTapActions.enabled
                current.copy(quickTapActions = current.quickTapActions.copy(enabled = en)) to
                    "Quick Tap Actions ${if (en) "ON" else "OFF"}"
            }
            else -> return AutomationExecutionResult(false, "Unknown module: $mod")
        }
        ConfigStore.save(context, next)
        return AutomationExecutionResult(true, desc)
    }

    private fun handleRotateBanner(context: Context, cmd: AutomationCommand.RotateBanner): AutomationExecutionResult {
        val current = ConfigStore.load(context)
        val hb = current.quickSettings.headerBanner
        val chosen = if (cmd.bannerId.isNotBlank()) {
            BuiltInQsHeaderBanners.items.firstOrNull { it.id.equals(cmd.bannerId, ignoreCase = true) }
                ?: BuiltInQsHeaderBanners.pickNextBanner(
                    category = cmd.category.ifBlank { hb.autoRotateCategory },
                    currentLocalFilePath = hb.localFilePath,
                    shuffle = true
                )
        } else {
            BuiltInQsHeaderBanners.pickNextBanner(
                category = cmd.category.ifBlank { hb.autoRotateCategory },
                currentLocalFilePath = hb.localFilePath,
                shuffle = hb.autoRotateShuffle
            )
        }
        val next = current.copy(
            quickSettings = current.quickSettings.copy(
                headerBanner = hb.copy(
                    enabled = true,
                    source = "image",
                    localFilePath = chosen.builtInUri,
                    imageName = chosen.title,
                    cropMode = chosen.recommendedCropMode
                )
            )
        )
        ConfigStore.setLastBannerRotationMs(context, System.currentTimeMillis())
        ConfigStore.save(context, next)
        return AutomationExecutionResult(true, "QS Banner: ${chosen.title}")
    }

    private fun handleSetModeBadge(context: Context, cmd: AutomationCommand.SetModeBadge): AutomationExecutionResult {
        val current = ConfigStore.load(context)
        val logo = current.customLogo
        val turnOff = cmd.enabled == false || (cmd.text.isBlank() && cmd.logoId.isBlank() && cmd.enabled != true)
        val nextLogo = if (turnOff) {
            logo.copy(
                enabled = false,
                customBadgeText = "",
                logoId = if (logo.logoId == "mode_text") "batman" else logo.logoId
            )
        } else {
            val safeColor = AutomationCommandParser.sanitizeHexColor(cmd.colorHex)
            val useText = cmd.text.isNotBlank()
            logo.copy(
                enabled = true,
                logoId = when {
                    useText -> "mode_text"
                    cmd.logoId.isNotBlank() -> cmd.logoId
                    else -> logo.logoId
                },
                customBadgeText = if (useText) cmd.text.take(18) else "",
                colorMode = if (safeColor != null) "custom" else logo.colorMode,
                customColor = safeColor ?: logo.customColor
            )
        }
        ConfigStore.save(context, current.copy(customLogo = nextLogo))
        val msg = if (turnOff) "Mode Badge cleared" else "Mode Badge: ${nextLogo.customBadgeText.ifBlank { nextLogo.logoId }}"
        return AutomationExecutionResult(true, msg)
    }

    private fun preserveCalibration(target: StatusBarConfig, current: StatusBarConfig): StatusBarConfig {
        val curQs = current.quickSettings
        val curHb = curQs.headerBanner
        val impQs = target.quickSettings
        val impHb = impQs.headerBanner
        return target.copy(
            overlayOffsetX = current.overlayOffsetX,
            overlayOffsetY = current.overlayOffsetY,
            clockOverlayOffsetY = current.clockOverlayOffsetY,
            dualStatusBar = target.dualStatusBar.copy(
                clockOffsetX = current.dualStatusBar.clockOffsetX,
                clockOffsetY = current.dualStatusBar.clockOffsetY,
                clockCenterOffsetX = current.dualStatusBar.clockCenterOffsetX,
                singleRowNotifOffsetX = current.dualStatusBar.singleRowNotifOffsetX,
                singleRowNotifOffsetY = current.dualStatusBar.singleRowNotifOffsetY,
                ignoredNotificationPackages = current.dualStatusBar.ignoredNotificationPackages
            ),
            dynamicIsland = target.dynamicIsland.copy(
                offsetYDp = current.dynamicIsland.offsetYDp,
                mutedPackages = current.dynamicIsland.mutedPackages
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
                locationMode = current.weatherBadge.locationMode,
                manualCity = current.weatherBadge.manualCity,
                latitude = current.weatherBadge.latitude,
                longitude = current.weatherBadge.longitude,
                resolvedLocationName = current.weatherBadge.resolvedLocationName,
                unit = current.weatherBadge.unit
            ),
            overlayBehavior = target.overlayBehavior.copy(
                excludedAppPackages = current.overlayBehavior.excludedAppPackages,
                perAppContrastOverrides = current.overlayBehavior.perAppContrastOverrides
            ),
            quickTapActions = current.quickTapActions
        )
    }

    private fun requestTileRefresh(context: Context) {
        try {
            TileService.requestListeningState(
                context,
                ComponentName(context, StatusCraftTileService::class.java)
            )
        } catch (_: Throwable) {
        }
    }
}
