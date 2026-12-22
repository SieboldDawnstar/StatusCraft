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
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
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
import java.util.Locale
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
    val isTestDemo: Boolean = false,
    val isSystemEvent: Boolean = false,
    val systemEventType: String = "", // "charging" | "bluetooth" | "ringer" | "flashlight"
    val progressFraction: Float = -1f, // 0f..1f optional ring progress
    val badgeText: String = "",
    val autoHideOverrideMs: Long = 0L
)

class StatusCraftNotificationListener : NotificationListenerService() {
    companion object {
        private const val MAX_ICONS = 5
        private const val RAW_ICON_PX = 96
        private const val ICON_PX = 64
        private const val FLAG_PROMOTED_ONGOING = 0x40000
        private const val REFRESH_DEBOUNCE_MS = 140L
        private const val REFRESH_MAX_WAIT_MS = 450L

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

        internal fun isSamsungSportsProxyPackage(pkg: String): Boolean {
            val p = pkg.lowercase()
            return p == "com.samsung.android.app.aodservice" ||
                p == "com.samsung.android.smartsuggestions" ||
                p == "com.google.android.as" ||
                p == "com.android.systemui"
        }

        private fun isSafeToLaunchPendingIntentForPill(
            pi: PendingIntent,
            isSports: Boolean,
            isProxySports: Boolean
        ): Boolean {
            if (!isSports && !isProxySports) return true
            val creator = try {
                pi.creatorPackage?.lowercase().orEmpty()
            } catch (_: Throwable) {
                ""
            }
            // Samsung AlwaysOnDisplay / Smart Suggestions / SystemUI Now Bar sports notifications
            // attach an Activity PendingIntent that opens AOD's "Sports from Google" toggle screen
            // (or an internal broadcast) instead of the live game. Never launch proxy-owned PIs.
            if (isSamsungSportsProxyPackage(creator)) {
                return false
            }
            if (isProxySports && creator.isBlank()) {
                return false
            }
            val isAct = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                try {
                    pi.isActivity
                } catch (_: Throwable) {
                    true
                }
            } else {
                true
            }
            return isAct
        }

        private fun openSportsMatchFallback(
            context: Context,
            sports: LiveSportsScore?,
            fallbackTitle: String = ""
        ): Boolean {
            val t1 = sports?.team1Name?.ifBlank { sports.team1Abbrev }?.trim().orEmpty()
            val t2 = sports?.team2Name?.ifBlank { sports.team2Abbrev }?.trim().orEmpty()
            val matchup = when {
                t1.isNotBlank() && t2.isNotBlank() -> "$t1 vs $t2"
                t1.isNotBlank() -> t1
                t2.isNotBlank() -> t2
                else -> fallbackTitle.trim()
            }
            val mid = sports?.kgMid?.trim().orEmpty()
            val hasKgMid = mid.startsWith("/g/") || mid.startsWith("/m/")
            val baseQuery = listOf(sports?.leagueText?.trim().orEmpty(), matchup)
                .filter { it.isNotBlank() }
                .joinToString(" ")
            val query = when {
                baseQuery.isBlank() -> "live sports scores"
                baseQuery.contains("score", ignoreCase = true) -> baseQuery
                else -> "$baseQuery score"
            }
            val url = buildString {
                append("https://www.google.com/search?q=")
                append(Uri.encode(query))
                if (hasKgMid) {
                    append("&kgmid=")
                    append(Uri.encode(mid))
                }
            }
            return try {
                val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(viewIntent)
                true
            } catch (_: Throwable) {
                try {
                    val googleLaunch = context.packageManager
                        .getLaunchIntentForPackage("com.google.android.googlequicksearchbox")
                    if (googleLaunch != null) {
                        googleLaunch.addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                        )
                        context.startActivity(googleLaunch)
                        true
                    } else {
                        false
                    }
                } catch (_: Throwable) {
                    false
                }
            }
        }

        fun openActiveLivePill(context: Context): Boolean {
            val pill = activeLivePill ?: return false
            val isSports = pill.category == LivePillCategory.SPORTS
            val isProxySports = isSports && isSamsungSportsProxyPackage(pill.packageName)

            val pi = pill.contentIntent
            if (pi != null &&
                isSafeToLaunchPendingIntentForPill(pi, isSports, isProxySports) &&
                sendPendingIntentAllowingBal(context, pi)
            ) {
                return true
            }
            if (isSports && openSportsMatchFallback(
                    context = context,
                    sports = pill.sportsScore,
                    fallbackTitle = pill.cardTitle.ifBlank { pill.text }
                )
            ) {
                return true
            }
            val firstActionPi = pill.actions.firstOrNull()?.intent
            if (!isSports &&
                firstActionPi != null &&
                isSafeToLaunchPendingIntentForPill(firstActionPi, isSports, isProxySports) &&
                sendPendingIntentAllowingBal(context, firstActionPi)
            ) {
                return true
            }
            if (pill.packageName.isNotBlank() &&
                !isSamsungSportsProxyPackage(pill.packageName)
            ) {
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

        fun emitSystemIslandEvent(event: IslandAlertEvent) {
            notifyIslandAlert(event)
        }

        fun buildTestSystemEvent(context: Context, eventType: String): IslandAlertEvent {
            val now = SystemClock.elapsedRealtime()
            return when (eventType) {
                "charging" -> IslandAlertEvent(
                    key = "sys_event:charging:$now",
                    packageName = context.packageName,
                    appName = "Battery",
                    appIcon = null,
                    smallIcon = null,
                    senderAvatar = null,
                    accentColor = Color.parseColor("#22C55E"),
                    title = "Super Fast Charging",
                    body = "45W · 84% charged",
                    subText = "45W",
                    isTestDemo = true,
                    isSystemEvent = true,
                    systemEventType = "charging",
                    progressFraction = 0.84f,
                    badgeText = "84%",
                    autoHideOverrideMs = 3600L
                )
                "bluetooth" -> IslandAlertEvent(
                    key = "sys_event:bluetooth:$now",
                    packageName = context.packageName,
                    appName = "Bluetooth",
                    appIcon = null,
                    smallIcon = null,
                    senderAvatar = null,
                    accentColor = Color.parseColor("#38BDF8"),
                    title = "Galaxy Buds3 Pro",
                    body = "Connected · 92% battery",
                    subText = "Connected",
                    isTestDemo = true,
                    isSystemEvent = true,
                    systemEventType = "bluetooth",
                    progressFraction = 0.92f,
                    badgeText = "92%",
                    autoHideOverrideMs = 3600L
                )
                else -> IslandAlertEvent(
                    key = "sys_event:ringer:$now",
                    packageName = context.packageName,
                    appName = "Sound",
                    appIcon = null,
                    smallIcon = null,
                    senderAvatar = null,
                    accentColor = Color.parseColor("#F59E0B"),
                    title = "Vibrate",
                    body = "Ringer switched to Vibrate",
                    subText = "Sound Mode",
                    isTestDemo = true,
                    isSystemEvent = true,
                    systemEventType = "ringer",
                    progressFraction = -1f,
                    badgeText = "Vibrate",
                    autoHideOverrideMs = 2600L
                )
            }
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

        private const val SPORTS_DISMISS_TTL_MS = 6L * 60L * 60L * 1000L
        private const val MAX_DISMISSED_SPORTS_ENTRIES = 64
        private val dismissedSportsUntilMs = ConcurrentHashMap<String, Long>()

        private fun isPlaceholderTeamCodeStatic(abbrev: String): Boolean =
            abbrev.isBlank() || abbrev.equals("AWAY", ignoreCase = true) || abbrev.equals("HOME", ignoreCase = true)

        private fun buildSportsDismissTokens(pill: LiveNotificationPill): List<String> {
            val tokens = ArrayList<String>(6)
            if (pill.notificationKey.isNotBlank()) {
                tokens.add("key:${pill.notificationKey}")
            }
            for (k in pill.mergedNotificationKeys) {
                if (k.isNotBlank()) tokens.add("key:$k")
            }
            var hasStructuredMatchId = false
            val sp = pill.sportsScore
            if (sp != null) {
                if (sp.kgMid.isNotBlank()) {
                    tokens.add("mid:${sp.kgMid}")
                    hasStructuredMatchId = true
                }
                if (!isPlaceholderTeamCodeStatic(sp.team1Abbrev) && !isPlaceholderTeamCodeStatic(sp.team2Abbrev)) {
                    val pair = listOf(
                        sp.team1Abbrev.trim().uppercase(Locale.US),
                        sp.team2Abbrev.trim().uppercase(Locale.US)
                    ).sorted()
                    tokens.add("teams:${pair[0]}_${pair[1]}")
                    hasStructuredMatchId = true
                }
            }
            if (!hasStructuredMatchId) {
                val fallback = (pill.cardTitle.ifBlank { pill.text }).trim().lowercase(Locale.US)
                if (fallback.isNotBlank()) {
                    tokens.add("title:${pill.packageName.lowercase(Locale.US)}:$fallback")
                }
            }
            return tokens
        }

        private fun pruneExpiredDismissedSports(nowMs: Long) {
            val it = dismissedSportsUntilMs.entries.iterator()
            while (it.hasNext()) {
                if (it.next().value <= nowMs) {
                    it.remove()
                }
            }
            if (dismissedSportsUntilMs.size > MAX_DISMISSED_SPORTS_ENTRIES) {
                val overflow = dismissedSportsUntilMs.size - MAX_DISMISSED_SPORTS_ENTRIES
                val oldestKeys = dismissedSportsUntilMs.entries
                    .sortedBy { it.value }
                    .take(overflow)
                    .map { it.key }
                for (k in oldestKeys) {
                    dismissedSportsUntilMs.remove(k)
                }
            }
        }

        private fun recordSportsPillDismissed(pill: LiveNotificationPill, extraKey: String? = null) {
            val now = SystemClock.elapsedRealtime()
            pruneExpiredDismissedSports(now)
            val expireAt = now + SPORTS_DISMISS_TTL_MS
            for (token in buildSportsDismissTokens(pill)) {
                dismissedSportsUntilMs[token] = expireAt
            }
            if (!extraKey.isNullOrBlank()) {
                dismissedSportsUntilMs["key:$extraKey"] = expireAt
            }
        }

        internal fun isSportsKeyDismissed(key: String?): Boolean {
            if (key.isNullOrBlank() || dismissedSportsUntilMs.isEmpty()) return false
            val token = "key:$key"
            val until = dismissedSportsUntilMs[token] ?: return false
            if (until <= SystemClock.elapsedRealtime()) {
                dismissedSportsUntilMs.remove(token, until)
                return false
            }
            return true
        }

        private fun isSportsPillDismissed(pill: LiveNotificationPill): Boolean {
            if (pill.category != LivePillCategory.SPORTS || dismissedSportsUntilMs.isEmpty()) return false
            val now = SystemClock.elapsedRealtime()
            for (token in buildSportsDismissTokens(pill)) {
                val until = dismissedSportsUntilMs[token] ?: continue
                if (until <= now) {
                    dismissedSportsUntilMs.remove(token, until)
                } else {
                    return true
                }
            }
            return false
        }

        fun dismissLiveSportsPill(pill: LiveNotificationPill): Boolean {
            if (pill.category != LivePillCategory.SPORTS) return false
            recordSportsPillDismissed(pill)
            val svc = instanceRef?.get()
            if (svc != null && isConnected) {
                return svc.handleUserDismissLiveSportsPill(pill)
            }
            val current = activeLivePills
            val remaining = current.filterNot { candidate ->
                candidate.notificationKey == pill.notificationKey || isSportsPillDismissed(candidate)
            }
            val stamped = remaining.mapIndexed { idx, p ->
                p.copy(stackIndex = idx, stackCount = remaining.size)
            }
            activeLivePills = stamped
            activeLivePill = stamped.firstOrNull()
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

    private data class ExtractedLogoCandidate(
        val bitmap: Bitmap,
        val viewIdName: String = "",
        val contentDescription: String = "",
        val nearbyText: String = "",
        val layoutSizePx: Int = 0,
        val sourceWidth: Int = 0,
        val sourceHeight: Int = 0,
        val isResourceOrVector: Boolean = false,
        val isMonochrome: Boolean = false,
        val colorBuckets: Int = 0,
        val fingerprint: Long = 0L,
        val orderIndex: Int = 0,
        val parentIdentity: Int = 0,
        val grandParentIdentity: Int = 0
    )

    private data class RemoteViewsLiveInfo(
        val chrono: RemoteViewsChronoInfo?,
        val texts: List<String>,
        val perViewTexts: List<List<String>> = emptyList(),
        val contentDescriptions: List<String> = emptyList(),
        val images: List<Bitmap> = emptyList(),
        val perViewLogos: List<List<ExtractedLogoCandidate>> = emptyList()
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val appIconCache = LruCache<String, Bitmap>(48)
    private val smallIconResCache = LruCache<String, Bitmap>(48)
    private val missingAppIconPackages = ConcurrentHashMap.newKeySet<String>()
    private val appAccentCache = LruCache<String, Int>(128)
    private val appLabelCache = LruCache<String, String>(128)
    private val pkgContextCache = LruCache<String, Context>(32)
    private val sportsDiagCache = ConcurrentHashMap<String, String>()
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
    @Volatile
    private var lastDisplayOffOrDoze: Boolean = false
    private var firstDirtyRefreshElapsedMs: Long = 0L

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
            val offOrDoze = isDisplayOffOrDozeNow()
            val wokeUp = lastDisplayOffOrDoze && !offOrDoze
            lastDisplayOffOrDoze = offOrDoze
            // Ignore LTPO VRR refresh-rate changes while already awake unless a refresh is pending.
            if (!offOrDoze && (wokeUp || pendingRefreshWhenDisplayOn)) {
                scheduleRefresh(40L)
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
        firstDirtyRefreshElapsedMs = 0L
        if (!isConnected) return@Runnable
        val offOrDoze = isDisplayOffOrDozeNow()
        lastDisplayOffOrDoze = offOrDoze
        if (offOrDoze) {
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
            if (lastDisplayOffOrDoze) {
                pendingRefreshWhenDisplayOn = true
                return
            }
            syncActiveMediaSessionsIfNeeded(force = true)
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
        lastDisplayOffOrDoze = isDisplayOffOrDozeNow()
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
        overflowCount = 0
        notifyListeners()
        fallbackRecordIconBmp = null
        fallbackLiveDotIconBmp = null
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
        synchronized(pkgContextCache) { pkgContextCache.evictAll() }
        sportsDiagCache.clear()
        SportsTeamLogoResolver.clearMemoryCache()
    }

    private fun getCachedPackageContext(pkg: String?): Context {
        val cleanPkg = pkg?.trim().orEmpty()
        if (cleanPkg.isEmpty() || cleanPkg == packageName) return this
        synchronized(pkgContextCache) {
            pkgContextCache.get(cleanPkg)?.let { return it }
        }
        val created = try {
            createPackageContext(cleanPkg, Context.CONTEXT_IGNORE_SECURITY)
        } catch (_: Throwable) {
            try {
                createPackageContext(cleanPkg, 0)
            } catch (_: Throwable) {
                null
            }
        }
        if (created != null) {
            synchronized(pkgContextCache) {
                pkgContextCache.put(cleanPkg, created)
            }
            return created
        }
        return this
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
            sportsDiagCache.remove(removedKey)
            notifyIslandDismiss(removedKey)
        }
    }

    private fun maybeEmitIslandAlert(sbn: StatusBarNotification) {
        if (!dynamicIslandEnabled || islandAlertListeners.isEmpty()) return
        if (isDisplayOffOrDozeNow()) return
        val pkg = sbn.packageName?.trim().orEmpty()
        if (pkg.isEmpty() || pkg == packageName) return
        if (isSportsKeyDismissed(sbn.key)) return
        if (isIslandPackageMuted(pkg)) return
        if (isSyntheticSamsungMediaProxy(sbn) || isScreenRecordingNotification(sbn)) return
        if (pkg.equals("com.samsung.android.app.aodservice", ignoreCase = true)) return
        val notif = sbn.notification ?: return
        if (hasSamsungNowBarExtras(notif.extras)) return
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
        if (lastDisplayOffOrDoze && delayMs > 0L) {
            pendingRefreshWhenDisplayOn = true
            firstDirtyRefreshElapsedMs = 0L
            mainHandler.removeCallbacks(refreshRunnable)
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (firstDirtyRefreshElapsedMs == 0L) {
            firstDirtyRefreshElapsedMs = now
        }
        val remainingMaxWait = (REFRESH_MAX_WAIT_MS - (now - firstDirtyRefreshElapsedMs)).coerceAtLeast(0L)
        val effectiveDelay = minOf(delayMs.coerceAtLeast(0L), remainingMaxWait)
        mainHandler.removeCallbacks(refreshRunnable)
        if (effectiveDelay <= 0L) {
            mainHandler.post(refreshRunnable)
        } else {
            mainHandler.postDelayed(refreshRunnable, effectiveDelay)
        }
    }

    private fun attachMediaSessionObserver() {
        if (mediaListenerAttached) return
        var mgr: MediaSessionManager? = null
        var listenerAdded = false
        try {
            mgr = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
            val comp = ComponentName(this, StatusCraftNotificationListener::class.java)
            mgr.addOnActiveSessionsChangedListener(activeSessionsListener, comp, mainHandler)
            listenerAdded = true
            mediaSessionManager = mgr
            mediaListenerAttached = true
            syncMediaControllers(mgr.getActiveSessions(comp))
        } catch (_: Throwable) {
            if (listenerAdded && mgr != null) {
                try {
                    mgr.removeOnActiveSessionsChangedListener(activeSessionsListener)
                } catch (_: Throwable) {
                }
            }
            mediaSessionManager = null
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
        mediaSessionManager = null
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

    private fun syncActiveMediaSessionsIfNeeded(force: Boolean = false) {
        if (!mediaListenerAttached) {
            attachMediaSessionObserver()
            return
        }
        if (!force) return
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

    private fun handleUserDismissLiveSportsPill(pill: LiveNotificationPill): Boolean {
        val keysToCancel = LinkedHashSet<String>()
        if (pill.notificationKey.isNotBlank()) keysToCancel.add(pill.notificationKey)
        for (k in pill.mergedNotificationKeys) {
            if (k.isNotBlank()) keysToCancel.add(k)
        }
        for (key in keysToCancel) {
            try {
                cancelNotification(key)
            } catch (_: Throwable) {
            }
        }

        val currentPills = activeLivePills
        val removedIdx = currentPills.indexOfFirst { it.notificationKey == pill.notificationKey }
        val remaining = currentPills.filterNot { candidate ->
            candidate.notificationKey == pill.notificationKey || isSportsPillDismissed(candidate)
        }
        val stamped = remaining.mapIndexed { idx, p ->
            p.copy(stackIndex = idx, stackCount = remaining.size)
        }
        val nextSelected = if (stamped.isEmpty()) {
            selectedLivePillKey = null
            null
        } else {
            val targetIdx = if (removedIdx >= 0) removedIdx.coerceAtMost(stamped.lastIndex) else 0
            selectedLivePillKey = stamped[targetIdx].notificationKey
            stamped[targetIdx]
        }
        activeLivePills = stamped
        activeLivePill = nextSelected
        notifyListeners()
        scheduleRefresh(150L)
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
            val targetCtx = getCachedPackageContext(sbn.packageName)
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
        // Reject Samsung Now Bar / Google Ambient Data internal entity IDs & payloads
        // e.g. "SPORTS:/g/11zwpn5mbl:1797637269831062:59381144:-2112529204"
        // or "ambientData:sportsScore:/g/11zwpn5mbl"
        if (cleaned.contains("ambientdata:") ||
            cleaned.contains("sportsscore:") ||
            cleaned.startsWith("sports:") ||
            cleaned.contains(":/g/") ||
            cleaned.contains(":/m/") ||
            Regex("(?:^|[^a-z0-9])/[gm]/[a-z0-9_]{5,}(?:$|[^a-z0-9])").containsMatchIn(cleaned)
        ) {
            return true
        }
        // Reject colon-delimited machine tokens/hashes without spaces (e.g. TYPE:ID:123456:-987654)
        if (!raw.contains(' ') && raw.count { it == ':' } >= 2 && !Regex("^\\d{1,2}:\\d{2}:\\d{2}$").matches(raw)) {
            return true
        }
        if (Regex(":-?\\d{6,}").containsMatchIn(raw)) {
            return true
        }
        // Reject internal snake_case provider slugs (e.g. "google_sports", "nowbar_card")
        if (!raw.contains(' ') && raw.contains('_') && raw.all { it.isLowerCase() || it.isDigit() || it == '_' }) {
            return true
        }
        // Reject package names, URLs, URIs, or raw JSON payloads
        if (!raw.contains(' ') && raw.count { it == '.' } >= 2 && (cleaned.startsWith("com.") || cleaned.startsWith("android.") || cleaned.startsWith("org."))) {
            return true
        }
        if (cleaned.startsWith("http://") ||
            cleaned.startsWith("https://") ||
            cleaned.startsWith("content://") ||
            cleaned.startsWith("android-app://") ||
            cleaned.startsWith("intent://") ||
            cleaned.startsWith("urn:")
        ) {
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

    private fun isGoogleOrSamsungSportsHost(pkg: String): Boolean {
        val p = pkg.lowercase()
        return p == "com.google.android.googlequicksearchbox" ||
            p == "com.samsung.android.smartsuggestions" ||
            p == "com.google.android.as" ||
            p == "com.samsung.android.app.aodservice" ||
            p == "com.android.systemui"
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
            p.contains("tntsports") ||
            p.contains("365scores") ||
            p.contains("onefootball") ||
            p.contains("eurosport") ||
            p.contains("sportsalerts") ||
            p.contains("lunosoftware") ||
            p.contains("realsports") ||
            p.contains("actionnetwork") ||
            p.contains("bundesliga") ||
            p.contains("premierleague") ||
            p.contains("formula1") ||
            p.contains("pgatour") ||
            p.contains("sleeperbot") ||
            p.contains("draftkings") ||
            p.contains("fanduel") ||
            p.contains("mlbam") ||
            p.contains(".mlb.") ||
            p.contains(".nba.") ||
            p.contains(".nfl.") ||
            p.contains(".nhl.") ||
            p.contains(".wnba.") ||
            p.contains(".mls.") ||
            p.contains("cricbuzz") ||
            p.contains("espncricinfo") ||
            p.contains("dazn") ||
            p.contains("theathletic") ||
            p.endsWith(".sports") ||
            p.contains(".sports.")
    }

    private fun isDefinitelyNonSportsPackage(pkg: String): Boolean {
        val p = pkg.lowercase()
        if (p.isBlank()) return false
        return p == "com.google.android.gm" ||
            p.startsWith("com.microsoft.office.outlook") ||
            p.startsWith("com.samsung.android.email") ||
            p.contains(".email") ||
            p.contains(".mail") ||
            p.contains("protonmail") ||
            p.contains("bluemail") ||
            p.contains("thunderbird") ||
            p.contains("k9") ||
            p == "com.google.android.apps.messaging" ||
            p == "com.samsung.android.messaging" ||
            p.startsWith("com.whatsapp") ||
            p.startsWith("org.telegram") ||
            p.startsWith("com.discord") ||
            p.startsWith("com.slack") ||
            p.startsWith("com.facebook.orca") ||
            p.startsWith("com.facebook.katana") ||
            p.startsWith("com.instagram.") ||
            p.startsWith("com.snapchat.") ||
            p.startsWith("org.thoughtcrime.securesms") ||
            p.startsWith("com.microsoft.teams") ||
            p.startsWith("com.google.android.apps.dynamite") ||
            p.startsWith("com.amazon.") ||
            p.startsWith("com.ups.") ||
            p.startsWith("com.fedex.") ||
            p.startsWith("com.usps.") ||
            p.startsWith("com.dhl.") ||
            p.startsWith("com.shopify.arrive") ||
            p.startsWith("com.aftership.") ||
            p.contains("parcel") ||
            p.contains("tracking") ||
            p.startsWith("com.ebay.") ||
            p.startsWith("com.walmart.") ||
            p.startsWith("com.target.") ||
            p.startsWith("com.bestbuy.") ||
            p.startsWith("com.samsung.ecomm") ||
            p.startsWith("com.uber") ||
            p.startsWith("me.lyft.") ||
            p.startsWith("com.dd.doordash") ||
            p.startsWith("com.grubhub") ||
            p.startsWith("com.instacart") ||
            p.startsWith("com.postmates") ||
            p.startsWith("com.deliveroo") ||
            p.startsWith("com.tinder") ||
            p.startsWith("com.bumble") ||
            p.startsWith("co.hinge") ||
            p.startsWith("com.paypal.") ||
            p.startsWith("com.venmo") ||
            p.startsWith("com.squareup.cash") ||
            p.startsWith("com.google.android.calendar") ||
            p.startsWith("com.samsung.android.calendar") ||
            p.startsWith("com.google.android.keep") ||
            p.startsWith("com.samsung.android.app.notes") ||
            p == "com.sec.android.daemonapp"
    }

    private fun hasNonSportsNowBarCue(channel: String, tag: String, combinedLower: String): Boolean {
        val nonSportsWords = listOf(
            "weather", "forecast", "finance", "stock", "flight", "boarding",
            "commute", "traffic", "navigation", "maps", "timer", "stopwatch",
            "alarm", "voice_record", "screen_record", "delivery", "rideshare",
            "uber", "lyft", "doordash", "instacart", "workout", "interpreter",
            "translate", "calendar", "reminder",
            "shipped", "shipping", "shipment", "package", "parcel", "tracking",
            "your order", "order #", "order has", "out for delivery",
            "estimated delivery", "after delivery", "arriving", "courier",
            "usps", "fedex", "dhl", "amazon", "invoice", "receipt", "refund",
            "statement", "payment", "verification code", "security code",
            "one-time", "unsubscribe", "inbox", "business days", "days after",
            "samsung account"
        )
        return nonSportsWords.any { w ->
            channel.contains(w) || tag.contains(w) || combinedLower.contains(w)
        }
    }

    private fun hasDisqualifyingNonSportsActions(notif: Notification?): Boolean {
        val actions = notif?.actions ?: return false
        val badActionLabels = setOf(
            "archive", "mark as read", "mark read", "reply", "reply all",
            "forward", "unsubscribe", "track", "track package", "track order",
            "track delivery", "view order", "snooze", "call driver", "contact driver",
            "tip driver", "rate trip", "delete"
        )
        for (a in actions) {
            if (a == null) continue
            if (!a.remoteInputs.isNullOrEmpty()) return true
            val title = a.title?.toString()?.trim()?.lowercase().orEmpty()
            if (title in badActionLabels) return true
        }
        return false
    }

    private fun isDefinitelyNonSportsNotification(
        sbn: StatusBarNotification,
        notif: Notification?,
        extras: Bundle?,
        extraTextLower: String = ""
    ): Boolean {
        val pkg = sbn.packageName?.lowercase().orEmpty()
        if (isDefinitelyNonSportsPackage(pkg)) return true

        val isKnownSports = isKnownSportsPackage(pkg)
        if (!isKnownSports) {
            val cat = notif?.category?.lowercase().orEmpty()
            if (cat == Notification.CATEGORY_EMAIL ||
                cat == Notification.CATEGORY_MESSAGE ||
                cat == Notification.CATEGORY_SOCIAL ||
                cat == Notification.CATEGORY_CALL ||
                cat == Notification.CATEGORY_TRANSPORT ||
                cat == Notification.CATEGORY_ALARM ||
                cat == Notification.CATEGORY_REMINDER ||
                cat == Notification.CATEGORY_EVENT ||
                cat == Notification.CATEGORY_PROMO ||
                cat == Notification.CATEGORY_ERROR ||
                cat == Notification.CATEGORY_SYSTEM ||
                cat == Notification.CATEGORY_NAVIGATION ||
                cat == "stopwatch" ||
                cat == "workout" ||
                cat == "location_sharing" ||
                cat == "delivery" ||
                cat == "rideshare"
            ) {
                return true
            }
            if (hasDisqualifyingNonSportsActions(notif)) return true
        }

        val channel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notif?.channelId?.lowercase().orEmpty()
        } else {
            ""
        }
        val tag = sbn.tag?.lowercase().orEmpty()
        val combinedLower = buildString {
            extras?.getCharSequence(Notification.EXTRA_TITLE)?.let { append(it).append(' ') }
            extras?.getCharSequence(Notification.EXTRA_TEXT)?.let { append(it).append(' ') }
            extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.let { append(it).append(' ') }
            extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.let { append(it).append(' ') }
            notif?.tickerText?.let { append(it).append(' ') }
            if (extraTextLower.isNotBlank()) append(extraTextLower)
        }.lowercase()
        if (hasNonSportsNowBarCue(channel, tag, combinedLower)) return true
        return false
    }

    private val nonSportsRangeWords = setOf(
        "days", "day", "hours", "hour", "hrs", "hr", "mins", "min", "minutes", "minute",
        "seconds", "second", "secs", "sec", "weeks", "week", "months", "month", "years", "year",
        "am", "pm", "items", "item", "pages", "page", "percent", "pct", "dollars", "usd", "eur", "gbp",
        "account", "order", "orders", "delivery", "shipping", "shipped", "tracking", "package", "parcel",
        "business", "working", "approx", "about", "around", "within", "between", "from", "after",
        "before", "until", "through", "ages", "age", "steps", "miles", "mi", "km", "feet", "ft",
        "inches", "lbs", "oz", "kg", "mg", "gb", "mb", "kb", "degrees", "room", "rooms", "unit",
        "units", "suite", "apt", "box", "code", "pin", "zip", "ext", "line", "lines", "version",
        "part", "chapter", "section", "size", "sizes", "pack", "count", "qty", "number", "no", "num",
        "id", "ref", "invoice", "receipt", "total", "save", "off", "discount", "up", "to", "of",
        "in", "on", "at", "for", "the", "your", "our", "my", "his", "her", "their", "this", "that",
        "with", "per", "each", "est", "eta", "arriving", "takes", "allow", "please", "valid",
        "expires", "open", "closed", "mon", "tue", "wed", "thu", "fri", "sat", "sun",
        "jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec"
    )

    private fun looksLikeSportsTextCue(text: String): Boolean {
        val clean = text.trim()
        if (clean.length < 3) return false
        val low = clean.lowercase()
        // Reject obvious non-score clock strings like "12:34 PM"
        if (Regex("^\\d{1,2}:\\d{2}(\\s*(am|pm))?$").matches(low)) return false
        // Reject obvious shipping / time-range / email prose
        if (hasNonSportsNowBarCue("", "", low)) return false

        val teamScorePairRe = Regex("\\b([a-z]{2,14})\\s+\\d{1,3}\\s*[-–—,]\\s*([a-z]{2,14})\\s+\\d{1,3}\\b")
        for (m in teamScorePairRe.findAll(low)) {
            val w1 = m.groupValues[1]
            val w2 = m.groupValues[2]
            if (w1 !in nonSportsRangeWords && w2 !in nonSportsRangeWords) {
                return true
            }
        }
        val flankedScoreRe = Regex("\\b([a-z]{2,14})\\s+\\d{1,3}\\s*[-–—]\\s*\\d{1,3}\\s+([a-z]{2,14})\\b")
        for (m in flankedScoreRe.findAll(low)) {
            val w1 = m.groupValues[1]
            val w2 = m.groupValues[2]
            if (w1 !in nonSportsRangeWords && w2 !in nonSportsRangeWords) {
                return true
            }
        }
        if (Regex("\\b(beat|beats|defeat|defeats|def\\.|lead|leads|leading|trail|trails|trailing|top|tops|edge|edges|rout|routs|tie|ties|tied|win|wins|won|over)\\b").containsMatchIn(low) &&
            Regex("\\b\\d{1,3}\\s*[-–—]\\s*\\d{1,3}\\b").containsMatchIn(low)
        ) {
            return true
        }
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
        val groupKey = sbn.groupKey?.lowercase().orEmpty()
        val notifGroup = notif?.group?.lowercase().orEmpty()

        val probeTitle = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val probeText = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val probeBigText = extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val probeSub = extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
        val probeTicker = notif?.tickerText?.toString().orEmpty()
        val probePrimary = extras?.getCharSequence("android.ongoingActivityNoti.nowbarPrimaryInfo")?.toString()
            ?: extras?.getCharSequence("android.ongoingActivityNoti.primaryInfo")?.toString().orEmpty()
        val probeSecondary = extras?.getCharSequence("android.ongoingActivityNoti.nowbarSecondaryInfo")?.toString()
            ?: extras?.getCharSequence("android.ongoingActivityNoti.secondaryInfo")?.toString().orEmpty()
        val probeChip = extras?.getCharSequence("android.ongoingActivityNoti.chipExpandedText")?.toString()
            ?: extras?.getCharSequence("android.ongoingActivityNoti.chipText")?.toString().orEmpty()
        val combinedProbe = "$probeTitle $probeText $probeBigText $probeSub $probeTicker $probePrimary $probeSecondary $probeChip"
        val combinedLower = combinedProbe.lowercase()

        // Layer 1: Hard block emails, messaging, shipping/package tracking, delivery, shopping, etc.
        if (isDefinitelyNonSportsNotification(sbn, notif, extras, combinedLower)) return false

        // Layer 2a: Known dedicated sports apps
        if (isKnownSportsPackage(pkg)) return true

        val isGoogleOrSamsungHost = isGoogleOrSamsungSportsHost(pkg)

        // Check explicit sports metadata (avoiding generic "match" or internal "score" keys on unrelated apps)
        val hasExplicitSportsChannel = channel.contains("sport") ||
            channel.contains("live_game") ||
            channel.contains("pinned_game") ||
            channel.contains("scoreboard") ||
            (isGoogleOrSamsungHost && channel.contains("score"))
        if (hasExplicitSportsChannel) return true

        val hasExplicitSportsTagOrGroup = tag.contains("sport") ||
            key.contains("sport") ||
            tag.contains("pinned_game") ||
            tag.contains("live_game") ||
            tag.contains("scoreboard") ||
            groupKey.contains("sport") ||
            notifGroup.contains("sport") ||
            (isGoogleOrSamsungHost && (tag.contains("score") || key.contains("score") || groupKey.contains("score") || notifGroup.contains("score")))
        if (hasExplicitSportsTagOrGroup) return true
        if (extras != null) {
            for (k in extras.keySet()) {
                val lk = k.lowercase()
                if (lk.contains("sport") || (isGoogleOrSamsungHost && lk.contains("sportsscore"))) {
                    return true
                }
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
                    vs.contains("sportsscore:") ||
                    vs.contains("sports from google")
                ) {
                    return true
                }
            }
        }
        // Layer 2b: Google Sports & Samsung Now Bar hosts — allow verified Now Bar / text-cue matches
        if (isGoogleOrSamsungHost) {
            if (hasSamsungNowBarExtras(extras) && !hasNonSportsNowBarCue(channel, tag, combinedLower)) {
                return true
            }
            if (looksLikeSportsTextCue(combinedProbe) && !hasNonSportsNowBarCue(channel, tag, combinedLower)) {
                return true
            }
        }
        // Arbitrary unknown third-party apps must never be promoted to Live Sports purely from
        // incidental hyphenated numbers (e.g. "15 - 45 days") in body prose.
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

    private fun readChronometerStartedFlag(@Suppress("UNUSED_PARAMETER") chrono: Chronometer): Boolean? {
        // Chronometer.mStarted is a blocked private API on targetSdk 37+; rely on base/countdown heuristics instead.
        return null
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

    private data class LogoBitmapAnalysis(
        val bitmap: Bitmap,
        val sourceWidth: Int,
        val sourceHeight: Int,
        val isMonochrome: Boolean,
        val colorBuckets: Int,
        val fingerprint: Long
    )

    private fun analyzeLogoBitmap(src: Bitmap?): LogoBitmapAnalysis? {
        if (src == null || src.isRecycled) return null
        if (src.width < 14 || src.height < 14) return null
        val aspect = maxOf(src.width.toFloat() / src.height.toFloat(), src.height.toFloat() / src.width.toFloat())
        if (aspect > 2.2f) return null
        val bmp = scaleBitmapCapped(src, 96) ?: return null
        val w = bmp.width
        val h = bmp.height
        if (w < 12 || h < 12) return null
        var opaquePixels = 0
        var coloredPixels = 0
        val colorBuckets = HashSet<Int>(16)
        var fingerprint = 1125899906842597L
        val grid = 12
        val stepX = (w / grid).coerceAtLeast(1)
        val stepY = (h / grid).coerceAtLeast(1)
        var y = stepY / 2
        while (y < h) {
            var x = stepX / 2
            while (x < w) {
                val px = bmp.getPixel(x, y)
                val a = Color.alpha(px)
                if (a > 40) {
                    opaquePixels++
                    val r = Color.red(px)
                    val g = Color.green(px)
                    val b = Color.blue(px)
                    val maxC = maxOf(r, g, b)
                    val minC = minOf(r, g, b)
                    val chroma = maxC - minC
                    if (chroma >= 26) {
                        coloredPixels++
                        // Quantize hue+brightness into buckets so anti-aliasing of one flat tint stays in ~1 bucket
                        val bucket = ((r / 52) shl 6) or ((g / 52) shl 3) or (b / 52)
                        colorBuckets.add(bucket)
                    }
                    val q = ((a / 64) shl 9) or ((r / 32) shl 6) or ((g / 32) shl 3) or (b / 32)
                    fingerprint = fingerprint * 31L + q
                } else {
                    fingerprint = fingerprint * 31L
                }
                x += stepX
            }
            y += stepY
        }
        if (opaquePixels < 6) return null
        // Anti-aliased white/gray/black sport icons (e.g. Google's football/basketball/soccer icon) have
        // almost zero chroma pixels (<8%) even though anti-aliasing creates many gray shades.
        val coloredPct = (coloredPixels * 100) / opaquePixels
        val isMonochrome = coloredPct < 8
        return LogoBitmapAnalysis(
            bitmap = bmp,
            sourceWidth = src.width,
            sourceHeight = src.height,
            isMonochrome = isMonochrome,
            colorBuckets = colorBuckets.size,
            fingerprint = fingerprint
        )
    }

    private fun renderCandidateLogoAnalysis(drawable: Drawable?): Pair<LogoBitmapAnalysis, Boolean>? {
        if (drawable == null) return null
        return try {
            val intrinsicW = drawable.intrinsicWidth
            val intrinsicH = drawable.intrinsicHeight
            if (intrinsicW in 1..11 && intrinsicH in 1..11) return null
            if (drawable is BitmapDrawable) {
                val src = drawable.bitmap
                val analysis = analyzeLogoBitmap(src) ?: return null
                return analysis to false
            }
            if (intrinsicW > 0 && intrinsicH > 0) {
                val aspect = maxOf(intrinsicW.toFloat() / intrinsicH.toFloat(), intrinsicH.toFloat() / intrinsicW.toFloat())
                if (aspect > 2.2f) return null
            }
            val size = 96
            val bmp = drawDrawableToSoftwareBitmap(drawable, size, size) ?: return null
            val analysis = analyzeLogoBitmap(bmp)
            if (analysis == null) {
                if (!bmp.isRecycled) bmp.recycle()
                return null
            }
            val srcW = if (intrinsicW > 0) intrinsicW else size
            val srcH = if (intrinsicH > 0) intrinsicH else size
            analysis.copy(sourceWidth = srcW, sourceHeight = srcH) to true
        } catch (_: Throwable) {
            null
        }
    }

    private fun resolveResourceEntryNameSafe(ctx: Context, viewId: Int): String {
        if (viewId == View.NO_ID || viewId == 0) return ""
        return try {
            ctx.resources.getResourceEntryName(viewId).lowercase(Locale.US)
        } catch (_: Throwable) {
            ""
        }
    }

    private fun collectNearbySiblingText(view: View): String {
        val parent = view.parent as? ViewGroup ?: return ""
        if (parent.childCount > 7) return ""
        val parts = mutableListOf<String>()
        for (i in 0 until parent.childCount) {
            val child = parent.getChildAt(i)
            if (child === view || child.visibility != View.VISIBLE) continue
            if (child is TextView) {
                val t = child.text?.toString()?.trim().orEmpty()
                if (t.isNotBlank() && !isPlaceholderOngoingText(t)) parts.add(t)
            } else if (child is ViewGroup && child.childCount <= 4) {
                for (j in 0 until child.childCount) {
                    val sub = child.getChildAt(j)
                    if (sub is TextView && sub.visibility == View.VISIBLE) {
                        val t = sub.text?.toString()?.trim().orEmpty()
                        if (t.isNotBlank() && !isPlaceholderOngoingText(t)) parts.add(t)
                    }
                }
            }
        }
        return parts.joinToString(" ").take(96)
    }

    private fun extractRemoteViewsActionsViaReflection(
        pkgCtx: Context,
        rv: RemoteViews,
        extractImages: Boolean,
        outTexts: MutableList<String>,
        outDescriptions: MutableList<String>,
        outLogos: MutableList<ExtractedLogoCandidate>,
        depth: Int = 0
    ) {
        if (depth > 4) return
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

            fun recurseNested(candidate: Any?) {
                when (candidate) {
                    is RemoteViews -> if (candidate !== rv) {
                        extractRemoteViewsActionsViaReflection(pkgCtx, candidate, extractImages, outTexts, outDescriptions, outLogos, depth + 1)
                    }
                    is Iterable<*> -> {
                        for (item in candidate) {
                            if (item is RemoteViews && item !== rv) {
                                extractRemoteViewsActionsViaReflection(pkgCtx, item, extractImages, outTexts, outDescriptions, outLogos, depth + 1)
                                if (outTexts.size >= 24 && outLogos.size >= 8) break
                            }
                        }
                    }
                    is Map<*, *> -> {
                        for (item in candidate.values) {
                            if (item is RemoteViews && item !== rv) {
                                extractRemoteViewsActionsViaReflection(pkgCtx, item, extractImages, outTexts, outDescriptions, outLogos, depth + 1)
                                if (outTexts.size >= 24 && outLogos.size >= 8) break
                            }
                        }
                    }
                }
            }

            // Unwrap Android 12+ sized RemoteViews and legacy landscape/portrait wrappers.
            // On Android 11+ (API 30+), ART strictly blocks reflection on mPortrait/mLandscape/mBitmaps/mNestedViews
            // (max-target-r / max-target-o), so only probe those fields on API < 30.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                recurseNested(getFieldAny(rv, "mPortrait"))
                recurseNested(getFieldAny(rv, "mLandscape"))
            }
            recurseNested(getFieldAny(rv, "mSizedRemoteViewses"))

            // Read Android RemoteViews.mBitmapCache.mBitmaps on API < 30 so BitmapReflectionAction (bitmapId)
            // can resolve parceled team logo bitmaps reliably without triggering ART hiddenapi denials on API 30+.
            val cachedBitmaps: List<Bitmap> = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                try {
                    val cache = getFieldAny(rv, "mBitmapCache")
                    val list = cache?.let { getFieldAny(it, "mBitmaps") as? List<*> }
                    list?.mapNotNull { it as? Bitmap }.orEmpty()
                } catch (_: Throwable) {
                    emptyList()
                }
            } else {
                emptyList()
            }

            val actions = getFieldAny(rv, "mActions") as? List<*>
            if (actions != null) {
                // Pre-collect contentDescriptions keyed by viewId so image actions inherit their accessibility label
                val descByViewId = HashMap<Int, String>()
                for (action in actions) {
                    if (action == null) continue
                    val m = (getFieldAny(action, "methodName") as? String)?.lowercase().orEmpty()
                    if (m == "setcontentdescription") {
                        val vid = (getFieldAny(action, "viewId") as? Int) ?: 0
                        val v = getFieldAny(action, "value") as? CharSequence
                        val clean = v?.toString()?.trim().orEmpty()
                        if (vid != 0 && clean.isNotBlank() && !isPlaceholderOngoingText(clean)) {
                            descByViewId[vid] = clean
                        }
                    }
                }

                for (action in actions) {
                    if (action == null) continue
                    // Unwrap ViewGroupActionAdd / nested RemoteViews on API < 30 (blocked by hiddenapi on API 30+)
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                        recurseNested(getFieldAny(action, "mNestedViews"))
                        recurseNested(getFieldAny(action, "mNestedView"))
                        recurseNested(getFieldAny(action, "nestedViews"))
                        recurseNested(getFieldAny(action, "mRemoteViews"))
                    }

                    val methodName = (getFieldAny(action, "methodName") as? String)?.lowercase().orEmpty()
                    val viewId = (getFieldAny(action, "viewId") as? Int) ?: 0
                    val bitmapId = (getFieldAny(action, "bitmapId") as? Int) ?: -1
                    val rawValue = getFieldAny(action, "value")
                        ?: getFieldAny(action, "bitmap")
                        ?: getFieldAny(action, "mBitmap")
                        ?: getFieldAny(action, "mIcon")
                        ?: getFieldAny(action, "icon")
                    val value = rawValue ?: if (bitmapId in cachedBitmaps.indices) cachedBitmaps[bitmapId] else null

                    when {
                        methodName == "settext" && value is CharSequence -> {
                            val clean = value.toString().trim()
                            if (clean.isNotBlank() && !isPlaceholderOngoingText(clean)) {
                                outTexts.add(clean)
                            }
                        }
                        methodName == "setcontentdescription" && value is CharSequence -> {
                            val clean = value.toString().trim()
                            if (clean.length in 2..220 && !isPlaceholderOngoingText(clean)) {
                                outDescriptions.add(clean)
                            }
                        }
                        extractImages && outLogos.size < 10 && (methodName == "setimagebitmap" || value is Bitmap) -> {
                            val analysis = analyzeLogoBitmap(value as? Bitmap)
                            if (analysis != null) {
                                outLogos.add(
                                    ExtractedLogoCandidate(
                                        bitmap = analysis.bitmap,
                                        viewIdName = resolveResourceEntryNameSafe(pkgCtx, viewId),
                                        contentDescription = descByViewId[viewId].orEmpty(),
                                        layoutSizePx = maxOf(analysis.sourceWidth, analysis.sourceHeight),
                                        sourceWidth = analysis.sourceWidth,
                                        sourceHeight = analysis.sourceHeight,
                                        isResourceOrVector = false,
                                        isMonochrome = analysis.isMonochrome,
                                        colorBuckets = analysis.colorBuckets,
                                        fingerprint = analysis.fingerprint,
                                        orderIndex = outLogos.size
                                    )
                                )
                            }
                        }
                        extractImages && outLogos.size < 10 && (methodName == "setimageicon" || value is Icon) -> {
                            val icon = value as? Icon
                            val iconIsResource = if (icon != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                                try {
                                    icon.type == Icon.TYPE_RESOURCE
                                } catch (_: Throwable) {
                                    false
                                }
                            } else {
                                false
                            }
                            val drawable = try {
                                icon?.loadDrawable(pkgCtx)
                            } catch (_: Throwable) {
                                null
                            }
                            renderCandidateLogoAnalysis(drawable)?.let { (analysis, drawableIsVector) ->
                                outLogos.add(
                                    ExtractedLogoCandidate(
                                        bitmap = analysis.bitmap,
                                        viewIdName = resolveResourceEntryNameSafe(pkgCtx, viewId),
                                        contentDescription = descByViewId[viewId].orEmpty(),
                                        layoutSizePx = maxOf(analysis.sourceWidth, analysis.sourceHeight),
                                        sourceWidth = analysis.sourceWidth,
                                        sourceHeight = analysis.sourceHeight,
                                        isResourceOrVector = iconIsResource || drawableIsVector,
                                        isMonochrome = analysis.isMonochrome,
                                        colorBuckets = analysis.colorBuckets,
                                        fingerprint = analysis.fingerprint,
                                        orderIndex = outLogos.size
                                    )
                                )
                            }
                        }
                        extractImages && outLogos.size < 10 && methodName == "setimageresource" && value is Int && value != 0 -> {
                            val drawable = try {
                                pkgCtx.getDrawable(value)
                            } catch (_: Throwable) {
                                null
                            }
                            renderCandidateLogoAnalysis(drawable)?.let { (analysis, _) ->
                                outLogos.add(
                                    ExtractedLogoCandidate(
                                        bitmap = analysis.bitmap,
                                        viewIdName = resolveResourceEntryNameSafe(pkgCtx, viewId),
                                        contentDescription = descByViewId[viewId].orEmpty(),
                                        layoutSizePx = maxOf(analysis.sourceWidth, analysis.sourceHeight),
                                        sourceWidth = analysis.sourceWidth,
                                        sourceHeight = analysis.sourceHeight,
                                        isResourceOrVector = true,
                                        isMonochrome = analysis.isMonochrome,
                                        colorBuckets = analysis.colorBuckets,
                                        fingerprint = analysis.fingerprint,
                                        orderIndex = outLogos.size
                                    )
                                )
                            }
                        }
                        value is RemoteViews && value !== rv -> {
                            extractRemoteViewsActionsViaReflection(pkgCtx, value, extractImages, outTexts, outDescriptions, outLogos, depth + 1)
                        }
                    }
                }
            }

            // Last-resort BitmapCache recovery: if reflection actions missed team crests (e.g. OEM/Android 15+
            // action subclass changes), recover any unseen dynamic bitmaps directly from RemoteViews.mBitmapCache.
            if (extractImages && cachedBitmaps.isNotEmpty() && outLogos.count { !it.isResourceOrVector && !it.isMonochrome } < 2) {
                for (bmp in cachedBitmaps) {
                    if (outLogos.size >= 10) break
                    val analysis = analyzeLogoBitmap(bmp) ?: continue
                    if (outLogos.none { it.fingerprint == analysis.fingerprint && it.sourceWidth == analysis.sourceWidth && it.sourceHeight == analysis.sourceHeight }) {
                        outLogos.add(
                            ExtractedLogoCandidate(
                                bitmap = analysis.bitmap,
                                viewIdName = "",
                                contentDescription = "",
                                layoutSizePx = maxOf(analysis.sourceWidth, analysis.sourceHeight),
                                sourceWidth = analysis.sourceWidth,
                                sourceHeight = analysis.sourceHeight,
                                isResourceOrVector = false,
                                isMonochrome = analysis.isMonochrome,
                                colorBuckets = analysis.colorBuckets,
                                fingerprint = analysis.fingerprint,
                                orderIndex = outLogos.size
                            )
                        )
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
            val pkgCtx = getCachedPackageContext(pkg)
            val pkgThemeRes = try {
                pkgCtx.applicationInfo?.theme ?: 0
            } catch (_: Throwable) {
                0
            }
            val candidateContexts = buildList {
                add(ContextThemeWrapper(pkgCtx, android.R.style.Theme_DeviceDefault_DayNight))
                if (pkgThemeRes != 0) {
                    add(ContextThemeWrapper(pkgCtx, pkgThemeRes))
                }
                add(pkgCtx)
                add(ContextThemeWrapper(this@StatusCraftNotificationListener, android.R.style.Theme_DeviceDefault_DayNight))
            }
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
            val logos = mutableListOf<ExtractedLogoCandidate>()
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
                    if (cd.length in 2..220 && !isPlaceholderOngoingText(cd) && !descriptions.contains(cd)) {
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
                        val isDateTimeView = view.javaClass.name == "android.widget.DateTimeView"
                        val t = view.text?.toString()?.trim().orEmpty()
                        val viewIdName = if (!isDateTimeView && t.length <= 10) resolveResourceEntryNameSafe(pkgCtx, view.id) else ""
                        val isNotifClock = isDateTimeView ||
                            (viewIdName == "time" && Regex("^\\d{1,2}:\\d{2}(\\s*[APap][Mm])?$").matches(t))
                        if (!isNotifClock && t.isNotBlank() && !isPlaceholderOngoingText(t)) {
                            collected.add(t)
                        }
                    } else if (extractImages && view is ImageView && logos.size < 10) {
                        renderCandidateLogoAnalysis(view.drawable)?.let { (analysis, isVector) ->
                            val lpW = view.layoutParams?.width?.takeIf { it > 0 } ?: 0
                            val lpH = view.layoutParams?.height?.takeIf { it > 0 } ?: 0
                            val layoutSz = maxOf(lpW, lpH, analysis.sourceWidth, analysis.sourceHeight)
                            val parentCd = (view.parent as? View)?.contentDescription?.toString()?.trim().orEmpty()
                            val effectiveCd = cd.ifBlank { parentCd }
                            val parentView = view.parent as? View
                            logos.add(
                                ExtractedLogoCandidate(
                                    bitmap = analysis.bitmap,
                                    viewIdName = resolveResourceEntryNameSafe(pkgCtx, view.id),
                                    contentDescription = effectiveCd,
                                    nearbyText = collectNearbySiblingText(view),
                                    layoutSizePx = layoutSz,
                                    sourceWidth = analysis.sourceWidth,
                                    sourceHeight = analysis.sourceHeight,
                                    isResourceOrVector = isVector,
                                    isMonochrome = analysis.isMonochrome,
                                    colorBuckets = analysis.colorBuckets,
                                    fingerprint = analysis.fingerprint,
                                    orderIndex = logos.size,
                                    parentIdentity = System.identityHashCode(view.parent),
                                    grandParentIdentity = System.identityHashCode(parentView?.parent)
                                )
                            )
                        }
                    }
                    if (view is ViewGroup) {
                        for (i in 0 until view.childCount) {
                            traverse(view.getChildAt(i))
                        }
                    }
                }
                traverse(inflated)
            }

            val coloredDynamicCount = logos.count { !it.isResourceOrVector && !it.isMonochrome }
            val logoGroups = mutableListOf<List<ExtractedLogoCandidate>>()
            if (logos.isNotEmpty()) {
                logoGroups.add(logos)
            }
            if (collected.isEmpty() || (extractImages && coloredDynamicCount < 2)) {
                val reflTexts = mutableListOf<String>()
                val reflDescs = mutableListOf<String>()
                val reflLogos = mutableListOf<ExtractedLogoCandidate>()
                extractRemoteViewsActionsViaReflection(
                    pkgCtx = pkgCtx,
                    rv = rv,
                    extractImages = extractImages && coloredDynamicCount < 2,
                    outTexts = reflTexts,
                    outDescriptions = reflDescs,
                    outLogos = reflLogos
                )
                for (t in reflTexts) {
                    if (!collected.contains(t)) collected.add(t)
                }
                for (d in reflDescs) {
                    if (!descriptions.contains(d)) descriptions.add(d)
                }
                if (reflLogos.isNotEmpty()) {
                    logoGroups.add(reflLogos)
                }
            }

            val bestGroup = logoGroups.maxByOrNull { grp ->
                grp.count { !it.isResourceOrVector && !it.isMonochrome } * 10 + grp.size
            }.orEmpty()

            RemoteViewsLiveInfo(
                chrono = bestChrono,
                texts = collected,
                perViewTexts = if (collected.isNotEmpty()) listOf(collected) else emptyList(),
                contentDescriptions = descriptions,
                images = bestGroup.map { it.bitmap },
                perViewLogos = logoGroups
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
                val pkgCtx = getCachedPackageContext(pkg)
                val builder = Notification.Builder.recoverBuilder(pkgCtx, notif)
                addRv(builder.createBigContentView())
                addRv(builder.createContentView())
            } catch (_: Throwable) {
            }
        }

        val outTexts = mutableListOf<String>()
        val perViewTexts = mutableListOf<List<String>>()
        val outDescs = LinkedHashSet<String>()
        val perViewLogos = mutableListOf<List<ExtractedLogoCandidate>>()
        var bestChrono: RemoteViewsChronoInfo? = null
        fun scoreChrono(info: RemoteViewsChronoInfo): Int = when (info.started) {
            true -> 3
            null -> 2
            false -> 1
        }
        for (rv in views) {
            // Keep per-RemoteViews image sets intact across every view so a compact chip's single sport icon
            // is NEVER spliced with half of an expanded scoreboard's team-logo pair.
            val info = extractLiveInfoFromSingleRemoteViews(pkg, rv, extractImages = extractImages)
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
            if (extractImages && info.perViewLogos.isNotEmpty()) {
                perViewLogos.addAll(info.perViewLogos)
            }
            if (!extractImages && bestChrono?.started == true && outTexts.size >= 8) break
        }
        val flatImages = perViewLogos
            .maxByOrNull { group -> group.count { !it.isResourceOrVector && !it.isMonochrome } * 10 + group.size }
            ?.map { it.bitmap }
            .orEmpty()
        return RemoteViewsLiveInfo(
            chrono = bestChrono,
            texts = outTexts,
            perViewTexts = perViewTexts,
            contentDescriptions = outDescs.toList(),
            images = flatImages,
            perViewLogos = perViewLogos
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

    private fun compactTeamAbbrev(raw: String, leagueHint: String = ""): String {
        val clean = cleanTeamDisplayName(raw)
        if (clean.isBlank()) return ""
        SportsTeamLogoResolver.resolveTeamAbbrev(clean, leagueHint)?.let { return it }
        val low = clean.lowercase(Locale.US)
        val leagueUp = leagueHint.uppercase(Locale.US)
        // League-aware overrides for nicknames shared across leagues
        when (low) {
            "cardinals" -> return if (leagueUp == "MLB") "STL" else "ARI"
            "giants" -> return if (leagueUp == "MLB") "SF" else "NYG"
            "jets" -> return if (leagueUp == "NHL") "WPG" else "NYJ"
            "kings" -> return if (leagueUp == "NHL") "LAK" else "SAC"
            "panthers" -> return if (leagueUp == "NHL") "FLA" else "CAR"
            "rangers" -> return if (leagueUp == "MLB") "TEX" else "NYR"
        }
        val knownOverrides = mapOf(
            // NBA
            "76ers" to "PHI", "philadelphia 76ers" to "PHI",
            "bucks" to "MIL", "milwaukee bucks" to "MIL",
            "bulls" to "CHI", "chicago bulls" to "CHI",
            "cavaliers" to "CLE", "cleveland cavaliers" to "CLE", "cavs" to "CLE",
            "celtics" to "BOS", "boston celtics" to "BOS",
            "clippers" to "LAC", "la clippers" to "LAC", "los angeles clippers" to "LAC",
            "grizzlies" to "MEM", "memphis grizzlies" to "MEM",
            "hawks" to "ATL", "atlanta hawks" to "ATL",
            "heat" to "MIA", "miami heat" to "MIA",
            "hornets" to "CHA", "charlotte hornets" to "CHA",
            "jazz" to "UTA", "utah jazz" to "UTA",
            "sacramento kings" to "SAC",
            "knicks" to "NYK", "ny knicks" to "NYK", "new york knicks" to "NYK",
            "lakers" to "LAL", "la lakers" to "LAL", "los angeles lakers" to "LAL",
            "magic" to "ORL", "orlando magic" to "ORL",
            "mavericks" to "DAL", "dallas mavericks" to "DAL", "mavs" to "DAL",
            "nets" to "BKN", "ny nets" to "BKN", "brooklyn nets" to "BKN",
            "nuggets" to "DEN", "denver nuggets" to "DEN",
            "pacers" to "IND", "indiana pacers" to "IND",
            "pelicans" to "NOP", "new orleans pelicans" to "NOP",
            "pistons" to "DET", "detroit pistons" to "DET",
            "raptors" to "TOR", "toronto raptors" to "TOR",
            "rockets" to "HOU", "houston rockets" to "HOU",
            "spurs" to "SAS", "san antonio spurs" to "SAS",
            "suns" to "PHX", "phoenix suns" to "PHX",
            "thunder" to "OKC", "okc thunder" to "OKC", "oklahoma city thunder" to "OKC",
            "timberwolves" to "MIN", "minnesota timberwolves" to "MIN", "wolves" to "MIN",
            "trail blazers" to "POR", "portland trail blazers" to "POR", "blazers" to "POR",
            "warriors" to "GSW", "golden state warriors" to "GSW",
            "wizards" to "WAS", "washington wizards" to "WAS",
            // NFL
            "49ers" to "SF", "san francisco 49ers" to "SF",
            "arizona cardinals" to "ARI",
            "falcons" to "ATL", "atlanta falcons" to "ATL",
            "ravens" to "BAL", "baltimore ravens" to "BAL",
            "bills" to "BUF", "buffalo bills" to "BUF",
            "carolina panthers" to "CAR",
            "bears" to "CHI", "chicago bears" to "CHI",
            "bengals" to "CIN", "cincinnati bengals" to "CIN",
            "browns" to "CLE", "cleveland browns" to "CLE",
            "cowboys" to "DAL", "dallas cowboys" to "DAL",
            "broncos" to "DEN", "denver broncos" to "DEN",
            "lions" to "DET", "detroit lions" to "DET",
            "packers" to "GB", "green bay packers" to "GB",
            "texans" to "HOU", "houston texans" to "HOU",
            "colts" to "IND", "indianapolis colts" to "IND",
            "jaguars" to "JAX", "jacksonville jaguars" to "JAX",
            "chiefs" to "KC", "kansas city chiefs" to "KC",
            "raiders" to "LV", "las vegas raiders" to "LV",
            "chargers" to "LAC", "la chargers" to "LAC", "los angeles chargers" to "LAC",
            "rams" to "LAR", "la rams" to "LAR", "los angeles rams" to "LAR",
            "dolphins" to "MIA", "miami dolphins" to "MIA",
            "vikings" to "MIN", "minnesota vikings" to "MIN",
            "patriots" to "NE", "new england patriots" to "NE",
            "saints" to "NO", "new orleans saints" to "NO",
            "ny giants" to "NYG", "new york giants" to "NYG",
            "ny jets" to "NYJ", "new york jets" to "NYJ",
            "eagles" to "PHI", "philadelphia eagles" to "PHI",
            "steelers" to "PIT", "pittsburgh steelers" to "PIT",
            "seahawks" to "SEA", "seattle seahawks" to "SEA",
            "buccaneers" to "TB", "tampa bay buccaneers" to "TB", "bucs" to "TB",
            "titans" to "TEN", "tennessee titans" to "TEN",
            "commanders" to "WAS", "washington commanders" to "WAS",
            // MLB & NHL common overrides
            "red sox" to "BOS", "boston red sox" to "BOS",
            "white sox" to "CWS", "chicago white sox" to "CWS",
            "blue jays" to "TOR", "toronto blue jays" to "TOR",
            "la dodgers" to "LAD", "dodgers" to "LAD",
            "ny yankees" to "NYY", "yankees" to "NYY",
            "ny mets" to "NYM", "mets" to "NYM",
            "st. louis cardinals" to "STL", "sf giants" to "SF",
            "maple leafs" to "TOR", "golden knights" to "VGK",
            "blue jackets" to "CBJ", "red wings" to "DET",
            "ny rangers" to "NYR", "ny islanders" to "NYI",
            "la kings" to "LAK", "florida panthers" to "FLA",
            // Soccer
            "man city" to "MCI", "manchester city" to "MCI",
            "man utd" to "MUN", "man united" to "MUN", "manchester united" to "MUN",
            "real madrid" to "RMA", "atletico madrid" to "ATM",
            "inter milan" to "INT", "ac milan" to "ACM",
            "bayern munich" to "BAY", "paris saint-germain" to "PSG"
        )
        knownOverrides[low]?.let { return it }
        if (clean.length <= 4 && clean.none { it == ' ' }) return clean.uppercase(Locale.US)
        val words = clean.split(' ').filter { it.isNotBlank() }
        if (words.size >= 3) {
            return words.take(3).joinToString("") { it.first().uppercase() }
        }
        if (words.size == 2) {
            val first = words[0]
            val second = words[1]
            if (first.length <= 3 && first.all { it.isUpperCase() }) return first
            return (first.take(2) + second.take(1)).uppercase(Locale.US)
        }
        return clean.take(3).uppercase(Locale.US)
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
            "UNPIN", "MUTE", "DISMISS", "FOLLOWING", "FOLLOW", "WIN", "LOSS", "TIE", "DRAW",
            "INTERESTED", "NOT INTERESTED", "SEE MORE", "LIVE UPDATES", "FULL TIME", "HALF TIME",
            "BASES EMPTY", "BASES LOADED", "NO OUTS", "ONE OUT", "TWO OUTS", "INNING OVER",
            "POWER PLAY", "EMPTY NET", "INTERMISSION", "FACEOFF", "ICING", "SHORT HANDED",
            "RED ZONE", "FIRST DOWN", "TOUCHDOWN", "FIELD GOAL", "SAFETY", "PUNT", "KICKOFF",
            "TURNOVER", "INTERCEPTION", "FUMBLE", "TWO MINUTE WARNING", "GOAL TO GO",
            "TIMEOUT", "TIME OUT", "FREE THROW", "BONUS", "TIP OFF", "TIPOFF", "POSSESSION",
            "STOPPAGE", "EXTRA TIME", "ADDED TIME", "PENALTY KICK", "FREE KICK", "CORNER KICK",
            "GOAL KICK", "YELLOW CARD", "RED CARD", "OFFSIDE", "SUBSTITUTION", "KICK OFF",
            "MATCH POINT", "SET POINT", "BREAK POINT", "DEUCE", "ADVANTAGE", "SERVING",
            "RAIN DELAY", "WEATHER DELAY", "PLAY SUSPENDED", "HOME RUN", "STRIKEOUT", "DOUBLE PLAY"
        )
        if (statusWords.contains(up)) return true
        if (up.contains(':') || up.endsWith("'") ||
            Regex("\\d\\s*(MIN|MINS|PM|AM)$").containsMatchIn(up) ||
            up.endsWith("%") || up.contains("QTR") || up.contains("QUARTER") || up.contains("INNING") ||
            up.contains("PERIOD") || up.contains("HALF") || up.contains("FINAL") || up.contains("OVERTIME") ||
            up.startsWith("TOP ") || up.startsWith("BOT ") || up.startsWith("MID ") || up.startsWith("END ") ||
            up.startsWith("WEEK ") || up.startsWith("ROUND ") || up.startsWith("GAME ") || up.startsWith("MATCH ") ||
            up.contains(" OUT") || up.contains("OUTS") || up.contains("BASES ") || up.contains("RUNNER") ||
            up.contains("BALLS") || up.contains("STRIKE") || up.contains("DUE UP") || up.contains("AT BAT") ||
            up.contains("POWER PLAY") || up.contains("EMPTY NET") || up.contains("RED ZONE") ||
            up.contains("YARDS") || up.contains("DOWN &") || up.contains("FREE THROW") || up.contains("PENALTY")
        ) {
            return true
        }
        if (Regex("^(Q[1-4]|[1-4]Q|[1-9](ST|ND|RD|TH)|[12]H|P[1-3]|\\d{1,3}(\\+\\d{1,2})?')$").matches(up)) {
            return true
        }
        if (Regex("^(MON|TUE|WED|THU|FRI|SAT|SUN|JAN|FEB|MAR|APR|MAY|JUN|JUL|AUG|SEP|OCT|NOV|DEC)(?:[.,]?\\s+\\d|,\\s+[A-Z]|\\s+(?:AT\\s+)?\\d).*").matches(up)) {
            return true
        }
        return false
    }

    private fun isSportsGameStatusDisplayToken(token: String): Boolean {
        val clean = token.trim().replace(Regex("\\s+"), " ")
        if (clean.length !in 2..44) return false
        val up = clean.uppercase()
        if (up in setOf("GOOGLE", "SPORTS", "ESPN", "VS", "VS.", "V", "@", "AT", "OPEN", "UNPIN", "CLOSE", "PINNED", "WATCH", "BOX SCORE", "STATS", "SUMMARY", "GAMECAST")) {
            return false
        }
        if (extractLeagueToken(clean) != null) return false
        if (up in setOf("LIVE", "FINAL", "FINAL/OT", "FINAL/SO", "F/OT", "FT", "AET", "HT", "HALF", "HALFTIME", "OT", "2OT", "3OT", "SO", "DELAYED", "POSTPONED")) {
            return true
        }
        if (Regex("^(Q[1-4]|[1-4]Q|P[1-3]|[12]H|[1-9](ST|ND|RD|TH))(\\s*[-·•‧∙,]?\\s*.*)?$").matches(up)) return true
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

    private fun cleanSportsStatusDisplay(raw: String): String {
        val cleaned = raw
            .replace('\u2027', '·')
            .replace('\u2219', '·')
            .replace('\u30FB', '·')
            .replace(Regex("[,·•|]+\\s*(live\\s+score|live\\s+updates?|pinned\\s+score|google\\s+sports)\\s*$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trimEnd(',', '·', '•', '|', '-')
            .trim()
        return cleaned.ifBlank { raw.trim() }
    }

    private fun isPureScoreNumber(token: String): Boolean {
        val t = token.trim()
        if (t.isEmpty() || t.length > 3) return false
        if (!t.all { it.isDigit() }) return false
        val num = t.toIntOrNull() ?: return false
        return num in 0..250
    }

    private fun normalizeSportsTextFragment(raw: String): String {
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val cp = Character.codePointAt(raw, i)
            val charCount = Character.charCount(cp)
            when {
                // Zero-width and bidi control characters
                cp in 0x200B..0x200F || cp in 0x202A..0x202E || cp == 0x2060 || cp == 0xFEFF -> {
                    // strip
                }
                // Non-ASCII spaces -> ASCII space so Kotlin \s matches reliably
                cp == 0x00A0 || cp == 0x1680 || cp in 0x2000..0x200A || cp == 0x202F || cp == 0x205F || cp == 0x3000 -> {
                    sb.append(' ')
                }
                // Smart single quotes -> ASCII apostrophe
                cp == 0x2018 || cp == 0x2019 -> {
                    sb.append('\'')
                }
                // Possession dots, triangles, arrows, sport emojis -> space separator
                cp == 0x25CF || cp == 0x25C9 || cp == 0x25CB || cp == 0x25E6 ||
                    cp == 0x25AA || cp == 0x25AB || cp == 0x25C0 || cp == 0x25B6 ||
                    cp == 0x25C2 || cp == 0x25B8 || cp == 0x25C4 || cp == 0x25BA ||
                    cp == 0x2605 || cp == 0x2666 || cp == 0x26BD || cp == 0x26BE ||
                    cp == 0x1F3C8 || cp == 0x1F3C0 || cp == 0x1F3D2 || cp == 0x1F534 || cp == 0x1F7E2 -> {
                    sb.append(' ')
                }
                else -> {
                    if (charCount == 1) {
                        sb.append(raw[i])
                    } else {
                        sb.append(raw[i])
                        sb.append(raw[i + 1])
                    }
                }
            }
            i += charCount
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    private fun isLikelyTeamToken(token: String): Boolean {
        val t = cleanTeamDisplayName(token)
        if (t.length < 2 || t.length > 28) return false
        if (isLikelySportsStatusToken(t)) return false
        if (t.contains(':') || t.contains('%') || t.contains('/') || t.contains('|')) return false
        if (t.endsWith(".") || t.endsWith("!") || t.endsWith("?")) return false
        val wordCount = t.split(Regex("\\s+")).count { it.isNotBlank() }
        if (wordCount > 4) return false
        val digits = t.count { it.isDigit() }
        val letters = t.count { it.isLetter() }
        if (letters < 2) return false
        // Allow numeric franchise names like "76ers" / "49ers", reject record strings like "24-12"
        if (digits > 0) {
            val low = t.lowercase(Locale.US)
            if (!low.contains("76ers") && !low.contains("49ers")) return false
        }
        return true
    }

    private fun stripSportsHeadlinePrefix(raw: String): String {
        return raw.replace(
            Regex(
                "^(?:final(?:/ot|/so)?|live(?:\\s+score|\\s+update)?|halftime|half|upcoming|update|score|nfl|nba|mlb|nhl|wnba|mls|nwsl|ncaaf|ncaab|cfb|cbb|epl|premier\\s+league|la\\s+liga|serie\\s+a|bundesliga|ligue\\s+1|ucl|q[1-4]|[1-4]q|ot|\\d+(?:st|nd|rd|th))\\s*[:\\-–—·•|]\\s*",
                RegexOption.IGNORE_CASE
            ),
            ""
        ).trim()
    }

    private fun cleanTeamDisplayName(raw: String): String {
        var s = normalizeSportsTextFragment(raw)
        var prev: String
        do {
            prev = s
            s = stripSportsHeadlinePrefix(s)
        } while (s != prev)
        s = s
            .replace(Regex("^(?:logo|icon|badge|crest|emblem)\\s+(?:of|for)\\s+", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^#\\d+\\s+"), "")
            .replace(Regex("^No\\.\\s*\\d+\\s+", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^\\(\\d+\\)\\s+"), "")
            .replace(Regex("\\s+\\(\\d{1,3}[-–]\\d{1,3}(?:[-–]\\d{1,3})?\\)$"), "")
            .replace(Regex("\\s+\\d{1,3}[-–]\\d{1,3}(?:[-–]\\d{1,3})?$"), "")
            .replace(
                Regex(
                    "\\s+\\((?:poss|possession|live|final(?:/ot|/so)?|ot|2ot|3ot|so|ht|half|halftime|home|away|nfl|nba|mlb|nhl|wnba|mls|nwsl|ncaaf|ncaab|q[1-4]|[1-4]q|\\d+(?:st|nd|rd|th))\\)$",
                    RegexOption.IGNORE_CASE
                ),
                ""
            )
            .replace(Regex("\\s+\\([^)]*$"), "")
            .replace(Regex("\\s+(?:team\\s+)?(?:logo|icon|badge|crest|emblem|flag)$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("[!,;]+$"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        // Strip trailing sentence periods on single- or multi-word team names (e.g. "Indianapolis Colts.", "Wash.").
        if (s.endsWith(".") && !s.endsWith("St.") && !s.endsWith("FC.")) {
            val trimmedDot = s.dropLast(1).trim()
            if (trimmedDot.length >= 2) {
                s = trimmedDot
            }
        }
        return s
    }

    private fun extractStructuredSportsScore(
        sbn: StatusBarNotification,
        extras: Bundle?,
        rvInfo: RemoteViewsLiveInfo?
    ): LiveSportsScore? {
        val orderedFragments = mutableListOf<String>()
        var extractedKgMid = ""
        val kgMidRegex = Regex("/[gm]/[a-zA-Z0-9_]{5,}")
        fun captureKgMid(cs: CharSequence?) {
            if (extractedKgMid.isNotBlank() || cs == null) return
            val m = kgMidRegex.find(cs.toString())
            if (m != null) {
                extractedKgMid = m.value
            }
        }
        fun addFrag(cs: CharSequence?) {
            captureKgMid(cs)
            val raw = cs?.toString()?.trim().orEmpty()
            if (raw.isNotBlank() && !isPlaceholderOngoingText(raw)) {
                orderedFragments.add(raw)
            }
        }

        captureKgMid(sbn.tag)
        captureKgMid(sbn.key)
        val internalMetaKeyParts = listOf(
            "id", "key", "tag", "uri", "url", "token", "hash", "uuid", "mid",
            "entity", "ambient", "package", "component", "channel", "intent",
            "action", "source", "type", "category", "meta", "json", "proto",
            "serialized", "raw", "debug", "group", "sort", "shortcut"
        )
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
                Notification.EXTRA_TITLE_BIG,
                "android.ongoingActivityNoti.nowbarSecondaryInfo",
                "android.ongoingActivityNoti.secondaryInfo",
                "android.ongoingActivityNoti.subText",
                Notification.EXTRA_SUB_TEXT,
                Notification.EXTRA_SUMMARY_TEXT,
                Notification.EXTRA_INFO_TEXT
            )
            for (k in orderedKeys) {
                addFrag(extras.getCharSequence(k))
                if (k == Notification.EXTRA_BIG_TEXT) {
                    addFrag(sbn.notification?.tickerText)
                }
            }
            extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.forEach { addFrag(it) }
            sbn.notification?.publicVersion?.extras?.let { pubExtras ->
                addFrag(pubExtras.getCharSequence(Notification.EXTRA_TITLE))
                addFrag(pubExtras.getCharSequence(Notification.EXTRA_TEXT))
                addFrag(pubExtras.getCharSequence(Notification.EXTRA_BIG_TEXT))
            }
            for (k in extras.keySet()) {
                val lk = k.lowercase(Locale.US)
                val v = try {
                    @Suppress("DEPRECATION")
                    extras.get(k)
                } catch (_: Throwable) {
                    null
                }
                if (v is CharSequence) {
                    captureKgMid(v)
                    if (lk.contains("ongoingactivity") || lk.contains("nowbar") || lk.contains("sport") || lk.contains("score")) {
                        val lastSeg = lk.substringAfterLast('.')
                        val isInternalMetaKey = internalMetaKeyParts.any { part ->
                            lastSeg == part || lastSeg.endsWith(part) || lastSeg.contains("_$part") || lastSeg.contains("${part}_")
                        }
                        if (!isInternalMetaKey) {
                            addFrag(v)
                        }
                    }
                }
            }
        }
        rvInfo?.contentDescriptions?.forEach { addFrag(it) }
        rvInfo?.texts?.forEach { addFrag(it) }

        if (orderedFragments.isEmpty() && (rvInfo?.perViewTexts.isNullOrEmpty())) return null

        // Preserve intact status lines like "Q2 ‧ 4:13, Live score" before fine-splitting for teams/league
        val lineLevelTokens = orderedFragments.flatMap { it.split('\n', '|') }
            .map { normalizeSportsTextFragment(it) }
            .filter { it.isNotBlank() && !isPlaceholderOngoingText(it) }
        val allSplitTokens = orderedFragments.flatMap {
            it.split('\n', '·', '\u2027', '\u2219', '\u30FB', '|', '•', ',')
        }
            .map { normalizeSportsTextFragment(it) }
            .filter { it.isNotBlank() && !isPlaceholderOngoingText(it) }

        val league = allSplitTokens.firstNotNullOfOrNull { extractLeagueToken(it) }.orEmpty()
        val statusCandidates = (lineLevelTokens.filter { isSportsGameStatusDisplayToken(it) } +
            allSplitTokens.filter { isSportsGameStatusDisplayToken(it) })
            .map { cleanSportsStatusDisplay(it) }
            .filter { it.isNotBlank() }
            .distinct()

        var team1Raw = ""
        var team2Raw = ""
        var score1 = ""
        var score2 = ""

        // Tier 1: Inline paired scores in a single string
        // e.g. "PHI 21 - DAL 17", "Lakers 104, Celtics 98", "76ers 112 - Bucks 108", "Bills (13) - Patriots (23)"
        // or "LAL 104 - 98 BOS", "Los Angeles Lakers 104 - 98 Boston Celtics"
        val teamScorePairRegex = Regex(
            "(?:^|[\\s(])([\\p{L}0-9][\\p{L}0-9 .'&()-]{1,28}?)(?:\\s*[,:]\\s*|\\s+)\\(?(\\d{1,3})\\)?\\s*(?:[-–—\\u2212,|·•\\u2027\\u2219]|\\bvs\\.?\\b)\\s*([\\p{L}0-9][\\p{L}0-9 .'&()-]{1,28}?)(?:\\s*[,:]\\s*|\\s+)\\(?(\\d{1,3})\\)?(?:$|[\\s),!])",
            RegexOption.IGNORE_CASE
        )
        val teamWrappedScoreRegex = Regex(
            "(?:^|[\\s(])([\\p{L}0-9][\\p{L}0-9 .'&-]{1,26}?)\\s+(\\d{1,3})\\s*[-–—\\u2212]\\s*(\\d{1,3})\\s+([\\p{L}0-9][\\p{L}0-9 .'&-]{1,26}?)(?=$|[\\n)(.,|·•\\u2027\\u2219!]|\\s+[-–—]\\s+|\\s+(?:in|at)\\s+)"
        )
        val headlineVerbRegexA = Regex(
            "^([\\p{L}0-9][\\p{L}0-9 .'&-]{1,26}?)\\s+(?:beat|beats|defeat|defeats|def\\.|lead|leads|leading|trail|trails|trailing|top|tops|edge|edges|down|downs|rout|routs|crush|crushes|tie|ties|tied|shut\\s+out|hold\\s+off|rally\\s+past|cruise\\s+past|prevail\\s+over|outlast|stun|upset|blank|sweep|overcome|roll\\s+past|take\\s+down|knock\\s+off)\\s+([\\p{L}0-9][\\p{L}0-9 .'&-]{1,26}?)(?:[,:;\\s]+(?:in\\s+[\\w/]+[,\\s]+)?|\\s+)(\\d{1,3})\\s*[-–—\\u2212]\\s*(\\d{1,3})(?=$|[\\s),.|!])",
            RegexOption.IGNORE_CASE
        )
        val headlineVerbRegexB = Regex(
            "^([\\p{L}0-9][\\p{L}0-9 .'&-]{1,26}?)\\s+(?:win|wins|won|lose|loses|lost|fall|falls|fell|tie|tied)\\s+(\\d{1,3})\\s*[-–—\\u2212]\\s*(\\d{1,3})\\s+(?:over|against|vs\\.?|to)\\s+([\\p{L}0-9][\\p{L}0-9 .'&-]{1,26}?)(?=$|[\\n)(.,|·•\\u2027\\u2219!]|\\s+[-–—]\\s+|\\s+(?:in|at)\\s+)",
            RegexOption.IGNORE_CASE
        )
        val anchoredScoreRegex = Regex("(?:^|[\\s(])(\\d{1,3})\\s*[-–—\\u2212]\\s*(\\d{1,3})(?=$|[\\s),|·•\\u2027\\u2219!])")
        val bareScoreRegex = Regex("\\b(\\d{1,3})\\s*[-–—\\u2212]\\s*(\\d{1,3})\\b")
        val timeLikeRegex = Regex("^\\d{1,2}:\\d{2}(\\s*(AM|PM|am|pm))?$")

        for (frag in orderedFragments) {
            val rawCleaned = normalizeSportsTextFragment(frag)
            if (rawCleaned.isBlank() || timeLikeRegex.matches(rawCleaned)) continue
            val cleaned = stripSportsHeadlinePrefix(rawCleaned).ifBlank { rawCleaned }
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
            // Tier 1c: Headline verb patterns used by Google App intupdate.f league-follow alerts
            val verbA = headlineVerbRegexA.find(cleaned)
            if (verbA != null) {
                val t1 = cleanTeamDisplayName(verbA.groupValues[1])
                val t2 = cleanTeamDisplayName(verbA.groupValues[2])
                val s1 = verbA.groupValues[3].trim()
                val s2 = verbA.groupValues[4].trim()
                if (isLikelyTeamToken(t1) && isLikelyTeamToken(t2) && isPureScoreNumber(s1) && isPureScoreNumber(s2)) {
                    team1Raw = t1
                    team2Raw = t2
                    score1 = s1
                    score2 = s2
                    break
                }
            }
            val verbB = headlineVerbRegexB.find(cleaned)
            if (verbB != null) {
                val t1 = cleanTeamDisplayName(verbB.groupValues[1])
                val s1 = verbB.groupValues[2].trim()
                val s2 = verbB.groupValues[3].trim()
                val t2 = cleanTeamDisplayName(verbB.groupValues[4])
                if (isLikelyTeamToken(t1) && isLikelyTeamToken(t2) && isPureScoreNumber(s1) && isPureScoreNumber(s2)) {
                    team1Raw = t1
                    score1 = s1
                    score2 = s2
                    team2Raw = t2
                    break
                }
            }
            // Tier 1b: Score-anchored splitter handles NFL possession dots, NCAA #ranks, records "(10-4)",
            // state qualifiers "Miami (FL)", and prefix labels like "NFL - Cowboys 13 - 23 Eagles (Q4)".
            for (am in anchoredScoreRegex.findAll(cleaned)) {
                val full = am.value
                val startIdx = am.range.first + if (full.isNotEmpty() && (full[0] == '(' || full[0].isWhitespace())) 1 else 0
                val endIdx = am.range.last + 1
                // Skip win-loss records wrapped directly in parens like "(10-4)"
                if (startIdx > 0 && cleaned[startIdx - 1] == '(' && endIdx < cleaned.length && cleaned[endIdx] == ')') {
                    continue
                }
                val s1 = am.groupValues[1].trim()
                val s2 = am.groupValues[2].trim()
                if (!isPureScoreNumber(s1) || !isPureScoreNumber(s2)) continue
                val before = cleaned.substring(0, startIdx).trim()
                val after = cleaned.substring(endIdx).trim()
                if (before.isBlank() || after.isBlank()) continue
                val leftParts = before.split(Regex("(?:\\n|\\||·|•|\\u2027|\\u2219|:|\\s+[-–—]\\s+)"))
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                val rightParts = after.split(Regex("(?:\\n|\\||·|•|\\u2027|\\u2219|,|!|\\s+[-–—]\\s+|\\s+\\((?:live|final|q[1-4]|[1-4](?:st|nd|rd|th)|ot|ht|half))", RegexOption.IGNORE_CASE))
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                val t1 = leftParts.lastOrNull()?.let { cleanTeamDisplayName(it) }.orEmpty()
                val t2 = rightParts.firstOrNull()?.let { cleanTeamDisplayName(it) }.orEmpty()
                if (isLikelyTeamToken(t1) && isLikelyTeamToken(t2)) {
                    team1Raw = t1
                    score1 = s1
                    team2Raw = t2
                    score2 = s2
                    break
                }
            }
            if (score1.isNotBlank() && score2.isNotBlank() && team1Raw.isNotBlank() && team2Raw.isNotBlank()) break
        }

        // Tier 2: Structured per-RemoteViews token sequence (preserves tied scores like 0-0, 1-1, 98-98!)
        if (score1.isBlank() || score2.isBlank()) {
            val candidateStreams = mutableListOf<List<String>>()
            rvInfo?.perViewTexts?.forEach { viewList ->
                if (viewList.isNotEmpty()) {
                    candidateStreams.add(
                        viewList.flatMap { it.split('\n', '·', '\u2027', '\u2219', '\u30FB', '|', '•') }
                            .map { normalizeSportsTextFragment(it) }
                            .filter { it.isNotBlank() && !isPlaceholderOngoingText(it) }
                    )
                }
            }
            val extraLines = extras?.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
                ?.mapNotNull { it?.toString()?.let { raw -> normalizeSportsTextFragment(raw) }?.takeIf { s -> s.isNotBlank() } }
                .orEmpty()
            if (extraLines.size >= 2) {
                candidateStreams.add(extraLines)
            }
            if (allSplitTokens.isNotEmpty()) {
                candidateStreams.add(allSplitTokens)
            }

            val singleTeamScoreRegex = Regex("^([\\p{L}0-9][\\p{L}0-9 .'&-]{1,26}?)(?:\\s*[,:]\\s*|\\s+)(\\d{1,3})$")
            for (stream in candidateStreams) {
                // 2a) Adjacent "Team Score" lines (e.g. ["Lakers 104", "Celtics 98"] or ["Browns, 0", "Giants, 3"])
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
                            val abbr = compactTeamAbbrev(cleanT, league)
                            if (streamTeams.none { compactTeamAbbrev(it, league) == abbr }) {
                                streamTeams.add(cleanT)
                            }
                        }
                    }
                }
                if (streamScores.size >= 2 && streamTeams.size >= 2) {
                    // Prefer crisp 2–4 letter uppercase team codes (e.g. SF / CLE, LAC / SF) when extra phrases exist in the view
                    val shortCodeTeams = streamTeams.filter { Regex("^[A-Z]{2,4}$").matches(it) }
                    val pickedTeams = if (streamTeams.size > 2 && shortCodeTeams.size >= 2) {
                        shortCodeTeams[0] to shortCodeTeams[1]
                    } else {
                        streamTeams[0] to streamTeams[1]
                    }
                    val pickedScores = if (streamScores.size == 2) {
                        streamScores[0] to streamScores[1]
                    } else if (streamScores.size <= 4) {
                        streamScores[0] to streamScores[1]
                    } else {
                        val lastTwo = streamScores.takeLast(2)
                        lastTwo[0] to lastTwo[1]
                    }
                    team1Raw = pickedTeams.first
                    team2Raw = pickedTeams.second
                    score1 = pickedScores.first
                    score2 = pickedScores.second
                    break
                }
            }
        }

        // Tier 3: Bare score ("104 - 98") + separate team names anywhere in fragments
        if (score1.isBlank() || score2.isBlank()) {
            val threePartRecordAfter = Regex("^\\s*[-–—\\u2212]\\s*\\d{1,3}\\b")
            val threePartRecordBefore = Regex("\\b\\d{1,3}\\s*[-–—\\u2212]\\s*$")
            for (frag in orderedFragments) {
                val cleaned = normalizeSportsTextFragment(frag)
                if (timeLikeRegex.matches(cleaned)) continue
                for (m in bareScoreRegex.findAll(cleaned)) {
                    val startIdx = m.range.first
                    val endIdx = m.range.last + 1
                    // Skip parenthesized win-loss records like "(10-4)"
                    if (startIdx > 0 && cleaned[startIdx - 1] == '(' && endIdx < cleaned.length && cleaned[endIdx] == ')') {
                        continue
                    }
                    // Skip 3-part W-L-T / W-L-OTL records like "10-4-1"
                    val before = cleaned.substring(0, startIdx)
                    val after = cleaned.substring(endIdx)
                    if (threePartRecordBefore.containsMatchIn(before) || threePartRecordAfter.containsMatchIn(after)) {
                        continue
                    }
                    val s1 = m.groupValues[1]
                    val s2 = m.groupValues[2]
                    if (isPureScoreNumber(s1) && isPureScoreNumber(s2)) {
                        score1 = s1
                        score2 = s2
                        break
                    }
                }
                if (score1.isNotBlank() && score2.isNotBlank()) break
            }
        }

        // Tier 4: Matchup without scores ("Lakers vs Celtics", "Chiefs @ Bills") or team fill-in
        if (team1Raw.isBlank() || team2Raw.isBlank()) {
            val vsRegex = Regex(
                "(?:^|[\\s(])([\\p{L}0-9#][\\p{L}0-9 .'&()-]{1,28}?)\\s+(?:vs\\.?|v\\.?|@|\\bat\\b)\\s+([\\p{L}0-9#][\\p{L}0-9 .'&()-]{1,28}?)(?=$|[\\n)(.,|·•\\u2027\\u2219:]|\\s+[-–—]\\s+)",
                RegexOption.IGNORE_CASE
            )
            for (frag in orderedFragments) {
                val cleaned = stripSportsHeadlinePrefix(normalizeSportsTextFragment(frag))
                val m = vsRegex.find(cleaned)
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
        // Tier 4b: Dash-separated matchup headers ("Cowboys - Eagles", "DAL – PHI")
        if (team1Raw.isBlank() || team2Raw.isBlank()) {
            val dashMatchupRegex = Regex(
                "^([\\p{L}0-9#][\\p{L}0-9 .'&-]{1,26}?)\\s+[-–—]\\s+([\\p{L}0-9#][\\p{L}0-9 .'&-]{1,26}?)(?=$|[\\n)(.,|·•\\u2027\\u2219:]|\\s+[-–—]\\s+)"
            )
            for (frag in orderedFragments) {
                val cleaned = stripSportsHeadlinePrefix(normalizeSportsTextFragment(frag))
                val m = dashMatchupRegex.find(cleaned)
                if (m != null) {
                    val t1 = cleanTeamDisplayName(m.groupValues[1])
                    val t2 = cleanTeamDisplayName(m.groupValues[2])
                    if (isLikelyTeamToken(t1) && isLikelyTeamToken(t2) &&
                        !isPureScoreNumber(t1) && !isPureScoreNumber(t2) &&
                        extractLeagueToken(t1) == null && extractLeagueToken(t2) == null &&
                        !t1.equals(t2, ignoreCase = true)
                    ) {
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
                    val abbr = compactTeamAbbrev(cleanT, league)
                    if (foundTeams.none { compactTeamAbbrev(it, league) == abbr }) {
                        foundTeams.add(cleanT)
                        if (foundTeams.size >= 2) break
                    }
                }
            }
            if (team1Raw.isBlank() && foundTeams.isNotEmpty()) team1Raw = foundTeams[0]
            if (team2Raw.isBlank() && foundTeams.size >= 2) team2Raw = foundTeams[1]
        }

        // Tier 5: Recover team names from RemoteViews ImageView contentDescriptions/nearbyText when text views only show bare score
        if (team1Raw.isBlank() || team2Raw.isBlank()) {
            val logoHints = rvInfo?.perViewLogos
                ?.flatten()
                ?.flatMap { listOf(it.contentDescription, it.nearbyText) }
                ?.map { cleanTeamDisplayName(it) }
                ?.filter { it.isNotBlank() && isLikelyTeamToken(it) }
                .orEmpty()
            val distinctLogoTeams = mutableListOf<String>()
            for (t in logoHints) {
                val abbr = compactTeamAbbrev(t, league)
                if (distinctLogoTeams.none { compactTeamAbbrev(it, league) == abbr }) {
                    distinctLogoTeams.add(t)
                    if (distinctLogoTeams.size >= 2) break
                }
            }
            if (team1Raw.isBlank() && distinctLogoTeams.isNotEmpty()) team1Raw = distinctLogoTeams[0]
            if (team2Raw.isBlank() && distinctLogoTeams.size >= 2) team2Raw = distinctLogoTeams[1]
        }

        val hasScores = score1.isNotBlank() && score2.isNotBlank()
        val hasTeams = team1Raw.isNotBlank() && team2Raw.isNotBlank()
        if (!hasScores && !hasTeams) return null

        // Resolve game status AFTER scores are known:
        // Always prefer real period/final tokens ("Top 6th", "Q4 2:14", "Final", "Halftime") over bare AM/PM clocks,
        // and never let a bare notification post timestamp ("9:37 PM") replace a live/final score status.
        val bareAmPmTimeRegex = Regex("^\\d{1,2}:\\d{2}\\s*(AM|PM)$", RegexOption.IGNORE_CASE)
        val statusText = statusCandidates
            .firstOrNull { !it.equals("LIVE", ignoreCase = true) && !bareAmPmTimeRegex.matches(it) }
            ?: statusCandidates.firstOrNull { it.equals("LIVE", ignoreCase = true) }
            ?: if (!hasScores) statusCandidates.firstOrNull().orEmpty() else ""

        val statusUpper = statusText.uppercase(Locale.US)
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

        val initialAbbr1 = if (team1Raw.isNotBlank()) compactTeamAbbrev(team1Raw, league) else ""
        val initialAbbr2 = if (team2Raw.isNotBlank()) compactTeamAbbrev(team2Raw, league) else ""
        val resolvedLeague = league.ifBlank {
            SportsTeamLogoResolver.inferLeagueFromPair(team1Raw, initialAbbr1, team2Raw, initialAbbr2)
        }
        val team1Abbrev = if (team1Raw.isNotBlank()) compactTeamAbbrev(team1Raw, resolvedLeague) else "AWAY"
        val team2Abbrev = if (team2Raw.isNotBlank()) compactTeamAbbrev(team2Raw, resolvedLeague) else "HOME"

        // Preserve intact One UI / Google Sports situation + play-by-play lines (e.g. "2 outs | Bases empty" + "Bryce Eldridge strikes out swinging.")
        val appLabelStr = resolveAppLabel(sbn.packageName.orEmpty())
        val rawDetailLines = orderedFragments.flatMap { it.split('\n') }
            .map { normalizeSportsTextFragment(it) }
            .filter { it.isNotBlank() && !isPlaceholderOngoingText(it) }
        val nonDetailExact = setOf(
            "GOOGLE", "GOOGLE SPORTS", "LIVE SCORE", "SPORTS", "INTERESTED", "NOT INTERESTED",
            "WATCH", "WATCH LIVE", "BOX SCORE", "STATS", "SUMMARY", "GAMECAST", "PINNED", "UNPIN", "CLOSE", "DISMISS"
        )
        val pickedDetails = mutableListOf<String>()
        for (line in rawDetailLines) {
            if (line.length !in 5..110) continue
            if (isPlaceholderOngoingText(line)) continue
            if (Regex("\\d{7,}").containsMatchIn(line)) continue
            val upLine = line.uppercase(Locale.US)
            if (upLine in nonDetailExact) continue
            if (bareAmPmTimeRegex.matches(line)) continue
            if (line.equals(team1Raw, ignoreCase = true) || line.equals(team2Raw, ignoreCase = true)) continue
            if (line.equals(team1Abbrev, ignoreCase = true) || line.equals(team2Abbrev, ignoreCase = true)) continue
            val cleanLineStatus = cleanSportsStatusDisplay(line)
            if (line.equals(statusText, ignoreCase = true) || cleanLineStatus.equals(statusText, ignoreCase = true) || line.equals(league, ignoreCase = true)) continue
            if (appLabelStr.isNotBlank() && line.equals(appLabelStr, ignoreCase = true)) continue
            if (isPureScoreNumber(line)) continue
            if (hasScores && (line.contains("$score1-$score2") || line.contains("$score1 - $score2") || line.contains("$score1–$score2"))) continue
            if (isSportsGameStatusDisplayToken(line) && !line.contains('|')) continue
            if (pickedDetails.any { it.equals(line, ignoreCase = true) || it.contains(line, ignoreCase = true) || line.contains(it, ignoreCase = true) }) continue
            pickedDetails.add(line)
            if (pickedDetails.size >= 2) break
        }
        val detailText = pickedDetails.joinToString("\n")

        val smallIconFingerprint = extractNotificationSmallIconMonochromeFingerprint(sbn)
        var (logo1, logo2) = selectSportsTeamLogos(
            perViewLogos = rvInfo?.perViewLogos.orEmpty(),
            team1Name = team1Raw,
            team1Abbrev = team1Abbrev,
            team2Name = team2Raw,
            team2Abbrev = team2Abbrev,
            appLabel = appLabelStr,
            smallIconFingerprint = smallIconFingerprint
        )

        // Fallback for standard notifications (contentView == null, e.g. Google App Chime sports alerts):
        // recover team logos from Notification.getLargeIcon(), BigPictureStyle EXTRA_PICTURE / EXTRA_PICTURE_ICON,
        // and any Icon/Bitmap extras (including splitting composite dual-crest matchup thumbnails).
        val extraImgDiag = mutableListOf<String>()
        if (logo1 == null || logo2 == null) {
            val recovered = recoverSportsLogosFromNotificationExtras(
                sbn = sbn,
                notif = sbn.notification,
                extras = extras,
                rvInfo = rvInfo,
                team1Name = team1Raw,
                team1Abbrev = team1Abbrev,
                team2Name = team2Raw,
                team2Abbrev = team2Abbrev,
                appLabel = appLabelStr,
                smallIconFingerprint = smallIconFingerprint,
                existingLogo1 = logo1,
                existingLogo2 = logo2,
                diagNotes = extraImgDiag
            )
            logo1 = recovered.first
            logo2 = recovered.second
        }
        if ((logo1 == null && !isPlaceholderTeamCode(team1Abbrev)) ||
            (logo2 == null && !isPlaceholderTeamCode(team2Abbrev))
        ) {
            val listenerRef = WeakReference(this)
            val onLogoReady = {
                listenerRef.get()?.scheduleRefresh(REFRESH_DEBOUNCE_MS)
                Unit
            }
            val appCtx = applicationContext
            if (logo1 == null && !isPlaceholderTeamCode(team1Abbrev)) {
                logo1 = SportsTeamLogoResolver.resolveLogoOrFetchAsync(
                    context = appCtx,
                    teamName = team1Raw,
                    teamAbbrev = team1Abbrev,
                    leagueHint = resolvedLeague,
                    onLogoReady = onLogoReady
                )
            }
            if (logo2 == null && !isPlaceholderTeamCode(team2Abbrev)) {
                logo2 = SportsTeamLogoResolver.resolveLogoOrFetchAsync(
                    context = appCtx,
                    teamName = team2Raw,
                    teamAbbrev = team2Abbrev,
                    leagueHint = resolvedLeague,
                    onLogoReady = onLogoReady
                )
            }
        }

        // Throttled Info-level diagnostic (debug builds only) because Samsung logcat
        // tools strip Log.d; helps verify exact notification payload on devices with missing logos.
        if (dev.statuscraft.oneui9.BuildConfig.DEBUG) {
            val diagSig = "$team1Abbrev|$team2Abbrev|$score1-$score2|${logo1 != null}|${logo2 != null}|${statusText.take(20)}"
            val sbnKeyStr = sbn.key.orEmpty()
            if (sbnKeyStr.isNotEmpty() && sportsDiagCache[sbnKeyStr] != diagSig) {
                if (sportsDiagCache.size > 64) sportsDiagCache.clear()
                sportsDiagCache[sbnKeyStr] = diagSig
                fun clipDiag(cs: CharSequence?): String = cs?.toString()
                    ?.replace('\n', ' ')
                    ?.replace('\r', ' ')
                    ?.replace(Regex("\\s+"), " ")
                    ?.trim()
                    ?.take(48)
                    .orEmpty()
                val notifObj = sbn.notification
                val ch = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) notifObj?.channelId.orEmpty() else ""
                val rvLogosFlat = rvInfo?.perViewLogos?.flatten().orEmpty()
                val rvSummary = rvLogosFlat.take(4).joinToString(",") {
                    "${it.viewIdName.ifBlank { "?" }}:${it.sourceWidth}x${it.sourceHeight}:${if (it.isMonochrome) "m" else "c"}"
                }
                val skipDiagKeys = setOf(
                    Notification.EXTRA_TITLE, Notification.EXTRA_TEXT, Notification.EXTRA_BIG_TEXT,
                    "android.appInfo", "android.reduced.images", "android.showWhen", "android.showChronometer"
                )
                val extKeySummary = try {
                    extras?.keySet()?.filter { it !in skipDiagKeys }?.take(14)?.joinToString(",") { k ->
                        val shortK = k.removePrefix("android.")
                        val v = try {
                            @Suppress("DEPRECATION")
                            extras.get(k)
                        } catch (_: Throwable) {
                            null
                        }
                        val t = when (v) {
                            null -> "null"
                            is CharSequence -> "Str"
                            is Number, is Boolean -> "Num"
                            is Bitmap -> "Bmp(${v.width}x${v.height})"
                            is Icon -> "Icon"
                            is Bundle -> "Bundle(${v.size()})"
                            is Array<*> -> "Arr(${v.size})"
                            is List<*> -> "List(${v.size})"
                            else -> v.javaClass.simpleName
                        }
                        "$shortK:$t"
                    }.orEmpty()
                } catch (_: Throwable) {
                    ""
                }
                @Suppress("DEPRECATION")
                val hasCv = (notifObj?.contentView != null)
                @Suppress("DEPRECATION")
                val hasBigCv = (notifObj?.bigContentView != null)
                Log.i(
                    "StatusCraftSports",
                    "pkg=${sbn.packageName} ch=$ch flags=0x${Integer.toHexString(notifObj?.flags ?: 0)} " +
                        "cv=$hasCv/$hasBigCv teams=$team1Abbrev/$team2Abbrev score=$score1-$score2 " +
                        "logos=${logo1 != null}/${logo2 != null} " +
                        "title=\"${clipDiag(extras?.getCharSequence(Notification.EXTRA_TITLE))}\" " +
                        "text=\"${clipDiag(extras?.getCharSequence(Notification.EXTRA_TEXT))}\" " +
                        "big=\"${clipDiag(extras?.getCharSequence(Notification.EXTRA_BIG_TEXT))}\" " +
                        "rvL=${rvLogosFlat.size}[$rvSummary] " +
                        "extImgs=[${extraImgDiag.take(6).joinToString(",")}] " +
                        "extKeys=[$extKeySummary]"
                )
            }
        }

        val isLive = !isFinal && (!isPreGameStatus || hasScores)
        return LiveSportsScore(
            team1Name = team1Raw.ifBlank { team1Abbrev },
            team1Abbrev = team1Abbrev,
            team1Score = score1,
            team2Name = team2Raw.ifBlank { team2Abbrev },
            team2Abbrev = team2Abbrev,
            team2Score = score2,
            statusText = statusText,
            leagueText = resolvedLeague,
            detailText = detailText,
            team1Logo = logo1,
            team2Logo = logo2,
            isLive = isLive,
            isFinal = isFinal,
            kgMid = extractedKgMid
        )
    }

    private data class RawSportsExtraImage(
        val bitmap: Bitmap,
        val sourceKey: String,
        val contentDescription: String,
        val isResourceOrVector: Boolean
    )

    private fun loadIconPreservingAspect(icon: Icon?, pkgCtx: Context, maxDim: Int = 256): Pair<Bitmap, Boolean>? {
        if (icon == null) return null
        return try {
            val isResource = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                try {
                    icon.type == Icon.TYPE_RESOURCE
                } catch (_: Throwable) {
                    false
                }
            } else {
                false
            }
            val drawable = icon.loadDrawable(pkgCtx) ?: return null
            if (drawable is BitmapDrawable) {
                val scaled = scaleBitmapCapped(drawable.bitmap, maxDim) ?: return null
                return scaled to isResource
            }
            val iw = drawable.intrinsicWidth.takeIf { it > 0 } ?: 144
            val ih = drawable.intrinsicHeight.takeIf { it > 0 } ?: 144
            val scale = (maxDim.toFloat() / maxOf(iw, ih).toFloat()).coerceAtMost(1f)
            val dstW = (iw * scale).toInt().coerceIn(24, maxDim)
            val dstH = (ih * scale).toInt().coerceIn(24, maxDim)
            val bmp = drawDrawableToSoftwareBitmap(drawable, dstW, dstH) ?: return null
            bmp to true
        } catch (_: Throwable) {
            null
        }
    }

    private fun isSimilarColor(c1: Int, c2: Int, tol: Int = 26): Boolean {
        val dr = kotlin.math.abs(Color.red(c1) - Color.red(c2))
        val dg = kotlin.math.abs(Color.green(c1) - Color.green(c2))
        val db = kotlin.math.abs(Color.blue(c1) - Color.blue(c2))
        return dr <= tol && dg <= tol && db <= tol
    }

    private fun cropSubRegionToSquareLogo(
        src: Bitmap,
        minX: Int,
        minY: Int,
        maxX: Int,
        maxY: Int,
        bgColor: Int?,
        diagonalMaskMode: Int = 0, // 0 = none, -1 = keep top-left (x/w + y/h < splitD), +1 = keep bottom-right
        splitD: Float = 1.0f
    ): Bitmap? {
        val w = src.width
        val h = src.height
        val cropW = (maxX - minX + 1).coerceAtLeast(1)
        val cropH = (maxY - minY + 1).coerceAtLeast(1)
        if (cropW < 10 || cropH < 10) return null
        val aspect = maxOf(cropW.toFloat() / cropH.toFloat(), cropH.toFloat() / cropW.toFloat())
        if (aspect > 2.2f) return null

        val side = maxOf(cropW, cropH)
        val pad = (side * 0.08f).toInt().coerceAtLeast(2)
        val canvasSide = side + pad * 2
        val rawSquare = Bitmap.createBitmap(canvasSide, canvasSide, Bitmap.Config.ARGB_8888)
        val offX = pad + (side - cropW) / 2
        val offY = pad + (side - cropH) / 2
        val denomW = (w - 1).coerceAtLeast(1).toFloat()
        val denomH = (h - 1).coerceAtLeast(1).toFloat()

        for (y in minY..maxY) {
            for (x in minX..maxX) {
                if (diagonalMaskMode != 0) {
                    val d = (x / denomW) + (y / denomH)
                    if (diagonalMaskMode < 0 && d >= splitD) continue
                    if (diagonalMaskMode > 0 && d <= splitD) continue
                }
                val px = src.getPixel(x, y)
                val a = Color.alpha(px)
                if (a < 28) continue
                if (bgColor != null && a >= 200 && isSimilarColor(px, bgColor, 24)) continue
                rawSquare.setPixel(offX + (x - minX), offY + (y - minY), px)
            }
        }
        val finalBmp = scaleBitmapCapped(rawSquare, 96)
        if (finalBmp !== rawSquare && !rawSquare.isRecycled) {
            rawSquare.recycle()
        }
        return finalBmp
    }

    /**
     * Splits a single composite 2-team matchup bitmap (used in standard Notification largeIcon / BigPictureStyle)
     * into two cleanly cropped team crests:
     * - Layout A: side-by-side horizontal pair ([Team1]  [Team2]) with an empty or low-density center valley.
     * - Layout B: diagonal square matchup pair ([Team1] top-left, [Team2] bottom-right) with an empty anti-diagonal seam.
     * - Layout C: vertical split-color card (left half Team 1 color, right half Team 2 color) with a crest on each half.
     * - Layout D: adjacent / slightly overlapping dual team circles with a clear central hourglass valley.
     * Never splits centered single emblems (Google G, sport ball, single team crest) whose foreground peaks at center.
     */
    private fun trySplitCompositeMatchupBitmap(
        src: Bitmap?,
        diagOut: MutableList<String>? = null
    ): Pair<Bitmap, Bitmap>? {
        val soft = ensureSoftwareBitmap(src) ?: return null
        if (soft.width < 32 || soft.height < 20) {
            diagOut?.add("skip:small")
            return null
        }
        val aspect = maxOf(soft.width.toFloat() / soft.height.toFloat(), soft.height.toFloat() / soft.width.toFloat())
        if (aspect > 4.5f) {
            diagOut?.add("skip:aspect")
            return null
        }

        val work = scaleBitmapCapped(soft, 160) ?: return null
        val w = work.width
        val h = work.height
        if (w < 28 || h < 18) return null

        // Detect transparent vs uniform solid vs split-color card background from the 4 corners
        val corners = intArrayOf(
            work.getPixel(0, 0),
            work.getPixel(w - 1, 0),
            work.getPixel(0, h - 1),
            work.getPixel(w - 1, h - 1)
        )
        val transparentCorners = corners.count { Color.alpha(it) < 36 }
        val solidBgColor: Int? = if (transparentCorners < 3 &&
            corners.all { Color.alpha(it) >= 200 } &&
            isSimilarColor(corners[0], corners[1], 22) &&
            isSimilarColor(corners[0], corners[2], 22) &&
            isSimilarColor(corners[0], corners[3], 22)
        ) {
            corners[0]
        } else {
            null
        }

        // Layout C: Vertical split-color background (left half Team 1 color, right half Team 2 color)
        if (solidBgColor == null &&
            corners.all { Color.alpha(it) >= 200 } &&
            isSimilarColor(corners[0], corners[2], 24) &&
            isSimilarColor(corners[1], corners[3], 24) &&
            !isSimilarColor(corners[0], corners[1], 32)
        ) {
            val leftBg = corners[0]
            val rightBg = corners[1]
            val colLeftMatch = IntArray(w)
            val colRightMatch = IntArray(w)
            for (x in 0 until w) {
                var lm = 0
                var rm = 0
                for (y in 0 until h) {
                    val px = work.getPixel(x, y)
                    if (isSimilarColor(px, leftBg, 28)) lm++
                    if (isSimilarColor(px, rightBg, 28)) rm++
                }
                colLeftMatch[x] = lm
                colRightMatch[x] = rm
            }
            val prefLeft = IntArray(w + 1)
            val prefRight = IntArray(w + 1)
            for (x in 0 until w) {
                prefLeft[x + 1] = prefLeft[x] + colLeftMatch[x]
                prefRight[x + 1] = prefRight[x] + colRightMatch[x]
            }
            val sStart = (w * 0.38f).toInt().coerceIn(4, w - 5)
            val sEnd = (w * 0.62f).toInt().coerceIn(sStart + 1, w - 4)
            var seamX = w / 2
            var bestScore = -1
            for (x in sStart..sEnd) {
                val score = prefLeft[x] + (prefRight[w] - prefRight[x])
                if (score > bestScore || (score == bestScore && kotlin.math.abs(x - w / 2) < kotlin.math.abs(seamX - w / 2))) {
                    bestScore = score
                    seamX = x
                }
            }
            val leftArea = (seamX * h).coerceAtLeast(1)
            val rightArea = ((w - seamX) * h).coerceAtLeast(1)
            val leftBgRatio = prefLeft[seamX].toFloat() / leftArea.toFloat()
            val rightBgRatio = (prefRight[w] - prefRight[seamX]).toFloat() / rightArea.toFloat()
            if (leftBgRatio >= 0.22f && rightBgRatio >= 0.22f) {
                var lMinX = seamX; var lMaxX = -1; var lMinY = h; var lMaxY = -1; var lCnt = 0
                var rMinX = w; var rMaxX = -1; var rMinY = h; var rMaxY = -1; var rCnt = 0
                for (y in 0 until h) {
                    for (x in 0 until seamX) {
                        val px = work.getPixel(x, y)
                        if (Color.alpha(px) >= 40 && !isSimilarColor(px, leftBg, 28)) {
                            lCnt++
                            if (x < lMinX) lMinX = x; if (x > lMaxX) lMaxX = x
                            if (y < lMinY) lMinY = y; if (y > lMaxY) lMaxY = y
                        }
                    }
                    for (x in seamX until w) {
                        val px = work.getPixel(x, y)
                        if (Color.alpha(px) >= 40 && !isSimilarColor(px, rightBg, 28)) {
                            rCnt++
                            if (x < rMinX) rMinX = x; if (x > rMaxX) rMaxX = x
                            if (y < rMinY) rMinY = y; if (y > rMaxY) rMaxY = y
                        }
                    }
                }
                val minCrestPx = ((w * h) / 60).coerceAtLeast(20)
                if (lCnt >= minCrestPx && rCnt >= minCrestPx && lMaxX > lMinX && rMaxX > rMinX) {
                    val b1 = cropSubRegionToSquareLogo(work, lMinX, lMinY, lMaxX, lMaxY, leftBg)
                    val b2 = cropSubRegionToSquareLogo(work, rMinX, rMinY, rMaxX, rMaxY, rightBg)
                    val a1 = analyzeLogoBitmap(b1)
                    val a2 = analyzeLogoBitmap(b2)
                    if (a1 != null && a2 != null && a1.fingerprint != a2.fingerprint) {
                        if (!a1.isMonochrome || !a2.isMonochrome) {
                            diagOut?.add("split:C")
                            return a1.bitmap to a2.bitmap
                        }
                        // White/monochrome crests on distinct team-colored halves: preserve colored team badge tiles
                        val padY = ((h - seamX).coerceAtLeast(0)) / 2
                        val tile1 = cropSubRegionToSquareLogo(work, 0, padY, seamX - 1, (h - 1 - padY).coerceAtLeast(padY + 10), null)
                        val padY2 = ((h - (w - seamX)).coerceAtLeast(0)) / 2
                        val tile2 = cropSubRegionToSquareLogo(work, seamX, padY2, w - 1, (h - 1 - padY2).coerceAtLeast(padY2 + 10), null)
                        val ta1 = analyzeLogoBitmap(tile1)
                        val ta2 = analyzeLogoBitmap(tile2)
                        if (ta1 != null && ta2 != null && ta1.fingerprint != ta2.fingerprint) {
                            diagOut?.add("split:C-tile")
                            return ta1.bitmap to ta2.bitmap
                        }
                    }
                }
            }
        }

        val fg = BooleanArray(w * h)
        val colCount = IntArray(w)
        var totalFg = 0
        for (y in 0 until h) {
            val rowOff = y * w
            for (x in 0 until w) {
                val px = work.getPixel(x, y)
                val a = Color.alpha(px)
                val isFg = if (a < 32) {
                    false
                } else if (solidBgColor != null && a >= 200 && isSimilarColor(px, solidBgColor, 26)) {
                    false
                } else {
                    true
                }
                if (isFg) {
                    fg[rowOff + x] = true
                    colCount[x]++
                    totalFg++
                }
            }
        }
        if (totalFg < (w * h) / 25) {
            diagOut?.add("skip:empty")
            return null
        }

        // Layout A: Side-by-side horizontal matchup split
        val midStart = (w * 0.34f).toInt().coerceIn(2, w - 3)
        val midEnd = (w * 0.66f).toInt().coerceIn(midStart + 1, w - 2)
        var bestSplitX = -1
        var minCol = Int.MAX_VALUE
        for (x in midStart..midEnd) {
            val c = colCount[x]
            if (c < minCol || (c == minCol && kotlin.math.abs(x - w / 2) < kotlin.math.abs(bestSplitX - w / 2))) {
                minCol = c
                bestSplitX = x
            }
        }
        var leftPeak = 0
        var leftPeakX = 0
        for (x in 0 until bestSplitX) {
            if (colCount[x] > leftPeak) {
                leftPeak = colCount[x]
                leftPeakX = x
            }
        }
        var rightPeak = 0
        var rightPeakX = w - 1
        for (x in (bestSplitX + 1) until w) {
            if (colCount[x] > rightPeak) {
                rightPeak = colCount[x]
                rightPeakX = x
            }
        }

        fun tryCropVerticalSplit(splitX: Int, tag: String): Pair<Bitmap, Bitmap>? {
            var lMinX = w; var lMaxX = -1; var lMinY = h; var lMaxY = -1; var lCnt = 0
            var rMinX = w; var rMaxX = -1; var rMinY = h; var rMaxY = -1; var rCnt = 0
            for (y in 0 until h) {
                val rowOff = y * w
                for (x in 0 until splitX) {
                    if (fg[rowOff + x]) {
                        lCnt++
                        if (x < lMinX) lMinX = x; if (x > lMaxX) lMaxX = x
                        if (y < lMinY) lMinY = y; if (y > lMaxY) lMaxY = y
                    }
                }
                for (x in (splitX + 1) until w) {
                    if (fg[rowOff + x]) {
                        rCnt++
                        if (x < rMinX) rMinX = x; if (x > rMaxX) rMaxX = x
                        if (y < rMinY) rMinY = y; if (y > rMaxY) rMaxY = y
                    }
                }
            }
            val minHalfPixels = ((w * h) / 48).coerceAtLeast(24)
            if (lCnt >= minHalfPixels && rCnt >= minHalfPixels && lMaxX > lMinX && rMaxX > rMinX) {
                val b1 = cropSubRegionToSquareLogo(work, lMinX, lMinY, lMaxX, lMaxY, solidBgColor)
                val b2 = cropSubRegionToSquareLogo(work, rMinX, rMinY, rMaxX, rMaxY, solidBgColor)
                val a1 = analyzeLogoBitmap(b1)
                val a2 = analyzeLogoBitmap(b2)
                if (a1 != null && a2 != null && a1.fingerprint != a2.fingerprint && (!a1.isMonochrome || !a2.isMonochrome)) {
                    diagOut?.add(tag)
                    return a1.bitmap to a2.bitmap
                }
            }
            return null
        }

        val valleyThreshold = if (w.toFloat() / h.toFloat() >= 1.55f) (h * 0.12f).toInt() else (h * 0.04f).toInt()
        if (bestSplitX > 0 &&
            minCol <= valleyThreshold &&
            leftPeak >= (h * 0.22f).toInt().coerceAtLeast(6) &&
            rightPeak >= (h * 0.22f).toInt().coerceAtLeast(6) &&
            minCol * 3 < leftPeak && minCol * 3 < rightPeak
        ) {
            tryCropVerticalSplit(bestSplitX, "split:A")?.let { return it }
        }

        // Layout D: Adjacent or slightly overlapping dual team circles/badges (clear hourglass valley at center)
        val minPeak = minOf(leftPeak, rightPeak)
        if (bestSplitX in (w * 0.40f).toInt()..(w * 0.60f).toInt() &&
            minPeak >= (h * 0.32f).toInt().coerceAtLeast(8) &&
            minCol <= (minPeak * 0.58f).toInt() &&
            leftPeakX <= (w * 0.38f).toInt() &&
            rightPeakX >= (w * 0.62f).toInt() &&
            (w.toFloat() / h.toFloat() >= 1.28f || transparentCorners >= 3 || solidBgColor != null)
        ) {
            tryCropVerticalSplit(bestSplitX, "split:D")?.let { return it }
        }

        // Layout B: Diagonal square matchup split (top-left Team 1 + bottom-right Team 2)
        if (aspect <= 1.35f) {
            val bins = IntArray(40)
            val denomW = (w - 1).coerceAtLeast(1).toFloat()
            val denomH = (h - 1).coerceAtLeast(1).toFloat()
            for (y in 0 until h) {
                val rowOff = y * w
                val ny = y / denomH
                for (x in 0 until w) {
                    if (fg[rowOff + x]) {
                        val d = (x / denomW) + ny
                        val bin = (d * 20f).toInt().coerceIn(0, 39)
                        bins[bin]++
                    }
                }
            }
            var bestBin = -1
            var minBin = Int.MAX_VALUE
            for (b in 16..24) {
                if (bins[b] < minBin || (bins[b] == minBin && kotlin.math.abs(b - 20) < kotlin.math.abs(bestBin - 20))) {
                    minBin = bins[b]
                    bestBin = b
                }
            }
            var tlPeak = 0
            for (b in 2 until bestBin) if (bins[b] > tlPeak) tlPeak = bins[b]
            var brPeak = 0
            for (b in (bestBin + 1) until 38) if (bins[b] > brPeak) brPeak = bins[b]
            val diagMaxMin = (minOf(w, h) * 0.05f).toInt().coerceAtLeast(2)
            if (bestBin in 16..24 &&
                minBin <= diagMaxMin &&
                tlPeak >= (minOf(w, h) * 0.25f).toInt().coerceAtLeast(8) &&
                brPeak >= (minOf(w, h) * 0.25f).toInt().coerceAtLeast(8) &&
                minBin * 4 < tlPeak && minBin * 4 < brPeak
            ) {
                val splitD = (bestBin + 0.5f) / 20f
                var lMinX = w; var lMaxX = -1; var lMinY = h; var lMaxY = -1; var lCnt = 0
                var rMinX = w; var rMaxX = -1; var rMinY = h; var rMaxY = -1; var rCnt = 0
                for (y in 0 until h) {
                    val rowOff = y * w
                    val ny = y / denomH
                    for (x in 0 until w) {
                        if (!fg[rowOff + x]) continue
                        val d = (x / denomW) + ny
                        if (d < splitD) {
                            lCnt++
                            if (x < lMinX) lMinX = x; if (x > lMaxX) lMaxX = x
                            if (y < lMinY) lMinY = y; if (y > lMaxY) lMaxY = y
                        } else if (d > splitD) {
                            rCnt++
                            if (x < rMinX) rMinX = x; if (x > rMaxX) rMaxX = x
                            if (y < rMinY) rMinY = y; if (y > rMaxY) rMaxY = y
                        }
                    }
                }
                val minHalfPixels = ((w * h) / 48).coerceAtLeast(24)
                if (lCnt >= minHalfPixels && rCnt >= minHalfPixels && lMaxX > lMinX && rMaxX > rMinX) {
                    val b1 = cropSubRegionToSquareLogo(work, lMinX, lMinY, lMaxX, lMaxY, solidBgColor, -1, splitD)
                    val b2 = cropSubRegionToSquareLogo(work, rMinX, rMinY, rMaxX, rMaxY, solidBgColor, +1, splitD)
                    val a1 = analyzeLogoBitmap(b1)
                    val a2 = analyzeLogoBitmap(b2)
                    if (a1 != null && a2 != null && a1.fingerprint != a2.fingerprint && (!a1.isMonochrome || !a2.isMonochrome)) {
                        diagOut?.add("split:B")
                        return a1.bitmap to a2.bitmap
                    }
                }
            }
        }
        diagOut?.add("noSplit(v=$minCol/${leftPeak}/${rightPeak},bg=${solidBgColor != null},tr=$transparentCorners)")
        return null
    }

    @Suppress("DEPRECATION")
    private fun recoverSportsLogosFromNotificationExtras(
        sbn: StatusBarNotification,
        notif: Notification?,
        extras: Bundle?,
        rvInfo: RemoteViewsLiveInfo?,
        team1Name: String,
        team1Abbrev: String,
        team2Name: String,
        team2Abbrev: String,
        appLabel: String,
        smallIconFingerprint: Long,
        existingLogo1: Bitmap?,
        existingLogo2: Bitmap?,
        diagNotes: MutableList<String>? = null
    ): Pair<Bitmap?, Bitmap?> {
        if (notif == null) return existingLogo1 to existingLogo2
        val pkg = sbn.packageName.orEmpty()
        val pkgCtx = getCachedPackageContext(pkg)
        val appIconFp = resolveAppLauncherBitmap(pkg)?.let { analyzeLogoBitmap(it)?.fingerprint } ?: 0L
        val picDesc = extras?.getCharSequence("android.pictureContentDescription")?.toString()?.trim().orEmpty()

        val rawImages = mutableListOf<RawSportsExtraImage>()
        val seenSizes = HashSet<String>()

        fun addRawBitmap(bmp: Bitmap?, key: String, desc: String, isRes: Boolean) {
            val scaled = scaleBitmapCapped(bmp, 256) ?: return
            if (scaled.width < 16 || scaled.height < 16) return
            val sig = "${scaled.width}x${scaled.height}:${scaled.getPixel(scaled.width / 2, scaled.height / 2)}:${scaled.getPixel(scaled.width / 4, scaled.height / 2)}"
            if (!seenSizes.add(sig)) return
            // Skip exact match with app launcher icon or small status icon
            val singleAnalysis = analyzeLogoBitmap(scaled)
            if (singleAnalysis != null) {
                if (appIconFp != 0L && singleAnalysis.fingerprint == appIconFp) {
                    diagNotes?.add("$key:${scaled.width}x${scaled.height}(appIcon)")
                    return
                }
                if (smallIconFingerprint != 0L && singleAnalysis.isMonochrome && singleAnalysis.fingerprint == smallIconFingerprint) {
                    diagNotes?.add("$key:${scaled.width}x${scaled.height}(smallIcon)")
                    return
                }
            }
            diagNotes?.add("$key:${scaled.width}x${scaled.height}:${if (singleAnalysis?.isMonochrome == true) "m" else "c"}")
            rawImages.add(RawSportsExtraImage(scaled, key, desc, isRes))
        }

        fun addFromAny(value: Any?, key: String, desc: String) {
            when (value) {
                is Bitmap -> addRawBitmap(value, key, desc, false)
                is Icon -> loadIconPreservingAspect(value, pkgCtx, 256)?.let { (bmp, isRes) ->
                    addRawBitmap(bmp, key, desc, isRes)
                }
            }
        }

        // 1. Standard Notification largeIcon & BigPictureStyle image slots
        try {
            addFromAny(notif.getLargeIcon(), "largeIcon", picDesc)
        } catch (_: Throwable) {
        }
        if (extras != null) {
            val priorityKeys = listOf(
                "android.pictureIcon",
                Notification.EXTRA_PICTURE,
                Notification.EXTRA_LARGE_ICON_BIG,
                Notification.EXTRA_LARGE_ICON
            )
            for (k in priorityKeys) {
                try {
                    addFromAny(extras.get(k), k.removePrefix("android."), picDesc)
                } catch (_: Throwable) {
                }
            }
            for (k in extras.keySet()) {
                if (k in priorityKeys) continue
                val lk = k.lowercase(Locale.US)
                if (lk.contains("smallicon") || lk.contains("appicon")) continue
                val v = try {
                    extras.get(k)
                } catch (_: Throwable) {
                    null
                }
                when (v) {
                    is Bitmap, is Icon -> addFromAny(v, k.removePrefix("android."), "")
                    is Bundle -> {
                        for (sk in v.keySet()) {
                            val sv = try { v.get(sk) } catch (_: Throwable) { null }
                            if (sv is Bitmap || sv is Icon) addFromAny(sv, "${k.removePrefix("android.")}.$sk", "")
                        }
                    }
                    is Array<*> -> {
                        v.forEachIndexed { idx, elem ->
                            if (elem is Bitmap || elem is Icon) addFromAny(elem, "${k.removePrefix("android.")}[$idx]", "")
                        }
                    }
                    is List<*> -> {
                        v.forEachIndexed { idx, elem ->
                            if (elem is Bitmap || elem is Icon) addFromAny(elem, "${k.removePrefix("android.")}[$idx]", "")
                        }
                    }
                }
            }
        }
        // Also inspect publicVersion when visibility == PRIVATE
        val pub = notif.publicVersion
        if (pub != null) {
            try {
                addFromAny(pub.getLargeIcon(), "pub.largeIcon", "")
            } catch (_: Throwable) {
            }
            pub.extras?.let { pe ->
                try {
                    addFromAny(pe.get("android.pictureIcon"), "pub.pictureIcon", "")
                    addFromAny(pe.get(Notification.EXTRA_PICTURE), "pub.picture", "")
                } catch (_: Throwable) {
                }
            }
        }

        // Also consider any single right_icon / big_picture candidate already extracted from RemoteViews
        rvInfo?.perViewLogos?.flatten()?.forEach { cand ->
            val id = cand.viewIdName.lowercase(Locale.US)
            if ((id == "right_icon" || id == "big_picture") && !cand.bitmap.isRecycled) {
                addRawBitmap(cand.bitmap, "rv.$id", cand.contentDescription, cand.isResourceOrVector)
            }
        }

        if (rawImages.isEmpty()) return existingLogo1 to existingLogo2

        // Path A: Try splitting a composite dual-crest matchup image (side-by-side, diagonal, split-color, or dual-circle)
        if (existingLogo1 == null && existingLogo2 == null) {
            for (img in rawImages) {
                val split = trySplitCompositeMatchupBitmap(img.bitmap, diagNotes)
                if (split != null) {
                    return split.first to split.second
                }
            }
        }

        // Path B: If extras yielded 2+ distinct logo-shaped images, run them through selectSportsTeamLogos
        val extraCandidates = mutableListOf<ExtractedLogoCandidate>()
        for (img in rawImages) {
            val analysis = analyzeLogoBitmap(img.bitmap) ?: continue
            extraCandidates.add(
                ExtractedLogoCandidate(
                    bitmap = analysis.bitmap,
                    viewIdName = "",
                    contentDescription = img.contentDescription,
                    nearbyText = "",
                    layoutSizePx = maxOf(analysis.sourceWidth, analysis.sourceHeight),
                    sourceWidth = analysis.sourceWidth,
                    sourceHeight = analysis.sourceHeight,
                    isResourceOrVector = img.isResourceOrVector,
                    isMonochrome = analysis.isMonochrome,
                    colorBuckets = analysis.colorBuckets,
                    fingerprint = analysis.fingerprint,
                    orderIndex = extraCandidates.size
                )
            )
        }
        if (extraCandidates.size >= 2) {
            val (p1, p2) = selectSportsTeamLogos(
                perViewLogos = listOf(extraCandidates),
                team1Name = team1Name,
                team1Abbrev = team1Abbrev,
                team2Name = team2Name,
                team2Abbrev = team2Abbrev,
                appLabel = appLabel,
                smallIconFingerprint = smallIconFingerprint
            )
            val r1 = existingLogo1 ?: p1
            val r2 = existingLogo2 ?: p2
            if (r1 != null || r2 != null) return r1 to r2
        }

        // Path C: Single non-chrome colored bitmap explicitly matching team1 or team2 by description
        var out1 = existingLogo1
        var out2 = existingLogo2
        for (cand in extraCandidates) {
            if (cand.isMonochrome || cand.contentDescription.isBlank()) continue
            val m1 = matchesTeamHint(cand.contentDescription, team1Name, team1Abbrev)
            val m2 = matchesTeamHint(cand.contentDescription, team2Name, team2Abbrev)
            if (m1 && !m2 && out1 == null) out1 = cand.bitmap
            else if (m2 && !m1 && out2 == null) out2 = cand.bitmap
        }
        return out1 to out2
    }

    private fun isTeamLikeViewId(idName: String): Boolean {
        if (idName.isBlank()) return false
        return idName.contains("team") ||
            idName.contains("competitor") ||
            idName.contains("participant") ||
            idName.contains("club") ||
            idName.contains("away") ||
            idName.contains("home") ||
            idName.contains("visitor") ||
            idName.contains("crest") ||
            idName.contains("emblem") ||
            (idName.contains("logo") && !idName.contains("app") && !idName.contains("google") && !idName.contains("league") && !idName.contains("sport") && !idName.contains("brand")) ||
            (idName.contains("badge") && !idName.contains("sport") && !idName.contains("league") && !idName.contains("status"))
    }

    private fun extractNotificationSmallIconMonochromeFingerprint(sbn: StatusBarNotification): Long {
        return try {
            val icon = sbn.notification?.smallIcon ?: return 0L
            val pkgCtx = getCachedPackageContext(sbn.packageName)
            val drawable = icon.loadDrawable(pkgCtx) ?: return 0L
            val (analysis, _) = renderCandidateLogoAnalysis(drawable) ?: return 0L
            if (analysis.isMonochrome) analysis.fingerprint else 0L
        } catch (_: Throwable) {
            0L
        }
    }

    private fun isNonTeamChromeCandidate(
        c: ExtractedLogoCandidate,
        team1Name: String,
        team1Abbrev: String,
        team2Name: String,
        team2Abbrev: String,
        appLabel: String,
        smallIconFingerprint: Long = 0L
    ): Boolean {
        if (c.bitmap.isRecycled) return true
        val id = c.viewIdName.lowercase(Locale.US)
        val cd = c.contentDescription.lowercase(Locale.US)
        val matchesAnyTeam = matchesTeamHint(cd, team1Name, team1Abbrev) ||
            matchesTeamHint(cd, team2Name, team2Abbrev)
        if (!matchesAnyTeam && smallIconFingerprint != 0L && c.isMonochrome && c.fingerprint == smallIconFingerprint) {
            return true
        }
        if (!matchesAnyTeam && id.isNotBlank() && !isTeamLikeViewId(id)) {
            val chromeIdTokens = listOf(
                "sport_icon", "sport_badge", "sport_image", "sport_logo", "sporticon",
                "league_icon", "league_logo", "leagueicon",
                "header_icon", "app_icon", "small_icon", "notif_icon", "notification_icon",
                "right_icon", "google", "brand", "provider", "source_icon",
                "close", "dismiss", "cancel", "expand", "collapse", "chevron", "arrow", "caret",
                "more", "overflow", "menu", "settings", "pin", "star", "fav", "bookmark", "share", "refresh",
                "possession", "serving", "ball_icon", "status_icon", "live_dot", "live_icon",
                "indicator", "divider", "separator", "background", "scrim", "action_", "button_", "trophy", "bell"
            )
            if (chromeIdTokens.any { id.contains(it) } || id == "icon" || id == "sport" || id == "league") {
                return true
            }
        }
        if (!matchesAnyTeam && cd.isNotBlank()) {
            val trimmedCd = cd.replace(Regex("[^a-z0-9 ]+"), " ").replace(Regex("\\s+"), " ").trim()
            val appLower = appLabel.lowercase(Locale.US).trim()
            val genericSportOrChromeDescs = setOf(
                "football", "american football", "nfl", "ncaa", "ncaa football", "college football",
                "basketball", "nba", "wnba", "college basketball",
                "baseball", "mlb", "hockey", "ice hockey", "nhl",
                "soccer", "mls", "premier league", "epl", "la liga", "champions league", "uefa",
                "tennis", "atp", "wta", "golf", "pga", "cricket", "ipl", "rugby",
                "racing", "f1", "formula 1", "nascar", "ufc", "mma", "boxing",
                "sport", "sports", "live", "live score", "score", "scores", "game", "match",
                "google", "espn", "yahoo", "cbs sports", "thescore", "bleacher report",
                "close", "dismiss", "expand", "collapse", "more", "more options", "settings",
                "pin", "unpin", "follow", "unfollow", "possession", "ball", "serving"
            )
            if (trimmedCd in genericSportOrChromeDescs || (appLower.isNotBlank() && trimmedCd == appLower)) {
                return true
            }
            if (trimmedCd.endsWith(" icon") || trimmedCd.startsWith("dismiss ") || trimmedCd.startsWith("close ")) {
                return true
            }
        }
        return false
    }

    private fun matchesTeamHint(rawText: String, teamName: String, teamAbbrev: String): Boolean {
        val text = rawText.lowercase(Locale.US).replace(Regex("[^a-z0-9 ]+"), " ").replace(Regex("\\s+"), " ").trim()
        if (text.isBlank()) return false
        val words = text.split(" ").filter { it.isNotBlank() }
        if (words.isEmpty()) return false

        val cleanName = teamName.lowercase(Locale.US).replace(Regex("[^a-z0-9 ]+"), " ").replace(Regex("\\s+"), " ").trim()
        val cleanAbbr = teamAbbrev.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "").trim()

        if (cleanName.length >= 2 && (text == cleanName || text.contains(" $cleanName ") || text.startsWith("$cleanName ") || text.endsWith(" $cleanName"))) {
            return true
        }
        if (cleanAbbr.length >= 2) {
            if (words.any { it == cleanAbbr }) return true
            // Initials match (e.g. "Los Angeles Chargers" -> "lac", "San Francisco 49ers" -> "sf4" starts with "sf")
            if (words.size >= 2) {
                val initials = words.map { it[0] }.joinToString("")
                if (initials == cleanAbbr || (cleanAbbr.length >= 2 && initials.startsWith(cleanAbbr))) {
                    return true
                }
            }
            // Prefix match on 3+ letter city/team abbreviation (e.g. "TOR" -> "Toronto", "PHI" -> "Philadelphia")
            if (cleanAbbr.length >= 3 && words.any { it.length >= 4 && it.startsWith(cleanAbbr) }) {
                return true
            }
        }
        // Significant nickname word match (e.g. "49ers", "Chargers", "Lakers", "Arsenal")
        val stopWords = setOf("the", "los", "san", "new", "las", "st", "fc", "sc", "ac", "cf", "utd", "united", "city", "state", "team", "logo", "icon", "badge", "crest")
        val nameTokens = cleanName.split(" ").filter { it.length >= 3 && it !in stopWords }
        if (nameTokens.isNotEmpty() && nameTokens.any { tok -> words.any { it == tok } }) {
            return true
        }
        return false
    }

    private fun selectSportsTeamLogos(
        perViewLogos: List<List<ExtractedLogoCandidate>>,
        team1Name: String,
        team1Abbrev: String,
        team2Name: String,
        team2Abbrev: String,
        appLabel: String,
        smallIconFingerprint: Long = 0L
    ): Pair<Bitmap?, Bitmap?> {
        if (perViewLogos.isEmpty()) return null to null

        var bestScore = Int.MIN_VALUE
        var bestPair: Pair<Bitmap?, Bitmap?> = null to null
        var fallbackSingleT1: ExtractedLogoCandidate? = null
        var fallbackSingleT1Score = Int.MIN_VALUE
        var fallbackSingleT2: ExtractedLogoCandidate? = null
        var fallbackSingleT2Score = Int.MIN_VALUE

        for (rawGroup in perViewLogos) {
            if (rawGroup.isEmpty()) continue
            val maxSizeInGroup = rawGroup.maxOfOrNull { it.layoutSizePx } ?: 0
            val filtered = rawGroup.filter { c ->
                if (isNonTeamChromeCandidate(c, team1Name, team1Abbrev, team2Name, team2Abbrev, appLabel, smallIconFingerprint)) {
                    false
                } else if (maxSizeInGroup >= 40 && c.layoutSizePx in 1..20 && !isTeamLikeViewId(c.viewIdName)) {
                    // Reject tiny 16–20px sub-icons (possession dot, live dot, mini header icon) when real badges exist
                    false
                } else {
                    true
                }
            }
            if (filtered.isEmpty()) continue

            // Deduplicate exact identical bitmaps inside the same view while keeping distinct team logos
            val unique = mutableListOf<ExtractedLogoCandidate>()
            for (c in filtered) {
                if (unique.none { it.fingerprint == c.fingerprint && it.sourceWidth == c.sourceWidth && it.sourceHeight == c.sourceHeight }) {
                    unique.add(c)
                }
            }

            // Pass 1: Direct team identity matching via contentDescription or sibling nearbyText
            val t1Matches = mutableListOf<ExtractedLogoCandidate>()
            val t2Matches = mutableListOf<ExtractedLogoCandidate>()
            for (c in unique) {
                val cdM1 = matchesTeamHint(c.contentDescription, team1Name, team1Abbrev)
                val cdM2 = matchesTeamHint(c.contentDescription, team2Name, team2Abbrev)
                val looksGenericRes = c.isMonochrome && c.isResourceOrVector && !isTeamLikeViewId(c.viewIdName)
                if (looksGenericRes && !cdM1 && !cdM2) continue
                val hint = "${c.contentDescription} ${c.nearbyText}".trim()
                if (hint.isBlank()) continue
                val m1 = cdM1 || matchesTeamHint(hint, team1Name, team1Abbrev)
                val m2 = cdM2 || matchesTeamHint(hint, team2Name, team2Abbrev)
                if (m1 && !m2) {
                    t1Matches.add(c)
                    val s = (if (!c.isResourceOrVector) 100 else 0) + (if (!c.isMonochrome) 50 else 0) + (if (cdM1) 40 else 0) + c.layoutSizePx
                    if (s > fallbackSingleT1Score && (!c.isResourceOrVector || !c.isMonochrome)) {
                        fallbackSingleT1Score = s
                        fallbackSingleT1 = c
                    }
                } else if (m2 && !m1) {
                    t2Matches.add(c)
                    val s = (if (!c.isResourceOrVector) 100 else 0) + (if (!c.isMonochrome) 50 else 0) + (if (cdM2) 40 else 0) + c.layoutSizePx
                    if (s > fallbackSingleT2Score && (!c.isResourceOrVector || !c.isMonochrome)) {
                        fallbackSingleT2Score = s
                        fallbackSingleT2 = c
                    }
                }
            }
            if (t1Matches.isNotEmpty() && t2Matches.isNotEmpty()) {
                val pick1 = t1Matches.maxByOrNull { c ->
                    (if (!c.isResourceOrVector) 100 else 0) + (if (!c.isMonochrome) 40 else 0) + (if (isTeamLikeViewId(c.viewIdName)) 30 else 0) + c.layoutSizePx
                }
                val pick2 = t2Matches.filter { it !== pick1 }.maxByOrNull { c ->
                    (if (!c.isResourceOrVector) 100 else 0) + (if (!c.isMonochrome) 40 else 0) + (if (isTeamLikeViewId(c.viewIdName)) 30 else 0) + c.layoutSizePx
                }
                if (pick1 != null && pick2 != null) {
                    val directScore = 10_000 +
                        (if (!pick1.isResourceOrVector) 100 else 0) +
                        (if (!pick2.isResourceOrVector) 100 else 0) +
                        (if (!pick1.isMonochrome) 40 else 0) +
                        (if (!pick2.isMonochrome) 40 else 0)
                    if (directScore > bestScore) {
                        bestScore = directScore
                        bestPair = pick1.bitmap to pick2.bitmap
                    }
                    continue
                }
            }

            // Pass 2: Evaluate every ordered pair (a, b) inside THIS same RemoteViews
            if (unique.size >= 2) {
                for (i in 0 until unique.size) {
                    for (j in i + 1 until unique.size) {
                        val a = unique[i]
                        val b = unique[j]
                        if (a.fingerprint == b.fingerprint) continue

                        val aHint = "${a.contentDescription} ${a.nearbyText}".trim()
                        val bHint = "${b.contentDescription} ${b.nearbyText}".trim()
                        val aIsT1 = matchesTeamHint(aHint, team1Name, team1Abbrev) && !matchesTeamHint(aHint, team2Name, team2Abbrev)
                        val aIsT2 = matchesTeamHint(aHint, team2Name, team2Abbrev) && !matchesTeamHint(aHint, team1Name, team1Abbrev)
                        val bIsT1 = matchesTeamHint(bHint, team1Name, team1Abbrev) && !matchesTeamHint(bHint, team2Name, team2Abbrev)
                        val bIsT2 = matchesTeamHint(bHint, team2Name, team2Abbrev) && !matchesTeamHint(bHint, team1Name, team1Abbrev)

                        val aLooksGenericSportIcon = a.isMonochrome && a.isResourceOrVector && !isTeamLikeViewId(a.viewIdName) && !aIsT1 && !aIsT2
                        val bLooksGenericSportIcon = b.isMonochrome && b.isResourceOrVector && !isTeamLikeViewId(b.viewIdName) && !bIsT1 && !bIsT2
                        // Never accept a pair made of two generic monochrome bundled/vector icons
                        if (aLooksGenericSportIcon && bLooksGenericSportIcon) continue

                        val sizeA = maxOf(a.layoutSizePx, a.sourceWidth, a.sourceHeight).coerceAtLeast(1)
                        val sizeB = maxOf(b.layoutSizePx, b.sourceWidth, b.sourceHeight).coerceAtLeast(1)
                        val sizeRatio = maxOf(sizeA.toFloat() / sizeB.toFloat(), sizeB.toFloat() / sizeA.toFloat())

                        // Asymmetric monochrome guard: never pair a generic sport icon (football/basketball/puck)
                        // with a lone colored team logo when the monochrome icon is a bundled vector/resource or a different size.
                        // Real monochrome team logos (e.g. Raiders, Spurs, Yankees) are loaded as dynamic equal-sized bitmaps.
                        if (a.isMonochrome != b.isMonochrome) {
                            val mono = if (a.isMonochrome) a else b
                            val monoMatchedTeam = if (a.isMonochrome) (aIsT1 || aIsT2) else (bIsT1 || bIsT2)
                            if (!monoMatchedTeam && !isTeamLikeViewId(mono.viewIdName)) {
                                if (mono.isResourceOrVector || sizeRatio > 1.18f) continue
                            }
                        }

                        var pairScore = 0
                        if (!a.isResourceOrVector) pairScore += 75 else pairScore -= 45
                        if (!b.isResourceOrVector) pairScore += 75 else pairScore -= 45
                        if (!a.isResourceOrVector && !b.isResourceOrVector) pairScore += 50

                        if (!a.isMonochrome) pairScore += 55 else pairScore -= 55
                        if (!b.isMonochrome) pairScore += 55 else pairScore -= 55
                        if (!a.isMonochrome && !b.isMonochrome) pairScore += 45
                        if (aLooksGenericSportIcon) pairScore -= 140
                        if (bLooksGenericSportIcon) pairScore -= 140

                        pairScore += minOf(a.colorBuckets, 6) * 4 + minOf(b.colorBuckets, 6) * 4

                        // Real team logos in a scoreboard are a matched-size pair
                        when {
                            sizeRatio <= 1.06f -> pairScore += 60
                            sizeRatio <= 1.22f -> pairScore += 32
                            sizeRatio >= 1.45f -> pairScore -= 75
                        }
                        if (a.sourceWidth == b.sourceWidth && a.sourceHeight == b.sourceHeight && a.sourceWidth >= 24) {
                            pairScore += 35
                        }
                        if (sizeA >= 36) pairScore += 18
                        if (sizeB >= 36) pairScore += 18

                        if (isTeamLikeViewId(a.viewIdName)) pairScore += 55
                        if (isTeamLikeViewId(b.viewIdName)) pairScore += 55

                        // Structural symmetry: team logos share the same scoreboard row/container
                        if (a.parentIdentity != 0 && a.parentIdentity == b.parentIdentity) {
                            pairScore += 45
                        } else if (a.grandParentIdentity != 0 && a.grandParentIdentity == b.grandParentIdentity) {
                            pairScore += 35
                        } else if (a.isMonochrome != b.isMonochrome && a.parentIdentity != 0 && b.parentIdentity != 0) {
                            pairScore -= 120
                        }
                        if (b.orderIndex == a.orderIndex + 1) {
                            pairScore += 16
                        }
                        // Mild tie-breaker favoring later icons in the view (header sport/brand icon comes first, team logos follow)
                        pairScore += (i + j) * 4

                        // Direct one-side team match fixes slot ordering cleanly (e.g. if team2 matched a, swap!)
                        val orderedPair = if (aIsT2 || bIsT1) {
                            pairScore += 80
                            b.bitmap to a.bitmap
                        } else {
                            if (aIsT1 || bIsT2) pairScore += 80
                            a.bitmap to b.bitmap
                        }

                        if (pairScore > bestScore) {
                            bestScore = pairScore
                            bestPair = orderedPair
                        }
                    }
                }
            }
        }

        // Guard: only accept a scored pair if it genuinely looks like real team badges (not a pair of generic monochrome icons)
        if (bestScore < 20) {
            if (fallbackSingleT1 != null || fallbackSingleT2 != null) {
                return fallbackSingleT1?.bitmap to fallbackSingleT2?.bitmap
            }
            return null to null
        }
        return bestPair
    }

    private fun isPlaceholderTeamCode(abbrev: String): Boolean =
        abbrev.isBlank() || abbrev.equals("AWAY", ignoreCase = true) || abbrev.equals("HOME", ignoreCase = true)

    private fun formatSportsPillCompactLabel(score: LiveSportsScore): String {
        val realTeams = !isPlaceholderTeamCode(score.team1Abbrev) && !isPlaceholderTeamCode(score.team2Abbrev)
        return when {
            score.hasScores && realTeams ->
                "${score.team1Abbrev} ${score.team1Score}-${score.team2Score} ${score.team2Abbrev}"
            score.hasScores && score.statusText.isNotBlank() ->
                "${score.team1Score}-${score.team2Score} · ${score.statusText}"
            score.hasScores ->
                "${score.team1Score} - ${score.team2Score}"
            realTeams ->
                "${score.team1Abbrev} vs ${score.team2Abbrev}"
            else -> score.statusText.ifBlank { "LIVE" }
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveBestClickPendingIntent(
        notif: Notification,
        extras: Bundle?,
        sessionPi: PendingIntent?,
        pkg: String = ""
    ): PendingIntent? {
        if (sessionPi != null) return sessionPi
        val isProxyPkg = isSamsungSportsProxyPackage(pkg)
        fun isActivityPi(pi: PendingIntent): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                try {
                    pi.isActivity
                } catch (_: Throwable) {
                    true
                }
            } else {
                true
            }
        }

        val candidates = mutableListOf<PendingIntent>()
        notif.contentIntent?.let { candidates.add(it) }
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
                if (pi != null) candidates.add(pi)
            }
            for (k in extras.keySet()) {
                val lk = k.lowercase()
                if (lk.contains("dismiss") || lk.contains("delete") || lk.contains("remove") || lk.contains("cancel")) {
                    continue
                }
                val v = try {
                    extras.get(k)
                } catch (_: Throwable) {
                    null
                }
                if (v is PendingIntent && v !in candidates) {
                    candidates.add(v)
                }
            }
        }
        notif.actions?.firstOrNull { it.actionIntent != null }?.actionIntent?.let { candidates.add(it) }

        if (candidates.isEmpty()) return null
        // Prefer an Activity-launching PendingIntent from a non-proxy package first (e.g. Google Sports)
        candidates.firstOrNull { pi ->
            val creator = try { pi.creatorPackage.orEmpty() } catch (_: Throwable) { "" }
            isActivityPi(pi) && creator.isNotBlank() && !isSamsungSportsProxyPackage(creator)
        }?.let { return it }
        if (isProxyPkg) return null
        candidates.firstOrNull { isActivityPi(it) }?.let { return it }
        return candidates.firstOrNull()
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

    private fun isSystemUiFlashlightNotification(sbn: StatusBarNotification): Boolean {
        val pkg = sbn.packageName?.lowercase().orEmpty()
        if (pkg != "com.android.systemui") return false
        val notif = sbn.notification ?: return false
        val extras = notif.extras
        val channel = notif.channelId?.lowercase().orEmpty()
        val tag = sbn.tag?.lowercase().orEmpty()
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.lowercase().orEmpty()
        val chipText = extras?.getCharSequence("android.ongoingActivityNoti.chipExpandedText")
            ?.toString()?.lowercase().orEmpty()
        return channel == "flashlight_ongoing" ||
            channel.contains("flashlight") ||
            tag == "flashlight" ||
            tag.contains("flashlight") ||
            title.contains("flashlight") ||
            chipText.contains("flashlight")
    }

    @Suppress("DEPRECATION")
    private fun resolveLiveCandidatePriority(sbn: StatusBarNotification): Int {
        val pkg = sbn.packageName ?: return 0
        val notif = sbn.notification ?: return 0
        val extras = notif.extras
        val isOngoing = (notif.flags and Notification.FLAG_ONGOING_EVENT) != 0 ||
            (notif.flags and Notification.FLAG_FOREGROUND_SERVICE) != 0
        val isPinnedNoClear = (notif.flags and Notification.FLAG_NO_CLEAR) != 0

        // When Dynamic Island is enabled, StatusCraft drives its own dedicated amber Flashlight
        // mini-pill via CameraManager.TorchCallback (ISLAND_FLASHLIGHT_KEY). Ignore Samsung SystemUI's
        // duplicate FLASHLIGHT_ONGOING Now Bar notification so it cannot hijack primary slot 0,
        // demote Split Scores into the secondary bubble with a Google logo, or duplicate the torch pill.
        if (dynamicIslandEnabled && isSystemUiFlashlightNotification(sbn)) return 0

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
            // Non-ongoing, contentView == null Google App Chime (intupdate.f) league push alerts are
            // standard text notifications (shown as normal notification icons & heads-up alerts) rather
            // than persistent live scorecards; Samsung Now Bar (aodservice), Android 16/17 Promoted Live
            // Updates, Google pinned/custom-view scorecards, and third-party live score apps remain promoted.
            val isGoogleChimeTextAlert = pkg.equals("com.google.android.googlequicksearchbox", ignoreCase = true) &&
                !isOngoing &&
                !isPinnedNoClear &&
                !hasCustomView
            val probeCombined = buildString {
                extras?.getCharSequence(Notification.EXTRA_TITLE)?.let { append(it).append(' ') }
                extras?.getCharSequence(Notification.EXTRA_TEXT)?.let { append(it).append(' ') }
                extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.let { append(it).append(' ') }
                notif.tickerText?.let { append(it) }
            }
            if (!isGoogleChimeTextAlert &&
                (isOngoing || isPinnedNoClear || hasCustomView ||
                    (isKnownSportsPackage(pkg) && looksLikeSportsTextCue(probeCombined)))
            ) {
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
        val rvJoined = if (rvTextsCached.isNotEmpty()) rvTextsCached.joinToString(" ") else ""
        val rvEligibleForSports = !prelimIsSports && !isMedia && !isScreenRec && !showChrono &&
            prelimCategory == LivePillCategory.GENERIC &&
            (isKnownSportsPackage(pkg) || isGoogleOrSamsungSportsHost(pkg)) &&
            !isDefinitelyNonSportsNotification(sbn, notif, extras, rvJoined)
        val rvDetectedSports = rvEligibleForSports &&
            (rvTextsCached.any { looksLikeSportsTextCue(it) } || looksLikeSportsTextCue(rvJoined))
        val isSports = !isMedia && !isScreenRec && !showChrono && (prelimIsSports || rvDetectedSports)
        val effectiveRvInfo = if (rvDetectedSports && rvInfo?.perViewLogos.isNullOrEmpty()) {
            extractNotificationRemoteViewsLiveInfo(
                sbn = sbn,
                allowRecoveredBuilder = true,
                extractImages = true
            )
        } else {
            rvInfo
        }
        val parsedSportsScore = if (isSports) {
            extractStructuredSportsScore(sbn, extras, effectiveRvInfo)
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
                parsedSportsScore?.team1Logo?.let { extractDominantAccent(it) }?.takeIf { it != 0 }
                    ?: parsedSportsScore?.let {
                        SportsTeamLogoResolver.resolveTeamBrandColor(it.team1Name, it.team1Abbrev, it.leagueText)
                    }
                    ?: 0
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
        val resolvedClickPi = resolveBestClickPendingIntent(notif, extras, sessionPi, pkg)
        val actions = extractLivePillActions(notif)
        val stableKey = sbn.key?.takeIf { it.isNotBlank() } ?: "$pkg:${sbn.id}"

        // For Samsung Now Bar / AlwaysOnDisplay sports proxies, never surface the AOD phone-clock
        // icon as the app icon — use Google's app icon (or the first team logo) instead.
        val resolvedAppIcon = if (category == LivePillCategory.SPORTS && isSamsungSportsProxyPackage(pkg)) {
            resolveAppLauncherBitmap("com.google.android.googlequicksearchbox")
                ?: parsedSportsScore?.team1Logo
                ?: appBmp
        } else {
            appBmp
        }
        val resolvedSmallIcon = if (category == LivePillCategory.SPORTS && isSamsungSportsProxyPackage(pkg)) {
            parsedSportsScore?.team1Logo ?: resolvedAppIcon ?: smallBmp
        } else {
            smallBmp
        }

        return LiveNotificationPill(
            smallIcon = resolvedSmallIcon,
            appIcon = resolvedAppIcon,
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
        val sportsMatchupIndexByKey = LinkedHashMap<String, Int>()
        for ((priority, sbn) in liveCandidates) {
            if (builtPills.size >= 6) break
            val pkg = sbn.packageName ?: continue
            val isSportsCand = isSportsNotification(sbn, sbn.notification?.extras)
            if (isSportsCand && isSportsKeyDismissed(sbn.key)) continue
            // Keep one pill per package, except distinct sports games or urgent screen recording/call
            val dedupeKey = if (isSportsCand) "sport:${sbn.key ?: "$pkg:${sbn.id}"}" else pkg
            if (!pillDedupeKeys.add(dedupeKey) && priority < 5) continue
            val isMediaLive = priority == 1
            val matchingController = if (isMediaLive) findTrackedControllerForPackage(pkg) else null
            val hasToken = sbn.notification?.let { hasMediaSessionToken(it) } == true
            val pill = if (isMediaLive && matchingController != null && !hasToken) {
                buildMediaSessionPill(matchingController, sbn)
            } else {
                buildLiveNotificationPill(sbn, matchingController, isMedia = isMediaLive)
            } ?: continue
            if (pill.category == LivePillCategory.SPORTS && isSportsPillDismissed(pill)) {
                recordSportsPillDismissed(pill, extraKey = sbn.key)
                continue
            }
            pillPackages.add(pkg)

            // Deduplicate matching sports games posted simultaneously by Google Sports and
            // Samsung AlwaysOnDisplay Now Bar: index by BOTH kgMid and canonical team pair so
            // a Google Chime notification (without kgMid) still merges with Samsung Now Bar (with logos + kgMid).
            val sp = pill.sportsScore
            if (pill.category == LivePillCategory.SPORTS && sp != null) {
                val hasRealTeams = !isPlaceholderTeamCode(sp.team1Abbrev) && !isPlaceholderTeamCode(sp.team2Abbrev)
                val lookupKeys = mutableListOf<String>()
                if (sp.kgMid.isNotBlank()) lookupKeys.add("mid:${sp.kgMid}")
                if (hasRealTeams) {
                    val pair = listOf(sp.team1Abbrev.uppercase(Locale.US), sp.team2Abbrev.uppercase(Locale.US)).sorted()
                    lookupKeys.add("teams:${pair[0]}_${pair[1]}")
                }
                val existingIdx = lookupKeys.firstNotNullOfOrNull { sportsMatchupIndexByKey[it] }
                if (existingIdx != null && existingIdx in builtPills.indices) {
                    val existing = builtPills[existingIdx]
                    val existingIsProxy = isSamsungSportsProxyPackage(existing.packageName)
                    val newIsProxy = isSamsungSportsProxyPackage(pill.packageName)
                    val primary = if (existingIsProxy && !newIsProxy) pill else existing
                    val secondary = if (primary === pill) existing else pill
                    val pScore = primary.sportsScore
                    val sScore = secondary.sportsScore
                    val mergedScore = if (pScore != null && sScore != null) {
                        val pHasRealTeams = !isPlaceholderTeamCode(pScore.team1Abbrev) && !isPlaceholderTeamCode(pScore.team2Abbrev)
                        val sHasRealTeams = !isPlaceholderTeamCode(sScore.team1Abbrev) && !isPlaceholderTeamCode(sScore.team2Abbrev)
                        if (!pHasRealTeams && sHasRealTeams) {
                            // Never let a Google Chime notification with placeholder AWAY/HOME overwrite
                            // real team names and aligned logos from Samsung Now Bar.
                            sScore.copy(
                                team1Score = pScore.team1Score.ifBlank { sScore.team1Score },
                                team2Score = pScore.team2Score.ifBlank { sScore.team2Score },
                                team1Logo = sScore.team1Logo ?: pScore.team1Logo,
                                team2Logo = sScore.team2Logo ?: pScore.team2Logo,
                                leagueText = pScore.leagueText.ifBlank { sScore.leagueText },
                                statusText = pScore.statusText.ifBlank { sScore.statusText },
                                detailText = pScore.detailText.ifBlank { sScore.detailText },
                                kgMid = pScore.kgMid.ifBlank { sScore.kgMid }
                            )
                        } else {
                            val sameOrder = pScore.team1Abbrev.equals(sScore.team1Abbrev, ignoreCase = true)
                            val sLogo1 = if (sameOrder) sScore.team1Logo else sScore.team2Logo
                            val sLogo2 = if (sameOrder) sScore.team2Logo else sScore.team1Logo
                            pScore.copy(
                                team1Logo = pScore.team1Logo ?: sLogo1,
                                team2Logo = pScore.team2Logo ?: sLogo2,
                                leagueText = pScore.leagueText.ifBlank { sScore.leagueText },
                                statusText = pScore.statusText.ifBlank { sScore.statusText },
                                detailText = pScore.detailText.ifBlank { sScore.detailText },
                                kgMid = pScore.kgMid.ifBlank { sScore.kgMid }
                            )
                        }
                    } else {
                        pScore ?: sScore
                    }
                    val mergedLabel = mergedScore?.let { formatSportsPillCompactLabel(it) }
                        ?.takeIf { !isPlaceholderOngoingText(it) }
                        ?: primary.text
                    val mergedCardTitle = if (mergedScore != null) {
                        if (mergedScore.hasScores) {
                            "${mergedScore.team1Name} ${mergedScore.team1Score} – ${mergedScore.team2Score} ${mergedScore.team2Name}"
                        } else {
                            "${mergedScore.team1Name} vs ${mergedScore.team2Name}"
                        }
                    } else {
                        primary.cardTitle
                    }
                    val accentLogo = mergedScore?.team1Logo
                    val mergedBg = if (pScore?.team1Logo == null && accentLogo != null) {
                        try {
                            extractDominantAccent(accentLogo).takeIf { it != 0 } ?: primary.bgColor
                        } catch (_: Throwable) {
                            primary.bgColor
                        }
                    } else {
                        primary.bgColor
                    }
                    val combinedMergedKeys = buildList {
                        addAll(primary.mergedNotificationKeys)
                        addAll(secondary.mergedNotificationKeys)
                        if (secondary.notificationKey.isNotBlank() &&
                            secondary.notificationKey != primary.notificationKey
                        ) {
                            add(secondary.notificationKey)
                        }
                    }.distinct()
                    builtPills[existingIdx] = primary.copy(
                        bgColor = mergedBg,
                        text = mergedLabel,
                        cardTitle = mergedCardTitle,
                        sportsScore = mergedScore,
                        detailText = primary.detailText.ifBlank { secondary.detailText },
                        contentIntent = primary.contentIntent ?: secondary.contentIntent,
                        actions = if (primary.actions.isNotEmpty()) primary.actions else secondary.actions,
                        mergedNotificationKeys = combinedMergedKeys
                    )
                    for (lk in lookupKeys) sportsMatchupIndexByKey[lk] = existingIdx
                    if (mergedScore != null) {
                        if (mergedScore.kgMid.isNotBlank()) sportsMatchupIndexByKey["mid:${mergedScore.kgMid}"] = existingIdx
                        if (!isPlaceholderTeamCode(mergedScore.team1Abbrev) && !isPlaceholderTeamCode(mergedScore.team2Abbrev)) {
                            val mPair = listOf(mergedScore.team1Abbrev.uppercase(Locale.US), mergedScore.team2Abbrev.uppercase(Locale.US)).sorted()
                            sportsMatchupIndexByKey["teams:${mPair[0]}_${mPair[1]}"] = existingIdx
                        }
                    }
                    continue
                } else {
                    for (lk in lookupKeys) sportsMatchupIndexByKey[lk] = builtPills.size
                }
            }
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
            if (isSportsKeyDismissed(sbn.key)) continue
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
            val targetCtx = getCachedPackageContext(sbn.packageName)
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
