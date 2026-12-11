package com.dynamicinsel.app

import android.content.Context
import android.content.SharedPreferences

/** Alle Einstellungen der Insel (SharedPreferences, nur lokal). */
class Prefs(context: Context) {
    val sp: SharedPreferences = context.applicationContext.getSharedPreferences("island", Context.MODE_PRIVATE)

    private fun int(key: String, def: Int) = sp.getInt(key, def)
    private fun bool(key: String, def: Boolean) = sp.getBoolean(key, def)

    val widthDp get() = int(WIDTH, 96)
    val heightDp get() = int(HEIGHT, 32)
    val offsetXDp get() = int(OFFSET_X, 0)
    val offsetYDp get() = int(OFFSET_Y, 0)
    /** 0 = tiefschwarz wie beim iPhone, 80 = sehr durchsichtig. */
    val transparencyPct get() = int(TRANSPARENCY, 35)

    val showIdle get() = bool(SHOW_IDLE, true)
    val showNotifications get() = bool(SHOW_NOTIFICATIONS, true)
    val showMedia get() = bool(SHOW_MEDIA, true)
    val showLive get() = bool(SHOW_LIVE, true)
    val showCharging get() = bool(SHOW_CHARGING, true)
    val showRinger get() = bool(SHOW_RINGER, true)
    val hideLandscape get() = bool(HIDE_LANDSCAPE, true)
    val hideShade get() = bool(HIDE_SHADE, true)
    val hideFullscreen get() = bool(HIDE_FULLSCREEN, false)

    fun put(key: String, value: Int) = sp.edit().putInt(key, value).apply()
    fun put(key: String, value: Boolean) = sp.edit().putBoolean(key, value).apply()

    companion object {
        const val WIDTH = "width_dp"
        const val HEIGHT = "height_dp"
        const val OFFSET_X = "offset_x_dp"
        const val OFFSET_Y = "offset_y_dp"
        const val TRANSPARENCY = "transparency_pct"
        const val SHOW_IDLE = "show_idle"
        const val SHOW_NOTIFICATIONS = "show_notifications"
        const val SHOW_MEDIA = "show_media"
        const val SHOW_LIVE = "show_live"
        const val SHOW_CHARGING = "show_charging"
        const val SHOW_RINGER = "show_ringer"
        const val HIDE_LANDSCAPE = "hide_landscape"
        const val HIDE_SHADE = "hide_shade"
        const val HIDE_FULLSCREEN = "hide_fullscreen"
    }
}
