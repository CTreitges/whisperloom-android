package com.chris.whisperloom.ui.history

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.chris.whisperloom.CustomMode
import com.chris.whisperloom.Dictation
import com.chris.whisperloom.Engine
import com.chris.whisperloom.OfflineRefineRule
import com.chris.whisperloom.RefineMode
import com.chris.whisperloom.RefinePlan
import com.chris.whisperloom.Refinement
import com.chris.whisperloom.TranscriptionEngine
import com.chris.whisperloom.api.NetworkCheck
import com.chris.whisperloom.history.History
import com.chris.whisperloom.history.HistoryEntry
import com.chris.whisperloom.history.HistorySource
import com.chris.whisperloom.history.Processing
import com.chris.whisperloom.ui.nav.Screen
import com.sun.net.httpserver.HttpServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetSocketAddress

/**
 * FOLGE-HISTORY-CUSTOM (Befund #64/#60): ein Diktat mit eigenem Modus „Brief“ landete im Verlauf als
 * „Nach Anweisung“ ohne Namen. Ueber die echte Naht: [TranscriptionEngine.refine] mit dem eigenen Modus
 * gegen einen lokalen HttpServer als Textmodell, dann [History.record] wie Tastatur und Knopf, dann
 * Datei, Liste und Eintrag. Alte Eintraege (ohne das neue Feld) bleiben lesbar; Neu-Verarbeiten im
 * Verlauf ersetzt die Fassung des eigenen Modus an ihrem Platz.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2400dp-xxhdpi")
class HistoryCustomModeNameTest {

    @get:Rule
    val compose = createComposeRule()

    private val ui = HistoryUi(compose)
    private lateinit var server: HttpServer
    private val originalNetwork = RefinePlan.networkCheck
    @Volatile private var answer = "Sehr geehrter Herr Maier, ich komme morgen später."

    private val brief = CustomMode("brief", "Brief", "Schreib das als förmlichen Brief.")

    @Before fun setUp() {
        ui.setUp()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { ex ->
            ex.requestBody.readBytes()
            val out = JSONObject().put("choices", org.json.JSONArray().put(JSONObject().put("message", JSONObject().put("content", answer))))
                .toString().toByteArray()
            ex.sendResponseHeaders(200, out.size.toLong())
            ex.responseBody.use { it.write(out) }
        }
        server.start()
        RefinePlan.networkCheck = { NetworkCheck { _, _ -> true } }
        ui.prefs.engine = Engine.OFFLINE
        ui.prefs.offlineRefine = OfflineRefineRule.SKIP
        ui.prefs.llmProviderId = "custom"
        ui.prefs.llmUrl = "http://127.0.0.1:${server.address.port}/v1"
        ui.prefs.llmModel = "qwen3:8b"
        // Eigene Modi laufen als "Nach Anweisung" und brauchen die freigeschaltete Stufe.
        ui.prefs.promptLevelEnabled = true
    }

    @After fun tearDown() {
        server.stop(0)
        RefinePlan.networkCheck = originalNetwork
        ui.tearDown()
    }

    /** Ein Diktat mit [refinement] wie im Dienst: erst die echte Verarbeitung, dann der Verlauf. */
    private fun dictate(raw: String, refinement: Refinement, source: HistorySource = HistorySource.KEYBOARD): HistoryEntry {
        val result = TranscriptionEngine.refine(ui.ctx, raw, "de", refinement, networkProven = true)
        assertTrue(History.record(ui.ctx, source, Dictation(raw, "de", 12_000L, result)))
        return History.list(ui.ctx).first()
    }

    private fun stored(entry: HistoryEntry) = JSONObject(File(History.dir(ui.ctx), entry.id + ".json").readText())

    // --- Speicher ---------------------------------------------------------------------------

    @Test fun diktatMitEigenemModusSpeichertModusIdUndNamen() {
        val entry = dictate("ähm brief an maier ich komme morgen später", Refinement(RefineMode.INSTRUCT, custom = brief))

        val cv = entry.customVersion("brief")
        assertNotNull("Fassung liegt unter der Modus-ID", cv)
        assertEquals("Brief", cv!!.name)
        assertEquals("Sehr geehrter Herr Maier, ich komme morgen später.", cv.version.text)
        assertEquals("qwen3:8b", cv.version.model)
        assertFalse("keine namenlose „Nach Anweisung“-Fassung", Processing.INSTRUCT in entry.versions)
        assertEquals("ähm brief an maier ich komme morgen später", entry.raw)

        // Datei: additiv — die alten Felder wie bisher, die Fassung in customVersions, dazu die Modus-ID.
        val json = stored(entry)
        assertEquals("instruct", json.getString("processing"))
        assertEquals("brief", json.getString("customMode"))
        val saved = json.getJSONArray("customVersions").getJSONObject(0)
        assertEquals("brief", saved.getString("modeId"))
        assertEquals("Brief", saved.getString("name"))
    }

    @Test fun knopfUndTastaturGleich() {
        val bubble = dictate("knopf diktat", Refinement(RefineMode.INSTRUCT, custom = brief), HistorySource.BUBBLE)
        val keyboard = dictate("tastatur diktat", Refinement(RefineMode.INSTRUCT, custom = brief.copy(id = "notiz", name = "Notiz")))

        assertEquals(listOf("Brief"), bubble.custom.map { it.name })
        assertEquals(listOf("Notiz"), keyboard.custom.map { it.name })
        assertEquals("brief", stored(bubble).getString("customMode"))
        assertEquals("notiz", stored(keyboard).getString("customMode"))
    }

    @Test fun ohneKiBleibtDerNameUndDasEtikettSagtOhneKi() {
        RefinePlan.networkCheck = { NetworkCheck { _, _ -> false } }
        dictate("kein netz brief", Refinement(RefineMode.INSTRUCT, custom = brief))
        val entry = History.list(ui.ctx).single()

        assertEquals("Brief", entry.customVersion("brief")!!.name)
        ui.show(Screen.Home, Screen.History)
        ui.waitFor("kein netz brief")
        compose.onNodeWithText("ohne KI").assertIsDisplayed()
        compose.onNodeWithText("Nach Anweisung").assertDoesNotExist()
    }

    // --- Anzeige ----------------------------------------------------------------------------

    @Test fun listeZeigtDenNamenStattNachAnweisung() {
        dictate("brief an maier", Refinement(RefineMode.INSTRUCT, custom = brief))
        dictate("eingebaut nach anweisung", Refinement(RefineMode.INSTRUCT))
        ui.show(Screen.Home, Screen.History)

        ui.waitFor("brief an maier")
        compose.onNodeWithText("Brief").assertIsDisplayed()
        // Nur das eingebaute "Nach Anweisung" traegt das Etikett der Stufe.
        assertEquals(1, compose.onAllNodes(hasText("Nach Anweisung")).fetchSemanticsNodes().size)
    }

    @Test fun eintragOeffnetDieFassungDesEigenenModusMitNamen() {
        val entry = dictate("brief an maier", Refinement(RefineMode.INSTRUCT, custom = brief))
        ui.show(Screen.Home, Screen.History, Screen.HistoryDetail(entry.id))

        ui.waitFor("Sehr geehrter Herr Maier, ich komme morgen später.")
        compose.onNode(hasText("Brief")).assertIsSelected()
        ui.waitFor("Eigener Modus „Brief“ · qwen3:8b")
        compose.onNodeWithText("Nach Anweisung").assertDoesNotExist()
    }

    // --- Alte Eintraege ---------------------------------------------------------------------

    @Test fun alterEintragOhneFeldBleibtLesbar() {
        val id = "1791456000123-3fa9c1d2"
        val old = """
            {"v":1,"createdAt":1791456000123,"source":"bubble","language":"de","durationMs":41000,
             "raw":"alte anweisung","processing":"instruct",
             "versions":[{"processing":"instruct","text":"Alte Fassung.","createdAt":1791456000123,"model":"m","edited":false}],
             "customVersions":[{"modeId":"kunde","name":"Kunden-Mail","text":"Später neu.","createdAt":5,"model":"m","edited":false}]}
        """.trimIndent()
        File(History.dir(ui.ctx), "$id.json").apply { parentFile!!.mkdirs() }.writeText(old)

        val entry = History.get(ui.ctx, id)!!
        assertEquals(Processing.INSTRUCT, entry.processing)
        assertEquals("Alte Fassung.", entry.versions.getValue(Processing.INSTRUCT).text)
        assertEquals("Kunden-Mail", entry.customVersion("kunde")!!.name)

        // Ohne Feld war die damalige Verarbeitung die eingebaute; die spaeter gerechnete Kunden-Mail aendert das nicht.
        ui.show(Screen.Home, Screen.History, Screen.HistoryDetail(id))
        ui.waitFor("Alte Fassung.")
        compose.onNode(hasText("Nach Anweisung")).assertIsSelected()
        assertFalse(stored(entry).has("customMode"))
    }

    // --- Neu verarbeiten im Verlauf ---------------------------------------------------------

    @Test fun neuVerarbeitenMitDemEigenenModusErsetztAnSeinemPlatz() {
        val entry = dictate("brief an maier", Refinement(RefineMode.INSTRUCT, custom = brief))
        answer = "Sehr geehrter Herr Maier, ich verspäte mich."

        History.reprocessCustom(ui.ctx, entry.id, brief.copy(name = "Förmlicher Brief"))

        val after = History.get(ui.ctx, entry.id)!!
        assertEquals(listOf("brief"), after.custom.map { it.modeId })
        assertEquals("Förmlicher Brief", after.custom.single().name)
        assertEquals("Sehr geehrter Herr Maier, ich verspäte mich.", after.custom.single().version.text)
        assertEquals("damalige Modus-ID bleibt", "brief", stored(after).getString("customMode"))
        assertEquals(entry.raw, after.raw)
    }

    @Test fun neuVerarbeitenMitAnderemModusBehaeltDenDamaligen() {
        val entry = dictate("brief an maier", Refinement(RefineMode.INSTRUCT, custom = brief))

        History.reprocessCustom(ui.ctx, entry.id, CustomMode("notiz", "Notiz", "Als kurze Notiz."))

        val after = History.get(ui.ctx, entry.id)!!
        assertEquals(listOf("brief", "notiz"), after.custom.map { it.modeId })
        assertEquals("brief", stored(after).getString("customMode"))
        ui.show(Screen.Home, Screen.History)
        ui.waitFor("brief an maier")
        compose.onNodeWithText("Brief").assertIsDisplayed()
        compose.onNodeWithText("Notiz").assertDoesNotExist()
    }
}
