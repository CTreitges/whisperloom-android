package com.chris.whisperloom.ui.tutorial

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.ui.nav.NavState
import com.chris.whisperloom.ui.nav.Screen
import com.chris.whisperloom.ui.nav.SystemStatus
import com.chris.whisperloom.ui.settings.ButtonKeyboardScreen
import com.chris.whisperloom.ui.settings.HelpScreen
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
 * Knopf-Kapitel (WA-TUTORIAL, PR 2): Einstellung, Position, andere Felder, Verlauf im Knopf und Kassen-Pause erscheinen
 * in der Tour (echter TutorialScreen, Blaettern per "Weiter") und in der Hilfe (echter HelpScreen); Seite 1, Hilfe und
 * Kurzanleitung nennen Halten, Modus-Kreuz und Ausblenden (R12); die Einrichtungs-Liste der Hilfe hat keinen
 * Benachrichtigungs-Schritt mehr (R15).
 *
 * Bewusst mit den sichtbaren Texten statt R.string-Konstanten: so laeuft derselbe Test auf dem Stand vor der Aenderung
 * und faellt dort an den Aussagen (Rot-Lauf), nicht am Uebersetzen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2400dp-xxhdpi")
class TutorialBubbleChapterTest {

    @get:Rule
    val compose = createComposeRule()

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Before fun setUp() {
        ctx.getSharedPreferences("whisperloom", Context.MODE_PRIVATE).edit().clear().commit()
    }

    /** Ein Kapitel, wie es in Tour und Hilfe zu sehen sein muss: Titel, ein Kernsatz des Textes, Bildtext-Anfang. */
    private data class Kapitel(val titel: String, val kern: String, val bild: String)

    private val kapitel = listOf(
        Kapitel("Knopf ein- und ausschalten", "„Knopf am Textfeld zeigen“", "Einstellungsseite mit drei Zeilen"),
        Kapitel("Wo der Knopf steht", "„Position zurücksetzen“", "Handy mit eingeschaltetem Schalter oben"),
        Kapitel("Auch in Browser und Web-Apps", "„Knopf auch an unbekannten Feldern“", "Handy mit Browser-Adresszeile"),
        Kapitel("Verlauf im Knopf", "Das Fenster schließt beim Wechsel in eine andere App.", "Knopf mit zwei Tipp-Ringen"),
        Kapitel("Pause für Banking-Apps", "„WhisperLoom pausieren“", "Schnelleinstellungen mit einer hervorgehobenen Kachel"),
    )

    private fun env(status: SystemStatus = SystemStatus()) = AppEnv(PrefsState(Prefs(ctx)), status) { status }

    private fun show(status: SystemStatus = SystemStatus(), content: @Composable (NavState) -> Unit): NavState {
        val nav = NavState(listOf(Screen.Home, Screen.Help()))
        val env = env(status)
        compose.setContent {
            WhisperLoomTheme { CompositionLocalProvider(LocalAppEnv provides env) { content(nav) } }
        }
        compose.waitForIdle()
        return nav
    }

    private fun text(part: String) = compose.onNodeWithText(part, substring = true)

    // --- Tour ---------------------------------------------------------------

    @Test fun tourZeigtNachDenGrundseitenAlleKnopfKapitelInReihenfolge() {
        show { TutorialScreen(startPage = 3, onFinish = {}) }
        compose.onNodeWithText("Der Text ist da").assertIsDisplayed()
        kapitel.forEachIndexed { i, k ->
            compose.onNodeWithText("Weiter", useUnmergedTree = false).performClick()
            compose.waitForIdle()
            compose.onNodeWithText(k.titel).assertIsDisplayed()
            text(k.kern).assertIsDisplayed()
            compose.onNodeWithContentDescription(k.bild, substring = true).assertIsDisplayed()
            compose.onNodeWithContentDescription("Seite ${5 + i} von 9").assertIsDisplayed()
        }
        // Das letzte Knopf-Kapitel ist die letzte Seite: dort steht "Los geht's".
        compose.onNodeWithText("Los geht's").assertIsDisplayed()
    }

    @Test fun losGehtsNachDenKnopfKapitelnSetztNurDasEinsteigerFlag() {
        var finished = 0
        show { TutorialScreen(startPage = 8, onFinish = { finished++ }) }
        compose.onNodeWithText("Pause für Banking-Apps").assertIsDisplayed()
        compose.onNodeWithText("Los geht's").performClick()
        compose.waitForIdle()
        assertEquals(1, finished)
        assertEquals(true, Prefs(ctx).tutorialSeen)
        assertEquals(false, Prefs(ctx).agentTutorialSeen)
    }

    @Test fun seite1ErklaertHaltenModusKreuzUndAusblenden() {
        show { TutorialScreen(onFinish = {}) }
        compose.onNodeWithText("Diktieren mit dem Knopf").assertIsDisplayed()
        text("erscheint am Textfeld").assertIsDisplayed()
        text("Gedrückt halten, sprechen, loslassen sendet.").assertIsDisplayed()
        text("Modus-Kreuz").assertIsDisplayed()
        text("„Ausblenden“").assertIsDisplayed()
        // Bild mit Kreuz (R12): Bogen aus Modus-Pillen und ✕.
        compose.onNodeWithContentDescription("Bogen aus Modus-Pillen", substring = true).assertIsDisplayed()
    }

    // --- Hilfe --------------------------------------------------------------

    @Test fun hilfeHatAbschnittMitAllenKnopfKapitelnUndSprungInDieTour() {
        val nav = show { HelpScreen(1, it) }
        compose.onNodeWithText("Mehr zum schwebenden Knopf").performClick()
        compose.waitForIdle()
        val liste = compose.onNode(hasScrollToIndexAction())
        kapitel.forEach { k ->
            liste.performScrollToNode(hasText(k.titel))
            compose.onNodeWithText(k.titel).assertIsDisplayed()
            text(k.kern).assertExists()
        }
        liste.performScrollToNode(hasText("Knopf-Kapitel in der Tour ansehen"))
        compose.onNodeWithText("Knopf-Kapitel in der Tour ansehen").performClick()
        compose.waitForIdle()
        // Sprung direkt auf das erste Knopf-Kapitel (Seite 5 von 9), Einsteiger-Heft.
        assertEquals(Screen.Tutorial(startPage = 4), nav.current)
    }

    @Test fun hilfeKnopfAbschnittLaesstSichDirektOeffnenUndFuehrtZuDenEinstellungen() {
        val nav = show { HelpScreen(9, it) }
        compose.onNodeWithText("Knopf ein- und ausschalten").assertIsDisplayed()
        val liste = compose.onNode(hasScrollToIndexAction())
        liste.performScrollToNode(hasText("Knopf & Tastatur öffnen"))
        compose.onNodeWithText("Knopf & Tastatur öffnen").performClick()
        compose.waitForIdle()
        assertEquals(Screen.ButtonKeyboard, nav.current)
    }

    @Test fun hilfeSoFunktioniertsNenntHaltenKreuzUndAusblenden() {
        show { HelpScreen(1, it) }
        text("nur am Textfeld").assertIsDisplayed()
        text("halten = sprechen, loslassen sendet").assertIsDisplayed()
        text("halten und wischen = Modus-Kreuz").assertIsDisplayed()
        text("unten auf „Ausblenden“").assertIsDisplayed()
        compose.onNodeWithContentDescription("Bogen aus Modus-Pillen", substring = true).assertIsDisplayed()
    }

    @Test fun einrichtungsListeDerHilfeOhneBenachrichtigungsSchrittAuchAbApi33() {
        // API >= 33 und Recht fehlt: bisher stand "Benachrichtigungen" (Schritt 6) in der Liste (R15).
        show(SystemStatus(notifNeeded = true, notifGranted = false)) { HelpScreen(2, it) }
        compose.onNodeWithText("Diktat-Tastatur", substring = false).assertExists()
        compose.onNodeWithText("Benachrichtigungen").assertDoesNotExist()
    }

    // --- Kurzanleitung unter Knopf & Tastatur ----------------------------------

    @Test fun kurzanleitungNenntFeldHaltenKreuzUndAusblenden() {
        show { ButtonKeyboardScreen(it) }
        compose.onNodeWithText("Erscheint nur am Textfeld, wenn die Tastatur offen ist").assertIsDisplayed()
        compose.onNodeWithText("Halten = sprechen, loslassen sendet").assertIsDisplayed()
        compose.onNodeWithText("Halten und wischen = Modus-Kreuz: Modus wählen oder ✕").assertIsDisplayed()
        compose.onNodeWithText("Gleich ziehen = verschieben, auf „Ausblenden“ = bis zum nächsten Feld weg").assertIsDisplayed()
        compose.onNodeWithContentDescription("Bogen aus Modus-Pillen", substring = true).assertIsDisplayed()
    }
}
