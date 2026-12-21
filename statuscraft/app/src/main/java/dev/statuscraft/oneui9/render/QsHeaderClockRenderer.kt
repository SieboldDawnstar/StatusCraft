package dev.statuscraft.oneui9.render

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.text.TextPaint
import dev.statuscraft.oneui9.model.QuickSettingsHeaderClockConfig
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Shared native Canvas renderer for the Custom Quick Settings Header Clock & Date.
 * Used identically by both the live QS overlay banner and the in-app live preview so
 * typography, gradients, analog hands, accent splits, positioning, and sizing are 100% WYSIWYG.
 */
class QsHeaderClockRenderer(context: Context) {

    private val appContext: Context = context.applicationContext

    private val clockPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        isDither = true
    }
    private val accentPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        isDither = true
    }
    private val datePaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        isDither = true
    }
    private val shapePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        isDither = true
    }
    private val tempRectF = RectF()
    private val calendar = Calendar.getInstance()
    private val reusableDate = Date()

    private val sansSerifTypeface: Typeface by lazy {
        Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val sansSerifCondensedTypeface: Typeface by lazy {
        Typeface.create("sans-serif-condensed", Typeface.NORMAL)
    }
    private val weightedTypefaceCache = object : LinkedHashMap<String, Typeface>(24, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Typeface>?): Boolean =
            size > 24
    }
    private val colorCache = object : LinkedHashMap<String, Int>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>?): Boolean =
            size > 32
    }
    private val failedColors = LinkedHashSet<String>()
    private val dateFormatCache = object : LinkedHashMap<String, SimpleDateFormat>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SimpleDateFormat>?): Boolean =
            size > 16
    }

    private var cachedCustomFontPath: String = ""
    private var cachedCustomTypeface: Typeface? = null

    private var cachedClockGradKey: Long = 0L
    private var cachedClockShader: LinearGradient? = null

    private var cachedDateGradKey: Long = 0L
    private var cachedDateShader: LinearGradient? = null

    fun currentMinuteBucket(): Long = System.currentTimeMillis() / 60_000L

    private fun resolveSafeFontFile(path: String): File? {
        if (path.isBlank()) return null
        return try {
            val baseDir = appContext.filesDir.canonicalFile
            val candidate = File(path).canonicalFile
            val prefix = baseDir.path + File.separator
            if (!candidate.path.startsWith(prefix)) return null
            if (!candidate.name.startsWith(FONT_FILE_PREFIX)) return null
            if (!candidate.exists() || !candidate.isFile) return null
            if (candidate.length() !in 12L..MAX_FONT_BYTES) return null
            candidate
        } catch (_: Throwable) {
            null
        }
    }

    private fun resolveBaseTypeface(hc: QuickSettingsHeaderClockConfig): Typeface {
        val customPath = hc.customFontPath.trim()
        if (customPath.isNotEmpty()) {
            if (customPath != cachedCustomFontPath) {
                cachedCustomFontPath = customPath
                weightedTypefaceCache.clear()
                cachedCustomTypeface = resolveSafeFontFile(customPath)?.let { file ->
                    try {
                        Typeface.createFromFile(file)
                    } catch (_: Throwable) {
                        null
                    }
                }
            }
            cachedCustomTypeface?.let { return it }
        } else if (cachedCustomFontPath.isNotEmpty() || cachedCustomTypeface != null) {
            cachedCustomFontPath = ""
            cachedCustomTypeface = null
            weightedTypefaceCache.clear()
        }
        return when (hc.style) {
            "editorial_serif" -> Typeface.SERIF
            "minimal_mono" -> Typeface.MONOSPACE
            "stacked_bold" -> sansSerifCondensedTypeface
            "oneui_clean" -> sansSerifTypeface
            else -> sansSerifTypeface
        }
    }

    private fun resolveWeightedTypeface(
        base: Typeface,
        weight: Int,
        italic: Boolean = false
    ): Typeface {
        val clamped = weight.coerceIn(300, 800)
        val key = "${System.identityHashCode(base)}|$clamped|$italic"
        weightedTypefaceCache[key]?.let { return it }
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Typeface.create(base, clamped, italic)
        } else {
            val style = when {
                clamped >= 600 && italic -> Typeface.BOLD_ITALIC
                clamped >= 600 -> Typeface.BOLD
                italic -> Typeface.ITALIC
                else -> Typeface.NORMAL
            }
            Typeface.create(base, style)
        }
        weightedTypefaceCache[key] = resolved
        return resolved
    }

    private fun parseSafeColor(hex: String, fallback: Int): Int {
        val trimmed = hex.trim()
        if (trimmed.isEmpty()) return fallback
        colorCache[trimmed]?.let { return it }
        if (failedColors.contains(trimmed)) return fallback
        return try {
            Color.parseColor(trimmed).also { colorCache[trimmed] = it }
        } catch (_: Throwable) {
            if (failedColors.size >= 32) {
                val it = failedColors.iterator()
                if (it.hasNext()) {
                    it.next()
                    it.remove()
                }
            }
            failedColors.add(trimmed)
            fallback
        }
    }

    private fun resolveClockColors(
        hc: QuickSettingsHeaderClockConfig,
        isDarkShade: Boolean
    ): Pair<Int, Int> {
        return when (hc.colorMode) {
            "material_you" -> {
                val startRes = if (isDarkShade) android.R.color.system_accent1_200 else android.R.color.system_accent1_700
                val endRes = if (isDarkShade) android.R.color.system_accent1_50 else android.R.color.system_accent1_900
                val c1 = try {
                    appContext.getColor(startRes)
                } catch (_: Throwable) {
                    if (isDarkShade) 0xFF9AA4C4.toInt() else 0xFF334155.toInt()
                }
                val c2 = try {
                    appContext.getColor(endRes)
                } catch (_: Throwable) {
                    if (isDarkShade) Color.WHITE else 0xFF0F172A.toInt()
                }
                c1 to c2
            }
            "solid" -> {
                val c = parseSafeColor(hc.colorEnd, Color.WHITE)
                c to c
            }
            else -> {
                val c1 = parseSafeColor(hc.colorStart, 0xFF9AA4C4.toInt())
                val c2 = parseSafeColor(hc.colorEnd, Color.WHITE)
                c1 to c2
            }
        }
    }

    private data class AccentPalette(
        val primary: Int,
        val accent1: Int,
        val accent3: Int
    )

    private fun resolveAccentPalette(
        hc: QuickSettingsHeaderClockConfig,
        isDarkShade: Boolean
    ): AccentPalette {
        return when (hc.colorMode) {
            "material_you" -> {
                val primary = if (isDarkShade) Color.WHITE else 0xFF0F172A.toInt()
                val accent1Res = if (isDarkShade) android.R.color.system_accent1_300 else android.R.color.system_accent1_700
                val accent3Res = if (isDarkShade) android.R.color.system_accent3_300 else android.R.color.system_accent3_600
                val accent1 = try {
                    appContext.getColor(accent1Res)
                } catch (_: Throwable) {
                    if (isDarkShade) 0xFF93C5FD.toInt() else 0xFF1D4ED8.toInt()
                }
                val accent3 = try {
                    appContext.getColor(accent3Res)
                } catch (_: Throwable) {
                    if (isDarkShade) 0xFFC4B5FD.toInt() else 0xFF6D28D9.toInt()
                }
                AccentPalette(primary = primary, accent1 = accent1, accent3 = accent3)
            }
            "solid" -> {
                val primary = parseSafeColor(hc.colorEnd, Color.WHITE)
                val accent = parseSafeColor(hc.dateColor, primary)
                AccentPalette(primary = primary, accent1 = accent, accent3 = accent)
            }
            else -> {
                val accent1 = parseSafeColor(hc.colorStart, 0xFF9AA4C4.toInt())
                val primary = parseSafeColor(hc.colorEnd, Color.WHITE)
                val accent3 = if (!hc.dateUseGradient) {
                    parseSafeColor(hc.dateColor, accent1)
                } else {
                    accent1
                }
                AccentPalette(primary = primary, accent1 = accent1, accent3 = accent3)
            }
        }
    }

    private fun safeFormat(pattern: String, now: Date, fallback: String): String {
        return try {
            val locale = Locale.getDefault()
            val tz = java.util.TimeZone.getDefault()
            val key = "${locale.toLanguageTag()}|${tz.id}|$pattern"
            val sdf = dateFormatCache[key] ?: SimpleDateFormat(pattern, locale).also {
                dateFormatCache[key] = it
            }
            sdf.timeZone = tz
            sdf.format(now)
        } catch (_: Throwable) {
            fallback
        }
    }

    private fun formatTime(hc: QuickSettingsHeaderClockConfig, now: Date): String {
        val pattern = when {
            hc.use24Hour -> "HH:mm"
            hc.showAmPm -> "h:mm a"
            else -> "h:mm"
        }
        return safeFormat(pattern, now, "6:16 PM").uppercase(Locale.getDefault())
    }

    private fun formatDate(hc: QuickSettingsHeaderClockConfig, now: Date): String {
        val pattern = when (hc.dateFormat) {
            "eeee_mmm_d" -> "EEEE, MMM d"
            "mmm_d" -> "MMM d"
            "eee_d_mmm" -> "EEE, d MMM"
            "d_mmmm" -> "d MMMM"
            else -> "EEE, MMM d"
        }
        return safeFormat(pattern, now, "Fri, Mar 17")
    }

    private fun applyDropShadow(
        paint: Paint,
        hc: QuickSettingsHeaderClockConfig,
        density: Float,
        isDarkShade: Boolean,
        radiusDp: Float = 2.5f,
        dyDp: Float = 1.0f,
        darkAlpha: Int = 145,
        lightAlpha: Int = 60
    ) {
        if (hc.dropShadow) {
            paint.setShadowLayer(
                radiusDp * density,
                0f,
                dyDp * density,
                if (isDarkShade) Color.argb(darkAlpha, 0, 0, 0) else Color.argb(lightAlpha, 0, 0, 0)
            )
        } else {
            paint.clearShadowLayer()
        }
    }

    private fun resolveAlignedStartX(
        alignment: String,
        bannerWidthPx: Float,
        contentWidthPx: Float,
        offsetXPx: Float,
        density: Float
    ): Float {
        return when (alignment) {
            "center" -> ((bannerWidthPx - contentWidthPx) / 2f) + (offsetXPx - 20f * density)
            "right" -> (bannerWidthPx - offsetXPx - contentWidthPx).coerceAtLeast(4f * density)
            else -> offsetXPx
        }
    }

    private fun withAlpha(color: Int, alphaFraction: Float): Int {
        val baseA = Color.alpha(color)
        val outA = (baseA * alphaFraction.coerceIn(0f, 1f)).toInt().coerceIn(0, 255)
        return Color.argb(outA, Color.red(color), Color.green(color), Color.blue(color))
    }

    fun draw(
        canvas: Canvas,
        bannerWidthPx: Float,
        bannerHeightPx: Float,
        density: Float,
        hc: QuickSettingsHeaderClockConfig,
        isDarkShade: Boolean,
        sampleDate: Date? = null
    ) {
        if (!hc.enabled || bannerWidthPx <= 0f || bannerHeightPx <= 0f) return

        val now = sampleDate ?: reusableDate.apply { time = System.currentTimeMillis() }
        val baseTf = resolveBaseTypeface(hc)
        val effectiveClockWeight = when {
            hc.customFontPath.isNotBlank() -> hc.fontWeight
            hc.style == "stacked_bold" -> (hc.fontWeight + 150).coerceIn(600, 800)
            else -> hc.fontWeight
        }
        val effectiveDateWeight = (effectiveClockWeight - 60).coerceIn(300, 700)

        val scaleX = when {
            hc.customFontPath.isNotBlank() -> 1.0f
            hc.style == "cyber_gradient" -> 1.08f
            hc.style == "stacked_bold" -> 0.96f
            else -> 1.0f
        }
        val extraTracking = when {
            hc.customFontPath.isNotBlank() -> 0f
            hc.style == "cyber_gradient" -> 0.025f
            hc.style == "minimal_mono" -> 0.04f
            else -> 0f
        }

        val clockTextSizePx = hc.clockSizeSp.coerceIn(18, 56) * density
        val dateTextSizePx = hc.dateSizeSp.coerceIn(10, 24) * density
        val offsetXPx = hc.offsetXDp.coerceIn(0, 160) * density
        val offsetYPx = hc.offsetYDp.coerceIn(4, 160) * density

        when (hc.layoutStyle) {
            "split_divider" -> drawSplitDividerClock(
                canvas, bannerWidthPx, density, hc, isDarkShade, now,
                baseTf, effectiveClockWeight, scaleX, extraTracking,
                clockTextSizePx, dateTextSizePx, offsetXPx, offsetYPx
            )
            "accent_inline" -> drawAccentInlineClock(
                canvas, bannerWidthPx, density, hc, isDarkShade, now,
                baseTf, effectiveClockWeight, scaleX, extraTracking,
                clockTextSizePx, dateTextSizePx, offsetXPx, offsetYPx
            )
            "analog_dial" -> drawAnalogDialClock(
                canvas, bannerWidthPx, density, hc, isDarkShade, now,
                baseTf, effectiveClockWeight, scaleX, extraTracking,
                clockTextSizePx, dateTextSizePx, offsetXPx, offsetYPx
            )
            "dot_seconds" -> drawDotSecondsClock(
                canvas, bannerWidthPx, density, hc, isDarkShade, now,
                baseTf, effectiveClockWeight, effectiveDateWeight, scaleX, extraTracking,
                clockTextSizePx, dateTextSizePx, offsetXPx, offsetYPx
            )
            "italic_overlap" -> drawItalicOverlapClock(
                canvas, bannerWidthPx, density, hc, isDarkShade, now,
                baseTf, effectiveClockWeight, scaleX, extraTracking,
                clockTextSizePx, dateTextSizePx, offsetXPx, offsetYPx
            )
            else -> drawClassicStackedClock(
                canvas, bannerWidthPx, density, hc, isDarkShade, now,
                baseTf, effectiveClockWeight, effectiveDateWeight, scaleX, extraTracking,
                clockTextSizePx, dateTextSizePx, offsetXPx, offsetYPx
            )
        }
    }

    private fun drawClassicStackedClock(
        canvas: Canvas,
        bannerWidthPx: Float,
        density: Float,
        hc: QuickSettingsHeaderClockConfig,
        isDarkShade: Boolean,
        now: Date,
        baseTf: Typeface,
        effectiveClockWeight: Int,
        effectiveDateWeight: Int,
        scaleX: Float,
        extraTracking: Float,
        clockTextSizePx: Float,
        dateTextSizePx: Float,
        offsetXPx: Float,
        offsetYPx: Float
    ) {
        val timeText = formatTime(hc, now)
        val dateText = if (hc.showDate) formatDate(hc, now) else ""

        clockPaint.reset()
        clockPaint.isAntiAlias = true
        clockPaint.isSubpixelText = true
        clockPaint.isDither = true
        clockPaint.typeface = resolveWeightedTypeface(baseTf, effectiveClockWeight)
        clockPaint.textSize = clockTextSizePx
        clockPaint.textScaleX = scaleX
        clockPaint.letterSpacing = (hc.letterSpacingEm + extraTracking).coerceIn(-0.04f, 0.22f)
        clockPaint.textAlign = Paint.Align.LEFT
        applyDropShadow(clockPaint, hc, density, isDarkShade)

        val timeWidth = clockPaint.measureText(timeText).coerceAtLeast(1f)
        val clockFm = clockPaint.fontMetrics
        val clockAscent = -clockFm.ascent
        val clockDescent = clockFm.descent

        val timeStartX = resolveAlignedStartX(hc.alignment, bannerWidthPx, timeWidth, offsetXPx, density)
        val timeBaselineY = offsetYPx + clockAscent

        val (cStart, cEnd) = resolveClockColors(hc, isDarkShade)
        applyClockFillOrGradient(clockPaint, hc, timeStartX, timeStartX + timeWidth, cStart, cEnd)

        canvas.drawText(timeText, timeStartX, timeBaselineY, clockPaint)
        clockPaint.shader = null

        if (dateText.isNotEmpty()) {
            datePaint.reset()
            datePaint.isAntiAlias = true
            datePaint.isSubpixelText = true
            datePaint.isDither = true
            datePaint.typeface = resolveWeightedTypeface(baseTf, effectiveDateWeight)
            datePaint.textSize = dateTextSizePx
            datePaint.textScaleX = scaleX
            datePaint.letterSpacing = ((hc.letterSpacingEm + extraTracking) * 0.85f).coerceIn(-0.03f, 0.18f)
            datePaint.textAlign = Paint.Align.LEFT
            applyDropShadow(datePaint, hc, density, isDarkShade, radiusDp = 2.0f, dyDp = 0.8f, darkAlpha = 135, lightAlpha = 50)

            val dateWidth = datePaint.measureText(dateText).coerceAtLeast(1f)
            val dateFm = datePaint.fontMetrics
            val dateIndentPx = hc.dateIndentDp.coerceIn(0, 32) * density
            val dateGapPx = hc.dateGapDp.coerceIn(-4, 24) * density

            val dateStartX = when (hc.alignment) {
                "center" -> (timeStartX + (timeWidth - dateWidth) / 2f)
                "right" -> (timeStartX + timeWidth - dateWidth - dateIndentPx).coerceAtLeast(4f * density)
                else -> timeStartX + dateIndentPx
            }
            val dateBaselineY = timeBaselineY + clockDescent + dateGapPx - dateFm.ascent

            if (hc.dateUseGradient && hc.colorMode != "solid" && cStart != cEnd) {
                applyDateGradient(datePaint, dateStartX, dateStartX + dateWidth, cStart, cEnd)
            } else {
                datePaint.shader = null
                datePaint.color = if (hc.colorMode == "material_you") {
                    cStart
                } else {
                    parseSafeColor(hc.dateColor, 0xFFCBD5E1.toInt())
                }
            }

            canvas.drawText(dateText, dateStartX, dateBaselineY, datePaint)
            datePaint.shader = null
        }
    }

    /**
     * Header Clock Style 1 (Split Accent Divider):
     * Bold hh:mm / HH:mm with 2-digit hour in accent1 and :mm in primary,
     * followed by a rounded vertical accent3 pill divider and a 2-line bold date (EEEE / dd MMMM).
     */
    private fun drawSplitDividerClock(
        canvas: Canvas,
        bannerWidthPx: Float,
        density: Float,
        hc: QuickSettingsHeaderClockConfig,
        isDarkShade: Boolean,
        now: Date,
        baseTf: Typeface,
        effectiveClockWeight: Int,
        scaleX: Float,
        extraTracking: Float,
        clockTextSizePx: Float,
        dateTextSizePx: Float,
        offsetXPx: Float,
        offsetYPx: Float
    ) {
        val palette = resolveAccentPalette(hc, isDarkShade)
        val hourText = safeFormat(if (hc.use24Hour) "HH" else "hh", now, "09")
        val minText = safeFormat(":mm", now, ":41")
        val dayLine = safeFormat("EEEE", now, "Tuesday")
        val dateLine = safeFormat("dd MMMM", now, "08 December")

        val boldClockTf = resolveWeightedTypeface(baseTf, effectiveClockWeight.coerceAtLeast(600))
        val boldDateTf = resolveWeightedTypeface(baseTf, effectiveClockWeight.coerceAtLeast(600))

        clockPaint.reset()
        clockPaint.isAntiAlias = true
        clockPaint.isSubpixelText = true
        clockPaint.isDither = true
        clockPaint.typeface = boldClockTf
        clockPaint.textSize = clockTextSizePx
        clockPaint.textScaleX = scaleX
        clockPaint.letterSpacing = (hc.letterSpacingEm + extraTracking).coerceIn(-0.04f, 0.22f)
        clockPaint.textAlign = Paint.Align.LEFT
        clockPaint.color = palette.primary
        applyDropShadow(clockPaint, hc, density, isDarkShade)

        accentPaint.set(clockPaint)
        accentPaint.color = palette.accent1

        val hourW = accentPaint.measureText(hourText)
        val minW = clockPaint.measureText(minText)
        val timeW = hourW + minW
        val clockFm = clockPaint.fontMetrics
        val clockAscent = -clockFm.ascent
        val clockCapH = clockTextSizePx * 0.74f

        datePaint.reset()
        datePaint.isAntiAlias = true
        datePaint.isSubpixelText = true
        datePaint.isDither = true
        datePaint.typeface = boldDateTf
        datePaint.textSize = dateTextSizePx
        datePaint.textScaleX = scaleX
        datePaint.letterSpacing = ((hc.letterSpacingEm + extraTracking) * 0.6f).coerceIn(-0.02f, 0.16f)
        datePaint.textAlign = Paint.Align.LEFT
        datePaint.color = palette.primary
        applyDropShadow(datePaint, hc, density, isDarkShade, radiusDp = 2.0f, dyDp = 0.8f, darkAlpha = 135, lightAlpha = 50)

        val scaleFactor = (hc.clockSizeSp / 40f).coerceIn(0.65f, 1.35f)
        val barWidthPx = (4f * density * scaleFactor).coerceIn(2.5f * density, 5.5f * density)
        val barMarginPx = (8f * density * scaleFactor) + (hc.dateIndentDp.coerceIn(0, 32) * 0.35f * density)
        val dateColW = if (hc.showDate) max(datePaint.measureText(dayLine), datePaint.measureText(dateLine)) else 0f
        val totalW = if (hc.showDate) timeW + barMarginPx * 2f + barWidthPx + dateColW else timeW

        val startX = resolveAlignedStartX(hc.alignment, bannerWidthPx, totalW, offsetXPx, density)
        val timeBaselineY = offsetYPx + clockAscent

        canvas.drawText(hourText, startX, timeBaselineY, accentPaint)
        canvas.drawText(minText, startX + hourW, timeBaselineY, clockPaint)

        if (hc.showDate) {
            val visualTop = timeBaselineY - clockCapH
            val visualBottom = timeBaselineY + clockFm.descent * 0.18f
            val visualCenterY = (visualTop + visualBottom) / 2f

            val barLeft = startX + timeW + barMarginPx
            val barH = (visualBottom - visualTop).coerceAtLeast(dateTextSizePx * 1.9f)
            val barTop = visualCenterY - barH / 2f
            shapePaint.reset()
            shapePaint.isAntiAlias = true
            shapePaint.style = Paint.Style.FILL
            shapePaint.color = palette.accent3
            applyDropShadow(shapePaint, hc, density, isDarkShade, radiusDp = 2.0f, dyDp = 0.8f, darkAlpha = 120, lightAlpha = 45)
            tempRectF.set(barLeft, barTop, barLeft + barWidthPx, barTop + barH)
            canvas.drawRoundRect(tempRectF, barWidthPx / 2f, barWidthPx / 2f, shapePaint)

            val dateX = barLeft + barWidthPx + barMarginPx
            val dateFm = datePaint.fontMetrics
            val lineHeight = (-dateFm.ascent + dateFm.descent)
            val lineGapPx = (hc.dateGapDp.coerceIn(-4, 24) * density)
            val blockH = lineHeight * 2f + lineGapPx
            val line1Baseline = visualCenterY - blockH / 2f - dateFm.ascent
            val line2Baseline = line1Baseline + lineHeight + lineGapPx

            canvas.drawText(dayLine, dateX, line1Baseline, datePaint)
            canvas.drawText(dateLine, dateX, line2Baseline, datePaint)
        }
    }

    /**
     * Header Clock Style 3 (Accent Hour + Inline Caps Date):
     * Bold h / HH in accent1 + :mm in primary, paired with a bottom-aligned
     * wide-tracked uppercase date (EEE d MMM) right beside the time.
     */
    private fun drawAccentInlineClock(
        canvas: Canvas,
        bannerWidthPx: Float,
        density: Float,
        hc: QuickSettingsHeaderClockConfig,
        isDarkShade: Boolean,
        now: Date,
        baseTf: Typeface,
        effectiveClockWeight: Int,
        scaleX: Float,
        extraTracking: Float,
        clockTextSizePx: Float,
        dateTextSizePx: Float,
        offsetXPx: Float,
        offsetYPx: Float
    ) {
        val palette = resolveAccentPalette(hc, isDarkShade)
        val hourText = safeFormat(if (hc.use24Hour) "HH" else "h", now, "9")
        val minText = safeFormat(":mm", now, ":41")
        val inlineDate = safeFormat("EEE d MMM", now, "TUE 8 DEC").uppercase(Locale.getDefault())

        val boldTf = resolveWeightedTypeface(baseTf, effectiveClockWeight.coerceAtLeast(600))

        clockPaint.reset()
        clockPaint.isAntiAlias = true
        clockPaint.isSubpixelText = true
        clockPaint.isDither = true
        clockPaint.typeface = boldTf
        clockPaint.textSize = clockTextSizePx
        clockPaint.textScaleX = scaleX
        clockPaint.letterSpacing = (hc.letterSpacingEm + extraTracking).coerceIn(-0.04f, 0.22f)
        clockPaint.textAlign = Paint.Align.LEFT
        clockPaint.color = palette.primary
        applyDropShadow(clockPaint, hc, density, isDarkShade)

        accentPaint.set(clockPaint)
        accentPaint.color = palette.accent1

        val hourW = accentPaint.measureText(hourText)
        val minW = clockPaint.measureText(minText)
        val timeW = hourW + minW
        val clockFm = clockPaint.fontMetrics

        datePaint.reset()
        datePaint.isAntiAlias = true
        datePaint.isSubpixelText = true
        datePaint.isDither = true
        datePaint.typeface = boldTf
        datePaint.textSize = dateTextSizePx
        datePaint.textScaleX = scaleX
        datePaint.letterSpacing = (hc.letterSpacingEm + 0.10f).coerceIn(0.04f, 0.24f)
        datePaint.textAlign = Paint.Align.LEFT
        datePaint.color = palette.primary
        applyDropShadow(datePaint, hc, density, isDarkShade, radiusDp = 2.0f, dyDp = 0.8f, darkAlpha = 135, lightAlpha = 50)

        val dateGapStartPx = (8f * density) + (hc.dateIndentDp.coerceIn(0, 32) * 0.5f * density)
        val dateW = if (hc.showDate) datePaint.measureText(inlineDate) else 0f
        val totalW = if (hc.showDate) timeW + dateGapStartPx + dateW else timeW

        val startX = resolveAlignedStartX(hc.alignment, bannerWidthPx, totalW, offsetXPx, density)
        val timeBaselineY = offsetYPx - clockFm.ascent

        canvas.drawText(hourText, startX, timeBaselineY, accentPaint)
        canvas.drawText(minText, startX + hourW, timeBaselineY, clockPaint)

        if (hc.showDate) {
            val dateBaselineY = timeBaselineY - (2.5f * density) + (hc.dateGapDp.coerceIn(-4, 24) * 0.5f * density)
            canvas.drawText(inlineDate, startX + timeW + dateGapStartPx, dateBaselineY, datePaint)
        }
    }

    /**
     * Header Clock Style 4 (Analog Dial + Split Date):
     * Crisp circular AnalogClock dial with live hour, minute, and accent second hands,
     * paired with a vertically centered 2-line bold date (accent1 EEEE / primary dd MMMM).
     */
    private fun drawAnalogDialClock(
        canvas: Canvas,
        bannerWidthPx: Float,
        density: Float,
        hc: QuickSettingsHeaderClockConfig,
        isDarkShade: Boolean,
        now: Date,
        baseTf: Typeface,
        effectiveClockWeight: Int,
        scaleX: Float,
        extraTracking: Float,
        clockTextSizePx: Float,
        dateTextSizePx: Float,
        offsetXPx: Float,
        offsetYPx: Float
    ) {
        val palette = resolveAccentPalette(hc, isDarkShade)
        val dayLine = safeFormat("EEEE", now, "Tuesday")
        val dateLine = safeFormat("dd MMMM", now, "08 December")

        val dialDiameterPx = (clockTextSizePx * 1.34f).coerceIn(34f * density, 76f * density)
        val radius = dialDiameterPx / 2f

        val boldDateTf = resolveWeightedTypeface(baseTf, effectiveClockWeight.coerceAtLeast(600))
        datePaint.reset()
        datePaint.isAntiAlias = true
        datePaint.isSubpixelText = true
        datePaint.isDither = true
        datePaint.typeface = boldDateTf
        datePaint.textSize = dateTextSizePx
        datePaint.textScaleX = scaleX
        datePaint.letterSpacing = ((hc.letterSpacingEm + extraTracking) * 0.6f).coerceIn(-0.02f, 0.16f)
        datePaint.textAlign = Paint.Align.LEFT
        applyDropShadow(datePaint, hc, density, isDarkShade, radiusDp = 2.0f, dyDp = 0.8f, darkAlpha = 135, lightAlpha = 50)

        val gapPx = (8f * density) + (hc.dateIndentDp.coerceIn(0, 32) * 0.5f * density)
        val dateColW = if (hc.showDate) max(datePaint.measureText(dayLine), datePaint.measureText(dateLine)) else 0f
        val totalW = if (hc.showDate) dialDiameterPx + gapPx + dateColW else dialDiameterPx

        val startX = resolveAlignedStartX(hc.alignment, bannerWidthPx, totalW, offsetXPx, density)
        val cx = startX + radius
        val cy = offsetYPx + radius

        // Subtle translucent face fill
        shapePaint.reset()
        shapePaint.isAntiAlias = true
        shapePaint.style = Paint.Style.FILL
        shapePaint.color = withAlpha(palette.primary, if (isDarkShade) 0.12f else 0.08f)
        applyDropShadow(shapePaint, hc, density, isDarkShade, radiusDp = 2.5f, dyDp = 1.0f, darkAlpha = 120, lightAlpha = 45)
        canvas.drawCircle(cx, cy, radius, shapePaint)

        // Outer dial ring
        val ringStroke = (1.6f * density * (dialDiameterPx / (48f * density))).coerceIn(1.2f * density, 2.4f * density)
        shapePaint.clearShadowLayer()
        shapePaint.style = Paint.Style.STROKE
        shapePaint.strokeWidth = ringStroke
        shapePaint.color = withAlpha(palette.primary, 0.85f)
        canvas.drawCircle(cx, cy, radius - ringStroke / 2f, shapePaint)

        // 12 hour tick markers
        shapePaint.strokeCap = Paint.Cap.ROUND
        for (i in 0 until 12) {
            val angleRad = Math.toRadians((i * 30.0) - 90.0)
            val isCardinal = (i % 3 == 0)
            val outerR = radius - ringStroke * 1.9f
            val innerR = outerR - (if (isCardinal) radius * 0.17f else radius * 0.09f)
            shapePaint.strokeWidth = if (isCardinal) ringStroke * 1.05f else ringStroke * 0.7f
            shapePaint.color = if (isCardinal) palette.accent1 else withAlpha(palette.primary, 0.48f)
            canvas.drawLine(
                cx + (cos(angleRad) * innerR).toFloat(),
                cy + (sin(angleRad) * innerR).toFloat(),
                cx + (cos(angleRad) * outerR).toFloat(),
                cy + (sin(angleRad) * outerR).toFloat(),
                shapePaint
            )
        }

        // Live hands
        calendar.timeZone = java.util.TimeZone.getDefault()
        calendar.time = now
        val hour = calendar.get(Calendar.HOUR)
        val minute = calendar.get(Calendar.MINUTE)
        val second = calendar.get(Calendar.SECOND)

        val hourAngle = Math.toRadians(((hour + minute / 60.0) * 30.0) - 90.0)
        val minAngle = Math.toRadians(((minute + second / 60.0) * 6.0) - 90.0)
        val secAngle = Math.toRadians((second * 6.0) - 90.0)

        // Hour hand
        shapePaint.color = palette.primary
        shapePaint.strokeWidth = (2.7f * density * (dialDiameterPx / (48f * density))).coerceIn(1.8f * density, 3.6f * density)
        canvas.drawLine(
            cx,
            cy,
            cx + (cos(hourAngle) * radius * 0.46f).toFloat(),
            cy + (sin(hourAngle) * radius * 0.46f).toFloat(),
            shapePaint
        )

        // Minute hand
        shapePaint.strokeWidth = (1.9f * density * (dialDiameterPx / (48f * density))).coerceIn(1.3f * density, 2.6f * density)
        canvas.drawLine(
            cx,
            cy,
            cx + (cos(minAngle) * radius * 0.68f).toFloat(),
            cy + (sin(minAngle) * radius * 0.68f).toFloat(),
            shapePaint
        )

        // Accent second hand
        shapePaint.color = palette.accent1
        shapePaint.strokeWidth = (1.15f * density * (dialDiameterPx / (48f * density))).coerceIn(0.9f * density, 1.8f * density)
        canvas.drawLine(
            cx - (cos(secAngle) * radius * 0.16f).toFloat(),
            cy - (sin(secAngle) * radius * 0.16f).toFloat(),
            cx + (cos(secAngle) * radius * 0.74f).toFloat(),
            cy + (sin(secAngle) * radius * 0.74f).toFloat(),
            shapePaint
        )

        // Center hub dot
        shapePaint.style = Paint.Style.FILL
        shapePaint.color = palette.accent1
        canvas.drawCircle(cx, cy, (2.6f * density * (dialDiameterPx / (48f * density))).coerceIn(1.8f * density, 3.6f * density), shapePaint)
        shapePaint.color = palette.primary
        canvas.drawCircle(cx, cy, (1.1f * density * (dialDiameterPx / (48f * density))).coerceIn(0.8f * density, 1.6f * density), shapePaint)

        // Vertically centered 2-line date (accent1 weekday + primary dd MMMM)
        if (hc.showDate) {
            val dateX = startX + dialDiameterPx + gapPx
            val dateFm = datePaint.fontMetrics
            val lineHeight = -dateFm.ascent + dateFm.descent
            val lineGapPx = hc.dateGapDp.coerceIn(-4, 24) * density
            val blockH = lineHeight * 2f + lineGapPx
            val line1Baseline = cy - blockH / 2f - dateFm.ascent
            val line2Baseline = line1Baseline + lineHeight + lineGapPx

            datePaint.color = palette.accent1
            canvas.drawText(dayLine, dateX, line1Baseline, datePaint)

            datePaint.color = palette.primary
            canvas.drawText(dateLine, dateX, line2Baseline, datePaint)
        }
    }

    /**
     * Header Clock Style 5 (Dot Time + Faded Seconds):
     * Clean hh.mm. / HH.mm. paired with bottom-aligned translucent live seconds (ss at 40% alpha).
     */
    private fun drawDotSecondsClock(
        canvas: Canvas,
        bannerWidthPx: Float,
        density: Float,
        hc: QuickSettingsHeaderClockConfig,
        isDarkShade: Boolean,
        now: Date,
        baseTf: Typeface,
        effectiveClockWeight: Int,
        effectiveDateWeight: Int,
        scaleX: Float,
        extraTracking: Float,
        clockTextSizePx: Float,
        dateTextSizePx: Float,
        offsetXPx: Float,
        offsetYPx: Float
    ) {
        val mainTimeText = safeFormat(if (hc.use24Hour) "HH.mm." else "hh.mm.", now, "09.41.")
        val secText = safeFormat("ss", now, "24").uppercase(Locale.getDefault())
        val (cStart, cEnd) = resolveClockColors(hc, isDarkShade)

        clockPaint.reset()
        clockPaint.isAntiAlias = true
        clockPaint.isSubpixelText = true
        clockPaint.isDither = true
        clockPaint.typeface = resolveWeightedTypeface(baseTf, effectiveClockWeight)
        clockPaint.textSize = clockTextSizePx
        clockPaint.textScaleX = scaleX
        clockPaint.letterSpacing = (hc.letterSpacingEm + extraTracking).coerceIn(-0.04f, 0.22f)
        clockPaint.textAlign = Paint.Align.LEFT
        applyDropShadow(clockPaint, hc, density, isDarkShade)

        val secSizePx = (clockTextSizePx * 0.625f).coerceIn(11f * density, 34f * density)
        accentPaint.reset()
        accentPaint.isAntiAlias = true
        accentPaint.isSubpixelText = true
        accentPaint.isDither = true
        accentPaint.typeface = resolveWeightedTypeface(baseTf, effectiveClockWeight)
        accentPaint.textSize = secSizePx
        accentPaint.textScaleX = scaleX
        accentPaint.letterSpacing = (hc.letterSpacingEm + 0.10f).coerceIn(0.04f, 0.24f)
        accentPaint.textAlign = Paint.Align.LEFT
        accentPaint.color = withAlpha(cEnd, 0.42f)
        applyDropShadow(accentPaint, hc, density, isDarkShade, radiusDp = 1.6f, dyDp = 0.6f, darkAlpha = 95, lightAlpha = 35)

        val mainW = clockPaint.measureText(mainTimeText).coerceAtLeast(1f)
        val secW = accentPaint.measureText(secText)
        val totalW = mainW + secW
        val clockFm = clockPaint.fontMetrics

        val startX = resolveAlignedStartX(hc.alignment, bannerWidthPx, totalW, offsetXPx, density)
        val timeBaselineY = offsetYPx - clockFm.ascent

        applyClockFillOrGradient(clockPaint, hc, startX, startX + mainW, cStart, cEnd)
        canvas.drawText(mainTimeText, startX, timeBaselineY, clockPaint)
        clockPaint.shader = null

        val secBaselineY = timeBaselineY - (1.5f * density)
        canvas.drawText(secText, startX + mainW, secBaselineY, accentPaint)

        if (hc.showDate) {
            val dateText = formatDate(hc, now)
            datePaint.reset()
            datePaint.isAntiAlias = true
            datePaint.isSubpixelText = true
            datePaint.isDither = true
            datePaint.typeface = resolveWeightedTypeface(baseTf, effectiveDateWeight)
            datePaint.textSize = dateTextSizePx
            datePaint.textScaleX = scaleX
            datePaint.letterSpacing = ((hc.letterSpacingEm + extraTracking) * 0.85f).coerceIn(-0.03f, 0.18f)
            datePaint.textAlign = Paint.Align.LEFT
            applyDropShadow(datePaint, hc, density, isDarkShade, radiusDp = 2.0f, dyDp = 0.8f, darkAlpha = 135, lightAlpha = 50)

            val dateW = datePaint.measureText(dateText)
            val dateFm = datePaint.fontMetrics
            val dateIndentPx = hc.dateIndentDp.coerceIn(0, 32) * density
            val dateGapPx = hc.dateGapDp.coerceIn(-4, 24) * density
            val dateStartX = when (hc.alignment) {
                "center" -> startX + (totalW - dateW) / 2f
                "right" -> (startX + totalW - dateW - dateIndentPx).coerceAtLeast(4f * density)
                else -> startX + dateIndentPx
            }
            val dateBaselineY = timeBaselineY + clockFm.descent + dateGapPx - dateFm.ascent

            if (hc.dateUseGradient && hc.colorMode != "solid" && cStart != cEnd) {
                applyDateGradient(datePaint, dateStartX, dateStartX + dateW, cStart, cEnd)
            } else {
                datePaint.shader = null
                datePaint.color = if (hc.colorMode == "material_you") {
                    cStart
                } else {
                    parseSafeColor(hc.dateColor, 0xFFCBD5E1.toInt())
                }
            }
            canvas.drawText(dateText, dateStartX, dateBaselineY, datePaint)
            datePaint.shader = null
        }
    }

    /**
     * Header Clock Style 7 (Italic Overlap):
     * Semi-transparent bold-italic hh (primary) + mm (accent1) backdrop layer at 60% alpha,
     * overlaid on the lower-right by a crisp full-opacity bold date (MMMM dd / dd MMMM).
     */
    private fun drawItalicOverlapClock(
        canvas: Canvas,
        bannerWidthPx: Float,
        density: Float,
        hc: QuickSettingsHeaderClockConfig,
        isDarkShade: Boolean,
        now: Date,
        baseTf: Typeface,
        effectiveClockWeight: Int,
        scaleX: Float,
        extraTracking: Float,
        clockTextSizePx: Float,
        dateTextSizePx: Float,
        offsetXPx: Float,
        offsetYPx: Float
    ) {
        val palette = resolveAccentPalette(hc, isDarkShade)
        val hourText = safeFormat(if (hc.use24Hour) "HH " else "hh ", now, "09 ")
        val minText = safeFormat("mm", now, "41")
        val overlapDate = safeFormat(if (hc.use24Hour) "dd MMMM" else "MMMM dd", now, "December 08")

        val italicBoldTf = resolveWeightedTypeface(baseTf, effectiveClockWeight.coerceAtLeast(650), italic = true)
        val boldDateTf = resolveWeightedTypeface(baseTf, effectiveClockWeight.coerceAtLeast(650), italic = false)

        clockPaint.reset()
        clockPaint.isAntiAlias = true
        clockPaint.isSubpixelText = true
        clockPaint.isDither = true
        clockPaint.typeface = italicBoldTf
        clockPaint.textSize = clockTextSizePx
        clockPaint.textScaleX = scaleX
        clockPaint.letterSpacing = (hc.letterSpacingEm + extraTracking).coerceIn(-0.04f, 0.22f)
        clockPaint.textAlign = Paint.Align.LEFT
        clockPaint.color = withAlpha(palette.primary, 0.60f)
        applyDropShadow(clockPaint, hc, density, isDarkShade, radiusDp = 2.0f, dyDp = 0.8f, darkAlpha = 100, lightAlpha = 35)

        accentPaint.set(clockPaint)
        accentPaint.color = withAlpha(palette.accent1, 0.60f)

        val hourW = clockPaint.measureText(hourText)
        val pullInPx = 4f * density * (hc.clockSizeSp / 30f).coerceIn(0.65f, 1.4f)
        val minXOffset = (hourW - pullInPx).coerceAtLeast(hourW * 0.72f)
        val minW = accentPaint.measureText(minText)
        val timeTotalW = minXOffset + minW
        val clockFm = clockPaint.fontMetrics

        datePaint.reset()
        datePaint.isAntiAlias = true
        datePaint.isSubpixelText = true
        datePaint.isDither = true
        datePaint.typeface = boldDateTf
        datePaint.textSize = dateTextSizePx
        datePaint.textScaleX = scaleX
        datePaint.letterSpacing = ((hc.letterSpacingEm + extraTracking) * 0.6f).coerceIn(-0.02f, 0.16f)
        datePaint.textAlign = Paint.Align.LEFT
        datePaint.color = palette.primary
        applyDropShadow(datePaint, hc, density, isDarkShade, radiusDp = 2.5f, dyDp = 1.0f, darkAlpha = 165, lightAlpha = 65)

        val scaleFactor = (hc.clockSizeSp / 30f).coerceIn(0.7f, 1.4f)
        val dateShiftXPx = (48f * density * scaleFactor) + ((hc.dateIndentDp - 6) * density)
        val dateW = if (hc.showDate) datePaint.measureText(overlapDate) else 0f
        val compositeW = if (hc.showDate) max(timeTotalW, dateShiftXPx + dateW) else timeTotalW

        val startX = resolveAlignedStartX(hc.alignment, bannerWidthPx, compositeW, offsetXPx, density)
        val timeBaselineY = offsetYPx - clockFm.ascent

        canvas.drawText(hourText, startX, timeBaselineY, clockPaint)
        canvas.drawText(minText, startX + minXOffset, timeBaselineY, accentPaint)

        if (hc.showDate) {
            val dateFm = datePaint.fontMetrics
            val dateTopOffsetPx = (18f * density * scaleFactor) + (hc.dateGapDp.coerceIn(-4, 24) * density)
            val dateBaselineY = offsetYPx + dateTopOffsetPx - dateFm.ascent
            canvas.drawText(overlapDate, startX + dateShiftXPx, dateBaselineY, datePaint)
        }
    }

    private fun applyClockFillOrGradient(
        paint: TextPaint,
        hc: QuickSettingsHeaderClockConfig,
        startX: Float,
        endX: Float,
        cStart: Int,
        cEnd: Int
    ) {
        if (hc.colorMode == "solid" || cStart == cEnd) {
            paint.shader = null
            paint.color = cEnd
        } else {
            var key = startX.toBits().toLong()
            key = key * 31L + endX.toBits().toLong()
            key = key * 31L + cStart.toLong()
            key = key * 31L + cEnd.toLong()
            if (cachedClockShader == null || cachedClockGradKey != key) {
                cachedClockGradKey = key
                cachedClockShader = LinearGradient(
                    startX,
                    0f,
                    endX,
                    0f,
                    cStart,
                    cEnd,
                    Shader.TileMode.CLAMP
                )
            }
            paint.color = Color.WHITE
            paint.shader = cachedClockShader
        }
    }

    private fun applyDateGradient(
        paint: TextPaint,
        startX: Float,
        endX: Float,
        cStart: Int,
        cEnd: Int
    ) {
        var dKey = startX.toBits().toLong()
        dKey = dKey * 31L + endX.toBits().toLong()
        dKey = dKey * 31L + cStart.toLong()
        dKey = dKey * 31L + cEnd.toLong()
        if (cachedDateShader == null || cachedDateGradKey != dKey) {
            cachedDateGradKey = dKey
            cachedDateShader = LinearGradient(
                startX,
                0f,
                endX,
                0f,
                cStart,
                cEnd,
                Shader.TileMode.CLAMP
            )
        }
        paint.color = Color.WHITE
        paint.shader = cachedDateShader
    }

    companion object {
        const val FONT_FILE_PREFIX = "qs_header_clock_font_"
        private const val MAX_FONT_BYTES = 6L * 1024L * 1024L

        fun needsSecondTicker(hc: QuickSettingsHeaderClockConfig): Boolean {
            return hc.enabled && (hc.layoutStyle == "dot_seconds" || hc.layoutStyle == "analog_dial")
        }

        fun layoutDisplayName(layoutStyle: String): String = when (layoutStyle) {
            "split_divider" -> "Split Divider"
            "accent_inline" -> "Accent Inline"
            "analog_dial" -> "Analog Dial"
            "dot_seconds" -> "Dot Seconds"
            "italic_overlap" -> "Italic Overlap"
            else -> "Classic Stacked"
        }

        fun importCustomFontFromUri(context: Context, uri: Uri): Pair<String, String>? {
            return try {
                val rawName = try {
                    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    }
                } catch (_: Throwable) {
                    null
                }?.takeIf { it.isNotBlank() } ?: "custom_clock_font.ttf"

                val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > MAX_FONT_BYTES) return null
                        out.write(buf, 0, n)
                    }
                    out.toByteArray()
                } ?: return null

                if (bytes.size < 12) return null
                val validMagic =
                    (bytes[0] == 0x00.toByte() && bytes[1] == 0x01.toByte() && bytes[2] == 0x00.toByte() && bytes[3] == 0x00.toByte()) ||
                        (bytes[0] == 'O'.code.toByte() && bytes[1] == 'T'.code.toByte() && bytes[2] == 'T'.code.toByte() && bytes[3] == 'O'.code.toByte()) ||
                        (bytes[0] == 't'.code.toByte() && bytes[1] == 'r'.code.toByte() && bytes[2] == 'u'.code.toByte() && bytes[3] == 'e'.code.toByte()) ||
                        (bytes[0] == 't'.code.toByte() && bytes[1] == 't'.code.toByte() && bytes[2] == 'c'.code.toByte() && bytes[3] == 'f'.code.toByte())
                if (!validMagic) return null

                val lowerName = rawName.lowercase(Locale.US)
                val ext = when {
                    lowerName.endsWith(".otf") -> "otf"
                    lowerName.endsWith(".ttc") -> "ttc"
                    else -> "ttf"
                }
                val dest = File(context.filesDir, "${FONT_FILE_PREFIX}${System.currentTimeMillis()}.$ext")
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
                    return null
                }
                context.filesDir.listFiles()?.forEach { old ->
                    if (old.isFile && old.name.startsWith(FONT_FILE_PREFIX) && old.absolutePath != dest.absolutePath) {
                        runCatching { old.delete() }
                    }
                }
                dest.absolutePath to rawName.take(64)
            } catch (_: Throwable) {
                null
            }
        }
    }
}
