package com.chris.whisperloom.overlay

import com.chris.whisperloom.a11y.FieldFocus
import com.chris.whisperloom.a11y.FieldKey

/**
 * Wann ein offenes Verlaufs-Fenster sofort schliesst (WA-BTN-HISTORY, Review Runde 1): Das Panel ist ein
 * Overlay ueber allen Apps (bei `TYPE_ACCESSIBILITY_OVERLAY` auch ueber dem Sperrbildschirm) und zeigt
 * private Diktate. Es darf keinen Zustandswechsel ueberdauern, der das Oeffnen verboten haette.
 *
 * Diese Regel prueft jede Meldung der Bedienungshilfe. Bildschirm aus und Home/Uebersicht kommen als
 * Broadcast (FloatingMicService), Tipp ausserhalb als ACTION_OUTSIDE (HistoryPanel).
 *
 * Dass der Knopf wegen geschlossener Tastatur verschwindet, schliesst bewusst nicht: Das Panel nimmt
 * beim Oeffnen selbst den Fokus und blendet die Tastatur aus.
 */
object HistoryPanelGuard {

    /**
     * [focus] = neue Meldung (null = Bedienungshilfe aus), [openedIn] = Fokusfeld beim Oeffnen,
     * [locked] = Geraet gesperrt.
     */
    fun closesOn(focus: FieldFocus?, openedIn: FieldKey?, locked: Boolean): Boolean = when {
        locked -> true
        focus == null -> true
        focus.password -> true
        // Ein Feld in einem anderen Fenster: andere App oder anderer Bildschirm
        else -> focus.field != null && focus.field.windowId != openedIn?.windowId
    }
}
