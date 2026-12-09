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
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future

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
    private var sessionId = ""
    private var session: SelectSession? = null
    private var state: SelectState
        get() = session!!.state
        set(value) {
            session!!.state = value
        }
    private val main = Handler(Looper.getMainLooper())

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
        // Neuaufbau (Drehen): dieselbe Sitzung mit laufender Aufnahme bzw. Anfrage. Prozess-Tod: Zustand aus dem Bundle.
        sessionId = savedInstanceState?.getString(KEY_SESSION) ?: UUID.randomUUID().toString()
        val current = sessions.getOrPut(sessionId) { SelectSession(restore(savedInstanceState)) }
        session = current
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
        // Ein Ergebnis, das waehrend des Neuaufbaus kam, gilt genau einmal — in dieser Instanz.
        current.deliver = ::finishWith
        current.pending?.let {
            current.pending = null
            finishWith(it)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val current = session ?: return
        outState.putString(KEY_SESSION, sessionId)
        when (val s = current.state) {
            is SelectState.Choose -> outState.putString(KEY_HINT, s.hint)
            is SelectState.Result -> outState.putString(KEY_RESULT, s.text)
            SelectState.Recording, SelectState.Working -> outState.putBoolean(KEY_BUSY, true)
        }
    }

    /** Zustand nach Prozess-Tod: das Ergebnis bleibt, eine unterbrochene Aufnahme oder Anfrage endet mit Hinweis. */
    private fun restore(saved: Bundle?): SelectState = when {
        saved == null -> SelectState.Choose()
        saved.getString(KEY_RESULT) != null -> SelectState.Result(saved.getString(KEY_RESULT)!!)
        saved.getBoolean(KEY_BUSY) -> SelectState.Choose(getString(R.string.select_interrupted))
        else -> SelectState.Choose(saved.getString(KEY_HINT))
    }

    override fun onDestroy() {
        session?.let { current ->
            current.deliver = null
            // Nur das echte Ende bricht ab; beim Neuaufbau laeuft die Arbeit fuer die neue Instanz weiter.
            if (isFinishing) {
                sessions.remove(sessionId)
                current.recorder?.cancel()
                current.job?.cancel(true)
            }
        }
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
        session!!.recorder = r
        state = SelectState.Recording
    }

    private fun stopRecording() {
        val current = session!!
        val samples = current.recorder?.stop() ?: return
        current.recorder = null
        val app = applicationContext
        val text = selection
        process {
            val dictation = TranscriptionEngine.transcribe(app, samples, fixedRefinement = Refinement.OFF)
            SelectionProcessor.byInstruction(app, Prefs(app), text, dictation.raw, dictation.language)
        }
    }

    private fun pick(choice: SelectionProcessor.Choice) {
        val app = applicationContext
        val text = selection
        process { SelectionProcessor.byMode(app, Prefs(app), text, choice) }
    }

    /**
     * Arbeit im Hintergrund, Ausgang auf dem Main-Thread an die gerade lebende Instanz (nach einem Neuaufbau die neue).
     * Die Arbeit haelt nur den App-Kontext, nie die Activity. Fehler (Erkennung, Zugang) lassen die Markierung stehen.
     */
    private fun process(work: () -> SelectionProcessor.Outcome) {
        state = SelectState.Working
        val current = session!!
        val failed = getString(R.string.select_failed)
        current.job = worker.submit {
            val outcome = try {
                work()
            } catch (e: Exception) {
                Log.w(TAG, "Markierung nicht verarbeitet: ${e.javaClass.simpleName}")
                SelectionProcessor.Outcome.Unchanged(e.message ?: failed)
            }
            main.post {
                current.job = null
                current.deliver?.invoke(outcome) ?: run { current.pending = outcome }
            }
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
        private const val KEY_SESSION = "select_session"
        private const val KEY_HINT = "select_hint"
        private const val KEY_RESULT = "select_result"
        private const val KEY_BUSY = "select_busy"

        /** Sitzungen je Activity-Aufruf, nur auf dem Main-Thread; leer nach Prozess-Tod. */
        private val sessions = HashMap<String, SelectSession>()
        private val worker: ExecutorService = Executors.newCachedThreadPool { r -> Thread(r, "loom-select").apply { isDaemon = true } }

        /** Prozess-Tod im Test: alle Sitzungen weg, nur das gespeicherte Bundle bleibt. */
        @VisibleForTesting
        internal fun forgetSessions() = sessions.clear()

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

/**
 * Was einen Neuaufbau der Activity (Drehen, Dunkelmodus, Fenstergroesse) ueberlebt: Zustand des Sheets, laufende
 * Aufnahme und Anfrage. [deliver] zeigt auf die lebende Instanz; kommt das Ergebnis dazwischen, wartet es in [pending]
 * und wird genau einmal zugestellt (kein doppeltes Ersetzen).
 */
internal class SelectSession(initial: SelectState) {
    var state by mutableStateOf(initial)
    var recorder: ProcessTextActivity.InstructionRecorder? = null
    var job: Future<*>? = null
    var deliver: ((SelectionProcessor.Outcome) -> Unit)? = null
    var pending: SelectionProcessor.Outcome? = null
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
