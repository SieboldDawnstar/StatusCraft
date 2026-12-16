package dev.statuscraft.oneui9.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.Parcel
import dev.statuscraft.oneui9.BuildConfig
import dev.statuscraft.oneui9.model.StatusBarConfig
import rikka.shizuku.Shizuku
import java.util.concurrent.Executors

class ShizukuBridge(context: Context) {
    private val appContext = context.applicationContext
    private val prefs by lazy {
        appContext.getSharedPreferences("statuscraft_oneui9_prefs", Context.MODE_PRIVATE)
    }

    private fun sanitizePackageName(raw: String): String {
        val trimmed = raw.trim()
        require(Regex("^[A-Za-z][A-Za-z0-9_.]*$").matches(trimmed)) { "Invalid package name" }
        return trimmed
    }

    private fun sanitizeBlacklist(raw: String): String {
        return raw.split(",")
            .map { it.trim().lowercase() }
            .filter { Regex("^[a-z0-9_]{1,40}$").matches(it) }
            .distinct()
            .joinToString(",")
    }

    private fun getSavedBatteryPercentPref(): Int =
        prefs.getInt("saved_stock_battery_percent_pref", -1)

    private fun setSavedBatteryPercentPref(value: Int) {
        prefs.edit().putInt("saved_stock_battery_percent_pref", value).apply()
    }

    private fun getSavedAospBatteryPercentPref(): Int =
        prefs.getInt("saved_aosp_battery_percent_pref", -1)

    private fun setSavedAospBatteryPercentPref(value: Int) {
        prefs.edit().putInt("saved_aosp_battery_percent_pref", value).apply()
    }

    private fun appendBatteryPercentShell(
        sb: StringBuilder,
        hideStockBatteryPercent: Boolean,
        includePixelKey: Boolean = false
    ): Pair<Int, Int> {
        val saved = getSavedBatteryPercentPref()
        val samsungMode = if (hideStockBatteryPercent) {
            if (saved < 0) {
                sb.append("SC_READ_BAT_PCT:display_battery_percentage; ")
                sb.append("settings put system display_battery_percentage 0 2>/dev/null || true; ")
                1
            } else {
                sb.append("settings put system display_battery_percentage 0 2>/dev/null || true; ")
                2
            }
        } else if (saved >= 0) {
            sb.append("settings put system display_battery_percentage $saved 2>/dev/null || true; ")
            3
        } else {
            0
        }

        val savedAosp = getSavedAospBatteryPercentPref()
        val aospMode = if (includePixelKey && hideStockBatteryPercent) {
            if (savedAosp < 0) {
                sb.append("SC_READ_BAT_PCT:status_bar_show_battery_percent; ")
                sb.append("settings put system status_bar_show_battery_percent 0 2>/dev/null || true; ")
                1
            } else {
                sb.append("settings put system status_bar_show_battery_percent 0 2>/dev/null || true; ")
                2
            }
        } else if (savedAosp >= 0) {
            sb.append("settings put system status_bar_show_battery_percent $savedAosp 2>/dev/null || true; ")
            3
        } else {
            0
        }
        return samsungMode to aospMode
    }

    private fun handleBatteryPercentResult(modes: Pair<Int, Int>, res: Result<String>) {
        if (res.isFailure) return
        val out = res.getOrNull().orEmpty()
        when (modes.first) {
            1 -> {
                val line = out.lineSequence().firstOrNull { it.trim().startsWith("PREV_BAT_PCT:") }
                val raw = line?.substringAfter("PREV_BAT_PCT:")?.trim().orEmpty()
                val parsed = when (raw) {
                    "0" -> 0
                    "1" -> 1
                    else -> 1
                }
                setSavedBatteryPercentPref(parsed)
            }
            3 -> {
                setSavedBatteryPercentPref(-1)
            }
        }
        when (modes.second) {
            1 -> {
                val line = out.lineSequence().firstOrNull { it.trim().startsWith("PREV_AOSP_BAT_PCT:") }
                val raw = line?.substringAfter("PREV_AOSP_BAT_PCT:")?.trim().orEmpty()
                val parsed = when (raw) {
                    "0" -> 0
                    "1" -> 1
                    else -> 1
                }
                setSavedAospBatteryPercentPref(parsed)
            }
            3 -> {
                setSavedAospBatteryPercentPref(-1)
            }
        }
    }

    private data class QueuedCommand(
        val command: String,
        val onResult: (Result<String>) -> Unit
    )

    private val queueLock = Any()
    private val pendingQueue = ArrayDeque<QueuedCommand>()
    private val workerExecutor = Executors.newSingleThreadExecutor()
    @Volatile
    private var serviceBinder: IBinder? = null
    @Volatile
    private var isBinding: Boolean = false

    private val serviceArgs = Shizuku.UserServiceArgs(
        ComponentName(appContext.packageName, ShellUserService::class.java.name)
    )
        .daemon(false)
        .processNameSuffix("shizuku_shell")
        .tag("StatusCraftShell")
        .version(2)
        .debuggable(BuildConfig.DEBUG)

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val queued = mutableListOf<QueuedCommand>()
            synchronized(queueLock) {
                isBinding = false
                if (service == null || !service.pingBinder()) {
                    serviceBinder = null
                    queued.addAll(pendingQueue)
                    pendingQueue.clear()
                } else {
                    serviceBinder = service
                    queued.addAll(pendingQueue)
                    pendingQueue.clear()
                }
            }
            val activeBinder = serviceBinder
            if (activeBinder == null) {
                val err = Result.failure<String>(IllegalStateException("Invalid Shizuku binder"))
                queued.forEach { it.onResult(err) }
                return
            }
            queued.forEach { item ->
                executeOnBoundService(item.command, item.onResult)
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            synchronized(queueLock) {
                serviceBinder = null
                isBinding = false
            }
        }
    }

    fun isShizukuAvailable(): Boolean = try {
        Shizuku.pingBinder()
    } catch (_: Throwable) {
        false
    }

    fun hasShizukuPermission(): Boolean =
        isShizukuAvailable() &&
            !Shizuku.isPreV11() &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED

    fun requestPermission(requestCode: Int = 1001) {
        if (isShizukuAvailable() && !hasShizukuPermission()) {
            Shizuku.requestPermission(requestCode)
        }
    }

    fun runShellAsync(command: String, onResult: (Result<String>) -> Unit) {
        if (!hasShizukuPermission()) {
            onResult(Result.failure(IllegalStateException("Shizuku permission not granted")))
            return
        }
        var shouldExecuteNow = false
        var shouldBind = false
        synchronized(queueLock) {
            val binder = serviceBinder
            if (binder != null && binder.pingBinder()) {
                shouldExecuteNow = true
            } else {
                serviceBinder = null
                pendingQueue.addLast(QueuedCommand(command, onResult))
                if (!isBinding) {
                    isBinding = true
                    shouldBind = true
                }
            }
        }
        if (shouldExecuteNow) {
            executeOnBoundService(command, onResult)
            return
        }
        if (shouldBind) {
            try {
                Shizuku.bindUserService(serviceArgs, connection)
            } catch (t: Throwable) {
                val failed = mutableListOf<QueuedCommand>()
                synchronized(queueLock) {
                    isBinding = false
                    failed.addAll(pendingQueue)
                    pendingQueue.clear()
                }
                val err = Result.failure<String>(t)
                failed.forEach { it.onResult(err) }
            }
        }
    }

    private fun executeOnBoundService(command: String, onResult: (Result<String>) -> Unit) {
        workerExecutor.execute {
            val res = runCatching {
                val binder = serviceBinder ?: error("UserService unavailable")
                val data = Parcel.obtain()
                val reply = Parcel.obtain()
                try {
                    data.writeInterfaceToken(ShellUserService.DESCRIPTOR)
                    data.writeString(command)
                    binder.transact(ShellUserService.TRANSACTION_RUN_COMMAND, data, reply, 0)
                    reply.readException()
                    val raw = reply.readString() ?: error("Empty UserService response")
                    if (raw.startsWith("OK:")) {
                        raw.removePrefix("OK:").trim()
                    } else {
                        error(raw)
                    }
                } finally {
                    data.recycle()
                    reply.recycle()
                }
            }
            onResult(res)
        }
    }

    fun syncStatusBarDisableFlags(
        hideSystemIcons: Boolean,
        hideClock: Boolean,
        hideNotifications: Boolean,
        onResult: (Result<String>) -> Unit = {}
    ) {
        val flags = buildList {
            if (hideSystemIcons) add("system-icons")
            if (hideClock) add("clock")
            if (hideNotifications) add("notification-icons")
        }
        val arg = if (flags.isEmpty()) "none" else flags.joinToString(" ")
        runShellAsync("cmd statusbar send-disable-flag $arg", onResult)
    }

    fun hideSystemIconsAndroid17(
        hideClock: Boolean = false,
        hideNotifications: Boolean = false,
        onResult: (Result<String>) -> Unit
    ) {
        syncStatusBarDisableFlags(
            hideSystemIcons = true,
            hideClock = hideClock,
            hideNotifications = hideNotifications,
            onResult = onResult
        )
    }

    fun restoreSystemIconsAndroid17(onResult: (Result<String>) -> Unit) {
        runShellAsync("cmd statusbar send-disable-flag none", onResult)
    }

    fun hideReplacedStockIcons(
        packageName: String,
        blacklist: String,
        hideClock: Boolean = false,
        replaceStockNotifications: Boolean = false,
        hideStockBatteryPercent: Boolean = false,
        includePixelBatteryKey: Boolean = false,
        onResult: (Result<String>) -> Unit
    ) {
        val safePkg = sanitizePackageName(packageName)
        val safeBlacklist = sanitizeBlacklist(blacklist)
        val notifListenerSvc = "$safePkg/$safePkg.overlay.StatusCraftNotificationListener"
        val disableFlags = buildList {
            add("system-icons")
            if (hideClock) add("clock")
            if (replaceStockNotifications) add("notification-icons")
        }.joinToString(" ")
        var batModes = 0 to 0
        val cmd = buildString {
            append("pm grant $safePkg android.permission.WRITE_SECURE_SETTINGS 2>/dev/null || true; ")
            append("pm grant $safePkg android.permission.READ_PHONE_STATE 2>/dev/null || true; ")
            append("appops set $safePkg SYSTEM_ALERT_WINDOW allow 2>/dev/null || true; ")
            batModes = appendBatteryPercentShell(this, hideStockBatteryPercent, includePixelBatteryKey)
            if (safeBlacklist.isNotBlank()) {
                append("settings put secure icon_blacklist \"$safeBlacklist\"; ")
            } else {
                append("settings delete secure icon_blacklist; ")
            }
            if (replaceStockNotifications || hideClock) {
                append("cmd notification allow_listener $notifListenerSvc 2>/dev/null || true; ")
            }
            append("cmd statusbar send-disable-flag $disableFlags")
        }
        runShellAsync(cmd) { res ->
            handleBatteryPercentResult(batModes, res)
            onResult(res)
        }
    }

    fun applyOneUi9StatusBarBlacklist(
        packageName: String,
        blacklist: String,
        hideClock: Boolean = false,
        replaceStockNotifications: Boolean = false,
        hideStockBatteryPercent: Boolean = false,
        includePixelBatteryKey: Boolean = false,
        onResult: (Result<String>) -> Unit
    ) {
        val safePkg = sanitizePackageName(packageName)
        val safeBlacklist = sanitizeBlacklist(blacklist)
        val notifListenerSvc = "$safePkg/$safePkg.overlay.StatusCraftNotificationListener"
        var batModes = 0 to 0
        val cmd = buildString {
            append("pm grant $safePkg android.permission.WRITE_SECURE_SETTINGS 2>/dev/null || true; ")
            append("pm grant $safePkg android.permission.READ_PHONE_STATE 2>/dev/null || true; ")
            append("appops set $safePkg SYSTEM_ALERT_WINDOW allow 2>/dev/null || true; ")
            batModes = appendBatteryPercentShell(this, hideStockBatteryPercent, includePixelBatteryKey)
            if (safeBlacklist.isNotBlank()) {
                append("settings put secure icon_blacklist \"$safeBlacklist\"")
            } else {
                append("settings delete secure icon_blacklist")
            }
            if (replaceStockNotifications || hideClock) {
                append("; cmd notification allow_listener $notifListenerSvc 2>/dev/null || true")
                val disableFlags = buildList {
                    add("system-icons")
                    if (hideClock) add("clock")
                    if (replaceStockNotifications) add("notification-icons")
                }.joinToString(" ")
                append("; cmd statusbar send-disable-flag $disableFlags")
            }
        }
        runShellAsync(cmd) { res ->
            handleBatteryPercentResult(batModes, res)
            onResult(res)
        }
    }

    fun restoreStockStatusBar(onResult: (Result<String>) -> Unit) {
        var batModes = 0 to 0
        val cmd = buildString {
            batModes = appendBatteryPercentShell(this, hideStockBatteryPercent = false, includePixelKey = false)
            append("cmd statusbar send-disable-flag none; settings delete secure icon_blacklist")
        }
        runShellAsync(cmd) { res ->
            handleBatteryPercentResult(batModes, res)
            onResult(res)
        }
    }

    fun readCurrentIconBlacklist(onResult: (Result<List<String>>) -> Unit) {
        runShellAsync("settings get secure icon_blacklist 2>/dev/null || true") { res ->
            val mapped = res.map { raw ->
                val trimmed = raw.trim()
                if (trimmed.isEmpty() || trimmed.equals("null", ignoreCase = true)) {
                    emptyList()
                } else {
                    trimmed.split(",")
                        .map { it.trim().lowercase() }
                        .filter {
                            it.isNotEmpty() &&
                                it != "null" &&
                                it !in StatusBarConfig.PROTECTED_BLACKLIST_SLOTS
                        }
                        .distinct()
                }
            }
            onResult(mapped)
        }
    }

    fun enableQuickSettingsOverlayService(
        packageName: String,
        onResult: (Result<String>) -> Unit
    ) {
        val safePkg = sanitizePackageName(packageName)
        runShellAsync("SC_ACTION:ENABLE_QS_A11Y:$safePkg", onResult)
    }

    fun disableQuickSettingsOverlayService(
        packageName: String,
        onResult: (Result<String>) -> Unit
    ) {
        val safePkg = sanitizePackageName(packageName)
        runShellAsync("SC_ACTION:DISABLE_QS_A11Y:$safePkg", onResult)
    }

    fun dumpSystemUiHierarchy(onResult: (Result<String>) -> Unit) {
        runShellAsync("SC_ACTION:DUMP_SYSTEMUI_HIERARCHY", onResult)
    }

    fun release() {
        try {
            val binder = serviceBinder
            if (binder != null && binder.pingBinder()) {
                val data = Parcel.obtain()
                val reply = Parcel.obtain()
                try {
                    data.writeInterfaceToken(ShellUserService.DESCRIPTOR)
                    binder.transact(ShellUserService.TRANSACTION_DESTROY, data, reply, IBinder.FLAG_ONEWAY)
                } finally {
                    data.recycle()
                    reply.recycle()
                }
            }
        } catch (_: Throwable) {
        }
        try {
            Shizuku.unbindUserService(serviceArgs, connection, true)
        } catch (_: Throwable) {
        }
        synchronized(queueLock) {
            serviceBinder = null
            isBinding = false
            pendingQueue.clear()
        }
        try {
            workerExecutor.shutdownNow()
        } catch (_: Throwable) {
        }
    }
}
