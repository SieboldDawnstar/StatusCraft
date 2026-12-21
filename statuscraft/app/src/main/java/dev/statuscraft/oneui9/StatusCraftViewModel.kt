package dev.statuscraft.oneui9

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.AndroidViewModel
import dev.statuscraft.oneui9.automation.AutomationShortcutManager
import dev.statuscraft.oneui9.model.AutoSwitchPresetConfig
import dev.statuscraft.oneui9.model.ConfigStore
import dev.statuscraft.oneui9.model.ParsedConfigImport
import dev.statuscraft.oneui9.model.StatusBarConfig
import dev.statuscraft.oneui9.model.UserSavedPreset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

class StatusCraftViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext: Context = application.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "StatusCraft-UI-IO").apply { isDaemon = true }
    }

    @Volatile
    private var configSaveGeneration: Long = 0L
    @Volatile
    private var pendingSaveConfig: StatusBarConfig? = null
    private var pendingSaveRunnable: Runnable? = null

    private val _config = MutableStateFlow(ConfigStore.load(appContext))
    val config: StateFlow<StatusBarConfig> = _config.asStateFlow()

    private val _userPresets = MutableStateFlow<List<UserSavedPreset>>(emptyList())
    val userPresets: StateFlow<List<UserSavedPreset>> = _userPresets.asStateFlow()

    private val _autoSwitchConfig = MutableStateFlow(AutoSwitchPresetConfig())
    val autoSwitchConfig: StateFlow<AutoSwitchPresetConfig> = _autoSwitchConfig.asStateFlow()

    private val _autoSwitchLastName = MutableStateFlow("")
    val autoSwitchLastName: StateFlow<String> = _autoSwitchLastName.asStateFlow()

    private val _autoSwitchLastMs = MutableStateFlow(0L)
    val autoSwitchLastMs: StateFlow<Long> = _autoSwitchLastMs.asStateFlow()

    private val _setupChecklistDismissed = MutableStateFlow(false)
    val setupChecklistDismissed: StateFlow<Boolean> = _setupChecklistDismissed.asStateFlow()

    private val _statusMessage = MutableStateFlow("Ready to customize & apply status bar icons")
    val statusMessage: StateFlow<String> = _statusMessage.asStateFlow()

    private val _shadeFeedbackMessage = MutableStateFlow<String?>(null)
    val shadeFeedbackMessage: StateFlow<String?> = _shadeFeedbackMessage.asStateFlow()

    private val _shadeFeedbackSuccess = MutableStateFlow(true)
    val shadeFeedbackSuccess: StateFlow<Boolean> = _shadeFeedbackSuccess.asStateFlow()

    private val _shadeFeedbackNonce = MutableStateFlow(0)
    val shadeFeedbackNonce: StateFlow<Int> = _shadeFeedbackNonce.asStateFlow()

    private val _pendingImportPreview = MutableStateFlow<ParsedConfigImport?>(null)
    val pendingImportPreview: StateFlow<ParsedConfigImport?> = _pendingImportPreview.asStateFlow()

    private val _preImportBackupConfig = MutableStateFlow<StatusBarConfig?>(null)
    val preImportBackupConfig: StateFlow<StatusBarConfig?> = _preImportBackupConfig.asStateFlow()

    private val _pendingSaveBundleJson = MutableStateFlow<String?>(null)
    val pendingSaveBundleJson: StateFlow<String?> = _pendingSaveBundleJson.asStateFlow()

    private val _pendingSvgSlot = MutableStateFlow<String?>(null)
    val pendingSvgSlot: StateFlow<String?> = _pendingSvgSlot.asStateFlow()

    private val _incomingImportPayload = MutableStateFlow<String?>(null)
    val incomingImportPayload: StateFlow<String?> = _incomingImportPayload.asStateFlow()

    private val prefs: SharedPreferences =
        appContext.getSharedPreferences("statuscraft_oneui9_prefs", Context.MODE_PRIVATE)

    private val spListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            ConfigStore.KEY_AUTO_SWITCH_PRESET_JSON -> runIo {
                val latestRule = ConfigStore.loadAutoSwitchConfig(appContext)
                postMain { _autoSwitchConfig.value = latestRule }
            }
            ConfigStore.KEY_AUTO_SWITCH_LAST_APPLIED_MS -> runIo {
                val lastName = ConfigStore.getLastAutoSwitchName(appContext)
                val lastMs = ConfigStore.getLastAutoSwitchAppliedMs(appContext)
                val stored = if (pendingSaveConfig == null) ConfigStore.load(appContext) else null
                postMain {
                    _autoSwitchLastName.value = lastName
                    _autoSwitchLastMs.value = lastMs
                    if (stored != null && pendingSaveConfig == null) {
                        _config.value = stored
                    }
                }
            }
            ConfigStore.KEY_AUTOMATION_LAST_EVENT_MS -> runIo {
                val stored = if (pendingSaveConfig == null) ConfigStore.load(appContext) else null
                postMain {
                    if (stored != null && pendingSaveConfig == null) {
                        _config.value = stored
                    }
                }
            }
            ConfigStore.KEY_CONFIG_JSON -> {
                if (pendingSaveConfig == null) {
                    runIo {
                        if (pendingSaveConfig != null) return@runIo
                        val stored = ConfigStore.load(appContext)
                        postMain {
                            if (pendingSaveConfig != null) return@postMain
                            val current = _config.value
                            val storedHb = stored.quickSettings.headerBanner
                            val curHb = current.quickSettings.headerBanner
                            if (storedHb.localFilePath != curHb.localFilePath ||
                                storedHb.imageName != curHb.imageName
                            ) {
                                _config.value = current.copy(
                                    quickSettings = current.quickSettings.copy(
                                        headerBanner = curHb.copy(
                                            localFilePath = storedHb.localFilePath,
                                            imageName = storedHb.imageName,
                                            cropMode = storedHb.cropMode
                                        )
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(spListener)
        runIo {
            val loadedPresets = ConfigStore.loadUserPresets(appContext)
            val loadedRule = ConfigStore.loadAutoSwitchConfig(appContext)
            val loadedLastName = ConfigStore.getLastAutoSwitchName(appContext)
            val loadedLastMs = ConfigStore.getLastAutoSwitchAppliedMs(appContext)
            val dismissed = ConfigStore.isSetupChecklistDismissed(appContext)
            postMain {
                _userPresets.value = loadedPresets
                _autoSwitchConfig.value = loadedRule
                _autoSwitchLastName.value = loadedLastName
                _autoSwitchLastMs.value = loadedLastMs
                _setupChecklistDismissed.value = dismissed
            }
        }
    }

    fun runIo(block: () -> Unit) {
        try {
            ioExecutor.execute(block)
        } catch (_: RejectedExecutionException) {
            // ViewModel cleared while shutting down.
        }
    }

    fun postMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    fun updateConfig(next: StatusBarConfig) {
        _config.value = next
    }

    fun scheduleConfigSave(next: StatusBarConfig) {
        _config.value = next
        val gen = ++configSaveGeneration
        pendingSaveConfig = next
        pendingSaveRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = Runnable {
            val toSave = pendingSaveConfig ?: return@Runnable
            pendingSaveConfig = null
            pendingSaveRunnable = null
            runIo {
                if (configSaveGeneration == gen) {
                    runCatching { ConfigStore.save(appContext, toSave) }
                }
            }
        }
        pendingSaveRunnable = r
        mainHandler.postDelayed(r, 220L)
    }

    fun saveConfigAsync(next: StatusBarConfig) {
        val gen = ++configSaveGeneration
        pendingSaveRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingSaveRunnable = null
        pendingSaveConfig = null
        _config.value = next
        runIo {
            if (configSaveGeneration == gen) {
                runCatching { ConfigStore.save(appContext, next) }
            }
        }
    }

    fun flushPendingConfigSave() {
        pendingSaveRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingSaveRunnable = null
        val toSave = pendingSaveConfig ?: return
        pendingSaveConfig = null
        val gen = configSaveGeneration
        runIo {
            if (configSaveGeneration == gen) {
                runCatching { ConfigStore.save(appContext, toSave) }
            }
        }
    }

    fun setStatusMessage(msg: String) {
        _statusMessage.value = msg
    }

    fun emitShadeFeedback(msg: String, ok: Boolean) {
        _statusMessage.value = msg
        _shadeFeedbackMessage.value = msg
        _shadeFeedbackSuccess.value = ok
        _shadeFeedbackNonce.value += 1
    }

    fun dismissShadeFeedback() {
        _shadeFeedbackMessage.value = null
    }

    fun setPendingImportPreview(preview: ParsedConfigImport?) {
        _pendingImportPreview.value = preview
    }

    fun setPreImportBackupConfig(cfg: StatusBarConfig?) {
        _preImportBackupConfig.value = cfg
    }

    fun setPendingSaveBundleJson(json: String?) {
        _pendingSaveBundleJson.value = json
    }

    fun setPendingSvgSlot(slot: String?) {
        _pendingSvgSlot.value = slot
    }

    fun setIncomingImportPayload(payload: String?) {
        _incomingImportPayload.value = payload
    }

    fun setSetupChecklistDismissed(dismissed: Boolean) {
        _setupChecklistDismissed.value = dismissed
        runIo {
            runCatching { ConfigStore.setSetupChecklistDismissed(appContext, dismissed) }
        }
    }

    fun setUserPresets(presets: List<UserSavedPreset>) {
        _userPresets.value = presets
    }

    fun updateAutoSwitchLast(name: String, ms: Long) {
        _autoSwitchLastName.value = name
        _autoSwitchLastMs.value = ms
    }

    fun saveUserPreset(name: String, cfg: StatusBarConfig, onDone: (String) -> Unit) {
        val displayName = name.trim().ifBlank { "My Preset" }
        runIo {
            val updated = ConfigStore.saveUserPreset(appContext, name, cfg)
            runCatching { AutomationShortcutManager.syncDynamicShortcuts(appContext) }
            postMain {
                _userPresets.value = updated
                onDone(displayName)
            }
        }
    }

    fun deleteUserPreset(id: String, onDone: () -> Unit) {
        runIo {
            val updated = ConfigStore.deleteUserPreset(appContext, id)
            val rule = ConfigStore.loadAutoSwitchConfig(appContext)
            runCatching { AutomationShortcutManager.syncDynamicShortcuts(appContext) }
            postMain {
                _userPresets.value = updated
                _autoSwitchConfig.value = rule
                onDone()
            }
        }
    }

    fun updateAutoSwitchConfig(nextRule: AutoSwitchPresetConfig) {
        _autoSwitchConfig.value = nextRule
        if (!nextRule.enabled) {
            _autoSwitchLastName.value = ""
            _autoSwitchLastMs.value = 0L
        }
        runIo {
            runCatching { ConfigStore.saveAutoSwitchConfig(appContext, nextRule) }
        }
    }

    override fun onCleared() {
        try {
            prefs.unregisterOnSharedPreferenceChangeListener(spListener)
        } catch (_: Throwable) {
        }
        flushPendingConfigSave()
        mainHandler.removeCallbacksAndMessages(null)
        ioExecutor.shutdown()
        super.onCleared()
    }
}
