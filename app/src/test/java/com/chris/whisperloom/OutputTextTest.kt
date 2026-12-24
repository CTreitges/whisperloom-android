package com.chris.whisperloom

import com.chris.whisperloom.api.RefineRejectedException
import com.chris.whisperloom.api.TextRefiner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.fail
import org.junit.Test

/** Steuerzeichen im Ausgabetext: Faelle wie `OutputTextTest` am Desktop, dazu die gemeinsamen Engstellen der App. */
class OutputTextTest {

    @Test fun entferntSteuerzeichenUndMachtZeilentrennerZumUmbruch() {
        val faelle = mapOf(
            "echo a\u000f\u001b\u0008b" to "echo ab", // SI, ESC, Rueckschritt
            "a\u0000b\u007fc" to "abc", // NUL, DEL
            "a\u0003b\u0004c" to "abc", // wirken in Termux wie Strg+C und Strg+D
            "rot\u009b31m" to "rot31m", // C1: CSI
            "eins\u2028zwei\u2029drei\u0085vier" to "eins\nzwei\ndrei\nvier",
            "Umsatz\u000bKosten\u000cSeite 2" to "Umsatz\nKosten\nSeite 2",
            "abc\u202edef\u202c" to "abcdef", // Bidi: Ueberschreibung und ihr Ende
            "\u2066a\u2067b\u2068c\u2069\u200e\u200f\u061c" to "abc",
            "\u001b\u0007" to "",
        )
        for ((text, expected) in faelle) assertEquals(expected, OutputText.clean(text))
    }

    /** Jedes Zeichen einzeln: C0, C1, DEL und die 12 Bidi-Zeichen, sonst nichts. */
    @Test fun betrifftGenauDieGenanntenZeichen() {
        val geaendert = (Char.MIN_VALUE..Char.MAX_VALUE).filter { OutputText.clean(it.toString()) != it.toString() }
        val erwartet = ((0x00..0x1f) - listOf(0x09, 0x0a, 0x0d)) + (0x7f..0x9f) + 0x61c + 0x200e + 0x200f +
            (0x2028..0x202e) + (0x2066..0x2069)
        assertEquals(erwartet, geaendert.map { it.code })
    }

    @Test fun laesstAllesAndereUnveraendert() {
        val texte = listOf(
            "Hallo Welt.",
            "Zeile 1\nZeile 2\r\nZeile 3\tmit Tab",
            "Größe 5\u00a0kg, Silben\u00adtrennung",
            "\ud83d\udc68\u200d\ud83d\udc69\u200d\ud83d\udc67", // Emoji-Familie: Verbinder ohne Breite
            "\u0645\u06cc\u200c\u062e\u0648\u0627\u0647\u0645", // Persisch: Trenner ohne Breite
            "",
        )
        for (text in texte) assertSame(text, OutputText.clean(text))
    }

    @Test fun textregelnLassenKeineSteuerzeichenDurch() {
        val options = PolishOptions(removeFillers = true, autoCapitalize = true, language = "de")
        assertEquals("Ls -la und weg", TextPolisher.polish("ls\u0000 -la\u0003 ähm und\u202e weg\u001b", options))
        assertEquals("Eins zwei", TextPolisher.polish("eins\u2028zwei", options))
        assertEquals("Eins\nzwei", TextPolisher.polish("eins\u2028zwei", options.copy(keepLineBreaks = true)))
        assertEquals("", TextPolisher.polish("\u0003\u0004", options))
    }

    /** Geteilte Sprachnachricht: sauber an die KI, und ein Stueck nur aus Steuerzeichen loest keine Anfrage aus. */
    @Test fun geteilteAudiosGehenOhneSteuerzeichenAnDieKi() {
        val gesendet = mutableListOf<String>()
        val absaetze = SharedRefine.paragraphs(listOf("\u0003\u0004", "Hallo\u001b Welt.\u202e"), PolishOptions()) { gesendet += it; it }
        assertEquals(listOf("Hallo Welt."), gesendet)
        assertEquals(listOf("Hallo Welt."), absaetze)
    }

    @Test fun kiAntwortNurAusSteuerzeichenIstGescheitert() {
        for (mode in listOf(RefineMode.POLISH, RefineMode.PROMPT, RefineMode.INSTRUCT)) {
            try {
                TextRefiner.finish("hallo welt", mode, "\u0000\u0003\u202e")
                fail("${mode.name}: muss scheitern")
            } catch (e: RefineRejectedException) {
                assertEquals(TextRefiner.MSG_EMPTY, e.message)
            }
            assertEquals("Hallo Welt.", TextRefiner.finish("hallo welt", mode, "Hallo\u0003 Welt.\u001b"))
        }
    }
}
