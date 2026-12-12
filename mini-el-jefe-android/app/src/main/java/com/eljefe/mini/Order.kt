package com.eljefe.mini

/** Was El Jefe tun soll: eine Adresse durchkriechen oder ein Thema im Netz suchen. */
data class Order(
    val text: String,
    /** Startadresse, falls eine genannt wurde. */
    val startUrl: String?,
    /** Wonach gesucht bzw. worauf beim Lesen geachtet wird. */
    val topic: String,
) {
    val keywords: List<String> get() = Keywords.of(topic.ifBlank { text })

    companion object {
        private val URL = Regex("""(?i)\b((?:https?://)?(?:[a-z0-9-]+\.)+[a-z]{2,24}(?:/[^\s]*)?)""")
        private val PREFIX = Regex(
            """(?i)^\s*(?:bitte\s+)?(?:(?:such(?:e)?|find(?:e)?|recherchier(?:e)?|crawl(?:e)?|lies|lese|öffne|oeffne|durchsuch(?:e)?|schau|guck)\s*(?:mal\s+)?(?:im\s+netz\s+|im\s+internet\s+|online\s+)?(?:nach|über|ueber|zu|zum|zur|auf|bei|in|mir)?\s*)""",
        )

        fun parse(raw: String): Order {
            val text = raw.trim().trimEnd('.', '!', '?')
            val urlMatch = URL.findAll(text).map { it.groupValues[1] }
                .firstOrNull { looksLikeUrl(it) }
            val startUrl = urlMatch?.let { normalizeUrl(it.trimEnd('.', ',', ')', '!')) }
            var topic = text
            if (urlMatch != null) topic = topic.replace(urlMatch, " ")
            topic = topic.replace(PREFIX, "")
                .replace(Regex("""(?i)\b(was gibt es neues|was gibts neues|was steht|neuigkeiten)\b"""), " ")
                .replace(Regex("""\s+"""), " ").trim()
                .trim(',', '.', ':', ' ')
            return Order(text, startUrl, topic)
        }

        private fun looksLikeUrl(s: String): Boolean {
            if (s.startsWith("http", ignoreCase = true)) return true
            // "z.B." oder "u.a." sind keine Adressen
            val host = s.substringBefore('/')
            val tld = host.substringAfterLast('.')
            return host.count { it == '.' } >= 1 && tld.length >= 2 &&
                host.substringBefore('.').length >= 2 && tld.all { it.isLetter() }
        }

        fun normalizeUrl(s: String): String =
            if (s.startsWith("http://", true) || s.startsWith("https://", true)) s else "https://$s"
    }
}

object Keywords {
    private val STOP = setOf(
        "der", "die", "das", "den", "dem", "des", "ein", "eine", "einer", "eines", "einem", "einen",
        "und", "oder", "aber", "mit", "von", "vom", "für", "fuer", "auf", "aus", "bei", "nach", "über", "ueber",
        "zu", "zum", "zur", "im", "in", "an", "am", "ist", "sind", "war", "wie", "was", "wer", "wo", "wann",
        "warum", "welche", "welcher", "welches", "gibt", "es", "neues", "mir", "mich", "bitte", "mal", "alles",
        "the", "of", "and", "to", "a", "is", "for", "on", "what", "how", "aktuell", "aktuelle", "heute",
    )

    fun of(text: String): List<String> =
        text.lowercase().split(Regex("""[^\p{L}\p{N}]+"""))
            .filter { it.length >= 3 && it !in STOP }
            .distinct()

    /** Wortstamm grob über die ersten Buchstaben, damit "Akkus" auch "Akku" findet. */
    fun stem(w: String): String = if (w.length > 6) w.take(6) else w
}
