package com.dynamicinsel.app

/**
 * Liest aus den Texten einer Navigations-Benachrichtigung die Route heraus.
 *
 * Navigations-Apps haben kein gemeinsames Format: Google Maps schreibt z. B. die Entfernung in den
 * Titel („300 m“) und den Hinweis in den Text („Rechts abbiegen auf Hauptstraße“), Ankunft und Restzeit
 * in den Untertitel („12 Min. · 3,4 km · Ankunft 14:32“). Bahn-Apps wie der DB Navigator nennen Zug,
 * nächsten Halt, Gleis und Verspätung. Darum wird hier nach Mustern gesucht statt nach festen Feldern.
 */
object NavParser {
    /** Apps, deren laufende Meldung immer eine Route ist. */
    val NAV_PACKAGES = setOf(
        "com.google.android.apps.maps",
        "com.waze",
        "com.here.app.maps",
        "com.sygic.aura",
        "net.osmand", "net.osmand.plus",
        "app.organicmaps",
        "com.mapswithme.maps.pro",
        "com.tomtom.gplay.navapp",
        "com.citymapper.app.release",
    )

    /** Bahn- und Nahverkehrs-Apps. */
    val TRANSIT_PACKAGES = setOf(
        "de.hafas.android.db",          // DB Navigator
        "de.bahn.dbnavigator",
        "de.hafas.android.vbb",
        "de.mvg.mvgapp",
        "de.hvv.hvvapp",
        "de.rmv.rmvapp",
        "de.hafas.android.vrr",
        "ch.sbb.mobile.android.b2c",
        "at.oebb.ts",
        "de.schildbach.oeffi",
        "com.trainline.android",
    )

    private const val NUM = """\d+(?:[.,]\d+)?"""
    private val DIST = Regex("""(?<![\d:])($NUM)\s?(km|m|mi|ft|yd)\b""", RegexOption.IGNORE_CASE)
    private val DIST_ONLY = Regex("""^\s*(?:in\s+)?$NUM\s?(?:km|m|mi|ft|yd)\s*$""", RegexOption.IGNORE_CASE)
    private val LEADING_DIST = Regex("""^\s*(?:in\s+)?$NUM\s?(?:km|m|mi|ft|yd)\b\s*[,·:–-]?\s*""", RegexOption.IGNORE_CASE)
    private val TIME = Regex("""(?<!\d)([01]?\d|2[0-3]):([0-5]\d)(?!\d)(\s?(?:AM|PM|Uhr))?""", RegexOption.IGNORE_CASE)
    private val ETA = Regex(
        """\b(?:Ankunft|an|ETA|arrival|arrive[sd]?)\b\s*(?:um|at)?\s*:?\s*((?:[01]?\d|2[0-3]):[0-5]\d(?:\s?(?:AM|PM))?)""",
        RegexOption.IGNORE_CASE,
    )
    private val REMAINING = Regex(
        """(?<![\d:])(\d+\s?(?:Std\.?|h|hr|hrs)\.?\s*)?\d+\s?(?:Min\.?|min\.?|mins?)(?!\w)""",
        RegexOption.IGNORE_CASE,
    )
    private val REMAINING_HOURS = Regex("""(?<![\d:])\d+\s?(?:Std\.?|hr|hrs)(?!\w)""", RegexOption.IGNORE_CASE)
    private val PLATFORM = Regex("""\b(?:Gleis|Gl\.|Bahnsteig|Steig|Platform|Track)\s*([0-9]{1,3}[a-zA-Z]?(?:[-–/][0-9]{1,3}[a-zA-Z]?)?)(?![a-zA-Z])""", RegexOption.IGNORE_CASE)
    private val DELAY = Regex("""(?<![\d\w])\+\s?(\d{1,3})(?![\d:])""")
    private val NEXT_STOP = Regex(
        """(?:Nächster Halt|Nächste Haltestelle|Next stop|Nächster Bahnhof|Umstieg in|Change at|Ausstieg(?:\s+in)?)\s*:?\s*(.+?)(?=\s*(?:\(|,|·|\||–|\bum\b|\bat\b|(?:[01]?\d|2[0-3]):[0-5]\d|\bGleis\b|\bGl\.|\bPlatform\b|$))""",
        RegexOption.IGNORE_CASE,
    )
    private val TRAIN = Regex(
        """\b(?:ICE|IC|EC|ECE|RJX?|NJ|FLX|RE|RB|IRE|MEX|S\s?\d{1,2}|U\s?\d{1,2}|STR|Tram|Bus|Zug|Gleis|Umstieg|Nächster Halt|Haltestelle|Train|Next stop)\b""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * @param pkg Paket der App
     * @param title Titel der Benachrichtigung
     * @param text Text (bei Maps der Abbiegehinweis)
     * @param extra Untertitel, Info-Text usw. (Ankunft, Restzeit)
     * @param shortCritical Kurzwert für Statusleisten-Chips (Android 16, z. B. „300 m“)
     */
    fun parse(pkg: String, title: String, text: String, extra: List<String?> = emptyList(), shortCritical: String? = null): NavInfo {
        val more = extra.filterNotNull().map { it.trim() }.filter { it.isNotEmpty() && it != title && it != text }
        val all = (listOf(title, text) + more).filter { it.isNotBlank() }
        val joined = all.joinToString(" · ")
        val transit = pkg in TRANSIT_PACKAGES ||
            (pkg !in NAV_PACKAGES && (TRAIN.containsMatchIn(title) || TRAIN.containsMatchIn(text)))
        return if (transit) parseTransit(title, text, more, joined) else parseRoute(title, text, more, shortCritical)
    }

    private fun parseRoute(title: String, text: String, more: List<String>, shortCritical: String?): NavInfo {
        // Entfernung bis zum nächsten Manöver: Kurzwert > Titel > Text
        val distance = listOfNotNull(shortCritical, title, text)
            .firstNotNullOfOrNull { s -> DIST.find(s)?.let { clean(it.value) } }
        // Der Hinweis ist der Teil, der nicht nur aus der Entfernung besteht.
        val instruction = when {
            DIST_ONLY.matches(title) -> text
            text.isNotBlank() && DIST.find(title) != null && !DIST.containsMatchIn(text) &&
                LEADING_DIST.replace(title, "").isBlank() -> text
            else -> title
        }.let { LEADING_DIST.replace(it, "").trim() }.ifBlank { text.ifBlank { title } }
        // Ankunft/Restzeit/Strecke stehen meist im Untertitel; sonst im Text, wenn der Titel der Hinweis ist.
        val summarySrc = if (more.isNotEmpty()) more else listOf(if (instruction == text) "" else text).filter { it.isNotBlank() }
        val src = summarySrc.joinToString(" · ")
        val eta = ETA.find(src)?.groupValues?.get(1) ?: TIME.find(src)?.value?.trim()
        val remaining = REMAINING.find(src)?.value?.trim()?.let(::clean)
            ?: REMAINING_HOURS.find(src)?.value?.trim()
        val routeDistance = DIST.find(src)?.let { clean(it.value) }
        return NavInfo(
            transit = false, distance = distance, instruction = instruction.trim(), detail = null,
            eta = eta, remaining = remaining, routeDistance = routeDistance, platform = null, delay = null,
        )
    }

    private fun parseTransit(title: String, text: String, more: List<String>, joined: String): NavInfo {
        val nextStop = NEXT_STOP.find(joined)?.groupValues?.get(1)?.trim()?.trimEnd('.', ':')
        val platform = PLATFORM.find(joined)?.groupValues?.get(1)?.trim()?.let { "Gleis $it" }
        val delay = DELAY.find(joined)?.groupValues?.get(1)?.let { "+$it" }
        val eta = ETA.find(joined)?.groupValues?.get(1) ?: TIME.find(text)?.value?.trim()
            ?: more.firstNotNullOfOrNull { TIME.find(it)?.value?.trim() } ?: TIME.find(title)?.value?.trim()
        val remaining = REMAINING.find(joined)?.value?.trim()?.let(::clean)
        val detail = when {
            nextStop != null -> "Nächster Halt: $nextStop"
            text.isNotBlank() -> text
            else -> null
        }
        return NavInfo(
            transit = true, distance = null, instruction = title.ifBlank { text }.trim(), detail = detail,
            eta = eta, remaining = remaining, routeDistance = null, platform = platform, delay = delay,
        )
    }

    /** „300m“ → „300 m“, „12min“ → „12 min“. */
    private fun clean(s: String): String =
        s.trim().replace(Regex("""(\d)([a-zA-Z])"""), "$1 $2").replace(Regex("""\s+"""), " ")
}
