package dev.statuscraft.oneui9.overlay

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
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
 * - Primary capsule: Left circular artwork/icon wing + seamless black lens bridge +
 *   Right live ticker (equalizer bars for media, ticking MM:SS chronometer for timers/calls/
 *   recorder, live score for sports, or compact label).
 * - Secondary split bubble: Detached circular capsule beside the primary pill when 2+ live
 *   activities are active; tapping it swaps the secondary activity into the primary slot.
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
    private val leftIconView: CompactIslandBadgeView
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
    private var eqPhase = 0f
    private var lastPrimaryKey: String? = null
    private var splitBubbleShown = false
    private val islandSpringOut = PathInterpolator(0.20f, 1.22f, 0.36f, 1.0f)
    private val islandCollapseIn = PathInterpolator(0.42f, 0.0f, 0.85f, 0.25f)
    private val islandMorphCurve = PathInterpolator(0.22f, 1.08f, 0.36f, 1.0f)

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

        leftIconView = CompactIslandBadgeView(context)
        primaryCapsule.addView(leftIconView, LinearLayout.LayoutParams(dp(20), dp(20)))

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
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(96)
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            fontFeatureSettings = "tnum"
        }
        rightSlot.addView(
            rightTickerText,
            LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        )

        mediaEqualizerView = CompactEqualizerView(context).apply {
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

        // Detached secondary split bubble for dual live activities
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
        cutoutBridgeWidthPx: Int
    ) {
        val previousKey = lastPrimaryKey
        val activitySwapped = previousKey != null && previousKey != primary.notificationKey && isAttachedToWindow
        lastPrimaryKey = primary.notificationKey
        primaryPill = primary
        secondaryPill = if (cfg.showSplitBubble) secondary else null
        lastConfig = cfg

        val bridgeW = cutoutBridgeWidthPx.coerceIn(dp(36), dp(64))
        (lensSpacer.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            if (lp.width != bridgeW) {
                lp.width = bridgeW
                lensSpacer.layoutParams = lp
            }
        }

        val accent = normalizeAccent(primary.bgColor)
        applyCapsuleSurface(primaryCapsule, accent, cfg)

        // Left wing icon / album art
        val primaryBmp = primary.appIcon ?: primary.smallIcon
        val showLiveDot = primary.category == LivePillCategory.CALL ||
            primary.category == LivePillCategory.VOICE_RECORDER ||
            primary.category == LivePillCategory.SCREEN_RECORDING
        leftIconView.setBadge(
            bitmap = primaryBmp,
            ringColor = if (showLiveDot || primary.isMedia) accent else Color.TRANSPARENT,
            fallbackInitial = primary.text.firstOrNull()?.uppercaseChar()?.toString() ?: "•",
            fallbackBg = accent
        )

        // Right wing ticker / equalizer
        val widthScale = cfg.widthScale.coerceIn(0.85f, 1.15f)
        rightTickerText.maxWidth = (dp(96) * widthScale).toInt().coerceAtLeast(dp(76))
        val isPlayingMedia = primary.isMedia && primary.isPlayingMedia
        val isPausedMedia = primary.isMedia && !primary.isPlayingMedia
        val sports = primary.sportsScore
        when {
            isPlayingMedia || isPausedMedia -> {
                rightTickerText.visibility = View.GONE
                mediaEqualizerView.visibility = View.VISIBLE
                mediaEqualizerView.setVisual(accent = accent, playing = isPlayingMedia, phase = eqPhase)
            }
            sports != null -> {
                mediaEqualizerView.visibility = View.GONE
                rightTickerText.visibility = View.VISIBLE
                val scoreStr = "${sports.team1Score}-${sports.team2Score}"
                rightTickerText.text = scoreStr
                rightTickerText.setTextColor(accent)
            }
            primary.chronometerBaseMs > 0L -> {
                mediaEqualizerView.visibility = View.GONE
                rightTickerText.visibility = View.VISIBLE
                rightTickerText.text = formatChrono(primary.chronometerBaseMs, primary.chronometerCountDown)
                rightTickerText.setTextColor(
                    if (primary.category == LivePillCategory.CALL ||
                        primary.category == LivePillCategory.VOICE_RECORDER ||
                        primary.category == LivePillCategory.SCREEN_RECORDING ||
                        primary.category == LivePillCategory.TIMER
                    ) {
                        accent
                    } else {
                        Color.WHITE
                    }
                )
            }
            else -> {
                mediaEqualizerView.visibility = View.GONE
                rightTickerText.visibility = View.VISIBLE
                val cleanLabel = primary.text.trim()
                    .replace('\n', ' ')
                    .replace(Regex("\\s+"), " ")
                    .take(16)
                    .ifBlank { "Live" }
                rightTickerText.text = cleanLabel
                rightTickerText.setTextColor(Color.WHITE)
            }
        }
        primaryCapsule.requestLayout()

        // Secondary split bubble with spring detach / retract animation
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
            playActivitySwapMorph()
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
            mediaEqualizerView.setVisual(
                accent = normalizeAccent(p.bgColor),
                playing = true,
                phase = eqPhase
            )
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

    private fun lensCenterFromViewLeftPx(): Int {
        val bridgeW = lensSpacer.measuredWidth.takeIf { it > 0 }
            ?: (lensSpacer.layoutParams?.width ?: dp(38))
        val leftIconW = leftIconView.measuredWidth.takeIf { it > 0 }
            ?: (leftIconView.layoutParams?.width ?: dp(20))
        return paddingLeft + primaryCapsule.paddingLeft + leftIconW + (bridgeW / 2)
    }

    private fun resolveLensPivotX(): Float {
        val bridgeW = lensSpacer.width.takeIf { it > 0 }
            ?: lensSpacer.measuredWidth.takeIf { it > 0 }
            ?: (lensSpacer.layoutParams?.width ?: dp(38))
        val leftIconW = leftIconView.width.takeIf { it > 0 }
            ?: leftIconView.measuredWidth.takeIf { it > 0 }
            ?: (leftIconView.layoutParams?.width ?: dp(20))
        return (primaryCapsule.paddingLeft + leftIconW + (bridgeW / 2f)).coerceAtLeast(1f)
    }

    /**
     * Computes the horizontal WindowManager `lp.x` adjustment (with Gravity.CENTER_HORIZONTAL)
     * required to pin [lensSpacer]'s exact midpoint onto the screen's horizontal center,
     * regardless of right-wing ticker width or whether the secondary split bubble is visible.
     */
    fun computeCutoutAlignmentOffsetXPx(): Int {
        measureForMetrics()
        val totalW = measuredWidth
        if (totalW <= 0) return 0
        return (totalW / 2) - lensCenterFromViewLeftPx()
    }

    fun computeReservedHalfWidthPx(): Int {
        measureForMetrics()
        return lensCenterFromViewLeftPx().coerceAtLeast(dp(44)) + dp(6)
    }

    fun playEnterAnimation() {
        rootRow.animate().cancel()
        primaryCapsule.animate().cancel()
        leftIconView.animate().cancel()
        rightSlot.animate().cancel()
        splitBubble.animate().cancel()

        primaryCapsule.scaleX = 0.16f
        primaryCapsule.scaleY = 0.62f
        primaryCapsule.alpha = 0f
        leftIconView.translationX = dp(10).toFloat()
        leftIconView.alpha = 0f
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
            leftIconView.animate()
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
        leftIconView.animate().cancel()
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
        leftIconView.animate()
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

    private fun playActivitySwapMorph() {
        primaryCapsule.animate().cancel()
        primaryCapsule.pivotX = resolveLensPivotX()
        primaryCapsule.pivotY = (primaryCapsule.height / 2f).coerceAtLeast(1f)
        leftIconView.alpha = 0.25f
        rightSlot.alpha = 0.25f
        leftIconView.animate().alpha(1f).setDuration(180L).start()
        rightSlot.animate().alpha(1f).setDuration(180L).start()
        primaryCapsule.animate()
            .scaleX(0.92f)
            .scaleY(0.94f)
            .setDuration(85L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                primaryCapsule.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(210L)
                    .setInterpolator(islandMorphCurve)
                    .start()
            }
            .start()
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
                    primaryCapsule.translationX = (dx * 0.25f).coerceIn(-dp(18).toFloat(), dp(18).toFloat())
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (swiped) {
                    val dx = event.rawX - downX
                    swiped = false
                    primaryCapsule.animate()
                        .translationX(0f)
                        .setDuration(140L)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                    if (abs(dx) >= dp(28)) {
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
        val isOledWrap = cfg.compactLiveStyle == "oled_dot_wrap" || cfg.visualStyle == "oled_seamless"
        val bgColor = when {
            cfg.visualStyle == "oneui_frosted" && cfg.compactLiveStyle != "oled_dot_wrap" ->
                Color.argb(242, 20, 24, 34)
            else -> Color.BLACK
        }
        val strokeColor = when {
            cfg.visualStyle == "app_tinted" ->
                Color.argb(92, Color.red(accent), Color.green(accent), Color.blue(accent))
            isOledWrap -> Color.argb(46, 255, 255, 255)
            else -> Color.argb(62, 255, 255, 255)
        }
        target.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(99f)
            setColor(bgColor)
            setStroke(dp(1), strokeColor)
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
        private val dstRect = RectF()

        fun setBadge(bitmap: Bitmap?, ringColor: Int, fallbackInitial: String, fallbackBg: Int) {
            this.bitmap = bitmap
            this.ringColor = ringColor
            this.fallbackInitial = fallbackInitial
            this.fallbackBg = fallbackBg
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val inset = if (ringColor != Color.TRANSPARENT) w * 0.08f else 0f
            dstRect.set(inset, inset, w - inset, h - inset)
            clipPath.reset()
            clipPath.addOval(dstRect, Path.Direction.CW)

            val save = canvas.save()
            canvas.clipPath(clipPath)
            val bmp = bitmap
            if (bmp != null && !bmp.isRecycled) {
                canvas.drawBitmap(bmp, null, dstRect, paint)
            } else {
                paint.color = fallbackBg
                canvas.drawOval(dstRect, paint)
                textPaint.textSize = minOf(w, h) * 0.50f
                val fm = textPaint.fontMetrics
                canvas.drawText(fallbackInitial, w / 2f, (h - fm.ascent - fm.descent) / 2f, textPaint)
            }
            canvas.restoreToCount(save)

            if (ringColor != Color.TRANSPARENT) {
                ringPaint.color = ringColor
                ringPaint.strokeWidth = (w * 0.08f).coerceAtLeast(1.5f)
                canvas.drawOval(
                    ringPaint.strokeWidth / 2f,
                    ringPaint.strokeWidth / 2f,
                    w - ringPaint.strokeWidth / 2f,
                    h - ringPaint.strokeWidth / 2f,
                    ringPaint
                )
            }
        }
    }

    private class CompactEqualizerView(context: Context) : View(context) {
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
            val barCount = 3
            val gap = w * 0.16f
            val barW = (w - gap * (barCount - 1)) / barCount
            val r = barW / 2f
            for (i in 0 until barCount) {
                val frac = if (playing) {
                    (0.32f + 0.64f * abs(sin(phase + i * 1.15f).toFloat())).coerceIn(0.24f, 1f)
                } else {
                    when (i) {
                        1 -> 0.48f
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
