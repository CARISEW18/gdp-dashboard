package com.eljefe.mini

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL

/**
 * Großen Download in eine .part-Datei laden, nach Abbrüchen an derselben Stelle fortsetzen
 * (HTTP-Range) und Weiterleitungen selbst folgen (Hugging Face leitet auf seinen CDN-Server weiter).
 * Reines Java/Kotlin ohne Android, damit es sich auf dem Rechner testen lässt.
 */
class ResumableDownload(
    private val userAgent: String,
    private val isCancelled: () -> Boolean,
    private val onProgress: (done: Long, total: Long, bytesPerSec: Long) -> Unit,
    private val onRetry: (attempt: Int, max: Int, reason: String) -> Unit = { _, _, _ -> },
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
    private val maxAttempts: Int = 8,
    private val connectTimeout: Int = 20_000,
    private val readTimeout: Int = 45_000,
) {
    class HttpException(val code: Int, msg: String) : IOException(msg)
    class Cancelled : IOException("abgebrochen")

    /** Lädt, bis die Datei vollständig ist; wirft eine verständliche [IOException], wenn es nicht klappt. */
    fun run(url: String, part: File, expected: Long) {
        var attempt = 0
        while (true) {
            try {
                once(url, part, expected)
                return
            } catch (e: IOException) {
                if (e is Cancelled || isCancelled()) throw Cancelled()
                if (e is HttpException && e.code in 400..499 && e.code != 408 && e.code != 429) throw e
                if (++attempt > maxAttempts) {
                    throw IOException("Verbindung immer wieder abgebrochen (${e.message}). Tipp „Weiter“, um fortzusetzen.")
                }
                onRetry(attempt, maxAttempts, e.message ?: e.javaClass.simpleName)
                sleep(minOf(30_000L, 2_000L * attempt * attempt))
            }
        }
    }

    /** Ein Durchgang ab der bisherigen Länge der .part-Datei. */
    fun once(startUrl: String, part: File, expected: Long) {
        var url = startUrl
        val have = part.length()
        if (expected > 0 && have >= expected) return
        var conn: HttpURLConnection
        var hops = 0
        while (true) {
            conn = URL(url).openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = connectTimeout
            conn.readTimeout = readTimeout
            conn.setRequestProperty("User-Agent", userAgent)
            conn.setRequestProperty("Accept-Encoding", "identity")
            if (have > 0) conn.setRequestProperty("Range", "bytes=$have-")
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location") ?: throw HttpException(code, "Weiterleitung ohne Ziel (HTTP $code)")
                url = URL(URL(url), loc).toString()
                conn.disconnect()
                if (++hops > 6) throw HttpException(code, "Zu viele Weiterleitungen")
                continue
            }
            if (code == 416 && expected > 0 && have >= expected) return
            if (code !in 200..299) throw HttpException(code, httpText(code))
            break
        }
        val append = conn.responseCode == 206
        val len = conn.contentLengthLong
        val total = when {
            expected > 0 -> expected
            len > 0 -> if (append) have + len else len
            else -> 0
        }
        var done = if (append) have else 0L
        RandomAccessFile(part, "rw").use { out ->
            if (!append) out.setLength(0) // Server kann nicht fortsetzen: neu anfangen
            out.seek(done)
            onProgress(done, total, 0)
            val buf = ByteArray(256 * 1024)
            var lastTime = System.currentTimeMillis()
            var lastBytes = done
            var speed = 0L
            conn.inputStream.use { input ->
                while (true) {
                    if (isCancelled()) throw Cancelled()
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    val now = System.currentTimeMillis()
                    if (now - lastTime >= 1000) {
                        speed = (done - lastBytes) * 1000 / (now - lastTime)
                        lastTime = now; lastBytes = done
                        onProgress(done, total, speed)
                    }
                }
            }
            onProgress(done, total, speed)
        }
        conn.disconnect()
        // Hat der Server die Verbindung vorzeitig, aber „sauber“ beendet? Dann ist das ein Abbruch.
        if (total > 0 && done < total) throw IOException("Verbindung unterbrochen bei ${done * 100 / total} %")
    }

    companion object {
        fun httpText(code: Int) = when (code) {
            401, 403 -> "Der Server verweigert den Download (HTTP $code)."
            404 -> "Datei nicht gefunden (HTTP 404). Bitte App aktualisieren."
            429 -> "Zu viele Anfragen (HTTP 429), gleich nochmal."
            in 500..599 -> "Server-Problem bei Hugging Face (HTTP $code)."
            else -> "HTTP-Fehler $code"
        }
    }
}
