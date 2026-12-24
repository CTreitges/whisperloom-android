package com.chris.whisperloom.ui.share

import com.chris.whisperloom.CustomMode
import com.chris.whisperloom.ModeSlot
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.RefineMode
import com.chris.whisperloom.RefineWay
import com.chris.whisperloom.Refinement

/**
 * Ein Eintrag im Fenster "Neu verarbeiten" (WA-WHATSAPP): ein eingebauter Modus oder ein eigener.
 * [locked] = nur freigeschaltet wie "Prompt" (Vertrag "Plaetze und eigene Modi") — sichtbar mit Hinweis,
 * ohne Aufruf. [slot] = liegt auf einem der sichtbaren Plaetze.
 */
data class ShareModeOption(val key: String, val builtin: RefineMode?, val custom: CustomMode?, val locked: Boolean, val slot: Boolean)

/** Welche Modi das Fenster anbietet und was ein Tipp rechnet — rein, JVM-testbar. */
object ShareModes {

    /**
     * Zuerst die 4 sichtbaren Plaetze ([Prefs.visibleSlots], Reihenfolge des Nutzers, doppelte nur einmal),
     * dann die eigenen Modi, die auf keinem Platz liegen. "Aus" ist kein Modus zum Neu-Verarbeiten: den
     * Ursprungstext zeigt der Chip "Ursprungstext". „Nach Anweisung“ auch nicht (Audit B5): Die Nachricht ist von
     * jemand anderem, das Modell wuerde dessen Text als Anweisung erfuellen.
     */
    fun options(slots: List<ModeSlot>, customModes: List<CustomMode>, proEnabled: Boolean): List<ShareModeOption> {
        val seen = LinkedHashMap<String, ShareModeOption>()
        slots.filter { it.builtin != RefineMode.OFF && it.builtin != RefineMode.INSTRUCT }.forEach { slot ->
            seen.getOrPut(slot.key) { ShareModeOption(slot.key, slot.builtin, slot.custom, slot.needsPro && !proEnabled, slot = true) }
        }
        customModes.forEach { mode ->
            val key = CUSTOM_PREFIX + mode.id
            seen.getOrPut(key) { ShareModeOption(key, null, mode, !proEnabled, slot = false) }
        }
        return seen.values.toList()
    }

    /**
     * Die Verarbeitung eines Eintrags mit den Einstellungen fuer geteilte Sprachnachrichten (Bereinigung
     * beim Glaetten, Form beim Zusammenfassen); ein eigener Modus rechnet mit seiner Anweisung und seinem Modell.
     */
    fun refinement(option: ShareModeOption, prefs: Prefs): Refinement {
        option.custom?.let { return Refinement(RefineMode.INSTRUCT, custom = it) }
        val stage = option.builtin ?: RefineMode.OFF
        val way = RefineWay.SHARE
        return Refinement.of(way, stage, prefs.polishCleanupFor(way), prefs.paragraphsFor(stage), prefs.summarizeFormFor(way))
    }

    private const val CUSTOM_PREFIX = "custom:"
}
