package com.chris.whisperloom.ui.setup

import android.app.Application
import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.Engine
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.R
import com.chris.whisperloom.ui.nav.NavState
import com.chris.whisperloom.ui.nav.Screen
import com.chris.whisperloom.ui.nav.SystemStatus
import com.chris.whisperloom.ui.state.AppEnv
import com.chris.whisperloom.ui.state.LocalAppEnv
import com.chris.whisperloom.ui.state.PrefsState
import com.chris.whisperloom.ui.theme.WhisperLoomTheme
import com.chris.whisperloom.ui.tutorial.TutorialKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * INTEGRATION-B M1: "Ohne Tour loslegen" auf der Fertig-Seite (WA-FIXES R15 aus dem Modi-Stapel) startete den
 * Knopf-Dienst direkt. Im Knopf-Modell ist der Knopf eine Einstellung, die nur mit laufender Bedienungshilfe
 * gilt (Regel 7d56784): ohne Tour gilt dieselbe Regel wie mit "Fertig".
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2400dp-xxhdpi")
class SetupSkipTourTest {

    @get:Rule
    val compose = createComposeRule()

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private lateinit var prefs: Prefs

    @Before fun setUp() {
        ctx.getSharedPreferences("whisperloom", Context.MODE_PRIVATE).edit().clear().commit()
        prefs = Prefs(ctx).apply {
            engine = Engine.ONLINE
            apiKey = "sk-test"
        }
    }

    private fun ohneTour(status: SystemStatus): NavState {
        val env = AppEnv(PrefsState(prefs), status) { status }
        val nav = NavState(listOf(Screen.Setup(Screen.Setup.DONE)))
        compose.setContent {
            WhisperLoomTheme { CompositionLocalProvider(LocalAppEnv provides env) { SetupScreen(Screen.Setup.DONE, nav) } }
        }
        compose.waitForIdle()
        compose.onNodeWithText(ctx.getString(R.string.tut_done_skip_tour)).performClick()
        compose.waitForIdle()
        return nav
    }

    private fun startedService(): String? = shadowOf(ctx as Application).nextStartedService?.component?.className

    @Test fun ohneBedienungshilfeBleibtDerKnopfAus() {
        val nav = ohneTour(SystemStatus(micGranted = true, canDrawOverlays = true, a11yRunning = false))
        assertFalse("ohne Bedienungshilfe kein Knopf (Regel 7d56784)", Prefs(ctx).bubbleEnabled)
        assertNull("die App startet keinen Dienst selbst", startedService())
        assertTrue("Einsteiger-Heft gilt als gesehen", TutorialKind.BASICS.seen(Prefs(ctx)))
        assertEquals(listOf(Screen.Home), nav.snapshot())
    }

    @Test fun mitAllenRechtenSchaltetErDenKnopfEinOhneDienststart() {
        val nav = ohneTour(SystemStatus(micGranted = true, canDrawOverlays = true, a11yRunning = true))
        assertTrue("Einstellung an; die Bedienungshilfe zeigt den Knopf", Prefs(ctx).bubbleEnabled)
        assertNull("die App startet keinen Dienst selbst", startedService())
        assertEquals(listOf(Screen.Home), nav.snapshot())
    }

    @Test fun uebersprungenerOverlaySchrittLaesstDenKnopfAus() {
        prefs.overlaySkipped = true
        ohneTour(SystemStatus(micGranted = true, canDrawOverlays = true, a11yRunning = true))
        assertFalse(Prefs(ctx).bubbleEnabled)
    }
}
