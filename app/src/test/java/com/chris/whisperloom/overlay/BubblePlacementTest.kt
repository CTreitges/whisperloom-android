package com.chris.whisperloom.overlay

import com.chris.whisperloom.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Positionsregeln des Knopfs am Textfeld (WA-BTN-POS) gegen das echte [BubblePlacement]:
 * ueber das Feld, im Feld haengend hoch, anderes Feld im Weg nach unten, sonst bleiben;
 * Bildschirmrand und offene Tastatur.
 */
class BubblePlacementTest {

    private val screenW = 1080
    private val screenH = 2400
    private val size = 200

    private val ohneEigenePosition = BubblePlacement.DEFAULT_POS

    private fun platz(
        feld: Box,
        andere: List<Box> = emptyList(),
        gemerkt: BubblePos = ohneEigenePosition,
        tastaturOben: Int? = null,
    ): Placement = BubblePlacement.place(
        FieldLayout(feld, andere, tastaturOben?.let { Box(0, it, screenW, screenH) }), size, size, gemerkt, screenW, screenH,
    )

    private fun knopf(p: Placement) = Box(p.pos.x, p.pos.y, p.pos.x + size, p.pos.y + size)

    @Test fun fall1_ohneEigenePositionUeberDemFeldRechtsbuendig() {
        val feld = Box(100, 1000, 900, 1100)
        val p = platz(feld)
        assertEquals(Placement.Reason.ABOVE_FIELD, p.reason)
        assertEquals(BubblePos(700, 800), p.pos)
        assertEquals("Unterkante an der Feld-Oberkante", feld.top, knopf(p).bottom)
        assertFalse(knopf(p).overlaps(feld))
    }

    @Test fun fall2_imFeldHaengendRutschtNachOben() {
        val feld = Box(100, 1000, 900, 1100)
        val p = platz(feld, gemerkt = BubblePos(300, 950))
        assertEquals(Placement.Reason.SLID_UP, p.reason)
        assertEquals("x bleibt, nur hoch", BubblePos(300, 800), p.pos)
        assertFalse(knopf(p).overlaps(feld))
    }

    @Test fun fall3_anderesFeldImWegWeichtNachUntenAus() {
        // Neuer Kontakt: Vorname direkt ueber dem Fokusfeld Nachname.
        val vorname = Box(100, 850, 900, 950)
        val nachname = Box(100, 1000, 900, 1100)
        val p = platz(nachname, andere = listOf(vorname), gemerkt = BubblePos(300, 950))
        assertEquals(Placement.Reason.DODGED_DOWN, p.reason)
        assertEquals("unter das Fokusfeld", BubblePos(300, 1100), p.pos)
        assertFalse(knopf(p).overlaps(vorname))
        assertFalse(knopf(p).overlaps(nachname))
    }

    @Test fun fall3b_ohneEigenePositionUeberDemFeldBelegtWeichtNachUntenAus() {
        val vorname = Box(100, 850, 900, 950)
        val nachname = Box(100, 1000, 900, 1100)
        val firma = Box(100, 1150, 900, 1250)
        val p = platz(nachname, andere = listOf(vorname, firma))
        assertEquals(Placement.Reason.DODGED_DOWN, p.reason)
        assertEquals("auch unter das naechste Feld darunter", BubblePos(700, 1250), p.pos)
        listOf(vorname, nachname, firma).forEach { assertFalse(knopf(p).overlaps(it)) }
    }

    @Test fun fall3c_dichtesFormularOhneFreienPlatzDirektUnterDasFokusfeld() {
        // Wie Kontakte > Neuer Kontakt mit offener Tastatur: vier Felder dicht untereinander.
        val vorname = Box(100, 850, 900, 950)
        val nachname = Box(100, 1000, 900, 1100)
        val firma = Box(100, 1150, 900, 1250)
        val telefon = Box(100, 1300, 900, 1400)
        val p = platz(nachname, andere = listOf(vorname, firma, telefon), tastaturOben = 1500)
        assertEquals(Placement.Reason.DODGED_DOWN, p.reason)
        assertEquals(BubblePos(700, 1100), p.pos)
        assertFalse("das Fokusfeld bleibt frei", knopf(p).overlaps(nachname))
        assertFalse("das Feld darueber bleibt frei", knopf(p).overlaps(vorname))
    }

    @Test fun fall4_vomNutzerVerschobenOhneKonfliktBleibt() {
        val feld = Box(100, 1000, 900, 1100)
        val anderes = Box(100, 1300, 900, 1400)
        val gemerkt = BubblePos(40, 400)
        val p = platz(feld, andere = listOf(anderes), gemerkt = gemerkt)
        assertEquals(Placement.Reason.KEPT, p.reason)
        assertEquals(gemerkt, p.pos)
    }

    @Test fun vomNutzerVerschobenUeberAnderemFeldWeichtNachUntenAus() {
        val feld = Box(100, 1500, 900, 1600)
        val anderes = Box(100, 400, 900, 500)
        val p = platz(feld, andere = listOf(anderes), gemerkt = BubblePos(40, 350))
        assertEquals(Placement.Reason.DODGED_DOWN, p.reason)
        assertEquals("knapp unter das andere Feld", BubblePos(40, 500), p.pos)
    }

    @Test fun bildschirmrand_feldGanzObenNichtDarueberSondernDarunter() {
        val feld = Box(0, 50, 1080, 150)
        val p = platz(feld)
        assertEquals(Placement.Reason.DODGED_DOWN, p.reason)
        assertEquals(BubblePos(880, 150), p.pos)
    }

    @Test fun bildschirmrand_gemerktAusserhalbWirdHereingeholt() {
        val feld = Box(100, 1000, 900, 1100)
        val p = platz(feld, gemerkt = BubblePos(5000, -300))
        assertEquals(Placement.Reason.KEPT, p.reason)
        assertEquals(BubblePos(screenW - size, 0), p.pos)
    }

    @Test fun bildschirmrand_feldBreiterAlsDerBildschirmRechtsbuendigImRand() {
        val feld = Box(-50, 1000, 1500, 1100)
        val p = platz(feld)
        assertEquals(BubblePos(screenW - size, 800), p.pos)
    }

    @Test fun tastaturOffen_knopfNieUnterDerTastatur() {
        val feld = Box(100, 600, 900, 700)
        val p = platz(feld, gemerkt = BubblePos(300, 1900), tastaturOben = 1500)
        assertEquals(Placement.Reason.KEPT, p.reason)
        assertEquals("Unterkante auf der Tastatur-Oberkante", BubblePos(300, 1300), p.pos)
    }

    @Test fun tastaturOffen_untenKeinPlatzBleibtUeberDemFokusfeld() {
        val oben = Box(100, 1050, 900, 1150)
        val feld = Box(100, 1200, 900, 1300)
        val p = platz(feld, andere = listOf(oben), gemerkt = BubblePos(300, 1150), tastaturOben = 1450)
        assertEquals("Ausweichen nach unten passt nicht ueber die Tastatur", Placement.Reason.SLID_UP, p.reason)
        assertEquals(BubblePos(300, 1000), p.pos)
        assertFalse("das Fokusfeld bleibt frei", knopf(p).overlaps(feld))
        assertTrue(knopf(p).bottom <= 1450)
    }

    @Test fun tastaturOffen_ausweichenGenauBisZurTastatur() {
        val oben = Box(100, 1050, 900, 1150)
        val feld = Box(100, 1200, 900, 1300)
        val p = platz(feld, andere = listOf(oben), gemerkt = BubblePos(300, 1150), tastaturOben = 1500)
        assertEquals(Placement.Reason.DODGED_DOWN, p.reason)
        assertEquals(BubblePos(300, 1300), p.pos)
    }

    @Test fun startpositionAusDenPrefsGiltNichtAlsEigenePosition() {
        assertFalse(BubblePlacement.isUserPosition(BubblePos(Prefs.DEFAULT_FLOAT_X, Prefs.DEFAULT_FLOAT_Y)))
        assertTrue(BubblePlacement.isUserPosition(BubblePos(Prefs.DEFAULT_FLOAT_X, Prefs.DEFAULT_FLOAT_Y + 1)))
    }

    @Test fun kantenDieSichNurBeruehrenUeberlappenNicht() {
        assertFalse(Box(0, 0, 10, 10).overlaps(Box(10, 0, 20, 10)))
        assertFalse(Box(0, 0, 10, 10).overlaps(Box(0, 10, 10, 20)))
        assertTrue(Box(0, 0, 10, 10).overlaps(Box(9, 9, 20, 20)))
    }
}
