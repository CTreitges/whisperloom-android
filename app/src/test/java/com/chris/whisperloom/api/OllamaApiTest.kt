package com.chris.whisperloom.api

import com.sun.net.httpserver.HttpServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress

/**
 * Native Ollama-API: Adress-Normalisierung, Payload, Parser und die Modell-Liste so, wie die App
 * sie holt ([ModelLists.load] ueber /api/tags), gegen einen lokalen JDK-HttpServer.
 * Robolectric wegen org.json.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OllamaApiTest {

    private lateinit var server: HttpServer
    private var tagsAuth: String? = "unset"
    private var tagsStatus = 200
    private var tagsResponse = """{"models":[{"name":"qwen3:8b","model":"qwen3:8b"},{"name":"Gemma4:31b"},{"model":"llama3.2"},{"name":"qwen3:8b"}]}"""

    @Before fun startServer() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/tags") { ex ->
            tagsAuth = ex.requestHeaders.getFirst("Authorization")
            val out = tagsResponse.toByteArray()
            ex.sendResponseHeaders(tagsStatus, out.size.toLong())
            ex.responseBody.use { it.write(out) }
        }
        server.start()
    }

    @After fun stopServer() {
        server.stop(0)
    }

    private fun access(provider: String, url: String, key: String = ""): ApiAccess =
        AccessResolver.resolveLlm(AccessResolver.resolveStt("groq", "", "gsk", "", 0), provider, url, key, "")

    @Test fun wurzelOhneApiUndV1() {
        assertEquals("http://h:11434", OllamaApi.root("http://h:11434"))
        assertEquals("http://h:11434", OllamaApi.root(" http://h:11434/ "))
        assertEquals("http://h:11434", OllamaApi.root("http://h:11434/v1"))
        assertEquals("http://h:11434", OllamaApi.root("http://h:11434/api/"))
        assertEquals("http://h:11434", OllamaApi.root("http://h:11434/v1/api"))
        assertEquals("https://ollama.com/api/chat", OllamaApi.chatUrl("https://ollama.com"))
        assertEquals("https://ollama.com/api/tags", OllamaApi.tagsUrl("https://ollama.com/api"))
    }

    @Test fun payloadOhneThinkUndOhneStreaming() {
        val json = JSONObject(OllamaApi.chatPayload("gemma4:31b", "SYSTEM", "hallo welt"))
        assertEquals("gemma4:31b", json.getString("model"))
        assertFalse(json.getBoolean("stream"))
        // think:false wuerde bei glm das Nachdenken in den Text schreiben (live gemessen) — also weglassen.
        assertFalse(json.has("think"))
        assertEquals(0, json.getJSONObject("options").getInt("temperature"))
        val messages = json.getJSONArray("messages")
        assertEquals("system", messages.getJSONObject(0).getString("role"))
        assertEquals("SYSTEM", messages.getJSONObject(0).getString("content"))
        assertEquals("user", messages.getJSONObject(1).getString("role"))
        assertEquals("hallo welt", messages.getJSONObject(1).getString("content"))
    }

    /**
     * Ohne num_ctx nimmt Ollama seinen Default (4096 Token bei < 24 GiB VRAM) und schneidet zu lange
     * Eingaben vorne still ab — dann fehlt ausgerechnet die Anweisung (Kompass 01a18c4e).
     */
    @Test fun payloadSetztFesteKontextgroesse() {
        for (model in listOf("gemma3:4b", "gpt-oss:20b", "qwen3:8b")) {
            val options = JSONObject(OllamaApi.chatPayload(model, "S", "U")).getJSONObject("options")
            assertEquals(model, 8192, options.optInt("num_ctx"))
            assertEquals(model, 0, options.getInt("temperature"))
        }
        // 500-Wort-Prompt + 1.000-Wort-Diktat + gleich lange Antwort (~7 Zeichen je Wort, 3,5 je Token)
        // = 5.000 Token: passt nicht in Ollamas 4096, aber in 8192.
        val tokens = (500 * 7 + 2 * 1_000 * 7) / 3.5
        assertTrue(tokens > 4096 && tokens <= 8192)
    }

    @Test fun gptOssBekommtThinkLow() {
        assertEquals("low", JSONObject(OllamaApi.chatPayload("gpt-oss:20b", "S", "U")).getString("think"))
        assertEquals("low", JSONObject(OllamaApi.chatPayload("GPT-OSS:120b", "S", "U")).getString("think"))
    }

    @Test fun antwortParser() {
        assertEquals(
            "Hallo Welt.",
            OllamaApi.parseChat("""{"message":{"role":"assistant","content":"Hallo Welt.","thinking":"lang"},"done":true}"""),
        )
        assertNull(OllamaApi.parseChat("""{"message":{"role":"assistant","content":"  "}}"""))
        assertNull(OllamaApi.parseChat("""{"done":true}"""))
    }

    @Test fun tagsParserSortiertUndEntferntDuplikate() {
        assertEquals(listOf("Gemma4:31b", "llama3.2", "qwen3:8b"), OllamaApi.parseTags(tagsResponse))
        assertEquals(emptyList<String>(), OllamaApi.parseTags("""{"models":[]}"""))
        assertEquals(emptyList<String>(), OllamaApi.parseTags("""{}"""))
    }

    /** Modell-Liste wie in der App: [ModelLists.load] mit /api/tags (Textverbesserung). */
    private fun listModels(access: ApiAccess): List<String> = ModelLists.load(access, ModelKind.LLM).map { it.id }

    @Test fun modellListeVomLokalenServerOhneKey() {
        // /v1 am Ende wird abgeschnitten; sortiert, ohne Duplikate, "model" als Ersatz fuer "name".
        val names = listModels(access("ollama", "http://127.0.0.1:${server.address.port}/v1"))
        assertEquals(listOf("Gemma4:31b", "llama3.2", "qwen3:8b"), names)
        assertNull(tagsAuth)
    }

    @Test fun modellListeDerCloudMitKey() {
        listModels(access("ollama-cloud", "http://127.0.0.1:${server.address.port}", "ok-key"))
        assertEquals("Bearer ok-key", tagsAuth)
    }

    @Test fun ohneAdresseKeineAnfrage() {
        try {
            listModels(access("ollama", ""))
            fail("ApiNotConfiguredException erwartet")
        } catch (e: ApiNotConfiguredException) {
            // erwartet
        }
        assertEquals("unset", tagsAuth)
    }

    @Test fun fehlerDerOllamaFormWirdLesbar() {
        tagsStatus = 401
        tagsResponse = """{"error":"Unauthorized"}"""
        try {
            listModels(access("ollama-cloud", "http://127.0.0.1:${server.address.port}", "falsch"))
            fail("401 erwartet")
        } catch (e: ApiHttpException) {
            assertEquals(401, e.code)
            assertEquals("Unauthorized", e.detail)
            assertTrue(e.message!!.contains("API-Key"))
        }
    }
}
