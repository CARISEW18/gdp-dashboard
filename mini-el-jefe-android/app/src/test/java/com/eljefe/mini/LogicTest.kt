package com.eljefe.mini

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SecretCodeTest {
    private val code = "El Jefe"

    @Test fun typedExact() {
        assertEquals("", SecretCode.matchTyped("el jefe", code)!!.order)
        assertEquals("", SecretCode.matchTyped("ElJefe!", code)!!.order)
        assertEquals("wetter in Hamburg", SecretCode.matchTyped("El Jefe, wetter in Hamburg", code)!!.order)
    }

    @Test fun typedWrong() {
        assertNull(SecretCode.matchTyped("el jeff", code))
        assertNull(SecretCode.matchTyped("hallo", code))
        assertNull(SecretCode.matchTyped("", code))
    }

    @Test fun spokenVariants() {
        for (s in listOf("El Jefe", "el chefe", "El Hefe", "Elle Jeffe", "L Jefe", "el jeffe", "El Chef"))
            assertNotNull(s, SecretCode.matchSpoken(s, code))
    }

    @Test fun spokenWithOrder() {
        assertEquals("such nach Iron Man", SecretCode.matchSpoken("El Chefe such nach Iron Man", code)!!.order)
        assertEquals("öffne Spotify", SecretCode.matchSpoken("Hey El Jefe, öffne Spotify", code)!!.order)
    }

    @Test fun spokenOther() {
        assertNull(SecretCode.matchSpoken("Wie wird das Wetter morgen", code))
        assertNull(SecretCode.matchSpoken("Elefant", code))
    }

    @Test fun customCode() {
        assertNotNull(SecretCode.matchTyped("Jefe 4711", "Jefe 4711"))
        assertNull(SecretCode.matchTyped("Jefe 4712", "Jefe 4711"))
    }
}

class RouterTest {
    private val today = LocalDate.of(2026, 12, 12) // Samstag

    private fun r(s: String) = Router.route(s, today)

    @Test fun web() {
        val c = r("such nach Akku Tipps für das S26 Ultra") as Command.Web
        assertEquals("Akku Tipps für das S26 Ultra", c.order.topic)
        val u = r("heise.de") as Command.Web
        assertEquals("https://heise.de", u.order.startUrl)
    }

    @Test fun apps() {
        assertEquals(Command.OpenApp("Spotify"), r("öffne Spotify"))
        assertEquals(Command.OpenApp("Google Maps"), r("Starte Google Maps"))
    }

    @Test fun alarmTimer() {
        assertEquals(Command.Alarm(6, 30, null), r("Wecker um 6:30"))
        assertEquals(Command.Alarm(7, 0, null), r("weck mich um 7 Uhr"))
        assertEquals(Command.Alarm(7, 30, null), r("Wecker halb acht"))
        assertEquals(Command.Timer(600), r("Timer 10 Minuten"))
        assertEquals(Command.Timer(90), r("stell einen Timer auf 1 Minute 30 Sekunden"))
        assertEquals(Command.Timer(3600), r("Timer eine Stunde"))
    }

    @Test fun torchBattery() {
        assertEquals(Command.Torch(true), r("Taschenlampe an"))
        assertEquals(Command.Torch(false), r("Taschenlampe aus"))
        assertEquals(Command.Battery, r("Wie voll ist der Akku"))
        assertTrue(r("Akku Tipps für Samsung") is Command.Web)
    }

    @Test fun calendar() {
        assertEquals(Command.Agenda(today.plusDays(1)), r("Was steht morgen an?"))
        assertEquals(Command.Agenda(today), r("Termine heute"))
        assertEquals(Command.AddEvent("Zahnarzt", LocalDate.of(2026, 12, 18), 10, 0), r("Trag Zahnarzt am Freitag um 10 Uhr ein"))
        assertEquals(Command.AddEvent("Kino mit Lisa", today.plusDays(1), 20, 15), r("Termin Kino mit Lisa morgen um 20:15"))
    }

    @Test fun contacts() {
        assertEquals(Command.Call("Mama"), r("Ruf Mama an"))
        assertEquals(Command.Sms("Tom", "bin gleich da"), r("SMS an Tom: bin gleich da"))
    }

    @Test fun files() {
        assertEquals(Command.FindFiles("Versicherung", "pdf"), r("Finde PDF Versicherung"))
        assertEquals(Command.Photos(today.minusDays(1)), r("Zeig Fotos von gestern"))
        assertEquals(Command.CleanDownloads, r("Downloads aufräumen"))
    }

    @Test fun mail() {
        assertEquals(Command.SortMail, r("Sortier meine Mails"))
        assertEquals(Command.SortMail, r("räum mein Postfach auf"))
        assertEquals(Command.NewMail, r("Habe ich neue Mails?"))
        assertEquals(Command.NewMail, r("neue E-Mails"))
    }

    @Test fun control() {
        assertEquals(Command.Tap("Einstellungen"), r("Tippe auf Einstellungen"))
        assertEquals(Command.Navigate("back"), r("zurück"))
        assertEquals(Command.Navigate("down"), r("scroll runter"))
        assertEquals(Command.Control("such nach Lofi", "YouTube"), r("steuer in YouTube: such nach Lofi"))
        assertEquals(Command.Help, r("Hilfe"))
    }

    @Test fun times() {
        assertEquals(18 to 45, Router.parseTime("um 18.45 uhr"))
        assertEquals(19 to 0, Router.parseTime("um 7 abends"))
        assertNull(Router.parseTime("ohne zeit"))
    }
}

class MailRulesTest {
    private fun m(from: String, subject: String, unsub: Boolean = false, name: String = "X") =
        MailInfo("1", name, from, subject, unsub, false, true, 0)

    @Test fun categories() {
        assertEquals(MailCategory.BILLS, MailRules.classify(m("rechnung@telekom.de", "Ihre Rechnung für Dezember")))
        assertEquals(MailCategory.BILLS, MailRules.classify(m("noreply@stadtwerke.de", "Abrechnung inkl. 19 % MwSt")))
        assertEquals(MailCategory.ORDERS, MailRules.classify(m("versand@amazon.de", "Ihr Paket wurde versendet")))
        assertEquals(MailCategory.SECURITY, MailRules.classify(m("no-reply@accounts.google.com", "Sicherheitswarnung: neues Gerät")))
        assertEquals(MailCategory.SOCIAL, MailRules.classify(m("notification@facebookmail.com", "Du hast 3 neue Benachrichtigungen")))
        assertEquals(MailCategory.ADS, MailRules.classify(m("news@shop.de", "Black Friday: bis zu 50 % Rabatt", unsub = true)))
        assertEquals(MailCategory.NEWSLETTER, MailRules.classify(m("newsletter@zeit.de", "Die Woche im Überblick", unsub = true)))
        assertEquals(MailCategory.PERSONAL, MailRules.classify(m("tom.mueller@gmail.com", "Grillen am Samstag?")))
        assertEquals(MailCategory.IMPORTANT, MailRules.classify(m("lisa@gmx.de", "Dringend: Frist bis Montag")))
    }

    @Test fun aiWords() {
        assertEquals(MailCategory.BILLS, MailCategory.fromWord("Rechnungen"))
        assertEquals(MailCategory.ADS, MailCategory.fromWord("werbung."))
        assertEquals(MailCategory.SECURITY, MailCategory.fromWord("Konto & Sicherheit"))
        assertNull(MailCategory.fromWord("??"))
    }
}

class ControlAgentTest {
    @Test fun parse() {
        assertEquals(Step.Tap(3), ControlAgent.parse("TIPPE 3"))
        assertEquals(Step.Tap(12), ControlAgent.parse("Ich denke...\nTIPPE [12]"))
        assertEquals(Step.Type(2, "Lofi Musik"), ControlAgent.parse("SCHREIBE 2: Lofi Musik"))
        assertEquals(Step.Scroll(true), ControlAgent.parse("WISCHE RUNTER"))
        assertEquals(Step.Back, ControlAgent.parse("ZURÜCK"))
        assertEquals(Step.Done("Läuft."), ControlAgent.parse("FERTIG: Läuft."))
        assertTrue(ControlAgent.parse("keine Ahnung") is Step.Invalid)
        assertEquals(Step.Tap(4), ControlAgent.parse("<think>hm</think>TIPPE 4"))
    }

    @Test fun risky() {
        assertTrue(ControlAgent.isRisky("Senden"))
        assertTrue(ControlAgent.isRisky("Jetzt kaufen"))
        assertTrue(ControlAgent.isRisky("Löschen"))
        assertTrue(ControlAgent.isRisky("Zahlungspflichtig bestellen"))
        assertFalse(ControlAgent.isRisky("Suchen"))
        assertFalse(ControlAgent.isRisky("Einstellungen"))
    }
}

class ModelStoreTest {
    @Test fun choiceByRam() {
        // Android meldet beim 12-GB-S26-Ultra ca. 11,2 GB
        assertEquals(ModelStore.STRONG, ModelStore.recommended(11.2))
        assertEquals(ModelStore.STRONG, ModelStore.recommended(7.4))
        assertEquals(ModelStore.FAST, ModelStore.recommended(5.6))
        assertEquals(ModelStore.STRONG, ModelStore.recommended(0.0)) // unbekannt
        assertEquals(4096, ModelStore.contextTokens(11.2))
        assertEquals(2048, ModelStore.contextTokens(5.6))
        assertEquals(ModelStore.FAST, ModelStore.choiceFor("gemma-4-E2B-it.litertlm"))
        assertNull(ModelStore.choiceFor("Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.task"))
        for (c in ModelStore.CHOICES) {
            assertTrue(c.file.endsWith(ModelStore.EXT))
            assertEquals(64, c.sha256.length)
            assertTrue(c.size > 2_000_000_000L)
        }
        assertEquals(
            "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/main/gemma-4-E4B-it.litertlm?download=true",
            with(ModelStore) { ModelStore.STRONG.candidate().url },
        )
    }

    @Test fun streamPieces() {
        val sb = StringBuilder()
        for (p in listOf("Die ", "Hauptstadt ", "ist ", "Paris [1].")) LocalAi.merge(sb, p)
        assertEquals("Die Hauptstadt ist Paris [1].", sb.toString())
        // liefert die Laufzeit den ganzen Text statt eines Stücks, wird nichts doppelt
        LocalAi.merge(sb, "Die Hauptstadt ist Paris [1]. Mehr nicht.")
        assertEquals("Die Hauptstadt ist Paris [1]. Mehr nicht.", sb.toString())
        assertEquals("Antwort", LocalAi.clean("<think>hm</think> Antwort<end_of_turn>"))
    }

    @Test fun nameMatch() {
        val apps = listOf("Spotify", "Samsung Notes", "Google Maps", "YouTube Music", "YouTube")
        assertEquals("YouTube", PhoneTools.bestMatch("youtube", apps) { it })
        assertEquals("Samsung Notes", PhoneTools.bestMatch("notes", apps) { it })
        assertEquals("Spotify", PhoneTools.bestMatch("spotifei", apps) { it })
        assertNull(PhoneTools.bestMatch("Banking", apps) { it })
    }
}
