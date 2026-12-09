package com.chris.whisperloom.select

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.AudioUtils
import com.chris.whisperloom.Engine
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.R
import com.chris.whisperloom.RefinePlan
import com.chris.whisperloom.api.NetworkCheck
import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Markieren-Menue: jeder Zustand des Sheets (Auswahl, Hinweis nach Fehler, Aufnahme der Anweisung, laufende Anfrage,
 * schreibgeschuetztes Ergebnis) uebersteht den Neuaufbau der Activity (Drehen) und den Prozess-Tod (nur das gespeicherte
 * Bundle bleibt) — Pruefer-Befund WA-SELECT review-1. Echte Naht: [ProcessTextActivity] ueber den Intent-Weg,
 * `ActivityController.recreate()` bzw. `saveInstanceState` + neue Instanz mit dem Bundle, Anfragen per HTTP an einen
 * lokalen JDK-[HttpServer] (Port 0). Ersetzt ist nur das Mikrofon (Robolectric hat keins).
 *
 * Zaehler [sttCalls]/[chatCalls] belegen „keine doppelte Anfrage“: ein Neuaufbau startet nie eine zweite.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2400dp-xxhdpi")
class ProcessTextStateTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private lateinit var server: HttpServer
    private val originalNetwork = RefinePlan.networkCheck
    private val originalRecorder = ProcessTextActivity.recorderFactory

    private val sttCalls = AtomicInteger()
    private val chatCalls = AtomicInteger()
    @Volatile private var spoken = "mach das förmlicher"
    private val answer = "Sehr geehrte Frau Berg, ich komme morgen später."

    /** Haelt die Antwort des Modells zurueck, bis der Test sie freigibt (laufende Anfrage). */
    @Volatile private var chatGate: CountDownLatch? = null

    private val selection = "hey, komm morgen später"

    @Before fun aufbau() {
        ctx.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/audio/transcriptions") { ex ->
            sttCalls.incrementAndGet()
            ex.requestBody.readBytes()
            val out = JSONObject().put("text", spoken).toString().toByteArray()
            ex.sendResponseHeaders(200, out.size.toLong())
            ex.responseBody.use { it.write(out) }
        }
        server.createContext("/v1/chat/completions") { ex ->
            chatCalls.incrementAndGet()
            ex.requestBody.readBytes()
            chatGate?.await(20, TimeUnit.SECONDS)
            val out = JSONObject().put(
                "choices",
                JSONArray().put(JSONObject().put("message", JSONObject().put("content", answer))),
            ).toString().toByteArray()
            ex.sendResponseHeaders(200, out.size.toLong())
            ex.responseBody.use { it.write(out) }
        }
        server.start()
        RefinePlan.networkCheck = { NetworkCheck { _, _ -> true } }
        ProcessTextActivity.recorderFactory = {
            object : ProcessTextActivity.InstructionRecorder {
                override fun start() = true
                override fun stop() = FloatArray(AudioUtils.SAMPLE_RATE) { 0.3f }
                override fun cancel() = Unit
            }
        }
        shadowOf(ctx as Application).grantPermissions(Manifest.permission.RECORD_AUDIO)
        Prefs(ctx).apply {
            language = "de"
            engine = Engine.ONLINE
            sttProviderId = "custom"
            apiBaseUrl = "http://127.0.0.1:${server.address.port}/v1"
            apiModel = "whisper-1"
            llmModel = "zugang-modell"
            promptLevelEnabled = true
        }
    }

    @After fun abbau() {
        chatGate?.countDown()
        server.stop(0)
        ProcessTextActivity.forgetSessions()
        RefinePlan.networkCheck = originalNetwork
        ProcessTextActivity.recorderFactory = originalRecorder
    }

    // --- Helfer ------------------------------------------------------------------------------------

    private fun intent(readOnly: Boolean = false) =
        Intent(ctx, ProcessTextActivity::class.java).setAction(Intent.ACTION_PROCESS_TEXT).setType("text/plain")
            .putExtra(Intent.EXTRA_PROCESS_TEXT, selection)
            .apply { if (readOnly) putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true) }

    private fun open(readOnly: Boolean = false, saved: Bundle? = null): ActivityController<ProcessTextActivity> {
        val builder = Robolectric.buildActivity(ProcessTextActivity::class.java, intent(readOnly))
        val controller = if (saved == null) builder.setup() else builder.setup(saved)
        compose.waitForIdle()
        return controller
    }

    /** Drehen: dieselbe Activity wird zerstoert und neu aufgebaut, der Prozess lebt. */
    private fun rotate(controller: ActivityController<ProcessTextActivity>): Activity {
        val before = controller.get()
        controller.recreate()
        compose.waitForIdle()
        assertTrue("neue Instanz erwartet", before !== controller.get())
        return controller.get()
    }

    /** Activity im Hintergrund zerstoert (Zustand gespeichert), der Prozess lebt noch. */
    private fun destroyInBackground(controller: ActivityController<ProcessTextActivity>): Bundle {
        val saved = Bundle()
        controller.pause().stop().saveInstanceState(saved).destroy()
        return saved
    }

    /** Prozess-Tod: wie [destroyInBackground], danach ist aller Speicher des Prozesses weg — nur das Bundle bleibt. */
    private fun processDeath(controller: ActivityController<ProcessTextActivity>): Bundle =
        destroyInBackground(controller).also { ProcessTextActivity.forgetSessions() }

    private fun await(done: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (!done()) {
            check(System.currentTimeMillis() < end) { "Zeitlimit" }
            Thread.sleep(10)
            shadowOf(Looper.getMainLooper()).idle()
        }
        compose.waitForIdle()
    }

    private fun shown(text: String) = runCatching { compose.onNodeWithText(text).assertExists() }.isSuccess
    private fun shown(id: Int) = shown(ctx.getString(id))
    private fun click(id: Int) = compose.onNodeWithText(ctx.getString(id)).performClick()
    private fun result(activity: Activity): String? = shadowOf(activity).resultIntent?.getStringExtra(Intent.EXTRA_PROCESS_TEXT)

    private fun assertUnchanged(activity: Activity) {
        assertFalse(activity.isFinishing)
        assertEquals(Activity.RESULT_CANCELED, shadowOf(activity).resultCode)
        assertNull(result(activity))
    }

    /** Auswahl sichtbar: „Anweisung sprechen“ und die Modus-Liste. */
    private fun assertChooseShown() {
        assertTrue(shown(R.string.select_speak))
        assertTrue(shown(R.string.level_beautify))
    }

    /** Waehlt „Verschoenern“ und wartet, bis die Anfrage beim Server ist (Antwort per [chatGate] zurueckgehalten). */
    private fun startRequest(readOnly: Boolean = false): ActivityController<ProcessTextActivity> {
        chatGate = CountDownLatch(1)
        val controller = open(readOnly)
        click(R.string.level_beautify)
        await { chatCalls.get() == 1 }
        return controller
    }

    /** Spricht eine Anweisung (schreibgeschuetzt) und wartet auf das Ergebnis zum Kopieren. */
    private fun reachResult(): ActivityController<ProcessTextActivity> {
        val controller = open(readOnly = true)
        click(R.string.select_speak)
        click(R.string.select_done)
        await { chatCalls.get() == 1 && runCatching { compose.onNodeWithTag("select_result").assertExists() }.isSuccess }
        return controller
    }

    /** Leere Anweisung → Hinweis in der Auswahl (Zustand „nach Fehler“), ohne Anfrage an das Modell. */
    private fun reachHint(): ActivityController<ProcessTextActivity> {
        spoken = ""
        val controller = open()
        click(R.string.select_speak)
        click(R.string.select_done)
        await { sttCalls.get() == 1 && shown(R.string.select_no_instruction) }
        return controller
    }

    // --- Auswahl ------------------------------------------------------------------------------------

    @Test fun auswahlUeberstehtDrehen() {
        val controller = open()
        val activity = rotate(controller)
        assertChooseShown()
        assertUnchanged(activity)
        assertEquals(0, chatCalls.get())
    }

    @Test fun auswahlUeberstehtProzessTodOhneHinweis() {
        val saved = processDeath(open())
        val restored = open(saved = saved)
        assertChooseShown()
        assertFalse(shown(R.string.select_interrupted))
        assertUnchanged(restored.get())
        assertEquals(0, chatCalls.get())
    }

    // --- Hinweis nach Fehler ------------------------------------------------------------------------

    @Test fun fehlerHinweisUeberstehtDrehen() {
        val controller = reachHint()
        val activity = rotate(controller)
        assertTrue(shown(R.string.select_no_instruction))
        assertChooseShown()
        assertUnchanged(activity)
        assertEquals(1, sttCalls.get())
        assertEquals(0, chatCalls.get())
    }

    @Test fun fehlerHinweisUeberstehtProzessTod() {
        val saved = processDeath(reachHint())
        val restored = open(saved = saved)
        assertTrue(shown(R.string.select_no_instruction))
        assertUnchanged(restored.get())
        assertEquals(1, sttCalls.get())
        assertEquals(0, chatCalls.get())
    }

    // --- Aufnahme der Anweisung ---------------------------------------------------------------------

    @Test fun aufnahmeUeberstehtDrehenUndErsetztGenauEinmal() {
        val controller = open()
        click(R.string.select_speak)
        val second = rotate(controller)
        assertTrue(shown(R.string.select_done))
        click(R.string.select_done)
        await { second.isFinishing }

        assertEquals(Activity.RESULT_OK, shadowOf(second).resultCode)
        assertEquals(answer, result(second))
        assertEquals(1, sttCalls.get())
        assertEquals(1, chatCalls.get())
    }

    @Test fun aufnahmeNachProzessTodEndetMitHinweis() {
        val controller = open()
        click(R.string.select_speak)
        val saved = processDeath(controller)

        val restored = open(saved = saved)
        assertTrue(shown(R.string.select_interrupted))
        assertChooseShown()
        assertUnchanged(restored.get())
        assertEquals(0, sttCalls.get())
        assertEquals(0, chatCalls.get())
    }

    // --- Laufende Anfrage ---------------------------------------------------------------------------

    @Test fun laufendeAnfrageUeberstehtDrehenUndErsetztGenauEinmalInDerNeuenInstanz() {
        val controller = startRequest()
        val first = controller.get()
        val second = rotate(controller)
        assertTrue(shown(R.string.select_working))

        chatGate!!.countDown()
        await { second.isFinishing }
        assertEquals(Activity.RESULT_OK, shadowOf(second).resultCode)
        assertEquals(answer, result(second))
        assertNull(result(first))
        assertEquals(1, chatCalls.get())
    }

    @Test fun laufendeAnfrageSchreibgeschuetztUeberstehtDrehenMitErgebnis() {
        val controller = startRequest(readOnly = true)
        val second = rotate(controller)

        chatGate!!.countDown()
        await { runCatching { compose.onNodeWithTag("select_result").assertExists() }.isSuccess }
        assertTrue(shown(answer))
        assertUnchanged(second)
        assertEquals(1, chatCalls.get())
    }

    /** Activity im Hintergrund weg, Prozess lebt: das Ergebnis wartet und kommt in der neuen Instanz genau einmal an. */
    @Test fun ergebnisWaehrendDieActivityWegIstKommtGenauEinmalAn() {
        val controller = startRequest()
        val first = controller.get()
        val saved = destroyInBackground(controller)
        chatGate!!.countDown()
        Thread.sleep(200)
        shadowOf(Looper.getMainLooper()).idle()

        val restored = open(saved = saved)
        await { restored.get().isFinishing }
        assertEquals(Activity.RESULT_OK, shadowOf(restored.get()).resultCode)
        assertEquals(answer, result(restored.get()))
        assertNull(result(first))
        assertEquals(1, chatCalls.get())
    }

    @Test fun laufendeAnfrageNachProzessTodEndetMitHinweisOhneZweiteAnfrage() {
        val controller = startRequest()
        val saved = processDeath(controller)

        val restored = open(saved = saved)
        assertTrue(shown(R.string.select_interrupted))
        assertChooseShown()
        assertUnchanged(restored.get())

        // Die Antwort der alten Anfrage (im Test lebt ihr Thread weiter) erreicht die neue Instanz nicht.
        chatGate!!.countDown()
        Thread.sleep(200)
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
        assertTrue(shown(R.string.select_interrupted))
        assertUnchanged(restored.get())
        assertEquals(1, chatCalls.get())

        // Erst ein neuer Tipp fragt erneut — genau einmal.
        click(R.string.level_beautify)
        await { restored.get().isFinishing }
        assertEquals(answer, result(restored.get()))
        assertEquals(2, chatCalls.get())
    }

    // --- Ergebnis (schreibgeschuetzt) ---------------------------------------------------------------

    @Test fun ergebnisUeberstehtDrehenZumKopieren() {
        val controller = reachResult()
        val second = rotate(controller)
        assertTrue(shown(answer))
        click(R.string.select_copy)

        val clip = (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip!!
        assertEquals(answer, clip.getItemAt(0).text.toString())
        assertTrue(second.isFinishing)
        assertEquals(Activity.RESULT_CANCELED, shadowOf(second).resultCode)
        assertEquals(1, chatCalls.get())
    }

    @Test fun ergebnisUeberstehtProzessTodZumKopieren() {
        val saved = processDeath(reachResult())
        val restored = open(readOnly = true, saved = saved)
        assertTrue(shown(answer))
        assertFalse(shown(R.string.select_interrupted))
        click(R.string.select_copy)

        val clip = (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip!!
        assertEquals(answer, clip.getItemAt(0).text.toString())
        assertTrue(restored.get().isFinishing)
        assertEquals(Activity.RESULT_CANCELED, shadowOf(restored.get()).resultCode)
        assertEquals(1, chatCalls.get())
    }
}
