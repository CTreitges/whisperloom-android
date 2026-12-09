package com.chris.whisperloom.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.CustomMode
import com.chris.whisperloom.R
import com.chris.whisperloom.ui.components.MISSING_FIELDS_TAG
import com.chris.whisperloom.ui.history.HistoryUi
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * FOLGE-MODI-UI (Prüfer-Befunde WA-FIXES review-1 und review-3):
 * 1. Der Bearbeiten-Dialog der Seite „Modi“ stauchte im Querformat das Feld „Modell“ auf eine Linie und scrollte
 *    nicht (WCAG 1.4.10). Ein AlertDialog mit Textfeld wird unter Robolectric nie „idle“ (siehe
 *    [ModesScreenRestoreTest]); geprüft wird daher der echte Dialog-Inhalt [ModeEditFields] in dem Platz, den der
 *    Text-Bereich des AlertDialog im Querformat hat, bei 200 % Schrift.
 * 2. Die Ansage „Es fehlen noch Angaben“ entstand erst beim Absenden als neuer Knoten; TalkBack meldet aber
 *    Text-Änderungen einer bestehenden Live-Region. Der Knoten muss vorher da sein und beim Absenden nur den Text
 *    wechseln.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w891dp-h411dp-land-xxhdpi")
class ModesDialogLandscapeTest {

    @get:Rule
    val compose = createComposeRule()

    private val ui = HistoryUi(compose)
    private val neu = CustomMode("", "", "")
    private val missingText get() = ApplicationProvider.getApplicationContext<android.content.Context>()
        .getString(R.string.fix_err_fields_missing)

    @Before fun setUp() {
        ui.setUp()
        ui.prefs.promptLevelEnabled = true
    }

    @After fun tearDown() = ui.tearDown()

    /** 200 % Systemschrift wie in den Bedienungshilfen „Schriftgröße“ ganz rechts. */
    @Composable
    private fun LargeFont(content: @Composable () -> Unit) {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale = 2f), content = content)
    }

    @Test fun querformatGrosseSchriftAlleFelderErreichbarUndNichtGestaucht() {
        compose.setContent {
            ui.Themed(ui.env()) {
                LargeFont {
                    // Text-Bereich des AlertDialog im Querformat (411 dp hoch): abzüglich Fensterrand, Titel und
                    // Knopfzeile bleiben rund 180 dp; Breite = Höchstbreite des M3-Dialogs abzüglich Innenabstand.
                    Box(Modifier.width(512.dp).heightIn(max = 180.dp)) {
                        ModeEditFields(rememberModeDraft(neu))
                    }
                }
            }
        }
        compose.waitForIdle()

        for (tag in listOf("mode-name", "mode-instruction", "mode-model")) {
            compose.onNodeWithTag(tag)
                .performScrollTo()
                .assertIsDisplayed()
                // M3-Mindesthöhe eines Textfelds: gestaucht wäre es eine Linie.
                .assertHeightIsAtLeast(56.dp)
        }
        // Das letzte Feld ist nach dem Scrollen auch bedienbar.
        compose.onNodeWithTag("mode-model").performScrollTo().performTextReplacement("qwen3:8b")
        compose.onNodeWithTag("mode-model").assert(hasText("qwen3:8b"))
    }

    @Test fun ansageIstStabileLiveRegionUndWechseltBeimAbsendenNurDenText() {
        compose.setContent {
            ui.Themed(ui.env()) {
                LargeFont {
                    val draft = rememberModeDraft(neu)
                    Column {
                        ModeEditFields(draft)
                        ModeSaveButton(draft, neu) {}
                    }
                }
            }
        }
        compose.waitForIdle()

        val liveRegion = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)
        val before = compose.onNodeWithTag(MISSING_FIELDS_TAG, useUnmergedTree = true)
            .assert(liveRegion)
            .fetchSemanticsNode()
        assertNull("Vor dem Absenden ohne Ansage", before.config.getOrNull(SemanticsProperties.Text))

        compose.onNodeWithTag("mode-save").performClick()
        compose.waitForIdle()

        val after = compose.onNodeWithTag(MISSING_FIELDS_TAG, useUnmergedTree = true)
            .assert(liveRegion)
            .fetchSemanticsNode()
        assertEquals("Derselbe Knoten, nicht neu eingefügt", before.id, after.id)
        assertEquals(listOf(missingText), after.config.getOrNull(SemanticsProperties.Text)?.map { it.text })
    }
}
