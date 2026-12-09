package com.chris.whisperloom.a11y

import com.chris.whisperloom.overlay.Box

/**
 * Was die Bedienungshilfe dem schwebenden Knopf meldet (UX-Spec §6.22) — nur Metadaten, nie Inhalt:
 * das fokussierte, editierbare Feld ([field], null = keins), ob es ein Passwortfeld ist (Knoten oder
 * Eingabetyp) und ob ein Fenster vom Typ Eingabemethode offen ist ([keyboardOpen]), samt dessen Lage
 * ([keyboard], nur das Rechteck; null = zu oder unbekannt).
 */
data class FieldFocus(
    val field: FieldKey?,
    val password: Boolean,
    val keyboardOpen: Boolean,
    val keyboard: Box? = null,
)
