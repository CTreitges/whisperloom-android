package com.chris.whisperloom

/**
 * Bereinigung des Ausgabetexts: Steuerzeichen aus einem Modell-Ergebnis oder von einem fremden Server fallen weg,
 * bevor der Text ins Feld oder in den Verlauf kommt (aeltere Verlaufseintraege bleiben, wie sie sind). In Terminal-Apps
 * wirken sie wie Strg-Tasten (U+0003 wie Strg+C), Bidi-Steuerzeichen lassen Text anders aussehen, als er ist. Regeln wie `OutputText.Clean` am Desktop; rein, JVM-testbar.
 *
 * Mit festen Zeichen statt Regex-Klassen: `\s` und `\p{Cc}` umfassen auf dem Geraet (ICU) mehr als im JVM-Test.
 */
object OutputText {

    /**
     * Entfernt C0- und C1-Steuerzeichen samt NUL und DEL (Zeilenumbruch und Tab bleiben) und die Bidi-Steuerzeichen.
     * U+000B, U+000C, U+0085, U+2028 und U+2029 trennen Text und werden zum Zeilenumbruch, sonst klebten die Woerter
     * zusammen. Alles andere bleibt, auch Zeichen ohne Breite, die Emoji und manche Schriften brauchen.
     * Nur vor den Textregeln ([TextPolisher]) aufrufen.
     */
    fun clean(text: String): String {
        if (text.none { isLineSeparator(it) || isRemoved(it) }) return text // Normalfall: nichts zu tun
        return buildString(text.length) {
            for (c in text) {
                if (isLineSeparator(c)) append('\n') else if (!isRemoved(c)) append(c)
            }
        }
    }

    /** LINE TABULATION, FORM FEED, NEXT LINE, LINE SEPARATOR, PARAGRAPH SEPARATOR. */
    private fun isLineSeparator(c: Char): Boolean =
        c == '\u000b' || c == '\u000c' || c == '\u0085' || c == '\u2028' || c == '\u2029'

    private fun isRemoved(c: Char): Boolean = when (c) {
        '\n', '\r', '\t' -> false
        in '\u0000'..'\u001f', in '\u007f'..'\u009f' -> true
        // Bidi_Control, 12 Zeichen: unicode.org/Public/UCD/latest/ucd/PropList.txt
        '\u061c', '\u200e', '\u200f', in '\u202a'..'\u202e', in '\u2066'..'\u2069' -> true
        else -> false
    }
}
