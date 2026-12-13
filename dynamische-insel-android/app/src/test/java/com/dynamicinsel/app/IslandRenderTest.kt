package com.dynamicinsel.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import org.robolectric.RuntimeEnvironment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import java.io.File
import java.io.FileOutputStream
import java.time.Duration

/**
 * Rendert die Insel in allen Zuständen in PNG-Dateien (Ordner "screenshots"),
 * damit man das Aussehen ohne Handy prüfen kann. Zusätzlich Einzelbilder für eine Animation.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-420dpi")
class IslandRenderTest {

    private val app: Application = RuntimeEnvironment.getApplication()
    private val outDir = File(System.getProperty("shots.dir") ?: "screenshots").apply { mkdirs() }
    private val density get() = app.resources.displayMetrics.density
    private val screenW = 1080
    private val sceneH = 1040
    private val holeCy = 56f
    private val holeR = 19f

    private class FakeHost : IslandView.Host {
        var h = 2
        var touchArea: Rect? = null
        var shadeOpened = 0
        var notes = 0
        var recordings = 0
        var launched = 0
        val dismissed = ArrayList<String>()
        override fun requestDisplayHeight(height: Int) { h = height }
        override fun requestTouchArea(area: Rect?) { touchArea = area?.let { Rect(it) } }
        override fun openNotificationShade() { shadeOpened++ }
        override fun onStatusBarVisibility(visible: Boolean) {}
        override fun openNotes() { notes++ }
        override fun startRecording() { recordings++ }
        override fun launch(intent: android.content.Intent) { launched++ }
        override fun dismissNotifications(keys: List<String>) { dismissed += keys }
        var torch = false
        var torchToggles = 0
        val timers = ArrayList<Int>()
        val replied = ArrayList<String>()
        override fun toggleTorch() { torch = !torch; torchToggles++ }
        override fun torchOn() = torch
        override fun startTimer(minutes: Int) { timers += minutes }
        override fun reply(n: NoticeInfo) { replied += n.key }
        override fun nextAlarm(): Long = java.util.Calendar.getInstance().apply {
            add(java.util.Calendar.DAY_OF_YEAR, 1); set(java.util.Calendar.HOUR_OF_DAY, 7); set(java.util.Calendar.MINUTE, 0)
        }.timeInMillis
    }

    private lateinit var host: FakeHost
    private lateinit var view: IslandView
    private var idleH = 0f
    private var top = 0f

    private fun setup() {
        host = FakeHost()
        view = IslandView(app, host)
        idleH = 32 * density
        top = holeCy - idleH / 2f
        view.setGeometry(screenW, screenW / 2f, top, Prefs.DEFAULT_WIDTH * density, idleH)
    }

    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    // ------------------------------------------------------------ Szene zeichnen

    private fun scene(scale: Float = 1f): Bitmap {
        val bmp = Bitmap.createBitmap((screenW * scale).toInt(), (sceneH * scale).toInt(), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(scale, scale)
        // Hintergrundbild
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, screenW.toFloat(), sceneH.toFloat(),
            intArrayOf(0xFF3A2D8F.toInt(), 0xFF7B3FA0.toInt(), 0xFFE0745A.toInt()), null, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, screenW.toFloat(), sceneH.toFloat(), p)
        p.shader = RadialGradient(820f, 420f, 420f, 0x55FFD3A0, 0x00FFD3A0, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, screenW.toFloat(), sceneH.toFloat(), p)
        p.shader = null
        // Statusleiste (vereinfacht)
        p.color = Color.WHITE
        p.textSize = 40f
        p.typeface = Typeface.create(Typeface.DEFAULT, 600, false)
        c.drawText("12:45", 62f, holeCy + 14f, p)
        p.textSize = 34f
        p.typeface = Typeface.DEFAULT
        c.drawText("87%", screenW - 190f, holeCy + 12f, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 3f
        c.drawRoundRect(screenW - 112f, holeCy - 14f, screenW - 64f, holeCy + 14f, 8f, 8f, p)
        p.style = Paint.Style.FILL
        c.drawRoundRect(screenW - 107f, holeCy - 9f, screenW - 74f, holeCy + 9f, 4f, 4f, p)
        // Kameraloch
        p.color = 0xFF050505.toInt()
        c.drawCircle(screenW / 2f, holeCy, holeR, p)
        p.color = 0xFF1A1A2A.toInt()
        c.drawCircle(screenW / 2f, holeCy, holeR * 0.55f, p)
        // Zeichen-Fenster: bildschirmbreit, oben links
        view.measure(
            View.MeasureSpec.makeMeasureSpec(screenW, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(host.h, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, screenW, host.h)
        view.draw(c)
        return bmp
    }

    private fun shot(name: String) {
        val bmp = scene()
        FileOutputStream(File(outDir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    // ------------------------------------------------------------ Eingaben

    private var downTime = 0L

    private fun touch(action: Int, x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) downTime = now
        val ev = MotionEvent.obtain(downTime, now, action, x, y, 0)
        view.dispatchTouchEvent(ev)
        ev.recycle()
    }

    private val cx get() = screenW / 2f
    private val slop get() = ViewConfiguration.get(app).scaledTouchSlop

    private fun tapIsland() {
        scene(0.25f) // damit die Trefferflächen gesetzt sind
        val x = cx
        val y = top + idleH / 2f
        touch(MotionEvent.ACTION_DOWN, x, y)
        idle(60)
        touch(MotionEvent.ACTION_UP, x, y)
    }

    private var lastY = 0f

    /** Finger aufsetzen und schrittweise ziehen (ohne loszulassen). dist > 0 = nach unten. */
    private fun pullDown(dist: Float, steps: Int = 6, x: Float = cx, fromY: Float = top + idleH / 2f,
                         perStep: () -> Unit = { idle(16) }) {
        scene(0.25f)
        touch(MotionEvent.ACTION_DOWN, x, fromY)
        for (i in 1..steps) {
            perStep()
            lastY = fromY + dist * i / steps
            touch(MotionEvent.ACTION_MOVE, x, lastY)
        }
    }

    private fun lift(x: Float = cx) {
        touch(MotionEvent.ACTION_UP, x, lastY)
    }

    /** Aufgeklappte Insel nach oben schieben und loslassen. */
    private fun swipeUp() {
        pullDown(-200f, steps = 8, fromY = top + 220f)
        lift()
    }

    // ------------------------------------------------------------ Beispieldaten

    private fun art(): Bitmap {
        val b = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 256f, 256f, 0xFFFF6B35.toInt(), 0xFFE8175D.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, 256f, 256f, p)
        p.shader = null
        p.color = 0x66FFFFFF
        c.drawCircle(170f, 90f, 60f, p)
        p.color = 0x33000000
        c.drawCircle(80f, 190f, 90f, p)
        return b
    }

    private fun appIcon(color: Int): Drawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
    }

    private fun person(letter: String, color: Int): Drawable {
        val b = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = color
        c.drawCircle(64f, 64f, 64f, p)
        p.color = Color.WHITE
        p.textSize = 64f
        p.textAlign = Paint.Align.CENTER
        p.typeface = Typeface.create(Typeface.DEFAULT, 600, false)
        c.drawText(letter, 64f, 86f, p)
        return BitmapDrawable(app.resources, b)
    }

    private fun media(playing: Boolean = true) = MediaInfo(
        pkg = "demo.music", appLabel = "Musik", appIcon = appIcon(0xFFFA2D48.toInt()),
        title = "Sommerregen", artist = "Die Wolkenband", art = art(),
        accent = NotifListener.accentOf(art()), playing = playing,
        position = 83_000, positionTime = SystemClock.elapsedRealtime(), speed = 1f,
        duration = 214_000, canSeek = true, controller = null,
    )

    private fun live(kind: LiveKind, key: String, title: String, text: String, color: Int, chrono: Boolean,
                     base: Long = 0, countDown: Boolean = false, progress: Int = 0, max: Int = 0,
                     actions: List<ActionInfo> = emptyList(), big: Drawable? = null, prio: Int) = LiveInfo(
        key = key, pkg = "demo", kind = kind, appLabel = if (kind == LiveKind.PROGRESS) "Dateien" else "Uhr",
        appIcon = appIcon(0xFF0A84FF.toInt()), smallIcon = app.getDrawable(if (kind == LiveKind.PROGRESS) R.drawable.ic_next else R.drawable.ic_timer),
        bigIcon = big, title = title, text = text, shortText = null, color = color, chrono = chrono,
        chronoBase = base, countDown = countDown, progress = progress, progressMax = max, indeterminate = false,
        actions = actions, contentIntent = null, priority = prio,
    )

    private fun timer() = live(
        LiveKind.CHRONO, "timer", "Pizza", "Timer · 12 Minuten", NotifListener.ORANGE, true,
        base = System.currentTimeMillis() + 9 * 60_000 + 27_000, countDown = true,
        actions = listOf(ActionInfo("Pause", ActionInfo.NEUTRAL, null), ActionInfo("Abbrechen", ActionInfo.NEUTRAL, null)),
        prio = 80,
    )

    private fun incomingCall() = live(
        LiveKind.CALL_INCOMING, "call", "Mama", "Mobil", NotifListener.GREEN, false,
        actions = listOf(ActionInfo("Ablehnen", ActionInfo.NEGATIVE, null), ActionInfo("Annehmen", ActionInfo.POSITIVE, null)),
        big = person("M", 0xFF5E5CE6.toInt()), prio = 100,
    )

    private fun download(pct: Int = 64) = live(LiveKind.PROGRESS, "dl", "Urlaubsfotos.zip", "Wird heruntergeladen …",
        NotifListener.BLUE, false, progress = pct, max = 100, prio = 50)

    /** Wie NotifListener.readNav(): Google-Maps-Navigation mit Abbiegepfeil und Routenfortschritt. */
    private fun mapsNav(dist: String = "300 m", fraction: Float = 0.38f): LiveInfo {
        val arrow = app.getDrawable(R.drawable.ic_turn)!!.mutate().apply { setTint(Color.WHITE) }
        val nav = NavParser.parse("com.google.android.apps.maps", dist, "Rechts abbiegen auf Leopoldstraße",
            listOf("12 Min. · 3,4 km · Ankunft 14:32")).copy(
            arrow = arrow, fraction = fraction,
            segments = listOf(NavInfo.Mark(0.55f, 0xFF34C759.toInt()), NavInfo.Mark(0.2f, 0xFFFF9F0A.toInt()), NavInfo.Mark(0.25f, 0xFF34C759.toInt())),
        )
        return LiveInfo(
            key = "maps", pkg = "com.google.android.apps.maps", kind = LiveKind.NAVIGATION, appLabel = "Maps",
            appIcon = appIcon(0xFF34A853.toInt()), smallIcon = null, bigIcon = arrow, title = dist,
            text = nav.instruction, shortText = dist, color = NotifListener.BLUE, chrono = false, chronoBase = 0,
            countDown = false, progress = 0, progressMax = 0, indeterminate = false,
            actions = listOf(ActionInfo("Beenden", ActionInfo.NEGATIVE, null)), contentIntent = null, priority = 75, nav = nav,
        )
    }

    private fun liveShown(): LiveInfo {
        val c = view.content
        return ((if (c is Content.Stack) c.items.first() else c) as Content.Live).l
    }

    /** DB-Navigator-artige Reisebegleitung: Zug, nächster Halt, Gleis, Verspätung, Halte auf der Strecke. */
    private fun trainNav(): LiveInfo {
        val nav = NavParser.parse("de.hafas.android.db", "ICE 597 nach München Hbf",
            "Nächster Halt: Augsburg Hbf 14:32, Gleis 3 (+5)", listOf("noch 38 Min.")).copy(
            fraction = 0.56f, stops = listOf(0f, 0.22f, 0.48f, 0.7f, 1f).map { NavInfo.Mark(it, 0) },
        )
        return LiveInfo(
            key = "db", pkg = "de.hafas.android.db", kind = LiveKind.NAVIGATION, appLabel = "DB Navigator",
            appIcon = appIcon(0xFFEC0016.toInt()), smallIcon = null, bigIcon = null, title = nav.instruction,
            text = nav.detail.orEmpty(), shortText = null, color = NotifListener.brighten(0xFFEC0016.toInt()), chrono = false,
            chronoBase = 0, countDown = false, progress = 0, progressMax = 0, indeterminate = false,
            actions = emptyList(), contentIntent = null, priority = 75, nav = nav,
        )
    }

    /** Wie RecorderService.publish(): laufende Sprachaufnahme als Live-Aktivität. */
    private fun recording(paused: Boolean = false) = LiveInfo(
        key = RecorderService.KEY, pkg = app.packageName, kind = LiveKind.RECORDING, appLabel = "Sprachaufnahme",
        appIcon = null, smallIcon = app.getDrawable(R.drawable.ic_mic), bigIcon = null,
        title = if (paused) "Aufnahme pausiert" else "Idee wird aufgenommen", text = "Speichert in „Recordings/Ideen“",
        shortText = if (paused) "0:47" else null, color = NotifListener.RED, chrono = !paused,
        chronoBase = System.currentTimeMillis() - 47_000, countDown = false, progress = 0, progressMax = 0,
        indeterminate = false,
        actions = listOf(ActionInfo(if (paused) "Weiter" else "Pause", ActionInfo.NEUTRAL, null),
            ActionInfo("Fertig", ActionInfo.NEGATIVE, null)),
        contentIntent = null, priority = LivePolicy.priority(LiveKind.RECORDING, true),
    )

    /** Pegel wie beim Sprechen: Silben mit kurzen Pausen. */
    private fun speak(n: Int = 64) {
        IslandHub.clearLevels()
        for (i in 0 until n) {
            val syllable = kotlin.math.abs(kotlin.math.sin(i * 0.55)).toFloat()
            val pause = if (i % 17 in 13..16) 0.08f else 1f
            IslandHub.pushLevel((0.12f + 0.8f * syllable * pause * (0.7f + 0.3f * ((i * 7919) % 10) / 10f)))
        }
    }

    /** Punkt in einer Kachel des Schnellzugriffs (0 = Notiz, 1 = Idee aufnehmen). */
    private fun quickTile(i: Int): Pair<Float, Float> {
        scene(0.25f)
        val b = view.islandBounds
        val pad = 14 * density
        val tw = (b.width() - 2 * pad - 10 * density) / 2f
        val x = b.left + pad + tw / 2f + i * (tw + 10 * density)
        val y = b.top + pad + 37 * density
        return x to y
    }

    private fun tapAt(x: Float, y: Float) {
        touch(MotionEvent.ACTION_DOWN, x, y)
        idle(60)
        touch(MotionEvent.ACTION_UP, x, y)
    }

    /** Benachrichtigung aus der Leiste (für den Stapel). */
    private fun msg(key: String, app: String, title: String, text: String, agoMin: Int, color: Int,
                    person: String? = null, sensitive: Boolean = false, reply: Boolean = false) = NoticeInfo(
        key = key, pkg = "demo.$key", appLabel = app,
        icon = if (person != null) person(person, color) else appIcon(color), iconIsPerson = person != null,
        title = title, text = text, contentIntent = null, autoCancel = true,
        postTime = System.currentTimeMillis() - agoMin * 60_000L, sensitive = sensitive, appIcon = appIcon(color),
        reply = if (!reply) null else ReplyInfo(
            android.app.PendingIntent.getBroadcast(this@IslandRenderTest.app, 0, android.content.Intent("test.reply"), android.app.PendingIntent.FLAG_MUTABLE),
            arrayOf(android.app.RemoteInput.Builder("r").setLabel("Antworten").build()), "Antworten",
        ),
        markRead = if (!reply) null else android.app.PendingIntent.getBroadcast(this@IslandRenderTest.app, 1, android.content.Intent("test.read"), android.app.PendingIntent.FLAG_IMMUTABLE),
    )

    /** Wie NotifListener: Uber-Eats-artige Lieferung, gerade unterwegs. */
    private fun delivery(): LiveInfo {
        val trip = TripParser.parse("com.ubercab.eats", "Dein Essen ist unterwegs", "Fahrer Max · E-Bike", listOf("8 Min. · Ankunft 19:48"))!!
        return LiveInfo(
            key = "eats", pkg = "com.ubercab.eats", kind = LiveKind.TRIP, appLabel = "Uber Eats",
            appIcon = appIcon(0xFF06C167.toInt()), smallIcon = null, bigIcon = null, title = trip.status,
            text = trip.detail.orEmpty(), shortText = null, color = NotifListener.brighten(0xFF06C167.toInt()), chrono = false,
            chronoBase = 0, countDown = false, progress = 0, progressMax = 0, indeterminate = false,
            actions = emptyList(), contentIntent = null, priority = 72, trip = trip,
        )
    }

    private fun inbox() = listOf(
        msg("n1", "Messenger", "Lena", "Bist du heute Abend dabei? Wir treffen uns um 19 Uhr beim Italiener am Markt.", 0, 0xFF34C759.toInt(), person = "L"),
        msg("n2", "Paketdienst", "Paket kommt heute", "Zustellung zwischen 14 und 16 Uhr", 6, 0xFFFF9F0A.toInt()),
        msg("n3", "Mail", "Jonas Berger", "Unterlagen für Montag", 42, 0xFF0A84FF.toInt(), person = "J"),
        msg("n4", "Kalender", "Zahnarzt morgen", "9:30 Uhr · Praxis am Park", 130, 0xFFFF453A.toInt()),
        msg("n5", "Bank", "Gutschrift erhalten", "Auf deinem Konto ist Geld eingegangen.", 60 * 26, 0xFF5E5CE6.toInt()),
        msg("n6", "Wetter", "Regen ab 17 Uhr", "Schirm nicht vergessen", 60 * 30, 0xFF64D2FF.toInt()),
    )

    /** Seitlich über eine Benachrichtigung wischen (dist < 0 = nach links). */
    private fun swipeSideways(y: Float, dist: Float, steps: Int = 8, lift: Boolean = true, perStep: () -> Unit = { idle(16) }) {
        scene(0.25f)
        val x0 = cx
        touch(MotionEvent.ACTION_DOWN, x0, y)
        var x = x0
        for (i in 1..steps) {
            perStep()
            x = x0 + dist * i / steps
            touch(MotionEvent.ACTION_MOVE, x, y + 2f)
        }
        if (lift) touch(MotionEvent.ACTION_UP, x, y + 2f)
    }

    private fun rectOf(key: String): android.graphics.RectF {
        scene(0.25f)
        return view.notificationRects.first { it.second == key }.first
    }

    private fun notice() = NoticeInfo(
        key = "n1", pkg = "demo.chat", appLabel = "Messenger", icon = person("L", 0xFF34C759.toInt()), iconIsPerson = true,
        title = "Lena", text = "Bist du heute Abend dabei? Wir treffen uns um 19 Uhr beim Italiener am Markt.",
        contentIntent = null, autoCancel = true,
    )

    // ------------------------------------------------------------ Tests

    @Test
    fun allStates() {
        setup()
        idle(1500); shot("01-ruhe")

        view.onMediaChanged(media()); idle(1500); shot("02-musik")
        tapIsland(); idle(1500); shot("03-musik-ausgeklappt")
        assertEquals(IslandView.Shape.EXPANDED, view.shape)
        swipeUp(); idle(1500)
        assertEquals(IslandView.Shape.COMPACT, view.shape)

        view.onNotice(notice()); idle(1200); shot("04-nachricht")
        idle(6000)
        assertEquals(IslandView.Shape.COMPACT, view.shape)

        // Musik läuft weiter, Timer kommt dazu → gestapelt (Timer vorne, Musik als Blase).
        view.onLivesChanged(listOf(timer())); idle(1500); shot("05-gestapelt")
        val stack = view.content as Content.Stack
        assertEquals(2, stack.items.size)
        assertTrue(stack.main is Content.Live)
        // Runterziehen: Insel folgt dem Finger …
        pullDown(170f); idle(400); shot("06-runterziehen")
        assertEquals(IslandView.Shape.COMPACT, view.shape)
        // … und klappt beim Loslassen auf, mit beiden Aktivitäten untereinander.
        lift(); idle(1500); shot("07-gestapelt-ausgeklappt")
        assertEquals(IslandView.Shape.EXPANDED, view.shape)
        assertEquals(2, (view.content as Content.Stack).items.size)
        assertEquals(0, host.shadeOpened)
        swipeUp(); idle(1500)
        assertEquals(IslandView.Shape.COMPACT, view.shape)

        // Nur ein kurzes Stück ziehen → springt zurück.
        pullDown(50f, steps = 3); lift(); idle(1500)
        assertEquals(IslandView.Shape.COMPACT, view.shape)
        view.onMediaChanged(null)
        idle(1500); shot("08-timer")
        tapIsland(); idle(1500); shot("09-timer-ausgeklappt")
        swipeUp(); idle(1500)

        view.onMediaChanged(media())
        view.onLivesChanged(listOf(incomingCall())); idle(1500); shot("10-anruf")
        tapIsland(); idle(1500); shot("11-anruf-ausgeklappt")
        swipeUp(); idle(1500)

        view.onLivesChanged(listOf(download()))
        view.onMediaChanged(null)
        idle(1500); shot("12-download")

        view.onLivesChanged(emptyList())
        view.onTransient(Content.Charging(87)); idle(1200); shot("13-laden")
        idle(4000)
        view.onTransient(Content.Ringer(AudioManager.RINGER_MODE_SILENT)); idle(1200); shot("14-lautlos")
        idle(4000)
        assertEquals(IslandView.Shape.IDLE, view.shape)
        // Leere Insel bleibt greifbar (Schnellzugriff), aber nur ein kleiner Bereich um die Kamera.
        val area = host.touchArea!!
        assertTrue(area.width() < 140 * density)
        assertTrue(area.bottom < top + idleH + 30 * density)

        // Schnellzugriff aufziehen.
        pullDown(110f, steps = 4) { idle(30) }; idle(300); shot("16-schnellzugriff-ziehen")
        lift(); idle(1500); shot("17-schnellzugriff")
        assertEquals(IslandView.Shape.EXPANDED, view.shape)
        assertEquals(Content.Quick, view.content)
        swipeUp(); idle(1500)
        assertEquals(IslandView.Shape.IDLE, view.shape)

        // Sprachaufnahme läuft: kompakt mit Pegel, aufgeklappt mit großer Wellenform.
        speak()
        view.onLivesChanged(listOf(recording())); idle(1500); shot("18-aufnahme")
        tapIsland(); idle(1500); speak(); scene(0.25f); shot("19-aufnahme-ausgeklappt")
        assertEquals(IslandView.Shape.EXPANDED, view.shape)
        swipeUp(); idle(1500)

        // iPhone 18: bis zu drei Aktivitäten gleichzeitig (Blasen links und rechts).
        view.onMediaChanged(media())
        view.onLivesChanged(listOf(recording(), download())); idle(1500); shot("20-drei-aktivitaeten")
        val three = view.content as Content.Stack
        assertEquals(3, three.items.size)
        assertTrue(host.touchArea!!.left < cx - 150 * density)
        tapIsland(); idle(1500); shot("21-drei-ausgeklappt")
        assertEquals(3, (view.content as Content.Stack).items.size)
        swipeUp(); idle(1500)
        view.onLivesChanged(emptyList()); view.onMediaChanged(null); idle(1500)
        IslandHub.clearLevels()
    }

    @Test
    fun navigationShowsTheRoute() {
        setup()
        idle(1500)
        // Auto-Navigation: kompakt Pfeil + Entfernung, aufgeklappt Hinweis, Ankunft und Route.
        view.onLivesChanged(listOf(mapsNav())); idle(1500); shot("29-navigation")
        assertEquals(LiveKind.NAVIGATION, liveShown().kind)
        tapIsland(); idle(1500); shot("30-navigation-ausgeklappt")
        assertEquals(IslandView.Shape.EXPANDED, view.shape)
        // Neuer Abstand kommt rein, während sie offen ist → bleibt offen, zeigt den neuen Wert.
        view.onLivesChanged(listOf(mapsNav("150 m", 0.4f))); idle(600)
        assertEquals("150 m", liveShown().nav!!.distance)
        swipeUp(); idle(1500)
        assertEquals(IslandView.Shape.COMPACT, view.shape)

        // Bahnfahrt neben Musik: Zug vorne, Musik als Blase; aufgeklappt mit Halten und Gleis.
        view.onMediaChanged(media())
        view.onLivesChanged(listOf(trainNav())); idle(1500); shot("31-bahn")
        val stack = view.content as Content.Stack
        assertTrue((stack.main as Content.Live).l.nav!!.transit)
        tapIsland(); idle(1500); shot("32-bahn-ausgeklappt")
        swipeUp(); idle(1500)
        view.onLivesChanged(emptyList()); view.onMediaChanged(null); idle(1500)
    }

    @Test
    fun unlockVolumeQuickTilesReplyDeliveryAndMusicSwipe() {
        setup()
        idle(1500)
        // Entsperren: Schloss geht auf, danach wieder Ruhe.
        view.onTransient(Content.Unlock); idle(700); shot("33-entsperren")
        assertTrue(view.content is Content.Unlock)
        idle(1500)
        assertEquals(IslandView.Shape.IDLE, view.shape)

        // Lautstärketasten: Balken in der Insel, gleitet zum neuen Wert.
        view.onTransient(Content.Volume(AudioManager.STREAM_MUSIC, 8, 15)); idle(300)
        view.onTransient(Content.Volume(AudioManager.STREAM_MUSIC, 10, 15)); idle(600); shot("34-lautstaerke")
        assertTrue(view.content is Content.Volume)
        idle(2000)
        assertEquals(IslandView.Shape.IDLE, view.shape)

        // Schnellzugriff: Taschenlampe an, Timer mit einem Tipp.
        view.onOpenQuick(); idle(1500)
        scene(0.25f)
        val t = view.torchRect
        tapAt(t.centerX(), t.centerY()); idle(400); shot("35-schnellzugriff-licht")
        assertEquals(1, host.torchToggles)
        assertEquals(IslandView.Shape.EXPANDED, view.shape)
        val (chip, minutes) = view.timerRects[1]
        tapAt(chip.centerX(), chip.centerY()); idle(1500)
        assertEquals(listOf(10), host.timers)
        assertEquals(minutes, 10)

        // Nachricht mit „Antworten“ direkt in der Insel.
        val m = msg("chat", "Messenger", "Lena", "Kommst du heute Abend mit ins Kino?", 0, 0xFF34C759.toInt(), person = "L", reply = true)
        view.onNotice(m); idle(1200); shot("36-antworten")
        scene(0.25f)
        val rr = view.replyRects.single()
        tapAt(rr.centerX(), rr.centerY()); idle(1500)
        assertEquals(listOf("chat"), host.replied)
        // Gesperrt: keine Antwort-Knöpfe.
        view.setLocked(true)
        view.onNotice(m); idle(1200); scene(0.25f)
        assertTrue(view.replyRects.isEmpty())
        view.setLocked(false)
        idle(6000)

        // Lieferung: kompakt Restzeit, aufgeklappt mit Schritten.
        view.onLivesChanged(listOf(delivery())); idle(1500); shot("37-lieferung")
        tapIsland(); idle(1500); shot("38-lieferung-ausgeklappt")
        swipeUp(); idle(1500)
        view.onLivesChanged(emptyList()); idle(1500)

        // Musik kompakt nach links wischen → nächster Titel.
        view.onMediaChanged(media()); idle(1500)
        scene(0.25f)
        val y = top + idleH / 2f
        val x0 = cx + 40 * density
        touch(MotionEvent.ACTION_DOWN, x0, y)
        for (i in 1..8) { idle(16); touch(MotionEvent.ACTION_MOVE, x0 - 9 * density * i, y + 1f) }
        shot("39-musik-wischen")
        touch(MotionEvent.ACTION_UP, x0 - 72 * density, y + 1f)
        idle(800)
        assertEquals(1, view.lastSkip)
        assertEquals(IslandView.Shape.COMPACT, view.shape)
        view.onMediaChanged(null); idle(1500)
    }

    @Test
    fun notificationsStackAndSwipeAway() {
        setup()
        idle(1500)
        view.onNotificationsChanged(inbox()); idle(1500); shot("22-benachrichtigungen")
        assertEquals(IslandView.Shape.COMPACT, view.shape)
        assertTrue((view.content as Content.Stack).main is Content.Notices)
        tapIsland(); idle(1500); shot("23-benachrichtigungen-ausgeklappt")
        assertEquals(IslandView.Shape.EXPANDED, view.shape)

        // Halb wischen und festhalten: Karte folgt dem Finger, dahinter „Löschen“.
        val card = rectOf("n1")
        swipeSideways(card.centerY(), -(slop + 260f), lift = false); idle(16); shot("24-wischen")
        touch(MotionEvent.ACTION_CANCEL, cx, card.centerY())
        idle(800)
        assertTrue(host.dismissed.isEmpty())

        // Langsam nur ein Stück → federt zurück, nichts gelöscht.
        swipeSideways(card.centerY(), -(slop + 200f), perStep = { idle(40) }); idle(800)
        assertTrue(host.dismissed.isEmpty())
        assertEquals(IslandView.Shape.EXPANDED, view.shape)

        // Weit nach links → gelöscht, der Rest rückt nach.
        swipeSideways(card.centerY(), -(slop + 520f), perStep = { idle(30) }); idle(800)
        assertEquals(listOf("n1"), host.dismissed)
        assertEquals(IslandView.Shape.EXPANDED, view.shape)
        val left = ((view.content as Content.Stack).main as Content.Notices).list
        assertEquals(listOf("n2", "n3", "n4", "n5", "n6"), left.map { it.key })

        // Kurzer, schneller Wisch nach rechts auf einer Zeile reicht auch.
        val row = rectOf("n3")
        swipeSideways(row.centerY(), slop + 70f, steps = 3, perStep = { idle(8) }); idle(800)
        assertEquals(listOf("n1", "n3"), host.dismissed)

        // Hochschieben schließt weiterhin.
        swipeUp(); idle(1500)
        assertEquals(IslandView.Shape.COMPACT, view.shape)

        // „Alle löschen“ → leer.
        tapIsland(); idle(1500); scene(0.25f)
        val all = view.clearAllRect
        tapAt(all.centerX(), all.centerY()); idle(1500)
        assertEquals(listOf("n1", "n3", "n2", "n4", "n5", "n6"), host.dismissed)
        assertEquals(IslandView.Shape.IDLE, view.shape)
    }

    @Test
    fun newNotificationPopUpCanBeSwipedAway() {
        setup()
        idle(1500)
        val n = inbox().first()
        view.onNotificationsChanged(listOf(n))
        view.onNotice(n); idle(1000)
        assertTrue(view.content is Content.Notice)
        val r = rectOf(n.key)
        swipeSideways(r.centerY(), slop + 560f, perStep = { idle(30) }); idle(1500)
        assertEquals(listOf(n.key), host.dismissed)
        assertEquals(IslandView.Shape.IDLE, view.shape)
    }

    @Test
    fun popUpTimesOutIntoTheStack() {
        setup()
        idle(1500)
        val list = inbox().take(3)
        view.onNotificationsChanged(list)
        view.onNotice(list.first()); idle(1000)
        assertTrue(view.content is Content.Notice)
        idle(6000)
        assertEquals(IslandView.Shape.COMPACT, view.shape)
        assertEquals(3, (((view.content as Content.Stack).main) as Content.Notices).list.size)
    }

    @Test
    fun notificationsNextToMusic() {
        setup()
        view.onMediaChanged(media())
        view.onNotificationsChanged(inbox().take(3)); idle(1500); shot("25-musik-und-benachrichtigungen")
        val stack = view.content as Content.Stack
        assertTrue(stack.main is Content.Media)
        assertTrue(stack.items[1] is Content.Notices)
        tapIsland(); idle(1500); shot("26-musik-ausgeklappt-mit-benachrichtigungen")
        // Zeile antippen → Benachrichtigungen groß oben.
        val row = rectOf("n1")
        tapAt(row.centerX(), row.centerY()); idle(1500); shot("27-benachrichtigungen-vorne")
        assertTrue((view.content as Content.Stack).main is Content.Notices)
        assertTrue(host.dismissed.isEmpty())
    }

    @Test
    fun lockScreenHidesPrivateContent() {
        setup()
        view.setLocked(true)
        val secret = msg("s1", "Messenger", "Lena", "Geheime Überraschung für Samstag", 1, 0xFF34C759.toInt(), person = "L", sensitive = true)
        assertEquals("Neue Benachrichtigung", secret.masked.title)
        assertEquals("Zum Anzeigen entsperren", secret.masked.text)
        assertEquals("Messenger", secret.masked.appLabel)
        view.onNotificationsChanged(listOf(secret, msg("s2", "Wetter", "Regen ab 17 Uhr", "Schirm nicht vergessen", 9, 0xFF64D2FF.toInt())))
        idle(1500)
        tapIsland(); idle(1500); shot("28-gesperrt")
        assertEquals(IslandView.Shape.EXPANDED, view.shape)
    }

    @Test
    fun emptyIslandPullOpensQuickAccess() {
        setup()
        idle(1500)
        pullDown(120f); lift(); idle(1500)
        assertEquals(IslandView.Shape.EXPANDED, view.shape)
        assertEquals(Content.Quick, view.content)
        assertEquals(0, host.shadeOpened)
        // Kurzer Zug springt zurück.
        swipeUp(); idle(1500)
        pullDown(slop + 12f, steps = 3) { idle(60) }; lift(); idle(1500)
        assertEquals(IslandView.Shape.IDLE, view.shape)
    }

    @Test
    fun emptyIslandFlickSidewaysOpensQuickAccess() {
        setup()
        idle(1500)
        scene(0.25f)
        val y = top + idleH / 2f
        touch(MotionEvent.ACTION_DOWN, cx, y)
        for (i in 1..4) { idle(10); touch(MotionEvent.ACTION_MOVE, cx + 30f * i, y + 2f) }
        touch(MotionEvent.ACTION_UP, cx + 120f, y + 2f)
        idle(1500)
        assertEquals(IslandView.Shape.EXPANDED, view.shape)
        assertEquals(Content.Quick, view.content)
        assertEquals(0, host.shadeOpened)
    }

    @Test
    fun quickAccessOpensNotesAndRecorder() {
        setup()
        idle(1500)
        tapIsland(); idle(1500)
        assertEquals(Content.Quick, view.content)
        val (nx, ny) = quickTile(0)
        tapAt(nx, ny); idle(1500)
        assertEquals(1, host.notes)
        assertEquals(IslandView.Shape.IDLE, view.shape)

        tapIsland(); idle(1500)
        val (rx, ry) = quickTile(1)
        tapAt(rx, ry); idle(1500)
        assertEquals(1, host.recordings)
        assertEquals(1, host.notes)
        assertEquals(IslandView.Shape.IDLE, view.shape)
    }

    @Test
    fun quickAccessCanBeSwitchedOff() {
        val prefs = Prefs(app)
        prefs.put(Prefs.SHOW_QUICK, false)
        try {
            setup()
            idle(1500)
            assertNull(host.touchArea)
            view.onOpenQuick(); idle(1500)
            assertEquals(IslandView.Shape.IDLE, view.shape)
        } finally {
            prefs.put(Prefs.SHOW_QUICK, true)
        }
    }

    @Test
    fun quickAccessGivesWayToActivities() {
        setup()
        idle(1500)
        view.onOpenQuick(); idle(1500)
        assertEquals(Content.Quick, view.content)
        // Kommt etwas Echtes dazu, zeigt die Insel das statt des Schnellzugriffs.
        view.onLivesChanged(listOf(timer())); idle(1500)
        assertTrue(view.content is Content.Stack)
    }

    @Test
    fun pullDownOnIslandOpensIt() {
        setup()
        view.onMediaChanged(media()); idle(1500)
        pullDown(180f); lift(); idle(1500)
        assertEquals(IslandView.Shape.EXPANDED, view.shape)
        assertEquals(0, host.shadeOpened)
    }

    @Test
    fun dragFollowsFingerOneToOne() {
        setup()
        view.onMediaChanged(media()); idle(1500)
        assertNotNull(host.touchArea)
        pullDown(150f); idle(300); scene(0.25f)
        val expected = idleH + (150f - slop)
        assertEquals(expected, view.islandBounds.height(), 2f)
        // Zeichen-Fenster ist schon groß genug für die aufgeklappte Insel
        assertTrue(host.h > top + 300f)
        lift(); idle(1500)
        assertEquals(IslandView.Shape.EXPANDED, view.shape)
    }

    @Test
    fun pushUpClosesAndSmallPushSpringsBack() {
        setup()
        view.onMediaChanged(media()); idle(1500)
        tapIsland(); idle(1500)
        assertEquals(IslandView.Shape.EXPANDED, view.shape)
        scene(0.25f)
        val full = view.islandBounds.height()
        // Nur ein kleines Stück hochschieben → bleibt offen
        pullDown(-(slop + 30f), steps = 4, fromY = top + 200f, perStep = { idle(40) }); idle(200); scene(0.25f)
        assertEquals(full - 30f, view.islandBounds.height(), 3f)
        lift(); idle(1500); scene(0.25f)
        assertEquals(IslandView.Shape.EXPANDED, view.shape)
        assertEquals(full, view.islandBounds.height(), 1f)
        // Weit hochschieben → klappt zu
        pullDown(-260f, steps = 10, fromY = top + 300f); lift(); idle(1500)
        assertEquals(IslandView.Shape.COMPACT, view.shape)
    }

    @Test
    fun quickFlickOpensIsland() {
        setup()
        view.onMediaChanged(media()); idle(1500)
        // Kurzer, schneller Wisch: wenig Weg, aber hohe Geschwindigkeit.
        pullDown(60f, steps = 3, perStep = { idle(8) }); lift(); idle(1500)
        assertEquals(IslandView.Shape.EXPANDED, view.shape)
    }

    @Test
    fun pullFromEdgeAboveIslandOpensIt() {
        setup()
        view.onMediaChanged(media()); idle(1500)
        // Ganz oben am Bildschirmrand (über der Insel) und etwas seitlich aufsetzen.
        val x = host.touchArea!!.left + 3f
        pullDown(180f, x = x, fromY = 2f); lift(x)
        idle(1500)
        assertEquals(IslandView.Shape.EXPANDED, view.shape)
        assertEquals(0, host.shadeOpened)
    }

    @Test
    fun swipeDownOnChargingOpensShade() {
        setup()
        view.onTransient(Content.Charging(87)); idle(800)
        pullDown(140f, steps = 3); lift()
        assertEquals(1, host.shadeOpened)
    }

    @Test
    fun tapOutsideCollapses() {
        setup()
        view.onMediaChanged(media()); idle(1500)
        tapIsland(); idle(1500)
        view.handleOutside(); idle(1500)
        assertEquals(IslandView.Shape.COMPACT, view.shape)
    }

    @Test
    fun transparencySetting() {
        setup()
        view.onMediaChanged(media())
        view.onLivesChanged(listOf(timer()))
        for (pct in listOf(0, 60)) {
            Prefs(app).put(Prefs.TRANSPARENCY, pct)
            view.onPrefsChanged()
            idle(1500)
            shot("15-transparenz-$pct")
        }
        Prefs(app).put(Prefs.TRANSPARENCY, 35)
    }

    @Test
    fun animationFrames() {
        // Choreographer nur im Takt der (Test-)Uhr laufen lassen → realistische Animation.
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(FRAME_MS / 2))
        setup()
        val dir = File(outDir, "frames").apply { deleteRecursively(); mkdirs() }
        var i = 0
        fun rec(ms: Long) {
            var t = 0L
            while (t < ms) {
                idle(FRAME_MS)
                val bmp = scene(0.5f)
                FileOutputStream(File(dir, "f%04d.png".format(i++))).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                t += FRAME_MS
            }
        }
        fun frame() {
            val bmp = scene(0.5f)
            FileOutputStream(File(dir, "f%04d.png".format(i++))).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        rec(800)
        view.onMediaChanged(media()); rec(1200)
        // Timer kommt dazu → Musik wandert in die Blase daneben
        view.onLivesChanged(listOf(timer())); rec(1500)
        // Langsam runterziehen und loslassen
        pullDown(200f, steps = 18) { idle(FRAME_MS); frame() }
        rec(160)
        lift(); rec(2000)
        // Langsam hochschieben → Insel schrumpft mit dem Finger und klappt zu
        pullDown(-240f, steps = 16, fromY = top + 330f) { idle(FRAME_MS); frame() }
        lift(); rec(1300)
        view.onNotice(notice()); rec(2400)
        swipeUp(); rec(1000)
        view.onLivesChanged(emptyList()); view.onMediaChanged(null); rec(900)
        view.onTransient(Content.Charging(87)); rec(1600)
        view.onLivesChanged(listOf(incomingCall())); rec(1200)
        tapIsland(); rec(1800)
        swipeUp(); rec(600)
        view.onLivesChanged(emptyList()); rec(1000)
        // Leere Insel runterziehen → Schnellzugriff mit Notiz & Idee
        pullDown(150f, steps = 14) { idle(FRAME_MS); frame() }
        lift(); rec(1600)
        swipeUp(); rec(900)
        // Benachrichtigungen stapeln sich; aufklappen und eine zur Seite wegwischen
        val list = inbox().take(4)
        view.onNotificationsChanged(list); view.onNotice(list.first()); rec(1600)
        swipeUp(); rec(900)
        tapIsland(); rec(1300)
        val card = rectOf("n1")
        swipeSideways(card.centerY(), -(slop + 640f), steps = 16, lift = false) { idle(FRAME_MS); frame() }
        touch(MotionEvent.ACTION_UP, cx - slop - 640f, card.centerY() + 2f); rec(1200)
        swipeUp(); rec(1200)
    }

    @Test
    fun settingsScreen() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val root = activity.window.decorView
        val w = 1080
        val h = 4800
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.AT_MOST))
        root.layout(0, 0, w, root.measuredHeight)
        val bmp = Bitmap.createBitmap(w, root.measuredHeight, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        FileOutputStream(File(outDir, "00-einstellungen.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun appsScreen() {
        val spm = shadowOf(app.packageManager)
        val launcher = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER)
        val demo = listOf("demo.food" to "Lieferdienst", "demo.nav" to "Navigation", "demo.fit" to "Fitness",
            "demo.taxi" to "Fahrdienst", "demo.score" to "Live-Ergebnisse", "demo.chat" to "Messenger")
        for ((pkg, label) in demo) {
            val ai = android.content.pm.ApplicationInfo().apply { packageName = pkg; nonLocalizedLabel = label }
            spm.installPackage(android.content.pm.PackageInfo().apply { packageName = pkg; applicationInfo = ai })
            spm.addResolveInfoForIntent(launcher, android.content.pm.ResolveInfo().apply {
                activityInfo = android.content.pm.ActivityInfo().apply { packageName = pkg; name = "$pkg.Main"; applicationInfo = ai }
            })
        }
        val prefs = Prefs(app)
        prefs.setAppMode("demo.chat", LivePolicy.MODE_OFF)
        prefs.setAppMode("demo.score", LivePolicy.MODE_ALWAYS)
        assertEquals(1, prefs.appModeCount(LivePolicy.MODE_OFF))
        try {
            val activity = Robolectric.buildActivity(AppsActivity::class.java).setup().get()
            // Die App-Liste lädt im Hintergrund.
            val list = activity.window.decorView.findViewsOfType(android.widget.ListView::class.java).single()
            var tries = 0
            while (list.adapter.count == 0 && tries++ < 50) { Thread.sleep(20); shadowOf(Looper.getMainLooper()).idle() }
            assertEquals(demo.size, list.adapter.count)
            val root = activity.window.decorView
            root.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1500, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 1080, 1500)
            val bmp = Bitmap.createBitmap(1080, 1500, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bmp))
            FileOutputStream(File(outDir, "00-apps.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            prefs.setAppMode("demo.chat", LivePolicy.MODE_AUTO)
            prefs.setAppMode("demo.score", LivePolicy.MODE_AUTO)
        }
    }

    private fun <T : View> View.findViewsOfType(type: Class<T>): List<T> {
        val out = ArrayList<T>()
        fun walk(v: View) {
            if (type.isInstance(v)) out += type.cast(v)!!
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(this)
        return out
    }

    companion object {
        private const val FRAME_MS = 20L
    }
}
