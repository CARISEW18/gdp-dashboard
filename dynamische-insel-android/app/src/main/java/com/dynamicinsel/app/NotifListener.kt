package com.dynamicinsel.app

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.app.Person
import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Parcelable
import android.os.PowerManager
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import kotlin.math.max

/**
 * Bekommt vom System alle Benachrichtigungen und die aktiven Mediensitzungen.
 * Daraus werden Live-Aktivitäten (Anruf, Timer …), kurze Hinweise (neue Nachricht)
 * und der Musik-Player für die Insel erzeugt.
 */
class NotifListener : NotificationListenerService() {

    private val handler = Handler(Looper.getMainLooper())
    private var sessionManager: MediaSessionManager? = null
    private val media = MediaTracker()

    /** key → letzter Post-Zeitpunkt, um reine Aktualisierungen zu erkennen. */
    private val seen = object : LinkedHashMap<String, Long>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?) = size > 300
    }

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list ->
        media.onSessions(list.orEmpty())
    }

    override fun onListenerConnected() {
        instance = this
        IslandHub.listenerConnected = true
        try {
            val sm = getSystemService(MediaSessionManager::class.java)
            sessionManager = sm
            val me = ComponentName(this, NotifListener::class.java)
            sm.addOnActiveSessionsChangedListener(sessionsListener, me, handler)
            media.onSessions(sm.getActiveSessions(me))
        } catch (e: Exception) {
            Log.w(TAG, "Mediensitzungen nicht verfügbar", e)
        }
        loadAll(markSeen = true)
    }

    /** Alle Benachrichtigungen, die gerade in der Leiste stehen, einordnen. */
    private fun loadAll(markSeen: Boolean) {
        try {
            val ranking = currentRanking
            activeNotifications?.forEach { sbn ->
                if (markSeen) seen[sbn.key] = sbn.postTime
                if (sbn.packageName == packageName) return@forEach
                val live = classifyLive(sbn)
                if (live != null) IslandHub.putLive(live)
                else updateStack(sbn, ranking)
            }
        } catch (e: Exception) {
            Log.w(TAG, "activeNotifications fehlgeschlagen", e)
        }
    }

    override fun onListenerDisconnected() {
        IslandHub.listenerConnected = false
        if (instance === this) instance = null
        try {
            sessionManager?.removeOnActiveSessionsChangedListener(sessionsListener)
        } catch (_: Exception) {
        }
        media.onSessions(emptyList())
        IslandHub.clearLives()
        IslandHub.clearNotifications()
    }

    override fun onDestroy() {
        onListenerDisconnected()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification, rankingMap: RankingMap?) {
        if (sbn.packageName == packageName) return
        val previous = seen.put(sbn.key, sbn.postTime)

        val live = classifyLive(sbn)
        if (live != null) {
            IslandHub.putLive(live)
            IslandHub.removeNotification(sbn.key)
            return
        }
        IslandHub.removeLive(sbn.key)
        val info = updateStack(sbn, rankingMap)
        maybeNotice(sbn, rankingMap, isUpdate = previous != null, info)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        IslandHub.removeLive(sbn.key)
        IslandHub.removeNotice(sbn.key)
        IslandHub.removeNotification(sbn.key)
        seen.remove(sbn.key)
    }

    /** Nach Änderung der App-Auswahl alle laufenden Benachrichtigungen neu einordnen. */
    fun reclassifyAll() {
        IslandHub.clearLives()
        IslandHub.clearNotifications()
        loadAll(markSeen = false)
    }

    /** Benachrichtigung löschen – verschwindet auch aus der Benachrichtigungsleiste. */
    fun dismiss(key: String) {
        try {
            cancelNotification(key)
        } catch (_: Exception) {
        }
    }

    // ------------------------------------------------------------------ Stapel

    /** Nimmt die Benachrichtigung in den Stapel der Insel auf (oder entfernt sie). */
    private fun updateStack(sbn: StatusBarNotification, rankingMap: RankingMap?): NoticeInfo? {
        val n = sbn.notification
        val ranking = Ranking()
        val ranked = rankingMap != null && rankingMap.getRanking(sbn.key, ranking)
        val e = n.extras
        val hasContent = !e.getCharSequence(Notification.EXTRA_TITLE).isNullOrBlank() ||
            !e.getCharSequence(Notification.EXTRA_TEXT).isNullOrBlank() ||
            e.containsKey(Notification.EXTRA_MESSAGES)
        val ok = sbn.packageName != packageName && LivePolicy.stackable(
            clearable = sbn.isClearable,
            ongoing = n.flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE or Notification.FLAG_NO_CLEAR) != 0,
            groupSummary = n.flags and Notification.FLAG_GROUP_SUMMARY != 0,
            media = isMedia(n),
            importance = if (ranked) ranking.importance else NotificationManager.IMPORTANCE_DEFAULT,
            hasContent = hasContent,
            suspended = ranked && ranking.isSuspended,
            mode = prefs.appMode(sbn.packageName),
        )
        val info = buildNotice(sbn) ?: run { IslandHub.removeNotification(sbn.key); return null }
        if (ok) IslandHub.putNotification(info) else IslandHub.removeNotification(sbn.key)
        return info
    }

    /** Texte, Bild und Sperrbildschirm-Fassung einer Benachrichtigung. */
    private fun buildNotice(sbn: StatusBarNotification): NoticeInfo? {
        val n = sbn.notification
        val (title, text) = extractTexts(n, locked = false)
        if (title.isBlank() && text.isBlank()) return null
        val ai = appInfo(n)
        val label = appLabel(this, sbn.packageName, ai)
        val large = loadLarge(n)
        val app = appIcon(this, sbn.packageName, ai)
        val sensitive = n.visibility != Notification.VISIBILITY_PUBLIC
        val (pubTitle, pubText) = if (sensitive) extractTexts(n, locked = true) else ("" to "")
        return NoticeInfo(
            key = sbn.key,
            pkg = sbn.packageName,
            appLabel = label,
            icon = large ?: app,
            iconIsPerson = large != null,
            title = title.ifBlank { label },
            text = text,
            contentIntent = n.contentIntent,
            autoCancel = n.flags and Notification.FLAG_AUTO_CANCEL != 0,
            postTime = sbn.postTime,
            sensitive = sensitive,
            publicTitle = pubTitle,
            publicText = pubText,
            appIcon = app,
            reply = replyOf(n),
            markRead = n.actions.orEmpty().firstOrNull {
                it.semanticAction == Notification.Action.SEMANTIC_ACTION_MARK_AS_READ && it.remoteInputs.isNullOrEmpty()
            }?.actionIntent,
        )
    }

    /** Antwort-Aktion mit Freitext-Eingabe (Messenger). */
    private fun replyOf(n: Notification): ReplyInfo? {
        val acts = n.actions.orEmpty().filter { a ->
            a.actionIntent != null && a.remoteInputs.orEmpty().any { it.allowFreeFormInput }
        }
        val a = acts.firstOrNull { it.semanticAction == Notification.Action.SEMANTIC_ACTION_REPLY } ?: acts.firstOrNull()
            ?: return null
        return ReplyInfo(a.actionIntent, a.remoteInputs, a.title?.toString()?.ifBlank { null } ?: "Antworten")
    }

    // ------------------------------------------------------------------ Hinweise

    private val prefs by lazy { Prefs(this) }

    private fun maybeNotice(sbn: StatusBarNotification, rankingMap: RankingMap?, isUpdate: Boolean, info: NoticeInfo?) {
        if (prefs.appMode(sbn.packageName) == LivePolicy.MODE_OFF) return
        val n = sbn.notification
        val skipFlags = Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE or
            Notification.FLAG_GROUP_SUMMARY or Notification.FLAG_NO_CLEAR
        if (n.flags and skipFlags != 0) return
        if (isMedia(n)) return
        if (n.category == Notification.CATEGORY_CALL) return

        val ranking = Ranking()
        if (rankingMap != null && rankingMap.getRanking(sbn.key, ranking)) {
            if (ranking.importance < NotificationManager.IMPORTANCE_DEFAULT) return
            if (!ranking.matchesInterruptionFilter()) return
            if (ranking.isSuspended) return
            // Aktualisierung einer bestehenden Benachrichtigung: nur zeigen, wenn sie erneut "gebimmelt" hat.
            if (isUpdate) {
                if (n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0) return
                val alerted = ranking.lastAudiblyAlertedMillis
                if (alerted <= 0 || System.currentTimeMillis() - alerted > 3000) return
            }
        } else if (isUpdate) {
            return
        }

        val pm = getSystemService(PowerManager::class.java)
        if (pm != null && !pm.isInteractive) return

        // Auf dem Sperrbildschirm blendet die Insel private Inhalte selbst aus (NoticeInfo.masked).
        IslandHub.postNotice(info ?: return)
    }

    private fun extractTexts(n: Notification, locked: Boolean): Pair<String, String> {
        if (locked && n.visibility != Notification.VISIBILITY_PUBLIC) {
            val pub = n.publicVersion
            if (pub != null) {
                val e = pub.extras
                return (e.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: "") to
                    (e.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: "")
            }
            return "" to "Neue Benachrichtigung"
        }
        val e = n.extras
        var title = (e.getCharSequence(Notification.EXTRA_TITLE_BIG) ?: e.getCharSequence(Notification.EXTRA_TITLE))
            ?.toString().orEmpty()
        var text = (e.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: e.getCharSequence(Notification.EXTRA_TEXT))
            ?.toString().orEmpty()

        // Messenger (MessagingStyle): letzte Nachricht + Absender verwenden.
        try {
            val msgs = e.getParcelableArray(Notification.EXTRA_MESSAGES, Parcelable::class.java)
            val last = msgs?.lastOrNull() as? Bundle
            if (last != null) {
                val msgText = last.getCharSequence("text")?.toString()
                val sender = last.getCharSequence("sender")?.toString()
                    ?: last.getParcelable("sender_person", Person::class.java)?.name?.toString()
                val conv = e.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
                if (!msgText.isNullOrBlank()) {
                    if (!conv.isNullOrBlank()) {
                        title = conv
                        text = if (sender.isNullOrBlank()) msgText else "$sender: $msgText"
                    } else {
                        if (!sender.isNullOrBlank()) title = sender
                        text = msgText
                    }
                }
            }
        } catch (_: Exception) {
        }
        return title.trim() to text.trim()
    }

    // ------------------------------------------------------------------ Live-Aktivitäten

    private fun classifyLive(sbn: StatusBarNotification): LiveInfo? {
        if (sbn.packageName == packageName) return null
        val n = sbn.notification
        if (isMedia(n)) return null
        val e = n.extras
        val ongoing = n.flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE) != 0
        val chrono = e.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)
        val countDown = e.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN, false)
        val progMax = e.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        val prog = e.getInt(Notification.EXTRA_PROGRESS, 0)
        val indeterminate = e.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
        val promoted = Build.VERSION.SDK_INT >= 36 && n.flags and Notification.FLAG_PROMOTED_ONGOING != 0
        val isCall = n.category == Notification.CATEGORY_CALL
        val callType = e.getInt(Notification.EXTRA_CALL_TYPE, 0)
        val incoming = isCall && (callType == 1 || (callType == 0 && n.fullScreenIntent != null && !chrono))

        val ai = appInfo(n)
        val ranking = Ranking()
        val importance = try {
            if (currentRanking?.getRanking(sbn.key, ranking) == true) ranking.importance
            else NotificationManager.IMPORTANCE_DEFAULT
        } catch (_: Exception) {
            NotificationManager.IMPORTANCE_DEFAULT
        }
        val systemApp = sbn.packageName in SYSTEM_PACKAGES ||
            ((ai?.flags ?: 0) and ApplicationInfo.FLAG_SYSTEM != 0)
        val hasTitle = !e.getCharSequence(Notification.EXTRA_TITLE).isNullOrBlank() ||
            !e.getCharSequence(Notification.EXTRA_TEXT).isNullOrBlank()
        var kind = LivePolicy.kind(
            LivePolicy.Input(
                ongoing = ongoing, chrono = chrono, promoted = promoted, category = n.category,
                progressMax = progMax, indeterminate = indeterminate, isCall = isCall, incoming = incoming,
                importance = importance, hasTitle = hasTitle, systemApp = systemApp,
                mode = prefs.appMode(sbn.packageName),
                navApp = sbn.packageName in NavParser.NAV_PACKAGES || sbn.packageName in NavParser.TRANSIT_PACKAGES,
            )
        ) ?: return null
        val explicitLive = promoted || chrono || n.category == Notification.CATEGORY_NAVIGATION

        val label = appLabel(this, sbn.packageName, ai)
        val locked = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        val (title, text) = extractTexts(n, locked)

        var color = n.color
        if (color == Notification.COLOR_DEFAULT || Color.alpha(color) < 0x80) color = 0
        color = when {
            kind == LiveKind.CALL || kind == LiveKind.CALL_INCOMING -> GREEN
            color != 0 -> brighten(color)
            countDown -> ORANGE
            kind == LiveKind.PROGRESS || kind == LiveKind.NAVIGATION -> BLUE
            else -> ORANGE
        }

        val nav = if (kind == LiveKind.NAVIGATION) readNav(sbn, n, title, text) else null
        // Lieferung oder Fahrt? (Uber, Lieferando, Wolt, Bolt …)
        var trip = if (kind == LiveKind.GENERIC || kind == LiveKind.PROGRESS) {
            TripParser.parse(sbn.packageName, title, text, extraTexts(n, text))
        } else null
        if (trip != null) {
            kind = LiveKind.TRIP
            val r = readRoute(n)
            if (r != null) trip = trip.copy(fraction = r.fraction, stops = r.stops, segments = r.segments, tracker = r.tracker)
        }

        val isCallKind = kind == LiveKind.CALL || kind == LiveKind.CALL_INCOMING
        val actions = n.actions.orEmpty()
            .filter { it.actionIntent != null && it.remoteInputs.isNullOrEmpty() && !it.title.isNullOrBlank() }
            .take(3)
            .map { ActionInfo(it.title.toString(), if (isCallKind || nav != null || trip != null) toneOf(it.title.toString()) else ActionInfo.NEUTRAL, it.actionIntent) }

        if (kind == LiveKind.TRIP && color == ORANGE) color = BLUE
        val priority = LivePolicy.priority(kind, explicitLive)

        return LiveInfo(
            key = sbn.key,
            pkg = sbn.packageName,
            kind = kind,
            appLabel = label,
            appIcon = appIcon(this, sbn.packageName, ai),
            smallIcon = try { n.smallIcon?.loadDrawable(this) } catch (_: Exception) { null },
            bigIcon = loadLarge(n),
            title = title.ifBlank { label },
            text = text,
            shortText = e.getCharSequence("android.shortCriticalText")?.toString(),
            color = color,
            chrono = chrono || isCallKind && kind == LiveKind.CALL,
            chronoBase = n.`when`,
            countDown = countDown,
            progress = prog,
            progressMax = progMax,
            indeterminate = indeterminate,
            actions = actions,
            contentIntent = n.contentIntent ?: n.fullScreenIntent,
            priority = priority,
            nav = nav,
            trip = trip,
        )
    }

    private fun extraTexts(n: Notification, text: String): List<String?> {
        val e = n.extras
        return listOf(
            e.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString(),
            e.getCharSequence(Notification.EXTRA_INFO_TEXT)?.toString(),
            e.getCharSequence(Notification.EXTRA_SUMMARY_TEXT)?.toString(),
            e.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.takeIf { it.trim() != text },
        )
    }

    /** Fortschritt einer Route/Lieferung: Android 16 ProgressStyle (Abschnitte, Punkte, Symbol) oder klassisch. */
    private fun readRoute(n: Notification): NavInfo? {
        val e = n.extras
        var r: NavInfo? = null
        val base = NavInfo(false, null, "", null, null, null, null, null, null)
        val max = e.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        if (max > 0) r = base.copy(fraction = (e.getInt(Notification.EXTRA_PROGRESS, 0).toFloat() / max).coerceIn(0f, 1f))
        if (Build.VERSION.SDK_INT >= 36) {
            try {
                val ps = Notification.Builder.recoverBuilder(this, n).style as? Notification.ProgressStyle
                if (ps != null && !ps.isProgressIndeterminate) {
                    val total = ps.progressMax.coerceAtLeast(1).toFloat()
                    r = base.copy(
                        fraction = (ps.progress / total).coerceIn(0f, 1f),
                        stops = ps.progressPoints.map { NavInfo.Mark(it.position / total, it.color) },
                        segments = ps.progressSegments.map { NavInfo.Mark(it.length / total, it.color) },
                        tracker = try { ps.progressTrackerIcon?.loadDrawable(this) } catch (_: Exception) { null },
                    )
                }
            } catch (_: Exception) {
            }
        }
        return r
    }

    /** Route aus Texten, Pfeil-Bild und (Android 16) ProgressStyle der Navigations-Meldung. */
    private fun readNav(sbn: StatusBarNotification, n: Notification, title: String, text: String): NavInfo {
        val short = n.extras.getCharSequence("android.shortCriticalText")?.toString()
        var nav = NavParser.parse(sbn.packageName, title, text, extraTexts(n, text), short)
        if (!nav.transit) nav = nav.copy(arrow = loadLarge(n))
        val r = readRoute(n)
        if (r != null) nav = nav.copy(fraction = r.fraction, stops = r.stops, segments = r.segments, tracker = r.tracker)
        return nav
    }

    private fun toneOf(title: String): Int {
        val t = title.lowercase()
        return when {
            POSITIVE_WORDS.any { t.contains(it) } -> ActionInfo.POSITIVE
            NEGATIVE_WORDS.any { t.contains(it) } -> ActionInfo.NEGATIVE
            else -> ActionInfo.NEUTRAL
        }
    }

    private fun isMedia(n: Notification): Boolean {
        val e = n.extras
        if (e.containsKey(Notification.EXTRA_MEDIA_SESSION)) return true
        return e.getString(Notification.EXTRA_TEMPLATE)?.contains("MediaStyle") == true
    }

    private fun loadLarge(n: Notification): Drawable? = try {
        n.getLargeIcon()?.loadDrawable(this)
    } catch (_: Exception) {
        null
    }

    // ------------------------------------------------------------------ Musik

    private inner class MediaTracker {
        private val controllers = LinkedHashMap<MediaSession.Token, Pair<MediaController, MediaController.Callback>>()
        private val lastPlaying = HashMap<MediaSession.Token, Long>()
        private val accentCache = HashMap<String, Int>()
        private val graceCheck = Runnable { publish() }

        fun onSessions(list: List<MediaController>) {
            val tokens = list.map { it.sessionToken }.toSet()
            val gone = controllers.keys.filter { it !in tokens }
            for (t in gone) {
                controllers.remove(t)?.let { (c, cb) -> runCatching { c.unregisterCallback(cb) } }
                lastPlaying.remove(t)
            }
            // Reihenfolge der Liste = Priorität des Systems.
            val ordered = LinkedHashMap<MediaSession.Token, Pair<MediaController, MediaController.Callback>>()
            for (c in list) {
                val existing = controllers[c.sessionToken]
                if (existing != null) {
                    ordered[c.sessionToken] = existing
                } else {
                    val cb = object : MediaController.Callback() {
                        override fun onPlaybackStateChanged(state: PlaybackState?) = publish()
                        override fun onMetadataChanged(metadata: MediaMetadata?) = publish()
                        override fun onSessionDestroyed() {
                            controllers.remove(c.sessionToken)
                            publish()
                        }
                    }
                    runCatching { c.registerCallback(cb, handler) }
                    ordered[c.sessionToken] = c to cb
                }
            }
            controllers.clear()
            controllers.putAll(ordered)
            publish()
        }

        fun publish() {
            handler.removeCallbacks(graceCheck)
            val now = SystemClock.elapsedRealtime()
            val all = controllers.values.map { it.first }
            for (c in all) if (isPlaying(c)) lastPlaying[c.sessionToken] = now

            val chosen = all.firstOrNull { isPlaying(it) && it.metadata != null }
                ?: all.firstOrNull { isPlaying(it) }
                ?: all.filter { now - (lastPlaying[it.sessionToken] ?: Long.MIN_VALUE / 2) < PAUSE_GRACE_MS }
                    .maxByOrNull { lastPlaying[it.sessionToken] ?: 0L }

            if (chosen == null) {
                IslandHub.setMedia(null)
                return
            }
            IslandHub.setMedia(build(chosen))
            if (!isPlaying(chosen)) {
                val since = now - (lastPlaying[chosen.sessionToken] ?: now)
                handler.postDelayed(graceCheck, max(250L, PAUSE_GRACE_MS - since + 50))
            }
        }

        private fun isPlaying(c: MediaController): Boolean = when (c.playbackState?.state) {
            PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING,
            PlaybackState.STATE_FAST_FORWARDING, PlaybackState.STATE_REWINDING,
            PlaybackState.STATE_SKIPPING_TO_NEXT, PlaybackState.STATE_SKIPPING_TO_PREVIOUS,
            PlaybackState.STATE_CONNECTING -> true
            else -> false
        }

        private fun build(c: MediaController): MediaInfo {
            val md = c.metadata
            val st = c.playbackState
            val pkg = c.packageName
            val label = appLabel(this@NotifListener, pkg, null)
            val title = md?.getText(MediaMetadata.METADATA_KEY_TITLE)?.toString()
                ?: md?.getText(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)?.toString()
                ?: label
            val artist = md?.getText(MediaMetadata.METADATA_KEY_ARTIST)?.toString()
                ?: md?.getText(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)?.toString()
                ?: md?.getText(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)?.toString()
                ?: ""
            val rawArt = md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: md?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            val art = rawArt?.let { scaleDown(it, 256) }
            val cacheKey = "$pkg|$title|$artist|${rawArt?.width}"
            val accent = if (art == null) WHITE_ACCENT else accentCache.getOrPut(cacheKey) { accentOf(art) }
            if (accentCache.size > 50) accentCache.clear()
            return MediaInfo(
                pkg = pkg,
                appLabel = label,
                appIcon = appIcon(this@NotifListener, pkg, null),
                title = title,
                artist = artist,
                art = art,
                accent = accent,
                playing = isPlaying(c),
                position = st?.position ?: 0L,
                positionTime = st?.lastPositionUpdateTime?.takeIf { it > 0 } ?: SystemClock.elapsedRealtime(),
                speed = st?.playbackSpeed?.takeIf { it != 0f } ?: 1f,
                duration = md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L,
                canSeek = (st?.actions ?: 0L) and PlaybackState.ACTION_SEEK_TO != 0L,
                controller = c,
            )
        }
    }

    companion object {
        private const val TAG = "Insel"
        private const val PAUSE_GRACE_MS = 15_000L
        const val GREEN = 0xFF30D158.toInt()
        const val RED = 0xFFFF453A.toInt()
        const val ORANGE = 0xFFFF9F0A.toInt()
        const val BLUE = 0xFF0A84FF.toInt()
        const val WHITE_ACCENT = 0xFFE5E5EA.toInt()

        private val POSITIVE_WORDS = listOf("annehm", "antwort", "abnehm", "answer", "accept")
        private val NEGATIVE_WORDS = listOf("ablehn", "auflegen", "beend", "decline", "reject", "hang up", "end call", "exit", "stopp", "stop")

        @Volatile
        var instance: NotifListener? = null
            private set

        private val labelCache = HashMap<String, String>()
        private val iconCache = HashMap<String, Drawable?>()

        @Suppress("DEPRECATION")
        /** Reine Systemdienste (USB, Hotspot, Gerätewartung …) gehören nicht in die Insel. */
        private val SYSTEM_PACKAGES = setOf(
            "android", "com.android.systemui", "com.android.settings", "com.samsung.android.lool",
            "com.android.providers.media", "com.samsung.android.app.smartcapture",
        )

        private fun appInfo(n: Notification): ApplicationInfo? = try {
            n.extras.getParcelable("android.appInfo", ApplicationInfo::class.java)
        } catch (_: Exception) {
            null
        }

        fun appLabel(ctx: Context, pkg: String, ai: ApplicationInfo?): String = labelCache.getOrPut(pkg) {
            try {
                val info = ai ?: ctx.packageManager.getApplicationInfo(pkg, 0)
                ctx.packageManager.getApplicationLabel(info).toString()
            } catch (_: Exception) {
                pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
            }
        }

        fun appIcon(ctx: Context, pkg: String, ai: ApplicationInfo?): Drawable? = iconCache.getOrPut(pkg) {
            try {
                val info = ai ?: ctx.packageManager.getApplicationInfo(pkg, 0)
                ctx.packageManager.getApplicationIcon(info)
            } catch (_: Exception) {
                null
            }
        }

        fun scaleDown(b: Bitmap, maxSize: Int): Bitmap {
            val src = if (b.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false) ?: return b else b
            val s = maxOf(src.width, src.height)
            if (s <= maxSize) return src
            val f = maxSize.toFloat() / s
            return Bitmap.createScaledBitmap(src, (src.width * f).toInt().coerceAtLeast(1), (src.height * f).toInt().coerceAtLeast(1), true)
        }

        /** Kräftige Akzentfarbe aus dem Album-Cover (wie beim iPhone). */
        fun accentOf(b: Bitmap): Int {
            val small = Bitmap.createScaledBitmap(b, 24, 24, true)
            val hsv = FloatArray(3)
            var r = 0.0; var g = 0.0; var bl = 0.0; var wSum = 0.0
            for (y in 0 until small.height) for (x in 0 until small.width) {
                val p = small.getPixel(x, y)
                Color.colorToHSV(p, hsv)
                val w = (hsv[1] * hsv[2]).toDouble().let { it * it } + 0.0001
                r += Color.red(p) * w; g += Color.green(p) * w; bl += Color.blue(p) * w; wSum += w
            }
            val avg = Color.rgb((r / wSum).toInt(), (g / wSum).toInt(), (bl / wSum).toInt())
            Color.colorToHSV(avg, hsv)
            if (hsv[1] < 0.12f) return WHITE_ACCENT
            hsv[1] = hsv[1].coerceIn(0.35f, 0.8f)
            hsv[2] = hsv[2].coerceAtLeast(0.9f)
            return Color.HSVToColor(hsv)
        }

        /** Dunkle App-Farben auf schwarzem Grund aufhellen. */
        fun brighten(color: Int): Int {
            val hsv = FloatArray(3)
            Color.colorToHSV(color, hsv)
            if (hsv[1] < 0.1f) return WHITE_ACCENT
            hsv[2] = hsv[2].coerceAtLeast(0.85f)
            return Color.HSVToColor(hsv)
        }
    }
}
