package com.dynamicinsel.app

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.Log
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Die Insel selbst: zeichnet die schwarze Pille, morpht sie mit Feder-Animationen
 * zwischen Ruhe-, Kompakt- und ausgeklappter Ansicht und verarbeitet Berührungen.
 */
@SuppressLint("ViewConstructor")
class IslandView(context: Context, private val host: Host) : View(context), IslandHub.Listener {

    /**
     * Die Insel wird in ein bildschirmbreites, nicht berührbares Fenster gezeichnet, das sich
     * nie seitlich bewegt (nur seine Höhe ändert sich). Berührungen kommen über ein eigenes,
     * unsichtbares Fenster, das genau über der Insel liegt. So kann nichts mehr ruckeln, wenn
     * sich Fenstergrößen ändern. Alle Koordinaten hier sind Bildschirm-Koordinaten.
     */
    interface Host {
        /** Höhe des Zeichen-Fensters in px. */
        fun requestDisplayHeight(height: Int)
        /** Berührbare Fläche in Bildschirm-Koordinaten, oder null = nicht berührbar. */
        fun requestTouchArea(area: Rect?)
        fun openNotificationShade()
        fun onStatusBarVisibility(visible: Boolean)
        /** Neue Notiz (Samsung Notes). */
        fun openNotes()
        /** Sprachaufnahme für eine Idee starten. */
        fun startRecording()
        /** Eigene Aktivität starten (z. B. Aufnahme anhören). */
        fun launch(intent: Intent)
        /** Benachrichtigungen löschen (auch aus der Benachrichtigungsleiste). */
        fun dismissNotifications(keys: List<String>)
        /** Antwort-Feld für eine Benachrichtigung öffnen. */
        fun reply(n: NoticeInfo) {}
        /** Taschenlampe an/aus. */
        fun toggleTorch() {}
        fun torchOn(): Boolean = false
        /** Timer der Uhr-App starten (ohne die App zu öffnen). */
        fun startTimer(minutes: Int) {}
        /** Wecker der Uhr-App öffnen. */
        fun openAlarms() {}
        /** Nächster gestellter Wecker (Zeitpunkt in ms) oder 0. */
        fun nextAlarm(): Long = 0L
    }

    enum class Shape { HIDDEN, IDLE, COMPACT, EXPANDED }

    private val prefs = Prefs(context)
    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density
    private fun dp(v: Int) = v * density

    // ---------------------------------------------------------------- Geometrie
    private var screenW = resources.displayMetrics.widthPixels
    private var anchorX = screenW / 2f
    private var islandTop = dp(6)
    /** Wo das Zeichen-Fenster wirklich auf dem Bildschirm liegt (normalerweise 0/0). */
    private var winLeft = 0
    private var winTop = 0
    private val locTmp = IntArray(2)
    private var idleW = dp(96)
    private var idleH = dp(32)
    private var geometrySet = false

    // ---------------------------------------------------------------- Animation
    private val sW = Spring(idleH * 0.6f, epsilon = 0.25f)
    private val sH = Spring(idleH * 0.6f, epsilon = 0.25f)
    private val sR = Spring(idleH * 0.3f, epsilon = 0.25f)
    private val sA = Spring(0f, stiffness = 220f, dampingRatio = 1f, epsilon = 0.003f)
    private val sPress = Spring(1f, stiffness = 520f, dampingRatio = 1f, epsilon = 0.0008f)
    /** 0 = keine zweite Blase, 1 = Blase voll sichtbar (gestapelte Aktivität). */
    private val sBub = Spring(0f, stiffness = 260f, dampingRatio = 0.82f, epsilon = 0.002f)
    /** Dritte Aktivität (iPhone 18: bis zu drei gleichzeitig) als Blase links. */
    private val sBubL = Spring(0f, stiffness = 260f, dampingRatio = 0.82f, epsilon = 0.002f)
    /** Seitlicher Versatz der Benachrichtigung, die gerade weggewischt wird. */
    private val sSwipe = Spring(0f, stiffness = 420f, dampingRatio = 0.9f, epsilon = 0.4f)
    /** Angezeigter Lautstärke-Anteil (gleitet weich zum neuen Wert). */
    private val sVol = Spring(0f, stiffness = 420f, dampingRatio = 1f, epsilon = 0.002f)
    /** Musik in der kompakten Insel zur Seite wischen → nächster/vorheriger Titel. */
    private val sMediaSwipe = Spring(0f, stiffness = 380f, dampingRatio = 0.72f, epsilon = 0.4f)
    private val springs = arrayOf(sW, sH, sR, sA, sPress, sBub, sBubL, sSwipe, sVol, sMediaSwipe)

    // ---------------------------------------------------------------- Zustand
    var shape = Shape.HIDDEN
        private set
    var content: Content = Content.Idle
        private set
    private var media: MediaInfo? = null
    private var lives: List<LiveInfo> = emptyList()
    private var notice: NoticeInfo? = null
    /** Alle Benachrichtigungen aus der Leiste, neueste zuerst. */
    private var notifs: List<NoticeInfo> = emptyList()
    /** Sperrbildschirm: private Inhalte ausblenden. */
    private var locked = false
    /** Aufgeklappt: Benachrichtigungen groß oben (nach Antippen ihrer Zeile). */
    private var notifFocus = false

    // Benachrichtigung zur Seite wischen → löschen.
    private var swipeKey: String? = null
    private var swipeCandidate: Pair<RectF, String>? = null
    private var swiping = false
    private var swipeOut = false
    private var swipeW = 1f
    private var swipeArmed = false
    private var transientContent: Content? = null
    private var transientStart = 0L
    private var mediaSwiping = false
    private var mediaSwipeArmed = false
    /** Letzter Titelwechsel per Wischen (+1 = nächster, −1 = vorheriger), für Tests. */
    internal var lastSkip = 0
        private set
    private var userExpanded = false
    private var suppressed = false
    private var screenOn = true
    private var bubbleContent: Content? = null
    private var bubbleContentL: Content? = null
    /** Schnellzugriff (Notiz & Aufnahme) ist geöffnet. */
    private var quickOpen = false
    private var opacity = 1f

    // Ziehen: nach unten öffnen, nach oben schließen – die Insel folgt dem Finger 1:1.
    private enum class Drag { NONE, OPEN, CLOSE }
    private var drag = Drag.NONE
    private val dragging get() = drag != Drag.NONE
    private var dragProgress = 0f
    private var dragTicked = false
    /** Nach abgebrochenem Hochschieben blendet der Inhalt mit der Höhe wieder ein. */
    private var reopenFade = false
    private var dragVelW = 0f
    private var dragW0 = 0f
    private var dragW1 = 0f
    private var dragH0 = 0f
    private var dragH1 = 0f
    private var velocity: VelocityTracker? = null
    /** Aufgeklappter Stapel, der beim Runterziehen schon durchscheint. */
    private var dragPreview: Content? = null
    private var dragTarget: Content = Content.Idle
    private var previewAlpha = 0f
    private var carryAlpha = 0f

    private class Snapshot(val content: Content, val shape: Shape, val alpha: Float)

    private var old: Snapshot? = null
    private var transitionStart = 0L

    private val handler = Handler(Looper.getMainLooper())
    private val noticeTimeout = Runnable { notice = null; refresh() }
    private val transientTimeout = Runnable { transientContent = null; refresh() }
    private val expandTimeout = Runnable { userExpanded = false; quickOpen = false; refresh() }

    // ---------------------------------------------------------------- Zeichnen
    private val islandRect = RectF()
    private val cr = RectF()
    private val tmp = RectF()
    private val clipPath = Path()
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.WHITE }
    private val bubbleRect = RectF()
    private val bubbleRectL = RectF()
    private val glassRect = RectF()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shaderMatrix = Matrix()

    private val semibold = Typeface.create(Typeface.DEFAULT, 600, false)
    private val regular = Typeface.create(Typeface.DEFAULT, 400, false)
    private val light = Typeface.create(Typeface.DEFAULT, 300, false)

    private fun tp(size: Float, face: Typeface, col: Int, tnum: Boolean = false) =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = dp(size); typeface = face; color = col
            if (tnum) fontFeatureSettings = "tnum"
        }

    private val titlePaint = tp(15f, semibold, Color.WHITE)
    private val bodyPaint = tp(14f, regular, GREY)
    private val smallPaint = tp(12.5f, regular, GREY, tnum = true)
    private val compactPaint = tp(14.5f, semibold, Color.WHITE, tnum = true)
    private val bigPaint = tp(30f, light, Color.WHITE, tnum = true)
    private val buttonPaint = tp(14f, semibold, Color.WHITE)
    private val rowValuePaint = tp(19f, regular, Color.WHITE, tnum = true)
    private val navDistPaint = tp(27f, semibold, Color.WHITE, tnum = true)
    private val tripBigPaint = tp(24f, semibold, Color.WHITE, tnum = true)
    private val stagePaint = tp(11.5f, regular, GREY)

    private fun glyph(id: Int): Drawable = context.getDrawable(id)!!.mutate()
    private val icPlay = glyph(R.drawable.ic_play)
    private val icPause = glyph(R.drawable.ic_pause)
    private val icNext = glyph(R.drawable.ic_next)
    private val icPrev = glyph(R.drawable.ic_prev)
    private val icBolt = glyph(R.drawable.ic_bolt)
    private val icPhone = glyph(R.drawable.ic_phone)
    private val icBell = glyph(R.drawable.ic_bell)
    private val icVibrate = glyph(R.drawable.ic_vibrate)
    private val icTimer = glyph(R.drawable.ic_timer)
    private val icMusic = glyph(R.drawable.ic_music)
    private val icMic = glyph(R.drawable.ic_mic)
    private val icNote = glyph(R.drawable.ic_note)
    private val icTurn = glyph(R.drawable.ic_turn)
    private val icTrain = glyph(R.drawable.ic_train)
    private val icFlash = glyph(R.drawable.ic_flashlight)
    private val icAlarm = glyph(R.drawable.ic_alarm)
    private val icVolume = glyph(R.drawable.ic_volume)
    private val icVolumeOff = glyph(R.drawable.ic_volume_off)
    private val icReply = glyph(R.drawable.ic_reply)
    private val icCheck = glyph(R.drawable.ic_check)
    private val glyphCache = HashMap<Int, Drawable>()
    private fun glyphOf(id: Int) = glyphCache.getOrPut(id) { glyph(id) }

    // Trefferflächen (werden beim Zeichnen gesetzt)
    private val hitPrev = RectF()
    private val hitPlay = RectF()
    private val hitNext = RectF()
    private val hitProgress = RectF()
    private val hitHeader = RectF()
    private val hitRowPlay = RectF()
    private val hitNote = RectF()
    private val hitRec = RectF()
    private val hitLastRec = RectF()
    private val hitClearAll = RectF()
    private val hitMore = RectF()
    private val swipeHits = ArrayList<Pair<RectF, String>>()
    private val notifHits = ArrayList<Pair<RectF, NoticeInfo>>()
    private val actionHits = ArrayList<Pair<RectF, ActionInfo>>()
    private val sectionHits = ArrayList<Pair<RectF, Content>>()
    private val replyHits = ArrayList<Pair<RectF, NoticeInfo>>()
    private val readHits = ArrayList<Pair<RectF, NoticeInfo>>()
    private val hitTorch = RectF()
    private val hitAlarm = RectF()
    private val timerHits = ArrayList<Pair<RectF, Int>>()

    // Text-Layout-Cache für ausgeklappte Hinweise (pro Benachrichtigung)
    private var bodyLayoutKey: Any? = null
    private val bodyLayouts = java.util.IdentityHashMap<NoticeInfo, StaticLayout?>()

    init {
        loadLook()
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        setOnApplyWindowInsetsListener { _, insets ->
            host.onStatusBarVisibility(insets.isVisible(WindowInsets.Type.statusBars()))
            insets
        }
    }

    // ================================================================ Öffentliche API

    /** Bildschirmbreite, Mitte der Kamera (x), Oberkante der Insel und Grundgröße (alles in px). */
    fun setGeometry(screenWidth: Int, centerX: Float, top: Float, width: Float, height: Float) {
        screenW = screenWidth
        anchorX = centerX
        islandTop = top
        idleW = width
        idleH = height
        bodyLayoutKey = null
        loadLook()
        if (!geometrySet) {
            geometrySet = true
            sW.snap(idleH * 0.6f); sH.snap(idleH * 0.6f); sR.snap(idleH * 0.3f)
        }
        refresh()
    }

    fun setSuppressed(value: Boolean) {
        if (suppressed == value) return
        suppressed = value
        if (value) {
            userExpanded = false
            notice = null
        }
        refresh()
    }

    fun onScreenOff() {
        screenOn = false
        notice = null
        userExpanded = false
        transientContent = null
        refresh()
    }

    fun onScreenOn() {
        screenOn = true
        refresh()
    }

    fun onPrefsChanged() {
        loadLook()
        invalidate()
        refresh()
    }

    private fun loadLook() {
        opacity = 1f - prefs.transparencyPct.coerceIn(0, 90) / 100f
        // Bei starker Transparenz bekommt Schrift einen weichen Schatten, damit sie lesbar bleibt.
        val shadow = opacity < 0.75f
        for (p in arrayOf(titlePaint, bodyPaint, smallPaint, compactPaint, bigPaint, rowValuePaint)) {
            if (shadow) p.setShadowLayer(dp(3f), 0f, dp(0.5f), 0x99000000.toInt()) else p.clearShadowLayer()
        }
    }

    // ================================================================ IslandHub.Listener

    override fun onMediaChanged(media: MediaInfo?) {
        this.media = media
        refresh()
    }

    override fun onLivesChanged(lives: List<LiveInfo>) {
        this.lives = lives
        refresh()
    }

    override fun onNotice(notice: NoticeInfo) {
        if (!prefs.showNotifications || suppressed) return
        this.notice = notice
        userExpanded = false
        handler.removeCallbacks(noticeTimeout)
        handler.postDelayed(noticeTimeout, NOTICE_MS)
        refresh()
    }

    override fun onNotificationsChanged(list: List<NoticeInfo>) {
        notifs = list
        if (list.isEmpty()) notifFocus = false
        refresh()
    }

    /** Sperrbildschirm an/aus (private Inhalte werden dann ausgeblendet). */
    fun setLocked(value: Boolean) {
        if (locked == value) return
        locked = value
        bodyLayoutKey = null
        invalidate()
    }

    override fun onNoticeRemoved(key: String) {
        if (notice?.key == key) {
            notice = null
            refresh()
        }
    }

    override fun onTransient(content: Content) {
        if (content is Content.Charging && !prefs.showCharging) return
        if (content is Content.Ringer && !prefs.showRinger) return
        if (content is Content.Unlock && !prefs.showUnlock) return
        val same = transientContent?.sameSlot(content) == true
        if (!same) transientStart = SystemClock.uptimeMillis()
        if (content is Content.Volume) {
            val f = if (content.max > 0) content.level.toFloat() / content.max else 0f
            if (!same) sVol.snap(f) else sVol.target = f
            startFrames()
        }
        transientContent = content
        handler.removeCallbacks(transientTimeout)
        handler.postDelayed(transientTimeout, when (content) {
            is Content.Volume -> VOLUME_MS
            is Content.Unlock -> UNLOCK_MS
            is Content.Toast -> TOAST_MS
            else -> TRANSIENT_MS
        })
        refresh()
    }

    /** Lautstärke-Anzeige möglich? (Insel sichtbar, nicht ausgeblendet) */
    fun canShowTransient() = screenOn && !suppressed

    /** Taschenlampe an/aus (Schnellzugriff aktualisieren). */
    fun onTorchChanged() = invalidate()

    // ================================================================ Zustandsmaschine

    /** Alle laufenden Aktivitäten, wichtigste zuerst (Anruf > Timer > Musik > Download …). */
    private fun activities(): List<Content> {
        val list = ArrayList<Pair<Int, Content>>()
        if (prefs.showLive) for (l in lives) list += l.priority to Content.Live(l)
        val m = if (prefs.showMedia) media else null
        if (m != null) list += (if (m.playing) 60 else 40) to Content.Media(m)
        if (prefs.stackNotifications && notifs.isNotEmpty()) list += LivePolicy.NOTIFICATIONS_PRIORITY to Content.Notices(notifs)
        return list.sortedByDescending { it.first }.map { it.second }
    }

    /** Aufgeklappt: nach Antippen der Benachrichtigungs-Zeile stehen sie oben. */
    private fun expandedItems(acts: List<Content>): List<Content> {
        val ordered = if (notifFocus) acts.sortedByDescending { it is Content.Notices } else acts
        return ordered.take(MAX_STACK)
    }

    private fun refresh() {
        if (!geometrySet) return
        if (dragging) return // wird nach dem Loslassen nachgeholt
        if (userExpanded && activities().isEmpty()) userExpanded = false
        if (quickOpen && (activities().isNotEmpty() || !prefs.showQuick)) quickOpen = false
        val (s, c) = stateFor(userExpanded || quickOpen, withNotice = true)
        applyState(s, c)
    }

    /** Was die Insel zeigen soll (ohne es schon anzuwenden). */
    private fun stateFor(expanded: Boolean, withNotice: Boolean): Pair<Shape, Content> {
        val acts = activities()
        val n = if (withNotice) notice else null
        val t = transientContent
        return when {
            suppressed || !screenOn -> Shape.HIDDEN to Content.Idle
            n != null -> Shape.EXPANDED to Content.Notice(n)
            expanded && quickOpen -> Shape.EXPANDED to Content.Quick
            expanded && acts.isNotEmpty() -> Shape.EXPANDED to Content.Stack(expandedItems(acts))
            t != null -> Shape.COMPACT to t
            acts.isNotEmpty() -> Shape.COMPACT to Content.Stack(acts)
            prefs.showIdle -> Shape.IDLE to Content.Idle
            else -> Shape.HIDDEN to Content.Idle
        }
    }

    private fun sameFor(s: Shape, a: Content, b: Content): Boolean {
        if (a is Content.Stack && b is Content.Stack) {
            return if (s == Shape.EXPANDED) a.items.size == b.items.size && a.items.indices.all { a.items[it].sameSlot(b.items[it]) }
            else a.main.sameSlot(b.main)
        }
        return a.sameSlot(b)
    }

    private fun applyState(s: Shape, c: Content) {
        val changed = s != shape || !sameFor(s, c, content)
        if (changed) {
            val now = SystemClock.uptimeMillis()
            old = Snapshot(content, shape, currentContentAlpha(now))
            transitionStart = now
            bodyLayoutKey = null
            if (s == Shape.EXPANDED && carryAlpha > 0f) {
                // Nach dem Runterziehen: Inhalt ist schon sichtbar, nahtlos weiter einblenden.
                val t = 1f - kotlin.math.sqrt(1f - carryAlpha.coerceIn(0f, 0.999f))
                transitionStart = now - FADE_IN_DELAY - (t * FADE_IN_MS).toLong()
                old = null
            }
        }
        carryAlpha = 0f
        if (changed) reopenFade = false
        if (s == Shape.EXPANDED || s == Shape.HIDDEN) dragPreview = null
        val growing = s == Shape.EXPANDED || (s == Shape.COMPACT && shape != Shape.EXPANDED)
        shape = s
        content = c

        val w = targetWidth(s, c)
        val h = targetHeight(s, c)
        for (sp in arrayOf(sW, sH, sR)) {
            // Aufklappen mit ganz leichtem Nachfedern, Zuklappen ruhig.
            sp.stiffness = if (growing) 230f else 320f
            sp.dampingRatio = if (growing) 0.8f else 0.92f
        }
        sW.target = w
        sH.target = h
        sR.target = if (s == Shape.EXPANDED) min(dp(34), h / 2f) else h / 2f
        sA.target = if (s == Shape.HIDDEN) 0f else 1f

        // Zweite Aktivität als eigene kleine Blase neben der Insel (gestapelt).
        val second = if (s == Shape.COMPACT && c is Content.Stack && c.items.size > 1) c.items[1] else null
        if (second != null) bubbleContent = second
        sBub.target = if (second != null) 1f else 0f
        val third = if (s == Shape.COMPACT && c is Content.Stack && c.items.size > 2) c.items[2] else null
        if (third != null) bubbleContentL = third
        sBubL.target = if (third != null) 1f else 0f

        syncWindow(final = false)
        startFrames()
        scheduleTick()
        invalidate()
    }

    private fun collapse() {
        handler.removeCallbacks(expandTimeout)
        userExpanded = false
        quickOpen = false
        notifFocus = false
        if (notice != null) {
            handler.removeCallbacks(noticeTimeout)
            notice = null
        }
        refresh()
    }

    /** Leere Insel → Schnellzugriff mit Notiz & Sprachaufnahme. */
    private fun openQuick(haptic: Boolean = true) {
        if (!prefs.showQuick || activities().isNotEmpty()) {
            if (activities().isNotEmpty()) expandUser(haptic)
            return
        }
        quickOpen = true
        handler.removeCallbacks(expandTimeout)
        handler.postDelayed(expandTimeout, EXPANDED_MS)
        if (haptic) performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        refresh()
    }

    override fun onOpenQuick() = openQuick()

    private fun expandUser(haptic: Boolean = true) {
        userExpanded = true
        handler.removeCallbacks(expandTimeout)
        handler.postDelayed(expandTimeout, EXPANDED_MS)
        if (haptic) performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        refresh()
    }

    private fun bumpExpandTimeout() {
        if (!userExpanded && !quickOpen) return
        handler.removeCallbacks(expandTimeout)
        handler.postDelayed(expandTimeout, EXPANDED_MS)
    }

    // ================================================================ Größen

    private fun expandedWidth() = min(screenW - dp(20), dp(420))

    private fun targetWidth(s: Shape, c: Content): Float = when (s) {
        Shape.HIDDEN -> idleH * 0.6f
        Shape.IDLE -> idleW
        Shape.COMPACT -> min(compactGap() + 2f * compactSlot(c), screenW - dp(16))
        Shape.EXPANDED -> expandedWidth()
    }

    private fun targetHeight(s: Shape, c: Content): Float = when (s) {
        Shape.HIDDEN -> idleH * 0.6f
        Shape.IDLE, Shape.COMPACT -> idleH
        Shape.EXPANDED -> sectionHeight(c)
    }

    private fun sectionHeight(c: Content): Float = when (c) {
        is Content.Media -> dp(164)
        is Content.Notice -> noticeHeight(c.n)
        is Content.Notices -> noticesHeight(c)
        is Content.Live -> liveHeight(c.l)
        is Content.Stack -> sectionHeight(c.main) + (c.items.size - 1) * dp(ROW_DP) + if (hasFooter(c)) dp(FOOTER_DP) else 0f
        is Content.Quick -> quickHeight()
        else -> idleH
    }

    /** Unter aufgeklappten Aktivitäten: kleine Knöpfe für Notiz & Idee. */
    private fun hasFooter(c: Content.Stack): Boolean {
        val m = c.main
        return prefs.showQuick && !(m is Content.Live && m.l.kind == LiveKind.CALL_INCOMING)
    }

    private fun hasLastRecording() = prefs.lastRecordingUri != null

    private fun quickHeight(): Float = dp(14) + dp(TILE_DP) + dp(8) + dp(SMALL_TILE_DP) + dp(8) + dp(CHIP_DP) +
        (if (hasLastRecording()) dp(8) + dp(46) else 0f) + dp(14)

    /** Freier Platz in der Mitte (über der Kamera) in der kompakten Ansicht. */
    private fun compactGap() = min(idleW, max(idleH * 2.2f, dp(56)))

    private fun compactSlot(c: Content): Float {
        val icon = idleH + dp(4)
        return when (c) {
            is Content.Stack -> compactSlot(c.main)
            is Content.Media -> icon
            is Content.Live -> {
                val l = c.l
                val right = when {
                    l.kind == LiveKind.RECORDING -> compactPaint.measureText("00:00") + dp(20)
                    l.kind == LiveKind.CALL_INCOMING -> min(dp(96), compactPaint.measureText(l.title) + dp(18))
                    l.chrono -> compactPaint.measureText(chronoText(l)) + dp(20)
                    l.kind == LiveKind.PROGRESS -> icon
                    l.nav != null -> l.nav.compact?.let { min(dp(96), compactPaint.measureText(it) + dp(20)) } ?: icon
                    l.trip != null -> min(dp(96), compactPaint.measureText(tripCompact(l.trip)) + dp(20))
                    else -> min(dp(96), compactPaint.measureText(l.shortText ?: l.title) + dp(20))
                }
                max(icon, right)
            }
            is Content.Notices -> max(icon, compactPaint.measureText(c.list.size.toString()) + dp(30))
            is Content.Charging -> max(dp(25) + dp(22), compactPaint.measureText("100 %") + dp(22))
            is Content.Ringer -> max(icon, compactPaint.measureText(ringerLabel(c.mode)) + dp(22))
            is Content.Volume -> dp(VOLUME_SLOT_DP)
            is Content.Unlock -> icon
            is Content.Toast -> min(dp(130), max(icon, compactPaint.measureText(c.text) + dp(22)))
            else -> 0f
        }
    }

    /** Stapel: Kopfzeile, neueste groß, weitere als Zeilen, ggf. "+N weitere". */
    private fun noticesHeight(c: Content.Notices): Float {
        val rows = min(c.list.size - 1, MAX_NOTICE_ROWS)
        val more = c.list.size - 1 - rows
        return dp(NOTICE_HEADER_DP) + noticeHeight(c.newest) - dp(10) + rows * dp(ROW_DP) +
            (if (more > 0) dp(MORE_DP) else 0f)
    }

    private fun noticeHeight(raw: NoticeInfo): Float {
        val n = shown(raw)
        val layout = noticeBody(n)
        val textBlock = dp(38) + (layout?.height ?: 0)
        return dp(16) + max(dp(44), textBlock) + dp(16) + if (hasReplyRow(raw)) dp(REPLY_ROW_DP) else 0f
    }

    /** „Antworten“/„Gelesen“ unter der Nachricht – nicht auf dem Sperrbildschirm. */
    private fun hasReplyRow(n: NoticeInfo) = !locked && (n.reply != null || n.markRead != null)

    private fun liveHeight(l: LiveInfo): Float {
        if (l.nav != null) return navHeight(l)
        if (l.trip != null) return tripHeight(l)
        var h = dp(16) + dp(52) + dp(16)
        if (l.kind == LiveKind.RECORDING) h += dp(WAVE_DP)
        if (l.hasProgress && l.kind != LiveKind.CALL_INCOMING) h += dp(16)
        if (l.actions.isNotEmpty() && l.kind != LiveKind.CALL_INCOMING) h += dp(48)
        return h
    }

    private fun noticeBody(n: NoticeInfo): StaticLayout? {
        // bodyLayoutKey = null → Größe/Schrift hat sich geändert, alles neu setzen.
        if (bodyLayoutKey == null) { bodyLayouts.clear(); bodyLayoutKey = Unit }
        if (bodyLayouts.containsKey(n)) return bodyLayouts[n]
        if (bodyLayouts.size > 24) bodyLayouts.clear()
        val width = (expandedWidth() - dp(16) - dp(44) - dp(12) - dp(18)).toInt().coerceAtLeast(10)
        val layout = if (n.text.isBlank()) null else
            StaticLayout.Builder.obtain(n.text, 0, n.text.length, bodyPaint, width)
                .setMaxLines(2)
                .setEllipsize(TextUtils.TruncateAt.END)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(false)
                .build()
        bodyLayouts[n] = layout
        return layout
    }

    /** Auf dem Sperrbildschirm nur die öffentliche Fassung zeigen. */
    private fun shown(n: NoticeInfo) = if (locked) n.masked else n

    // ================================================================ Fenster

    private var reqDisplayH = 0
    private val touchTmp = Rect()

    /**
     * Zeichen-Fenster: wächst sofort, schrumpft erst, wenn alles ruht (nur die Höhe ändert sich,
     * oben bleibt alles stehen → kein Springen). Touch-Fenster: folgt der Zielgröße der Insel.
     */
    private fun syncWindow(final: Boolean) {
        val h = when {
            dragging -> max(dragH1, dragH0) + RUBBER_MAX_DP * density
            final -> sH.target
            else -> max(sH.value, sH.target)
        }
        val wantH = ceil(islandTop + h + dp(18)).toInt()
        if (wantH > reqDisplayH || (final && !dragging && wantH != reqDisplayH)) {
            reqDisplayH = wantH
            host.requestDisplayHeight(wantH)
        }
        if (!dragging) host.requestTouchArea(touchArea())
    }

    private fun touchArea(): Rect? {
        if (suppressed) return null
        val idleQuick = shape == Shape.IDLE && prefs.showQuick
        if (!(shape == Shape.COMPACT || shape == Shape.EXPANDED || idleQuick)) return null
        val w = sW.target
        val h = sH.target
        // Großzügig, damit man die Insel auch mit dem Daumen sicher erwischt.
        val padX = if (shape == Shape.EXPANDED) dp(10) else dp(22)
        val padB = if (shape == Shape.EXPANDED) dp(12) else dp(22)
        var left = anchorX - w / 2f - padX
        var right = anchorX + w / 2f + padX
        val bubble = BUBBLE_GAP_DP * density + idleH
        if (sBub.target > 0.5f) right += bubble
        if (sBubL.target > 0.5f) left -= bubble
        touchTmp.set(
            floor(left).toInt().coerceAtLeast(0),
            0,
            ceil(right).toInt().coerceAtMost(screenW),
            ceil(islandTop + h + padB).toInt(),
        )
        return Rect(touchTmp)
    }

    // ================================================================ Frame-Schleife

    private var framesRunning = false
    private var lastFrameNs = 0L
    private val frameCallback = Choreographer.FrameCallback { ts -> onFrame(ts) }

    private fun startFrames() {
        if (framesRunning) return
        framesRunning = true
        lastFrameNs = 0L
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun onFrame(ts: Long) {
        val dt = if (lastFrameNs == 0L) 1f / 60f else ((ts - lastFrameNs) / 1e9f)
        lastFrameNs = ts
        for (s in springs) s.step(dt)
        if (swipeOut && abs(sSwipe.value) >= swipeW * 0.98f) commitSwipe()
        else if (swipeKey != null && !swiping && !swipeOut && sSwipe.isAtRest) swipeKey = null
        invalidate()
        val now = SystemClock.uptimeMillis()
        val fading = now - transitionStart < FADE_OUT_MS + FADE_IN_DELAY + FADE_IN_MS
        if (springs.any { !it.isAtRest } || fading) {
            Choreographer.getInstance().postFrameCallback(frameCallback)
        } else {
            framesRunning = false
            old = null
            reopenFade = false
            syncWindow(final = true)
            scheduleTick()
        }
    }

    // Langsamer "Tick" für Equalizer, Timer & Fortschritt, wenn sonst nichts animiert.
    private var tickScheduled = false
    private val tick = Runnable {
        tickScheduled = false
        val main = (content as? Content.Stack)?.main
        if (!dragging && shape == Shape.COMPACT && main is Content.Live && main.l.chrono) {
            // Breite folgt der Uhr (9:59 → 10:00)
            val w = targetWidth(shape, content)
            if (abs(w - sW.target) > 0.5f) { sW.target = w; syncWindow(false); startFrames() }
        }
        invalidate()
        scheduleTick()
    }

    private fun tickInterval(): Long {
        if (!screenOn || shape == Shape.HIDDEN || shape == Shape.IDLE) return -1
        return tickFor(content, shape == Shape.EXPANDED)
    }

    private fun tickFor(c: Content, expanded: Boolean): Long = when (c) {
        is Content.Media -> if (c.m.playing) 50 else if (expanded) 500 else -1
        is Content.Live -> when {
            c.l.kind == LiveKind.RECORDING -> 60
            c.l.kind == LiveKind.CALL_INCOMING -> 50
            c.l.chrono -> 250
            c.l.indeterminate -> 50
            else -> -1
        }
        is Content.Stack -> c.items
            .map { tickFor(it, expanded) }.filter { it > 0 }.minOrNull() ?: -1
        is Content.Unlock -> if (SystemClock.uptimeMillis() - transientStart < UNLOCK_ANIM_MS) 16 else -1
        else -> -1
    }

    private fun scheduleTick() {
        if (tickScheduled || framesRunning) return
        val iv = tickInterval()
        if (iv < 0) return
        tickScheduled = true
        handler.postDelayed(tick, iv)
    }

    // ================================================================ Zeichnen

    private fun currentContentAlpha(now: Long): Float {
        val t = (now - transitionStart - FADE_IN_DELAY).toFloat() / FADE_IN_MS
        return ease(t.coerceIn(0f, 1f))
    }

    private fun ease(t: Float) = 1f - (1f - t) * (1f - t)

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        measureWindowOrigin()
    }

    private fun measureWindowOrigin() {
        if (!isAttachedToWindow) return
        getLocationOnScreen(locTmp)
        if (locTmp[0] != winLeft || locTmp[1] != winTop) {
            winLeft = locTmp[0]; winTop = locTmp[1]
            invalidate()
        }
    }

    /** Tatsächliche Lage des Zeichen-Fensters (für die Messwerte in der App). */
    val windowOrigin get() = winLeft to winTop

    /** Aktuelle Inselfläche in Bildschirm-Koordinaten (für Tests). */
    val islandBounds get() = RectF(islandRect)

    /** Wischbare Benachrichtigungen (Fläche → Schlüssel) und „Alle löschen“, für Tests. */
    internal val notificationRects get() = swipeHits.map { RectF(it.first) to it.second }
    internal val clearAllRect get() = RectF(hitClearAll)
    internal val replyRects get() = replyHits.map { RectF(it.first) }
    internal val torchRect get() = RectF(hitTorch)
    internal val timerRects get() = timerHits.map { RectF(it.first) to it.second }

    override fun onDraw(canvas: Canvas) {
        canvas.save()
        canvas.translate(-winLeft.toFloat(), -winTop.toFloat())
        drawIsland(canvas)
        canvas.restore()
    }

    private fun drawIsland(canvas: Canvas) {
        val alpha = sA.value.coerceIn(0f, 1f)
        if (alpha <= 0.004f) return
        val cx = anchorX
        val press = sPress.value
        val w = sW.value * press
        val h = sH.value * (1f - (1f - press) * 0.5f)
        islandRect.set(cx - w / 2f, islandTop, cx + w / 2f, islandTop + h)
        val r = min(sR.value, min(w, h) / 2f)

        // Aufgeklappt etwas deckender, damit die Statusleiste nicht durchscheint.
        val open = 1f - compactFade()
        drawGlass(canvas, islandRect, r, alpha, opacity + (1f - opacity) * 0.4f * open)
        drawBubble(canvas, alpha, right = true)
        drawBubble(canvas, alpha, right = false)

        val now = SystemClock.uptimeMillis()
        val elapsed = (now - transitionStart).toFloat()
        val oldAlpha = old?.let { o ->
            var a = o.alpha * (1f - elapsed / FADE_OUT_MS).coerceIn(0f, 1f)
            // Beim Zusammenklappen verschwindet der alte Inhalt mit der schrumpfenden Insel.
            val oldH = targetHeight(o.shape, o.content)
            val newH = sH.target
            if (oldH > newH + 1f) {
                val f = ((sH.value - newH) / (oldH - newH)).coerceIn(0f, 1f)
                a *= f * f * f
            }
            if (o.shape == Shape.COMPACT) a *= compactFade()
            a
        } ?: 0f
        var newAlpha = currentContentAlpha(now)
        if (shape == Shape.COMPACT) newAlpha *= compactFade()
        if (drag == Drag.CLOSE || reopenFade) {
            // Beim Hochschieben verschwindet der Inhalt mit der schrumpfenden Insel.
            val f = dragQ(sH.value)
            newAlpha *= f * f * f
        }
        if (oldAlpha <= 0f && newAlpha <= 0f && dragPreview == null) return

        canvas.save()
        clipPath.reset()
        clipPath.addRoundRect(islandRect, r, r, Path.Direction.CW)
        canvas.clipPath(clipPath)
        old?.let { if (oldAlpha > 0.01f) layer(canvas, it.content, it.shape, oldAlpha * alpha, record = false) }
        if (newAlpha > 0.01f) layer(canvas, content, shape, newAlpha * alpha, record = true)
        dragPreview?.let { p ->
            previewAlpha = previewFade()
            if (previewAlpha > 0.01f) {
                // Inhalt "wächst" beim Ziehen aus der Insel heraus.
                val k = 0.9f + 0.1f * dragQ(sH.value)
                canvas.save()
                canvas.scale(k, k, anchorX, islandTop)
                layer(canvas, p, Shape.EXPANDED, previewAlpha * alpha, record = false)
                canvas.restore()
            } else if (!dragging) {
                dragPreview = null
            }
        }
        canvas.restore()
    }

    private fun previewFade(): Float {
        val f = ((dragQ(sH.value) - 0.12f) / 0.5f).coerceIn(0f, 1f)
        return f * f
    }

    /** 0 = klein (kompakt), 1 = ganz aufgeklappt – gemessen an der Höhe. */
    private fun dragQ(h: Float): Float {
        val span = dragH1 - dragH0
        return if (span <= 1f) 1f else ((h - dragH0) / span).coerceIn(0f, 1f)
    }

    private fun layer(canvas: Canvas, c: Content, s: Shape, a: Float, record: Boolean) {
        if (s == Shape.HIDDEN || s == Shape.IDLE) return
        val cx = anchorX
        val w = targetWidth(s, c)
        val h = targetHeight(s, c)
        cr.set(cx - w / 2f, islandTop, cx + w / 2f, islandTop + h)
        val save = canvas.saveLayerAlpha(islandRect, (a * 255).toInt())
        if (record) {
            actionHits.clear(); sectionHits.clear(); hitPrev.setEmpty(); hitPlay.setEmpty(); hitNext.setEmpty()
            hitProgress.setEmpty(); hitHeader.setEmpty(); hitRowPlay.setEmpty()
            hitNote.setEmpty(); hitRec.setEmpty(); hitLastRec.setEmpty()
            hitClearAll.setEmpty(); hitMore.setEmpty(); swipeHits.clear(); notifHits.clear()
            replyHits.clear(); readHits.clear(); hitTorch.setEmpty(); hitAlarm.setEmpty(); timerHits.clear()
        }
        if (s == Shape.COMPACT) drawCompact(canvas, c, cr) else drawExpanded(canvas, c, cr, record)
        canvas.restoreToCount(save)
    }

    /** Kompakter Inhalt blendet aus, sobald die Insel (z. B. beim Runterziehen) höher wird. */
    private fun compactFade() = 1f - ((sH.value - idleH) / dp(44)).coerceIn(0f, 1f)

    /** Glas-Look: (teil)transparentes Schwarz, leichter Glanz oben, feiner heller Rand. */
    private fun drawGlass(cv: Canvas, rect: RectF, r: Float, alpha: Float, fillOpacity: Float = opacity) {
        bgPaint.alpha = (255 * alpha * fillOpacity).toInt()
        cv.drawRoundRect(rect, r, r, bgPaint)
        if (fillOpacity < 0.98f) {
            val glow = (255 * alpha * 0.11f).toInt()
            sheenPaint.shader = LinearGradient(
                0f, rect.top, 0f, rect.top + min(rect.height(), dp(80)),
                Color.argb(glow, 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP,
            )
            cv.drawRoundRect(rect, r, r, sheenPaint)
            sheenPaint.shader = null
            rimPaint.strokeWidth = dp(1f)
            rimPaint.alpha = (255 * alpha * 0.18f).toInt()
            val inset = rimPaint.strokeWidth / 2f
            glassRect.set(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset)
            cv.drawRoundRect(glassRect, r - inset, r - inset, rimPaint)
        }
    }

    /** Kleine runde Blasen neben der Insel: rechts die zweite, links die dritte Aktivität. */
    private fun drawBubble(cv: Canvas, alpha: Float, right: Boolean) {
        val b = if (right) sBub.value else sBubL.value
        val bc = if (right) bubbleContent else bubbleContentL
        val rect = if (right) bubbleRect else bubbleRectL
        if (b <= 0.01f || bc == null) {
            rect.setEmpty()
            return
        }
        val k = min(b, 1f)
        val size = idleH * (0.5f + 0.5f * k)
        val gap = BUBBLE_GAP_DP * density
        val cy = islandTop + idleH / 2f
        val cx = if (right) islandRect.right - size / 2f + (gap + size) * b
        else islandRect.left + size / 2f - (gap + size) * b
        rect.set(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f)
        val a = alpha * k
        drawGlass(cv, rect, size / 2f, a)
        val save = cv.saveLayerAlpha(rect, (255 * a * compactFade()).toInt())
        val icon = size - dp(10)
        when (bc) {
            is Content.Media -> drawArt(cv, bc.m, cx - icon / 2f, cy - icon / 2f, icon, icon / 2f)
            is Content.Live -> when (bc.l.kind) {
                LiveKind.CALL, LiveKind.CALL_INCOMING -> drawGlyph(cv, icPhone, cx, cy, icon * 0.72f, GREEN)
                LiveKind.PROGRESS -> drawRing(cv, cx, cy, icon * 0.36f, bc.l)
                LiveKind.RECORDING -> drawRecDot(cv, cx, cy, icon * 0.34f, bc.l)
                LiveKind.NAVIGATION -> drawNavSymbol(cv, bc.l, cx, cy, icon * 0.8f)
                LiveKind.TRIP -> drawIconDrawable(cv, bc.l.appIcon, cx - icon * 0.42f, cy - icon * 0.42f, icon * 0.84f, round = true)
                else -> drawSmallIcon(cv, bc.l, cx, cy, icon * 0.78f)
            }
            is Content.Notices -> {
                val n = shown(bc.newest)
                drawIconDrawable(cv, n.icon, cx - icon / 2f, cy - icon / 2f, icon, round = true)
                if (bc.list.size > 1) drawCountBadge(cv, cx + icon * 0.42f, cy - icon * 0.38f, bc.list.size, dp(7.5f))
            }
            else -> {}
        }
        cv.restoreToCount(save)
    }

    private val badgePaint = tp(10f, semibold, Color.WHITE, tnum = true).apply { textAlign = Paint.Align.CENTER }

    /** Rotes Zähl-Plättchen (z. B. Anzahl Benachrichtigungen). */
    private fun drawCountBadge(cv: Canvas, cx: Float, cy: Float, count: Int, radius: Float) {
        val t = if (count > 99) "99+" else count.toString()
        val w = max(radius * 2f, badgePaint.measureText(t) + dp(6))
        fill.color = RED
        cv.drawRoundRect(cx - w / 2f, cy - radius, cx + w / 2f, cy + radius, radius, radius, fill)
        cv.drawText(t, cx, baseline(badgePaint, cy), badgePaint)
    }

    /** Pulsierender roter Punkt (Aufnahme läuft). */
    private fun drawRecDot(cv: Canvas, cx: Float, cy: Float, radius: Float, l: LiveInfo) {
        val pulse = if (l.chrono) 0.82f + 0.18f * sin(SystemClock.uptimeMillis() / 220f) else 1f
        fill.color = if (l.chrono) RED else GREY
        cv.drawCircle(cx, cy, radius * pulse, fill)
    }

    /** Live-Wellenform der Aufnahme: neueste Werte rechts. */
    private fun drawWave(cv: Canvas, left: Float, right: Float, cy: Float, maxH: Float, bars: Int, color: Int) {
        val step = (right - left) / bars
        val bw = step * 0.55f
        fill.color = color
        for (i in 0 until bars) {
            val v = IslandHub.level(i)
            val h = max(bw, maxH * (0.12f + 0.88f * v))
            val x = right - step * (i + 0.5f)
            cv.drawRoundRect(x - bw / 2f, cy - h / 2f, x + bw / 2f, cy + h / 2f, bw / 2f, bw / 2f, fill)
        }
    }

    // ---------------------------------------------------------------- Kompakt

    private fun drawCompact(cv: Canvas, c: Content, r: RectF) {
        val h = r.height()
        val cy = r.centerY()
        val icon = h - dp(12)
        val lcx = r.left + h / 2f + dp(3)
        val rcx = r.right - h / 2f - dp(3)
        when (c) {
            is Content.Stack -> drawCompact(cv, c.main, r)
            is Content.Media -> {
                val m = c.m
                val off = sMediaSwipe.value
                if (abs(off) < 0.5f) {
                    drawArt(cv, m, lcx - icon / 2f, cy - icon / 2f, icon, dp(6))
                    drawEqualizer(cv, rcx, cy, icon * 0.78f, icon * 0.72f, m.accent, m.playing)
                } else {
                    // Beim Wischen rutscht die Musik mit und Pfeil „weiter“/„zurück“ blendet ein.
                    val k = (abs(off) / dp(MEDIA_SWIPE_DP)).coerceIn(0f, 1f)
                    val s1 = cv.saveLayerAlpha(r, (255 * (1f - 0.75f * k)).toInt())
                    cv.translate(off * 0.4f, 0f)
                    drawArt(cv, m, lcx - icon / 2f, cy - icon / 2f, icon, dp(6))
                    drawEqualizer(cv, rcx, cy, icon * 0.78f, icon * 0.72f, m.accent, m.playing)
                    cv.restoreToCount(s1)
                    val s2 = cv.saveLayerAlpha(r, (255 * k).toInt())
                    if (off < 0) drawGlyph(cv, icNext, rcx, cy, icon * (0.6f + 0.15f * k), Color.WHITE)
                    else drawGlyph(cv, icPrev, lcx, cy, icon * (0.6f + 0.15f * k), Color.WHITE)
                    cv.restoreToCount(s2)
                }
            }
            is Content.Live -> drawLiveCompact(cv, c.l, r, lcx, rcx, cy, icon)
            is Content.Notices -> {
                val n = shown(c.newest)
                drawIconDrawable(cv, n.icon, lcx - icon / 2f, cy - icon / 2f, icon, round = n.iconIsPerson)
                // Anzahl als kleine Pille rechts
                val t = c.list.size.toString()
                val pw = max(icon, compactPaint.measureText(t) + dp(14))
                val ph = icon * 0.86f
                val right = r.right - dp(10)
                fill.color = 0x33FFFFFF
                cv.drawRoundRect(right - pw, cy - ph / 2f, right, cy + ph / 2f, ph / 2f, ph / 2f, fill)
                compactPaint.color = Color.WHITE
                compactPaint.textAlign = Paint.Align.CENTER
                cv.drawText(t, right - pw / 2f, baseline(compactPaint, cy), compactPaint)
                compactPaint.textAlign = Paint.Align.LEFT
            }
            is Content.Charging -> {
                val col = batteryColor(c.level)
                val bw = dp(25); val bh = dp(12.5f)
                val bl = r.left + dp(15)
                drawBattery(cv, bl, cy, bw, bh, c.level, col)
                drawGlyph(cv, icBolt, bl + bw / 2f, cy, dp(11), Color.WHITE)
                compactPaint.color = col
                compactPaint.textAlign = Paint.Align.RIGHT
                cv.drawText("${c.level} %", r.right - dp(15), baseline(compactPaint, cy), compactPaint)
                compactPaint.textAlign = Paint.Align.LEFT
            }
            is Content.Ringer -> {
                val silent = c.mode == AudioManager.RINGER_MODE_SILENT
                val vibrate = c.mode == AudioManager.RINGER_MODE_VIBRATE
                if (silent) {
                    fill.color = RED
                    tmp.set(lcx - icon * 0.62f, cy - icon / 2f, lcx + icon * 0.62f, cy + icon / 2f)
                    cv.drawRoundRect(tmp, icon / 2f, icon / 2f, fill)
                    drawGlyph(cv, icBell, lcx, cy, icon * 0.7f, Color.WHITE)
                    stroke.color = Color.WHITE; stroke.strokeWidth = dp(1.6f)
                    cv.drawLine(lcx - icon * 0.3f, cy - icon * 0.3f, lcx + icon * 0.3f, cy + icon * 0.3f, stroke)
                } else {
                    drawGlyph(cv, if (vibrate) icVibrate else icBell, lcx, cy, icon * 0.75f, Color.WHITE)
                }
                compactPaint.color = if (silent) RED else Color.WHITE
                compactPaint.textAlign = Paint.Align.RIGHT
                cv.drawText(ringerLabel(c.mode), r.right - dp(16), baseline(compactPaint, cy), compactPaint)
                compactPaint.textAlign = Paint.Align.LEFT
            }
            is Content.Volume -> drawVolume(cv, c, r, lcx, cy, icon)
            is Content.Unlock -> drawLock(cv, lcx, cy, icon * 0.86f)
            is Content.Toast -> {
                drawGlyph(cv, glyphOf(c.icon), lcx, cy, icon * 0.72f, c.color)
                rightText(cv, c.text, r, cy, Color.WHITE, dp(110))
            }
            else -> {}
        }
    }

    // ---------------------------------------------------------------- Lautstärke & Entsperren

    private fun drawVolume(cv: Canvas, c: Content.Volume, r: RectF, lcx: Float, cy: Float, icon: Float) {
        val f = sVol.value.coerceIn(0f, 1f)
        val muted = c.level <= 0
        val ic = when (c.stream) {
            AudioManager.STREAM_VOICE_CALL -> icPhone
            AudioManager.STREAM_RING, AudioManager.STREAM_NOTIFICATION -> icBell
            AudioManager.STREAM_ALARM -> icAlarm
            else -> if (muted) icVolumeOff else icVolume
        }
        drawGlyph(cv, ic, lcx, cy, icon * 0.78f, if (muted) GREY else Color.WHITE)
        val left = r.centerX() + compactGap() / 2f + dp(2)
        val right = r.right - dp(15)
        val bh = dp(6)
        fill.color = 0x40FFFFFF
        cv.drawRoundRect(left, cy - bh / 2, right, cy + bh / 2, bh / 2, bh / 2, fill)
        fill.color = Color.WHITE
        if (f > 0f) cv.drawRoundRect(left, cy - bh / 2, max(left + bh, left + (right - left) * f), cy + bh / 2, bh / 2, bh / 2, fill)
    }

    /** Schloss, dessen Bügel beim Entsperren aufschwingt (wie bei Face ID). */
    private fun drawLock(cv: Canvas, cx: Float, cy: Float, size: Float) {
        val t = (SystemClock.uptimeMillis() - transientStart).toFloat()
        val appear = ease((t / 180f).coerceIn(0f, 1f))
        val open = ease(((t - 220f) / 330f).coerceIn(0f, 1f))
        val s = size * (0.8f + 0.2f * appear)
        val w = s * 0.66f
        val h = s * 0.48f
        val bodyTop = cy - h / 2f + s * 0.17f
        val lx = cx - w * 0.3f
        val rx = cx + w * 0.3f
        val legTop = bodyTop - s * 0.14f
        val ar = (rx - lx) / 2f
        stroke.color = Color.WHITE
        stroke.strokeWidth = s * 0.11f
        lockPath.reset()
        lockPath.moveTo(lx, bodyTop + s * 0.04f)
        lockPath.lineTo(lx, legTop)
        tmp.set(lx, legTop - ar, rx, legTop + ar)
        lockPath.arcTo(tmp, 180f, 180f, false)
        lockPath.lineTo(rx, bodyTop + s * 0.04f)
        cv.save()
        // Bügel hebt sich und schwingt um das rechte Bein auf.
        cv.translate(0f, -open * s * 0.1f)
        cv.rotate(open * 26f, rx, bodyTop)
        cv.drawPath(lockPath, stroke)
        cv.restore()
        fill.color = Color.WHITE
        cv.drawRoundRect(cx - w / 2f, bodyTop, cx + w / 2f, bodyTop + h, s * 0.1f, s * 0.1f, fill)
    }

    private val lockPath = Path()

    private fun drawLiveCompact(cv: Canvas, l: LiveInfo, r: RectF, lcx: Float, rcx: Float, cy: Float, icon: Float) {
        when (l.kind) {
            LiveKind.RECORDING -> {
                drawWave(cv, lcx - icon * 0.55f, lcx + icon * 0.55f, cy, icon * 0.8f, 5, if (l.chrono) RED else GREY)
                rightText(cv, l.shortText ?: chronoText(l), r, cy, if (l.chrono) RED else GREY, dp(120))
            }
            LiveKind.CALL_INCOMING -> {
                val pulse = 0.85f + 0.15f * sin(SystemClock.uptimeMillis() / 160f)
                fill.color = GREEN
                cv.drawCircle(lcx, cy, icon / 2f * pulse, fill)
                drawGlyph(cv, icPhone, lcx, cy, icon * 0.58f, Color.WHITE)
                rightText(cv, l.title, r, cy, Color.WHITE, dp(96))
            }
            LiveKind.CALL -> {
                drawGlyph(cv, icPhone, lcx, cy, icon * 0.72f, GREEN)
                rightText(cv, chronoText(l), r, cy, GREEN, dp(120))
            }
            LiveKind.CHRONO -> {
                drawSmallIcon(cv, l, lcx, cy, icon * 0.78f)
                rightText(cv, chronoText(l), r, cy, l.color, dp(120))
            }
            LiveKind.PROGRESS -> {
                drawSmallIcon(cv, l, lcx, cy, icon * 0.78f)
                drawRing(cv, rcx, cy, icon * 0.42f, l)
            }
            LiveKind.GENERIC -> {
                drawSmallIcon(cv, l, lcx, cy, icon * 0.78f)
                rightText(cv, l.shortText ?: l.title, r, cy, l.color, dp(96))
            }
            LiveKind.TRIP -> {
                val s = icon * 0.86f
                drawIconDrawable(cv, l.appIcon, lcx - s / 2f, cy - s / 2f, s, round = true)
                rightText(cv, l.trip?.let { tripCompact(it) } ?: l.shortText ?: l.title, r, cy, l.color, dp(96))
            }
            LiveKind.NAVIGATION -> {
                drawNavSymbol(cv, l, lcx, cy, icon * 0.86f)
                val v = l.nav?.compact ?: l.shortText
                if (v != null) rightText(cv, v, r, cy, Color.WHITE, dp(96))
                else drawSmallIcon(cv, l, rcx, cy, icon * 0.7f)
            }
        }
    }

    private fun rightText(cv: Canvas, text: String, r: RectF, cy: Float, color: Int, maxW: Float) {
        compactPaint.color = color
        compactPaint.textAlign = Paint.Align.RIGHT
        val t = TextUtils.ellipsize(text, compactPaint, maxW, TextUtils.TruncateAt.END).toString()
        cv.drawText(t, r.right - dp(15), baseline(compactPaint, cy), compactPaint)
        compactPaint.textAlign = Paint.Align.LEFT
    }

    // ---------------------------------------------------------------- Ausgeklappt

    private fun drawExpanded(cv: Canvas, c: Content, r: RectF, record: Boolean) {
        when (c) {
            is Content.Quick -> drawQuick(cv, r, record)
            is Content.Stack -> {
                // Wichtigste Aktivität groß, weitere als schlanke Zeilen darunter.
                var y = r.top
                for ((i, item) in c.items.withIndex()) {
                    val sec = RectF(r.left, y, r.right, y + if (i == 0) sectionHeight(item) else dp(ROW_DP))
                    when {
                        i == 0 -> drawExpanded(cv, item, sec, record)
                        item is Content.Notices -> {
                            // Zeile = neueste Benachrichtigung; zur Seite wischen löscht sie.
                            val k = item.newest.key
                            if (record) swipeHits.add(RectF(sec) to k)
                            swipeLayer(cv, k, sec) { drawRow(cv, item, sec, record) }
                        }
                        else -> drawRow(cv, item, sec, record)
                    }
                    if (record) sectionHits.add(sec to item)
                    if (i < c.items.lastIndex) {
                        stroke.strokeWidth = dp(1f)
                        stroke.color = 0x24FFFFFF
                        cv.drawLine(r.left + dp(20), sec.bottom, r.right - dp(20), sec.bottom, stroke)
                    }
                    y = sec.bottom
                }
                if (hasFooter(c)) {
                    stroke.strokeWidth = dp(1f)
                    stroke.color = 0x24FFFFFF
                    cv.drawLine(r.left + dp(20), y, r.right - dp(20), y, stroke)
                    val recording = c.items.any { it is Content.Live && it.l.kind == LiveKind.RECORDING }
                    drawFooter(cv, RectF(r.left, y, r.right, y + dp(FOOTER_DP)), record, withRec = !recording)
                }
            }
            is Content.Notice -> {
                if (record) { swipeHits.add(RectF(r) to c.n.key); notifHits.add(RectF(r) to c.n) }
                swipeLayer(cv, c.n.key, r) { drawNotice(cv, c.n, r, record) }
            }
            is Content.Notices -> drawNotices(cv, c, r, record)
            is Content.Media -> drawMediaExpanded(cv, c.m, r, record)
            is Content.Live -> drawLiveExpanded(cv, c.l, r, record)
            else -> drawCompact(cv, c, r)
        }
    }

    private var notesIcon: Drawable? = null
    private var notesIconLoaded = false

    private fun notesIcon(): Drawable? {
        if (!notesIconLoaded) {
            notesIconLoaded = true
            notesIcon = try { context.packageManager.getApplicationIcon(SAMSUNG_NOTES) } catch (_: Exception) { null }
        }
        return notesIcon
    }

    /** Schnellzugriff: große Kacheln "Notiz" und "Idee aufnehmen", darunter die letzte Idee. */
    private fun drawQuick(cv: Canvas, r: RectF, record: Boolean) {
        val pad = dp(14)
        val gap = dp(10)
        val th = dp(TILE_DP)
        val tw = (r.width() - 2 * pad - gap) / 2f
        val top = r.top + pad
        val note = RectF(r.left + pad, top, r.left + pad + tw, top + th)
        val rec = RectF(note.right + gap, top, note.right + gap + tw, top + th)
        drawTile(cv, note, "Notiz", if (notesIcon() != null) "Samsung Notes" else "Neue Notiz") { cx, cy, s ->
            val ic = notesIcon()
            if (ic != null) drawIconDrawable(cv, ic, cx - s / 2, cy - s / 2, s, round = false)
            else {
                fill.color = YELLOW; cv.drawCircle(cx, cy, s / 2, fill)
                drawGlyph(cv, icNote, cx, cy, s * 0.55f, Color.BLACK)
            }
        }
        drawTile(cv, rec, "Idee", "Sprachaufnahme") { cx, cy, s ->
            fill.color = RED; cv.drawCircle(cx, cy, s / 2, fill)
            drawGlyph(cv, icMic, cx, cy, s * 0.55f, Color.WHITE)
        }
        if (record) { hitNote.set(note); hitRec.set(rec) }

        // Taschenlampe | Wecker
        val st = note.bottom + dp(8)
        val torchOn = host.torchOn()
        val torch = RectF(note.left, st, note.right, st + dp(SMALL_TILE_DP))
        val alarm = RectF(rec.left, st, rec.right, st + dp(SMALL_TILE_DP))
        drawSmallTile(cv, torch, "Taschenlampe", if (torchOn) "An" else "Aus", icFlash, active = torchOn,
            iconBg = if (torchOn) YELLOW else 0x33FFFFFF, iconFg = if (torchOn) Color.BLACK else Color.WHITE)
        drawSmallTile(cv, alarm, "Wecker", alarmText(), icAlarm, active = false, iconBg = ORANGE, iconFg = Color.WHITE)
        // Timer mit einem Tipp
        val ct = torch.bottom + dp(8)
        val cw = (r.width() - 2 * pad - 2 * gap) / 3f
        for ((i, m) in TIMER_MINUTES.withIndex()) {
            val chip = RectF(r.left + pad + i * (cw + gap), ct, r.left + pad + i * (cw + gap) + cw, ct + dp(CHIP_DP))
            fill.color = 0x22FFFFFF
            cv.drawRoundRect(chip, chip.height() / 2, chip.height() / 2, fill)
            val label = "$m Min."
            val gs = dp(16)
            val tw2 = buttonPaint.measureText(label)
            val gx = chip.centerX() - (gs + dp(6) + tw2) / 2
            drawGlyph(cv, icTimer, gx + gs / 2, chip.centerY(), gs, ORANGE)
            cv.drawText(label, gx + gs + dp(6), baseline(buttonPaint, chip.centerY()), buttonPaint)
            if (record) timerHits.add(RectF(chip) to m)
        }
        if (record) { hitTorch.set(torch); hitAlarm.set(alarm) }
        val lastTop = ct + dp(CHIP_DP)

        if (hasLastRecording()) {
            val row = RectF(r.left + pad, lastTop + dp(8), r.right - pad, lastTop + dp(8) + dp(46))
            fill.color = 0x1AFFFFFF
            cv.drawRoundRect(row, dp(16), dp(16), fill)
            val cy = row.centerY()
            drawGlyph(cv, icPlay, row.left + dp(22), cy, dp(18), Color.WHITE)
            cv.drawText("Letzte Idee anhören", row.left + dp(42), baseline(titlePaint, cy), titlePaint)
            val at = prefs.lastRecordingAt
            val time = if (at > 0) android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(at)) else ""
            smallPaint.textAlign = Paint.Align.RIGHT
            cv.drawText(RecorderService.fmt(prefs.lastRecordingMs) + if (time.isNotEmpty()) " · $time" else "",
                row.right - dp(14), baseline(smallPaint, cy), smallPaint)
            smallPaint.textAlign = Paint.Align.LEFT
            if (record) hitLastRec.set(row)
        }
    }

    private fun drawSmallTile(cv: Canvas, t: RectF, title: String, sub: String, g: Drawable, active: Boolean, iconBg: Int, iconFg: Int) {
        fill.color = if (active) 0xE6FFFFFF.toInt() else 0x22FFFFFF
        cv.drawRoundRect(t, dp(18), dp(18), fill)
        val s = dp(32)
        val cx = t.left + dp(12) + s / 2
        fill.color = iconBg
        cv.drawCircle(cx, t.centerY(), s / 2, fill)
        drawGlyph(cv, g, cx, t.centerY(), s * 0.56f, iconFg)
        val tx = cx + s / 2 + dp(10)
        val w = t.right - dp(8) - tx
        titlePaint.color = if (active) Color.BLACK else Color.WHITE
        smallPaint.color = if (active) 0xB3000000.toInt() else GREY
        cv.drawText(ellipsize(title, titlePaint, w), tx, t.centerY() - dp(2), titlePaint)
        cv.drawText(ellipsize(sub, smallPaint, w), tx, t.centerY() + dp(14), smallPaint)
        titlePaint.color = Color.WHITE
        smallPaint.color = GREY
    }

    /** „Mo. 07:00“, „Morgen 07:00“ bzw. „Keiner gestellt“. */
    private fun alarmText(): String {
        val at = host.nextAlarm()
        if (at <= 0L) return "Keiner gestellt"
        val time = android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(at))
        val now = System.currentTimeMillis()
        return when {
            sameDay(at, now) -> time
            sameDay(at, now + 86_400_000L) -> "Morgen $time"
            else -> java.text.SimpleDateFormat("EE", java.util.Locale.getDefault()).format(java.util.Date(at)) + " " + time
        }
    }

    private inline fun drawTile(cv: Canvas, t: RectF, title: String, sub: String, icon: (Float, Float, Float) -> Unit) {
        fill.color = 0x22FFFFFF
        cv.drawRoundRect(t, dp(22), dp(22), fill)
        val s = dp(40)
        val cx = t.left + dp(14) + s / 2
        icon(cx, t.centerY(), s)
        val tx = cx + s / 2 + dp(10)
        val w = t.right - dp(10) - tx
        cv.drawText(ellipsize(title, titlePaint, w), tx, t.centerY() - dp(2), titlePaint)
        cv.drawText(ellipsize(sub, smallPaint, w), tx, t.centerY() + dp(15), smallPaint)
    }

    /** Fußzeile unter aufgeklappten Aktivitäten: Notiz | Idee. */
    private fun drawFooter(cv: Canvas, r: RectF, record: Boolean, withRec: Boolean) {
        val pad = dp(16)
        val gap = dp(8)
        val bh = dp(34)
        val n = if (withRec) 2 else 1
        val bw = (r.width() - 2 * pad - gap * (n - 1)) / n
        val top = r.centerY() - bh / 2
        for (i in 0 until n) {
            val b = RectF(r.left + pad + i * (bw + gap), top, r.left + pad + i * (bw + gap) + bw, top + bh)
            fill.color = 0x22FFFFFF
            cv.drawRoundRect(b, bh / 2, bh / 2, fill)
            val label = if (i == 0) "Notiz" else "Idee aufnehmen"
            val tw = buttonPaint.measureText(label)
            val gs = dp(16)
            val x0 = b.centerX() - (gs + dp(6) + tw) / 2
            if (i == 0) drawGlyph(cv, icNote, x0 + gs / 2, b.centerY(), gs, YELLOW)
            else drawGlyph(cv, icMic, x0 + gs / 2, b.centerY(), gs, RED)
            cv.drawText(label, x0 + gs + dp(6), baseline(buttonPaint, b.centerY()), buttonPaint)
            if (record) (if (i == 0) hitNote else hitRec).set(b)
        }
    }

    /** Schlanke Zeile für weitere gestapelte Aktivitäten. */
    private fun drawRow(cv: Canvas, c: Content, r: RectF, record: Boolean) {
        val pad = dp(18)
        val iconS = dp(36)
        val ix = r.left + pad
        val cy = r.centerY() - dp(3)
        val iconCx = ix + iconS / 2f
        var right = r.right - pad
        val title: String
        val sub: String
        when (c) {
            is Content.Media -> {
                val m = c.m
                drawArt(cv, m, ix, cy - iconS / 2f, iconS, dp(9))
                val gs = dp(28)
                drawGlyph(cv, if (m.playing) icPause else icPlay, right - gs / 2f, cy, gs, Color.WHITE)
                if (record) hitRowPlay.set(right - gs - dp(10), r.top, r.right, r.bottom)
                right -= gs + dp(12)
                drawEqualizer(cv, right - dp(9), cy, dp(18), dp(16), m.accent, m.playing)
                right -= dp(18) + dp(12)
                title = m.title
                sub = m.artist.ifBlank { m.appLabel }
            }
            is Content.Live -> {
                val l = c.l
                val isCall = l.kind == LiveKind.CALL || l.kind == LiveKind.CALL_INCOMING
                when {
                    l.kind == LiveKind.RECORDING -> {
                        fill.color = RED
                        cv.drawCircle(iconCx, cy, iconS / 2f, fill)
                        drawGlyph(cv, icMic, iconCx, cy, iconS * 0.55f, Color.WHITE)
                    }
                    isCall -> {
                        fill.color = 0xFF2C2C2E.toInt()
                        cv.drawCircle(iconCx, cy, iconS / 2f, fill)
                        drawGlyph(cv, icPhone, iconCx, cy, iconS * 0.5f, GREEN)
                    }
                    l.kind == LiveKind.CHRONO -> {
                        fill.color = 0xFF2C2C2E.toInt()
                        cv.drawCircle(iconCx, cy, iconS / 2f, fill)
                        drawSmallIcon(cv, l, iconCx, cy, iconS * 0.56f)
                    }
                    l.nav != null -> drawNavTile(cv, l, ix, cy - iconS / 2f, iconS)
                    else -> drawIconDrawable(cv, l.appIcon, ix, cy - iconS / 2f, iconS, round = false)
                }
                val value = when {
                    l.kind == LiveKind.RECORDING -> l.shortText ?: chronoText(l)
                    l.chrono -> chronoText(l)
                    l.kind == LiveKind.PROGRESS && l.progressMax > 0 -> "${(100f * l.progress / l.progressMax).toInt()} %"
                    l.kind == LiveKind.CALL_INCOMING -> "Anruf"
                    l.nav != null -> l.nav.compact ?: ""
                    l.trip != null -> l.trip.compact ?: ""
                    else -> l.shortText ?: ""
                }
                if (l.kind == LiveKind.PROGRESS) {
                    drawRing(cv, right - dp(11), cy, dp(10), l)
                    right -= dp(22) + dp(10)
                }
                if (value.isNotEmpty()) {
                    rowValuePaint.color = when {
                        l.kind == LiveKind.RECORDING && !l.chrono -> GREY
                        l.chrono || l.kind == LiveKind.PROGRESS || l.kind == LiveKind.RECORDING || l.trip != null -> l.color
                        else -> Color.WHITE
                    }
                    rowValuePaint.textAlign = Paint.Align.RIGHT
                    val v = ellipsize(value, rowValuePaint, dp(110))
                    cv.drawText(v, right, baseline(rowValuePaint, cy), rowValuePaint)
                    rowValuePaint.textAlign = Paint.Align.LEFT
                    right -= rowValuePaint.measureText(v) + dp(12)
                }
                title = l.nav?.instruction?.ifBlank { null } ?: l.trip?.status?.ifBlank { null } ?: l.title
                sub = if (l.trip != null) {
                    l.trip.detail ?: l.trip.stageLabels.getOrNull(l.trip.stage) ?: l.appLabel
                } else if (l.nav != null) {
                    listOfNotNull(l.nav.detail, l.nav.summary.ifBlank { null }).firstOrNull() ?: l.appLabel
                } else if (isCall) l.text.ifBlank { "Anruf" } else l.text.ifBlank { l.appLabel }
            }
            is Content.Notices -> {
                val n = shown(c.newest)
                drawIconDrawable(cv, n.icon, ix, cy - iconS / 2f, iconS, round = n.iconIsPerson)
                if (c.list.size > 1) {
                    drawCountBadge(cv, right - dp(12), cy, c.list.size, dp(11))
                    right -= dp(24) + dp(12)
                } else {
                    smallPaint.textAlign = Paint.Align.RIGHT
                    val t = ago(n.postTime)
                    cv.drawText(t, right, baseline(smallPaint, cy - dp(9)), smallPaint)
                    smallPaint.textAlign = Paint.Align.LEFT
                    right -= smallPaint.measureText(t) + dp(10)
                }
                title = n.title
                sub = n.text.ifBlank { n.appLabel }
            }
            else -> return
        }
        val tx = ix + iconS + dp(12)
        val tw = right - tx
        cv.drawText(ellipsize(title, titlePaint, tw), tx, cy - dp(2), titlePaint)
        cv.drawText(ellipsize(sub, smallPaint, tw), tx, cy + dp(15), smallPaint)
    }

    private fun drawNotice(cv: Canvas, raw: NoticeInfo, r: RectF, record: Boolean = false) {
        val n = shown(raw)
        val pad = dp(16)
        val iconS = dp(44)
        val ix = r.left + pad
        val iy = r.top + pad
        drawIconDrawable(cv, n.icon, ix, iy, iconS, round = n.iconIsPerson)
        val tx = ix + iconS + dp(12)
        val tr = r.right - pad - dp(2)

        smallPaint.textAlign = Paint.Align.RIGHT
        val time = ago(n.postTime)
        cv.drawText(time, tr, iy + dp(12), smallPaint)
        val nowW = smallPaint.measureText(time) + dp(8)
        smallPaint.textAlign = Paint.Align.LEFT
        cv.drawText(ellipsize(n.appLabel, smallPaint, tr - tx - nowW), tx, iy + dp(12), smallPaint)
        cv.drawText(ellipsize(n.title, titlePaint, tr - tx), tx, iy + dp(31), titlePaint)

        noticeBody(n)?.let { layout ->
            cv.save()
            cv.translate(tx, iy + dp(38))
            layout.draw(cv)
            cv.restore()
        }

        // Antworten / Gelesen direkt in der Insel
        if (hasReplyRow(raw)) {
            val bh = dp(34)
            val top = r.bottom - dp(12) - bh
            val buttons = listOfNotNull(
                raw.reply?.let { Triple("Antworten", icReply, true) },
                raw.markRead?.let { Triple("Gelesen", icCheck, false) },
            )
            val gap = dp(8)
            val bw = (tr - tx - gap * (buttons.size - 1)) / buttons.size
            for ((i, b) in buttons.withIndex()) {
                val rect = RectF(tx + i * (bw + gap), top, tx + i * (bw + gap) + bw, top + bh)
                fill.color = if (b.third) 0xFF0A84FF.toInt() else 0x2EFFFFFF
                cv.drawRoundRect(rect, bh / 2, bh / 2, fill)
                val gs = dp(16)
                val tw = buttonPaint.measureText(b.first)
                val gx = rect.centerX() - (gs + dp(6) + tw) / 2
                drawGlyph(cv, b.second, gx + gs / 2, rect.centerY(), gs, Color.WHITE)
                cv.drawText(b.first, gx + gs + dp(6), baseline(buttonPaint, rect.centerY()), buttonPaint)
                if (record) (if (b.third) replyHits else readHits).add(RectF(rect) to raw)
            }
        }
    }

    /** Gestapelte Benachrichtigungen: Kopfzeile mit „Alle löschen“, neueste groß, weitere als Zeilen. */
    private fun drawNotices(cv: Canvas, c: Content.Notices, r: RectF, record: Boolean) {
        val pad = dp(18)
        val hy = r.top + dp(NOTICE_HEADER_DP) / 2f + dp(2)
        val count = c.list.size
        smallPaint.textAlign = Paint.Align.LEFT
        cv.drawText(if (count == 1) "1 Benachrichtigung" else "$count Benachrichtigungen", r.left + pad, baseline(smallPaint, hy), smallPaint)
        // „Alle löschen“ rechts oben
        val label = if (count == 1) "Löschen" else "Alle löschen"
        val bw = buttonPaint.measureText(label) + dp(22)
        val bh = dp(26)
        val pill = RectF(r.right - dp(14) - bw, hy - bh / 2f, r.right - dp(14), hy + bh / 2f)
        fill.color = 0x2EFFFFFF
        cv.drawRoundRect(pill, bh / 2f, bh / 2f, fill)
        buttonPaint.textAlign = Paint.Align.CENTER
        cv.drawText(label, pill.centerX(), baseline(buttonPaint, pill.centerY()), buttonPaint)
        buttonPaint.textAlign = Paint.Align.LEFT
        if (record) hitClearAll.set(pill.left - dp(8), r.top, r.right, pill.bottom + dp(6))

        var y = r.top + dp(NOTICE_HEADER_DP) - dp(10)
        val first = c.newest
        val card = RectF(r.left, y, r.right, y + noticeHeight(first))
        if (record) { swipeHits.add(RectF(card) to first.key); notifHits.add(RectF(card) to first) }
        swipeLayer(cv, first.key, card) { drawNotice(cv, first, card, record) }
        y = card.bottom

        val rows = c.list.drop(1).take(MAX_NOTICE_ROWS)
        for (n in rows) {
            stroke.strokeWidth = dp(1f)
            stroke.color = 0x24FFFFFF
            cv.drawLine(r.left + dp(20), y, r.right - dp(20), y, stroke)
            val row = RectF(r.left, y, r.right, y + dp(ROW_DP))
            if (record) { swipeHits.add(RectF(row) to n.key); notifHits.add(RectF(row) to n) }
            swipeLayer(cv, n.key, row) { drawNoticeRow(cv, n, row) }
            y = row.bottom
        }
        val more = count - 1 - rows.size
        if (more > 0) {
            val mr = RectF(r.left, y, r.right, y + dp(MORE_DP))
            smallPaint.textAlign = Paint.Align.CENTER
            cv.drawText("+$more weitere · in der Leiste ansehen", mr.centerX(), baseline(smallPaint, mr.centerY() - dp(3)), smallPaint)
            smallPaint.textAlign = Paint.Align.LEFT
            if (record) hitMore.set(mr)
        }
    }

    /** Eine ältere Benachrichtigung als schlanke Zeile. */
    private fun drawNoticeRow(cv: Canvas, raw: NoticeInfo, r: RectF) {
        val n = shown(raw)
        val pad = dp(18)
        val iconS = dp(36)
        val ix = r.left + pad
        val cy = r.centerY() - dp(3)
        drawIconDrawable(cv, n.icon, ix, cy - iconS / 2f, iconS, round = n.iconIsPerson)
        val right = r.right - pad
        val time = ago(n.postTime)
        smallPaint.textAlign = Paint.Align.RIGHT
        cv.drawText(time, right, baseline(smallPaint, cy - dp(9)), smallPaint)
        smallPaint.textAlign = Paint.Align.LEFT
        val tx = ix + iconS + dp(12)
        val tw = right - tx - smallPaint.measureText(time) - dp(10)
        cv.drawText(ellipsize(n.title, titlePaint, tw), tx, cy - dp(2), titlePaint)
        val sub = if (n.text.isBlank()) n.appLabel else "${n.appLabel} · ${n.text}"
        cv.drawText(ellipsize(sub.replace('\n', ' '), smallPaint, right - tx), tx, cy + dp(15), smallPaint)
    }

    private val deletePaint = tp(14f, semibold, Color.WHITE).apply { textAlign = Paint.Align.CENTER }

    /**
     * Zeichnet eine Benachrichtigung; wird sie gerade weggewischt, rutscht sie mit dem Finger zur
     * Seite, wird blasser und gibt dahinter ein rotes „Löschen“ frei.
     */
    private inline fun swipeLayer(cv: Canvas, key: String, rect: RectF, draw: () -> Unit) {
        if (key != swipeKey) { draw(); return }
        val dx = sSwipe.value
        val w = rect.width()
        val reveal = abs(dx)
        if (reveal > dp(2)) {
            val inset = dp(8)
            val strip = if (dx > 0) RectF(rect.left + inset, rect.top + inset / 2, rect.left + inset + reveal - dp(6), rect.bottom - inset / 2)
            else RectF(rect.right - inset - reveal + dp(6), rect.top + inset / 2, rect.right - inset, rect.bottom - inset / 2)
            if (strip.width() > 0f) {
                val a = (reveal / (w * SWIPE_AT)).coerceIn(0f, 1f)
                fill.color = RED
                fill.alpha = (255 * (0.35f + 0.55f * a)).toInt()
                val rr = min(dp(18), strip.height() / 2f)
                cv.drawRoundRect(strip, rr, rr, fill)
                fill.alpha = 255
                if (strip.width() > deletePaint.measureText("Löschen") + dp(16)) {
                    cv.drawText("Löschen", strip.centerX(), baseline(deletePaint, strip.centerY()), deletePaint)
                }
            }
        }
        val a = (1f - reveal / (w * 0.95f)).coerceIn(0f, 1f)
        val save = cv.saveLayerAlpha(rect.left - reveal, rect.top, rect.right + reveal, rect.bottom, (255 * a).toInt())
        cv.translate(dx, 0f)
        draw()
        cv.restoreToCount(save)
    }

    private fun sameDay(a: Long, b: Long): Boolean {
        val ca = java.util.Calendar.getInstance().apply { timeInMillis = a }
        val cb = java.util.Calendar.getInstance().apply { timeInMillis = b }
        return ca.get(java.util.Calendar.YEAR) == cb.get(java.util.Calendar.YEAR) &&
            ca.get(java.util.Calendar.DAY_OF_YEAR) == cb.get(java.util.Calendar.DAY_OF_YEAR)
    }

    /** „jetzt“, „5 Min.“, „14:32“ oder „3. Dez.“ */
    private fun ago(t: Long): String {
        val d = System.currentTimeMillis() - t
        return when {
            d < 60_000L -> "jetzt"
            d < 3_600_000L -> "${d / 60_000L} Min."
            sameDay(t, System.currentTimeMillis()) -> android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(t))
            else -> java.text.SimpleDateFormat("d. MMM", java.util.Locale.GERMANY).format(java.util.Date(t))
        }
    }

    private fun drawMediaExpanded(cv: Canvas, m: MediaInfo, r: RectF, record: Boolean) {
        val pad = dp(18)
        val art = dp(56)
        val ax = r.left + pad
        val ay = r.top + pad
        drawArt(cv, m, ax, ay, art, dp(12))

        val eqW = dp(22)
        val tx = ax + art + dp(13)
        val tr = r.right - pad - eqW - dp(12)
        cv.drawText(ellipsize(m.title, titlePaint, tr - tx), tx, ay + dp(24), titlePaint)
        val sub = m.artist.ifBlank { m.appLabel }
        cv.drawText(ellipsize(sub, bodyPaint, tr - tx), tx, ay + dp(44), bodyPaint)
        drawEqualizer(cv, r.right - pad - eqW / 2f, ay + art / 2f, eqW, dp(20), m.accent, m.playing)
        if (record) hitHeader.set(ax, ay, tr, ay + art)

        // Fortschritt
        val py = ay + art + dp(20)
        if (m.duration > 0) {
            val pos = m.currentPosition()
            val labelW = dp(44)
            smallPaint.textAlign = Paint.Align.LEFT
            cv.drawText(fmt(pos), r.left + pad, baseline(smallPaint, py), smallPaint)
            smallPaint.textAlign = Paint.Align.RIGHT
            cv.drawText("-" + fmt(max(0, m.duration - pos)), r.right - pad, baseline(smallPaint, py), smallPaint)
            smallPaint.textAlign = Paint.Align.LEFT
            val bl = r.left + pad + labelW
            val br = r.right - pad - labelW
            val bh = dp(5)
            fill.color = 0x40FFFFFF
            cv.drawRoundRect(bl, py - bh / 2, br, py + bh / 2, bh / 2, bh / 2, fill)
            fill.color = 0xF0FFFFFF.toInt()
            val f = (pos.toFloat() / m.duration).coerceIn(0f, 1f)
            cv.drawRoundRect(bl, py - bh / 2, bl + max(bh, (br - bl) * f), py + bh / 2, bh / 2, bh / 2, fill)
            if (record && m.canSeek) hitProgress.set(bl, py - dp(14), br, py + dp(14))
        }

        // Steuerung
        val cy = py + dp(36)
        val cx = r.centerX()
        val gap = dp(78)
        drawGlyph(cv, icPrev, cx - gap, cy, dp(30), Color.WHITE)
        drawGlyph(cv, if (m.playing) icPause else icPlay, cx, cy, dp(36), Color.WHITE)
        drawGlyph(cv, icNext, cx + gap, cy, dp(30), Color.WHITE)
        if (record) {
            val hs = dp(26)
            hitPrev.set(cx - gap - hs, cy - hs, cx - gap + hs, cy + hs)
            hitPlay.set(cx - hs, cy - hs, cx + hs, cy + hs)
            hitNext.set(cx + gap - hs, cy - hs, cx + gap + hs, cy + hs)
        }
    }

    private fun drawLiveExpanded(cv: Canvas, l: LiveInfo, r: RectF, record: Boolean) {
        if (l.nav != null) { drawNavExpanded(cv, l, l.nav, r, record); return }
        if (l.trip != null) { drawTripExpanded(cv, l, l.trip, r, record); return }
        val pad = dp(16)
        val iconS = dp(46)
        val ix = r.left + pad
        val iy = r.top + pad + dp(3)
        val isCall = l.kind == LiveKind.CALL || l.kind == LiveKind.CALL_INCOMING
        if (l.kind == LiveKind.RECORDING) {
            fill.color = RED
            cv.drawCircle(ix + iconS / 2, iy + iconS / 2, iconS / 2, fill)
            drawGlyph(cv, icMic, ix + iconS / 2, iy + iconS / 2, iconS * 0.52f, Color.WHITE)
        } else if (l.bigIcon != null) {
            drawIconDrawable(cv, l.bigIcon, ix, iy, iconS, round = true)
        } else if (isCall) {
            fill.color = 0xFF2C2C2E.toInt()
            cv.drawCircle(ix + iconS / 2, iy + iconS / 2, iconS / 2, fill)
            drawGlyph(cv, icPhone, ix + iconS / 2, iy + iconS / 2, iconS * 0.5f, GREEN)
        } else {
            drawIconDrawable(cv, l.appIcon, ix, iy, iconS, round = false)
        }

        // Rechter Block
        var rightEdge = r.right - pad
        val headerCy = iy + iconS / 2
        if (l.kind == LiveKind.CALL_INCOMING && l.actions.isNotEmpty()) {
            val bs = dp(44)
            val ordered = l.actions.sortedBy { if (it.tone == ActionInfo.POSITIVE) 1 else 0 }.takeLast(2)
            var x = rightEdge - bs
            for (a in ordered.reversed()) {
                fill.color = when (a.tone) {
                    ActionInfo.POSITIVE -> GREEN
                    ActionInfo.NEGATIVE -> RED
                    else -> 0xFF3A3A3C.toInt()
                }
                cv.drawCircle(x + bs / 2, headerCy, bs / 2, fill)
                cv.save()
                if (a.tone == ActionInfo.NEGATIVE) cv.rotate(135f, x + bs / 2, headerCy)
                drawGlyph(cv, icPhone, x + bs / 2, headerCy, bs * 0.5f, Color.WHITE)
                cv.restore()
                if (record) actionHits.add(RectF(x - dp(4), headerCy - bs / 2 - dp(6), x + bs + dp(4), headerCy + bs / 2 + dp(6)) to a)
                x -= bs + dp(12)
            }
            rightEdge = x + bs
        } else if (l.chrono || (l.kind == LiveKind.RECORDING && l.shortText != null)) {
            bigPaint.color = if (l.chrono) l.color else GREY
            bigPaint.textAlign = Paint.Align.RIGHT
            val t = if (l.chrono) chronoText(l) else l.shortText.orEmpty()
            cv.drawText(t, rightEdge, baseline(bigPaint, headerCy), bigPaint)
            bigPaint.textAlign = Paint.Align.LEFT
            rightEdge -= bigPaint.measureText(t) + dp(12)
        } else if (l.kind == LiveKind.PROGRESS && l.progressMax > 0) {
            val pct = "${(100f * l.progress / l.progressMax).toInt()} %"
            titlePaint.color = l.color
            titlePaint.textAlign = Paint.Align.RIGHT
            cv.drawText(pct, rightEdge, baseline(titlePaint, headerCy), titlePaint)
            titlePaint.textAlign = Paint.Align.LEFT
            titlePaint.color = Color.WHITE
            rightEdge -= titlePaint.measureText(pct) + dp(12)
        }

        // Texte
        val tx = ix + iconS + dp(12)
        val tw = rightEdge - tx
        val label = when (l.kind) {
            LiveKind.CALL_INCOMING -> "Eingehender Anruf"
            else -> l.appLabel
        }
        cv.drawText(ellipsize(label, smallPaint, tw), tx, iy + dp(10), smallPaint)
        cv.drawText(ellipsize(l.title, titlePaint, tw), tx, iy + dp(29), titlePaint)
        if (l.text.isNotBlank()) cv.drawText(ellipsize(l.text, bodyPaint, tw), tx, iy + dp(47), bodyPaint)

        var y = r.top + pad + dp(52)
        if (l.kind == LiveKind.RECORDING) {
            drawWave(cv, r.left + pad, r.right - pad, y + dp(WAVE_DP) / 2f + dp(4), dp(28), 44, if (l.chrono) RED else GREY)
            y += dp(WAVE_DP)
        }
        if (l.hasProgress && l.kind != LiveKind.CALL_INCOMING) {
            val bh = dp(5)
            val py = y + dp(8)
            fill.color = 0x40FFFFFF
            cv.drawRoundRect(r.left + pad, py - bh / 2, r.right - pad, py + bh / 2, bh / 2, bh / 2, fill)
            fill.color = l.color
            if (l.indeterminate || l.progressMax <= 0) {
                val span = (r.width() - 2 * pad) * 0.3f
                val t = (SystemClock.uptimeMillis() % 1400L) / 1400f
                val start = r.left + pad - span + (r.width() - 2 * pad + span) * t
                cv.save()
                cv.clipRect(r.left + pad, py - bh, r.right - pad, py + bh)
                cv.drawRoundRect(start, py - bh / 2, start + span, py + bh / 2, bh / 2, bh / 2, fill)
                cv.restore()
            } else {
                val f = (l.progress.toFloat() / l.progressMax).coerceIn(0f, 1f)
                cv.drawRoundRect(r.left + pad, py - bh / 2, r.left + pad + max(bh, (r.width() - 2 * pad) * f), py + bh / 2, bh / 2, bh / 2, fill)
            }
            y += dp(16)
        }

        if (l.actions.isNotEmpty() && l.kind != LiveKind.CALL_INCOMING) drawActionButtons(cv, l, r, y, record)
    }

    private fun drawActionButtons(cv: Canvas, l: LiveInfo, r: RectF, y: Float, record: Boolean) {
        val pad = dp(16)
        val n = l.actions.size
        val gap = dp(8)
        val bw = (r.width() - 2 * pad - gap * (n - 1)) / n
        val top = y + dp(10)
        val bh = dp(38)
        for ((i, a) in l.actions.withIndex()) {
            val left = r.left + pad + i * (bw + gap)
            tmp.set(left, top, left + bw, top + bh)
            fill.color = when (a.tone) {
                ActionInfo.POSITIVE -> GREEN
                ActionInfo.NEGATIVE -> RED
                else -> 0xFF2C2C2E.toInt()
            }
            cv.drawRoundRect(tmp, bh / 2, bh / 2, fill)
            buttonPaint.textAlign = Paint.Align.CENTER
            cv.drawText(ellipsize(a.title, buttonPaint, bw - dp(16)), tmp.centerX(), baseline(buttonPaint, tmp.centerY()), buttonPaint)
            buttonPaint.textAlign = Paint.Align.LEFT
            if (record) actionHits.add(RectF(tmp) to a)
        }
    }

    // ---------------------------------------------------------------- Navigation

    /** Pfeil bzw. Zug für kompakte Ansicht und Blase. */
    private fun drawNavSymbol(cv: Canvas, l: LiveInfo, cx: Float, cy: Float, size: Float) {
        val nav = l.nav
        when {
            nav?.transit == true -> drawGlyph(cv, icTrain, cx, cy, size * 0.9f, l.color)
            nav?.arrow != null -> drawIconDrawable(cv, nav.arrow, cx - size / 2f, cy - size / 2f, size, round = false)
            else -> drawGlyph(cv, icTurn, cx, cy, size * 0.9f, l.color)
        }
    }

    /** Quadratische Kachel mit Pfeil/Zug (ausgeklappt und als Zeile). */
    private fun drawNavTile(cv: Canvas, l: LiveInfo, x: Float, y: Float, size: Float) {
        val nav = l.nav
        fill.color = if (nav?.transit == true) 0xFF2C2C2E.toInt() else l.color
        cv.drawRoundRect(x, y, x + size, y + size, size * 0.26f, size * 0.26f, fill)
        val cx = x + size / 2f
        val cy = y + size / 2f
        when {
            nav?.transit == true -> drawGlyph(cv, icTrain, cx, cy, size * 0.6f, l.color)
            nav?.arrow != null -> drawIconDrawable(cv, nav.arrow, x + size * 0.14f, y + size * 0.14f, size * 0.72f, round = false)
            else -> drawGlyph(cv, icTurn, cx, cy, size * 0.62f, Color.WHITE)
        }
    }

    private fun navHasBar(nav: NavInfo) = nav.fraction >= 0f || nav.stops.isNotEmpty() || nav.segments.isNotEmpty()

    private fun navHeight(l: LiveInfo): Float {
        val nav = l.nav ?: return 0f
        var h = dp(16) + dp(58) + dp(16)
        if (navLine(nav).isNotEmpty()) h += dp(22)
        if (navHasBar(nav)) h += dp(24)
        if (l.actions.isNotEmpty()) h += dp(48)
        return h
    }

    private fun drawNavExpanded(cv: Canvas, l: LiveInfo, nav: NavInfo, r: RectF, record: Boolean) {
        val pad = dp(16)
        val tile = dp(58)
        val x0 = r.left + pad
        val top = r.top + pad
        drawNavTile(cv, l, x0, top, tile)

        val tx = x0 + tile + dp(14)
        var right = r.right - pad

        // Rechts oben: Gleis (Bahn) bzw. Ankunftszeit (Auto)
        val badge = if (nav.transit) nav.platform else null
        if (badge != null) {
            val ph = dp(26)
            val pw = titlePaint.measureText(badge) + dp(18)
            val py = top + dp(4)
            fill.color = if (nav.transit) 0x33FFFFFF else 0x00000000
            if (nav.transit) cv.drawRoundRect(right - pw, py, right, py + ph, dp(7), dp(7), fill)
            titlePaint.textAlign = Paint.Align.RIGHT
            titlePaint.color = if (nav.transit) Color.WHITE else GREY
            cv.drawText(badge, if (nav.transit) right - dp(9) else right, baseline(titlePaint, py + ph / 2f), titlePaint)
            titlePaint.textAlign = Paint.Align.LEFT
            titlePaint.color = Color.WHITE
            right -= pw + dp(8)
        }

        if (!nav.transit && nav.distance != null) {
            // Auto: große Entfernung, darunter der Hinweis
            cv.drawText(ellipsize(nav.distance, navDistPaint, right - tx), tx, top + dp(26), navDistPaint)
            cv.drawText(ellipsize(nav.instruction, titlePaint, r.right - pad - tx), tx, top + dp(49), titlePaint)
        } else {
            // Bahn (oder Hinweis ohne Entfernung): Zug/Ziel, darunter nächster Halt
            cv.drawText(ellipsize(l.appLabel, smallPaint, right - tx), tx, top + dp(14), smallPaint)
            cv.drawText(ellipsize(nav.instruction, titlePaint, right - tx), tx, top + dp(34), titlePaint)
            val second = if (nav.transit) nav.detail else nav.summary.ifBlank { null }
            if (second != null) cv.drawText(ellipsize(second, bodyPaint, r.right - pad - tx), tx, top + dp(53), bodyPaint)
        }

        var y = top + tile
        // Zusammenfassung: Ankunft · Restzeit · Strecke (+ Verspätung rot)
        val parts = navLine(nav)
        if (parts.isNotEmpty()) {
            var x = x0
            val by = baseline(smallPaint, y + dp(13))
            for ((i, p) in parts.withIndex()) {
                val t = if (i == 0) p.first else " · ${p.first}"
                smallPaint.color = p.second
                val fitted = ellipsize(t, smallPaint, r.right - pad - x)
                cv.drawText(fitted, x, by, smallPaint)
                x += smallPaint.measureText(fitted)
            }
            smallPaint.color = GREY
            y += dp(22)
        }

        if (navHasBar(nav)) {
            val inset = if (nav.stops.isEmpty()) 0f else dp(6)
            drawRouteBar(cv, nav.fraction, nav.stops, nav.segments, nav.tracker, l.color, r.left + pad + inset, r.right - pad - inset, y + dp(12))
            y += dp(24)
        }
        if (l.actions.isNotEmpty()) drawActionButtons(cv, l, r, y, record)
    }

    /** Zeile unter dem Hinweis: Ankunft · Verspätung · Restzeit (Bahn) bzw. Restzeit · Strecke (Auto). */
    private fun navLine(nav: NavInfo): List<Pair<String, Int>> = when {
        nav.transit -> listOfNotNull(
            nav.eta?.let { "Ankunft $it" to GREY },
            nav.delay?.let { "$it Min." to RED },
            nav.remaining?.let { "noch $it" to GREY },
        )
        nav.distance != null -> listOfNotNull(
            nav.eta?.let { "Ankunft $it" to GREY }, nav.remaining?.let { it to GREY }, nav.routeDistance?.let { it to GREY },
        )
        else -> emptyList()
    }

    /** Route als Balken: Abschnitte (Farben der App), Halte als Punkte, Position als Symbol. */
    private fun drawRouteBar(
        cv: Canvas, fraction: Float, stops: List<NavInfo.Mark>, segments: List<NavInfo.Mark>, tracker: Drawable?,
        color: Int, left: Float, right: Float, cy: Float,
    ) {
        val w = right - left
        val bh = dp(6)
        val f = fraction.coerceIn(0f, 1f).takeIf { fraction >= 0f } ?: 0f
        val pos = left + w * f
        if (segments.isNotEmpty()) {
            var x = left
            for ((i, seg) in segments.withIndex()) {
                val end = if (i == segments.lastIndex) right else min(right, x + w * seg.at)
                val c = if (seg.color != 0) brightenColor(seg.color) else color
                fill.color = c
                fill.alpha = 0x55
                cv.drawRect(x, cy - bh / 2, end, cy + bh / 2, fill)
                if (pos > x) {
                    fill.color = c
                    cv.drawRect(x, cy - bh / 2, min(pos, end), cy + bh / 2, fill)
                }
                x = end
            }
        } else {
            fill.color = 0x40FFFFFF
            cv.drawRoundRect(left, cy - bh / 2, right, cy + bh / 2, bh / 2, bh / 2, fill)
            fill.color = color
            cv.drawRoundRect(left, cy - bh / 2, max(left + bh, pos), cy + bh / 2, bh / 2, bh / 2, fill)
        }
        // Halte
        for (s in stops) {
            val sx = left + w * s.at.coerceIn(0f, 1f)
            val passed = sx <= pos
            fill.color = if (passed) (if (s.color != 0) brightenColor(s.color) else color) else 0xFF3A3A3C.toInt()
            cv.drawCircle(sx, cy, dp(5.5f), fill)
            stroke.color = if (passed) Color.WHITE else GREY
            stroke.strokeWidth = dp(1.5f)
            cv.drawCircle(sx, cy, dp(5.5f), stroke)
        }
        // Eigene Position
        val tr = dp(10)
        if (tracker != null) {
            fill.color = 0xFF1C1C1E.toInt()
            cv.drawCircle(pos, cy, tr, fill)
            drawGlyph(cv, tracker, pos, cy, tr * 1.4f, Color.WHITE)
        } else {
            fill.color = Color.WHITE
            cv.drawCircle(pos, cy, dp(7), fill)
            fill.color = color
            cv.drawCircle(pos, cy, dp(4), fill)
        }
    }

    // ---------------------------------------------------------------- Lieferung & Fahrt

    private fun tripCompact(t: TripInfo) = t.compact ?: t.stageLabels.getOrNull(t.stage) ?: ""

    private fun tripHasBar(t: TripInfo) = t.fraction >= 0f || t.stops.isNotEmpty() || t.segments.isNotEmpty()

    private fun tripHeight(l: LiveInfo): Float {
        val t = l.trip ?: return 0f
        var h = dp(16) + dp(58) + dp(16)
        if (tripHasBar(t)) h += dp(24) else if (t.stage >= 0) h += dp(44)
        if (l.actions.isNotEmpty()) h += dp(48)
        return h
    }

    private fun drawTripExpanded(cv: Canvas, l: LiveInfo, t: TripInfo, r: RectF, record: Boolean) {
        val pad = dp(16)
        val tile = dp(58)
        val x0 = r.left + pad
        val top = r.top + pad
        if (l.appIcon != null) drawIconDrawable(cv, l.appIcon, x0, top, tile, round = false)
        else {
            fill.color = l.color
            cv.drawRoundRect(x0, top, x0 + tile, top + tile, tile * 0.26f, tile * 0.26f, fill)
            drawGlyph(cv, glyphOf(if (t.ride) R.drawable.ic_car else R.drawable.ic_bag), x0 + tile / 2, top + tile / 2, tile * 0.55f, Color.WHITE)
        }
        val tx = x0 + tile + dp(14)
        var right = r.right - pad
        // Rechts: Restzeit groß, darunter die Ankunft
        val big = t.compact
        if (big != null) {
            tripBigPaint.color = l.color
            tripBigPaint.textAlign = Paint.Align.RIGHT
            cv.drawText(big, right, top + dp(25), tripBigPaint)
            tripBigPaint.textAlign = Paint.Align.LEFT
            var bw = tripBigPaint.measureText(big)
            if (t.minutes != null && t.eta != null) {
                val at = "an ${t.eta}"
                smallPaint.textAlign = Paint.Align.RIGHT
                cv.drawText(at, right, top + dp(44), smallPaint)
                smallPaint.textAlign = Paint.Align.LEFT
                bw = max(bw, smallPaint.measureText(at))
            }
            right -= bw + dp(12)
        }
        cv.drawText(ellipsize(l.appLabel, smallPaint, right - tx), tx, top + dp(14), smallPaint)
        cv.drawText(ellipsize(t.status, titlePaint, right - tx), tx, top + dp(34), titlePaint)
        t.detail?.let { cv.drawText(ellipsize(it.replace('\n', ' '), bodyPaint, right - tx), tx, top + dp(53), bodyPaint) }

        var y = top + tile
        if (tripHasBar(t)) {
            val inset = if (t.stops.isEmpty()) 0f else dp(6)
            drawRouteBar(cv, t.fraction, t.stops, t.segments, t.tracker, l.color, r.left + pad + inset, r.right - pad - inset, y + dp(12))
            y += dp(24)
        } else if (t.stage >= 0) {
            drawStages(cv, t, l.color, r.left + pad, r.right - pad, y + dp(14))
            y += dp(44)
        }
        if (l.actions.isNotEmpty()) drawActionButtons(cv, l, r, y, record)
    }

    /** Vier Schritte (bestellt → zubereitet → unterwegs → da) als Punkte auf einer Linie. */
    private fun drawStages(cv: Canvas, t: TripInfo, color: Int, left: Float, right: Float, cy: Float) {
        val labels = t.stageLabels
        val n = labels.size
        val x0 = left + dp(8)
        val x1 = right - dp(8)
        val step = (x1 - x0) / (n - 1)
        val lh = dp(4)
        for (i in 0 until n - 1) {
            fill.color = if (i < t.stage) color else 0x40FFFFFF
            cv.drawRoundRect(x0 + step * i, cy - lh / 2, x0 + step * (i + 1), cy + lh / 2, lh / 2, lh / 2, fill)
        }
        for (i in 0 until n) {
            val x = x0 + step * i
            when {
                i == t.stage -> {
                    fill.color = color; cv.drawCircle(x, cy, dp(8), fill)
                    fill.color = Color.WHITE; cv.drawCircle(x, cy, dp(3), fill)
                }
                i < t.stage -> { fill.color = color; cv.drawCircle(x, cy, dp(5), fill) }
                else -> { fill.color = 0xFF3A3A3C.toInt(); cv.drawCircle(x, cy, dp(5), fill) }
            }
            stagePaint.color = if (i == t.stage) Color.WHITE else GREY
            stagePaint.textAlign = when (i) { 0 -> Paint.Align.LEFT; n - 1 -> Paint.Align.RIGHT; else -> Paint.Align.CENTER }
            val lx = when (i) { 0 -> x - dp(8); n - 1 -> x + dp(8); else -> x }
            cv.drawText(labels[i], lx, cy + dp(25), stagePaint)
        }
        stagePaint.textAlign = Paint.Align.LEFT
    }

    private fun brightenColor(c: Int): Int = NotifListener.brighten(c or 0xFF000000.toInt())

    // ---------------------------------------------------------------- Zeichen-Helfer

    private fun baseline(p: Paint, cy: Float) = cy - (p.descent() + p.ascent()) / 2f

    private fun ellipsize(s: String, p: TextPaint, w: Float): String =
        if (w <= 0) "" else TextUtils.ellipsize(s, p, w, TextUtils.TruncateAt.END).toString()

    private fun drawGlyph(cv: Canvas, d: Drawable, cx: Float, cy: Float, size: Float, color: Int) {
        val half = size / 2f
        d.setBounds((cx - half).toInt(), (cy - half).toInt(), (cx + half).toInt(), (cy + half).toInt())
        d.setTint(color)
        d.draw(cv)
    }

    private fun drawSmallIcon(cv: Canvas, l: LiveInfo, cx: Float, cy: Float, size: Float) {
        val d = l.smallIcon
        if (d != null) {
            drawGlyph(cv, d, cx, cy, size, l.color)
        } else if (l.kind == LiveKind.CHRONO) {
            drawGlyph(cv, icTimer, cx, cy, size, l.color)
        } else {
            drawIconDrawable(cv, l.appIcon, cx - size / 2, cy - size / 2, size, round = false)
        }
    }

    private fun drawIconDrawable(cv: Canvas, d: Drawable?, x: Float, y: Float, size: Float, round: Boolean) {
        if (d == null) {
            fill.color = 0xFF2C2C2E.toInt()
            cv.drawCircle(x + size / 2, y + size / 2, size / 2, fill)
            return
        }
        if (round) {
            cv.save()
            clipPathTmp.reset()
            clipPathTmp.addCircle(x + size / 2, y + size / 2, size / 2, Path.Direction.CW)
            cv.clipPath(clipPathTmp)
        }
        d.setBounds(x.toInt(), y.toInt(), (x + size).toInt(), (y + size).toInt())
        d.draw(cv)
        if (round) cv.restore()
    }

    private val clipPathTmp = Path()

    private fun drawArt(cv: Canvas, m: MediaInfo, x: Float, y: Float, size: Float, radius: Float) {
        val b: Bitmap? = m.art
        if (b == null) {
            fill.color = 0xFF2C2C2E.toInt()
            cv.drawRoundRect(x, y, x + size, y + size, radius, radius, fill)
            val ai = m.appIcon
            if (ai != null) drawIconDrawable(cv, ai, x + size * 0.15f, y + size * 0.15f, size * 0.7f, round = false)
            else drawGlyph(cv, icMusic, x + size / 2, y + size / 2, size * 0.6f, m.accent)
            return
        }
        val shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val scale = max(size / b.width, size / b.height)
        shaderMatrix.reset()
        shaderMatrix.setScale(scale, scale)
        shaderMatrix.postTranslate(x + (size - b.width * scale) / 2f, y + (size - b.height * scale) / 2f)
        shader.setLocalMatrix(shaderMatrix)
        bmpPaint.shader = shader
        cv.drawRoundRect(x, y, x + size, y + size, radius, radius, bmpPaint)
        bmpPaint.shader = null
    }

    private fun drawEqualizer(cv: Canvas, cx: Float, cy: Float, w: Float, h: Float, color: Int, playing: Boolean) {
        val bars = 4
        val gap = w * 0.16f
        val bw = (w - gap * (bars - 1)) / bars
        val t = SystemClock.uptimeMillis() / 1000f
        fill.color = color
        for (i in 0 until bars) {
            val amp = if (playing) {
                val a = 0.5f + 0.5f * sin(t * SPEEDS[i] + PHASES[i])
                val b = 0.5f + 0.5f * sin(t * SPEEDS[3 - i] * 0.61f + PHASES[i] * 2f)
                0.25f + 0.75f * (0.65f * a + 0.35f * b)
            } else 0.22f
            val bh = max(bw, h * amp)
            val x = cx - w / 2f + i * (bw + gap)
            cv.drawRoundRect(x, cy - bh / 2f, x + bw, cy + bh / 2f, bw / 2f, bw / 2f, fill)
        }
    }

    private fun drawRing(cv: Canvas, cx: Float, cy: Float, radius: Float, l: LiveInfo) {
        stroke.strokeWidth = dp(3f)
        stroke.color = 0x40FFFFFF
        cv.drawCircle(cx, cy, radius, stroke)
        stroke.color = l.color
        tmp.set(cx - radius, cy - radius, cx + radius, cy + radius)
        if (l.indeterminate || l.progressMax <= 0) {
            val start = (SystemClock.uptimeMillis() % 1000L) * 0.36f
            cv.drawArc(tmp, start, 90f, false, stroke)
        } else {
            cv.drawArc(tmp, -90f, 360f * (l.progress.toFloat() / l.progressMax).coerceIn(0f, 1f), false, stroke)
        }
    }

    private fun drawBattery(cv: Canvas, left: Float, cy: Float, w: Float, h: Float, level: Int, color: Int) {
        val rr = h * 0.32f
        stroke.strokeWidth = dp(1.2f)
        stroke.color = 0x80FFFFFF.toInt()
        tmp.set(left, cy - h / 2, left + w, cy + h / 2)
        cv.drawRoundRect(tmp, rr, rr, stroke)
        fill.color = 0x80FFFFFF.toInt()
        cv.drawRoundRect(left + w + dp(1.2f), cy - h * 0.18f, left + w + dp(2.8f), cy + h * 0.18f, dp(1f), dp(1f), fill)
        val inset = dp(2f)
        fill.color = color
        val fw = (w - 2 * inset) * (level.coerceIn(0, 100) / 100f)
        cv.drawRoundRect(left + inset, cy - h / 2 + inset, left + inset + max(dp(2f), fw), cy + h / 2 - inset, rr * 0.6f, rr * 0.6f, fill)
    }

    private fun batteryColor(level: Int) = when {
        level <= 20 -> RED
        level <= 35 -> YELLOW
        else -> GREEN
    }

    private fun ringerLabel(mode: Int) = when (mode) {
        AudioManager.RINGER_MODE_SILENT -> "Lautlos"
        AudioManager.RINGER_MODE_VIBRATE -> "Vibrieren"
        else -> "Ton an"
    }

    private fun chronoText(l: LiveInfo): String {
        val now = System.currentTimeMillis()
        val ms = if (l.countDown) l.chronoBase - now else now - l.chronoBase
        val neg = ms < 0 && l.countDown
        val s = (if (l.countDown) abs(ms) + 999 else max(0L, ms)) / 1000
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        val core = if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
        return if (neg) "−$core" else core
    }

    private fun fmt(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    // ================================================================ Berührung

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var consumed = false
    private var downOutside = false
    private val longPress = Runnable {
        if (shape == Shape.COMPACT && content is Content.Stack) {
            consumed = true
            expandUser()
        } else if (shape == Shape.IDLE) {
            consumed = true
            openQuick()
        }
    }

    private fun canPullOpen() = (shape == Shape.COMPACT && content is Content.Stack) ||
        (shape == Shape.IDLE && prefs.showQuick)
    private fun canPushClose() = shape == Shape.EXPANDED

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

    /** Gummiband wie bei iOS: je weiter man zieht, desto zäher. */
    private fun rubber(x: Float): Float {
        val d = RUBBER_MAX_DP * density
        return (1f - 1f / (x * 0.55f / d + 1f)) * d
    }

    private var dragDist = 0f

    private fun beginDrag(mode: Drag) {
        drag = mode
        dragDist = 0f
        dragTicked = false
        handler.removeCallbacks(longPress)
        release()
        if (mode == Drag.OPEN) {
            val acts = activities()
            val target: Content = if (acts.isEmpty()) Content.Quick else Content.Stack(expandedItems(acts))
            dragTarget = target
            dragW0 = targetWidth(shape, content)
            dragH0 = idleH
            dragW1 = targetWidth(Shape.EXPANDED, target)
            dragH1 = targetHeight(Shape.EXPANDED, target)
            dragPreview = target
            previewAlpha = 0f
            sBub.target = 0f
            sBubL.target = 0f
        } else {
            val (s0, c0) = stateFor(expanded = false, withNotice = false)
            dragW0 = targetWidth(if (s0 == Shape.HIDDEN) Shape.IDLE else s0, c0)
            dragH0 = idleH
            dragW1 = sW.target
            dragH1 = sH.target
            handler.removeCallbacks(expandTimeout)
            handler.removeCallbacks(noticeTimeout)
        }
        startFrames()
        syncWindow(final = false)
    }

    /** dy = Fingerweg seit dem Aufsetzen (positiv = nach unten). */
    private fun updateDrag(dy: Float) {
        val span = dragH1 - dragH0
        val h = if (drag == Drag.OPEN) {
            val d = (dy - touchSlop).coerceAtLeast(0f)
            dragDist = d
            if (d <= span) dragH0 + d else dragH1 + rubber(d - span)
        } else {
            val d = (-dy - touchSlop)
            if (d >= 0f) (dragH1 - d).coerceAtLeast(dragH0) else dragH1 + rubber(-d)
        }
        val q = dragQ(h)
        dragProgress = q
        // Breite wächst zuerst (wie beim iPhone), Höhe folgt dem Finger.
        val wq = 1f - (1f - q) * (1f - q)
        val over = (h - dragH1).coerceAtLeast(0f)
        val w = lerp(dragW0, dragW1, wq) - over * 0.15f
        dragVelW = if (span > 1f) (dragW1 - dragW0) * 2f * (1f - q) / span else 0f
        sW.snap(w)
        sH.snap(h)
        sR.snap(min(lerp(idleH / 2f, min(dp(34), dragH1 / 2f), q), h / 2f))
        // Kleiner Klick, sobald Loslassen die Insel öffnen bzw. schließen würde.
        val armed = if (drag == Drag.OPEN) openArmed(q) else closeArmed(h)
        if (armed != dragTicked) {
            dragTicked = armed
            if (armed) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        startFrames()
        invalidate()
    }

    private fun endDrag(vy: Float, cancelled: Boolean) {
        val mode = drag
        drag = Drag.NONE
        val q = dragProgress
        dragProgress = 0f
        // Fingergeschwindigkeit an die Feder übergeben → nahtloser Übergang.
        val vh = vy.coerceIn(-dp(4000), dp(4000))
        if (mode == Drag.OPEN) {
            // Schneller Wisch reicht – aber nicht ein winziges Zucken.
            val open = !cancelled && ((openArmed(q) && vy > -dp(250)) || (vy > dp(300) && dragDist > dp(6)))
            if (open) {
                carryAlpha = previewAlpha
                if (dragTarget is Content.Quick) openQuick(haptic = !dragTicked) else expandUser(haptic = !dragTicked)
            } else {
                refresh()
            }
        } else {
            val close = !cancelled && ((closeArmed(sH.value) && vy < dp(250)) || vy < -dp(450))
            if (close) {
                collapse()
            } else {
                if (userExpanded || quickOpen) bumpExpandTimeout()
                if (notice != null) handler.postDelayed(noticeTimeout, NOTICE_MS)
                applyStateAgain()
            }
        }
        sH.velocity = vh
        sW.velocity = vh * dragVelW
        startFrames()
    }

    /**
     * Schließt Loslassen die Insel? Ab 20 % weniger Höhe – bei hohen Stapeln aber schon nach 48 dp,
     * damit man nicht ewig schieben muss.
     */
    /** Öffnet Loslassen die Insel? Ab 22 % – bei hohen Inhalten (Schnellzugriff) schon nach 24 dp. */
    private fun openArmed(q: Float): Boolean = q > OPEN_AT || dragDist > min((dragH1 - dragH0) * OPEN_AT, dp(24))

    private fun closeArmed(h: Float): Boolean {
        val need = min((dragH1 - dragH0) * (1f - CLOSE_AT), dp(48))
        return dragH1 - h > need
    }

    /** Nach abgebrochenem Hochschieben wieder ganz aufklappen (ohne Inhalt neu einzublenden). */
    private fun applyStateAgain() {
        for (sp in arrayOf(sW, sH, sR)) {
            sp.stiffness = 230f; sp.dampingRatio = 0.8f
        }
        sW.target = targetWidth(shape, content)
        sH.target = targetHeight(shape, content)
        sR.target = min(dp(34), sH.target / 2f)
        reopenFade = true
        syncWindow(final = false)
        startFrames()
        scheduleTick()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean = handleTouch(e)

    /** Berührung außerhalb der Insel (vom Touch-Fenster gemeldet). */
    fun handleOutside() {
        if (shape == Shape.EXPANDED && !dragging && !swiping) collapse()
    }

    /** Berührungen in Bildschirm-Koordinaten (kommen vom unsichtbaren Touch-Fenster). */
    fun handleTouch(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_OUTSIDE -> {
                handleOutside()
                return false
            }
            MotionEvent.ACTION_DOWN -> {
                velocity?.recycle()
                velocity = VelocityTracker.obtain().also { it.addMovement(e) }
                downX = e.x; downY = e.y; consumed = false
                downOutside = shape == Shape.EXPANDED && !onExpandedIsland(e.x, e.y)
                swipeCandidate = if (shape == Shape.EXPANDED && !downOutside && !swipeOut)
                    swipeHits.firstOrNull { it.first.contains(e.x, e.y) } else null
                if (downOutside) {
                    if (shape == Shape.EXPANDED) {
                        consumed = true
                        collapse()
                    }
                    return true
                }
                if (shape == Shape.COMPACT || shape == Shape.IDLE) {
                    sPress.target = 0.975f; startFrames()
                }
                handler.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> {
                velocity?.addMovement(e)
                val dx = e.x - downX
                val dy = e.y - downY
                if (abs(dx) > touchSlop || abs(dy) > touchSlop) handler.removeCallbacks(longPress)
                when {
                    consumed -> {}
                    swiping -> updateSwipe(dx)
                    dragging -> updateDrag(dy)
                    mediaSwiping -> updateMediaSwipe(dx)
                    // Musik (kompakt) zur Seite wischen → nächster / vorheriger Titel.
                    compactMedia() != null && abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.2f -> {
                        mediaSwiping = true
                        mediaSwipeArmed = false
                        handler.removeCallbacks(longPress)
                        release()
                        updateMediaSwipe(dx)
                    }
                    // Benachrichtigung nach links oder rechts wischen → löschen (folgt dem Finger).
                    swipeCandidate != null && abs(dx) > touchSlop && abs(dx) > abs(dy) -> {
                        beginSwipe(swipeCandidate!!)
                        updateSwipe(dx)
                    }
                    // Runterziehen auf der Insel öffnet sie (folgt dem Finger).
                    !downOutside && canPullOpen() && dy > touchSlop && dy > abs(dx) -> {
                        beginDrag(Drag.OPEN)
                        updateDrag(dy)
                    }
                    // Hochschieben schließt die aufgeklappte Insel (folgt dem Finger).
                    !downOutside && canPushClose() && -dy > touchSlop && -dy > abs(dx) -> {
                        beginDrag(Drag.CLOSE)
                        updateDrag(dy)
                    }
                    // Leere Insel zur Seite schnippen ("rauskicken") → Schnellzugriff.
                    shape == Shape.IDLE && abs(dx) > touchSlop * 1.5f && abs(dx) > abs(dy) -> {
                        consumed = true
                        release()
                        kick()
                    }
                    // Neben der Insel (oder bei Lade-/Ton-Anzeige) runterwischen: Benachrichtigungsleiste.
                    dy > dp(26) && shape != Shape.EXPANDED -> {
                        consumed = true
                        release()
                        host.openNotificationShade()
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                handler.removeCallbacks(longPress)
                release()
                val vt = velocity
                vt?.addMovement(e)
                vt?.computeCurrentVelocity(1000)
                val vy = vt?.yVelocity ?: 0f
                val vx = vt?.xVelocity ?: 0f
                vt?.recycle()
                velocity = null
                if (swiping) {
                    endSwipe(vx, cancelled = false)
                } else if (mediaSwiping) {
                    endMediaSwipe(vx, cancelled = false)
                } else if (dragging) {
                    endDrag(vy, cancelled = false)
                } else if (!consumed && !downOutside && abs(e.x - downX) < touchSlop * 2 && abs(e.y - downY) < touchSlop * 2) {
                    onTap(e.x, e.y)
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longPress)
                release()
                velocity?.recycle()
                velocity = null
                if (swiping) endSwipe(0f, cancelled = true)
                if (mediaSwiping) endMediaSwipe(0f, cancelled = true)
                if (dragging) endDrag(0f, cancelled = true)
            }
        }
        return true
    }

    /**
     * Kompakt gehört die ganze (kleine) Touch-Fläche zur Insel – auch der Streifen über ihr am
     * Bildschirmrand. Ausgeklappt zählt die Zielgröße, nicht die gerade noch wachsende Form.
     */
    private fun onExpandedIsland(x: Float, y: Float): Boolean {
        val w = max(sW.target, sW.value) / 2f + dp(2)
        val bottom = islandTop + max(sH.target, sH.value) + dp(2)
        return x >= anchorX - w && x <= anchorX + w && y <= bottom
    }

    // ---------------------------------------------------------------- Musik wischen

    private fun compactMedia(): MediaInfo? =
        if (shape == Shape.COMPACT) ((content as? Content.Stack)?.main as? Content.Media)?.m else null

    private fun updateMediaSwipe(dx: Float) {
        val d = if (dx > 0) dx - touchSlop else dx + touchSlop
        val lim = dp(MEDIA_SWIPE_DP)
        // Bis zur Schwelle 1:1, danach zäh.
        val v = if (abs(d) <= lim) d else (lim + rubber(abs(d) - lim) * 0.6f) * (if (d > 0) 1f else -1f)
        sMediaSwipe.snap(v)
        val armed = abs(d) > lim * 0.75f
        if (armed != mediaSwipeArmed) {
            mediaSwipeArmed = armed
            if (armed) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        startFrames()
        invalidate()
    }

    private fun endMediaSwipe(vx: Float, cancelled: Boolean) {
        mediaSwiping = false
        val d = sMediaSwipe.value
        val sameDir = (vx > 0) == (d > 0)
        val go = !cancelled && d != 0f &&
            (abs(d) > dp(MEDIA_SWIPE_DP) * 0.75f || (abs(vx) > dp(600) && sameDir && abs(d) > dp(10)))
        if (go) {
            val ctl = compactMedia()?.controller?.transportControls
            if (d < 0) { lastSkip = 1; ctl?.skipToNext() } else { lastSkip = -1; ctl?.skipToPrevious() }
            performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        }
        sMediaSwipe.target = 0f
        sMediaSwipe.velocity = if (go) 0f else vx.coerceIn(-dp(2000), dp(2000))
        startFrames()
    }

    // ---------------------------------------------------------------- Wischen zum Löschen

    private fun beginSwipe(hit: Pair<RectF, String>) {
        swiping = true
        swipeOut = false
        swipeArmed = false
        swipeKey = hit.second
        swipeW = hit.first.width().coerceAtLeast(1f)
        sSwipe.snap(0f)
        handler.removeCallbacks(longPress)
        // Solange man wischt, klappt nichts von selbst zu.
        handler.removeCallbacks(expandTimeout)
        handler.removeCallbacks(noticeTimeout)
        release()
        startFrames()
    }

    private fun updateSwipe(dx: Float) {
        val d = if (dx > 0) dx - touchSlop else dx + touchSlop
        sSwipe.snap(d)
        val armed = abs(d) > swipeW * SWIPE_AT
        if (armed != swipeArmed) {
            swipeArmed = armed
            if (armed) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        startFrames()
        invalidate()
    }

    private fun endSwipe(vx: Float, cancelled: Boolean) {
        swiping = false
        swipeCandidate = null
        val d = sSwipe.value
        val sameDir = (vx > 0) == (d > 0)
        val out = !cancelled && d != 0f &&
            (abs(d) > swipeW * SWIPE_AT || (abs(vx) > dp(700) && sameDir && abs(d) > dp(10)))
        if (out) {
            swipeOut = true
            val dir = if (d > 0) 1f else -1f
            sSwipe.target = dir * swipeW * 1.15f
            sSwipe.velocity = if (sameDir) vx else 0f
            performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        } else {
            sSwipe.target = 0f
            sSwipe.velocity = vx.coerceIn(-dp(3000), dp(3000))
            if (userExpanded || quickOpen) bumpExpandTimeout()
            if (notice != null) handler.postDelayed(noticeTimeout, NOTICE_MS)
        }
        startFrames()
    }

    /** Weggewischt: Benachrichtigung löschen (auch in der Leiste), der Rest rückt nach. */
    private fun commitSwipe() {
        val k = swipeKey
        swipeKey = null
        swipeOut = false
        sSwipe.snap(0f)
        if (k != null) dismissNotifications(listOf(k))
    }

    private fun dismissNotifications(keys: List<String>) {
        if (keys.isEmpty()) return
        val set = keys.toSet()
        notifs = notifs.filter { it.key !in set }
        if (notifs.isEmpty()) notifFocus = false
        if (notice?.key in set) {
            handler.removeCallbacks(noticeTimeout)
            notice = null
        }
        host.dismissNotifications(keys)
        if (userExpanded) bumpExpandTimeout()
        refresh()
    }

    /** Benachrichtigung antippen: App öffnen (und ggf. löschen, wie in der Leiste). */
    private fun openNotice(n: NoticeInfo) {
        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        n.local?.invoke()
        n.launch?.let { host.launch(it) }
        send(n.contentIntent)
        if (n.autoCancel) dismissNotifications(listOf(n.key))
        collapse()
    }

    private fun release() {
        if (sPress.target != 1f) {
            sPress.target = 1f; startFrames()
        }
    }

    /** Wegschnippen: Insel federt kurz in Wischrichtung und klappt dann den Schnellzugriff auf. */
    private fun kick() {
        sW.velocity += dp(900) // kurzer "Stups" in die Breite
        startFrames()
        openQuick()
    }

    private fun onTap(x: Float, y: Float) {
        when (shape) {
            Shape.IDLE -> openQuick()
            Shape.COMPACT -> when (content) {
                is Content.Stack -> expandUser()
                else -> {
                    transientContent = null
                    refresh()
                }
            }
            Shape.EXPANDED -> tapExpanded(x, y)
            else -> {}
        }
    }

    private fun tapExpanded(x: Float, y: Float) {
        when {
            hitClearAll.contains(x, y) -> {
                performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                dismissNotifications(notifs.map { it.key })
                return
            }
            hitMore.contains(x, y) -> {
                collapse(); host.openNotificationShade(); return
            }
            hitNote.contains(x, y) -> {
                performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                collapse(); host.openNotes(); return
            }
            hitRec.contains(x, y) -> {
                performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                collapse(); host.startRecording(); return
            }
            hitTorch.contains(x, y) -> {
                performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                host.toggleTorch()
                bumpExpandTimeout()
                invalidate()
                return
            }
            hitAlarm.contains(x, y) -> {
                performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                collapse(); host.openAlarms(); return
            }
            hitLastRec.contains(x, y) -> {
                val u = prefs.lastRecordingUri
                collapse()
                if (u != null) host.launch(RecorderService.listenIntent(android.net.Uri.parse(u)))
                return
            }
        }
        timerHits.firstOrNull { it.first.contains(x, y) }?.let { (_, m) ->
            performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            collapse()
            host.startTimer(m)
            return
        }
        replyHits.firstOrNull { it.first.contains(x, y) }?.let { (_, n) ->
            performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            collapse()
            host.reply(n)
            return
        }
        readHits.firstOrNull { it.first.contains(x, y) }?.let { (_, n) ->
            performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            send(n.markRead)
            dismissNotifications(listOf(n.key))
            return
        }
        for ((rect, action) in actionHits) {
            if (rect.contains(x, y)) {
                performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                action.local?.invoke()
                send(action.intent)
                collapse()
                return
            }
        }
        notifHits.firstOrNull { it.first.contains(x, y) }?.let { openNotice(it.second); return }
        // Welcher Abschnitt des Stapels wurde getroffen?
        val main = (content as? Content.Stack)?.main
        val hit = sectionHits.firstOrNull { it.first.contains(x, y) }?.second ?: main ?: content
        val isRow = main != null && hit !== main
        when (val c = hit) {
            is Content.Notices -> {
                // Zeile antippen → alle Benachrichtigungen groß zeigen.
                performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                notifFocus = true
                bumpExpandTimeout()
                refresh()
            }
            is Content.Media -> {
                val ctl = c.m.controller?.transportControls
                bumpExpandTimeout()
                when {
                    isRow && hitRowPlay.contains(x, y) -> {
                        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                        if (c.m.playing) ctl?.pause() else ctl?.play()
                    }
                    isRow -> {
                        send(c.m.controller?.sessionActivity)
                        collapse()
                    }
                    hitPlay.contains(x, y) -> {
                        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                        if (c.m.playing) ctl?.pause() else ctl?.play()
                    }
                    hitPrev.contains(x, y) -> {
                        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                        ctl?.skipToPrevious()
                    }
                    hitNext.contains(x, y) -> {
                        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                        ctl?.skipToNext()
                    }
                    hitProgress.contains(x, y) && c.m.duration > 0 -> {
                        val f = ((x - hitProgress.left) / hitProgress.width()).coerceIn(0f, 1f)
                        ctl?.seekTo((c.m.duration * f).toLong())
                    }
                    hitHeader.contains(x, y) -> {
                        send(c.m.controller?.sessionActivity)
                        collapse()
                    }
                }
            }
            is Content.Notice -> openNotice(c.n)
            is Content.Live -> {
                send(c.l.contentIntent)
                collapse()
            }
            else -> collapse()
        }
    }

    private fun send(pi: PendingIntent?) {
        pi ?: return
        try {
            val opts = ActivityOptions.makeBasic()
            if (Build.VERSION.SDK_INT >= 36) {
                opts.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS)
            } else if (Build.VERSION.SDK_INT >= 34) {
                @Suppress("DEPRECATION")
                opts.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
            }
            pi.send(context, 0, null, null, null, null, opts.toBundle())
        } catch (e: Exception) {
            Log.w("Insel", "PendingIntent fehlgeschlagen", e)
        }
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacksAndMessages(null)
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        framesRunning = false
        tickScheduled = false
        super.onDetachedFromWindow()
    }

    companion object {
        const val GREY = 0x99EBEBF5.toInt()
        const val GREEN = 0xFF30D158.toInt()
        const val RED = 0xFFFF453A.toInt()
        const val YELLOW = 0xFFFFD60A.toInt()
        const val ORANGE = 0xFFFF9F0A.toInt()

        private const val NOTICE_MS = 5000L
        private const val MAX_STACK = 3
        private const val RUBBER_MAX_DP = 70f
        /** Ab diesem Anteil öffnet Loslassen die Insel. */
        private const val OPEN_AT = 0.22f
        /** Unter diesem Anteil schließt Loslassen die Insel. */
        private const val CLOSE_AT = 0.8f
        private const val ROW_DP = 62f
        /** Ab diesem Anteil der Breite löscht Loslassen die Benachrichtigung. */
        private const val SWIPE_AT = 0.33f
        private const val MAX_NOTICE_ROWS = 3
        private const val NOTICE_HEADER_DP = 34f
        private const val MORE_DP = 34f
        private const val FOOTER_DP = 52f
        private const val TILE_DP = 74f
        private const val WAVE_DP = 40f
        private const val SAMSUNG_NOTES = "com.samsung.android.app.notes"
        private const val BUBBLE_GAP_DP = 7f
        private const val TRANSIENT_MS = 2800L
        private const val VOLUME_MS = 1600L
        private const val UNLOCK_MS = 1300L
        private const val UNLOCK_ANIM_MS = 700L
        private const val TOAST_MS = 1800L
        private const val VOLUME_SLOT_DP = 70f
        private const val MEDIA_SWIPE_DP = 44f
        private const val SMALL_TILE_DP = 56f
        private const val CHIP_DP = 40f
        private const val REPLY_ROW_DP = 46f
        private val TIMER_MINUTES = intArrayOf(5, 10, 15)
        private const val EXPANDED_MS = 8000L
        private const val FADE_OUT_MS = 110f
        private const val FADE_IN_DELAY = 90L
        private const val FADE_IN_MS = 220f

        private val SPEEDS = floatArrayOf(7.3f, 9.1f, 6.1f, 10.7f)
        private val PHASES = floatArrayOf(0f, 1.7f, 0.9f, 2.6f)
    }
}
