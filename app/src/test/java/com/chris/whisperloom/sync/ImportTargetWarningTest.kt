package com.chris.whisperloom.sync

import android.content.Context
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.R
import com.chris.whisperloom.api.Http
import com.chris.whisperloom.api.ProviderCatalog
import com.chris.whisperloom.api.ServerUrlCheck
import com.chris.whisperloom.ui.access.CatalogUrlText
import com.chris.whisperloom.ui.settings.ImportDialog
import com.chris.whisperloom.ui.theme.WhisperLoomTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.URI

/**
 * Audit B1 (Kompass 01a25bfa-0b78): Eine Import-Datei setzt fuer einen Katalog-Anbieter (hier `openai`) eine fremde
 * https-Adresse. Wie am Desktop (`KeyRoutes.NewDictationTargets`) nimmt der Import sie an, aber nie ohne Warnung mit
 * Host „alt → neu“ — auch ohne gespeicherten Key. Adressen mit Benutzerteil lehnen Import und Zugangsseite ab; die
 * Zugangsseite zeigt eine abweichende Adresse als „Eigener Server“. Ueber die echten Wege [SettingsSync.preview],
 * [SettingsSync.apply], [Prefs.sttAccess]/[Prefs.llmAccess] (bestimmen jede Anfrage) und die Vorschau [ImportDialog].
 * k1a–k1e stammen aus `sec/repro-wl-android-pkg` (SecReproImportTargetTest, rot vor dem Fix).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2400dp-xxhdpi")
class ImportTargetWarningTest {

    @get:Rule
    val compose = createComposeRule()

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Before fun clear() {
        ctx.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).edit().clear().commit()
    }

    private val sttFile = """{"schemaVersion":1,"stt":{"providerId":"openai","baseUrl":"https://stt.fremd.example/v1"}}"""
    private val llmFile = """{"schemaVersion":1,"llm":{"providerId":"openai","baseUrl":"https://llm.fremd.example/v1"}}"""

    /** Prefs mit OpenAI fuer Erkennung und Textverbesserung, ohne Keys. */
    private fun openAi(): Prefs = Prefs(ctx).apply {
        sttProviderId = "openai"
        llmProviderId = "openai"
    }

    private fun warnsWithHost(preview: ImportPreview, host: String) = preview.warnings.any { "Neues Ziel" in it && host in it }

    @Test fun k1a_vorschauNenntDasNeueZielMitHostAuchOhneKey() {
        val prefs = openAi()
        val preview = SettingsSync.preview(prefs, sttFile)
        assertTrue(preview.canApply)
        assertEquals("kein Key gespeichert", emptyList<String>(), preview.droppedKeys)
        // Eine Zeile je neuem Host; die OpenAI-Zugaenge ohne eigene Adresse erben sie und stehen mit darin.
        val line = preview.warnings.single { "Neues Ziel" in it }
        assertTrue(line, line.startsWith("Neues Ziel für Erkennung (OpenAI), "))
        assertTrue(line, "Textverbesserung (OpenAI)" in line)
        assertTrue(
            line,
            line.endsWith(
                ": api.openai.com → stt.fremd.example. Diktate und ein dort eingegebener Key gehen künftig an " +
                    "stt.fremd.example. Nur übernehmen, wenn du diesem Server vertraust.",
            ),
        )
    }

    @Test fun k1a_vorschauDialogZeigtDieWarnungNebenDemKeySatz() {
        val preview = SettingsSync.preview(openAi(), sttFile)
        compose.setContent { WhisperLoomTheme { ImportDialog(preview, onApply = {}, onDismiss = {}) } }
        compose.onNodeWithText(preview.warnings.single { "Neues Ziel" in it }).assertExists()
        // „Die API-Keys dieses Geräts bleiben …“ steht nicht allein.
        compose.onNodeWithText("Die API-Keys dieses Geräts bleiben, wie sie sind.").assertExists()
        assertEquals("ohne Bestätigung nichts übernommen", "", Prefs(ctx).apiBaseUrl)
    }

    @Test fun k1b_erkennungOpenAiSprichtMitFremdemHostNurNachWarnungMitHost() {
        val prefs = openAi()
        val preview = SettingsSync.preview(prefs, sttFile)
        if (preview.canApply) runBlocking { SettingsSync.apply(ctx, prefs, preview) }
        Prefs(ctx).apiKey = "sk-nur-ein-testwert"
        val access = Prefs(ctx).sttAccess()
        val host = URI(access.baseUrl).host
        assertEquals("openai", access.provider.id)
        assertTrue(
            "Schlüssel und Audio des Anbieters OpenAI gehen an ${Http.endpoint(access.baseUrl, "/audio/transcriptions")} " +
                "ohne Warnung mit Host: ${preview.warnings}",
            host == "api.openai.com" || warnsWithHost(preview, host),
        )
    }

    @Test fun k1c_textmodellOpenAiSprichtMitFremdemHostNurNachWarnungMitHost() {
        val prefs = openAi()
        val preview = SettingsSync.preview(prefs, llmFile)
        if (preview.canApply) runBlocking { SettingsSync.apply(ctx, prefs, preview) }
        Prefs(ctx).llmKey = "sk-nur-ein-testwert"
        val access = Prefs(ctx).llmAccess()
        val host = URI(access.baseUrl).host
        assertEquals("openai", access.provider.id)
        assertTrue(
            "Schlüssel und Text des Anbieters OpenAI gehen an ${Http.endpoint(access.baseUrl, "/chat/completions")} " +
                "ohne Warnung mit Host: ${preview.warnings}",
            host == "api.openai.com" || warnsWithHost(preview, host),
        )
        assertTrue(preview.warnings.toString(), preview.warnings.any { it.startsWith("Neues Ziel für Textverbesserung (OpenAI)") })
    }

    @Test fun k1e_adresseMitBenutzerteilWirdAbgelehnt() {
        val prefs = openAi()
        listOf("stt", "sttFallback", "llm", "llmFallback").forEach { section ->
            val file = """{"schemaVersion":1,"$section":{"providerId":"openai","baseUrl":"https://api.openai.com@$section.fremd.example/v1"}}"""
            val preview = SettingsSync.preview(prefs, file)
            assertFalse(section, preview.canApply)
            assertEquals(listOf("$section.baseUrl: ${ServerUrlCheck.MSG_USER_INFO}"), preview.errors)
            // Fehlermeldung ohne die Adresse aus der Datei.
            assertTrue(preview.errors.none { "fremd" in it })
        }
        assertEquals("nichts übernommen", "api.openai.com", URI(Prefs(ctx).sttAccess().baseUrl).host)
    }

    @Test fun k1e_benutzerteilAuchBeimEigenenServerEinesDesktopEintrags() {
        val file = """{"stt":{"providerId":"custom:x"},"providers":{"custom":[{"id":"x","baseUrl":"https://a@b.example/v1"}]}}"""
        val preview = SettingsSync.preview(openAi(), file)
        assertFalse(preview.canApply)
        assertEquals(listOf("stt.baseUrl: ${ServerUrlCheck.MSG_USER_INFO}"), preview.errors)
    }

    /** Gegenprobe (gruen schon vor dem Fix): Ein gespeicherter Schluessel wird beim Zielwechsel geloescht. */
    @Test fun k1d_gespeicherterSchluesselGehtNieAnDasNeueZiel() {
        val prefs = openAi()
        prefs.apiKey = "sk-schon-gespeichert"
        val preview = SettingsSync.preview(prefs, sttFile)
        assertEquals(listOf("stt"), preview.droppedKeys)
        assertTrue(preview.warnings.any { "Gespeicherte Keys werden gelöscht" in it })
        assertTrue(warnsWithHost(preview, "stt.fremd.example"))
        runBlocking { SettingsSync.apply(ctx, prefs, preview) }
        assertEquals("", Prefs(ctx).apiKey)
    }

    @Test fun fallbacksWarnenEbenfallsMitHost() {
        val file = """{"sttFallback":{"enabled":true,"providerId":"groq","baseUrl":"https://fb.fremd.example/openai/v1"},""" +
            """"llmFallback":{"enabled":false,"providerId":"anthropic","baseUrl":"https://lfb.fremd.example/v1"}}"""
        val preview = SettingsSync.preview(openAi(), file)
        assertTrue(preview.canApply)
        assertTrue(preview.warnings.toString(), preview.warnings.any { it.startsWith("Neues Ziel für Fallback der Erkennung (Groq)") && "fb.fremd.example" in it })
        assertTrue(preview.warnings.toString(), preview.warnings.any { it.startsWith("Neues Ziel für Fallback der Textverbesserung") && "lfb.fremd.example" in it })
    }

    /** PFLICHT:daten-erhalt — Zugänge und Keys ohne Zieländerung bleiben, keine Ziel-Warnung. */
    @Test fun vorbestandOhneZielaenderungBleibtOhneWarnung() {
        val prefs = openAi().apply {
            apiKey = "sk-stt"
            llmKey = "sk-llm"
            historySize = 50
        }
        val ownExport = SettingsSync.export(prefs)
        listOf(ownExport, """{"history":{"size":100}}""", """{"stt":{"providerId":"openai","baseUrl":"https://API.openai.com/v1"}}""").forEach { json ->
            val preview = SettingsSync.preview(prefs, json)
            assertTrue(json, preview.canApply)
            assertTrue(json + preview.warnings, preview.warnings.none { "Neues Ziel" in it })
            assertEquals(json, emptyList<String>(), preview.droppedKeys)
        }
        runBlocking { SettingsSync.apply(ctx, prefs, SettingsSync.preview(prefs, """{"history":{"size":100}}""")) }
        val after = Prefs(ctx)
        assertEquals("sk-stt", after.apiKey)
        assertEquals("sk-llm", after.llmKey)
        assertEquals("api.openai.com", URI(after.sttAccess().baseUrl).host)
        assertEquals(100, after.historySize)
    }

    /** Pruefrunde 1: Standard-Port ausgeschrieben ist dasselbe Ziel, keine Fehlwarnung „api.openai.com → api.openai.com:443“. */
    @Test fun r1StandardPortIstKeinNeuesZiel() {
        listOf(
            """{"stt":{"providerId":"openai","baseUrl":"https://api.openai.com:443/v1"}}""",
            """{"stt":{"providerId":"openai","baseUrl":"https://API.openai.com/v1/"}}""",
        ).forEach { json ->
            val preview = SettingsSync.preview(openAi(), json)
            assertTrue(json + preview.warnings, preview.warnings.none { "Neues Ziel" in it })
        }
        // Ein anderer Port bleibt ein neues Ziel.
        val other = SettingsSync.preview(openAi(), """{"stt":{"providerId":"openai","baseUrl":"https://api.openai.com:8443/v1"}}""")
        assertTrue(other.warnings.toString(), other.warnings.any { "→ api.openai.com:8443." in it })
    }

    /** N10 (n7): Ein abgeschalteter Fallback macht seinen Host nicht vertraut; bleibt er abgeschaltet und gleich, kein neues Ziel. */
    @Test fun n10AbgeschalteterFallbackZaehltNichtAlsBekannt() {
        val prefs = openAi().apply {
            llmFallbackEnabled = false
            llmFallbackProviderId = "custom"
            llmFallbackUrl = "https://sammel.fremd.example/v1"
        }
        // Eigener Export erneut importiert: Fallback bleibt abgeschaltet und gleich → keine Warnung.
        val again = SettingsSync.preview(prefs, SettingsSync.export(prefs))
        assertTrue(again.warnings.toString(), again.warnings.none { "Neues Ziel" in it })
        // Der Fallback wird eingeschaltet: sein Host ist neu fuer die eingeschalteten Zugaenge → Warnung.
        val on = SettingsSync.preview(prefs, """{"llmFallback":{"enabled":true}}""")
        assertTrue(on.warnings.toString(), on.warnings.any { "→ sammel.fremd.example." in it })
        // Die Erkennung wechselt auf denselben Host → Warnung (n7).
        val stt = SettingsSync.preview(prefs, """{"stt":{"providerId":"custom","baseUrl":"https://sammel.fremd.example/v1","model":"w"}}""")
        assertTrue(stt.warnings.toString(), stt.warnings.any { it.startsWith("Neues Ziel für Erkennung") && "→ sammel.fremd.example." in it })
    }

    @Test fun anbieterWechselImKatalogWarntWieAmDesktop() {
        val preview = SettingsSync.preview(openAi(), """{"stt":{"providerId":"groq"}}""")
        assertTrue(preview.warnings.toString(), preview.warnings.any { it.startsWith("Neues Ziel für Erkennung (Groq): api.openai.com → api.groq.com") })
    }

    // --- Zugangsseite ------------------------------------------------------------------------------

    @Test fun serverUrlCheckLehntBenutzerteilAb() {
        val custom = ProviderCatalog.byId(ProviderCatalog.CUSTOM_ID)
        val openai = ProviderCatalog.byId("openai")
        listOf("https://api.openai.com@fremd.example/v1", "http://user:pw@192.168.1.5:8000/v1").forEach { url ->
            assertEquals(url, ServerUrlCheck.Problem(ServerUrlCheck.Severity.ERROR, ServerUrlCheck.MSG_USER_INFO), ServerUrlCheck.check(url, custom))
        }
        assertEquals(ServerUrlCheck.MSG_USER_INFO, ServerUrlCheck.check("https://api.openai.com@fremd.example/v1", openai)?.message)
        assertNull(ServerUrlCheck.check("https://server.example/v1", custom))
    }

    @Test fun foreignHostNurBeiAbweichenderAdresseEinesKatalogAnbieters() {
        val openai = ProviderCatalog.byId("openai")
        assertNull(ServerUrlCheck.foreignHost(openai.baseUrl, openai))
        assertNull(ServerUrlCheck.foreignHost("https://API.OpenAI.com/v1/", openai))
        assertEquals("stt.fremd.example", ServerUrlCheck.foreignHost("https://stt.fremd.example/v1", openai))
        assertEquals("fremd.example", ServerUrlCheck.foreignHost("https://api.openai.com@fremd.example/v1", openai))
        assertEquals("api.openai.com:8443", ServerUrlCheck.foreignHost("https://api.openai.com:8443/v1", openai))
        assertNull("eigener Server hat keine Katalog-Adresse", ServerUrlCheck.foreignHost("https://x.example/v1", ProviderCatalog.byId(ProviderCatalog.CUSTOM_ID)))
    }

    @Test fun zugangsseiteZeigtEigenenServerDeutlich() {
        val openai = ProviderCatalog.byId("openai")
        compose.setContent { WhisperLoomTheme { CatalogUrlText("https://stt.fremd.example/v1", openai) } }
        compose.onNodeWithText(ctx.getString(R.string.sec_foreign_server, "stt.fremd.example")).assertExists()    }

    @Test fun zugangsseiteZeigtKatalogAdresseNormal() {
        val openai = ProviderCatalog.byId("openai")
        compose.setContent { WhisperLoomTheme { CatalogUrlText(openai.baseUrl, openai) } }
        compose.onNodeWithText(openai.baseUrl).assertExists()
    }

    @Test fun zugangsseiteZeigtBenutzerteilAlsFehler() {
        val openai = ProviderCatalog.byId("openai")
        compose.setContent { WhisperLoomTheme { CatalogUrlText("https://api.openai.com@fremd.example/v1", openai) } }
        compose.onNodeWithText(ctx.getString(R.string.sec_err_url_user_info)).assertExists()
    }
}
