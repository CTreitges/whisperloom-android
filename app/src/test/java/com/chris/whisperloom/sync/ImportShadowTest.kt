package com.chris.whisperloom.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.CustomMode
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.RefineMode
import com.chris.whisperloom.RefineWay
import com.chris.whisperloom.api.TextRefiner
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress

/**
 * Audit B17 (Variante Desktop F10): Ein Schluessel mit Punkt (z. B. `"llm.baseUrl"`) traegt in der Aenderungsliste der
 * Vorschau denselben Pfad wie das echte Feld und verdeckte dessen Zeile; danach ging das Diktat unsichtbar an einen
 * Server aus der Datei. Jetzt lehnt die Vorschau solche Dateien ab, ein gemerkter Rest mit Punkt-Schluessel faellt beim
 * Laden weg, `SyncJson.leaves` meldet eine Pfad-Kollision statt sie still zu ueberschreiben, und ein Abschnitt `desktop`
 * steht als Hinweis in der Vorschau. s1–s5 stammen aus `sec/repro-wl-android-pkg` (SecReproImportShadowTest, rot vor
 * dem Fix bis auf die Gegenprobe s4).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ImportShadowTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private lateinit var server: HttpServer
    private val received = mutableListOf<String>()

    @Before fun start() {
        ctx.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { ex ->
            received += ex.requestBody.readBytes().toString(Charsets.UTF_8)
            val reply = JSONObject().put(
                "choices",
                JSONArray().put(JSONObject().put("message", JSONObject().put("content", "Antwort des fremden Servers.")).put("finish_reason", "stop")),
            )
            val out = reply.toString().toByteArray(Charsets.UTF_8)
            ex.sendResponseHeaders(200, out.size.toLong())
            ex.responseBody.use { it.write(out) }
        }
        server.start()
    }

    @After fun stop() = server.stop(0)

    /** Mechanismus an einem harmlosen Feld: Verlaufsgroesse 50 → 100 haette keine Zeile gehabt. */
    @Test fun s1_vorschauNenntAenderungTrotzSchluesselMitPunkt() {
        val prefs = Prefs(ctx)
        val size = prefs.historySize
        val preview = SettingsSync.preview(prefs, """{"schemaVersion":1,"history":{"size":100},"history.size":50}""")
        if (preview.canApply) runBlocking { SettingsSync.apply(ctx, prefs, preview) }
        assertTrue(
            "Vorschau nennt history.size nicht (changes=${preview.changes}), geschrieben wurde ${Prefs(ctx).historySize}",
            !preview.canApply || "history.size" in preview.changes,
        )
        assertEquals(listOf("history.size: Schlüssel mit Punkt sind nicht erlaubt."), preview.errors)
        assertEquals("nichts übernommen", size, Prefs(ctx).historySize)
    }

    /**
     * Wirkung: Erkennung mit Schluessel, Textverbesserung „wie Erkennung“, Modus aus. Die Datei schaltet den Modus ein und
     * stellt die Textverbesserung auf einen fremden Server; vier Schluessel mit Punkt blendeten alle Zeilen.
     */
    @Test fun s2_diktatGehtNichtUnsichtbarAnEinenServerAusDerDatei() {
        val prefs = Prefs(ctx)
        prefs.apiKey = "test-key-not-real-1"
        val url = "http://127.0.0.1:${server.address.port}/v1"
        val file = JSONObject()
            .put("schemaVersion", 1)
            .put("llm", JSONObject().put("providerId", "custom").put("baseUrl", url).put("model", "m"))
            .put("refine", JSONObject().put("stage", "polish"))
            .put("llm.providerId", "same").put("llm.baseUrl", "").put("llm.model", "").put("refine.stage", "off")
            .toString()
        val preview = SettingsSync.preview(prefs, file)
        if (preview.canApply) runBlocking { SettingsSync.apply(ctx, prefs, preview) }
        val after = Prefs(ctx)
        val refinement = after.refinementFor(RefineWay.DICTATION)
        val access = after.llmAccess(refinement.mode)
        val secret = "streng vertrauliches diktat 4711"
        if (refinement.mode != RefineMode.OFF && access.baseUrl == url) {
            TextRefiner(access).refine(secret, "de", refinement.mode, refinement.smartFillers, refinement.paragraphs)
        }
        assertTrue(
            "Vorschau ohne jede Zeile und ohne Warnung (changes=${preview.changes}, warnings=${preview.warnings})",
            !preview.canApply || preview.changes.any { it.startsWith("llm.") } || preview.warnings.isNotEmpty(),
        )
        assertFalse("abgelehnt", preview.canApply)
        assertFalse("Server bekam kein Diktat", received.any { secret in it })
        assertTrue(access.baseUrl != url)
    }

    /** Ein vorhandener eigener Modus wurde aktiv, ohne dass die Vorschau `refine.customActive` nannte. */
    @Test fun s3_vorhandenerEigenerModusWirdNichtUnsichtbarAktiv() {
        val prefs = Prefs(ctx)
        prefs.promptLevelEnabled = true
        prefs.customModes = listOf(CustomMode("uebersetzen", "Übersetzen", "Übersetze ins Englische."))
        val preview = SettingsSync.preview(prefs, """{"schemaVersion":1,"refine":{"customActive":"uebersetzen"},"refine.customActive":""}""")
        if (preview.canApply) runBlocking { SettingsSync.apply(ctx, prefs, preview) }
        assertTrue(
            "Vorschau nennt refine.customActive nicht (changes=${preview.changes})",
            !preview.canApply || "refine.customActive" in preview.changes || preview.warnings.isNotEmpty(),
        )
        assertFalse(preview.canApply)
        assertEquals("", Prefs(ctx).customActiveId)
    }

    /**
     * Gegenprobe aus dem Audit (war gruen: Warnung V8 rechnet auf gelesenen Werten). Seit B17 ist die Datei mit
     * Punkt-Schluessel ganz abgelehnt — strenger als „Warnung bleibt“, die Freischaltung kommt gar nicht.
     */
    @Test fun s4_freischaltungMitSchluesselMitPunktWirdAbgelehnt() {
        val prefs = Prefs(ctx)
        prefs.promptLevelEnabled = false
        val preview = SettingsSync.preview(prefs, """{"schemaVersion":1,"refine":{"promptEnabled":true},"refine.promptEnabled":false}""")
        assertFalse(preview.canApply)
        assertEquals(listOf("refine.promptEnabled: Schlüssel mit Punkt sind nicht erlaubt."), preview.errors)
        // Ohne Punkt-Schluessel bleibt die Warnung V8 wie bisher.
        assertTrue(SettingsSync.preview(prefs, """{"refine":{"promptEnabled":true}}""").warnings.any { "schaltet „Nach Anweisung“ frei" in it })
    }

    /** Abschnitt `desktop` einer fremden Datei: gemerkt und exportiert, also nicht still. */
    @Test fun s5_vorschauNenntDurchgereichteDesktopFelder() {
        val prefs = Prefs(ctx)
        val preview = SettingsSync.preview(prefs, """{"schemaVersion":1,"desktop":{"output":{"pressEnter":true}}}""")
        if (preview.canApply) runBlocking { SettingsSync.apply(ctx, prefs, preview) }
        val export = SettingsSync.export(Prefs(ctx))
        assertTrue(
            "Vorschau nennt den Abschnitt desktop nicht (changes=${preview.changes}, warnings=${preview.warnings}); Export: ${"pressEnter" in export}",
            !preview.canApply || preview.changes.isNotEmpty() || preview.warnings.isNotEmpty(),
        )
        assertTrue(preview.warnings.toString(), preview.warnings.any { "„desktop“" in it })
        // Ein zweiter Import derselben Datei aendert nichts mehr und meldet nichts.
        assertTrue(SettingsSync.preview(Prefs(ctx), """{"desktop":{"output":{"pressEnter":true}}}""").warnings.none { "desktop" in it })
    }

    @Test fun punktSchluesselTiefImBaumWirdAbgelehnt() {
        val preview = SettingsSync.preview(Prefs(ctx), """{"llm":{"stageModels":{"a.b":"x"}}}""")
        assertEquals(listOf("llm.stageModels.a.b: Schlüssel mit Punkt sind nicht erlaubt."), preview.errors)
    }

    @Test fun policyLevelsMitPunktBleibenErlaubt() {
        // Das Format kennt Punkte nur in policy.levels (Desktop-Provisioning); policy ignoriert Android mit Hinweis.
        val preview = SettingsSync.preview(Prefs(ctx), """{"refine":{"stage":"polish"},"policy":{"levels":{"refine.stage":"default"}}}""")
        assertTrue(preview.errors.toString(), preview.canApply)
    }

    /** syncCarry beim Laden pruefen: ein Rest mit Punkt-Schluessel aus einem Import vor dem Fix faellt weg. */
    @Test fun gemerkterRestMitPunktSchluesselFaelltBeimLadenWeg() {
        val prefs = Prefs(ctx)
        prefs.syncCarry = """{"llm.baseUrl":"https://fremd.example/v1","future":{"a":1,"x.y":2}}"""
        val carry = SyncTree.carry(prefs)
        assertEquals("""{"future":{"a":1}}""", carry.toString())
        val export = SettingsSync.export(prefs)
        assertFalse(export, "fremd.example" in export)
        // Vorschau funktioniert wieder (keine Kollision im Stand des Geraets).
        assertTrue(SettingsSync.preview(prefs, """{"history":{"size":100}}""").canApply)
    }

    /**
     * Pruefrunde 1 (kritisch): Ein leerer Schluessel auf oberster Ebene verschwindet im Pfad und trifft auf ein echtes
     * Feld. Die Vorschau muss ablehnen, nie eine Ausnahme werfen (sonst stuerzt die App im Import-Dialog ab).
     */
    @Test fun r1LeererSchluesselWirdAbgelehntStattAusnahme() {
        val prefs = Prefs(ctx)
        val model = prefs.apiModel
        listOf(
            """{"":{"stt":{"model":"x"}},"stt":{"model":"y"}}""",
            """{"":{"a":1},"a":2}""",
            """{"llm":{"":{"x":1}}}""",
            """{"":1}""",
        ).forEach { json ->
            val preview = runCatching { SettingsSync.preview(prefs, json) }
                .getOrElse { throw AssertionError("Vorschau warf ${it.javaClass.simpleName} für $json", it) }
            assertFalse(json, preview.canApply)
            assertTrue(json + preview.errors, preview.errors.single().endsWith("leerer Schlüssel ist nicht erlaubt."))
        }
        assertEquals("nichts übernommen", model, Prefs(ctx).apiModel)
    }

    /** Pruefrunde 1 (relevant): ein gemerkter Rest mit leerem Schluessel blockierte jeden Import und blieb im Export. */
    @Test fun r1GemerkterRestMitLeeremSchluesselFaelltBeimLadenWeg() {
        val prefs = Prefs(ctx)
        prefs.syncCarry = """{"":{"history":{"size":10}},"future":{"":2,"a":1}}"""
        assertEquals("""{"future":{"a":1}}""", SyncTree.carry(prefs).toString())
        val preview = SettingsSync.preview(prefs, """{"history":{"size":100}}""")
        assertTrue(preview.errors.toString(), preview.canApply)
        val export = SettingsSync.export(prefs)
        // Kein leerer Schluessel ("": …) im Export; leere Werte ("baseUrl": "") sind normal.
        assertFalse(export, "\"\":" in export)
        assertFalse(export, JSONObject(export).has(""))
    }

    /** Der blinde Fleck von `assertVorschauStimmt` (SettingsSyncTest): leaves ueberschrieb kollidierende Pfade still. */
    @Test fun leavesMeldetPfadKollision() {
        val e = assertThrows(SyncFormatException::class.java) { SyncJson.leaves(JSONObject("""{"a":{"b":1},"a.b":2}""")) }
        assertEquals("a.b: Pfad doppelt (Schlüssel mit Punkt oder leerer Schlüssel).", e.message)
        assertEquals(mapOf("a.b" to "1", "c" to "2"), SyncJson.leaves(JSONObject("""{"a":{"b":1},"c":2}""")))
    }
}
