package dev.statuscraft.oneui9.svg

import dev.statuscraft.oneui9.model.CustomIconPack
import dev.statuscraft.oneui9.model.ImportedSvgIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

data class StoreRepoItem(
    val id: String,
    val name: String,
    val owner: String,
    val description: String,
    val repoUrl: String,
    val license: String,
    val stars: Int,
    val totalIcons: Int,
    val sourceType: String,
    val iconifyPrefix: String?,
    val summary: String,
    val tags: List<String>
)

data class StoreFetchedPack(
    val packName: String,
    val sourceUrl: String,
    val iconifyPrefix: String?,
    val upstreamVersion: String?,
    val fingerprint: String,
    val totalVariations: Int,
    val signalByLevel: Map<Int, ImportedSvgIcon>,
    val batteryDefault: ImportedSvgIcon?,
    val batteryCharging: ImportedSvgIcon?,
    val batteryLow: ImportedSvgIcon?
)

data class StoreUpdateReport(
    val hasUpdate: Boolean,
    val summary: String,
    val latestPack: StoreFetchedPack
)

object IconStoreClient {
    private val KNOWN_GITHUB_TO_ICONIFY = mapOf(
        "templarian/materialdesign" to "mdi",
        "tabler/tabler-icons" to "tabler",
        "lucide-icons/lucide" to "lucide",
        "google/material-design-icons" to "ic",
        "marella/material-symbols" to "material-symbols",
        "phosphor-icons/core" to "ph",
        "480design/solar-icon-set" to "solar",
        "richard9394/mingcute" to "mingcute",
        "remix-design/remixicon" to "ri",
        "ionic-team/ionicons" to "ion",
        "twbs/icons" to "bi",
        "microsoft/fluentui-system-icons" to "fluent",
        "halfmage/pixelarticons" to "pixelarticons",
        "feathericons/feather" to "feather",
        "tailwindlabs/heroicons" to "heroicons"
    )

    private val PRIORITY_PREFIXES = mapOf(
        "mdi" to 35,
        "tabler" to 34,
        "lucide" to 33,
        "material-symbols" to 32,
        "ic" to 30,
        "ph" to 29,
        "solar" to 28,
        "mingcute" to 27,
        "ri" to 26,
        "fluent" to 25,
        "bi" to 24,
        "ion" to 23,
        "pixelarticons" to 22,
        "carbon" to 20,
        "feather" to 19,
        "heroicons" to 18
    )

    private val EXCLUDED_ICONIFY_CATEGORIES = setOf(
        "Emoji", "Flags / Maps", "Flags"
    )
    private const val ICONIFY_COLLECTIONS_TTL_MS = 15L * 60L * 1000L
    @Volatile private var cachedIconifyCollectionsJson: String? = null
    @Volatile private var cachedIconifyCollectionsElapsedMs: Long = 0L

    private val SIZE_TOKEN_REGEX = Regex("\\b(?:16|20|24|32|48)(?:px|dp)?\\b")
    private val BATTERY_LOW_NUM_REGEX = Regex("(?:^|[-_])(10|20|1)(?:$|[-_])")
    private val SIGNAL_0_REGEX = Regex("(?:^|[-_])0(?:$|[-_])")
    private val SIGNAL_1_REGEX = Regex("(?:^|[-_])1(?:$|[-_])")
    private val SIGNAL_2_REGEX = Regex("(?:^|[-_])2(?:$|[-_])")
    private val SIGNAL_3_REGEX = Regex("(?:^|[-_])3(?:$|[-_])")
    private val SIGNAL_4_REGEX = Regex("(?:^|[-_])4(?:$|[-_])")
    private val SIGNAL_5_REGEX = Regex("(?:^|[-_])5(?:$|[-_])")

    suspend fun searchRepositories(rawQuery: String): List<StoreRepoItem> = withContext(Dispatchers.IO) {
        val query = rawQuery.trim().ifBlank { "status bar signal battery svg" }
        val results = mutableListOf<StoreRepoItem>()
        val errors = mutableListOf<String>()

        try {
            results.addAll(searchIconifyCollections(query))
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val msg = t.message ?: "error"
            errors.add("Iconify: $msg")
        }

        try {
            results.addAll(searchGitHubRepos(query))
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val msg = t.message ?: "error"
            errors.add("GitHub: $msg")
        }

        if (results.isEmpty() && errors.isNotEmpty()) {
            throw IllegalStateException(errors.joinToString(" | "))
        }

        val deduped = linkedMapOf<String, StoreRepoItem>()
        results.forEach { item ->
            val key = item.iconifyPrefix?.lowercase() ?: item.repoUrl.lowercase()
            val existing = deduped[key]
            if (existing == null || item.totalIcons > existing.totalIcons) {
                deduped[key] = item
            }
        }
        deduped.values.toList()
    }

    suspend fun fetchPackFromSource(
        repoUrlRaw: String,
        packNameOverride: String? = null,
        iconifyPrefixOverride: String? = null,
        tintMode: String = "monochrome"
    ): StoreFetchedPack = withContext(Dispatchers.IO) {
        val repoUrl = repoUrlRaw.trim()
        require(repoUrl.isNotBlank()) { "Repository URL or Iconify prefix is required." }

        val iconifyFromUrl = extractIconifyPrefix(repoUrl)
            ?: if (Regex("^[a-z0-9-]{2,32}$").matches(repoUrl.lowercase())) repoUrl.lowercase() else null
        val ghRepo = parseGitHubRepo(repoUrl)
        val mappedPrefix = ghRepo?.let { (o, r) -> KNOWN_GITHUB_TO_ICONIFY["$o/$r".lowercase()] }
        val effectivePrefix = iconifyPrefixOverride?.ifBlank { null } ?: iconifyFromUrl ?: mappedPrefix

        var upstreamVersion: String? = null
        var totalVariations = 0
        val signalIcons = linkedMapOf<Int, ImportedSvgIcon>()
        var batDefault: ImportedSvgIcon? = null
        var batCharging: ImportedSvgIcon? = null
        var batLow: ImportedSvgIcon? = null
        var resolvedPackName = packNameOverride?.ifBlank { null }

        if (ghRepo != null) {
            val (owner, repo) = ghRepo
            if (resolvedPackName == null) resolvedPackName = repo
            val repoMeta = runCatching {
                JSONObject(httpGet("https://api.github.com/repos/$owner/$repo", githubHeaders()))
            }.getOrNull()
            val rawBranch = repoMeta?.optString("default_branch", "main")?.ifBlank { "main" } ?: "main"
            val defaultBranch = if (Regex("^[A-Za-z0-9._/-]{1,80}$").matches(rawBranch) && !rawBranch.contains("..")) {
                rawBranch
            } else {
                "main"
            }

            upstreamVersion = runCatching {
                val commitJson = JSONObject(
                    httpGet("https://api.github.com/repos/$owner/$repo/commits/$defaultBranch", githubHeaders())
                )
                commitJson.optString("sha", "").take(8).ifBlank { null }
            }.getOrNull()

            val treePaths = runCatching {
                val treeJson = JSONObject(
                    httpGet(
                        "https://api.github.com/repos/$owner/$repo/git/trees/$defaultBranch?recursive=1",
                        githubHeaders()
                    )
                )
                val arr = treeJson.optJSONArray("tree")
                val out = mutableListOf<String>()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        if (obj.optString("type") == "blob") {
                            val p = obj.optString("path")
                            if (p.endsWith(".svg", true) ||
                                (p.endsWith(".xml", true) && (p.contains("stat_sys", true) || p.contains("drawable", true)))
                            ) {
                                out.add(p)
                            }
                        }
                    }
                }
                out
            }.getOrElse { emptyList() }

            totalVariations = treePaths.size
            if (treePaths.isNotEmpty()) {
                val matched = pickGitHubSlotPaths(treePaths)
                matched.signals.forEach { (lvl, path) ->
                    fetchAndParseGithubFile(owner, repo, defaultBranch, path, tintMode)?.let {
                        signalIcons[lvl] = it
                    }
                }
                matched.batteryDefault?.let {
                    batDefault = fetchAndParseGithubFile(owner, repo, defaultBranch, it, tintMode)
                }
                matched.batteryCharging?.let {
                    batCharging = fetchAndParseGithubFile(owner, repo, defaultBranch, it, tintMode)
                }
                matched.batteryLow?.let {
                    batLow = fetchAndParseGithubFile(owner, repo, defaultBranch, it, tintMode)
                }
            }
        }

        if (effectivePrefix != null && (signalIcons.size < 2 || batDefault == null)) {
            val iconifyPack = fetchFromIconify(
                prefix = effectivePrefix,
                packName = resolvedPackName ?: effectivePrefix.uppercase(),
                sourceUrl = repoUrl,
                tintMode = tintMode
            )
            if (resolvedPackName == null) resolvedPackName = iconifyPack.packName
            if (upstreamVersion == null) upstreamVersion = iconifyPack.upstreamVersion
            if (totalVariations == 0) totalVariations = iconifyPack.totalVariations
            iconifyPack.signalByLevel.forEach { (lvl, icon) ->
                if (!signalIcons.containsKey(lvl)) signalIcons[lvl] = icon
            }
            if (batDefault == null) batDefault = iconifyPack.batteryDefault
            if (batCharging == null) batCharging = iconifyPack.batteryCharging
            if (batLow == null) batLow = iconifyPack.batteryLow
        }

        val finalName = resolvedPackName ?: "Imported SVG Pack"
        val loadedCount = signalIcons.size +
            (if (batDefault != null) 1 else 0) +
            (if (batCharging != null) 1 else 0) +
            (if (batLow != null) 1 else 0)

        if (loadedCount == 0) {
            throw IllegalStateException("No compatible signal or battery SVG icons were found in this repository.")
        }

        val fingerprint = computeFingerprint(
            signalIcons,
            batDefault,
            batCharging,
            batLow,
            upstreamVersion,
            totalVariations
        )

        StoreFetchedPack(
            packName = finalName,
            sourceUrl = repoUrl,
            iconifyPrefix = effectivePrefix,
            upstreamVersion = upstreamVersion,
            fingerprint = fingerprint,
            totalVariations = totalVariations.coerceAtLeast(loadedCount),
            signalByLevel = signalIcons,
            batteryDefault = batDefault,
            batteryCharging = batCharging,
            batteryLow = batLow
        )
    }

    suspend fun checkForUpdates(pack: CustomIconPack): StoreUpdateReport = withContext(Dispatchers.IO) {
        val url = pack.sourceUrl?.ifBlank { null }
            ?: pack.iconifyPrefix?.let { "https://iconify.design/icon-sets/$it" }
            ?: throw IllegalStateException("This icon pack has no tracked source URL.")

        val latest = fetchPackFromSource(
            repoUrlRaw = url,
            packNameOverride = pack.packName,
            iconifyPrefixOverride = pack.iconifyPrefix,
            tintMode = pack.tintMode
        )

        val changed = when {
            !pack.fingerprint.isNullOrBlank() && latest.fingerprint != pack.fingerprint -> true
            !pack.upstreamVersion.isNullOrBlank() && !latest.upstreamVersion.isNullOrBlank() &&
                latest.upstreamVersion != pack.upstreamVersion -> true
            latest.signalByLevel.size > pack.signalByLevel.size -> true
            latest.totalVariations > pack.totalVariations && pack.totalVariations > 0 -> true
            else -> false
        }

        val verText = latest.upstreamVersion ?: "new revision"
        val curText = latest.upstreamVersion ?: "latest revision"
        val summary = if (changed) {
            "Update available ($verText · ${latest.totalVariations} icons)."
        } else {
            "Up to date ($curText)."
        }

        StoreUpdateReport(hasUpdate = changed, summary = summary, latestPack = latest)
    }

    private fun searchIconifyCollections(query: String): List<StoreRepoItem> {
        val nowMs = android.os.SystemClock.elapsedRealtime()
        val cached = cachedIconifyCollectionsJson
        val raw = if (cached != null && nowMs - cachedIconifyCollectionsElapsedMs in 0L until ICONIFY_COLLECTIONS_TTL_MS) {
            cached
        } else {
            val fetched = httpGet("https://api.iconify.design/collections", mapOf("Accept" to "application/json"))
            cachedIconifyCollectionsJson = fetched
            cachedIconifyCollectionsElapsedMs = nowMs
            fetched
        }
        val root = JSONObject(raw)
        val tokens = query.lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 2 && it !in setOf("svg", "icon", "icons", "pack", "status", "bar", "android") }

        val scored = mutableListOf<Pair<Int, StoreRepoItem>>()
        val keys = root.keys()
        while (keys.hasNext()) {
            val prefix = keys.next()
            val obj = root.optJSONObject(prefix) ?: continue
            val name = obj.optString("name", prefix)
            val total = obj.optInt("total", 0)
            if (total < 30) continue
            val category = obj.optString("category", "")
            if (category in EXCLUDED_ICONIFY_CATEGORIES && tokens.none { category.lowercase().contains(it) }) {
                continue
            }

            val authorObj = obj.optJSONObject("author")
            val authorName = authorObj?.optString("name", "Open Source") ?: "Open Source"
            val licenseTitle = obj.optJSONObject("license")?.optString("title", "Open Source") ?: "Open Source"
            val haystack = "$prefix $name $category $authorName".lowercase()

            var score = PRIORITY_PREFIXES[prefix] ?: 0
            if (category.contains("UI", true) || category.contains("General", true)) score += 10
            tokens.forEach { t ->
                if (prefix.equals(t, true)) score += 45
                else if (haystack.contains(t)) score += 20
            }

            // If user entered specific search terms that didn't match at all and it's not a top status-bar pack, skip
            if (score < 18) continue

            val summary = buildString {
                append("$total SVG icons · $category")
                if (prefix in PRIORITY_PREFIXES) append(" · Signal & Battery verified")
            }

            scored.add(
                score to StoreRepoItem(
                    id = "iconify:$prefix",
                    name = name,
                    owner = authorName,
                    description = "Open-source Iconify SVG collection (${prefix}:*) with cellular signal, Wi-Fi, and battery glyphs.",
                    repoUrl = "https://iconify.design/icon-sets/$prefix",
                    license = licenseTitle,
                    stars = (total / 10).coerceAtLeast(100),
                    totalIcons = total,
                    sourceType = "iconify",
                    iconifyPrefix = prefix,
                    summary = summary,
                    tags = listOf(prefix, category.ifBlank { "SVG" }, "One-Click Import")
                )
            )
        }

        return scored
            .sortedByDescending { it.first }
            .take(8)
            .map { it.second }
    }

    private fun searchGitHubRepos(query: String): List<StoreRepoItem> {
        val searchQ = if (
            query.contains("svg", true) ||
            query.contains("icon", true)
        ) {
            "$query in:name,description,topics"
        } else {
            "$query svg icons"
        }
        val encoded = URLEncoder.encode(searchQ, "UTF-8")
        val url = "https://api.github.com/search/repositories?q=$encoded&sort=stars&order=desc&per_page=8"
        val raw = httpGet(url, githubHeaders())
        val root = JSONObject(raw)
        val items = root.optJSONArray("items") ?: return emptyList()

        val out = mutableListOf<StoreRepoItem>()
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val fullName = item.optString("full_name", "")
            val parts = fullName.split("/")
            if (parts.size != 2) continue
            val owner = parts[0]
            val repo = parts[1]
            val htmlUrl = item.optString("html_url", "https://github.com/$fullName")
            val desc = item.optString("description", "").ifBlank { "Open-source GitHub SVG icon repository." }
            val stars = item.optInt("stargazers_count", 0)
            val license = item.optJSONObject("license")?.optString("spdx_id", "Open Source") ?: "Open Source"
            val mappedPrefix = KNOWN_GITHUB_TO_ICONIFY[fullName.lowercase()]
            val topicsArr = item.optJSONArray("topics")
            val tags = mutableListOf<String>()
            if (topicsArr != null) {
                for (t in 0 until minOf(3, topicsArr.length())) {
                    topicsArr.optString(t).takeIf { it.isNotBlank() }?.let { tags.add(it) }
                }
            }
            if (tags.isEmpty()) tags.add("GitHub SVG")

            out.add(
                StoreRepoItem(
                    id = "gh:$fullName",
                    name = repo,
                    owner = owner,
                    description = desc,
                    repoUrl = htmlUrl,
                    license = license,
                    stars = stars,
                    totalIcons = 0,
                    sourceType = "github",
                    iconifyPrefix = mappedPrefix,
                    summary = "GitHub · ★ $stars · $license",
                    tags = tags
                )
            )
        }
        return out
    }

    private fun fetchFromIconify(
        prefix: String,
        packName: String,
        sourceUrl: String,
        tintMode: String
    ): StoreFetchedPack {
        val collectionMeta = runCatching {
            JSONObject(httpGet("https://api.iconify.design/collection?prefix=$prefix", mapOf("Accept" to "application/json")))
        }.getOrNull()

        val displayTitle = collectionMeta?.optString("title", "")?.ifBlank { null } ?: packName
        val total = collectionMeta?.optInt("total", 0) ?: 0
        val version = collectionMeta?.optJSONObject("info")?.optString("version", "")?.ifBlank { null }

        val candidateNames = linkedSetOf<String>()
        if (collectionMeta != null) {
            val uncategorized = collectionMeta.optJSONArray("uncategorized")
            if (uncategorized != null) {
                for (i in 0 until uncategorized.length()) {
                    uncategorized.optString(i).takeIf { it.isNotBlank() }?.let { candidateNames.add(it) }
                }
            }
            val cats = collectionMeta.optJSONObject("categories")
            if (cats != null) {
                val catKeys = cats.keys()
                while (catKeys.hasNext()) {
                    val ck = catKeys.next()
                    val arr = cats.optJSONArray(ck) ?: continue
                    for (i in 0 until arr.length()) {
                        arr.optString(i).takeIf { it.isNotBlank() }?.let { candidateNames.add(it) }
                    }
                }
            }
        }

        if (candidateNames.isEmpty()) {
            listOf("signal", "cellular", "antenna", "battery").forEach { kw ->
                runCatching {
                    val searchJson = JSONObject(
                        httpGet(
                            "https://api.iconify.design/search?prefix=$prefix&query=$kw&limit=64",
                            mapOf("Accept" to "application/json")
                        )
                    )
                    val arr = searchJson.optJSONArray("icons") ?: return@runCatching
                    for (i in 0 until arr.length()) {
                        val iconId = arr.optString(i)
                        val nameOnly = iconId.substringAfter(":", iconId)
                        if (nameOnly.isNotBlank()) candidateNames.add(nameOnly)
                    }
                }
            }
        }

        val nameList = candidateNames.toList()
        val signalSlots = pickSignalNames(nameList)
        val batterySlots = pickBatteryNames(nameList)

        val signalByLevel = linkedMapOf<Int, ImportedSvgIcon>()
        signalSlots.forEach { (lvl, iconName) ->
            fetchIconifySvg(prefix, iconName, tintMode)?.let { signalByLevel[lvl] = it }
        }
        val batDefault = batterySlots.first?.let { fetchIconifySvg(prefix, it, tintMode) }
        val batCharging = batterySlots.second?.let { fetchIconifySvg(prefix, it, tintMode) }
        val batLow = batterySlots.third?.let { fetchIconifySvg(prefix, it, tintMode) }

        val fingerprint = computeFingerprint(signalByLevel, batDefault, batCharging, batLow, version, total)
        return StoreFetchedPack(
            packName = displayTitle,
            sourceUrl = sourceUrl,
            iconifyPrefix = prefix,
            upstreamVersion = version,
            fingerprint = fingerprint,
            totalVariations = total,
            signalByLevel = signalByLevel,
            batteryDefault = batDefault,
            batteryCharging = batCharging,
            batteryLow = batLow
        )
    }

    private fun fetchIconifySvg(prefix: String, iconName: String, tintMode: String): ImportedSvgIcon? {
        val clean = iconName.substringAfter(":", iconName)
        return runCatching {
            val url = "https://api.iconify.design/$prefix/$clean.svg?height=24"
            val svgText = httpGet(url, mapOf("Accept" to "image/svg+xml,text/plain,*/*"))
            val parsed = SvgPathParser.parseSvg(svgText, "$prefix-$clean.svg", tintMode)
            if (parsed.paths.isEmpty()) null else parsed
        }.getOrNull()
    }

    private fun fetchAndParseGithubFile(
        owner: String,
        repo: String,
        branch: String,
        path: String,
        tintMode: String
    ): ImportedSvgIcon? {
        return runCatching {
            val encodedPath = path.split("/").joinToString("/") {
                URLEncoder.encode(it, "UTF-8").replace("+", "%20")
            }
            val rawUrl = "https://raw.githubusercontent.com/$owner/$repo/$branch/$encodedPath"
            val body = httpGet(rawUrl, mapOf("User-Agent" to "StatusCraft-Android"))
            val filename = path.substringAfterLast('/')
            val parsed = SvgPathParser.parseSvg(body, filename, tintMode)
            if (parsed.paths.isEmpty()) null else parsed
        }.getOrNull()
    }

    private data class GitHubSlotMatch(
        val signals: Map<Int, String>,
        val batteryDefault: String?,
        val batteryCharging: String?,
        val batteryLow: String?
    )

    private fun pickGitHubSlotPaths(paths: List<String>): GitHubSlotMatch {
        // Group / pick best signal & battery filenames across the repo tree
        val signalMap = linkedMapOf<Int, Pair<Int, String>>()
        var batDef: Pair<Int, String>? = null
        var batChg: Pair<Int, String>? = null
        var batLow: Pair<Int, String>? = null

        paths.forEach { fullPath ->
            val lower = fullPath.lowercase()
            val base = lower.substringAfterLast('/').substringBeforeLast('.')
            if (lower.contains("outline") && lower.contains("20")) return@forEach

            // Signal scoring
            val isSignal = (base.contains("signal") || base.contains("cellular") || base.contains("antenna") || base.contains("stat_sys_signal")) &&
                !base.contains("wifi") && !base.contains("wlan") && !base.contains("bluetooth") && !base.contains("roam")

            if (isSignal) {
                val lvl = inferSignalLevel(base)
                if (lvl != null) {
                    var score = 10
                    if (base.contains("cellular") || base.contains("stat_sys_signal")) score += 8
                    if (base.contains("antenna")) score += 6
                    if (base.endsWith("-$lvl") || base.endsWith("_$lvl")) score += 10
                    if (!base.contains("off") || lvl == 0) score += 3
                    if (fullPath.endsWith(".svg", true)) score += 5
                    val existing = signalMap[lvl]
                    if (existing == null || score > existing.first) {
                        signalMap[lvl] = score to fullPath
                    }
                }
            }

            // Battery scoring
            val isBattery = (base.contains("battery") || base.contains("stat_sys_battery")) &&
                !base.contains("heart") && !base.contains("thermometer") && !base.contains("unknown")
            if (isBattery) {
                val baseNoSize = SIZE_TOKEN_REGEX.replace(base, "")
                val baseScore = if (fullPath.endsWith(".svg", true)) 15 else 10
                when {
                    base.contains("charg") || base.contains("bolt") || base.contains("flash") -> {
                        val s = baseScore + (if (base.contains("charging")) 10 else 6) - base.length / 8
                        if (batChg == null || s > batChg!!.first) batChg = s to fullPath
                    }
                    base.contains("low") || base.contains("alert") || base.contains("warning") ||
                        base.contains("1-bar") || BATTERY_LOW_NUM_REGEX.containsMatchIn(baseNoSize) -> {
                        val s = baseScore + (if (base.contains("low") || base.contains("alert")) 10 else 5) - base.length / 8
                        if (batLow == null || s > batLow!!.first) batLow = s to fullPath
                    }
                    else -> {
                        val isNeutral = base == "battery" || base.contains("full") || base.contains("80") ||
                            base.contains("90") || base.contains("100") || base.contains("3") || base.contains("4")
                        if (isNeutral || !base.contains("0")) {
                            val s = baseScore + (if (isNeutral) 10 else 2) - base.length / 8
                            if (batDef == null || s > batDef!!.first) batDef = s to fullPath
                        }
                    }
                }
            }
        }

        // Fill level 5 if only 0..4 exist (common for Material/Android icons)
        val finalSignals = signalMap.mapValues { it.value.second }.toMutableMap()
        if (!finalSignals.containsKey(5) && finalSignals.containsKey(4)) {
            finalSignals[5] = finalSignals[4]!!
        }

        return GitHubSlotMatch(
            signals = finalSignals,
            batteryDefault = batDef?.second,
            batteryCharging = batChg?.second,
            batteryLow = batLow?.second
        )
    }

    private fun pickSignalNames(names: List<String>): Map<Int, String> {
        val candidates = names.filter { raw ->
            val n = raw.lowercase()
            (n.contains("signal") || n.contains("cellular") || n.contains("antenna") || n.contains("reception")) &&
                !n.contains("wifi") && !n.contains("bluetooth") && !n.contains("roam")
        }
        val bestByLevel = linkedMapOf<Int, Pair<Int, String>>()
        candidates.forEach { name ->
            val lower = name.lowercase()
            val lvl = inferSignalLevel(lower) ?: return@forEach
            var score = 10
            if (lower.startsWith("signal-cellular") || lower.startsWith("antenna-bars")) score += 12
            if (lower.endsWith("-$lvl") || lower.endsWith("_$lvl")) score += 10
            if (!lower.contains("outline") && !lower.contains("off")) score += 3
            score -= lower.length / 10
            val cur = bestByLevel[lvl]
            if (cur == null || score > cur.first) {
                bestByLevel[lvl] = score to name
            }
        }
        val out = bestByLevel.mapValues { it.value.second }.toMutableMap()
        if (!out.containsKey(5) && out.containsKey(4)) {
            out[5] = out[4]!!
        }
        return out
    }

    private fun pickBatteryNames(names: List<String>): Triple<String?, String?, String?> {
        val candidates = names.filter { raw ->
            val n = raw.lowercase()
            n.contains("battery") && !n.contains("thermometer") && !n.contains("unknown")
        }
        var defBest: Pair<Int, String>? = null
        var chgBest: Pair<Int, String>? = null
        var lowBest: Pair<Int, String>? = null

        candidates.forEach { name ->
            val lower = name.lowercase()
            val lowerNoSize = SIZE_TOKEN_REGEX.replace(lower, "")
            val lenPenalty = lower.length / 8
            when {
                lower.contains("charg") || lower.contains("bolt") || lower.contains("flash") -> {
                    val s = (if (lower == "battery-charging") 30 else 20) - lenPenalty
                    if (chgBest == null || s > chgBest!!.first) chgBest = s to name
                }
                lower.contains("low") || lower.contains("alert") || lower.contains("warning") ||
                    BATTERY_LOW_NUM_REGEX.containsMatchIn(lowerNoSize) -> {
                    val s = (if (lower.contains("low") || lower.contains("alert")) 24 else 16) - lenPenalty
                    if (lowBest == null || s > lowBest!!.first) lowBest = s to name
                }
                !lower.contains("off") && !lower.contains("minus") -> {
                    val s = when {
                        lower == "battery" || lower == "battery-full" || lower == "battery-80" || lower == "battery-4" -> 28
                        lower.contains("80") || lower.contains("90") || lower.contains("3") || lower.contains("4") -> 22
                        else -> 12
                    } - lenPenalty
                    if (defBest == null || s > defBest!!.first) defBest = s to name
                }
            }
        }

        return Triple(defBest?.second, chgBest?.second, lowBest?.second)
    }

    private fun inferSignalLevel(name: String): Int? {
        val cleaned = SIZE_TOKEN_REGEX.replace(name.lowercase(), "")
        return when {
            cleaned.contains("off") || cleaned.contains("none") || cleaned.contains("empty") ||
                SIGNAL_0_REGEX.containsMatchIn(cleaned) -> 0
            cleaned.contains("full") || SIGNAL_5_REGEX.containsMatchIn(cleaned) -> 5
            SIGNAL_4_REGEX.containsMatchIn(cleaned) -> 4
            SIGNAL_3_REGEX.containsMatchIn(cleaned) -> 3
            SIGNAL_2_REGEX.containsMatchIn(cleaned) -> 2
            SIGNAL_1_REGEX.containsMatchIn(cleaned) -> 1
            cleaned.contains("outline") -> 0
            else -> null
        }
    }

    private fun extractIconifyPrefix(url: String): String? {
        val m1 = Regex("iconify\\.design/icon-sets/([a-z0-9-]+)", RegexOption.IGNORE_CASE).find(url)
        if (m1 != null) return m1.groupValues[1].lowercase()
        val m2 = Regex("api\\.iconify\\.design/([a-z0-9-]+)", RegexOption.IGNORE_CASE).find(url)
        if (m2 != null) return m2.groupValues[1].lowercase()
        return null
    }

    private val ALLOWED_HTTPS_HOSTS = setOf(
        "api.github.com",
        "raw.githubusercontent.com",
        "github.com",
        "objects.githubusercontent.com",
        "api.iconify.design",
        "iconify.design"
    )

    private fun parseGitHubRepo(url: String): Pair<String, String>? {
        val clean = url.removeSuffix(".git").trim()
        val m = Regex("github\\.com/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)").find(clean) ?: return null
        val owner = m.groupValues[1]
        val repo = m.groupValues[2]
        if (owner == "." || owner == ".." || repo == "." || repo == ".." || owner.contains("..") || repo.contains("..")) {
            return null
        }
        return owner to repo
    }

    private fun githubHeaders(): Map<String, String> = mapOf(
        "Accept" to "application/vnd.github+json",
        "User-Agent" to "StatusCraft-Android"
    )

    private fun isPrivateOrRestrictedAddress(addr: InetAddress): Boolean {
        if (addr.isAnyLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress || addr.isMulticastAddress
        ) {
            return true
        }
        if (addr is Inet4Address) {
            val b = addr.address
            val b0 = b[0].toInt() and 0xFF
            val b1 = b[1].toInt() and 0xFF
            // 100.64.0.0/10 (CGNAT), 172.16.0.0/12, 169.254.0.0/16, 0.0.0.0/8
            if (b0 == 0 || b0 == 10 || b0 == 127) return true
            if (b0 == 100 && b1 in 64..127) return true
            if (b0 == 172 && b1 in 16..31) return true
            if (b0 == 169 && b1 == 254) return true
            if (b0 == 192 && b1 == 168) return true
        } else if (addr is Inet6Address) {
            val b0 = addr.address[0].toInt() and 0xFF
            // fc00::/7 (Unique local IPv6)
            if ((b0 and 0xFE) == 0xFC) return true
        }
        return false
    }

    private fun isSafePublicHttpsUrl(url: URL): Boolean {
        if (!url.protocol.equals("https", ignoreCase = true)) return false
        val host = url.host?.lowercase()?.trim()?.removePrefix("[")?.removeSuffix("]") ?: return false
        if (host !in ALLOWED_HTTPS_HOSTS) return false
        return try {
            val resolved = InetAddress.getAllByName(host)
            resolved.isNotEmpty() && resolved.none { isPrivateOrRestrictedAddress(it) }
        } catch (_: Throwable) {
            false
        }
    }

    private fun httpGet(urlStr: String, headers: Map<String, String> = emptyMap(), depth: Int = 0): String {
        if (depth > 3) {
            throw IllegalStateException("Too many redirects.")
        }
        val parsed = URL(urlStr)
        if (!isSafePublicHttpsUrl(parsed)) {
            throw IllegalArgumentException("Only allowlisted public HTTPS icon hosts are permitted.")
        }
        val conn = (parsed.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12000
            readTimeout = 15000
            instanceFollowRedirects = false
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        try {
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location")
                if (!loc.isNullOrBlank()) {
                    val nextUrl = URL(parsed, loc)
                    if (!isSafePublicHttpsUrl(nextUrl)) {
                        throw IllegalArgumentException("Blocked unsafe redirect target.")
                    }
                    val nextHeaders = if (nextUrl.host.equals(parsed.host, ignoreCase = true)) {
                        headers
                    } else {
                        mapOf("User-Agent" to "StatusCraft-Android")
                    }
                    conn.disconnect()
                    return httpGet(nextUrl.toString(), nextHeaders, depth + 1)
                }
            }
            if (code !in 200..299) {
                conn.errorStream?.let { errStream ->
                    try {
                        BufferedReader(InputStreamReader(errStream, Charsets.UTF_8)).use { reader ->
                            val buf = CharArray(4096)
                            reader.read(buf, 0, buf.size)
                        }
                    } catch (_: Throwable) {
                    }
                }
                throw IllegalStateException("HTTP $code from ${parsed.host}")
            }
            val stream = conn.inputStream
            val maxBytes = 2 * 1024 * 1024
            val sb = StringBuilder()
            BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
                val buf = CharArray(8192)
                var total = 0
                while (true) {
                    val n = reader.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > maxBytes) {
                        throw IllegalStateException("Response exceeded 2 MB limit")
                    }
                    sb.append(buf, 0, n)
                }
            }
            return sb.toString()
        } finally {
            conn.disconnect()
        }
    }

    private fun computeFingerprint(
        signals: Map<Int, ImportedSvgIcon>,
        batDefault: ImportedSvgIcon?,
        batCharging: ImportedSvgIcon?,
        batLow: ImportedSvgIcon?,
        upstreamVersion: String?,
        totalVariations: Int
    ): String {
        val sb = StringBuilder()
        sb.append(upstreamVersion.orEmpty()).append('|').append(totalVariations).append('|')
        (0..5).forEach { lvl ->
            signals[lvl]?.let { sb.append(lvl).append(':').append(it.rawVectorXml).append('|') }
        }
        batDefault?.let { sb.append("bd:").append(it.rawVectorXml).append('|') }
        batCharging?.let { sb.append("bc:").append(it.rawVectorXml).append('|') }
        batLow?.let { sb.append("bl:").append(it.rawVectorXml).append('|') }

        val digest = MessageDigest.getInstance("SHA-256").digest(sb.toString().toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(24)
    }
}
