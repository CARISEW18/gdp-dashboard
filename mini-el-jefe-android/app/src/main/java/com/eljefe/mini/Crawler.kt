package com.eljefe.mini

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.jsoup.Connection
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

data class Page(val url: String, val title: String, val text: String, val depth: Int)

/**
 * Der Crawler läuft komplett auf dem Handy: Er sucht Startseiten (oder nimmt die
 * genannte Adresse), liest sie, folgt den passendsten Links und sammelt den Text.
 * robots.txt wird beachtet, pro Durchgang gibt es eine feste Seitengrenze.
 */
class Crawler(
    private val maxPages: Int,
    private val maxDepth: Int,
    private val log: (String) -> Unit,
    private val onPage: (Page) -> Unit,
) {
    private val robots = ConcurrentHashMap<String, Robots>()

    suspend fun run(order: Order): List<Page> = withContext(Dispatchers.IO) {
        val keywords = order.keywords
        val seeds = if (order.startUrl != null) {
            listOf(order.startUrl)
        } else {
            log("Suche im Netz: „${order.topic}“")
            search(order.topic).also { log("${it.size} Treffer gefunden") }
        }
        if (seeds.isEmpty()) return@withContext emptyList()

        val pages = mutableListOf<Page>()
        val seen = HashSet<String>()
        // Warteschlange: (Adresse, Tiefe, Punkte); bessere Links zuerst
        var frontier = seeds.map { Triple(it, 0, 100) }
        seen += seeds.map { canonical(it) }
        val seedHosts = seeds.mapNotNull { host(it) }.toSet()

        while (frontier.isNotEmpty() && pages.size < maxPages) {
            ensureActive()
            val batch = frontier.sortedByDescending { it.third }.take(minOf(4, maxPages - pages.size))
            frontier = frontier - batch.toSet()
            val results = coroutineScope {
                batch.map { (url, depth, _) -> async { fetch(url, depth) } }.awaitAll()
            }
            for (r in results) {
                val (page, doc) = r ?: continue
                if (pages.size >= maxPages) break
                pages += page
                onPage(page)
                if (page.depth < maxDepth && doc != null) {
                    for ((link, score) in links(doc, keywords, seedHosts)) {
                        val c = canonical(link)
                        if (seen.add(c)) frontier = frontier + Triple(link, page.depth + 1, score)
                    }
                }
            }
        }
        pages
    }

    private fun fetch(url: String, depth: Int): Pair<Page, Document?>? {
        val h = host(url) ?: return null
        val rules = robots.getOrPut(h) { loadRobots(url) }
        if (!rules.allowed(URI(url).rawPath ?: "/")) {
            log("⛔ gesperrt (robots.txt): $h")
            return null
        }
        return try {
            val res = connect(url).ignoreContentType(true).execute()
            val type = res.contentType() ?: ""
            if (!type.contains("html", true)) {
                log("übersprungen (kein Text): ${short(url)}")
                return null
            }
            val doc = res.parse()
            val page = extract(doc, res.url().toString(), depth)
            if (page.text.length < 200) log("kaum Text: ${short(url)}")
            // Auch textarme Seiten (Startseiten, Übersichten) liefern Links zum Weiterkriechen.
            Pair(page, doc)
        } catch (e: Exception) {
            log("⚠ nicht lesbar: ${short(url)} (${e.javaClass.simpleName})")
            null
        }
    }

    private fun loadRobots(url: String): Robots = try {
        val u = URI(url)
        val body = connect("${u.scheme}://${u.host}/robots.txt").ignoreHttpErrors(true)
            .ignoreContentType(true).timeout(6000).execute()
        if (body.statusCode() in 200..299) Robots.parse(body.body()) else Robots.ALLOW_ALL
    } catch (_: Exception) {
        Robots.ALLOW_ALL
    }

    // ---------- Suche ----------

    private fun search(topic: String): List<String> {
        val q = URLEncoder.encode(topic, "UTF-8")
        val engines = listOf<Pair<String, () -> List<String>>>(
            "DuckDuckGo" to { parseDuckDuckGo(connect("https://html.duckduckgo.com/html/?q=$q&kl=de-de").get()) },
            "Bing" to { parseBing(connect("https://www.bing.com/search?q=$q&setlang=de&cc=DE").get()) },
            "Wikipedia" to {
                val json = connect("https://de.wikipedia.org/w/api.php?action=query&list=search&format=json&srlimit=4&srsearch=$q")
                    .ignoreContentType(true).execute().body()
                parseWikipedia(json)
            },
        )
        for ((name, engine) in engines) {
            try {
                val hits = engine().distinctBy { host(it) to canonical(it) }.take(5)
                if (hits.isNotEmpty()) return hits
                log("$name: keine Treffer, nächste Suchmaschine …")
            } catch (e: Exception) {
                log("$name nicht erreichbar (${e.javaClass.simpleName})")
            }
        }
        return emptyList()
    }

    companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 16; SM-S948B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0 Mobile Safari/537.36 MiniElJefe/1.0"

        fun connect(url: String): Connection = Jsoup.connect(url)
            .userAgent(USER_AGENT)
            .header("Accept-Language", "de-DE,de;q=0.9,en;q=0.6")
            .timeout(12_000)
            .maxBodySize(3_000_000)
            .followRedirects(true)

        private val SKIP_EXT = Regex("""(?i)\.(jpg|jpeg|png|gif|webp|svg|pdf|zip|mp3|mp4|mov|avi|apk|exe|dmg|css|js|xml|rss|ico|woff2?)(\?|$)""")
        private val SKIP_PATH = Regex("""(?i)(login|signin|anmelden|register|konto|account|warenkorb|cart|checkout|share|teilen|impressum|datenschutz|privacy|cookie|agb|newsletter|javascript:|mailto:|tel:|#)""")

        fun parseDuckDuckGo(doc: Document): List<String> =
            doc.select("a.result__a").mapNotNull { a ->
                val href = a.attr("href")
                val target = if (href.contains("uddg=")) {
                    URLDecoder.decode(href.substringAfter("uddg=").substringBefore('&'), "UTF-8")
                } else a.absUrl("href").ifBlank { href }
                target.takeIf { it.startsWith("http") && !it.contains("duckduckgo.com/y.js") }
            }

        fun parseBing(doc: Document): List<String> =
            doc.select("li.b_algo h2 a").map { it.absUrl("href").ifBlank { it.attr("href") } }
                .filter { it.startsWith("http") && !it.contains("bing.com/") }

        fun parseWikipedia(json: String): List<String> {
            val arr = JSONObject(json).getJSONObject("query").getJSONArray("search")
            return (0 until arr.length()).map {
                val title = arr.getJSONObject(it).getString("title").replace(' ', '_')
                "https://de.wikipedia.org/wiki/" + URLEncoder.encode(title, "UTF-8").replace("+", "_")
            }
        }

        /** Titel und Haupttext einer Seite, ohne Menüs, Fußzeilen, Werbung. */
        fun extract(doc: Document, url: String, depth: Int): Page {
            val title = doc.title().ifBlank { doc.selectFirst("h1")?.text() ?: url }
            val clean = doc.clone()
            clean.select("script, style, noscript, nav, header, footer, aside, form, iframe, svg, button, " +
                "[role=navigation], [aria-hidden=true], .cookie, .cookies, .advert, .ad, .ads, .banner, .sidebar, .menu, .breadcrumb")
                .remove()
            val root = clean.selectFirst("article") ?: clean.selectFirst("main") ?: clean.body() ?: clean
            val parts = root.select("h1, h2, h3, p, li, td, blockquote").map { it.text().trim() }
                .filter { it.length >= 40 || (it.length >= 15 && it.endsWith('.')) }
                .distinct()
            val text = if (parts.isNotEmpty()) parts.joinToString("\n") else root.text()
            return Page(url, title.trim(), text.take(20_000), depth)
        }

        /** Links einer Seite mit Punkten: passend zum Thema und gleiche Website zuerst. */
        fun links(doc: Document, keywords: List<String>, seedHosts: Set<String>): List<Pair<String, Int>> {
            val base = host(doc.location())
            val stems = keywords.map { Keywords.stem(it) }
            return doc.select("a[href]").mapNotNull { a ->
                val url = a.absUrl("href").substringBefore('#')
                if (!url.startsWith("http") || SKIP_EXT.containsMatchIn(url) || SKIP_PATH.containsMatchIn(url.substringAfter("//").substringAfter('/'))) return@mapNotNull null
                val h = host(url) ?: return@mapNotNull null
                val label = (a.text() + " " + url).lowercase()
                var score = 0
                if (h == base) score += 2
                if (h in seedHosts) score += 1
                score += stems.count { label.contains(it) } * 3
                if (a.text().length < 3) score -= 2
                if (score <= 0) null else url to score
            }.distinctBy { canonical(it.first) }
                .sortedByDescending { it.second }
                .take(15)
        }

        fun host(url: String): String? = try {
            URI(url).host?.lowercase()?.removePrefix("www.")
        } catch (_: Exception) {
            null
        }

        fun canonical(url: String): String =
            url.substringBefore('#').removeSuffix("/").replaceFirst(Regex("^https?://(www\\.)?"), "").lowercase()

        fun short(url: String): String = url.replaceFirst(Regex("^https?://(www\\.)?"), "").take(60)
    }
}

/** Einfache robots.txt-Regeln (Abschnitt für alle Crawler, „User-agent: *“). */
class Robots(private val disallow: List<String>, private val allow: List<String>) {
    fun allowed(path: String): Boolean {
        val p = path.ifBlank { "/" }
        val d = disallow.filter { it.isNotEmpty() && matches(p, it) }.maxOfOrNull { it.length } ?: return true
        val a = allow.filter { matches(p, it) }.maxOfOrNull { it.length } ?: return false
        return a >= d
    }

    private fun matches(path: String, rule: String): Boolean {
        val r = rule.removeSuffix("$")
        if (!r.contains('*')) return if (rule.endsWith("$")) path == r else path.startsWith(r)
        val regex = r.split('*').joinToString(".*") { Regex.escape(it) }
        return Regex("^$regex" + if (rule.endsWith("$")) "$" else "").containsMatchIn(path)
    }

    companion object {
        val ALLOW_ALL = Robots(emptyList(), emptyList())

        fun parse(txt: String): Robots {
            val disallow = mutableListOf<String>()
            val allow = mutableListOf<String>()
            var inStar = false
            var lastWasAgent = false
            for (raw in txt.lines()) {
                val line = raw.substringBefore('#').trim()
                if (line.isEmpty()) continue
                val key = line.substringBefore(':').trim().lowercase()
                val value = line.substringAfter(':', "").trim()
                when (key) {
                    "user-agent" -> {
                        if (!lastWasAgent) inStar = false
                        if (value == "*" || value.contains("minieljefe", true)) inStar = true
                        lastWasAgent = true
                    }
                    "disallow" -> { if (inStar) disallow += value; lastWasAgent = false }
                    "allow" -> { if (inStar) allow += value; lastWasAgent = false }
                    else -> lastWasAgent = false
                }
            }
            return Robots(disallow, allow)
        }
    }
}
