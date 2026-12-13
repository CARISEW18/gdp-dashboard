package com.dynamicinsel.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Route aus den Texten von Navigations- und Bahn-Benachrichtigungen. */
class NavParserTest {
    private val maps = "com.google.android.apps.maps"
    private val db = "de.hafas.android.db"

    @Test
    fun mapsGermanDistanceInTitle() {
        val n = NavParser.parse(maps, "300 m", "Rechts abbiegen auf Leopoldstraße", listOf("12 Min. · 3,4 km · Ankunft 14:32"))
        assertFalse(n.transit)
        assertEquals("300 m", n.distance)
        assertEquals("Rechts abbiegen auf Leopoldstraße", n.instruction)
        assertEquals("14:32", n.eta)
        assertEquals("12 Min.", n.remaining)
        assertEquals("3,4 km", n.routeDistance)
        assertEquals("300 m", n.compact)
        assertEquals("Ankunft 14:32 · 12 Min. · 3,4 km", n.summary)
    }

    @Test
    fun mapsEnglishDistanceInText() {
        val n = NavParser.parse(maps, "Turn right onto Main St", "0.2 mi", listOf("5 min · 1.1 mi · 2:45 PM ETA"))
        assertEquals("0.2 mi", n.distance)
        assertEquals("Turn right onto Main St", n.instruction)
        assertEquals("5 min", n.remaining)
        assertEquals("1.1 mi", n.routeDistance)
        assertEquals("2:45 PM", n.eta)
    }

    @Test
    fun distanceInsideInstructionAndShortChip() {
        val n = NavParser.parse("com.waze", "In 200m links abbiegen", "Richtung Hauptbahnhof", shortCritical = "200m")
        assertEquals("200 m", n.distance)
        assertEquals("links abbiegen", n.instruction)
        assertNull(n.eta)
        assertEquals("", n.summary)
        // Ohne Entfernung (z. B. „Route wird berechnet“) bleibt der Text stehen.
        val calc = NavParser.parse(maps, "Route wird berechnet …", "")
        assertNull(calc.distance)
        assertEquals("Route wird berechnet …", calc.instruction)
    }

    @Test
    fun dbNavigatorTrainJourney() {
        val n = NavParser.parse(db, "ICE 597 nach München Hbf", "Nächster Halt: Augsburg Hbf 14:32, Gleis 3 (+5)", listOf("noch 38 Min."))
        assertTrue(n.transit)
        assertEquals("ICE 597 nach München Hbf", n.instruction)
        assertEquals("Nächster Halt: Augsburg Hbf", n.detail)
        assertEquals("Gleis 3", n.platform)
        assertEquals("+5", n.delay)
        assertEquals("14:32", n.eta)
        assertEquals("38 Min.", n.remaining)
        assertEquals("38 Min.", n.compact)
    }

    @Test
    fun otherTransitAppsByWords() {
        val n = NavParser.parse("com.example.oepnv", "S 8 nach Flughafen", "Ankunft 9:05 · Gl. 2 nach Ostbahnhof")
        assertTrue(n.transit)
        assertEquals("9:05", n.eta)
        assertEquals("Gleis 2", n.platform)
        assertNull(n.delay)
        // Normale Navigation mit „Bus“-Wort im Straßennamen bleibt Navigation, wenn die App bekannt ist.
        assertFalse(NavParser.parse(maps, "100 m", "Links auf Busbahnhofstraße").transit)
    }
}
