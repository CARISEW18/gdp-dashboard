package com.dynamicinsel.app

import android.app.PendingIntent
import android.app.RemoteInput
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

enum class LiveKind { CALL_INCOMING, CALL, CHRONO, NAVIGATION, TRIP, GENERIC, PROGRESS, RECORDING }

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
    /** Nur bei [LiveKind.NAVIGATION]: Abbiegehinweis bzw. Zugfahrt. */
    val nav: NavInfo? = null,
    /** Nur bei [LiveKind.TRIP]: Lieferung oder Fahrdienst. */
    val trip: TripInfo? = null,
) {
    val hasProgress get() = progressMax > 0 || indeterminate
}

/**
 * Route einer laufenden Navigation (Auto/Fuß/Rad) oder Bahnfahrt, aus der Benachrichtigung gelesen.
 * Alle Texte so, wie die App sie liefert – fehlt etwas, bleibt das Feld leer.
 */
data class NavInfo(
    /** Bahn/Bus statt Abbiegehinweisen. */
    val transit: Boolean,
    /** Entfernung bis zum nächsten Manöver, z. B. „300 m“. */
    val distance: String?,
    /** Abbiegehinweis („Rechts abbiegen auf Hauptstraße“) bzw. Zug + Ziel („ICE 597 nach München Hbf“). */
    val instruction: String,
    /** Bahn: „Nächster Halt: Augsburg Hbf“. */
    val detail: String?,
    /** Ankunftszeit, z. B. „14:32“. */
    val eta: String?,
    /** Restzeit, z. B. „12 Min.“. */
    val remaining: String?,
    /** Reststrecke, z. B. „3,4 km“. */
    val routeDistance: String?,
    /** Bahn: „Gleis 7“. */
    val platform: String?,
    /** Bahn: Verspätung, z. B. „+5“. */
    val delay: String?,
    /** Pfeil des Manövers (Großes Bild der Benachrichtigung). */
    val arrow: Drawable? = null,
    /** Fortschritt der Route 0…1, oder < 0 wenn unbekannt. */
    val fraction: Float = -1f,
    /** Halte/Wegpunkte auf der Route (Position 0…1 + Farbe, 0 = Standard). */
    val stops: List<Mark> = emptyList(),
    /** Abschnitte der Route (Länge 0…1 + Farbe), z. B. Verkehrslage oder Teilstrecken. */
    val segments: List<Mark> = emptyList(),
    val tracker: Drawable? = null,
) {
    class Mark(val at: Float, val color: Int)

    /** Zeile unter dem Hinweis: „Ankunft 14:32 · 12 Min. · 3,4 km“. */
    val summary: String
        get() = listOfNotNull(eta?.let { "Ankunft $it" }, remaining, routeDistance).joinToString(" · ")

    /** Kurzer Wert für die kompakte Insel. */
    val compact: String?
        get() = if (transit) remaining ?: eta ?: platform else distance ?: remaining ?: eta
}

/**
 * Lieferung (Essen, Paket) oder Fahrt (Uber, Bolt, FREE NOW …) aus einer laufenden Benachrichtigung.
 */
data class TripInfo(
    /** Fahrdienst statt Lieferung. */
    val ride: Boolean,
    /** Stand in Worten, z. B. „Dein Essen ist unterwegs“. */
    val status: String,
    /** Zusatz, z. B. Fahrer und Kennzeichen. */
    val detail: String?,
    /** Restzeit, z. B. „12 Min.“ oder „10–15 Min.“. */
    val minutes: String?,
    /** Ankunftszeit, z. B. „14:32“. */
    val eta: String?,
    /** Schritt 0…3 (bestellt → zubereitet → unterwegs → angekommen), −1 = unbekannt. */
    val stage: Int,
    /** Fortschritt 0…1 aus der App (Android 16 ProgressStyle o. Ä.), < 0 = keiner. */
    val fraction: Float = -1f,
    val stops: List<NavInfo.Mark> = emptyList(),
    val segments: List<NavInfo.Mark> = emptyList(),
    val tracker: Drawable? = null,
) {
    val compact: String? get() = minutes ?: eta
    val stageLabels: List<String>
        get() = if (ride) listOf("Gebucht", "Anfahrt", "Abholung", "Fahrt")
        else listOf("Bestellt", "Zubereitung", "Unterwegs", "Da")
}

/** Antworten direkt aus der Insel (RemoteInput der Benachrichtigung, wie bei WhatsApp & Co.). */
class ReplyInfo(
    val intent: PendingIntent,
    val inputs: Array<RemoteInput>,
    val label: String,
)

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
    /** „Antworten“ direkt in der Insel. */
    val reply: ReplyInfo? = null,
    /** „Als gelesen markieren“ der App. */
    val markRead: PendingIntent? = null,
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
    /** Lautstärketasten: Balken in der Insel statt des Samsung-Reglers. */
    class Volume(val stream: Int, val level: Int, val max: Int) : Content
    /** Kurzes Schloss, das beim Entsperren aufgeht. */
    data object Unlock : Content
    /** Kurze Bestätigung, z. B. „Gesendet“ oder „Timer 10 Min.“. */
    class Toast(val text: String, val icon: Int, val color: Int) : Content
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
        is Volume -> o is Volume
        is Unlock -> o is Unlock
        is Toast -> o is Toast
        is Notice -> o is Notice && o.n.key == n.key
        is Notices -> o is Notices
        is Quick -> o is Quick
        is Stack -> o is Stack && o.main.sameSlot(main)
    }
}
