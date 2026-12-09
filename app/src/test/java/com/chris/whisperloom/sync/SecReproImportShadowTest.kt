package com.chris.whisperloom.secrepro

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.CustomMode
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.RefineMode
import com.chris.whisperloom.RefineWay
import com.chris.whisperloom.api.TextRefiner
import com.chris.whisperloom.sync.SettingsSync
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress

/**
 * Nachweistests zum Sicherheits-Audit 2026-12-09 (Befund B17, Variante aus dem Desktop-Audit F10), kein Fix, nur lokal.
 *
 * Ein Schluessel der obersten Ebene mit Punkt im Namen (z. B. `"llm.baseUrl"`) bekommt in der Aenderungsliste der
 * Vorschau denselben Pfad wie das echte Feld und ueberschreibt dessen Zeile. Traegt er den bisherigen Wert, fehlt die
 * Zeile, die Uebernahme schreibt aber den echten neuen Wert. Die Tests beschreiben das sichere Verhalten (Vorschau
 * nennt die Aenderung oder lehnt ab) und sind heute rot; s4 ist die Gegenprobe (Warnung V8 bleibt, gruen).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SecReproImportShadowTest {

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

    /** Mechanismus an einem harmlosen Feld: Verlaufsgroesse 50 → 100, die Zeile fehlt. */
    @Test fun s1_vorschauNenntAenderungTrotzSchluesselMitPunkt() {
        val prefs = Prefs(ctx)
        val preview = SettingsSync.preview(prefs, """{"schemaVersion":1,"history":{"size":100},"history.size":50}""")
        if (preview.canApply) runBlocking { SettingsSync.apply(ctx, prefs, preview) }
        println("S1 canApply=${preview.canApply} changes=${preview.changes} warnings=${preview.warnings} historySizeDanach=${Prefs(ctx).historySize}")
        assertTrue(
            "Vorschau nennt history.size nicht (changes=${preview.changes}), geschrieben wurde ${Prefs(ctx).historySize}",
            !preview.canApply || "history.size" in preview.changes,
        )
    }

    /**
     * Wirkung: Geraet im ueblichen Zustand (Erkennung mit Schluessel, Textverbesserung „wie Erkennung“, Modus aus). Die
     * Datei schaltet den Modus ein und stellt die Textverbesserung auf einen fremden Server um; vier Schluessel mit
     * Punkt blenden alle Zeilen. Danach geht ein Diktat an den Server aus der Datei (hier ein lokaler Testserver).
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
        val result = if (refinement.mode != RefineMode.OFF && access.baseUrl == url) {
            TextRefiner(access).refine(secret, "de", refinement.mode, refinement.smartFillers, refinement.paragraphs)
        } else {
            null
        }
        println(
            "S2 canApply=${preview.canApply} changes=${preview.changes} warnings=${preview.warnings} droppedKeys=${preview.droppedKeys} " +
                "| danach: modus=${refinement.mode} anbieter=${access.provider.id} ziel=${access.baseUrl} " +
                "| serverBekamDiktat=${received.any { secret in it }} anfragen=${received.size} ergebnisImFeld=$result",
        )
        assertTrue(
            "Vorschau ohne jede Zeile und ohne Warnung (changes=${preview.changes}, warnings=${preview.warnings}); danach ging das " +
                "Diktat an ${access.baseUrl}: serverBekamDiktat=${received.any { secret in it }}",
            !preview.canApply || preview.changes.any { it.startsWith("llm.") } || preview.warnings.isNotEmpty(),
        )
    }

    /** Ein vorhandener eigener Modus wird aktiv, ohne dass die Vorschau `refine.customActive` nennt. */
    @Test fun s3_vorhandenerEigenerModusWirdNichtUnsichtbarAktiv() {
        val prefs = Prefs(ctx)
        prefs.promptLevelEnabled = true
        prefs.customModes = listOf(CustomMode("uebersetzen", "Übersetzen", "Übersetze ins Englische."))
        val preview = SettingsSync.preview(prefs, """{"schemaVersion":1,"refine":{"customActive":"uebersetzen"},"refine.customActive":""}""")
        if (preview.canApply) runBlocking { SettingsSync.apply(ctx, prefs, preview) }
        val after = Prefs(ctx)
        println("S3 canApply=${preview.canApply} changes=${preview.changes} warnings=${preview.warnings} aktivDanach=${after.customActiveId} diktatLaeuftMit=${after.refinementFor(RefineWay.DICTATION).custom?.id}")
        assertTrue(
            "Vorschau nennt refine.customActive nicht (changes=${preview.changes}), aktiv ist danach „${after.customActiveId}“",
            !preview.canApply || "refine.customActive" in preview.changes || preview.warnings.isNotEmpty(),
        )
    }

    /** Gegenprobe (soll gruen sein): Die Warnung V8 rechnet auf den gelesenen Werten und bleibt, auch wenn die Zeile fehlt. */
    @Test fun s4_warnungFreischaltungBleibtTrotzSchluesselMitPunkt() {
        val prefs = Prefs(ctx)
        val preview = SettingsSync.preview(prefs, """{"schemaVersion":1,"refine":{"promptEnabled":true},"refine.promptEnabled":false}""")
        println("S4 canApply=${preview.canApply} changes=${preview.changes} warnings=${preview.warnings}")
        assertTrue(preview.warnings.any { "schaltet „Nach Anweisung“ frei" in it })
    }

    /**
     * Abschnitt `desktop` einer fremden Datei: Android wertet ihn nicht aus, merkt ihn aber und gibt ihn in jedem Export
     * wieder aus, ohne Zeile in der Vorschau. Sicher waere ein Hinweis in der Vorschau (rot heute).
     */
    @Test fun s5_vorschauNenntDurchgereichteDesktopFelder() {
        val prefs = Prefs(ctx)
        val preview = SettingsSync.preview(prefs, """{"schemaVersion":1,"desktop":{"output":{"pressEnter":true}}}""")
        if (preview.canApply) runBlocking { SettingsSync.apply(ctx, prefs, preview) }
        val export = SettingsSync.export(Prefs(ctx))
        println("S5 canApply=${preview.canApply} changes=${preview.changes} warnings=${preview.warnings} exportEnthaeltPressEnter=${"pressEnter" in export}")
        assertTrue(
            "Vorschau nennt den durchgereichten Abschnitt desktop nicht (changes=${preview.changes}, warnings=${preview.warnings}); " +
                "der Export enthaelt ihn danach: ${"pressEnter" in export}",
            !preview.canApply || preview.changes.isNotEmpty() || preview.warnings.isNotEmpty(),
        )
    }
}
