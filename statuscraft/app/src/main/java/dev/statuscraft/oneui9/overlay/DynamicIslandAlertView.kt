package dev.statuscraft.oneui9.overlay

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.transition.ChangeBounds
import android.transition.Fade
import android.transition.TransitionManager
import android.transition.TransitionSet
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import dev.statuscraft.oneui9.model.DynamicIslandConfig
import kotlin.math.abs

/**
 * Clean-room One UI Dynamic Island heads-up alert & hardware system event pop-up view
 * anchored to the center camera cutout.
 *
 * Supports:
 * - Standard & compact heads-up notifications with inline Quick Reply + action buttons
 * - Notification Alert Queue (`+N` badge with tap-to-advance and swipe-through)
 * - Hardware System Event Pills (Charging + Wattage + Battery Ring, Bluetooth Connect +
 *   Device Battery Ring, Ringer / Silent / Vibrate feedback)
 * - Custom Island rim borders & multi-pass neon glow via shared [IslandRimDrawable]
 */
internal class DynamicIslandAlertView(
    context: Context,
    private val onCollapseRequested: () -> Unit,
    private val onSwipeDismissRequested: (IslandAlertEvent) -> Unit,
    private val onOpenAlertRequested: (IslandAlertEvent) -> Unit,
    private val onActionClicked: (IslandAlertEvent, IslandAlertAction) -> Unit,
    private val onQuickReplySent: (IslandAlertEvent, String) -> Unit,
    private val onFocusModeChanged: (Boolean) -> Unit,
    private val onExpandedByUser: () -> Unit,
    private val onAdvanceQueuedAlert: () -> Unit = {}
) : FrameLayout(context), BlurHostableOverlayView {

    private val islandCapsule: LinearLayout
    private val innerContent: LinearLayout

    // Compact / Header + Body row
    private val topRow: LinearLayout
    private val avatarHost: FrameLayout
    private val mainIconView: IslandAvatarView
    private val systemEventIconView: SystemEventGlyphView
    private val subAppBadgeView: IslandAvatarView
    private val textColumn: LinearLayout
    private val metaRow: LinearLayout
    private val appNameView: TextView
    private val statusChipView: TextView
    private val queueBadgeView: TextView
    private val titleView: TextView
    private val bodyView: TextView
    private val systemEventRingView: SystemEventRingView
    private val systemEventBadgePill: TextView
    private val compactQueueBadgeView: TextView
    private val expandChevronView: TextView

    // Real notification action pills row + inline Quick Reply bar
    private val actionsRow: LinearLayout
    private val replyTriggerBtn: TextView
    private val actionButtons: List<TextView>
    private val replyBarContainer: LinearLayout
    private val replyCancelBtn: TextView
    private val replyEditText: EditText
    private val replySendBtn: TextView

    // Subtle One UI drag handle at bottom of expanded card
    private val dragHandle: View

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat().coerceAtLeast(12f)
    private var downRawX = 0f
    private var downRawY = 0f
    private var isDragging = false
    private var dragAxis = 0 // 0 = undecided, 1 = horizontal, 2 = vertical
    private var expandedByUser = false
    private var replyModeActive = false
    private var currentAlert: IslandAlertEvent? = null
    private var currentConfig: DynamicIslandConfig = DynamicIslandConfig()
    private var currentRedacted: Boolean = false
    private var currentQueuedCount: Int = 0
    private var boundActions: List<IslandAlertAction> = emptyList()
    private val islandSpringOut = PathInterpolator(0.20f, 1.18f, 0.34f, 1.0f)
    private val islandCollapseIn = PathInterpolator(0.42f, 0.0f, 0.84f, 0.24f)
    private val islandMorphCurve = PathInterpolator(0.22f, 1.08f, 0.36f, 1.0f)
    private var hostedInBlurWindow: Boolean = false
    private var liveHardwareBlurEnabled: Boolean = false
    private var animationTargetView: View? = null
    private var onGlassSurfaceChanged: ((Drawable, Int) -> Unit)? = null
    private var lastSurfaceDrawable: Drawable? = null
    private var lastSurfaceBlurRadiusPx: Int = 0
    private var pendingEnterRunnable: Runnable? = null

    fun cancelAllAnimations() {
        pendingEnterRunnable?.let { removeCallbacks(it) }
        pendingEnterRunnable = null
        animate().cancel()
        islandCapsule.animate().setListener(null).cancel()
        innerContent.animate().setListener(null).cancel()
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
        islandCapsule.elevation = 0f
        val alert = currentAlert
        if (alert != null) {
            applyVisualStyle(alert, currentConfig)
            applyContent(alert, currentConfig, currentRedacted)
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
        setPadding(dp(8), dp(5), dp(8), dp(14))
        islandCapsule.elevation = dp(18).toFloat()
        val alert = currentAlert
        if (alert != null) {
            applyVisualStyle(alert, currentConfig)
            applyContent(alert, currentConfig, currentRedacted)
        }
    }

    init {
        clipToPadding = false
        clipChildren = false
        setPadding(dp(8), dp(5), dp(8), dp(14))

        islandCapsule = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            elevation = dp(18).toFloat()
            clipChildren = false
            clipToPadding = false
        }

        innerContent = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        // ------------------------------------------------------------------
        // Top row: Avatar / System Event Icon + Text Column + Ring / Queue / Chevron
        // ------------------------------------------------------------------
        topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        avatarHost = FrameLayout(context)
        mainIconView = IslandAvatarView(context, isCircle = true)
        avatarHost.addView(
            mainIconView,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        systemEventIconView = SystemEventGlyphView(context).apply {
            visibility = View.GONE
        }
        avatarHost.addView(
            systemEventIconView,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        subAppBadgeView = IslandAvatarView(context, isCircle = true).apply {
            visibility = View.GONE
        }
        avatarHost.addView(
            subAppBadgeView,
            LayoutParams(dp(16), dp(16), Gravity.BOTTOM or Gravity.END)
        )
        topRow.addView(avatarHost, LinearLayout.LayoutParams(dp(40), dp(40)))

        textColumn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        metaRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        appNameView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(Color.argb(185, 226, 232, 240))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        metaRow.addView(
            appNameView,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )

        statusChipView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(7), dp(1), dp(7), dp(2))
            visibility = View.GONE
        }
        metaRow.addView(
            statusChipView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(6) }
        )

        queueBadgeView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(7), dp(1), dp(7), dp(2))
            visibility = View.GONE
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(99f)
                setColor(Color.argb(90, 56, 189, 248))
                setStroke(dp(1), Color.argb(150, 56, 189, 248))
            }
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onAdvanceQueuedAlert()
            }
        }
        metaRow.addView(
            queueBadgeView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(6) }
        )

        textColumn.addView(
            metaRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        titleView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        textColumn.addView(
            titleView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(1) }
        )

        bodyView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.argb(215, 226, 232, 240))
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        textColumn.addView(
            bodyView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(1) }
        )

        topRow.addView(
            textColumn,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(11)
            }
        )

        // Right-side animated circular progress ring for Charging / Bluetooth hardware pop-ups
        systemEventRingView = SystemEventRingView(context).apply {
            visibility = View.GONE
        }
        topRow.addView(
            systemEventRingView,
            LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginStart = dp(8) }
        )

        // Right-side status pill for Ringer / hardware state pop-ups without percentage ring
        systemEventBadgePill = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            visibility = View.GONE
        }
        topRow.addView(
            systemEventBadgePill,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) }
        )

        // Queue badge shown inline on compact brief alerts when metaRow is hidden
        compactQueueBadgeView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(7), dp(2), dp(7), dp(2))
            visibility = View.GONE
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(99f)
                setColor(Color.argb(90, 56, 189, 248))
                setStroke(dp(1), Color.argb(150, 56, 189, 248))
            }
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onAdvanceQueuedAlert()
            }
        }
        topRow.addView(
            compactQueueBadgeView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(6) }
        )

        expandChevronView = TextView(context).apply {
            text = "⌄"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(Color.argb(165, 255, 255, 255))
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(4), dp(4), dp(4))
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                if (expandedByUser) {
                    collapseToCompactView()
                } else {
                    expandToDetailedView()
                }
            }
        }
        topRow.addView(
            expandChevronView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        innerContent.addView(
            topRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        // ------------------------------------------------------------------
        // Action buttons row (Quick Reply + real notification actions)
        // ------------------------------------------------------------------
        actionsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }

        replyTriggerBtn = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(12), dp(8), dp(12), dp(8))
            visibility = View.GONE
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                openQuickReplyBar()
            }
        }
        actionsRow.addView(
            replyTriggerBtn,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )

        val btns = mutableListOf<TextView>()
        repeat(3) { idx ->
            val btn = TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(Color.WHITE)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(12), dp(8), dp(12), dp(8))
                visibility = View.GONE
                setOnClickListener {
                    val alert = currentAlert ?: return@setOnClickListener
                    val action = boundActions.getOrNull(idx) ?: return@setOnClickListener
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onActionClicked(alert, action)
                }
            }
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
            }
            actionsRow.addView(btn, lp)
            btns.add(btn)
        }
        actionButtons = btns

        innerContent.addView(
            actionsRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        )

        // ------------------------------------------------------------------
        // One UI Inline Quick Reply Bar (hidden until user taps Reply)
        // ------------------------------------------------------------------
        replyBarContainer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }

        replyCancelBtn = TextView(context).apply {
            text = "✕"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.argb(215, 255, 255, 255))
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(42, 255, 255, 255))
            }
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                closeQuickReplyBar(restoreActions = true)
            }
        }
        replyBarContainer.addView(replyCancelBtn, LinearLayout.LayoutParams(dp(34), dp(34)))

        replyEditText = EditText(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.argb(140, 226, 232, 240))
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(99f)
                setColor(Color.argb(38, 255, 255, 255))
                setStroke(dp(1), Color.argb(56, 255, 255, 255))
            }
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_DONE) {
                    submitQuickReply()
                    true
                } else {
                    false
                }
            }
        }
        replyBarContainer.addView(
            replyEditText,
            LinearLayout.LayoutParams(0, dp(36), 1f).apply {
                marginStart = dp(7)
                marginEnd = dp(7)
            }
        )

        replySendBtn = TextView(context).apply {
            text = "Send"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                submitQuickReply()
            }
        }
        replyBarContainer.addView(
            replySendBtn,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(36)
            )
        )

        innerContent.addView(
            replyBarContainer,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        )

        // ------------------------------------------------------------------
        // Subtle One UI drag indicator bar
        // ------------------------------------------------------------------
        dragHandle = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(99).toFloat()
                setColor(Color.argb(65, 255, 255, 255))
            }
        }
        innerContent.addView(
            dragHandle,
            LinearLayout.LayoutParams(dp(34), dp(3)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(8)
            }
        )

        islandCapsule.addView(
            innerContent,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        addView(
            islandCapsule,
            LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            )
        )

        topRow.setOnLongClickListener {
            val alert = currentAlert ?: return@setOnLongClickListener false
            if (alert.isSystemEvent) return@setOnLongClickListener false
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            expandToDetailedView()
            true
        }
        topRow.setOnClickListener {
            val alert = currentAlert ?: return@setOnClickListener
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            if (alert.isSystemEvent) {
                onCollapseRequested()
            } else {
                onOpenAlertRequested(alert)
            }
        }
    }

    fun bindAlert(
        alert: IslandAlertEvent,
        cfg: DynamicIslandConfig,
        redactSensitiveContent: Boolean,
        resetExpansion: Boolean = true,
        queuedCount: Int = 0
    ) {
        currentAlert = alert
        currentConfig = cfg
        currentRedacted = redactSensitiveContent
        currentQueuedCount = queuedCount.coerceAtLeast(0)
        if (resetExpansion) {
            expandedByUser = false
            closeQuickReplyBar(restoreActions = false)
        }

        applyVisualStyle(alert, cfg)
        applyContent(alert, cfg, redactSensitiveContent)
    }

    fun setQueuedCount(count: Int) {
        currentQueuedCount = count.coerceAtLeast(0)
        val alert = currentAlert ?: return
        val isCompact = !alert.isSystemEvent && currentConfig.alertLayout == "compact_brief" && !expandedByUser && !alert.isIncomingCall
        updateQueueBadges(alert, isCompact)
    }

    fun currentAlertKey(): String? = currentAlert?.key

    fun isIncomingCallActive(): Boolean = currentAlert?.isIncomingCall == true

    fun isSystemEventActive(): Boolean = currentAlert?.isSystemEvent == true

    fun isReplyModeActive(): Boolean = replyModeActive

    fun releaseFocusIfNeeded() {
        closeQuickReplyBar(restoreActions = false)
    }

    fun dismissQuickReplyBar() {
        closeQuickReplyBar(restoreActions = true)
    }

    private fun updateQueueBadges(alert: IslandAlertEvent, isCompact: Boolean) {
        val show = !alert.isSystemEvent && currentQueuedCount > 0
        val label = "+$currentQueuedCount"
        if (show && !isCompact) {
            queueBadgeView.text = label
            queueBadgeView.visibility = View.VISIBLE
            compactQueueBadgeView.visibility = View.GONE
        } else if (show && isCompact) {
            compactQueueBadgeView.text = label
            compactQueueBadgeView.visibility = View.VISIBLE
            queueBadgeView.visibility = View.GONE
        } else {
            queueBadgeView.visibility = View.GONE
            compactQueueBadgeView.visibility = View.GONE
        }
    }

    private fun beginIslandMorphTransition(durationMs: Long = 260L) {
        if (!isAttachedToWindow) return
        try {
            val set = TransitionSet().apply {
                ordering = TransitionSet.ORDERING_TOGETHER
                addTransition(ChangeBounds().apply {
                    duration = durationMs
                    interpolator = islandMorphCurve
                })
                addTransition(Fade(Fade.IN).apply {
                    startDelay = 40L
                    duration = (durationMs * 0.72f).toLong()
                    interpolator = DecelerateInterpolator()
                })
                addTransition(Fade(Fade.OUT).apply {
                    duration = 110L
                    interpolator = DecelerateInterpolator()
                })
            }
            TransitionManager.beginDelayedTransition(islandCapsule, set)
        } catch (_: Throwable) {
        }
    }

    private fun openQuickReplyBar() {
        val alert = currentAlert ?: return
        val qr = alert.quickReply ?: return
        beginIslandMorphTransition(250L)
        if (!expandedByUser) {
            expandedByUser = true
            applyVisualStyle(alert, currentConfig)
            applyContent(alert, currentConfig, currentRedacted)
        }
        replyModeActive = true
        actionsRow.visibility = View.GONE
        replyBarContainer.visibility = View.VISIBLE
        replyEditText.hint = qr.placeholder.ifBlank { "Type a reply…" }
        replyEditText.setText("")
        val accent = normalizeAccentColor(alert.accentColor)
        replySendBtn.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(99f)
            setColor(accent)
        }
        onExpandedByUser()
        onFocusModeChanged(true)
        replyEditText.post {
            replyEditText.requestFocus()
            try {
                val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showSoftInput(replyEditText, InputMethodManager.SHOW_IMPLICIT)
            } catch (_: Throwable) {
            }
        }
    }

    private fun closeQuickReplyBar(restoreActions: Boolean) {
        val wasActive = replyModeActive
        replyModeActive = false
        try {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(replyEditText.windowToken, 0)
        } catch (_: Throwable) {
        }
        replyEditText.clearFocus()
        if (wasActive && restoreActions) {
            beginIslandMorphTransition(210L)
        }
        replyBarContainer.visibility = View.GONE
        if (wasActive) {
            onFocusModeChanged(false)
        }
        if (restoreActions) {
            val alert = currentAlert
            if (alert != null) {
                applyContent(alert, currentConfig, currentRedacted)
            }
        }
    }

    private fun submitQuickReply() {
        val alert = currentAlert ?: return
        val text = replyEditText.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        closeQuickReplyBar(restoreActions = false)
        onQuickReplySent(alert, text)
    }

    private fun expandToDetailedView() {
        val alert = currentAlert ?: return
        if (alert.isSystemEvent) return
        if (!expandedByUser) {
            beginIslandMorphTransition(270L)
            expandedByUser = true
            applyVisualStyle(alert, currentConfig)
            applyContent(alert, currentConfig, currentRedacted)
            expandChevronView.animate().rotation(180f).setDuration(220L).start()
            onExpandedByUser()
        }
    }

    private fun collapseToCompactView() {
        val alert = currentAlert ?: return
        if (expandedByUser && !alert.isIncomingCall) {
            if (replyModeActive) {
                closeQuickReplyBar(restoreActions = false)
            }
            beginIslandMorphTransition(220L)
            expandedByUser = false
            applyVisualStyle(alert, currentConfig)
            applyContent(alert, currentConfig, currentRedacted)
            expandChevronView.animate().rotation(0f).setDuration(190L).start()
        }
    }

    private fun applyVisualStyle(alert: IslandAlertEvent, cfg: DynamicIslandConfig) {
        val isCompact = alert.isSystemEvent || (cfg.alertLayout == "compact_brief" && !expandedByUser && !alert.isIncomingCall)
        val isM3Expressive = cfg.visualStyle == "m3_expressive"
        val m3Palette = if (isM3Expressive) MaterialExpressivePalette.resolve(context) else null
        val cornerDp = when {
            alert.isSystemEvent -> 30f
            isM3Expressive -> if (isCompact) 30f else 28f
            isCompact -> 28f
            else -> 26f
        }
        val cornerPx = dpF(cornerDp)
        val accent = normalizeAccentColor(alert.accentColor)
        val wantsFrostedGlass = (cfg.visualStyle == "oneui_frosted" || cfg.visualStyle == "app_tinted") &&
            cfg.borderStyle != "neon_glow"
        val useLiveGlassBlur = hostedInBlurWindow && liveHardwareBlurEnabled && wantsFrostedGlass

        val fillStart: Int
        val fillEnd: Int
        val defaultStroke: Int
        var windowSurfaceDrawable: Drawable? = null
        var desiredBlurPx = 0

        when {
            isM3Expressive && m3Palette != null -> {
                fillStart = m3Palette.surfaceContainerHighest
                fillEnd = m3Palette.surfaceContainerHigh
                defaultStroke = m3Palette.outlineVariant
            }
            cfg.visualStyle == "oneui_frosted" && useLiveGlassBlur -> {
                // Real Android 12+ rounded behind-window blur matching native One UI Live Sports glass
                windowSurfaceDrawable = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(
                        Color.argb(118, 32, 38, 50),
                        Color.argb(136, 19, 23, 32),
                        Color.argb(154, 11, 14, 21)
                    )
                ).apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = cornerPx
                }
                desiredBlurPx = dp(38).coerceIn(46, 144)
                fillStart = Color.TRANSPARENT
                fillEnd = Color.TRANSPARENT
                defaultStroke = Color.argb(52, 255, 255, 255)
            }
            cfg.visualStyle == "oneui_frosted" -> {
                fillStart = Color.argb(232, 24, 29, 40)
                fillEnd = Color.argb(242, 14, 17, 25)
                defaultStroke = Color.argb(52, 255, 255, 255)
            }
            cfg.visualStyle == "app_tinted" && useLiveGlassBlur -> {
                val tintTop = blendColors(Color.rgb(26, 32, 45), accent, 0.24f)
                val tintMid = blendColors(Color.rgb(17, 21, 30), accent, 0.14f)
                val tintBot = blendColors(Color.rgb(11, 14, 20), accent, 0.08f)
                windowSurfaceDrawable = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(
                        Color.argb(128, Color.red(tintTop), Color.green(tintTop), Color.blue(tintTop)),
                        Color.argb(144, Color.red(tintMid), Color.green(tintMid), Color.blue(tintMid)),
                        Color.argb(160, Color.red(tintBot), Color.green(tintBot), Color.blue(tintBot))
                    )
                ).apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = cornerPx
                }
                desiredBlurPx = dp(36).coerceIn(44, 140)
                fillStart = Color.TRANSPARENT
                fillEnd = Color.TRANSPARENT
                defaultStroke = Color.argb(78, Color.red(accent), Color.green(accent), Color.blue(accent))
            }
            cfg.visualStyle == "app_tinted" -> {
                val tintTop = blendColors(Color.rgb(14, 17, 25), accent, 0.24f)
                val tintBot = Color.rgb(8, 10, 15)
                fillStart = Color.argb(242, Color.red(tintTop), Color.green(tintTop), Color.blue(tintTop))
                fillEnd = Color.argb(248, Color.red(tintBot), Color.green(tintBot), Color.blue(tintBot))
                defaultStroke = Color.argb(76, Color.red(accent), Color.green(accent), Color.blue(accent))
            }
            else -> {
                fillStart = Color.BLACK
                fillEnd = Color.BLACK
                defaultStroke = if (alert.isSystemEvent) {
                    Color.argb(85, Color.red(accent), Color.green(accent), Color.blue(accent))
                } else {
                    Color.argb(38, 255, 255, 255)
                }
            }
        }

        // For system events using default subtle hairline, give a clean auto-accented tint rim
        val effectiveBorderStyle = if (alert.isSystemEvent && cfg.borderStyle == "subtle_hairline") {
            "auto_accent"
        } else {
            cfg.borderStyle
        }

        if (hostedInBlurWindow) {
            val hostDrawable = windowSurfaceDrawable ?: GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(fillStart, fillEnd)
            ).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = cornerPx
            }
            lastSurfaceDrawable = hostDrawable
            lastSurfaceBlurRadiusPx = desiredBlurPx
            onGlassSurfaceChanged?.invoke(hostDrawable, desiredBlurPx)
            islandCapsule.background = IslandRimDrawable(
                fillStartColor = Color.TRANSPARENT,
                fillEndColor = Color.TRANSPARENT,
                cornerRadiusPx = cornerPx,
                isOval = false,
                borderStyle = effectiveBorderStyle,
                accentColor = accent,
                customStartColor = safeParseIslandColor(cfg.borderColor, Color.parseColor("#38BDF8")),
                customEndColor = safeParseIslandColor(cfg.borderColorEnd, Color.parseColor("#A855F7")),
                glowIntensity = cfg.glowIntensity,
                defaultStrokeColor = defaultStroke,
                defaultStrokePx = dpF(1f),
                density = resources.displayMetrics.density
            )
        } else {
            lastSurfaceDrawable = null
            lastSurfaceBlurRadiusPx = 0
            islandCapsule.background = IslandRimDrawable(
                fillStartColor = fillStart,
                fillEndColor = fillEnd,
                cornerRadiusPx = cornerPx,
                isOval = false,
                borderStyle = effectiveBorderStyle,
                accentColor = accent,
                customStartColor = safeParseIslandColor(cfg.borderColor, Color.parseColor("#38BDF8")),
                customEndColor = safeParseIslandColor(cfg.borderColorEnd, Color.parseColor("#A855F7")),
                glowIntensity = cfg.glowIntensity,
                defaultStrokeColor = defaultStroke,
                defaultStrokePx = dpF(1f),
                density = resources.displayMetrics.density
            )
        }

        val heightScale = cfg.heightScale.coerceIn(0.85f, 1.60f)
        val padHCompact = dp(12)
        val padVCompact = (dp(9) * heightScale).toInt().coerceIn(dp(7), dp(22))
        val padHDetailed = dp(15)
        val padVTop = (dp(12) * heightScale).toInt().coerceIn(dp(9), dp(26))
        val padVBot = (dp(10) * heightScale).toInt().coerceIn(dp(8), dp(24))
        when {
            alert.isSystemEvent -> islandCapsule.setPadding(padHCompact, padVCompact, padHCompact, padVCompact)
            isCompact -> islandCapsule.setPadding(padHCompact, padVCompact, padHCompact, padVCompact)
            else -> islandCapsule.setPadding(padHDetailed, padVTop, padHDetailed, padVBot)
        }
        islandCapsule.minimumHeight = if (alert.isSystemEvent || isCompact) {
            (dp(48) * heightScale).toInt().coerceIn(dp(42), dp(82))
        } else {
            (dp(64) * heightScale).toInt().coerceIn(dp(56), dp(112))
        }
    }

    private fun applyContent(
        alert: IslandAlertEvent,
        cfg: DynamicIslandConfig,
        redactSensitiveContent: Boolean
    ) {
        val accent = normalizeAccentColor(alert.accentColor)
        val heightScale = cfg.heightScale.coerceIn(0.85f, 1.60f)
        val textBoost = (1f + (heightScale - 1f) * 0.28f).coerceIn(0.94f, 1.18f)

        // ------------------------------------------------------------------
        // Hardware System Event Pop-Up Pill (Charging, Bluetooth, Ringer)
        // ------------------------------------------------------------------
        if (alert.isSystemEvent) {
            val iconSize = (dp(36) * (1f + (heightScale - 1f) * 0.45f)).toInt().coerceIn(dp(32), dp(50))
            (avatarHost.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                if (lp.width != iconSize || lp.height != iconSize) {
                    lp.width = iconSize
                    lp.height = iconSize
                    avatarHost.layoutParams = lp
                }
            }
            (systemEventRingView.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                if (lp.width != iconSize || lp.height != iconSize) {
                    lp.width = iconSize
                    lp.height = iconSize
                    systemEventRingView.layoutParams = lp
                }
            }
            mainIconView.visibility = View.GONE
            subAppBadgeView.visibility = View.GONE
            systemEventIconView.visibility = View.VISIBLE
            systemEventIconView.setEvent(alert.systemEventType, alert.badgeText, accent)

            metaRow.visibility = View.GONE
            queueBadgeView.visibility = View.GONE
            compactQueueBadgeView.visibility = View.GONE
            expandChevronView.visibility = View.GONE
            actionsRow.visibility = View.GONE
            replyBarContainer.visibility = View.GONE
            dragHandle.visibility = View.GONE

            titleView.text = alert.title.ifBlank { alert.appName }
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f * textBoost)
            val cleanSub = alert.body.trim()
            if (cleanSub.isNotEmpty()) {
                bodyView.text = cleanSub
                bodyView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f * textBoost)
                bodyView.maxLines = 1
                bodyView.visibility = View.VISIBLE
            } else {
                bodyView.visibility = View.GONE
            }

            if (alert.progressFraction >= 0f) {
                systemEventRingView.visibility = View.VISIBLE
                systemEventBadgePill.visibility = View.GONE
                val ringLabel = alert.badgeText.ifBlank { "${(alert.progressFraction * 100f).toInt()}%" }
                systemEventRingView.setRing(alert.progressFraction, ringLabel, accent, animate = true)
            } else if (alert.badgeText.isNotBlank()) {
                systemEventRingView.visibility = View.GONE
                systemEventBadgePill.visibility = View.VISIBLE
                systemEventBadgePill.text = alert.badgeText
                systemEventBadgePill.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dpF(99f)
                    setColor(Color.argb(56, Color.red(accent), Color.green(accent), Color.blue(accent)))
                    setStroke(dp(1), Color.argb(140, Color.red(accent), Color.green(accent), Color.blue(accent)))
                }
            } else {
                systemEventRingView.visibility = View.GONE
                systemEventBadgePill.visibility = View.GONE
            }
            return
        }

        // ------------------------------------------------------------------
        // Standard Notification Alert Card
        // ------------------------------------------------------------------
        systemEventIconView.visibility = View.GONE
        systemEventRingView.visibility = View.GONE
        systemEventBadgePill.visibility = View.GONE
        mainIconView.visibility = View.VISIBLE
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f * textBoost)
        bodyView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f * textBoost)

        val isCompact = cfg.alertLayout == "compact_brief" && !expandedByUser && !alert.isIncomingCall

        val avatarBase = if (isCompact) 32 else 42
        val avatarSize = (dp(avatarBase) * (1f + (heightScale - 1f) * 0.40f)).toInt().coerceIn(dp(28), dp(54))
        (avatarHost.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            if (lp.width != avatarSize || lp.height != avatarSize) {
                lp.width = avatarSize
                lp.height = avatarSize
                avatarHost.layoutParams = lp
            }
        }

        val primaryBmp = if (!redactSensitiveContent && alert.senderAvatar != null && !alert.senderAvatar.isRecycled) {
            alert.senderAvatar
        } else if (alert.appIcon != null && !alert.appIcon.isRecycled) {
            alert.appIcon
        } else {
            alert.smallIcon
        }
        mainIconView.setAvatar(
            bitmap = primaryBmp,
            fallbackInitial = alert.appName.firstOrNull()?.uppercaseChar()?.toString() ?: "!",
            fallbackBgColor = accent
        )

        val showMiniAppBadge = !redactSensitiveContent &&
            alert.senderAvatar != null && !alert.senderAvatar.isRecycled &&
            alert.appIcon != null && !alert.appIcon.isRecycled && !isCompact
        if (showMiniAppBadge) {
            subAppBadgeView.setAvatar(alert.appIcon, "", accent)
            subAppBadgeView.visibility = View.VISIBLE
        } else {
            subAppBadgeView.visibility = View.GONE
        }

        metaRow.visibility = if (isCompact) View.GONE else View.VISIBLE
        val metaText = buildString {
            append(alert.appName)
            if (alert.subText.isNotBlank() && !redactSensitiveContent) {
                append(" · ")
                append(alert.subText)
            } else if (alert.isTestDemo) {
                append(" · Preview")
            }
        }
        appNameView.text = metaText

        if (alert.isIncomingCall) {
            statusChipView.text = "Incoming call"
            statusChipView.visibility = View.VISIBLE
            statusChipView.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(99f)
                setColor(Color.argb(215, 34, 197, 94))
            }
        } else {
            statusChipView.visibility = View.GONE
        }
        updateQueueBadges(alert, isCompact)

        if (redactSensitiveContent) {
            titleView.text = alert.appName
            bodyView.text = if (alert.isIncomingCall) "Incoming call" else "New notification"
            bodyView.maxLines = 1
            bodyView.visibility = View.VISIBLE
        } else {
            titleView.text = alert.title.ifBlank { alert.appName }
            val cleanBody = alert.body.trim()
            if (cleanBody.isNotEmpty()) {
                bodyView.text = cleanBody
                bodyView.maxLines = when {
                    expandedByUser -> 6
                    isCompact -> 1
                    else -> 2
                }
                bodyView.visibility = View.VISIBLE
            } else {
                bodyView.visibility = View.GONE
            }
        }

        val canToggleExpand = !redactSensitiveContent && !alert.isIncomingCall &&
            (isCompact || expandedByUser || alert.body.length > 72 || ((alert.actions.isNotEmpty() || alert.quickReply != null) && isCompact))
        expandChevronView.visibility = if (canToggleExpand) View.VISIBLE else View.GONE
        expandChevronView.rotation = if (expandedByUser) 180f else 0f

        val canShowReplyPill = !redactSensitiveContent &&
            !alert.isIncomingCall &&
            !isCompact &&
            cfg.enableInlineQuickReply &&
            alert.quickReply != null
        val maxOtherActions = if (canShowReplyPill) 2 else 3
        val showOtherActions = !redactSensitiveContent &&
            (alert.isIncomingCall || (!isCompact && cfg.showActionButtons)) &&
            alert.actions.isNotEmpty()
        boundActions = if (showOtherActions) alert.actions.take(maxOtherActions) else emptyList()

        val isM3Expressive = cfg.visualStyle == "m3_expressive"
        val isOneUiFrosted = cfg.visualStyle == "oneui_frosted"
        val m3Palette = if (isM3Expressive) MaterialExpressivePalette.resolve(context) else null
        titleView.setTextColor(if (isM3Expressive && m3Palette != null) m3Palette.onSurface else Color.WHITE)
        bodyView.setTextColor(if (isM3Expressive && m3Palette != null) m3Palette.onSurfaceVariant else Color.argb(215, 255, 255, 255))
        appNameView.setTextColor(if (isM3Expressive && m3Palette != null) m3Palette.onSurfaceVariant else Color.argb(175, 255, 255, 255))

        if (!replyModeActive && (canShowReplyPill || boundActions.isNotEmpty())) {
            actionsRow.visibility = View.VISIBLE
            if (canShowReplyPill) {
                replyTriggerBtn.text = alert.quickReply?.label?.ifBlank { "Reply" } ?: "Reply"
                replyTriggerBtn.visibility = View.VISIBLE
                val replyBg = when {
                    isM3Expressive && m3Palette != null -> m3Palette.primaryContainer
                    isOneUiFrosted -> Color.argb(184, Color.red(accent), Color.green(accent), Color.blue(accent))
                    else -> Color.argb(215, Color.red(accent), Color.green(accent), Color.blue(accent))
                }
                val replyFg = if (isM3Expressive && m3Palette != null) m3Palette.onPrimaryContainer else Color.WHITE
                replyTriggerBtn.setTextColor(replyFg)
                replyTriggerBtn.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dpF(99f)
                    setColor(replyBg)
                    if (isOneUiFrosted) {
                        setStroke(dp(1), Color.argb(56, 255, 255, 255))
                    }
                }
            } else {
                replyTriggerBtn.visibility = View.GONE
            }
            actionButtons.forEachIndexed { idx, btn ->
                val act = boundActions.getOrNull(idx)
                if (act != null) {
                    btn.text = act.title
                    btn.visibility = View.VISIBLE
                    (btn.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                        val needMargin = canShowReplyPill || idx > 0
                        val targetMargin = if (needMargin) dp(8) else 0
                        if (lp.marginStart != targetMargin) {
                            lp.marginStart = targetMargin
                            btn.layoutParams = lp
                        }
                    }
                    val pillColor = when {
                        act.isPositive -> Color.argb(225, 34, 197, 94)
                        act.isDestructive -> Color.argb(225, 239, 68, 68)
                        isM3Expressive && m3Palette != null -> m3Palette.secondaryContainer
                        isOneUiFrosted -> Color.argb(42, 255, 255, 255)
                        else -> Color.argb(
                            62,
                            Color.red(accent),
                            Color.green(accent),
                            Color.blue(accent)
                        )
                    }
                    val strokeColor = when {
                        act.isPositive || act.isDestructive -> Color.TRANSPARENT
                        isM3Expressive -> Color.TRANSPARENT
                        isOneUiFrosted -> Color.argb(46, 255, 255, 255)
                        else -> Color.argb(
                            92,
                            Color.red(accent),
                            Color.green(accent),
                            Color.blue(accent)
                        )
                    }
                    btn.setTextColor(
                        when {
                            act.isPositive || act.isDestructive -> Color.WHITE
                            isM3Expressive && m3Palette != null -> m3Palette.onSecondaryContainer
                            else -> Color.WHITE
                        }
                    )
                    btn.background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dpF(99f)
                        setColor(pillColor)
                        if (strokeColor != Color.TRANSPARENT) {
                            setStroke(dp(1), strokeColor)
                        }
                    }
                } else {
                    btn.visibility = View.GONE
                }
            }
        } else {
            actionsRow.visibility = View.GONE
        }

        dragHandle.visibility = if (isCompact) View.GONE else View.VISIBLE
    }

    fun playEnterAnimation() {
        val target = animationTargetView ?: islandCapsule
        pendingEnterRunnable?.let { removeCallbacks(it) }
        pendingEnterRunnable = null
        target.animate().setListener(null).cancel()
        innerContent.animate().setListener(null).cancel()
        target.translationX = 0f
        target.translationY = -dp(5).toFloat()
        target.scaleX = 0.14f
        target.scaleY = 0.18f
        target.alpha = 0f
        innerContent.alpha = 0f
        innerContent.translationY = dp(6).toFloat()

        val runnable = Runnable {
            pendingEnterRunnable = null
            target.pivotX = (target.width / 2f).coerceAtLeast(1f)
            target.pivotY = dp(8).toFloat()
            target.animate()
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(340L)
                .setInterpolator(islandSpringOut)
                .start()
            innerContent.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(75L)
                .setDuration(200L)
                .setInterpolator(DecelerateInterpolator(1.6f))
                .start()
        }
        pendingEnterRunnable = runnable
        post(runnable)
    }

    fun playUpdatePulseAnimation() {
        val target = animationTargetView ?: islandCapsule
        pendingEnterRunnable?.let { removeCallbacks(it) }
        pendingEnterRunnable = null
        target.animate().setListener(null).cancel()
        innerContent.animate().setListener(null).cancel()
        innerContent.alpha = 1f
        innerContent.translationY = 0f
        target.translationX = 0f
        target.translationY = 0f
        target.alpha = 1f
        target.pivotX = (target.width / 2f).coerceAtLeast(1f)
        target.pivotY = dp(8).toFloat()
        target.animate()
            .scaleX(1.035f)
            .scaleY(1.045f)
            .setDuration(110L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                target.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(190L)
                    .setInterpolator(islandMorphCurve)
                    .start()
            }
            .start()
    }

    fun playCollapseAnimation(onFinished: () -> Unit) {
        val target = animationTargetView ?: islandCapsule
        pendingEnterRunnable?.let { removeCallbacks(it) }
        pendingEnterRunnable = null
        target.animate().setListener(null).cancel()
        innerContent.animate().setListener(null).cancel()
        target.pivotX = (target.width / 2f).coerceAtLeast(1f)
        target.pivotY = dp(8).toFloat()
        innerContent.animate()
            .alpha(0f)
            .translationY(-dp(5).toFloat())
            .setDuration(105L)
            .setInterpolator(DecelerateInterpolator())
            .start()
        var cancelled = false
        target.animate()
            .translationY(-dp(7).toFloat())
            .scaleX(0.12f)
            .scaleY(0.16f)
            .alpha(0f)
            .setDuration(235L)
            .setInterpolator(islandCollapseIn)
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    target.animate().setListener(null)
                    if (!cancelled) {
                        onFinished()
                    }
                }
            })
            .start()
    }

    fun playSwipeOutAnimation(directionSign: Float, onFinished: () -> Unit) {
        val target = animationTargetView ?: islandCapsule
        pendingEnterRunnable?.let { removeCallbacks(it) }
        pendingEnterRunnable = null
        target.animate().setListener(null).cancel()
        val targetX = directionSign * (width.coerceAtLeast(dp(260)) * 0.85f)
        var cancelled = false
        target.animate()
            .translationX(targetX)
            .scaleX(0.88f)
            .scaleY(0.88f)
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
                        onFinished()
                    }
                }
            })
            .start()
    }

    companion object {
        fun prefersBlurWindowHost(cfg: DynamicIslandConfig): Boolean {
            return (cfg.visualStyle == "oneui_frosted" || cfg.visualStyle == "app_tinted") &&
                cfg.borderStyle != "neon_glow"
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_OUTSIDE) {
            if (replyModeActive) {
                closeQuickReplyBar(restoreActions = true)
                return true
            }
            if (!isIncomingCallActive()) {
                onCollapseRequested()
            }
            return true
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (replyModeActive) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = ev.rawX
                downRawY = ev.rawY
                isDragging = false
                dragAxis = 0
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.rawX - downRawX
                val dy = ev.rawY - downRawY
                if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                    isDragging = true
                    dragAxis = if (abs(dx) >= abs(dy)) 1 else 2
                    return true
                }
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val target = animationTargetView ?: islandCapsule
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                isDragging = false
                dragAxis = 0
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (!isDragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                    isDragging = true
                    dragAxis = if (abs(dx) >= abs(dy)) 1 else 2
                }
                if (isDragging) {
                    if (dragAxis == 1) {
                        target.translationX = dx
                        val fade = (1f - (abs(dx) / dp(180).toFloat())).coerceIn(0.32f, 1f)
                        target.alpha = fade
                    } else if (dragAxis == 2) {
                        val clampedY = if (dy < 0f) dy.coerceAtLeast(-dp(64).toFloat()) else (dy * 0.35f).coerceAtMost(dp(28).toFloat())
                        target.translationY = clampedY
                    }
                    return true
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                if (isDragging) {
                    isDragging = false
                    dragAxis = 0
                    target.animate()
                        .translationX(0f)
                        .translationY(0f)
                        .alpha(1f)
                        .setDuration(180L)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                    return true
                }
            }
            MotionEvent.ACTION_UP -> {
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (isDragging) {
                    isDragging = false
                    if (dragAxis == 1 && abs(dx) >= dp(54)) {
                        val alert = currentAlert
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        if (alert != null) {
                            val dir = if (dx >= 0f) 1f else -1f
                            playSwipeOutAnimation(dir) {
                                onSwipeDismissRequested(alert)
                            }
                        } else {
                            onCollapseRequested()
                        }
                        return true
                    }
                    if (dragAxis == 2 && dy <= -dp(24)) {
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onCollapseRequested()
                        return true
                    }
                    if (dragAxis == 2 && dy >= dp(24)) {
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        expandToDetailedView()
                    }
                    target.animate()
                        .translationX(0f)
                        .translationY(0f)
                        .alpha(1f)
                        .setDuration(180L)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                    return true
                }
            }
        }
        return super.onTouchEvent(event)
    }

    private fun normalizeAccentColor(raw: Int): Int {
        if (raw == 0 || raw == Color.TRANSPARENT) return Color.parseColor("#38BDF8")
        val hsv = FloatArray(3)
        Color.colorToHSV(raw, hsv)
        if (hsv[2] < 0.55f) hsv[2] = 0.72f
        if (hsv[1] < 0.25f) hsv[1] = 0.45f
        return Color.HSVToColor(hsv)
    }

    private fun blendColors(base: Int, overlay: Int, ratio: Float): Int {
        val inv = 1f - ratio
        val r = (Color.red(base) * inv + Color.red(overlay) * ratio).toInt().coerceIn(0, 255)
        val g = (Color.green(base) * inv + Color.green(overlay) * ratio).toInt().coerceIn(0, 255)
        val b = (Color.blue(base) * inv + Color.blue(overlay) * ratio).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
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
     * Crisp hardware-event vector badge (Charging Bolt, Bluetooth Rune, Ringer Bell/Mute/Vibrate).
     */
    private class SystemEventGlyphView(context: Context) : View(context) {
        private var eventType = "charging"
        private var badgeHint = ""
        private var accentColor = Color.parseColor("#22C55E")
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val path = Path()

        fun setEvent(type: String, hint: String, accent: Int) {
            eventType = type
            badgeHint = hint.lowercase()
            accentColor = accent
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val cx = w / 2f
            val cy = h / 2f
            val r = minOf(w, h) / 2f

            bgPaint.color = Color.argb(52, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
            canvas.drawCircle(cx, cy, r, bgPaint)

            strokePaint.color = accentColor
            fillPaint.color = accentColor
            val sw = (minOf(w, h) * 0.08f).coerceAtLeast(2f)
            strokePaint.strokeWidth = sw

            when (eventType) {
                "charging" -> {
                    path.reset()
                    path.moveTo(w * 0.56f, h * 0.20f)
                    path.lineTo(w * 0.33f, h * 0.53f)
                    path.lineTo(w * 0.49f, h * 0.53f)
                    path.lineTo(w * 0.44f, h * 0.80f)
                    path.lineTo(w * 0.67f, h * 0.47f)
                    path.lineTo(w * 0.51f, h * 0.47f)
                    path.close()
                    canvas.drawPath(path, fillPaint)
                }
                "bluetooth" -> {
                    path.reset()
                    path.moveTo(w * 0.38f, h * 0.35f)
                    path.lineTo(w * 0.63f, h * 0.62f)
                    path.lineTo(w * 0.49f, h * 0.77f)
                    path.lineTo(w * 0.49f, h * 0.23f)
                    path.lineTo(w * 0.63f, h * 0.38f)
                    path.lineTo(w * 0.38f, h * 0.65f)
                    canvas.drawPath(path, strokePaint)
                }
                else -> {
                    // Ringer: bell (with slash for silent, side waves for vibrate)
                    path.reset()
                    path.moveTo(w * 0.32f, h * 0.62f)
                    path.lineTo(w * 0.36f, h * 0.56f)
                    path.lineTo(w * 0.36f, h * 0.42f)
                    path.quadTo(w * 0.36f, h * 0.26f, w * 0.50f, h * 0.26f)
                    path.quadTo(w * 0.64f, h * 0.26f, w * 0.64f, h * 0.42f)
                    path.lineTo(w * 0.64f, h * 0.56f)
                    path.lineTo(w * 0.68f, h * 0.62f)
                    path.close()
                    canvas.drawPath(path, fillPaint)
                    canvas.drawCircle(w * 0.50f, h * 0.70f, w * 0.06f, fillPaint)
                    if (badgeHint.contains("silent") || badgeHint.contains("mute")) {
                        strokePaint.color = Color.WHITE
                        canvas.drawLine(w * 0.26f, h * 0.26f, w * 0.74f, h * 0.74f, strokePaint)
                    } else if (badgeHint.contains("vibrate")) {
                        canvas.drawLine(w * 0.22f, h * 0.36f, w * 0.22f, h * 0.56f, strokePaint)
                        canvas.drawLine(w * 0.78f, h * 0.36f, w * 0.78f, h * 0.56f, strokePaint)
                    }
                }
            }
        }
    }

    /**
     * Animated circular battery / progress ring for Charging & Bluetooth hardware pop-ups.
     */
    private class SystemEventRingView(context: Context) : View(context) {
        private var targetFraction = 0f
        private var ringFraction = 0f
        private var label = ""
        private var ringColor = Color.parseColor("#22C55E")
        private var anim: ValueAnimator? = null

        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.argb(46, 255, 255, 255)
        }
        private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        private val rectF = RectF()

        fun setRing(fraction: Float, label: String, color: Int, animate: Boolean) {
            targetFraction = fraction.coerceIn(0f, 1f)
            this.label = label
            ringColor = color
            anim?.cancel()
            if (animate) {
                anim = ValueAnimator.ofFloat(0f, targetFraction).apply {
                    duration = 520L
                    interpolator = DecelerateInterpolator(1.8f)
                    addUpdateListener {
                        ringFraction = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            } else {
                ringFraction = targetFraction
                invalidate()
            }
        }

        override fun onDetachedFromWindow() {
            anim?.cancel()
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val sw = (minOf(w, h) * 0.095f).coerceAtLeast(3f)
            val pad = sw
            rectF.set(pad, pad, w - pad, h - pad)

            trackPaint.strokeWidth = sw
            canvas.drawOval(rectF, trackPaint)

            arcPaint.strokeWidth = sw
            arcPaint.color = ringColor
            canvas.drawArc(rectF, -90f, (ringFraction * 360f).coerceAtLeast(4f), false, arcPaint)

            textPaint.textSize = minOf(w, h) * (if (label.length >= 4) 0.25f else 0.28f)
            val fm = textPaint.fontMetrics
            canvas.drawText(label, w / 2f, (h - fm.ascent - fm.descent) / 2f, textPaint)
        }
    }

    private class IslandAvatarView(
        context: Context,
        private val isCircle: Boolean
    ) : View(context) {
        private var bitmap: Bitmap? = null
        private var fallbackInitial: String = "!"
        private var fallbackBgColor: Int = Color.parseColor("#38BDF8")

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        private val clipPath = Path()
        private val srcRect = Rect()
        private val dstRect = RectF()

        fun setAvatar(bitmap: Bitmap?, fallbackInitial: String, fallbackBgColor: Int) {
            this.bitmap = bitmap
            this.fallbackInitial = fallbackInitial
            this.fallbackBgColor = fallbackBgColor
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            dstRect.set(0f, 0f, w, h)
            clipPath.reset()
            val radius = if (isCircle) minOf(w, h) / 2f else minOf(w, h) * 0.28f
            clipPath.addRoundRect(dstRect, radius, radius, Path.Direction.CW)

            val bmp = bitmap
            val save = canvas.save()
            canvas.clipPath(clipPath)
            if (bmp != null && !bmp.isRecycled && bmp.width > 0 && bmp.height > 0) {
                val bw = bmp.width
                val bh = bmp.height
                val viewAspect = w / h
                val bmpAspect = bw.toFloat() / bh.toFloat()
                if (bmpAspect > viewAspect) {
                    val cropW = (bh * viewAspect).toInt().coerceIn(1, bw)
                    val left = (bw - cropW) / 2
                    srcRect.set(left, 0, left + cropW, bh)
                } else {
                    val cropH = (bw / viewAspect).toInt().coerceIn(1, bh)
                    val top = (bh - cropH) / 2
                    srcRect.set(0, top, bw, top + cropH)
                }
                canvas.drawBitmap(bmp, srcRect, dstRect, paint)
            } else {
                paint.color = fallbackBgColor
                canvas.drawRect(dstRect, paint)
                textPaint.textSize = minOf(w, h) * 0.48f
                val fm = textPaint.fontMetrics
                val baseline = (h - fm.ascent - fm.descent) / 2f
                canvas.drawText(fallbackInitial, w / 2f, baseline, textPaint)
            }
            canvas.restoreToCount(save)
        }
    }
}
