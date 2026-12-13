package com.dynamicinsel.app

import android.app.NotificationManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Welche laufenden Benachrichtigungen in die Insel kommen. */
class LivePolicyTest {

    private fun input(
        ongoing: Boolean = true,
        chrono: Boolean = false,
        promoted: Boolean = false,
        category: String? = null,
        progressMax: Int = 0,
        indeterminate: Boolean = false,
        isCall: Boolean = false,
        incoming: Boolean = false,
        importance: Int = NotificationManager.IMPORTANCE_DEFAULT,
        hasTitle: Boolean = true,
        systemApp: Boolean = false,
        mode: Int = LivePolicy.MODE_AUTO,
        navApp: Boolean = false,
    ) = LivePolicy.Input(ongoing, chrono, promoted, category, progressMax, indeterminate, isCall, incoming,
        importance, hasTitle, systemApp, mode, navApp)

    @Test
    fun callsTimersAndDownloads() {
        assertEquals(LiveKind.CALL_INCOMING, LivePolicy.kind(input(ongoing = false, incoming = true)))
        assertEquals(LiveKind.CALL, LivePolicy.kind(input(isCall = true)))
        assertEquals(LiveKind.CHRONO, LivePolicy.kind(input(chrono = true)))
        assertEquals(LiveKind.PROGRESS, LivePolicy.kind(input(progressMax = 100)))
        assertEquals(LiveKind.PROGRESS, LivePolicy.kind(input(indeterminate = true, category = "progress")))
        assertEquals(LiveKind.NAVIGATION, LivePolicy.kind(input(category = "navigation", importance = 2)))
        assertEquals(LiveKind.GENERIC, LivePolicy.kind(input(promoted = true, importance = 2)))
    }

    @Test
    fun anyAppWithVisibleOngoingNotificationShowsUp() {
        // z. B. Lieferdienst, Fahrdienst, Spielstand – ohne besondere Kategorie
        assertEquals(LiveKind.GENERIC, LivePolicy.kind(input()))
        assertEquals(LiveKind.GENERIC, LivePolicy.kind(input(category = "workout", importance = 2)))
    }

    @Test
    fun backgroundNoiseStaysOut() {
        assertNull(LivePolicy.kind(input(ongoing = false)))
        assertNull(LivePolicy.kind(input(importance = NotificationManager.IMPORTANCE_LOW)))
        assertNull(LivePolicy.kind(input(category = "service")))
        assertNull(LivePolicy.kind(input(category = "transport")))
        assertNull(LivePolicy.kind(input(systemApp = true)))
        assertNull(LivePolicy.kind(input(hasTitle = false)))
    }

    @Test
    fun perAppModes() {
        // "Immer zeigen" holt auch leise Dienste in die Insel …
        assertEquals(LiveKind.GENERIC, LivePolicy.kind(input(category = "service", importance = 1, mode = LivePolicy.MODE_ALWAYS)))
        // … aber nicht abgeschlossene Meldungen.
        assertNull(LivePolicy.kind(input(ongoing = false, mode = LivePolicy.MODE_ALWAYS)))
        // "Aus" blendet alles aus, sogar Timer und Anrufe.
        assertNull(LivePolicy.kind(input(chrono = true, mode = LivePolicy.MODE_OFF)))
        assertNull(LivePolicy.kind(input(incoming = true, mode = LivePolicy.MODE_OFF)))
    }

    private fun stack(
        clearable: Boolean = true, ongoing: Boolean = false, groupSummary: Boolean = false, media: Boolean = false,
        importance: Int = NotificationManager.IMPORTANCE_LOW, hasContent: Boolean = true, suspended: Boolean = false,
        mode: Int = LivePolicy.MODE_AUTO,
    ) = LivePolicy.stackable(clearable, ongoing, groupSummary, media, importance, hasContent, suspended, mode)

    @Test
    fun everyNotificationInTheShadeIsStacked() {
        // Auch leise (lautlose) Benachrichtigungen stehen in der Leiste → in den Stapel.
        assertTrue(stack())
        assertTrue(stack(importance = NotificationManager.IMPORTANCE_MIN))
        assertTrue(stack(importance = NotificationManager.IMPORTANCE_HIGH, mode = LivePolicy.MODE_ALWAYS))
        // Nicht: laufende, nicht wegwischbare, Musik-Player, Gruppen-Zusammenfassung, leere, "Aus".
        assertFalse(stack(ongoing = true))
        assertFalse(stack(clearable = false))
        assertFalse(stack(media = true))
        assertFalse(stack(groupSummary = true))
        assertFalse(stack(hasContent = false))
        assertFalse(stack(suspended = true))
        assertFalse(stack(importance = NotificationManager.IMPORTANCE_NONE))
        assertFalse(stack(mode = LivePolicy.MODE_OFF))
        // Stapel liegt über pausierter Musik (40), unter Downloads.
        assertTrue(LivePolicy.NOTIFICATIONS_PRIORITY in 41 until LivePolicy.priority(LiveKind.PROGRESS, true))
    }

    @Test
    fun navigationAndTrainApps() {
        // Maps/DB Navigator: laufende Meldung = Route, auch mit Fortschrittsbalken oder ohne Kategorie.
        assertEquals(LiveKind.NAVIGATION, LivePolicy.kind(input(navApp = true, progressMax = 100)))
        assertEquals(LiveKind.NAVIGATION, LivePolicy.kind(input(navApp = true, importance = 2)))
        assertEquals(LiveKind.NAVIGATION, LivePolicy.kind(input(category = "navigation", chrono = true)))
        // … aber nicht deren normale Benachrichtigungen oder Hintergrunddienste.
        assertNull(LivePolicy.kind(input(navApp = true, ongoing = false)))
        assertNull(LivePolicy.kind(input(navApp = true, category = "service")))
        assertTrue(LivePolicy.priority(LiveKind.NAVIGATION, true) > LivePolicy.priority(LiveKind.GENERIC, true))
    }

    @Test
    fun priorities() {
        val order = listOf(LiveKind.CALL_INCOMING, LiveKind.RECORDING, LiveKind.CALL, LiveKind.CHRONO, LiveKind.NAVIGATION, LiveKind.TRIP, LiveKind.GENERIC, LiveKind.PROGRESS)
            .map { LivePolicy.priority(it, explicit = true) }
        assertEquals(order.sortedDescending(), order)
        assertTrue(LivePolicy.priority(LiveKind.GENERIC, true) > LivePolicy.priority(LiveKind.GENERIC, false))
    }
}
