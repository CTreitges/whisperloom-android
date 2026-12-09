package com.chris.whisperloom.a11y

/**
 * Pause fuer andere Apps (WA-KASSE-BUILD, Option A aus H-KASSE): manche Apps (Banking, Krankenkasse) starten nicht,
 * solange eine fremde Bedienungshilfe aktiv ist. Die Pause schaltet die Bedienungshilfe per `disableSelf()` aus und
 * beendet den Knopf-Dienst; wieder ein nur durch den Nutzer (Einstellungen oder Android-Kurzbefehl), denn ein Dienst
 * kann sich nicht selbst einschalten. Diktat-Tastatur und Teilen-Weg haengen nicht an der Bedienungshilfe.
 *
 * Hier nur die Entscheidungen, Android-frei (JVM-testbar).
 */
object KassePause {

    /** Pausiert = der Nutzer hat pausiert und die Bedienungshilfe ist noch aus (verbindet sie, endet die Pause). */
    fun isPaused(pausedPref: Boolean, a11yRunning: Boolean): Boolean = pausedPref && !a11yRunning

    /** Was ein Tipp auf die Schnelleinstellungs-Kachel tut. */
    enum class TileAction {
        /** Bedienungshilfe laeuft: pausieren. */
        PAUSE,

        /** Pausiert: zur Bedienungshilfen-Einstellung, dort wieder einschalten (Zustimmung liegt schon vor). */
        OPEN_A11Y_SETTINGS,

        /** Nie eingeschaltet: in die App, dort kommt erst der Hinweis mit Zustimmung (Play-Pflicht). */
        OPEN_APP,
    }

    fun tileAction(a11yRunning: Boolean, pausedPref: Boolean): TileAction = when {
        a11yRunning -> TileAction.PAUSE
        pausedPref -> TileAction.OPEN_A11Y_SETTINGS
        else -> TileAction.OPEN_APP
    }
}
