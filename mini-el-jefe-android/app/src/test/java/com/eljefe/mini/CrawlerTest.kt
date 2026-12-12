package com.eljefe.mini

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrawlerTest {

    @Test fun duckDuckGo() {
        val html = """
            <div class="result"><a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fwww.samsung.com%2Fde%2Fsmartphones%2F&amp;rut=abc">Samsung</a></div>
            <div class="result"><a class="result__a" href="https://duckduckgo.com/y.js?ad_domain=x">Anzeige</a></div>
            <div class="result"><a class="result__a" href="https://www.heise.de/news/1.html">heise</a></div>
        """
        assertEquals(
            listOf("https://www.samsung.com/de/smartphones/", "https://www.heise.de/news/1.html"),
            Crawler.parseDuckDuckGo(Jsoup.parse(html, "https://html.duckduckgo.com/html/")),
        )
    }

    @Test fun bing() {
        val html = """<ol><li class="b_algo"><h2><a href="https://example.org/a">A</a></h2></li>
            <li class="b_algo"><h2><a href="https://www.bing.com/ck/x">B</a></h2></li></ol>"""
        assertEquals(listOf("https://example.org/a"), Crawler.parseBing(Jsoup.parse(html, "https://www.bing.com/")))
    }

    private val article = """
        <html><head><title>Akku-Tipps für das Galaxy S26 Ultra</title></head><body>
        <nav><a href="/">Start</a> Menüpunkt mit sehr viel Text der nicht in den Inhalt gehört, wirklich nicht.</nav>
        <article>
          <h1>Akku-Tipps für das Galaxy S26 Ultra</h1>
          <p>Der Akku des Galaxy S26 Ultra hält mit diesen Einstellungen deutlich länger durch als ab Werk.</p>
          <p>Wer die Bildwiederholrate auf adaptiv lässt, spart im Alltag spürbar Energie beim Scrollen.</p>
          <p>Kurz.</p>
          <a href="/akku/laden">Akku richtig laden</a>
          <a href="/impressum">Impressum</a>
          <a href="https://andere-seite.de/s26-akku-test">S26 Akku Test</a>
          <a href="/bild.jpg">Akku Bild</a>
          <a href="/sport">Sport</a>
        </article>
        <footer>Footer Text, der ebenfalls lang genug wäre, um gezählt zu werden, aber nicht soll.</footer>
        </body></html>
    """

    @Test fun extract() {
        val doc = Jsoup.parse(article, "https://tech.example.de/s26-akku")
        val p = Crawler.extract(doc, "https://tech.example.de/s26-akku", 0)
        assertEquals("Akku-Tipps für das Galaxy S26 Ultra", p.title)
        assertTrue(p.text.contains("hält mit diesen Einstellungen"))
        assertFalse(p.text.contains("Menüpunkt"))
        assertFalse(p.text.contains("Footer"))
    }

    @Test fun links() {
        val doc = Jsoup.parse(article, "https://tech.example.de/s26-akku")
        val links = Crawler.links(doc, listOf("akku", "s26"), setOf("tech.example.de")).map { it.first }
        assertTrue(links.contains("https://tech.example.de/akku/laden"))
        assertTrue(links.contains("https://andere-seite.de/s26-akku-test"))
        assertFalse(links.any { it.contains("impressum") })
        assertFalse(links.any { it.endsWith(".jpg") })
        // Links ohne Bezug zum Thema stehen hinten
        assertTrue(links.indexOf("https://tech.example.de/sport") > links.indexOf("https://tech.example.de/akku/laden"))
    }

    @Test fun robots() {
        val r = Robots.parse(
            """
            User-agent: Googlebot
            Disallow: /

            User-agent: *
            Disallow: /privat/
            Disallow: /*.pdf$
            Allow: /privat/offen
            """.trimIndent(),
        )
        assertTrue(r.allowed("/news/1"))
        assertFalse(r.allowed("/privat/geheim"))
        assertTrue(r.allowed("/privat/offen/x"))
        assertFalse(r.allowed("/doc/a.pdf"))
        assertTrue(Robots.parse("").allowed("/x"))
    }

    @Test fun orderParse() {
        assertEquals("https://heise.de/news", Order.parse("lies heise.de/news").startUrl)
        assertEquals(null, Order.parse("z.B. Tipps").startUrl)
        assertEquals("neue Ollama Modelle", Order.parse("Such im Netz nach neue Ollama Modelle").topic)
    }

    @Test fun summary() {
        val pages = listOf(
            Page("https://a.de", "A", "Der Akku des S26 Ultra hält zwei Tage durch, wenn man den Energiesparmodus nutzt.\nDas Wetter in Hamburg ist heute grau und regnerisch, wie meistens im Dezember.", 0),
            Page("https://b.de", "B", "Laut Test lädt der Akku des S26 Ultra mit 45 Watt in rund einer Stunde wieder voll.", 1),
        )
        val ex = Summarizer.excerpts(pages, Keywords.of("Akku S26 Ultra"), 5)
        assertTrue(ex.first().sentence.contains("Akku"))
        assertFalse(ex.take(2).any { it.sentence.contains("Wetter") })
        val prompt = Summarizer.prompt(Order.parse("Akku S26 Ultra"), pages, ex)
        assertTrue(prompt.contains("[1]") && prompt.contains("[2]"))
    }
}
