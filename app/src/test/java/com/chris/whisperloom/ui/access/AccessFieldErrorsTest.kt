package com.chris.whisperloom.ui.access

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.Engine
import com.chris.whisperloom.ModelCache
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.R
import com.chris.whisperloom.ui.nav.NavState
import com.chris.whisperloom.ui.nav.Screen
import com.chris.whisperloom.ui.nav.SystemStatus
import com.chris.whisperloom.ui.settings.RecognitionScreen
import com.chris.whisperloom.ui.state.AppEnv
import com.chris.whisperloom.ui.state.LocalAppEnv
import com.chris.whisperloom.ui.state.PrefsState
import com.chris.whisperloom.ui.theme.WhisperLoomTheme
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * WA-FIXES R6: Meldungen im Zugang sagen, was zu tun ist, und ein leeres Pflichtfeld wird erst rot,
 * wenn man es verlassen hat — nicht schon beim Oeffnen der Seite (Leitlinie 03 §3.4).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2400dp-xxhdpi")
class AccessFieldErrorsTest {

    @get:Rule
    val compose = createComposeRule()

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private lateinit var prefs: Prefs

    @Before fun setUp() {
        ctx.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences(ModelCache.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        prefs = Prefs(ctx)
        prefs.engine = Engine.ONLINE
        prefs.sttProviderId = "custom"
        prefs.apiBaseUrl = ""
        prefs.apiModel = ""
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

    private fun field(label: Int) = compose.onNode(hasSetTextAction() and hasText(ctx.getString(label)))

    private val modelMissing get() = ctx.getString(R.string.fix_err_model_missing)

    @Test fun leeresModellfeldIstBeimOeffnenNichtRot() {
        show { RecognitionScreen(it) }
        field(R.string.rec_model).performScrollTo()
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Error))
        compose.onNodeWithText(modelMissing).assertDoesNotExist()
    }

    @Test fun leeresModellfeldWirdNachDemVerlassenRotMitAnweisung() {
        show { RecognitionScreen(it) }
        field(R.string.rec_model).performScrollTo().performClick()
        compose.waitForIdle()
        // Fokus wandert ins Adressfeld: das Modellfeld ist leer verlassen.
        field(R.string.rec_base_url).performScrollTo().performClick()
        compose.waitForIdle()
        field(R.string.rec_model).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
        compose.onNodeWithText(modelMissing).assertExists()
    }

    @Test fun falscheAdresseSagtWasEinzutragenIst() {
        show { RecognitionScreen(it) }
        field(R.string.rec_base_url).performScrollTo().performTextInput("ftp://server")
        compose.waitForIdle()
        compose.onNodeWithText(ctx.getString(R.string.fix_err_url_invalid)).assertExists()
        compose.onNodeWithText("URL muss mit http:// oder https:// beginnen").assertDoesNotExist()
    }
}
