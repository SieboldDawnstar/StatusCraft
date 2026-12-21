package dev.statuscraft.oneui9.overlay

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import dev.statuscraft.oneui9.model.MediaPlayerConfig
import dev.statuscraft.oneui9.render.LiveNotificationPill
import dev.statuscraft.oneui9.render.LivePillAction
import dev.statuscraft.oneui9.render.LivePillCategory
import dev.statuscraft.oneui9.render.LiveSportsScore
import java.util.Locale
import kotlin.math.abs

/**
 * Shared One UI 9 Now Bar-style floating Live Activity card hosted by
 * QuickSettingsOverlayService (TYPE_ACCESSIBILITY_OVERLAY) with a seamless fallback
 * host in StatusBarOverlayService (TYPE_APPLICATION_OVERLAY).
 *
 * Includes a dedicated 3-column Sports Scoreboard presentation (team logos / monograms,
 * tabular scores, live quarter/inning/clock status pill, league & play detail) alongside
 * clean Timer, Call, Navigation, Screen Recording, Voice Recorder, and Generic layouts.
 */
internal class FloatingLivePillCardView(
    context: Context,
    private val onDismissRequested: (fromOutsideTouch: Boolean) -> Unit,
    private val onOpenAppRequested: () -> Unit,
    private val onActionClicked: (String, Int, LivePillAction) -> Unit,
    private val onCycleActivity: (Boolean) -> Unit,
    private val onUserInteraction: () -> Unit,
    private val onSwipeDismissStarted: (() -> Unit)? = null,
    private val onSwipeDismissSports: ((LiveNotificationPill) -> Unit)? = null
) : FrameLayout(context), BlurHostableOverlayView {

    private val cardContainer: LinearLayout
    private val headerRow: LinearLayout
    private val appIconView: CardRoundedBitmapView
    private val appNameView: TextView
    private val categoryBadgeView: TextView
    private val stackSwitchChip: TextView
    private val closeBtn: CardCloseButtonView

    // Standard live activity body
    private val bodyRow: LinearLayout
    private val badgeContainer: FrameLayout
    private val badgeAppIconView: CardRoundedBitmapView
    private val badgeSmallIconView: CardTintedGlyphView
    private val textCol: LinearLayout
    private val primaryView: TextView
    private val subTextView: TextView
    private val detailTextView: TextView

    // Dedicated One UI 9 Sports Scoreboard body
    private val sportsContainer: LinearLayout
    private val sportsRow: LinearLayout
    private val team1LogoView: TeamLogoBadgeView
    private val team1NameView: TextView
    private val scoreLineRow: LinearLayout
    private val team1ScoreView: TextView
    private val scoreSepView: TextView
    private val team2ScoreView: TextView
    private val sportsStatusPill: TextView
    private val team2LogoView: TeamLogoBadgeView
    private val team2NameView: TextView
    private val sportsDetailView: TextView

    // Progress bar row
    private val progressRow: LinearLayout
    private val progressTrackView: CardProgressBarView
    private val progressPctView: TextView

    // Action rows (separated cleanly so weighted action pills and full-width open button never collide)
    private val actionTopDivider: View
    private val actionVerticalDividers: List<View>
    private val actionButtonsRow: LinearLayout
    private val actionButtons: List<TextView>
    private val openAppButton: TextView

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat().coerceAtLeast(12f)
    private var swipeStartX = 0f
    private var swipeStartY = 0f
    private var swipeLastRawX = 0f
    private var swipeLastMoveTimeMs = 0L
    private var swipeVelocityX = 0f
    private var isSwipingDismiss = false
    private var swipeCrossedThreshold = false
    private var swipeDismissInFlight = false
    private var currentPill: LiveNotificationPill? = null
    private var lastBoundPill: LiveNotificationPill? = null
    private var lastBoundMp: MediaPlayerConfig? = null
    private var lastBoundOneUi95: Boolean = false
    private var boundActions: List<LivePillAction> = emptyList()
    private val actionBtnBgColors = IntArray(3) { Int.MIN_VALUE }
    private var openAppBtnBgColor: Int = Int.MIN_VALUE
    private var hostedInBlurWindow: Boolean = false
    private var liveHardwareBlurEnabled: Boolean = false
    private var animationTargetView: View? = null
    private var onGlassSurfaceChanged: ((Drawable, Int) -> Unit)? = null
    private var lastSurfaceDrawable: Drawable? = null
    private var lastSurfaceBlurRadiusPx: Int = 0
    private var pendingEnterRunnable: Runnable? = null
    private var pendingStackFlipRunnable: Runnable? = null

    fun cancelAllAnimations() {
        val target = animationTargetView ?: cardContainer
        pendingEnterRunnable?.let {
            target.removeCallbacks(it)
            removeCallbacks(it)
        }
        pendingEnterRunnable = null
        pendingStackFlipRunnable?.let {
            target.removeCallbacks(it)
            removeCallbacks(it)
        }
        pendingStackFlipRunnable = null
        isSwipingDismiss = false
        swipeCrossedThreshold = false
        swipeDismissInFlight = false
        swipeVelocityX = 0f
        animate().setListener(null).cancel()
        cardContainer.animate().setListener(null).cancel()
        animationTargetView?.animate()?.setListener(null)?.cancel()
    }

    override fun onDetachedFromWindow() {
        cancelAllAnimations()
        super.onDetachedFromWindow()
    }

    override fun configureBlurWindowHost(
        liveBlurEnabled: Boolean,
        animTarget: View?,
        onSurfaceChanged: (Drawable, Int) -> Unit
    ) {
        hostedInBlurWindow = true
        liveHardwareBlurEnabled = liveBlurEnabled
        animationTargetView = animTarget
        onGlassSurfaceChanged = onSurfaceChanged
        setPadding(0, 0, 0, 0)
        cardContainer.elevation = 0f
        cardContainer.background = null
        // Force a clean rebind if bindPill was already called prior to attaching the blur host
        val prevPill = lastBoundPill
        val prevMp = lastBoundMp
        val prevOneUi = lastBoundOneUi95
        if (prevPill != null && prevMp != null) {
            lastBoundPill = null
            bindPill(prevPill, prevMp, oneUi95Style = prevOneUi)
        } else {
            val cached = lastSurfaceDrawable
            if (cached != null) {
                onSurfaceChanged(cached, lastSurfaceBlurRadiusPx)
            }
        }
    }

    override fun resetBlurWindowHost() {
        hostedInBlurWindow = false
        liveHardwareBlurEnabled = false
        animationTargetView = null
        onGlassSurfaceChanged = null
        setPadding(dp(4), dp(2), dp(4), dp(10))
        cardContainer.elevation = dp(16).toFloat()
        val prevPill = lastBoundPill
        val prevMp = lastBoundMp
        val prevOneUi = lastBoundOneUi95
        if (prevPill != null && prevMp != null) {
            lastBoundPill = null
            bindPill(prevPill, prevMp, oneUi95Style = prevOneUi)
        } else {
            cardContainer.background = lastSurfaceDrawable
        }
    }

    init {
        clipToPadding = false
        clipChildren = false
        setPadding(dp(4), dp(2), dp(4), dp(10))

        cardContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            elevation = dp(16).toFloat()
            isClickable = true
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onOpenAppRequested()
            }
        }

        // Header row: App icon + App name + Category/League badge + Stack switcher + Close button
        headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        appIconView = CardRoundedBitmapView(context, cornerRadiusDp = 5f)
        headerRow.addView(appIconView, LinearLayout.LayoutParams(dp(18), dp(18)))

        appNameView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Color.argb(235, 255, 255, 255))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(136)
        }
        headerRow.addView(
            appNameView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(7) }
        )

        categoryBadgeView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(Color.argb(185, 255, 255, 255))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        headerRow.addView(
            categoryBadgeView,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
            }
        )

        stackSwitchChip = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(8), dp(3), dp(8), dp(3))
            visibility = View.GONE
            setOnClickListener {
                onUserInteraction()
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onCycleActivity(true)
            }
        }
        headerRow.addView(
            stackSwitchChip,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(6) }
        )

        closeBtn = CardCloseButtonView(context).apply {
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onDismissRequested(false)
            }
        }
        headerRow.addView(closeBtn, LinearLayout.LayoutParams(dp(28), dp(28)))

        cardContainer.addView(
            headerRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        // ------------------------------------------------------------------
        // Standard live activity body row
        // ------------------------------------------------------------------
        bodyRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onOpenAppRequested()
            }
        }

        badgeContainer = FrameLayout(context)
        badgeAppIconView = CardRoundedBitmapView(context, cornerRadiusDp = 14f)
        badgeSmallIconView = CardTintedGlyphView(context)
        badgeContainer.addView(
            badgeAppIconView,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        badgeContainer.addView(
            badgeSmallIconView,
            LayoutParams(dp(28), dp(28), Gravity.CENTER)
        )
        bodyRow.addView(badgeContainer, LinearLayout.LayoutParams(dp(50), dp(50)))

        textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        primaryView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            fontFeatureSettings = "tnum"
        }
        textCol.addView(primaryView)

        subTextView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(Color.argb(188, 255, 255, 255))
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        textCol.addView(
            subTextView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(2) }
        )

        detailTextView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(Color.argb(150, 255, 255, 255))
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
        }
        textCol.addView(
            detailTextView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(2) }
        )

        bodyRow.addView(
            textCol,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(13)
            }
        )

        cardContainer.addView(
            bodyRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        )

        // ------------------------------------------------------------------
        // Dedicated One UI 9 Now Bar Sports Scoreboard section
        // ------------------------------------------------------------------
        sportsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onOpenAppRequested()
            }
        }

        sportsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(6), dp(2), dp(4))
        }

        val team1Col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        team1LogoView = TeamLogoBadgeView(context)
        team1Col.addView(team1LogoView, LinearLayout.LayoutParams(dp(44), dp(44)))
        team1NameView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        team1Col.addView(
            team1NameView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        )
        sportsRow.addView(team1Col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val centerScoreCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(6), 0, dp(6), 0)
        }
        scoreLineRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        team1ScoreView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            fontFeatureSettings = "tnum"
            maxLines = 1
        }
        scoreSepView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            text = "–"
            setPadding(dp(7), 0, dp(7), 0)
            maxLines = 1
        }
        team2ScoreView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            fontFeatureSettings = "tnum"
            maxLines = 1
        }
        scoreLineRow.addView(team1ScoreView)
        scoreLineRow.addView(scoreSepView)
        scoreLineRow.addView(team2ScoreView)
        centerScoreCol.addView(
            scoreLineRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        sportsStatusPill = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(10), dp(3), dp(10), dp(3))
            fontFeatureSettings = "tnum"
        }
        centerScoreCol.addView(
            sportsStatusPill,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        )
        sportsRow.addView(centerScoreCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.25f))

        val team2Col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        team2LogoView = TeamLogoBadgeView(context)
        team2Col.addView(team2LogoView, LinearLayout.LayoutParams(dp(44), dp(44)))
        team2NameView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        team2Col.addView(
            team2NameView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        )
        sportsRow.addView(team2Col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        sportsContainer.addView(
            sportsRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        sportsDetailView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            gravity = Gravity.CENTER
            maxLines = 3
            setLineSpacing(dp(2).toFloat(), 1f)
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
        }
        sportsContainer.addView(
            sportsDetailView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        )

        cardContainer.addView(
            sportsContainer,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        )

        // ------------------------------------------------------------------
        // Optional progress bar row
        // ------------------------------------------------------------------
        progressRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        progressTrackView = CardProgressBarView(context)
        progressRow.addView(progressTrackView, LinearLayout.LayoutParams(0, dp(6), 1f))
        progressPctView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.MONOSPACE
        }
        progressRow.addView(
            progressPctView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) }
        )
        cardContainer.addView(
            progressRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(11) }
        )

        // ------------------------------------------------------------------
        // Interactive notification action pills row (pre-allocated stable views)
        // Supports both rounded action pills and One UI 9.5 hairline-divider footer
        // ------------------------------------------------------------------
        actionTopDivider = View(context).apply {
            visibility = View.GONE
        }
        cardContainer.addView(
            actionTopDivider,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(1).coerceAtLeast(1)
            ).apply { topMargin = dp(12) }
        )

        actionButtonsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        val vDivs = ArrayList<View>(2)
        actionButtons = List(3) { idx ->
            if (idx > 0) {
                val div = View(context).apply { visibility = View.GONE }
                vDivs.add(div)
                actionButtonsRow.addView(
                    div,
                    LinearLayout.LayoutParams(dp(1).coerceAtLeast(1), dp(18)).apply {
                        gravity = Gravity.CENTER_VERTICAL
                    }
                )
            }
            TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(12), dp(9), dp(12), dp(9))
                isClickable = true
                visibility = View.GONE
                setOnClickListener { view ->
                    val act = boundActions.getOrNull(idx) ?: return@setOnClickListener
                    val key = currentPill?.notificationKey.orEmpty()
                    onUserInteraction()
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    view.animate().scaleX(0.95f).scaleY(0.95f).setDuration(60L).withEndAction {
                        view.animate().scaleX(1f).scaleY(1f).setDuration(90L).start()
                    }.start()
                    onActionClicked(key, idx, act)
                }
            }.also { btn ->
                actionButtonsRow.addView(
                    btn,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (idx > 0) marginStart = dp(8)
                    }
                )
            }
        }
        actionVerticalDividers = vDivs
        cardContainer.addView(
            actionButtonsRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(13) }
        )

        openAppButton = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(14), dp(9), dp(14), dp(9))
            isClickable = true
            visibility = View.GONE
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onOpenAppRequested()
            }
        }
        cardContainer.addView(
            openAppButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        )

        addView(
            cardContainer,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
    }

    fun bindPill(
        pill: LiveNotificationPill,
        mp: MediaPlayerConfig,
        oneUi95Style: Boolean = false
    ) {
        if (pill == lastBoundPill && mp == lastBoundMp && oneUi95Style == lastBoundOneUi95) {
            refreshChrono(pill)
            return
        }
        lastBoundPill = pill
        lastBoundMp = mp
        lastBoundOneUi95 = oneUi95Style
        currentPill = pill

        val isLightTheme = mp.theme == "light_glass"
        val isM3Expressive = mp.theme == "m3_expressive"
        val m3Palette = if (isM3Expressive) MaterialExpressivePalette.resolve(context) else null
        val isSportsCard = pill.category == LivePillCategory.SPORTS
        val useLiveGlassBlur = hostedInBlurWindow &&
            liveHardwareBlurEnabled &&
            mp.theme != "amoled_black" &&
            !isM3Expressive
        val userOpacityFrac = ((mp.opacity.coerceIn(70, 100) - 70f) / 30f).coerceIn(0f, 1f)
        val alphaByte = if (useLiveGlassBlur) {
            // Native One UI frosted glass keeps tint opacity around ~42%–56% so real blurred
            // wallpaper colors shine softly through without washing out text legibility.
            val minA = if (isLightTheme) 130 else if (isSportsCard) 104 else 112
            val maxA = if (isLightTheme) 172 else if (isSportsCard) 140 else 152
            (minA + (maxA - minA) * userOpacityFrac).toInt().coerceIn(96, 185)
        } else {
            (mp.opacity.coerceIn(70, 100) * 255 / 100).coerceIn(186, 255)
        }
        val baseCornerDp = when {
            isM3Expressive -> mp.cornerRadiusDp.coerceIn(24, 34)
            isSportsCard -> mp.cornerRadiusDp.coerceIn(22, 34)
            else -> mp.cornerRadiusDp.coerceIn(14, 34)
        }
        val cornerPx = dp(baseCornerDp).toFloat()
        val rawAccent = if (pill.bgColor != 0) pill.bgColor else Color.parseColor("#2563EB")
        val accent = when {
            isM3Expressive && m3Palette != null -> m3Palette.primaryContainer
            mp.theme == "custom_tint" -> safeParseColor(mp.customAccentColor, rawAccent)
            else -> rawAccent
        }

        val glassTopAlpha = (alphaByte - 12).coerceIn(88, 255)
        val glassMidAlpha = alphaByte.coerceIn(96, 255)
        val glassBotAlpha = (alphaByte + 18).coerceIn(108, 255)

        val (glassColors, strokeColor) = when {
            isM3Expressive && m3Palette != null -> Pair(
                intArrayOf(
                    withAlpha(m3Palette.surfaceContainerHighest, alphaByte),
                    withAlpha(m3Palette.surfaceContainerHigh, alphaByte)
                ),
                m3Palette.outlineVariant
            )
            mp.theme == "light_glass" -> Pair(
                intArrayOf(
                    withAlpha(Color.parseColor("#FAFDFE"), glassTopAlpha),
                    withAlpha(Color.parseColor("#EEF4FB"), glassMidAlpha),
                    withAlpha(Color.parseColor("#E2ECF8"), glassBotAlpha)
                ),
                if (useLiveGlassBlur) Color.argb(72, 255, 255, 255) else Color.argb(36, 15, 23, 42)
            )
            mp.theme == "amoled_black" -> Pair(
                intArrayOf(
                    withAlpha(Color.BLACK, alphaByte),
                    withAlpha(Color.parseColor("#07090D"), alphaByte)
                ),
                Color.argb(46, 255, 255, 255)
            )
            useLiveGlassBlur && (isSportsCard || mp.theme == "dark_glass") && mp.theme != "custom_tint" -> Pair(
                // Matches native One UI frosted Live Sports glass: subtle top specular sheen
                // over neutral smoky translucent charcoal so wallpaper tones glow through cleanly.
                intArrayOf(
                    withAlpha(Color.parseColor("#202632"), glassTopAlpha),
                    withAlpha(Color.parseColor("#131720"), glassMidAlpha),
                    withAlpha(Color.parseColor("#0B0E15"), glassBotAlpha)
                ),
                Color.argb(46, 255, 255, 255)
            )
            mp.theme == "dark_glass" -> Pair(
                intArrayOf(
                    withAlpha(Color.parseColor("#181D26"), alphaByte),
                    withAlpha(Color.parseColor("#10131A"), alphaByte)
                ),
                Color.argb(40, 255, 255, 255)
            )
            mp.theme == "custom_tint" -> Pair(
                intArrayOf(
                    blendColors(Color.parseColor("#181E2B"), accent, if (useLiveGlassBlur) 0.24f else 0.34f, glassTopAlpha),
                    blendColors(Color.parseColor("#11151F"), accent, if (useLiveGlassBlur) 0.14f else 0.22f, glassMidAlpha),
                    blendColors(Color.parseColor("#0C0F16"), accent, if (useLiveGlassBlur) 0.08f else 0.14f, glassBotAlpha)
                ),
                Color.argb(52, 255, 255, 255)
            )
            useLiveGlassBlur -> Pair(
                intArrayOf(
                    blendColors(Color.parseColor("#1D2330"), accent, 0.14f, glassTopAlpha),
                    blendColors(Color.parseColor("#131720"), accent, 0.08f, glassMidAlpha),
                    blendColors(Color.parseColor("#0B0E15"), accent, 0.04f, glassBotAlpha)
                ),
                Color.argb(46, 255, 255, 255)
            )
            else -> Pair(
                intArrayOf(
                    blendColors(Color.parseColor("#141923"), accent, 0.28f, alphaByte),
                    blendColors(Color.parseColor("#0F1219"), accent, 0.12f, alphaByte)
                ),
                Color.argb(44, 255, 255, 255)
            )
        }

        val surfaceDrawable = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            glassColors
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = cornerPx
            setStroke(dp(1).coerceAtLeast(1), strokeColor)
        }
        val desiredBlurPx = if (useLiveGlassBlur) {
            dp(if (isSportsCard) 42 else 36).coerceIn(48, 150)
        } else {
            0
        }
        lastSurfaceDrawable = surfaceDrawable
        lastSurfaceBlurRadiusPx = desiredBlurPx
        if (hostedInBlurWindow) {
            cardContainer.background = null
            onGlassSurfaceChanged?.invoke(surfaceDrawable, desiredBlurPx)
        } else {
            cardContainer.background = surfaceDrawable
        }

        val primaryFg = when {
            isM3Expressive && m3Palette != null -> m3Palette.onSurface
            isLightTheme -> Color.parseColor("#0F172A")
            else -> Color.WHITE
        }
        val secondaryFg = when {
            isM3Expressive && m3Palette != null -> m3Palette.onSurfaceVariant
            isLightTheme -> Color.argb(180, 15, 23, 42)
            else -> Color.argb(195, 255, 255, 255)
        }
        val tertiaryFg = when {
            isM3Expressive && m3Palette != null -> withAlpha(m3Palette.onSurfaceVariant, 185)
            isLightTheme -> Color.argb(145, 15, 23, 42)
            else -> Color.argb(150, 255, 255, 255)
        }
        val subtleBtnBg = when {
            isM3Expressive && m3Palette != null -> m3Palette.secondaryContainer
            isLightTheme -> Color.argb(24, 15, 23, 42)
            else -> Color.argb(38, 255, 255, 255)
        }
        val chipBg = when {
            isM3Expressive && m3Palette != null -> m3Palette.secondaryContainer
            isLightTheme -> Color.argb(26, 15, 23, 42)
            else -> Color.argb(46, 255, 255, 255)
        }

        val isSports = pill.category == LivePillCategory.SPORTS
        val appName = resolveAppDisplayName(pill.packageName, isSports = isSports)
        val sports = pill.sportsScore
        val headerIconBmp = if (isSports && StatusCraftNotificationListener.isSamsungSportsProxyPackage(pill.packageName)) {
            pill.appIcon ?: sports?.team1Logo
        } else {
            pill.appIcon ?: pill.smallIcon
        }
        if (headerIconBmp != null && !headerIconBmp.isRecycled) {
            appIconView.visibility = View.VISIBLE
            appIconView.setBitmap(headerIconBmp, accent)
        } else {
            appIconView.visibility = View.GONE
        }
        appNameView.text = if (isSports && !sports?.leagueText.isNullOrBlank()) {
            sports!!.leagueText
        } else {
            appName
        }
        appNameView.setTextColor(primaryFg)

        val categoryLabel = when (pill.category) {
            LivePillCategory.SCREEN_RECORDING -> "· Recording"
            LivePillCategory.CALL -> "· On Call"
            LivePillCategory.VOICE_RECORDER -> "· Voice Recorder"
            LivePillCategory.NAVIGATION -> "· Navigating"
            LivePillCategory.SPORTS -> when {
                sports?.isFinal == true -> "· Final"
                sports?.isLive == false -> "· Upcoming"
                else -> "· Live Score"
            }
            LivePillCategory.MEDIA -> if (pill.isPlayingMedia) "· Playing" else "· Media"
            LivePillCategory.TIMER -> when {
                pill.chronometerBaseMs > 0L && pill.chronometerCountDown -> "· Countdown"
                pill.chronometerBaseMs > 0L -> "· Stopwatch"
                else -> "· Paused"
            }
            LivePillCategory.GENERIC -> "· Live"
        }
        categoryBadgeView.text = categoryLabel
        val badgeAccent = if (pill.category == LivePillCategory.SPORTS && sports?.isLive == true && !sports.isFinal) {
            if (isLightTheme) Color.parseColor("#DC2626") else Color.parseColor("#FCA5A5")
        } else if (isLightTheme) {
            blendColors(accent, Color.parseColor("#0F172A"), 0.28f, 235)
        } else {
            blendColors(accent, Color.WHITE, 0.55f, 232)
        }
        categoryBadgeView.setTextColor(badgeAccent)

        if (pill.stackCount > 1) {
            stackSwitchChip.visibility = View.VISIBLE
            stackSwitchChip.setTextColor(primaryFg)
            stackSwitchChip.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(99).toFloat()
                setColor(chipBg)
            }
            stackSwitchChip.text = String.format(
                Locale.US,
                "%d/%d ▸",
                pill.stackIndex + 1,
                pill.stackCount
            )
        } else {
            stackSwitchChip.visibility = View.GONE
        }
        closeBtn.setColors(bgColor = subtleBtnBg, fgColor = primaryFg)

        // Render Sports Scoreboard vs Standard Live Activity body
        if (pill.category == LivePillCategory.SPORTS && sports != null) {
            bodyRow.visibility = View.GONE
            sportsContainer.visibility = View.VISIBLE
            bindSportsScoreboard(
                sports = sports,
                isLightTheme = isLightTheme,
                primaryFg = primaryFg,
                secondaryFg = secondaryFg,
                tertiaryFg = tertiaryFg,
                accent = accent
            )
        } else {
            sportsContainer.visibility = View.GONE
            bodyRow.visibility = View.VISIBLE

            val preferAppIconBadge = pill.appIcon != null &&
                !pill.appIcon.isRecycled &&
                (pill.category == LivePillCategory.MEDIA ||
                    pill.category == LivePillCategory.SPORTS ||
                    pill.category == LivePillCategory.NAVIGATION ||
                    pill.smallIcon === pill.appIcon)
            if (preferAppIconBadge) {
                badgeContainer.background = null
                badgeAppIconView.visibility = View.VISIBLE
                badgeSmallIconView.visibility = View.GONE
                badgeAppIconView.setBitmap(pill.appIcon, accent)
            } else {
                badgeAppIconView.visibility = View.GONE
                badgeSmallIconView.visibility = View.VISIBLE
                val badgeBg = blendColors(accent, Color.WHITE, 0.08f, 238)
                val glyphFg = if (isLightColor(badgeBg)) Color.parseColor("#0F172A") else Color.WHITE
                badgeContainer.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(14).toFloat()
                    setColor(badgeBg)
                }
                badgeSmallIconView.setGlyph(pill.smallIcon, glyphFg)
            }

            val isChronoHero = pill.chronometerBaseMs > 0L ||
                (pill.category == LivePillCategory.TIMER && pill.text.contains(':'))
            val heroSizeSp = when {
                isChronoHero && oneUi95Style -> 26f
                isChronoHero -> 24f
                pill.category == LivePillCategory.SPORTS -> 19f
                else -> 16.5f
            }
            primaryView.setTextSize(TypedValue.COMPLEX_UNIT_SP, heroSizeSp)
            primaryView.setTextColor(primaryFg)
            refreshChrono(pill)

            val resolvedSub = pill.subText.trim().takeIf { it.isNotBlank() && it != primaryView.text.toString() }
                ?: if (pill.actions.isEmpty()) "Tap to open $appName" else appName
            subTextView.text = resolvedSub
            subTextView.setTextColor(secondaryFg)

            val detail = sanitizeDisplayDetail(pill.detailText)
            if (detail.isNotBlank() && detail != primaryView.text.toString() && detail != resolvedSub) {
                detailTextView.visibility = View.VISIBLE
                detailTextView.text = detail
                detailTextView.setTextColor(tertiaryFg)
            } else {
                detailTextView.visibility = View.GONE
            }
        }

        // Progress bar
        if (pill.progressMax > 0 || pill.progressIndeterminate) {
            progressRow.visibility = View.VISIBLE
            val fraction = if (pill.progressIndeterminate) {
                -1f
            } else {
                (pill.progress.coerceAtLeast(0).toFloat() / pill.progressMax.toFloat()).coerceIn(0f, 1f)
            }
            val trackBg = if (isLightTheme) Color.argb(30, 15, 23, 42) else Color.argb(46, 255, 255, 255)
            progressTrackView.setProgress(fraction, accent, trackBg)
            if (pill.progressIndeterminate) {
                progressPctView.visibility = View.GONE
            } else {
                progressPctView.visibility = View.VISIBLE
                progressPctView.setTextColor(secondaryFg)
                progressPctView.text = "${(fraction * 100f).toInt()}%"
            }
        } else {
            progressRow.visibility = View.GONE
        }

        // Action pills vs One UI 9.5 hairline-divider footer vs Open button
        val actionAccent = if (pill.category == LivePillCategory.SPORTS && isDarkNeutralColor(accent)) {
            Color.parseColor("#3B82F6")
        } else {
            accent
        }
        val accentBtnFg = if (isLightColor(actionAccent)) Color.parseColor("#0F172A") else Color.WHITE
        val visibleActions = pill.actions.take(3)
        boundActions = visibleActions
        val isCleanSportsTapCard = pill.category == LivePillCategory.SPORTS && visibleActions.isEmpty()
        if (isCleanSportsTapCard) {
            cardContainer.setPadding(dp(18), dp(15), dp(18), dp(17))
        } else {
            cardContainer.setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val useHairlineFooter = oneUi95Style && pill.category != LivePillCategory.SPORTS
        val hairlineColor = if (isLightTheme) Color.argb(30, 15, 23, 42) else Color.argb(36, 255, 255, 255)
        if (visibleActions.isNotEmpty()) {
            openAppButton.visibility = View.GONE
            actionButtonsRow.visibility = View.VISIBLE
            actionTopDivider.visibility = if (useHairlineFooter) View.VISIBLE else View.GONE
            if (useHairlineFooter) {
                actionTopDivider.setBackgroundColor(hairlineColor)
            }
            val rowLp = actionButtonsRow.layoutParams as? LinearLayout.LayoutParams
            val desiredTopMargin = if (useHairlineFooter) dp(4) else dp(13)
            if (rowLp != null && rowLp.topMargin != desiredTopMargin) {
                rowLp.topMargin = desiredTopMargin
                actionButtonsRow.layoutParams = rowLp
            }
            for (idx in 0 until 3) {
                val btn = actionButtons[idx]
                val action = visibleActions.getOrNull(idx)
                if (idx > 0) {
                    val vDiv = actionVerticalDividers[idx - 1]
                    val showDiv = useHairlineFooter && action != null
                    vDiv.visibility = if (showDiv) View.VISIBLE else View.GONE
                    if (showDiv) {
                        vDiv.setBackgroundColor(hairlineColor)
                    }
                }
                if (action == null) {
                    btn.visibility = View.GONE
                    continue
                }
                val btnLp = btn.layoutParams as? LinearLayout.LayoutParams
                val desiredStartMargin = if (useHairlineFooter || idx == 0) 0 else dp(8)
                if (btnLp != null && btnLp.marginStart != desiredStartMargin) {
                    btnLp.marginStart = desiredStartMargin
                    btn.layoutParams = btnLp
                }
                if (btn.visibility != View.VISIBLE) {
                    btn.visibility = View.VISIBLE
                }
                if (btn.text?.toString() != action.title) {
                    btn.text = action.title
                }
                if (useHairlineFooter) {
                    btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    btn.setPadding(dp(10), dp(10), dp(10), dp(4))
                    btn.setTextColor(primaryFg)
                    if (actionBtnBgColors[idx] != Color.TRANSPARENT) {
                        actionBtnBgColors[idx] = Color.TRANSPARENT
                        btn.background = null
                    }
                } else {
                    btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    btn.setPadding(dp(12), dp(9), dp(12), dp(9))
                    val lower = action.title.lowercase()
                    val isDestructive = lower.contains("stop") ||
                        lower.contains("end") ||
                        lower.contains("cancel") ||
                        lower.contains("exit") ||
                        lower.contains("hang")
                    val isPrimary = idx == 0 || isDestructive
                    val btnBg = when {
                        isDestructive -> Color.parseColor("#DC2626")
                        isPrimary -> actionAccent
                        else -> subtleBtnBg
                    }
                    val btnFg = when {
                        isDestructive -> Color.WHITE
                        isPrimary -> accentBtnFg
                        else -> primaryFg
                    }
                    btn.setTextColor(btnFg)
                    if (actionBtnBgColors[idx] != btnBg || btn.background == null) {
                        actionBtnBgColors[idx] = btnBg
                        btn.background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dp(99).toFloat()
                            setColor(btnBg)
                        }
                    }
                }
            }
        } else {
            actionTopDivider.visibility = View.GONE
            actionVerticalDividers.forEach { it.visibility = View.GONE }
            actionButtonsRow.visibility = View.GONE
            for (btn in actionButtons) {
                if (btn.visibility != View.GONE) {
                    btn.visibility = View.GONE
                }
            }
            // Native One UI Live Sports cards are tapped directly without a footer CTA button.
            if (pill.category == LivePillCategory.SPORTS) {
                openAppButton.visibility = View.GONE
            } else {
                if (openAppButton.visibility != View.VISIBLE) {
                    openAppButton.visibility = View.VISIBLE
                }
                val openLabel = "Open $appName"
                if (openAppButton.text?.toString() != openLabel) {
                    openAppButton.text = openLabel
                }
                val ctaBg = when {
                    isM3Expressive && m3Palette != null -> m3Palette.primaryContainer
                    useLiveGlassBlur -> withAlpha(actionAccent, 198)
                    else -> actionAccent
                }
                val ctaFg = when {
                    isM3Expressive && m3Palette != null -> m3Palette.onPrimaryContainer
                    else -> accentBtnFg
                }
                openAppButton.setTextColor(ctaFg)
                if (openAppBtnBgColor != ctaBg || openAppButton.background == null) {
                    openAppBtnBgColor = ctaBg
                    openAppButton.background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(99).toFloat()
                        setColor(ctaBg)
                    }
                }
            }
        }
    }

    private fun bindSportsScoreboard(
        sports: LiveSportsScore,
        isLightTheme: Boolean,
        primaryFg: Int,
        secondaryFg: Int,
        tertiaryFg: Int,
        accent: Int
    ) {
        val discBg = if (isLightTheme) {
            Color.argb(28, 15, 23, 42)
        } else if (liveHardwareBlurEnabled && hostedInBlurWindow) {
            Color.argb(48, 255, 255, 255)
        } else {
            Color.argb(38, 255, 255, 255)
        }
        val team1Tint = SportsTeamLogoResolver.resolveTeamBrandColor(
            sports.team1Name,
            sports.team1Abbrev,
            sports.leagueText
        ) ?: stableTeamColor(sports.team1Abbrev, fallback = Color.parseColor("#3B82F6"))
        val team2Tint = SportsTeamLogoResolver.resolveTeamBrandColor(
            sports.team2Name,
            sports.team2Abbrev,
            sports.leagueText
        ) ?: stableTeamColor(sports.team2Abbrev, fallback = Color.parseColor("#EF4444"))

        team1LogoView.setTeam(
            logo = sports.team1Logo,
            abbrev = sports.team1Abbrev,
            discBg = discBg,
            monogramBg = team1Tint
        )
        team2LogoView.setTeam(
            logo = sports.team2Logo,
            abbrev = sports.team2Abbrev,
            discBg = discBg,
            monogramBg = team2Tint
        )

        team1NameView.text = sports.team1Name.ifBlank { sports.team1Abbrev }
        team2NameView.text = sports.team2Name.ifBlank { sports.team2Abbrev }
        team1NameView.setTextColor(primaryFg)
        team2NameView.setTextColor(primaryFg)

        if (sports.hasScores) {
            team1ScoreView.visibility = View.VISIBLE
            team2ScoreView.visibility = View.VISIBLE
            team1ScoreView.text = sports.team1Score
            team2ScoreView.text = sports.team2Score
            scoreSepView.text = "–"
            scoreSepView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            scoreSepView.setTextColor(tertiaryFg)

            val n1 = sports.team1Score.toIntOrNull()
            val n2 = sports.team2Score.toIntOrNull()
            val dimFg = if (isLightTheme) Color.argb(145, 15, 23, 42) else Color.argb(175, 255, 255, 255)
            when {
                n1 != null && n2 != null && n1 > n2 -> {
                    team1ScoreView.setTextColor(primaryFg)
                    team2ScoreView.setTextColor(dimFg)
                }
                n1 != null && n2 != null && n2 > n1 -> {
                    team1ScoreView.setTextColor(dimFg)
                    team2ScoreView.setTextColor(primaryFg)
                }
                else -> {
                    team1ScoreView.setTextColor(primaryFg)
                    team2ScoreView.setTextColor(primaryFg)
                }
            }
        } else {
            team1ScoreView.visibility = View.GONE
            team2ScoreView.visibility = View.GONE
            scoreSepView.text = "VS"
            scoreSepView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            scoreSepView.setTextColor(secondaryFg)
        }

        val statusLabel = when {
            sports.statusText.isNotBlank() && sports.isLive && !sports.isFinal ->
                if (sports.statusText.equals("LIVE", ignoreCase = true)) "● LIVE" else "● ${sports.statusText}"
            sports.statusText.isNotBlank() -> sports.statusText
            sports.isFinal -> "FINAL"
            sports.isLive -> "● LIVE"
            else -> "UPCOMING"
        }
        sportsStatusPill.text = statusLabel
        val statusPillBg: Int
        val statusPillFg: Int
        when {
            sports.isLive && !sports.isFinal -> {
                statusPillBg = if (isLightTheme) Color.argb(30, 220, 38, 38) else Color.argb(54, 239, 68, 68)
                statusPillFg = if (isLightTheme) Color.parseColor("#B91C1C") else Color.parseColor("#FECACA")
            }
            sports.isFinal -> {
                statusPillBg = if (isLightTheme) Color.argb(24, 15, 23, 42) else Color.argb(38, 255, 255, 255)
                statusPillFg = secondaryFg
            }
            else -> {
                statusPillBg = if (isLightTheme) {
                    Color.argb(26, 15, 23, 42)
                } else if (liveHardwareBlurEnabled && hostedInBlurWindow) {
                    Color.argb(40, 255, 255, 255)
                } else {
                    Color.argb(44, Color.red(accent), Color.green(accent), Color.blue(accent))
                }
                statusPillFg = primaryFg
            }
        }
        sportsStatusPill.setTextColor(statusPillFg)
        sportsStatusPill.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(99).toFloat()
            setColor(statusPillBg)
        }

        val detail = sanitizeDisplayDetail(sports.detailText)
        if (detail.isNotBlank()) {
            sportsDetailView.visibility = View.VISIBLE
            sportsDetailView.text = detail
            sportsDetailView.setTextColor(secondaryFg)
        } else {
            sportsDetailView.visibility = View.GONE
        }
    }

    fun refreshChrono(pill: LiveNotificationPill) {
        currentPill = pill
        if (pill.category == LivePillCategory.SPORTS && pill.sportsScore != null) return
        primaryView.text = if (pill.chronometerBaseMs > 0L) {
            formatChrono(pill)
        } else {
            pill.cardTitle.trim().ifBlank {
                pill.text.trim().ifBlank { resolveAppDisplayName(pill.packageName) }
            }
        }
    }

    private fun resolvedAnimTarget(): View = animationTargetView ?: cardContainer

    fun playEnterAnimation(fromDynamicIsland: Boolean = false) {
        val target = resolvedAnimTarget()
        pendingEnterRunnable?.let { target.removeCallbacks(it) }
        pendingEnterRunnable = null
        target.animate().setListener(null).cancel()
        target.translationX = 0f
        if (fromDynamicIsland) {
            target.alpha = 0f
            target.translationY = -dp(10).toFloat()
            val startScaleX = if (hostedInBlurWindow) 0.84f else 0.28f
            val startScaleY = if (hostedInBlurWindow) 0.80f else 0.20f
            target.scaleX = startScaleX
            target.scaleY = startScaleY
            val runnable = Runnable {
                pendingEnterRunnable = null
                target.pivotX = (target.width / 2f).coerceAtLeast(1f)
                target.pivotY = 0f
                val interp = if (hostedInBlurWindow) {
                    PathInterpolator(0.20f, 0.96f, 0.30f, 1.0f)
                } else {
                    PathInterpolator(0.20f, 1.12f, 0.34f, 1.0f)
                }
                target.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .translationY(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(if (hostedInBlurWindow) 240L else 320L)
                    .setInterpolator(interp)
                    .start()
            }
            pendingEnterRunnable = runnable
            target.post(runnable)
            return
        }
        target.alpha = 0f
        target.translationY = -dp(14).toFloat()
        target.scaleX = 0.96f
        target.scaleY = 0.96f
        target.animate()
            .alpha(1f)
            .translationX(0f)
            .translationY(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(200L)
            .setInterpolator(DecelerateInterpolator(1.8f))
            .start()
    }

    fun playExitAnimation(fromDynamicIsland: Boolean = false, onDone: () -> Unit) {
        val target = resolvedAnimTarget()
        pendingEnterRunnable?.let { target.removeCallbacks(it) }
        pendingEnterRunnable = null
        pendingStackFlipRunnable?.let { target.removeCallbacks(it) }
        pendingStackFlipRunnable = null
        target.animate().setListener(null).cancel()
        if (fromDynamicIsland) {
            target.pivotX = (target.width / 2f).coerceAtLeast(1f)
            target.pivotY = 0f
            target.animate()
                .alpha(0f)
                .translationY(-dp(12).toFloat())
                .scaleX(if (hostedInBlurWindow) 0.86f else 0.26f)
                .scaleY(if (hostedInBlurWindow) 0.82f else 0.18f)
                .setDuration(if (hostedInBlurWindow) 170L else 210L)
                .setInterpolator(PathInterpolator(0.42f, 0.0f, 0.84f, 0.24f))
                .withEndAction { onDone() }
                .start()
            return
        }
        target.animate()
            .alpha(0f)
            .translationY(-dp(14).toFloat())
            .scaleX(0.97f)
            .scaleY(0.97f)
            .setDuration(145L)
            .setInterpolator(DecelerateInterpolator(1.4f))
            .withEndAction { onDone() }
            .start()
    }

    /**
     * One UI 9.5 stacked-card carousel entrance: rises smoothly from beneath the outgoing card.
     */
    fun playStackFlipEnterAnimation() {
        val target = resolvedAnimTarget()
        pendingStackFlipRunnable?.let { target.removeCallbacks(it) }
        pendingStackFlipRunnable = null
        target.animate().setListener(null).cancel()
        target.alpha = 0f
        target.translationX = 0f
        target.translationY = dp(24).toFloat()
        target.scaleX = 0.93f
        target.scaleY = 0.93f
        val runnable = Runnable {
            pendingStackFlipRunnable = null
            target.pivotX = (target.width / 2f).coerceAtLeast(1f)
            target.pivotY = (target.height / 2f).coerceAtLeast(1f)
            target.animate()
                .alpha(1f)
                .translationX(0f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(230L)
                .setInterpolator(PathInterpolator(0.20f, 0.96f, 0.30f, 1.0f))
                .start()
        }
        pendingStackFlipRunnable = runnable
        target.post(runnable)
    }

    /**
     * One UI 9.5 stacked-card carousel exit: slides gently forward/downward out of view.
     */
    fun playStackFlipExitAnimation(onDone: () -> Unit) {
        val target = resolvedAnimTarget()
        target.animate().cancel()
        target.pivotX = (target.width / 2f).coerceAtLeast(1f)
        target.pivotY = (target.height / 2f).coerceAtLeast(1f)
        target.animate()
            .alpha(0f)
            .translationY(dp(22).toFloat())
            .scaleX(0.94f)
            .scaleY(0.94f)
            .setDuration(145L)
            .setInterpolator(DecelerateInterpolator(1.5f))
            .withEndAction { onDone() }
            .start()
    }

    /**
     * In-place vertical stack-flip morph when cycling directly between two non-media live cards.
     */
    fun playInPlaceStackSwapAnimation() {
        val target = resolvedAnimTarget()
        target.animate().cancel()
        target.pivotX = (target.width / 2f).coerceAtLeast(1f)
        target.pivotY = (target.height / 2f).coerceAtLeast(1f)
        target.alpha = 0.72f
        target.translationX = 0f
        target.translationY = dp(16).toFloat()
        target.scaleX = 0.95f
        target.scaleY = 0.95f
        target.animate()
            .alpha(1f)
            .translationX(0f)
            .translationY(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(210L)
            .setInterpolator(PathInterpolator(0.20f, 0.96f, 0.30f, 1.0f))
            .start()
    }

    private fun playSwipeDismissAnimation(directionSign: Float, onDone: () -> Unit) {
        val target = resolvedAnimTarget()
        pendingEnterRunnable?.let { target.removeCallbacks(it) }
        pendingEnterRunnable = null
        pendingStackFlipRunnable?.let { target.removeCallbacks(it) }
        pendingStackFlipRunnable = null
        target.animate().setListener(null).cancel()
        val targetX = directionSign * (width.coerceAtLeast(dp(280)) * 1.05f)
        var cancelled = false
        target.animate()
            .translationX(targetX)
            .scaleX(0.92f)
            .scaleY(0.92f)
            .alpha(0f)
            .setDuration(185L)
            .setInterpolator(DecelerateInterpolator(1.6f))
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    target.animate().setListener(null)
                    if (!cancelled) {
                        onDone()
                    }
                }
            })
            .start()
    }

    private fun canSwipeDismissCurrentPill(): Boolean =
        currentPill?.category == LivePillCategory.SPORTS && onSwipeDismissSports != null

    private fun resolveSwipeDismissThresholdPx(): Float =
        maxOf(dp(72).toFloat(), width * 0.26f)

    private fun updateSwipeVelocity(ev: MotionEvent) {
        val dtMs = ev.eventTime - swipeLastMoveTimeMs
        if (dtMs in 1L..120L) {
            val instantVx = ((ev.rawX - swipeLastRawX) / dtMs) * 1000f
            swipeVelocityX = if (swipeVelocityX == 0f) {
                instantVx
            } else {
                swipeVelocityX * 0.45f + instantVx * 0.55f
            }
        } else if (dtMs > 120L) {
            swipeVelocityX = 0f
        }
        swipeLastRawX = ev.rawX
        swipeLastMoveTimeMs = ev.eventTime
    }

    private fun applySwipeDragVisuals(dx: Float) {
        val target = resolvedAnimTarget()
        target.translationX = dx
        val fadeRange = (width.takeIf { it > 0 }?.toFloat() ?: dp(300).toFloat()) * 0.72f
        target.alpha = (1f - (abs(dx) / fadeRange)).coerceIn(0.28f, 1f)
        val crossed = abs(dx) >= resolveSwipeDismissThresholdPx()
        if (crossed && !swipeCrossedThreshold) {
            swipeCrossedThreshold = true
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        } else if (!crossed && swipeCrossedThreshold) {
            swipeCrossedThreshold = false
        }
    }

    private fun snapBackAfterSwipeCancel() {
        val target = resolvedAnimTarget()
        target.animate()
            .setListener(null)
            .translationX(0f)
            .alpha(1f)
            .setDuration(180L)
            .setInterpolator(DecelerateInterpolator(1.6f))
            .start()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (swipeDismissInFlight) {
            return true
        }
        if (ev.actionMasked == MotionEvent.ACTION_OUTSIDE) {
            onDismissRequested(true)
            return true
        }
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            onUserInteraction()
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (swipeDismissInFlight) return true
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                swipeStartX = ev.rawX
                swipeStartY = ev.rawY
                swipeLastRawX = ev.rawX
                swipeLastMoveTimeMs = ev.eventTime
                swipeVelocityX = 0f
                isSwipingDismiss = false
                swipeCrossedThreshold = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.rawX - swipeStartX
                val dy = ev.rawY - swipeStartY
                updateSwipeVelocity(ev)
                if (canSwipeDismissCurrentPill() &&
                    abs(dx) > touchSlop &&
                    abs(dx) > abs(dy) * 1.15f
                ) {
                    isSwipingDismiss = true
                    resolvedAnimTarget().animate().setListener(null).cancel()
                    onUserInteraction()
                    applySwipeDragVisuals(dx)
                    return true
                }
                if (dy < -touchSlop * 2.2f && abs(dy) > abs(dx) * 1.4f) {
                    onDismissRequested(false)
                    return true
                }
                if ((currentPill?.stackCount ?: 1) > 1 &&
                    dy > touchSlop * 2.2f &&
                    abs(dy) > abs(dx) * 1.35f
                ) {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onCycleActivity(true)
                    swipeStartX = ev.rawX
                    swipeStartY = ev.rawY
                    return true
                }
                if (!canSwipeDismissCurrentPill() &&
                    (currentPill?.stackCount ?: 1) > 1 &&
                    abs(dx) > touchSlop * 2.4f &&
                    abs(dx) > abs(dy) * 1.5f
                ) {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onCycleActivity(dx < 0f)
                    swipeStartX = ev.rawX
                    swipeStartY = ev.rawY
                    return true
                }
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (swipeDismissInFlight) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_OUTSIDE -> {
                onDismissRequested(true)
                return true
            }
            MotionEvent.ACTION_DOWN -> {
                swipeStartX = event.rawX
                swipeStartY = event.rawY
                swipeLastRawX = event.rawX
                swipeLastMoveTimeMs = event.eventTime
                swipeVelocityX = 0f
                isSwipingDismiss = false
                swipeCrossedThreshold = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - swipeStartX
                val dy = event.rawY - swipeStartY
                updateSwipeVelocity(event)
                if (!isSwipingDismiss &&
                    canSwipeDismissCurrentPill() &&
                    abs(dx) > touchSlop &&
                    abs(dx) > abs(dy) * 1.15f
                ) {
                    isSwipingDismiss = true
                    resolvedAnimTarget().animate().setListener(null).cancel()
                    onUserInteraction()
                }
                if (isSwipingDismiss) {
                    applySwipeDragVisuals(dx)
                    return true
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                if (isSwipingDismiss) {
                    isSwipingDismiss = false
                    swipeCrossedThreshold = false
                    snapBackAfterSwipeCancel()
                    return true
                }
            }
            MotionEvent.ACTION_UP -> {
                if (isSwipingDismiss) {
                    isSwipingDismiss = false
                    swipeCrossedThreshold = false
                    val dx = event.rawX - swipeStartX
                    val thresholdPx = resolveSwipeDismissThresholdPx()
                    val effectiveVx = if (event.eventTime - swipeLastMoveTimeMs <= 120L) {
                        swipeVelocityX
                    } else {
                        0f
                    }
                    val isFastFling = abs(effectiveVx) >= dp(520).toFloat() &&
                        abs(dx) >= dp(28).toFloat() &&
                        (effectiveVx * dx > 0f)
                    val pill = currentPill
                    val dismissCb = onSwipeDismissSports
                    if ((abs(dx) >= thresholdPx || isFastFling) &&
                        pill != null &&
                        pill.category == LivePillCategory.SPORTS &&
                        dismissCb != null
                    ) {
                        swipeDismissInFlight = true
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        onSwipeDismissStarted?.invoke()
                        val dir = if (dx >= 0f) 1f else -1f
                        playSwipeDismissAnimation(dir) {
                            dismissCb(pill)
                        }
                    } else {
                        onUserInteraction()
                        snapBackAfterSwipeCancel()
                    }
                    return true
                }
            }
        }
        return super.onTouchEvent(event)
    }

    private fun resolveAppDisplayName(pkg: String, isSports: Boolean = false): String {
        if (pkg.isBlank()) return if (isSports) "Google Sports" else "Live Activity"
        if (StatusCraftNotificationListener.isSamsungSportsProxyPackage(pkg)) {
            return if (isSports) "Google Sports" else "Live Activity"
        }
        return try {
            val ai = context.packageManager.getApplicationInfo(pkg, 0)
            context.packageManager.getApplicationLabel(ai)?.toString()?.trim()?.takeIf { it.isNotBlank() }
                ?: pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        } catch (_: Throwable) {
            pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        }
    }

    private fun sanitizeDisplayDetail(raw: String): String {
        if (raw.isBlank()) return ""
        val kept = raw.split('\n')
            .map { it.trim() }
            .filter { line ->
                if (line.isBlank()) return@filter false
                val low = line.lowercase()
                if (low.contains("ambientdata:") ||
                    low.contains("sportsscore:") ||
                    low.startsWith("sports:") ||
                    low.contains(":/g/") ||
                    low.contains(":/m/") ||
                    Regex("(?:^|[^a-z0-9])/[gm]/[a-z0-9_]{5,}(?:$|[^a-z0-9])").containsMatchIn(low) ||
                    Regex(":-?\\d{6,}").containsMatchIn(line) ||
                    Regex("\\d{7,}").containsMatchIn(line) ||
                    (!line.contains(' ') && line.count { it == ':' } >= 2 && !Regex("^\\d{1,2}:\\d{2}:\\d{2}$").matches(line))
                ) {
                    return@filter false
                }
                true
            }
        return kept.joinToString("\n")
    }

    private fun formatChrono(pill: LiveNotificationPill): String {
        val nowMs = System.currentTimeMillis()
        val deltaMs = if (pill.chronometerCountDown) {
            (pill.chronometerBaseMs - nowMs).coerceAtLeast(0L)
        } else {
            (nowMs - pill.chronometerBaseMs).coerceAtLeast(0L)
        }
        val totalSec = if (pill.chronometerCountDown) {
            (deltaMs + 999L) / 1000L
        } else {
            deltaMs / 1000L
        }
        val hrs = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return if (hrs > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
        } else {
            String.format(Locale.US, "%02d:%02d", mins, secs)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun safeParseColor(hex: String?, fallback: Int): Int {
        val raw = hex?.trim().orEmpty()
        if (raw.isBlank()) return fallback
        return try {
            Color.parseColor(raw)
        } catch (_: Throwable) {
            fallback
        }
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    private fun blendColors(base: Int, overlay: Int, ratio: Float, alpha: Int = 255): Int {
        val r = ratio.coerceIn(0f, 1f)
        val inv = 1f - r
        val red = (Color.red(base) * inv + Color.red(overlay) * r).toInt().coerceIn(0, 255)
        val green = (Color.green(base) * inv + Color.green(overlay) * r).toInt().coerceIn(0, 255)
        val blue = (Color.blue(base) * inv + Color.blue(overlay) * r).toInt().coerceIn(0, 255)
        return Color.argb(alpha.coerceIn(0, 255), red, green, blue)
    }

    private fun isLightColor(color: Int): Boolean {
        val lum = 0.299f * Color.red(color) + 0.587f * Color.green(color) + 0.114f * Color.blue(color)
        return lum > 175f
    }

    private fun isDarkNeutralColor(color: Int): Boolean {
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        val chroma = maxOf(r, g, b) - minOf(r, g, b)
        val lum = 0.299f * r + 0.587f * g + 0.114f * b
        return chroma < 32 && lum < 72f
    }

    private fun stableTeamColor(abbrev: String, fallback: Int): Int {
        val clean = abbrev.trim().uppercase()
        if (clean.isBlank()) return fallback
        val palette = intArrayOf(
            Color.parseColor("#2563EB"),
            Color.parseColor("#DC2626"),
            Color.parseColor("#059669"),
            Color.parseColor("#D97706"),
            Color.parseColor("#7C3AED"),
            Color.parseColor("#0891B2"),
            Color.parseColor("#DB2777"),
            Color.parseColor("#4F46E5")
        )
        var hash = 0
        for (ch in clean) {
            hash = hash * 31 + ch.code
        }
        return palette[abs(hash) % palette.size]
    }

    private class TeamLogoBadgeView(context: Context) : View(context) {
        private var logoBmp: Bitmap? = null
        private var abbrevText: String = ""
        private var discBgColor: Int = Color.argb(38, 255, 255, 255)
        private var monogramBgColor: Int = Color.parseColor("#2563EB")
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.argb(46, 255, 255, 255)
        }
        private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        private val dstRect = RectF()

        fun setTeam(logo: Bitmap?, abbrev: String, discBg: Int, monogramBg: Int) {
            logoBmp = logo?.takeUnless { it.isRecycled }
            abbrevText = abbrev.take(4).uppercase()
            discBgColor = discBg
            monogramBgColor = monogramBg
            invalidate()
        }

        private val tileRect = RectF()

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val cx = w / 2f
            val cy = h / 2f
            val side = minOf(w, h)
            val corner = side * 0.28f
            val inset = (resources.displayMetrics.density * 0.6f).coerceAtLeast(0.75f)
            tileRect.set(inset, inset, w - inset, h - inset)
            val bmp = logoBmp
            if (bmp != null && !bmp.isRecycled && bmp.width > 0 && bmp.height > 0) {
                bgPaint.color = discBgColor
                canvas.drawRoundRect(tileRect, corner, corner, bgPaint)
                rimPaint.strokeWidth = (resources.displayMetrics.density * 0.9f).coerceAtLeast(1f)
                canvas.drawRoundRect(tileRect, corner, corner, rimPaint)
                val pad = side * 0.14f
                val maxBox = (side - pad * 2f).coerceAtLeast(1f)
                val scale = minOf(maxBox / bmp.width.toFloat(), maxBox / bmp.height.toFloat())
                val dstW = bmp.width * scale
                val dstH = bmp.height * scale
                dstRect.set(cx - dstW / 2f, cy - dstH / 2f, cx + dstW / 2f, cy + dstH / 2f)
                canvas.drawBitmap(bmp, null, dstRect, bmpPaint)
            } else {
                bgPaint.color = monogramBgColor
                canvas.drawRoundRect(tileRect, corner, corner, bgPaint)
                rimPaint.strokeWidth = (resources.displayMetrics.density * 0.9f).coerceAtLeast(1f)
                canvas.drawRoundRect(tileRect, corner, corner, rimPaint)
                val r = side / 2f
                textPaint.textSize = when {
                    abbrevText.length >= 4 -> r * 0.56f
                    abbrevText.length == 3 -> r * 0.66f
                    else -> r * 0.78f
                }
                val fm = textPaint.fontMetrics
                val baseline = cy - (fm.ascent + fm.descent) / 2f
                canvas.drawText(abbrevText.ifBlank { "?" }, cx, baseline, textPaint)
            }
        }
    }

    private class CardRoundedBitmapView(
        context: Context,
        private val cornerRadiusDp: Float
    ) : View(context) {
        private var bitmap: Bitmap? = null
        private var accentColor: Int = Color.parseColor("#3B82F6")
        private val clipPath = Path()
        private val rectF = RectF()
        private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val drawRectF = RectF()

        fun setBitmap(bmp: Bitmap?, accent: Int) {
            bitmap = if (bmp != null && !bmp.isRecycled) bmp else null
            accentColor = accent
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val radius = cornerRadiusDp * resources.displayMetrics.density
            rectF.set(0f, 0f, w, h)
            clipPath.reset()
            clipPath.addRoundRect(rectF, radius, radius, Path.Direction.CW)
            val save = canvas.save()
            canvas.clipPath(clipPath)
            val bmp = bitmap
            if (bmp != null && !bmp.isRecycled && bmp.width > 0 && bmp.height > 0) {
                val scale = maxOf(w / bmp.width.toFloat(), h / bmp.height.toFloat())
                val dstW = bmp.width * scale
                val dstH = bmp.height * scale
                val left = (w - dstW) / 2f
                val top = (h - dstH) / 2f
                drawRectF.set(left, top, left + dstW, top + dstH)
                canvas.drawBitmap(bmp, null, drawRectF, bmpPaint)
            } else {
                bgPaint.color = accentColor
                canvas.drawRect(rectF, bgPaint)
            }
            canvas.restoreToCount(save)
        }
    }

    private class CardTintedGlyphView(context: Context) : View(context) {
        private var glyph: Bitmap? = null
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val dst = RectF()

        fun setGlyph(bmp: Bitmap?, tintColor: Int) {
            glyph = bmp
            paint.colorFilter = PorterDuffColorFilter(tintColor, PorterDuff.Mode.SRC_IN)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val b = glyph ?: return
            if (b.isRecycled) return
            dst.set(0f, 0f, width.toFloat(), height.toFloat())
            canvas.drawBitmap(b, null, dst, paint)
        }
    }

    private class CardCloseButtonView(context: Context) : View(context) {
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }

        init {
            isClickable = true
        }

        fun setColors(bgColor: Int, fgColor: Int) {
            bgPaint.color = bgColor
            strokePaint.color = fgColor
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val cx = w / 2f
            val cy = h / 2f
            val r = minOf(w, h) / 2f
            canvas.drawCircle(cx, cy, r, bgPaint)
            val arm = r * 0.36f
            strokePaint.strokeWidth = (resources.displayMetrics.density * 1.75f).coerceAtLeast(2f)
            canvas.drawLine(cx - arm, cy - arm, cx + arm, cy + arm, strokePaint)
            canvas.drawLine(cx + arm, cy - arm, cx - arm, cy + arm, strokePaint)
        }
    }

    private class CardProgressBarView(context: Context) : View(context) {
        private var progressFraction: Float = 0f
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val rect = RectF()

        fun setProgress(fraction: Float, fillColor: Int, trackColor: Int) {
            progressFraction = fraction
            fillPaint.color = fillColor
            trackPaint.color = trackColor
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val r = h / 2f
            rect.set(0f, 0f, w, h)
            canvas.drawRoundRect(rect, r, r, trackPaint)
            if (progressFraction < 0f) {
                val segW = w * 0.36f
                val left = (w - segW) * 0.5f
                rect.set(left, 0f, left + segW, h)
                canvas.drawRoundRect(rect, r, r, fillPaint)
            } else if (progressFraction > 0.005f) {
                val fillW = (w * progressFraction.coerceIn(0f, 1f)).coerceAtLeast(h)
                rect.set(0f, 0f, fillW, h)
                canvas.drawRoundRect(rect, r, r, fillPaint)
            }
        }
    }
}

/**
 * Contract for floating overlay cards that support real-time Android 12+ rounded behind-window
 * blur via [FloatingGlassOverlayDialog] (Live Sports, Media Player, and Heads-Up Island Alerts).
 */
internal interface BlurHostableOverlayView {
    fun configureBlurWindowHost(
        liveBlurEnabled: Boolean,
        animTarget: View?,
        onSurfaceChanged: (Drawable, Int) -> Unit
    )

    fun resetBlurWindowHost()
}

/**
 * Lightweight translucent overlay Dialog host that unlocks Android 12+ public
 * Window.setBackgroundBlurRadius(int) clipped cleanly to the rounded GradientDrawable outline,
 * keeping Live Sports, Floating Media Player, and Heads-Up Display cards visually unified
 * with native Samsung One UI frosted glass while supporting Pixel/AOSP focus & input modes.
 */
internal class FloatingGlassOverlayDialog(
    serviceContext: Context,
    private val cardView: View,
    private val windowType: Int,
    private var cardWidthPx: Int,
    private var topMarginPx: Int,
    private val onOutsideTouch: () -> Unit,
    private val allowNoLimits: Boolean = false
) : Dialog(ContextThemeWrapper(serviceContext, android.R.style.Theme_Translucent_NoTitleBar)) {

    private var activeSurfaceDrawable: Drawable? = null
    private var activeBlurRadiusPx: Int = 0
    private var focusableForInput: Boolean = false

    init {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setCancelable(false)
        setCanceledOnTouchOutside(false)
        setContentView(
            cardView,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val wm = serviceContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        val blurEnabled = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                wm?.isCrossWindowBlurEnabled == true
            } catch (_: Throwable) {
                false
            }
        } else {
            false
        }

        window?.let { win ->
            win.decorView.setPadding(0, 0, 0, 0)
            configureWindowLayout(win)
            (cardView as? BlurHostableOverlayView)?.configureBlurWindowHost(
                liveBlurEnabled = blurEnabled,
                animTarget = win.decorView
            ) { surfaceDrawable, blurRadiusPx ->
                activeSurfaceDrawable = surfaceDrawable
                activeBlurRadiusPx = blurRadiusPx.coerceAtLeast(0)
                applyBlurSurface(win)
            }
        }
    }

    fun setFocusableForInput(focusable: Boolean) {
        if (focusableForInput == focusable) return
        focusableForInput = focusable
        window?.let { win ->
            if (focusable) {
                win.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
                win.setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or
                        WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
                )
            } else {
                win.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
                win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN)
            }
        }
    }

    fun updateWidth(widthPx: Int, newTopMarginPx: Int? = null) {
        val win = window ?: return
        val attrs = win.attributes
        val targetY = newTopMarginPx ?: attrs.y
        cardWidthPx = widthPx
        topMarginPx = targetY
        if (attrs.width != widthPx || attrs.y != targetY) {
            win.setLayout(widthPx, WindowManager.LayoutParams.WRAP_CONTENT)
            win.attributes = attrs.apply {
                width = widthPx
                height = WindowManager.LayoutParams.WRAP_CONTENT
                y = targetY
            }
        }
    }

    private fun configureWindowLayout(win: Window) {
        win.setType(windowType)
        win.setFormat(PixelFormat.TRANSLUCENT)
        win.clearFlags(
            WindowManager.LayoutParams.FLAG_DIM_BEHIND or
                WindowManager.LayoutParams.FLAG_BLUR_BEHIND
        )
        win.setDimAmount(0f)
        win.setWindowAnimations(0)
        var baseFlags = WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        if (!focusableForInput) {
            baseFlags = baseFlags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        if (allowNoLimits) {
            baseFlags = baseFlags or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        }
        win.addFlags(baseFlags)
        win.setGravity(Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        win.setLayout(cardWidthPx, WindowManager.LayoutParams.WRAP_CONTENT)
        win.attributes = win.attributes.apply {
            width = cardWidthPx
            height = WindowManager.LayoutParams.WRAP_CONTENT
            y = topMarginPx
            softInputMode = if (focusableForInput) {
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or
                    WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
            } else {
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                blurBehindRadius = 0
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fitInsetsTypes = 0
            }
        }
    }

    private fun applyBlurSurface(win: Window) {
        activeSurfaceDrawable?.let { win.setBackgroundDrawable(it) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                win.setBackgroundBlurRadius(activeBlurRadiusPx)
            } catch (_: Throwable) {
            }
        }
    }

    override fun onStart() {
        super.onStart()
        window?.let { win ->
            win.decorView.setPadding(0, 0, 0, 0)
            configureWindowLayout(win)
            applyBlurSurface(win)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        window?.let { applyBlurSurface(it) }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_OUTSIDE) {
            onOutsideTouch()
            return true
        }
        return super.dispatchTouchEvent(ev)
    }
}

/**
 * Dynamic Material 3 Expressive tonal palette for Pixel & AOSP ROM overlays.
 * Reads Android 12+ Material You system Monet tokens when available, falling back to a rich
 * violet-slate expressive tonal palette on ROMs without Monet overrides.
 */
internal data class MaterialExpressiveColors(
    val surfaceContainerHigh: Int,
    val surfaceContainerHighest: Int,
    val primaryContainer: Int,
    val onPrimaryContainer: Int,
    val secondaryContainer: Int,
    val onSecondaryContainer: Int,
    val outlineVariant: Int,
    val onSurface: Int,
    val onSurfaceVariant: Int
)

internal object MaterialExpressivePalette {
    fun resolve(context: Context): MaterialExpressiveColors {
        fun sysColor(resId: Int, fallback: Int): Int {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                try {
                    context.resources.getColor(resId, context.theme)
                } catch (_: Throwable) {
                    fallback
                }
            } else {
                fallback
            }
        }

        fun mix(base: Int, tint: Int, ratio: Float, alpha: Int = 255): Int {
            val r = (Color.red(base) * (1f - ratio) + Color.red(tint) * ratio).toInt().coerceIn(0, 255)
            val g = (Color.green(base) * (1f - ratio) + Color.green(tint) * ratio).toInt().coerceIn(0, 255)
            val b = (Color.blue(base) * (1f - ratio) + Color.blue(tint) * ratio).toInt().coerceIn(0, 255)
            return Color.argb(alpha.coerceIn(0, 255), r, g, b)
        }

        val n900 = sysColor(android.R.color.system_neutral1_900, Color.parseColor("#1A1B24"))
        val n800 = sysColor(android.R.color.system_neutral1_800, Color.parseColor("#252734"))
        val n100 = sysColor(android.R.color.system_neutral1_100, Color.parseColor("#ECECF5"))
        val n50 = sysColor(android.R.color.system_neutral1_50, Color.parseColor("#F5F6FC"))
        val n2_200 = sysColor(android.R.color.system_neutral2_200, Color.parseColor("#C7C8D8"))
        val a1_200 = sysColor(android.R.color.system_accent1_200, Color.parseColor("#D0BCFF"))
        val a1_300 = sysColor(android.R.color.system_accent1_300, Color.parseColor("#B69DF8"))
        val a1_600 = sysColor(android.R.color.system_accent1_600, Color.parseColor("#6750A4"))
        val a1_700 = sysColor(android.R.color.system_accent1_700, Color.parseColor("#4F378B"))
        val a2_700 = sysColor(android.R.color.system_accent2_700, Color.parseColor("#3E3D52"))

        return MaterialExpressiveColors(
            surfaceContainerHigh = mix(n900, a1_700, 0.14f, 255),
            surfaceContainerHighest = mix(n800, a1_600, 0.16f, 255),
            primaryContainer = a1_200,
            onPrimaryContainer = mix(n900, a1_700, 0.10f, 255),
            secondaryContainer = mix(a2_700, n800, 0.35f, 232),
            onSecondaryContainer = n100,
            outlineVariant = Color.argb(72, Color.red(a1_300), Color.green(a1_300), Color.blue(a1_300)),
            onSurface = n50,
            onSurfaceVariant = n2_200
        )
    }
}

