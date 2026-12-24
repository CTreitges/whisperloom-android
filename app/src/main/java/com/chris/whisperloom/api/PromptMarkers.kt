package com.chris.whisperloom.api

import java.security.SecureRandom
import java.util.Random

/**
 * Steuer-Markierungen um fremden Text in Anfragen an das Textmodell (Vertrag „Plätze und eigene Modi“, Nachtrag V4
 * und V5). Zwei Schichten, damit fremder Text (Diktat, Markierung, geteilter Text) seinen Block nicht schliessen und
 * keine eigene Anweisung einschmuggeln kann:
 * - V5: Jede Anfrage bekommt einen neuen Zufalls-Begrenzer ([newBoundary]); alle Markierungen tragen ihn als Suffix
 *   (`<diktat-k3f9q…>`), und die Vorlage sagt, dass nur Markierungen mit genau diesem Begrenzer gelten.
 * - V4: Was im fremden Text wie eine Markierung aussieht, wird entschärft ([neutralize]).
 * Desktop: `PromptMarkers` mit derselben Regel.
 */
object PromptMarkers {

    /** Marker-Namen laut V4 (Groß/klein egal). */
    private val NAMES = listOf("diktat", "dictation", "auswahl", "selection", "anweisung", "instruction", "auftrag", "task")

    /** Öffnende Zeichen: `<`, `＜` (U+FF1C), `﹤` (U+FE64). */
    private const val OPENERS = "<＜﹤"

    /** Ersatz für das öffnende Zeichen einer entschärften Markierung. */
    const val SAFE_OPENER = '‹'

    /** Länge des Zufallsteils (V5: mindestens 10). */
    const val BOUNDARY_LENGTH = 12

    private const val ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789"

    private val SECURE = SecureRandom()

    /**
     * Entschärft jede Markierung im fremden Text (V4): ein öffnendes Zeichen, danach – Leerraum und Format-Zeichen
     * (Kategorie Cf je Codepoint, auch außerhalb der BMP, V5b) übersprungen – beliebig viele `/` oder `\`, dann ein Marker-Name (Format-Zeichen darin zählen
     * nicht) mit Wortgrenze dahinter. Nur das öffnende Zeichen wird zu [SAFE_OPENER]; sonst bleibt alles gleich.
     */
    fun neutralize(text: String): String {
        val sb = StringBuilder(text)
        for (i in text.indices) {
            if (text[i] in OPENERS && isMarkerAfter(text, i + 1)) sb.setCharAt(i, SAFE_OPENER)
        }
        return sb.toString()
    }

    /**
     * Neuer Zufallsteil für eine Anfrage (V5): [BOUNDARY_LENGTH] Zeichen aus `[a-z0-9]`, neu gezogen, solange einer
     * der fremden Texte ihn enthält (Groß/klein egal).
     * @param random nur für Tests austauschbar; sonst der kryptografische Zufallsgenerator.
     */
    fun newBoundary(vararg foreign: String, random: Random = SECURE): String {
        while (true) {
            val b = String(CharArray(BOUNDARY_LENGTH) { ALPHABET[random.nextInt(ALPHABET.length)] })
            if (foreign.none { it.contains(b, ignoreCase = true) }) return b
        }
    }

    /** Der Begrenzer einer Nutzer-Nachricht, die mit einem Block aus [wrap] beginnt; sonst null. */
    fun boundaryOf(userText: String): String? = LEADING_BLOCK.find(userText)?.groupValues?.get(1)

    private val LEADING_BLOCK = Regex("\\A<[a-z]+-([a-z0-9]{$BOUNDARY_LENGTH})>")

    /** Ein Block `<name-b>` … `</name-b>` um den entschärften Inhalt. */
    fun wrap(name: String, boundary: String, content: String): String =
        "<$name-$boundary>\n${neutralize(content)}\n</$name-$boundary>"

    // Alle Prüfungen laufen je Unicode-Codepoint (V5b), damit Format-Zeichen außerhalb der BMP (Tag-Zeichen
    // U+E0001, U+E0020–U+E007F, als Surrogat-Paar zwei `Char`) genauso übersprungen werden wie solche in der BMP.

    private fun isMarkerAfter(text: String, start: Int): Boolean {
        var j = start
        while (j < text.length) {
            val cp = text.codePointAt(j)
            if (!(skippable(cp) || cp == '/'.code || cp == '\\'.code)) break
            j += Character.charCount(cp)
        }
        return NAMES.any { name -> nameEnd(text, j, name)?.let { boundaryAt(text, it) } == true }
    }

    /** Ende des Marker-Namens ab [start] (Format-Zeichen darin übersprungen) oder null. */
    private fun nameEnd(text: String, start: Int, name: String): Int? {
        var j = start
        for (c in name) {
            j = skipFormat(text, j)
            if (j >= text.length || text[j].lowercaseChar() != c) return null
            j++
        }
        return j
    }

    /** Wortgrenze nach dem Namen: Textende oder kein Buchstabe, keine Ziffer, kein `_` (Format-Zeichen übersprungen). */
    private fun boundaryAt(text: String, end: Int): Boolean {
        val j = skipFormat(text, end)
        if (j >= text.length) return true
        val cp = text.codePointAt(j)
        return !(Character.isLetterOrDigit(cp) || cp == '_'.code)
    }

    /** Erste Position ab [start], an der kein Format-Zeichen steht. */
    private fun skipFormat(text: String, start: Int): Int {
        var j = start
        while (j < text.length) {
            val cp = text.codePointAt(j)
            if (!isFormat(cp)) break
            j += Character.charCount(cp)
        }
        return j
    }

    /**
     * Leerraum oder Format-Zeichen. `Character.isWhitespace` allein kennt keine geschützten Leerzeichen
     * (U+00A0, U+2007, U+202F); `isSpaceChar` deckt jeden Unicode-Leerraum der Kategorie Z ab.
     */
    private fun skippable(cp: Int) = Character.isWhitespace(cp) || Character.isSpaceChar(cp) || isFormat(cp)

    private fun isFormat(cp: Int) = Character.getType(cp) == Character.FORMAT.toInt()
}
