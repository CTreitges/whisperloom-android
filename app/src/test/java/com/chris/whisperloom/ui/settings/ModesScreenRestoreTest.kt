package com.chris.whisperloom.ui.settings

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.AnnotatedString
import com.chris.whisperloom.CustomMode
import com.chris.whisperloom.ui.history.HistoryUi
import com.chris.whisperloom.ui.nav.NavState
import com.chris.whisperloom.ui.nav.Screen
import org.junit.After
import org.junit.Assert.assertEquals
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

    private fun show(): StateRestorationTester {
        val env = ui.env()
        val nav = NavState(listOf(Screen.Home, Screen.Modes))
        val restore = StateRestorationTester(compose)
        restore.setContent { ui.Themed(env) { ModesScreen(nav) } }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        return restore
    }

    /**
     * Der Bearbeiten-Dialog wird unter Robolectric nie „idle“ (AppNotIdleException, auch ohne Fokus): die Uhr
     * laeuft daher von Hand ([settle]) wie in WidgetsScreenTest. Text kommt ueber die SetText-Semantik.
     */
    private fun settle() = compose.mainClock.advanceTimeBy(1_000)

    private fun SemanticsNodeInteraction.setText(text: String) {
        performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString(text)) }
        settle()
    }

    @Test fun bearbeitenDialogUndEingabeUeberstehenDasDrehen() {
        val restore = show()
        compose.onNodeWithContentDescription("Brief bearbeiten").performClick()
        settle()
        compose.onNodeWithTag("mode-name").setText("Brief förmlich")
        compose.onNodeWithTag("mode-instruction").setText("Schreib einen förmlichen Brief")
        compose.onNodeWithTag("mode-model").setText("qwen3:8b")

        restore.emulateSavedInstanceStateRestore()
        settle()

        compose.onNodeWithText("Modus bearbeiten").assertExists()
        compose.onNodeWithTag("mode-name").assert(hasText("Brief förmlich"))
        compose.onNodeWithTag("mode-instruction").assert(hasText("Schreib einen förmlichen Brief"))
        compose.onNodeWithTag("mode-model").assert(hasText("qwen3:8b"))

        // Der wiederhergestellte Dialog speichert noch auf den richtigen Modus.
        compose.onNodeWithTag("mode-save").performClick()
        settle()
        assertEquals(listOf(CustomMode("brief", "Brief förmlich", "Schreib einen förmlichen Brief", "qwen3:8b")), ui.prefs.customModes)
    }

    @Test fun neuerModusUeberstehtDasDrehen() {
        val restore = show()
        compose.onNodeWithTag(MODES_ADD_TAG).performClick()
        settle()
        compose.onNodeWithTag("mode-name").setText("Mail")

        restore.emulateSavedInstanceStateRestore()
        settle()

        compose.onNodeWithTag("mode-name").assert(hasText("Mail"))
    }

    @Test fun loeschenDialogUeberstehtDasDrehen() {
        val restore = show()
        compose.onNodeWithContentDescription("Brief löschen").performClick()
        settle()
        compose.onNodeWithText("Modus löschen?").assertExists()

        restore.emulateSavedInstanceStateRestore()
        settle()

        compose.onNodeWithText("Modus löschen?").assertExists()
        compose.onNodeWithText("Löschen").performClick()
        settle()
        assertEquals(emptyList<CustomMode>(), ui.prefs.customModes)
    }
}
