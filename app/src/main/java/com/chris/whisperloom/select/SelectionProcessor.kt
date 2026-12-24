package com.chris.whisperloom.select

import android.content.Context
import com.chris.whisperloom.CustomMode
import com.chris.whisperloom.ModeSlot
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.R
import com.chris.whisperloom.RefineMode
import com.chris.whisperloom.RefineWay
import com.chris.whisperloom.Refined
import com.chris.whisperloom.Refinement
import com.chris.whisperloom.TranscriptionEngine
import com.chris.whisperloom.api.PromptMarkers
import java.util.Locale

/**
 * Markieren-Menue („Mit WhisperLoom verarbeiten“): was mit der Markierung geschieht. Beide Wege laufen ueber
 * [TranscriptionEngine.refine] (Route, Fallback, lokales Textmodell wie beim Diktat):
 * - [byInstruction]: gesprochene Anweisung + Vorlage [RewritePrompt] (Desktop „Umschreiben nach Anweisung“);
 * - [byMode]: ein Modus aus Plaetzen und eigenen Modi auf die Markierung ([choices]).
 *
 * Ersetzt wird nur mit KI-Ergebnis: ohne KI (aus, kein Netz, gescheitert) bliebe die Markierung sonst stehen, als
 * waere sie bearbeitet — dann [Outcome.Unchanged] mit Hinweis. Nichts wird gespeichert, nichts mit Text geloggt.
 */
object SelectionProcessor {

    sealed interface Outcome {
        data class Replaced(val text: String) : Outcome {
            override fun toString() = "Replaced(${text.length} Zeichen)"
        }

        data class Unchanged(val hint: String) : Outcome
    }

    /** Ein waehlbarer Modus: eingebaut ([builtin]) oder eigener ([custom]). */
    data class Choice(val builtin: RefineMode?, val custom: CustomMode?) {
        val needsPro: Boolean get() = custom != null || builtin == RefineMode.PROMPT
        val key: String get() = custom?.let { "custom:${it.id}" } ?: builtin!!.key
    }

    /**
     * Die Modus-Liste: erst die Plaetze ([Prefs.visibleSlots], ohne „Nach Anweisung“ — dafuer steht „Anweisung
     * sprechen“), dann alle uebrigen eigenen Modi; jeder Eintrag einmal. Keine Obergrenze.
     */
    fun choices(slots: List<ModeSlot>, modes: List<CustomMode>): List<Choice> {
        val fromSlots = slots.filter { it.builtin != RefineMode.INSTRUCT }.map { Choice(it.builtin, it.custom) }
        return (fromSlots + modes.map { Choice(null, it) }).distinctBy { it.key }
    }

    /** Freischaltung wie „Prompt“ (Vertrag): gesperrt → Hinweis, keine Anfrage. */
    fun locked(prefs: Prefs, choice: Choice?): Boolean = !prefs.promptLevelEnabled && (choice == null || choice.needsPro)

    /**
     * Schreibt [selection] nach der gesprochenen [instruction] um. Leere Anweisung → unveraendert mit Hinweis
     * (Desktop `Rewrite_NoInstruction`), ohne Anfrage. Blockierend — aus einem Hintergrund-Thread.
     */
    fun byInstruction(context: Context, prefs: Prefs, selection: String, instruction: String, language: String): Outcome {
        if (locked(prefs, null)) return Outcome.Unchanged(context.getString(R.string.select_locked))
        val spoken = instruction.trim()
        if (spoken.isEmpty()) return Outcome.Unchanged(context.getString(R.string.select_no_instruction))
        val german = language == "de"
        val prompt = RewritePrompt.messages(spoken, selection, german)
        val refined = refine(context, selection, language, Refinement(RefineMode.INSTRUCT, prompt = prompt))
        return outcome(context, refined) { RewritePrompt.cleanOutput(it, PromptMarkers.boundaryOf(prompt.second)) }
    }

    /** Wendet [choice] auf [selection] an — eingebaute Modi mit den Einstellungen des Diktats. Blockierend. */
    fun byMode(context: Context, prefs: Prefs, selection: String, choice: Choice): Outcome {
        if (locked(prefs, choice)) return Outcome.Unchanged(context.getString(R.string.select_locked))
        val refinement = choice.custom?.let { Refinement(RefineMode.INSTRUCT, custom = it) }
            ?: Refinement.of(
                RefineWay.DICTATION,
                choice.builtin!!,
                prefs.polishCleanupFor(RefineWay.DICTATION),
                prefs.paragraphsFor(choice.builtin),
                prefs.summarizeFormFor(RefineWay.DICTATION),
            )
        return outcome(context, refine(context, selection, language(prefs.language), refinement)) { it }
    }

    /** Sprache fuer einen Modus ohne gesprochene Anweisung: die eingestellte, bei „automatisch“ die des Geraets. */
    fun language(configured: String): String {
        val lang = TranscriptionEngine.effectiveLanguage(configured, null)
        return if (lang == "de" || lang == "en") lang else if (Locale.getDefault().language == "de") "de" else "en"
    }

    // Kein Nachweis fuers Netz (wie das Neu-Verarbeiten aus dem Verlauf): validiertes Netz verlangt.
    private fun refine(context: Context, selection: String, language: String, refinement: Refinement): Refined =
        TranscriptionEngine.refine(context, selection, language, refinement, networkProven = false)

    private fun outcome(context: Context, refined: Refined, clean: (String) -> String): Outcome {
        if (!refined.refined) return Outcome.Unchanged(refined.skipped ?: context.getString(R.string.select_failed))
        val text = clean(refined.text)
        return if (text.isBlank()) Outcome.Unchanged(context.getString(R.string.select_failed)) else Outcome.Replaced(text)
    }
}
