package com.chris.whisperloom.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.Prefs
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Kompass 01a25c56-84c1 (Nachpruefung Import, Runde 2): Bei gleichem Host sagte die Warnung „host → host“ und damit
 * nichts. Jetzt nennt sie bei anderem Schema Schema und Port, und ein Zugang, der nur eingeschaltet wird, heisst
 * „wird eingeschaltet“. Ueber den echten Weg [SettingsSync.preview].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ImportWarnungGleicherHostTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Before fun clear() {
        ctx.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun targetLines(prefs: Prefs, file: JSONObject): List<String> {
        val preview = SettingsSync.preview(prefs, file.put("schemaVersion", 1).toString())
        assertTrue("Import abgelehnt: ${preview.errors}", preview.canApply)
        return preview.warnings.filter { "Diktate und ein dort eingegebener Key" in it }
    }

    @Test fun gleicherHostAnderesSchemaNenntSchemaUndPort() {
        val prefs = Prefs(ctx).apply {
            sttProviderId = "custom"
            apiBaseUrl = "https://192.168.1.5:8000/v1"
            apiModel = "whisper-1"
        }
        val file = JSONObject().put(
            "stt",
            JSONObject().put("providerId", "custom").put("baseUrl", "http://192.168.1.5:8000/v1").put("model", "whisper-1"),
        )
        val line = targetLines(prefs, file).single()
        assertTrue(line, "https://192.168.1.5:8000 → http://192.168.1.5:8000" in line)
        assertFalse(line, "192.168.1.5:8000 → 192.168.1.5:8000" in line)
    }

    @Test fun schemawechselMitAnderemPortNenntDasSchema() {
        listOf(
            Triple("https://server.lan/v1", "http://server.lan:80/v1", "https://server.lan:443 → http://server.lan:80."),
            Triple("https://192.168.1.5:8443/v1", "http://192.168.1.5:8000/v1", "https://192.168.1.5:8443 → http://192.168.1.5:8000."),
        ).forEach { (old, new, expected) ->
            clear()
            val prefs = Prefs(ctx).apply {
                sttProviderId = "custom"
                apiBaseUrl = old
                apiModel = "whisper-1"
            }
            val line = targetLines(prefs, JSONObject().put("stt", JSONObject().put("baseUrl", new))).single()
            assertTrue(line, expected in line)
        }
    }

    /** Der vertraute Server steht bei der Erkennung, die Datei schickt einen ANDEREN Zugang per http dorthin. */
    @Test fun httpWirdAuchGenanntWennEinAndererZugangDenServerKennt() {
        val prefs = Prefs(ctx).apply {
            sttProviderId = "custom"
            apiBaseUrl = "https://server.lan/v1"
            apiModel = "whisper-1"
            llmProviderId = "openai"
        }
        val file = JSONObject().put(
            "llm",
            JSONObject().put("providerId", "custom").put("baseUrl", "http://server.lan:80/v1").put("model", "m"),
        )
        val line = targetLines(prefs, file).single()
        assertTrue(line, "→ server.lan:80." in line)
        assertTrue(line, "unverschlüsselt (http)" in line)
    }

    @Test fun eingeschalteterFallbackMitAltemZielHeisstWirdEingeschaltet() {
        val prefs = Prefs(ctx).apply {
            sttProviderId = "openai"
            llmProviderId = "openai"
            sttFallbackEnabled = false
            sttFallbackProviderId = "custom"
            sttFallbackUrl = "https://fallback.example/v1"
            sttFallbackModel = "whisper-1"
        }
        val file = JSONObject().put(
            "sttFallback",
            JSONObject().put("enabled", true).put("providerId", "custom")
                .put("baseUrl", "https://fallback.example/v1").put("model", "whisper-1"),
        )
        val line = targetLines(prefs, file).single()
        assertTrue(line, "wird eingeschaltet" in line)
        assertTrue(line, "fallback.example" in line)
        assertFalse(line, "fallback.example → fallback.example" in line)
    }

    private fun offFallback(): Prefs = Prefs(ctx).apply {
        sttProviderId = "openai"
        llmProviderId = "openai"
        sttFallbackEnabled = false
        sttFallbackProviderId = "custom"
        sttFallbackUrl = "https://fallback.example/v1"
        sttFallbackModel = "whisper-1"
    }

    private fun fallbackJson(enabled: Boolean) = JSONObject().put("enabled", enabled).put("providerId", "custom")
        .put("baseUrl", "https://fallback.example/v1").put("model", "whisper-1")

    @Test fun abgeschaltetBleibenderFallbackGibtKeineZeile() {
        assertTrue(targetLines(offFallback(), JSONObject().put("sttFallback", fallbackJson(false))).isEmpty())
    }

    @Test fun eingeschaltetUndNeuesZielZumSelbenServerStehenInEinerZeile() {
        val file = JSONObject()
            .put("stt", JSONObject().put("providerId", "custom").put("baseUrl", "https://fallback.example/v1").put("model", "w"))
            .put("sttFallback", fallbackJson(true))
        val line = targetLines(offFallback(), file).single { "fallback.example" in it }
        assertTrue(line, line.startsWith("Neues Ziel für Erkennung"))
        assertTrue(line, "Fallback der Erkennung" in line)
        assertTrue(line, "aus, api.openai.com → fallback.example." in line || "api.openai.com, aus → fallback.example." in line)
    }

    @Test fun andererHostBleibtBeiAltNachNeu() {
        val prefs = Prefs(ctx).apply {
            sttProviderId = "openai"
            llmProviderId = "openai"
        }
        val file = JSONObject().put(
            "stt",
            JSONObject().put("providerId", "openai").put("baseUrl", "https://stt.fremd.example/v1"),
        )
        val line = targetLines(prefs, file).single()
        assertTrue(line, ": api.openai.com → stt.fremd.example." in line)
        assertFalse(line, "wird eingeschaltet" in line)
    }
}
