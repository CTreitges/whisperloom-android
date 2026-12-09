package com.chris.whisperloom.ui.home

import com.chris.whisperloom.Engine
import com.chris.whisperloom.OfflineRefineRule
import com.chris.whisperloom.RefineMode
import com.chris.whisperloom.api.RefineBlock
import com.chris.whisperloom.ui.components.Tone

/** Reine Entscheidungslogik der Home-Statusanzeige (Spec §2.1) — JVM-unit-testbar. */
object HomeStatus {

    /**
     * Hero-Button gesperrt: Pflicht-Berechtigung fehlt, Chip fuehrt in den Schritt. Ohne Bedienungshilfe
     * erscheint der Knopf nie (UX-Spec §6.22) — deshalb sperrt auch sie das Starten. [PAUSED] = die Bedienungshilfe
     * ist aus, weil der Nutzer pausiert hat ([com.chris.whisperloom.a11y.KassePause]): Weg zurueck ist die
     * Bedienungshilfen-Einstellung, nicht der Einrichtungsschritt.
     */
    enum class Blocked { NONE, MIC, OVERLAY, A11Y, PAUSED }

    /**
     * ReadinessBanner: nur der erste offene weiche Punkt in dieser Prioritaet. Kein Benachrichtigungs-Punkt mehr:
     * der Knopf braucht seit WA-BTN-SETTING keine Benachrichtigung, die Einrichtung fragt sie nicht mehr ab.
     */
    enum class Banner { NONE, A11Y, PAUSED, MODEL, TEXT_MODEL }

    /**
     * Textverbesserung bei Offline-Erkennung (Stufe != Aus), wie die Status-Zeile sie meldet:
     * lokal, online mit lokalem Ausweg, online (Ueberspringen mit eigenem Zugang), uebersprungen,
     * oder das lokale Modell fehlt (Warnung, wie [com.chris.whisperloom.RefineDecision.localModelMissing]):
     * [MISSING] = Text ohne KI, [ONLINE_MISSING] = mit Netz online, nur ohne Netz ohne KI.
     */
    enum class OfflineRefine { LOCAL, ONLINE_LOCAL, ONLINE, SKIPPED, MISSING, ONLINE_MISSING }

    enum class Keyboard { ACTIVE, ENABLED, OFF }

    /** @param kassePaused der Nutzer hat pausiert (Pref); zaehlt nur, solange die Bedienungshilfe aus ist. */
    fun blocked(micGranted: Boolean, canDrawOverlays: Boolean, a11yRunning: Boolean, kassePaused: Boolean = false): Blocked = when {
        !micGranted -> Blocked.MIC
        !canDrawOverlays -> Blocked.OVERLAY
        !a11yRunning -> if (kassePaused) Blocked.PAUSED else Blocked.A11Y
        else -> Blocked.NONE
    }

    /**
     * Knopf am Ende der Einrichtung starten: nur ohne Sperre wie auf Home (ohne Bedienungshilfe
     * liefe sonst ein Mikrofon-Dienst, dessen Knopf nie erscheint) und nicht, wenn der Schritt
     * "Ueber anderen Apps" uebersprungen wurde.
     */
    fun startsAfterSetup(overlaySkipped: Boolean, micGranted: Boolean, canDrawOverlays: Boolean, a11yRunning: Boolean) =
        !overlaySkipped && blocked(micGranted, canDrawOverlays, a11yRunning) == Blocked.NONE

    /** @param textModelMissing offline mit KI-Stufe, aber das lokale Textmodell fehlt (Spec §4). */
    fun banner(
        a11yRunning: Boolean,
        engine: Engine?,
        modelInstalled: Boolean,
        textModelMissing: Boolean = false,
        kassePaused: Boolean = false,
    ): Banner = when {
        !a11yRunning -> if (kassePaused) Banner.PAUSED else Banner.A11Y
        engine == Engine.OFFLINE && !modelInstalled -> Banner.MODEL
        textModelMissing -> Banner.TEXT_MODEL
        else -> Banner.NONE
    }

    fun recognitionTone(engine: Engine?, modelInstalled: Boolean): Tone = when (engine) {
        Engine.ONLINE -> Tone.SUCCESS
        Engine.OFFLINE -> if (modelInstalled) Tone.SUCCESS else Tone.ERROR
        null -> Tone.ERROR
    }

    fun permissionsTone(micGranted: Boolean, canDrawOverlays: Boolean, a11yRunning: Boolean): Tone = when {
        !micGranted || !canDrawOverlays -> Tone.ERROR
        !a11yRunning -> Tone.WARNING
        else -> Tone.SUCCESS
    }

    fun keyboard(imeEnabled: Boolean, imeSelected: Boolean): Keyboard = when {
        imeEnabled && imeSelected -> Keyboard.ACTIVE
        imeEnabled -> Keyboard.ENABLED
        else -> Keyboard.OFF
    }

    /** KI-Stufe gewaehlt, aber der Zugang kann keinen Text verbessern ([RefineBlock]): warnen statt leerem Modell. */
    fun refineTone(mode: RefineMode, block: RefineBlock?): Tone =
        if (mode != RefineMode.OFF && block != null) Tone.WARNING else Tone.NEUTRAL

    /**
     * Status-Zeile bei Offline-Erkennung (Stufe != Aus). [ownOnlineReady] = eigener, vollstaendiger
     * Online-Zugang; [localReady] = gewaehltes Textmodell installiert und passt in den RAM.
     */
    fun offlineRefine(rule: OfflineRefineRule, ownOnlineReady: Boolean, localReady: Boolean): OfflineRefine = when {
        // "Online, ohne Netz lokal" mit eigenem Zugang: mit Netz geht der Text online — "Text ohne KI" stimmte nicht.
        rule == OfflineRefineRule.ONLINE_LOCAL && ownOnlineReady && !localReady -> OfflineRefine.ONLINE_MISSING
        rule != OfflineRefineRule.SKIP && !localReady -> OfflineRefine.MISSING
        rule == OfflineRefineRule.LOCAL -> OfflineRefine.LOCAL
        rule == OfflineRefineRule.ONLINE_LOCAL -> if (ownOnlineReady) OfflineRefine.ONLINE_LOCAL else OfflineRefine.LOCAL
        ownOnlineReady -> OfflineRefine.ONLINE
        else -> OfflineRefine.SKIPPED
    }

    /** Nur das fehlende Textmodell warnt; Ueberspringen ist so gewaehlt (neutral). */
    fun offlineRefineTone(state: OfflineRefine): Tone =
        if (state == OfflineRefine.MISSING || state == OfflineRefine.ONLINE_MISSING) Tone.WARNING else Tone.NEUTRAL
}
