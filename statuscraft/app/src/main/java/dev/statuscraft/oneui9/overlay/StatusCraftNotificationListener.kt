package dev.statuscraft.oneui9.overlay

import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.hardware.display.DisplayManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.MediaMetadata
import android.provider.Settings
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.LruCache
import android.view.ContextThemeWrapper
import android.view.Display
import android.view.View
import android.view.ViewGroup
import android.widget.Chronometer
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.RemoteViews
import android.widget.TextView
import dev.statuscraft.oneui9.automation.CustomAutomationPillStore
import dev.statuscraft.oneui9.model.ConfigStore
import dev.statuscraft.oneui9.render.LiveNotificationIcon
import dev.statuscraft.oneui9.render.LiveNotificationPill
import dev.statuscraft.oneui9.render.LivePillAction
import dev.statuscraft.oneui9.render.LivePillCategory
import dev.statuscraft.oneui9.render.LiveSportsScore
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet

data class ActiveMediaSnapshot(
    val packageName: String,
    val appName: String,
    val appIcon: Bitmap?,
    val artwork: Bitmap?,
    val title: String,
    val artist: String,
    val accentColor: Int,
    val isPlaying: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val playbackSpeed: Float,
    val positionUpdateTimeElapsedMs: Long,
    val canSeek: Boolean,
    val canSkipPrev: Boolean,
    val canSkipNext: Boolean,
    val contentIntent: PendingIntent?,
    val sessionCount: Int,
    val activeSessionIndex: Int,
    val outputDeviceName: String = "This phone",
    val canRewindFastForward: Boolean = false,
    val hasCustomAction: Boolean = false,
    val customActionLabel: String = "",
    val customActionId: String = ""
) {
    fun currentPositionMs(nowElapsedMs: Long = SystemClock.elapsedRealtime()): Long {
        if (durationMs <= 0L) return positionMs.coerceAtLeast(0L)
        if (!isPlaying) return positionMs.coerceIn(0L, durationMs)
        val delta = (nowElapsedMs - positionUpdateTimeElapsedMs).coerceAtLeast(0L)
        val speed = if (playbackSpeed > 0.05f) playbackSpeed else 1f
        return (positionMs + (delta * speed).toLong()).coerceIn(0L, durationMs)
    }
}

data class IslandAlertAction(
    val title: String,
    val intent: PendingIntent?,
    val isPositive: Boolean = false,
    val isDestructive: Boolean = false
)

data class IslandQuickReplyAction(
    val label: String,
    val placeholder: String,
    val intent: PendingIntent?,
    val remoteInputs: List<android.app.RemoteInput> = emptyList()
)

data class IslandAlertEvent(
    val key: String,
    val packageName: String,
    val appName: String,
    val appIcon: Bitmap?,
    val smallIcon: Bitmap?,
    val senderAvatar: Bitmap?,
    val accentColor: Int,
    val title: String,
    val body: String,
    val subText: String = "",
    val isIncomingCall: Boolean = false,
    val actions: List<IslandAlertAction> = emptyList(),
    val quickReply: IslandQuickReplyAction? = null,
    val contentIntent: PendingIntent? = null,
    val postedElapsedMs: Long = SystemClock.elapsedRealtime(),
    val isTestDemo: Boolean = false
)

class StatusCraftNotificationListener : NotificationListenerService() {
    companion object {
        private const val MAX_ICONS = 5
        private const val RAW_ICON_PX = 96
        private const val ICON_PX = 64
        private const val FLAG_PROMOTED_ONGOING = 0x40000
        private const val REFRESH_DEBOUNCE_MS = 140L

        @Volatile
        private var instanceRef: WeakReference<StatusCraftNotificationListener>? = null

        @Volatile
        var isConnected: Boolean = false
            private set

        @Volatile
        var activeIcons: List<LiveNotificationIcon> = emptyList()
            private set

        @Volatile
        var activeLivePill: LiveNotificationPill? = null
            private set

        @Volatile
        var activeLivePills: List<LiveNotificationPill> = emptyList()
            private set

        @Volatile
        var activeMediaSnapshot: ActiveMediaSnapshot? = null
            private set

        @Volatile
        var hasNativeNowBarActivity: Boolean = false
            private set

        @Volatile
        var hasActiveScreenRecording: Boolean = false
            private set

        @Volatile
        var hasScreenRecordingPill: Boolean = false
            private set

        @Volatile
        var overflowCount: Int = 0
            private set

        @Volatile
        var seenAppPackages: List<Pair<String, String>> = emptyList()
            private set

        private val listeners = CopyOnWriteArraySet<() -> Unit>()
        private val islandAlertListeners = CopyOnWriteArraySet<(IslandAlertEvent) -> Unit>()
        private val islandDismissListeners = CopyOnWriteArraySet<(String) -> Unit>()

        fun addListener(listener: () -> Unit) {
            listeners.add(listener)
        }

        fun removeListener(listener: () -> Unit) {
            listeners.remove(listener)
        }

        fun addIslandAlertListener(listener: (IslandAlertEvent) -> Unit) {
            islandAlertListeners.add(listener)
        }

        fun removeIslandAlertListener(listener: (IslandAlertEvent) -> Unit) {
            islandAlertListeners.remove(listener)
        }

        fun addIslandDismissListener(listener: (String) -> Unit) {
            islandDismissListeners.add(listener)
        }

        fun removeIslandDismissListener(listener: (String) -> Unit) {
            islandDismissListeners.remove(listener)
        }

        private fun notifyIslandAlert(event: IslandAlertEvent) {
            for (l in islandAlertListeners) {
                try {
                    l(event)
                } catch (_: Throwable) {
                }
            }
        }

        private fun notifyIslandDismiss(key: String) {
            for (l in islandDismissListeners) {
                try {
                    l(key)
                } catch (_: Throwable) {
                }
            }
        }

        val hasActiveAutomationPill: Boolean
            get() = CustomAutomationPillStore.hasActivePills()

        fun requestRefresh() {
            instanceRef?.get()?.scheduleRefresh(0L)
        }

        fun refreshAutomationPills() {
            val svc = instanceRef?.get()
            if (svc != null && isConnected) {
                svc.scheduleRefresh(0L)
                return
            }
            val customPills = CustomAutomationPillStore.getActivePills()
            val stamped = customPills.mapIndexed { idx, p ->
                p.copy(stackIndex = idx, stackCount = customPills.size)
            }
            activeLivePills = stamped
            activeLivePill = stamped.firstOrNull()
            notifyListeners()
        }

        private fun makeBalActivityOptionsBundle(includeCreatorSetter: Boolean): Bundle? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
            return try {
                val opts = ActivityOptions.makeBasic()
                val allowMode = try {
                    ActivityOptions::class.java
                        .getField("MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS")
                        .getInt(null)
                } catch (_: Throwable) {
                    @Suppress("DEPRECATION")
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                }
                opts.pendingIntentBackgroundActivityStartMode = allowMode
                if (includeCreatorSetter) {
                    try {
                        val creatorSetter = ActivityOptions::class.java.getMethod(
                            "setPendingIntentCreatorBackgroundActivityStartMode",
                            Int::class.javaPrimitiveType
                        )
                        creatorSetter.invoke(opts, allowMode)
                    } catch (_: Throwable) {
                    }
                }
                opts.toBundle()
            } catch (_: Throwable) {
                null
            }
        }

        private fun sendPendingIntentAllowingBal(context: Context, pi: PendingIntent): Boolean {
            val senderCtx = instanceRef?.get() ?: context
            val isActivityPi = try {
                pi.isActivity
            } catch (_: Throwable) {
                false
            }

            if (!isActivityPi) {
                // Broadcast / Service / ForegroundService PendingIntents (Timer Pause/Resume/Reset,
                // Stopwatch Lap, Voice Recorder Stop, Call Mute/Hang up, Navigation Exit, etc.):
                // send directly without Activity BAL options first so Android 14-17 never rejects them.
                try {
                    pi.send()
                    return true
                } catch (_: Throwable) {
                }
                try {
                    pi.send(senderCtx, 0, null)
                    return true
                } catch (_: Throwable) {
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    makeBalActivityOptionsBundle(includeCreatorSetter = false)?.let { bundle ->
                        try {
                            pi.send(senderCtx, 0, null, null, null, null, bundle)
                            return true
                        } catch (_: Throwable) {
                        }
                    }
                    makeBalActivityOptionsBundle(includeCreatorSetter = true)?.let { bundle ->
                        try {
                            pi.send(senderCtx, 0, null, null, null, null, bundle)
                            return true
                        } catch (_: Throwable) {
                        }
                    }
                }
                return false
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                makeBalActivityOptionsBundle(includeCreatorSetter = false)?.let { bundle ->
                    try {
                        pi.send(senderCtx, 0, null, null, null, null, bundle)
                        return true
                    } catch (_: Throwable) {
                    }
                }
                makeBalActivityOptionsBundle(includeCreatorSetter = true)?.let { bundle ->
                    try {
                        pi.send(senderCtx, 0, null, null, null, null, bundle)
                        return true
                    } catch (_: Throwable) {
                    }
                }
            }
            return try {
                pi.send()
                true
            } catch (_: Throwable) {
                try {
                    pi.send(senderCtx, 0, null)
                    true
                } catch (_: Throwable) {
                    false
                }
            }
        }

        fun openActiveLivePill(context: Context): Boolean {
            val pill = activeLivePill ?: return false
            val pi = pill.contentIntent
            if (pi != null && sendPendingIntentAllowingBal(context, pi)) {
                return true
            }
            val firstActionPi = pill.actions.firstOrNull()?.intent
            if (firstActionPi != null && sendPendingIntentAllowingBal(context, firstActionPi)) {
                return true
            }
            if (pill.packageName.isNotBlank() && pill.packageName != "com.android.systemui") {
                try {
                    val launch = context.packageManager.getLaunchIntentForPackage(pill.packageName)
                    if (launch != null) {
                        launch.addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                        )
                        context.startActivity(launch)
                        return true
                    }
                } catch (_: Throwable) {
                }
            }
            return false
        }

        fun triggerLivePillAction(
            context: Context,
            action: LivePillAction,
            pillKey: String = "",
            actionIndex: Int = -1
        ): Boolean {
            val svc = instanceRef?.get()
            var targetPi: PendingIntent = action.intent
            if (svc != null && pillKey.isNotBlank()) {
                try {
                    val liveNotif = svc.activeNotifications?.firstOrNull { it.key == pillKey }?.notification
                    val liveActions = liveNotif?.let { svc.extractLivePillActions(it) }
                    if (!liveActions.isNullOrEmpty()) {
                        val matched = liveActions.firstOrNull { a ->
                            a.title.trim().equals(action.title.trim(), ignoreCase = true)
                        } ?: liveActions.getOrNull(actionIndex)
                        matched?.intent?.let { targetPi = it }
                    }
                } catch (_: Throwable) {
                }
            }
            val sent = sendPendingIntentAllowingBal(context, targetPi)
            if (sent) {
                svc?.scheduleRefresh(150L)
            }
            return sent
        }

        fun openIslandAlert(context: Context, alert: IslandAlertEvent): Boolean {
            if (alert.isTestDemo) return true
            val pi = alert.contentIntent
            if (pi != null && sendPendingIntentAllowingBal(context, pi)) {
                return true
            }
            if (alert.packageName.isNotBlank() && alert.packageName != "com.android.systemui") {
                try {
                    val launch = context.packageManager.getLaunchIntentForPackage(alert.packageName)
                    if (launch != null) {
                        launch.addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                        )
                        context.startActivity(launch)
                        return true
                    }
                } catch (_: Throwable) {
                }
            }
            return false
        }

        fun triggerIslandAlertAction(
            context: Context,
            alertKey: String,
            action: IslandAlertAction
        ): Boolean {
            val pi = action.intent ?: return true
            val sent = sendPendingIntentAllowingBal(context, pi)
            if (sent) {
                instanceRef?.get()?.scheduleRefresh(150L)
            }
            return sent
        }

        fun sendIslandQuickReply(
            context: Context,
            alert: IslandAlertEvent,
            replyText: String
        ): Boolean {
            val clean = replyText.trim()
            if (clean.isEmpty()) return false
            if (alert.isTestDemo) return true
            val qr = alert.quickReply ?: return false
            val pi = qr.intent ?: return false
            if (qr.remoteInputs.isEmpty()) return false
            return try {
                val fillIn = Intent()
                val results = Bundle()
                for (ri in qr.remoteInputs) {
                    results.putCharSequence(ri.resultKey, clean)
                }
                android.app.RemoteInput.addResultsToIntent(
                    qr.remoteInputs.toTypedArray(),
                    fillIn,
                    results
                )
                val senderCtx = instanceRef?.get() ?: context
                pi.send(senderCtx, 0, fillIn)
                instanceRef?.get()?.scheduleRefresh(160L)
                true
            } catch (_: Throwable) {
                false
            }
        }

        fun dismissIslandAlertNotification(key: String): Boolean {
            if (key.isBlank() || key.startsWith("demo_island:")) return true
            val svc = instanceRef?.get() ?: return false
            return try {
                svc.cancelNotification(key)
                true
            } catch (_: Throwable) {
                false
            }
        }

        fun buildTestIslandAlert(context: Context): IslandAlertEvent {
            val appBmp = try {
                val drawable = context.packageManager.getApplicationIcon(context.packageName)
                val size = 96
                val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                drawable.setBounds(0, 0, size, size)
                drawable.draw(canvas)
                bmp
            } catch (_: Throwable) {
                null
            }
            return IslandAlertEvent(
                key = "demo_island:${SystemClock.elapsedRealtime()}",
                packageName = context.packageName,
                appName = "Messages",
                appIcon = appBmp,
                smallIcon = null,
                senderAvatar = null,
                accentColor = Color.parseColor("#38BDF8"),
                title = "Alex Mercer",
                body = "Hey! The One UI Dynamic Island heads-up preview looks super clean around the camera hole.",
                subText = "now",
                isIncomingCall = false,
                actions = listOf(
                    IslandAlertAction(title = "Mark as read", intent = null, isPositive = true),
                    IslandAlertAction(title = "Mute 1h", intent = null)
                ),
                quickReply = IslandQuickReplyAction(
                    label = "Reply",
                    placeholder = "Reply to Alex Mercer…",
                    intent = null
                ),
                contentIntent = null,
                postedElapsedMs = SystemClock.elapsedRealtime(),
                isTestDemo = true
            )
        }

        fun cycleActiveLivePill(next: Boolean): Boolean {
            val svc = instanceRef?.get()
            if (svc != null && isConnected) {
                return svc.handleUserCycleLivePill(next)
            }
            val pills = activeLivePills
            if (pills.size <= 1) return false
            val currentIdx = pills.indexOfFirst { it.notificationKey == activeLivePill?.notificationKey }
                .let { if (it >= 0) it else 0 }
            val nextIdx = if (next) (currentIdx + 1) % pills.size else (currentIdx - 1 + pills.size) % pills.size
            activeLivePill = pills[nextIdx]
            notifyListeners()
            return true
        }

        fun openActiveMediaApp(context: Context): Boolean {
            val snap = activeMediaSnapshot
            if (snap != null) {
                val pi = snap.contentIntent
                if (pi != null && sendPendingIntentAllowingBal(context, pi)) {
                    return true
                }
                if (snap.packageName.isNotBlank() && snap.packageName != "com.android.systemui") {
                    try {
                        val launch = context.packageManager.getLaunchIntentForPackage(snap.packageName)
                        if (launch != null) {
                            launch.addFlags(
                                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                            )
                            context.startActivity(launch)
                            return true
                        }
                    } catch (_: Throwable) {
                    }
                }
            }
            return openActiveLivePill(context)
        }

        fun toggleActiveMediaPlayPause(): Boolean {
            val svc = instanceRef?.get() ?: return false
            return svc.handleUserToggleMediaPlayPause()
        }

        fun skipActiveMedia(next: Boolean): Boolean {
            val svc = instanceRef?.get() ?: return false
            return svc.handleUserSkipMedia(next)
        }

        fun seekActiveMedia(positionMs: Long): Boolean {
            val svc = instanceRef?.get() ?: return false
            return svc.handleUserSeekMedia(positionMs)
        }

        fun seekRelativeMedia(deltaMs: Long): Boolean {
            val svc = instanceRef?.get() ?: return false
            return svc.handleUserSeekRelativeMedia(deltaMs)
        }

        fun cycleActiveMediaSpeed(): Float {
            val svc = instanceRef?.get() ?: return 1f
            return svc.handleUserCycleMediaSpeed()
        }

        fun triggerActiveMediaCustomAction(): Boolean {
            val svc = instanceRef?.get() ?: return false
            return svc.handleUserTriggerMediaCustomAction()
        }

        fun openMediaOutputSwitcher(context: Context): Boolean {
            val pkg = activeMediaSnapshot?.packageName.orEmpty()
            val candidates = listOf(
                Intent("com.android.systemui.action.LAUNCH_MEDIA_OUTPUT_DIALOG").apply {
                    setPackage("com.android.systemui")
                    if (pkg.isNotBlank()) putExtra("package_name", pkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                },
                Intent("com.samsung.android.mdx.quickboard.action.OPEN_MEDIA_OUTPUT").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                },
                Intent(Settings.Panel.ACTION_VOLUME).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                },
                Intent(Settings.ACTION_BLUETOOTH_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
            for (intent in candidates) {
                try {
                    context.startActivity(intent)
                    return true
                } catch (_: Throwable) {
                }
            }
            return false
        }

        fun cycleActiveMediaSession(): Boolean {
            val svc = instanceRef?.get() ?: return false
            return svc.handleUserCycleMediaSession()
        }

        fun isKnownVideoMediaPackage(pkg: String?): Boolean {
            if (pkg.isNullOrBlank()) return false
            val p = pkg.lowercase()
            if (p.contains("youtube") || p.contains("newpipe") || p.contains("tubular") || p.contains("revanced")) {
                return true
            }
            return p == "com.netflix.mediaclient" ||
                p == "tv.twitch.android.app" ||
                p == "com.disney.disneyplus" ||
                p == "com.amazon.avod.thirdpartyclient" ||
                p == "com.hbo.hbonow" ||
                p == "com.wbd.stream" ||
                p == "com.hulu.plus" ||
                p == "com.plexapp.android" ||
                p == "org.videolan.vlc" ||
                p == "com.mxtech.videoplayer.ad" ||
                p == "com.mxtech.videoplayer.pro" ||
                p == "com.crunchyroll.crunchyroid" ||
                p == "com.vimeo.android.videoapp"
        }

        private fun notifyListeners() {
            for (l in listeners) {
                try {
                    l()
                } catch (_: Throwable) {
                }
            }
        }
    }

    private data class RemoteViewsChronoInfo(
        val wallBaseMs: Long,
        val isCountDown: Boolean,
        val started: Boolean?,
        val renderedText: String
    )

    private data class RemoteViewsLiveInfo(
        val chrono: RemoteViewsChronoInfo?,
        val texts: List<String>,
        val perViewTexts: List<List<String>> = emptyList(),
        val contentDescriptions: List<String> = emptyList(),
        val images: List<Bitmap> = emptyList()
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val appIconCache = LruCache<String, Bitmap>(48)
    private val smallIconResCache = LruCache<String, Bitmap>(48)
    private val missingAppIconPackages = ConcurrentHashMap.newKeySet<String>()
    private val appAccentCache = LruCache<String, Int>(128)
    private val appLabelCache = LruCache<String, String>(128)
    private val smallIconWorkLock = Any()
    private val smallIconPixelBuf = IntArray(RAW_ICON_PX * RAW_ICON_PX)
    private val smallIconPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val smallIconSrcRect = Rect()
    private val smallIconDstRect = RectF()
    private val appIconClipPath = Path().apply {
        addCircle(ICON_PX / 2f, ICON_PX / 2f, ICON_PX / 2f, Path.Direction.CW)
    }
    private val accentHsvBuf = FloatArray(3)

    private var mediaSessionManager: MediaSessionManager? = null
    private var mediaListenerAttached: Boolean = false
    private val trackedMediaControllers = mutableListOf<MediaController>()
    private var audioManager: AudioManager? = null
    private var audioPlaybackCallbackAttached: Boolean = false
    private var displayManager: DisplayManager? = null
    private var displayListenerAttached: Boolean = false
    @Volatile
    private var preferredMediaPackage: String? = null
    @Volatile
    private var selectedLivePillKey: String? = null
    @Volatile
    private var lastUrgentPillKey: String? = null
    @Volatile
    private var lastAutomationPillKey: String? = null
    @Volatile
    private var screenRecordStartWallMs: Long = 0L
    private var fallbackRecordIconBmp: Bitmap? = null
    private var fallbackLiveDotIconBmp: Bitmap? = null
    private var configPrefs: SharedPreferences? = null
    @Volatile
    private var ignoredPackages: Set<String> = emptySet()
    @Volatile
    private var dynamicIslandEnabled: Boolean = false
    @Volatile
    private var dynamicIslandMutedPackages: Set<String> = emptySet()
    private val recentIslandAlertFingerprints = ConcurrentHashMap<String, Pair<String, Long>>()
    @Volatile
    private var pendingRefreshWhenDisplayOn: Boolean = false

    private fun isDisplayOffOrDozeNow(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (pm != null && !pm.isInteractive) return true
        val state = try {
            val dm = displayManager ?: (getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)
            dm?.getDisplay(Display.DEFAULT_DISPLAY)?.state
        } catch (_: Throwable) {
            null
        }
        return state == Display.STATE_OFF ||
            state == Display.STATE_DOZE ||
            state == Display.STATE_DOZE_SUSPEND ||
            state == Display.STATE_ON_SUSPEND
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {
            if (!isDisplayOffOrDozeNow()) {
                scheduleRefresh(60L)
            }
        }

        override fun onDisplayRemoved(displayId: Int) {
            if (!isDisplayOffOrDozeNow()) {
                scheduleRefresh(60L)
            }
        }

        override fun onDisplayChanged(displayId: Int) {
            if (displayId != Display.DEFAULT_DISPLAY) return
            if (!isDisplayOffOrDozeNow()) {
                val delay = if (pendingRefreshWhenDisplayOn) 40L else 120L
                scheduleRefresh(delay)
            }
        }
    }

    private val configPrefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == ConfigStore.KEY_CONFIG_JSON) {
            reloadIgnoredPackages()
            scheduleRefresh(0L)
        }
    }

    private val refreshRunnable = Runnable {
        if (!isConnected) return@Runnable
        if (isDisplayOffOrDozeNow()) {
            pendingRefreshWhenDisplayOn = true
            return@Runnable
        }
        pendingRefreshWhenDisplayOn = false
        refreshActiveIcons()
    }

    private val audioPlaybackCallback: AudioManager.AudioPlaybackCallback? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            object : AudioManager.AudioPlaybackCallback() {
                override fun onPlaybackConfigChanged(configs: List<AudioPlaybackConfiguration>) {
                    if (!isConnected || isDisplayOffOrDozeNow()) return
                    scheduleRefresh(120L)
                }
            }
        } else {
            null
        }

    // Strictly read-only passive observer so we never interfere with Spotify or any media app.
    private val mediaControllerCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            scheduleRefresh(100L)
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            scheduleRefresh(120L)
        }

        override fun onSessionDestroyed() {
            syncActiveMediaSessionsIfNeeded()
            scheduleRefresh(100L)
        }
    }

    private val activeSessionsListener =
        MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            syncMediaControllers(controllers)
            scheduleRefresh(80L)
        }

    private fun reloadIgnoredPackages() {
        try {
            val cfg = ConfigStore.load(this)
            ignoredPackages = cfg.dualStatusBar.ignoredNotificationPackages
                .map { it.trim().lowercase() }
                .filter { it.isNotBlank() }
                .toSet()
            dynamicIslandEnabled = cfg.dynamicIsland.enabled
            dynamicIslandMutedPackages = cfg.dynamicIsland.mutedPackages
                .map { it.trim().lowercase() }
                .filter { it.isNotBlank() }
                .toSet()
        } catch (_: Throwable) {
            ignoredPackages = emptySet()
            dynamicIslandEnabled = false
            dynamicIslandMutedPackages = emptySet()
        }
    }

    private fun isPackageIgnored(pkg: String?): Boolean {
        if (pkg.isNullOrBlank()) return false
        return ignoredPackages.contains(pkg.lowercase())
    }

    private fun isIslandPackageMuted(pkg: String?): Boolean {
        if (pkg.isNullOrBlank()) return false
        val low = pkg.lowercase()
        return ignoredPackages.contains(low) || dynamicIslandMutedPackages.contains(low)
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        instanceRef = WeakReference(this)
        isConnected = true
        reloadIgnoredPackages()
        val p = getSharedPreferences("statuscraft_oneui9_prefs", Context.MODE_PRIVATE)
        configPrefs = p
        p.registerOnSharedPreferenceChangeListener(configPrefsListener)
        attachMediaSessionObserver()
        attachAudioPlaybackObserver()
        attachDisplayObserver()
        scheduleRefresh(0L)
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        isConnected = false
        pendingRefreshWhenDisplayOn = false
        instanceRef = null
        mainHandler.removeCallbacks(refreshRunnable)
        configPrefs?.unregisterOnSharedPreferenceChangeListener(configPrefsListener)
        configPrefs = null
        detachMediaSessionObserver()
        detachAudioPlaybackObserver()
        detachDisplayObserver()
        activeIcons = emptyList()
        activeLivePill = null
        activeLivePills = emptyList()
        activeMediaSnapshot = null
        hasNativeNowBarActivity = false
        hasActiveScreenRecording = false
        hasScreenRecordingPill = false
        selectedLivePillKey = null
        lastUrgentPillKey = null
        overflowCount = 0
        notifyListeners()
    }

    override fun onDestroy() {
        isConnected = false
        pendingRefreshWhenDisplayOn = false
        instanceRef = null
        mainHandler.removeCallbacksAndMessages(null)
        configPrefs?.unregisterOnSharedPreferenceChangeListener(configPrefsListener)
        configPrefs = null
        detachMediaSessionObserver()
        detachAudioPlaybackObserver()
        detachDisplayObserver()
        activeIcons = emptyList()
        activeLivePill = null
        activeLivePills = emptyList()
        activeMediaSnapshot = null
        hasNativeNowBarActivity = false
        hasActiveScreenRecording = false
        hasScreenRecordingPill = false
        selectedLivePillKey = null
        lastUrgentPillKey = null
        screenRecordStartWallMs = 0L
        fallbackRecordIconBmp?.takeUnless { it.isRecycled }?.recycle()
        fallbackRecordIconBmp = null
        fallbackLiveDotIconBmp?.takeUnless { it.isRecycled }?.recycle()
        fallbackLiveDotIconBmp = null
        overflowCount = 0
        clearCaches()
        super.onDestroy()
    }

    private fun attachDisplayObserver() {
        if (displayListenerAttached) return
        try {
            val dm = getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager ?: return
            dm.registerDisplayListener(displayListener, mainHandler)
            displayManager = dm
            displayListenerAttached = true
        } catch (_: Throwable) {
            displayListenerAttached = false
        }
    }

    private fun detachDisplayObserver() {
        if (displayListenerAttached) {
            try {
                displayManager?.unregisterDisplayListener(displayListener)
            } catch (_: Throwable) {
            }
            displayListenerAttached = false
        }
        displayManager = null
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
            clearCaches()
        }
    }

    private fun clearCaches() {
        synchronized(appIconCache) { appIconCache.evictAll() }
        synchronized(smallIconResCache) { smallIconResCache.evictAll() }
        missingAppIconPackages.clear()
        synchronized(appAccentCache) { appAccentCache.evictAll() }
        synchronized(appLabelCache) { appLabelCache.evictAll() }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        scheduleRefresh(REFRESH_DEBOUNCE_MS)
        if (sbn != null) {
            maybeEmitIslandAlert(sbn)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        scheduleRefresh(REFRESH_DEBOUNCE_MS)
        val removedKey = sbn?.key
        if (!removedKey.isNullOrBlank()) {
            recentIslandAlertFingerprints.remove(removedKey)
            notifyIslandDismiss(removedKey)
        }
    }

    private fun maybeEmitIslandAlert(sbn: StatusBarNotification) {
        if (!dynamicIslandEnabled || islandAlertListeners.isEmpty()) return
        if (isDisplayOffOrDozeNow()) return
        val pkg = sbn.packageName?.trim().orEmpty()
        if (pkg.isEmpty() || pkg == packageName) return
        if (isIslandPackageMuted(pkg)) return
        if (isSyntheticSamsungMediaProxy(sbn) || isScreenRecordingNotification(sbn)) return
        val notif = sbn.notification ?: return
        val flags = notif.flags
        if ((flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        // Detect incoming ringing calls (they use ongoing/fullScreenIntent and must always surface)
        val category = notif.category.orEmpty()
        val isCallCategory = category.equals(Notification.CATEGORY_CALL, ignoreCase = true)
        val hasFullScreenIntent = notif.fullScreenIntent != null
        val extractedActions = extractIslandAlertActions(notif)
        val hasIncomingCallAction = extractedActions.any { it.isPositive && it.isDestructive.not() } &&
            extractedActions.any { it.isDestructive }
        val isIncomingCall = isCallCategory && (hasFullScreenIntent || hasIncomingCallAction)

        // Skip persistent ongoing/background notifications (media, timers, downloads, foreground services)
        // in Phase 1 Hybrid mode — those stay on StatusCraft's One UI Left Live Pill.
        if (!isIncomingCall) {
            if (sbn.isOngoing ||
                (flags and Notification.FLAG_ONGOING_EVENT) != 0 ||
                (flags and Notification.FLAG_NO_CLEAR) != 0 ||
                (flags and Notification.FLAG_FOREGROUND_SERVICE) != 0
            ) {
                return
            }
            if (category.equals(Notification.CATEGORY_TRANSPORT, ignoreCase = true) ||
                category.equals(Notification.CATEGORY_PROGRESS, ignoreCase = true) ||
                category.equals(Notification.CATEGORY_SERVICE, ignoreCase = true) ||
                category.equals(Notification.CATEGORY_STATUS, ignoreCase = true)
            ) {
                return
            }
            val extrasCheck = notif.extras
            if (extrasCheck != null) {
                val hasMediaToken = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    extrasCheck.getParcelable(Notification.EXTRA_MEDIA_SESSION, MediaSession.Token::class.java) != null
                } else {
                    @Suppress("DEPRECATION")
                    extrasCheck.getParcelable<MediaSession.Token>(Notification.EXTRA_MEDIA_SESSION) != null
                }
                if (hasMediaToken) return
                val progMax = extrasCheck.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
                val progIndet = extrasCheck.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
                if (progMax > 0 || progIndet) return
            }
        }

        // Respect system Do Not Disturb & Notification Channel importance via RankingMap
        val filter = try {
            currentInterruptionFilter
        } catch (_: Throwable) {
            INTERRUPTION_FILTER_ALL
        }
        if (filter == INTERRUPTION_FILTER_NONE && !isIncomingCall) return
        if (filter == INTERRUPTION_FILTER_ALARMS &&
            !category.equals(Notification.CATEGORY_ALARM, ignoreCase = true) &&
            !isIncomingCall
        ) {
            return
        }

        val ranking = NotificationListenerService.Ranking()
        val hasRanking = try {
            currentRanking?.getRanking(sbn.key, ranking) == true
        } catch (_: Throwable) {
            false
        }
        if (hasRanking && !isIncomingCall) {
            if (ranking.isAmbient) return
            if (ranking.importance in 0 until android.app.NotificationManager.IMPORTANCE_DEFAULT) return
            if (filter == INTERRUPTION_FILTER_PRIORITY && !ranking.matchesInterruptionFilter()) return
        } else if (!isIncomingCall) {
            @Suppress("DEPRECATION")
            if (notif.priority < Notification.PRIORITY_DEFAULT) return
        }

        // Extract clean title, body, subText, and sender avatar
        val extras = notif.extras ?: Bundle.EMPTY
        val appName = resolveAppLabel(pkg).ifBlank {
            pkg.substringAfterLast('.').replaceFirstChar { it.uppercaseChar() }
        }
        var title = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()?.trim().orEmpty()
        if (title.isEmpty()) {
            title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        }
        if (title.isEmpty()) {
            title = extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString()?.trim().orEmpty()
        }
        var body = extractLatestMessagingBody(extras).ifBlank {
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        }
        if (body.isEmpty()) {
            body = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        }
        if (body.isEmpty()) {
            body = extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT)?.toString()?.trim().orEmpty()
        }
        if (title.isEmpty() && body.isEmpty()) return
        if (title.isEmpty()) title = appName
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim().orEmpty()

        // Dedupe rapid duplicate posts of identical content (e.g. silent badge updates)
        val nowElapsed = SystemClock.elapsedRealtime()
        val fingerprint = "$title|$body|$isIncomingCall"
        val prev = recentIslandAlertFingerprints[sbn.key]
        if (prev != null && prev.first == fingerprint && (nowElapsed - prev.second) in 0L..3500L) {
            return
        }
        recentIslandAlertFingerprints[sbn.key] = fingerprint to nowElapsed
        if (recentIslandAlertFingerprints.size > 48) {
            val cutoff = nowElapsed - 15_000L
            recentIslandAlertFingerprints.entries.removeIf { it.value.second < cutoff }
        }

        val appBmp = resolveAppLauncherBitmap(pkg)
        val smallBmp = extractSmallIconBitmap(sbn)
        val avatarBmp = extractNotificationAvatarBitmap(notif)
        val accent = resolveAppAccentColor(pkg, notif, appBmp)
        val quickReplyAction = extractIslandQuickReply(notif, title)

        val event = IslandAlertEvent(
            key = sbn.key,
            packageName = pkg,
            appName = appName,
            appIcon = appBmp,
            smallIcon = smallBmp,
            senderAvatar = avatarBmp,
            accentColor = accent,
            title = title,
            body = body,
            subText = subText,
            isIncomingCall = isIncomingCall,
            actions = extractedActions,
            quickReply = quickReplyAction,
            contentIntent = notif.contentIntent,
            postedElapsedMs = nowElapsed,
            isTestDemo = false
        )
        mainHandler.post {
            notifyIslandAlert(event)
        }
    }

    private fun extractIslandQuickReply(notif: Notification, fallbackTitle: String): IslandQuickReplyAction? {
        val rawActions = notif.actions ?: return null
        for (act in rawActions) {
            val pi = act?.actionIntent ?: continue
            val inputs = act.remoteInputs?.filter { it != null && it.allowFreeFormInput }.orEmpty()
            if (inputs.isEmpty()) continue
            val label = act.title?.toString()?.trim().orEmpty().ifBlank { "Reply" }
            val inputHint = inputs.firstOrNull()?.label?.toString()?.trim().orEmpty()
            val placeholder = when {
                inputHint.isNotEmpty() -> inputHint
                fallbackTitle.isNotBlank() -> "Reply to $fallbackTitle…"
                else -> "Type a reply…"
            }
            return IslandQuickReplyAction(
                label = label,
                placeholder = placeholder,
                intent = pi,
                remoteInputs = inputs
            )
        }
        return null
    }

    private fun extractLatestMessagingBody(extras: Bundle): String {
        return try {
            @Suppress("DEPRECATION")
            val rawMsgs = extras.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return ""
            if (rawMsgs.isEmpty()) return ""
            val last = rawMsgs.lastOrNull() as? Bundle ?: return ""
            val text = last.getCharSequence("text")?.toString()?.trim().orEmpty()
            val sender = last.getCharSequence("sender")?.toString()?.trim().orEmpty()
            when {
                text.isEmpty() -> ""
                sender.isNotEmpty() -> "$sender: $text"
                else -> text
            }
        } catch (_: Throwable) {
            ""
        }
    }

    private fun extractNotificationAvatarBitmap(notif: Notification): Bitmap? {
        return try {
            val largeIcon: Icon? = notif.getLargeIcon()
            val drawable = largeIcon?.loadDrawable(this) ?: return null
            drawDrawableToSoftwareBitmap(drawable, 96, 96)
        } catch (_: Throwable) {
            null
        }
    }

    private fun extractIslandAlertActions(notif: Notification): List<IslandAlertAction> {
        val rawActions = notif.actions ?: return emptyList()
        val result = mutableListOf<IslandAlertAction>()
        for (act in rawActions) {
            if (result.size >= 3) break
            val label = act?.title?.toString()?.trim().orEmpty()
            val pi = act?.actionIntent ?: continue
            if (label.isEmpty()) continue
            // Phase 1 skips RemoteInput-only free-text reply actions (Phase 2 adds inline keyboard typing).
            val remoteInputs = act.remoteInputs
            if (remoteInputs != null && remoteInputs.any { it.allowFreeFormInput }) {
                continue
            }
            val low = label.lowercase()
            val isPositive = low.contains("answer") || low.contains("accept") ||
                low.contains("pickup") || low.contains("pick up") || low.contains("join")
            val isDestructive = low.contains("decline") || low.contains("reject") ||
                low.contains("hang up") || low.contains("end call") || low.contains("delete") ||
                low.contains("block")
            result.add(
                IslandAlertAction(
                    title = label,
                    intent = pi,
                    isPositive = isPositive,
                    isDestructive = isDestructive
                )
            )
        }
        return result
    }

    private fun scheduleRefresh(delayMs: Long) {
        mainHandler.removeCallbacks(refreshRunnable)
        if (delayMs <= 0L) {
            mainHandler.post(refreshRunnable)
        } else {
            mainHandler.postDelayed(refreshRunnable, delayMs)
        }
    }

    private fun attachMediaSessionObserver() {
        if (mediaListenerAttached) return
        try {
            val mgr = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
            val comp = ComponentName(this, StatusCraftNotificationListener::class.java)
            mgr.addOnActiveSessionsChangedListener(activeSessionsListener, comp, mainHandler)
            mediaSessionManager = mgr
            mediaListenerAttached = true
            syncMediaControllers(mgr.getActiveSessions(comp))
        } catch (_: Throwable) {
            mediaListenerAttached = false
        }
    }

    private fun detachMediaSessionObserver() {
        if (mediaListenerAttached) {
            try {
                mediaSessionManager?.removeOnActiveSessionsChangedListener(activeSessionsListener)
            } catch (_: Throwable) {
            }
            mediaListenerAttached = false
        }
        clearMediaControllers()
    }

    private fun clearMediaControllers() {
        for (controller in trackedMediaControllers) {
            try {
                controller.unregisterCallback(mediaControllerCallback)
            } catch (_: Throwable) {
            }
        }
        trackedMediaControllers.clear()
    }

    private fun syncMediaControllers(controllers: List<MediaController>?) {
        clearMediaControllers()
        if (controllers.isNullOrEmpty()) return
        for (controller in controllers) {
            try {
                if (controller.packageName == packageName) continue
                controller.registerCallback(mediaControllerCallback, mainHandler)
                trackedMediaControllers.add(controller)
            } catch (_: Throwable) {
            }
        }
    }

    private fun attachAudioPlaybackObserver() {
        if (audioPlaybackCallbackAttached) return
        val cb = audioPlaybackCallback ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        try {
            val am = (getSystemService(Context.AUDIO_SERVICE) as? AudioManager) ?: return
            am.registerAudioPlaybackCallback(cb, mainHandler)
            audioManager = am
            audioPlaybackCallbackAttached = true
        } catch (_: Throwable) {
            audioPlaybackCallbackAttached = false
        }
    }

    private fun detachAudioPlaybackObserver() {
        if (audioPlaybackCallbackAttached && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val cb = audioPlaybackCallback
            if (cb != null) {
                try {
                    audioManager?.unregisterAudioPlaybackCallback(cb)
                } catch (_: Throwable) {
                }
            }
            audioPlaybackCallbackAttached = false
        }
        audioManager = null
    }

    private fun isMediaAudioPlayingNow(): Boolean {
        val am = audioManager ?: (getSystemService(Context.AUDIO_SERVICE) as? AudioManager) ?: return false
        return try {
            if (!am.isMusicActive) return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val cfgs = am.activePlaybackConfigurations
                if (cfgs.isNotEmpty()) {
                    cfgs.any { cfg ->
                        val attr = cfg.audioAttributes
                        attr.usage == AudioAttributes.USAGE_MEDIA &&
                            attr.contentType != AudioAttributes.CONTENT_TYPE_SONIFICATION
                    }
                } else {
                    true
                }
            } else {
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun syncActiveMediaSessionsIfNeeded() {
        if (!mediaListenerAttached) {
            attachMediaSessionObserver()
            return
        }
        val mgr = mediaSessionManager ?: return
        try {
            val comp = ComponentName(this, StatusCraftNotificationListener::class.java)
            val fresh = mgr.getActiveSessions(comp)
            val freshFiltered = fresh.filter {
                try {
                    it.packageName != packageName
                } catch (_: Throwable) {
                    false
                }
            }
            val sameTokens = freshFiltered.size == trackedMediaControllers.size &&
                freshFiltered.indices.all { i ->
                    try {
                        freshFiltered[i].sessionToken == trackedMediaControllers[i].sessionToken
                    } catch (_: Throwable) {
                        false
                    }
                }
            if (!sameTokens) {
                syncMediaControllers(freshFiltered)
            }
        } catch (_: Throwable) {
        }
    }

    private fun isStateActivelyPlaying(state: Int?): Boolean {
        return state == PlaybackState.STATE_PLAYING ||
            state == PlaybackState.STATE_BUFFERING ||
            state == PlaybackState.STATE_FAST_FORWARDING ||
            state == PlaybackState.STATE_REWINDING ||
            state == PlaybackState.STATE_CONNECTING
    }

    private fun findTrackedControllerForPackage(pkg: String): MediaController? {
        var activeFallback: MediaController? = null
        var anyFallback: MediaController? = null
        for (ctrl in trackedMediaControllers) {
            val ctrlPkg = try {
                ctrl.packageName
            } catch (_: Throwable) {
                null
            }
            if (ctrlPkg != pkg) continue
            val state = try {
                ctrl.playbackState?.state
            } catch (_: Throwable) {
                null
            }
            if (state == PlaybackState.STATE_PLAYING) return ctrl
            if (activeFallback == null && isStateActivelyPlaying(state)) activeFallback = ctrl
            if (anyFallback == null) anyFallback = ctrl
        }
        return activeFallback ?: anyFallback
    }

    private fun findAllActivePlayingControllers(): List<MediaController> {
        val playingNow = mutableListOf<MediaController>()
        val otherActive = mutableListOf<MediaController>()
        for (ctrl in trackedMediaControllers) {
            val ctrlPkg = try {
                ctrl.packageName
            } catch (_: Throwable) {
                null
            }
            if (ctrlPkg.isNullOrBlank() || ctrlPkg == packageName) continue
            val state = try {
                ctrl.playbackState?.state
            } catch (_: Throwable) {
                null
            }
            when {
                state == PlaybackState.STATE_PLAYING -> playingNow.add(ctrl)
                isStateActivelyPlaying(state) -> otherActive.add(ctrl)
            }
        }
        return if (otherActive.isEmpty()) playingNow else playingNow + otherActive
    }

    private fun resolveMediaControllerForCard(): Pair<MediaController, Int>? {
        val eligible = trackedMediaControllers.filter { ctrl ->
            try {
                val pkg = ctrl.packageName
                pkg != packageName && !isPackageIgnored(pkg)
            } catch (_: Throwable) {
                false
            }
        }
        if (eligible.isEmpty()) return null

        val pref = preferredMediaPackage
        if (!pref.isNullOrBlank()) {
            val idx = eligible.indexOfFirst {
                try {
                    it.packageName == pref
                } catch (_: Throwable) {
                    false
                }
            }
            if (idx >= 0) return eligible[idx] to idx
        }

        val pill = activeLivePill
        if (pill != null && pill.isMedia && pill.packageName.isNotBlank()) {
            val idx = eligible.indexOfFirst {
                try {
                    it.packageName == pill.packageName
                } catch (_: Throwable) {
                    false
                }
            }
            if (idx >= 0) return eligible[idx] to idx
        }

        val playingIdx = eligible.indexOfFirst { ctrl ->
            try {
                isStateActivelyPlaying(ctrl.playbackState?.state)
            } catch (_: Throwable) {
                false
            }
        }
        if (playingIdx >= 0) return eligible[playingIdx] to playingIdx
        return eligible[0] to 0
    }

    private fun handleUserToggleMediaPlayPause(): Boolean {
        val ctrl = resolveMediaControllerForCard()?.first ?: return false
        return try {
            if (isStateActivelyPlaying(ctrl.playbackState?.state)) {
                ctrl.transportControls.pause()
            } else {
                ctrl.transportControls.play()
            }
            scheduleRefresh(120L)
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun handleUserSkipMedia(next: Boolean): Boolean {
        val ctrl = resolveMediaControllerForCard()?.first ?: return false
        return try {
            if (next) ctrl.transportControls.skipToNext() else ctrl.transportControls.skipToPrevious()
            scheduleRefresh(140L)
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun handleUserSeekMedia(positionMs: Long): Boolean {
        val ctrl = resolveMediaControllerForCard()?.first ?: return false
        return try {
            ctrl.transportControls.seekTo(positionMs.coerceAtLeast(0L))
            scheduleRefresh(120L)
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun handleUserSeekRelativeMedia(deltaMs: Long): Boolean {
        val ctrl = resolveMediaControllerForCard()?.first ?: return false
        val snap = activeMediaSnapshot
        return try {
            val duration = snap?.durationMs ?: 0L
            if (duration > 0L) {
                val cur = snap?.currentPositionMs() ?: (ctrl.playbackState?.position ?: 0L)
                val target = (cur + deltaMs).coerceIn(0L, duration)
                ctrl.transportControls.seekTo(target)
            } else if (deltaMs < 0L) {
                ctrl.transportControls.rewind()
            } else {
                ctrl.transportControls.fastForward()
            }
            scheduleRefresh(120L)
            true
        } catch (_: Throwable) {
            try {
                if (deltaMs < 0L) ctrl.transportControls.rewind() else ctrl.transportControls.fastForward()
                scheduleRefresh(120L)
                true
            } catch (_: Throwable) {
                false
            }
        }
    }

    private fun handleUserCycleMediaSpeed(): Float {
        val ctrl = resolveMediaControllerForCard()?.first ?: return 1f
        val cur = (ctrl.playbackState?.playbackSpeed ?: 1f).let { if (it <= 0.05f) 1f else it }
        val steps = floatArrayOf(1.0f, 1.25f, 1.5f, 2.0f, 0.75f)
        var bestIdx = 0
        var bestDiff = Float.MAX_VALUE
        for (i in steps.indices) {
            val d = kotlin.math.abs(steps[i] - cur)
            if (d < bestDiff) {
                bestDiff = d
                bestIdx = i
            }
        }
        val nextSpeed = steps[(bestIdx + 1) % steps.size]
        return try {
            ctrl.transportControls.setPlaybackSpeed(nextSpeed)
            scheduleRefresh(140L)
            nextSpeed
        } catch (_: Throwable) {
            cur
        }
    }

    private fun handleUserTriggerMediaCustomAction(): Boolean {
        val ctrl = resolveMediaControllerForCard()?.first ?: return false
        val customActions = try {
            ctrl.playbackState?.customActions
        } catch (_: Throwable) {
            null
        }
        val first = customActions?.firstOrNull { !it.action.isNullOrBlank() } ?: return false
        return try {
            ctrl.transportControls.sendCustomAction(first, first.extras)
            scheduleRefresh(160L)
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun resolveActiveAudioOutputName(): String {
        val am = audioManager ?: return "This phone"
        return try {
            val devices = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            val prioritized = listOf(
                AudioDeviceInfo.TYPE_BLE_HEADSET,
                AudioDeviceInfo.TYPE_BLE_SPEAKER,
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                AudioDeviceInfo.TYPE_USB_HEADSET,
                AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_HDMI
            )
            for (targetType in prioritized) {
                val dev = devices.firstOrNull { it.type == targetType }
                if (dev != null) {
                    val name = dev.productName?.toString()?.trim().orEmpty()
                    if (name.isNotBlank() && !name.equals(Build.MODEL, ignoreCase = true)) {
                        return name
                    }
                    return when (targetType) {
                        AudioDeviceInfo.TYPE_BLE_HEADSET,
                        AudioDeviceInfo.TYPE_BLE_SPEAKER,
                        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth audio"
                        AudioDeviceInfo.TYPE_USB_HEADSET,
                        AudioDeviceInfo.TYPE_WIRED_HEADSET,
                        AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Headphones"
                        AudioDeviceInfo.TYPE_HDMI -> "External display"
                        else -> "This phone"
                    }
                }
            }
            "This phone"
        } catch (_: Throwable) {
            "This phone"
        }
    }

    private fun handleUserCycleMediaSession(): Boolean {
        val eligible = trackedMediaControllers.filter { ctrl ->
            try {
                val pkg = ctrl.packageName
                pkg != packageName && !isPackageIgnored(pkg)
            } catch (_: Throwable) {
                false
            }
        }
        if (eligible.size <= 1) return false
        val currentIdx = resolveMediaControllerForCard()?.second ?: 0
        val nextIdx = (currentIdx + 1) % eligible.size
        preferredMediaPackage = try {
            eligible[nextIdx].packageName
        } catch (_: Throwable) {
            null
        }
        scheduleRefresh(0L)
        return true
    }

    private fun handleUserCycleLivePill(next: Boolean): Boolean {
        val pills = activeLivePills
        if (pills.size <= 1) return false
        val currentKey = activeLivePill?.notificationKey
        val curIdx = pills.indexOfFirst { it.notificationKey == currentKey }.let { if (it >= 0) it else 0 }
        val nextIdx = if (next) {
            (curIdx + 1) % pills.size
        } else {
            (curIdx - 1 + pills.size) % pills.size
        }
        val chosen = pills[nextIdx]
        selectedLivePillKey = chosen.notificationKey
        activeLivePill = chosen.copy(stackIndex = nextIdx, stackCount = pills.size)
        if (chosen.isMedia && chosen.packageName.isNotBlank()) {
            preferredMediaPackage = chosen.packageName
        }
        notifyListeners()
        return true
    }

    private fun ensureSoftwareBitmap(src: Bitmap?): Bitmap? {
        if (src == null || src.isRecycled) return null
        if (src.config != Bitmap.Config.HARDWARE) return src
        return try {
            src.copy(Bitmap.Config.ARGB_8888, false)
        } catch (_: Throwable) {
            null
        }
    }

    private fun drawDrawableToSoftwareBitmap(
        drawable: Drawable,
        width: Int,
        height: Int,
        clipPath: Path? = null
    ): Bitmap? {
        if (drawable is BitmapDrawable) {
            val raw = drawable.bitmap
            if (raw != null && !raw.isRecycled && raw.config == Bitmap.Config.HARDWARE) {
                val soft = ensureSoftwareBitmap(raw) ?: return null
                return try {
                    val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    val c = Canvas(out)
                    if (clipPath != null) {
                        c.save()
                        c.clipPath(clipPath)
                    }
                    c.drawBitmap(
                        soft,
                        null,
                        Rect(0, 0, width, height),
                        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                    )
                    if (clipPath != null) c.restore()
                    out
                } finally {
                    if (soft !== raw && !soft.isRecycled) soft.recycle()
                }
            }
        }
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        if (clipPath != null) {
            c.save()
            c.clipPath(clipPath)
        }
        drawable.setBounds(0, 0, width, height)
        drawable.draw(c)
        if (clipPath != null) c.restore()
        return out
    }

    private fun scaleBitmapCapped(src: Bitmap?, maxDim: Int): Bitmap? {
        if (src == null || src.isRecycled) return null
        val soft = ensureSoftwareBitmap(src) ?: return null
        val w = soft.width
        val h = soft.height
        if (w <= 0 || h <= 0) {
            if (soft !== src && !soft.isRecycled) soft.recycle()
            return null
        }
        val maxSide = maxOf(w, h)
        if (maxSide <= maxDim) return soft
        val ratio = maxDim.toFloat() / maxSide.toFloat()
        val dstW = (w * ratio).toInt().coerceAtLeast(1)
        val dstH = (h * ratio).toInt().coerceAtLeast(1)
        return try {
            val scaled = Bitmap.createScaledBitmap(soft, dstW, dstH, true)
            if (soft !== src && scaled !== soft && !soft.isRecycled) {
                soft.recycle()
            }
            scaled
        } catch (_: Throwable) {
            soft
        }
    }

    private fun extractNotificationLargeIconBitmap(sbn: StatusBarNotification?): Bitmap? {
        val notif = sbn?.notification ?: return null
        return try {
            val largeIcon = notif.getLargeIcon() ?: return null
            val targetCtx = try {
                createPackageContext(sbn.packageName, 0)
            } catch (_: Throwable) {
                this
            }
            val drawable = largeIcon.loadDrawable(targetCtx) ?: return null
            drawDrawableToSoftwareBitmap(drawable, 192, 192)
        } catch (_: Throwable) {
            null
        }
    }

    private fun buildActiveMediaSnapshot(sbns: Array<StatusBarNotification>): ActiveMediaSnapshot? {
        val eligible = trackedMediaControllers.filter { ctrl ->
            try {
                val pkg = ctrl.packageName
                pkg != packageName && !isPackageIgnored(pkg)
            } catch (_: Throwable) {
                false
            }
        }
        if (eligible.isEmpty()) return null

        val resolved = resolveMediaControllerForCard() ?: return null
        val ctrl = resolved.first
        val idx = resolved.second
        val pkg = try {
            ctrl.packageName
        } catch (_: Throwable) {
            return null
        } ?: return null

        val matchingSbn = sbns.firstOrNull { it.packageName == pkg }
        val meta = try {
            ctrl.metadata
        } catch (_: Throwable) {
            null
        }
        val state = try {
            ctrl.playbackState
        } catch (_: Throwable) {
            null
        }

        val appName = resolveAppLabel(pkg).ifBlank {
            pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        }
        val appIcon = resolveAppLauncherBitmap(pkg)
        val metaArt = try {
            meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        } catch (_: Throwable) {
            null
        }
        val fallbackArt = if (metaArt == null) extractNotificationLargeIconBitmap(matchingSbn) else null
        val rawArt = metaArt ?: fallbackArt
        val artwork = scaleBitmapCapped(rawArt, 420)
        if (fallbackArt != null && artwork !== fallbackArt && !fallbackArt.isRecycled) {
            fallbackArt.recycle()
        }

        val title = try {
            meta?.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim()
                ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)?.trim()
        } catch (_: Throwable) {
            null
        }?.takeIf { it.isNotBlank() && !isPlaceholderOngoingText(it) }
            ?: matchingSbn?.notification?.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim()
                ?.takeIf { it.isNotBlank() && !isPlaceholderOngoingText(it) }
            ?: appName

        val artist = try {
            meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)?.trim()
                ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)?.trim()
                ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)?.trim()
        } catch (_: Throwable) {
            null
        }?.takeIf { it.isNotBlank() && !isPlaceholderOngoingText(it) }
            ?: matchingSbn?.notification?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()
                ?.takeIf { it.isNotBlank() && !isPlaceholderOngoingText(it) }
            ?: appName

        val durationMs = try {
            meta?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0L) ?: 0L
        } catch (_: Throwable) {
            0L
        }
        val posMs = (state?.position ?: 0L).coerceAtLeast(0L)
        val speed = state?.playbackSpeed ?: 1f
        val updateTime = state?.lastPositionUpdateTime ?: SystemClock.elapsedRealtime()
        val playing = isStateActivelyPlaying(state?.state)
        val actions = state?.actions ?: 0L
        val canSeek = durationMs > 0L && (actions == 0L || (actions and PlaybackState.ACTION_SEEK_TO) != 0L)
        val canSkipPrev = actions == 0L || (actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0L
        val canSkipNext = actions == 0L || (actions and PlaybackState.ACTION_SKIP_TO_NEXT) != 0L

        val artAccent = artwork?.let { extractDominantAccent(it) } ?: 0
        val appAccent = resolveAppAccentColor(pkg, matchingSbn?.notification, appIcon)
        val accentColor = when {
            artAccent != 0 -> artAccent
            appAccent != 0 -> appAccent
            else -> Color.parseColor("#3B82F6")
        }

        val sessionPi = try {
            ctrl.sessionActivity
        } catch (_: Throwable) {
            null
        }

        val canRewindFastForward = (actions and (PlaybackState.ACTION_REWIND or PlaybackState.ACTION_FAST_FORWARD)) != 0L
        val firstCustom = try {
            state?.customActions?.firstOrNull { !it.action.isNullOrBlank() }
        } catch (_: Throwable) {
            null
        }
        val outputName = resolveActiveAudioOutputName()

        return ActiveMediaSnapshot(
            packageName = pkg,
            appName = appName,
            appIcon = appIcon,
            artwork = artwork,
            title = title,
            artist = artist,
            accentColor = accentColor,
            isPlaying = playing,
            positionMs = posMs,
            durationMs = durationMs,
            playbackSpeed = speed,
            positionUpdateTimeElapsedMs = updateTime,
            canSeek = canSeek,
            canSkipPrev = canSkipPrev,
            canSkipNext = canSkipNext,
            contentIntent = sessionPi ?: matchingSbn?.notification?.contentIntent,
            sessionCount = eligible.size,
            activeSessionIndex = idx,
            outputDeviceName = outputName,
            canRewindFastForward = canRewindFastForward,
            hasCustomAction = firstCustom != null,
            customActionLabel = firstCustom?.name?.toString()?.trim().orEmpty(),
            customActionId = firstCustom?.action.orEmpty()
        )
    }

    private fun isPlaceholderOngoingText(text: CharSequence?): Boolean {
        val raw = text?.toString()?.trim().orEmpty()
        if (raw.isBlank()) return true
        val cleaned = raw.lowercase()
        if (cleaned.contains("mediaongoing") ||
            cleaned == "ongoingactivity" ||
            cleaned == "ongoing activity" ||
            cleaned == "google_sports" ||
            cleaned == "googlesports" ||
            cleaned == "samsung_sports" ||
            cleaned == "live_sports" ||
            cleaned == "sports_ongoing" ||
            cleaned == "nowbar_sports" ||
            cleaned == "live_score" ||
            cleaned == "livescore"
        ) {
            return true
        }
        // Reject internal snake_case provider slugs (e.g. "google_sports", "nowbar_card")
        if (!raw.contains(' ') && raw.contains('_') && raw.all { it.isLowerCase() || it.isDigit() || it == '_' }) {
            return true
        }
        // Reject package names, URLs, or raw JSON payloads
        if (!raw.contains(' ') && raw.count { it == '.' } >= 2 && (cleaned.startsWith("com.") || cleaned.startsWith("android.") || cleaned.startsWith("org."))) {
            return true
        }
        if (cleaned.startsWith("http://") || cleaned.startsWith("https://") || cleaned.startsWith("content://")) {
            return true
        }
        if ((raw.startsWith("{") && raw.endsWith("}")) || (raw.startsWith("[") && raw.endsWith("]"))) {
            return true
        }
        return false
    }

    // Samsung One UI 7/8/9 SystemUI posts an internal synthetic "MediaOngoingActivity" stub
    // notification to drive its stock Now Bar media card. Ignore it so the real player
    // (Spotify, YouTube Music, etc.) renders with its own icon, color, and live song title.
    private fun isSyntheticSamsungMediaProxy(sbn: StatusBarNotification): Boolean {
        val pkg = sbn.packageName ?: return false
        if (pkg != "com.android.systemui" && pkg != "com.samsung.android.app.aodservice") {
            return false
        }
        val tag = sbn.tag?.lowercase().orEmpty()
        val key = sbn.key?.lowercase().orEmpty()
        if (tag.contains("mediaongoing") || key.contains("mediaongoing")) return true
        val extras = sbn.notification?.extras ?: return false
        val probe = listOf(
            extras.getCharSequence(Notification.EXTRA_TITLE),
            extras.getCharSequence(Notification.EXTRA_TEXT),
            extras.getCharSequence("android.ongoingActivityNoti.chipExpandedText"),
            extras.getCharSequence("android.ongoingActivityNoti.nowbarPrimaryInfo"),
            extras.getCharSequence("android.ongoingActivityNoti.primaryInfo")
        )
        return probe.any { it?.toString()?.lowercase()?.contains("mediaongoing") == true }
    }

    @Suppress("DEPRECATION")
    private fun hasSamsungNowBarExtras(extras: Bundle?): Boolean {
        if (extras == null) return false
        if ((extras.getInt("android.ongoingActivityNoti.style", 0)) > 0) return true
        val textKeys = listOf(
            "android.ongoingActivityNoti.chipExpandedText",
            "android.ongoingActivityNoti.chipText",
            "android.ongoingActivityNoti.chipPrimaryText",
            "android.ongoingActivityNoti.nowbarPrimaryInfo",
            "android.ongoingActivityNoti.primaryInfo",
            "android.ongoingActivityNoti.nowbarSecondaryInfo",
            "android.ongoingActivityNoti.secondaryInfo"
        )
        for (k in textKeys) {
            if (!extras.getCharSequence(k).isNullOrBlank()) return true
        }
        val rvKeys = listOf(
            "android.ongoingActivityNoti.chipRemoteView",
            "android.ongoingActivityNoti.nowbarRemoteView",
            "android.ongoingActivityNoti.expandedChipView",
            "android.ongoingActivityNoti.chipView",
            "android.ongoingActivityNoti.remoteView",
            "android.ongoingActivityNoti.nowbarExpandedRemoteView"
        )
        for (k in rvKeys) {
            val rv = try {
                extras.getParcelable(k) as? RemoteViews
            } catch (_: Throwable) {
                null
            }
            if (rv != null) return true
        }
        return false
    }

    private fun isKnownSportsPackage(pkg: String): Boolean {
        val p = pkg.lowercase()
        return p.contains("espn") ||
            p.contains("thescore") ||
            p.contains("bleacherreport") ||
            p.contains("sofascore") ||
            p.contains("fotmob") ||
            p.contains("livescore") ||
            p.contains("flashscore") ||
            p.contains("cbssports") ||
            p.contains("yahoosports") ||
            p.contains("nbcsports") ||
            p.contains("foxsports") ||
            p.contains("365scores") ||
            p.contains("onefootball") ||
            p.contains("eurosport") ||
            p.contains("mlbam") ||
            p.contains(".mlb.") ||
            p.contains(".nba.") ||
            p.contains(".nfl.") ||
            p.contains(".nhl.") ||
            p.contains("cricbuzz") ||
            p.contains("espncricinfo") ||
            p.contains("dazn") ||
            p.contains("theathletic") ||
            p.contains("sports")
    }

    private fun hasNonSportsNowBarCue(channel: String, tag: String, combinedLower: String): Boolean {
        val nonSportsWords = listOf(
            "weather", "forecast", "finance", "stock", "flight", "boarding",
            "commute", "traffic", "navigation", "maps", "timer", "stopwatch",
            "alarm", "voice_record", "screen_record", "delivery", "rideshare",
            "uber", "lyft", "doordash", "instacart", "workout", "interpreter",
            "translate", "calendar", "reminder"
        )
        return nonSportsWords.any { w ->
            channel.contains(w) || tag.contains(w) || combinedLower.contains(w)
        }
    }

    private fun looksLikeSportsTextCue(text: String): Boolean {
        val clean = text.trim()
        if (clean.length < 3) return false
        val low = clean.lowercase()
        // Reject obvious non-score clock strings like "12:34 PM"
        if (Regex("^\\d{1,2}:\\d{2}(\\s*(am|pm))?$").matches(low)) return false
        if (Regex("\\b[a-z]{2,14}\\s+\\d{1,3}\\s*[-–—,]\\s*[a-z]{2,14}\\s+\\d{1,3}\\b").containsMatchIn(low)) return true
        if (Regex("\\b[a-z0-9]{2,14}\\s+\\d{1,3}\\s*[-–—]\\s*\\d{1,3}\\s+[a-z0-9]{2,14}\\b").containsMatchIn(low)) return true
        if (Regex("\\b(q[1-4]|1st|2nd|3rd|4th|top\\s+\\d|bot\\s+\\d|halftime|inning|quarter|overtime|live\\s+score|final\\s*/?\\s*ot?)\\b").containsMatchIn(low)) {
            if (Regex("\\d{1,3}\\s*[-–—]\\s*\\d{1,3}").containsMatchIn(low) ||
                Regex("\\b(vs\\.?|@)\\b").containsMatchIn(low)
            ) {
                return true
            }
        }
        return false
    }

    private fun isSportsNotification(sbn: StatusBarNotification, extras: Bundle?): Boolean {
        val pkg = sbn.packageName?.lowercase().orEmpty()
        val notif = sbn.notification
        val channel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notif?.channelId?.lowercase().orEmpty()
        } else {
            ""
        }
        val tag = sbn.tag?.lowercase().orEmpty()
        val key = sbn.key?.lowercase().orEmpty()

        val probeTitle = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val probeText = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val probeSub = extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
        val probePrimary = extras?.getCharSequence("android.ongoingActivityNoti.nowbarPrimaryInfo")?.toString()
            ?: extras?.getCharSequence("android.ongoingActivityNoti.primaryInfo")?.toString().orEmpty()
        val probeSecondary = extras?.getCharSequence("android.ongoingActivityNoti.nowbarSecondaryInfo")?.toString()
            ?: extras?.getCharSequence("android.ongoingActivityNoti.secondaryInfo")?.toString().orEmpty()
        val probeChip = extras?.getCharSequence("android.ongoingActivityNoti.chipExpandedText")?.toString()
            ?: extras?.getCharSequence("android.ongoingActivityNoti.chipText")?.toString().orEmpty()
        val combinedProbe = "$probeTitle $probeText $probeSub $probePrimary $probeSecondary $probeChip"
        val combinedLower = combinedProbe.lowercase()

        if (isKnownSportsPackage(pkg)) return true
        if (channel.contains("sport") || channel.contains("score") || channel.contains("live_game") || channel.contains("match")) {
            return true
        }
        if (tag.contains("sport") || key.contains("sport") || tag.contains("score") || key.contains("score") ||
            tag.contains("pinned_game") || tag.contains("live_game")
        ) {
            return true
        }
        if (extras != null) {
            for (k in extras.keySet()) {
                val lk = k.lowercase()
                if (lk.contains("sport") || lk.contains("score")) return true
                val v = try {
                    @Suppress("DEPRECATION")
                    extras.get(k)
                } catch (_: Throwable) {
                    null
                }
                val vs = (v as? CharSequence)?.toString()?.lowercase().orEmpty()
                if (vs.contains("google_sports") ||
                    vs.contains("samsung_sports") ||
                    vs.contains("live_sports") ||
                    vs.contains("nowbar_sports") ||
                    vs.contains("sports_ongoing") ||
                    vs.contains("sports from google")
                ) {
                    return true
                }
            }
        }
        if (looksLikeSportsTextCue(combinedProbe) && !hasNonSportsNowBarCue(channel, tag, combinedLower)) {
            return true
        }
        val isGoogleOrSamsungHost = pkg == "com.google.android.googlequicksearchbox" ||
            pkg == "com.samsung.android.smartsuggestions" ||
            pkg == "com.google.android.as" ||
            pkg == "com.samsung.android.app.aodservice"
        if (isGoogleOrSamsungHost &&
            hasSamsungNowBarExtras(extras) &&
            !hasNonSportsNowBarCue(channel, tag, combinedLower)
        ) {
            return true
        }
        return false
    }

    private fun isLikelySportsNewsAlert(sbn: StatusBarNotification, extras: Bundle?): Boolean {
        val notif = sbn.notification ?: return false
        val isOngoing = (notif.flags and Notification.FLAG_ONGOING_EVENT) != 0 ||
            (notif.flags and Notification.FLAG_FOREGROUND_SERVICE) != 0 ||
            (notif.flags and Notification.FLAG_NO_CLEAR) != 0
        if (isOngoing || hasSamsungNowBarExtras(extras) || notif.contentView != null || notif.bigContentView != null) {
            return false
        }
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val combined = "$title $text"
        if (looksLikeSportsTextCue(combined)) return false
        val low = combined.lowercase()
        val newsCues = listOf(
            "breaking", "watch now", "read more", "highlights", "podcast", "article",
            "signs ", "signed ", "traded ", "trade ", "injury", "rumor", "draft",
            "preview", "recap", "interview", "subscribe", "newsletter"
        )
        return newsCues.any { low.contains(it) }
    }

    private fun readChronometerStartedFlag(chrono: Chronometer): Boolean? {
        return try {
            val f = Chronometer::class.java.getDeclaredField("mStarted")
            f.isAccessible = true
            f.getBoolean(chrono)
        } catch (_: Throwable) {
            null
        }
    }

    private fun convertRawChronoBaseToWallMs(rawBase: Long, explicitCountDown: Boolean): Pair<Long, Boolean>? {
        if (rawBase <= 0L) return null
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        val maxWindowMs = 48L * 3600L * 1000L
        return if (rawBase > 1_500_000_000_000L) {
            val diff = rawBase - nowWall
            if (kotlin.math.abs(diff) > maxWindowMs) return null
            rawBase to (explicitCountDown || diff > 1500L)
        } else {
            val diff = rawBase - nowElapsed
            if (kotlin.math.abs(diff) > maxWindowMs) return null
            (nowWall + diff) to (explicitCountDown || diff > 1500L)
        }
    }

    private fun renderCandidateLogoDrawable(drawable: Drawable?): Bitmap? {
        if (drawable == null) return null
        return try {
            val intrinsicW = drawable.intrinsicWidth
            val intrinsicH = drawable.intrinsicHeight
            if (intrinsicW in 1..11 && intrinsicH in 1..11) return null
            if (drawable is BitmapDrawable) {
                val src = drawable.bitmap
                if (src != null && !src.isRecycled && src.width >= 14 && src.height >= 14) {
                    val aspect = maxOf(src.width.toFloat() / src.height.toFloat(), src.height.toFloat() / src.width.toFloat())
                    if (aspect > 2.4f) return null
                    return scaleBitmapCapped(src, 96)
                }
            }
            if (intrinsicW > 0 && intrinsicH > 0) {
                val aspect = maxOf(intrinsicW.toFloat() / intrinsicH.toFloat(), intrinsicH.toFloat() / intrinsicW.toFloat())
                if (aspect > 2.4f) return null
            }
            val size = 96
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            drawable.setBounds(0, 0, size, size)
            drawable.draw(c)
            // Verify bitmap has meaningful non-transparent content and isn't a flat solid block
            var opaquePixels = 0
            var firstOpaqueColor = 0
            var distinctColorSamples = 0
            val step = 8
            var y = 4
            while (y < size) {
                var x = 4
                while (x < size) {
                    val px = bmp.getPixel(x, y)
                    if (Color.alpha(px) > 40) {
                        opaquePixels++
                        val rgb = px and 0x00FFFFFF
                        if (firstOpaqueColor == 0) {
                            firstOpaqueColor = rgb
                        } else if (rgb != firstOpaqueColor) {
                            distinctColorSamples++
                        }
                    }
                    x += step
                }
                y += step
            }
            if (opaquePixels < 6) {
                bmp.recycle()
                return null
            }
            // Skip tiny pure-white or pure-gray monochrome icons when better team badges exist
            if (distinctColorSamples == 0) {
                val r = Color.red(firstOpaqueColor)
                val g = Color.green(firstOpaqueColor)
                val b = Color.blue(firstOpaqueColor)
                val chroma = maxOf(r, g, b) - minOf(r, g, b)
                if (chroma < 18) {
                    bmp.recycle()
                    return null
                }
            }
            bmp
        } catch (_: Throwable) {
            null
        }
    }

    private fun extractRemoteViewsActionsViaReflection(
        pkgCtx: Context,
        rv: RemoteViews,
        extractImages: Boolean,
        outTexts: MutableList<String>,
        outDescriptions: MutableList<String>,
        outImages: MutableList<Bitmap>,
        depth: Int = 0
    ) {
        if (depth > 2) return
        try {
            fun getFieldAny(obj: Any, fieldName: String): Any? {
                var cls: Class<*>? = obj.javaClass
                while (cls != null) {
                    try {
                        val f = cls.getDeclaredField(fieldName)
                        f.isAccessible = true
                        return f.get(obj)
                    } catch (_: NoSuchFieldException) {
                        cls = cls.superclass
                    } catch (_: Throwable) {
                        return null
                    }
                }
                return null
            }

            // Unwrap Android 12+ sized RemoteViews and landscape/portrait wrappers
            val nestedKeys = listOf("mPortrait", "mLandscape")
            for (nk in nestedKeys) {
                val nested = getFieldAny(rv, nk) as? RemoteViews
                if (nested != null && nested !== rv) {
                    extractRemoteViewsActionsViaReflection(pkgCtx, nested, extractImages, outTexts, outDescriptions, outImages, depth + 1)
                }
            }
            val sized = getFieldAny(rv, "mSizedRemoteViewses")
            if (sized is List<*>) {
                for (item in sized) {
                    if (item is RemoteViews && item !== rv) {
                        extractRemoteViewsActionsViaReflection(pkgCtx, item, extractImages, outTexts, outDescriptions, outImages, depth + 1)
                        if (outTexts.size >= 16) break
                    }
                }
            } else if (sized is Map<*, *>) {
                for (item in sized.values) {
                    if (item is RemoteViews && item !== rv) {
                        extractRemoteViewsActionsViaReflection(pkgCtx, item, extractImages, outTexts, outDescriptions, outImages, depth + 1)
                        if (outTexts.size >= 16) break
                    }
                }
            }

            val actions = getFieldAny(rv, "mActions") as? List<*> ?: return
            for (action in actions) {
                if (action == null) continue
                val methodName = (getFieldAny(action, "methodName") as? String)?.lowercase().orEmpty()
                val value = getFieldAny(action, "value")
                    ?: getFieldAny(action, "bitmap")
                    ?: getFieldAny(action, "mIcon")
                    ?: getFieldAny(action, "icon")
                when {
                    methodName == "settext" && value is CharSequence -> {
                        val clean = value.toString().trim()
                        if (clean.isNotBlank() && !isPlaceholderOngoingText(clean)) {
                            outTexts.add(clean)
                        }
                    }
                    methodName == "setcontentdescription" && value is CharSequence -> {
                        val clean = value.toString().trim()
                        if (clean.length in 3..220 && !isPlaceholderOngoingText(clean)) {
                            outDescriptions.add(clean)
                        }
                    }
                    extractImages && outImages.size < 4 && (methodName == "setimagebitmap" || value is Bitmap) -> {
                        val bmp = value as? Bitmap
                        if (bmp != null && !bmp.isRecycled && bmp.width >= 14 && bmp.height >= 14) {
                            scaleBitmapCapped(bmp, 96)?.let { outImages.add(it) }
                        }
                    }
                    extractImages && outImages.size < 4 && (methodName == "setimageicon" || value is Icon) -> {
                        val icon = value as? Icon
                        val drawable = try {
                            icon?.loadDrawable(pkgCtx)
                        } catch (_: Throwable) {
                            null
                        }
                        renderCandidateLogoDrawable(drawable)?.let { outImages.add(it) }
                    }
                    extractImages && outImages.size < 4 && methodName == "setimageresource" && value is Int && value != 0 -> {
                        val drawable = try {
                            pkgCtx.getDrawable(value)
                        } catch (_: Throwable) {
                            null
                        }
                        renderCandidateLogoDrawable(drawable)?.let { outImages.add(it) }
                    }
                    value is RemoteViews && value !== rv -> {
                        extractRemoteViewsActionsViaReflection(pkgCtx, value, extractImages, outTexts, outDescriptions, outImages, depth + 1)
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun extractLiveInfoFromSingleRemoteViews(
        pkg: String,
        rv: RemoteViews?,
        extractImages: Boolean = false
    ): RemoteViewsLiveInfo {
        if (rv == null) return RemoteViewsLiveInfo(null, emptyList())
        return try {
            val pkgCtx = try {
                createPackageContext(pkg, Context.CONTEXT_IGNORE_SECURITY)
            } catch (_: Throwable) {
                try {
                    createPackageContext(pkg, 0)
                } catch (_: Throwable) {
                    this
                }
            }
            val candidateContexts = listOf(
                ContextThemeWrapper(pkgCtx, android.R.style.Theme_DeviceDefault_DayNight),
                pkgCtx,
                ContextThemeWrapper(this, android.R.style.Theme_DeviceDefault_DayNight)
            )
            var inflated: View? = null
            for (ctx in candidateContexts) {
                inflated = try {
                    val parent = FrameLayout(ctx)
                    rv.apply(ctx, parent)
                } catch (_: Throwable) {
                    null
                }
                if (inflated != null) break
            }

            val collected = mutableListOf<String>()
            val descriptions = mutableListOf<String>()
            val images = mutableListOf<Bitmap>()
            var bestChrono: RemoteViewsChronoInfo? = null

            fun scoreChrono(info: RemoteViewsChronoInfo): Int = when (info.started) {
                true -> 3
                null -> 2
                false -> 1
            }

            if (inflated != null) {
                fun traverse(view: View) {
                    if (view.visibility != View.VISIBLE) return
                    val cd = view.contentDescription?.toString()?.trim().orEmpty()
                    if (cd.length in 3..220 && !isPlaceholderOngoingText(cd) && !descriptions.contains(cd)) {
                        descriptions.add(cd)
                    }
                    if (view is Chronometer) {
                        val rawBase = try {
                            view.base
                        } catch (_: Throwable) {
                            0L
                        }
                        val rawCountDown = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                            try {
                                view.isCountDown
                            } catch (_: Throwable) {
                                false
                            }
                        } else {
                            false
                        }
                        val started = readChronometerStartedFlag(view)
                        val rendered = view.text?.toString()?.trim().orEmpty()
                        // Always stop detached Chronometer immediately so no internal Handler tick can leak.
                        try {
                            view.stop()
                        } catch (_: Throwable) {
                        }
                        if (rendered.isNotBlank() && !isPlaceholderOngoingText(rendered)) {
                            collected.add(rendered)
                        }
                        val converted = convertRawChronoBaseToWallMs(rawBase, rawCountDown)
                        if (converted != null) {
                            val info = RemoteViewsChronoInfo(
                                wallBaseMs = converted.first,
                                isCountDown = converted.second,
                                started = started,
                                renderedText = rendered
                            )
                            if (bestChrono == null || scoreChrono(info) > scoreChrono(bestChrono!!)) {
                                bestChrono = info
                            }
                        }
                    } else if (view is TextView) {
                        val t = view.text?.toString()?.trim().orEmpty()
                        if (t.isNotBlank() && !isPlaceholderOngoingText(t)) {
                            collected.add(t)
                        }
                    } else if (extractImages && view is ImageView && images.size < 4) {
                        renderCandidateLogoDrawable(view.drawable)?.let { images.add(it) }
                    }
                    if (view is ViewGroup) {
                        for (i in 0 until view.childCount) {
                            traverse(view.getChildAt(i))
                        }
                    }
                }
                traverse(inflated)
            }

            if (collected.isEmpty() || (extractImages && images.isEmpty())) {
                val reflTexts = mutableListOf<String>()
                val reflDescs = mutableListOf<String>()
                val reflImages = mutableListOf<Bitmap>()
                extractRemoteViewsActionsViaReflection(
                    pkgCtx = pkgCtx,
                    rv = rv,
                    extractImages = extractImages && images.isEmpty(),
                    outTexts = reflTexts,
                    outDescriptions = reflDescs,
                    outImages = reflImages
                )
                if (collected.isEmpty()) collected.addAll(reflTexts)
                for (d in reflDescs) {
                    if (!descriptions.contains(d)) descriptions.add(d)
                }
                if (images.isEmpty()) images.addAll(reflImages)
            }

            RemoteViewsLiveInfo(
                chrono = bestChrono,
                texts = collected,
                perViewTexts = if (collected.isNotEmpty()) listOf(collected) else emptyList(),
                contentDescriptions = descriptions,
                images = images
            )
        } catch (_: Throwable) {
            RemoteViewsLiveInfo(null, emptyList())
        }
    }

    @Suppress("DEPRECATION")
    private fun extractNotificationRemoteViewsLiveInfo(
        sbn: StatusBarNotification,
        allowRecoveredBuilder: Boolean = false,
        extractImages: Boolean = false
    ): RemoteViewsLiveInfo {
        val pkg = sbn.packageName ?: return RemoteViewsLiveInfo(null, emptyList())
        val notif = sbn.notification ?: return RemoteViewsLiveInfo(null, emptyList())
        val extras = notif.extras
        val views = mutableListOf<RemoteViews>()

        fun addRv(rv: RemoteViews?) {
            if (rv != null && views.none { it === rv }) {
                views.add(rv)
            }
        }

        if (extras != null) {
            // Prefer expanded Now Bar / chip views first so sports cards & full scores come through cleanly
            val preferredRvKeys = listOf(
                "android.ongoingActivityNoti.nowbarExpandedRemoteView",
                "android.ongoingActivityNoti.nowbarRemoteView",
                "android.ongoingActivityNoti.expandedChipView",
                "android.ongoingActivityNoti.chipRemoteView",
                "android.ongoingActivityNoti.chipView",
                "android.ongoingActivityNoti.remoteView"
            )
            for (k in preferredRvKeys) {
                val rv = try {
                    extras.getParcelable(k) as? RemoteViews
                } catch (_: Throwable) {
                    null
                }
                addRv(rv)
            }
            for (k in extras.keySet()) {
                if (preferredRvKeys.contains(k)) continue
                val v = try {
                    extras.get(k)
                } catch (_: Throwable) {
                    null
                }
                when (v) {
                    is RemoteViews -> addRv(v)
                    is Bundle -> {
                        for (subKey in v.keySet()) {
                            val subVal = try {
                                v.get(subKey)
                            } catch (_: Throwable) {
                                null
                            }
                            if (subVal is RemoteViews) addRv(subVal)
                        }
                    }
                }
            }
        }
        addRv(notif.bigContentView)
        addRv(notif.contentView)
        addRv(notif.headsUpContentView)

        if (allowRecoveredBuilder && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                val pkgCtx = try {
                    createPackageContext(pkg, Context.CONTEXT_IGNORE_SECURITY)
                } catch (_: Throwable) {
                    this
                }
                val builder = Notification.Builder.recoverBuilder(pkgCtx, notif)
                addRv(builder.createBigContentView())
                addRv(builder.createContentView())
            } catch (_: Throwable) {
            }
        }

        val outTexts = mutableListOf<String>()
        val perViewTexts = mutableListOf<List<String>>()
        val outDescs = LinkedHashSet<String>()
        val outImages = mutableListOf<Bitmap>()
        var bestChrono: RemoteViewsChronoInfo? = null
        fun scoreChrono(info: RemoteViewsChronoInfo): Int = when (info.started) {
            true -> 3
            null -> 2
            false -> 1
        }
        for (rv in views) {
            val needImgs = extractImages && outImages.size < 2
            val info = extractLiveInfoFromSingleRemoteViews(pkg, rv, extractImages = needImgs)
            val c = info.chrono
            if (c != null && (bestChrono == null || scoreChrono(c) > scoreChrono(bestChrono!!))) {
                bestChrono = c
            }
            if (info.texts.isNotEmpty()) {
                perViewTexts.add(info.texts)
                for (t in info.texts) {
                    outTexts.add(t)
                }
            }
            outDescs.addAll(info.contentDescriptions)
            if (needImgs && info.images.isNotEmpty()) {
                if (info.images.size >= 2 && outImages.isEmpty()) {
                    outImages.addAll(info.images.take(2))
                } else {
                    for (img in info.images) {
                        if (outImages.size < 2) outImages.add(img)
                    }
                }
            }
            if (!extractImages && bestChrono?.started == true && outTexts.size >= 8) break
        }
        return RemoteViewsLiveInfo(
            chrono = bestChrono,
            texts = outTexts,
            perViewTexts = perViewTexts,
            contentDescriptions = outDescs.toList(),
            images = outImages
        )
    }

    private fun hasExplicitRunningTimerAction(notif: Notification): Boolean {
        val actionTitles = notif.actions
            ?.mapNotNull { it?.title?.toString()?.trim()?.lowercase() }
            ?.filter { it.isNotBlank() }
            .orEmpty()
        return actionTitles.any {
            it == "pause" || it.contains("pause") || it == "lap" || it.contains("lap")
        }
    }

    private fun isPausedTimerOrStopwatchNotification(
        notif: Notification,
        extras: Bundle?,
        rvTexts: List<String>
    ): Boolean {
        val actionTitles = notif.actions
            ?.mapNotNull { it?.title?.toString()?.trim()?.lowercase() }
            ?.filter { it.isNotBlank() }
            .orEmpty()
        val hasPauseCue = actionTitles.any {
            it == "pause" || it.contains("pause") || it == "lap" || it.contains("lap")
        }
        val hasResumeCue = actionTitles.any {
            it == "resume" || it.contains("resume") || it == "continue" || it.contains("continue") ||
                it == "start"
        }
        if (hasResumeCue && !hasPauseCue) return true

        val textProbes = mutableListOf<String>()
        if (extras != null) {
            listOf(
                Notification.EXTRA_TITLE,
                Notification.EXTRA_TEXT,
                Notification.EXTRA_SUB_TEXT,
                "android.ongoingActivityNoti.nowbarPrimaryInfo",
                "android.ongoingActivityNoti.nowbarSecondaryInfo",
                "android.ongoingActivityNoti.primaryInfo",
                "android.ongoingActivityNoti.secondaryInfo",
                "android.ongoingActivityNoti.chipExpandedText"
            ).forEach { key ->
                extras.getCharSequence(key)?.toString()?.trim()?.takeIf { it.isNotBlank() }?.let {
                    textProbes.add(it.lowercase())
                }
            }
        }
        rvTexts.forEach { textProbes.add(it.lowercase()) }
        return textProbes.any { it.contains("paused") }
    }

    @Suppress("DEPRECATION")
    private fun extractExtrasChronoFallback(
        sbn: StatusBarNotification,
        notif: Notification,
        extras: Bundle?,
        isTimerCategory: Boolean,
        isPaused: Boolean
    ): Pair<Long, Boolean>? {
        if (isPaused) return null
        val explicitCountDown = extras?.getBoolean("android.chronometerCountDown", false) == true
        if (extras != null) {
            fun scanBundle(bundle: Bundle, depth: Int): Pair<Long, Boolean>? {
                for (k in bundle.keySet()) {
                    val lk = k.lowercase()
                    val v = try {
                        bundle.get(k)
                    } catch (_: Throwable) {
                        null
                    }
                    if (v is Bundle && depth == 0) {
                        scanBundle(v, 1)?.let { return it }
                        continue
                    }
                    val rawLong = when (v) {
                        is Long -> v
                        is Int -> v.toLong()
                        else -> null
                    } ?: continue
                    if (lk.contains("posttime") || lk.contains("updatetime") || lk.contains("createtime") || lk == "timestamp") {
                        continue
                    }
                    val isTimeKey = lk.contains("chrono") ||
                        lk.contains("basetime") ||
                        lk.contains("chronometerbase") ||
                        lk.contains("targettime") ||
                        lk.contains("endtime") ||
                        lk.contains("finishtime") ||
                        lk.contains("expiretime")
                    if (!isTimeKey) continue
                    val countDownHint = explicitCountDown ||
                        lk.contains("target") ||
                        lk.contains("end") ||
                        lk.contains("finish") ||
                        lk.contains("expire") ||
                        lk.contains("countdown")
                    convertRawChronoBaseToWallMs(rawLong, countDownHint)?.let { return it }
                }
                return null
            }
            scanBundle(extras, 0)?.let { return it }
        }

        if (isTimerCategory && notif.`when` > 0L) {
            val nowWall = System.currentTimeMillis()
            val titleLower = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.lowercase().orEmpty()
            val primaryLower = extras?.getCharSequence("android.ongoingActivityNoti.nowbarPrimaryInfo")
                ?.toString()?.lowercase().orEmpty()
            val keyLower = sbn.key?.lowercase().orEmpty()
            val isCountdownLike = explicitCountDown ||
                titleLower.contains("timer") ||
                primaryLower.contains("timer") ||
                keyLower.contains("timer")
            if (isCountdownLike &&
                notif.`when` > nowWall + 1500L &&
                notif.`when` <= nowWall + 48L * 3600L * 1000L
            ) {
                return notif.`when` to true
            }
        }
        return null
    }

    private fun extractBestTimerDurationLabel(
        extras: Bundle?,
        rvTexts: List<String>
    ): String? {
        val fragments = LinkedHashSet<String>()
        rvTexts.forEach { if (!isPlaceholderOngoingText(it)) fragments.add(it.trim()) }
        if (extras != null) {
            val orderedKeys = listOf(
                "android.shortCriticalText",
                "android.ongoingActivityNoti.chipExpandedText",
                "android.ongoingActivityNoti.chipText",
                "android.ongoingActivityNoti.chipPrimaryText",
                "android.ongoingActivityNoti.nowbarSecondaryInfo",
                "android.ongoingActivityNoti.secondaryInfo",
                Notification.EXTRA_TEXT,
                Notification.EXTRA_SUB_TEXT,
                Notification.EXTRA_BIG_TEXT,
                Notification.EXTRA_INFO_TEXT,
                "android.ongoingActivityNoti.nowbarPrimaryInfo",
                "android.ongoingActivityNoti.primaryInfo",
                Notification.EXTRA_TITLE
            )
            for (k in orderedKeys) {
                val cs = extras.getCharSequence(k)
                if (!isPlaceholderOngoingText(cs)) {
                    fragments.add(cs.toString().trim())
                }
            }
            extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.forEach { line ->
                if (!isPlaceholderOngoingText(line)) {
                    fragments.add(line.toString().trim())
                }
            }
        }
        val durationRegex = Regex("\\b\\d{1,2}:\\d{2}(?::\\d{2})?(?:\\.\\d{1,2})?\\b")
        val amPmTimeRegex = Regex("\\b\\d{1,2}:\\d{2}\\s*(AM|PM|am|pm)\\b")
        for (frag in fragments) {
            if (amPmTimeRegex.containsMatchIn(frag)) continue
            val m = durationRegex.find(frag)
            if (m != null) {
                return m.value
            }
        }
        return null
    }

    private fun compactTeamAbbrev(raw: String): String {
        val clean = raw.trim()
            .replace(Regex("^#\\d+\\s+"), "")
            .replace(Regex("^\\(\\d+\\)\\s+"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (clean.isBlank()) return ""
        val low = clean.lowercase()
        val knownOverrides = mapOf(
            "76ers" to "PHI",
            "philadelphia 76ers" to "PHI",
            "49ers" to "SF",
            "san francisco 49ers" to "SF",
            "red sox" to "BOS",
            "boston red sox" to "BOS",
            "white sox" to "CWS",
            "chicago white sox" to "CWS",
            "blue jays" to "TOR",
            "toronto blue jays" to "TOR",
            "maple leafs" to "TOR",
            "golden knights" to "VGK",
            "blue jackets" to "CBJ",
            "red wings" to "DET",
            "trail blazers" to "POR",
            "man city" to "MCI",
            "manchester city" to "MCI",
            "man utd" to "MUN",
            "man united" to "MUN",
            "manchester united" to "MUN",
            "real madrid" to "RMA",
            "atletico madrid" to "ATM",
            "inter milan" to "INT",
            "ac milan" to "ACM",
            "bayern munich" to "BAY",
            "paris saint-germain" to "PSG",
            "la clippers" to "LAC",
            "la lakers" to "LAL",
            "la dodgers" to "LAD",
            "la rams" to "LAR",
            "la chargers" to "LAC",
            "ny yankees" to "NYY",
            "ny mets" to "NYM",
            "ny knicks" to "NYK",
            "ny nets" to "BKN",
            "ny giants" to "NYG",
            "ny jets" to "NYJ",
            "ny rangers" to "NYR",
            "ny islanders" to "NYI",
            "okc thunder" to "OKC"
        )
        knownOverrides[low]?.let { return it }
        if (clean.length <= 4 && clean.none { it == ' ' }) return clean.uppercase()
        val words = clean.split(' ').filter { it.isNotBlank() }
        if (words.size >= 3) {
            return words.take(3).joinToString("") { it.first().uppercase() }
        }
        if (words.size == 2) {
            val first = words[0]
            val second = words[1]
            if (first.length <= 3 && first.all { it.isUpperCase() }) return first
            return (first.take(2) + second.take(1)).uppercase()
        }
        return clean.take(3).uppercase()
    }

    private fun extractLeagueToken(token: String): String? {
        val clean = token.trim().replace(Regex("\\s+"), " ")
        val up = clean.uppercase()
        val knownLeagues = mapOf(
            "NBA" to "NBA",
            "NFL" to "NFL",
            "MLB" to "MLB",
            "NHL" to "NHL",
            "MLS" to "MLS",
            "WNBA" to "WNBA",
            "NCAA" to "NCAA",
            "NCAAF" to "NCAAF",
            "NCAAB" to "NCAAB",
            "CFB" to "CFB",
            "CBB" to "CBB",
            "EPL" to "Premier League",
            "PREMIER LEAGUE" to "Premier League",
            "ENGLISH PREMIER LEAGUE" to "Premier League",
            "LA LIGA" to "La Liga",
            "LALIGA" to "La Liga",
            "SERIE A" to "Serie A",
            "BUNDESLIGA" to "Bundesliga",
            "LIGUE 1" to "Ligue 1",
            "UCL" to "Champions League",
            "CHAMPIONS LEAGUE" to "Champions League",
            "UEFA CHAMPIONS LEAGUE" to "Champions League",
            "EUROPA LEAGUE" to "Europa League",
            "UEFA EUROPA LEAGUE" to "Europa League",
            "FA CUP" to "FA Cup",
            "WORLD CUP" to "World Cup",
            "UFC" to "UFC",
            "WWE" to "WWE",
            "F1" to "F1",
            "FORMULA 1" to "Formula 1",
            "NASCAR" to "NASCAR",
            "PGA" to "PGA Tour",
            "PGA TOUR" to "PGA Tour",
            "ATP" to "ATP",
            "WTA" to "WTA",
            "IPL" to "IPL",
            "CRICKET" to "Cricket",
            "NWSL" to "NWSL",
            "XFL" to "XFL",
            "UFL" to "UFL"
        )
        return knownLeagues[up]
    }

    private fun isLikelySportsStatusToken(token: String): Boolean {
        val clean = token.trim().replace(Regex("\\s+"), " ")
        val up = clean.uppercase()
        if (up.isBlank()) return true
        if (extractLeagueToken(clean) != null) return true
        val statusWords = setOf(
            "LIVE", "FINAL", "FINAL/OT", "FINAL/SO", "F/OT", "FT", "AET", "HT", "HALF", "HALFTIME",
            "OT", "2OT", "3OT", "SO", "PEN", "PENS", "END", "DELAYED", "POSTPONED", "CANCELED",
            "CANCELLED", "SUSPENDED", "SCHEDULED", "UPCOMING", "PREGAME", "TODAY", "TOMORROW",
            "TONIGHT", "YESTERDAY", "GOOGLE", "GOOGLE SPORTS", "SPORTS FROM GOOGLE", "SPORTS",
            "ESPN", "YAHOO SPORTS", "CBS SPORTS", "THE SCORE", "THESCORE", "SOFASCORE",
            "FLASHSCORE", "FOTMOB", "LIVESCORE", "VS", "VS.", "V", "AT", "@", "TOP", "BOT",
            "BOTTOM", "MID", "MIDDLE", "INNING", "QUARTER", "PERIOD", "SET", "ROUND",
            "Q1", "Q2", "Q3", "Q4", "1Q", "2Q", "3Q", "4Q",
            "1ST", "2ND", "3RD", "4TH", "5TH", "6TH", "7TH", "8TH", "9TH",
            "1H", "2H", "P1", "P2", "P3", "1P", "2P", "3P",
            "WATCH", "WATCH LIVE", "BOX SCORE", "STATS", "SUMMARY", "PLAY-BY-PLAY", "GAMECAST",
            "HIGHLIGHTS", "PINNED", "PINNED SCORE", "LIVE SCORE", "SCORES", "SCORE", "GAME",
            "MATCH", "UPDATED", "JUST NOW", "NOW", "TAP TO OPEN", "TAP TO VIEW", "OPEN", "CLOSE",
            "UNPIN", "MUTE", "DISMISS", "FOLLOWING", "FOLLOW", "WIN", "LOSS", "TIE", "DRAW"
        )
        if (statusWords.contains(up)) return true
        if (up.contains(':') || up.endsWith("'") || up.endsWith("MIN") || up.endsWith("PM") || up.endsWith("AM") ||
            up.endsWith("%") || up.contains("QTR") || up.contains("QUARTER") || up.contains("INNING") ||
            up.contains("PERIOD") || up.contains("HALF") || up.contains("FINAL") || up.contains("OVERTIME") ||
            up.startsWith("TOP ") || up.startsWith("BOT ") || up.startsWith("MID ") || up.startsWith("END ")
        ) {
            return true
        }
        if (Regex("^(Q[1-4]|[1-4]Q|[1-9](ST|ND|RD|TH)|[12]H|P[1-3]|\\d{1,3}(\\+\\d{1,2})?')$").matches(up)) {
            return true
        }
        if (Regex("^(MON|TUE|WED|THU|FRI|SAT|SUN|JAN|FEB|MAR|APR|MAY|JUN|JUL|AUG|SEP|OCT|NOV|DEC)\\b.*").matches(up)) {
            return true
        }
        return false
    }

    private fun isSportsGameStatusDisplayToken(token: String): Boolean {
        val clean = token.trim().replace(Regex("\\s+"), " ")
        if (clean.length !in 2..36) return false
        val up = clean.uppercase()
        if (up in setOf("GOOGLE", "SPORTS", "ESPN", "VS", "VS.", "V", "@", "AT", "OPEN", "UNPIN", "CLOSE", "PINNED", "WATCH", "BOX SCORE", "STATS", "SUMMARY", "GAMECAST")) {
            return false
        }
        if (extractLeagueToken(clean) != null) return false
        if (up in setOf("LIVE", "FINAL", "FINAL/OT", "FINAL/SO", "F/OT", "FT", "AET", "HT", "HALF", "HALFTIME", "OT", "2OT", "3OT", "SO", "DELAYED", "POSTPONED")) {
            return true
        }
        if (Regex("^(Q[1-4]|[1-4]Q|P[1-3]|[12]H|[1-9](ST|ND|RD|TH))(\\s*[-·•,]?\\s*.*)?$").matches(up)) return true
        if (Regex("^(TOP|BOT|BOTTOM|MID|END)\\s+\\d{1,2}(ST|ND|RD|TH)?(\\s*.*)?$").matches(up)) return true
        if (Regex("^\\d{1,3}(\\+\\d{1,2})?'$").matches(up)) return true
        if (Regex(".*\\b\\d{1,2}:\\d{2}(\\s*(AM|PM|ET|PT|CT|MT|EST|PST|CST|MST|UTC|GMT))?\\b.*").matches(up)) return true
        if (up.contains("QTR") || up.contains("QUARTER") || up.contains("INNING") || up.contains("PERIOD") ||
            up.contains("HALFTIME") || up.contains("FINAL") || up.contains("OVERTIME") ||
            up.startsWith("TODAY") || up.startsWith("TOMORROW") || up.startsWith("TONIGHT")
        ) {
            return true
        }
        return false
    }

    private fun isPureScoreNumber(token: String): Boolean {
        val t = token.trim()
        if (t.isEmpty() || t.length > 3) return false
        if (!t.all { it.isDigit() }) return false
        val num = t.toIntOrNull() ?: return false
        return num in 0..250
    }

    private fun isLikelyTeamToken(token: String): Boolean {
        val t = token.trim()
            .replace(Regex("^#\\d+\\s+"), "")
            .replace(Regex("^\\(\\d+\\)\\s+"), "")
            .trim()
        if (t.length < 2 || t.length > 26) return false
        if (isLikelySportsStatusToken(t)) return false
        if (t.contains(':') || t.contains('%') || t.contains('/')) return false
        val digits = t.count { it.isDigit() }
        val letters = t.count { it.isLetter() }
        if (letters < 2) return false
        // Allow numeric franchise names like "76ers" / "49ers", reject record strings like "24-12"
        if (digits > 0) {
            val low = t.lowercase()
            if (!low.contains("76ers") && !low.contains("49ers")) return false
        }
        return true
    }

    private fun cleanTeamDisplayName(raw: String): String =
        raw.trim()
            .replace(Regex("^#\\d+\\s+"), "")
            .replace(Regex("^\\(\\d+\\)\\s+"), "")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun extractStructuredSportsScore(
        sbn: StatusBarNotification,
        extras: Bundle?,
        rvInfo: RemoteViewsLiveInfo?
    ): LiveSportsScore? {
        val orderedFragments = mutableListOf<String>()
        fun addFrag(cs: CharSequence?) {
            val clean = cs?.toString()?.trim().orEmpty()
            if (clean.isNotBlank() && !isPlaceholderOngoingText(clean)) {
                orderedFragments.add(clean)
            }
        }

        if (extras != null) {
            val orderedKeys = listOf(
                "android.shortCriticalText",
                "android.ongoingActivityNoti.chipExpandedText",
                "android.ongoingActivityNoti.chipText",
                "android.ongoingActivityNoti.chipPrimaryText",
                "android.ongoingActivityNoti.nowbarPrimaryInfo",
                "android.ongoingActivityNoti.primaryInfo",
                Notification.EXTRA_TITLE,
                Notification.EXTRA_TEXT,
                Notification.EXTRA_BIG_TEXT,
                "android.ongoingActivityNoti.nowbarSecondaryInfo",
                "android.ongoingActivityNoti.secondaryInfo",
                "android.ongoingActivityNoti.subText",
                Notification.EXTRA_SUB_TEXT,
                Notification.EXTRA_SUMMARY_TEXT,
                Notification.EXTRA_INFO_TEXT
            )
            for (k in orderedKeys) {
                addFrag(extras.getCharSequence(k))
            }
            extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.forEach { addFrag(it) }
            for (k in extras.keySet()) {
                val lk = k.lowercase()
                if (lk.contains("ongoingactivity") || lk.contains("nowbar") || lk.contains("sport") || lk.contains("score")) {
                    val v = try {
                        @Suppress("DEPRECATION")
                        extras.get(k)
                    } catch (_: Throwable) {
                        null
                    }
                    if (v is CharSequence) addFrag(v)
                }
            }
        }
        rvInfo?.contentDescriptions?.forEach { addFrag(it) }
        rvInfo?.texts?.forEach { addFrag(it) }

        if (orderedFragments.isEmpty() && (rvInfo?.perViewTexts.isNullOrEmpty())) return null

        // Split all fragments into fine tokens for league, status, and fallback detection
        val allSplitTokens = orderedFragments.flatMap { it.split('\n', '·', '|', '•') }
            .map { it.trim() }
            .filter { it.isNotBlank() && !isPlaceholderOngoingText(it) }

        val league = allSplitTokens.firstNotNullOfOrNull { extractLeagueToken(it) }.orEmpty()
        val statusCandidates = allSplitTokens.filter { isSportsGameStatusDisplayToken(it) }
        val statusText = statusCandidates
            .firstOrNull { !it.equals("LIVE", ignoreCase = true) }
            ?: statusCandidates.firstOrNull().orEmpty()

        val statusUpper = statusText.uppercase()
        val isFinal = statusUpper.contains("FINAL") ||
            statusUpper == "FT" ||
            statusUpper == "F/OT" ||
            statusUpper == "AET"
        val isPreGameStatus = statusUpper.contains("AM") ||
            statusUpper.contains("PM") ||
            statusUpper.startsWith("TODAY") ||
            statusUpper.startsWith("TOMORROW") ||
            statusUpper.startsWith("TONIGHT") ||
            statusUpper.contains("SCHEDULED") ||
            statusUpper.contains("PREGAME")

        var team1Raw = ""
        var team2Raw = ""
        var score1 = ""
        var score2 = ""

        // Tier 1: Inline paired scores in a single string
        // e.g. "PHI 21 - DAL 17", "Lakers 104, Celtics 98", "76ers 112 - Bucks 108"
        // or "LAL 104 - 98 BOS", "Los Angeles Lakers 104 - 98 Boston Celtics"
        val teamScorePairRegex = Regex(
            "(?:^|[\\s(])([A-Za-z0-9][A-Za-z0-9 .'-]{1,22}?)\\s+(\\d{1,3})\\s*(?:[-–—,|·•]|\\bvs\\.?\\b)\\s*([A-Za-z0-9][A-Za-z0-9 .'-]{1,22}?)\\s+(\\d{1,3})(?:$|[\\s),])",
            RegexOption.IGNORE_CASE
        )
        val teamWrappedScoreRegex = Regex(
            "(?:^|[\\s(])([A-Za-z0-9][A-Za-z0-9 .'-]{1,22}?)\\s+(\\d{1,3})\\s*[-–—]\\s*(\\d{1,3})\\s+([A-Za-z0-9][A-Za-z0-9 .'-]{1,22}?)(?:$|[\\s),])"
        )
        val bareScoreRegex = Regex("\\b(\\d{1,3})\\s*[-–—]\\s*(\\d{1,3})\\b")
        val timeLikeRegex = Regex("^\\d{1,2}:\\d{2}(\\s*(AM|PM|am|pm))?$")

        for (frag in orderedFragments) {
            val cleaned = frag.replace(Regex("\\s+"), " ").trim()
            if (timeLikeRegex.matches(cleaned)) continue
            val pairMatch = teamScorePairRegex.find(cleaned)
            if (pairMatch != null) {
                val t1 = cleanTeamDisplayName(pairMatch.groupValues[1])
                val s1 = pairMatch.groupValues[2].trim()
                val t2 = cleanTeamDisplayName(pairMatch.groupValues[3])
                val s2 = pairMatch.groupValues[4].trim()
                if (isLikelyTeamToken(t1) && isLikelyTeamToken(t2) && isPureScoreNumber(s1) && isPureScoreNumber(s2)) {
                    team1Raw = t1
                    score1 = s1
                    team2Raw = t2
                    score2 = s2
                    break
                }
            }
            val wrapMatch = teamWrappedScoreRegex.find(cleaned)
            if (wrapMatch != null) {
                val t1 = cleanTeamDisplayName(wrapMatch.groupValues[1])
                val s1 = wrapMatch.groupValues[2].trim()
                val s2 = wrapMatch.groupValues[3].trim()
                val t2 = cleanTeamDisplayName(wrapMatch.groupValues[4])
                if (isLikelyTeamToken(t1) && isLikelyTeamToken(t2) && isPureScoreNumber(s1) && isPureScoreNumber(s2)) {
                    team1Raw = t1
                    score1 = s1
                    team2Raw = t2
                    score2 = s2
                    break
                }
            }
        }

        // Tier 2: Structured per-RemoteViews token sequence (preserves tied scores like 0-0, 1-1, 98-98!)
        if (score1.isBlank() || score2.isBlank()) {
            val candidateStreams = mutableListOf<List<String>>()
            rvInfo?.perViewTexts?.forEach { viewList ->
                if (viewList.isNotEmpty()) {
                    candidateStreams.add(
                        viewList.flatMap { it.split('\n', '·', '|', '•') }
                            .map { it.trim() }
                            .filter { it.isNotBlank() && !isPlaceholderOngoingText(it) }
                    )
                }
            }
            val extraLines = extras?.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
                ?.mapNotNull { it?.toString()?.trim()?.takeIf { s -> s.isNotBlank() } }
                .orEmpty()
            if (extraLines.size >= 2) {
                candidateStreams.add(extraLines)
            }
            if (allSplitTokens.isNotEmpty()) {
                candidateStreams.add(allSplitTokens)
            }

            val singleTeamScoreRegex = Regex("^([A-Za-z0-9][A-Za-z0-9 .'-]{1,22}?)\\s+(\\d{1,3})$")
            for (stream in candidateStreams) {
                // 2a) Adjacent "Team Score" lines (e.g. ["Lakers 104", "Celtics 98"])
                val pairedLines = mutableListOf<Pair<String, String>>()
                for (tok in stream) {
                    val m = singleTeamScoreRegex.matchEntire(tok)
                    if (m != null) {
                        val t = cleanTeamDisplayName(m.groupValues[1])
                        val s = m.groupValues[2].trim()
                        if (isLikelyTeamToken(t) && isPureScoreNumber(s)) {
                            if (pairedLines.none { it.first.equals(t, ignoreCase = true) }) {
                                pairedLines.add(t to s)
                            }
                        }
                    }
                }
                if (pairedLines.size >= 2) {
                    team1Raw = pairedLines[0].first
                    score1 = pairedLines[0].second
                    team2Raw = pairedLines[1].first
                    score2 = pairedLines[1].second
                    break
                }

                // 2b) Separate TextViews in the same RemoteViews:
                //     [LAL, 104, Q4 2:14, 98, BOS] or [LAL, 104, BOS, 98] or [LAL, BOS, 1, 1]
                val streamTeams = mutableListOf<String>()
                val streamScores = mutableListOf<String>()
                for (tok in stream) {
                    when {
                        isPureScoreNumber(tok) -> streamScores.add(tok)
                        isLikelyTeamToken(tok) -> {
                            val cleanT = cleanTeamDisplayName(tok)
                            val abbr = compactTeamAbbrev(cleanT)
                            if (streamTeams.none { compactTeamAbbrev(it) == abbr }) {
                                streamTeams.add(cleanT)
                            }
                        }
                    }
                }
                if (streamScores.size >= 2 && streamTeams.size >= 2) {
                    // If there are only 2 score numbers (standard scoreboard), use them directly.
                    // If a box-score table adds quarter/inning numbers (6+ numbers), pick the 2 highest/total-like numbers or first 2.
                    val pickedScores = if (streamScores.size == 2) {
                        streamScores[0] to streamScores[1]
                    } else if (streamScores.size <= 4) {
                        streamScores[0] to streamScores[1]
                    } else {
                        val lastTwo = streamScores.takeLast(2)
                        lastTwo[0] to lastTwo[1]
                    }
                    team1Raw = streamTeams[0]
                    team2Raw = streamTeams[1]
                    score1 = pickedScores.first
                    score2 = pickedScores.second
                    break
                }
            }
        }

        // Tier 3: Bare score ("104 - 98") + separate team names anywhere in fragments
        if (score1.isBlank() || score2.isBlank()) {
            for (frag in orderedFragments) {
                val cleaned = frag.replace(Regex("\\s+"), " ").trim()
                if (timeLikeRegex.matches(cleaned)) continue
                val m = bareScoreRegex.find(cleaned)
                if (m != null) {
                    val s1 = m.groupValues[1]
                    val s2 = m.groupValues[2]
                    if (isPureScoreNumber(s1) && isPureScoreNumber(s2)) {
                        score1 = s1
                        score2 = s2
                        break
                    }
                }
            }
        }

        // Tier 4: Matchup without scores ("Lakers vs Celtics", "Chiefs @ Bills") or team fill-in
        if (team1Raw.isBlank() || team2Raw.isBlank()) {
            val vsRegex = Regex(
                "\\b([A-Za-z0-9][A-Za-z0-9 .'-]{1,22}?)\\s+(?:vs\\.?|v\\.?|@|\\bat\\b)\\s+([A-Za-z0-9][A-Za-z0-9 .'-]{1,22}?)\\b",
                RegexOption.IGNORE_CASE
            )
            for (frag in orderedFragments) {
                val m = vsRegex.find(frag.replace(Regex("\\s+"), " ").trim())
                if (m != null) {
                    val t1 = cleanTeamDisplayName(m.groupValues[1])
                    val t2 = cleanTeamDisplayName(m.groupValues[2])
                    if (isLikelyTeamToken(t1) && isLikelyTeamToken(t2)) {
                        if (team1Raw.isBlank()) team1Raw = t1
                        if (team2Raw.isBlank()) team2Raw = t2
                        break
                    }
                }
            }
        }
        if (team1Raw.isBlank() || team2Raw.isBlank()) {
            val foundTeams = mutableListOf<String>()
            for (tok in allSplitTokens) {
                if (isLikelyTeamToken(tok)) {
                    val cleanT = cleanTeamDisplayName(tok)
                    val abbr = compactTeamAbbrev(cleanT)
                    if (foundTeams.none { compactTeamAbbrev(it) == abbr }) {
                        foundTeams.add(cleanT)
                        if (foundTeams.size >= 2) break
                    }
                }
            }
            if (team1Raw.isBlank() && foundTeams.isNotEmpty()) team1Raw = foundTeams[0]
            if (team2Raw.isBlank() && foundTeams.size >= 2) team2Raw = foundTeams[1]
        }

        val hasScores = score1.isNotBlank() && score2.isNotBlank()
        val hasTeams = team1Raw.isNotBlank() && team2Raw.isNotBlank()
        if (!hasScores && !hasTeams) return null

        // Upgrade abbreviated team names if a fuller name appears elsewhere in extras/contentDescriptions
        val team1Abbrev = if (team1Raw.isNotBlank()) compactTeamAbbrev(team1Raw) else "AWAY"
        val team2Abbrev = if (team2Raw.isNotBlank()) compactTeamAbbrev(team2Raw) else "HOME"

        val detailText = allSplitTokens.firstOrNull { tok ->
            tok.length in 6..72 &&
                !tok.equals(team1Raw, ignoreCase = true) &&
                !tok.equals(team2Raw, ignoreCase = true) &&
                !tok.equals(statusText, ignoreCase = true) &&
                !tok.equals(league, ignoreCase = true) &&
                !isPureScoreNumber(tok) &&
                !tok.contains("$score1-$score2") &&
                !tok.contains("$score1 - $score2") &&
                !tok.equals(resolveAppLabel(sbn.packageName.orEmpty()), ignoreCase = true) &&
                !isLikelySportsStatusToken(tok)
        }.orEmpty()

        val logos = rvInfo?.images.orEmpty()
        val logo1 = logos.getOrNull(0)?.takeUnless { it.isRecycled }
        val logo2 = logos.getOrNull(1)?.takeUnless { it.isRecycled }

        val isLive = !isFinal && (!isPreGameStatus || hasScores)
        return LiveSportsScore(
            team1Name = team1Raw.ifBlank { team1Abbrev },
            team1Abbrev = team1Abbrev,
            team1Score = score1,
            team2Name = team2Raw.ifBlank { team2Abbrev },
            team2Abbrev = team2Abbrev,
            team2Score = score2,
            statusText = statusText,
            leagueText = league,
            detailText = detailText,
            team1Logo = logo1,
            team2Logo = logo2,
            isLive = isLive,
            isFinal = isFinal
        )
    }

    private fun formatSportsPillCompactLabel(score: LiveSportsScore): String = when {
        score.hasScores && score.team1Abbrev.isNotBlank() && score.team2Abbrev.isNotBlank() ->
            "${score.team1Abbrev} ${score.team1Score}-${score.team2Score} ${score.team2Abbrev}"
        score.hasScores ->
            "${score.team1Score} - ${score.team2Score}"
        score.team1Abbrev.isNotBlank() && score.team2Abbrev.isNotBlank() ->
            "${score.team1Abbrev} vs ${score.team2Abbrev}"
        else -> score.statusText.ifBlank { "LIVE" }
    }

    @Suppress("DEPRECATION")
    private fun resolveBestClickPendingIntent(
        notif: Notification,
        extras: Bundle?,
        sessionPi: PendingIntent?
    ): PendingIntent? {
        if (sessionPi != null) return sessionPi
        if (notif.contentIntent != null) return notif.contentIntent
        if (extras != null) {
            val piKeys = listOf(
                "android.ongoingActivityNoti.pendingIntent",
                "android.ongoingActivityNoti.contentIntent",
                "android.ongoingActivityNoti.clickIntent",
                "android.ongoingActivityNoti.nowbarClickIntent",
                "android.ongoingActivityNoti.chipClickIntent",
                "android.ongoingActivityNoti.actionIntent"
            )
            for (k in piKeys) {
                val pi = try {
                    extras.getParcelable(k) as? PendingIntent
                } catch (_: Throwable) {
                    null
                }
                if (pi != null) return pi
            }
            for (k in extras.keySet()) {
                val v = try {
                    extras.get(k)
                } catch (_: Throwable) {
                    null
                }
                if (v is PendingIntent) return v
            }
        }
        return notif.actions?.firstOrNull { it.actionIntent != null }?.actionIntent
    }

    private fun isScreenRecordingNotification(sbn: StatusBarNotification): Boolean {
        val pkg = sbn.packageName?.lowercase() ?: return false
        val notif = sbn.notification ?: return false
        val extras = notif.extras
        val isOngoing = (notif.flags and Notification.FLAG_ONGOING_EVENT) != 0 ||
            (notif.flags and Notification.FLAG_FOREGROUND_SERVICE) != 0
        val hasChrono = (extras?.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false) == true) &&
            notif.`when` > 0L
        val hasSamsungNowBar = (extras?.getInt("android.ongoingActivityNoti.style", 0) ?: 0) > 0 ||
            !extras?.getCharSequence("android.ongoingActivityNoti.chipExpandedText").isNullOrBlank() ||
            !extras?.getCharSequence("android.ongoingActivityNoti.nowbarPrimaryInfo").isNullOrBlank() ||
            !extras?.getCharSequence("android.ongoingActivityNoti.primaryInfo").isNullOrBlank()

        val channel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notif.channelId?.lowercase().orEmpty()
        } else {
            ""
        }
        val tag = sbn.tag?.lowercase().orEmpty()
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.lowercase().orEmpty()
        val text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.lowercase().orEmpty()
        val chipText = extras?.getCharSequence("android.ongoingActivityNoti.chipExpandedText")
            ?.toString()?.lowercase().orEmpty()
        val combined = "$channel $tag $title $text $chipText"

        // Never treat finished "saved" notifications or plain screenshots as active recording.
        if (!isOngoing && !hasChrono && !hasSamsungNowBar) return false
        if (combined.contains("saved") || combined.contains("screenshot") && !combined.contains("record")) {
            return false
        }

        if (pkg == "com.samsung.android.app.smartcapture" || pkg == "com.sec.android.app.screenrecorder") {
            return true
        }
        if (pkg == "com.android.systemui") {
            return combined.contains("screen_record") ||
                combined.contains("screenrecord") ||
                combined.contains("screen record") ||
                combined.contains("recording screen") ||
                combined.contains("recording your screen") ||
                combined.contains("screen_capture") ||
                combined.contains("media_projection")
        }
        val knownRecorderPkg = pkg == "com.hecorat.screenrecorder.free" ||
            pkg == "videoeditor.videorecorder.screenrecorder" ||
            pkg == "com.rsupport.mvagent" ||
            pkg == "com.kimcy929.screenrecorder" ||
            pkg == "com.duapps.recorder" ||
            pkg == "com.nll.screenrecorder" ||
            pkg == "com.glip.app" ||
            pkg == "com.rivulus.screenrecorder" ||
            pkg.contains("screenrecorder") ||
            pkg.contains("screen_recorder")
        if (knownRecorderPkg) {
            return isOngoing && (
                hasChrono ||
                    combined.contains("record") ||
                    combined.contains("captur") ||
                    combined.contains("stop") ||
                    combined.contains("pause")
                )
        }
        return isOngoing && (
            combined.contains("screen record") ||
                combined.contains("recording screen") ||
                combined.contains("recording your screen") ||
                combined.contains("screen_record") ||
                combined.contains("capturing screen")
            )
    }

    private fun detectActiveScreenRecordDisplay(): Boolean {
        val dm = displayManager ?: (getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)
            ?: return false
        return try {
            dm.displays.any { d ->
                if (d.displayId == Display.DEFAULT_DISPLAY) return@any false
                if (d.state == Display.STATE_OFF) return@any false
                val name = d.name?.lowercase().orEmpty()
                if (name.contains("dex") || name.contains("smart view") || name.contains("miracast") || name.contains("hdmi")) {
                    return@any false
                }
                name.contains("screenrecord") ||
                    name.contains("screen_record") ||
                    name.contains("screen record") ||
                    name.contains("smartcapture") ||
                    name.contains("secscreenrecorder") ||
                    name.contains("screen capture") ||
                    name.contains("screen_capture") ||
                    name.contains("mediaprojection") ||
                    name.contains("recorder")
            }
        } catch (_: Throwable) {
            false
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveLiveCandidatePriority(sbn: StatusBarNotification): Int {
        val pkg = sbn.packageName ?: return 0
        val notif = sbn.notification ?: return 0
        val extras = notif.extras
        val isOngoing = (notif.flags and Notification.FLAG_ONGOING_EVENT) != 0 ||
            (notif.flags and Notification.FLAG_FOREGROUND_SERVICE) != 0
        val isPinnedNoClear = (notif.flags and Notification.FLAG_NO_CLEAR) != 0

        // 0) Active Screen Recording (highest priority — rendered in StatusCraft's red live pill
        //    with live chronometer & stop/pause intent, unless user opts to yield to native Now Bar)
        if (isScreenRecordingNotification(sbn)) return 5

        // 1) Samsung One UI 7/8/9 Live Notification / Now Bar Ongoing Activity (including RemoteViews-only sports cards)
        val hasSamsungNowBar = hasSamsungNowBarExtras(extras)
        if (hasSamsungNowBar) return 4

        // 2) Android 16/17 Promoted Ongoing / Live Updates or active Call/Navigation/Stopwatch
        val isPromoted = (notif.flags and FLAG_PROMOTED_ONGOING) != 0 ||
            (extras?.getBoolean("android.requestPromotedOngoing", false) == true) ||
            !extras?.getCharSequence("android.shortCriticalText").isNullOrBlank()
        val isLiveCategory = isOngoing && (
            notif.category == Notification.CATEGORY_CALL ||
                notif.category == Notification.CATEGORY_NAVIGATION ||
                notif.category == "stopwatch" ||
                notif.category == "workout" ||
                notif.category == "location_sharing"
            )
        if (isPromoted || isLiveCategory) return 3

        // 2.5) Live Sports Scorecards (Google Sports pinned cards, ESPN, Yahoo Sports, CBS, TheScore, SofaScore, FotMob, etc.)
        if (isSportsNotification(sbn, extras) && !isLikelySportsNewsAlert(sbn, extras)) {
            val hasCustomView = notif.contentView != null || notif.bigContentView != null || notif.headsUpContentView != null
            val probeCombined = buildString {
                extras?.getCharSequence(Notification.EXTRA_TITLE)?.let { append(it).append(' ') }
                extras?.getCharSequence(Notification.EXTRA_TEXT)?.let { append(it) }
            }
            if (isOngoing || isPinnedNoClear || hasCustomView || looksLikeSportsTextCue(probeCombined)) {
                return 3
            }
        }

        // 3) Ongoing Chronometer / Timer / Recording
        val hasChrono = isOngoing &&
            (extras?.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false) == true) &&
            notif.`when` > 0L
        if (hasChrono) return 2

        // 4) Active Media Playback (read passively from tracked MediaSessionManager controller,
        //    never constructing throwaway MediaController Binder proxies in onNotificationPosted).
        val trackedController = findTrackedControllerForPackage(pkg)
        if (trackedController != null) {
            val playing = try {
                isStateActivelyPlaying(trackedController.playbackState?.state)
            } catch (_: Throwable) {
                false
            }
            return if (playing) 1 else 0
        }

        if (!mediaListenerAttached) {
            val hasMediaToken = hasMediaSessionToken(notif)
            if (isOngoing && (hasMediaToken || notif.category == Notification.CATEGORY_TRANSPORT)) {
                return 1
            }
        }
        return 0
    }

    @Suppress("DEPRECATION")
    private fun hasMediaSessionToken(notif: Notification): Boolean {
        val extras = notif.extras ?: return false
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                extras.getParcelable(Notification.EXTRA_MEDIA_SESSION, MediaSession.Token::class.java) != null
            } else {
                extras.getParcelable<MediaSession.Token>(Notification.EXTRA_MEDIA_SESSION) != null
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun resolveAppLabel(pkg: String): String {
        synchronized(appLabelCache) {
            appLabelCache.get(pkg)?.let { return it }
        }
        val resolved = try {
            val appInfo = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(appInfo)?.toString()?.trim().orEmpty()
        } catch (_: Throwable) {
            ""
        }
        if (resolved.isNotBlank()) {
            synchronized(appLabelCache) {
                appLabelCache.put(pkg, resolved)
            }
        }
        return resolved
    }

    private fun resolveLivePillCategory(
        sbn: StatusBarNotification,
        notif: Notification,
        extras: Bundle?,
        isMedia: Boolean,
        showChrono: Boolean,
        isScreenRec: Boolean,
        isSports: Boolean
    ): LivePillCategory {
        if (isScreenRec) return LivePillCategory.SCREEN_RECORDING
        if (isMedia) return LivePillCategory.MEDIA
        val pkg = sbn.packageName?.lowercase().orEmpty()
        val cat = notif.category?.lowercase().orEmpty()
        if (cat == Notification.CATEGORY_CALL ||
            pkg.contains("incallui") ||
            pkg.contains("dialer") ||
            pkg.contains("telecom")
        ) {
            return LivePillCategory.CALL
        }
        if (pkg.contains("voicenote") ||
            pkg.contains("soundrecorder") ||
            pkg.contains("voicerecorder") ||
            pkg.contains("voice_recorder")
        ) {
            return LivePillCategory.VOICE_RECORDER
        }
        if (cat == Notification.CATEGORY_NAVIGATION ||
            pkg == "com.google.android.apps.maps" ||
            pkg == "com.waze" ||
            pkg.contains("navigation")
        ) {
            return LivePillCategory.NAVIGATION
        }
        if (isSports) return LivePillCategory.SPORTS
        if (showChrono ||
            cat == "stopwatch" ||
            pkg.contains("clock") ||
            pkg.contains("timer") ||
            pkg.contains("stopwatch")
        ) {
            return LivePillCategory.TIMER
        }
        return LivePillCategory.GENERIC
    }

    private fun extractLivePillActions(notif: Notification): List<LivePillAction> {
        val result = ArrayList<LivePillAction>(3)
        val seenTitles = HashSet<String>(4)

        fun addIfValid(title: String, pi: PendingIntent?) {
            if (pi == null || result.size >= 3) return
            val clean = title.trim()
            if (clean.isBlank()) return
            val key = clean.lowercase()
            if (seenTitles.add(key)) {
                result.add(LivePillAction(title = clean, intent = pi))
            }
        }

        val extras = notif.extras
        if (extras != null) {
            fun getExtraPendingIntent(key: String): PendingIntent? = try {
                @Suppress("DEPRECATION")
                extras.getParcelable(key) as? PendingIntent
            } catch (_: Throwable) {
                null
            }
            addIfValid("Answer", getExtraPendingIntent("android.answerIntent"))
            addIfValid("Decline", getExtraPendingIntent("android.declineIntent"))
            addIfValid("Hang up", getExtraPendingIntent("android.hangUpIntent"))
        }

        val raw = notif.actions
        if (raw != null) {
            for (a in raw) {
                if (result.size >= 3) break
                val pi = a?.actionIntent ?: continue
                if (!a.remoteInputs.isNullOrEmpty()) continue
                val label = a.title?.toString()?.trim().orEmpty()
                addIfValid(label, pi)
            }
        }
        return result
    }

    private fun buildLiveNotificationPill(
        sbn: StatusBarNotification,
        mediaController: MediaController? = null,
        isMedia: Boolean = false
    ): LiveNotificationPill? {
        val pkg = sbn.packageName ?: return null
        val notif = sbn.notification ?: return null
        val extras = notif.extras
        val isScreenRec = isScreenRecordingNotification(sbn)
        val appBmp = resolveAppLauncherBitmap(pkg)
        val smallBmp = extractSmallIconBitmap(sbn)
            ?: appBmp
            ?: if (isScreenRec) getFallbackRecordIconBitmap() else getFallbackLiveDotIconBitmap()
        val accent = resolveAppAccentColor(pkg, notif, appBmp)

        val rawShowChrono = (extras?.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false) == true) &&
            notif.`when` > 0L
        val screenRecFallbackChronoMs = if (isScreenRec && !rawShowChrono) {
            if (screenRecordStartWallMs <= 0L) {
                screenRecordStartWallMs = sbn.postTime.takeIf { it > 0L } ?: System.currentTimeMillis()
            }
            screenRecordStartWallMs
        } else {
            0L
        }
        val rawCountDown = extras?.getBoolean("android.chronometerCountDown", false) == true
        val prelimIsSports = !isMedia && !isScreenRec && !rawShowChrono && isSportsNotification(sbn, extras)
        val prelimCategory = resolveLivePillCategory(
            sbn, notif, extras, isMedia, rawShowChrono || screenRecFallbackChronoMs > 0L, isScreenRec, prelimIsSports
        )

        val shouldInspectRemoteViews = !isMedia && !isScreenRec && !rawShowChrono &&
            (prelimCategory == LivePillCategory.TIMER ||
                prelimCategory == LivePillCategory.VOICE_RECORDER ||
                prelimCategory == LivePillCategory.CALL ||
                prelimCategory == LivePillCategory.NAVIGATION ||
                prelimIsSports ||
                hasSamsungNowBarExtras(extras) ||
                @Suppress("DEPRECATION") (notif.contentView != null || notif.bigContentView != null))
        val rvInfo = if (shouldInspectRemoteViews) {
            extractNotificationRemoteViewsLiveInfo(
                sbn = sbn,
                allowRecoveredBuilder = prelimCategory == LivePillCategory.TIMER ||
                    prelimCategory == LivePillCategory.VOICE_RECORDER ||
                    prelimIsSports,
                extractImages = prelimIsSports || hasSamsungNowBarExtras(extras)
            )
        } else {
            null
        }
        val rvTextsCached = rvInfo?.texts ?: emptyList()
        val isPausedTimer = prelimCategory == LivePillCategory.TIMER &&
            isPausedTimerOrStopwatchNotification(notif, extras, rvTextsCached)
        val hasRunningTimerCue = prelimCategory == LivePillCategory.TIMER &&
            hasExplicitRunningTimerAction(notif)

        val rvChrono = rvInfo?.chrono
        val rvChronoRunning = rvChrono != null &&
            !isPausedTimer &&
            (rvChrono.started != false || hasRunningTimerCue)
        val extrasChronoFallback = if (!rawShowChrono && screenRecFallbackChronoMs <= 0L && !rvChronoRunning) {
            extractExtrasChronoFallback(
                sbn = sbn,
                notif = notif,
                extras = extras,
                isTimerCategory = prelimCategory == LivePillCategory.TIMER,
                isPaused = isPausedTimer
            )
        } else {
            null
        }

        val resolvedChronoBaseMs = when {
            rawShowChrono -> notif.`when`
            screenRecFallbackChronoMs > 0L -> screenRecFallbackChronoMs
            rvChronoRunning -> rvChrono!!.wallBaseMs
            extrasChronoFallback != null -> extrasChronoFallback.first
            else -> 0L
        }
        val showChrono = resolvedChronoBaseMs > 0L
        val countDown = when {
            rawShowChrono -> rawCountDown
            rvChronoRunning -> rvChrono!!.isCountDown || rawCountDown
            extrasChronoFallback != null -> extrasChronoFallback.second || rawCountDown
            else -> rawCountDown
        }
        val rvDetectedSports = !prelimIsSports && !isMedia && !isScreenRec && !showChrono &&
            prelimCategory == LivePillCategory.GENERIC &&
            rvTextsCached.any { looksLikeSportsTextCue(it) }
        val isSports = !isMedia && !isScreenRec && !showChrono && (prelimIsSports || rvDetectedSports)
        val parsedSportsScore = if (isSports) {
            extractStructuredSportsScore(sbn, extras, rvInfo)
        } else {
            null
        }
        val category = resolveLivePillCategory(sbn, notif, extras, isMedia, showChrono, isScreenRec, isSports)

        val metaArtAccent = if (isMedia && mediaController != null) {
            try {
                val m = mediaController.metadata
                val art = m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                    ?: m?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                    ?: m?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
                art?.let { extractDominantAccent(it) } ?: 0
            } catch (_: Throwable) {
                0
            }
        } else {
            0
        }

        val samsungBg = extras?.getInt("android.ongoingActivityNoti.chipBgColor", 0) ?: 0
        val hasSamsungBg = samsungBg != 0 && (samsungBg and 0x00FFFFFF) != 0
        val sportsTeamAccent = if (category == LivePillCategory.SPORTS) {
            try {
                parsedSportsScore?.team1Logo?.let { extractDominantAccent(it) } ?: 0
            } catch (_: Throwable) {
                0
            }
        } else {
            0
        }
        val resolvedBg = when (category) {
            LivePillCategory.SCREEN_RECORDING -> Color.parseColor("#E53935")
            LivePillCategory.CALL -> if (hasSamsungBg) samsungBg or 0xFF000000.toInt() else Color.parseColor("#16A34A")
            LivePillCategory.VOICE_RECORDER -> if (hasSamsungBg) samsungBg or 0xFF000000.toInt() else Color.parseColor("#EF4444")
            LivePillCategory.TIMER -> if (hasSamsungBg) samsungBg or 0xFF000000.toInt() else Color.parseColor("#EA580C")
            LivePillCategory.NAVIGATION -> if (hasSamsungBg) samsungBg or 0xFF000000.toInt() else Color.parseColor("#0284C7")
            LivePillCategory.SPORTS -> when {
                hasSamsungBg -> samsungBg or 0xFF000000.toInt()
                sportsTeamAccent != 0 -> sportsTeamAccent
                else -> Color.parseColor("#1E293B")
            }
            LivePillCategory.MEDIA -> when {
                metaArtAccent != 0 -> metaArtAccent
                hasSamsungBg -> samsungBg or 0xFF000000.toInt()
                accent != 0 -> accent
                pkg.lowercase().contains("youtube") -> Color.parseColor("#E62117")
                else -> Color.parseColor("#1DB954")
            }
            else -> when {
                hasSamsungBg -> samsungBg or 0xFF000000.toInt()
                accent != 0 -> accent
                else -> Color.parseColor("#2563EB")
            }
        }

        val mediaTitle = try {
            val m = mediaController?.metadata
            m?.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: m?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)?.trim()
        } catch (_: Throwable) {
            null
        }
        val mediaArtist = try {
            val m = mediaController?.metadata
            m?.getString(MediaMetadata.METADATA_KEY_ARTIST)?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: m?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)?.trim()
                    ?.takeIf { it.isNotBlank() }
                ?: m?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)?.trim()
        } catch (_: Throwable) {
            null
        }
        val isPlayingMediaNow = if (isMedia) {
            try {
                mediaController == null || isStateActivelyPlaying(mediaController.playbackState?.state)
            } catch (_: Throwable) {
                true
            }
        } else {
            false
        }

        val finalLabel = if (showChrono) {
            ""
        } else if (isScreenRec) {
            "REC"
        } else if (isSports) {
            parsedSportsScore?.let { formatSportsPillCompactLabel(it) }
                ?.takeIf { !isPlaceholderOngoingText(it) }
                ?: rvTextsCached.firstOrNull { !isPlaceholderOngoingText(it) && !isLikelySportsStatusToken(it) }
                ?: listOf(
                    extras?.getCharSequence("android.ongoingActivityNoti.chipExpandedText"),
                    extras?.getCharSequence("android.ongoingActivityNoti.chipText"),
                    extras?.getCharSequence("android.ongoingActivityNoti.nowbarPrimaryInfo"),
                    extras?.getCharSequence("android.ongoingActivityNoti.primaryInfo"),
                    extras?.getCharSequence(Notification.EXTRA_TITLE),
                    extras?.getCharSequence(Notification.EXTRA_TEXT)
                ).firstOrNull { !isPlaceholderOngoingText(it) }?.toString()?.trim()
                ?: resolveAppLabel(pkg).ifBlank { "LIVE" }
        } else if (category == LivePillCategory.TIMER || category == LivePillCategory.VOICE_RECORDER) {
            val rvTexts = if (rvInfo != null) {
                rvTextsCached
            } else {
                extractNotificationRemoteViewsLiveInfo(sbn, allowRecoveredBuilder = true).texts
            }
            extractBestTimerDurationLabel(extras, rvTexts)
                ?.takeIf { !isPlaceholderOngoingText(it) }
                ?: rvChrono?.renderedText?.takeIf { !isPlaceholderOngoingText(it) }
                ?: listOf(
                    extras?.getCharSequence("android.ongoingActivityNoti.chipExpandedText"),
                    extras?.getCharSequence("android.ongoingActivityNoti.chipText"),
                    extras?.getCharSequence("android.ongoingActivityNoti.nowbarPrimaryInfo"),
                    extras?.getCharSequence("android.ongoingActivityNoti.primaryInfo"),
                    extras?.getCharSequence(Notification.EXTRA_TITLE),
                    extras?.getCharSequence(Notification.EXTRA_TEXT)
                ).firstOrNull { !isPlaceholderOngoingText(it) }?.toString()?.trim()
                ?: resolveAppLabel(pkg).ifBlank { "TIMER" }
        } else {
            val labelCandidates = mutableListOf<CharSequence?>()
            if (isMedia) {
                labelCandidates.add(mediaTitle)
                labelCandidates.add(extras?.getCharSequence(Notification.EXTRA_TITLE))
                labelCandidates.add(extras?.getCharSequence("android.ongoingActivityNoti.chipExpandedText"))
                labelCandidates.add(extras?.getCharSequence("android.shortCriticalText"))
                labelCandidates.add(extras?.getCharSequence("android.ongoingActivityNoti.nowbarPrimaryInfo"))
                labelCandidates.add(extras?.getCharSequence("android.ongoingActivityNoti.primaryInfo"))
            } else {
                labelCandidates.add(extras?.getCharSequence("android.ongoingActivityNoti.chipExpandedText"))
                labelCandidates.add(extras?.getCharSequence("android.ongoingActivityNoti.chipText"))
                labelCandidates.add(extras?.getCharSequence("android.ongoingActivityNoti.chipPrimaryText"))
                labelCandidates.add(extras?.getCharSequence("android.shortCriticalText"))
                labelCandidates.add(extras?.getCharSequence("android.ongoingActivityNoti.nowbarPrimaryInfo"))
                labelCandidates.add(extras?.getCharSequence("android.ongoingActivityNoti.primaryInfo"))
                labelCandidates.add(mediaTitle)
                labelCandidates.add(extras?.getCharSequence(Notification.EXTRA_TITLE))
                labelCandidates.add(extras?.getCharSequence(Notification.EXTRA_TEXT))
                labelCandidates.add(extras?.getCharSequence("android.ongoingActivityNoti.nowbarSecondaryInfo"))
                labelCandidates.add(extras?.getCharSequence("android.ongoingActivityNoti.secondaryInfo"))
            }
            var chipLabel = labelCandidates
                .firstOrNull { !isPlaceholderOngoingText(it) }
                ?.toString()
                ?.trim()
                .orEmpty()
            if (chipLabel.isBlank()) {
                val rvTexts = if (rvInfo != null) {
                    rvTextsCached
                } else {
                    extractNotificationRemoteViewsLiveInfo(sbn).texts
                }
                chipLabel = rvTexts.firstOrNull { !isPlaceholderOngoingText(it) }.orEmpty()
            }
            chipLabel.ifBlank { resolveAppLabel(pkg).ifBlank { "LIVE" } }
        }

        val resolvedSubText = if (category == LivePillCategory.SPORTS && parsedSportsScore != null) {
            listOf(parsedSportsScore.statusText, parsedSportsScore.leagueText)
                .filter { it.isNotBlank() }
                .joinToString(" · ")
                .ifBlank {
                    listOf(
                        extras?.getCharSequence("android.ongoingActivityNoti.nowbarSecondaryInfo"),
                        extras?.getCharSequence("android.ongoingActivityNoti.secondaryInfo"),
                        extras?.getCharSequence(Notification.EXTRA_TEXT),
                        extras?.getCharSequence(Notification.EXTRA_SUB_TEXT),
                        resolveAppLabel(pkg)
                    ).firstOrNull { !isPlaceholderOngoingText(it) && it?.toString()?.trim() != finalLabel }
                        ?.toString()
                        ?.trim()
                        .orEmpty()
                }
        } else {
            listOf(
                if (isMedia) mediaArtist else null,
                if (showChrono || category == LivePillCategory.TIMER) extras?.getCharSequence("android.ongoingActivityNoti.nowbarPrimaryInfo") else null,
                if (showChrono || category == LivePillCategory.TIMER) extras?.getCharSequence("android.ongoingActivityNoti.primaryInfo") else null,
                if (showChrono || category == LivePillCategory.TIMER) extras?.getCharSequence(Notification.EXTRA_TITLE) else null,
                extras?.getCharSequence("android.ongoingActivityNoti.nowbarSecondaryInfo"),
                extras?.getCharSequence("android.ongoingActivityNoti.secondaryInfo"),
                extras?.getCharSequence(Notification.EXTRA_TEXT),
                extras?.getCharSequence(Notification.EXTRA_SUB_TEXT),
                rvTextsCached.firstOrNull { !isPlaceholderOngoingText(it) && it.trim() != finalLabel },
                resolveAppLabel(pkg)
            ).firstOrNull { !isPlaceholderOngoingText(it) && it?.toString()?.trim() != finalLabel }
                ?.toString()
                ?.trim()
                .orEmpty()
        }

        val resolvedCardTitle = when {
            category == LivePillCategory.SPORTS && parsedSportsScore != null -> {
                if (parsedSportsScore.hasScores) {
                    "${parsedSportsScore.team1Name} ${parsedSportsScore.team1Score} – ${parsedSportsScore.team2Score} ${parsedSportsScore.team2Name}"
                } else {
                    "${parsedSportsScore.team1Name} vs ${parsedSportsScore.team2Name}"
                }
            }
            showChrono -> finalLabel
            else -> listOf(
                if (isMedia) mediaTitle else null,
                extras?.getCharSequence("android.ongoingActivityNoti.nowbarPrimaryInfo"),
                extras?.getCharSequence("android.ongoingActivityNoti.primaryInfo"),
                extras?.getCharSequence(Notification.EXTRA_TITLE),
                finalLabel
            ).firstOrNull { !isPlaceholderOngoingText(it) }?.toString()?.trim().orEmpty()
        }

        val resolvedDetailText = when {
            category == LivePillCategory.SPORTS && parsedSportsScore != null -> parsedSportsScore.detailText
            else -> listOf(
                extras?.getCharSequence(Notification.EXTRA_BIG_TEXT),
                extras?.getCharSequence(Notification.EXTRA_SUMMARY_TEXT),
                extras?.getCharSequence(Notification.EXTRA_INFO_TEXT)
            ).firstOrNull {
                !isPlaceholderOngoingText(it) &&
                    it?.toString()?.trim() != finalLabel &&
                    it?.toString()?.trim() != resolvedCardTitle &&
                    it?.toString()?.trim() != resolvedSubText
            }?.toString()?.trim().orEmpty()
        }

        val progressMax = (extras?.getInt(Notification.EXTRA_PROGRESS_MAX, 0) ?: 0).coerceAtLeast(0)
        val progress = if (progressMax > 0) {
            (extras?.getInt(Notification.EXTRA_PROGRESS, -1) ?: -1).coerceIn(-1, progressMax)
        } else {
            -1
        }
        val progressIndeterminate = extras?.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false) == true

        val sessionPi = try {
            mediaController?.sessionActivity
        } catch (_: Throwable) {
            null
        }
        val resolvedClickPi = resolveBestClickPendingIntent(notif, extras, sessionPi)
        val actions = extractLivePillActions(notif)
        val stableKey = sbn.key?.takeIf { it.isNotBlank() } ?: "$pkg:${sbn.id}"

        return LiveNotificationPill(
            smallIcon = smallBmp,
            appIcon = appBmp,
            bgColor = resolvedBg,
            text = finalLabel,
            subText = resolvedSubText,
            cardTitle = resolvedCardTitle,
            detailText = resolvedDetailText,
            sportsScore = parsedSportsScore,
            chronometerBaseMs = resolvedChronoBaseMs,
            chronometerCountDown = countDown,
            packageName = pkg,
            notificationKey = stableKey,
            contentIntent = resolvedClickPi,
            actions = actions,
            isMedia = isMedia,
            isPlayingMedia = isPlayingMediaNow,
            category = category,
            progress = progress,
            progressMax = progressMax,
            progressIndeterminate = progressIndeterminate
        )
    }

    private fun buildMediaSessionPill(
        controller: MediaController,
        matchingSbn: StatusBarNotification?,
        forcePlaying: Boolean = false
    ): LiveNotificationPill? {
        val pkg = try {
            controller.packageName
        } catch (_: Throwable) {
            null
        } ?: return null
        val matchingIsMediaNotif = matchingSbn?.notification?.let {
            hasMediaSessionToken(it) || it.category == Notification.CATEGORY_TRANSPORT
        } == true
        val appBmp = resolveAppLauncherBitmap(pkg)
        val smallBmp = (if (matchingIsMediaNotif) matchingSbn?.let { extractSmallIconBitmap(it) } else null)
            ?: appBmp
            ?: matchingSbn?.let { extractSmallIconBitmap(it) }
            ?: getFallbackLiveDotIconBitmap()
        val meta = try {
            controller.metadata
        } catch (_: Throwable) {
            null
        }
        val artAccent = try {
            val art = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            art?.let { extractDominantAccent(it) } ?: 0
        } catch (_: Throwable) {
            0
        }
        val accent = resolveAppAccentColor(pkg, if (matchingIsMediaNotif) matchingSbn?.notification else null, appBmp)
        val resolvedBg = when {
            artAccent != 0 -> artAccent
            accent != 0 -> accent
            pkg.lowercase().contains("youtube") -> Color.parseColor("#E62117")
            else -> Color.parseColor("#1DB954")
        }

        val mediaTitle = try {
            meta?.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)?.trim()
        } catch (_: Throwable) {
            null
        }
        val mediaArtist = try {
            meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)?.trim()
                    ?.takeIf { it.isNotBlank() }
                ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)?.trim()
        } catch (_: Throwable) {
            null
        }
        val notifTitle = if (matchingIsMediaNotif) {
            matchingSbn?.notification?.extras
                ?.getCharSequence(Notification.EXTRA_TITLE)
                ?.toString()
                ?.trim()
        } else {
            null
        }
        val label = listOf(mediaTitle, notifTitle, resolveAppLabel(pkg))
            .firstOrNull { !isPlaceholderOngoingText(it) }
            ?: "PLAYING"
        val playing = if (forcePlaying) {
            true
        } else {
            try {
                isStateActivelyPlaying(controller.playbackState?.state)
            } catch (_: Throwable) {
                true
            }
        }

        val sessionPi = try {
            controller.sessionActivity
        } catch (_: Throwable) {
            null
        }
        val notifPi = if (matchingIsMediaNotif) matchingSbn?.notification?.contentIntent else null

        return LiveNotificationPill(
            smallIcon = smallBmp,
            appIcon = appBmp,
            bgColor = resolvedBg,
            text = label,
            subText = mediaArtist.orEmpty(),
            chronometerBaseMs = 0L,
            chronometerCountDown = false,
            packageName = pkg,
            notificationKey = if (matchingIsMediaNotif && !matchingSbn?.key.isNullOrBlank()) {
                matchingSbn!!.key
            } else {
                "media:$pkg"
            },
            contentIntent = sessionPi ?: notifPi,
            actions = if (matchingIsMediaNotif) {
                matchingSbn?.notification?.let { extractLivePillActions(it) } ?: emptyList()
            } else {
                emptyList()
            },
            isMedia = true,
            isPlayingMedia = playing,
            category = LivePillCategory.MEDIA
        )
    }

    private fun buildForegroundAudioMediaPill(pkg: String): LiveNotificationPill? {
        val appBmp = resolveAppLauncherBitmap(pkg)
        val smallBmp = appBmp ?: getFallbackLiveDotIconBitmap()
        val accent = resolveAppAccentColor(pkg, null, appBmp)
        val resolvedBg = when {
            pkg.lowercase().contains("youtube") -> Color.parseColor("#E62117")
            accent != 0 -> accent
            else -> Color.parseColor("#1DB954")
        }
        val appLabel = resolveAppLabel(pkg).ifBlank {
            pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        }
        return LiveNotificationPill(
            smallIcon = smallBmp,
            appIcon = appBmp,
            bgColor = resolvedBg,
            text = appLabel,
            subText = "",
            chronometerBaseMs = 0L,
            chronometerCountDown = false,
            packageName = pkg,
            notificationKey = "audio:$pkg",
            contentIntent = null,
            actions = emptyList(),
            isMedia = true,
            isPlayingMedia = true,
            category = LivePillCategory.MEDIA
        )
    }

    private fun refreshActiveIcons() {
        syncActiveMediaSessionsIfNeeded()

        val sbns = try {
            activeNotifications ?: emptyArray()
        } catch (_: Throwable) {
            emptyArray()
        }

        // Record recent notification apps (including currently ignored ones) so users can toggle them with 1 tap.
        val recentMap = LinkedHashMap<String, String>()
        for (pair in seenAppPackages) {
            recentMap[pair.first] = pair.second
        }
        for (sbn in sbns) {
            val pkg = sbn.packageName ?: continue
            if (pkg == packageName) continue
            if (isSyntheticSamsungMediaProxy(sbn)) continue
            if (!recentMap.containsKey(pkg)) {
                val label = resolveAppLabel(pkg).ifBlank { pkg.substringAfterLast('.') }
                recentMap[pkg] = label
            }
        }
        seenAppPackages = recentMap.entries.take(24).map { it.key to it.value }

        val hasScreenRecNotification = sbns.any { sbn ->
            val pkg = sbn.packageName ?: return@any false
            pkg != packageName && isScreenRecordingNotification(sbn)
        }
        val hasScreenRecording = hasScreenRecNotification || detectActiveScreenRecordDisplay()
        if (!hasScreenRecording) {
            screenRecordStartWallMs = 0L
        } else if (screenRecordStartWallMs <= 0L) {
            screenRecordStartWallMs = System.currentTimeMillis()
        }

        // Collect all active live activity candidates sorted by priority DESC, postTime DESC
        val liveCandidates = ArrayList<Pair<Int, StatusBarNotification>>()
        for (sbn in sbns) {
            val pkg = sbn.packageName ?: continue
            if (pkg == packageName || isPackageIgnored(pkg)) continue
            if (isSyntheticSamsungMediaProxy(sbn)) continue
            val notif = sbn.notification ?: continue
            if ((notif.flags and Notification.FLAG_GROUP_SUMMARY) != 0) continue
            val priority = resolveLiveCandidatePriority(sbn)
            if (priority > 0) {
                liveCandidates.add(priority to sbn)
            }
        }
        if (liveCandidates.size > 1) {
            liveCandidates.sortWith(
                compareByDescending<Pair<Int, StatusBarNotification>> { it.first }
                    .thenByDescending { it.second.postTime }
            )
        }

        val builtPills = ArrayList<LiveNotificationPill>(6)
        val pillPackages = LinkedHashSet<String>()
        val pillDedupeKeys = LinkedHashSet<String>()
        for ((priority, sbn) in liveCandidates) {
            if (builtPills.size >= 6) break
            val pkg = sbn.packageName ?: continue
            val isSportsCand = isSportsNotification(sbn, sbn.notification?.extras)
            // Keep one pill per package, except distinct sports games or urgent screen recording/call
            val dedupeKey = if (isSportsCand) "sport:${sbn.key ?: "$pkg:${sbn.id}"}" else pkg
            if (!pillDedupeKeys.add(dedupeKey) && priority < 5) continue
            pillPackages.add(pkg)
            val isMediaLive = priority == 1
            val matchingController = if (isMediaLive) findTrackedControllerForPackage(pkg) else null
            val hasToken = sbn.notification?.let { hasMediaSessionToken(it) } == true
            val pill = if (isMediaLive && matchingController != null && !hasToken) {
                buildMediaSessionPill(matchingController, sbn)
            } else {
                buildLiveNotificationPill(sbn, matchingController, isMedia = isMediaLive)
            } ?: continue
            builtPills.add(pill)
        }

        // On Android 13-17 / One UI 7-9, Spotify, YouTube, and other media/video players often keep
        // an active MediaSession even when SystemUI hides or omits their StatusBarNotification.
        if (builtPills.size < 6) {
            val activeCtrls = findAllActivePlayingControllers()
            for (playingCtrl in activeCtrls) {
                if (builtPills.size >= 6) break
                val mediaPkg = try {
                    playingCtrl.packageName
                } catch (_: Throwable) {
                    null
                }
                if (mediaPkg.isNullOrBlank() || isPackageIgnored(mediaPkg) || pillPackages.contains(mediaPkg)) {
                    continue
                }
                val matchingSbn = sbns.firstOrNull {
                    it.packageName == mediaPkg && it.notification?.let { n -> hasMediaSessionToken(n) } == true
                } ?: sbns.firstOrNull { it.packageName == mediaPkg }
                val mediaPill = buildMediaSessionPill(playingCtrl, matchingSbn)
                if (mediaPill != null) {
                    builtPills.add(mediaPill)
                    pillPackages.add(mediaPkg)
                }
            }
        }

        // Foreground video-player fallback (e.g. YouTube / ReVanced / Shorts playing foreground audio
        // without posting a MediaStyle notification or updating PlaybackState to STATE_PLAYING).
        if (builtPills.size < 6 && builtPills.none { it.isMedia } && isMediaAudioPlayingNow()) {
            val fgPkg = OverlayRenderBus.foregroundAppPackage
            if (!fgPkg.isNullOrBlank() &&
                fgPkg != packageName &&
                !isPackageIgnored(fgPkg) &&
                !pillPackages.contains(fgPkg)
            ) {
                val fgCtrl = findTrackedControllerForPackage(fgPkg)
                val fallbackPill = when {
                    fgCtrl != null -> {
                        val matchingSbn = sbns.firstOrNull {
                            it.packageName == fgPkg && it.notification?.let { n -> hasMediaSessionToken(n) } == true
                        }
                        buildMediaSessionPill(fgCtrl, matchingSbn, forcePlaying = true)
                    }
                    isKnownVideoMediaPackage(fgPkg) -> buildForegroundAudioMediaPill(fgPkg)
                    else -> null
                }
                if (fallbackPill != null) {
                    builtPills.add(fallbackPill)
                    pillPackages.add(fgPkg)
                }
            }
        }

        // Merge custom Tasker / Modes & Routines live pills right after urgent Call / Screen Recording pills
        val customAutoPills = CustomAutomationPillStore.getActivePills()
        if (customAutoPills.isNotEmpty()) {
            val insertIdx = builtPills.indexOfFirst {
                it.category != LivePillCategory.SCREEN_RECORDING && it.category != LivePillCategory.CALL
            }.let { if (it < 0) builtPills.size else it }
            builtPills.addAll(insertIdx, customAutoPills)
        }

        // Auto-focus newly arrived urgent activities (Screen Recording / Active Call),
        // or newly pushed custom automation pills; otherwise preserve the user's swipe-selected pill.
        val urgentPill = builtPills.firstOrNull {
            it.category == LivePillCategory.SCREEN_RECORDING || it.category == LivePillCategory.CALL
        }
        val newestAutoPill = customAutoPills.lastOrNull()
        if (urgentPill != null && urgentPill.notificationKey != lastUrgentPillKey) {
            lastUrgentPillKey = urgentPill.notificationKey
            selectedLivePillKey = urgentPill.notificationKey
        } else {
            if (urgentPill == null) {
                lastUrgentPillKey = null
            }
            if (newestAutoPill != null && newestAutoPill.notificationKey != lastAutomationPillKey) {
                lastAutomationPillKey = newestAutoPill.notificationKey
                if (urgentPill == null) {
                    selectedLivePillKey = newestAutoPill.notificationKey
                }
            } else if (newestAutoPill == null) {
                lastAutomationPillKey = null
            }
        }

        val stampedPills = builtPills.mapIndexed { idx, p ->
            p.copy(stackIndex = idx, stackCount = builtPills.size)
        }
        val selectedIdx = if (stampedPills.isEmpty()) {
            -1
        } else {
            val savedIdx = selectedLivePillKey?.let { key ->
                stampedPills.indexOfFirst { it.notificationKey == key }
            } ?: -1
            if (savedIdx >= 0) savedIdx else 0
        }
        val resolvedPill = if (selectedIdx >= 0) {
            selectedLivePillKey = stampedPills[selectedIdx].notificationKey
            stampedPills[selectedIdx]
        } else {
            selectedLivePillKey = null
            null
        }
        val hasScreenRecPill = stampedPills.any { it.category == LivePillCategory.SCREEN_RECORDING }

        val seenPackages = LinkedHashSet<String>()
        for (p in stampedPills) {
            if (p.packageName.isNotBlank()) seenPackages.add(p.packageName)
        }
        val items = mutableListOf<LiveNotificationIcon>()
        var totalUnique = 0

        for (sbn in sbns) {
            val pkg = sbn.packageName ?: continue
            if (pkg == packageName || isPackageIgnored(pkg)) continue
            if (isSyntheticSamsungMediaProxy(sbn)) continue
            if (isScreenRecordingNotification(sbn)) continue
            val notif = sbn.notification ?: continue
            if ((notif.flags and Notification.FLAG_GROUP_SUMMARY) != 0) continue
            if (!seenPackages.add(pkg)) continue
            totalUnique += 1
            if (items.size < MAX_ICONS) {
                val smallBmp = extractSmallIconBitmap(sbn) ?: continue
                val appBmp = resolveAppLauncherBitmap(pkg)
                val accent = resolveAppAccentColor(pkg, notif, appBmp)
                items.add(
                    LiveNotificationIcon(
                        smallIcon = smallBmp,
                        accentColor = accent,
                        appIcon = appBmp
                    )
                )
            }
        }

        var detectedNativeNowBar = resolvedPill != null || hasScreenRecording
        if (!detectedNativeNowBar) {
            for (sbn in sbns) {
                val pkg = sbn.packageName ?: continue
                if (pkg == packageName) continue
                if (isSyntheticSamsungMediaProxy(sbn)) {
                    detectedNativeNowBar = true
                    break
                }
                val notif = sbn.notification ?: continue
                if ((notif.flags and Notification.FLAG_GROUP_SUMMARY) != 0) continue
                if (resolveLiveCandidatePriority(sbn) > 0) {
                    detectedNativeNowBar = true
                    break
                }
            }
        }

        activeLivePills = stampedPills
        activeLivePill = resolvedPill
        activeMediaSnapshot = buildActiveMediaSnapshot(sbns)
        hasNativeNowBarActivity = detectedNativeNowBar
        hasActiveScreenRecording = hasScreenRecording
        hasScreenRecordingPill = hasScreenRecPill
        activeIcons = items
        overflowCount = (totalUnique - items.size).coerceAtLeast(0)
        notifyListeners()
    }

    private fun getFallbackRecordIconBitmap(): Bitmap {
        fallbackRecordIconBmp?.takeUnless { it.isRecycled }?.let { return it }
        val bmp = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        val cx = ICON_PX / 2f
        val cy = ICON_PX / 2f
        p.style = Paint.Style.STROKE
        p.strokeWidth = ICON_PX * 0.11f
        c.drawCircle(cx, cy, ICON_PX * 0.36f, p)
        p.style = Paint.Style.FILL
        c.drawCircle(cx, cy, ICON_PX * 0.19f, p)
        fallbackRecordIconBmp = bmp
        return bmp
    }

    private fun getFallbackLiveDotIconBitmap(): Bitmap {
        fallbackLiveDotIconBmp?.takeUnless { it.isRecycled }?.let { return it }
        val bmp = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        c.drawCircle(ICON_PX / 2f, ICON_PX / 2f, ICON_PX * 0.28f, p)
        fallbackLiveDotIconBmp = bmp
        return bmp
    }

    private fun extractSmallIconBitmap(sbn: StatusBarNotification): Bitmap? {
        return try {
            val icon = sbn.notification?.smallIcon ?: return null
            val resCacheKey = try {
                if (icon.type == Icon.TYPE_RESOURCE) {
                    val resPkg = icon.resPackage.ifBlank { sbn.packageName.orEmpty() }
                    "$resPkg:${icon.resId}"
                } else {
                    null
                }
            } catch (_: Throwable) {
                null
            }
            if (resCacheKey != null) {
                synchronized(smallIconResCache) {
                    smallIconResCache.get(resCacheKey)?.takeUnless { it.isRecycled }?.let { return it }
                }
            }
            val targetCtx = try {
                createPackageContext(sbn.packageName, 0)
            } catch (_: Throwable) {
                this
            }
            val drawable = icon.loadDrawable(targetCtx) ?: return null
            val raw = Bitmap.createBitmap(RAW_ICON_PX, RAW_ICON_PX, Bitmap.Config.ARGB_8888)
            val out = try {
                val rawCanvas = Canvas(raw)
                drawable.setBounds(0, 0, RAW_ICON_PX, RAW_ICON_PX)
                drawable.draw(rawCanvas)

                // Auto-trim transparent padding inside Android smallIcon drawables so every app
                // normalizes to the same full optical height as right-side system icons.
                synchronized(smallIconWorkLock) {
                    raw.getPixels(smallIconPixelBuf, 0, RAW_ICON_PX, 0, 0, RAW_ICON_PX, RAW_ICON_PX)
                    var minX = RAW_ICON_PX
                    var minY = RAW_ICON_PX
                    var maxX = -1
                    var maxY = -1
                    for (y in 0 until RAW_ICON_PX) {
                        val rowOff = y * RAW_ICON_PX
                        for (x in 0 until RAW_ICON_PX) {
                            if (((smallIconPixelBuf[rowOff + x] ushr 24) and 0xFF) > 20) {
                                if (x < minX) minX = x
                                if (x > maxX) maxX = x
                                if (y < minY) minY = y
                                if (y > maxY) maxY = y
                            }
                        }
                    }

                    if (maxX < minX || maxY < minY) {
                        null
                    } else {
                        val contentW = (maxX - minX + 1).toFloat()
                        val contentH = (maxY - minY + 1).toFloat()
                        val maxDim = maxOf(contentW, contentH)
                        val targetBox = ICON_PX - 4f // ~94% fill with clean 2px anti-aliasing margin
                        val scale = targetBox / maxDim
                        val dstW = contentW * scale
                        val dstH = contentH * scale
                        val left = (ICON_PX - dstW) / 2f
                        val top = (ICON_PX - dstH) / 2f

                        val normalized = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
                        val outCanvas = Canvas(normalized)
                        smallIconSrcRect.set(minX, minY, maxX + 1, maxY + 1)
                        smallIconDstRect.set(left, top, left + dstW, top + dstH)
                        outCanvas.drawBitmap(raw, smallIconSrcRect, smallIconDstRect, smallIconPaint)
                        normalized
                    }
                }
            } finally {
                if (!raw.isRecycled) raw.recycle()
            }
            if (out != null && resCacheKey != null) {
                synchronized(smallIconResCache) {
                    smallIconResCache.put(resCacheKey, out)
                }
            }
            out
        } catch (_: Throwable) {
            null
        }
    }

    private fun resolveAppLauncherBitmap(pkg: String): Bitmap? {
        if (pkg == "android" || pkg == "com.android.systemui") return null
        synchronized(appIconCache) {
            appIconCache.get(pkg)?.takeUnless { it.isRecycled }?.let { return it }
        }
        if (missingAppIconPackages.contains(pkg)) return null
        return try {
            val drawable = packageManager.getApplicationIcon(pkg)
            val bmp = drawDrawableToSoftwareBitmap(drawable, ICON_PX, ICON_PX, appIconClipPath)
                ?: return null
            synchronized(appIconCache) {
                appIconCache.put(pkg, bmp)
            }
            bmp
        } catch (_: Throwable) {
            if (missingAppIconPackages.size < 128) {
                missingAppIconPackages.add(pkg)
            }
            null
        }
    }

    private fun resolveAppAccentColor(pkg: String, notif: Notification?, appBmp: Bitmap?): Int {
        val explicit = notif?.color ?: Notification.COLOR_DEFAULT
        if (explicit != Notification.COLOR_DEFAULT && (explicit and 0x00FFFFFF) != 0) {
            val saturated = synchronized(accentHsvBuf) {
                Color.colorToHSV(explicit or 0xFF000000.toInt(), accentHsvBuf)
                accentHsvBuf[1] >= 0.18f && accentHsvBuf[2] >= 0.28f
            }
            if (saturated) {
                return explicit or 0xFF000000.toInt()
            }
        }
        synchronized(appAccentCache) {
            appAccentCache.get(pkg)?.let { return it }
        }
        val sampled = appBmp?.let { extractDominantAccent(it) } ?: 0
        val resolved = when {
            sampled != 0 -> sampled
            pkg == "android" || pkg == "com.android.systemui" || pkg.startsWith("com.samsung.android.") ->
                0xFF38BDF8.toInt()
            else -> 0
        }
        if (resolved != 0) {
            synchronized(appAccentCache) {
                appAccentCache.put(pkg, resolved)
            }
        }
        return resolved
    }

    private fun extractDominantAccent(bmp: Bitmap): Int {
        if (bmp.isRecycled) return 0
        var tempSoft: Bitmap? = null
        return try {
            val readable = if (bmp.config == Bitmap.Config.HARDWARE) {
                bmp.copy(Bitmap.Config.ARGB_8888, false)?.also { tempSoft = it } ?: return 0
            } else {
                bmp
            }
            val w = readable.width
            val h = readable.height
            if (w <= 0 || h <= 0) return 0
            synchronized(accentHsvBuf) {
                var bestColor = 0
                var bestScore = 0f
                val stepX = (w / 16).coerceAtLeast(1)
                val stepY = (h / 16).coerceAtLeast(1)
                var y = stepY / 2
                while (y < h) {
                    var x = stepX / 2
                    while (x < w) {
                        val px = readable.getPixel(x, y)
                        val alpha = Color.alpha(px)
                        if (alpha >= 140) {
                            Color.colorToHSV(px, accentHsvBuf)
                            val sat = accentHsvBuf[1]
                            val value = accentHsvBuf[2]
                            if (sat >= 0.18f && value >= 0.16f) {
                                val score = sat * (0.45f + 0.55f * value)
                                if (score > bestScore) {
                                    bestScore = score
                                    bestColor = px or 0xFF000000.toInt()
                                }
                            }
                        }
                        x += stepX
                    }
                    y += stepY
                }
                bestColor
            }
        } catch (_: Throwable) {
            0
        } finally {
            val t = tempSoft
            if (t != null && !t.isRecycled) {
                t.recycle()
            }
        }
    }
}
