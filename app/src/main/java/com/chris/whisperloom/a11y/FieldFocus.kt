package com.chris.whisperloom.a11y

import com.chris.whisperloom.overlay.Box

/**
 * Was die Bedienungshilfe dem schwebenden Knopf meldet (UX-Spec §6.22) — nur Metadaten, nie Inhalt:
 * das fokussierte, editierbare Feld ([field], null = keins), ob es ein Passwortfeld ist (Knoten oder
 * Eingabetyp) und ob ein Fenster vom Typ Eingabemethode offen ist ([keyboardOpen]), samt dessen Lage
 * ([keyboard], nur das Rechteck; null = zu oder unbekannt). [unknownHost] = das Feld ist ein
 * unbekanntes Feld (K2, nicht editierbarer Wirt) — das Diktat-Ende sperrt dann auch an einem unklaren Wirt.
 * [fieldBox] = Lage des Fokusfelds (nur das Rechteck; null = kein Feld): wandert das Feld beim Scrollen oder durch
 * adjustPan/adjustResize, setzt der Knopf sich neu (FOLGE-BTN-SCROLL).
 */
data class FieldFocus(
    val field: FieldKey?,
    val password: Boolean,
    val keyboardOpen: Boolean,
    val unknownHost: Boolean = false,
    val keyboard: Box? = null,
    val fieldBox: Box? = null,
)
