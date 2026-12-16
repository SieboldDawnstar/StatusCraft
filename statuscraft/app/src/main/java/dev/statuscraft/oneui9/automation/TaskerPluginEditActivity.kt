package dev.statuscraft.oneui9.automation

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.statuscraft.oneui9.model.BUILTIN_PRESETS
import dev.statuscraft.oneui9.model.ConfigStore

/**
 * Native Tasker / MacroDroid Plugin configuration screen (Locale EDIT_SETTING protocol).
 * Allows selecting any StatusCraft action visually inside Tasker or MacroDroid without typing intents.
 */
class TaskerPluginEditActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val existingCmd = AutomationCommandParser.parseBundle(
            intent?.getBundleExtra(StatusCraftAutomationContract.EXTRA_LOCALE_BUNDLE)
        )
        val userPresets = ConfigStore.loadUserPresets(this).map { it.name }
        val builtinNames = BUILTIN_PRESETS.map { it.name }

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                TaskerPluginEditorScreen(
                    initialCommand = existingCmd,
                    userPresetNames = userPresets,
                    builtinPresetNames = builtinNames,
                    onCancel = {
                        setResult(RESULT_CANCELED)
                        finish()
                    },
                    onSave = { command ->
                        val (bundle, blurb) = StatusCraftAutomationContract.toTaskerPluginBundle(command)
                        val resultIntent = Intent().apply {
                            putExtra(StatusCraftAutomationContract.EXTRA_LOCALE_BUNDLE, bundle)
                            putExtra(StatusCraftAutomationContract.EXTRA_LOCALE_BLURB, blurb)
                        }
                        setResult(RESULT_OK, resultIntent)
                        finish()
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun TaskerPluginEditorScreen(
    initialCommand: AutomationCommand?,
    userPresetNames: List<String>,
    builtinPresetNames: List<String>,
    onCancel: () -> Unit,
    onSave: (AutomationCommand) -> Unit
) {
    val actionTypes = listOf(
        "overlay_on" to "Turn App On",
        "overlay_off" to "Turn App Off",
        "overlay_toggle" to "Toggle On/Off",
        "preset" to "Apply Preset",
        "accent" to "Set Accent Color",
        "module" to "Toggle Module",
        "banner" to "Rotate QS Banner",
        "pill_show" to "Show Live Pill",
        "pill_dismiss" to "Dismiss Live Pill",
        "mode_badge" to "Mode Badge"
    )

    var selectedType by remember {
        mutableStateOf(
            when (initialCommand) {
                is AutomationCommand.SetOverlay -> when (initialCommand.state) {
                    "on" -> "overlay_on"
                    "off" -> "overlay_off"
                    else -> "overlay_toggle"
                }
                is AutomationCommand.ApplyPreset -> "preset"
                is AutomationCommand.SetAccent -> "accent"
                is AutomationCommand.ToggleModule -> "module"
                is AutomationCommand.RotateBanner -> "banner"
                is AutomationCommand.ShowLivePill -> "pill_show"
                is AutomationCommand.DismissLivePill -> "pill_dismiss"
                is AutomationCommand.SetModeBadge -> "mode_badge"
                null -> "preset"
            }
        )
    }

    var presetName by remember {
        mutableStateOf(
            (initialCommand as? AutomationCommand.ApplyPreset)?.query
                ?: userPresetNames.firstOrNull()
                ?: builtinPresetNames.firstOrNull()
                ?: "One UI 9 Clean"
        )
    }
    var keepCalibration by remember {
        mutableStateOf((initialCommand as? AutomationCommand.ApplyPreset)?.keepCalibration ?: true)
    }
    var accentColor by remember {
        mutableStateOf((initialCommand as? AutomationCommand.SetAccent)?.color ?: "#38BDF8")
    }
    var moduleId by remember {
        mutableStateOf((initialCommand as? AutomationCommand.ToggleModule)?.module ?: "dual_bar")
    }
    var moduleState by remember {
        mutableStateOf(
            when ((initialCommand as? AutomationCommand.ToggleModule)?.enabled) {
                true -> "on"
                false -> "off"
                null -> "toggle"
            }
        )
    }
    var bannerCategory by remember {
        mutableStateOf((initialCommand as? AutomationCommand.RotateBanner)?.category ?: "All")
    }
    var pillText by remember {
        mutableStateOf((initialCommand as? AutomationCommand.ShowLivePill)?.text ?: "Garage Open")
    }
    var pillSubText by remember {
        mutableStateOf((initialCommand as? AutomationCommand.ShowLivePill)?.subText ?: "")
    }
    var pillColor by remember {
        mutableStateOf((initialCommand as? AutomationCommand.ShowLivePill)?.colorHex ?: "#EF4444")
    }
    var pillIcon by remember {
        mutableStateOf((initialCommand as? AutomationCommand.ShowLivePill)?.icon ?: "home")
    }
    var pillDuration by remember {
        mutableStateOf(((initialCommand as? AutomationCommand.ShowLivePill)?.durationSec ?: 0).toString())
    }
    var pillTapTask by remember {
        mutableStateOf((initialCommand as? AutomationCommand.ShowLivePill)?.tapTask ?: "")
    }
    var modeBadgeText by remember {
        mutableStateOf((initialCommand as? AutomationCommand.SetModeBadge)?.text ?: "Driving")
    }
    var modeBadgeColor by remember {
        mutableStateOf((initialCommand as? AutomationCommand.SetModeBadge)?.colorHex?.ifBlank { "#38BDF8" } ?: "#38BDF8")
    }
    var clearModeBadge by remember {
        mutableStateOf((initialCommand as? AutomationCommand.SetModeBadge)?.enabled == false)
    }

    fun buildCurrentCommand(): AutomationCommand = when (selectedType) {
        "overlay_on" -> AutomationCommand.SetOverlay("on")
        "overlay_off" -> AutomationCommand.SetOverlay("off")
        "overlay_toggle" -> AutomationCommand.SetOverlay("toggle")
        "preset" -> AutomationCommand.ApplyPreset(presetName.trim().ifBlank { "One UI 9 Clean" }, keepCalibration)
        "accent" -> AutomationCommand.SetAccent(accentColor.trim().ifBlank { "adaptive" })
        "module" -> AutomationCommand.ToggleModule(
            module = moduleId,
            enabled = when (moduleState) {
                "on" -> true
                "off" -> false
                else -> null
            }
        )
        "banner" -> AutomationCommand.RotateBanner(category = if (bannerCategory == "All") "" else bannerCategory)
        "pill_show" -> AutomationCommand.ShowLivePill(
            text = pillText.trim().ifBlank { "StatusCraft" },
            subText = pillSubText.trim(),
            colorHex = AutomationCommandParser.sanitizeHexColor(pillColor) ?: "#2563EB",
            icon = pillIcon,
            durationSec = pillDuration.trim().toIntOrNull()?.coerceIn(0, 86400) ?: 0,
            tapTask = pillTapTask.trim()
        )
        "pill_dismiss" -> AutomationCommand.DismissLivePill()
        "mode_badge" -> if (clearModeBadge) {
            AutomationCommand.SetModeBadge(enabled = false)
        } else {
            AutomationCommand.SetModeBadge(
                text = modeBadgeText.trim().ifBlank { "Mode" },
                colorHex = AutomationCommandParser.sanitizeHexColor(modeBadgeColor).orEmpty(),
                enabled = true
            )
        }
        else -> AutomationCommand.SetOverlay("toggle")
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("StatusCraft Action Plugin", fontWeight = FontWeight.Bold) }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Choose Action", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                actionTypes.forEach { (id, label) ->
                    FilterChip(
                        selected = selectedType == id,
                        onClick = { selectedType = id },
                        label = { Text(label, fontSize = 12.sp) }
                    )
                }
            }

            HorizontalDivider()

            when (selectedType) {
                "preset" -> {
                    OutlinedTextField(
                        value = presetName,
                        onValueChange = { presetName = it },
                        label = { Text("Preset Name or ID") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (userPresetNames.isNotEmpty()) {
                        Text("Your Saved Presets", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            userPresetNames.forEach { name ->
                                FilterChip(
                                    selected = presetName.equals(name, ignoreCase = true),
                                    onClick = { presetName = name },
                                    label = { Text(name, fontSize = 11.5.sp) }
                                )
                            }
                        }
                    }
                    Text("Built-In Presets", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        builtinPresetNames.take(8).forEach { name ->
                            FilterChip(
                                selected = presetName.equals(name, ignoreCase = true),
                                onClick = { presetName = name },
                                label = { Text(name, fontSize = 11.5.sp) }
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Keep Device X/Y Calibration", fontSize = 13.sp)
                        Switch(checked = keepCalibration, onCheckedChange = { keepCalibration = it })
                    }
                }
                "accent" -> {
                    OutlinedTextField(
                        value = accentColor,
                        onValueChange = { accentColor = it },
                        label = { Text("Hex Color (#RRGGBB) or adaptive") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("adaptive", "#38BDF8", "#22C55E", "#F59E0B", "#EF4444", "#A855F7").forEach { c ->
                            FilterChip(
                                selected = accentColor.equals(c, ignoreCase = true),
                                onClick = { accentColor = c },
                                label = { Text(c, fontSize = 11.5.sp) }
                            )
                        }
                    }
                }
                "module" -> {
                    Text("Module", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        StatusCraftAutomationContract.VALID_MODULES.forEach { (id, label) ->
                            FilterChip(
                                selected = moduleId == id,
                                onClick = { moduleId = id },
                                label = { Text(label, fontSize = 11.5.sp) }
                            )
                        }
                    }
                    Text("State", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("on" to "Turn On", "off" to "Turn Off", "toggle" to "Toggle").forEach { (st, lbl) ->
                            FilterChip(
                                selected = moduleState == st,
                                onClick = { moduleState = st },
                                label = { Text(lbl, fontSize = 12.sp) }
                            )
                        }
                    }
                }
                "banner" -> {
                    Text("Banner Category", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("All", "Heroes", "Retro", "Cars", "Nature", "Space", "Abstract").forEach { cat ->
                            FilterChip(
                                selected = bannerCategory.equals(cat, ignoreCase = true),
                                onClick = { bannerCategory = cat },
                                label = { Text(cat, fontSize = 12.sp) }
                            )
                        }
                    }
                }
                "pill_show" -> {
                    OutlinedTextField(
                        value = pillText,
                        onValueChange = { pillText = it.take(48) },
                        label = { Text("Pill Text (supports Tasker %variables)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = pillSubText,
                        onValueChange = { pillSubText = it.take(80) },
                        label = { Text("Subtitle (shown when pill is tapped)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = pillColor,
                        onValueChange = { pillColor = it },
                        label = { Text("Pill Accent Color (#RRGGBB)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("Icon", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        StatusCraftAutomationContract.VALID_PILL_ICONS.forEach { (id, label) ->
                            FilterChip(
                                selected = pillIcon == id,
                                onClick = { pillIcon = id },
                                label = { Text(label.substringBefore(" /"), fontSize = 11.5.sp) }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = pillDuration,
                        onValueChange = { pillDuration = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Auto-Dismiss Seconds (0 = keep until dismissed)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = pillTapTask,
                        onValueChange = { pillTapTask = it.take(80) },
                        label = { Text("Optional Tasker Task to Run on Tap") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                "mode_badge" -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Clear Mode Badge", fontSize = 13.sp)
                        Switch(checked = clearModeBadge, onCheckedChange = { clearModeBadge = it })
                    }
                    if (!clearModeBadge) {
                        OutlinedTextField(
                            value = modeBadgeText,
                            onValueChange = { modeBadgeText = it.take(18) },
                            label = { Text("Mode Badge Text (e.g. Driving, Work, Gym)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = modeBadgeColor,
                            onValueChange = { modeBadgeColor = it },
                            label = { Text("Badge Color (#RRGGBB)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                else -> {
                    Text(
                        "This action runs silently in the background without opening StatusCraft Studio.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Cancel")
                }
                Button(
                    onClick = { onSave(buildCurrentCommand()) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Save Action")
                }
            }
        }
    }
}
