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
    private val sceneH = 860
    private val holeCy = 56f
    private val holeR = 19f

    private class FakeHost : IslandView.Host {
        var h = 2
        var touchArea: Rect? = null
        var shadeOpened = 0
        override fun requestDisplayHeight(height: Int) { h = height }
        override fun requestTouchArea(area: Rect?) { touchArea = area?.let { Rect(it) } }
        override fun openNotificationShade() { shadeOpened++ }
        override fun onStatusBarVisibility(visible: Boolean) {}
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
        view.setGeometry(screenW, screenW / 2f, top, 96 * density, idleH)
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

        view.onLivesChanged(listOf(live(LiveKind.PROGRESS, "dl", "Urlaubsfotos.zip", "Wird heruntergeladen …",
            NotifListener.BLUE, false, progress = 64, max = 100, prio = 50)))
        view.onMediaChanged(null)
        idle(1500); shot("12-download")

        view.onLivesChanged(emptyList())
        view.onTransient(Content.Charging(87)); idle(1200); shot("13-laden")
        idle(4000)
        view.onTransient(Content.Ringer(AudioManager.RINGER_MODE_SILENT)); idle(1200); shot("14-lautlos")
        idle(4000)
        assertEquals(IslandView.Shape.IDLE, view.shape)
        assertNull(host.touchArea)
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
    }

    @Test
    fun settingsScreen() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val root = activity.window.decorView
        val w = 1080
        val h = 3400
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.AT_MOST))
        root.layout(0, 0, w, root.measuredHeight)
        val bmp = Bitmap.createBitmap(w, root.measuredHeight, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        FileOutputStream(File(outDir, "00-einstellungen.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    companion object {
        private const val FRAME_MS = 20L
    }
}
