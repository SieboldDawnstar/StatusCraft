package dev.statuscraft.oneui9.overlay

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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

/**
 * Clean-room One UI Full Dynamic Island compact live activity capsule & optional
 * dual-activity split bubble anchored directly across the hardware camera cutout.
 *
 * - Idle: Detached completely (zero pixels, zero touch interception, zero CPU).
 * - One UI 9.5 Island (`oneui95_now_island`): Pitch-black hairline-bordered capsule hugging the
 *   punch-hole with left album art + compact animated waveform bars and right track title for
 *   media, clean circular app icon + white tabular timer for chronometers, unified single-pill
 *   presentation (no detached split bubble), and elastic contract-swap-expand morph around the
 *   camera cutout when swiping horizontally between live activities.
 * - Classic One UI Capsule / OLED Wrap: Left icon wing + lens bridge + right ticker/equalizer,
 *   plus optional detached circular secondary split bubble when 2+ live activities are running.
 */
internal class DynamicIslandLiveView(
    context: Context,
    private val onTapPrimary: (LiveNotificationPill) -> Unit,
    private val onLongPressPrimary: (LiveNotificationPill) -> Unit,
    private val onSwipeCycle: (Boolean) -> Unit,
    private val onTapSecondaryBubble: () -> Unit,
    private val onLayoutMetricsChanged: (() -> Unit)? = null
) : FrameLayout(context) {

    private val rootRow: LinearLayout
    private val primaryCapsule: LinearLayout
    private val leftWing: LinearLayout
    private val leftIconView: CompactIslandBadgeView
    private val leftMediaEqualizerView: CompactEqualizerView
    private val lensSpacer: View
    private val rightSlot: FrameLayout
    private val rightTickerText: TextView
    private val mediaEqualizerView: CompactEqualizerView
    private val splitBubble: FrameLayout
    private val splitIconView: CompactIslandBadgeView

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat().coerceAtLeast(10f)
    private var downX = 0f
    private var downY = 0f
    private var swiped = false
    private var primaryPill: LiveNotificationPill? = null
    private var secondaryPill: LiveNotificationPill? = null
    private var lastConfig: DynamicIslandConfig = DynamicIslandConfig()
    private var lastAccentColor: Int = Color.parseColor("#38BDF8")
    private var eqPhase = 0f
    private var lastPrimaryKey: String? = null
    private var lastSwipeDirection: Int = 1 // 1 = next (swipe left), -1 = prev (swipe right)
    private var splitBubbleShown = false
    private val islandSpringOut = PathInterpolator(0.20f, 1.22f, 0.36f, 1.0f)
    private val islandCollapseIn = PathInterpolator(0.42f, 0.0f, 0.85f, 0.25f)
    private val islandMorphOut = PathInterpolator(0.18f, 1.16f, 0.34f, 1.0f)
    private val islandPinchIn = PathInterpolator(0.40f, 0.0f, 0.75f, 0.22f)

    init {
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        clipChildren = false
        clipToPadding = false
        setPadding(dp(2), dp(1), dp(2), dp(2))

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
            setOnClickListener {
                val p = primaryPill ?: return@setOnClickListener
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onTapPrimary(p)
            }
            setOnLongClickListener {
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

        primaryCapsule.addView(
            leftWing,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        // Bridge spanning across the hardware punch-hole camera cutout
        lensSpacer = View(context)
        primaryCapsule.addView(lensSpacer, LinearLayout.LayoutParams(dp(38), dp(1)))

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
        // One UI 9.5 Island uses a single unified swipe-to-cycle pill (no detached second bubble)
        secondaryPill = if (!isOneUi95 && cfg.showSplitBubble) secondary else null
        lastConfig = cfg

        val desiredHeight = if (isOneUi95) dp(27) else dp(28)
        (primaryCapsule.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            if (lp.height != desiredHeight) {
                lp.height = desiredHeight
                primaryCapsule.layoutParams = lp
            }
        }
        val padStart = dp(6)
        val padEnd = if (isOneUi95) dp(9) else dp(10)
        val padVert = if (isOneUi95) dp(3) else dp(4)
        if (primaryCapsule.paddingLeft != padStart ||
            primaryCapsule.paddingRight != padEnd ||
            primaryCapsule.paddingTop != padVert
        ) {
            primaryCapsule.setPadding(padStart, padVert, padEnd, padVert)
        }

        val iconSize = if (isOneUi95) dp(18) else dp(20)
        (leftIconView.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            if (lp.width != iconSize || lp.height != iconSize) {
                lp.width = iconSize
                lp.height = iconSize
                leftIconView.layoutParams = lp
            }
        }
        val leftEqW = if (isOneUi95) dp(11) else dp(14)
        val leftEqH = if (isOneUi95) dp(10) else dp(12)
        val leftEqGap = if (isOneUi95) dp(4) else dp(5)
        (leftMediaEqualizerView.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            if (lp.width != leftEqW || lp.height != leftEqH || lp.marginStart != leftEqGap) {
                lp.width = leftEqW
                lp.height = leftEqH
                lp.marginStart = leftEqGap
                leftMediaEqualizerView.layoutParams = lp
            }
        }

        val bridgeW = if (isOneUi95) {
            cutoutBridgeWidthPx.coerceIn(dp(26), dp(48))
        } else {
            cutoutBridgeWidthPx.coerceIn(dp(36), dp(64))
        }
        (lensSpacer.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            if (lp.width != bridgeW) {
                lp.width = bridgeW
                lensSpacer.layoutParams = lp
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
        val accentRaw = if (isOneUi95 && mediaArtwork != null && (activeMedia?.accentColor ?: 0) != 0) {
            activeMedia!!.accentColor
        } else {
            primary.bgColor
        }
        val accent = normalizeAccent(accentRaw)
        lastAccentColor = accent
        applyCapsuleSurface(primaryCapsule, accent, cfg)

        // Left wing icon / album art (+ compact waveform bars in One UI 9.5 Island mode)
        val primaryBmp = if (isOneUi95 && mediaArtwork != null) {
            mediaArtwork
        } else {
            primary.appIcon ?: primary.smallIcon
        }
        val useRoundedSquareArt = isOneUi95 && mediaArtwork != null
        val showLiveDot = primary.category == LivePillCategory.CALL ||
            primary.category == LivePillCategory.VOICE_RECORDER ||
            primary.category == LivePillCategory.SCREEN_RECORDING
        val isPlayingMedia = primary.isMedia && primary.isPlayingMedia
        val isPausedMedia = primary.isMedia && !primary.isPlayingMedia
        val showLeftEq = isOneUi95 && (isPlayingMedia || isPausedMedia)
        leftIconView.setBadge(
            bitmap = primaryBmp,
            ringColor = if (!isOneUi95 && (showLiveDot || primary.isMedia)) accent else Color.TRANSPARENT,
            fallbackInitial = primary.text.firstOrNull()?.uppercaseChar()?.toString() ?: "•",
            fallbackBg = accent,
            roundedSquare = useRoundedSquareArt
        )
        if (showLeftEq) {
            leftMediaEqualizerView.visibility = View.VISIBLE
            leftMediaEqualizerView.setVisual(accent = accent, playing = isPlayingMedia, phase = eqPhase)
        } else {
            leftMediaEqualizerView.visibility = View.GONE
        }

        // Right wing ticker / track title / equalizer
        val widthScale = cfg.widthScale.coerceIn(0.85f, 1.15f)
        val baseMaxW = (dp(if (isOneUi95) 62 else 96) * widthScale).toInt().coerceIn(
            dp(if (isOneUi95) 44 else 72),
            dp(if (isOneUi95) 74 else 112)
        )
        val targetMaxW = if (maxRightWingTextPx > 0) {
            minOf(baseMaxW, maxRightWingTextPx.coerceAtLeast(dp(36)))
        } else {
            baseMaxW
        }
        if (rightTickerText.maxWidth != targetMaxW) {
            rightTickerText.maxWidth = targetMaxW
        }
        rightTickerText.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isOneUi95) 11f else 11.5f)
        val sports = primary.sportsScore
        when {
            (isPlayingMedia || isPausedMedia) && isOneUi95 -> {
                // One UI 9.5 style: Album art + waveform on left, smooth fading-edge marquee title on right
                mediaEqualizerView.visibility = View.GONE
                rightTickerText.visibility = View.VISIBLE
                val rawTitle = primary.cardTitle.trim()
                    .ifBlank { activeMedia?.title?.trim().orEmpty() }
                    .ifBlank { primary.text.trim() }
                    .replace('\n', ' ')
                    .replace(Regex("\\s+"), " ")
                    .ifBlank { if (isPlayingMedia) "Playing" else "Paused" }
                rightTickerText.gravity = Gravity.CENTER_VERTICAL or Gravity.START
                rightTickerText.setTextColor(Color.WHITE)
                rightTickerText.setHorizontallyScrolling(true)
                rightTickerText.isHorizontalFadingEdgeEnabled = true
                rightTickerText.setFadingEdgeLength(dp(8))
                if (rightTickerText.ellipsize != TextUtils.TruncateAt.MARQUEE) {
                    rightTickerText.ellipsize = TextUtils.TruncateAt.MARQUEE
                    rightTickerText.marqueeRepeatLimit = -1
                }
                if (rightTickerText.text?.toString() != rawTitle) {
                    rightTickerText.text = rawTitle
                }
                if (!rightTickerText.isSelected) {
                    rightTickerText.isSelected = true
                }
            }
            isPlayingMedia || isPausedMedia -> {
                rightTickerText.visibility = View.GONE
                mediaEqualizerView.visibility = View.VISIBLE
                mediaEqualizerView.setVisual(accent = accent, playing = isPlayingMedia, phase = eqPhase)
            }
            sports != null -> {
                mediaEqualizerView.visibility = View.GONE
                rightTickerText.visibility = View.VISIBLE
                rightTickerText.gravity = Gravity.CENTER_VERTICAL or Gravity.END
                rightTickerText.setHorizontallyScrolling(false)
                rightTickerText.isHorizontalFadingEdgeEnabled = false
                rightTickerText.ellipsize = TextUtils.TruncateAt.END
                rightTickerText.isSelected = false
                val scoreStr = "${sports.team1Score}-${sports.team2Score}"
                if (rightTickerText.text?.toString() != scoreStr) {
                    rightTickerText.text = scoreStr
                }
                rightTickerText.setTextColor(if (isOneUi95) Color.WHITE else accent)
            }
            primary.chronometerBaseMs > 0L -> {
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
                mediaEqualizerView.visibility = View.GONE
                rightTickerText.visibility = View.VISIBLE
                rightTickerText.gravity = Gravity.CENTER_VERTICAL or Gravity.END
                rightTickerText.setHorizontallyScrolling(false)
                rightTickerText.isHorizontalFadingEdgeEnabled = false
                rightTickerText.ellipsize = TextUtils.TruncateAt.END
                rightTickerText.isSelected = false
                val cleanLabel = primary.text.trim()
                    .replace('\n', ' ')
                    .replace(Regex("\\s+"), " ")
                    .take(16)
                    .ifBlank { "Live" }
                if (rightTickerText.text?.toString() != cleanLabel) {
                    rightTickerText.text = cleanLabel
                }
                rightTickerText.setTextColor(Color.WHITE)
            }
        }
        primaryCapsule.requestLayout()

        // Secondary split bubble with spring detach / retract animation (classic styles)
        val sec = secondaryPill
        if (sec != null) {
            val secAccent = normalizeAccent(sec.bgColor)
            val wasHidden = !splitBubbleShown
            splitBubbleShown = true
            splitBubble.visibility = View.VISIBLE
            splitBubble.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(
                    if (cfg.visualStyle == "oneui_frosted") Color.argb(242, 20, 24, 34) else Color.BLACK
                )
                setStroke(dp(1), Color.argb(95, Color.red(secAccent), Color.green(secAccent), Color.blue(secAccent)))
            }
            splitIconView.setBadge(
                bitmap = sec.appIcon ?: sec.smallIcon,
                ringColor = Color.TRANSPARENT,
                fallbackInitial = sec.text.firstOrNull()?.uppercaseChar()?.toString() ?: "•",
                fallbackBg = secAccent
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

    /**
     * Advances live equalizer / chronometer visuals.
     * @return true if the visible ticker length changed and window cutout alignment should refresh.
     */
    fun tickLiveAnimation(): Boolean {
        val p = primaryPill ?: return false
        if (p.isMedia && p.isPlayingMedia) {
            eqPhase = (eqPhase + 0.55f) % 62.83f
            val accent = lastAccentColor
            if (leftMediaEqualizerView.visibility == View.VISIBLE) {
                leftMediaEqualizerView.setVisual(accent = accent, playing = true, phase = eqPhase)
            }
            if (mediaEqualizerView.visibility == View.VISIBLE) {
                mediaEqualizerView.setVisual(accent = accent, playing = true, phase = eqPhase)
            }
            return false
        } else if (p.chronometerBaseMs > 0L && rightTickerText.visibility == View.VISIBLE) {
            val prevLen = rightTickerText.text?.length ?: 0
            val nextText = formatChrono(p.chronometerBaseMs, p.chronometerCountDown)
            if (rightTickerText.text?.toString() != nextText) {
                rightTickerText.text = nextText
                return nextText.length != prevLen
            }
        }
        return false
    }

    fun needsLiveTicker(): Boolean {
        val p = primaryPill ?: return false
        return (p.isMedia && p.isPlayingMedia) || p.chronometerBaseMs > 0L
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
        return iconW + eqExtra
    }

    private fun lensCenterFromViewLeftPx(): Int {
        val bridgeW = lensSpacer.measuredWidth.takeIf { it > 0 }
            ?: (lensSpacer.layoutParams?.width ?: dp(38))
        return paddingLeft + primaryCapsule.paddingLeft + resolveLeftWingWidthPx() + (bridgeW / 2)
    }

    private fun resolveLensPivotX(): Float {
        val bridgeW = lensSpacer.width.takeIf { it > 0 }
            ?: lensSpacer.measuredWidth.takeIf { it > 0 }
            ?: (lensSpacer.layoutParams?.width ?: dp(38))
        val wingW = leftWing.width.takeIf { it > 0 } ?: resolveLeftWingWidthPx()
        return (primaryCapsule.paddingLeft + wingW + (bridgeW / 2f)).coerceAtLeast(1f)
    }

    /**
     * Computes the horizontal WindowManager `lp.x` adjustment (with Gravity.CENTER_HORIZONTAL)
     * required to pin [lensSpacer]'s exact midpoint onto the screen's horizontal center,
     * regardless of left/right wing widths or whether the secondary split bubble is visible.
     */
    fun computeCutoutAlignmentOffsetXPx(): Int {
        measureForMetrics()
        val totalW = measuredWidth
        if (totalW <= 0) return 0
        return (totalW / 2) - lensCenterFromViewLeftPx()
    }

    fun computeReservedHalfWidthPx(): Int {
        measureForMetrics()
        val leftHalf = lensCenterFromViewLeftPx()
        return leftHalf.coerceAtLeast(dp(40)) + dp(6)
    }

    fun playEnterAnimation() {
        rootRow.animate().cancel()
        primaryCapsule.animate().cancel()
        leftWing.animate().cancel()
        rightSlot.animate().cancel()
        splitBubble.animate().cancel()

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

        post {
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
    }

    fun playCollapseAnimation(onFinished: () -> Unit) {
        rootRow.animate().cancel()
        primaryCapsule.animate().cancel()
        leftWing.animate().cancel()
        rightSlot.animate().cancel()
        splitBubble.animate().cancel()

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
        primaryCapsule.animate()
            .scaleX(0.14f)
            .scaleY(0.58f)
            .alpha(0f)
            .setDuration(210L)
            .setInterpolator(islandCollapseIn)
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    primaryCapsule.animate().setListener(null)
                    onFinished()
                }
            })
            .start()
    }

    /**
     * Elastic One UI 9.5 contract-swap-expand morph around the physical camera punch-hole:
     * pinches tightly inward toward the lens, then springs smoothly outward with directional
     * content glide so switching activities feels alive and anchored to the cutout.
     */
    private fun playActivitySwapMorph(strongContract: Boolean) {
        primaryCapsule.animate().cancel()
        leftWing.animate().cancel()
        rightSlot.animate().cancel()

        val pinchScaleX = if (strongContract) 0.56f else 0.78f
        val pinchScaleY = if (strongContract) 0.92f else 0.94f
        val slideOffset = dp(if (strongContract) 11 else 7).toFloat() * lastSwipeDirection

        post {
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
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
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
                        lastSwipeDirection = if (dx < 0f) 1 else -1
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onSwipeCycle(dx < 0f)
                    }
                    return true
                }
            }
        }
        return super.onTouchEvent(event)
    }

    private fun applyCapsuleSurface(target: View, accent: Int, cfg: DynamicIslandConfig) {
        val isOneUi95 = cfg.compactLiveStyle == "oneui95_now_island"
        val isOledWrap = isOneUi95 || cfg.compactLiveStyle == "oled_dot_wrap" || cfg.visualStyle == "oled_seamless"
        val bgColor = when {
            isOneUi95 -> Color.BLACK
            cfg.visualStyle == "oneui_frosted" && cfg.compactLiveStyle != "oled_dot_wrap" ->
                Color.argb(242, 20, 24, 34)
            else -> Color.BLACK
        }
        val strokeColor = when {
            isOneUi95 -> Color.argb(56, 255, 255, 255)
            cfg.visualStyle == "app_tinted" ->
                Color.argb(92, Color.red(accent), Color.green(accent), Color.blue(accent))
            isOledWrap -> Color.argb(46, 255, 255, 255)
            else -> Color.argb(62, 255, 255, 255)
        }
        val strokePx = if (isOneUi95) dpF(0.85f).toInt().coerceAtLeast(1) else dp(1)
        target.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(99f)
            setColor(bgColor)
            setStroke(strokePx, strokeColor)
        }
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

    private class CompactIslandBadgeView(context: Context) : View(context) {
        private var bitmap: Bitmap? = null
        private var ringColor: Int = Color.TRANSPARENT
        private var fallbackInitial: String = "•"
        private var fallbackBg: Int = Color.parseColor("#38BDF8")
        private var roundedSquare: Boolean = false

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        private val clipPath = Path()
        private val srcRect = Rect()
        private val dstRect = RectF()

        fun setBadge(
            bitmap: Bitmap?,
            ringColor: Int,
            fallbackInitial: String,
            fallbackBg: Int,
            roundedSquare: Boolean = false
        ) {
            this.bitmap = bitmap
            this.ringColor = ringColor
            this.fallbackInitial = fallbackInitial
            this.fallbackBg = fallbackBg
            this.roundedSquare = roundedSquare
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
            if (bmp != null && !bmp.isRecycled && bmp.width > 0 && bmp.height > 0) {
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
                textPaint.textSize = minOf(w, h) * 0.50f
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
        private var accent: Int = Color.parseColor("#22C55E")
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
