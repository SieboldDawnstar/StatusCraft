package dev.statuscraft.oneui9.model

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import android.util.LruCache
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

enum class StatusBarFontSlot {
    CLOCK,
    BATTERY,
    WEATHER,
    NETWORK_SPEED,
    LIVE_PILL,
    GENERAL
}

data class ImportedFontEntry(
    val id: String,
    val displayName: String,
    val filePath: String,
    val fileSizeBytes: Long,
    val addedAt: Long
)

/**
 * Manages imported .ttf / .otf status bar fonts, validates font headers,
 * persists the user's font library metadata, and provides thread-safe cached
 * Typeface resolution for StatusBarRenderer and live previews.
 */
object StatusBarFontManager {

    private const val PREFS_NAME = "statuscraft_oneui9_prefs"
    private const val KEY_FONT_LIBRARY_JSON = "status_bar_imported_fonts_json"
    private const val FONTS_DIR_NAME = "status_fonts"
    private const val MAX_FONT_BYTES = 8L * 1024L * 1024L
    private const val MAX_LIBRARY_SIZE = 24

    val BUILTIN_FAMILIES: List<Pair<String, String>> = listOf(
        "system" to "System Default",
        "sans_serif" to "Sans Serif",
        "condensed" to "Condensed",
        "monospace" to "Monospace",
        "serif" to "Serif"
    )

    @Volatile
    private var allowedFontsDirCanonicalPrefix: String? = null

    private val VALID_BUILTIN_IDS: Set<String> = BUILTIN_FAMILIES.map { it.first }.toSet()

    private val rawFileTypefaceCache = LruCache<String, Typeface>(32)
    private val weightedTypefaceCache = LruCache<String, Typeface>(64)

    private val condensedBuiltinTypeface: Typeface by lazy {
        Typeface.create("sans-serif-condensed", Typeface.NORMAL)
    }

    fun ensureInitialized(context: Context) {
        fontsDir(context)
    }

    private fun fontsDir(context: Context): File {
        val dir = File(context.applicationContext.filesDir, FONTS_DIR_NAME)
        if (!dir.exists()) {
            runCatching { dir.mkdirs() }
        }
        runCatching {
            allowedFontsDirCanonicalPrefix = dir.canonicalFile.path + File.separator
        }
        return dir
    }

    fun resolveSafeFontFile(context: Context, filePath: String): File? {
        if (filePath.isBlank()) return null
        return try {
            val basePrefix = fontsDir(context).canonicalFile.path + File.separator
            val candidate = File(filePath).canonicalFile
            if (candidate.path.startsWith(basePrefix) &&
                candidate.isFile &&
                candidate.length() in 12L..MAX_FONT_BYTES
            ) {
                candidate
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun sanitizeFontSpec(context: Context, spec: String): String {
        val trimmed = spec.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed in VALID_BUILTIN_IDS) return trimmed
        if (trimmed.startsWith("file:")) {
            val safeFile = resolveSafeFontFile(context, trimmed.removePrefix("file:"))
            return if (safeFile != null) "file:${safeFile.path}" else ""
        }
        return ""
    }

    private fun isPathConfinedToFontsDir(file: File): Boolean {
        val canonical = try {
            file.canonicalFile
        } catch (_: Throwable) {
            return false
        }
        val knownPrefix = allowedFontsDirCanonicalPrefix
        if (knownPrefix != null) {
            return canonical.path.startsWith(knownPrefix)
        }
        val parent = canonical.parentFile ?: return false
        return parent.name == FONTS_DIR_NAME &&
            canonical.path.contains("/files/$FONTS_DIR_NAME/")
    }

    fun builtinFamilyLabel(id: String): String =
        BUILTIN_FAMILIES.firstOrNull { it.first == id }?.second ?: "System Default"

    fun resolveSpecDisplayLabel(
        spec: String,
        importedFonts: List<ImportedFontEntry>,
        emptyLabel: String = "Match Global Font"
    ): String {
        if (spec.isBlank()) return emptyLabel
        if (spec.startsWith("file:")) {
            val path = spec.removePrefix("file:")
            val match = importedFonts.firstOrNull { it.filePath == path }
            if (match != null) return match.displayName
            val fName = runCatching { File(path).name }.getOrNull().orEmpty()
            return cleanDisplayName(fName).ifBlank { "Custom Font" }
        }
        return builtinFamilyLabel(spec)
    }

    fun activeGlobalLabel(
        fontConfig: StatusBarFontConfig,
        importedFonts: List<ImportedFontEntry>
    ): String {
        if (!fontConfig.enabled) return "System Default"
        if (fontConfig.fontFamily == "custom_file" && fontConfig.customFontPath.isNotBlank()) {
            val match = importedFonts.firstOrNull { it.filePath == fontConfig.customFontPath }
            if (match != null) return match.displayName
            if (fontConfig.customFontName.isNotBlank()) return cleanDisplayName(fontConfig.customFontName)
            val fName = runCatching { File(fontConfig.customFontPath).name }.getOrNull().orEmpty()
            if (fName.isNotBlank()) return cleanDisplayName(fName)
        }
        return builtinFamilyLabel(fontConfig.fontFamily)
    }

    fun cleanDisplayName(rawFilename: String): String {
        val trimmed = rawFilename.trim()
        if (trimmed.isBlank()) return "Custom Font"
        val withoutExt = trimmed.replace(Regex("\\.(ttf|otf|ttc)$", RegexOption.IGNORE_CASE), "")
        return withoutExt
            .replace('_', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(48)
            .ifBlank { "Custom Font" }
    }

    fun formatFileSize(bytes: Long): String = when {
        bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024f * 1024f))
        bytes >= 1024L -> "${(bytes / 1024L).coerceAtLeast(1L)} KB"
        else -> "$bytes B"
    }

    fun listImportedFonts(context: Context): List<ImportedFontEntry> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_FONT_LIBRARY_JSON, null)
        val parsed = mutableListOf<ImportedFontEntry>()
        val seenPaths = HashSet<String>()
        if (!raw.isNullOrBlank()) {
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val path = o.optString("filePath", "")
                    if (path.isBlank()) continue
                    val file = File(path)
                    if (!file.isFile || file.length() <= 0L) continue
                    if (!seenPaths.add(path)) continue
                    parsed.add(
                        ImportedFontEntry(
                            id = o.optString("id", "font_$i").ifBlank { "font_$i" },
                            displayName = o.optString("displayName", cleanDisplayName(file.name))
                                .ifBlank { cleanDisplayName(file.name) },
                            filePath = path,
                            fileSizeBytes = o.optLong("fileSizeBytes", file.length()).coerceAtLeast(1L),
                            addedAt = o.optLong("addedAt", file.lastModified())
                        )
                    )
                }
            }
        }
        // Pick up any valid font files in status_fonts/ not yet indexed
        val dir = fontsDir(context)
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.length() > 12L && seenPaths.add(file.absolutePath)) {
                val lower = file.name.lowercase(Locale.US)
                if (lower.endsWith(".ttf") || lower.endsWith(".otf") || lower.endsWith(".ttc")) {
                    parsed.add(
                        ImportedFontEntry(
                            id = "font_${file.lastModified()}",
                            displayName = cleanDisplayName(file.name),
                            filePath = file.absolutePath,
                            fileSizeBytes = file.length(),
                            addedAt = file.lastModified()
                        )
                    )
                }
            }
        }
        return parsed.sortedByDescending { it.addedAt }
    }

    private fun persistLibrary(context: Context, entries: List<ImportedFontEntry>) {
        val arr = JSONArray()
        entries.take(MAX_LIBRARY_SIZE).forEach { e ->
            arr.put(
                JSONObject().apply {
                    put("id", e.id)
                    put("displayName", e.displayName)
                    put("filePath", e.filePath)
                    put("fileSizeBytes", e.fileSizeBytes)
                    put("addedAt", e.addedAt)
                }
            )
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_FONT_LIBRARY_JSON, arr.toString())
            .apply()
    }

    fun importFontFromUri(context: Context, uri: Uri): Result<ImportedFontEntry> {
        return try {
            val rawName = try {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            } catch (_: Throwable) {
                null
            }?.takeIf { it.isNotBlank() } ?: "custom_font.ttf"

            val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > MAX_FONT_BYTES) {
                        return Result.failure(IllegalArgumentException("Font file is larger than 8 MB."))
                    }
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            } ?: return Result.failure(IllegalArgumentException("Could not read selected file."))

            if (bytes.size < 12) {
                return Result.failure(IllegalArgumentException("File is too small to be a valid font."))
            }

            // Validate TrueType (0x00010000 / 'true'), OpenType ('OTTO'), or TrueType Collection ('ttcf')
            val validMagic =
                (bytes[0] == 0x00.toByte() && bytes[1] == 0x01.toByte() && bytes[2] == 0x00.toByte() && bytes[3] == 0x00.toByte()) ||
                    (bytes[0] == 'O'.code.toByte() && bytes[1] == 'T'.code.toByte() && bytes[2] == 'T'.code.toByte() && bytes[3] == 'O'.code.toByte()) ||
                    (bytes[0] == 't'.code.toByte() && bytes[1] == 'r'.code.toByte() && bytes[2] == 'u'.code.toByte() && bytes[3] == 'e'.code.toByte()) ||
                    (bytes[0] == 't'.code.toByte() && bytes[1] == 't'.code.toByte() && bytes[2] == 'c'.code.toByte() && bytes[3] == 'f'.code.toByte())
            if (!validMagic) {
                return Result.failure(IllegalArgumentException("Unsupported file. Please pick a .ttf or .otf font file."))
            }

            val lowerName = rawName.lowercase(Locale.US)
            val ext = when {
                lowerName.endsWith(".otf") -> "otf"
                lowerName.endsWith(".ttc") -> "ttc"
                else -> "ttf"
            }
            val now = System.currentTimeMillis()
            val safeSlug = cleanDisplayName(rawName)
                .lowercase(Locale.US)
                .replace(Regex("[^a-z0-9]+"), "_")
                .trim('_')
                .take(28)
                .ifBlank { "font" }
            val dest = File(fontsDir(context), "${safeSlug}_${now}.$ext")
            FileOutputStream(dest).use { fos ->
                fos.write(bytes)
                fos.flush()
            }

            val loaded = try {
                Typeface.createFromFile(dest)
            } catch (_: Throwable) {
                null
            }
            if (loaded == null) {
                runCatching { dest.delete() }
                return Result.failure(IllegalArgumentException("Android could not parse this font file."))
            }

            val canonicalDest = runCatching { dest.canonicalPath }.getOrDefault(dest.absolutePath)
            val entry = ImportedFontEntry(
                id = "sbfont_$now",
                displayName = cleanDisplayName(rawName),
                filePath = canonicalDest,
                fileSizeBytes = bytes.size.toLong(),
                addedAt = now
            )
            synchronized(rawFileTypefaceCache) {
                rawFileTypefaceCache.put(canonicalDest, loaded)
                if (dest.absolutePath != canonicalDest) {
                    rawFileTypefaceCache.put(dest.absolutePath, loaded)
                }
            }
            val updated = listOf(entry) + listImportedFonts(context).filterNot { it.filePath == entry.filePath }
            persistLibrary(context, updated)
            Result.success(entry)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    fun deleteImportedFont(context: Context, entry: ImportedFontEntry): List<ImportedFontEntry> {
        val safeFile = resolveSafeFontFile(context, entry.filePath)
        runCatching { safeFile?.delete() }
        synchronized(rawFileTypefaceCache) {
            rawFileTypefaceCache.remove(entry.filePath)
            safeFile?.path?.let { rawFileTypefaceCache.remove(it) }
            safeFile?.canonicalPath?.let { rawFileTypefaceCache.remove(it) }
        }
        val prefix1 = "file:${entry.filePath}|"
        val prefix2 = safeFile?.path?.let { "file:$it|" }
        synchronized(weightedTypefaceCache) {
            weightedTypefaceCache.snapshot().keys
                .filter { it.startsWith(prefix1) || (prefix2 != null && it.startsWith(prefix2)) }
                .forEach { weightedTypefaceCache.remove(it) }
        }
        val remaining = listImportedFonts(context).filterNot { it.filePath == entry.filePath || it.id == entry.id }
        persistLibrary(context, remaining)
        return remaining
    }

    fun clearDanglingFontReferences(config: StatusBarConfig, deletedPath: String): StatusBarConfig {
        val f = config.statusBarFont
        val fileRef = "file:$deletedPath"
        val nextGlobalFamily = if (f.fontFamily == "custom_file" && f.customFontPath == deletedPath) "system" else f.fontFamily
        val nextGlobalPath = if (f.customFontPath == deletedPath) "" else f.customFontPath
        val nextGlobalName = if (f.customFontPath == deletedPath) "" else f.customFontName
        return config.copy(
            statusBarFont = f.copy(
                fontFamily = nextGlobalFamily,
                customFontPath = nextGlobalPath,
                customFontName = nextGlobalName,
                clockFontOverride = if (f.clockFontOverride == fileRef) "" else f.clockFontOverride,
                batteryFontOverride = if (f.batteryFontOverride == fileRef) "" else f.batteryFontOverride,
                weatherFontOverride = if (f.weatherFontOverride == fileRef) "" else f.weatherFontOverride,
                networkSpeedFontOverride = if (f.networkSpeedFontOverride == fileRef) "" else f.networkSpeedFontOverride
            )
        )
    }

    fun loadRawFileTypeface(filePath: String): Typeface? {
        if (filePath.isBlank()) return null
        // Check cache before canonicalPath / File I/O to avoid per-frame realpath() syscalls at 120Hz.
        synchronized(rawFileTypefaceCache) {
            rawFileTypefaceCache.get(filePath)?.let { return it }
        }
        val file = File(filePath)
        if (!isPathConfinedToFontsDir(file)) return null
        val canonicalPath = try {
            file.canonicalPath
        } catch (_: Throwable) {
            return null
        }
        synchronized(rawFileTypefaceCache) {
            rawFileTypefaceCache.get(canonicalPath)?.let {
                rawFileTypefaceCache.put(filePath, it)
                return it
            }
        }
        if (!file.isFile || file.length() !in 12L..MAX_FONT_BYTES) return null
        val loaded = try {
            Typeface.createFromFile(file)
        } catch (_: Throwable) {
            null
        } ?: return null
        synchronized(rawFileTypefaceCache) {
            rawFileTypefaceCache.put(canonicalPath, loaded)
            if (filePath != canonicalPath) {
                rawFileTypefaceCache.put(filePath, loaded)
            }
        }
        return loaded
    }

    fun loadPreviewTypefaceForSpec(spec: String): Typeface {
        return when {
            spec.startsWith("file:") -> loadRawFileTypeface(spec.removePrefix("file:")) ?: Typeface.DEFAULT
            spec == "sans_serif" -> Typeface.SANS_SERIF
            spec == "serif" -> Typeface.SERIF
            spec == "monospace" -> Typeface.MONOSPACE
            spec == "condensed" -> condensedBuiltinTypeface
            else -> Typeface.DEFAULT
        }
    }

    fun isSlotCustomized(config: StatusBarConfig, slot: StatusBarFontSlot): Boolean {
        val f = config.statusBarFont
        if (!f.enabled) return false
        if (slot == StatusBarFontSlot.LIVE_PILL && !f.applyToLivePill) return false
        val overrideSpec = when (slot) {
            StatusBarFontSlot.CLOCK -> f.clockFontOverride
            StatusBarFontSlot.BATTERY -> f.batteryFontOverride
            StatusBarFontSlot.WEATHER -> f.weatherFontOverride
            StatusBarFontSlot.NETWORK_SPEED -> f.networkSpeedFontOverride
            StatusBarFontSlot.LIVE_PILL, StatusBarFontSlot.GENERAL -> ""
        }
        if (overrideSpec.isNotBlank()) return overrideSpec != "system"
        return f.fontFamily != "system" || f.customFontPath.isNotBlank()
    }

    fun resolveTypeface(
        config: StatusBarConfig,
        slot: StatusBarFontSlot,
        fontWeight: Int
    ): Typeface {
        val clampedWeight = fontWeight.coerceIn(300, 800)
        val f = config.statusBarFont
        if (!f.enabled) {
            return resolveBuiltin("system", clampedWeight)
        }
        if (slot == StatusBarFontSlot.LIVE_PILL && !f.applyToLivePill) {
            return resolveBuiltin("system", clampedWeight)
        }

        val overrideSpec = when (slot) {
            StatusBarFontSlot.CLOCK -> f.clockFontOverride
            StatusBarFontSlot.BATTERY -> f.batteryFontOverride
            StatusBarFontSlot.WEATHER -> f.weatherFontOverride
            StatusBarFontSlot.NETWORK_SPEED -> f.networkSpeedFontOverride
            StatusBarFontSlot.LIVE_PILL, StatusBarFontSlot.GENERAL -> ""
        }

        if (overrideSpec.isNotBlank()) {
            return if (overrideSpec.startsWith("file:")) {
                resolveCustomFile(
                    filePath = overrideSpec.removePrefix("file:"),
                    weight = clampedWeight,
                    respectWeight = f.respectFontWeight
                )
            } else {
                resolveBuiltin(overrideSpec, clampedWeight)
            }
        }

        return if (f.fontFamily == "custom_file" && f.customFontPath.isNotBlank()) {
            resolveCustomFile(
                filePath = f.customFontPath,
                weight = clampedWeight,
                respectWeight = f.respectFontWeight
            )
        } else {
            resolveBuiltin(f.fontFamily, clampedWeight)
        }
    }

    private fun resolveCustomFile(
        filePath: String,
        weight: Int,
        respectWeight: Boolean
    ): Typeface {
        if (!respectWeight) {
            return loadRawFileTypeface(filePath) ?: resolveBuiltin("system", weight)
        }
        val key = "file:$filePath|$weight"
        synchronized(weightedTypefaceCache) {
            weightedTypefaceCache.get(key)?.let { return it }
        }
        val base = loadRawFileTypeface(filePath) ?: return resolveBuiltin("system", weight)
        val weighted = try {
            Typeface.create(base, weight, false)
        } catch (_: Throwable) {
            base
        }
        synchronized(weightedTypefaceCache) {
            weightedTypefaceCache.put(key, weighted)
        }
        return weighted
    }

    private fun resolveBuiltin(family: String, weight: Int): Typeface {
        val key = "builtin:$family|$weight"
        synchronized(weightedTypefaceCache) {
            weightedTypefaceCache.get(key)?.let { return it }
        }
        val base = when (family) {
            "sans_serif" -> Typeface.SANS_SERIF
            "serif" -> Typeface.SERIF
            "monospace" -> Typeface.MONOSPACE
            "condensed" -> condensedBuiltinTypeface
            else -> Typeface.DEFAULT
        }
        val weighted = try {
            Typeface.create(base, weight, false)
        } catch (_: Throwable) {
            base
        }
        synchronized(weightedTypefaceCache) {
            weightedTypefaceCache.put(key, weighted)
        }
        return weighted
    }
}
