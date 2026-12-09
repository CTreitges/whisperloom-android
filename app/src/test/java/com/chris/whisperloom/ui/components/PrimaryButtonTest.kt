package com.chris.whisperloom.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import com.chris.whisperloom.ui.theme.WhisperLoomTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * WA-FIXES R1: der Hero-Knopf auf Home schnitt bei 200 % Schrift die zweite Zeile ab („Mikro-Knopf
 * beenden“), weil [PrimaryButton] eine feste Hoehe hatte. Jetzt ist die Hoehe eine Mindesthoehe.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class PrimaryButtonTest {

    @get:Rule
    val compose = createComposeRule()

    private fun show(fontScale: Float, text: String) {
        compose.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale)) {
                WhisperLoomTheme {
                    // Breite wie die Hero-Karte auf einem schmalen Handy (411 dp minus Raender).
                    Box(Modifier.width(300.dp)) {
                        PrimaryButton(
                            text = text,
                            onClick = {},
                            height = 64.dp,
                            textStyle = HeroLabelStyle,
                            modifier = Modifier.testTag("hero"),
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    @Test fun beiDoppelterSchriftWaechstDerKnopfMitDemText() {
        // Robolectric misst Glyphen nicht echt und bricht daher nicht nach Breite um; der Zeilenumbruch
        // erzwingt die zweite Zeile wie auf dem Geraet bei 200 % (Emulator-Bild R1).
        show(2f, "Mikro-Knopf\nbeenden")
        val h = compose.onNodeWithTag("hero").getUnclippedBoundsInRoot().height
        assertTrue("Knopf muss wachsen statt abzuschneiden, war $h", h > 64.dp)
    }

    @Test fun beiNormalerSchriftBleibtDieMindesthoehe() {
        show(1f, "Starten")
        val h = compose.onNodeWithTag("hero").getUnclippedBoundsInRoot().height
        assertTrue("Mindesthoehe 64 dp, war $h", h >= 64.dp && h < 72.dp)
    }
}
