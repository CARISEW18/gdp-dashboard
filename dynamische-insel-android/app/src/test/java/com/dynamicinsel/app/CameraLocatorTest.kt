package com.dynamicinsel.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraLocatorTest {

    @Test
    fun centeredHoleReportedCorrectly() {
        // FHD+ 1080 px, Kamera korrekt gemeldet (leicht daneben gerundet)
        val r = CameraLocator.locate(floatArrayOf(518f, 30f, 564f, 76f), 1080, 1440f / 1080f, 40f)
        assertEquals(540f, r.cx, 0.01f)
        assertEquals(53f, r.cy, 0.01f)
        assertFalse(r.scaled)
    }

    @Test
    fun holeReportedInPanelResolution() {
        // FHD+ 1080 px, Kamera aber in QHD+ (1440 px) gemeldet → läge bei x=720
        val r = CameraLocator.locate(floatArrayOf(690f, 40f, 750f, 100f), 1080, 1440f / 1080f, 40f)
        assertTrue(r.scaled)
        assertEquals(540f, r.cx, 0.01f)
        assertEquals(52.5f, r.cy, 0.01f)
    }

    @Test
    fun fullResolutionNeedsNoScaling() {
        val r = CameraLocator.locate(floatArrayOf(690f, 40f, 750f, 100f), 1440, 1f, 40f)
        assertFalse(r.scaled)
        assertEquals(720f, r.cx, 0.01f)
        assertEquals(70f, r.cy, 0.01f)
    }

    @Test
    fun offCenterCameraIsKept() {
        // Andere Handys: Kamera oben links → nicht in die Mitte schieben
        val r = CameraLocator.locate(floatArrayOf(60f, 30f, 120f, 90f), 1080, 1f, 40f)
        assertFalse(r.snapped)
        assertEquals(90f, r.cx, 0.01f)
    }

    @Test
    fun noCutoutFallsBackToCenter() {
        val r = CameraLocator.locate(null, 1080, 1f, 40f)
        assertFalse(r.found)
        assertEquals(540f, r.cx, 0.01f)
        assertEquals(40f, r.cy, 0.01f)
    }
}
