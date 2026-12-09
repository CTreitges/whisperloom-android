package com.chris.whisperloom.overlay

import com.chris.whisperloom.Prefs

/** Rechteck in Bildschirm-Pixeln (links/oben inklusive, rechts/unten exklusiv). */
data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    /** Echte Ueberlappung; Kanten, die sich nur beruehren, zaehlen nicht. */
    fun overlaps(o: Box): Boolean = left < o.right && o.left < right && top < o.bottom && o.top < bottom
}

/**
 * Lage am Bildschirm, wie die Bedienungshilfe sie meldet — nur Rechtecke, nie Inhalt: das Fokusfeld,
 * die uebrigen sichtbaren editierbaren Felder seines Fensters und das Fenster der Tastatur (null = zu), so wie die
 * Bedienungshilfe es meldet: angedockt unten oder schwebend (z. B. Gboards Leiste bei Hardware-Tastatur oder Maus).
 */
data class FieldLayout(val field: Box, val others: List<Box>, val keyboard: Box?)

/** Ergebnis von [BubblePlacement.place]: Zielposition des Knopf-Fensters und warum. */
data class Placement(val pos: BubblePos, val reason: Reason) {
    enum class Reason {
        /** Ohne eigene Position: ueber das Feld gesetzt, rechtsbuendig. */
        ABOVE_FIELD,

        /** Hing im Feld: nach oben bis knapp ueber das Feld. */
        SLID_UP,

        /** Ein Feld war im Weg: nach unten ausgewichen, bis nichts mehr ueberlappt. */
        DODGED_DOWN,

        /** Nichts im Weg: Position bleibt (nur in Bildschirm und ueber der Tastatur gehalten). */
        KEPT,
    }
}

/**
 * Wo der schwebende Knopf am Textfeld steht (WA-BTN-POS) — Android-frei, JVM-testbar.
 *
 * 1. Ohne vom Nutzer gesetzte Position steht er ueber dem Feld, mit der Unterkante an dessen Oberkante.
 * 2. Hat der Nutzer ihn verschoben, bleibt er dort.
 * 3. Haengt er im Feld, rutscht er nach oben, bis er knapp darueber steht.
 * 4. Liegt dann ein Feld (oder weiter das Fokusfeld) im Weg, weicht er nach unten aus — bis er frei steht,
 *    im dichten Formular ohne freien Platz bis zur Tastatur direkt unter das Fokusfeld.
 * Immer gilt: ganz im Bildschirm und nie unter der offenen, unten angedockten Tastatur. Eine schwebende Tastatur ist
 * kein Boden, sondern nur ein Hindernis wie ein Feld (EXTRA-DREH-KNOPF). Passt nach unten nichts mehr,
 * bleibt er ueber dem Fokusfeld stehen — das Feld, in das diktiert wird, verdeckt er nie.
 *
 * Die gemerkte Position (`Prefs.floatX/floatY`) aendert diese Rechnung nie; gespeichert wird nur,
 * wohin der Nutzer zieht.
 */
object BubblePlacement {

    /** Startposition aus den Prefs = der Nutzer hat nie gezogen (oder „Position zuruecksetzen“ gewaehlt). */
    val DEFAULT_POS = BubblePos(Prefs.DEFAULT_FLOAT_X, Prefs.DEFAULT_FLOAT_Y)

    fun isUserPosition(saved: BubblePos): Boolean = saved != DEFAULT_POS

    /**
     * @param width/height Groesse des Knopf-Fensters (das ganze Fenster nimmt Beruehrungen an).
     * Die Tastatur steht in [FieldLayout.keyboard]; null = zu.
     */
    fun place(
        layout: FieldLayout,
        width: Int,
        height: Int,
        saved: BubblePos,
        screenW: Int,
        screenH: Int,
    ): Placement {
        val field = layout.field
        val keyboard = layout.keyboard
        val dockedTop = keyboard?.takeIf { isDocked(it, screenW, screenH) }?.top
        val usableBottom = (dockedTop ?: screenH).coerceIn(0, screenH)
        fun fit(x: Int, y: Int) = BubblePosition.clamp(x, y, width, height, screenW, usableBottom)
        fun box(p: BubblePos) = Box(p.x, p.y, p.x + width, p.y + height)

        var pos: BubblePos
        var reason: Placement.Reason
        if (isUserPosition(saved)) {
            pos = fit(saved.x, saved.y)
            reason = Placement.Reason.KEPT
        } else {
            pos = fit(field.right - width, field.top - height)
            reason = Placement.Reason.ABOVE_FIELD
        }
        if (box(pos).overlaps(field)) {
            pos = fit(pos.x, field.top - height)
            if (reason == Placement.Reason.KEPT) reason = Placement.Reason.SLID_UP
        }

        val blockers = layout.others + field + listOfNotNull(keyboard?.takeIf { dockedTop == null })
        if (blockers.none { box(pos).overlaps(it) }) return Placement(pos, reason)

        val down = dodgeDown(pos, width, height, blockers, usableBottom)
        if (down != null) return Placement(down, Placement.Reason.DODGED_DOWN)
        // Dichtes Formular: bis zur Tastatur ist nichts ganz frei. Dann direkt unter das Fokusfeld
        // (nach unten ausweichen hat Vorrang vor dem Feld darueber), sofern das ueber die Tastatur passt.
        if (field.bottom >= 0 && field.bottom + height <= usableBottom) {
            return Placement(BubblePos(pos.x, field.bottom), Placement.Reason.DODGED_DOWN)
        }
        return Placement(pos, reason)
    }

    /**
     * Unten angedockt = mindestens halb so breit wie der Bildschirm und der Abstand darunter kleiner als ihre Hoehe
     * (nur Navigationsleiste darunter). Schwebende Leisten (Gboard bei Maus oder Hardware-Tastatur, auch quer, wo die
     * Leiste fast bis unten reicht) und Tastaturen mitten im Bild sind es nicht: ihre Oberkante ist kein Boden.
     */
    fun isDocked(keyboard: Box, screenW: Int, screenH: Int): Boolean =
        (keyboard.right - keyboard.left) * 2 >= screenW && screenH - keyboard.bottom < keyboard.bottom - keyboard.top

    /** Schiebt den Knopf unter jedes ueberlappende Feld, bis er frei steht; null = unten kein Platz. */
    private fun dodgeDown(start: BubblePos, width: Int, height: Int, blockers: List<Box>, usableBottom: Int): BubblePos? {
        var y = start.y
        while (true) {
            val here = Box(start.x, y, start.x + width, y + height)
            // Jeder Schritt geht unter ein ueberlappendes Feld, also echt nach unten: die Schleife endet.
            val next = blockers.filter { here.overlaps(it) }.maxOfOrNull { it.bottom } ?: return BubblePos(start.x, y)
            y = next
            if (y + height > usableBottom) return null
        }
    }
}
