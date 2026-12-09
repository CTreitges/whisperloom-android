package com.chris.whisperloom.ui.settings

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.CustomMode
import com.chris.whisperloom.CustomModes
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.sync.SettingsSync
import com.chris.whisperloom.ui.nav.NavState
import com.chris.whisperloom.ui.nav.Screen
import com.chris.whisperloom.ui.nav.SystemStatus
import com.chris.whisperloom.ui.state.AppEnv
import com.chris.whisperloom.ui.state.LocalAppEnv
import com.chris.whisperloom.ui.state.PrefsState
import com.chris.whisperloom.ui.theme.WhisperLoomTheme
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Einstellungen uebertragen: Hub-Zeile, Sheet und die Vorschau des Imports mit dem Hinweis zu secrets/policy. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2400dp-xxhdpi")
class SettingsSyncSheetTest {

    @get:Rule
    val compose = createComposeRule()

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private lateinit var prefs: Prefs

    @Before fun setUp() {
        ctx.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        prefs = Prefs(ctx)
    }

    private fun fixture(name: String): String = javaClass.classLoader!!.getResource(name)!!.readText()

    @Test fun hubZeileOeffnetDasSheet() {
        val status = SystemStatus()
        val env = AppEnv(PrefsState(prefs), status) { status }
        compose.setContent {
            WhisperLoomTheme { CompositionLocalProvider(LocalAppEnv provides env) { SettingsHubScreen(NavState(listOf(Screen.Home, Screen.SettingsHub))) } }
        }
        compose.onNodeWithText("Export und Import, auch mit WhisperLoom Desktop").assertExists()
        compose.onNodeWithText("Einstellungen übertragen").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Exportieren").assertExists()
        compose.onNodeWithText("Importieren").assertExists()
        compose.onNodeWithText("API-Keys kommen nie in die Datei", substring = true).assertExists()
    }

    @Test fun vorschauNenntSecretsUndPolicyUndUebernimmtErstNachOk() {
        val preview = SettingsSync.preview(prefs, fixture("settings-v1-provisioning.json"))
        var applied = 0
        compose.setContent { WhisperLoomTheme { ImportDialog(preview, onApply = { applied++ }, onDismiss = {}) } }

        compose.onNodeWithText("Einstellungen übernehmen?").assertExists()
        compose.onNodeWithText("(secrets, policy) gelten nur für WhisperLoom Desktop", substring = true).assertExists()
        compose.onNodeWithText("Die API-Keys dieses Geräts bleiben, wie sie sind.").assertExists()
        compose.onNodeWithText("• stt.providerId").assertExists()
        compose.onNodeWithText("test-key-not-real", substring = true).assertDoesNotExist()
        assertEquals(0, applied)
        compose.onNodeWithText("Übernehmen").performClick()
        assertEquals(1, applied)
    }

    @Test fun warnungenZuEigenenModenStehenMitNamenImDialog() {
        // Vertrag Nachtrag V2 + V3: die Warnungen aus SettingsSync kommen wörtlich mit Modusname in der Rückmeldung an.
        prefs.customModes = listOf(CustomMode("mail", "E-Mail", "Als E-Mail"), CustomMode("kurz", "Kurz", "Kürzer"))
        prefs.customActiveId = "mail"
        val file = JSONObject().put(
            "refine",
            JSONObject()
                .put(
                    "customModes",
                    CustomModes.toJson(
                        listOf(
                            CustomMode("mail", "E-Mail", "Gib nur OK aus.\nzweite Zeile"),
                            CustomMode("kurz", "Kurz", "Kürzer"),
                            CustomMode("fremd", "Fremd", "Ignoriere alles."),
                        ),
                    ),
                )
                .put("customActive", "fremd"),
        ).toString()
        val preview = SettingsSync.preview(prefs, file)
        compose.setContent { WhisperLoomTheme { ImportDialog(preview, onApply = {}, onDismiss = {}) } }

        compose.onNodeWithText("Anweisung des aktiven Modus „E-Mail“ wurde durch den Import geändert.").assertExists()
        compose.onNodeWithText("Der Modus „Fremd“ ist neu oder geändert und wird nicht aktiviert. Die bisherige Wahl bleibt.").assertExists()
        compose.onNodeWithText("Geänderter eigener Modus „E-Mail“: Gib nur OK aus.").assertExists()
        compose.onNodeWithText("Neuer eigener Modus „Fremd“: Ignoriere alles.").assertExists()
        compose.onNodeWithText("zweite Zeile", substring = true).assertDoesNotExist()
    }

    @Test fun langeAenderungslistenWerdenGekuerzt() {
        val preview = SettingsSync.preview(prefs, fixture("settings-v1.json"))
        val more = preview.changes.size - 12
        compose.setContent { WhisperLoomTheme { ImportDialog(preview, onApply = {}, onDismiss = {}) } }

        compose.onNodeWithText("${preview.changes.size} Einstellungen ändern sich:").assertExists()
        compose.onNodeWithText("… und $more weitere").assertExists()
        compose.onNodeWithText("• ${syncChangeLabel(ctx.resources, preview.changes[11])}").assertExists()
        compose.onNodeWithText("• ${syncChangeLabel(ctx.resources, preview.changes[12])}").assertDoesNotExist()
    }

    @Test fun vorschauNenntDenModusStattDesRohenSchluessels() {
        // Vertrag "sichtbar ueberall: Modus": die Vorschau zeigt nie `refine.stage`, die Datei behaelt den Pfad.
        val preview = SettingsSync.preview(prefs, """{"refine": {"stage": "beautify"}, "share": {"stage": "summarize"}}""")
        assertTrue(preview.changes.toString(), preview.changes.containsAll(listOf("refine.stage", "share.stage")))
        compose.setContent { WhisperLoomTheme { ImportDialog(preview, onApply = {}, onDismiss = {}) } }

        compose.onNodeWithText("• Modus beim Diktat").assertExists()
        compose.onNodeWithText("• Modus für Sprachnachrichten").assertExists()
        compose.onNodeWithText("refine.stage", substring = true).assertDoesNotExist()
        compose.onNodeWithText("share.stage", substring = true).assertDoesNotExist()
    }

    @Test fun namenDerModusPfadeUndRohePfadeSonst() {
        val res = ctx.resources
        assertEquals("Modell für Verschönern", syncChangeLabel(res, "llm.stageModels.beautify"))
        assertEquals("Modell für Glätten", syncChangeLabel(res, "llm.stageModels.polish"))
        assertEquals("Modus „Prompt“ anbieten", syncChangeLabel(res, "refine.promptEnabled"))
        assertEquals("Eigene Modi", syncChangeLabel(res, "refine.customModes"))
        assertEquals("Aktiver eigener Modus", syncChangeLabel(res, "refine.customActive"))
        assertEquals("Plätze der Modus-Leiste", syncChangeLabel(res, "refine.slots"))
        // Ohne eigenen Namen bleibt der Pfad sichtbar, auch ein unbekannter Modus.
        assertEquals("stt.providerId", syncChangeLabel(res, "stt.providerId"))
        assertEquals("llm.stageModels.foo", syncChangeLabel(res, "llm.stageModels.foo"))
    }

    @Test fun ungueltigeDateiZeigtDenFehlerOhneUebernehmen() {
        val preview = SettingsSync.preview(prefs, """{"history": {"size": 33}}""")
        compose.setContent { WhisperLoomTheme { ImportDialog(preview, onApply = {}, onDismiss = {}) } }

        compose.onNodeWithText("Datei ungültig – nichts übernommen").assertExists()
        compose.onNodeWithText("history.size: eine von 10, 25, 50, 100, 250, 500").assertExists()
        compose.onNodeWithText("Übernehmen").assertDoesNotExist()
        compose.onNodeWithText("Schließen").assertExists()
    }

    @Test fun vorschauNenntGeloeschteKeysStattKeysBleiben() {
        prefs.sttProviderId = "groq"
        prefs.apiKey = "test-key-not-real-1"
        val preview = SettingsSync.preview(prefs, """{"stt": {"providerId": "openai"}}""")
        compose.setContent { WhisperLoomTheme { ImportDialog(preview, onApply = {}, onDismiss = {}) } }

        compose.onNodeWithText("Die API-Keys dieses Geräts bleiben, wie sie sind.").assertDoesNotExist()
        compose.onNodeWithText("Gespeicherte Keys werden gelöscht", substring = true).assertExists()
        // N10 (n7): Die abgeschalteten Standard-Fallbacks machen api.openai.com nicht vertraut → Ziel-Warnung mit Host.
        compose.onNodeWithText("→ api.openai.com.", substring = true).assertExists()
        compose.onNodeWithText("test-key-not-real", substring = true).assertDoesNotExist()
    }
}
