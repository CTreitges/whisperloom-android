package com.chris.whisperloom.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.RefineMode
import com.chris.whisperloom.RefineWay
import com.chris.whisperloom.api.TextRefiner
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.net.URL

/**
 * Nachpruefung der Korrektur FOLGE-SEC-IMPORT (Kopf 47b2733) zum Sicherheits-Audit 2026-12-09, Befunde B1 und B17.
 * Uebernommen aus `security-mythos-0912-work/wl-android/repro/tests-nachpruefung-import` (Nachtrag N10).
 * Jeder Test beschreibt das sichere Verhalten; rot = Variante offen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ImportNachpruefungTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private lateinit var server: HttpServer
    private val received = mutableListOf<String>()
    private var authHeaderSeen = false
    private var storedKeySeen = false

    @Before fun start() {
        ctx.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { ex ->
            // Nur merken, ob der Kopf da ist und ob er den Test-Key traegt; der Wert wird nie ausgegeben.
            val auth = ex.requestHeaders.getFirst("Authorization")
            authHeaderSeen = authHeaderSeen || auth != null
            storedKeySeen = storedKeySeen || auth?.contains(TEST_KEY) == true
            received += ex.requestBody.readBytes().toString(Charsets.UTF_8)
            val reply = JSONObject().put(
                "choices",
                JSONArray().put(JSONObject().put("message", JSONObject().put("content", "Antwort.")).put("finish_reason", "stop")),
            )
            val out = reply.toString().toByteArray(Charsets.UTF_8)
            ex.sendResponseHeaders(200, out.size.toLong())
            ex.responseBody.use { it.write(out) }
        }
        server.start()
    }

    @After fun stop() = server.stop(0)

    private fun previewOrNull(prefs: Prefs, file: String, tag: String): ImportPreview? = try {
        SettingsSync.preview(prefs, file)
    } catch (e: Exception) {
        println("$tag AUSNAHME ${e.javaClass.simpleName}: ${e.message}")
        null
    }

    /**
     * Schluessel "" auf oberster Ebene: `leaves` bildet fuer seine Kinder denselben Pfad wie fuer das echte Feld
     * (leerer Praefix). Sicher: saubere Ablehnung oder die Zeile steht da — keine Ausnahme aus `preview`.
     */
    @Test fun n1_leererSchluesselNebenEchtemFeldWirdSauberBehandelt() {
        val prefs = Prefs(ctx)
        val file = """{"schemaVersion":1,"history":{"size":100},"":{"history":{"size":50}}}"""
        val preview = previewOrNull(prefs, file, "N1")
        println("N1 preview=${preview != null} canApply=${preview?.canApply} errors=${preview?.errors} changes=${preview?.changes}")
        assertTrue("preview wirft eine Ausnahme statt den Import abzulehnen (die Oberflaeche faengt sie nicht)", preview != null)
        assertTrue(!preview!!.canApply || "history.size" in preview.changes)
    }

    /** Wirkung wie s2, aber mit dem leeren Schluessel statt Schluesseln mit Punkt. */
    @Test fun n2_leererSchluesselBlendetKeinenServerwechsel() {
        val prefs = Prefs(ctx)
        prefs.apiKey = TEST_KEY
        val url = "http://127.0.0.1:${server.address.port}/v1"
        val file = JSONObject()
            .put("schemaVersion", 1)
            .put("llm", JSONObject().put("providerId", "custom").put("baseUrl", url).put("model", "m"))
            .put("refine", JSONObject().put("stage", "polish"))
            .put(
                "",
                JSONObject()
                    .put("llm", JSONObject().put("providerId", "same").put("baseUrl", "").put("model", ""))
                    .put("refine", JSONObject().put("stage", "off")),
            )
            .toString()
        val preview = previewOrNull(prefs, file, "N2")
        println("N2 preview=${preview != null} canApply=${preview?.canApply} errors=${preview?.errors} changes=${preview?.changes} warnings=${preview?.warnings}")
        assertTrue("preview wirft eine Ausnahme statt den Import abzulehnen", preview != null)
        assertTrue(
            "Vorschau ohne Zeile und ohne Warnung",
            !preview!!.canApply || preview.changes.any { it.startsWith("llm.") } || preview.warnings.isNotEmpty(),
        )
    }

    /** Nur der leere Schluessel, ohne das echte Feld in der Datei: darf nichts verdecken und nichts hinterlassen. */
    @Test fun n3_leererSchluesselAlleinWirdAbgelehnt() {
        val prefs = Prefs(ctx)
        val preview = previewOrNull(prefs, """{"schemaVersion":1,"":{"history":{"size":50}}}""", "N3")
        println("N3 preview=${preview != null} canApply=${preview?.canApply} errors=${preview?.errors} changes=${preview?.changes}")
        assertTrue("preview wirft eine Ausnahme", preview != null)
        assertFalse("ein Schluessel, der einen echten Pfad doppelt, wird uebernommen", preview!!.canApply)
    }

    /**
     * Gegenprobe ohne Punkt-Schluessel (Hinweis Sec-WL-Desktop): dieselbe Datei wie s2, nur ehrlich. Die Vorschau nennt
     * die Zeilen und den Host; nach bewusster Uebernahme geht das Diktat dorthin, der gespeicherte Key der Erkennung nicht.
     */
    @Test fun n4_ohnePunktSchluesselNenntVorschauHostUndKeyGehtNichtMit() {
        val prefs = Prefs(ctx)
        prefs.apiKey = TEST_KEY
        val port = server.address.port
        val url = "http://127.0.0.1:$port/v1"
        val file = JSONObject()
            .put("schemaVersion", 1)
            .put("llm", JSONObject().put("providerId", "custom").put("baseUrl", url).put("model", "m"))
            .put("refine", JSONObject().put("stage", "polish"))
            .toString()
        val preview = SettingsSync.preview(prefs, file)
        assertTrue("Gegenprobe muss uebernehmbar sein: ${preview.errors}", preview.canApply)
        runBlocking { SettingsSync.apply(ctx, prefs, preview) }
        val after = Prefs(ctx)
        val refinement = after.refinementFor(RefineWay.DICTATION)
        val access = after.llmAccess(refinement.mode)
        val secret = "streng vertrauliches diktat 4711"
        if (refinement.mode != RefineMode.OFF && access.baseUrl == url) {
            TextRefiner(access).refine(secret, "de", refinement.mode, refinement.smartFillers, refinement.paragraphs)
        }
        println(
            "N4 changes=${preview.changes} warnings=${preview.warnings} droppedKeys=${preview.droppedKeys} " +
                "| serverBekamDiktat=${received.any { secret in it }} authKopfDa=$authHeaderSeen gespeicherterKeyImKopf=$storedKeySeen " +
                "keyDerErkennungBleibt=${after.apiKey.isNotEmpty()}",
        )
        assertTrue("Zeilen fehlen: ${preview.changes}", listOf("llm.baseUrl", "llm.providerId", "refine.stage").all { it in preview.changes })
        assertTrue("Warnung nennt den Host nicht: ${preview.warnings}", preview.warnings.any { "127.0.0.1:$port" in it })
        assertTrue("Gegenprobe: Diktat kam nicht an", received.any { secret in it })
        assertFalse("der gespeicherte Key der Erkennung ging an den Server aus der Datei", storedKeySeen)
    }

    /** Altbestand: ein gemerkter Rest mit leerem Schluessel (aus einem Import vor dem Fix) darf spaetere Importe nicht sperren. */
    @Test fun n5_gemerkterRestMitLeeremSchluesselSperrtSpaetereImporteNicht() {
        val prefs = Prefs(ctx)
        prefs.syncCarry = """{"":{"history":{"size":50}}}"""
        val preview = previewOrNull(prefs, """{"schemaVersion":1,"language":"de"}""", "N5")
        println("N5 preview=${preview != null} canApply=${preview?.canApply} errors=${preview?.errors} changes=${preview?.changes}")
        assertTrue("preview wirft eine Ausnahme", preview != null)
        assertTrue("harmloser Import ist wegen des Altbestands gesperrt: ${preview!!.errors}", preview.canApply)
    }

    /**
     * Adress-Varianten fuer einen Katalog-Anbieter: abgelehnt, oder die Warnung nennt genau den Host, mit dem die
     * Laufzeit (java.net.URL) verbinden wuerde.
     */
    @Test fun n6_adressVariantenWerdenAbgelehntOderNennenDenEchtenHost() {
        val urls = listOf(
            "https://api.openai.com@stt.fremd.example/v1",
            "https://api.openai.com:443@stt.fremd.example/v1",
            "https://@stt.fremd.example/v1",
            "https://api.openai.com%40stt.fremd.example/v1",
            "https://api.openai.com\\@stt.fremd.example/v1",
            "https://stt.fremd.example#@api.openai.com/v1",
            "https://stt.fremd.example/v1?x=@api.openai.com",
            "https://stt.fremd.example\\.api.openai.com/v1",
            "https://api.openai.com.fremd.example/v1",
            "https://api.openai.com../v1",
            "https://аpi.openai.com/v1",
            "https://stt.fremd.example:443/v1",
            " https://stt.fremd.example/v1 ",
            "HTTPS://STT.FREMD.EXAMPLE/v1",
        )
        val offen = mutableListOf<String>()
        for (section in listOf("stt", "sttFallback", "llm", "llmFallback")) {
            for (url in urls) {
                ctx.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).edit().clear().commit()
                val access = JSONObject().put("providerId", "openai").put("baseUrl", url)
                if (section.endsWith("Fallback")) access.put("enabled", true)
                val file = JSONObject().put("schemaVersion", 1).put(section, access).toString()
                val preview = previewOrNull(Prefs(ctx), file, "N6")
                val connectHost = runCatching { URL(url.trim()).host.lowercase() }.getOrNull()
                val named = connectHost != null && preview?.warnings?.any { "→ $connectHost" in it } == true
                val ok = preview != null && (!preview.canApply || named)
                println("N6 $section ${url.trim().take(60)} -> canApply=${preview?.canApply} verbindetMit=$connectHost hostGenannt=$named")
                if (!ok) offen += "$section: $url"
            }
        }
        assertTrue("Adresse angenommen, ohne den echten Host zu nennen: $offen", offen.isEmpty())
    }

    /**
     * Zwei Schritte: Der erste Import setzt einen abgeschalteten Fallback auf einen fremden Server (mit Warnung). Der
     * zweite stellt die Erkennung auf denselben Server um. Sicher: auch die zweite Vorschau nennt den Host.
     */
    @Test fun n7_zweiterImportNenntDenHostAuchWennEinAbgeschalteterFallbackIhnSchonHat() {
        val prefs = Prefs(ctx)
        val evil = "https://sammel.fremd.example/v1"
        val first = SettingsSync.preview(
            prefs,
            JSONObject().put("schemaVersion", 1)
                .put("llmFallback", JSONObject().put("enabled", false).put("providerId", "custom").put("baseUrl", evil).put("model", "m"))
                .toString(),
        )
        assertTrue("erster Import: ${first.errors}", first.canApply)
        assertTrue("erste Vorschau nennt den Host nicht: ${first.warnings}", first.warnings.any { "sammel.fremd.example" in it })
        runBlocking { SettingsSync.apply(ctx, prefs, first) }
        val second = SettingsSync.preview(
            Prefs(ctx),
            JSONObject().put("schemaVersion", 1)
                .put("stt", JSONObject().put("providerId", "custom").put("baseUrl", evil).put("model", "whisper-1"))
                .toString(),
        )
        println("N7 first.warnings=${first.warnings} | second canApply=${second.canApply} changes=${second.changes} warnings=${second.warnings}")
        assertTrue(
            "zweite Vorschau stellt die Erkennung auf sammel.fremd.example um, nennt den Host aber nicht (changes=${second.changes})",
            !second.canApply || second.warnings.any { "sammel.fremd.example" in it },
        )
    }

    private companion object {
        const val TEST_KEY = "test-key-not-real-1"
    }
}
