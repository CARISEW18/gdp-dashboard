package com.eljefe.mini

import java.text.Normalizer

/**
 * Erkennt den Geheimcode ("El Jefe") in getipptem oder gesprochenem Text
 * und trennt den Auftrag ab, der danach kommt.
 *
 * Gesprochen schreibt die Spracherkennung den Code oft anders
 * ("El Chefe", "el hefe", "Elle Jeffe"). Deshalb wird gesprochen
 * nach Klang verglichen, getippt dagegen genau (nur Groß-/Kleinschreibung,
 * Leer- und Satzzeichen sind egal).
 */
object SecretCode {

    data class Match(val order: String)

    /** Getippt: Code genau, danach optional der Auftrag ("El Jefe, wetter in Hamburg"). */
    fun matchTyped(input: String, code: String): Match? {
        val target = letters(code)
        if (target.isEmpty()) return null
        val words = splitWords(input)
        var joined = ""
        for (i in words.indices) {
            joined += letters(words[i])
            if (joined == target) return Match(rest(input, i + 1))
            if (joined.length >= target.length) break
        }
        return null
    }

    /** Gesprochen: der Code muss in den ersten Wörtern vorkommen, nach Klang verglichen. */
    fun matchSpoken(input: String, code: String): Match? {
        val target = sound(code)
        if (target.isEmpty()) return null
        val words = splitWords(input)
        val tolerance = maxOf(1, target.length / 4)
        for (start in 0 until minOf(4, words.size)) {
            var joined = ""
            for (end in start until minOf(words.size, start + 4)) {
                joined += sound(words[end])
                if (distance(joined, target) <= tolerance) {
                    // Gibt es mit einem Wort mehr einen noch besseren Treffer? ("El Che fe")
                    val next = if (end + 1 < words.size) joined + sound(words[end + 1]) else null
                    val take = if (next != null && distance(next, target) < distance(joined, target)) end + 1 else end
                    return Match(rest(input, take + 1))
                }
                if (joined.length > target.length + tolerance) break
            }
        }
        return null
    }

    /** Nur Buchstaben und Ziffern, klein, Umlaute aufgelöst. */
    fun letters(s: String): String {
        val lower = s.lowercase()
            .replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss")
        val plain = Normalizer.normalize(lower, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        return plain.filter { it in 'a'..'z' || it in '0'..'9' }
    }

    /** Grober Klang-Schlüssel: Laute, die die Spracherkennung verwechselt, werden gleich. */
    fun sound(s: String): String {
        var t = letters(s)
        t = t.replace("sch", "h").replace("ch", "h").replace("j", "h").replace("g", "h")
            .replace("ph", "f").replace("v", "f").replace("w", "f")
            .replace("ck", "k").replace("c", "k").replace("q", "k")
            .replace("y", "i").replace("ie", "i").replace("ee", "e")
            .replace("z", "s")
        // doppelte Buchstaben zusammenfassen ("jeffe" = "jefe", "elle" = "ele")
        val sb = StringBuilder()
        for (ch in t) if (sb.isEmpty() || sb.last() != ch) sb.append(ch)
        // "ele" am Wortanfang (aus "Elle") wie "el"
        return sb.toString().replace(Regex("^ele"), "el")
    }

    fun distance(a: String, b: String): Int {
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..b.length) {
                val tmp = dp[j]
                dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = tmp
            }
        }
        return dp[b.length]
    }

    private fun splitWords(s: String): List<String> =
        s.split(Regex("[\\s,.;:!?]+")).filter { it.isNotBlank() }

    /** Text nach dem n-ten Wort, ohne führende Satzzeichen. */
    private fun rest(input: String, wordsToSkip: Int): String {
        val m = Regex("[^\\s,.;:!?]+").findAll(input).toList()
        if (wordsToSkip >= m.size) return ""
        return input.substring(m[wordsToSkip].range.first).trim()
    }
}
