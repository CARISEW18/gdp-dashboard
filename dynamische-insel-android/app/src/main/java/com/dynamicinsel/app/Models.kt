package com.dynamicinsel.app

import android.app.PendingIntent
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.media.session.MediaController
import android.os.SystemClock

/** Aktuell laufende Musik / Medien-Wiedergabe. */
class MediaInfo(
    val pkg: String,
    val appLabel: String,
    val appIcon: Drawable?,
    val title: String,
    val artist: String,
    val art: Bitmap?,
    val accent: Int,
    val playing: Boolean,
    val position: Long,
    val positionTime: Long,
    val speed: Float,
    val duration: Long,
    val canSeek: Boolean,
    val controller: MediaController?,
) {
    fun currentPosition(): Long {
        var p = position
        if (playing && position >= 0) p += ((SystemClock.elapsedRealtime() - positionTime) * speed).toLong()
        if (duration > 0) p = p.coerceIn(0, duration)
        return p.coerceAtLeast(0)
    }
}

class ActionInfo(
    val title: String,
    val tone: Int,
    val intent: PendingIntent?,
    val local: (() -> Unit)? = null,
) {
    companion object {
        const val NEUTRAL = 0
        const val POSITIVE = 1
        const val NEGATIVE = 2
    }
}

enum class LiveKind { CALL_INCOMING, CALL, CHRONO, GENERIC, PROGRESS, RECORDING }

/** Eine laufende "Live-Aktivität": Anruf, Timer, Stoppuhr, Navigation, Download … */
class LiveInfo(
    val key: String,
    val pkg: String,
    val kind: LiveKind,
    val appLabel: String,
    val appIcon: Drawable?,
    val smallIcon: Drawable?,
    val bigIcon: Drawable?,
    val title: String,
    val text: String,
    val shortText: String?,
    val color: Int,
    val chrono: Boolean,
    val chronoBase: Long,
    val countDown: Boolean,
    val progress: Int,
    val progressMax: Int,
    val indeterminate: Boolean,
    val actions: List<ActionInfo>,
    val contentIntent: PendingIntent?,
    val priority: Int,
) {
    val hasProgress get() = progressMax > 0 || indeterminate
}

/** Eine Benachrichtigung: kurz ausgeklappt (neu) und im Stapel der Insel. */
class NoticeInfo(
    val key: String,
    val pkg: String,
    val appLabel: String,
    val icon: Drawable?,
    val iconIsPerson: Boolean,
    val title: String,
    val text: String,
    val contentIntent: PendingIntent?,
    val autoCancel: Boolean,
    val local: (() -> Unit)? = null,
    /** Eigene Aktivität, die beim Antippen gestartet wird (z. B. Aufnahme anhören). */
    val launch: Intent? = null,
    val postTime: Long = System.currentTimeMillis(),
    /** Inhalt ist privat → auf dem Sperrbildschirm nur [publicTitle]/[publicText] zeigen. */
    val sensitive: Boolean = false,
    val publicTitle: String? = null,
    val publicText: String? = null,
    /** App-Symbol (für den Sperrbildschirm, wenn [icon] ein Kontaktbild ist). */
    val appIcon: Drawable? = null,
) {
    /** Version für den Sperrbildschirm (wird einmal erzeugt und dann wiederverwendet). */
    val masked: NoticeInfo by lazy {
        if (!sensitive) this else NoticeInfo(
            key = key, pkg = pkg, appLabel = appLabel, icon = appIcon ?: icon.takeUnless { iconIsPerson },
            iconIsPerson = false, title = publicTitle?.ifBlank { null } ?: "Neue Benachrichtigung",
            text = publicText?.takeUnless { it.isBlank() || it == "Neue Benachrichtigung" } ?: "Zum Anzeigen entsperren",
            contentIntent = contentIntent,
            autoCancel = autoCancel, local = local, launch = launch, postTime = postTime,
        )
    }
}

/** Was in der Insel gerade zu sehen ist. */
sealed interface Content {
    data object Idle : Content
    class Media(val m: MediaInfo) : Content
    class Live(val l: LiveInfo) : Content
    class Charging(val level: Int) : Content
    class Ringer(val mode: Int) : Content
    class Notice(val n: NoticeInfo) : Content

    /** Alle Benachrichtigungen aus der Leiste, neueste zuerst (gestapelt in der Insel). */
    class Notices(val list: List<NoticeInfo>) : Content {
        val newest: NoticeInfo get() = list.first()
    }

    /** Schnellzugriff in der leeren Insel: Notiz & Sprachaufnahme. */
    data object Quick : Content

    /** Mehrere gleichzeitige Aktivitäten (z. B. Musik + Timer), wichtigste zuerst. */
    class Stack(val items: List<Content>) : Content {
        val main: Content get() = items.first()
    }

    /** Gleicher "Platz" → kein Überblenden, nur Aktualisieren. */
    fun sameSlot(o: Content): Boolean = when (this) {
        is Idle -> o is Idle
        is Media -> o is Media && o.m.pkg == m.pkg
        is Live -> o is Live && o.l.key == l.key
        is Charging -> o is Charging
        is Ringer -> o is Ringer
        is Notice -> o is Notice && o.n.key == n.key
        is Notices -> o is Notices
        is Quick -> o is Quick
        is Stack -> o is Stack && o.main.sameSlot(main)
    }
}
