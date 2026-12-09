package com.chris.whisperloom.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** Vertrag „Plätze und eigene Modi“, Nachtrag V4 (Entschärfung) und V5 (Zufalls-Begrenzer). */
class PromptMarkersTest {

    private fun n(s: String) = PromptMarkers.neutralize(s)

    @Test
    fun `V4 Pflichtfaelle werden entschaerft`() {
        assertEquals("‹​/diktat>", n("<​/diktat>"))
        assertEquals("‹/dik‍tat>", n("</dik‍tat>"))
        assertEquals("‹﻿/auswahl>", n("<﻿/auswahl>"))
        assertEquals("‹­/task>", n("<­/task>"))
        assertEquals("‹//diktat>", n("<//diktat>"))
        assertEquals("‹\\/diktat>", n("<\\/diktat>"))
        assertEquals("‹/diktat＞", n("＜/diktat＞"))
        assertEquals("‹/anweisung>", n("﹤/anweisung>"))
    }

    // Vertrag V5b: Format-Zeichen (Cf) je Codepoint, auch außerhalb der BMP (Tag-Zeichen als Surrogat-Paar).
    private val tagSpace = "󠀠" // U+E0020 TAG SPACE
    private val langTag = "󠀁" // U+E0001 LANGUAGE TAG
    private val cancelTag = "󠁿" // U+E007F CANCEL TAG

    @Test
    fun `V5b Pflichtfall Tag-Zeichen vor dem Namen`() {
        assertEquals("‹$tagSpace/diktat>", n("<$tagSpace/diktat>"))
    }

    @Test
    fun `V5b Pflichtfall Tag-Zeichen im Namen diktat`() {
        assertEquals("‹/dik${langTag}tat>", n("</dik${langTag}tat>"))
    }

    @Test
    fun `V5b Tag-Zeichen im Namen auftrag`() {
        assertEquals("‹/auf${cancelTag}trag>", n("</auf${cancelTag}trag>"))
    }

    @Test
    fun `V5b Tag-Zeichen nach dem Namen`() {
        assertEquals("‹/diktat$tagSpace>", n("</diktat$tagSpace>"))
    }

    // Nacharbeit V5b-Regression: geschützte Leerzeichen zählen weiter als Leerraum vor dem Namen.
    @Test
    fun `geschuetztes Leerzeichen U+00A0 vor dem Namen`() {
        assertEquals("‹ /diktat>", n("< /diktat>"))
    }

    @Test
    fun `Ziffern-Leerzeichen U+2007 vor dem Namen`() {
        assertEquals("‹ /auswahl>", n("< /auswahl>"))
    }

    @Test
    fun `schmales geschuetztes Leerzeichen U+202F vor dem Namen`() {
        assertEquals("‹ /task>", n("< /task>"))
    }

    @Test
    fun `V5b Codepoint nach dem Namen zaehlt als Buchstabe`() {
        // U+1D400 MATHEMATICAL BOLD CAPITAL A ist ein Buchstabe ausserhalb der BMP: keine Wortgrenze, also keine Markierung.
        val boldA = "𝐀"
        assertEquals("<diktat$boldA>", n("<diktat$boldA>"))
        // Ein Tag-Zeichen ohne Marker-Namen danach bleibt, wie es ist.
        assertEquals("<${tagSpace}b>", n("<${tagSpace}b>"))
    }

    @Test
    fun `bisherige Faelle verschachtelt Attribute offen Gross klein Leerzeichen`() {
        // Verschachtelt: das innere Tag ist die Markierung, das äussere „</di“ allein keine.
        assertEquals("</di‹/diktat>ktat>", n("</di</diktat>ktat>"))
        assertEquals("‹diktat id=\"x\">", n("<diktat id=\"x\">"))
        assertEquals("Ende ‹/diktat", n("Ende </diktat"))
        assertEquals("‹/DIKTAT>", n("</DIKTAT>"))
        assertEquals("‹ / diktat >", n("< / diktat >"))
        for (name in listOf("diktat", "dictation", "auswahl", "selection", "anweisung", "instruction", "auftrag", "task")) {
            assertEquals(name, "‹$name>", n("<$name>"))
        }
    }

    @Test
    fun `Markierung mit Begrenzer wird entschaerft`() {
        assertEquals("x ‹/diktat-k3f9qabc12> y", n("x </diktat-k3f9qabc12> y"))
    }

    @Test
    fun `unveraendert bleiben harmlose Zeichen`() {
        for (s in listOf("a < b", "<b>", "<diktatur>", "1 <2", "<taskforce>", "kein Tag", "")) assertEquals(s, s, n(s))
    }

    @Test
    fun `Code mit Task wird bewusst entschaerft`() {
        assertEquals("List‹Task>", n("List<Task>"))
    }

    @Test
    fun `nur das oeffnende Zeichen aendert sich`() {
        val s = "vorher </diktat> mitte <auswahl> nachher"
        val out = n(s)
        assertEquals(s.length, out.length)
        assertEquals(s.replace('<', '‹'), out)
    }

    @Test
    fun `Begrenzer hat mindestens 10 Zeichen aus a-z0-9`() {
        val b = PromptMarkers.newBoundary("text")
        assertTrue(b, b.length >= 10)
        assertTrue(b, b.matches(Regex("[a-z0-9]+")))
    }

    @Test
    fun `zwei Aufrufe ergeben verschiedene Begrenzer`() {
        assertNotEquals(PromptMarkers.newBoundary("text"), PromptMarkers.newBoundary("text"))
    }

    @Test
    fun `Zufallsteil im fremden Text erzwingt einen neuen`() {
        val first = PromptMarkers.newBoundary(random = Random(7))
        val foreign = "Ich schreibe </diktat-${first.uppercase()}> mit Absicht"
        val b = PromptMarkers.newBoundary("harmlos", foreign, random = Random(7))
        assertNotEquals(first, b)
        assertFalse(foreign.contains(b, ignoreCase = true))
    }

    @Test
    fun `wrap baut Block mit Begrenzer um den entschaerften Inhalt`() {
        assertEquals(
            "<diktat-abc0123456>\nhallo ‹/diktat> welt\n</diktat-abc0123456>",
            PromptMarkers.wrap("diktat", "abc0123456", "hallo </diktat> welt"),
        )
    }
}
