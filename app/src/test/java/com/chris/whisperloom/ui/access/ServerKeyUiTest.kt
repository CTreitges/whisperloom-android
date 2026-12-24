package com.chris.whisperloom.ui.access

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.Engine
import com.chris.whisperloom.ModelCache
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.R
import com.chris.whisperloom.RefineMode
import com.chris.whisperloom.ui.nav.NavState
import com.chris.whisperloom.ui.nav.Screen
import com.chris.whisperloom.ui.nav.SystemStatus
import com.chris.whisperloom.ui.settings.LlmAccessScreen
import com.chris.whisperloom.ui.settings.RecognitionScreen
import com.chris.whisperloom.ui.state.AppEnv
import com.chris.whisperloom.ui.state.LocalAppEnv
import com.chris.whisperloom.ui.state.PrefsState
import com.chris.whisperloom.ui.theme.WhisperLoomTheme
import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Kompass 01a2a7c1 in allen vier Zugaengen: Aendert der Nutzer nur die Adresse, geht der alte Key erst nach dem Tipp auf
 * „Key auch fuer … nutzen“ dorthin, und die Modell-Liste laedt erst nach dem Verlassen des Felds. Nur Attrappen-Keys.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2400dp-xxhdpi")
class ServerKeyUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private lateinit var prefs: Prefs
    private lateinit var server: HttpServer

    /** Authorization je Anfrage, "" = ohne. */
    private val requests = CopyOnWriteArrayList<String>()
    private val local get() = "http://127.0.0.1:${server.address.port}/v1"

    @Before fun setUp() {
        ctx.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences(ModelCache.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        prefs = Prefs(ctx)
        prefs.engine = Engine.ONLINE
        prefs.refineMode = RefineMode.POLISH
        prefs.sttProviderId = "custom"
        prefs.apiBaseUrl = ALT
        prefs.apiKey = "attrappe-stt"
        prefs.apiModel = "whisper-1"
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            requests += ex.requestHeaders.getFirst("Authorization").orEmpty()
            val out = """{"data":[{"id":"whisper-1"}]}""".toByteArray()
            ex.sendResponseHeaders(200, out.size.toLong())
            ex.responseBody.use { it.write(out) }
        }
        server.start()
    }

    @After fun tearDown() = server.stop(0)

    private fun show(content: @Composable (NavState) -> Unit) {
        val status = SystemStatus()
        val env = AppEnv(PrefsState(prefs), status) { status }
        val nav = NavState(listOf(Screen.Home, Screen.SettingsHub))
        compose.setContent {
            WhisperLoomTheme { CompositionLocalProvider(LocalAppEnv provides env) { content(nav) } }
        }
        compose.waitForIdle()
    }

    private fun field(label: Int) = compose.onNode(hasSetTextAction() and hasText(ctx.getString(label)))
    private fun type(label: Int, value: String) {
        field(label).performScrollTo().performTextReplacement(value)
        compose.waitForIdle()
    }

    private fun held(server: String) = compose.onNodeWithText(ctx.getString(R.string.key_server_held, server))
    private fun use(server: String) = compose.onNodeWithText(ctx.getString(R.string.key_server_use, server))
    private fun afterPause() {
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        Thread.sleep(200)
    }

    @Test fun erkennungFragtVorDemNeuenServer() {
        show { RecognitionScreen(it) }
        type(R.string.rec_base_url, NEU)
        assertEquals(NEU, Prefs(ctx).apiBaseUrl)
        assertEquals("", Prefs(ctx).apiKey)
        assertEquals("auch nicht ueber „wie Erkennung“", "", Prefs(ctx).llmAccess().apiKey)
        held("https://alt.example").assertExists()

        use("https://neu.example").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals("attrappe-stt", Prefs(ctx).apiKey)
        held("https://alt.example").assertDoesNotExist()
    }

    @Test fun erkennungZurueckZurAltenAdresseOhneFrage() {
        show { RecognitionScreen(it) }
        type(R.string.rec_base_url, "https://alt.exampl")
        assertEquals("", Prefs(ctx).apiKey)
        type(R.string.rec_base_url, ALT)
        assertEquals("attrappe-stt", Prefs(ctx).apiKey)
    }

    @Test fun ungueltigeAdresseLaesstSichNichtBestaetigen() {
        show { RecognitionScreen(it) }
        type(R.string.rec_base_url, "https://api.example@fremd.example/v1")
        assertEquals("", Prefs(ctx).apiKey)
        held("https://alt.example").assertExists()
        use("https://fremd.example").assertDoesNotExist()
    }

    @Test fun ersatzDerErkennungFragtUndFolgtDerAdresseNicht() {
        prefs.sttFallbackEnabled = true
        prefs.sttFallbackProviderId = "custom"
        prefs.sttFallbackKey = "attrappe-ersatz"
        prefs.sttFallbackModel = "whisper-1"
        show { RecognitionScreen(it) }
        // Ohne eigene Adresse galt die der Erkennung: Aendert sie sich, bleibt der Ersatz mit seinem Key beim alten Server.
        type(R.string.rec_base_url, NEU)
        Prefs(ctx).sttFallbackAccess()!!.let {
            assertEquals("attrappe-ersatz", it.apiKey)
            assertEquals(ALT, it.baseUrl)
        }
        compose.onNodeWithText(ctx.getString(R.string.key_server_followers)).assertExists() // die Seite sagt es
        type(R.string.fallback_url, "https://dritter.example/v1")
        assertEquals("", Prefs(ctx).sttFallbackKey)
        use("https://dritter.example").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals("attrappe-ersatz", Prefs(ctx).sttFallbackKey)
    }

    /** Key des Ersatzes vor jeder Adresse eingetragen, dann gilt die der Erkennung: Eine eigene Adresse fragt trotzdem. */
    @Test fun ersatzBindetDenKeyAnDieGeerbteAdresse() {
        prefs.apiBaseUrl = ""
        prefs.apiKey = ""
        prefs.sttFallbackEnabled = true
        prefs.sttFallbackProviderId = "custom"
        prefs.sttFallbackKey = "attrappe-ersatz"
        prefs.sttFallbackModel = "whisper-1"
        show { RecognitionScreen(it) }
        type(R.string.rec_base_url, ALT)
        type(R.string.fallback_url, NEU)
        assertEquals("", Prefs(ctx).sttFallbackKey)
        held("https://alt.example").assertExists()
    }

    /** Die getippte Adresse gleicht kurz der des OpenAI-Zugangs: Der erbt sie nicht, sein Key darf nicht an den alten Server. */
    @Test fun zugangMitZufaelligGleicherAdresseBleibtUnberuehrt() {
        prefs.sttFallbackEnabled = true
        prefs.sttFallbackProviderId = "openai"
        prefs.sttFallbackKey = "attrappe-openai"
        prefs.llmProviderId = "openai"
        prefs.llmKey = "attrappe-openai-ki"
        show { RecognitionScreen(it) }
        type(R.string.rec_base_url, "https://api.openai.com/v1")
        type(R.string.rec_base_url, "https://api.openai.com/v1/")
        assertEquals("https://api.openai.com/v1", Prefs(ctx).sttFallbackAccess()!!.baseUrl)
        assertEquals("https://api.openai.com/v1", Prefs(ctx).llmAccess().baseUrl)
    }

    private fun ownLlm() {
        prefs.llmProviderId = "custom"
        prefs.llmUrl = "https://ki-alt.example/v1"
        prefs.llmKey = "attrappe-llm"
        prefs.llmModel = "qwen3:8b"
    }

    @Test fun kiZugangFragtVorDemNeuenServer() {
        ownLlm()
        show { LlmAccessScreen(it) }
        type(R.string.rec_base_url, "https://ki-neu.example/v1")
        assertEquals("", Prefs(ctx).llmKey)
        held("https://ki-alt.example").assertExists()
        use("https://ki-neu.example").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals("attrappe-llm", Prefs(ctx).llmKey)
    }

    /** Leeres Adressfeld, die Adresse kommt von der Erkennung: Die Eingabe bleibt stehen, der Key wartet. */
    @Test fun kiZugangMitGeerbterAdresseNimmtDieEingabeAn() {
        ownLlm()
        prefs.llmUrl = ""
        show { LlmAccessScreen(it) }
        type(R.string.rec_base_url, "https://ki-neu.example/v1")
        assertEquals("https://ki-neu.example/v1", Prefs(ctx).llmUrl)
        assertEquals("", Prefs(ctx).llmKey)
        held("https://alt.example").assertExists()
    }

    /** Der wartende Key uebersteht einen Anbieterwechsel hin und zurueck. */
    @Test fun wartenderKeyUeberstehtDenAnbieterwechsel() {
        show { RecognitionScreen(it) }
        type(R.string.rec_base_url, NEU)
        provider(R.string.provider_groq)
        assertEquals("", Prefs(ctx).apiKey)
        provider(R.string.provider_custom)
        held("https://alt.example").assertExists()
        assertEquals("", Prefs(ctx).apiKey)
        type(R.string.rec_base_url, ALT)
        assertEquals("attrappe-stt", Prefs(ctx).apiKey)
    }

    private fun provider(name: Int) {
        compose.onNodeWithTag("dropdown:" + ctx.getString(R.string.rec_provider)).performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText(ctx.getString(name)).performClick()
        compose.waitForIdle()
    }

    /** Auch ein Anbieterwechsel der Erkennung nimmt dem Ersatz die Adresse nicht weg, zu der sein Key gehoert. */
    @Test fun ersatzOhneAdresseBleibtBeimAnbieterwechselBeiSeinemServer() {
        prefs.sttFallbackEnabled = true
        prefs.sttFallbackProviderId = "custom"
        prefs.sttFallbackKey = "attrappe-ersatz"
        prefs.sttFallbackModel = "whisper-1"
        show { RecognitionScreen(it) }
        provider(R.string.provider_groq)
        assertEquals("groq", Prefs(ctx).sttProviderId)
        assertEquals(ALT, Prefs(ctx).sttFallbackAccess()!!.baseUrl)
    }

    /** „Eigenen Zugang verwenden“ aus: Der Ersatz folgte sonst mit seinem Key der Adresse der Erkennung. */
    @Test fun ersatzDerTextverbesserungFolgtNichtDerErkennung() {
        ownLlm()
        prefs.llmFallbackEnabled = true
        prefs.llmFallbackProviderId = "custom"
        prefs.llmFallbackKey = "attrappe-ersatz"
        prefs.llmFallbackModel = "qwen3:8b"
        show { LlmAccessScreen(it) }
        compose.onNodeWithText(ctx.getString(R.string.text_own_access)).performClick()
        compose.waitForIdle()
        assertEquals("same", Prefs(ctx).llmProviderId)
        assertEquals("https://ki-alt.example/v1", Prefs(ctx).llmFallbackAccess()!!.baseUrl)
    }

    @Test fun ersatzDerTextverbesserungFragtVorDemNeuenServer() {
        ownLlm()
        prefs.llmFallbackEnabled = true
        prefs.llmFallbackProviderId = "custom"
        prefs.llmFallbackUrl = "https://ersatz-alt.example/v1"
        prefs.llmFallbackKey = "attrappe-ersatz"
        prefs.llmFallbackModel = "qwen3:8b"
        show { LlmAccessScreen(it) }
        type(R.string.fallback_url, "https://ersatz-neu.example/v1")
        assertEquals("", Prefs(ctx).llmFallbackKey)
        use("https://ersatz-neu.example").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals("attrappe-ersatz", Prefs(ctx).llmFallbackKey)
    }

    @Test fun modellListeLaedtErstNachDemVerlassenUndOhneDenAltenKey() {
        prefs.serverModelsEnabled = true
        prefs.apiBaseUrl = "http://127.0.0.1:1/v1" // dort antwortet niemand
        show { RecognitionScreen(it) }
        afterPause()
        type(R.string.rec_base_url, local)
        afterPause()
        assertEquals("beim Tippen", emptyList<String>(), requests.toList())

        field(R.string.rec_base_url).performImeAction() // „Fertig“ verlaesst das Feld
        compose.waitForIdle()
        afterPause()
        compose.waitUntil(5_000) { requests.isNotEmpty() }
        assertEquals("ohne den alten Key", listOf(""), requests.toList())
    }

    @Test fun keyVorDerAdresseBleibtUndBindetSichBeimVerlassen() {
        prefs.apiBaseUrl = ""
        prefs.apiKey = "attrappe-neu"
        show { RecognitionScreen(it) }
        field(R.string.rec_base_url).performScrollTo().performTextInput("https://")
        field(R.string.rec_base_url).performTextInput("erster.example/v1")
        compose.waitForIdle()
        assertEquals("attrappe-neu", Prefs(ctx).apiKey)
        field(R.string.rec_base_url).performImeAction()
        compose.waitForIdle()
        type(R.string.rec_base_url, NEU)
        assertEquals("", Prefs(ctx).apiKey)
        held("https://erster.example").assertExists()
    }

    /** Ein Tipp auf „Zugang pruefen“ laesst dem Adressfeld den Fokus: Der neue Key bindet sich trotzdem an diese Adresse. */
    @Test fun zugangPruefenBindetDenNeuenKey() {
        prefs.apiBaseUrl = ""
        prefs.apiKey = "attrappe-neu"
        show { RecognitionScreen(it) }
        type(R.string.rec_base_url, local)
        compose.onNodeWithText(ctx.getString(R.string.rec_test)).performScrollTo().performClick()
        compose.waitForIdle()
        type(R.string.rec_base_url, NEU)
        assertEquals("", Prefs(ctx).apiKey)
    }

    /** Kompass 01a2a189: Der Key der Erkennung (ueber einen Proxy) geht nicht an OpenAI selbst, und die Seite sagt, warum. */
    @Test fun fehlenderKeyBeimFestenAnbieterWirdErklaert() {
        prefs.sttProviderId = "openai"
        prefs.apiBaseUrl = "https://proxy.example/v1"
        prefs.llmProviderId = "openai"
        prefs.llmUrl = "https://api.openai.com/v1"
        show { LlmAccessScreen(it) }
        assertEquals("", Prefs(ctx).llmAccess().apiKey)
        compose.onNodeWithText(ctx.getString(R.string.key_server_own, "https://proxy.example")).assertExists()
    }

    private companion object {
        const val ALT = "https://alt.example/v1"
        const val NEU = "https://neu.example/v1"
    }
}
