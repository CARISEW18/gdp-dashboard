package com.eljefe.mini

import java.time.DayOfWeek
import java.time.LocalDate

/** Alles, was El Jefe nach dem Aufwecken tun kann. */
sealed class Command {
    data class Web(val order: Order) : Command()
    data class OpenApp(val name: String) : Command()
    data class Alarm(val hour: Int, val minute: Int, val label: String?) : Command()
    data class Timer(val seconds: Int) : Command()
    data class Torch(val on: Boolean) : Command()
    data object Battery : Command()
    data class Agenda(val day: LocalDate) : Command()
    data class AddEvent(val title: String, val day: LocalDate, val hour: Int, val minute: Int) : Command()
    data class Call(val name: String) : Command()
    data class Sms(val name: String, val text: String) : Command()
    data class FindFiles(val query: String, val extension: String?) : Command()
    data class Photos(val day: LocalDate) : Command()
    data object CleanDownloads : Command()
    data object SortMail : Command()
    data object NewMail : Command()
    /** Freie Aufgabe auf dem Bildschirm, optional in einer bestimmten App. */
    data class Control(val goal: String, val app: String?) : Command()
    data class Tap(val label: String) : Command()
    data class Navigate(val action: String) : Command() // zurück, home, runter, hoch
    data object Help : Command()
}

/**
 * Ordnet einen Auftrag (getippt oder gesprochen, Deutsch) einem Befehl zu.
 * Feste Regeln statt KI: schnell, offline und vorhersehbar. Was nichts davon ist, wird eine Websuche.
 */
object Router {

    fun route(raw: String, today: LocalDate = LocalDate.now()): Command {
        val text = raw.trim().trimEnd('.', '!', '?')
        val t = norm(text)

        if (t in setOf("hilfe", "was kannst du", "befehle", "was kannst du alles")) return Command.Help

        // ---- E-Mail ----
        if (Regex("""\b(sortier\w*|aufraeum\w*|ordne\w*|raeum\w*)\b.*\b(e ?mails?|mails?|posteingang|gmail|postfach)\b""").containsMatchIn(t) ||
            Regex("""\b(e ?mails?|mails?|posteingang|postfach)\b.*\b(sortier\w*|aufraeum\w*|ordnen)\b""").containsMatchIn(t)
        ) return Command.SortMail
        if (Regex("""\b(neue|ungelesene|meine|habe ich)\b.*\b(e ?mails?|mails?|nachrichten im postfach)\b|^(e ?mails?|mails?|posteingang)$""").containsMatchIn(t))
            return Command.NewMail

        // ---- Wecker & Timer ----
        Regex("""\b(wecker|weck mich|wecke mich|alarm)\b""").find(t)?.let {
            parseTime(t)?.let { (h, m) -> return Command.Alarm(h, m, null) }
        }
        if (Regex("""\btimer\b|\bstoppuhr\b|\berinnere mich in\b""").containsMatchIn(t)) {
            parseDuration(t)?.let { return Command.Timer(it) }
        }

        // ---- Taschenlampe & Akku ----
        if (Regex("""\b(taschenlampe|licht|lampe|blitz)\b""").containsMatchIn(t) && !t.contains("wetter")) {
            return Command.Torch(!Regex("""\b(aus|ausschalten|ab|off)\b""").containsMatchIn(t))
        }
        if (Regex("""\b(akku|batterie|ladestand|akkustand)\b""").containsMatchIn(t) && !Regex("""\b(tipps?|sparen|neu|kaufen|test)\b""").containsMatchIn(t))
            return Command.Battery

        // ---- Kalender ----
        Regex("""^(?:trag\w*|termin|erstell\w*|neuer termin|plan\w*)\b(.*)""").find(t)?.let { m ->
            val time = parseTime(t)
            val day = parseDay(t, today)
            if (time != null && (day != null || t.contains("termin") || t.endsWith("ein"))) {
                val title = eventTitle(text)
                if (title.isNotBlank()) return Command.AddEvent(title, day ?: today, time.first, time.second)
            }
        }
        if (Regex("""\b(termine?|kalender|was steht|was habe ich|was hab ich|plan fuer)\b""").containsMatchIn(t) &&
            !Regex("""\b(trag|erstell)\w*\b""").containsMatchIn(t)
        ) {
            return Command.Agenda(parseDay(t, today) ?: today)
        }

        // ---- Anrufen & SMS ----
        Regex("""^(?:ruf|rufe|anrufen|call)\s+(.+?)(?:\s+an)?$""").find(t)?.let {
            return Command.Call(original(text, it.groupValues[1]))
        }
        val smsRx = Regex("""^(?:sms|schreib\w*|nachricht)\s+(?:eine?\s+)?(?:sms\s+|nachricht\s+)?an\s+""")
        (Regex(smsRx.pattern + """([^\s:,]+(?:\s+[^\s:,]+)?)\s*[:,]\s*(.+)$""").find(text.lowercase())
            ?: Regex(smsRx.pattern + """([^\s:,]+)\s+(.+)$""").find(text.lowercase()))?.let {
            val name = original(text, it.groupValues[1])
            val body = text.substring(text.lowercase().indexOf(it.groupValues[2]))
            return Command.Sms(name, body)
        }

        // ---- Dateien & Fotos ----
        if (Regex("""\b(fotos?|bilder|aufnahmen)\b""").containsMatchIn(t) && Regex("""\b(zeig\w*|von|vom|heute|gestern|letzte)\b""").containsMatchIn(t) &&
            !Regex("""\b(such\w*|finde?)\b.*\b(im netz|internet|online)\b""").containsMatchIn(t)
        ) {
            return Command.Photos(parseDay(t, today) ?: today)
        }
        if (Regex("""\b(download\w*|downloads ordner)\b""").containsMatchIn(t) && Regex("""\b(aufraeum\w*|räum\w*|ausmist\w*|loesch\w*|leer\w*)\b""").containsMatchIn(t))
            return Command.CleanDownloads
        Regex("""^(?:finde?|such\w*|wo ist|wo liegt|zeig\w*)\s+(?:mir\s+)?(?:die\s+|das\s+|den\s+|meine?n?\s+)?(datei|dokument|pdf|bild|foto|video|word|excel|tabelle)\w*\s*(.*)$""").find(t)?.let { m ->
            val ext = when (m.groupValues[1]) {
                "pdf" -> "pdf"; "word" -> "docx"; "excel", "tabelle" -> "xlsx"; else -> null
            }
            val q = m.groupValues[2].replace(Regex("""^(von|vom|zu|zur|zum|ueber|mit|der|die|das)\s+"""), "").trim()
            return Command.FindFiles(original(text, q), ext)
        }
        Regex("""\b(pdf|datei)\b""").find(t)?.let {
            if (Regex("""^(finde?|wo ist|wo liegt)\b""").containsMatchIn(t)) {
                val q = t.replace(Regex("""^(finde?|wo ist|wo liegt)\s+"""), "").replace(Regex("""\b(das|die|den|meine?n?|pdf|datei)\b"""), "").trim()
                return Command.FindFiles(original(text, q), if (it.value == "pdf") "pdf" else null)
            }
        }

        // ---- Bildschirm steuern ----
        Regex("""^(?:tipp\w*|klick\w*|druecke?)\s+(?:auf\s+)?(.+)$""").find(t)?.let {
            return Command.Tap(original(text, it.groupValues[1]))
        }
        when {
            Regex("""^(geh\s+)?zurueck$""").matches(t) -> return Command.Navigate("back")
            Regex("""^(geh\s+)?(zum\s+)?(startbildschirm|home)$""").matches(t) -> return Command.Navigate("home")
            Regex("""^(scroll\w*|wisch\w*|blaetter\w*)\s+(nach\s+)?(unten|runter)$""").matches(t) -> return Command.Navigate("down")
            Regex("""^(scroll\w*|wisch\w*|blaetter\w*)\s+(nach\s+)?(oben|hoch|rauf)$""").matches(t) -> return Command.Navigate("up")
        }
        Regex("""^(?:steuer\w*|bedien\w*|mach|erledige?|automatisch)\s*(?:in|bei|mit)\s+(\S+(?:\s+\S+)?)\s*[:,]\s*(.+)$""").find(t)?.let {
            return Command.Control(original(text, it.groupValues[2]), original(text, it.groupValues[1]))
        }
        Regex("""^(?:steuer\w*|bedien\w*|erledige?)\s*[:,]?\s+(.+)$""").find(t)?.let {
            return Command.Control(original(text, it.groupValues[1]), null)
        }

        // ---- Apps öffnen ----
        Regex("""^(?:oeffne|öffne|starte?|start|mach)\s+(?:die\s+|mal\s+)?(?:app\s+)?(.+?)(?:\s+app)?(?:\s+auf)?$""").find(t)?.let {
            val name = it.groupValues[1]
            if (!Order.parse(name).let { o -> o.startUrl != null }) return Command.OpenApp(original(text, name))
        }

        return Command.Web(Order.parse(text))
    }

    // ---------- Hilfen ----------

    /** Kleinbuchstaben, Umlaute als ae/oe/ue, Satzzeichen weg. Doppelpunkt bleibt (Uhrzeiten). */
    fun norm(s: String): String = s.lowercase()
        .replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss")
        .replace(Regex("""[^\p{L}\p{N}:.\s-]"""), " ")
        .replace(Regex("""(?<!\d)\.|\.(?!\d)"""), " ")
        .replace(Regex("""\s+"""), " ").trim()

    /** Holt die Schreibweise (Groß/Klein, Umlaute) aus dem Original zurück. */
    private fun original(text: String, normalizedPart: String): String {
        if (normalizedPart.isBlank()) return ""
        val words = normalizedPart.split(' ').size
        val origWords = text.split(Regex("""\s+"""))
        for (i in origWords.indices) {
            val cand = origWords.drop(i).take(words).joinToString(" ").trim(',', '.', ':', '!', '?')
            if (norm(cand) == normalizedPart) return cand
        }
        return normalizedPart
    }

    private val NUMBER_WORDS = mapOf(
        "eins" to 1, "ein" to 1, "eine" to 1, "einer" to 1, "zwei" to 2, "drei" to 3, "vier" to 4, "fuenf" to 5,
        "sechs" to 6, "sieben" to 7, "acht" to 8, "neun" to 9, "zehn" to 10, "elf" to 11, "zwoelf" to 12,
        "fuenfzehn" to 15, "zwanzig" to 20, "dreissig" to 30, "halbe" to 30, "viertel" to 15,
    )

    private fun num(s: String): Int? = s.toIntOrNull() ?: NUMBER_WORDS[s]

    /** "um 7", "um 7:30", "7 uhr 15", "halb 8", "18.45 uhr" → (Stunde, Minute). */
    fun parseTime(t: String): Pair<Int, Int>? {
        Regex("""\bhalb\s+(\d{1,2}|\p{L}+)\b""").find(t)?.let { m ->
            val h = num(m.groupValues[1]) ?: return@let
            return ((h - 1 + 24) % 24) to 30
        }
        Regex("""\b(\d{1,2})[:.](\d{2})\b""").find(t)?.let { m ->
            val h = m.groupValues[1].toInt(); val min = m.groupValues[2].toInt()
            if (h < 24 && min < 60) return adjust(h, t) to min
        }
        Regex("""\b(\d{1,2}|\p{L}+)\s+uhr(?:\s+(\d{1,2}))?\b""").find(t)?.let { m ->
            val h = num(m.groupValues[1]) ?: return@let
            val min = m.groupValues[2].toIntOrNull() ?: 0
            if (h < 24 && min < 60) return adjust(h, t) to min
        }
        Regex("""\bum\s+(\d{1,2}|\p{L}+)\b""").find(t)?.let { m ->
            val h = num(m.groupValues[1]) ?: return@let
            if (h < 24) return adjust(h, t) to 0
        }
        return null
    }

    private fun adjust(h: Int, t: String): Int =
        if (h in 1..11 && Regex("""\b(abends?|nachmittags?|abend|nachmittag)\b""").containsMatchIn(t)) h + 12 else h

    /** "10 minuten", "eine stunde", "30 sekunden", "1,5 stunden" → Sekunden. */
    fun parseDuration(t: String): Int? {
        var total = 0
        var found = false
        Regex("""(\d+(?:[.,]\d+)?|\p{L}+)\s*(stunden?|std|h|minuten?|min|m|sekunden?|sek|s)\b""").findAll(t).forEach { m ->
            val n = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: num(m.groupValues[1])?.toDouble() ?: return@forEach
            val unit = m.groupValues[2]
            total += when {
                unit.startsWith("st") || unit == "h" -> (n * 3600).toInt()
                unit.startsWith("mi") || unit == "m" -> (n * 60).toInt()
                else -> n.toInt()
            }
            found = true
        }
        return if (found && total > 0) total else null
    }

    private val WEEKDAYS = mapOf(
        "montag" to DayOfWeek.MONDAY, "dienstag" to DayOfWeek.TUESDAY, "mittwoch" to DayOfWeek.WEDNESDAY,
        "donnerstag" to DayOfWeek.THURSDAY, "freitag" to DayOfWeek.FRIDAY, "samstag" to DayOfWeek.SATURDAY,
        "sonntag" to DayOfWeek.SUNDAY,
    )

    fun parseDay(t: String, today: LocalDate): LocalDate? {
        if (Regex("""\bvorgestern\b""").containsMatchIn(t)) return today.minusDays(2)
        if (Regex("""\bgestern\b""").containsMatchIn(t)) return today.minusDays(1)
        if (Regex("""\buebermorgen\b""").containsMatchIn(t)) return today.plusDays(2)
        if (Regex("""\bmorgen\b""").containsMatchIn(t)) return today.plusDays(1)
        if (Regex("""\bheute\b""").containsMatchIn(t)) return today
        Regex("""\b(\d{1,2})\.(\d{1,2})\.?(\d{2,4})?(?!\d)""").find(t)?.let { m ->
            val d = m.groupValues[1].toInt(); val mo = m.groupValues[2].toInt()
            val y = m.groupValues[3].toIntOrNull()?.let { if (it < 100) 2000 + it else it }
            if (d in 1..31 && mo in 1..12) return try {
                var date = LocalDate.of(y ?: today.year, mo, d)
                if (y == null && date.isBefore(today)) date = date.plusYears(1)
                date
            } catch (_: Exception) { null }
        }
        for ((name, dow) in WEEKDAYS) {
            if (Regex("""\b$name\b""").containsMatchIn(t)) {
                var d = today
                do { d = d.plusDays(1) } while (d.dayOfWeek != dow)
                return d
            }
        }
        return null
    }

    /** Aus "Trag Zahnarzt am Freitag um 10 Uhr ein" wird "Zahnarzt". */
    private fun eventTitle(text: String): String =
        text.replace(Regex("""(?i)^\s*(trag\w*|termin|erstell\w*|neuer termin|plan\w*)\s+(einen\s+)?(termin\s+)?(ein\s+)?(für\s+|fuer\s+)?"""), "")
            .replace(Regex("""(?i)\b(heute|morgen|übermorgen|uebermorgen|am\s+\S+|um\s+[\d:.]+(\s+uhr(\s+\d{1,2})?)?|\d{1,2}[:.]\d{2}(\s+uhr)?|\d{1,2}\s+uhr(\s+\d{1,2})?|halb\s+\S+|ein|in den kalender|im kalender|abends?|morgens|nachmittags?)\b"""), " ")
            .replace(Regex("""\s+"""), " ").trim(' ', ',', '.')
}
