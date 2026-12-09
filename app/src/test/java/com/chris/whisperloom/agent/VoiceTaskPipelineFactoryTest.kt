package com.chris.whisperloom.agent

import com.chris.whisperloom.api.PromptBoundaryTestSupport.boundaryOf
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.Engine
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.R
import com.chris.whisperloom.RefineMode
import com.chris.whisperloom.api.ProviderCatalog
import com.chris.whisperloom.api.RefinePrompt
import com.chris.whisperloom.llm.OfflineRefineFixture
import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress

/**
 * Die ECHTE Verdrahtung des Auftrags — ohne Attrappe zwischen Worker und
 * [com.chris.whisperloom.TranscriptionEngine].
 *
 * Noetig geworden, weil der Worker-Test die Fabrik komplett ersetzt: eine Mutation, die
 * das Melden der ausgefallenen Textverbesserung entfernte, blieb dort unbemerkt. Hier
 * laeuft der gesamte Weg gegen einen echten kleinen HTTP-Server auf 127.0.0.1 — Erkennung,
 * Textverbesserung und Versand an die Bridge.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VoiceTaskPipelineFactoryTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private lateinit var server: HttpServer
    private lateinit var store: VoiceTaskStore

    /** Antwort auf /chat/completions: null = Fehler 500 (Textverbesserung faellt aus). */
    private var veredelung: String? = """{"choices":[{"message":{"content":"Kauf bitte Milch."}}]}"""
    private val gesendet = mutableListOf<String>()
    private val kennungen = mutableListOf<Pair<String, String>>()

    /** Welcher Endpunkt den Auftrag bekam — je Widget ein eigener Pfad vor /v1/task. */
    private val pfade = mutableListOf<String>()

    /** Der ganze Koerper jedes Auftrags, wie er an der Bridge ankam. */
    private val koerper = mutableListOf<org.json.JSONObject>()

    /** Jede Anfrage an die Erkennung (Multipart als Text). */
    private val erkennungen = mutableListOf<String>()

    /** Jede Anfrage an die Textverbesserung. */
    private val veredelungen = mutableListOf<org.json.JSONObject>()
    private val basis get() = "http://127.0.0.1:${server.address.port}"

    @Before fun aufbauen() {
        ctx.getSharedPreferences("whisperloom", Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences(VoiceTaskStore.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences(WidgetProfileStore.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        store = VoiceTaskStore(ctx)
        store.clear()

        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/audio/transcriptions") { ex ->
            erkennungen += ex.requestBody.readBytes().toString(Charsets.ISO_8859_1)
            antwort(ex, 200, """{"text":"kauf milch"}""")
        }
        server.createContext("/v1/chat/completions") { ex ->
            veredelungen += org.json.JSONObject(String(ex.requestBody.readBytes()))
            val body = veredelung
            if (body == null) antwort(ex, 500, """{"error":{"message":"Modell ueberlastet"}}""")
            else antwort(ex, 200, body)
        }
        listOf("/v1/task", "/a/v1/task", "/b/v1/task").forEach { pfad ->
            server.createContext(pfad) { ex ->
                val json = org.json.JSONObject(String(ex.requestBody.readBytes()))
                koerper += json
                gesendet += json.getString("transcript")
                kennungen += json.getString("request_id") to json.getString("recorded_at")
                pfade += ex.requestURI.path
                antwort(ex, 202, """{"status":"accepted"}""")
            }
        }
        server.start()

        Prefs(ctx).apply {
            engine = Engine.ONLINE
            sttProviderId = ProviderCatalog.CUSTOM_ID
            apiBaseUrl = "http://127.0.0.1:${server.address.port}/v1"
            apiKey = "egal"
            apiModel = "whisper-1"
            refineMode = RefineMode.POLISH
        }
        // Das Standardprofil sendet an /v1/task — jeder Rueckfall darauf faellt in den Tests auf.
        serverEinrichten(ctx, url = basis)
    }

    @After fun abbauen() {
        server.stop(0)
    }

    private fun antwort(ex: com.sun.net.httpserver.HttpExchange, code: Int, body: String) {
        val b = body.toByteArray()
        ex.responseHeaders.add("Content-Type", "application/json")
        ex.sendResponseHeaders(code, b.size.toLong())
        ex.responseBody.use { it.write(b) }
    }

    private fun auftrag(recordedAt: String = "2026-09-22T00:00:00Z", profileId: String = WidgetProfile.DEFAULT_ID) =
        store.begin(FloatArray(16_000) { i -> if (i % 2 == 0) 0.3f else -0.3f }, 4000, recordedAt, profileId)

    /** Ein weiteres Widget-Profil; [pfad] = eigener Server ("" = keiner). */
    private fun widget(name: String, pfad: String): WidgetProfile {
        val profiles = WidgetProfileStore(ctx)
        val p = profiles.create(name)
        return if (pfad.isEmpty()) p else serverEinrichten(ctx, p.id, url = basis + pfad)
    }

    /** Die ECHTE Fabrik, unveraendert — auch der Versand geht an den Testserver. */
    private fun lauf(): TaskOutcome {
        auftrag()
        return VoiceTaskWorker.pipelineFactory(ctx, store) { true }.run(null)
    }

    @Test fun kennungUndZeitpunktSindBeimBauEingefroren() {
        // #10: ein abgeloester Lauf haengt in der Erkennung, derweil entsteht ein neuer Auftrag.
        // Liest der alte Lauf die Kennung erst beim Senden, schickt er alten Text unter der
        // NEUEN Kennung — die Bridge claimt sie, der echte Auftrag geht als Duplikat verloren.
        veredelung = null // damit der Ausfall-Hinweis geschrieben wuerde
        val alt = auftrag("2026-09-22T00:00:00Z")
        val pipeline = VoiceTaskWorker.pipelineFactory(ctx, store) { true }
        val neu = auftrag("2026-09-22T00:05:00Z", widget("Arbeit", "/b").id)

        assertTrue(pipeline.run(null) is TaskOutcome.Sent)

        assertEquals(alt to "2026-09-22T00:00:00Z", kennungen.single())
        assertEquals("Auch der Server gehoert zum alten Auftrag", listOf("/v1/task"), pfade)
        assertEquals(neu, store.requestId)
        assertEquals("Der Hinweis des alten Laufs gehoert nicht zum neuen Auftrag", "", store.refineSkipped)
    }

    @Test fun einNichtMehrZustaendigerLaufErreichtDieBridgeNicht() {
        auftrag()
        val outcome = VoiceTaskWorker.pipelineFactory(ctx, store) { false }.run(null)
        assertTrue(outcome is TaskOutcome.Superseded)
        assertTrue("Nichts darf an die Bridge gegangen sein", kennungen.isEmpty())
    }

    @Test fun mitFunktionierenderVeredelungKommtDerVerbesserteTextAn() {
        val outcome = lauf()
        assertTrue(outcome is TaskOutcome.Sent)
        assertEquals("Kauf bitte Milch.", gesendet.single())
        assertEquals("Glaetten hat gegriffen — kein Hinweis noetig", "", store.refineSkipped)
    }

    @Test fun faelltDieVeredelungAusGehtDerRohtextRausUndEsWirdVermerkt() {
        veredelung = null
        val outcome = lauf()
        assertTrue("Ein bezahltes Diktat darf die Veredelung nie verschlucken", outcome is TaskOutcome.Sent)
        // Roh erkannt war "kauf milch" — die Nachbearbeitung (Gross-Schreibung) laeuft
        // trotzdem, nur die KI-Stufe faellt aus.
        assertEquals("Kauf milch", gesendet.single())
        assertTrue("Der Ausfall muss vermerkt sein", store.refineSkipped.isNotBlank())
        assertTrue(store.refineSkipped.contains("500"))
    }

    /**
     * Review c1: ein abgeloester Auftrag darf das lokale Textmodell nicht weiter belegen — seine
     * Verbesserung bricht ab, statt den neuen Auftrag dahinter warten zu lassen.
     */
    @Test fun einAbgeloesterAuftragRechnetNichtLokalWeiter() {
        val offline = OfflineRefineFixture(ctx)
        offline.setUp() // Offline-Erkennung (Fake), Regel "lokal", Glaetten, Textmodell als Fake
        try {
            auftrag("2026-09-22T00:00:00Z")
            val alt = VoiceTaskWorker.pipelineFactory(ctx, store) { false }
            auftrag("2026-09-22T00:05:00Z") // der neue Auftrag loest den alten ab

            assertTrue(alt.run(null) is TaskOutcome.Superseded)

            assertEquals("die verworfene Verbesserung rechnet nicht", 0, offline.made.sumOf { it.calls.size })
            assertEquals("kein Hinweis am neuen Auftrag", "", store.refineSkipped)
        } finally {
            offline.tearDown()
        }
    }

    // --- Server je Widget (3.7.1) --------------------------------------------------

    @Test fun derAuftragGehtAnDenServerSeinesWidgets() {
        widget("Einkauf", "/a")
        auftrag(profileId = widget("Arbeit", "/b").id)
        assertTrue(VoiceTaskWorker.pipelineFactory(ctx, store) { true }.run(null) is TaskOutcome.Sent)
        assertEquals(listOf("/b/v1/task"), pfade)
    }

    @Test fun einAuftragVonVorDemUpdateGehtAnsStandardprofil() {
        // Die Migration hat den alten, gemeinsamen Server ins Standardprofil kopiert.
        auftrag(profileId = "")
        assertTrue(VoiceTaskWorker.pipelineFactory(ctx, store) { true }.run(null) is TaskOutcome.Sent)
        assertEquals(listOf("/v1/task"), pfade)
    }

    @Test fun einGeloeschtesWidgetErreichtKeinenServer() {
        // R1: forWidget oder ein Rueckfall aufs Standardprofil schickte den Auftrag an einen fremden Server.
        val arbeit = widget("Arbeit", "/b")
        auftrag(profileId = arbeit.id)
        WidgetProfileStore(ctx).delete(arbeit.id)

        val outcome = VoiceTaskWorker.pipelineFactory(ctx, store) { true }.run(null)

        assertEquals(ctx.getString(R.string.widget_task_profile_gone), (outcome as TaskOutcome.Failed).reason)
        assertTrue("Der Poster darf nie aufgerufen werden: $pfade", pfade.isEmpty())
    }

    @Test fun mitProWidgetsAusGehtNichtsRaus() {
        Prefs(ctx).proWidgetsEnabled = false
        auftrag()

        val outcome = VoiceTaskWorker.pipelineFactory(ctx, store) { true }.run(null)

        assertEquals(ctx.getString(R.string.widget_task_pro_off), (outcome as TaskOutcome.Failed).reason)
        assertEquals("Der bezahlte Text kommt zum Cachen zurueck", "Kauf bitte Milch.", outcome.text)
        assertTrue(pfade.isEmpty())
    }

    @Test fun ohneServerImWidgetGehtNichtsRaus() {
        auftrag(profileId = widget("Einkauf", "").id)

        val outcome = VoiceTaskWorker.pipelineFactory(ctx, store) { true }.run(null)

        assertEquals(ctx.getString(R.string.widget_task_no_server, "Einkauf"), (outcome as TaskOutcome.Failed).reason)
        assertTrue("Statt des Standardprofils: gar nichts", pfade.isEmpty())
    }

    // --- Claude Code: Optionen an die claude-bridge -----------------------------------

    /** Ein Claude-Code-Widget mit eigenem Server unter [pfad]. */
    private fun claudeWidget(pfad: String, model: ClaudeModel, effort: ClaudeEffort, ultracode: Boolean): WidgetProfile {
        val p = widget("Claude", pfad).copy(kind = WidgetKind.CLAUDE_CODE, claudeModel = model, claudeEffort = effort, ultracode = ultracode)
        WidgetProfileStore(ctx).save(p)
        return p
    }

    @Test fun einClaudeWidgetSchicktSeineOptionenEinSprachCommandKeine() {
        val claude = claudeWidget("/a", ClaudeModel.SONNET, ClaudeEffort.HIGH, ultracode = true)
        val sprach = widget("Einkauf", "/b")

        auftrag(profileId = claude.id)
        assertTrue(VoiceTaskWorker.pipelineFactory(ctx, store) { true }.run(null) is TaskOutcome.Sent)
        auftrag("2026-09-22T00:05:00Z", sprach.id)
        assertTrue(VoiceTaskWorker.pipelineFactory(ctx, store) { true }.run(null) is TaskOutcome.Sent)

        assertEquals(listOf("/a/v1/task", "/b/v1/task"), pfade)
        val options = koerper[0].getJSONObject("options")
        assertEquals("sonnet", options.getString("model"))
        assertEquals("high", options.getString("effort"))
        assertTrue(options.getBoolean("ultracode"))
        assertEquals("Kauf bitte Milch.", koerper[0].getString("transcript"))
        assertFalse("Der Sprach-Command-Auftrag an die hermes-bridge bleibt ohne Optionen", koerper[1].has("options"))
    }

    @Test fun eineAenderungDerOptionenWirktBeimNaechstenVersuch() {
        // Wie der Server: je Versuch frisch aus dem Profil, nicht beim Aufnehmen eingefroren.
        val claude = claudeWidget("/a", ClaudeModel.OPUS, ClaudeEffort.XHIGH, ultracode = false)
        auftrag(profileId = claude.id)
        val pipeline = VoiceTaskWorker.pipelineFactory(ctx, store) { true }
        WidgetProfileStore(ctx).save(claude.copy(claudeModel = ClaudeModel.HAIKU, claudeEffort = ClaudeEffort.LOW))

        assertTrue(pipeline.run(null) is TaskOutcome.Sent)
        val options = koerper.single().getJSONObject("options")
        assertEquals("haiku", options.getString("model"))
        assertEquals("low", options.getString("effort"))
    }

    // --- Claude Code: immer die Stufe "Prompt" ------------------------------------------------

    /** Die Anweisung an das Sprachmodell (System-Nachricht) der Anfrage [i]. */
    private fun anweisung(i: Int): String {
        val messages = veredelungen[i].getJSONArray("messages")
        return (0 until messages.length()).map { messages.getJSONObject(it) }
            .first { it.getString("role") == "system" }.getString("content")
    }

    private fun promptAnweisung(i: Int) =
        RefinePrompt.build(RefineMode.PROMPT, german = true, smartFillers = false, short = RefinePrompt.isShort("kauf milch"), boundary = boundaryOf(anweisung(i)))

    @Test fun einClaudeWidgetVerbessertImmerAlsPromptDerSprachCommandWieDasDiktat() {
        Prefs(ctx).language = "de"
        assertFalse("Prompt ist fuers Diktat nicht eingeschaltet", Prefs(ctx).promptLevelEnabled)
        val claude = claudeWidget("/a", ClaudeModel.OPUS, ClaudeEffort.XHIGH, ultracode = false)
        val sprach = widget("Einkauf", "/b")

        auftrag(profileId = claude.id)
        assertTrue(VoiceTaskWorker.pipelineFactory(ctx, store) { true }.run(null) is TaskOutcome.Sent)
        auftrag("2026-09-22T00:05:00Z", sprach.id)
        assertTrue(VoiceTaskWorker.pipelineFactory(ctx, store) { true }.run(null) is TaskOutcome.Sent)

        assertEquals(2, veredelungen.size)
        assertEquals("Claude-Code-Widget: Stufe Prompt statt Glaetten", promptAnweisung(0), anweisung(0))
        assertEquals(
            "Sprach-Command: weiter die Diktat-Stufe (Glaetten)",
            RefinePrompt.build(RefineMode.POLISH, german = true, smartFillers = false, boundary = boundaryOf(anweisung(1))),
            anweisung(1),
        )
    }

    @Test fun auchMitDiktatOhneTextverbesserungFormtDasClaudeWidgetEinenPrompt() {
        Prefs(ctx).language = "de"
        Prefs(ctx).refineMode = RefineMode.OFF
        val claude = claudeWidget("/a", ClaudeModel.OPUS, ClaudeEffort.XHIGH, ultracode = false)
        val sprach = widget("Einkauf", "/b")

        auftrag(profileId = sprach.id)
        assertTrue(VoiceTaskWorker.pipelineFactory(ctx, store) { true }.run(null) is TaskOutcome.Sent)
        assertTrue("Sprach-Command mit Stufe aus: keine Textverbesserung", veredelungen.isEmpty())
        auftrag("2026-09-22T00:05:00Z", claude.id)
        assertTrue(VoiceTaskWorker.pipelineFactory(ctx, store) { true }.run(null) is TaskOutcome.Sent)

        assertEquals(promptAnweisung(0), anweisung(0))
        assertEquals(listOf("Kauf milch", "Kauf bitte Milch."), gesendet)
    }

    // --- Sprache je Widget (CTR-273, F1) ------------------------------------------------------

    /** Wert des Multipart-Felds `language` der Erkennungs-Anfrage [i]; null = nicht gesendet. */
    private fun sprachfeld(i: Int): String? =
        erkennungen[i].substringAfter("name=\"language\"\r\n\r\n", "").substringBefore("\r\n").ifEmpty { null }

    @Test fun dieSpracheDesWidgetsGehtAnDieErkennungSonstDieDerApp() {
        Prefs(ctx).language = "de"
        val englisch = WidgetProfileStore(ctx).let { store ->
            widget("English", "/a").copy(language = "en").also { store.save(it) }
        }
        val wieApp = widget("Einkauf", "/b")
        assertEquals("", wieApp.language)

        auftrag(profileId = englisch.id)
        assertTrue(VoiceTaskWorker.pipelineFactory(ctx, store) { true }.run(null) is TaskOutcome.Sent)
        auftrag("2026-09-22T00:05:00Z", wieApp.id)
        assertTrue(VoiceTaskWorker.pipelineFactory(ctx, store) { true }.run(null) is TaskOutcome.Sent)

        assertEquals("en", sprachfeld(0))
        assertEquals("de", sprachfeld(1))
        // Die Textverbesserung folgt der Sprache des Widgets: englische Anweisung beim englischen Widget.
        assertEquals(RefinePrompt.build(RefineMode.POLISH, german = false, smartFillers = false, boundary = boundaryOf(anweisung(0))), anweisung(0))
        assertEquals(RefinePrompt.build(RefineMode.POLISH, german = true, smartFillers = false, boundary = boundaryOf(anweisung(1))), anweisung(1))
    }

    @Test fun widgetMitAutoLaesstDieSpracheWeg() {
        Prefs(ctx).language = "de"
        val auto = WidgetProfileStore(ctx).let { store ->
            widget("Auto", "/a").copy(language = "auto").also { store.save(it) }
        }
        auftrag(profileId = auto.id)
        assertTrue(VoiceTaskWorker.pipelineFactory(ctx, store) { true }.run(null) is TaskOutcome.Sent)
        assertEquals(null, sprachfeld(0))
    }

    @Test fun eineKorrekturDesServersWirktBeimNaechstenVersuch() {
        val einkauf = widget("Einkauf", "/a")
        auftrag(profileId = einkauf.id)
        val pipeline = VoiceTaskWorker.pipelineFactory(ctx, store) { true }
        serverEinrichten(ctx, einkauf.id, url = "$basis/b")

        assertTrue(pipeline.run(null) is TaskOutcome.Sent)
        assertEquals(listOf("/b/v1/task"), pfade)
    }
}
