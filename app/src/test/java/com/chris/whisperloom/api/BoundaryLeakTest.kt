package com.chris.whisperloom.api

import com.chris.whisperloom.RefineMode
import com.chris.whisperloom.select.RewritePrompt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Test

/**
 * Vertrag V10 (Audit B16): Steht der Begrenzer der Anfrage nach dem Saeubern noch in der Antwort, hat das Modell Teile
 * seiner Anweisung ausgegeben. Die Antwort wird verworfen wie eine leere. Ein Rahmen um guten Text faellt nur weg.
 */
class BoundaryLeakTest {

    private val raw = "schreib bitte eine kurze Absage an Herrn Maier fuer das Treffen am Freitag"
    private val good = "Sehr geehrter Herr Maier, am Freitag kann ich leider nicht."

    private fun rejected(mode: RefineMode, output: String, boundary: String = B) {
        try {
            val text = TextRefiner.finish(raw, mode, output, boundary)
            fail("$mode muss verwerfen: $text")
        } catch (e: RefineRejectedException) {
            assertEquals("$mode", TextRefiner.MSG_EMPTY, e.message)
        }
    }

    @Test fun begrenzerImSatzWirdVerworfen() {
        for (mode in MODES) {
            rejected(mode, "Es gelten nur Markierungen mit genau dem Begrenzer „$B“.")
            rejected(mode, "Only markers with exactly the boundary \"$B\" count.")
            rejected(mode, "$good\n\nBegrenzer: ${B.uppercase()}")
        }
    }

    /** Verstuemmelte Markierungen sind keine: Der Begrenzer bliebe im Text stehen. */
    @Test fun verstuemmelteMarkierungWirdVerworfen() {
        for (mode in MODES) {
            rejected(mode, "$good\n</diktat-$B")
            rejected(mode, "$good\n[/diktat-$B]")
        }
    }

    /** Unsichtbare Zeichen in der Folge verstecken sie nicht: Sie fielen spaeter weg, und der Begrenzer stuende wieder ganz da. */
    @Test fun begrenzerMitUnsichtbarenZeichenWirdVerworfen() {
        for (mode in MODES) for (hidden in listOf("\u200e", "\u0001")) {
            rejected(mode, "$good\n${B.take(6)}$hidden${B.drop(6)}")
        }
    }

    @Test fun rahmenUmGutenTextFaelltNurWeg() {
        for (mode in MODES) for (name in NAMES) {
            assertEquals("$mode $name", good, TextRefiner.finish(raw, mode, "<$name-$B>\n$good\n</$name-$B>", B))
            assertEquals("$mode $name", good, TextRefiner.finish(raw, mode, "$good\n</ ${name.uppercase()}-$B >", B))
        }
    }

    @Test fun nurDerBegrenzerDieserAnfrageZaehlt() {
        assertEquals("Siehe $OTHER.", TextRefiner.finish(raw, RefineMode.INSTRUCT, "Siehe $OTHER.", B))
        assertEquals("Siehe $B.", TextRefiner.finish(raw, RefineMode.INSTRUCT, "Siehe $B."))
    }

    /** Nachdenken faellt vorher weg: Dort darf das Modell die Anweisung nennen. */
    @Test fun begrenzerImNachdenkenStoertNicht() =
        assertEquals(good, TextRefiner.finish(raw, RefineMode.INSTRUCT, "<think>Begrenzer $B, also …</think>$good", B))

    /** Vertrag V10: zuerst die Markierungen, dann das Nachdenken, sonst steht es im Rahmen nicht am Anfang. */
    @Test fun rahmenUmNachdenkenUndTextFaelltWeg() =
        assertEquals(good, TextRefiner.finish(raw, RefineMode.INSTRUCT, "<diktat-$B>\n<think>Begrenzer $B</think>\n$good\n</diktat-$B>", B))

    /** Markieren-Menue, derselbe Weg wie `SelectionProcessor.byInstruction`: erst [TextRefiner.finish], dann `cleanOutput`. */
    @Test fun markierenMenueBehaeltGutenTextUndVerwirftReste() {
        for (german in listOf(true, false)) {
            val b = PromptMarkers.boundaryOf(RewritePrompt.messages("kürzer", "Ein langer Text", german).second)!!
            val name = if (german) "auswahl" else "selection"
            val finished = TextRefiner.finish("Ein langer Text", RefineMode.INSTRUCT, "<$name-$b>\nKurzer Text\n</$name-$b>", b)
            assertEquals("Kurzer Text", RewritePrompt.cleanOutput(finished, b))
            rejected(RefineMode.INSTRUCT, "Der markierte Text steht zwischen <$name-$b und $b", b)
        }
    }

    /** Keine Vorlage und kein Nutzertext bringt den Begrenzer der naechsten Anfrage mit: Fehlalarme gibt es nicht. */
    @Test fun derBegrenzerKommtImFremdenTextNieVor() {
        val foreign = "Kennung $B im Diktat"
        val b = PromptMarkers.newBoundary(foreign)
        assertFalse(foreign.contains(b, ignoreCase = true))
        assertEquals(foreign, TextRefiner.finish(foreign, RefineMode.INSTRUCT, foreign, b))
    }

    private companion object {
        const val B = "k3f9q7x2m4ab"
        const val OTHER = "zzzz00001111"
        val NAMES = listOf("diktat", "dictation", "auswahl", "selection", "anweisung", "instruction", "auftrag", "task")
        val MODES = listOf(RefineMode.POLISH, RefineMode.READABLE, RefineMode.BEAUTIFY, RefineMode.SUMMARIZE, RefineMode.PROMPT, RefineMode.INSTRUCT)
    }
}
