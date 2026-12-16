package dev.statuscraft.oneui9.overlay

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.view.WindowInsets
import android.view.WindowManager
import dev.statuscraft.oneui9.model.QuickSettingsHeaderBannerConfig
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Computes DPI-adaptive and SystemUI-measured cutout bounds for One UI's top-right
 * Quick Panel action buttons (Edit, Power, Settings) so the QS Header Banner cutout
 * aligns accurately across different Screen Zoom / Minimum Width DPI settings while
 * keeping all 4 manual sliders available for fine-tuning.
 */
object QsCutoutAligner {

    data class CutoutMetrics(
        val topDp: Int,
        val widthDp: Int,
        val heightDp: Int,
        val rightMarginDp: Int,
        val statusBarDp: Int,
        val displayWidthDp: Int,
        val sourceSummary: String,
        val detectedButtonCount: Int = 0,
        val leftMarginDp: Int? = null,
        val leftWidthDp: Int? = null,
        val leftHeightDp: Int? = null
    )

    data class HierarchyParseResult(
        val metrics: CutoutMetrics?,
        val errorMessage: String? = null,
        val note: String? = null
    )

    private data class UiNodeInfo(
        val resourceId: String,
        val contentDesc: String,
        val text: String,
        val className: String,
        val clickable: Boolean,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int
    ) {
        val width: Int get() = right - left
        val height: Int get() = bottom - top
        val centerY: Float get() = (top + bottom) / 2f
    }

    private val ATTR_REGEX = Regex("([a-zA-Z0-9_-]+)=\"([^\"]*)\"")
    private val BOUNDS_REGEX = Regex("\\[(\\d+),(\\d+)\\]\\[(\\d+),(\\d+)\\]")

    private val ACTION_BUTTON_ID_KEYWORDS = listOf(
        "edit_button",
        "qs_edit",
        "pm_lite",
        "power_button",
        "power_off",
        "settings_button",
        "header_settings",
        "more_button",
        "search_button",
        "multi_user_switch",
        "mum_button"
    )

    private val ACTION_BUTTON_DESC_KEYWORDS = listOf(
        "edit",
        "power",
        "settings",
        "setting",
        "more options",
        "search"
    )

    private val ACTION_CONTAINER_ID_KEYWORDS = listOf(
        "sec_qs_buttons_container",
        "qs_buttons_container",
        "buttons_container",
        "header_buttons_container",
        "button_container"
    )

    fun resolveDisplayMetrics(context: Context): Triple<Float, Int, Int> {
        val dm = context.resources.displayMetrics
        val density = dm.density.coerceAtLeast(1f)
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        val (wPx, hPx) = if (wm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val b = wm.currentWindowMetrics.bounds
                b.width() to b.height()
            } catch (_: Throwable) {
                dm.widthPixels to dm.heightPixels
            }
        } else {
            dm.widthPixels to dm.heightPixels
        }
        return Triple(density, wPx.coerceAtLeast(320), hPx.coerceAtLeast(320))
    }

    fun resolveStatusBarHeightPx(context: Context): Int {
        val dm = context.resources.displayMetrics
        val density = dm.density.coerceAtLeast(1f)
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        if (wm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val metrics = wm.currentWindowMetrics
                val sysBarTop = metrics.windowInsets
                    .getInsetsIgnoringVisibility(WindowInsets.Type.statusBars())
                    .top
                val cutoutTop = metrics.windowInsets.displayCutout?.safeInsetTop ?: 0
                val inset = maxOf(sysBarTop, cutoutTop)
                if (inset > 0) return inset
            } catch (_: Throwable) {
            }
        }
        val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        if (resId > 0) {
            try {
                val px = context.resources.getDimensionPixelSize(resId)
                if (px > 0) return px
            } catch (_: Throwable) {
            }
        }
        return (38f * density).roundToInt()
    }

    private data class CutoutCacheKey(
        val densityDpi: Int,
        val displayWPx: Int,
        val displayHPx: Int,
        val statusBarPx: Int,
        val orientation: Int
    )

    @Volatile
    private var cachedDpiCutoutEntry: Pair<CutoutCacheKey, CutoutMetrics>? = null

    /**
     * Reads optional dimension resources directly from `com.android.systemui` (no extra
     * permissions required) to refine button height and right edge padding on Samsung One UI.
     */
    private fun readSystemUiDimenDp(
        sysUiRes: android.content.res.Resources?,
        density: Float,
        candidateNames: List<String>
    ): Float? {
        if (sysUiRes == null) return null
        for (name in candidateNames) {
            try {
                val id = sysUiRes.getIdentifier(name, "dimen", "com.android.systemui")
                if (id != 0) {
                    val px = sysUiRes.getDimension(id)
                    if (px > 0f) {
                        return px / density
                    }
                }
            } catch (_: Throwable) {
            }
        }
        return null
    }

    /**
     * Computes DPI- and camera-cutout-aware One UI header button cutout metrics.
     * Anchors vertical position (Y) to the live physical camera-cutout / status-bar height
     * converted to current dp so changing Screen Zoom or Minimum Width keeps the cutout aligned.
     */
    fun computeDpiAlignedCutout(context: Context): CutoutMetrics {
        val (density, displayWPx, displayHPx) = resolveDisplayMetrics(context)
        val statusBarPx = resolveStatusBarHeightPx(context)
        val orientation = context.resources.configuration.orientation
        val cacheKey = CutoutCacheKey(
            densityDpi = context.resources.displayMetrics.densityDpi,
            displayWPx = displayWPx,
            displayHPx = displayHPx,
            statusBarPx = statusBarPx,
            orientation = orientation
        )
        cachedDpiCutoutEntry?.let { (key, metrics) ->
            if (key == cacheKey) return metrics
        }

        val statusBarDp = (statusBarPx / density).roundToInt().coerceIn(22, 68)
        val displayWidthDp = (displayWPx / density).roundToInt().coerceAtLeast(300)
        val isLandscape = orientation == Configuration.ORIENTATION_LANDSCAPE

        val sysUiRes = try {
            context.packageManager.getResourcesForApplication("com.android.systemui")
        } catch (_: Throwable) {
            null
        }

        // Calibrated to Samsung One UI Quick Panel geometry (at ~40dp status bar -> 72dp top, 115dp W, 40dp H, 19dp R)
        val sysBtnHeightDp = readSystemUiDimenDp(
            sysUiRes,
            density,
            listOf(
                "sec_qs_buttons_container_height",
                "sec_qs_header_button_size",
                "qs_header_button_size",
                "sec_qs_button_size"
            )
        )?.takeIf { it in 30f..52f }

        val sysRightMarginDp = readSystemUiDimenDp(
            sysUiRes,
            density,
            listOf(
                "sec_qs_buttons_container_margin_end",
                "sec_qs_header_side_padding",
                "sec_qs_panel_side_padding",
                "notification_side_paddings"
            )
        )?.takeIf { it in 10f..28f }

        val heightDp = (sysBtnHeightDp?.roundToInt() ?: 40).coerceIn(28, 56)
        val widthDp = (heightDp * 2.88f).roundToInt().coerceIn(96, 172)
        val rightMarginDp = (sysRightMarginDp?.roundToInt() ?: 19).coerceIn(8, 34)

        val headerGapDp = if (isLandscape) 20 else 32
        val topDp = (statusBarDp + headerGapDp).coerceIn(28, 120)

        val resTag = if (sysBtnHeightDp != null || sysRightMarginDp != null) {
            "One UI SystemUI + ${displayWidthDp}dp width (${statusBarDp}dp status bar)"
        } else {
            "${displayWidthDp}dp screen width · ${statusBarDp}dp status bar"
        }

        val result = CutoutMetrics(
            topDp = topDp,
            widthDp = widthDp,
            heightDp = heightDp,
            rightMarginDp = rightMarginDp,
            statusBarDp = statusBarDp,
            displayWidthDp = displayWidthDp,
            sourceSummary = resTag
        )
        cachedDpiCutoutEntry = cacheKey to result
        return result
    }

    /**
     * Resolves the effective cutout bounds used by QuickSettingsOverlayService.
     * When `autoAlignCutout` is enabled, live DPI-aware metrics are used automatically;
     * otherwise the user's fine-tuned slider values are honored verbatim.
     */
    fun resolveEffectiveCutout(
        context: Context,
        hb: QuickSettingsHeaderBannerConfig
    ): CutoutMetrics {
        if (hb.autoAlignCutout) {
            return computeDpiAlignedCutout(context)
        }
        val (density, displayWPx, _) = resolveDisplayMetrics(context)
        val statusBarDp = (resolveStatusBarHeightPx(context) / density).roundToInt().coerceIn(22, 68)
        val displayWidthDp = (displayWPx / density).roundToInt().coerceAtLeast(300)
        return CutoutMetrics(
            topDp = hb.cutoutTopDp.coerceIn(28, 120),
            widthDp = hb.cutoutWidthDp.coerceIn(60, 280),
            heightDp = hb.cutoutHeightDp.coerceIn(24, 80),
            rightMarginDp = hb.cutoutRightMarginDp.coerceIn(0, 40),
            statusBarDp = statusBarDp,
            displayWidthDp = displayWidthDp,
            sourceSummary = "Manual / Calibrated"
        )
    }

    /**
     * Parses `com.android.systemui` accessibility/UI-automator XML nodes dumped via Shizuku
     * while the Quick Panel is open, returning pixel-accurate dp bounds for the Edit / Power /
     * Settings header button cluster.
     */
    fun parseSystemUiHierarchy(rawOutput: String, context: Context): HierarchyParseResult {
        val trimmed = rawOutput.trim()
        if (trimmed.isEmpty() || trimmed.contains("SC_NO_SYSTEMUI")) {
            return HierarchyParseResult(
                metrics = null,
                errorMessage = "Quick Settings wasn't open when the 5s timer ended. Pull down the full Quick Panel before the countdown reaches 0 and try again."
            )
        }
        if (trimmed.startsWith("SC_DUMP_ERR:")) {
            val detail = trimmed.removePrefix("SC_DUMP_ERR:").trim().take(120)
            return HierarchyParseResult(
                metrics = null,
                errorMessage = "Could not inspect Quick Settings UI${if (detail.isNotBlank()) " ($detail)" else ""}. Hold the Quick Panel steady for 1 second before the countdown ends."
            )
        }

        val (density, displayWPx, displayHPx) = resolveDisplayMetrics(context)
        val statusBarPx = resolveStatusBarHeightPx(context)
        val statusBarDp = (statusBarPx / density).roundToInt().coerceIn(22, 68)
        val displayWidthDp = (displayWPx / density).roundToInt().coerceAtLeast(300)

        val nodes = mutableListOf<UiNodeInfo>()
        for (line in trimmed.lineSequence()) {
            if (!line.contains("bounds=")) continue
            val attrs = HashMap<String, String>(8)
            for (m in ATTR_REGEX.findAll(line)) {
                attrs[m.groupValues[1]] = m.groupValues[2]
            }
            val pkg = attrs["package"].orEmpty()
            if (pkg.isNotEmpty() && pkg != "com.android.systemui") continue
            val boundsRaw = attrs["bounds"] ?: continue
            val bm = BOUNDS_REGEX.find(boundsRaw) ?: continue
            val l = bm.groupValues[1].toIntOrNull() ?: continue
            val t = bm.groupValues[2].toIntOrNull() ?: continue
            val r = bm.groupValues[3].toIntOrNull() ?: continue
            val b = bm.groupValues[4].toIntOrNull() ?: continue
            if (r <= l || b <= t) continue
            nodes.add(
                UiNodeInfo(
                    resourceId = attrs["resource-id"].orEmpty().lowercase(),
                    contentDesc = attrs["content-desc"].orEmpty().lowercase(),
                    text = attrs["text"].orEmpty().trim(),
                    className = attrs["class"].orEmpty().lowercase(),
                    clickable = attrs["clickable"] == "true",
                    left = l,
                    top = t,
                    right = r,
                    bottom = b
                )
            )
        }

        if (nodes.isEmpty()) {
            return HierarchyParseResult(
                metrics = null,
                errorMessage = "No Quick Settings header nodes were captured. Pull down the full Quick Panel before the countdown ends."
            )
        }

        val minTopPx = (16f * density).roundToInt()
        val maxBottomPx = minOf((displayHPx * 0.36f).roundToInt(), (220f * density).roundToInt())
        val minLeftPx = (displayWPx * 0.35f).roundToInt()
        val minIconPx = (18f * density).roundToInt()
        val maxIconPx = (78f * density).roundToInt()

        // Priority 1: Individual Edit / Power / Settings header icon buttons by resource-id or content-desc
        val namedCandidates = nodes.filter { n ->
            n.top >= minTopPx &&
                n.bottom <= maxBottomPx &&
                n.left >= minLeftPx &&
                n.width in minIconPx..maxIconPx &&
                n.height in minIconPx..maxIconPx &&
                (ACTION_BUTTON_ID_KEYWORDS.any { n.resourceId.contains(it) } ||
                    (n.clickable && ACTION_BUTTON_DESC_KEYWORDS.any { n.contentDesc.contains(it) }))
        }

        val matchedRow = selectBestHorizontalRow(namedCandidates, density)
        if (matchedRow.isNotEmpty()) {
            val minL = matchedRow.minOf { it.left }
            val minT = matchedRow.minOf { it.top }
            val maxR = matchedRow.maxOf { it.right }
            val maxB = matchedRow.maxOf { it.bottom }

            val topDp = (minT / density).roundToInt().coerceIn(28, 120)
            val heightDp = ((maxB - minT) / density).roundToInt().coerceIn(24, 80)
            val rawWidthDp = ((maxR - minL) / density).roundToInt()
            val rightMarginDp = ((displayWPx - maxR) / density).roundToInt().coerceIn(0, 40)

            // If user only had Notification Shade open (1 icon: Settings gear), align Y, H & Right
            // accurately and estimate 3-button Quick Panel width from the measured icon size.
            val singleShadeIcon = matchedRow.size == 1 && rawWidthDp < 65
            val finalWidthDp = if (singleShadeIcon) {
                (rawWidthDp * 2.9f).roundToInt().coerceIn(96, 172)
            } else {
                rawWidthDp.coerceIn(60, 280)
            }
            val leftBounds = detectLeftDateClockBounds(nodes, minT, maxB, minL, density)
            val leftNote = if (leftBounds != null) " + date/clock" else ""
            val note = if (singleShadeIcon) {
                "Measured Settings icon$leftNote from Notification Shade — aligned Y, height & right edge (estimated 3-button width). Pull down full Quick Panel to measure all 3 icons."
            } else {
                "Measured ${matchedRow.size} Quick Panel header buttons$leftNote at ${displayWidthDp}dp width"
            }

            return HierarchyParseResult(
                metrics = CutoutMetrics(
                    topDp = topDp,
                    widthDp = finalWidthDp,
                    heightDp = heightDp,
                    rightMarginDp = rightMarginDp,
                    statusBarDp = statusBarDp,
                    displayWidthDp = displayWidthDp,
                    sourceSummary = "Shizuku UI-Tree (${matchedRow.size} buttons)",
                    detectedButtonCount = matchedRow.size,
                    leftMarginDp = leftBounds?.first,
                    leftWidthDp = leftBounds?.second,
                    leftHeightDp = leftBounds?.third
                ),
                note = note
            )
        }

        // Priority 2: Direct One UI button container match
        val containerCandidates = nodes.filter { n ->
            n.top >= minTopPx &&
                n.bottom <= maxBottomPx &&
                n.left >= minLeftPx &&
                n.width in (56f * density).roundToInt()..(260f * density).roundToInt() &&
                n.height in (22f * density).roundToInt()..(76f * density).roundToInt() &&
                ACTION_CONTAINER_ID_KEYWORDS.any { n.resourceId.contains(it) }
        }.sortedBy { it.width }

        val container = containerCandidates.firstOrNull()
        if (container != null) {
            val topDp = (container.top / density).roundToInt().coerceIn(28, 120)
            val heightDp = (container.height / density).roundToInt().coerceIn(24, 80)
            val widthDp = (container.width / density).roundToInt().coerceIn(60, 280)
            val rightMarginDp = ((displayWPx - container.right) / density).roundToInt().coerceIn(0, 40)
            val leftBounds = detectLeftDateClockBounds(nodes, container.top, container.bottom, container.left, density)
            return HierarchyParseResult(
                metrics = CutoutMetrics(
                    topDp = topDp,
                    widthDp = widthDp,
                    heightDp = heightDp,
                    rightMarginDp = rightMarginDp,
                    statusBarDp = statusBarDp,
                    displayWidthDp = displayWidthDp,
                    sourceSummary = "Shizuku UI-Tree (Header Container)",
                    detectedButtonCount = 3,
                    leftMarginDp = leftBounds?.first,
                    leftWidthDp = leftBounds?.second,
                    leftHeightDp = leftBounds?.third
                ),
                note = "Measured Quick Panel header button container${if (leftBounds != null) " + date/clock" else ""} at ${displayWidthDp}dp width"
            )
        }

        // Priority 3: Language-agnostic geometric cluster of clickable top-right icon buttons
        val geoCandidates = nodes.filter { n ->
            n.clickable &&
                n.top >= minTopPx &&
                n.bottom <= maxBottomPx &&
                n.left >= (displayWPx * 0.45f).roundToInt() &&
                n.width in (22f * density).roundToInt()..(68f * density).roundToInt() &&
                n.height in (22f * density).roundToInt()..(68f * density).roundToInt()
        }
        val geoRow = selectBestHorizontalRow(geoCandidates, density)
        if (geoRow.isNotEmpty()) {
            val minL = geoRow.minOf { it.left }
            val minT = geoRow.minOf { it.top }
            val maxR = geoRow.maxOf { it.right }
            val maxB = geoRow.maxOf { it.bottom }
            val topDp = (minT / density).roundToInt().coerceIn(28, 120)
            val heightDp = ((maxB - minT) / density).roundToInt().coerceIn(24, 80)
            val rawWidthDp = ((maxR - minL) / density).roundToInt()
            val rightMarginDp = ((displayWPx - maxR) / density).roundToInt().coerceIn(0, 40)
            val singleShadeIcon = geoRow.size == 1 && rawWidthDp < 65
            val finalWidthDp = if (singleShadeIcon) {
                (rawWidthDp * 2.9f).roundToInt().coerceIn(96, 172)
            } else {
                rawWidthDp.coerceIn(60, 280)
            }
            val leftBounds = detectLeftDateClockBounds(nodes, minT, maxB, minL, density)
            return HierarchyParseResult(
                metrics = CutoutMetrics(
                    topDp = topDp,
                    widthDp = finalWidthDp,
                    heightDp = heightDp,
                    rightMarginDp = rightMarginDp,
                    statusBarDp = statusBarDp,
                    displayWidthDp = displayWidthDp,
                    sourceSummary = "Shizuku Geometry (${geoRow.size} icons)",
                    detectedButtonCount = geoRow.size,
                    leftMarginDp = leftBounds?.first,
                    leftWidthDp = leftBounds?.second,
                    leftHeightDp = leftBounds?.third
                ),
                note = "Measured ${geoRow.size} top-right header icon(s)${if (leftBounds != null) " + date/clock" else ""} by layout geometry"
            )
        }

        return HierarchyParseResult(
            metrics = null,
            errorMessage = "Could not locate Edit / Power / Settings buttons. Make sure the full Quick Panel is expanded before the 5s countdown finishes."
        )
    }

    /**
     * Groups candidate icon nodes into horizontal rows (same Y center within 20dp)
     * and returns the topmost right-aligned row with the most distinct buttons.
     */
    private fun selectBestHorizontalRow(candidates: List<UiNodeInfo>, density: Float): List<UiNodeInfo> {
        if (candidates.isEmpty()) return emptyList()
        val yTolerancePx = 20f * density
        val rows = mutableListOf<MutableList<UiNodeInfo>>()
        for (node in candidates.sortedBy { it.top }) {
            val targetRow = rows.firstOrNull { row ->
                val avgCy = row.map { it.centerY }.average().toFloat()
                abs(node.centerY - avgCy) <= yTolerancePx
            }
            if (targetRow != null) {
                // Deduplicate nested wrapper + child ImageView occupying the same icon rect
                val duplicate = targetRow.indexOfFirst { existing ->
                    abs(existing.left - node.left) <= 10f * density &&
                        abs(existing.right - node.right) <= 10f * density
                }
                if (duplicate >= 0) {
                    // Keep the tighter inner button or larger touch box consistently (prefer clickable)
                    val prev = targetRow[duplicate]
                    if (node.clickable && !prev.clickable) {
                        targetRow[duplicate] = node
                    }
                } else {
                    targetRow.add(node)
                }
            } else {
                rows.add(mutableListOf(node))
            }
        }
        // Prefer the topmost row that has >= 2 buttons; otherwise the topmost single-button row
        val multiRows = rows.filter { it.size >= 2 }
        val chosen = if (multiRows.isNotEmpty()) {
            multiRows.minByOrNull { row -> row.minOf { it.top } } ?: multiRows.first()
        } else {
            rows.minByOrNull { row -> row.minOf { it.top } } ?: return emptyList()
        }
        // Keep contiguous right-side buttons (ignore stray left-side icon on the same row)
        val sortedByRight = chosen.sortedByDescending { it.right }
        val maxGapPx = 36f * density
        val cluster = mutableListOf(sortedByRight.first())
        for (i in 1 until sortedByRight.size) {
            val next = sortedByRight[i]
            val currentLeft = cluster.last().left
            if (currentLeft - next.right <= maxGapPx && cluster.size < 4) {
                cluster.add(next)
            }
        }
        return cluster
    }

    /**
     * Locates visible left-side Date / Clock TextView(s) sitting on the same header row as the
     * right-side action buttons, returning (leftMarginDp, leftWidthDp, leftHeightDp) with snug padding.
     */
    private fun detectLeftDateClockBounds(
        nodes: List<UiNodeInfo>,
        rowTopPx: Int,
        rowBottomPx: Int,
        rightClusterLeftPx: Int,
        density: Float
    ): Triple<Int, Int, Int>? {
        val rowCenterY = (rowTopPx + rowBottomPx) / 2f
        val yTolPx = 22f * density
        val maxRightPx = (rightClusterLeftPx - 10f * density).roundToInt()
        if (maxRightPx <= (32f * density).roundToInt()) return null

        val textNodes = nodes.filter { n ->
            n.text.isNotEmpty() &&
                n.right <= maxRightPx &&
                n.width in (14f * density).roundToInt()..(240f * density).roundToInt() &&
                n.height in (10f * density).roundToInt()..(52f * density).roundToInt() &&
                abs(n.centerY - rowCenterY) <= yTolPx &&
                (n.className.contains("textview") ||
                    n.resourceId.contains("date") ||
                    n.resourceId.contains("clock"))
        }
        if (textNodes.isEmpty()) return null

        val minL = textNodes.minOf { it.left }
        val maxR = textNodes.maxOf { it.right }
        val minT = textNodes.minOf { it.top }
        val maxB = textNodes.maxOf { it.bottom }

        val padXDp = 10f
        val padYDp = 5f
        val leftMarginDp = ((minL / density) - padXDp).roundToInt().coerceIn(0, 140)
        val leftWidthDp = (((maxR - minL) / density) + padXDp * 2f).roundToInt().coerceIn(44, 220)
        val leftHeightDp = (((maxB - minT) / density) + padYDp * 2f).roundToInt().coerceIn(18, 52)
        return Triple(leftMarginDp, leftWidthDp, leftHeightDp)
    }
}
