package com.dynamicinsel.app

/**
 * Erkennt Lieferungen (Essen, Lebensmittel, Pakete) und Fahrdienste in laufenden Benachrichtigungen
 * und liest Stand, Restzeit und Ankunft heraus. Die Apps haben kein gemeinsames Format, daher Muster.
 */
object TripParser {
    /** Fahrdienste. */
    val RIDE_PACKAGES = setOf(
        "com.ubercab",
        "ee.mtakso.client",          // Bolt
        "taxi.android.client",       // FREE NOW
        "com.lyft.android",
        "com.taxi.eu",               // taxi.eu
        "com.cabify.rider",
    )

    /** Lieferdienste. */
    val DELIVERY_PACKAGES = setOf(
        "com.ubercab.eats",
        "com.yopeso.lieferando",     // Lieferando
        "com.takeaway.android",
        "com.wolt.android",
        "com.bolt.deliveryclient",   // Bolt Food
        "com.dd.doordash",
        "com.deliveroo.orderapp",
        "com.grubhub.android",
        "de.dhl.paket",
        "com.amazon.mShop.android.shopping",
        "com.goflink.android",
        "com.getir",
    )

    private val DELIVERY_WORDS = Regex(
        """\b(?:Bestellung|Essen|Lieferung|Liefer\w*|Paket|Sendung|Kurier\w*|Zusteller\w*|Einkauf|order|food|delivery|package|parcel|courier)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val RIDE_WORDS = Regex(
        """\b(?:Fahrer\w*|Fahrt|Taxi|Abholort|Abholung|driver|ride|trip|pickup|pick-up)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val MINUTES = Regex(
        """(?<![\d:])(\d{1,3}\s?[–-]\s?)?\d{1,3}\s?(?:Min\.?|min\.?|mins?|Minuten|minutes)(?!\w)""",
        RegexOption.IGNORE_CASE,
    )
    private val TIME = Regex("""(?<![\d:])((?:[01]?\d|2[0-3]):[0-5]\d)(?:\s?(AM|PM))?(?![\d:])""", RegexOption.IGNORE_CASE)
    private val TIME_RANGE = Regex("""(?<![\d:])((?:[01]?\d|2[0-3]):[0-5]\d)\s?[–-]\s?((?:[01]?\d|2[0-3]):[0-5]\d)(?![\d:])""")

    private fun words(vararg w: String) = Regex(w.joinToString("|"), RegexOption.IGNORE_CASE)

    /** Stufen von hinten nach vorn prüfen: „ist da“ schlägt „unterwegs“. */
    private val DELIVERY_STAGES = listOf(
        3 to words("angekommen", "ist da\\b", "sind da\\b", "geliefert", "zugestellt", "vor der Tür", "\\barrived", "delivered", "is here", "at your door"),
        2 to words("unterwegs", "auf dem Weg", "abgeholt", "in Zustellung", "wird geliefert", "wird zugestellt", "on the way", "on its way", "picked up", "out for delivery", "heading to you"),
        1 to words("zubereit", "vorbereit", "in der Küche", "wird gepackt", "gekocht", "preparing", "being prepared", "packing", "cooking"),
        0 to words("bestätigt", "angenommen", "eingegangen", "bestellt", "confirmed", "received", "order placed"),
    )
    private val RIDE_STAGES = listOf(
        3 to words("zum Ziel", "Fahrt läuft", "Fahrt hat begonnen", "on trip", "heading to your destination", "en route to", "Ankunft am Ziel"),
        2 to words("ist da\\b", "wartet", "angekommen", "\\barrived", "is here", "waiting"),
        1 to words("unterwegs", "auf dem Weg", "kommt in", "ist in \\d", "holt dich", "on the way", "arriving", "is coming", "en route", "in \\d+ ?min"),
        0 to words("sucht", "Suche", "gesucht", "finding", "looking for", "requesting", "matching", "gebucht", "booked", "bestätigt", "confirmed"),
    )

    /**
     * @return null, wenn die Meldung nicht nach Lieferung oder Fahrt aussieht.
     */
    fun parse(pkg: String, title: String, text: String, extra: List<String?> = emptyList()): TripInfo? {
        val more = extra.filterNotNull().map { it.trim() }.filter { it.isNotEmpty() && it != title && it != text }
        val all = (listOf(title, text) + more).filter { it.isNotBlank() }.joinToString(" · ")
        if (all.isBlank()) return null
        val knownRide = pkg in RIDE_PACKAGES
        val knownDelivery = pkg in DELIVERY_PACKAGES
        val delivery = DELIVERY_WORDS.containsMatchIn(all)
        val rideWords = RIDE_WORDS.containsMatchIn(all)
        val ride = knownRide || (!knownDelivery && !delivery && rideWords)

        val minutes = MINUTES.find(all)?.value?.let(::clean)
        val range = TIME_RANGE.find(all)
        val eta = range?.let { "${it.groupValues[1]}–${it.groupValues[2]}" }
            ?: TIME.find(all)?.let { m -> m.groupValues[1] + (m.groupValues[2].takeIf { it.isNotEmpty() }?.let { " ${it.uppercase()}" } ?: "") }
        val stage = (if (ride) RIDE_STAGES else DELIVERY_STAGES)
            .firstOrNull { (_, re) -> re.containsMatchIn(all) }?.first ?: -1

        // Unbekannte Apps nur, wenn es klar nach Lieferung/Fahrt aussieht.
        if (!knownRide && !knownDelivery) {
            if (!(delivery || rideWords)) return null
            if (minutes == null && eta == null && stage < 0) return null
        }
        val status = title.ifBlank { text }.trim()
        val detail = (if (title.isNotBlank()) text else "").trim().ifBlank { more.firstOrNull() }
        return TripInfo(ride = ride, status = status, detail = detail?.takeIf { it != status }, minutes = minutes, eta = eta, stage = stage)
    }

    /** „12min“ → „12 min“, „10-15 Min“ → „10–15 Min“. */
    private fun clean(s: String): String = s.trim()
        .replace(Regex("""\s?[–-]\s?"""), "–")
        .replace(Regex("""(\d)([a-zA-Z])"""), "$1 $2")
        .replace(Regex("""\s+"""), " ")
}
