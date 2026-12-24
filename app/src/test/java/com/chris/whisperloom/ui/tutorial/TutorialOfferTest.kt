package com.chris.whisperloom.ui.tutorial

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.AppNav
import com.chris.whisperloom.Engine
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.ui.WhisperLoomApp
import com.chris.whisperloom.ui.nav.NavState
import com.chris.whisperloom.ui.nav.RouteRequest
import com.chris.whisperloom.ui.nav.Screen
import com.chris.whisperloom.ui.nav.SystemStatus
import com.chris.whisperloom.ui.setup.SetupScreen
import com.chris.whisperloom.ui.state.AppEnv
import com.chris.whisperloom.ui.state.LocalAppEnv
import com.chris.whisperloom.ui.state.PrefsState
import com.chris.whisperloom.ui.theme.WhisperLoomTheme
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
 * WA-TUTORIAL Akzeptanz 1: ueber die echte Start-Logik (WhisperLoomApp mit echten Prefs, kein Ersatz fuer den
 * Versionsstand) zeigt der Erststart die Einsteiger-Tour, ein Bestandsnutzer sieht nach dem Update genau einmal
 * "Neu: Tour ansehen?", und "Tour gesehen" mit Versionsstand kommt additiv dazu (Vorbestand-Prefs bleiben).
 * Bewusst nur sichtbare Texte und rohe Pref-Schluessel, damit der Test auch auf der Basis ohne Aenderung laeuft (Rot-Lauf).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2400dp-xxhdpi")
class TutorialOfferTest {

    @get:Rule
    val compose = createComposeRule()

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val raw: SharedPreferences get() = ctx.getSharedPreferences("whisperloom", Context.MODE_PRIVATE)
    private val ready = SystemStatus(micGranted = true, canDrawOverlays = true, a11yRunning = true)

    @Before fun setUp() {
        raw.edit().clear().commit()
        Prefs(ctx).apply {
            engine = Engine.ONLINE
            apiKey = "sk-test"
        }
    }

    private fun env() = AppEnv(PrefsState(Prefs(ctx)), ready) { ready }

    /** Startet die echte App-Wurzel; [restart] baut sie neu auf wie ein neuer App-Start (frischer Back-Stack). */
    private fun startApp(): () -> Unit {
        var run by mutableIntStateOf(0)
        compose.setContent { WhisperLoomTheme { key(run) { WhisperLoomApp(env()) } } }
        compose.waitForIdle()
        return {
            run++
            compose.waitForIdle()
        }
    }

    /** Stand eines Bestandsnutzers vor dem Update: Einsteiger-Tour gesehen, kein Versionsstand der Tour. */
    private fun bestandVorDemUpdate() {
        raw.edit()
            .putBoolean("tutorial_seen", true)
            .putBoolean("agent_tutorial_seen", true)
            .putBoolean("welcome_seen", true)
            .commit()
    }

    private fun edition(): Int = raw.getInt("tutorial_edition", 0)

    @Test fun erststartZeigtEinsteigerTourUndDanachKeinAngebot() {
        val restart = startApp()
        compose.onNodeWithText("Diktieren mit dem Knopf").assertIsDisplayed()
        // Die automatische Tour bringt keine Kapitel der neuen Funktionen (Pruefer-Befund PR 2, 03 §3.8), auch nicht die
        // zum Knopf (Christof 15.12.): vier Seiten.
        compose.onNodeWithContentDescription("Seite 1 von 4").assertIsDisplayed()
        compose.onNodeWithText("Modi und Plätze").assertDoesNotExist()
        compose.onNodeWithText("Überspringen").performClick()
        compose.waitForIdle()
        assertTrue(Prefs(ctx).tutorialSeen)
        assertTrue("Versionsstand der Tour gesetzt", edition() >= 2)
        compose.onNodeWithText("Neu: Tour ansehen?").assertDoesNotExist()
        restart()
        compose.onNodeWithText(HOME_KNOPF).assertIsDisplayed()
        compose.onNodeWithText("Neu: Tour ansehen?").assertDoesNotExist()
        compose.onNodeWithText("Diktieren mit dem Knopf").assertDoesNotExist()
    }

    @Test fun updateZeigtAngebotGenauEinmal() {
        bestandVorDemUpdate()
        val restart = startApp()
        compose.onNodeWithText("Neu: Tour ansehen?").assertIsDisplayed()
        compose.onNodeWithText(HOME_KNOPF).assertIsDisplayed()
        compose.onNodeWithText("Diktieren mit dem Knopf").assertDoesNotExist()
        // Schon das Erscheinen zaehlt: auch wer die Karte uebergeht, sieht sie beim naechsten Start nicht wieder.
        assertTrue(edition() >= 2)
        restart()
        compose.onNodeWithText(HOME_KNOPF).assertIsDisplayed()
        compose.onNodeWithText("Neu: Tour ansehen?").assertDoesNotExist()
        restart()
        compose.onNodeWithText("Neu: Tour ansehen?").assertDoesNotExist()
    }

    @Test fun angebotOeffnetTourNeueFunktionenUndFuehrtZurueckNachHome() {
        bestandVorDemUpdate()
        startApp()
        compose.onNodeWithText("Tour ansehen").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Knopf ein- und ausschalten").assertIsDisplayed()
        compose.onNodeWithContentDescription("Seite 1 von 9").assertIsDisplayed()
        listOf(
            "Wo der Knopf steht", "Auch in Browser und Web-Apps", "Verlauf im Knopf", "Pause für Banking-Apps",
            "Modi und Plätze", "Tastatur: Senden und Verlauf", "Markierten Text bearbeiten", "Sprachnachrichten neu verarbeiten",
        ).forEach { titel ->
            compose.onNodeWithText("Weiter").performClick()
            compose.waitForIdle()
            compose.onNodeWithText(titel).assertIsDisplayed()
        }
        compose.onNodeWithText("Los geht's").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(HOME_KNOPF).assertIsDisplayed()
        compose.onNodeWithText("Neu: Tour ansehen?").assertDoesNotExist()
    }

    /** Wer das Angebot in 4.0.0 schon hatte, kennt die Knopf-Kapitel nicht: es kommt noch genau einmal. */
    @Test fun mitDerAusgabeVon400KommtDasAngebotNochEinmal() {
        bestandVorDemUpdate()
        raw.edit().putInt("tutorial_edition", 1).commit()
        val restart = startApp()
        compose.onNodeWithText("Neu: Tour ansehen?").assertIsDisplayed()
        compose.onNodeWithText("Der Knopf am Textfeld", substring = true).assertIsDisplayed()
        restart()
        compose.onNodeWithText(HOME_KNOPF).assertIsDisplayed()
        compose.onNodeWithText("Neu: Tour ansehen?").assertDoesNotExist()
    }

    /** Das Einsteiger-Heft enthaelt die Knopf-Kapitel nicht: Ein Bestandsnutzer, der es erneut ansieht, behaelt das Angebot. */
    @Test fun einsteigerHeftErneutAngesehenVerbrauchtDasAngebotNicht() {
        bestandVorDemUpdate()
        raw.edit().putInt("tutorial_edition", 1).commit()
        TutorialKind.BASICS.markSeen(Prefs(ctx))
        assertEquals(1, edition())
        raw.edit().clear().commit()
        TutorialKind.BASICS.markSeen(Prefs(ctx))
        assertTrue("Neue Nutzer bekommen kein Angebot", edition() >= 2)
        assertTrue(Prefs(ctx).tutorialSeen)
    }

    @Test fun hilfeAbschnittModiSpringtHinterDieKnopfKapitel() {
        raw.edit().putBoolean("tutorial_seen", true).commit()
        val nav = NavState(listOf(Screen.Home, Screen.Help(10)))
        compose.setContent {
            WhisperLoomTheme { CompositionLocalProvider(LocalAppEnv provides env()) { com.chris.whisperloom.ui.settings.HelpScreen(10, nav) } }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Tour zu den neuen Funktionen ansehen").performScrollTo().performClick()
        compose.waitForIdle()
        // Seite 6 von 9 = "Modi und Plätze" (TutorialTextUnlockTest zeigt sie).
        assertEquals(Screen.Tutorial(startPage = 5, kind = TutorialKind.FEATURES), nav.current)
    }

    /** Erster Start nach dem Update ueber die Verlauf-Taste der Tastatur: das Angebot wartet auf Home. */
    @Test fun startUeberDeepLinkVerbrauchtDasAngebotNicht() {
        bestandVorDemUpdate()
        val nav = NavState(listOf(Screen.Home))
        compose.setContent {
            WhisperLoomTheme { WhisperLoomApp(env(), route = RouteRequest(AppNav.ROUTE_HISTORY), nav = nav) }
        }
        compose.waitForIdle()
        assertEquals(listOf(Screen.Home, Screen.History), nav.snapshot())
        assertEquals("Angebot noch offen", 0, edition())
        compose.runOnIdle { nav.pop() }
        compose.waitForIdle()
        compose.onNodeWithText("Neu: Tour ansehen?").assertIsDisplayed()
        assertTrue(edition() >= 2)
    }

    @Test fun neinDankeBlendetAngebotAus() {
        bestandVorDemUpdate()
        startApp()
        compose.onNodeWithText("Nein, danke").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Neu: Tour ansehen?").assertDoesNotExist()
        compose.onNodeWithText("Modi und Plätze").assertDoesNotExist()
        assertTrue(edition() >= 2)
    }

    @Test fun versionsstandKommtAdditivDazuVorbestandBleibt() {
        bestandVorDemUpdate()
        raw.edit().putString("history_mode", "on").putInt("bubble_x", 42).commit()
        val vorher = raw.all.toMap()
        startApp()
        compose.onNodeWithText("Neu: Tour ansehen?").assertIsDisplayed()
        val nachher = raw.all.toMap()
        // Alle alten Schluessel unveraendert, neu ist nur der Versionsstand der Tour.
        assertEquals(vorher, nachher - "tutorial_edition")
        assertEquals(setOf("tutorial_edition"), nachher.keys - vorher.keys)
        assertTrue(Prefs(ctx).tutorialSeen)
        assertTrue(Prefs(ctx).agentTutorialSeen)
    }

    @Test fun fertigSeiteBietetTourNurAnOhneTourGehtsDirektNachHome() {
        // R15: nach "Fertig" ist die Tour ein Angebot — "Ohne Tour loslegen" fuehrt nach Home. Im Knopf-Modell schaltet
        // es die Einstellung ein (alle Rechte da), die App startet keinen Dienst selbst (Regel 7d56784, INTEGRATION-B M1/M3).
        val nav = NavState(listOf(Screen.Setup(Screen.Setup.DONE)))
        compose.setContent {
            WhisperLoomTheme { CompositionLocalProvider(LocalAppEnv provides env()) { SetupScreen(Screen.Setup.DONE, nav) } }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Mit kurzer Tour loslegen").assertIsDisplayed()
        compose.onNodeWithText("Ohne Tour loslegen").performClick()
        compose.waitForIdle()
        assertEquals(listOf(Screen.Home), nav.snapshot())
        assertTrue(Prefs(ctx).tutorialSeen)
        assertTrue(edition() >= 2)
        assertTrue("Knopf-Einstellung an", Prefs(ctx).bubbleEnabled)
        assertNull("kein direkter Dienststart", shadowOf(ctx as Application).nextStartedService)
    }

    @Test fun fertigSeiteOhneTourAngebotWennTourSchonGesehen() {
        bestandVorDemUpdate()
        val nav = NavState(listOf(Screen.Setup(Screen.Setup.DONE)))
        compose.setContent {
            WhisperLoomTheme { CompositionLocalProvider(LocalAppEnv provides env()) { SetupScreen(Screen.Setup.DONE, nav) } }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Ohne Tour loslegen").assertDoesNotExist()
    }

    @Test fun hilfeZeigtTourenObenUndOeffnetNeueFunktionen() {
        raw.edit().putBoolean("tutorial_seen", true).putInt("tutorial_edition", 1).commit()
        startApp()
        compose.onNodeWithContentDescription("Anleitung und Hilfe").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Touren").assertIsDisplayed()
        compose.onNodeWithText("Einsteiger-Tour: Knopf, Tastatur, Sprachnachrichten").assertIsDisplayed()
        compose.onNodeWithText("Neue Funktionen: Knopf, Modi, Tastatur, Markieren").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Knopf ein- und ausschalten").assertIsDisplayed()
        compose.onNodeWithText("Überspringen").performClick()
        compose.waitForIdle()
        // Zurueck in die Hilfe, nicht nach Home: die Tour wurde von dort geoeffnet.
        compose.onNodeWithText("Touren").assertIsDisplayed()
    }

    @Test fun hilfeAbschnittNeueFunktionenNenntAlleKapitelUndLaesstSichDirektOeffnen() {
        raw.edit().putBoolean("tutorial_seen", true).putInt("tutorial_edition", 1).commit()
        val nav = NavState(listOf(Screen.Home, Screen.Help(10)))
        compose.setContent {
            WhisperLoomTheme { CompositionLocalProvider(LocalAppEnv provides env()) { com.chris.whisperloom.ui.settings.HelpScreen(10, nav) } }
        }
        compose.waitForIdle()
        listOf(
            "Modi, Tastatur und Markieren", "Modi und Plätze", "Tastatur: Senden und Verlauf",
            "Markierten Text bearbeiten", "Sprachnachrichten neu verarbeiten", "Tour zu den neuen Funktionen ansehen",
        ).forEach { compose.onNodeWithText(it).performScrollTo().assertIsDisplayed() }
        compose.onNodeWithText("Modi öffnen").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(Screen.Modes, nav.snapshot().last())
        assertFalse("Hilfe setzt kein Flag zurueck", raw.getInt("tutorial_edition", 0) < 1)
    }

    private companion object {
        /** Home zeigt seit dem Knopf als Einstellung (WA-BTN-SETTING) "Knopf-Einstellungen" statt "Mikro-Knopf starten". */
        const val HOME_KNOPF = "Knopf-Einstellungen"
    }
}
