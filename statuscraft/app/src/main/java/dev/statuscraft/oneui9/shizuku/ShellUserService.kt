package dev.statuscraft.oneui9.shizuku

import android.content.Context
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.Process
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicLong
import kotlin.system.exitProcess

class ShellUserService(private val context: Context?) : Binder() {
    constructor() : this(null)

    companion object {
        const val DESCRIPTOR = "dev.statuscraft.oneui9.shizuku.IShellUserService"
        const val TRANSACTION_RUN_COMMAND = IBinder.FIRST_CALL_TRANSACTION
        const val TRANSACTION_DESTROY = IBinder.FIRST_CALL_TRANSACTION + 1
        private const val SHIZUKU_DESTROY_TX_1 = 16777114
        private const val SHIZUKU_DESTROY_TX_2 = 16777115
        private const val MAX_COMMAND_LENGTH = 8192
        private const val MAX_OUTPUT_CHARS = 512 * 1024
        private const val MAX_DUMP_RESPONSE_CHARS = 256 * 1024
        private const val COMMAND_TIMEOUT_SECONDS = 15L
        private const val ALLOWED_PACKAGE = "dev.statuscraft.oneui9"
        private const val ACTION_ENABLE_QS_A11Y = "SC_ACTION:ENABLE_QS_A11Y:"
        private const val ACTION_DISABLE_QS_A11Y = "SC_ACTION:DISABLE_QS_A11Y:"
        private const val ACTION_DUMP_SYSTEMUI_HIERARCHY = "SC_ACTION:DUMP_SYSTEMUI_HIERARCHY"
        private val PKG_REGEX = Regex("^[A-Za-z][A-Za-z0-9_.]*$")
        private val OWNER_UID_REGEX = Regex(
            """^package:${Regex.escape(ALLOWED_PACKAGE)}\s+uid:(\d+)$""",
            RegexOption.MULTILINE
        )
        private val BLACKLIST_REGEX = Regex("^[a-z0-9_,]{1,1024}$")
        private val DISABLE_FLAGS_REGEX = Regex("^(none|(system-icons|clock|notification-icons)(\\s+(system-icons|clock|notification-icons)){0,2})$")
        private val ALLOWED_GRANT_PERMS = setOf(
            "android.permission.WRITE_SECURE_SETTINGS",
            "android.permission.READ_PHONE_STATE"
        )
        private val ALLOWED_APPOPS = setOf(
            "SYSTEM_ALERT_WINDOW",
            "ACCESS_RESTRICTED_SETTINGS"
        )
        private val ALLOWED_BATTERY_KEYS = setOf(
            "display_battery_percentage",
            "status_bar_show_battery_percent"
        )
    }

    @Volatile
    private var cachedOwnerUid: Int = -1
    private val commandLock = Any()
    private val dumpSeq = AtomicLong(0L)
    private val readerExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "StatusCraftShellReader").apply { isDaemon = true }
    }

    init {
        attachInterface(null, DESCRIPTOR)
    }

    private fun resolveOwnerUid(): Int {
        val fromCtx = context?.applicationInfo?.uid
        if (fromCtx != null && fromCtx > 0) return fromCtx
        val cached = cachedOwnerUid
        if (cached > 0) return cached
        val resolved = try {
            val res = execArgs(listOf("cmd", "package", "list", "packages", "-U", ALLOWED_PACKAGE))
            if (res.first == 0) {
                val match = OWNER_UID_REGEX.find(res.second)
                match?.groupValues?.getOrNull(1)?.toIntOrNull() ?: -1
            } else {
                -1
            }
        } catch (_: Throwable) {
            -1
        }
        if (resolved > 0) {
            cachedOwnerUid = resolved
        }
        return resolved
    }

    private fun isCallerAuthorized(): Boolean {
        val callingUid = Binder.getCallingUid()
        if (callingUid == Process.myUid() || callingUid == Process.ROOT_UID || callingUid == Process.SHELL_UID) {
            return true
        }
        val expectedUid = resolveOwnerUid()
        if (expectedUid <= 0) {
            return false
        }
        return callingUid == expectedUid
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        return when (code) {
            INTERFACE_TRANSACTION -> {
                reply?.writeString(DESCRIPTOR)
                true
            }
            TRANSACTION_RUN_COMMAND -> {
                data.enforceInterface(DESCRIPTOR)
                if (!isCallerAuthorized()) {
                    reply?.writeNoException()
                    reply?.writeString("ERR:-2:Unauthorized caller UID")
                    return true
                }
                val command = data.readString().orEmpty()
                val result = runCommand(command)
                reply?.writeNoException()
                reply?.writeString(result)
                true
            }
            TRANSACTION_DESTROY -> {
                data.enforceInterface(DESCRIPTOR)
                if (!isCallerAuthorized()) {
                    return false
                }
                reply?.writeNoException()
                scheduleProcessExit()
                true
            }
            SHIZUKU_DESTROY_TX_1, SHIZUKU_DESTROY_TX_2 -> {
                if (!isCallerAuthorized()) {
                    return false
                }
                reply?.writeNoException()
                scheduleProcessExit()
                true
            }
            else -> super.onTransact(code, data, reply, flags)
        }
    }

    private fun scheduleProcessExit() {
        try {
            readerExecutor.shutdownNow()
        } catch (_: Throwable) {
        }
        Thread {
            try {
                Thread.sleep(50)
            } catch (_: InterruptedException) {
            }
            exitProcess(0)
        }.start()
    }

    private fun runCommand(command: String): String {
        val trimmed = command.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_COMMAND_LENGTH) {
            return "ERR:-1:Invalid command length"
        }
        if (trimmed.contains('\n') || trimmed.contains('\r') || trimmed.contains('`')) {
            return "ERR:-4:Disallowed characters in command"
        }
        if (trimmed == ACTION_DUMP_SYSTEMUI_HIERARCHY) {
            return handleDumpSystemUiHierarchy()
        }
        if (trimmed.startsWith(ACTION_ENABLE_QS_A11Y)) {
            val pkg = trimmed.removePrefix(ACTION_ENABLE_QS_A11Y).trim()
            return handleToggleQuickSettingsAccessibility(pkg, enable = true)
        }
        if (trimmed.startsWith(ACTION_DISABLE_QS_A11Y)) {
            val pkg = trimmed.removePrefix(ACTION_DISABLE_QS_A11Y).trim()
            return handleToggleQuickSettingsAccessibility(pkg, enable = false)
        }

        // Parse and validate every semicolon-delimited statement strictly against StatusCraft's allowlist.
        val statements = trimmed.split(';').map { it.trim() }.filter { it.isNotEmpty() }
        if (statements.isEmpty() || statements.size > 16) {
            return "ERR:-4:Invalid command batch"
        }
        val out = StringBuilder()
        var lastExit = 0
        for (stmt in statements) {
            val execResult = executeAllowlistedStatement(stmt)
                ?: return "ERR:-4:Command not permitted"
            if (execResult.second.isNotEmpty()) {
                if (out.isNotEmpty() && !out.endsWith('\n')) out.append('\n')
                out.append(execResult.second.trimEnd())
            }
            lastExit = execResult.first
        }
        val output = out.toString()
        return if (lastExit == 0) {
            "OK:$output"
        } else {
            "ERR($lastExit):$output"
        }
    }

    private fun executeAllowlistedStatement(rawStmt: String): Pair<Int, String>? {
        val ignoreErrors = rawStmt.endsWith("2>/dev/null || true")
        val cleaned = rawStmt
            .removeSuffix("2>/dev/null || true")
            .removeSuffix("2>/dev/null")
            .trim()
        if (cleaned.isEmpty()) return 0 to ""

        // Capture-and-echo previous battery percentage setting safely without shell interpolation
        if (cleaned.startsWith("SC_READ_BAT_PCT:")) {
            val key = cleaned.removePrefix("SC_READ_BAT_PCT:").trim()
            if (key !in ALLOWED_BATTERY_KEYS) return null
            val res = execArgs(listOf("settings", "get", "system", key))
            val tag = if (key == "display_battery_percentage") "PREV_BAT_PCT" else "PREV_AOSP_BAT_PCT"
            return 0 to "$tag:${res.second.trim()}"
        }

        val tokens = tokenizeSimple(cleaned) ?: return null
        if (tokens.isEmpty()) return null

        val args: List<String>? = when (tokens[0]) {
            "cmd" -> when {
                tokens.size >= 4 && tokens[1] == "statusbar" && tokens[2] == "send-disable-flag" -> {
                    val flagsJoined = tokens.drop(3).joinToString(" ")
                    if (DISABLE_FLAGS_REGEX.matches(flagsJoined)) tokens else null
                }
                tokens.size == 4 && tokens[1] == "notification" && tokens[2] == "allow_listener" -> {
                    val expectedSvc = "$ALLOWED_PACKAGE/$ALLOWED_PACKAGE.overlay.StatusCraftNotificationListener"
                    if (tokens[3] == expectedSvc) tokens else null
                }
                else -> null
            }
            "settings" -> when {
                tokens.size == 4 && tokens[1] == "get" && tokens[2] == "secure" && tokens[3] == "icon_blacklist" ->
                    tokens
                tokens.size == 4 && tokens[1] == "delete" && tokens[2] == "secure" && tokens[3] == "icon_blacklist" ->
                    tokens
                tokens.size == 5 && tokens[1] == "put" && tokens[2] == "secure" && tokens[3] == "icon_blacklist" &&
                    BLACKLIST_REGEX.matches(tokens[4]) ->
                    tokens
                tokens.size == 4 && tokens[1] == "get" && tokens[2] == "system" && tokens[3] in ALLOWED_BATTERY_KEYS ->
                    tokens
                tokens.size == 5 && tokens[1] == "put" && tokens[2] == "system" && tokens[3] in ALLOWED_BATTERY_KEYS &&
                    (tokens[4] == "0" || tokens[4] == "1") ->
                    tokens
                else -> null
            }
            "pm" -> if (
                tokens.size == 4 &&
                tokens[1] == "grant" &&
                tokens[2] == ALLOWED_PACKAGE &&
                tokens[3] in ALLOWED_GRANT_PERMS
            ) tokens else null
            "appops" -> if (
                tokens.size == 5 &&
                tokens[1] == "set" &&
                tokens[2] == ALLOWED_PACKAGE &&
                tokens[3] in ALLOWED_APPOPS &&
                tokens[4] == "allow"
            ) tokens else null
            "dumpsys" -> if (
                tokens.size == 4 &&
                tokens[1] == "deviceidle" &&
                tokens[2] == "whitelist" &&
                tokens[3] == "+$ALLOWED_PACKAGE"
            ) tokens else null
            else -> null
        }

        if (args == null) return null
        val res = execArgs(args)
        return if (ignoreErrors) 0 to res.second else res
    }

    private fun tokenizeSimple(stmt: String): List<String>? {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        for (ch in stmt) {
            when {
                ch == '"' -> inQuotes = !inQuotes
                !inQuotes && (ch == '$' || ch == '|' || ch == '&' || ch == '>' || ch == '<' || ch == '(' || ch == ')') ->
                    return null
                ch.isWhitespace() && !inQuotes -> {
                    if (current.isNotEmpty()) {
                        result.add(current.toString())
                        current.setLength(0)
                    }
                }
                else -> current.append(ch)
            }
        }
        if (inQuotes) return null
        if (current.isNotEmpty()) result.add(current.toString())
        return result
    }

    private fun handleToggleQuickSettingsAccessibility(pkg: String, enable: Boolean): String = synchronized(commandLock) {
        if (pkg != ALLOWED_PACKAGE || !PKG_REGEX.matches(pkg)) {
            return "ERR:-4:Invalid package for accessibility toggle"
        }
        val svc = "$pkg/$pkg.overlay.QuickSettingsOverlayService"
        if (enable) {
            execArgs(listOf("appops", "set", pkg, "ACCESS_RESTRICTED_SETTINGS", "allow"))
            val cur = execArgs(listOf("settings", "get", "secure", "enabled_accessibility_services")).second.trim()
            val existing = if (cur.isEmpty() || cur.equals("null", ignoreCase = true)) {
                emptyList()
            } else {
                cur.split(':').map { it.trim() }.filter { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
            }
            val updated = if (svc in existing) existing else existing + svc
            val putRes = execArgs(listOf("settings", "put", "secure", "enabled_accessibility_services", updated.joinToString(":")))
            if (putRes.first != 0) return "ERR(${putRes.first}):${putRes.second}"
            val enRes = execArgs(listOf("settings", "put", "secure", "accessibility_enabled", "1"))
            return if (enRes.first == 0) "OK:" else "ERR(${enRes.first}):${enRes.second}"
        } else {
            val cur = execArgs(listOf("settings", "get", "secure", "enabled_accessibility_services")).second.trim()
            if (cur.isNotEmpty() && !cur.equals("null", ignoreCase = true)) {
                val remaining = cur.split(':')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() && !it.equals("null", ignoreCase = true) && it != svc }
                val res = if (remaining.isNotEmpty()) {
                    execArgs(listOf("settings", "put", "secure", "enabled_accessibility_services", remaining.joinToString(":")))
                } else {
                    execArgs(listOf("settings", "delete", "secure", "enabled_accessibility_services"))
                }
                if (res.first != 0) return "ERR(${res.first}):${res.second}"
            }
            return "OK:"
        }
    }

    private fun handleDumpSystemUiHierarchy(): String = synchronized(commandLock) {
        val tmpFile = java.io.File("/data/local/tmp/statuscraft_qs_dump_${Process.myPid()}_${dumpSeq.incrementAndGet()}.xml")
        try {
            var dumped = false
            for (attempt in 1..2) {
                tmpFile.delete()
                execArgs(listOf("uiautomator", "dump", tmpFile.absolutePath))
                if (tmpFile.isFile && tmpFile.length() > 0L) {
                    dumped = true
                    break
                }
                execArgs(listOf("uiautomator", "dump", "--compressed", tmpFile.absolutePath))
                if (tmpFile.isFile && tmpFile.length() > 0L) {
                    dumped = true
                    break
                }
                try {
                    Thread.sleep(250L)
                } catch (_: InterruptedException) {
                    break
                }
            }
            if (!dumped) {
                // Keep OK:SC_DUMP_ERR: prefix so QsCutoutAligner.parseSystemUiHierarchy shows its friendly diagnostic.
                return "OK:SC_DUMP_ERR:uiautomator could not capture hierarchy"
            }
            val rawXml = tmpFile.readText(Charsets.UTF_8)
            val matched = rawXml.split('>')
                .asSequence()
                .filter { it.contains("bounds=") && it.contains("com.android.systemui") }
                .take(450)
                .joinToString("\n")
                .let { if (it.length > MAX_DUMP_RESPONSE_CHARS) it.substring(0, MAX_DUMP_RESPONSE_CHARS) else it }
            return if (matched.isNotEmpty()) {
                "OK:$matched"
            } else {
                "OK:SC_NO_SYSTEMUI"
            }
        } catch (t: Throwable) {
            return "ERR:-1:${t.message ?: "Hierarchy dump failed"}"
        } finally {
            try {
                tmpFile.delete()
            } catch (_: Throwable) {
            }
        }
    }

    private fun execArgs(args: List<String>): Pair<Int, String> {
        var process: java.lang.Process? = null
        return try {
            val started = ProcessBuilder(args)
                .redirectErrorStream(true)
                .start()
            process = started
            try {
                started.outputStream.close()
            } catch (_: Throwable) {
            }
            val stdoutFuture = readerExecutor.submit<String> {
                val sb = StringBuilder()
                try {
                    BufferedReader(InputStreamReader(started.inputStream, Charsets.UTF_8)).use { reader ->
                        val buf = CharArray(4096)
                        while (true) {
                            val n = reader.read(buf)
                            if (n <= 0) break
                            val remaining = MAX_OUTPUT_CHARS - sb.length
                            if (remaining > 0) {
                                sb.append(buf, 0, minOf(n, remaining))
                            }
                        }
                    }
                } catch (_: Throwable) {
                }
                sb.toString()
            }
            val finished = started.waitFor(COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            if (!finished) {
                started.destroyForcibly()
                try {
                    started.inputStream.close()
                } catch (_: Throwable) {
                }
                stdoutFuture.cancel(true)
                return -3 to "Command timed out"
            }
            val output = try {
                stdoutFuture.get(1000L, TimeUnit.MILLISECONDS)
            } catch (_: TimeoutException) {
                try {
                    started.inputStream.close()
                } catch (_: Throwable) {
                }
                stdoutFuture.cancel(true)
                ""
            } catch (_: Throwable) {
                ""
            }
            started.exitValue() to output
        } catch (t: Throwable) {
            process?.destroyForcibly()
            -1 to (t.message ?: "Unknown shell error")
        }
    }
}
