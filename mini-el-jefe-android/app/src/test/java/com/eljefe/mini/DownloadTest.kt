package com.eljefe.mini

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/** Winziger HTTP-Server zum Testen (nur das Nötigste: GET, Header, Antwort, Verbindung kappen). */
class MiniServer(private val handler: (path: String, headers: Map<String, String>, out: java.io.OutputStream) -> Unit) {
    private val socket = java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
    val port get() = socket.localPort
    @Volatile private var running = true
    private val thread = Thread {
        while (running) {
            val c = try { socket.accept() } catch (_: Exception) { break }
            Thread {
                c.use { conn ->
                    val reader = conn.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                    val requestLine = reader.readLine() ?: return@use
                    val headers = mutableMapOf<String, String>()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        headers[line.substringBefore(':').trim().lowercase()] = line.substringAfter(':').trim()
                    }
                    try { handler(requestLine.split(' ')[1], headers, conn.getOutputStream()) } catch (_: Exception) {}
                }
            }.start()
        }
    }.apply { isDaemon = true; start() }

    fun stop() { running = false; socket.close() }

    companion object {
        fun head(out: java.io.OutputStream, status: String, vararg h: Pair<String, String>) {
            val sb = StringBuilder("HTTP/1.1 $status\r\n")
            h.forEach { (k, v) -> sb.append("$k: $v\r\n") }
            sb.append("Connection: close\r\n\r\n")
            out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
        }
    }
}

/** Simulierter Hugging-Face-Server: Weiterleitung zum CDN, Range-Anfragen, Verbindungsabbrüche. */
class DownloadTest {
    private val content = Random(42).nextBytes(3_000_000)
    private lateinit var server: MiniServer
    private val requests = AtomicInteger()
    private val ranges = mutableListOf<String?>()
    @Volatile private var dropFirst = true
    @Volatile private var supportRange = true
    @Volatile private var dropEvery = false
    private lateinit var dir: File

    @Before fun setUp() {
        dir = createTempDirectory()
        server = MiniServer { path, headers, out ->
            when {
                path.startsWith("/resolve") -> MiniServer.head(out, "302 Found", "Location" to "/cdn/model.task?sig=abc", "Content-Length" to "0")
                path.startsWith("/missing") -> MiniServer.head(out, "404 Not Found", "Content-Length" to "0")
                path.startsWith("/cdn/") -> {
                    val n = requests.incrementAndGet()
                    val range = headers["range"]
                    synchronized(ranges) { ranges += range }
                    val from = if (supportRange && range != null) range.removePrefix("bytes=").removeSuffix("-").toInt() else 0
                    val body = content.copyOfRange(from, content.size)
                    if (from > 0) MiniServer.head(out, "206 Partial Content", "Content-Length" to "${body.size}",
                        "Content-Range" to "bytes $from-${content.size - 1}/${content.size}")
                    else MiniServer.head(out, "200 OK", "Content-Length" to "${body.size}")
                    if ((dropFirst && n == 1) || dropEvery) {
                        out.write(body, 0, minOf(body.size, 1_000_000)); out.flush() // dann Verbindung weg
                    } else {
                        out.write(body); out.flush()
                    }
                }
                else -> MiniServer.head(out, "400 Bad Request", "Content-Length" to "0")
            }
        }
    }

    @After fun tearDown() { server.stop(); dir.deleteRecursively() }

    private fun url(path: String) = "http://127.0.0.1:${server.port}$path"

    private fun downloader(cancelAfter: Long = Long.MAX_VALUE, done: (Long) -> Unit = {}): ResumableDownload {
        var seen = 0L
        return ResumableDownload(
            userAgent = "test",
            isCancelled = { seen >= cancelAfter },
            onProgress = { d, _, _ -> seen = d; done(d) },
            sleep = {},
            maxAttempts = 4,
            readTimeout = 5_000,
        )
    }

    @Test fun redirectDropAndResume() {
        val part = File(dir, "m.task.part")
        downloader().run(url("/resolve"), part, content.size.toLong())
        assertArrayEquals(content, part.readBytes())
        assertEquals(2, requests.get())
        assertNull(ranges[0])
        assertEquals("bytes=1000000-", ranges[1]) // zweiter Versuch setzt fort, statt neu anzufangen
    }

    @Test fun serverWithoutRangeStartsOver() {
        supportRange = false
        val part = File(dir, "m.task.part")
        downloader().run(url("/resolve"), part, content.size.toLong())
        assertArrayEquals(content, part.readBytes())
    }

    @Test fun notFoundIsNotRetried() {
        try {
            downloader().run(url("/missing"), File(dir, "x.part"), 10)
            fail("404 muss als Fehler kommen")
        } catch (e: ResumableDownload.HttpException) {
            assertEquals(404, e.code)
        }
    }

    @Test fun cancelKeepsPartAndContinueFinishes() {
        dropFirst = false
        val part = File(dir, "m.task.part")
        try {
            ResumableDownload("test", isCancelled = { part.length() >= 500_000 }, onProgress = { _, _, _ -> }, sleep = {})
                .run(url("/resolve"), part, content.size.toLong())
            fail("Abbrechen muss enden")
        } catch (_: ResumableDownload.Cancelled) {}
        assertTrue(part.length() in 500_000 until content.size.toLong())
        downloader().run(url("/resolve"), part, content.size.toLong())
        assertArrayEquals(content, part.readBytes())
    }

    @Test fun givesUpWithClearMessage() {
        dropEvery = true; supportRange = false
        try {
            downloader().run(url("/resolve"), File(dir, "m.part"), content.size.toLong())
            fail("muss aufgeben")
        } catch (e: java.io.IOException) {
            assertTrue(e.message!!.contains("Weiter"))
        }
    }

    private fun createTempDirectory(): File = kotlin.io.path.createTempDirectory("dl").toFile()
}

/** Prüft die Dateiauswahl mit der echten Antwort von Hugging Face (Stand 12.12.2026). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HuggingFaceAndGmailParseTest {
    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()

    @Test fun picksGemmaFile() {
        val c = ModelStore.candidateFrom(ModelStore.STRONG, res("hf-gemma4-e4b.json"))
        assertNotNull(c)
        assertEquals("gemma-4-E4B-it.litertlm", c!!.file)
        assertEquals(3_659_530_240L, c.size)
        assertEquals(ModelStore.STRONG.sha256, c.sha256)
        assertTrue(c.url.startsWith("https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/main/"))
        val fast = ModelStore.candidateFrom(ModelStore.FAST, res("hf-gemma4-e2b.json"))
        assertEquals(ModelStore.FAST.size, fast!!.size)
        assertEquals(ModelStore.FAST.sha256, fast.sha256)
    }

    @Test fun gatedOrMissingIsSkipped() {
        assertNull(ModelStore.candidateFrom(ModelStore.STRONG, """{"gated":"auto","siblings":[{"rfilename":"gemma-4-E4B-it.litertlm","size":1}]}"""))
        assertNull(ModelStore.candidateFrom(ModelStore.STRONG, """{"gated":false,"siblings":[{"rfilename":"other.litertlm","size":1}]}"""))
    }

    @Test fun checksum() {
        val f = File.createTempFile("sha", ".bin").apply { writeText("abc"); deleteOnExit() }
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", ModelStore.sha256(f))
    }

    @Test fun gmailMessage() {
        val json = JSONObject(
            """{"id":"18c1","labelIds":["INBOX","UNREAD","CATEGORY_PROMOTIONS"],"internalDate":"1765500000000",
            "snippet":"Nur heute &amp; morgen","payload":{"headers":[
            {"name":"From","value":"\"Mein Shop\" <news@shop.de>"},{"name":"Subject","value":"Wochenend-Angebote"},
            {"name":"List-Unsubscribe","value":"<mailto:u@shop.de>"}]}}""",
        )
        val m = GoogleMail.parseMessage(json)
        assertEquals("18c1", m.id)
        assertEquals("Mein Shop", m.fromName)
        assertEquals("news@shop.de", m.fromAddress)
        assertTrue(m.unread && m.listUnsubscribe)
        assertEquals("Nur heute & morgen", m.snippet)
        assertEquals(MailCategory.ADS, MailRules.classify(m))
        // Gmail-Kategorie „Soziale Netzwerke“ wirkt auch bei unbekannten Absendern
        assertEquals(MailCategory.SOCIAL, MailRules.classify(m.copy(gmailLabels = setOf("CATEGORY_SOCIAL"), subject = "Neue Nachricht", listUnsubscribe = false)))
        // Rechnungen bleiben Rechnungen, auch ohne Gmail-Kategorie
        assertEquals(MailCategory.BILLS, MailRules.classify(m.copy(gmailLabels = setOf("CATEGORY_UPDATES"), subject = "Ihre Rechnung Nr. 4711")))
    }

    @Test fun expiredTokenIsRenewedOnce() {
        val tokens = ArrayDeque(listOf("alt", "neu"))
        val dropped = mutableListOf<String>()
        val used = mutableListOf<String>()
        var current = tokens.removeFirst()
        val r = GoogleMail.callWithRenewal(
            token = { current },
            drop = { dropped += it; current = tokens.removeFirst() },
            sleep = { fail("keine Pause bei 401") },
        ) { t -> used += t; if (t == "alt") throw GmailHttpException(401, "abgelaufen") else "ok" }
        assertEquals("ok", r)
        assertEquals(listOf("alt"), dropped)
        assertEquals(listOf("alt", "neu"), used)
        // bleibt es bei 401, kommt nach einem neuen Versuch der Fehler
        try {
            GoogleMail.callWithRenewal({ "x" }, {}, {}) { throw GmailHttpException(401, "abgelaufen") }
            fail("401 hätte gemeldet werden müssen")
        } catch (e: GmailHttpException) { assertEquals(401, e.code) }
    }

    @Test fun shortOutagesAreRetried() {
        val pauses = mutableListOf<Long>()
        var calls = 0
        val r = GoogleMail.callWithRenewal({ "t" }, {}, { pauses += it }) {
            calls++
            when (calls) { 1 -> throw GmailHttpException(503, "weg"); 2 -> throw java.net.SocketTimeoutException("langsam"); else -> "ok" }
        }
        assertEquals("ok", r)
        assertEquals(listOf(1000L, 2000L), pauses)
        // 403 (z. B. Gmail-API nicht aktiviert) wird nicht wiederholt
        var n = 0
        try { GoogleMail.callWithRenewal({ "t" }, {}, { fail("keine Pause") }) { n++; throw GmailHttpException(403, "aus") } } catch (_: GmailHttpException) {}
        assertEquals(1, n)
        // Netz dauerhaft weg: nach 4 Versuchen eine verständliche Meldung
        try {
            GoogleMail.callWithRenewal({ "t" }, {}, {}) { throw java.io.IOException("kein Netz") }
            fail()
        } catch (e: java.io.IOException) { assertTrue(e.message!!.contains("Keine Verbindung zu Gmail")) }
    }

    @Test fun signInProblemNamesTheLikelyCause() {
        // Google-Seite nach 1 Sekunde wieder zu, ohne Code: Einrichtung in der Cloud fehlt
        val quick = GoogleMail.problem(null, 1_000, null)
        assertEquals("Google hat sofort abgebrochen", quick.title)
        assertTrue(quick.message.contains("Android-Client"))
        // nach 20 Sekunden abgebrochen: der Nutzer hat eine Seite gesehen (z. B. „Zugriff blockiert“)
        val seen = GoogleMail.problem(16, 20_000, null)
        assertTrue(seen.message.contains("Testnutzer"))
        assertTrue(seen.fixUrl!!.endsWith("/auth/audience"))
        // Code 10: falscher oder fehlender Android-Client
        assertTrue(GoogleMail.problem(10, 0, null).message.contains("SHA-1"))
        // unbekannter Code wird mit Text durchgereicht
        assertEquals("x", GoogleMail.problem(13, 5_000, "x").message)
        // Code 8: Googles eigener Text bleibt erhalten, Nochmal-Knopf, Hinweis auf Cloud-Einrichtung und App-Passwort
        val internal = GoogleMail.problem(8, 2_000, "egal", "8: [28405] ")
        assertEquals(8, internal.code)
        assertEquals("8: [28405] ", internal.raw)
        assertTrue(internal.retry)
        assertTrue(internal.message.contains("Gmail API") && internal.message.contains("App-Passwort"))
        assertTrue(internal.fixUrl!!.contains("console.cloud.google.com"))
        // Code 10 hilft kein zweiter Versuch
        assertTrue(!GoogleMail.problem(10, 0, null).retry)
    }

    @Test fun imapCategorySearch() {
        val r = arrayOf<com.sun.mail.iap.Response>(
            com.sun.mail.imap.protocol.IMAPResponse("* SEARCH 3 7 4711"),
            com.sun.mail.imap.protocol.IMAPResponse("* 12 EXISTS"),
            com.sun.mail.imap.protocol.IMAPResponse("A5 OK SEARCH completed (Success)"),
        )
        assertEquals(listOf(3L, 7L, 4711L), parseSearch(r))
        assertEquals(emptyList<Long>(), parseSearch(arrayOf(com.sun.mail.imap.protocol.IMAPResponse("* SEARCH"))))
    }

    @Test fun apiErrors() {
        assertTrue(GoogleMail.apiError(403, """{"error":{"message":"Gmail API has not been used in project 1 before or it is disabled."}}""").contains("aktiviert"))
        assertTrue(GoogleMail.apiError(401, "").contains("neu anmelden"))
        assertEquals("Max" to "max@x.de", GoogleMail.splitFrom("Max <max@x.de>"))
        assertEquals("a@b.de" to "a@b.de", GoogleMail.splitFrom("a@b.de"))
    }
}
