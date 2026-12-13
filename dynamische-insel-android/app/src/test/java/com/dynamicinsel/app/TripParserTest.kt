package com.dynamicinsel.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Lieferungen und Fahrten aus laufenden Benachrichtigungen. */
class TripParserTest {

    @Test
    fun foodDeliveryStages() {
        val a = TripParser.parse("com.yopeso.lieferando", "Bestellung bestätigt", "Pizzeria Da Mario", listOf("Lieferung 19:40–19:55"))!!
        assertFalse(a.ride)
        assertEquals(0, a.stage)
        assertEquals("19:40–19:55", a.eta)
        assertEquals("19:40–19:55", a.compact)
        val b = TripParser.parse("com.yopeso.lieferando", "Dein Essen wird zubereitet", "Noch 25-35 Min")!!
        assertEquals(1, b.stage)
        assertEquals("25–35 Min", b.minutes)
        val c = TripParser.parse("com.ubercab.eats", "Dein Essen ist unterwegs", "Fahrer Max · E-Bike", listOf("8 Min. · Ankunft 19:48"))!!
        assertEquals(2, c.stage)
        assertEquals("8 Min.", c.minutes)
        assertEquals("19:48", c.eta)
        assertEquals("Fahrer Max · E-Bike", c.detail)
        assertEquals(3, TripParser.parse("com.wolt.android", "Dein Essen ist da!", "Max wartet vor der Tür")!!.stage)
    }

    @Test
    fun rides() {
        val a = TripParser.parse("com.ubercab", "Fahrer wird gesucht", "")!!
        assertTrue(a.ride)
        assertEquals(0, a.stage)
        val b = TripParser.parse("com.ubercab", "Max ist in 4 Min. da", "VW Golf · B-AB 123")!!
        assertEquals("4 Min.", b.minutes)
        assertEquals(1, b.stage) // kommt noch (Anfahrt)
        assertEquals(2, TripParser.parse("com.ubercab", "Max ist da", "VW Golf · B-AB 123")!!.stage)
        val c = TripParser.parse("ee.mtakso.client", "Fahrer ist unterwegs zu dir", "Toyota Prius · 6 min")!!
        assertEquals(1, c.stage)
        assertEquals("6 min", c.minutes)
        assertEquals(3, TripParser.parse("taxi.android.client", "Unterwegs zum Ziel", "Ankunft 14:05")!!.stage)
        assertEquals(listOf("Gebucht", "Anfahrt", "Abholung", "Fahrt"), c.stageLabels)
    }

    @Test
    fun unknownAppsOnlyWhenItClearlyLooksLikeOne() {
        assertNotNull(TripParser.parse("com.example.pizza", "Deine Bestellung ist unterwegs", "Ankunft in 12 Minuten"))
        assertEquals("12 Minuten", TripParser.parse("com.example.pizza", "Deine Bestellung ist unterwegs", "Ankunft in 12 Minuten")!!.minutes)
        // Kein Liefer-/Fahrt-Bezug → keine Lieferung
        assertNull(TripParser.parse("com.example.sync", "Synchronisierung läuft", "Noch 3 Min."))
        // Bezug, aber weder Zeit noch Stand → nein
        assertNull(TripParser.parse("com.example.shop", "Bestellung", "Danke für deinen Einkauf"))
    }
}
