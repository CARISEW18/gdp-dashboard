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
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.Gravity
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
    private val lp = WindowManager.LayoutParams()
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
                Intent.ACTION_SCREEN_OFF -> v.onScreenOff()
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> v.onScreenOn()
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

        lp.apply {
            type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            format = PixelFormat.TRANSLUCENT
            flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            fitInsetsTypes = 0
            width = 2
            height = 2
            x = 0
            y = 0
            windowAnimations = 0
            title = "Dynamische Insel"
        }

        try {
            windowManager.addView(view, lp)
        } catch (e: Exception) {
            Log.e(TAG, "Overlay konnte nicht angelegt werden", e)
            island = null
            return
        }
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
        runCatching { wm?.removeView(v) }
    }

    override fun onInterrupt() {}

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
        val locked = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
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
        v.setGeometry(sw, top, idleW, idleH)
        updateSuppression()
        publishDiagnostics()
    }

    // ================================================================ Diagnose & Positions-Kontrolle

    private var lastCam: CameraLocator.Result? = null
    private var lastRatio = 1f
    private var screenW = 0
    private var xFix = 0
    private var measuredLeft = Int.MIN_VALUE
    private val locTmp = IntArray(2)
    private val verifyRunnable = Runnable { verifyPosition() }

    /** Prüft, ob das Fenster wirklich dort liegt, wo es hin soll, und korrigiert Abweichungen. */
    private fun verifyPosition() {
        val v = island ?: return
        if (!v.isAttachedToWindow || v.width != lp.width) {
            handler.postDelayed(verifyRunnable, 250)
            return
        }
        v.getLocationOnScreen(locTmp)
        measuredLeft = locTmp[0]
        val intendedLeft = anchorX - lp.width / 2
        val err = locTmp[0] - intendedLeft
        if (kotlin.math.abs(err) > 1 && kotlin.math.abs(xFix + err) < screenW / 4) {
            xFix += err
            applyLayout()
        }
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
        val win = if (measuredLeft == Int.MIN_VALUE) "" else
            " · Fenster gemessen x=$measuredLeft (soll ${anchorX - lp.width / 2}${if (xFix != 0) ", korrigiert um $xFix" else ""})"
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

    override fun requestWindow(width: Int, height: Int, touchable: Boolean) {
        val v = island ?: return
        val w = width + (width and 1)
        val x = anchorX - w / 2
        if (v.parent == null) return
        var flags = lp.flags
        flags = if (touchable) flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        else flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        if (lp.width == w && lp.height == height && lp.x == x - xFix && lp.flags == flags) return
        lp.width = w
        lp.height = height
        lp.flags = flags
        applyLayout()
    }

    private fun applyLayout() {
        val v = island ?: return
        lp.x = anchorX - lp.width / 2 - xFix
        lp.y = 0
        try {
            wm?.updateViewLayout(v, lp)
        } catch (e: Exception) {
            Log.w(TAG, "updateViewLayout", e)
        }
        handler.removeCallbacks(verifyRunnable)
        handler.postDelayed(verifyRunnable, 400)
    }

    override fun openNotificationShade() {
        performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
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
    }
}
