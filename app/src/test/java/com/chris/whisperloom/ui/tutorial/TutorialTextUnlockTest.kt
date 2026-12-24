package com.chris.whisperloom.ui.tutorial

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.Engine
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.ProFeature
import com.chris.whisperloom.R
import com.chris.whisperloom.ui.nav.NavState
import com.chris.whisperloom.ui.nav.Screen
import com.chris.whisperloom.ui.nav.SystemStatus
import com.chris.whisperloom.ui.setup.SetupScreen
import com.chris.whisperloom.ui.state.AppEnv
import com.chris.whisperloom.ui.state.LocalAppEnv
import com.chris.whisperloom.ui.state.PrefsState
import com.chris.whisperloom.ui.theme.WhisperLoomTheme
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * FOLGE-TUTORIAL-TEXT (Pruefer-Befunde WA-TUTORIAL PR 1):
 * 1. Die Tour-Seiten zu Markieren-Menue und Modi nennen, dass "Anweisung sprechen", "Nach Anweisung" und eigene Modi
 *    freigeschaltet sein muessen und wo (Einstellungen › Pro-Funktionen) — sonst fuehrt die Tour zu einer gesperrten
 *    Funktion (`SelectionProcessor.locked`, `ModeSlot.needsPro`).
 * 2. Auf der Fertig-Seite sagt der Hauptknopf, dass er die Tour oeffnet; "Ohne Tour loslegen" ist die zweite Wahl.
 * Ueber die echten Screens (TutorialScreen, SetupScreen) mit echten Prefs; nur sichtbare Texte, damit der Test auch
 * auf der Basis ohne Aenderung kompiliert (Rot-Lauf).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2400dp-xxhdpi")
class TutorialTextUnlockTest {

    @get:Rule
    val compose = createComposeRule()

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val prefs get() = Prefs(ctx)
    private val ready = SystemStatus(micGranted = true, canDrawOverlays = true, a11yRunning = true)

    @Before fun setUp() {
        ctx.getSharedPreferences("whisperloom", Context.MODE_PRIVATE).edit().clear().commit()
        prefs.apply {
            engine = Engine.ONLINE
            apiKey = "sk-test"
        }
    }

    private fun env() = AppEnv(PrefsState(Prefs(ctx)), ready) { ready }

    /** Zeigt die Seite von [chapter] im Heft "Neue Funktionen" (hinter den Knopf-Kapiteln) im echten Tutorial-Screen. */
    private fun featureTourAt(chapter: FeatureChapter) {
        val page = BubbleChapter.entries.size + chapter.ordinal
        compose.setContent {
            WhisperLoomTheme {
                CompositionLocalProvider(LocalAppEnv provides env()) {
                    TutorialScreen(startPage = page, kind = TutorialKind.FEATURES, onFinish = {})
                }
            }
        }
        compose.waitForIdle()
    }

    private fun doneFlow(): NavState {
        val nav = NavState(listOf(Screen.Setup(Screen.Setup.DONE)))
        compose.setContent {
            WhisperLoomTheme { CompositionLocalProvider(LocalAppEnv provides env()) { SetupScreen(Screen.Setup.DONE, nav) } }
        }
        compose.waitForIdle()
        return nav
    }

    /**
     * Echter Weg zum Schalter, der "Anweisung", "Nach Anweisung" und eigene Modi freischaltet (`promptLevelEnabled`):
     * Gruppe "Pro-Funktionen" (`settings_group_advanced`) und Schalter-Titel von [ProFeature.PROMPT] — aus den
     * sichtbaren Texten der Einstellungen, damit ein umbenannter Schalter den Tour-Text rot macht (Pruefer review-1).
     */
    private fun switchPath(): String =
        "Einstellungen › ${ctx.getString(R.string.settings_group_advanced)} › ${ctx.getString(ProFeature.PROMPT.title)}"

    @Test fun markierenSeiteNenntFreischaltungFuerAnweisung() {
        featureTourAt(FeatureChapter.SELECT)
        compose.onNodeWithText("Markierten Text bearbeiten").assertIsDisplayed()
        compose.onNodeWithText("Anweisung sprechen freischalten", substring = true).assertIsDisplayed()
        compose.onNodeWithText(switchPath(), substring = true).assertIsDisplayed()
    }

    @Test fun modiSeiteNenntFreischaltungFuerNachAnweisungUndEigeneModi() {
        featureTourAt(FeatureChapter.MODES)
        compose.onNodeWithText("Modi und Plätze").assertIsDisplayed()
        compose.onNodeWithText("„Nach Anweisung“ und eigene Modi freischalten", substring = true).assertIsDisplayed()
        compose.onNodeWithText(switchPath(), substring = true).assertIsDisplayed()
    }

    @Test fun jederTourTextMitFreischaltungNenntDenSchalter() {
        // Klasse: jeder Text der Tour "Neue Funktionen" (Kapitel, Hilfe-Kurztext, Angebot), der eine Freischaltung
        // erwaehnt, nennt den echten Schalter samt Weg.
        val texte = FeatureChapter.entries.associate { it.name to ctx.getString(it.body) } +
            listOf(R.string.tut_feature_help_intro, R.string.tut_offer_body).associateWith { ctx.getString(it) }
                .mapKeys { ctx.resources.getResourceEntryName(it.key) }
        val ohneSchalter = texte.filterValues { (it.contains("freischalt") || it.contains("Pro-Funktion")) && !it.contains(switchPath()) }
        assertEquals(emptyMap<String, String>(), ohneSchalter)
        assertEquals("Kapitel MODES und SELECT erwaehnen die Freischaltung", true, listOf(FeatureChapter.MODES, FeatureChapter.SELECT).all { texte.getValue(it.name).contains(switchPath()) })
    }

    @Test fun neueTourTexteSagenModusNichtStufe() {
        FeatureChapter.entries.forEach { chapter ->
            val body = ctx.getString(chapter.body)
            assertEquals("$chapter: \"Stufe\" statt \"Modus\"", false, body.contains("Stufe"))
        }
    }

    @Test fun fertigSeiteBeschriftetDenTourWeg() {
        val nav = doneFlow()
        compose.onNodeWithText("Ohne Tour loslegen").assertIsDisplayed()
        compose.onNodeWithText("Mit kurzer Tour loslegen").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(listOf(Screen.Home, Screen.Tutorial(startBubbleAfter = true)), nav.snapshot())
    }

    @Test fun nurTastaturFertigSeiteBeschriftetDenTourWegEbenso() {
        prefs.overlaySkipped = true
        val nav = doneFlow()
        compose.onNodeWithText("Mit kurzer Tour loslegen").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(listOf(Screen.Home, Screen.Tutorial(startBubbleAfter = false)), nav.snapshot())
    }

    @Test fun tourGesehenHauptknopfBleibtOhneTourHinweis() {
        prefs.tutorialSeen = true
        doneFlow()
        // Ohne anstehende Tour keine Wahl: der Hauptknopf sagt, was er tut, und es gibt keinen Tour-Knopf.
        compose.onNodeWithText("Knopf starten & los").assertIsDisplayed()
        compose.onNodeWithText("Ohne Tour loslegen").assertDoesNotExist()
        compose.onNodeWithText("Mit kurzer Tour loslegen").assertDoesNotExist()
    }
}
