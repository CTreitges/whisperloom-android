package com.chris.whisperloom.ui.settings

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.chris.whisperloom.CustomMode
import com.chris.whisperloom.ui.history.HistoryUi
import com.chris.whisperloom.ui.nav.NavState
import com.chris.whisperloom.ui.nav.Screen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * WA-FIXES G2: Die Seite „Modi“ verlor beim Drehen (MainActivity ohne configChanges) den offenen Dialog
 * „Bearbeiten“/„Löschen“ samt getippter Eingabe. [StateRestorationTester] baut die Composition wie nach einer
 * Rotation aus dem gespeicherten Zustand neu auf.
 *
 * Ein Textfeld in einem AlertDialog wird unter Robolectric nie „idle“ (AppNotIdleException, Probe im Lauf
 * WA-FIXES logs/05 mit einem nackten AlertDialog + OutlinedTextField). Die Eingaben werden daher an den echten
 * Feldern [ModeEditFields] mit dem echten Zustand [rememberModeDraft] ohne Dialogfenster geprueft; der Weg mit
 * Dialog und Drehen ist im Emulator belegt (Bild WA-FIXES-G2-nachher).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2400dp-xxhdpi")
class ModesScreenRestoreTest {

    @get:Rule
    val compose = createComposeRule()

    private val ui = HistoryUi(compose)
    private val brief = CustomMode("brief", "Brief", "Schreib einen Brief")

    @Before fun setUp() {
        ui.setUp()
        ui.prefs.promptLevelEnabled = true
        ui.prefs.customModes = listOf(brief)
    }

    @After fun tearDown() = ui.tearDown()

    private fun showScreen(): StateRestorationTester {
        val env = ui.env()
        val nav = NavState(listOf(Screen.Home, Screen.Modes))
        val restore = StateRestorationTester(compose)
        restore.setContent { ui.Themed(env) { ModesScreen(nav) } }
        compose.waitForIdle()
        return restore
    }

    /** Die Felder des Bearbeiten-Dialogs mit ihrem Zustand; [onDraft] bekommt den jeweils aktuellen Entwurf. */
    private fun showFields(mode: CustomMode, onDraft: (ModeDraft) -> Unit = {}): StateRestorationTester {
        val env = ui.env()
        val restore = StateRestorationTester(compose)
        restore.setContent {
            ui.Themed(env) {
                val draft = rememberModeDraft(mode)
                onDraft(draft)
                ModeEditFields(draft)
            }
        }
        compose.waitForIdle()
        return restore
    }

    @Test fun bearbeitenEingabenUeberstehenDasDrehen() {
        var draft: ModeDraft? = null
        val restore = showFields(brief) { draft = it }
        compose.onNodeWithTag("mode-name").performTextReplacement("Brief förmlich")
        compose.onNodeWithTag("mode-instruction").performTextReplacement("Schreib einen förmlichen Brief")
        compose.onNodeWithTag("mode-model").performTextReplacement("qwen3:8b")

        restore.emulateSavedInstanceStateRestore()

        compose.onNodeWithTag("mode-name").assert(hasText("Brief förmlich"))
        compose.onNodeWithTag("mode-instruction").assert(hasText("Schreib einen förmlichen Brief"))
        compose.onNodeWithTag("mode-model").assert(hasText("qwen3:8b"))
        // Der wiederhergestellte Entwurf speichert auf den richtigen Modus.
        assertEquals(
            CustomMode("brief", "Brief förmlich", "Schreib einen förmlichen Brief", "qwen3:8b"),
            draft!!.applyTo(brief),
        )
    }

    @Test fun neuerModusUeberstehtDasDrehen() {
        var draft: ModeDraft? = null
        val restore = showFields(CustomMode("", "", "")) { draft = it }
        compose.onNodeWithTag("mode-name").performTextReplacement("Mail")

        restore.emulateSavedInstanceStateRestore()

        compose.onNodeWithTag("mode-name").assert(hasText("Mail"))
        assertTrue("Ohne Anweisung noch nicht speicherbar", !draft!!.complete)
    }

    @Test fun loeschenDialogUeberstehtDasDrehen() {
        val restore = showScreen()
        compose.onNodeWithContentDescription("Brief löschen").performClick()
        compose.onNodeWithText("Modus löschen?").assertExists()

        restore.emulateSavedInstanceStateRestore()

        compose.onNodeWithText("Modus löschen?").assertExists()
        compose.onNodeWithText("Löschen").performClick()
        compose.waitForIdle()
        assertEquals(emptyList<CustomMode>(), ui.prefs.customModes)
    }
}
