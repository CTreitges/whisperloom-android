package com.chris.whisperloom.ui.home

import android.content.Context
import android.os.Looper
import android.provider.Settings
import android.service.quicksettings.Tile
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.Engine
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.R
import com.chris.whisperloom.a11y.KassePauseTest
import com.chris.whisperloom.a11y.PauseTileService
import com.chris.whisperloom.a11y.TextInserterAccessibilityService
import com.chris.whisperloom.ui.nav.NavState
import com.chris.whisperloom.ui.nav.Screen
import com.chris.whisperloom.ui.nav.SystemStatus
import com.chris.whisperloom.ui.settings.ButtonKeyboardScreen
import com.chris.whisperloom.ui.state.AppEnv
import com.chris.whisperloom.ui.state.LocalAppEnv
import com.chris.whisperloom.ui.state.PrefsState
import com.chris.whisperloom.ui.theme.WhisperLoomTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import org.robolectric.util.ReflectionHelpers

/**
 * FOLGE-HOME-STATUS: Statushinweise auf Startseite, Knopf-Seite und Kachel benennen den Zustand richtig.
 * (1) Ab API 33 ohne Benachrichtigungsrecht kein Banner auf den entfernten Einrichtungsschritt 6.
 * (2) Pause fuer andere Apps: Startseite und Knopf-Seite sagen "pausiert" mit Weg zurueck, nicht "Bedienungshilfe fehlt".
 * (3) Kachel: nie eingeschaltete Bedienungshilfe ist "aus", nicht "Pausiert".
 * (4) Der Wiedereinschalt-Hinweis sagt, dass der Kurzbefehl erst eingerichtet sein muss, und wo.
 *
 * Ueber die echten Bildschirme (Compose) und die echte Kachel (TileService), Zustand aus Prefs und SystemStatus.
 * Neue Texte stehen als Klartext im Test, damit derselbe Test auf der Basis ohne Fix uebersetzt (Rot-Lauf).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2400dp-xxhdpi", shadows = [KassePauseTest.ShadowDisableSelf::class])
class HomeStatusPauseTest {

    @get:Rule
    val compose = createComposeRule()

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private lateinit var prefs: Prefs

    @Before fun setUp() {
        ctx.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        prefs = Prefs(ctx)
        prefs.engine = Engine.ONLINE
        prefs.apiKey = "sk-test"
        prefs.tutorialSeen = true
        KassePauseTest.ShadowDisableSelf.calls = 0
    }

    private fun show(status: SystemStatus, screen: Screen): NavState {
        val env = AppEnv(PrefsState(prefs), status) { status }
        val nav = NavState(listOf(Screen.Home) + if (screen == Screen.Home) emptyList() else listOf(screen))
        compose.setContent {
            WhisperLoomTheme {
                CompositionLocalProvider(LocalAppEnv provides env) {
                    if (screen == Screen.Home) HomeScreen(nav) else ButtonKeyboardScreen(nav)
                }
            }
        }
        compose.waitForIdle()
        return nav
    }

    private fun text(id: Int) = ctx.getString(id)

    private fun startedAction(): String? = shadowOf(ctx as android.app.Application).nextStartedActivity?.action

    /** Pausiert: Mikrofon und Overlay da, Bedienungshilfe per Pause aus. */
    private val pausedStatus = SystemStatus(micGranted = true, canDrawOverlays = true, a11yRunning = false)

    @Test fun abApi33OhneBenachrichtigungKeinBannerAufDenEntferntenSchritt() {
        val status = SystemStatus(
            micGranted = true, canDrawOverlays = true, a11yRunning = true,
            notifNeeded = true, notifGranted = false,
        )
        show(status, Screen.Home)

        assertEquals(
            "kein Benachrichtigungs-Hinweis auf Home",
            0, compose.onAllNodesWithText("Benachrichtigung", substring = true).fetchSemanticsNodes().size,
        )
        compose.onNodeWithText(text(R.string.home_banner_title)).assertDoesNotExist()
    }

    @Test fun pauseZeigtStartseitePausiertMitWegZurueck() {
        prefs.bubbleEnabled = true
        prefs.kassePaused = true
        val nav = show(pausedStatus, Screen.Home)

        compose.onNodeWithText(text(R.string.home_blocked_a11y)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.home_banner_a11y)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.home_val_perms_a11y_missing)).assertDoesNotExist()
        compose.onNodeWithText("Mikrofon ✓ · Über Apps ✓ · Bedienungshilfe pausiert").assertExists()

        // Chip an der Hero-Karte: Weg zurueck = Bedienungshilfen-Einstellung (Zustimmung liegt schon vor).
        compose.onNodeWithText("Pausiert — wieder einschalten").performClick()
        compose.waitForIdle()
        assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, startedAction())
        assertEquals("kein Sprung in die Einrichtung", Screen.Home, nav.current)

        // Banner: gleicher Weg zurueck.
        compose.onNodeWithText("Wieder einschalten").performClick()
        compose.waitForIdle()
        assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, startedAction())
        assertEquals(Screen.Home, nav.current)
    }

    @Test fun ohnePauseMeldetStartseiteWeiterBedienungshilfeFehlt() {
        prefs.bubbleEnabled = true
        show(pausedStatus, Screen.Home)

        compose.onNodeWithText(text(R.string.home_blocked_a11y)).assertExists()
        compose.onNodeWithText(text(R.string.home_banner_a11y)).assertExists()
        compose.onNodeWithText("Pausiert", substring = true).assertDoesNotExist()
    }

    @Test fun pauseZeigtKnopfSeitePausiertStattFehlt() {
        prefs.bubbleEnabled = true
        prefs.kassePaused = true
        show(pausedStatus, Screen.ButtonKeyboard)

        compose.onNodeWithText(text(R.string.btn_set_needs_a11y)).assertDoesNotExist()
        compose.onNodeWithText("Pausiert — wieder ein unten bei „Pause für andere Apps“").performScrollTo().assertExists()
        compose.onNodeWithText("Pausiert — wieder ein oben bei „Pause für andere Apps“").performScrollTo().assertExists()
    }

    @Test fun kachelUnterscheidetAusUndPausiert() {
        val kachel = Robolectric.buildService(PauseTileService::class.java).create().get()

        // Bedienungshilfe nie eingeschaltet: aus, nicht "Pausiert".
        kachel.onStartListening()
        assertEquals(Tile.STATE_INACTIVE, kachel.qsTile.state)
        assertNotEquals(text(R.string.kasse_tile_paused), kachel.qsTile.subtitle)
        assertEquals("Aus — tippen öffnet die App", kachel.qsTile.subtitle)

        // Vom Nutzer pausiert: "Pausiert".
        prefs.kassePaused = true
        kachel.onStartListening()
        assertEquals(Tile.STATE_INACTIVE, kachel.qsTile.state)
        assertEquals(text(R.string.kasse_tile_paused), kachel.qsTile.subtitle)
    }

    @Test fun wiedereinschaltHinweisSagtWieManDenKurzbefehlEinrichtet() {
        val t = text(R.string.kasse_paused_hint)
        assertTrue("Kurzbefehl nur mit Vorbedingung: $t", "falls eingerichtet" in t)
        assertTrue("Weg zum Einrichten genannt: $t", "Bedienungshilfen › WhisperLoom" in t)
    }

    /**
     * Nacharbeit review-1: ab targetSdk 31 zeigt Android Text-Toasts nur zweizeilig. Der Toast nach dem Pausieren per
     * Kachel bleibt deshalb kurz (≈ 90 Zeichen) und nennt den Kurzbefehl nicht — dessen Vorbedingung passt nicht hinein,
     * sie steht im Hinweis in der App. Ueber die echte Kachel: laufende Bedienungshilfe, Tipp pausiert, Toast erscheint.
     */
    @Test fun kachelToastPasstInZweiZeilenUndVerschweigtKeineVorbedingung() {
        val a11y = Robolectric.buildService(TextInserterAccessibilityService::class.java).create()
        ReflectionHelpers.callInstanceMethod<Unit>(a11y.get(), "onServiceConnected")
        shadowOf(Looper.getMainLooper()).idle()
        try {
            val kachel = Robolectric.buildService(PauseTileService::class.java).create().get()
            kachel.onClick()
            assertEquals("Tipp hat pausiert", 1, KassePauseTest.ShadowDisableSelf.calls)
            val toast = ShadowToast.getTextOfLatestToast()
            assertTrue("Toast ≤ 90 Zeichen (2 Zeilen): ${toast.length} „$toast“", toast.length <= 90)
            assertFalse("Kurzbefehl ohne Vorbedingung im Toast: „$toast“", "Kurzbefehl" in toast)
        } finally {
            a11y.get().onUnbind(null)
            a11y.destroy()
        }
    }

    @Test fun pauseZeigtTextausgabePausiertMitWegZurueck() {
        prefs.bubbleEnabled = true
        prefs.kassePaused = true
        show(pausedStatus, Screen.ButtonKeyboard)

        compose.onNodeWithText(text(R.string.button_text_output_clip)).assertDoesNotExist()
        // Weg zurueck direkt in die Bedienungshilfen-Einstellung (Zustimmung liegt schon vor, kein Hinweis-Dialog).
        compose.onNodeWithText("Pausiert — wieder ein über „Pause für andere Apps“").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, startedAction())
    }
}
