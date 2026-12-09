package com.chris.whisperloom.history

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.CustomMode
import com.chris.whisperloom.Dictation
import com.chris.whisperloom.Engine
import com.chris.whisperloom.OfflineRefineRule
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.RefineMode
import com.chris.whisperloom.RefinePlan
import com.chris.whisperloom.Refined
import com.chris.whisperloom.Refinement
import com.chris.whisperloom.api.NetworkCheck
import com.chris.whisperloom.ui.nav.Screen
import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetSocketAddress
import java.util.Collections

/**
 * WA-WHATSAPP, Verlaufsformat nur additiv: eine alte Datei (ohne das neue Feld `customVersions`, mit
 * Feldern und Fassungen, die diese Version nicht kennt) wird gelesen und beim Zurueckschreiben nicht
 * beschaedigt; ein neu verarbeiteter Eintrag behaelt den Ursprungstext (`raw`), die damalige Verarbeitung
 * und alle Fassungen — auch mit einem eigenen Modus, dessen Name erhalten bleibt. Am echten Schreibweg
 * ([History] am Dateisystem, Robolectric), Textmodell = lokaler HttpServer.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HistoryEntryOriginalTextTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private lateinit var prefs: Prefs
    private lateinit var server: HttpServer
    private val originalClock = History.clock
    private val originalNetwork = RefinePlan.networkCheck
    private val requests: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private var now = 1_791_456_000_000L

    private val id = "1791456000123-3fa9c1d2"

    /** Eine Datei, wie sie die App vor WA-WHATSAPP schreibt — plus Felder einer kuenftigen Version. */
    private val oldFile = """
        {"v":1,"createdAt":1791456000123,"source":"bubble","language":"de","durationMs":41000,
         "raw":"ähm also ich komme morgen später 👍","processing":"summarize",
         "versions":[{"processing":"summarize","text":"Komme morgen später.","createdAt":1791456000123,"model":"Claude Sonnet 5.5","edited":false},
                     {"processing":"zaubern","text":"Zauberfassung","createdAt":5,"edited":false}],
         "zukunft":{"farbe":"blau","liste":[1,2,3]},"markiert":true}
    """.trimIndent()

    @Before fun aufbau() {
        ctx.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        prefs = Prefs(ctx)
        History.clear(ctx)
        History.clock = { now++ }
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { ex ->
            requests += ex.requestBody.readBytes().toString(Charsets.UTF_8)
            val out = """{"choices":[{"message":{"content":"Sehr geehrte Kundin, ich komme morgen später."}}]}""".toByteArray()
            ex.sendResponseHeaders(200, out.size.toLong())
            ex.responseBody.use { it.write(out) }
        }
        server.start()
        RefinePlan.networkCheck = { NetworkCheck { _, _ -> true } }
        prefs.engine = Engine.OFFLINE
        prefs.offlineRefine = OfflineRefineRule.SKIP
        prefs.llmProviderId = "custom"
        prefs.llmUrl = "http://127.0.0.1:${server.address.port}/v1"
        prefs.llmModel = "qwen3:8b"
    }

    @After fun abbau() {
        server.stop(0)
        History.clock = originalClock
        RefinePlan.networkCheck = originalNetwork
        History.clear(ctx)
    }

    private fun file() = File(History.dir(ctx), "$id.json")

    private fun writeOld() {
        History.dir(ctx).mkdirs()
        file().writeText(oldFile)
    }

    /** JSON als Kotlin-Werte (Objekte als Map): vergleicht Inhalt, nicht Schluessel-Reihenfolge. */
    private fun plain(v: Any?): Any? = when (v) {
        is JSONObject -> v.keys().asSequence().associateWith { plain(v.get(it)) }
        is JSONArray -> (0 until v.length()).map { plain(v.get(it)) }
        else -> v
    }

    private fun stored(): Map<*, *> = plain(JSONObject(file().readText())) as Map<*, *>

    private val old: Map<*, *> get() = plain(JSONObject(oldFile)) as Map<*, *>

    @Test fun alteDateiWirdGelesenUndUnveraendertZurueckgeschrieben() {
        writeOld()
        val entry = History.get(ctx, id)!!

        assertEquals("ähm also ich komme morgen später 👍", entry.raw)
        assertEquals(Processing.SUMMARIZE, entry.processing)
        assertEquals(listOf(Processing.SUMMARIZE), entry.versions.keys.toList())
        assertTrue(entry.custom.isEmpty())

        // Zurueckschreiben ohne Aenderung (Rueckgaengig nach Loeschen): Inhalt gleich, auch Unbekanntes.
        History.delete(ctx, id)
        assertTrue(History.restore(ctx, entry))
        assertEquals(old, stored())
    }

    @Test fun neueFassungLaesstUnbekannteFelderUndFassungenStehen() {
        writeOld()

        History.setVersion(ctx, id, Processing.POLISH_PLAIN, HistoryVersion("Also, ich komme morgen später.", 7L, "qwen3:8b"))

        val now = stored()
        assertEquals(old["zukunft"], now["zukunft"])
        assertEquals(true, now["markiert"])
        assertEquals(old["raw"], now["raw"])
        assertEquals(old["processing"], now["processing"])
        val versions = now["versions"] as List<*>
        val oldVersions = old["versions"] as List<*>
        assertTrue("damalige Fassung unveraendert", oldVersions[0] in versions)
        assertTrue("Fassung mit unbekannter Verarbeitung bleibt", oldVersions[1] in versions)
        assertEquals(3, versions.size)
    }

    @Test fun neuVerarbeitetMitEigenemModusBehaeltUrsprungUndAlleFassungen() {
        // Vertrag V7: eigene Modi rechnen nur freigeschaltet (wie „Prompt“).
        prefs.promptLevelEnabled = true
        writeOld()
        val mode = CustomMode("kunde", "Kunden-Mail", "Schreib das als freundliche Kunden-E-Mail.")
        val before = History.get(ctx, id)!!

        val result = History.reprocessCustom(ctx, id, mode)!!

        assertTrue(result.result.refined)
        assertTrue("Ursprung geht an das Modell", "ähm also ich komme morgen später" in requests.single())
        assertTrue("Anweisung des eigenen Modus geht mit", "Kunden-E-Mail" in requests.single())
        val after = History.get(ctx, id)!!
        assertEquals("Ursprungstext bleibt", before.raw, after.raw)
        assertEquals("damalige Verarbeitung bleibt", before.processing, after.processing)
        assertEquals("eingebaute Fassungen bleiben", before.versions, after.versions)
        val cv = after.customVersion("kunde")
        assertNotNull(cv)
        assertEquals("Kunden-Mail", cv!!.name)
        assertEquals("Sehr geehrte Kundin, ich komme morgen später.", cv.version.text)
        assertEquals("qwen3:8b", cv.version.model)
        // Datei: altes bleibt wortgleich, nur customVersions kommt dazu.
        val stored = stored()
        assertEquals(old - "versions", stored - "versions" - "customVersions")
        assertEquals(old["versions"], stored["versions"])
        assertEquals(1, (stored["customVersions"] as List<*>).size)

        // Umbenannt und erneut: ersetzt an ihrem Platz, keine zweite Fassung.
        History.reprocessCustom(ctx, id, mode.copy(name = "Kundenpost"))
        val again = History.get(ctx, id)!!
        assertEquals(listOf("kunde"), again.custom.map { it.modeId })
        assertEquals("Kundenpost", again.custom.single().name)
        assertEquals(before.raw, again.raw)
    }

    @Test fun gewaehlteFassungEinesEigenenModusUeberstehtDenBackStack() {
        val shown = Screen.HistoryDetail(id, Screen.HistoryDetail.CUSTOM + "kunden-mail-2")
        assertEquals(shown, Screen.decode(shown.encode()))
        // Kaputte ID (Grossbuchstaben): wie eine unbekannte Fassung — die damalige wird gezeigt.
        assertEquals(Screen.HistoryDetail(id), Screen.decode("history-entry:$id:custom-Kunde"))
    }

    @Test fun eingebautesNachAnweisungUndEigenerModusUeberschreibenSichNicht() {
        // Vertrag V7: „Nach Anweisung“ und eigene Modi rechnen nur freigeschaltet (wie „Prompt“).
        prefs.promptLevelEnabled = true
        History.record(ctx, HistorySource.KEYBOARD, Dictation("bitte absage an maier", "de", 3_000, Refined(Refinement(RefineMode.INSTRUCT), "Absage.", "m")))
        val entryId = History.list(ctx).single().id

        History.reprocessCustom(ctx, entryId, CustomMode("kunde", "Kunden-Mail", "Schreib das als freundliche Kunden-E-Mail."))

        val entry = History.get(ctx, entryId)!!
        assertEquals("Absage.", entry.versions.getValue(Processing.INSTRUCT).text)
        assertEquals("Sehr geehrte Kundin, ich komme morgen später.", entry.customVersion("kunde")!!.version.text)
        assertEquals("bitte absage an maier", entry.raw)
    }
}
