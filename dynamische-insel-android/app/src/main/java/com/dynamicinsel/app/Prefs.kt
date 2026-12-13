package com.dynamicinsel.app

import android.content.Context
import android.content.SharedPreferences

/** Alle Einstellungen der Insel (SharedPreferences, nur lokal). */
class Prefs(context: Context) {
    val sp: SharedPreferences = context.applicationContext.getSharedPreferences("island", Context.MODE_PRIVATE)

    private fun int(key: String, def: Int) = sp.getInt(key, def)
    private fun bool(key: String, def: Boolean) = sp.getBoolean(key, def)

    /** Wie beim iPhone 18 Pro rund ein Viertel schmaler als früher (96 dp). */
    val widthDp get() = int(WIDTH, DEFAULT_WIDTH)
    val heightDp get() = int(HEIGHT, DEFAULT_HEIGHT)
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
    /** Leere Insel runterziehen / wegschnippen → Notiz & Sprachaufnahme. */
    val showQuick get() = bool(SHOW_QUICK, true)
    /** Alle Benachrichtigungen aus der Leiste sammeln sich in der Insel (wischen = löschen). */
    val stackNotifications get() = bool(STACK_NOTIFICATIONS, true)
    /** Lautstärketasten zeigen einen Balken in der Insel statt des Samsung-Reglers. */
    val volumeIsland get() = bool(VOLUME_ISLAND, true)
    /** Schloss-Animation beim Entsperren. */
    val showUnlock get() = bool(SHOW_UNLOCK, true)

    /** Pro App: automatisch / immer zeigen / aus. */
    fun appMode(pkg: String) = sp.getInt(APP_MODE_PREFIX + pkg, LivePolicy.MODE_AUTO)
    fun setAppMode(pkg: String, mode: Int) {
        if (mode == LivePolicy.MODE_AUTO) sp.edit().remove(APP_MODE_PREFIX + pkg).apply()
        else sp.edit().putInt(APP_MODE_PREFIX + pkg, mode).apply()
    }
    fun appModeCount(mode: Int) = sp.all.count { (k, v) -> k.startsWith(APP_MODE_PREFIX) && v == mode }

    /** Letzte Ideen-Aufnahme (für "Letzte Idee anhören"). */
    val lastRecordingUri get() = sp.getString(LAST_REC_URI, null)
    val lastRecordingMs get() = sp.getLong(LAST_REC_MS, 0L)
    val lastRecordingAt get() = sp.getLong(LAST_REC_AT, 0L)
    fun putLastRecording(uri: String, durationMs: Long, at: Long) =
        sp.edit().putString(LAST_REC_URI, uri).putLong(LAST_REC_MS, durationMs).putLong(LAST_REC_AT, at).apply()

    /** Selbst gewählter Einstieg für "Notiz" (Intent als URI), null = automatisch. */
    val notesChoice get() = sp.getString(NOTES_CHOICE, null)
    val notesChoiceLabel get() = sp.getString(NOTES_CHOICE_LABEL, null)
    fun setNotesChoice(uri: String?, label: String?) {
        val e = sp.edit()
        if (uri == null) e.remove(NOTES_CHOICE).remove(NOTES_CHOICE_LABEL)
        else e.putString(NOTES_CHOICE, uri).putString(NOTES_CHOICE_LABEL, label)
        e.apply()
    }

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
        const val SHOW_QUICK = "show_quick"
        const val APP_MODE_PREFIX = "app_mode_"
        const val LAST_REC_URI = "last_rec_uri"
        const val LAST_REC_MS = "last_rec_ms"
        const val LAST_REC_AT = "last_rec_at"
        const val STACK_NOTIFICATIONS = "stack_notifications"
        const val NOTES_CHOICE = "notes_choice"
        const val VOLUME_ISLAND = "volume_island"
        const val SHOW_UNLOCK = "show_unlock"
        const val NOTES_CHOICE_LABEL = "notes_choice_label"
        const val DEFAULT_WIDTH = 74
        const val DEFAULT_HEIGHT = 32
    }
}
