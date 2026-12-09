package com.chris.whisperloom.ui.access

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.CustomMode
import com.chris.whisperloom.Engine
import com.chris.whisperloom.ModelCache
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.R
import com.chris.whisperloom.agent.VoiceTaskStore
import com.chris.whisperloom.agent.WidgetKind
import com.chris.whisperloom.agent.WidgetProfileStore
import com.chris.whisperloom.ui.components.MISSING_FIELDS_TAG
import com.chris.whisperloom.ui.nav.NavState
import com.chris.whisperloom.ui.nav.Screen
import com.chris.whisperloom.ui.nav.SystemStatus
import com.chris.whisperloom.ui.settings.LlmAccessScreen
import com.chris.whisperloom.ui.settings.ModeEditFields
import com.chris.whisperloom.ui.settings.ModeSaveButton
import com.chris.whisperloom.ui.settings.RecognitionScreen
import com.chris.whisperloom.ui.settings.WidgetProfileSheet
import com.chris.whisperloom.ui.settings.rememberModeDraft
import com.chris.whisperloom.ui.state.AppEnv
import com.chris.whisperloom.ui.state.LocalAppEnv
import com.chris.whisperloom.ui.state.PrefsState
import com.chris.whisperloom.ui.state.WidgetProfilesState
import com.chris.whisperloom.ui.theme.WhisperLoomTheme
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * WA-FIXES Nacharbeit Runde 3: eine Pflichtfeld-Regel fuer jedes Formular der App (Liste in result.md
 * „## Formulare“). Je Formular: vor jeder Eingabe nicht rot; Absenden mit leeren Pflichtfeldern markiert sie
 * rot mit Anweisung; der Knopf ist nie still gesperrt; die Ansage „Es fehlen noch Angaben“ ist eine
 * Live-Region, damit TalkBack sie sofort spricht.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2400dp-xxhdpi")
class RequiredFormsTest {

    @get:Rule
    val compose = createComposeRule()

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private lateinit var prefs: Prefs

    @Before fun setUp() {
        ctx.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences(ModelCache.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences(WidgetProfileStore.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        VoiceTaskStore(ctx).clear()
        prefs = Prefs(ctx)
        prefs.engine = Engine.ONLINE
        prefs.sttProviderId = "openai"
        prefs.apiKey = "sk-openai"
    }

    private fun show(content: @Composable (NavState) -> Unit) {
        val status = SystemStatus()
        val env = AppEnv(PrefsState(prefs), status) { status }
        val nav = NavState(listOf(Screen.Home, Screen.SettingsHub))
        compose.setContent {
            WhisperLoomTheme { CompositionLocalProvider(LocalAppEnv provides env) { content(nav) } }
        }
        compose.waitForIdle()
    }

    private fun field(label: String) = compose.onNode(hasSetTextAction() and hasText(label))
    private fun field(label: Int) = field(ctx.getString(label))
    private fun isError(label: Int) =
        field(label).performScrollTo().assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
    private fun isNoError(label: Int) =
        field(label).performScrollTo().assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Error))
    private fun text(res: Int) = compose.onNodeWithText(ctx.getString(res))

    /** Absenden: der Knopf ist aktiv (nicht still gesperrt) und wird getippt. */
    private fun submit(label: Int) {
        compose.onNodeWithText(ctx.getString(label)).performScrollTo().assertIsEnabled().performClick()
        compose.waitForIdle()
    }

    /**
     * Die Ansage nach dem Absenden ist da und als Live-Region markiert (TalkBack spricht sie sofort). Jede
     * Absende-Zeile hat ihren Ansage-Knoten immer (FOLGE-MODI-UI, leer bis zum Absenden); gemeint ist der mit Text.
     */
    private fun announcesMissing() {
        val message = ctx.getString(R.string.fix_err_fields_missing)
        compose.onNode(hasTestTag(MISSING_FIELDS_TAG) and hasText(message), useUnmergedTree = true)
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
    }

    // --- Fallback der Spracherkennung --------------------------------------------------------------

    @Test fun fallbackErkennungEigenerServerErstNachPruefenRotMitAnweisungUndAnsage() {
        prefs.sttFallbackEnabled = true
        prefs.sttFallbackProviderId = "custom"
        show { RecognitionScreen(it) }
        isNoError(R.string.fallback_url)
        isNoError(R.string.fallback_model)
        text(R.string.fix_err_fields_missing).assertDoesNotExist()

        submit(R.string.fallback_test)

        isError(R.string.fallback_url)
        isError(R.string.fallback_model)
        text(R.string.fix_err_url_invalid).assertExists()
        text(R.string.fix_err_model_missing).assertExists()
        announcesMissing()
    }

    @Test fun fallbackErkennungKatalogAnbieterMarkiertDenFehlendenKey() {
        prefs.sttFallbackEnabled = true
        prefs.sttFallbackProviderId = "groq"
        show { RecognitionScreen(it) }
        isNoError(R.string.fallback_key)
        submit(R.string.fallback_test)
        isError(R.string.fallback_key)
        text(R.string.fix_err_key_missing).assertExists()
    }

    // --- Fallback der Textverbesserung -------------------------------------------------------------

    @Test fun fallbackKiZugangOhneModellIstNichtStillGesperrt() {
        prefs.llmProviderId = "anthropic"
        prefs.llmKey = "sk-ant"
        prefs.llmFallbackEnabled = true
        prefs.llmFallbackProviderId = "custom"
        show { LlmAccessScreen(it) }
        isNoError(R.string.fallback_url)
        isNoError(R.string.fallback_model)

        submit(R.string.fallback_test)

        isError(R.string.fallback_url)
        isError(R.string.fallback_model)
        text(R.string.fix_err_model_missing).assertExists()
        announcesMissing()
    }

    // --- Erster Zugang: Ansage und „Modelle laden“ -------------------------------------------------

    @Test fun zugangPruefenSagtFehlendeFelderAn() {
        prefs.sttProviderId = "custom"
        show { RecognitionScreen(it) }
        submit(R.string.rec_test)
        announcesMissing()
    }

    @Test fun modelleLadenOhneAdresseMarkiertDasAdressfeld() {
        prefs.sttProviderId = "custom"
        prefs.serverModelsEnabled = true
        show { RecognitionScreen(it) }
        isNoError(R.string.rec_base_url)
        submit(R.string.models_refresh)
        isError(R.string.rec_base_url)
        text(R.string.fix_err_url_invalid).assertExists()
    }

    @Test fun kiZugangOllamaModelleLadenOhneAdresseMarkiertDasAdressfeld() {
        prefs.llmProviderId = "ollama"
        prefs.llmUrl = ""
        show { LlmAccessScreen(it) }
        isNoError(R.string.text_ollama_url)
        submit(R.string.text_ollama_load_models)
        isError(R.string.text_ollama_url)
        text(R.string.fix_err_url_invalid).assertExists()
    }

    // --- Blatt „Eigenes Modell“ ---------------------------------------------------------------------

    @Test fun eigenesModellUebernehmenLeerMarkiertDasFeld() {
        var applied: String? = null
        show { CustomModelSheet(placeholder = "whisper-1", initial = "", onApply = { applied = it }, onDismiss = {}) }
        isNoError(R.string.model_custom_hint)
        submit(R.string.common_apply)
        isError(R.string.model_custom_hint)
        text(R.string.fix_err_model_missing).assertExists()
        announcesMissing()
        assertNull(applied)
    }

    // --- Dialog „Modus bearbeiten“ (Felder ohne Dialogfenster, siehe ModesScreenRestoreTest) --------

    @Test fun modusSpeichernLeerMarkiertNameUndAnweisung() {
        var saved: CustomMode? = null
        val neu = CustomMode("", "", "")
        show {
            val draft = rememberModeDraft(neu)
            Column {
                ModeEditFields(draft)
                ModeSaveButton(draft, neu) { saved = it }
            }
        }
        compose.onNodeWithTag("mode-name").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Error))
        compose.onNodeWithTag("mode-save").assertIsEnabled().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("mode-name").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
        compose.onNodeWithTag("mode-instruction").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
        text(R.string.fix_err_mode_name_missing).assertExists()
        text(R.string.fix_err_instruction_missing).assertExists()
        announcesMissing()
        assertNull(saved)
    }

    // --- Widget-Profil: Server des Sprachbefehls ---------------------------------------------------

    @Test fun widgetVerbindungPruefenOhneAdresseUndTokenIstNichtStillGesperrt() {
        val widgets = WidgetProfilesState(ctx)
        val profile = widgets.createNew(WidgetKind.VOICE_COMMAND)
        show { WidgetProfileSheet(widgets, profile.id) {} }
        isNoError(R.string.agent_url)
        submit(R.string.agent_check)
        isError(R.string.agent_url)
        isError(R.string.agent_token)
        text(R.string.fix_err_token_missing).assertExists()
        announcesMissing()
    }
}
