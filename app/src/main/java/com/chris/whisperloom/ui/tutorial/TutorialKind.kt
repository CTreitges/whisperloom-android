package com.chris.whisperloom.ui.tutorial

import com.chris.whisperloom.Prefs

/**
 * Welches Tutorial gezeigt wird. Eigenstaendige Hefte mit eigenem Gesehen-Flag:
 * `tutorialSeen` heisst weiterhin "Einsteiger-Tutorial gesehen" und darf seine Bedeutung
 * nicht aendern — sonst bekaeme jeder Bestandsnutzer beim Update das Einsteiger-Tutorial
 * erneut oder gar nicht mehr.
 */
enum class TutorialKind(val key: String) {
    /** Nach der Einrichtung: Knopf, Tastatur, Sprachnachrichten, Ergebnis. Bleibt kurz (keine Pflicht-Tour). */
    BASICS("basics"),

    /**
     * Pro Widgets: freischalten, anlegen, Server, platzieren, aufnehmen, Antwort. Nur auf Wunsch.
     * Schluessel "agent" und Flag `agentTutorialSeen` stammen aus 3.7.0 (Sprachauftrag) und
     * bleiben, damit alte Routen und das Gesehen-Flag weiter gelten.
     */
    PRO_WIDGETS("agent"),

    /**
     * Neue Funktionen (WA-TUTORIAL): Knopf-Kapitel, eigene Modi und Plaetze, Tastatur Senden/Verlauf, Markieren-Menue,
     * Sprachnachrichten neu verarbeiten. Nie automatisch: einmal als "Neu: Tour ansehen?" nach dem Update
     * ([TutorialOffer]) und jederzeit aus der Hilfe.
     */
    FEATURES("features");

    fun seen(prefs: Prefs): Boolean = when (this) {
        BASICS -> prefs.tutorialSeen
        PRO_WIDGETS -> prefs.agentTutorialSeen
        FEATURES -> prefs.tutorialEdition >= TutorialOffer.EDITION
    }

    /**
     * Gesehen merken. Das Einsteiger-Heft zaehlt beim ersten Mal auch als aktuelle Ausgabe: wer die Tour gerade zum
     * ersten Mal gesehen hat, ist kein Bestandsnutzer und bekommt kein "Neu"-Angebot. Sieht ein Bestandsnutzer es
     * erneut an, bleibt das Angebot offen — die Knopf-Kapitel stehen nicht in diesem Heft.
     */
    fun markSeen(prefs: Prefs) {
        when (this) {
            BASICS -> {
                if (!prefs.tutorialSeen) TutorialOffer.markHandled(prefs)
                prefs.tutorialSeen = true
            }
            PRO_WIDGETS -> prefs.agentTutorialSeen = true
            FEATURES -> TutorialOffer.markHandled(prefs)
        }
    }

    companion object {
        fun fromKey(key: String?): TutorialKind = entries.firstOrNull { it.key == key } ?: BASICS
    }
}
