package com.chris.whisperloom.ime

import com.chris.whisperloom.CustomMode
import com.chris.whisperloom.ModeSlot
import com.chris.whisperloom.RefineMode

/**
 * Reine (Android-freie) Rechnung der Modus-Leiste der Tastatur (Vertrag „Plätze und eigene Modi“, WA-KB-SLOTS):
 * „Aus“ + die 4 Plätze aus `refine.slots` ([com.chris.whisperloom.Prefs.visibleSlots]) + „Eigene“ (nur mit eigenen
 * Modi). Die View ([RefineBar]) zeichnet nur, was hier steht.
 */
object RefineSlots {

    /** Warum ein Platz gerade nicht wählbar ist. Gesperrte Plätze bleiben sichtbar und antippbar (Hinweis statt Wahl). */
    enum class Lock {
        /** Freischaltung wie „Prompt“ fehlt ([ModeSlot.needsPro]). */
        PRO,

        /** Kein KI-Zugang bzw. offline kein Textmodell: die KI-Modi kämen nur als Rohtext zurück. */
        LLM,
    }

    /** Was ein Platz zeigt und was ein Tipp darauf tut. Genau eins von [builtin] und [custom] ist gesetzt, außer bei „Eigene“ ohne aktiven Modus. */
    data class Key(
        val builtin: RefineMode?,
        val custom: CustomMode?,
        val isCustomKey: Boolean = false,
        val lock: Lock? = null,
    )

    /** Der Stand der Leiste. [selected] = Index in [keys] oder null (aktiver Modus ohne Platz, Vertrag V1). */
    data class Layout(val keys: List<Key>, val selected: Int?)

    /** Index des Platzes „Eigene“ in [Layout.keys], wenn er gezeigt wird. */
    const val CUSTOM_KEY = 1 + 4

    /**
     * @param stage gespeicherte Stufe (`refine.stage`, schon nach der Sperr-Regel von Prefs gelesen)
     * @param active aktiver eigener Modus (`refine.customActive`) oder null
     * @param proEnabled Freischaltung wie „Prompt“
     * @param llmReady KI-Zugang bzw. Textmodell bereit
     */
    fun layout(
        slots: List<ModeSlot>,
        modes: List<CustomMode>,
        stage: RefineMode,
        active: CustomMode?,
        proEnabled: Boolean,
        llmReady: Boolean,
    ): Layout {
        fun lockOf(needsPro: Boolean) = when {
            needsPro && !proEnabled -> Lock.PRO
            !llmReady -> Lock.LLM
            else -> null
        }
        val effectiveActive = active?.takeIf { proEnabled }
        val keys = mutableListOf(Key(RefineMode.OFF, null))
        slots.forEach { keys += Key(it.builtin, it.custom, lock = lockOf(it.needsPro)) }
        val customKeySelected = effectiveActive != null && slots.none { it.custom?.id == effectiveActive.id }
        if (modes.isNotEmpty()) {
            keys += Key(null, if (customKeySelected) effectiveActive else null, isCustomKey = true, lock = lockOf(true))
        }
        val selected = when {
            effectiveActive != null -> slots.indexOfFirst { it.custom?.id == effectiveActive.id }
                .takeIf { it >= 0 }?.plus(1) ?: CUSTOM_KEY.takeIf { modes.isNotEmpty() }
            stage == RefineMode.OFF -> 0
            else -> slots.indexOfFirst { it.builtin == stage }.takeIf { it >= 0 }?.plus(1)
        }
        return Layout(keys, selected)
    }

    /**
     * Tipp auf „Eigene“: ohne aktiven eigenen Modus der zuletzt benutzte ([last], sonst der erste), mit aktivem der
     * nächste (am Ende wieder der erste).
     */
    fun nextCustom(modes: List<CustomMode>, active: CustomMode?, last: CustomMode? = null): CustomMode? {
        if (modes.isEmpty()) return null
        if (active == null && last != null) return last
        val i = active?.let { a -> modes.indexOfFirst { it.id == a.id } } ?: -1
        return modes[(i + 1) % modes.size]
    }
}
