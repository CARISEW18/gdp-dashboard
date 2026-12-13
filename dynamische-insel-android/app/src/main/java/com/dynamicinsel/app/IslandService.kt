package com.dynamicinsel.app

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.app.AlarmManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.display.DisplayManager
import android.provider.AlarmClock
import android.view.KeyEvent
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import kotlin.math.roundToInt

/**
 * Bedienungshilfe-Dienst: Nur er darf ein Overlay (TYPE_ACCESSIBILITY_OVERLAY) *über*
 * die Statusleiste und das Kameraloch legen. Er positioniert die Insel und reagiert
 * auf Drehen, Laden, Ton-Modus und die geöffnete Benachrichtigungsleiste.
 */
class IslandService : AccessibilityService(), IslandView.Host, SharedPreferences.OnSharedPreferenceChangeListener {

    private var wm: WindowManager? = null
    private var island: IslandView? = null
    private var touch: TouchCatcher? = null
    /** Zeichen-Fenster: bildschirmbreit, nie berührbar, bewegt sich nie seitlich. */
    private val lp = WindowManager.LayoutParams()
    /** Unsichtbares Touch-Fenster genau über der Insel. */
    private val lpTouch = WindowManager.LayoutParams()
    private lateinit var prefs: Prefs
    private val handler = Handler(Looper.getMainLooper())

    private var anchorX = 0
    private var screenH = 0
    private var landscape = false
    private var shadeOpen = false
    private var statusBarHidden = false

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY) updateGeometry()
        }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val v = island ?: return
            when (intent.action) {
                Intent.ACTION_POWER_CONNECTED -> handler.postDelayed({
                    IslandHub.postTransient(Content.Charging(batteryLevel()))
                }, 300)
                AudioManager.RINGER_MODE_CHANGED_ACTION -> {
                    if (isInitialStickyBroadcast) return
                    val mode = intent.getIntExtra(AudioManager.EXTRA_RINGER_MODE, AudioManager.RINGER_MODE_NORMAL)
                    IslandHub.postTransient(Content.Ringer(mode))
                }
                Intent.ACTION_SCREEN_OFF -> { v.setLocked(true); v.onScreenOff() }
                Intent.ACTION_SCREEN_ON -> { v.setLocked(isLocked()); v.onScreenOn() }
                Intent.ACTION_USER_PRESENT -> {
                    v.setLocked(false); v.onScreenOn()
                    // Kurzes Schloss, das aufgeht (wie Face ID beim iPhone).
                    IslandHub.postTransient(Content.Unlock)
                }
            }
        }
    }

    // ================================================================ Lebenszyklus

    override fun onServiceConnected() {
        super.onServiceConnected()
        prefs = Prefs(this)
        val windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        wm = windowManager
        val view = IslandView(this, this)
        island = view
        view.setLocked(isLocked())

        lp.apply {
            type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            format = PixelFormat.TRANSLUCENT
            flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            fitInsetsTypes = 0
            width = resources.displayMetrics.widthPixels
            height = 2
            x = 0
            y = 0
            windowAnimations = 0
            title = "Dynamische Insel"
        }
        lpTouch.apply {
            type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            format = PixelFormat.TRANSLUCENT
            flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            fitInsetsTypes = 0
            width = 1
            height = 1
            x = 0
            y = 0
            windowAnimations = 0
            title = "Dynamische Insel (Touch)"
        }
        val catcher = TouchCatcher(this)

        try {
            windowManager.addView(view, lp)
            windowManager.addView(catcher, lpTouch)
        } catch (e: Exception) {
            Log.e(TAG, "Overlay konnte nicht angelegt werden", e)
            runCatching { windowManager.removeView(view) }
            island = null
            return
        }
        touch = catcher
        updateGeometry()
        IslandHub.listener = view
        IslandHub.islandRunning = true

        getSystemService(DisplayManager::class.java).registerDisplayListener(displayListener, handler)
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        registerReceiver(receiver, filter, RECEIVER_NOT_EXPORTED)
        prefs.sp.registerOnSharedPreferenceChangeListener(this)
        runCatching { getSystemService(CameraManager::class.java)?.registerTorchCallback(torchCallback, handler) }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        teardown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        teardown()
        super.onDestroy()
    }

    private fun teardown() {
        val v = island ?: return
        island = null
        IslandHub.islandRunning = false
        if (IslandHub.listener === v) IslandHub.listener = null
        runCatching { unregisterReceiver(receiver) }
        runCatching { getSystemService(DisplayManager::class.java).unregisterDisplayListener(displayListener) }
        runCatching { prefs.sp.unregisterOnSharedPreferenceChangeListener(this) }
        runCatching { getSystemService(CameraManager::class.java)?.unregisterTorchCallback(torchCallback) }
        runCatching { wm?.removeView(v) }
        touch?.let { t -> runCatching { wm?.removeView(t) } }
        touch = null
    }

    override fun onInterrupt() {}

    // ================================================================ Lautstärketasten

    private var volumeKeyHandled = false
    private var lastVolumeStream = AudioManager.STREAM_MUSIC

    /**
     * Lautstärketasten: Lautstärke selbst ändern (ohne Samsung-Regler) und den Balken in der Insel
     * zeigen. Bei klingelndem Telefon (Tasten schalten dann den Klingelton stumm), ausgeschaltetem
     * Bildschirm oder ausgeblendeter Insel übernimmt wie gewohnt das System.
     */
    override fun onKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN) return false
        if (event.action == KeyEvent.ACTION_UP) {
            val h = volumeKeyHandled
            volumeKeyHandled = false
            return h
        }
        if (event.action != KeyEvent.ACTION_DOWN) return false
        val v = island
        val am = getSystemService(AudioManager::class.java)
        if (v == null || am == null || !prefs.volumeIsland || !v.canShowTransient()) return false
        if (am.mode == AudioManager.MODE_RINGTONE) return false
        val streams = intArrayOf(
            AudioManager.STREAM_MUSIC, AudioManager.STREAM_RING, AudioManager.STREAM_NOTIFICATION,
            AudioManager.STREAM_VOICE_CALL, AudioManager.STREAM_ALARM,
        )
        val before = streams.map { am.getStreamVolume(it) }
        val dir = if (code == KeyEvent.KEYCODE_VOLUME_UP) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
        try {
            am.adjustSuggestedStreamVolume(dir, AudioManager.USE_DEFAULT_STREAM_TYPE, 0)
        } catch (e: Exception) {
            // z. B. „Nicht stören“ verbietet das Ändern → System macht es wie gewohnt.
            Log.w(TAG, "Lautstärke", e)
            return false
        }
        val changed = streams.indices.firstOrNull { am.getStreamVolume(streams[it]) != before[it] }
        val stream = when {
            changed != null -> streams[changed]
            am.mode == AudioManager.MODE_IN_CALL || am.mode == AudioManager.MODE_IN_COMMUNICATION -> AudioManager.STREAM_VOICE_CALL
            am.isMusicActive -> AudioManager.STREAM_MUSIC
            else -> lastVolumeStream
        }
        lastVolumeStream = stream
        IslandHub.postTransient(Content.Volume(stream, am.getStreamVolume(stream), am.getStreamMaxVolume(stream)))
        volumeKeyHandled = true
        return true
    }

    // ================================================================ Taschenlampe, Timer, Wecker

    private var torchIsOn = false
    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId != torchCamera()) return
            torchIsOn = enabled
            island?.onTorchChanged()
        }
    }

    private var torchId: String? = null
    private fun torchCamera(): String? {
        torchId?.let { return it }
        val cm = getSystemService(CameraManager::class.java) ?: return null
        val ids = try { cm.cameraIdList.toList() } catch (_: Exception) { return null }
        torchId = ids.firstOrNull { id ->
            runCatching {
                val c = cm.getCameraCharacteristics(id)
                c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                    c.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            }.getOrDefault(false)
        } ?: ids.firstOrNull { id ->
            runCatching { cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }.getOrDefault(false)
        }
        return torchId
    }

    override fun torchOn() = torchIsOn

    override fun toggleTorch() {
        val id = torchCamera() ?: return
        try {
            getSystemService(CameraManager::class.java)?.setTorchMode(id, !torchIsOn)
        } catch (e: Exception) {
            // Kamera gerade belegt
            Log.w(TAG, "Taschenlampe", e)
            IslandHub.postTransient(Content.Toast("Kamera belegt", R.drawable.ic_flashlight, IslandView.GREY))
        }
    }

    override fun startTimer(minutes: Int) {
        val i = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, minutes * 60)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        if (startSafely(i)) {
            IslandHub.postTransient(Content.Toast("Timer $minutes Min.", R.drawable.ic_timer, IslandView.ORANGE))
        }
    }

    override fun openAlarms() {
        startSafely(Intent(AlarmClock.ACTION_SHOW_ALARMS))
    }

    override fun nextAlarm(): Long =
        getSystemService(AlarmManager::class.java)?.nextAlarmClock?.triggerTime ?: 0L

    // ================================================================ Antworten

    override fun reply(n: NoticeInfo) {
        val r = n.reply ?: return
        startSafely(ReplyActivity.intent(this, n, r))
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateGeometry()
    }

    override fun onSharedPreferenceChanged(sp: SharedPreferences?, key: String?) {
        updateGeometry()
        island?.onPrefsChanged()
    }

    // ================================================================ Benachrichtigungsleiste erkennen

    private val boundsTmp = Rect()

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!prefs.hideShade) {
            if (shadeOpen) { shadeOpen = false; updateSuppression() }
            return
        }
        val list = try { windows } catch (_: Exception) { return }
        val locked = isLocked()
        island?.setLocked(locked)
        var open = false
        if (!locked) {
            for (w in list) {
                if (w.type != AccessibilityWindowInfo.TYPE_SYSTEM) continue
                if (!(w.isActive || w.isFocused)) continue
                w.getBoundsInScreen(boundsTmp)
                if (boundsTmp.height() > screenH * 0.5f) { open = true; break }
            }
        }
        if (open != shadeOpen) {
            shadeOpen = open
            updateSuppression()
        }
    }

    // ================================================================ Geometrie

    @Suppress("DEPRECATION")
    private fun updateGeometry() {
        val v = island ?: return
        val display = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY) ?: return
        val dm = DisplayMetrics()
        display.getRealMetrics(dm)
        val sw = dm.widthPixels
        screenH = dm.heightPixels
        landscape = sw > screenH
        val d = resources.displayMetrics.density

        // Kameraloch finden (Galaxy S26 Ultra: mittig oben).
        var hole: RectF? = null
        val cutout = display.cutout
        if (cutout != null) {
            val path = cutout.cutoutPath
            if (path != null && !path.isEmpty) {
                val b = RectF()
                path.computeBounds(b, true)
                if (b.top < screenH * 0.1f && b.width() < sw * 0.3f) hole = b
            }
            if (hole == null) {
                cutout.boundingRects
                    .filter { it.top < screenH * 0.1f && it.width() < sw * 0.3f }
                    .minByOrNull { kotlin.math.abs(it.exactCenterX() - sw / 2f) }
                    ?.let { hole = RectF(it) }
            }
        }

        val idleH = prefs.heightDp * d
        val idleW = prefs.widthDp * d
        val h = hole
        val mode = display.mode
        val physShort = minOf(mode.physicalWidth, mode.physicalHeight).toFloat()
        val curShort = minOf(sw, screenH).toFloat()
        val ratio = if (curShort > 0f && physShort > 0f) physShort / curShort else 1f
        val fallbackCy = max(idleH / 2f + 4 * d, statusBarHeight() / 2f)
        val cam = CameraLocator.locate(
            if (h != null && !landscape) floatArrayOf(h.left, h.top, h.right, h.bottom) else null,
            sw, ratio, fallbackCy,
        )
        anchorX = (cam.cx + prefs.offsetXDp * d).roundToInt()
        val top = (cam.cy - idleH / 2f + prefs.offsetYDp * d).coerceAtLeast(0f)
        lastCam = cam
        lastRatio = ratio
        screenW = sw
        if (lp.width != sw && v.parent != null) {
            lp.width = sw
            runCatching { wm?.updateViewLayout(v, lp) }
        }
        v.setGeometry(sw, anchorX.toFloat(), top, idleW, idleH)
        updateSuppression()
        publishDiagnostics()
    }

    // ================================================================ Diagnose & Positions-Kontrolle

    private var lastCam: CameraLocator.Result? = null
    private var lastRatio = 1f
    private var screenW = 0
    /** Korrektur, falls das System das (unsichtbare) Touch-Fenster verschoben platziert. */
    private var touchFixX = 0
    private var touchFixY = 0
    private var touchArea: Rect? = null
    private val locTmp = IntArray(2)
    private val verifyRunnable = Runnable { verifyTouchPosition() }

    /** Prüft, ob das Touch-Fenster dort liegt, wo es hin soll (es ist unsichtbar, darf also springen). */
    private fun verifyTouchPosition() {
        val t = touch ?: return
        val area = touchArea ?: return
        if (!t.isAttachedToWindow || t.width != lpTouch.width) {
            handler.postDelayed(verifyRunnable, 250)
            return
        }
        t.getLocationOnScreen(locTmp)
        val ex = locTmp[0] - area.left
        val ey = locTmp[1] - area.top
        var changed = false
        if (kotlin.math.abs(ex) > 1 && kotlin.math.abs(touchFixX + ex) < screenW / 4) { touchFixX += ex; changed = true }
        if (kotlin.math.abs(ey) > 1 && kotlin.math.abs(touchFixY + ey) < screenH / 8) { touchFixY += ey; changed = true }
        if (changed) applyTouchLayout()
        publishDiagnostics()
    }

    private fun publishDiagnostics() {
        val cam = lastCam ?: return
        val d = resources.displayMetrics.density
        val src = when {
            !cam.found -> "kein Kameraloch gemeldet → Mitte"
            cam.scaled -> "gemeldet bei x=${cam.rawCx.roundToInt()} → Auflösung ×%.2f umgerechnet".format(lastRatio)
            else -> "gemeldet bei x=${cam.rawCx.roundToInt()}, y=${cam.rawCy.roundToInt()}"
        }
        val origin = island?.windowOrigin
        val win = if (origin == null) "" else
            " · Zeichenfenster bei x=${origin.first}, y=${origin.second}" +
                if (touchFixX != 0 || touchFixY != 0) " · Touch korrigiert um $touchFixX/$touchFixY" else ""
        IslandHub.diagnostics = "Bildschirm ${screenW}×$screenH px, Dichte %.2f · Kamera-Mitte x=${cam.cx.roundToInt()}, y=${cam.cy.roundToInt()} ($src)$win"
            .format(d)
    }

    private fun max(a: Float, b: Float) = if (a > b) a else b

    @Suppress("DiscouragedApi", "InternalInsetResource")
    private fun statusBarHeight(): Float {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimension(id) else 32 * resources.displayMetrics.density
    }

    private fun updateSuppression() {
        val hide = (landscape && prefs.hideLandscape) ||
            (shadeOpen && prefs.hideShade) ||
            (statusBarHidden && prefs.hideFullscreen)
        island?.setSuppressed(hide)
    }

    private fun batteryLevel(): Int =
        getSystemService(BatteryManager::class.java)?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 0

    // ================================================================ IslandView.Host

    override fun requestDisplayHeight(height: Int) {
        val v = island ?: return
        if (v.parent == null || lp.height == height) return
        lp.height = height
        try {
            wm?.updateViewLayout(v, lp)
        } catch (e: Exception) {
            Log.w(TAG, "updateViewLayout", e)
        }
        handler.post { publishDiagnostics() }
    }

    override fun requestTouchArea(area: Rect?) {
        val t = touch ?: return
        if (t.parent == null) return
        if (area == null) {
            touchArea = null
            if (lpTouch.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE == 0) {
                lpTouch.flags = lpTouch.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                runCatching { wm?.updateViewLayout(t, lpTouch) }
            }
            return
        }
        if (area == touchArea && lpTouch.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE == 0) return
        touchArea = Rect(area)
        lpTouch.flags = lpTouch.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        applyTouchLayout()
    }

    private fun applyTouchLayout() {
        val t = touch ?: return
        val area = touchArea ?: return
        lpTouch.x = area.left - touchFixX
        lpTouch.y = area.top - touchFixY
        lpTouch.width = area.width().coerceAtLeast(1)
        lpTouch.height = area.height().coerceAtLeast(1)
        try {
            wm?.updateViewLayout(t, lpTouch)
        } catch (e: Exception) {
            Log.w(TAG, "updateViewLayout (Touch)", e)
        }
        handler.removeCallbacks(verifyRunnable)
        handler.postDelayed(verifyRunnable, 300)
    }

    /** Unsichtbar; reicht Berührungen in Bildschirm-Koordinaten an die Insel weiter. */
    private inner class TouchCatcher(context: Context) : View(context) {
        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            setWillNotDraw(true)
        }

        @android.annotation.SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            val v = island ?: return false
            if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                v.handleOutside()
                return false
            }
            val ev = MotionEvent.obtain(e)
            ev.setLocation(e.rawX, e.rawY)
            v.handleTouch(ev)
            ev.recycle()
            return true
        }
    }

    override fun openNotificationShade() {
        performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
    }

    /**
     * Neue Notiz: zuerst der Android-Weg "Notiz erstellen" direkt in Samsung Notes, sonst
     * Samsung Notes öffnen, sonst irgendeine Notiz-App (z. B. Google Notizen).
     */
    override fun openNotes() {
        // Erst die Einstiege von Samsung Notes selbst (neue Notiz), dann der allgemeine Weg.
        if (NotesLauncher.openNewNote(this) { startSafely(it) }) return
        val pm = packageManager
        val candidates = listOfNotNull(
            Intent(ACTION_CREATE_NOTE).setPackage(SAMSUNG_NOTES),
            Intent(GMS_CREATE_NOTE).setPackage(SAMSUNG_NOTES),
            pm.getLaunchIntentForPackage(SAMSUNG_NOTES),
            Intent(ACTION_CREATE_NOTE),
            Intent(GMS_CREATE_NOTE),
            pm.getLaunchIntentForPackage("com.google.android.keep"),
        )
        for (i in candidates) {
            if (i.resolveActivity(pm) == null) continue
            if (startSafely(i)) return
        }
        IslandHub.postNotice(
            NoticeInfo(
                key = "notes:none", pkg = packageName, appLabel = "Notiz", icon = null, iconIsPerson = false,
                title = "Keine Notiz-App gefunden", text = "Samsung Notes aus dem Galaxy Store installieren.",
                contentIntent = null, autoCancel = false,
            )
        )
    }

    override fun startRecording() = RecorderService.start(this)

    override fun dismissNotifications(keys: List<String>) {
        for (k in keys) {
            NotifListener.instance?.dismiss(k)
            IslandHub.removeNotification(k)
        }
    }

    private fun isLocked() = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true

    override fun launch(intent: Intent) {
        startSafely(intent)
    }

    private fun startSafely(intent: Intent): Boolean = try {
        startActivity(Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: Exception) {
        Log.w(TAG, "Start fehlgeschlagen: $intent", e)
        false
    }

    override fun onStatusBarVisibility(visible: Boolean) {
        val hidden = !visible
        if (hidden != statusBarHidden) {
            statusBarHidden = hidden
            updateSuppression()
        }
    }

    companion object {
        private const val TAG = "Insel"
        const val SAMSUNG_NOTES = "com.samsung.android.app.notes"
        private const val ACTION_CREATE_NOTE = "android.intent.action.CREATE_NOTE"
        private const val GMS_CREATE_NOTE = "com.google.android.gms.actions.CREATE_NOTE"
    }
}
