package dev.statuscraft.oneui9.svg

import dev.statuscraft.oneui9.model.ImportedSvgIcon
import dev.statuscraft.oneui9.model.SvgVectorPath
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.util.UUID
import kotlin.math.min

object SvgPathParser {
    private data class StyleFrame(
        val fill: String?,
        val stroke: String?,
        val strokeWidth: String?,
        val opacity: String?
    )

    private val IGNORED_TAGS = setOf("defs", "clippath", "mask", "pattern", "script", "style", "title", "desc")
    private val VIEWBOX_SPLIT_REGEX = Regex("\\s+|,")
    private const val MAX_SVG_CHARS = 512 * 1024
    private const val MAX_VECTOR_PATHS = 512

    private fun normalizeSvgColor(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val lower = trimmed.lowercase()
        if (lower == "none" || lower == "transparent") return lower
        if (lower == "currentcolor") return null
        if (trimmed.startsWith('#')) {
            return when (trimmed.length) {
                4 -> "#${trimmed[1]}${trimmed[1]}${trimmed[2]}${trimmed[2]}${trimmed[3]}${trimmed[3]}"
                5 -> "#${trimmed[4]}${trimmed[4]}${trimmed[1]}${trimmed[1]}${trimmed[2]}${trimmed[2]}${trimmed[3]}${trimmed[3]}"
                else -> trimmed
            }
        }
        return trimmed
    }

    fun parseSvg(svgText: String, filename: String, tintMode: String): ImportedSvgIcon {
        val cleaned = svgText.trim()
        require(cleaned.isNotEmpty() && cleaned.length <= MAX_SVG_CHARS) {
            "SVG exceeds supported size limit."
        }
        val factory = XmlPullParserFactory.newInstance().apply {
            isValidating = false
            runCatching { setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false) }
            runCatching { setFeature(XmlPullParser.FEATURE_VALIDATION, false) }
        }
        val parser = factory.newPullParser()
        parser.setInput(StringReader(cleaned))

        var vw = 24f
        var vh = 24f
        var viewBox = "0 0 24 24"
        val paths = mutableListOf<SvgVectorPath>()
        val styleStack = ArrayDeque<StyleFrame>()
        styleStack.addLast(StyleFrame(fill = null, stroke = null, strokeWidth = null, opacity = null))
        var ignoredDepth = 0

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT && paths.size < MAX_VECTOR_PATHS) {
            if (event == XmlPullParser.START_TAG) {
                val tag = parser.name.lowercase()
                if (ignoredDepth > 0 || tag in IGNORED_TAGS) {
                    ignoredDepth += 1
                    event = parser.next()
                    continue
                }

                val parent = styleStack.last()
                val rawFill = attr(parser, "fill") ?: attr(parser, "android:fillColor")
                val rawStroke = attr(parser, "stroke") ?: attr(parser, "android:strokeColor")
                val curFill = if (rawFill != null) normalizeSvgColor(rawFill) else parent.fill
                val curStroke = if (rawStroke != null) normalizeSvgColor(rawStroke) else parent.stroke
                val curStrokeW = attr(parser, "stroke-width") ?: attr(parser, "android:strokeWidth") ?: parent.strokeWidth
                val curOpacity = attr(parser, "opacity") ?: attr(parser, "fill-opacity") ?: attr(parser, "android:fillAlpha") ?: parent.opacity
                styleStack.addLast(StyleFrame(curFill, curStroke, curStrokeW, curOpacity))

                when (tag) {
                    "svg" -> {
                        val vb = attr(parser, "viewBox")
                        if (!vb.isNullOrBlank()) {
                            val parts = vb.trim().split(VIEWBOX_SPLIT_REGEX).mapNotNull { it.toFloatOrNull() }
                            if (parts.size == 4 && parts[2] > 0f && parts[3] > 0f) {
                                vw = parts[2]
                                vh = parts[3]
                                viewBox = "${parts[0]} ${parts[1]} ${parts[2]} ${parts[3]}"
                            }
                        } else {
                            val w = attr(parser, "width")?.replace("px", "")?.replace("dp", "")?.toFloatOrNull()
                            val h = attr(parser, "height")?.replace("px", "")?.replace("dp", "")?.toFloatOrNull()
                            if (w != null && h != null && w > 0f && h > 0f) {
                                vw = w
                                vh = h
                                viewBox = "0 0 $w $h"
                            }
                        }
                    }
                    "vector" -> {
                        val w = attr(parser, "android:viewportWidth")?.toFloatOrNull() ?: 24f
                        val h = attr(parser, "android:viewportHeight")?.toFloatOrNull() ?: 24f
                        if (w > 0f && h > 0f) {
                            vw = w
                            vh = h
                            viewBox = "0 0 $w $h"
                        }
                    }
                    "path" -> {
                        val d = (attr(parser, "d") ?: attr(parser, "android:pathData"))?.trim().orEmpty()
                        if (d.isNotEmpty()) {
                            val effectiveFill = curFill ?: if (!curStroke.isNullOrBlank() && curStroke != "none") "none" else "#FFFFFF"
                            paths.add(SvgVectorPath(d, effectiveFill, curStroke, curStrokeW, curOpacity))
                        }
                    }
                    "rect" -> {
                        val d = rectToPath(parser)
                        if (d.isNotEmpty()) {
                            val effectiveFill = curFill ?: if (!curStroke.isNullOrBlank() && curStroke != "none") "none" else "#FFFFFF"
                            paths.add(SvgVectorPath(d, effectiveFill, curStroke, curStrokeW, curOpacity))
                        }
                    }
                    "circle" -> {
                        val d = circleToPath(parser)
                        if (d.isNotEmpty()) {
                            val effectiveFill = curFill ?: if (!curStroke.isNullOrBlank() && curStroke != "none") "none" else "#FFFFFF"
                            paths.add(SvgVectorPath(d, effectiveFill, curStroke, curStrokeW, curOpacity))
                        }
                    }
                    "ellipse" -> {
                        val d = ellipseToPath(parser)
                        if (d.isNotEmpty()) {
                            val effectiveFill = curFill ?: if (!curStroke.isNullOrBlank() && curStroke != "none") "none" else "#FFFFFF"
                            paths.add(SvgVectorPath(d, effectiveFill, curStroke, curStrokeW, curOpacity))
                        }
                    }
                    "line" -> {
                        val x1 = attr(parser, "x1")?.toFloatOrNull() ?: 0f
                        val y1 = attr(parser, "y1")?.toFloatOrNull() ?: 0f
                        val x2 = attr(parser, "x2")?.toFloatOrNull() ?: 0f
                        val y2 = attr(parser, "y2")?.toFloatOrNull() ?: 0f
                        paths.add(SvgVectorPath("M$x1,$y1 L$x2,$y2", "none", curStroke ?: "#FFFFFF", curStrokeW ?: "1.8", curOpacity))
                    }
                    "polygon", "polyline" -> {
                        val d = pointsToPath(attr(parser, "points"), tag == "polygon")
                        if (d.isNotEmpty()) {
                            val effectiveFill = curFill ?: if (!curStroke.isNullOrBlank() && curStroke != "none") "none" else "#FFFFFF"
                            paths.add(SvgVectorPath(d, effectiveFill, curStroke, curStrokeW, curOpacity))
                        }
                    }
                }
            } else if (event == XmlPullParser.END_TAG) {
                if (ignoredDepth > 0) {
                    ignoredDepth -= 1
                } else if (styleStack.size > 1) {
                    styleStack.removeLast()
                }
            }
            event = parser.next()
        }

        val xml = buildVectorDrawableXml(vw, vh, paths, tintMode)
        return ImportedSvgIcon(
            id = UUID.randomUUID().toString(),
            filename = filename,
            viewBox = viewBox,
            viewportWidth = vw,
            viewportHeight = vh,
            paths = paths,
            rawVectorXml = xml,
            tintMode = tintMode
        )
    }

    fun rebuildTintMode(icon: ImportedSvgIcon, tintMode: String): ImportedSvgIcon {
        return icon.copy(
            tintMode = tintMode,
            rawVectorXml = buildVectorDrawableXml(icon.viewportWidth, icon.viewportHeight, icon.paths, tintMode)
        )
    }

    private fun attr(p: XmlPullParser, name: String): String? {
        for (i in 0 until p.attributeCount) {
            if (p.getAttributeName(i) == name) {
                return p.getAttributeValue(i)
            }
        }
        return p.getAttributeValue(null, name)
    }

    private fun rectToPath(p: XmlPullParser): String {
        val x = attr(p, "x")?.toFloatOrNull() ?: 0f
        val y = attr(p, "y")?.toFloatOrNull() ?: 0f
        val w = attr(p, "width")?.toFloatOrNull() ?: 0f
        val h = attr(p, "height")?.toFloatOrNull() ?: 0f
        if (w <= 0f || h <= 0f) return ""
        var rx = attr(p, "rx")?.toFloatOrNull() ?: 0f
        var ry = attr(p, "ry")?.toFloatOrNull() ?: 0f
        if (rx > 0f && ry == 0f) ry = rx
        if (ry > 0f && rx == 0f) rx = ry
        rx = min(rx, w / 2f)
        ry = min(ry, h / 2f)
        if (rx <= 0f || ry <= 0f) return "M$x,$y h$w v$h h-$w z"
        return "M${x + rx},$y h${w - 2 * rx} a$rx,$ry 0 0 1 $rx,$ry v${h - 2 * ry} a$rx,$ry 0 0 1 -$rx,$ry h-${w - 2 * rx} a$rx,$ry 0 0 1 -$rx,-$ry v-${h - 2 * ry} a$rx,$ry 0 0 1 $rx,-$ry z"
    }

    private fun circleToPath(p: XmlPullParser): String {
        val cx = attr(p, "cx")?.toFloatOrNull() ?: 0f
        val cy = attr(p, "cy")?.toFloatOrNull() ?: 0f
        val r = attr(p, "r")?.toFloatOrNull() ?: 0f
        if (r <= 0f) return ""
        return "M${cx - r},$cy a$r,$r 0 1,0 ${2 * r},0 a$r,$r 0 1,0 -${2 * r},0 z"
    }

    private fun ellipseToPath(p: XmlPullParser): String {
        val cx = attr(p, "cx")?.toFloatOrNull() ?: 0f
        val cy = attr(p, "cy")?.toFloatOrNull() ?: 0f
        val rx = attr(p, "rx")?.toFloatOrNull() ?: 0f
        val ry = attr(p, "ry")?.toFloatOrNull() ?: 0f
        if (rx <= 0f || ry <= 0f) return ""
        return "M${cx - rx},$cy a$rx,$ry 0 1,0 ${2 * rx},0 a$rx,$ry 0 1,0 -${2 * rx},0 z"
    }

    private fun pointsToPath(pointsRaw: String?, close: Boolean): String {
        if (pointsRaw.isNullOrBlank()) return ""
        val nums = pointsRaw.trim().split(Regex("[\\s,]+")).mapNotNull { it.toFloatOrNull() }
        if (nums.size < 4) return ""
        val sb = StringBuilder("M${nums[0]},${nums[1]}")
        var i = 2
        while (i + 1 < nums.size) {
            sb.append(" L${nums[i]},${nums[i + 1]}")
            i += 2
        }
        if (close) sb.append(" Z")
        return sb.toString()
    }

    private fun escapeXmlAttr(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            when (ch) {
                '&' -> sb.append("&amp;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&apos;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun buildVectorDrawableXml(
        vw: Float,
        vh: Float,
        paths: List<SvgVectorPath>,
        tintMode: String
    ): String {
        val pathNodes = paths.joinToString("\n") { p ->
            val hasStroke = !p.stroke.isNullOrBlank() && p.stroke != "none"
            val hasFill = !p.fill.isNullOrBlank() && p.fill != "none"
            val fillAttr = if (tintMode == "monochrome") {
                if (hasFill || !hasStroke) "android:fillColor=\"#FFFFFFFF\"" else ""
            } else {
                val fill = p.fill?.takeUnless { it.equals("currentColor", ignoreCase = true) } ?: "#FFFFFFFF"
                if (fill == "none") "" else "android:fillColor=\"${escapeXmlAttr(fill)}\""
            }
            val strokeAttr = if (hasStroke) {
                val sc = if (tintMode == "monochrome") {
                    "#FFFFFFFF"
                } else {
                    p.stroke?.takeUnless { it.equals("currentColor", ignoreCase = true) } ?: "#FFFFFFFF"
                }
                val sw = p.strokeWidth ?: "1.8"
                " android:strokeColor=\"${escapeXmlAttr(sc)}\" android:strokeWidth=\"${escapeXmlAttr(sw)}\""
            } else {
                ""
            }
            "    <path $fillAttr$strokeAttr android:pathData=\"${escapeXmlAttr(p.d)}\" />"
        }
        return """<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp"
    android:height="24dp"
    android:viewportWidth="$vw"
    android:viewportHeight="$vh">
$pathNodes
</vector>"""
    }
}
