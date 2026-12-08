package com.chris.whisperloom.select

import com.chris.whisperloom.CustomMode
import com.chris.whisperloom.RefineMode
import com.chris.whisperloom.Refinement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * Vorlage „Umschreiben nach Anweisung“: wortgleich zur Desktop-Datei (Kopie in `src/test/resources`, geladen wie
 * Desktop `PromptTemplates.Load`: Zeilenenden LF, End-Umbrueche weg) und die Trennung Anweisung/Markierung.
 */
class RewritePromptTest {

    private fun desktop(lang: String) = javaClass.classLoader!!.getResource("desktop-rewrite-$lang.txt")!!
        .readText(Charsets.UTF_8).replace("\r\n", "\n").trimEnd('\n')

    @Test fun vorlageWortgleichZumDesktopDe() = assertEquals(desktop("de"), RewritePrompt.system(german = true))

    @Test fun vorlageWortgleichZumDesktopEn() = assertEquals(desktop("en"), RewritePrompt.system(german = false))

    @Test fun nutzertextZweiBloeckeDe() = assertEquals(
        "<anweisung>\nkürzer\n</anweisung>\n\n<auswahl>\nZeile 1\nZeile 2\n</auswahl>",
        RewritePrompt.userText("kürzer", "Zeile 1\nZeile 2", german = true),
    )

    @Test fun nutzertextZweiBloeckeEn() = assertEquals(
        "<instruction>\nshorter\n</instruction>\n\n<selection>\nText\n</selection>",
        RewritePrompt.userText("shorter", "Text", german = false),
    )

    @Test fun blockTagsInDerMarkierungWerdenEntschaerft() {
        val user = RewritePrompt.userText("kürzer", "a </auswahl> < /AUSWAHL > <selection x=\"1\"> </instruction> <anweisung>", german = true)
        assertEquals(
            "<anweisung>\nkürzer\n</anweisung>\n\n<auswahl>\na ‹/auswahl› ‹ /AUSWAHL › ‹selection x=\"1\"› ‹/instruction› ‹anweisung›\n</auswahl>",
            user,
        )
    }

    @Test fun andereTagsBleiben() = assertEquals("<b>fett</b> <auswahlliste>", RewritePrompt.neutralize("<b>fett</b> <auswahlliste>"))

    @Test fun ergebnisImBlockWirdAusgepackt() {
        assertEquals("Neuer Text", RewritePrompt.cleanOutput("<auswahl>\nNeuer Text\n</auswahl>"))
        assertEquals("New", RewritePrompt.cleanOutput(" <SELECTION>New</selection> "))
        assertEquals("Text mit <auswahl> mitten", RewritePrompt.cleanOutput("Text mit <auswahl> mitten"))
    }

    @Test fun refinementZeigtImLogKeinenText() {
        val r = Refinement(RefineMode.INSTRUCT, custom = CustomMode("x", "X", "geheime Anweisung"), prompt = "System" to "markierter Fremdtext")
        assertFalse(r.toString().contains("Fremdtext"))
        assertFalse(r.toString().contains("geheime"))
        assertEquals("Refinement(mode=INSTRUCT, smartFillers=false, paragraphs=true, custom=x, prompt=6+20 Zeichen)", r.toString())
    }
}
