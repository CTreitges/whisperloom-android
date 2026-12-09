package com.chris.whisperloom.ui.setup

import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.chris.whisperloom.R
import com.chris.whisperloom.ui.nav.StepState
import com.chris.whisperloom.ui.theme.WhisperLoomTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * WA-FIXES R2: in Schritt 7 lag das fokussierte Probierfeld bei grosser Schrift unsichtbar hinter fester
 * Fussleiste und Tastatur. Bei offener Tastatur scrollt die Fussleiste jetzt mit dem Inhalt.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class SetupStepPageTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun show() {
        compose.setContent {
            WhisperLoomTheme {
                StepPage(
                    ui = StepUi(
                        image = R.drawable.ic_warning,
                        imageText = R.string.common_close,
                        title = "Tastatur",
                        body = "Probier es aus.",
                        state = StepState.OPEN,
                        primary = StepAction("Fertig") {},
                        content = { Column { OutlinedTextField("", {}, label = { Text("Probierfeld") }) } },
                    ),
                    showBack = true,
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
    }

    /** Tastatur-Insets wie auf dem Geraet an die Compose-Ansicht geben. */
    private fun tastaturAuf() {
        compose.runOnUiThread {
            val content = compose.activity.findViewById<ViewGroup>(android.R.id.content)
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 900))
                .setVisible(WindowInsetsCompat.Type.ime(), true)
                .build()
            ViewCompat.dispatchApplyWindowInsets(content.getChildAt(0), insets)
        }
        compose.waitForIdle()
    }

    private val fertigImScrollbereich = hasText("Fertig") and hasAnyAncestor(hasScrollAction())

    @Test fun ohneTastaturStehtDieFussleisteFestUnten() {
        show()
        compose.onNode(hasText("Fertig")).assertExists()
        compose.onNode(fertigImScrollbereich).assertDoesNotExist()
    }

    @Test fun mitTastaturScrolltDieFussleisteMitDemInhalt() {
        show()
        tastaturAuf()
        compose.onNode(fertigImScrollbereich).assertExists()
    }
}
