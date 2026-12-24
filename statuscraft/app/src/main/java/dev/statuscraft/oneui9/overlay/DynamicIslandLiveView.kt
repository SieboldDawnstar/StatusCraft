package dev.statuscraft.oneui9.overlay

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import dev.statuscraft.oneui9.model.DynamicIslandConfig
import dev.statuscraft.oneui9.render.LiveNotificationPill
import dev.statuscraft.oneui9.render.LivePillCategory
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sin

internal const val ISLAND_FLASHLIGHT_KEY = "statuscraft_internal:flashlight"

private val MULTI_SPACE_REGEX = Regex("\\s+")

private val FLASHLIGHT_PLACEHOLDER_BMP: Bitmap by lazy {
    Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
}

internal fun buildFlashlightLivePill(): LiveNotificationPill {
    return LiveNotificationPill(
        smallIcon = FLASHLIGHT_PLACEHOLDER_BMP,
        appIcon = null,
        bgColor = Color.parseColor("#F59E0B"),
        text = "On",
        subText = "Tap to turn off",
        cardTitle = "Flashlight",
        detailText = "Flashlight is active",
        packageName = "statuscraft.system.flashlight",
        notificationKey = ISLAND_FLASHLIGHT_KEY,
        category = LivePillCategory.GENERIC
    )
}

internal fun safeParseIslandColor(hex: String?, fallback: Int): Int {
    val raw = hex?.trim().orEmpty()
    if (raw.isBlank()) return fallback
    return try {
        Color.parseColor(raw)
    } catch (_: Throwable) {
        fallback
    }
}

/**
 * Shared hardware-accelerated capsule/card drawable supporting solid/gradient fills,
 * subtle hairlines, auto-accent glow, solid color rims, 2-color gradient borders,
 * and multi-pass neon outline glow (matching StatusCraft Clock Chips).
 */
internal class IslandRimDrawable(
    private val fillStartColor: Int,
    private val fillEndColor: Int = fillStartColor,
    private val cornerRadiusPx: Float,
    private val isOval: Boolean = false,
    private val borderStyle: String = "subtle_hairline",
    private val accentColor: Int = Color.parseColor("#38BDF8"),
    private val customStartColor: Int = Color.parseColor("#38BDF8"),
    private val customEndColor: Int = Color.parseColor("#A855F7"),
    private val glowIntensity: Float = 0.65f,
    private val defaultStrokeColor: Int = Color.argb(54, 255, 255, 255),
    private val defaultStrokePx: Float = 2f,
    private val density: Float = 3f
) : Drawable() {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rectF = RectF()
    private val glowRectF = RectF()
    private var cachedWidth: Float = -1f
    private var cachedHeight: Float = -1f
    private var cachedGlowShader: LinearGradient? = null
    private var cachedFillShader: LinearGradient? = null
    private var cachedStrokeShader: LinearGradient? = null

    override fun onBoundsChange(bounds: android.graphics.Rect) {
        super.onBoundsChange(bounds)
        cachedWidth = -1f
        cachedHeight = -1f
    }

    private fun ensureShaders(w: Float, h: Float) {
        if (cachedWidth == w && cachedHeight == h) return
        cachedWidth = w
        cachedHeight = h
        val glowStart = when (borderStyle) {
            "auto_accent" -> accentColor
            else -> customStartColor
        }
        val glowEnd = when (borderStyle) {
            "auto_accent" -> accentColor
            "gradient", "neon_glow" -> customEndColor
            else -> customStartColor
        }
        cachedGlowShader = if (glowStart != glowEnd) {
            LinearGradient(0f, 0f, w, h, glowStart, glowEnd, Shader.TileMode.CLAMP)
        } else {
            null
        }
        cachedFillShader = if (fillStartColor != fillEndColor) {
            LinearGradient(0f, 0f, w, h, fillStartColor, fillEndColor, Shader.TileMode.CLAMP)
        } else {
            null
        }
        cachedStrokeShader = when {
            borderStyle == "gradient" ->
                LinearGradient(0f, 0f, w, h, customStartColor, customEndColor, Shader.TileMode.CLAMP)
            borderStyle == "neon_glow" && customStartColor != customEndColor ->
                LinearGradient(0f, 0f, w, h, customStartColor, customEndColor, Shader.TileMode.CLAMP)
            else -> null
        }
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        ensureShaders(w, h)
        val cr = if (isOval) minOf(w, h) / 2f else minOf(cornerRadiusPx, minOf(w, h) / 2f)
        val gi = glowIntensity.coerceIn(0f, 1f)

        // Multi-pass outer glow halo (drawn slightly outside / around rim when glow styles active)
        val hasOuterGlow = when (borderStyle) {
            "neon_glow" -> gi > 0.02f
            "auto_accent" -> gi > 0.05f
            "gradient" -> gi > 0.15f
            else -> false
        }
        if (hasOuterGlow) {
            val glowStart = when (borderStyle) {
                "auto_accent" -> accentColor
                else -> customStartColor
            }
            val glowShader = cachedGlowShader
            val passes = if (borderStyle == "neon_glow") 3 else 2
            val mult = when (borderStyle) {
                "neon_glow" -> 1.0f
                "auto_accent" -> 0.68f
                else -> 0.45f
            } * gi
            for (p in passes downTo 1) {
                val strokeW = (1.6f + p * 2.2f) * density
                val alpha = ((if (p == 1) 115f else if (p == 2) 56f else 26f) * mult).toInt().coerceIn(0, 220)
                if (alpha <= 0) continue
                glowPaint.strokeWidth = strokeW
                if (glowShader != null) {
                    glowPaint.shader = glowShader
                    glowPaint.color = Color.WHITE
                    glowPaint.alpha = alpha
                } else {
                    glowPaint.shader = null
                    glowPaint.color = Color.argb(alpha, Color.red(glowStart), Color.green(glowStart), Color.blue(glowStart))
                }
                val inset = density * 0.6f
                glowRectF.set(inset, inset, w - inset, h - inset)
                if (isOval) {
                    canvas.drawOval(glowRectF, glowPaint)
                } else {
                    canvas.drawRoundRect(glowRectF, cr, cr, glowPaint)
                }
            }
        }

        // Capsule / card fill
        rectF.set(0f, 0f, w, h)
        val fillShader = cachedFillShader
        if (fillShader != null) {
            fillPaint.shader = fillShader
            fillPaint.color = Color.WHITE
        } else {
            fillPaint.shader = null
            fillPaint.color = fillStartColor
        }
        if (isOval) {
            canvas.drawOval(rectF, fillPaint)
        } else {
            canvas.drawRoundRect(rectF, cr, cr, fillPaint)
        }

        // Crisp inner rim stroke
        if (borderStyle == "none") return
        val strokeW = when (borderStyle) {
            "neon_glow" -> (1.45f * density).coerceAtLeast(1.5f)
            "gradient", "solid_color" -> (1.35f * density).coerceAtLeast(1.5f)
            "auto_accent" -> (1.25f * density).coerceAtLeast(1.5f)
            else -> defaultStrokePx.coerceAtLeast(1f)
        }
        strokePaint.strokeWidth = strokeW
        when (borderStyle) {
            "auto_accent" -> {
                strokePaint.shader = null
                val a = (155 + (95 * gi)).toInt().coerceIn(140, 255)
                strokePaint.color = Color.argb(a, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
            }
            "solid_color" -> {
                strokePaint.shader = null
                strokePaint.color = customStartColor
            }
            "gradient" -> {
                strokePaint.color = Color.WHITE
                strokePaint.alpha = 245
                strokePaint.shader = cachedStrokeShader
            }
            "neon_glow" -> {
                strokePaint.color = Color.WHITE
                strokePaint.alpha = 255
                val strokeShader = cachedStrokeShader
                if (strokeShader != null) {
                    strokePaint.shader = strokeShader
                } else {
                    strokePaint.shader = null
                    strokePaint.color = customStartColor
                }
            }
            else -> {
                strokePaint.shader = null
                strokePaint.color = defaultStrokeColor
            }
        }
        val half = strokeW / 2f
        rectF.set(half, half, w - half, h - half)
        val innerCr = (cr - half).coerceAtLeast(0f)
        if (isOval) {
            canvas.drawOval(rectF, strokePaint)
        } else {
            canvas.drawRoundRect(rectF, innerCr, innerCr, strokePaint)
        }
    }

    override fun setAlpha(alpha: Int) {
        fillPaint.alpha = alpha
        strokePaint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fillPaint.colorFilter = colorFilter
        strokePaint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Clean-room One UI Full Dynamic Island compact live activity capsule & optional
 * dual-activity split bubble anchored directly across the hardware camera cutout.
 *
 * Features:
 * - Custom rim borders & multi-pass neon glow (matching Clock Chips)
 * - Circular progress ring hugging the physical camera cutout (media, timers, downloads, flashlight)
 * - Dedicated Live Sports Split Layout (`[Team1Logo Score] (●) [Score Team2Logo]`)
 * - Compact pill gestures: tap to expand, double-tap to play/pause media, long-press to open app,
 *   and swipe left/right to skip tracks or cycle live activities.
 */
internal class DynamicIslandLiveView(
    context: Context,
    private val onTapPrimary: (LiveNotificationPill) -> Unit,
    private val onLongPressPrimary: (LiveNotificationPill) -> Unit,
    private val onSwipeCycle: (Boolean) -> Unit,
    private val onTapSecondaryBubble: () -> Unit,
    private val onLayoutMetricsChanged: (() -> Unit)? = null,
    private val onDoubleTapPrimary: (LiveNotificationPill) -> Unit = {},
    private val onSwipeMediaTrack: (Boolean) -> Unit = {}
) : FrameLayout(context) {

    private val rootRow: LinearLayout
    private val primaryCapsule: LinearLayout
    private val leftWing: LinearLayout
    private val leftIconView: CompactIslandBadgeView
    private val leftMediaEqualizerView: CompactEqualizerView
    private val leftSportsScoreText: TextView
    private val lensRingView: CutoutProgressRingView
    private val rightSlot: FrameLayout
    private val rightTickerText: TextView
    private val mediaEqualizerView: CompactEqualizerView
    private val rightSportsRow: LinearLayout
    private val rightSportsScoreText: TextView
    private val rightSportsLogoView: CompactIslandBadgeView
    private val splitBubble: FrameLayout
    private val splitIconView: CompactIslandBadgeView

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat().coerceAtLeast(10f)
    private var downX = 0f
    private var downY = 0f
    private var swiped = false
    private var lastTapElapsedMs = 0L
    private val pendingSingleTapRunnable = Runnable {
        val p = primaryPill ?: return@Runnable
        onTapPrimary(p)
    }
    private var pendingEnterRunnable: Runnable? = null
    private var pendingSwapRunnable: Runnable? = null
    private var primaryPill: LiveNotificationPill? = null
    private var secondaryPill: LiveNotificationPill? = null

    fun currentSecondaryKey(): String? = secondaryPill?.notificationKey
    private var lastConfig: DynamicIslandConfig = DynamicIslandConfig()
    private var lastAccentColor: Int = Color.parseColor("#38BDF8")
    private var eqPhase = 0f
    private var ringSpinPhase = 0f
    private var lastPrimaryKey: String? = null
    private var lastSwipeDirection: Int = 1 // 1 = next (swipe left), -1 = prev (swipe right)
    private var splitBubbleShown = false
    private val timerInitialDurationByKey = HashMap<String, Long>()
    private val islandSpringOut = PathInterpolator(0.20f, 1.22f, 0.36f, 1.0f)
    private val islandCollapseIn = PathInterpolator(0.42f, 0.0f, 0.85f, 0.25f)
    private val islandMorphOut = PathInterpolator(0.18f, 1.16f, 0.34f, 1.0f)
    private val islandPinchIn = PathInterpolator(0.40f, 0.0f, 0.75f, 0.22f)

    init {
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        clipChildren = false
        clipToPadding = false
        setPadding(dp(6), dp(4), dp(6), dp(5))

        rootRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }

        // Primary cutout-wrapping capsule
        primaryCapsule = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(4), dp(10), dp(4))
            elevation = dp(10).toFloat()
            clipChildren = false
            clipToPadding = false
            setOnClickListener {
                val p = primaryPill ?: return@setOnClickListener
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                val supportsDoubleTap = lastConfig.enableCompactGestures &&
                    (p.isMedia || (p.chronometerBaseMs > 0L && p.actions.isNotEmpty()))
                if (supportsDoubleTap) {
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastTapElapsedMs in 1L..240L) {
                        removeCallbacks(pendingSingleTapRunnable)
                        lastTapElapsedMs = 0L
                        playGestureBounce()
                        onDoubleTapPrimary(p)
                    } else {
                        lastTapElapsedMs = now
                        removeCallbacks(pendingSingleTapRunnable)
                        postDelayed(pendingSingleTapRunnable, 215L)
                    }
                } else {
                    removeCallbacks(pendingSingleTapRunnable)
                    lastTapElapsedMs = 0L
                    onTapPrimary(p)
                }
            }
            setOnLongClickListener {
                removeCallbacks(pendingSingleTapRunnable)
                lastTapElapsedMs = 0L
                val p = primaryPill ?: return@setOnLongClickListener false
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                onLongPressPrimary(p)
                true
            }
        }

        leftWing = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        leftIconView = CompactIslandBadgeView(context)
        leftWing.addView(leftIconView, LinearLayout.LayoutParams(dp(20), dp(20)))

        // Compact 4-bar waveform beside album art in One UI 9.5 Island mode
        leftMediaEqualizerView = CompactEqualizerView(context, barCount = 4).apply {
            visibility = View.GONE
        }
        leftWing.addView(
            leftMediaEqualizerView,
            LinearLayout.LayoutParams(dp(14), dp(12)).apply {
                marginStart = dp(5)
            }
        )

        // Left sports score beside Team 1 logo in Live Sports Split Layout
        leftSportsScoreText = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            isSingleLine = true
            maxLines = 1
            includeFontPadding = false
            fontFeatureSettings = "tnum"
            visibility = View.GONE
        }
        leftWing.addView(
            leftSportsScoreText,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(5)
            }
        )

        primaryCapsule.addView(
            leftWing,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        // Bridge spanning across the hardware punch-hole camera cutout (also renders optional Progress Ring)
        lensRingView = CutoutProgressRingView(context)
        primaryCapsule.addView(lensRingView, LinearLayout.LayoutParams(dp(38), dp(24)))

        rightSlot = FrameLayout(context)
        rightTickerText = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            isSingleLine = true
            maxLines = 1
            includeFontPadding = false
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(96)
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            fontFeatureSettings = "tnum"
        }
        rightSlot.addView(
            rightTickerText,
            LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        )

        mediaEqualizerView = CompactEqualizerView(context, barCount = 3).apply {
            visibility = View.GONE
        }
        rightSlot.addView(
            mediaEqualizerView,
            LayoutParams(dp(18), dp(14), Gravity.CENTER)
        )

        // Right sports score + Team 2 logo in Live Sports Split Layout
        rightSportsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        rightSportsScoreText = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            isSingleLine = true
            maxLines = 1
            includeFontPadding = false
            fontFeatureSettings = "tnum"
        }
        rightSportsRow.addView(
            rightSportsScoreText,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        rightSportsLogoView = CompactIslandBadgeView(context)
        rightSportsRow.addView(
            rightSportsLogoView,
            LinearLayout.LayoutParams(dp(20), dp(20)).apply {
                marginStart = dp(5)
            }
        )
        rightSlot.addView(
            rightSportsRow,
            LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        )

        primaryCapsule.addView(
            rightSlot,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(2) }
        )

        rootRow.addView(
            primaryCapsule,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(28)
            )
        )

        // Detached secondary split bubble for dual live activities (used in classic styles)
        splitBubble = FrameLayout(context).apply {
            elevation = dp(10).toFloat()
            visibility = View.GONE
            clipChildren = false
            clipToPadding = false
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                animate()
                    .scaleX(0.86f)
                    .scaleY(0.86f)
                    .setDuration(75L)
                    .withEndAction {
                        animate().scaleX(1f).scaleY(1f).setDuration(120L).start()
                    }
                    .start()
                onTapSecondaryBubble()
            }
        }
        splitIconView = CompactIslandBadgeView(context)
        splitBubble.addView(
            splitIconView,
            LayoutParams(dp(18), dp(18), Gravity.CENTER)
        )
        rootRow.addView(
            splitBubble,
            LinearLayout.LayoutParams(dp(28), dp(28)).apply {
                marginStart = dp(6)
            }
        )

        addView(
            rootRow,
            LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )
    }

    fun cancelAllAnimations() {
        removeCallbacks(pendingSingleTapRunnable)
        pendingEnterRunnable?.let { removeCallbacks(it) }
        pendingEnterRunnable = null
        pendingSwapRunnable?.let { removeCallbacks(it) }
        pendingSwapRunnable = null
        rootRow.animate().setListener(null).cancel()
        primaryCapsule.animate().setListener(null).cancel()
        leftWing.animate().setListener(null).cancel()
        rightSlot.animate().setListener(null).cancel()
        splitBubble.animate().setListener(null).cancel()
    }

    override fun onDetachedFromWindow() {
        cancelAllAnimations()
        super.onDetachedFromWindow()
    }

    fun bindLiveActivities(
        primary: LiveNotificationPill,
        secondary: LiveNotificationPill?,
        cfg: DynamicIslandConfig,
        cutoutBridgeWidthPx: Int,
        maxRightWingTextPx: Int = 0
    ) {
        val isOneUi95 = cfg.compactLiveStyle == "oneui95_now_island"
        val previousKey = lastPrimaryKey
        val activitySwapped = previousKey != null && previousKey != primary.notificationKey && isAttachedToWindow
        lastPrimaryKey = primary.notificationKey
        primaryPill = primary
        secondaryPill = if (secondary != null &&
            (secondary.notificationKey == ISLAND_FLASHLIGHT_KEY || (!isOneUi95 && cfg.showSplitBubble))
        ) {
            secondary
        } else {
            null
        }
        lastConfig = cfg

        val sports = primary.sportsScore
        val useSportsSplit = cfg.showSportsSplitLayout && sports != null && (
            sports.hasScores ||
                (sports.team1Logo != null && sports.team2Logo != null) ||
                (sports.team1Abbrev.isNotBlank() && sports.team2Abbrev.isNotBlank())
            )
        val isFlashlight = primary.notificationKey == ISLAND_FLASHLIGHT_KEY

        val widthScale = cfg.widthScale.coerceIn(0.80f, 1.50f)
        val heightScale = cfg.heightScale.coerceIn(0.85f, 1.60f)
        val extraWidthPad = ((widthScale - 1f).coerceAtLeast(0f) * dp(12)).toInt()

        val desiredHeight = (dp(if (isOneUi95) 27 else 28) * heightScale).toInt().coerceIn(dp(23), dp(46))
        (primaryCapsule.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            if (lp.height != desiredHeight) {
                lp.height = desiredHeight
                primaryCapsule.layoutParams = lp
            }
        }
        val padStart = (dp(6) + extraWidthPad).coerceIn(dp(4), dp(18))
        val padEnd = (when {
            useSportsSplit -> dp(6)
            isOneUi95 -> dp(9)
            else -> dp(10)
        } + extraWidthPad).coerceIn(dp(5), dp(22))
        val padVert = (dp(if (isOneUi95) 3 else 4) * heightScale).toInt().coerceIn(dp(2), dp(8))
        if (primaryCapsule.paddingLeft != padStart ||
            primaryCapsule.paddingRight != padEnd ||
            primaryCapsule.paddingTop != padVert
        ) {
            primaryCapsule.setPadding(padStart, padVert, padEnd, padVert)
        }

        val iconSize = (dp(if (isOneUi95) 18 else 20) * heightScale).toInt().coerceIn(dp(16), dp(30))
        (leftIconView.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            if (lp.width != iconSize || lp.height != iconSize) {
                lp.width = iconSize
                lp.height = iconSize
                leftIconView.layoutParams = lp
            }
        }
        (rightSportsLogoView.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            if (lp.width != iconSize || lp.height != iconSize) {
                lp.width = iconSize
                lp.height = iconSize
                rightSportsLogoView.layoutParams = lp
            }
        }
        val scoreSp = (12f * (1f + (heightScale - 1f) * 0.45f)).coerceIn(11f, 15.5f)
        leftSportsScoreText.setTextSize(TypedValue.COMPLEX_UNIT_SP, scoreSp)
        rightSportsScoreText.setTextSize(TypedValue.COMPLEX_UNIT_SP, scoreSp)

        val leftEqW = (dp(if (isOneUi95) 11 else 14) * (1f + (widthScale - 1f) * 0.45f)).toInt().coerceIn(dp(10), dp(20))
        val leftEqH = (dp(if (isOneUi95) 10 else 12) * heightScale).toInt().coerceIn(dp(9), dp(20))
        val leftEqGap = (dp(if (isOneUi95) 4 else 5) + (extraWidthPad / 2)).coerceIn(dp(3), dp(10))
        (leftMediaEqualizerView.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            if (lp.width != leftEqW || lp.height != leftEqH || lp.marginStart != leftEqGap) {
                lp.width = leftEqW
                lp.height = leftEqH
                lp.marginStart = leftEqGap
                leftMediaEqualizerView.layoutParams = lp
            }
        }
        val rightEqW = (dp(18) * (1f + (widthScale - 1f) * 0.45f)).toInt().coerceIn(dp(16), dp(26))
        val rightEqH = (dp(14) * heightScale).toInt().coerceIn(dp(12), dp(22))
        (mediaEqualizerView.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
            if (lp.width != rightEqW || lp.height != rightEqH) {
                lp.width = rightEqW
                lp.height = rightEqH
                mediaEqualizerView.layoutParams = lp
            }
        }

        val extraBridgePx = ((widthScale - 1f).coerceAtLeast(0f) * dp(28)).toInt()
        val bridgeW = if (isOneUi95) {
            (cutoutBridgeWidthPx + extraBridgePx).coerceIn(dp(26), dp(72))
        } else {
            (cutoutBridgeWidthPx + extraBridgePx).coerceIn(dp(36), dp(86))
        }
        val ringH = (desiredHeight - dp(2)).coerceAtLeast(dp(22))
        (lensRingView.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            if (lp.width != bridgeW || lp.height != ringH) {
                lp.width = bridgeW
                lp.height = ringH
                lensRingView.layoutParams = lp
            }
        }
        (splitBubble.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            if (lp.width != desiredHeight || lp.height != desiredHeight) {
                lp.width = desiredHeight
                lp.height = desiredHeight
                splitBubble.layoutParams = lp
            }
        }
        val splitIconSize = (iconSize - dp(2)).coerceIn(dp(15), dp(28))
        (splitIconView.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
            if (lp.width != splitIconSize || lp.height != splitIconSize) {
                lp.width = splitIconSize
                lp.height = splitIconSize
                splitIconView.layoutParams = lp
            }
        }

        val activeMedia = if (primary.isMedia) {
            StatusCraftNotificationListener.activeMediaSnapshot?.takeIf { snap ->
                snap.packageName == primary.packageName || snap.packageName.isBlank()
            }
        } else {
            null
        }
        val mediaArtwork = activeMedia?.artwork?.takeIf { !it.isRecycled }
        val accentRaw = when {
            isFlashlight -> Color.parseColor("#F59E0B")
            mediaArtwork != null && (activeMedia?.accentColor ?: 0) != 0 -> activeMedia!!.accentColor
            else -> primary.bgColor
        }
        val accent = normalizeAccent(accentRaw)
        lastAccentColor = accent
        applyCapsuleSurface(primaryCapsule, accent, cfg, isOval = false)

        // Update punch-hole progress ring
        updateCutoutProgressRing(primary, activeMedia, accent, cfg)

        // Left wing: Sports Split OR Album Art + Waveform OR Standard App Icon
        val showLiveDot = primary.category == LivePillCategory.CALL ||
            primary.category == LivePillCategory.VOICE_RECORDER ||
            primary.category == LivePillCategory.SCREEN_RECORDING
        val isPlayingMedia = primary.isMedia && primary.isPlayingMedia
        val isPausedMedia = primary.isMedia && !primary.isPlayingMedia
        val showLeftEq = !useSportsSplit && isOneUi95 && (isPlayingMedia || isPausedMedia)

        if (useSportsSplit && sports != null) {
            leftMediaEqualizerView.visibility = View.GONE
            leftSportsScoreText.visibility = View.VISIBLE
            val t1Tint = SportsTeamLogoResolver.resolveTeamBrandColor(
                sports.team1Name,
                sports.team1Abbrev,
                sports.leagueText
            ) ?: stableSportsTeamColor(sports.team1Abbrev, Color.parseColor("#3B82F6"))
            val t2Tint = SportsTeamLogoResolver.resolveTeamBrandColor(
                sports.team2Name,
                sports.team2Abbrev,
                sports.leagueText
            ) ?: stableSportsTeamColor(sports.team2Abbrev, Color.parseColor("#EF4444"))
            val t1Logo = sports.team1Logo?.takeUnless { it.isRecycled }
            val t2Logo = sports.team2Logo?.takeUnless { it.isRecycled }
            leftIconView.setBadge(
                bitmap = t1Logo,
                ringColor = Color.argb(65, 255, 255, 255),
                fallbackInitial = sports.team1Abbrev.take(3).ifBlank { "T1" },
                fallbackBg = t1Tint,
                roundedSquare = false,
                vectorKind = null
            )
            rightSportsLogoView.setBadge(
                bitmap = t2Logo,
                ringColor = Color.argb(65, 255, 255, 255),
                fallbackInitial = sports.team2Abbrev.take(3).ifBlank { "T2" },
                fallbackBg = t2Tint,
                roundedSquare = false,
                vectorKind = null
            )
            val dimWhite = Color.argb(175, 255, 255, 255)
            if (sports.hasScores) {
                val n1 = sports.team1Score.toIntOrNull()
                val n2 = sports.team2Score.toIntOrNull()
                leftSportsScoreText.text = sports.team1Score
                rightSportsScoreText.text = sports.team2Score
                when {
                    n1 != null && n2 != null && n1 > n2 -> {
                        leftSportsScoreText.setTextColor(Color.WHITE)
                        rightSportsScoreText.setTextColor(dimWhite)
                    }
                    n1 != null && n2 != null && n2 > n1 -> {
                        leftSportsScoreText.setTextColor(dimWhite)
                        rightSportsScoreText.setTextColor(Color.WHITE)
                    }
                    else -> {
                        leftSportsScoreText.setTextColor(Color.WHITE)
                        rightSportsScoreText.setTextColor(Color.WHITE)
                    }
                }
            } else {
                leftSportsScoreText.text = sports.team1Abbrev.take(3).uppercase()
                rightSportsScoreText.text = sports.team2Abbrev.take(3).uppercase()
                leftSportsScoreText.setTextColor(Color.WHITE)
                rightSportsScoreText.setTextColor(Color.WHITE)
            }
        } else {
            leftSportsScoreText.visibility = View.GONE
            val fallbackSportsLogo = sports?.team1Logo?.takeUnless { it.isRecycled }
            val primaryBmp = if (isFlashlight) {
                null
            } else if (isOneUi95 && mediaArtwork != null) {
                mediaArtwork
            } else if (fallbackSportsLogo != null) {
                fallbackSportsLogo
            } else {
                primary.appIcon ?: primary.smallIcon
            }
            val useRoundedSquareArt = !isFlashlight && isOneUi95 && mediaArtwork != null
            leftIconView.setBadge(
                bitmap = primaryBmp,
                ringColor = when {
                    isFlashlight -> Color.argb(190, 251, 191, 36)
                    !isOneUi95 && (showLiveDot || primary.isMedia) -> accent
                    else -> Color.TRANSPARENT
                },
                fallbackInitial = primary.text.firstOrNull()?.uppercaseChar()?.toString() ?: "•",
                fallbackBg = accent,
                roundedSquare = useRoundedSquareArt,
                vectorKind = if (isFlashlight) "flashlight" else null
            )
            if (showLeftEq) {
                leftMediaEqualizerView.visibility = View.VISIBLE
                leftMediaEqualizerView.setVisual(accent = accent, playing = isPlayingMedia, phase = eqPhase)
            } else {
                leftMediaEqualizerView.visibility = View.GONE
            }
        }

        // Right wing: Sports Split OR Track Title / Equalizer / Chrono / Flashlight / Label
        val baseMaxW = (dp(if (isOneUi95) 62 else 96) * widthScale).toInt().coerceIn(
            dp(if (isOneUi95) 44 else 70),
            dp(if (isOneUi95) 118 else 156)
        )
        val targetMaxW = if (maxRightWingTextPx > 0) {
            minOf(baseMaxW, maxRightWingTextPx.coerceAtLeast(dp(36)))
        } else {
            baseMaxW
        }
        if (rightTickerText.maxWidth != targetMaxW) {
            rightTickerText.maxWidth = targetMaxW
        }
        val tickerSp = ((if (isOneUi95) 11f else 11.5f) * (1f + (heightScale - 1f) * 0.45f)).coerceIn(10f, 15f)
        rightTickerText.setTextSize(TypedValue.COMPLEX_UNIT_SP, tickerSp)
        when {
            useSportsSplit -> {
                mediaEqualizerView.visibility = View.GONE
                rightTickerText.visibility = View.GONE
                rightSportsRow.visibility = View.VISIBLE
            }
            isFlashlight -> {
                rightSportsRow.visibility = View.GONE
                mediaEqualizerView.visibility = View.GONE
                rightTickerText.visibility = View.VISIBLE
                rightTickerText.gravity = Gravity.CENTER_VERTICAL or Gravity.END
                rightTickerText.setHorizontallyScrolling(false)
                rightTickerText.isHorizontalFadingEdgeEnabled = false
                rightTickerText.ellipsize = TextUtils.TruncateAt.END
                rightTickerText.isSelected = false
                if (rightTickerText.text?.toString() != "On") {
                    rightTickerText.text = "On"
                }
                rightTickerText.setTextColor(Color.parseColor("#FCD34D"))
            }
            (isPlayingMedia || isPausedMedia) && isOneUi95 -> {
                rightSportsRow.visibility = View.GONE
                mediaEqualizerView.visibility = View.GONE
                rightTickerText.visibility = View.VISIBLE
                val rawTitle = primary.cardTitle.trim()
                    .ifBlank { activeMedia?.title?.trim().orEmpty() }
                    .ifBlank { primary.text.trim() }
                    .replace('\n', ' ')
                    .replace(MULTI_SPACE_REGEX, " ")
                    .ifBlank { if (isPlayingMedia) "Playing" else "Paused" }
                rightTickerText.gravity = Gravity.CENTER_VERTICAL or Gravity.START
                rightTickerText.setTextColor(Color.WHITE)
                rightTickerText.setHorizontallyScrolling(isPlayingMedia)
                rightTickerText.isHorizontalFadingEdgeEnabled = isPlayingMedia
                if (isPlayingMedia) {
                    rightTickerText.setFadingEdgeLength(dp(8))
                    if (rightTickerText.ellipsize != TextUtils.TruncateAt.MARQUEE) {
                        rightTickerText.ellipsize = TextUtils.TruncateAt.MARQUEE
                        rightTickerText.marqueeRepeatLimit = -1
                    }
                } else {
                    rightTickerText.ellipsize = TextUtils.TruncateAt.END
                }
                if (rightTickerText.text?.toString() != rawTitle) {
                    rightTickerText.text = rawTitle
                }
                if (rightTickerText.isSelected != isPlayingMedia) {
                    rightTickerText.isSelected = isPlayingMedia
                }
            }
            isPlayingMedia || isPausedMedia -> {
                rightSportsRow.visibility = View.GONE
                rightTickerText.visibility = View.GONE
                mediaEqualizerView.visibility = View.VISIBLE
                mediaEqualizerView.setVisual(accent = accent, playing = isPlayingMedia, phase = eqPhase)
            }
            sports != null -> {
                rightSportsRow.visibility = View.GONE
                mediaEqualizerView.visibility = View.GONE
                rightTickerText.visibility = View.VISIBLE
                rightTickerText.gravity = Gravity.CENTER_VERTICAL or Gravity.END
                rightTickerText.setHorizontallyScrolling(false)
                rightTickerText.isHorizontalFadingEdgeEnabled = false
                rightTickerText.ellipsize = TextUtils.TruncateAt.END
                rightTickerText.isSelected = false
                val scoreStr = if (sports.hasScores) "${sports.team1Score}-${sports.team2Score}" else sports.statusText.ifBlank { "LIVE" }
                if (rightTickerText.text?.toString() != scoreStr) {
                    rightTickerText.text = scoreStr
                }
                rightTickerText.setTextColor(if (isOneUi95) Color.WHITE else accent)
            }
            primary.chronometerBaseMs > 0L -> {
                rightSportsRow.visibility = View.GONE
                mediaEqualizerView.visibility = View.GONE
                rightTickerText.visibility = View.VISIBLE
                rightTickerText.gravity = Gravity.CENTER_VERTICAL or Gravity.END
                rightTickerText.setHorizontallyScrolling(false)
                rightTickerText.isHorizontalFadingEdgeEnabled = false
                rightTickerText.ellipsize = TextUtils.TruncateAt.END
                rightTickerText.isSelected = false
                val chronoStr = formatChrono(primary.chronometerBaseMs, primary.chronometerCountDown)
                if (rightTickerText.text?.toString() != chronoStr) {
                    rightTickerText.text = chronoStr
                }
                rightTickerText.setTextColor(
                    when {
                        isOneUi95 -> Color.WHITE
                        primary.category == LivePillCategory.CALL ||
                            primary.category == LivePillCategory.VOICE_RECORDER ||
                            primary.category == LivePillCategory.SCREEN_RECORDING ||
                            primary.category == LivePillCategory.TIMER -> accent
                        else -> Color.WHITE
                    }
                )
            }
            else -> {
                rightSportsRow.visibility = View.GONE
                mediaEqualizerView.visibility = View.GONE
                rightTickerText.visibility = View.VISIBLE
                rightTickerText.gravity = Gravity.CENTER_VERTICAL or Gravity.END
                rightTickerText.setHorizontallyScrolling(false)
                rightTickerText.isHorizontalFadingEdgeEnabled = false
                rightTickerText.ellipsize = TextUtils.TruncateAt.END
                rightTickerText.isSelected = false
                val cleanLabel = primary.text.trim()
                    .replace('\n', ' ')
                    .replace(MULTI_SPACE_REGEX, " ")
                    .take(16)
                    .ifBlank { "Live" }
                if (rightTickerText.text?.toString() != cleanLabel) {
                    rightTickerText.text = cleanLabel
                }
                rightTickerText.setTextColor(Color.WHITE)
            }
        }

        // Secondary split bubble with spring detach / retract animation (classic styles, plus active flashlight mini-pill)
        val sec = secondaryPill
        if (sec != null) {
            val secIsFlash = sec.notificationKey == ISLAND_FLASHLIGHT_KEY
            val secSports = sec.sportsScore
            val secSportsLogo = secSports?.team1Logo?.takeUnless { it.isRecycled }
            val secAccent = when {
                secIsFlash -> Color.parseColor("#F59E0B")
                secSports != null -> SportsTeamLogoResolver.resolveTeamBrandColor(
                    secSports.team1Name,
                    secSports.team1Abbrev,
                    secSports.leagueText
                ) ?: normalizeAccent(sec.bgColor)
                else -> normalizeAccent(sec.bgColor)
            }
            val secBmp = when {
                secIsFlash -> null
                secSportsLogo != null -> secSportsLogo
                secSports != null -> null
                else -> sec.appIcon ?: sec.smallIcon
            }
            val secInitial = when {
                secSports != null -> secSports.team1Abbrev.take(3).ifBlank { "LIVE" }
                else -> sec.text.firstOrNull()?.uppercaseChar()?.toString() ?: "•"
            }
            val wasHidden = !splitBubbleShown
            splitBubbleShown = true
            splitBubble.visibility = View.VISIBLE
            applyCapsuleSurface(splitBubble, secAccent, cfg, isOval = true)
            splitIconView.setBadge(
                bitmap = secBmp,
                ringColor = if (secIsFlash) Color.argb(175, 251, 191, 36) else Color.TRANSPARENT,
                fallbackInitial = secInitial,
                fallbackBg = secAccent,
                roundedSquare = false,
                vectorKind = if (secIsFlash) "flashlight" else null
            )
            if (wasHidden && isAttachedToWindow) {
                splitBubble.animate().cancel()
                splitBubble.translationX = -dp(24).toFloat()
                splitBubble.scaleX = 0.35f
                splitBubble.scaleY = 0.35f
                splitBubble.alpha = 0f
                splitBubble.animate()
                    .translationX(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .alpha(1f)
                    .setDuration(270L)
                    .setInterpolator(islandSpringOut)
                    .start()
            }
        } else {
            if (splitBubbleShown && isAttachedToWindow && splitBubble.visibility == View.VISIBLE) {
                splitBubbleShown = false
                splitBubble.animate().cancel()
                splitBubble.animate()
                    .translationX(-dp(22).toFloat())
                    .scaleX(0.30f)
                    .scaleY(0.30f)
                    .alpha(0f)
                    .setDuration(175L)
                    .setInterpolator(islandCollapseIn)
                    .withEndAction {
                        if (!splitBubbleShown) {
                            splitBubble.visibility = View.GONE
                            splitBubble.translationX = 0f
                            splitBubble.scaleX = 1f
                            splitBubble.scaleY = 1f
                            splitBubble.alpha = 1f
                            onLayoutMetricsChanged?.invoke()
                        }
                    }
                    .start()
            } else {
                splitBubbleShown = false
                splitBubble.visibility = View.GONE
            }
        }

        if (activitySwapped) {
            playActivitySwapMorph(isOneUi95)
        }
    }

    private fun updateCutoutProgressRing(
        primary: LiveNotificationPill,
        activeMedia: ActiveMediaSnapshot?,
        accent: Int,
        cfg: DynamicIslandConfig
    ) {
        if (!cfg.showCutoutProgressRing) {
            lensRingView.setProgressState(visible = false, fraction = 0f, color = accent, indeterminate = false, phase = 0f)
            return
        }
        val ringColor = when (cfg.borderStyle) {
            "solid_color", "neon_glow", "gradient" -> safeParseIslandColor(cfg.borderColor, accent)
            else -> accent
        }
        when {
            primary.notificationKey == ISLAND_FLASHLIGHT_KEY -> {
                lensRingView.setProgressState(visible = true, fraction = 1f, color = Color.parseColor("#FBBF24"), indeterminate = false, phase = 0f)
            }
            primary.isMedia && activeMedia != null && activeMedia.durationMs > 0L -> {
                val frac = (activeMedia.currentPositionMs().toFloat() / activeMedia.durationMs.toFloat()).coerceIn(0f, 1f)
                lensRingView.setProgressState(visible = true, fraction = frac, color = ringColor, indeterminate = false, phase = 0f)
            }
            primary.progressMax > 0 && primary.progress >= 0 -> {
                val frac = (primary.progress.toFloat() / primary.progressMax.toFloat()).coerceIn(0f, 1f)
                lensRingView.setProgressState(visible = true, fraction = frac, color = ringColor, indeterminate = false, phase = 0f)
            }
            primary.progressIndeterminate -> {
                lensRingView.setProgressState(visible = true, fraction = 0.28f, color = ringColor, indeterminate = true, phase = ringSpinPhase)
            }
            primary.chronometerBaseMs > 0L && primary.chronometerCountDown -> {
                val remMs = (primary.chronometerBaseMs - System.currentTimeMillis()).coerceAtLeast(0L)
                val key = primary.notificationKey.ifBlank { "timer" }
                val prevInitial = timerInitialDurationByKey[key] ?: 0L
                val totalMs = if (remMs > prevInitial || prevInitial <= 0L) {
                    val baseline = remMs.coerceAtLeast(1000L)
                    if (timerInitialDurationByKey.size > 16) timerInitialDurationByKey.clear()
                    timerInitialDurationByKey[key] = baseline
                    baseline
                } else {
                    prevInitial
                }
                val frac = (remMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
                lensRingView.setProgressState(visible = true, fraction = frac, color = ringColor, indeterminate = false, phase = 0f)
            }
            primary.chronometerBaseMs > 0L -> {
                // Count-up stopwatch / call / voice recorder: smooth 60-second sweep around cutout
                val elapsedSec = ((System.currentTimeMillis() - primary.chronometerBaseMs).coerceAtLeast(0L) / 1000L) % 60L
                val frac = (elapsedSec.toFloat() / 60f).coerceIn(0.03f, 1f)
                lensRingView.setProgressState(visible = true, fraction = frac, color = ringColor, indeterminate = false, phase = 0f)
            }
            else -> {
                lensRingView.setProgressState(visible = false, fraction = 0f, color = ringColor, indeterminate = false, phase = 0f)
            }
        }
    }

    /**
     * Advances live equalizer / chronometer / cutout progress ring visuals.
     * @return true if the visible ticker length changed and window cutout alignment should refresh.
     */
    fun tickLiveAnimation(): Boolean {
        val p = primaryPill ?: return false
        var lengthChanged = false
        if (p.isMedia && p.isPlayingMedia) {
            eqPhase = (eqPhase + 0.55f) % 62.83f
            val accent = lastAccentColor
            if (leftMediaEqualizerView.visibility == View.VISIBLE) {
                leftMediaEqualizerView.setVisual(accent = accent, playing = true, phase = eqPhase)
            }
            if (mediaEqualizerView.visibility == View.VISIBLE) {
                mediaEqualizerView.setVisual(accent = accent, playing = true, phase = eqPhase)
            }
            if (lastConfig.showCutoutProgressRing) {
                val activeMedia = StatusCraftNotificationListener.activeMediaSnapshot?.takeIf { snap ->
                    snap.packageName == p.packageName || snap.packageName.isBlank()
                }
                updateCutoutProgressRing(p, activeMedia, accent, lastConfig)
            }
        } else if (p.chronometerBaseMs > 0L) {
            if (rightTickerText.visibility == View.VISIBLE) {
                val prevLen = rightTickerText.text?.length ?: 0
                val nextText = formatChrono(p.chronometerBaseMs, p.chronometerCountDown)
                if (rightTickerText.text?.toString() != nextText) {
                    rightTickerText.text = nextText
                    lengthChanged = nextText.length != prevLen
                }
            }
            if (lastConfig.showCutoutProgressRing) {
                updateCutoutProgressRing(p, null, lastAccentColor, lastConfig)
            }
        } else if (p.progressIndeterminate && lastConfig.showCutoutProgressRing) {
            ringSpinPhase = (ringSpinPhase + 28f) % 360f
            updateCutoutProgressRing(p, null, lastAccentColor, lastConfig)
        }
        return lengthChanged
    }

    fun needsLiveTicker(): Boolean {
        val p = primaryPill ?: return false
        return (p.isMedia && p.isPlayingMedia) ||
            p.chronometerBaseMs > 0L ||
            (p.progressIndeterminate && lastConfig.showCutoutProgressRing)
    }

    private fun measureForMetrics() {
        measure(
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        )
    }

    private fun resolveLeftWingWidthPx(): Int {
        val measured = leftWing.measuredWidth
        if (measured > 0) return measured
        val iconW = leftIconView.layoutParams?.width ?: dp(20)
        val eqExtra = if (leftMediaEqualizerView.visibility == View.VISIBLE) {
            val eqLp = leftMediaEqualizerView.layoutParams as? LinearLayout.LayoutParams
            (eqLp?.width ?: dp(14)) + (eqLp?.marginStart ?: dp(5))
        } else {
            0
        }
        val sportsExtra = if (leftSportsScoreText.visibility == View.VISIBLE) {
            leftSportsScoreText.measuredWidth.takeIf { it > 0 }?.plus(dp(5)) ?: dp(22)
        } else {
            0
        }
        return iconW + eqExtra + sportsExtra
    }

    private fun lensCenterFromViewLeftPx(): Int {
        val bridgeW = lensRingView.measuredWidth.takeIf { it > 0 }
            ?: (lensRingView.layoutParams?.width ?: dp(38))
        return paddingLeft + primaryCapsule.paddingLeft + resolveLeftWingWidthPx() + (bridgeW / 2)
    }

    private fun resolveLensPivotX(): Float {
        val bridgeW = lensRingView.width.takeIf { it > 0 }
            ?: lensRingView.measuredWidth.takeIf { it > 0 }
            ?: (lensRingView.layoutParams?.width ?: dp(38))
        val wingW = leftWing.width.takeIf { it > 0 } ?: resolveLeftWingWidthPx()
        return (primaryCapsule.paddingLeft + wingW + (bridgeW / 2f)).coerceAtLeast(1f)
    }

    fun measureCutoutMetrics(): Pair<Int, Int> {
        measureForMetrics()
        val totalW = measuredWidth
        val lensCenter = lensCenterFromViewLeftPx()
        val offset = if (totalW <= 0) 0 else (totalW / 2) - lensCenter
        val reservedHalf = lensCenter.coerceAtLeast(dp(40)) + dp(6)
        return offset to reservedHalf
    }

    fun computeCutoutAlignmentOffsetXPx(): Int = measureCutoutMetrics().first

    fun computeReservedHalfWidthPx(): Int = measureCutoutMetrics().second

    private fun playGestureBounce() {
        primaryCapsule.animate().cancel()
        primaryCapsule.pivotX = resolveLensPivotX()
        primaryCapsule.pivotY = (primaryCapsule.height / 2f).coerceAtLeast(1f)
        primaryCapsule.animate()
            .scaleX(0.92f)
            .scaleY(0.92f)
            .setDuration(80L)
            .withEndAction {
                primaryCapsule.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(190L)
                    .setInterpolator(islandSpringOut)
                    .start()
            }
            .start()
    }

    fun playEnterAnimation() {
        pendingEnterRunnable?.let { removeCallbacks(it) }
        pendingEnterRunnable = null
        pendingSwapRunnable?.let { removeCallbacks(it) }
        pendingSwapRunnable = null
        rootRow.animate().setListener(null).cancel()
        primaryCapsule.animate().setListener(null).cancel()
        leftWing.animate().setListener(null).cancel()
        rightSlot.animate().setListener(null).cancel()
        splitBubble.animate().setListener(null).cancel()

        primaryCapsule.scaleX = 0.16f
        primaryCapsule.scaleY = 0.62f
        primaryCapsule.alpha = 0f
        leftWing.translationX = dp(10).toFloat()
        leftWing.alpha = 0f
        rightSlot.translationX = -dp(10).toFloat()
        rightSlot.alpha = 0f

        val hasBubble = splitBubble.visibility == View.VISIBLE
        if (hasBubble) {
            splitBubble.translationX = -dp(26).toFloat()
            splitBubble.scaleX = 0.35f
            splitBubble.scaleY = 0.35f
            splitBubble.alpha = 0f
        }

        val runnable = Runnable {
            pendingEnterRunnable = null
            primaryCapsule.pivotX = resolveLensPivotX()
            primaryCapsule.pivotY = (primaryCapsule.height / 2f).coerceAtLeast(1f)
            primaryCapsule.animate()
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(320L)
                .setInterpolator(islandSpringOut)
                .start()
            leftWing.animate()
                .translationX(0f)
                .alpha(1f)
                .setStartDelay(60L)
                .setDuration(200L)
                .setInterpolator(DecelerateInterpolator(1.6f))
                .start()
            rightSlot.animate()
                .translationX(0f)
                .alpha(1f)
                .setStartDelay(60L)
                .setDuration(200L)
                .setInterpolator(DecelerateInterpolator(1.6f))
                .start()
            if (hasBubble && splitBubble.visibility == View.VISIBLE) {
                splitBubble.animate()
                    .translationX(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .alpha(1f)
                    .setStartDelay(95L)
                    .setDuration(280L)
                    .setInterpolator(islandSpringOut)
                    .start()
            }
        }
        pendingEnterRunnable = runnable
        post(runnable)
    }

    fun playCollapseAnimation(onFinished: () -> Unit) {
        cancelAllAnimations()

        primaryCapsule.pivotX = resolveLensPivotX()
        primaryCapsule.pivotY = (primaryCapsule.height / 2f).coerceAtLeast(1f)

        if (splitBubble.visibility == View.VISIBLE) {
            splitBubble.animate()
                .translationX(-dp(24).toFloat())
                .scaleX(0.30f)
                .scaleY(0.30f)
                .alpha(0f)
                .setDuration(155L)
                .setInterpolator(islandCollapseIn)
                .start()
        }
        leftWing.animate()
            .translationX(dp(8).toFloat())
            .alpha(0f)
            .setDuration(120L)
            .start()
        rightSlot.animate()
            .translationX(-dp(8).toFloat())
            .alpha(0f)
            .setDuration(120L)
            .start()
        var cancelled = false
        primaryCapsule.animate()
            .scaleX(0.14f)
            .scaleY(0.58f)
            .alpha(0f)
            .setDuration(210L)
            .setInterpolator(islandCollapseIn)
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    primaryCapsule.animate().setListener(null)
                    if (!cancelled) {
                        onFinished()
                    }
                }
            })
            .start()
    }

    private fun playActivitySwapMorph(strongContract: Boolean) {
        pendingSwapRunnable?.let { removeCallbacks(it) }
        pendingSwapRunnable = null
        primaryCapsule.animate().setListener(null).cancel()
        leftWing.animate().setListener(null).cancel()
        rightSlot.animate().setListener(null).cancel()

        val pinchScaleX = if (strongContract) 0.56f else 0.78f
        val pinchScaleY = if (strongContract) 0.92f else 0.94f
        val slideOffset = dp(if (strongContract) 11 else 7).toFloat() * lastSwipeDirection

        val runnable = Runnable {
            pendingSwapRunnable = null
            primaryCapsule.pivotX = resolveLensPivotX()
            primaryCapsule.pivotY = (primaryCapsule.height / 2f).coerceAtLeast(1f)
            leftWing.alpha = 0.25f
            rightSlot.alpha = 0.08f
            leftWing.translationX = dp(6).toFloat()
            rightSlot.translationX = -slideOffset

            primaryCapsule.animate()
                .translationX(0f)
                .scaleX(pinchScaleX)
                .scaleY(pinchScaleY)
                .setDuration(110L)
                .setInterpolator(islandPinchIn)
                .withEndAction {
                    primaryCapsule.pivotX = resolveLensPivotX()
                    primaryCapsule.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(265L)
                        .setInterpolator(islandMorphOut)
                        .start()
                    leftWing.animate()
                        .translationX(0f)
                        .alpha(1f)
                        .setDuration(210L)
                        .setInterpolator(DecelerateInterpolator(1.6f))
                        .start()
                    rightSlot.animate()
                        .translationX(0f)
                        .alpha(1f)
                        .setStartDelay(30L)
                        .setDuration(220L)
                        .setInterpolator(DecelerateInterpolator(1.7f))
                        .start()
                }
                .start()
        }
        pendingSwapRunnable = runnable
        post(runnable)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.rawX
                downY = ev.rawY
                swiped = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.rawX - downX
                val dy = ev.rawY - downY
                if (abs(dx) > touchSlop && abs(dx) > abs(dy)) {
                    swiped = true
                    removeCallbacks(pendingSingleTapRunnable)
                    return true
                }
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downX
                if (swiped) {
                    val dragShift = (dx * 0.22f).coerceIn(-dp(16).toFloat(), dp(16).toFloat())
                    primaryCapsule.translationX = dragShift
                    val squeeze = (1f - (abs(dx) / dp(160).toFloat()) * 0.14f).coerceIn(0.86f, 1f)
                    primaryCapsule.pivotX = resolveLensPivotX()
                    primaryCapsule.scaleX = squeeze
                    return true
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                if (swiped) {
                    swiped = false
                    primaryCapsule.animate()
                        .translationX(0f)
                        .scaleX(1f)
                        .setDuration(150L)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                    return true
                }
            }
            MotionEvent.ACTION_UP -> {
                if (swiped) {
                    val dx = event.rawX - downX
                    swiped = false
                    primaryCapsule.animate()
                        .translationX(0f)
                        .scaleX(1f)
                        .setDuration(150L)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                    if (abs(dx) >= dp(26)) {
                        val isSwipeLeft = dx < 0f
                        lastSwipeDirection = if (isSwipeLeft) 1 else -1
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        val p = primaryPill
                        if (lastConfig.enableCompactGestures &&
                            lastConfig.mediaSwipeSkipsTracks &&
                            p != null && p.isMedia
                        ) {
                            onSwipeMediaTrack(isSwipeLeft)
                        } else {
                            onSwipeCycle(isSwipeLeft)
                        }
                    }
                    return true
                }
            }
        }
        return super.onTouchEvent(event)
    }

    private fun applyCapsuleSurface(target: View, accent: Int, cfg: DynamicIslandConfig, isOval: Boolean) {
        val isOneUi95 = cfg.compactLiveStyle == "oneui95_now_island"
        val isOledWrap = isOneUi95 || cfg.compactLiveStyle == "oled_dot_wrap" || cfg.visualStyle == "oled_seamless"
        val isM3Expressive = cfg.visualStyle == "m3_expressive"
        val m3Palette = if (isM3Expressive) MaterialExpressivePalette.resolve(context) else null
        val bgColor = when {
            isOneUi95 -> Color.BLACK
            isM3Expressive && m3Palette != null && cfg.compactLiveStyle != "oled_dot_wrap" ->
                m3Palette.surfaceContainerHigh
            cfg.visualStyle == "oneui_frosted" && cfg.compactLiveStyle != "oled_dot_wrap" ->
                Color.argb(226, 20, 25, 36)
            else -> Color.BLACK
        }
        val defaultStrokeColor = when {
            isOval -> Color.argb(95, Color.red(accent), Color.green(accent), Color.blue(accent))
            isM3Expressive && m3Palette != null -> m3Palette.outlineVariant
            isOneUi95 -> Color.argb(56, 255, 255, 255)
            cfg.visualStyle == "app_tinted" ->
                Color.argb(92, Color.red(accent), Color.green(accent), Color.blue(accent))
            isOledWrap -> Color.argb(46, 255, 255, 255)
            else -> Color.argb(58, 255, 255, 255)
        }
        val strokePx = if (isOneUi95) dpF(0.85f).coerceAtLeast(1f) else dpF(1f)
        target.background = IslandRimDrawable(
            fillStartColor = bgColor,
            fillEndColor = bgColor,
            cornerRadiusPx = dpF(99f),
            isOval = isOval,
            borderStyle = cfg.borderStyle,
            accentColor = accent,
            customStartColor = safeParseIslandColor(cfg.borderColor, Color.parseColor("#38BDF8")),
            customEndColor = safeParseIslandColor(cfg.borderColorEnd, Color.parseColor("#A855F7")),
            glowIntensity = cfg.glowIntensity,
            defaultStrokeColor = defaultStrokeColor,
            defaultStrokePx = strokePx,
            density = resources.displayMetrics.density
        )
    }

    private fun formatChrono(baseWallClockMs: Long, countDown: Boolean): String {
        val nowMs = System.currentTimeMillis()
        val deltaMs = if (countDown) {
            (baseWallClockMs - nowMs).coerceAtLeast(0L)
        } else {
            (nowMs - baseWallClockMs).coerceAtLeast(0L)
        }
        val deltaSec = if (countDown) {
            (deltaMs + 999L) / 1000L
        } else {
            deltaMs / 1000L
        }
        val hours = deltaSec / 3600L
        val mins = (deltaSec % 3600L) / 60L
        val secs = deltaSec % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, mins, secs)
        } else {
            String.format(Locale.US, "%02d:%02d", mins, secs)
        }
    }

    private fun stableSportsTeamColor(key: String, fallback: Int): Int {
        val clean = key.trim().uppercase(Locale.US)
        if (clean.isBlank()) return fallback
        val palette = intArrayOf(
            Color.parseColor("#2563EB"),
            Color.parseColor("#DC2626"),
            Color.parseColor("#059669"),
            Color.parseColor("#D97706"),
            Color.parseColor("#7C3AED"),
            Color.parseColor("#0891B2"),
            Color.parseColor("#DB2777"),
            Color.parseColor("#EA580C")
        )
        var h = 17
        for (ch in clean) h = h * 31 + ch.code
        return palette[abs(h) % palette.size]
    }

    private fun normalizeAccent(raw: Int): Int {
        if (raw == 0 || raw == Color.TRANSPARENT) return Color.parseColor("#38BDF8")
        val hsv = FloatArray(3)
        Color.colorToHSV(raw, hsv)
        if (hsv[2] < 0.62f) hsv[2] = 0.80f
        if (hsv[1] < 0.28f) hsv[1] = 0.50f
        return Color.HSVToColor(hsv)
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()

    private fun dpF(value: Float): Float =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value,
            resources.displayMetrics
        )

    /**
     * Circular progress ring hugging the physical camera punch-hole cutout center.
     */
    private class CutoutProgressRingView(context: Context) : View(context) {
        private var ringVisible = false
        private var fraction = 0f
        private var ringColor = Color.parseColor("#38BDF8")
        private var indeterminate = false
        private var spinPhase = 0f

        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.argb(46, 255, 255, 255)
        }
        private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val arcRect = RectF()

        fun setProgressState(
            visible: Boolean,
            fraction: Float,
            color: Int,
            indeterminate: Boolean,
            phase: Float
        ) {
            val changed = ringVisible != visible ||
                abs(this.fraction - fraction) > 0.004f ||
                ringColor != color ||
                this.indeterminate != indeterminate ||
                (indeterminate && abs(spinPhase - phase) > 1f)
            ringVisible = visible
            this.fraction = fraction.coerceIn(0f, 1f)
            ringColor = color
            this.indeterminate = indeterminate
            spinPhase = phase
            if (changed) invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            if (!ringVisible) return
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val density = resources.displayMetrics.density
            val strokeW = (2.1f * density).coerceAtLeast(2f)
            val diameter = (minOf(w, h) - strokeW * 1.4f).coerceAtLeast(8f)
            val cx = w / 2f
            val cy = h / 2f
            val r = diameter / 2f
            arcRect.set(cx - r, cy - r, cx + r, cy + r)

            trackPaint.strokeWidth = strokeW
            canvas.drawOval(arcRect, trackPaint)

            val startAngle = if (indeterminate) (-90f + spinPhase) else -90f
            val sweepAngle = if (indeterminate) 105f else (fraction * 360f).coerceAtLeast(6f)

            // Soft outer halo
            glowPaint.strokeWidth = strokeW * 2.2f
            glowPaint.color = Color.argb(72, Color.red(ringColor), Color.green(ringColor), Color.blue(ringColor))
            canvas.drawArc(arcRect, startAngle, sweepAngle, false, glowPaint)

            // Crisp progress arc
            arcPaint.strokeWidth = strokeW
            arcPaint.color = ringColor
            canvas.drawArc(arcRect, startAngle, sweepAngle, false, arcPaint)
        }
    }

    private class CompactIslandBadgeView(context: Context) : View(context) {
        private var bitmap: Bitmap? = null
        private var ringColor: Int = Color.TRANSPARENT
        private var fallbackInitial: String = "•"
        private var fallbackBg: Int = Color.parseColor("#38BDF8")
        private var roundedSquare: Boolean = false
        private var vectorKind: String? = null

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
        private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        private val clipPath = Path()
        private val glyphPath = Path()
        private val srcRect = Rect()
        private val dstRect = RectF()

        fun setBadge(
            bitmap: Bitmap?,
            ringColor: Int,
            fallbackInitial: String,
            fallbackBg: Int,
            roundedSquare: Boolean = false,
            vectorKind: String? = null
        ) {
            this.bitmap = bitmap
            this.ringColor = ringColor
            this.fallbackInitial = fallbackInitial
            this.fallbackBg = fallbackBg
            this.roundedSquare = roundedSquare
            this.vectorKind = vectorKind
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val inset = if (ringColor != Color.TRANSPARENT) w * 0.08f else 0f
            dstRect.set(inset, inset, w - inset, h - inset)
            clipPath.reset()
            if (roundedSquare) {
                val cr = minOf(w, h) * 0.28f
                clipPath.addRoundRect(dstRect, cr, cr, Path.Direction.CW)
            } else {
                clipPath.addOval(dstRect, Path.Direction.CW)
            }

            val save = canvas.save()
            canvas.clipPath(clipPath)
            val bmp = bitmap
            if (vectorKind == "flashlight") {
                paint.color = Color.argb(65, 251, 191, 36)
                canvas.drawOval(dstRect, paint)
                glyphPaint.color = Color.parseColor("#FDE68A")
                // Crisp flashlight silhouette
                glyphPath.reset()
                glyphPath.moveTo(w * 0.34f, h * 0.24f)
                glyphPath.lineTo(w * 0.66f, h * 0.24f)
                glyphPath.lineTo(w * 0.59f, h * 0.44f)
                glyphPath.lineTo(w * 0.59f, h * 0.78f)
                glyphPath.lineTo(w * 0.41f, h * 0.78f)
                glyphPath.lineTo(w * 0.41f, h * 0.44f)
                glyphPath.close()
                canvas.drawPath(glyphPath, glyphPaint)
                // Light beam rays above head
                glyphPaint.color = Color.WHITE
                canvas.drawRoundRect(w * 0.33f, h * 0.16f, w * 0.67f, h * 0.22f, w * 0.05f, w * 0.05f, glyphPaint)
            } else if (bmp != null && !bmp.isRecycled && bmp.width > 0 && bmp.height > 0) {
                val side = minOf(bmp.width, bmp.height)
                val sx = (bmp.width - side) / 2
                val sy = (bmp.height - side) / 2
                srcRect.set(sx, sy, sx + side, sy + side)
                canvas.drawBitmap(bmp, srcRect, dstRect, paint)
            } else {
                paint.color = fallbackBg
                if (roundedSquare) {
                    val cr = minOf(w, h) * 0.30f
                    canvas.drawRoundRect(dstRect, cr, cr, paint)
                } else {
                    canvas.drawOval(dstRect, paint)
                }
                val scale = if (fallbackInitial.length >= 3) 0.34f else if (fallbackInitial.length == 2) 0.42f else 0.50f
                textPaint.textSize = minOf(w, h) * scale
                val fm = textPaint.fontMetrics
                canvas.drawText(fallbackInitial, w / 2f, (h - fm.ascent - fm.descent) / 2f, textPaint)
            }
            canvas.restoreToCount(save)

            if (ringColor != Color.TRANSPARENT) {
                ringPaint.color = ringColor
                ringPaint.strokeWidth = (w * 0.08f).coerceAtLeast(1.5f)
                val half = ringPaint.strokeWidth / 2f
                if (roundedSquare) {
                    val cr = minOf(w, h) * 0.30f
                    canvas.drawRoundRect(half, half, w - half, h - half, cr, cr, ringPaint)
                } else {
                    canvas.drawOval(half, half, w - half, h - half, ringPaint)
                }
            }
        }
    }

    private class CompactEqualizerView(
        context: Context,
        private val barCount: Int = 3
    ) : View(context) {
        private var accent: Int = Color.parseColor("#FF5A26")
        private var playing: Boolean = false
        private var phase: Float = 0f
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val barRect = RectF()

        fun setVisual(accent: Int, playing: Boolean, phase: Float) {
            this.accent = accent
            this.playing = playing
            this.phase = phase
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            paint.color = accent
            val count = barCount.coerceAtLeast(3)
            val gap = w * 0.14f
            val barW = (w - gap * (count - 1)) / count
            val r = barW / 2f
            for (i in 0 until count) {
                val frac = if (playing) {
                    (0.28f + 0.68f * abs(sin(phase + i * 1.15f).toFloat())).coerceIn(0.22f, 1f)
                } else {
                    when (i % 3) {
                        1 -> 0.50f
                        else -> 0.28f
                    }
                }
                val barH = h * frac
                val left = i * (barW + gap)
                val top = (h - barH) / 2f
                barRect.set(left, top, left + barW, top + barH)
                canvas.drawRoundRect(barRect, r, r, paint)
            }
        }
    }
}
