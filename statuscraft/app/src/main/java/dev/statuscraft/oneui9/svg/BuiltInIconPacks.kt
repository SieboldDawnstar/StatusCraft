package dev.statuscraft.oneui9.svg

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.LruCache
import androidx.core.graphics.PathParser
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Clean-room original StatusCraft vector icon packs (Velo, Plush, Halo, Slate, Pulse).
 * All geometry paths are original mathematical vector designs authored specifically for
 * StatusCraft Studio's 120Hz status bar & preview renderer.
 *
 * Paths are parsed once and cached so live redraws remain allocation-free.
 */
object BuiltInIconPacks {

    data class AlphaGradient(
        val startX: Float,
        val startY: Float,
        val endX: Float,
        val endY: Float,
        val startAlpha: Float,
        val endAlpha: Float
    )

    data class VectorLayer(
        val pathData: String,
        val fill: Boolean = false,
        val fillAlpha: Float = 1f,
        val stroke: Boolean = false,
        val strokeWidth: Float = 2.1f,
        val strokeAlpha: Float = 1f,
        val roundCap: Boolean = true,
        val evenOdd: Boolean = false,
        val gradient: AlphaGradient? = null,
        val rotation: Float = 0f,
        val pivotX: Float = 0f,
        val pivotY: Float = 0f
    )

    data class VectorGlyph(
        val viewportWidth: Float,
        val viewportHeight: Float,
        val layers: List<VectorLayer>
    )

    data class BuiltInPackSpec(
        val id: String,
        val displayName: String,
        val batteryStyleId: String,
        val batteryLabel: String,
        val subtitle: String,
        val credit: String,
        val signalLevels: Map<Int, VectorGlyph>,
        val wifiLevels: Map<Int, VectorGlyph>,
        val systemIcons: Map<String, VectorGlyph>,
        val emblem: VectorGlyph,
        val glyphTint: Int? = null
    )

    fun tintPaintFor(spec: BuiltInPackSpec?, base: Paint): Paint {
        val tint = spec?.glyphTint ?: return base
        return Paint(base).apply { color = tint }
    }

    private val pathCache = ConcurrentHashMap<String, Path>()
    private val gradientCache = LruCache<String, LinearGradient>(64)
    private val glyphFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glyphStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun cachedPath(pathData: String, evenOdd: Boolean = false): Path? {
        val key = if (evenOdd) "eo:$pathData" else pathData
        pathCache[key]?.let { return it }
        return try {
            val parsed = PathParser.createPathFromPathData(pathData) ?: return null
            if (evenOdd) parsed.fillType = Path.FillType.EVEN_ODD
            pathCache[key] = parsed
            parsed
        } catch (_: Throwable) {
            null
        }
    }

    private fun cachedLinearGradient(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        startColor: Int,
        endColor: Int
    ): LinearGradient {
        val key = "$startX,$startY,$endX,$endY,$startColor,$endColor"
        synchronized(gradientCache) {
            gradientCache.get(key)?.let { return it }
        }
        val grad = LinearGradient(
            startX, startY, endX, endY,
            startColor,
            endColor,
            Shader.TileMode.CLAMP
        )
        synchronized(gradientCache) {
            gradientCache.put(key, grad)
        }
        return grad
    }

    fun drawVectorGlyph(
        canvas: Canvas,
        glyph: VectorGlyph,
        left: Float,
        top: Float,
        targetW: Float,
        targetH: Float,
        tintPaint: Paint,
        strokeScale: Float = 1f
    ) {
        val sx = targetW / max(1f, glyph.viewportWidth)
        val sy = targetH / max(1f, glyph.viewportHeight)
        canvas.save()
        canvas.translate(left, top)
        canvas.scale(sx, sy)
        val baseColor = tintPaint.color
        val baseAlpha = tintPaint.alpha
        val r = Color.red(baseColor)
        val g = Color.green(baseColor)
        val b = Color.blue(baseColor)
        glyph.layers.forEach { layer ->
            val path = cachedPath(layer.pathData, layer.evenOdd) ?: return@forEach
            val hasRot = layer.rotation != 0f
            if (hasRot) {
                canvas.save()
                canvas.rotate(layer.rotation, layer.pivotX, layer.pivotY)
            }
            if (layer.fill) {
                val grad = layer.gradient
                glyphFillPaint.set(tintPaint)
                glyphFillPaint.style = Paint.Style.FILL
                if (grad != null) {
                    val a0 = (baseAlpha * grad.startAlpha * layer.fillAlpha).roundToInt().coerceIn(0, 255)
                    val a1 = (baseAlpha * grad.endAlpha * layer.fillAlpha).roundToInt().coerceIn(0, 255)
                    glyphFillPaint.alpha = 255
                    glyphFillPaint.shader = cachedLinearGradient(
                        grad.startX, grad.startY, grad.endX, grad.endY,
                        Color.argb(a0, r, g, b),
                        Color.argb(a1, r, g, b)
                    )
                } else {
                    glyphFillPaint.shader = null
                    glyphFillPaint.alpha = (baseAlpha * layer.fillAlpha).roundToInt().coerceIn(0, 255)
                }
                canvas.drawPath(path, glyphFillPaint)
                glyphFillPaint.shader = null
            }
            if (layer.stroke) {
                glyphStrokePaint.set(tintPaint)
                glyphStrokePaint.shader = null
                glyphStrokePaint.style = Paint.Style.STROKE
                glyphStrokePaint.strokeWidth = layer.strokeWidth * strokeScale
                glyphStrokePaint.strokeCap = if (layer.roundCap) Paint.Cap.ROUND else Paint.Cap.SQUARE
                glyphStrokePaint.strokeJoin = if (layer.roundCap) Paint.Join.ROUND else Paint.Join.MITER
                glyphStrokePaint.alpha = (baseAlpha * layer.strokeAlpha).roundToInt().coerceIn(0, 255)
                canvas.drawPath(path, glyphStrokePaint)
            }
            if (hasRot) {
                canvas.restore()
            }
        }
        canvas.restore()
    }

    // -------------------------------------------------------------------------
    // Dynamic Battery Geometry Paths (Clean-Room StatusCraft Originals)
    // -------------------------------------------------------------------------

    private fun circlePath(cx: Float, cy: Float, r: Float): String =
        "M${cx - r},$cy A$r,$r 0 1 1 ${cx + r},$cy A$r,$r 0 1 1 ${cx - r},$cy Z"

    private fun rectPath(x: Float, y: Float, w: Float, h: Float): String =
        "M$x,$y H${x + w} V${y + h} H$x Z"

    private fun roundedRectPath(x: Float, y: Float, w: Float, h: Float, r: Float): String {
        val rr = r.coerceAtMost(minOf(w, h) / 2f)
        val x2 = x + w
        val y2 = y + h
        return "M${x + rr},$y H${x2 - rr} A$rr,$rr 0 0 1 $x2,${y + rr} V${y2 - rr} A$rr,$rr 0 0 1 ${x2 - rr},$y2 H${x + rr} A$rr,$rr 0 0 1 $x,${y2 - rr} V${y + rr} A$rr,$rr 0 0 1 ${x + rr},$y Z"
    }

    private fun chamferRectPath(x: Float, y: Float, w: Float, h: Float, c: Float): String {
        val cc = c.coerceAtMost(minOf(w, h) / 2f)
        val x2 = x + w
        val y2 = y + h
        return "M${x + cc},$y H${x2 - cc} L$x2,${y + cc} V${y2 - cc} L${x2 - cc},$y2 H${x + cc} L$x,${y2 - cc} V${y + cc} Z"
    }

    private fun dotClusterPath(points: List<Pair<Float, Float>>, r: Float): String =
        points.joinToString(" ") { (cx, cy) -> circlePath(cx, cy, r) }

    /** Builds a crisp 24x24 pixel-art path from 12x12 integer grid cells (each cell = 2x2 units). */
    private fun pixelGridPath(cells: List<Pair<Int, Int>>, cellSize: Float = 2f, origin: Float = 0f): String =
        cells.joinToString(" ") { (gx, gy) ->
            rectPath(origin + gx * cellSize, origin + gy * cellSize, cellSize, cellSize)
        }

    // Prism: Frosted duotone rounded pill shell + solid cap
    const val PRISM_BATTERY_BODY_PATH =
        "M5.20,5.20 H15.40 A3.60,3.60 0 0 1 19.00,8.80 V15.20 A3.60,3.60 0 0 1 15.40,18.80 H5.20 A3.60,3.60 0 0 1 1.60,15.20 V8.80 A3.60,3.60 0 0 1 5.20,5.20 Z"
    const val PRISM_BATTERY_INNER_PATH =
        "M5.40,6.60 H15.20 A2.20,2.20 0 0 1 17.40,8.80 V15.20 A2.20,2.20 0 0 1 15.20,17.40 H5.40 A2.20,2.20 0 0 1 3.20,15.20 V8.80 A2.20,2.20 0 0 1 5.40,6.60 Z"
    const val PRISM_BATTERY_CAP_PATH =
        "M20.60,9.40 A1.40,1.40 0 0 1 22.00,10.80 V13.20 A1.40,1.40 0 0 1 20.60,14.60 H20.10 V9.40 Z"

    // Apex: 45-degree chamfered technical battery chassis + notched cap
    const val APEX_BATTERY_OUTLINE_PATH =
        "M4.60,5.00 H16.80 L19.40,7.60 V16.40 L16.80,19.00 H4.60 L2.00,16.40 V7.60 Z"
    const val APEX_BATTERY_INNER_PATH =
        "M5.40,7.10 H16.10 L17.30,8.30 V15.70 L16.10,16.90 H5.40 L4.20,15.70 V8.30 Z"
    const val APEX_BATTERY_CAP_PATH =
        "M20.60,9.20 H21.60 L22.40,10.00 V14.00 L21.60,14.80 H20.60 Z"

    // Air: Ultra-thin hairline rounded capsule + delicate floating terminal
    const val AIR_BATTERY_BODY_PATH =
        "M5.60,5.40 H15.60 A3.40,3.40 0 0 1 19.00,8.80 V15.20 A3.40,3.40 0 0 1 15.60,18.60 H5.60 A3.40,3.40 0 0 1 2.20,15.20 V8.80 A3.40,3.40 0 0 1 5.60,5.40 Z"
    const val AIR_BATTERY_INNER_PATH =
        "M6.00,7.40 H15.20 A1.60,1.60 0 0 1 16.80,9.00 V15.00 A1.60,1.60 0 0 1 15.20,16.60 H6.00 A1.60,1.60 0 0 1 4.40,15.00 V9.00 A1.60,1.60 0 0 1 6.00,7.40 Z"
    const val AIR_BATTERY_CAP_PATH =
        "M21.20,9.60 V14.40"

    // Velo: Soft rounded vertical capsule + round top terminal + crisp bolt
    const val VELO_BATTERY_BODY_PATH =
        "M9.75,5.25 H14.25 A4.25,4.25 0 0 1 18.50,9.50 V16.25 A4.25,4.25 0 0 1 14.25,20.50 H9.75 A4.25,4.25 0 0 1 5.50,16.25 V9.50 A4.25,4.25 0 0 1 9.75,5.25 Z"
    const val VELO_BATTERY_CAP_PATH =
        "M10.95,3.80 A1.05,1.05 0 1 1 13.05,3.80 A1.05,1.05 0 1 1 10.95,3.80 Z"
    const val VELO_BATTERY_BOLT_PATH =
        "M12.40,9.80 L9.80,13.10 H14.20 L11.60,16.40"

    // Plush: Chunky duotone vertical capsule shell (even-odd) + inner cavity + rounded pill cap
    const val PLUSH_BATTERY_SHELL_PATH =
        "M7.80,3.80 H16.20 A3.30,3.30 0 0 1 19.50,7.10 V18.50 A3.30,3.30 0 0 1 16.20,21.80 H7.80 A3.30,3.30 0 0 1 4.50,18.50 V7.10 A3.30,3.30 0 0 1 7.80,3.80 Z " +
            "M8.60,6.00 H15.40 A1.70,1.70 0 0 1 17.10,7.70 V17.90 A1.70,1.70 0 0 1 15.40,19.60 H8.60 A1.70,1.70 0 0 1 6.90,17.90 V7.70 A1.70,1.70 0 0 1 8.60,6.00 Z"
    const val PLUSH_BATTERY_INNER_PATH =
        "M8.60,6.00 H15.40 A1.70,1.70 0 0 1 17.10,7.70 V17.90 A1.70,1.70 0 0 1 15.40,19.60 H8.60 A1.70,1.70 0 0 1 6.90,17.90 V7.70 A1.70,1.70 0 0 1 8.60,6.00 Z"
    const val PLUSH_BATTERY_CAP_PATH =
        "M10.50,1.90 H13.50 A0.85,0.85 0 0 1 14.35,2.75 V3.60 A0.85,0.85 0 0 1 13.50,4.45 H10.50 A0.85,0.85 0 0 1 9.65,3.60 V2.75 A0.85,0.85 0 0 1 10.50,1.90 Z"

    // Halo: Airy thin-line vertical capsule + floating top bar cap + inset fill cavity
    const val HALO_BATTERY_BODY_PATH =
        "M9.40,5.40 H14.60 A3.40,3.40 0 0 1 18.00,8.80 V17.60 A3.40,3.40 0 0 1 14.60,21.00 H9.40 A3.40,3.40 0 0 1 6.00,17.60 V8.80 A3.40,3.40 0 0 1 9.40,5.40 Z"
    const val HALO_BATTERY_CAP_PATH =
        "M10.40,2.50 H13.60"
    const val HALO_BATTERY_INNER_PATH =
        "M10.10,7.40 H13.90 A1.90,1.90 0 0 1 15.80,9.30 V17.10 A1.90,1.90 0 0 1 13.90,19.00 H10.10 A1.90,1.90 0 0 1 8.20,17.10 V9.30 A1.90,1.90 0 0 1 10.10,7.40 Z"

    // Slate: Smooth shaded horizontal pill body + rounded right cap + solid contoured bolt
    const val SLATE_BATTERY_BODY_PATH =
        "M5.80,4.80 H14.40 A3.90,3.90 0 0 1 18.30,8.70 V15.30 A3.90,3.90 0 0 1 14.40,19.20 H5.80 A3.90,3.90 0 0 1 1.90,15.30 V8.70 A3.90,3.90 0 0 1 5.80,4.80 Z"
    const val SLATE_BATTERY_CAP_PATH =
        "M20.20,9.00 A1.60,1.60 0 0 1 21.80,10.60 V13.40 A1.60,1.60 0 0 1 20.20,15.00 A0.80,0.80 0 0 1 19.40,14.20 V9.80 A0.80,0.80 0 0 1 20.20,9.00 Z"
    const val SLATE_BATTERY_BOLT_PATH =
        "M11.30,7.70 L7.60,12.40 H10.35 L9.00,16.30 L12.70,11.60 H9.95 Z"

    // Pulse: Signature broken-line horizontal capsule outline + inset cavity + right cap + stroke bolt
    const val PULSE_BATTERY_OUTLINE_PATH =
        "M2.20,11.60 V8.60 A4.20,4.20 0 0 1 6.40,4.40 H15.00 A4.20,4.20 0 0 1 19.20,8.60 V15.40 A4.20,4.20 0 0 1 15.00,19.60 H6.40 A4.20,4.20 0 0 1 2.40,16.20"
    const val PULSE_BATTERY_INNER_PATH =
        "M7.10,6.00 H14.30 A3.30,3.30 0 0 1 17.60,9.30 V14.70 A3.30,3.30 0 0 1 14.30,18.00 H7.10 A3.30,3.30 0 0 1 3.80,14.70 V9.30 A3.30,3.30 0 0 1 7.10,6.00 Z"
    const val PULSE_BATTERY_CAP_PATH =
        "M20.40,10.00 H21.10 A0.90,0.90 0 0 1 22.00,10.90 V13.10 A0.90,0.90 0 0 1 21.10,14.00 H20.40 Z"
    const val PULSE_BATTERY_BOLT_PATH =
        "M11.50,8.80 L8.90,12.00 H12.40 L9.80,15.20"

    // Shared geometry helper for Slate's vertical alpha-fade shading
    private val SLATE_GRAD_FULL = AlphaGradient(12f, 3f, 12f, 21f, 1.0f, 0.38f)
    private val SLATE_GRAD_WIFI = AlphaGradient(12f, 2.5f, 12f, 21.5f, 1.0f, 0.40f)
    private val SLATE_GRAD_SIG = AlphaGradient(12f, 2.5f, 12f, 21.5f, 1.0f, 0.42f)

    // -------------------------------------------------------------------------
    // 1. VELO — Rounded-stroke organic shield, wedge signal & soft capsule
    // -------------------------------------------------------------------------
    private const val VELO_WEDGE_OUTLINE =
        "M19.30,2.80 C21.15,1.95 22.10,3.15 22.10,5.35 V17.10 C22.10,19.85 20.40,21.40 17.35,21.40 H6.10 C2.80,21.40 1.55,18.70 3.55,16.30 C6.95,12.25 13.70,5.70 19.30,2.80 Z"

    private fun veloSignalGlyph(level: Int): VectorGlyph {
        val layers = mutableListOf<VectorLayer>()
        if (level >= 1) {
            layers += VectorLayer("M6.00,17.20 V19.50", stroke = true, strokeWidth = 2.65f)
        }
        if (level >= 2) {
            layers += VectorLayer("M10.10,13.90 V19.50", stroke = true, strokeWidth = 2.65f)
        }
        if (level >= 3) {
            layers += VectorLayer("M14.20,10.40 V19.50", stroke = true, strokeWidth = 2.65f)
        }
        if (level >= 4) {
            layers += VectorLayer("M18.30,6.80 V19.50", stroke = true, strokeWidth = 2.65f)
        }
        layers += VectorLayer(
            VELO_WEDGE_OUTLINE,
            stroke = true,
            strokeWidth = 2.45f,
            strokeAlpha = if (level == 0) 0.42f else 1.0f
        )
        return VectorGlyph(24f, 24f, layers)
    }

    private const val VELO_WIFI_SHIELD =
        "M2.10,8.20 C7.50,2.80 16.50,2.80 21.90,8.20 C22.75,9.05 22.70,10.45 21.95,11.35 L13.85,20.70 C12.85,21.85 11.15,21.85 10.15,20.70 L2.05,11.35 C1.30,10.45 1.25,9.05 2.10,8.20 Z"

    private fun veloWifiGlyph(level: Int): VectorGlyph {
        val layers = mutableListOf(
            VectorLayer(
                VELO_WIFI_SHIELD,
                stroke = true,
                strokeWidth = 2.35f,
                strokeAlpha = if (level == 0) 0.42f else 1.0f
            )
        )
        if (level >= 1) {
            layers += VectorLayer(circlePath(12.0f, 17.35f, 1.45f), fill = true)
        }
        if (level >= 2) {
            layers += VectorLayer("M8.55,13.60 A5.05,5.05 0 0 1 15.45,13.60", stroke = true, strokeWidth = 2.25f)
        }
        if (level >= 3) {
            layers += VectorLayer("M5.90,10.55 A8.85,8.85 0 0 1 18.10,10.55", stroke = true, strokeWidth = 2.25f)
        }
        if (level >= 4) {
            layers += VectorLayer(VELO_WIFI_SHIELD, fill = true, fillAlpha = 0.16f)
        }
        return VectorGlyph(24f, 24f, layers)
    }

    private val VELO_PACK = BuiltInPackSpec(
        id = "velo",
        displayName = "Velo",
        batteryStyleId = "velo_capsule",
        batteryLabel = "Velo Capsule",
        subtitle = "Rounded-stroke Wi-Fi shield, curved wedge signal bars, soft capsule battery & 10 system icons",
        credit = "StatusCraft Original",
        signalLevels = (0..5).associateWith { lvl -> veloSignalGlyph(lvl.coerceAtMost(4)) },
        wifiLevels = (0..4).associateWith { veloWifiGlyph(it) },
        systemIcons = mapOf(
            "airplane" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M12.00,3.20 V20.40", stroke = true, strokeWidth = 2.50f),
                VectorLayer("M4.20,13.60 L12.00,8.60 L19.80,13.60", stroke = true, strokeWidth = 2.50f),
                VectorLayer("M8.60,19.80 L12.00,17.80 L15.40,19.80", stroke = true, strokeWidth = 2.35f)
            )),
            "hotspot" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(circlePath(12.0f, 12.2f, 1.65f), fill = true),
                VectorLayer("M8.25,15.65 A5.10,5.10 0 0 1 8.25,8.75", stroke = true, strokeWidth = 2.35f),
                VectorLayer("M15.75,8.75 A5.10,5.10 0 0 1 15.75,15.65", stroke = true, strokeWidth = 2.35f),
                VectorLayer("M5.35,18.25 A8.80,8.80 0 0 1 5.35,6.15", stroke = true, strokeWidth = 2.35f),
                VectorLayer("M18.65,6.15 A8.80,8.80 0 0 1 18.65,18.25", stroke = true, strokeWidth = 2.35f)
            )),
            "battery_saver" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(VELO_BATTERY_BODY_PATH, stroke = true, strokeWidth = 2.45f),
                VectorLayer(VELO_BATTERY_CAP_PATH, stroke = true, strokeWidth = 2.20f),
                VectorLayer("M12.00,10.30 V15.50 M9.40,12.90 H14.60", stroke = true, strokeWidth = 2.20f)
            )),
            "vpn" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(circlePath(8.0f, 12.0f, 4.20f), stroke = true, strokeWidth = 2.40f),
                VectorLayer("M12.20,12.00 H20.80", stroke = true, strokeWidth = 2.40f),
                VectorLayer("M17.20,12.00 V15.20 M20.20,12.00 V14.60", stroke = true, strokeWidth = 2.35f)
            )),
            "volume_mute" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M6.30,15.80 H17.70 C19.10,15.80 19.65,14.20 18.70,13.15 L17.60,11.90 V9.60 A5.60,5.60 0 0 0 6.40,9.60 V11.90 L5.30,13.15 C4.35,14.20 4.90,15.80 6.30,15.80 Z", stroke = true, strokeWidth = 2.35f),
                VectorLayer("M10.10,18.80 A2.20,2.20 0 0 0 13.90,18.80", stroke = true, strokeWidth = 2.35f),
                VectorLayer("M4.20,4.20 L19.80,19.80", stroke = true, strokeWidth = 2.45f)
            )),
            "volume_vibrate" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M9.30,4.60 H14.70 A2.10,2.10 0 0 1 16.80,6.70 V17.30 A2.10,2.10 0 0 1 14.70,19.40 H9.30 A2.10,2.10 0 0 1 7.20,17.30 V6.70 A2.10,2.10 0 0 1 9.30,4.60 Z", stroke = true, strokeWidth = 2.35f),
                VectorLayer("M4.10,8.20 C3.10,10.50 3.10,13.50 4.10,15.80", stroke = true, strokeWidth = 2.25f),
                VectorLayer("M19.90,8.20 C20.90,10.50 20.90,13.50 19.90,15.80", stroke = true, strokeWidth = 2.25f)
            )),
            "dnd" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(circlePath(12.0f, 12.0f, 8.60f), stroke = true, strokeWidth = 2.45f),
                VectorLayer("M8.10,12.00 H15.90", stroke = true, strokeWidth = 2.60f)
            )),
            "bluetooth" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M7.40,7.80 L16.60,16.10 L12.00,20.20 V3.80 L16.60,7.90 L7.40,16.20", stroke = true, strokeWidth = 2.40f)
            )),
            "alarm" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(circlePath(12.0f, 12.8f, 7.60f), stroke = true, strokeWidth = 2.35f),
                VectorLayer("M4.20,6.10 L6.80,3.80 M19.80,6.10 L17.20,3.80", stroke = true, strokeWidth = 2.45f),
                VectorLayer("M12.00,9.30 V12.80 L14.50,14.50", stroke = true, strokeWidth = 2.35f)
            )),
            "nfc" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M6.50,4.00 H17.50 A2.50,2.50 0 0 1 20.00,6.50 V17.50 A2.50,2.50 0 0 1 17.50,20.00 H6.50 A2.50,2.50 0 0 1 4.00,17.50 V6.50 A2.50,2.50 0 0 1 6.50,4.00 Z", stroke = true, strokeWidth = 2.35f),
                VectorLayer("M9.20,8.50 C8.20,10.60 8.20,13.40 9.20,15.50 M9.30,8.90 L14.70,15.10 M14.80,8.50 C15.80,10.60 15.80,13.40 14.80,15.50", stroke = true, strokeWidth = 2.15f)
            ))
        ),
        emblem = VectorGlyph(24f, 24f, listOf(
            VectorLayer("M12.00,3.00 L20.20,7.80 V16.20 L12.00,21.00 L3.80,16.20 V7.80 Z", stroke = true, strokeWidth = 2.30f),
            VectorLayer("M8.00,9.20 L12.00,15.80 L16.00,9.20", stroke = true, strokeWidth = 2.50f)
        ))
    )

    // -------------------------------------------------------------------------
    // 2. PLUSH — Chunky soft-filled duotone pills & cushioned capsule
    // -------------------------------------------------------------------------
    private fun plushPillBar(x: Float, top: Float, bottom: Float, w: Float = 3.80f): String {
        val r = w / 2f
        val right = x + w
        return "M${x + r},$top H${right - r} A$r,$r 0 0 1 $right,${top + r} V${bottom - r} A$r,$r 0 0 1 ${right - r},$bottom H${x + r} A$r,$r 0 0 1 $x,${bottom - r} V${top + r} A$r,$r 0 0 1 ${x + r},$top Z"
    }

    private fun plushSignalGlyph(level: Int): VectorGlyph {
        val bars = listOf(
            plushPillBar(2.00f, 14.60f, 21.40f),
            plushPillBar(7.40f, 10.60f, 21.40f),
            plushPillBar(12.80f, 6.60f, 21.40f),
            plushPillBar(18.20f, 2.60f, 21.40f)
        )
        return VectorGlyph(24f, 24f, bars.mapIndexed { idx, path ->
            val active = (idx + 1) <= level
            VectorLayer(path, fill = true, fillAlpha = if (active) 1.0f else 0.30f)
        })
    }

    private fun plushWifiGlyph(level: Int): VectorGlyph = VectorGlyph(24f, 24f, listOf(
        VectorLayer(circlePath(12.0f, 19.15f, 2.20f), fill = true, fillAlpha = if (level >= 1) 1.0f else 0.30f),
        VectorLayer("M7.85,14.55 A6.05,6.05 0 0 1 16.15,14.55", stroke = true, strokeWidth = 3.25f, strokeAlpha = if (level >= 2) 1.0f else 0.30f),
        VectorLayer("M4.85,10.85 A10.25,10.25 0 0 1 19.15,10.85", stroke = true, strokeWidth = 3.25f, strokeAlpha = if (level >= 3) 1.0f else 0.30f),
        VectorLayer("M2.10,7.30 A14.30,14.30 0 0 1 21.90,7.30", stroke = true, strokeWidth = 3.25f, strokeAlpha = if (level >= 4) 1.0f else 0.30f)
    ))

    private val PLUSH_PACK = BuiltInPackSpec(
        id = "plush",
        displayName = "Plush",
        batteryStyleId = "plush_capsule",
        batteryLabel = "Plush Capsule",
        subtitle = "Chunky duotone Wi-Fi arcs, rounded pill signal bars, cushioned capsule battery & 10 system icons",
        credit = "StatusCraft Original",
        signalLevels = (0..5).associateWith { lvl -> plushSignalGlyph(lvl.coerceAtMost(4)) },
        wifiLevels = (0..4).associateWith { plushWifiGlyph(it) },
        systemIcons = mapOf(
            "airplane" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M3.40,14.40 C2.60,14.00 2.75,12.75 3.55,12.25 L10.20,8.20 H13.80 L20.45,12.25 C21.25,12.75 21.40,14.00 20.60,14.40 L13.80,12.90 H10.20 Z", fill = true, fillAlpha = 0.38f),
                VectorLayer("M12.00,3.10 C13.15,3.10 13.80,4.10 13.80,5.40 V16.40 L16.20,18.20 C16.70,18.60 16.50,19.80 15.80,19.80 L12.00,19.10 L8.20,19.80 C7.50,19.80 7.30,18.60 7.80,18.20 L10.20,16.40 V5.40 C10.20,4.10 10.85,3.10 12.00,3.10 Z", fill = true)
            )),
            "hotspot" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M5.10,18.40 A9.10,9.10 0 0 1 5.10,5.60 M18.90,5.60 A9.10,9.10 0 0 1 18.90,18.40", stroke = true, strokeWidth = 3.00f, strokeAlpha = 0.36f),
                VectorLayer("M8.20,15.60 A5.20,5.20 0 0 1 8.20,8.40 M15.80,8.40 A5.20,5.20 0 0 1 15.80,15.60", stroke = true, strokeWidth = 3.00f),
                VectorLayer(circlePath(12.0f, 12.0f, 2.20f), fill = true)
            )),
            "battery_saver" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(PLUSH_BATTERY_INNER_PATH, fill = true, fillAlpha = 0.34f),
                VectorLayer(PLUSH_BATTERY_SHELL_PATH, fill = true, evenOdd = true),
                VectorLayer(PLUSH_BATTERY_CAP_PATH, fill = true),
                VectorLayer("M12.00,10.00 V15.60 M9.20,12.80 H14.80", stroke = true, strokeWidth = 2.45f)
            )),
            "vpn" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(circlePath(7.8f, 12.0f, 4.80f), fill = true, fillAlpha = 0.36f),
                VectorLayer(circlePath(7.8f, 12.0f, 4.20f), stroke = true, strokeWidth = 2.75f),
                VectorLayer("M12.00,12.00 H20.80 M17.00,12.00 V15.40 M20.20,12.00 V14.80", stroke = true, strokeWidth = 2.85f)
            )),
            "volume_mute" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M6.20,16.10 H17.80 C19.30,16.10 19.90,14.30 18.85,13.15 L17.80,11.90 V9.40 A5.80,5.80 0 0 0 6.20,9.40 V11.90 L5.15,13.15 C4.10,14.30 4.70,16.10 6.20,16.10 Z", fill = true, fillAlpha = 0.38f),
                VectorLayer("M10.10,18.70 A2.10,2.10 0 0 0 13.90,18.70", stroke = true, strokeWidth = 2.75f),
                VectorLayer("M4.20,4.20 L19.80,19.80", stroke = true, strokeWidth = 2.95f)
            )),
            "volume_vibrate" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M8.80,4.20 H15.20 A2.40,2.40 0 0 1 17.60,6.60 V17.40 A2.40,2.40 0 0 1 15.20,19.80 H8.80 A2.40,2.40 0 0 1 6.40,17.40 V6.60 A2.40,2.40 0 0 1 8.80,4.20 Z", fill = true, fillAlpha = 0.38f),
                VectorLayer("M9.30,5.40 H14.70 A1.80,1.80 0 0 1 16.50,7.20 V16.80 A1.80,1.80 0 0 1 14.70,18.60 H9.30 A1.80,1.80 0 0 1 7.50,16.80 V7.20 A1.80,1.80 0 0 1 9.30,5.40 Z", stroke = true, strokeWidth = 2.20f),
                VectorLayer("M3.70,8.20 V15.80 M20.30,8.20 V15.80", stroke = true, strokeWidth = 2.85f)
            )),
            "dnd" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(circlePath(12.0f, 12.0f, 8.80f), fill = true, fillAlpha = 0.35f),
                VectorLayer(circlePath(12.0f, 12.0f, 8.00f), stroke = true, strokeWidth = 2.60f),
                VectorLayer("M8.20,12.00 H15.80", stroke = true, strokeWidth = 3.10f)
            )),
            "bluetooth" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M6.60,3.20 H17.40 A3.40,3.40 0 0 1 20.80,6.60 V17.40 A3.40,3.40 0 0 1 17.40,20.80 H6.60 A3.40,3.40 0 0 1 3.20,17.40 V6.60 A3.40,3.40 0 0 1 6.60,3.20 Z", fill = true, fillAlpha = 0.30f),
                VectorLayer("M8.20,8.40 L15.80,15.60 L12.00,19.10 V4.90 L15.80,8.40 L8.20,15.60", stroke = true, strokeWidth = 2.65f)
            )),
            "alarm" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(circlePath(12.0f, 13.0f, 7.80f), fill = true, fillAlpha = 0.35f),
                VectorLayer(circlePath(12.0f, 13.0f, 7.40f), stroke = true, strokeWidth = 2.50f),
                VectorLayer("M4.20,6.20 L6.90,3.80 M19.80,6.20 L17.10,3.80", stroke = true, strokeWidth = 2.90f),
                VectorLayer("M12.00,9.50 V13.00 L14.60,14.60", stroke = true, strokeWidth = 2.50f)
            )),
            "nfc" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M6.40,3.60 H17.60 A2.80,2.80 0 0 1 20.40,6.40 V17.60 A2.80,2.80 0 0 1 17.60,20.40 H6.40 A2.80,2.80 0 0 1 3.60,17.60 V6.40 A2.80,2.80 0 0 1 6.40,3.60 Z", fill = true, fillAlpha = 0.34f),
                VectorLayer("M8.90,8.40 C7.85,10.60 7.85,13.40 8.90,15.60 M9.10,8.90 L14.90,15.10 M15.10,8.40 C16.15,10.60 16.15,13.40 15.10,15.60", stroke = true, strokeWidth = 2.60f)
            ))
        ),
        emblem = VectorGlyph(24f, 24f, listOf(
            VectorLayer("M7.00,3.50 H17.00 A3.50,3.50 0 0 1 20.50,7.00 V17.00 A3.50,3.50 0 0 1 17.00,20.50 H7.00 A3.50,3.50 0 0 1 3.50,17.00 V7.00 A3.50,3.50 0 0 1 7.00,3.50 Z", fill = true, fillAlpha = 0.36f),
            VectorLayer("M12.00,6.80 L13.80,10.20 L17.40,12.00 L13.80,13.80 L12.00,17.20 L10.20,13.80 L6.60,12.00 L10.20,10.20 Z", fill = true)
        ))
    )

    // -------------------------------------------------------------------------
    // 3. HALO — Sleek ultra-thin linework, arched bars & floating accents
    // -------------------------------------------------------------------------
    private fun haloSignalGlyph(level: Int): VectorGlyph {
        val stems = listOf(
            "M3.90,20.40 V14.60",
            "M9.30,20.40 V10.90",
            "M14.70,20.40 V7.20",
            "M20.10,20.40 V3.50"
        )
        return VectorGlyph(24f, 24f, stems.mapIndexed { idx, path ->
            val active = (idx + 1) <= level
            VectorLayer(
                path,
                stroke = true,
                strokeWidth = 2.20f,
                strokeAlpha = if (active) 1.0f else 0.28f
            )
        })
    }

    private fun haloWifiGlyph(level: Int): VectorGlyph = VectorGlyph(24f, 24f, listOf(
        VectorLayer(circlePath(12.0f, 19.45f, 1.55f), fill = true, fillAlpha = if (level >= 1) 1.0f else 0.28f),
        VectorLayer("M8.10,15.05 A5.60,5.60 0 0 1 15.90,15.05", stroke = true, strokeWidth = 2.15f, strokeAlpha = if (level >= 2) 1.0f else 0.28f),
        VectorLayer("M5.00,11.20 A10.00,10.00 0 0 1 19.00,11.20", stroke = true, strokeWidth = 2.15f, strokeAlpha = if (level >= 3) 1.0f else 0.28f),
        VectorLayer("M2.05,7.35 A14.45,14.45 0 0 1 21.95,7.35", stroke = true, strokeWidth = 2.15f, strokeAlpha = if (level >= 4) 1.0f else 0.28f)
    ))

    private val HALO_PACK = BuiltInPackSpec(
        id = "halo",
        displayName = "Halo",
        batteryStyleId = "halo_capsule",
        batteryLabel = "Halo Capsule",
        subtitle = "Ultra-thin stacked Wi-Fi arcs, sleek signal stems, floating-cap vertical battery & 10 system icons",
        credit = "StatusCraft Original",
        signalLevels = (0..5).associateWith { lvl -> haloSignalGlyph(lvl.coerceAtMost(4)) },
        wifiLevels = (0..4).associateWith { haloWifiGlyph(it) },
        systemIcons = mapOf(
            "airplane" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M12.00,3.20 V20.40", stroke = true, strokeWidth = 1.85f),
                VectorLayer("M4.10,13.70 L12.00,8.30 L19.90,13.70", stroke = true, strokeWidth = 1.85f),
                VectorLayer("M8.80,19.80 L12.00,17.90 L15.20,19.80", stroke = true, strokeWidth = 1.85f, strokeAlpha = 0.50f)
            )),
            "hotspot" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(circlePath(12.0f, 12.0f, 1.80f), stroke = true, strokeWidth = 1.85f),
                VectorLayer("M8.20,15.60 A5.20,5.20 0 0 1 8.20,8.40 M15.80,8.40 A5.20,5.20 0 0 1 15.80,15.60", stroke = true, strokeWidth = 1.85f),
                VectorLayer("M5.20,18.20 A9.00,9.00 0 0 1 5.20,5.80 M18.80,5.80 A9.00,9.00 0 0 1 18.80,18.20", stroke = true, strokeWidth = 1.85f, strokeAlpha = 0.45f)
            )),
            "battery_saver" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(HALO_BATTERY_BODY_PATH, stroke = true, strokeWidth = 1.90f),
                VectorLayer(HALO_BATTERY_CAP_PATH, stroke = true, strokeWidth = 1.90f, strokeAlpha = 0.45f),
                VectorLayer("M12.00,10.60 V15.80 M9.40,13.20 H14.60", stroke = true, strokeWidth = 1.85f)
            )),
            "vpn" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(circlePath(7.9f, 12.0f, 3.90f), stroke = true, strokeWidth = 1.90f),
                VectorLayer("M11.80,12.00 H20.80", stroke = true, strokeWidth = 1.90f),
                VectorLayer("M17.30,12.00 V15.00 M20.30,12.00 V14.50", stroke = true, strokeWidth = 1.90f, strokeAlpha = 0.55f)
            )),
            "volume_mute" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M6.50,15.90 H17.50 C18.80,15.90 19.30,14.45 18.45,13.45 L17.30,12.10 V9.60 A5.30,5.30 0 0 0 6.70,9.60 V12.10 L5.55,13.45 C4.70,14.45 5.20,15.90 6.50,15.90 Z", stroke = true, strokeWidth = 1.85f),
                VectorLayer("M10.20,18.90 A2.00,2.00 0 0 0 13.80,18.90", stroke = true, strokeWidth = 1.85f, strokeAlpha = 0.45f),
                VectorLayer("M4.40,4.40 L19.60,19.60", stroke = true, strokeWidth = 1.90f)
            )),
            "volume_vibrate" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M9.40,4.80 H14.60 A2.00,2.00 0 0 1 16.60,6.80 V17.20 A2.00,2.00 0 0 1 14.60,19.20 H9.40 A2.00,2.00 0 0 1 7.40,17.20 V6.80 A2.00,2.00 0 0 1 9.40,4.80 Z", stroke = true, strokeWidth = 1.85f),
                VectorLayer("M4.20,8.20 C3.25,10.50 3.25,13.50 4.20,15.80 M19.80,8.20 C20.75,10.50 20.75,13.50 19.80,15.80", stroke = true, strokeWidth = 1.85f, strokeAlpha = 0.45f)
            )),
            "dnd" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(circlePath(12.0f, 12.0f, 8.50f), stroke = true, strokeWidth = 1.90f),
                VectorLayer("M8.20,12.00 H15.80", stroke = true, strokeWidth = 1.95f)
            )),
            "bluetooth" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M7.40,7.80 L16.60,16.10 L12.00,20.20 V3.80 L16.60,7.90 L7.40,16.20", stroke = true, strokeWidth = 1.85f)
            )),
            "alarm" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(circlePath(12.0f, 12.8f, 7.60f), stroke = true, strokeWidth = 1.85f),
                VectorLayer("M4.30,6.10 L6.80,3.80 M19.70,6.10 L17.20,3.80", stroke = true, strokeWidth = 1.85f, strokeAlpha = 0.45f),
                VectorLayer("M12.00,9.40 V12.90 L14.50,14.50", stroke = true, strokeWidth = 1.85f)
            )),
            "nfc" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(circlePath(12.0f, 12.0f, 8.40f), stroke = true, strokeWidth = 1.85f, strokeAlpha = 0.45f),
                VectorLayer("M9.10,8.40 C8.10,10.60 8.10,13.40 9.10,15.60 M9.30,8.90 L14.70,15.10 M14.90,8.40 C15.90,10.60 15.90,13.40 14.90,15.60", stroke = true, strokeWidth = 1.85f)
            ))
        ),
        emblem = VectorGlyph(24f, 24f, listOf(
            VectorLayer(circlePath(12.0f, 12.0f, 8.40f), stroke = true, strokeWidth = 1.85f, strokeAlpha = 0.45f),
            VectorLayer(circlePath(12.0f, 12.0f, 5.00f), stroke = true, strokeWidth = 1.85f),
            VectorLayer(circlePath(12.0f, 12.0f, 1.30f), fill = true)
        ))
    )

    // -------------------------------------------------------------------------
    // 4. SLATE — Vertical alpha-fade shaded bars, Wi-Fi & horizontal pill
    // -------------------------------------------------------------------------
    private fun slateBarPath(x: Float, top: Float, bottom: Float, w: Float = 3.60f): String {
        val r = w / 2f
        val right = x + w
        return "M${x + r},$top H${right - r} A$r,$r 0 0 1 $right,${top + r} V${bottom - r} A$r,$r 0 0 1 ${right - r},$bottom H${x + r} A$r,$r 0 0 1 $x,${bottom - r} V${top + r} A$r,$r 0 0 1 ${x + r},$top Z"
    }

    private fun slateSignalGlyph(level: Int): VectorGlyph {
        val bars = listOf(
            slateBarPath(2.10f, 14.70f, 21.40f),
            slateBarPath(7.50f, 10.70f, 21.40f),
            slateBarPath(12.90f, 6.70f, 21.40f),
            slateBarPath(18.30f, 2.60f, 21.40f)
        )
        return VectorGlyph(24f, 24f, bars.mapIndexed { idx, path ->
            val active = (idx + 1) <= level
            VectorLayer(
                path,
                fill = true,
                fillAlpha = if (active) 1.0f else 0.28f,
                gradient = if (active) SLATE_GRAD_SIG else null
            )
        })
    }

    private fun slateWifiGlyph(level: Int): VectorGlyph = VectorGlyph(24f, 24f, listOf(
        // Outer band (filled curved ribbon)
        VectorLayer(
            "M1.70,7.60 C7.35,2.00 16.65,2.00 22.30,7.60 C22.90,8.18 22.85,9.15 22.22,9.70 C21.62,10.22 20.72,10.16 20.14,9.60 C15.60,5.25 8.40,5.25 3.86,9.60 C3.28,10.16 2.38,10.22 1.78,9.70 C1.15,9.15 1.10,8.18 1.70,7.60 Z",
            fill = true,
            fillAlpha = if (level >= 4) 1.0f else 0.26f,
            gradient = if (level >= 4) SLATE_GRAD_WIFI else null
        ),
        // Middle band
        VectorLayer(
            "M5.05,11.35 C8.90,7.65 15.10,7.65 18.95,11.35 C19.55,11.92 19.50,12.88 18.88,13.42 C18.28,13.92 17.38,13.86 16.82,13.32 C14.12,10.75 9.88,10.75 7.18,13.32 C6.62,13.86 5.72,13.92 5.12,13.42 C4.50,12.88 4.45,11.92 5.05,11.35 Z",
            fill = true,
            fillAlpha = if (level >= 3) 1.0f else 0.26f,
            gradient = if (level >= 3) SLATE_GRAD_WIFI else null
        ),
        // Inner band
        VectorLayer(
            "M8.50,15.00 C10.45,13.20 13.55,13.20 15.50,15.00 C16.08,15.54 16.05,16.46 15.44,16.98 C14.86,17.46 14.00,17.42 13.46,16.92 C12.62,16.15 11.38,16.15 10.54,16.92 C10.00,17.42 9.14,17.46 8.56,16.98 C7.95,16.46 7.92,15.54 8.50,15.00 Z",
            fill = true,
            fillAlpha = if (level >= 2) 1.0f else 0.26f,
            gradient = if (level >= 2) SLATE_GRAD_WIFI else null
        ),
        // Center anchor dot
        VectorLayer(
            circlePath(12.0f, 19.55f, 2.00f),
            fill = true,
            fillAlpha = if (level >= 1) 1.0f else 0.26f,
            gradient = if (level >= 1) SLATE_GRAD_WIFI else null
        )
    ))

    private val SLATE_PACK = BuiltInPackSpec(
        id = "slate",
        displayName = "Slate",
        batteryStyleId = "slate_pill",
        batteryLabel = "Slate Pill",
        subtitle = "Vertical alpha-fade shaded Wi-Fi bands, smooth rounded signal bars, horizontal pill battery & 10 system icons",
        credit = "StatusCraft Original",
        signalLevels = (0..5).associateWith { lvl -> slateSignalGlyph(lvl.coerceAtMost(4)) },
        wifiLevels = (0..4).associateWith { slateWifiGlyph(it) },
        systemIcons = mapOf(
            "airplane" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M12.00,2.80 C13.05,2.80 13.70,3.80 13.70,5.00 V9.10 L20.40,12.80 C21.05,13.15 21.10,14.20 20.35,14.50 L13.70,13.30 V16.90 L16.10,18.70 C16.55,19.05 16.40,20.00 15.75,20.00 L12.00,19.20 L8.25,20.00 C7.60,20.00 7.45,19.05 7.90,18.70 L10.30,16.90 V13.30 L3.65,14.50 C2.90,14.20 2.95,13.15 3.60,12.80 L10.30,9.10 V5.00 C10.30,3.80 10.95,2.80 12.00,2.80 Z", fill = true, gradient = SLATE_GRAD_FULL)
            )),
            "hotspot" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(circlePath(12.0f, 12.0f, 2.30f), fill = true, gradient = SLATE_GRAD_FULL),
                VectorLayer("M8.10,15.70 A5.40,5.40 0 0 1 8.10,8.30 M15.90,8.30 A5.40,5.40 0 0 1 15.90,15.70", stroke = true, strokeWidth = 2.65f, strokeAlpha = 0.88f),
                VectorLayer("M5.00,18.40 A9.20,9.20 0 0 1 5.00,5.60 M19.00,5.60 A9.20,9.20 0 0 1 19.00,18.40", stroke = true, strokeWidth = 2.65f, strokeAlpha = 0.50f)
            )),
            "battery_saver" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(
                    SLATE_BATTERY_BODY_PATH +
                        " M9.10,11.10 H11.10 V9.10 H12.90 V11.10 H14.90 V12.90 H12.90 V14.90 H11.10 V12.90 H9.10 Z",
                    fill = true,
                    evenOdd = true,
                    gradient = SLATE_GRAD_FULL
                ),
                VectorLayer(SLATE_BATTERY_CAP_PATH, fill = true, gradient = SLATE_GRAD_FULL)
            )),
            "vpn" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(
                    "${circlePath(7.8f, 12.0f, 5.20f)} ${circlePath(7.8f, 12.0f, 2.30f)}",
                    fill = true,
                    evenOdd = true,
                    gradient = SLATE_GRAD_FULL
                ),
                VectorLayer("M12.40,10.60 H20.80 A1.40,1.40 0 0 1 20.80,13.40 H19.60 V15.40 A1.20,1.20 0 0 1 17.20,15.40 V13.40 H12.40 Z", fill = true, gradient = SLATE_GRAD_FULL)
            )),
            "volume_mute" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M6.10,16.40 H17.90 C19.40,16.40 20.00,14.55 18.95,13.40 L17.90,12.10 V9.40 A5.90,5.90 0 0 0 6.10,9.40 V12.10 L5.05,13.40 C4.00,14.55 4.60,16.40 6.10,16.40 Z", fill = true, gradient = SLATE_GRAD_FULL),
                VectorLayer("M9.80,18.40 A2.40,2.40 0 0 0 14.20,18.40 Z", fill = true, fillAlpha = 0.55f),
                VectorLayer("M4.20,4.20 L19.80,19.80", stroke = true, strokeWidth = 2.65f)
            )),
            "volume_vibrate" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M8.80,4.00 H15.20 A2.60,2.60 0 0 1 17.80,6.60 V17.40 A2.60,2.60 0 0 1 15.20,20.00 H8.80 A2.60,2.60 0 0 1 6.20,17.40 V6.60 A2.60,2.60 0 0 1 8.80,4.00 Z", fill = true, gradient = SLATE_GRAD_FULL),
                VectorLayer(slateBarPath(2.40f, 8.00f, 16.00f, 2.30f), fill = true, gradient = SLATE_GRAD_FULL),
                VectorLayer(slateBarPath(19.30f, 8.00f, 16.00f, 2.30f), fill = true, gradient = SLATE_GRAD_FULL)
            )),
            "dnd" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(
                    "${circlePath(12.0f, 12.0f, 8.90f)} " +
                        "M7.80,10.65 H16.20 A1.35,1.35 0 0 1 16.20,13.35 H7.80 A1.35,1.35 0 0 1 7.80,10.65 Z",
                    fill = true,
                    evenOdd = true,
                    gradient = SLATE_GRAD_FULL
                )
            )),
            "bluetooth" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M6.40,3.10 H17.60 A3.30,3.30 0 0 1 20.90,6.40 V17.60 A3.30,3.30 0 0 1 17.60,20.90 H6.40 A3.30,3.30 0 0 1 3.10,17.60 V6.40 A3.30,3.30 0 0 1 6.40,3.10 Z", fill = true, fillAlpha = 0.34f, gradient = SLATE_GRAD_FULL),
                VectorLayer("M8.20,8.30 L15.80,15.60 L12.00,19.20 V4.80 L15.80,8.40 L8.20,15.70", stroke = true, strokeWidth = 2.45f)
            )),
            "alarm" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(circlePath(12.0f, 13.0f, 7.80f), fill = true, gradient = SLATE_GRAD_FULL),
                VectorLayer("M4.20,6.30 L7.00,3.70 M19.80,6.30 L17.00,3.70", stroke = true, strokeWidth = 2.65f, strokeAlpha = 0.85f),
                VectorLayer("M12.00,9.40 V13.00 L14.80,14.70", stroke = true, strokeWidth = 2.30f, strokeAlpha = 0.92f)
            )),
            "nfc" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M6.40,3.40 H17.60 A3.00,3.00 0 0 1 20.60,6.40 V17.60 A3.00,3.00 0 0 1 17.60,20.60 H6.40 A3.00,3.00 0 0 1 3.40,17.60 V6.40 A3.00,3.00 0 0 1 6.40,3.40 Z", fill = true, fillAlpha = 0.34f, gradient = SLATE_GRAD_FULL),
                VectorLayer("M8.90,8.30 C7.85,10.60 7.85,13.40 8.90,15.70 M9.10,8.90 L14.90,15.10 M15.10,8.30 C16.15,10.60 16.15,13.40 15.10,15.70", stroke = true, strokeWidth = 2.45f)
            ))
        ),
        emblem = VectorGlyph(24f, 24f, listOf(
            VectorLayer("M12.00,2.80 L20.80,12.00 L12.00,21.20 L3.20,12.00 Z", fill = true, gradient = SLATE_GRAD_FULL),
            VectorLayer("M12.00,7.20 L16.60,12.00 L12.00,16.80 L7.40,12.00 Z", fill = true, fillAlpha = 0.35f)
        ))
    )

    // -------------------------------------------------------------------------
    // 5. PULSE — Broken-line modern geometric icons, waveform signal & bold Wi-Fi
    // -------------------------------------------------------------------------
    private fun pulseSignalGlyph(level: Int): VectorGlyph {
        // Distinctive rhythmic waveform bars aligned cleanly across a center pulse axis
        val bars = listOf(
            "M3.70,14.40 V20.00",
            "M9.23,10.60 V20.00",
            "M14.77,6.90 V20.00",
            "M20.30,3.40 V20.00"
        )
        return VectorGlyph(24f, 24f, bars.mapIndexed { idx, path ->
            val active = (idx + 1) <= level
            VectorLayer(
                path,
                stroke = true,
                strokeWidth = 2.85f,
                strokeAlpha = if (active) 1.0f else 0.28f
            )
        })
    }

    private fun pulseWifiGlyph(level: Int): VectorGlyph = VectorGlyph(24f, 24f, listOf(
        VectorLayer(circlePath(12.0f, 19.30f, 1.90f), fill = true, fillAlpha = if (level >= 1) 1.0f else 0.28f),
        VectorLayer("M7.95,14.75 A5.85,5.85 0 0 1 16.05,14.75", stroke = true, strokeWidth = 2.75f, strokeAlpha = if (level >= 2) 1.0f else 0.28f),
        VectorLayer("M4.90,11.00 A10.15,10.15 0 0 1 19.10,11.00", stroke = true, strokeWidth = 2.75f, strokeAlpha = if (level >= 3) 1.0f else 0.28f),
        VectorLayer("M2.05,7.30 A14.50,14.50 0 0 1 21.95,7.30", stroke = true, strokeWidth = 2.75f, strokeAlpha = if (level >= 4) 1.0f else 0.28f)
    ))

    private val PULSE_PACK = BuiltInPackSpec(
        id = "pulse",
        displayName = "Pulse",
        batteryStyleId = "pulse_pill",
        batteryLabel = "Pulse Pill",
        subtitle = "Broken-line geometric system icons, bold rounded Wi-Fi arcs, waveform signal bars & horizontal battery",
        credit = "StatusCraft Original",
        signalLevels = (0..5).associateWith { lvl -> pulseSignalGlyph(lvl.coerceAtMost(4)) },
        wifiLevels = (0..4).associateWith { pulseWifiGlyph(it) },
        systemIcons = mapOf(
            "airplane" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M12.00,3.20 V9.40 M12.00,13.40 V20.20", stroke = true, strokeWidth = 2.35f),
                VectorLayer("M4.00,13.80 L12.00,8.50 L20.00,13.80", stroke = true, strokeWidth = 2.35f),
                VectorLayer("M8.60,19.80 L12.00,17.80 L15.40,19.80", stroke = true, strokeWidth = 2.25f)
            )),
            "hotspot" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(circlePath(12.0f, 12.0f, 1.90f), stroke = true, strokeWidth = 2.25f),
                VectorLayer("M8.10,15.50 A5.30,5.30 0 0 1 8.10,8.50 M15.90,8.50 A5.30,5.30 0 0 1 15.90,15.50", stroke = true, strokeWidth = 2.25f),
                VectorLayer("M5.20,18.20 A9.10,9.10 0 0 1 4.40,12.00 M18.80,5.80 A9.10,9.10 0 0 1 19.60,12.00", stroke = true, strokeWidth = 2.25f)
            )),
            "battery_saver" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(PULSE_BATTERY_OUTLINE_PATH, stroke = true, strokeWidth = 2.30f),
                VectorLayer("M21.40,10.20 V13.80", stroke = true, strokeWidth = 2.30f),
                VectorLayer("M10.70,9.30 V14.70 M8.00,12.00 H13.40", stroke = true, strokeWidth = 2.25f)
            )),
            "vpn" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M19.80,12.00 A5.40,5.40 0 1 0 16.90,14.20", stroke = true, strokeWidth = 2.30f),
                VectorLayer(circlePath(15.0f, 9.0f, 1.80f), stroke = true, strokeWidth = 2.20f),
                VectorLayer("M3.80,20.20 L10.20,13.80 M5.80,20.40 L4.20,18.80 M7.80,18.40 L6.20,16.80", stroke = true, strokeWidth = 2.30f)
            )),
            "volume_mute" to VectorGlyph(24f, 24f, listOf(
                // Broken-line bell silhouette + clean mute slash
                VectorLayer("M6.50,8.60 C6.90,5.60 9.20,3.60 12.00,3.60 C15.20,3.60 17.60,6.20 17.60,9.50 V11.70 L19.10,13.60 C19.90,14.70 19.20,16.40 17.80,16.70 C14.00,17.50 10.00,17.50 6.20,16.70 C4.80,16.40 4.10,14.70 4.90,13.60 L6.40,11.70", stroke = true, strokeWidth = 2.25f),
                VectorLayer("M9.80,19.40 A2.40,2.40 0 0 0 14.20,19.40", stroke = true, strokeWidth = 2.25f),
                VectorLayer("M9.80,9.60 L14.20,14.00 M14.20,9.60 L9.80,14.00", stroke = true, strokeWidth = 2.25f)
            )),
            "volume_vibrate" to VectorGlyph(24f, 24f, listOf(
                // Sleek phone outline with broken-line vibration accents
                VectorLayer("M9.20,4.60 H14.80 A2.20,2.20 0 0 1 17.00,6.80 V17.20 A2.20,2.20 0 0 1 14.80,19.40 H9.20 A2.20,2.20 0 0 1 7.00,17.20 V10.60", stroke = true, strokeWidth = 2.25f),
                VectorLayer("M3.90,8.20 V15.80 M20.10,8.20 V15.80", stroke = true, strokeWidth = 2.25f)
            )),
            "dnd" to VectorGlyph(24f, 24f, listOf(
                // Broken outer ring + crisp top-right indicator dot
                VectorLayer("M14.20,3.60 A8.60,8.60 0 1 0 20.40,10.00", stroke = true, strokeWidth = 2.30f),
                VectorLayer(circlePath(18.6f, 6.0f, 2.40f), stroke = true, strokeWidth = 2.25f),
                VectorLayer("M8.40,12.40 H15.60", stroke = true, strokeWidth = 2.30f)
            )),
            "bluetooth" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M12.00,12.00 V4.20 L17.00,8.20 L7.20,16.00", stroke = true, strokeWidth = 2.30f),
                VectorLayer("M7.20,8.00 L17.00,15.80 L12.00,19.80 V14.60", stroke = true, strokeWidth = 2.30f)
            )),
            "alarm" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M7.80,5.60 A8.00,8.00 0 1 1 4.80,8.90", stroke = true, strokeWidth = 2.30f),
                VectorLayer("M4.00,5.40 L7.20,3.10 M20.00,5.40 L16.80,3.10", stroke = true, strokeWidth = 2.30f),
                VectorLayer("M12.00,9.10 V13.00 L14.60,15.20", stroke = true, strokeWidth = 2.30f)
            )),
            "nfc" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M16.40,4.60 A8.50,8.50 0 1 0 19.60,8.00", stroke = true, strokeWidth = 2.25f),
                VectorLayer("M9.00,8.40 C8.00,10.60 8.00,13.40 9.00,15.60 M9.20,8.90 L14.80,15.10 M15.00,8.40 C16.00,10.60 16.00,13.40 15.00,15.60", stroke = true, strokeWidth = 2.20f)
            ))
        ),
        emblem = VectorGlyph(24f, 24f, listOf(
            VectorLayer("M16.60,4.70 A8.50,8.50 0 1 0 19.70,8.20", stroke = true, strokeWidth = 2.25f),
            VectorLayer("M6.80,12.40 H9.60 L11.30,8.20 L13.40,15.80 L15.00,12.40 H17.40", stroke = true, strokeWidth = 2.25f)
        ))
    )

    // -------------------------------------------------------------------------
    // 6. PRISM — Duotone layered glass (translucent 30% base + solid 100% accent)
    // -------------------------------------------------------------------------
    private fun prismSignalGlyph(level: Int): VectorGlyph {
        val tray = roundedRectPath(2.0f, 3.0f, 20.0f, 18.0f, 4.2f)
        val layers = mutableListOf(
            VectorLayer(tray, fill = true, fillAlpha = 0.20f)
        )
        val xs = floatArrayOf(5.3f, 9.6f, 13.9f, 18.2f)
        val tops = floatArrayOf(14.5f, 11.7f, 8.9f, 6.1f)
        for (i in 0 until 4) {
            val active = (i + 1) <= level
            layers += VectorLayer(
                "M${xs[i]},${tops[i]} V17.80",
                stroke = true,
                strokeWidth = 2.65f,
                strokeAlpha = if (active) 1.0f else 0.28f
            )
        }
        return VectorGlyph(24f, 24f, layers)
    }

    private fun prismWifiGlyph(level: Int): VectorGlyph = VectorGlyph(24f, 24f, listOf(
        VectorLayer(
            "M2.00,8.80 C7.50,3.20 16.50,3.20 22.00,8.80 L12.00,20.40 Z",
            fill = true,
            fillAlpha = if (level == 0) 0.14f else 0.22f
        ),
        VectorLayer(circlePath(12.0f, 18.60f, 1.85f), fill = true, fillAlpha = if (level >= 1) 1.0f else 0.28f),
        VectorLayer("M8.25,14.55 A5.50,5.50 0 0 1 15.75,14.55", stroke = true, strokeWidth = 2.40f, strokeAlpha = if (level >= 2) 1.0f else 0.26f),
        VectorLayer("M5.35,11.20 A9.60,9.60 0 0 1 18.65,11.20", stroke = true, strokeWidth = 2.40f, strokeAlpha = if (level >= 3) 1.0f else 0.26f),
        VectorLayer("M2.65,8.00 A13.60,13.60 0 0 1 21.35,8.00", stroke = true, strokeWidth = 2.40f, strokeAlpha = if (level >= 4) 1.0f else 0.26f)
    ))

    private val PRISM_PACK = BuiltInPackSpec(
        id = "prism",
        displayName = "Prism",
        batteryStyleId = "prism_pill",
        batteryLabel = "Prism Duotone",
        subtitle = "Two-tone layered glass fills with crisp solid foreground accents across every status & system icon",
        credit = "StatusCraft Original",
        signalLevels = (0..5).associateWith { lvl -> prismSignalGlyph(lvl.coerceAtMost(4)) },
        wifiLevels = (0..4).associateWith { prismWifiGlyph(it) },
        systemIcons = mapOf(
            "airplane" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M3.20,14.40 L12.00,8.40 L20.80,14.40 L20.80,16.40 L12.00,13.20 L3.20,16.40 Z", fill = true, fillAlpha = 0.30f),
                VectorLayer("M12.00,3.20 V20.40", stroke = true, strokeWidth = 2.60f),
                VectorLayer("M8.40,19.80 L12.00,17.80 L15.60,19.80", stroke = true, strokeWidth = 2.25f)
            )),
            "hotspot" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(circlePath(12.0f, 12.0f, 8.6f), fill = true, fillAlpha = 0.22f),
                VectorLayer(circlePath(12.0f, 12.0f, 2.2f), fill = true),
                VectorLayer("M7.90,15.80 A5.60,5.60 0 0 1 7.90,8.20 M16.10,8.20 A5.60,5.60 0 0 1 16.10,15.80", stroke = true, strokeWidth = 2.25f)
            )),
            "battery_saver" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M12.00,2.80 L20.20,6.20 V12.40 C20.20,17.00 16.60,20.20 12.00,21.40 C7.40,20.20 3.80,17.00 3.80,12.40 V6.20 Z", fill = true, fillAlpha = 0.28f),
                VectorLayer("M12.00,2.80 L20.20,6.20 V12.40 C20.20,17.00 16.60,20.20 12.00,21.40 C7.40,20.20 3.80,17.00 3.80,12.40 V6.20 Z", stroke = true, strokeWidth = 1.90f),
                VectorLayer("M12.00,8.60 V15.40 M8.60,12.00 H15.40", stroke = true, strokeWidth = 2.40f)
            )),
            "vpn" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(circlePath(8.2f, 12.0f, 4.8f), fill = true, fillAlpha = 0.30f),
                VectorLayer(circlePath(8.2f, 12.0f, 4.8f), stroke = true, strokeWidth = 2.15f),
                VectorLayer("M13.00,12.00 H21.20 M17.60,12.00 V16.00 M20.60,12.00 V15.20", stroke = true, strokeWidth = 2.35f)
            )),
            "volume_mute" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M3.40,9.20 H7.40 L13.20,4.60 V19.40 L7.40,14.80 H3.40 Z", fill = true, fillAlpha = 0.32f),
                VectorLayer("M3.40,9.20 H7.40 L13.20,4.60 V19.40 L7.40,14.80 H3.40 Z", stroke = true, strokeWidth = 1.90f),
                VectorLayer("M16.20,9.30 L21.00,14.70 M21.00,9.30 L16.20,14.70", stroke = true, strokeWidth = 2.35f)
            )),
            "volume_vibrate" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(roundedRectPath(7.2f, 4.0f, 9.6f, 16.0f, 2.4f), fill = true, fillAlpha = 0.30f),
                VectorLayer(roundedRectPath(7.2f, 4.0f, 9.6f, 16.0f, 2.4f), stroke = true, strokeWidth = 2.00f),
                VectorLayer("M4.10,7.60 L2.90,10.20 L4.10,12.80 L2.90,15.40 M19.90,7.60 L21.10,10.20 L19.90,12.80 L21.10,15.40", stroke = true, strokeWidth = 2.10f)
            )),
            "dnd" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(circlePath(12.0f, 12.0f, 8.8f), fill = true, fillAlpha = 0.28f),
                VectorLayer(circlePath(12.0f, 12.0f, 8.8f), stroke = true, strokeWidth = 2.00f),
                VectorLayer("M7.40,12.00 H16.60", stroke = true, strokeWidth = 2.65f)
            )),
            "bluetooth" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(roundedRectPath(4.0f, 2.4f, 16.0f, 19.2f, 6.4f), fill = true, fillAlpha = 0.22f),
                VectorLayer("M7.80,8.20 L16.20,15.80 L12.00,19.40 V4.60 L16.20,8.20 L7.80,15.80", stroke = true, strokeWidth = 2.25f)
            )),
            "alarm" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(circlePath(12.0f, 13.0f, 7.6f), fill = true, fillAlpha = 0.28f),
                VectorLayer(circlePath(12.0f, 13.0f, 7.6f), stroke = true, strokeWidth = 2.00f),
                VectorLayer("M4.20,6.20 L7.40,3.60 M19.80,6.20 L16.60,3.60", stroke = true, strokeWidth = 2.25f),
                VectorLayer("M12.00,9.00 V13.10 L14.90,14.80", stroke = true, strokeWidth = 2.25f)
            )),
            "nfc" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(roundedRectPath(3.2f, 3.2f, 17.6f, 17.6f, 4.5f), fill = true, fillAlpha = 0.26f),
                VectorLayer(roundedRectPath(3.2f, 3.2f, 17.6f, 17.6f, 4.5f), stroke = true, strokeWidth = 1.95f),
                VectorLayer("M8.80,8.20 V15.80 M8.80,8.40 L15.20,15.60 M15.20,8.20 V15.80", stroke = true, strokeWidth = 2.20f)
            )),
            "rotation" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(circlePath(12.0f, 12.0f, 8.2f), fill = true, fillAlpha = 0.22f),
                VectorLayer("M18.60,9.40 A7.20,7.20 0 1 0 19.00,13.60", stroke = true, strokeWidth = 2.15f),
                VectorLayer("M16.20,6.20 L19.20,9.60 L15.20,10.20", stroke = true, strokeWidth = 2.10f)
            ))
        ),
        emblem = VectorGlyph(24f, 24f, listOf(
            VectorLayer("M12.00,2.60 L20.80,12.00 L12.00,21.40 L3.20,12.00 Z", fill = true, fillAlpha = 0.28f),
            VectorLayer("M12.00,2.60 L20.80,12.00 L12.00,21.40 L3.20,12.00 Z", stroke = true, strokeWidth = 2.00f),
            VectorLayer("M12.00,6.80 L16.80,12.00 L12.00,17.20 L7.20,12.00 Z", fill = true)
        ))
    )

    // -------------------------------------------------------------------------
    // 7. GLYPH — Micro-dot matrix (Nothing OS inspired fine circular dot grid)
    // -------------------------------------------------------------------------
    private fun glyphSignalGlyph(level: Int): VectorGlyph {
        val xs = floatArrayOf(4.0f, 8.0f, 12.0f, 16.0f, 20.0f)
        val dotCounts = intArrayOf(1, 2, 3, 4, 5)
        val baseY = 19.6f
        val stepY = 3.55f
        val activePts = mutableListOf<Pair<Float, Float>>()
        val mutedPts = mutableListOf<Pair<Float, Float>>()
        for (col in 0 until 5) {
            val isActive = (col + 1) <= level
            val target = if (isActive) activePts else mutedPts
            for (row in 0 until dotCounts[col]) {
                target += xs[col] to (baseY - row * stepY)
            }
        }
        val layers = mutableListOf<VectorLayer>()
        if (mutedPts.isNotEmpty()) {
            layers += VectorLayer(dotClusterPath(mutedPts, 1.18f), fill = true, fillAlpha = 0.28f)
        }
        if (activePts.isNotEmpty()) {
            layers += VectorLayer(dotClusterPath(activePts, 1.18f), fill = true, fillAlpha = 1.0f)
        }
        return VectorGlyph(24f, 24f, layers)
    }

    private fun glyphWifiGlyph(level: Int): VectorGlyph {
        val r = 1.18f
        val b1 = listOf(12.0f to 19.4f)
        val b2 = listOf(8.6f to 15.6f, 12.0f to 14.5f, 15.4f to 15.6f)
        val b3 = listOf(5.8f to 12.3f, 8.8f to 10.6f, 12.0f to 10.0f, 15.2f to 10.6f, 18.2f to 12.3f)
        val b4 = listOf(3.0f to 9.1f, 6.0f to 7.0f, 9.0f to 5.8f, 12.0f to 5.4f, 15.0f to 5.8f, 18.0f to 7.0f, 21.0f to 9.1f)
        return VectorGlyph(24f, 24f, listOf(
            VectorLayer(dotClusterPath(b1, r), fill = true, fillAlpha = if (level >= 1) 1.0f else 0.28f),
            VectorLayer(dotClusterPath(b2, r), fill = true, fillAlpha = if (level >= 2) 1.0f else 0.28f),
            VectorLayer(dotClusterPath(b3, r), fill = true, fillAlpha = if (level >= 3) 1.0f else 0.28f),
            VectorLayer(dotClusterPath(b4, r), fill = true, fillAlpha = if (level >= 4) 1.0f else 0.28f)
        ))
    }

    private val GLYPH_PACK = BuiltInPackSpec(
        id = "glyph",
        displayName = "Glyph",
        batteryStyleId = "glyph_pill",
        batteryLabel = "Glyph Matrix",
        subtitle = "Crisp micro-dot matrix signal, curved dot-arc Wi-Fi, dotted battery meter & dot-grid system icons",
        credit = "StatusCraft Original",
        signalLevels = (0..5).associateWith { glyphSignalGlyph(it) },
        wifiLevels = (0..4).associateWith { glyphWifiGlyph(it) },
        systemIcons = mapOf(
            "airplane" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(dotClusterPath(listOf(
                    12f to 4f, 12f to 7.2f, 12f to 10.4f, 12f to 13.6f, 12f to 16.8f, 12f to 20f,
                    8.8f to 10.4f, 5.6f to 12.2f, 2.8f to 14.0f,
                    15.2f to 10.4f, 18.4f to 12.2f, 21.2f to 14.0f,
                    9.0f to 19.6f, 15.0f to 19.6f
                ), 1.15f), fill = true)
            )),
            "hotspot" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(dotClusterPath(listOf(
                    12f to 12f,
                    8.4f to 9.2f, 7.6f to 12f, 8.4f to 14.8f,
                    15.6f to 9.2f, 16.4f to 12f, 15.6f to 14.8f,
                    5.2f to 6.8f, 3.8f to 10.0f, 3.8f to 14.0f, 5.2f to 17.2f,
                    18.8f to 6.8f, 20.2f to 10.0f, 20.2f to 14.0f, 18.8f to 17.2f
                ), 1.15f), fill = true)
            )),
            "battery_saver" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(dotClusterPath(listOf(
                    12f to 3.4f, 8.4f to 4.8f, 15.6f to 4.8f, 5.2f to 6.8f, 18.8f to 6.8f,
                    5.2f to 10.4f, 18.8f to 10.4f, 5.8f to 14.0f, 18.2f to 14.0f,
                    7.8f to 17.2f, 16.2f to 17.2f, 10.2f to 19.6f, 13.8f to 19.6f, 12f to 20.8f
                ), 1.05f), fill = true, fillAlpha = 0.55f),
                VectorLayer(dotClusterPath(listOf(
                    12f to 9.0f, 12f to 12.0f, 12f to 15.0f, 9.0f to 12.0f, 15.0f to 12.0f
                ), 1.18f), fill = true)
            )),
            "vpn" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(dotClusterPath(listOf(
                    7.2f to 8.0f, 4.6f to 10.0f, 4.6f to 14.0f, 7.2f to 16.0f, 9.8f to 14.0f, 9.8f to 10.0f,
                    12.8f to 12.0f, 15.8f to 12.0f, 18.8f to 12.0f, 21.4f to 12.0f,
                    17.4f to 15.0f, 20.6f to 15.0f
                ), 1.15f), fill = true)
            )),
            "volume_mute" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(dotClusterPath(listOf(
                    4.0f to 10.2f, 4.0f to 13.8f, 7.2f to 10.2f, 7.2f to 13.8f,
                    10.4f to 7.4f, 10.4f to 10.6f, 10.4f to 13.4f, 10.4f to 16.6f,
                    13.2f to 5.6f, 13.2f to 18.4f,
                    16.8f to 9.4f, 20.4f to 14.6f, 20.4f to 9.4f, 16.8f to 14.6f, 18.6f to 12.0f
                ), 1.12f), fill = true)
            )),
            "volume_vibrate" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(dotClusterPath(listOf(
                    9.0f to 5.2f, 12.0f to 5.2f, 15.0f to 5.2f,
                    9.0f to 8.6f, 15.0f to 8.6f,
                    9.0f to 12.0f, 15.0f to 12.0f,
                    9.0f to 15.4f, 15.0f to 15.4f,
                    9.0f to 18.8f, 12.0f to 18.8f, 15.0f to 18.8f,
                    4.4f to 8.6f, 4.4f to 12.0f, 4.4f to 15.4f,
                    19.6f to 8.6f, 19.6f to 12.0f, 19.6f to 15.4f
                ), 1.12f), fill = true)
            )),
            "dnd" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(dotClusterPath(listOf(
                    12f to 3.6f, 16.2f to 4.8f, 19.2f to 7.8f, 20.4f to 12f,
                    19.2f to 16.2f, 16.2f to 19.2f, 12f to 20.4f, 7.8f to 19.2f,
                    4.8f to 16.2f, 3.6f to 12f, 4.8f to 7.8f, 7.8f to 4.8f
                ), 1.10f), fill = true, fillAlpha = 0.55f),
                VectorLayer(dotClusterPath(listOf(
                    7.8f to 12f, 10.6f to 12f, 13.4f to 12f, 16.2f to 12f
                ), 1.18f), fill = true)
            )),
            "bluetooth" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(dotClusterPath(listOf(
                    12f to 4.0f, 12f to 7.2f, 12f to 10.4f, 12f to 13.6f, 12f to 16.8f, 12f to 20.0f,
                    14.8f to 6.4f, 17.2f to 8.6f, 14.8f to 10.6f,
                    14.8f to 13.4f, 17.2f to 15.4f, 14.8f to 17.6f,
                    8.6f to 8.6f, 8.6f to 15.4f
                ), 1.12f), fill = true)
            )),
            "alarm" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(dotClusterPath(listOf(
                    5.2f to 4.8f, 18.8f to 4.8f,
                    12f to 6.0f, 15.8f to 7.2f, 18.2f to 10.2f, 18.8f to 13.8f,
                    16.8f to 17.2f, 13.6f to 19.4f, 10.4f to 19.4f, 7.2f to 17.2f,
                    5.2f to 13.8f, 5.8f to 10.2f, 8.2f to 7.2f
                ), 1.05f), fill = true, fillAlpha = 0.55f),
                VectorLayer(dotClusterPath(listOf(
                    12f to 9.6f, 12f to 12.8f, 14.8f to 14.4f
                ), 1.16f), fill = true)
            )),
            "nfc" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(dotClusterPath(listOf(
                    5.4f to 6.0f, 5.4f to 9.6f, 5.4f to 13.2f, 5.4f to 16.8f,
                    8.8f to 8.6f, 11.4f to 11.2f, 14.0f to 13.8f, 16.2f to 16.2f,
                    18.6f to 6.0f, 18.6f to 9.6f, 18.6f to 13.2f, 18.6f to 16.8f
                ), 1.15f), fill = true)
            )),
            "rotation" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(dotClusterPath(listOf(
                    12f to 4.2f, 15.8f to 5.4f, 18.4f to 8.2f,
                    18.8f to 15.0f, 16.0f to 18.4f, 12f to 19.8f,
                    8.0f to 18.4f, 5.2f to 15.2f, 4.8f to 11.2f, 6.6f to 7.4f, 9.2f to 5.2f,
                    18.8f to 5.4f, 15.8f to 8.4f
                ), 1.10f), fill = true)
            ))
        ),
        emblem = VectorGlyph(24f, 24f, listOf(
            VectorLayer(dotClusterPath(listOf(
                12f to 4.0f, 16.0f to 5.2f, 18.8f to 8.0f, 20.0f to 12.0f,
                18.8f to 16.0f, 16.0f to 18.8f, 12.0f to 20.0f, 8.0f to 18.8f,
                5.2f to 16.0f, 4.0f to 12.0f, 5.2f to 8.0f, 8.0f to 5.2f,
                12.0f to 9.2f, 14.8f to 12.0f, 12.0f to 14.8f, 9.2f to 12.0f
            ), 1.18f), fill = true)
        ))
    )

    // -------------------------------------------------------------------------
    // 8. CHIP — Knockout squircle badges (bold negative-space cutouts)
    // -------------------------------------------------------------------------
    private val CHIP_BADGE_SHELL = roundedRectPath(2.0f, 2.0f, 20.0f, 20.0f, 5.4f)

    private fun chipSignalGlyph(level: Int): VectorGlyph {
        val barCutouts = StringBuilder(CHIP_BADGE_SHELL)
        val xs = floatArrayOf(5.2f, 8.8f, 12.4f, 16.0f)
        val hs = floatArrayOf(4.2f, 6.8f, 9.4f, 12.0f)
        val layers = mutableListOf<VectorLayer>()
        // Punch all 4 bar slots cleanly out of a crisp recessed squircle chip, then fill active slots solid
        for (i in 0 until 4) {
            barCutouts.append(" ").append(roundedRectPath(xs[i], 18.0f - hs[i], 2.5f, hs[i], 1.1f))
        }
        layers += VectorLayer(barCutouts.toString(), fill = true, fillAlpha = 0.34f, evenOdd = true)
        for (i in 0 until 4) {
            if ((i + 1) <= level) {
                layers += VectorLayer(roundedRectPath(xs[i], 18.0f - hs[i], 2.5f, hs[i], 1.1f), fill = true)
            }
        }
        return VectorGlyph(24f, 24f, layers)
    }

    private fun chipWifiGlyph(level: Int): VectorGlyph = VectorGlyph(24f, 24f, listOf(
        VectorLayer(CHIP_BADGE_SHELL, fill = true, fillAlpha = 0.28f),
        VectorLayer(circlePath(12.0f, 17.50f, 1.65f), fill = true, fillAlpha = if (level >= 1) 1.0f else 0.25f),
        VectorLayer("M8.60,14.10 A4.90,4.90 0 0 1 15.40,14.10", stroke = true, strokeWidth = 2.25f, strokeAlpha = if (level >= 2) 1.0f else 0.25f),
        VectorLayer("M6.20,11.15 A8.30,8.30 0 0 1 17.80,11.15", stroke = true, strokeWidth = 2.25f, strokeAlpha = if (level >= 3) 1.0f else 0.25f),
        VectorLayer("M4.20,8.45 A11.40,11.40 0 0 1 19.80,8.45", stroke = true, strokeWidth = 2.25f, strokeAlpha = if (level >= 4) 1.0f else 0.25f)
    ))

    private val CHIP_PACK = BuiltInPackSpec(
        id = "chip",
        displayName = "Chip",
        batteryStyleId = "chip_badge",
        batteryLabel = "Chip Badge",
        subtitle = "Tactile squircle badges with negative-space knockout silhouettes for maximum small-size legibility",
        credit = "StatusCraft Original",
        signalLevels = (0..5).associateWith { lvl -> chipSignalGlyph(lvl.coerceAtMost(4)) },
        wifiLevels = (0..4).associateWith { chipWifiGlyph(it) },
        systemIcons = mapOf(
            "airplane" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(
                    "$CHIP_BADGE_SHELL M12.00,5.20 L13.40,10.20 L18.40,12.60 V14.20 L13.30,12.80 L13.10,16.40 L15.10,17.70 V18.80 L12.00,18.00 L8.90,18.80 V17.70 L10.90,16.40 L10.70,12.80 L5.60,14.20 V12.60 L10.60,10.20 Z",
                    fill = true,
                    evenOdd = true
                )
            )),
            "hotspot" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(
                    "$CHIP_BADGE_SHELL ${circlePath(12.0f, 12.0f, 6.2f)} ${circlePath(12.0f, 12.0f, 3.6f)} ${circlePath(12.0f, 12.0f, 1.7f)}",
                    fill = true,
                    evenOdd = true
                )
            )),
            "battery_saver" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(
                    "$CHIP_BADGE_SHELL M10.60,6.60 H13.40 V10.60 H17.40 V13.40 H13.40 V17.40 H10.60 V13.40 H6.60 V10.60 H10.60 Z",
                    fill = true,
                    evenOdd = true
                )
            )),
            "vpn" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(
                    "$CHIP_BADGE_SHELL ${circlePath(8.6f, 12.0f, 3.3f)} ${rectPath(11.4f, 10.9f, 7.6f, 2.2f)} ${rectPath(15.2f, 12.6f, 1.8f, 2.8f)} ${rectPath(17.4f, 12.6f, 1.6f, 2.2f)}",
                    fill = true,
                    evenOdd = true
                )
            )),
            "volume_mute" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(
                    "$CHIP_BADGE_SHELL M5.20,9.80 H8.40 L12.80,6.40 V17.60 L8.40,14.20 H5.20 Z M15.20,9.20 L16.60,10.60 L18.00,9.20 L19.20,10.40 L17.80,11.80 L19.20,13.20 L18.00,14.40 L16.60,13.00 L15.20,14.40 L14.00,13.20 L15.40,11.80 L14.00,10.40 Z",
                    fill = true,
                    evenOdd = true
                )
            )),
            "volume_vibrate" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(
                    "$CHIP_BADGE_SHELL ${roundedRectPath(8.6f, 5.6f, 6.8f, 12.8f, 1.4f)} ${rectPath(5.4f, 8.2f, 1.8f, 7.6f)} ${rectPath(16.8f, 8.2f, 1.8f, 7.6f)}",
                    fill = true,
                    evenOdd = true
                )
            )),
            "dnd" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(
                    "$CHIP_BADGE_SHELL ${roundedRectPath(6.2f, 10.4f, 11.6f, 3.2f, 1.6f)}",
                    fill = true,
                    evenOdd = true
                )
            )),
            "bluetooth" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(
                    "$CHIP_BADGE_SHELL M11.20,5.20 L16.80,9.20 L13.40,12.00 L16.80,14.80 L11.20,18.80 V13.60 L8.40,15.80 L7.20,14.40 L10.20,12.00 L7.20,9.60 L8.40,8.20 L11.20,10.40 Z",
                    fill = true,
                    evenOdd = true
                )
            )),
            "alarm" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(
                    "$CHIP_BADGE_SHELL ${circlePath(12.0f, 12.4f, 6.2f)} ${circlePath(12.0f, 12.4f, 4.2f)}",
                    fill = true,
                    evenOdd = true
                ),
                VectorLayer("M12.00,9.60 V12.50 L14.10,13.90", stroke = true, strokeWidth = 1.95f)
            )),
            "nfc" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(
                    "$CHIP_BADGE_SHELL M6.60,6.60 H9.00 L15.00,14.20 V6.60 H17.40 V17.40 H15.00 L9.00,9.80 V17.40 H6.60 Z",
                    fill = true,
                    evenOdd = true
                )
            )),
            "rotation" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(
                    "$CHIP_BADGE_SHELL ${circlePath(12.0f, 12.0f, 6.0f)} ${circlePath(12.0f, 12.0f, 3.8f)}",
                    fill = true,
                    evenOdd = true
                )
            ))
        ),
        emblem = VectorGlyph(24f, 24f, listOf(
            VectorLayer(
                "$CHIP_BADGE_SHELL M12.00,6.20 L17.60,12.00 L12.00,17.80 L6.40,12.00 Z",
                fill = true,
                evenOdd = true
            )
        ))
    )

    // -------------------------------------------------------------------------
    // 9. APEX — Chamfered 45° technical geometry (zero soft curves)
    // -------------------------------------------------------------------------
    private fun apexSignalGlyph(level: Int): VectorGlyph {
        // 4 diagonal-sliced chamfered trapezoid bars
        val bars = listOf(
            "M2.60,16.80 L5.80,14.20 V20.40 H2.60 Z",
            "M7.40,13.00 L10.60,10.40 V20.40 H7.40 Z",
            "M12.20,9.20 L15.40,6.60 V20.40 H12.20 Z",
            "M17.00,5.40 L20.40,2.80 V20.40 H17.00 Z"
        )
        return VectorGlyph(24f, 24f, bars.mapIndexed { idx, p ->
            VectorLayer(p, fill = true, fillAlpha = if ((idx + 1) <= level) 1.0f else 0.25f)
        })
    }

    private fun apexWifiGlyph(level: Int): VectorGlyph = VectorGlyph(24f, 24f, listOf(
        VectorLayer("M12.00,16.80 L14.40,19.20 L12.00,21.40 L9.60,19.20 Z", fill = true, fillAlpha = if (level >= 1) 1.0f else 0.25f),
        VectorLayer("M7.60,15.20 L10.20,12.60 H13.80 L16.40,15.20", stroke = true, strokeWidth = 2.35f, strokeAlpha = if (level >= 2) 1.0f else 0.25f, roundCap = false),
        VectorLayer("M4.80,11.80 L8.80,8.20 H15.20 L19.20,11.80", stroke = true, strokeWidth = 2.35f, strokeAlpha = if (level >= 3) 1.0f else 0.25f, roundCap = false),
        VectorLayer("M2.20,8.20 L7.20,3.80 H16.80 L21.80,8.20", stroke = true, strokeWidth = 2.35f, strokeAlpha = if (level >= 4) 1.0f else 0.25f, roundCap = false)
    ))

    private val APEX_PACK = BuiltInPackSpec(
        id = "apex",
        displayName = "Apex",
        batteryStyleId = "apex_bar",
        batteryLabel = "Apex Chassis",
        subtitle = "45° chamfered technical geometry with beveled octagons, mitered corners & angled signal bars",
        credit = "StatusCraft Original",
        signalLevels = (0..5).associateWith { lvl -> apexSignalGlyph(lvl.coerceAtMost(4)) },
        wifiLevels = (0..4).associateWith { apexWifiGlyph(it) },
        systemIcons = mapOf(
            "airplane" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M12.00,2.60 L14.00,8.40 L21.40,12.40 L20.20,14.60 L13.80,12.60 L13.40,17.20 L16.20,19.00 L15.40,20.80 L12.00,19.40 L8.60,20.80 L7.80,19.00 L10.60,17.20 L10.20,12.60 L3.80,14.60 L2.60,12.40 L10.00,8.40 Z", fill = true)
            )),
            "hotspot" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M12.00,9.80 L14.20,12.00 L12.00,14.20 L9.80,12.00 Z", fill = true),
                VectorLayer("M7.60,16.20 L5.40,14.00 V10.00 L7.60,7.80 M16.40,7.80 L18.60,10.00 V14.00 L16.40,16.20", stroke = true, strokeWidth = 2.20f, roundCap = false),
                VectorLayer("M5.20,18.80 L2.40,16.00 V8.00 L5.20,5.20 M18.80,5.20 L21.60,8.00 V16.00 L18.80,18.80", stroke = true, strokeWidth = 2.15f, roundCap = false)
            )),
            "battery_saver" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M12.00,2.60 L20.20,5.80 V14.60 L12.00,21.40 L3.80,14.60 V5.80 Z", stroke = true, strokeWidth = 2.20f, roundCap = false),
                VectorLayer("M12.00,8.40 V15.20 M8.60,11.80 H15.40", stroke = true, strokeWidth = 2.30f, roundCap = false)
            )),
            "vpn" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(chamferRectPath(2.8f, 7.2f, 9.6f, 9.6f, 2.8f), stroke = true, strokeWidth = 2.20f, roundCap = false),
                VectorLayer("M12.40,12.00 H21.40 M17.60,12.00 V16.00 M20.80,12.00 V15.20", stroke = true, strokeWidth = 2.25f, roundCap = false)
            )),
            "volume_mute" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M3.00,8.80 H7.40 L13.00,4.40 V19.60 L7.40,15.20 H3.00 Z", stroke = true, strokeWidth = 2.15f, roundCap = false),
                VectorLayer("M16.20,9.00 L21.00,15.00 M21.00,9.00 L16.20,15.00", stroke = true, strokeWidth = 2.25f, roundCap = false)
            )),
            "volume_vibrate" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(chamferRectPath(7.4f, 3.8f, 9.2f, 16.4f, 2.0f), stroke = true, strokeWidth = 2.15f, roundCap = false),
                VectorLayer("M4.20,7.20 L2.60,10.00 L4.20,12.00 L2.60,14.00 L4.20,16.80 M19.80,7.20 L21.40,10.00 L19.80,12.00 L21.40,14.00 L19.80,16.80", stroke = true, strokeWidth = 2.05f, roundCap = false)
            )),
            "dnd" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(chamferRectPath(3.2f, 3.2f, 17.6f, 17.6f, 5.2f), stroke = true, strokeWidth = 2.25f, roundCap = false),
                VectorLayer("M7.60,12.00 H16.40", stroke = true, strokeWidth = 2.50f, roundCap = false)
            )),
            "bluetooth" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M7.20,7.60 L17.00,16.00 L12.00,20.20 V3.80 L17.00,8.00 L7.20,16.40", stroke = true, strokeWidth = 2.25f, roundCap = false)
            )),
            "alarm" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(chamferRectPath(4.2f, 5.2f, 15.6f, 15.6f, 4.6f), stroke = true, strokeWidth = 2.15f, roundCap = false),
                VectorLayer("M3.40,6.20 L6.80,2.80 M20.60,6.20 L17.20,2.80", stroke = true, strokeWidth = 2.20f, roundCap = false),
                VectorLayer("M12.00,9.00 V13.00 L15.00,15.00", stroke = true, strokeWidth = 2.20f, roundCap = false)
            )),
            "nfc" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(chamferRectPath(3.2f, 3.2f, 17.6f, 17.6f, 4.2f), stroke = true, strokeWidth = 2.15f, roundCap = false),
                VectorLayer("M8.60,16.20 V7.80 L15.40,16.20 V7.80", stroke = true, strokeWidth = 2.15f, roundCap = false)
            )),
            "rotation" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M18.60,8.60 L15.60,5.00 H8.40 L4.60,8.80 V15.20 L8.40,19.00 H15.60 L19.00,15.60", stroke = true, strokeWidth = 2.15f, roundCap = false),
                VectorLayer("M15.60,8.80 H19.20 V5.20", stroke = true, strokeWidth = 2.10f, roundCap = false)
            ))
        ),
        emblem = VectorGlyph(24f, 24f, listOf(
            VectorLayer(chamferRectPath(3.0f, 3.0f, 18.0f, 18.0f, 5.4f), stroke = true, strokeWidth = 2.20f, roundCap = false),
            VectorLayer("M8.40,15.80 L12.00,7.20 L15.60,15.80 M9.60,13.40 H14.40", stroke = true, strokeWidth = 2.15f, roundCap = false)
        ))
    )

    // -------------------------------------------------------------------------
    // 10. AIR — Ultra-minimal hairline open line art (1.60u delicate strokes)
    // -------------------------------------------------------------------------
    private fun airSignalGlyph(level: Int): VectorGlyph {
        val xs = floatArrayOf(3.8f, 7.9f, 12.0f, 16.1f, 20.2f)
        val tops = floatArrayOf(15.6f, 12.8f, 10.0f, 7.2f, 4.4f)
        return VectorGlyph(24f, 24f, (0 until 5).map { i ->
            VectorLayer(
                "M${xs[i]},${tops[i]} V19.80",
                stroke = true,
                strokeWidth = 1.65f,
                strokeAlpha = if ((i + 1) <= level) 1.0f else 0.26f
            )
        })
    }

    private fun airWifiGlyph(level: Int): VectorGlyph = VectorGlyph(24f, 24f, listOf(
        VectorLayer(circlePath(12.0f, 18.80f, 1.35f), stroke = true, strokeWidth = 1.60f, strokeAlpha = if (level >= 1) 1.0f else 0.26f),
        VectorLayer("M8.40,15.00 A5.20,5.20 0 0 1 15.60,15.00", stroke = true, strokeWidth = 1.60f, strokeAlpha = if (level >= 2) 1.0f else 0.26f),
        VectorLayer("M5.50,11.60 A9.30,9.30 0 0 1 18.50,11.60", stroke = true, strokeWidth = 1.60f, strokeAlpha = if (level >= 3) 1.0f else 0.26f),
        VectorLayer("M2.60,8.20 A13.50,13.50 0 0 1 21.40,8.20", stroke = true, strokeWidth = 1.60f, strokeAlpha = if (level >= 4) 1.0f else 0.26f)
    ))

    private val AIR_PACK = BuiltInPackSpec(
        id = "air",
        displayName = "Air",
        batteryStyleId = "air_capsule",
        batteryLabel = "Air Hairline",
        subtitle = "Feather-light 1.6dp hairline open line art with airy curves and zero heavy fills",
        credit = "StatusCraft Original",
        signalLevels = (0..5).associateWith { airSignalGlyph(it) },
        wifiLevels = (0..4).associateWith { airWifiGlyph(it) },
        systemIcons = mapOf(
            "airplane" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M12.00,3.20 V20.40 M4.00,14.20 L12.00,8.60 L20.00,14.20 M8.80,19.80 L12.00,17.80 L15.20,19.80", stroke = true, strokeWidth = 1.65f)
            )),
            "hotspot" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(circlePath(12.0f, 12.0f, 1.55f), stroke = true, strokeWidth = 1.60f),
                VectorLayer("M8.20,15.40 A5.20,5.20 0 0 1 8.20,8.60 M15.80,8.60 A5.20,5.20 0 0 1 15.80,15.40", stroke = true, strokeWidth = 1.60f),
                VectorLayer("M5.20,18.20 A9.20,9.20 0 0 1 5.20,5.80 M18.80,5.80 A9.20,9.20 0 0 1 18.80,18.20", stroke = true, strokeWidth = 1.60f)
            )),
            "battery_saver" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M12.00,3.00 L19.80,6.20 V12.40 C19.80,16.80 16.40,19.80 12.00,21.00 C7.60,19.80 4.20,16.80 4.20,12.40 V6.20 Z", stroke = true, strokeWidth = 1.65f),
                VectorLayer("M12.00,8.80 V15.20 M8.80,12.00 H15.20", stroke = true, strokeWidth = 1.65f)
            )),
            "vpn" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(circlePath(7.8f, 12.0f, 4.4f), stroke = true, strokeWidth = 1.65f),
                VectorLayer("M12.20,12.00 H21.00 M17.40,12.00 V15.80 M20.40,12.00 V14.80", stroke = true, strokeWidth = 1.65f)
            )),
            "volume_mute" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M3.60,9.40 H7.40 L12.80,5.00 V19.00 L7.40,14.60 H3.60 Z", stroke = true, strokeWidth = 1.65f),
                VectorLayer("M16.20,9.40 L20.80,14.60 M20.80,9.40 L16.20,14.60", stroke = true, strokeWidth = 1.65f)
            )),
            "volume_vibrate" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(roundedRectPath(7.6f, 4.2f, 8.8f, 15.6f, 2.2f), stroke = true, strokeWidth = 1.65f),
                VectorLayer("M4.20,8.00 V16.00 M19.80,8.00 V16.00", stroke = true, strokeWidth = 1.60f)
            )),
            "dnd" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(circlePath(12.0f, 12.0f, 8.6f), stroke = true, strokeWidth = 1.65f),
                VectorLayer("M7.80,12.00 H16.20", stroke = true, strokeWidth = 1.75f)
            )),
            "bluetooth" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M7.60,8.00 L16.60,15.80 L12.00,19.80 V4.20 L16.60,8.20 L7.60,16.00", stroke = true, strokeWidth = 1.65f)
            )),
            "alarm" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(circlePath(12.0f, 13.0f, 7.4f), stroke = true, strokeWidth = 1.65f),
                VectorLayer("M4.20,6.20 L7.40,3.60 M19.80,6.20 L16.60,3.60 M12.00,9.20 V13.10 L14.80,14.80", stroke = true, strokeWidth = 1.65f)
            )),
            "nfc" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(roundedRectPath(3.6f, 3.6f, 16.8f, 16.8f, 4.4f), stroke = true, strokeWidth = 1.65f),
                VectorLayer("M8.80,15.80 V8.20 L15.20,15.80 V8.20", stroke = true, strokeWidth = 1.65f)
            )),
            "rotation" to VectorGlyph(24f, 24f, listOf(
                VectorLayer("M18.60,9.20 A7.20,7.20 0 1 0 19.00,13.80 M16.00,6.20 L19.00,9.40 L15.20,10.00", stroke = true, strokeWidth = 1.65f)
            ))
        ),
        emblem = VectorGlyph(24f, 24f, listOf(
            VectorLayer("M4.00,16.40 C7.20,7.60 14.80,4.80 20.00,5.20 C19.40,11.60 15.60,17.20 8.20,18.40", stroke = true, strokeWidth = 1.65f),
            VectorLayer("M4.00,19.40 L14.60,9.60", stroke = true, strokeWidth = 1.65f)
        ))
    )

    // -------------------------------------------------------------------------
    // 11. 8-BIT — Crisp retro pixel-grid snapped silhouettes (12x12 @ 2u cells)
    // -------------------------------------------------------------------------
    private fun pixel8SignalGlyph(level: Int): VectorGlyph {
        val cols = listOf(
            listOf(1 to 9, 1 to 8),
            listOf(3 to 9, 3 to 8, 3 to 7, 3 to 6),
            listOf(5 to 9, 5 to 8, 5 to 7, 5 to 6, 5 to 5),
            listOf(7 to 9, 7 to 8, 7 to 7, 7 to 6, 7 to 5, 7 to 4, 7 to 3),
            listOf(9 to 9, 9 to 8, 9 to 7, 9 to 6, 9 to 5, 9 to 4, 9 to 3, 9 to 2)
        )
        val active = mutableListOf<Pair<Int, Int>>()
        val muted = mutableListOf<Pair<Int, Int>>()
        cols.forEachIndexed { idx, cells ->
            if ((idx + 1) <= level) active += cells else muted += cells
        }
        val layers = mutableListOf<VectorLayer>()
        if (muted.isNotEmpty()) {
            layers += VectorLayer(pixelGridPath(muted, 2f, 1f), fill = true, fillAlpha = 0.26f)
        }
        if (active.isNotEmpty()) {
            layers += VectorLayer(pixelGridPath(active, 2f, 1f), fill = true)
        }
        return VectorGlyph(24f, 24f, layers)
    }

    private fun pixel8WifiGlyph(level: Int): VectorGlyph {
        val b1 = listOf(5 to 9, 6 to 9)
        val b2 = listOf(4 to 7, 5 to 6, 6 to 6, 7 to 7)
        val b3 = listOf(2 to 5, 3 to 4, 4 to 4, 5 to 4, 6 to 4, 7 to 4, 8 to 4, 9 to 5)
        val b4 = listOf(0 to 3, 1 to 2, 2 to 2, 3 to 1, 4 to 1, 5 to 1, 6 to 1, 7 to 1, 8 to 1, 9 to 2, 10 to 2, 11 to 3)
        return VectorGlyph(24f, 24f, listOf(
            VectorLayer(pixelGridPath(b1), fill = true, fillAlpha = if (level >= 1) 1.0f else 0.26f),
            VectorLayer(pixelGridPath(b2), fill = true, fillAlpha = if (level >= 2) 1.0f else 0.26f),
            VectorLayer(pixelGridPath(b3), fill = true, fillAlpha = if (level >= 3) 1.0f else 0.26f),
            VectorLayer(pixelGridPath(b4), fill = true, fillAlpha = if (level >= 4) 1.0f else 0.26f)
        ))
    }

    private val PIXEL8_PACK = BuiltInPackSpec(
        id = "pixel8",
        displayName = "8-Bit",
        batteryStyleId = "pixel8_bar",
        batteryLabel = "8-Bit Pixel",
        subtitle = "Crisp pixel-grid snapped retro signal, stair-step Wi-Fi, blocky pixel battery & 8-bit system icons",
        credit = "StatusCraft Original",
        signalLevels = (0..5).associateWith { pixel8SignalGlyph(it) },
        wifiLevels = (0..4).associateWith { pixel8WifiGlyph(it) },
        systemIcons = mapOf(
            "airplane" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(pixelGridPath(listOf(
                    5 to 1, 6 to 1, 5 to 2, 6 to 2, 5 to 3, 6 to 3,
                    4 to 4, 5 to 4, 6 to 4, 7 to 4,
                    2 to 5, 3 to 5, 4 to 5, 5 to 5, 6 to 5, 7 to 5, 8 to 5, 9 to 5,
                    1 to 6, 2 to 6, 5 to 6, 6 to 6, 9 to 6, 10 to 6,
                    5 to 7, 6 to 7, 5 to 8, 6 to 8,
                    4 to 9, 5 to 9, 6 to 9, 7 to 9,
                    3 to 10, 8 to 10
                )), fill = true)
            )),
            "hotspot" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(pixelGridPath(listOf(
                    5 to 5, 6 to 5, 5 to 6, 6 to 6,
                    3 to 4, 3 to 5, 3 to 6, 3 to 7,
                    8 to 4, 8 to 5, 8 to 6, 8 to 7,
                    1 to 3, 1 to 4, 1 to 5, 1 to 6, 1 to 7, 1 to 8, 2 to 2, 2 to 9,
                    10 to 3, 10 to 4, 10 to 5, 10 to 6, 10 to 7, 10 to 8, 9 to 2, 9 to 9
                )), fill = true)
            )),
            "battery_saver" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(pixelGridPath(listOf(
                    4 to 1, 5 to 1, 6 to 1, 7 to 1,
                    2 to 2, 3 to 2, 8 to 2, 9 to 2,
                    2 to 3, 9 to 3, 2 to 4, 9 to 4, 2 to 5, 9 to 5, 2 to 6, 9 to 6,
                    3 to 7, 8 to 7, 3 to 8, 8 to 8, 4 to 9, 7 to 9, 5 to 10, 6 to 10,
                    5 to 4, 6 to 4, 5 to 5, 6 to 5, 4 to 5, 7 to 5, 5 to 6, 6 to 6
                )), fill = true)
            )),
            "vpn" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(pixelGridPath(listOf(
                    2 to 4, 3 to 4, 4 to 4,
                    1 to 5, 5 to 5, 1 to 6, 5 to 6,
                    2 to 7, 3 to 7, 4 to 7,
                    6 to 5, 7 to 5, 8 to 5, 9 to 5, 10 to 5,
                    8 to 6, 8 to 7, 10 to 6, 10 to 7
                )), fill = true)
            )),
            "volume_mute" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(pixelGridPath(listOf(
                    1 to 4, 2 to 4, 3 to 4, 1 to 5, 2 to 5, 3 to 5, 1 to 6, 2 to 6, 3 to 6, 1 to 7, 2 to 7, 3 to 7,
                    4 to 3, 4 to 4, 4 to 5, 4 to 6, 4 to 7, 4 to 8,
                    5 to 2, 5 to 3, 5 to 4, 5 to 5, 5 to 6, 5 to 7, 5 to 8, 5 to 9,
                    7 to 4, 10 to 4, 8 to 5, 9 to 5, 8 to 6, 9 to 6, 7 to 7, 10 to 7
                )), fill = true)
            )),
            "volume_vibrate" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(pixelGridPath(listOf(
                    4 to 2, 5 to 2, 6 to 2, 7 to 2,
                    4 to 3, 7 to 3, 4 to 4, 7 to 4, 4 to 5, 7 to 5, 4 to 6, 7 to 6, 4 to 7, 7 to 7, 4 to 8, 7 to 8,
                    4 to 9, 5 to 9, 6 to 9, 7 to 9,
                    2 to 4, 2 to 5, 2 to 6, 2 to 7,
                    9 to 4, 9 to 5, 9 to 6, 9 to 7
                )), fill = true)
            )),
            "dnd" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(pixelGridPath(listOf(
                    4 to 1, 5 to 1, 6 to 1, 7 to 1,
                    2 to 2, 3 to 2, 8 to 2, 9 to 2,
                    2 to 3, 9 to 3, 1 to 4, 10 to 4, 1 to 5, 10 to 5, 1 to 6, 10 to 6, 1 to 7, 10 to 7,
                    2 to 8, 9 to 8, 2 to 9, 3 to 9, 8 to 9, 9 to 9,
                    4 to 10, 5 to 10, 6 to 10, 7 to 10,
                    3 to 5, 4 to 5, 5 to 5, 6 to 5, 7 to 5, 8 to 5,
                    3 to 6, 4 to 6, 5 to 6, 6 to 6, 7 to 6, 8 to 6
                )), fill = true)
            )),
            "bluetooth" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(pixelGridPath(listOf(
                    5 to 1, 5 to 2, 5 to 3, 5 to 4, 5 to 5, 5 to 6, 5 to 7, 5 to 8, 5 to 9, 5 to 10,
                    6 to 2, 7 to 3, 8 to 4, 7 to 5, 6 to 5,
                    6 to 6, 7 to 6, 8 to 7, 7 to 8, 6 to 9,
                    3 to 3, 4 to 4, 4 to 7, 3 to 8
                )), fill = true)
            )),
            "alarm" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(pixelGridPath(listOf(
                    2 to 1, 3 to 1, 8 to 1, 9 to 1,
                    4 to 2, 5 to 2, 6 to 2, 7 to 2,
                    3 to 3, 8 to 3, 2 to 4, 9 to 4, 2 to 5, 9 to 5, 2 to 6, 9 to 6, 2 to 7, 9 to 7,
                    3 to 8, 8 to 8, 4 to 9, 5 to 9, 6 to 9, 7 to 9,
                    5 to 4, 5 to 5, 5 to 6, 6 to 6, 7 to 7
                )), fill = true)
            )),
            "nfc" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(pixelGridPath(listOf(
                    2 to 2, 3 to 2, 4 to 2, 5 to 2, 6 to 2, 7 to 2, 8 to 2, 9 to 2,
                    2 to 3, 9 to 3, 2 to 4, 9 to 4, 2 to 5, 9 to 5, 2 to 6, 9 to 6, 2 to 7, 9 to 7, 2 to 8, 9 to 8,
                    2 to 9, 3 to 9, 4 to 9, 5 to 9, 6 to 9, 7 to 9, 8 to 9, 9 to 9,
                    4 to 4, 4 to 5, 4 to 6, 4 to 7, 5 to 5, 6 to 6, 7 to 4, 7 to 5, 7 to 6, 7 to 7
                )), fill = true)
            )),
            "rotation" to VectorGlyph(24f, 24f, listOf(
                VectorLayer(pixelGridPath(listOf(
                    4 to 2, 5 to 2, 6 to 2, 7 to 2, 8 to 3, 9 to 4, 7 to 4, 8 to 4, 9 to 2, 9 to 3,
                    3 to 3, 2 to 4, 2 to 5, 2 to 6, 2 to 7, 3 to 8, 4 to 9, 5 to 9, 6 to 9, 7 to 9, 8 to 8, 9 to 7
                )), fill = true)
            ))
        ),
        emblem = VectorGlyph(24f, 24f, listOf(
            VectorLayer(pixelGridPath(listOf(
                4 to 2, 7 to 2, 3 to 3, 5 to 3, 6 to 3, 8 to 3,
                2 to 4, 3 to 4, 4 to 4, 5 to 4, 6 to 4, 7 to 4, 8 to 4, 9 to 4,
                2 to 5, 4 to 5, 5 to 5, 6 to 5, 7 to 5, 9 to 5,
                2 to 6, 3 to 6, 4 to 6, 5 to 6, 6 to 6, 7 to 6, 8 to 6, 9 to 6,
                3 to 7, 8 to 7, 2 to 8, 4 to 8, 7 to 8, 9 to 8
            )), fill = true)
        ))
    )

    // ---------------------------------------------------------------------
    // Sanguine Sigils — BaphoPet daemon theme pack.
    // Chamfered rune bars, angular wifi chevrons, faceted droplet battery
    // and an inverted-pentagram emblem. Geometry ported 1:1 from the
    // workspace theme sheet (baphopet/theme/sanguine_pack).
    // ---------------------------------------------------------------------

    const val SANGUINE_BATTERY_BODY_PATH =
        "M12,1.5 L17.7,11.25 L19.2,16.5 L15.9,22.2 L8.1,22.2 L4.8,16.5 L6.3,11.25 Z"

    const val SANGUINE_BATTERY_BOLT_PATH =
        "M13.2,7.4 L9.2,13.6 L11.6,13.6 L10.4,18.4 L14.8,11.6 L12.3,11.6 Z"

    // Leviathan cross (black-sulphur sigil, Forged cut, batch 5 S2).
    // Single path, NONZERO fill: two overlapping octagonal lobes + staff +
    // tapered bars wound clockwise; lobe cores wound counter-clockwise punch
    // the hollows. Overlaps (staff∩lobes, lobes∩each other) wind to +2 and
    // stay solid — that fusion is the waist the staff lands in.
    const val SANGUINE_LEVIATHAN_PATH =
        "M12.34,18.6 L10.5,20.44 L7.9,20.44 L6.06,18.6 L6.06,16 L7.9,14.16 L10.5,14.16 L12.34,16 Z " +
        "M17.94,18.6 L16.1,20.44 L13.5,20.44 L11.66,18.6 L11.66,16 L13.5,14.16 L16.1,14.16 Z " +
        "M10.77,16.65 L9.85,15.73 L8.55,15.73 L7.63,16.65 L7.63,17.95 L8.55,18.87 L9.85,18.87 L10.77,17.95 Z " +
        "M16.37,16.65 L15.45,15.73 L14.15,15.73 L13.23,16.65 L13.23,17.95 L14.15,18.87 L15.45,18.87 L16.37,17.95 Z " +
        "M11.15,3.4 L11.6,2.9 L12.4,2.9 L12.85,3.4 L12.85,17.3 L11.15,17.3 Z " +
        "M7,6.7 L8.2,6.1 L15.8,6.1 L17,6.7 L15.8,7.3 L8.2,7.3 Z " +
        "M5.9,10.6 L7.3,9.85 L16.7,9.85 L18.1,10.6 L16.7,11.35 L7.3,11.35 Z"

    private fun sanguineSignalGlyph(level: Int): VectorGlyph {
        // Sheet-exact: flat bone bars, bottom-aligned, 4-unit ascending steps
        val layers = mutableListOf<VectorLayer>()
        if (level <= 0) {
            layers += VectorLayer("M1.4,20 L22.6,20 L22.6,21 L1.4,21 Z", fill = true)
        } else {
            val tops = floatArrayOf(15f, 11f, 7f, 3f)
            for (i in 0 until level.coerceAtMost(4)) {
                val x = 1.4f + i * 6f
                layers += VectorLayer(
                    "M$x,21 L$x,${tops[i]} L${x + 3.2f},${tops[i]} L${x + 3.2f},21 Z",
                    fill = true
                )
            }
        }
        return VectorGlyph(24f, 24f, layers)
    }

    private fun sanguineWifiGlyph(level: Int): VectorGlyph {
        // Sheet g-wifi exact: three chevrons + diamond core, revealed by level
        val layers = mutableListOf<VectorLayer>()
        if (level >= 4) {
            layers += VectorLayer("M2.5,8.5 L12,2.5 L21.5,8.5", stroke = true, strokeWidth = 2f)
        }
        if (level >= 3) {
            layers += VectorLayer("M5.5,12.5 L12,8.3 L18.5,12.5", stroke = true, strokeWidth = 2f)
        }
        if (level >= 2) {
            layers += VectorLayer("M8.5,16.3 L12,14 L15.5,16.3", stroke = true, strokeWidth = 2f)
        }
        if (level >= 1) {
            layers += VectorLayer("M12,18.6 L13.3,19.9 L12,21.2 L10.7,19.9 Z", fill = true)
        }
        return VectorGlyph(24f, 24f, layers)
    }

    private fun sanguineSystemIcons(): Map<String, VectorGlyph> = mapOf(
        "airplane" to VectorGlyph(24f, 24f, listOf(
            VectorLayer("M12,3.2 L14.2,10.2 L21,13.4 L21,15.8 L14,14.6 L13.2,19.8 L15,21.2 L12,20.6 L9,21.2 L10.8,19.8 L10,14.6 L3,15.8 L3,13.4 L9.8,10.2 Z", stroke = true, strokeWidth = 1.9f)
        )),
        "hotspot" to VectorGlyph(24f, 24f, listOf(
            VectorLayer("M2.5,8.5 L12,2.5 L21.5,8.5", stroke = true, strokeWidth = 2f),
            VectorLayer("M5.5,12.5 L12,8.3 L18.5,12.5", stroke = true, strokeWidth = 2f),
            VectorLayer("M12,18.6 L13.3,19.9 L12,21.2 L10.7,19.9 Z", fill = true)
        )),
        "battery_saver" to VectorGlyph(24f, 24f, listOf(
            VectorLayer("M12,2.4 L17.1,10.9 L18.5,16.2 L15.3,22.1 L8.7,22.1 L5.5,16.2 L6.9,10.9 Z", stroke = true, strokeWidth = 1.8f),
            VectorLayer("M12,10.6 L13.6,12.2 L12,13.8 L10.4,12.2 Z", fill = true)
        )),
        "vpn" to VectorGlyph(24f, 24f, listOf(
            VectorLayer("M12,3.2 L19.2,6.2 L19.2,13 L12,20.8 L4.8,13 L4.8,6.2 Z", stroke = true, strokeWidth = 2f),
            VectorLayer("M12,9.4 L13.8,11.2 L12,13 L10.2,11.2 Z", fill = true)
        )),
        "volume_mute" to VectorGlyph(24f, 24f, listOf(
            VectorLayer("M4.6,9.4 L8.4,9.4 L12.4,5.8 L12.4,18.2 L8.4,14.6 L4.6,14.6 Z", stroke = true, strokeWidth = 1.9f),
            VectorLayer("M15.6,9.6 L20.4,14.4 M20.4,9.6 L15.6,14.4", stroke = true, strokeWidth = 2f)
        )),
        "volume_vibrate" to VectorGlyph(24f, 24f, listOf(
            VectorLayer("M4.6,9.4 L8.4,9.4 L12.4,5.8 L12.4,18.2 L8.4,14.6 L4.6,14.6 Z", stroke = true, strokeWidth = 1.9f),
            VectorLayer("M15.4,8.8 L17.6,12 L15.4,15.2 M18.6,6.8 L21.4,12 L18.6,17.2", stroke = true, strokeWidth = 1.9f)
        )),
        "dnd" to VectorGlyph(24f, 24f, listOf(
            VectorLayer("M15,3 L9,6.5 L7,12 L9,17.5 L15,21 L12.2,12 Z", stroke = true, strokeWidth = 2.1f)
        )),
        "bluetooth" to VectorGlyph(24f, 24f, listOf(
            VectorLayer("M8,7.5 L16,16.5 L12,20.5 V3.5 L16,7.5 L8,16.5", stroke = true, strokeWidth = 2f)
        )),
        "alarm" to VectorGlyph(24f, 24f, listOf(
            VectorLayer("M12,4 L17.7,6.3 L20,12 L17.7,17.7 L12,20 L6.3,17.7 L4,12 L6.3,6.3 Z", stroke = true, strokeWidth = 2f),
            VectorLayer("M12,12 V7.8 M12,12 L15.2,13.6", stroke = true, strokeWidth = 1.9f)
        )),
        "nfc" to VectorGlyph(24f, 24f, listOf(
            VectorLayer("M7.2,18.4 L7.2,5.6 L16.8,18.4 L16.8,5.6", stroke = true, strokeWidth = 2.2f)
        ))
    )

    private val sanguineEmblem = VectorGlyph(24f, 24f, listOf(
        VectorLayer("M12,1.6 L22.4,12 L12,22.4 L1.6,12 Z", stroke = true, strokeWidth = 1.5f),
        VectorLayer("M12,18.1 L8.4,7.1 L17.8,13.9 L6.2,13.9 L15.6,7.1 Z", stroke = true, strokeWidth = 1.7f),
        VectorLayer(circlePath(12f, 12f, 1.1f), fill = true)
    ))

    private val SANGUINE_PACK = BuiltInPackSpec(
        id = "sanguine",
        displayName = "Sanguine Sigils",
        batteryStyleId = "sanguine_leviathan",
        batteryLabel = "Sanguine Leviathan",
        subtitle = "Chamfered rune bars, angular wifi, leviathan-cross ember battery & pentagram emblem — the BaphoPet daemon theme",
        credit = "BaphoPet daemon theme",
        signalLevels = (0..5).associateWith { lvl -> sanguineSignalGlyph(lvl.coerceAtMost(4)) },
        wifiLevels = (0..4).associateWith { lvl -> sanguineWifiGlyph(lvl) },
        systemIcons = sanguineSystemIcons(),
        emblem = sanguineEmblem,
        glyphTint = 0xFFB3121B.toInt()
    )

    val PACKS: List<BuiltInPackSpec> = listOf(
        VELO_PACK,
        PLUSH_PACK,
        HALO_PACK,
        SLATE_PACK,
        PULSE_PACK,
        PRISM_PACK,
        GLYPH_PACK,
        CHIP_PACK,
        APEX_PACK,
        AIR_PACK,
        PIXEL8_PACK,
        SANGUINE_PACK
    )

    private val PACK_MAP: Map<String, BuiltInPackSpec> = PACKS.associateBy { it.id }

    fun normalizePackId(raw: String): String = when (raw.trim().lowercase()) {
        "lorn" -> "velo"
        "plumpy" -> "plush"
        "aurora" -> "halo"
        "gradicon" -> "slate"
        "pui" -> "pulse"
        else -> raw
    }

    fun normalizeBatteryStyleId(raw: String): String = when (raw.trim().lowercase()) {
        "lorn_capsule" -> "velo_capsule"
        "plumpy_capsule" -> "plush_capsule"
        "aurora_capsule" -> "halo_capsule"
        "gradicon_pill" -> "slate_pill"
        "pui_pill" -> "pulse_pill"
        else -> raw
    }

    fun normalizePresetId(raw: String): String = when (raw.trim().lowercase()) {
        "lorn_pack" -> "velo_pack"
        "plumpy_pack" -> "plush_pack"
        "aurora_pack" -> "halo_pack"
        "gradicon_pack" -> "slate_pack"
        "pui_pack" -> "pulse_pack"
        else -> raw
    }

    fun findPack(id: String): BuiltInPackSpec? = PACK_MAP[normalizePackId(id)]

    fun drawPackPreviewStrip(
        packId: String,
        canvas: Canvas,
        width: Float,
        height: Float,
        fgColor: Int
    ) {
        val spec = findPack(packId) ?: return
        val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fgColor }
        val previewGlyphs = listOfNotNull(
            spec.wifiLevels[4],
            spec.signalLevels[4] ?: spec.signalLevels[5],
            spec.systemIcons["battery_saver"],
            spec.systemIcons["vpn"],
            spec.systemIcons["alarm"],
            spec.systemIcons["airplane"],
            spec.systemIcons["bluetooth"]
        )
        if (previewGlyphs.isEmpty() || width <= 0f || height <= 0f) return
        val count = previewGlyphs.size
        val slotW = width / count
        val iconSize = (minOf(slotW * 0.68f, height * 0.72f)).coerceAtLeast(8f)
        val top = (height - iconSize) / 2f
        previewGlyphs.forEachIndexed { idx, glyph ->
            val left = idx * slotW + (slotW - iconSize) / 2f
            drawVectorGlyph(canvas, glyph, left, top, iconSize, iconSize, tintPaintFor(spec, tintPaint))
        }
    }
}
