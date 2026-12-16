package com.chris.whisperloom.overlay

import com.chris.whisperloom.a11y.FieldFocus
import com.chris.whisperloom.a11y.FieldKey
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Regel, wann ein offenes Verlaufs-Fenster schliesst (WA-BTN-HISTORY, Review Runde 1). */
class HistoryPanelGuardTest {

    private val feld = FieldKey(windowId = 7, nodeId = 101)

    private fun meldung(field: FieldKey?, password: Boolean = false, keyboardOpen: Boolean = true) =
        FieldFocus(field, password, keyboardOpen)

    @Test fun eigenerFokusUndGleichesFensterSchliessenNicht() {
        // Panel nimmt den Fokus, Tastatur zu: kein Feld gemeldet
        assertFalse(HistoryPanelGuard.closesOn(meldung(null, keyboardOpen = false), feld, locked = false))
        // Feld blieb fokussiert (Panel ohne Fokus)
        assertFalse(HistoryPanelGuard.closesOn(meldung(feld), feld, locked = false))
        // anderes Feld im selben Fenster
        assertFalse(HistoryPanelGuard.closesOn(meldung(FieldKey(7, 202)), feld, locked = false))
    }

    @Test fun sperreSchliesstImmer() {
        assertTrue(HistoryPanelGuard.closesOn(meldung(feld), feld, locked = true))
        assertTrue(HistoryPanelGuard.closesOn(meldung(null, keyboardOpen = false), feld, locked = true))
    }

    @Test fun bedienungshilfeAusSchliesst() {
        assertTrue(HistoryPanelGuard.closesOn(null, feld, locked = false))
    }

    @Test fun passwortfeldSchliesst() {
        assertTrue(HistoryPanelGuard.closesOn(meldung(feld, password = true), feld, locked = false))
    }

    @Test fun feldInAnderemFensterSchliesst() {
        assertTrue(HistoryPanelGuard.closesOn(meldung(FieldKey(99, 5)), feld, locked = false))
        // Ohne bekanntes Feld beim Oeffnen schliesst jedes gemeldete Feld
        assertTrue(HistoryPanelGuard.closesOn(meldung(feld), null, locked = false))
        assertFalse(HistoryPanelGuard.closesOn(meldung(null), null, locked = false))
    }

    private val own = "com.chris.whisperloom"

    @Test fun andereAppVornSchliesst() {
        assertTrue(HistoryPanelGuard.leftApp("com.android.settings", "com.example.chat", own))
        // Geoeffnet ueber der eigenen App, dann eine fremde App vorn
        assertTrue(HistoryPanelGuard.leftApp("com.example.chat", own, own))
        // Beim Oeffnen keine App bekannt: die erste fremde App vorn schliesst (Kompass 01a25905)
        assertTrue(HistoryPanelGuard.leftApp("com.android.settings", null, own))
        // App ohne lesbare Wurzel vorn (Kennung statt Paket)
        assertTrue(HistoryPanelGuard.leftApp("window:41", "com.example.chat", own))
    }

    @Test fun gleicheEigeneOderKeineAppSchliesstNicht() {
        assertFalse(HistoryPanelGuard.leftApp("com.example.chat", "com.example.chat", own))
        assertFalse(HistoryPanelGuard.leftApp("window:41", "window:41", own))
        assertFalse(HistoryPanelGuard.leftApp(own, "com.example.chat", own))
        assertFalse(HistoryPanelGuard.leftApp(own, null, own))
        assertFalse(HistoryPanelGuard.leftApp(null, "com.example.chat", own))
    }
}
