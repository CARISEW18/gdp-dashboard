package com.dynamicinsel.app

import android.app.NotificationManager

/**
 * Entscheidet, ob eine laufende Benachrichtigung als Live-Aktivität in die Insel kommt.
 * Pro App einstellbar: automatisch (Standard), immer zeigen oder aus.
 */
object LivePolicy {
    const val MODE_AUTO = 0
    const val MODE_ALWAYS = 1
    const val MODE_OFF = 2

    /** Kategorien, die "gerade passiert etwas" bedeuten (Training, Standort teilen, Lieferung …). */
    private val LIVE_CATEGORIES = setOf("workout", "location_sharing", "stopwatch", "navigation", "progress", "alarm", "event")
    /** Kategorien für Hintergrunddienste – die stören in der Insel nur. */
    private val QUIET_CATEGORIES = setOf("service", "sys", "status", "recommendation", "transport", "err")

    class Input(
        val ongoing: Boolean,
        val chrono: Boolean,
        val promoted: Boolean,
        val category: String?,
        val progressMax: Int,
        val indeterminate: Boolean,
        val isCall: Boolean,
        val incoming: Boolean,
        val importance: Int,
        val hasTitle: Boolean,
        val systemApp: Boolean,
        val mode: Int,
        /** Bekannte Navigations- oder Bahn-App (Maps, Waze, DB Navigator …). */
        val navApp: Boolean = false,
    )

    fun kind(i: Input): LiveKind? {
        if (i.mode == MODE_OFF) return null
        return when {
            i.incoming -> LiveKind.CALL_INCOMING
            i.isCall && i.ongoing -> LiveKind.CALL
            !i.ongoing -> null
            i.category == "navigation" -> LiveKind.NAVIGATION
            i.navApp && i.hasTitle && i.category !in QUIET_CATEGORIES -> LiveKind.NAVIGATION
            i.chrono -> LiveKind.CHRONO
            i.promoted -> LiveKind.GENERIC
            i.progressMax > 0 || (i.indeterminate && i.category == "progress") -> LiveKind.PROGRESS
            !i.hasTitle -> null
            i.mode == MODE_ALWAYS -> LiveKind.GENERIC
            i.category in QUIET_CATEGORIES -> null
            i.category in LIVE_CATEGORIES -> LiveKind.GENERIC
            // Jede andere App, die eine sichtbare laufende Meldung zeigt (Lieferung, Fahrt, Spielstand …)
            !i.systemApp && i.importance >= NotificationManager.IMPORTANCE_DEFAULT -> LiveKind.GENERIC
            else -> null
        }
    }

    /** Priorität des Benachrichtigungs-Stapels: über pausierter Musik, unter Downloads. */
    const val NOTIFICATIONS_PRIORITY = 45

    /**
     * Kommt eine (nicht laufende) Benachrichtigung in den Stapel der Insel? Ja für alles, was in der
     * Benachrichtigungsleiste steht und sich wegwischen lässt – außer Musik-Playern, Gruppen-
     * Zusammenfassungen (deren Einzelmeldungen kommen schon) und Apps, die auf „Aus“ stehen.
     */
    fun stackable(
        clearable: Boolean,
        ongoing: Boolean,
        groupSummary: Boolean,
        media: Boolean,
        importance: Int,
        hasContent: Boolean,
        suspended: Boolean,
        mode: Int,
    ): Boolean = mode != MODE_OFF && clearable && !ongoing && !groupSummary && !media && !suspended &&
        hasContent && importance > NotificationManager.IMPORTANCE_NONE

    fun priority(kind: LiveKind, explicit: Boolean): Int = when (kind) {
        LiveKind.CALL_INCOMING -> 100
        LiveKind.RECORDING -> 95
        LiveKind.CALL -> 90
        LiveKind.CHRONO -> 80
        LiveKind.NAVIGATION -> 75
        LiveKind.TRIP -> 72
        LiveKind.GENERIC -> if (explicit) 70 else 65
        LiveKind.PROGRESS -> 50
    }
}
