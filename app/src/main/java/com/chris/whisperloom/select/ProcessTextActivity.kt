package com.chris.whisperloom.select

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.VisibleForTesting
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.chris.whisperloom.AudioRecorder
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.R
import com.chris.whisperloom.Refinement
import com.chris.whisperloom.TranscriptionEngine
import com.chris.whisperloom.ui.theme.WhisperLoomTheme
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Markieren-Menue: Android bietet „Mit WhisperLoom verarbeiten“ im Drei-Punkte-Menue einer Markierung an
 * (`ACTION_PROCESS_TEXT`, `text/plain`). Anweisung sprechen ([SelectionProcessor.byInstruction]) oder einen Modus
 * waehlen ([SelectionProcessor.byMode]); das Ergebnis geht nur ueber [setResult] zurueck (`EXTRA_PROCESS_TEXT`)
 * und ersetzt in der fremden App genau die Markierung. Schreibgeschuetzt (`EXTRA_PROCESS_TEXT_READONLY`): Ergebnis
 * zum Kopieren statt Ersetzen.
 *
 * Sicherheit (Bedrohungsmodell in WA-SELECT/result.md): exportiert nur mit diesem Filter; jede andere Aktion wird
 * ohne Arbeit beendet. Der markierte Text ist fremd — er geht nur als Material-Block an das Modell
 * ([RewritePrompt]), wird nicht gespeichert (kein Verlauf) und nie geloggt (nur Laenge und Ausgang). Passwortfelder:
 * Android bietet das Menue dort nicht an (TextView.canProcessText verlangt Kopieren, das Passwortfelder sperren).
 */
class ProcessTextActivity : ComponentActivity() {

    private var selection = ""
    private var readOnly = false
    private var state by mutableStateOf<SelectState>(SelectState.Choose())
    private val worker: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "loom-select") }
    private val main = Handler(Looper.getMainLooper())
    private var recorder: InstructionRecorder? = null

    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startRecording() else state = SelectState.Choose(getString(R.string.select_no_mic))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Ab Werk „nichts aendern“: Zurueck, Wegwischen und jeder Fehler lassen die Markierung stehen.
        setResult(RESULT_CANCELED)
        val text = intent?.takeIf { it.action == Intent.ACTION_PROCESS_TEXT }?.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)
        if (text.isNullOrBlank()) {
            finish()
            return
        }
        selection = text.toString()
        readOnly = intent.getBooleanExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, false)
        val prefs = Prefs(this)
        val choices = SelectionProcessor.choices(prefs.visibleSlots(), prefs.customModes)
        setContent {
            WhisperLoomTheme {
                SelectSheet(
                    state = state,
                    choices = choices,
                    instructionLocked = SelectionProcessor.locked(prefs, null),
                    isLocked = { SelectionProcessor.locked(prefs, it) },
                    onSpeak = ::speak,
                    onStop = ::stopRecording,
                    onPick = ::pick,
                    onCopy = ::copy,
                    onClose = ::finish,
                )
            }
        }
    }

    override fun onDestroy() {
        recorder?.cancel()
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun speak() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startRecording()
        } else {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startRecording() {
        val r = recorderFactory()
        if (!r.start()) {
            state = SelectState.Choose(getString(R.string.select_no_mic))
            return
        }
        recorder = r
        state = SelectState.Recording
    }

    private fun stopRecording() {
        val samples = recorder?.stop() ?: return
        recorder = null
        process {
            val dictation = TranscriptionEngine.transcribe(this, samples, fixedRefinement = Refinement.OFF)
            SelectionProcessor.byInstruction(this, Prefs(this), selection, dictation.raw, dictation.language)
        }
    }

    private fun pick(choice: SelectionProcessor.Choice) = process { SelectionProcessor.byMode(this, Prefs(this), selection, choice) }

    /** Arbeit im Hintergrund, Ausgang auf dem Main-Thread. Fehler (Erkennung, Zugang) lassen die Markierung stehen. */
    private fun process(work: () -> SelectionProcessor.Outcome) {
        state = SelectState.Working
        worker.execute {
            val outcome = try {
                work()
            } catch (e: Exception) {
                Log.w(TAG, "Markierung nicht verarbeitet: ${e.javaClass.simpleName}")
                SelectionProcessor.Outcome.Unchanged(e.message ?: getString(R.string.select_failed))
            }
            main.post { finishWith(outcome) }
        }
    }

    private fun finishWith(outcome: SelectionProcessor.Outcome) {
        if (isFinishing || isDestroyed) return
        Log.i(TAG, "Markierung: ${outcome.javaClass.simpleName}, ${selection.length} Zeichen, schreibgeschuetzt=$readOnly")
        when (outcome) {
            is SelectionProcessor.Outcome.Unchanged -> state = SelectState.Choose(outcome.hint)
            is SelectionProcessor.Outcome.Replaced -> if (readOnly) {
                state = SelectState.Result(outcome.text)
            } else {
                setResult(RESULT_OK, Intent().putExtra(Intent.EXTRA_PROCESS_TEXT, outcome.text))
                finish()
            }
        }
    }

    private fun copy(text: String) {
        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("whisperloom", text))
        finish()
    }

    /** Aufnahme der Anweisung; Naht fuer Tests (Robolectric hat kein Mikrofon). */
    interface InstructionRecorder {
        fun start(): Boolean
        fun stop(): FloatArray
        fun cancel()
    }

    companion object {
        private const val TAG = "ProcessText"

        @VisibleForTesting
        internal var recorderFactory: () -> InstructionRecorder = {
            object : InstructionRecorder {
                private val audio = AudioRecorder()
                override fun start() = audio.start()
                override fun stop() = audio.stop()
                override fun cancel() = audio.cancel()
            }
        }
    }
}

/** Was das Sheet zeigt. */
sealed interface SelectState {
    /** Auswahl: „Anweisung sprechen“ und die Modi; [hint] nach einem Weg, der nichts geaendert hat. */
    data class Choose(val hint: String? = null) : SelectState
    data object Recording : SelectState
    data object Working : SelectState

    /** Schreibgeschuetztes Feld: Ergebnis zum Kopieren. */
    data class Result(val text: String) : SelectState {
        override fun toString() = "Result(${text.length} Zeichen)"
    }
}
