package com.chris.whisperloom.a11y

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.TextView
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.Engine
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.R
import com.chris.whisperloom.ShareTranscribeActivity
import com.chris.whisperloom.ime.WhisperLoomInputMethodService
import com.chris.whisperloom.overlay.FloatingMicService
import com.chris.whisperloom.ui.nav.NavState
import com.chris.whisperloom.ui.nav.Screen
import com.chris.whisperloom.ui.nav.SystemStatus
import com.chris.whisperloom.ui.settings.ButtonKeyboardScreen
import com.chris.whisperloom.ui.state.AppEnv
import com.chris.whisperloom.ui.state.LocalAppEnv
import com.chris.whisperloom.ui.state.PrefsState
import com.chris.whisperloom.ui.theme.WhisperLoomTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAccessibilityService
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowTileService
import org.robolectric.util.ReflectionHelpers

/**
 * WA-KASSE-BUILD (H-KASSE Option A): Schalter und Kachel pausieren WhisperLoom fuer andere Apps — Knopf beenden ohne
 * Rechte-Entzug, Bedienungshilfe per disableSelf() aus; wieder ein nur durch den Nutzer. Je Bedrohung aus dem
 * Bedrohungsmodell der Probe ein Kriterium: (1) aktiver Dienst sichtbar -> disableSelf, (2) laufender Knopf mit
 * Overlay -> Bindung geloest und Dienst gestoppt, (3) Einschalten nur durch den Nutzer, (4) keine Knopf-Einstellung
 * geht verloren, (5) Tastatur und Teilen haengen nicht am Dienst.
 *
 * `disableSelf()` braucht die echte System-Verbindung; der Shadow zaehlt den Aufruf, die Wirkung (Dienst aus der
 * Einstellung gestrichen) zeigt die Pruef-App im Emulator.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [35],
    qualifiers = "w411dp-h2400dp-xxhdpi",
    shadows = [KassePauseTest.ShadowDisableSelf::class, KassePauseTest.ShadowTileRefresh::class],
)
class KassePauseTest {

    @Implements(AccessibilityService::class)
    class ShadowDisableSelf : ShadowAccessibilityService() {
        @Implementation
        fun disableSelf() {
            calls++
        }

        companion object {
            var calls = 0
        }
    }

    /** Zaehlt, wie oft die Kachel zum Neuzeichnen angestossen wird (System-Aufruf an die Statusleiste). */
    @Implements(TileService::class)
    class ShadowTileRefresh : ShadowTileService() {
        companion object {
            var calls = 0

            @JvmStatic
            @Implementation
            fun requestListeningState(context: Context, component: ComponentName) {
                if (component.className == PauseTileService::class.java.name) calls++
            }
        }
    }

    @get:Rule
    val compose = createComposeRule()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private var a11y: ServiceController<TextInserterAccessibilityService>? = null

    @Before fun aufbau() {
        sp().edit().clear().commit()
        ShadowDisableSelf.calls = 0
        ShadowTileRefresh.calls = 0
        ShadowSettings.setCanDrawOverlays(true)
    }

    @After fun abbau() {
        a11y?.destroy()
    }

    private fun sp() = app.getSharedPreferences("whisperloom", Context.MODE_PRIVATE)

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun gebunden() = shadowOf(app).boundServiceConnections.size

    /** Bedienungshilfe so, wie das System sie verbindet: onCreate, dann onServiceConnected. */
    private fun bedienungshilfeVerbinden() {
        val c = Robolectric.buildService(TextInserterAccessibilityService::class.java).create()
        a11y = c
        ReflectionHelpers.callInstanceMethod<Unit>(c.get(), "onServiceConnected")
        idle()
    }

    /** Was Android nach disableSelf() tut: Verbindung loesen, Dienst zerstoeren. */
    private fun systemTrenntDieBedienungshilfe() {
        a11y!!.get().onUnbind(null)
        a11y!!.destroy()
        a11y = null
    }

    private fun gestoppterDienst(): ComponentName? = shadowOf(app).nextStoppedService?.component

    @Test fun pauseBeendetKnopfUndSchaltetBedienungshilfeAus() {
        Prefs(app).bubbleEnabled = true
        bedienungshilfeVerbinden()
        assertEquals("vorher: Knopf gebunden", 1, gebunden())

        assertTrue(TextInserterAccessibilityService.pause())

        assertEquals("Bedrohung 1: disableSelf() genau einmal", 1, ShadowDisableSelf.calls)
        assertEquals("Bedrohung 2: Knopf-Bindung geloest", 0, gebunden())
        assertEquals("Bedrohung 2: Knopf-Dienst gestoppt", FloatingMicService::class.java.name, gestoppterDienst()?.className)
        assertFalse(TextInserterAccessibilityService.isRunning())
        assertNull("kein Fenster-Token mehr fuer den Knopf", TextInserterAccessibilityService.overlayWindowManager())
        assertTrue(Prefs(app).kassePaused)
        assertTrue("Overlay-Recht nicht angefasst (kein Rechte-Entzug)", Settings.canDrawOverlays(app))

        // Ein spaetes Ereignis der alten Verbindung bindet den Knopf nicht wieder an.
        ReflectionHelpers.callInstanceMethod<Unit>(a11y!!.get(), "syncBubble")
        assertEquals(0, gebunden())
    }

    @Test fun ohneLaufendeBedienungshilfeKeinePause() {
        assertFalse(TextInserterAccessibilityService.pause())
        assertEquals(0, ShadowDisableSelf.calls)
        assertFalse("nichts geschrieben", sp().contains(Prefs.KEY_KASSE_PAUSED))
    }

    @Test fun wiedereinschaltenBeendetPauseUndBindetKnopf() {
        Prefs(app).bubbleEnabled = true
        bedienungshilfeVerbinden()
        TextInserterAccessibilityService.pause()
        systemTrenntDieBedienungshilfe()
        assertTrue(KassePause.isPaused(Prefs(app).kassePaused, TextInserterAccessibilityService.isRunning()))

        // Bedrohung 3: einschalten kann nur der Nutzer (Einstellungen oder Kurzbefehl); dann verbindet Android neu.
        bedienungshilfeVerbinden()
        assertFalse("Pause vorbei", Prefs(app).kassePaused)
        assertFalse(KassePause.isPaused(Prefs(app).kassePaused, TextInserterAccessibilityService.isRunning()))
        assertEquals("Knopf wieder gebunden, ohne App-Start", 1, gebunden())
        assertEquals("kein weiteres disableSelf beim Verbinden", 1, ShadowDisableSelf.calls)
    }

    @Test fun pauseVerliertKeineKnopfEinstellung() {
        sp().edit()
            .putInt(Prefs.KEY_PREFS_VERSION, Prefs.PREFS_VERSION)
            .putBoolean("welcome_seen", true)
            .putBoolean(Prefs.KEY_BUBBLE_ENABLED, true)
            .putBoolean(Prefs.KEY_BUBBLE_UNKNOWN_FIELDS, true)
            .putBoolean("trailing_space", false)
            .putInt("float_x", 111)
            .putInt("float_y", 222)
            .putString("engine", "online")
            .commit()
        bedienungshilfeVerbinden()
        val vorher = sp().all.toMap() - Prefs.KEY_KASSE_PAUSED

        TextInserterAccessibilityService.pause()
        systemTrenntDieBedienungshilfe()
        val pausiert = sp().all.toMap()
        assertEquals("Bedrohung 4: nur der neue Schluessel kommt dazu", vorher, pausiert - Prefs.KEY_KASSE_PAUSED)
        assertEquals(true, pausiert[Prefs.KEY_KASSE_PAUSED])

        bedienungshilfeVerbinden()
        assertEquals("nach Wiedereinschalten alles wie vorher", vorher, sp().all.toMap() - Prefs.KEY_KASSE_PAUSED)
        assertTrue(Prefs(app).bubbleEnabled)
    }

    @Test fun tastaturUndTeilenLaufenBeiPausiertemDienst() {
        bedienungshilfeVerbinden()
        TextInserterAccessibilityService.pause()
        systemTrenntDieBedienungshilfe()
        assertFalse(TextInserterAccessibilityService.isRunning())

        // Bedrohung 5: Diktat-Tastatur ist eingerichtet und diktierbereit, ohne Bedienungshilfe.
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        Prefs(app).apply {
            engine = Engine.ONLINE
            sttProviderId = "custom"
            apiBaseUrl = "http://127.0.0.1:1/v1"
        }
        val ime = Robolectric.buildService(WhisperLoomInputMethodService::class.java).create().get()
        val status = ime.onCreateInputView().findViewById<TextView>(R.id.status)
        assertEquals(app.getString(R.string.kb_hint_hold), status.text.toString())

        // Teilen-Weg: die Teilen-Activity nimmt Audio weiter an und startet ohne Bedienungshilfe.
        val share = Intent(Intent.ACTION_SEND).setType("audio/ogg")
        val ziele = app.packageManager.queryIntentActivities(share, 0).map { it.activityInfo.name }
        assertTrue(ShareTranscribeActivity::class.java.name in ziele)
        val activity = Robolectric.buildActivity(ShareTranscribeActivity::class.java, share).setup().get()
        assertFalse("Teilen-Activity laeuft", activity.isDestroyed)
    }

    /** Emulator-Fund: nach dem Wiedereinschalten per Kurzbefehl zeigte die Kachel kurz noch "Pausiert". */
    @Test fun kachelZeigtZustandPausiertPerTippUndWirdBeiJedemWechselAngestossen() {
        Prefs(app).bubbleEnabled = true
        bedienungshilfeVerbinden()
        assertEquals("Verbinden stoesst die Kachel an", 1, ShadowTileRefresh.calls)

        val kachel = Robolectric.buildService(PauseTileService::class.java).create().get()
        kachel.onStartListening()
        assertEquals(Tile.STATE_ACTIVE, kachel.qsTile.state)
        assertEquals(app.getString(R.string.kasse_tile_active), kachel.qsTile.subtitle)

        kachel.onClick()
        assertEquals("Tipp auf die aktive Kachel pausiert", 1, ShadowDisableSelf.calls)
        assertEquals(0, gebunden())
        assertEquals(Tile.STATE_INACTIVE, kachel.qsTile.state)
        assertEquals(app.getString(R.string.kasse_tile_paused), kachel.qsTile.subtitle)

        systemTrenntDieBedienungshilfe()
        assertEquals("Trennen stoesst die Kachel an", 2, ShadowTileRefresh.calls)
        bedienungshilfeVerbinden()
        assertEquals("Wiedereinschalten stoesst die Kachel an", 3, ShadowTileRefresh.calls)
        kachel.onStartListening()
        assertEquals(Tile.STATE_ACTIVE, kachel.qsTile.state)
    }

    @Test fun kachelEntscheidetNachZustand() {
        assertEquals(KassePause.TileAction.PAUSE, KassePause.tileAction(a11yRunning = true, pausedPref = false))
        assertEquals(KassePause.TileAction.PAUSE, KassePause.tileAction(a11yRunning = true, pausedPref = true))
        assertEquals(KassePause.TileAction.OPEN_A11Y_SETTINGS, KassePause.tileAction(a11yRunning = false, pausedPref = true))
        // Nie eingeschaltet: erst in die App, wo der Hinweis mit Zustimmung kommt (Play-Pflicht).
        assertEquals(KassePause.TileAction.OPEN_APP, KassePause.tileAction(a11yRunning = false, pausedPref = false))
    }

    @Test fun schalterAufDerSeitePausiertUndZeigtWiedereinschaltHinweis() {
        Prefs(app).bubbleEnabled = true
        bedienungshilfeVerbinden()
        val prefs = Prefs(app)
        val reader = { SystemStatus(micGranted = true, canDrawOverlays = true, a11yRunning = TextInserterAccessibilityService.isRunning()) }
        val env = AppEnv(PrefsState(prefs), reader(), reader)
        compose.setContent {
            WhisperLoomTheme {
                CompositionLocalProvider(LocalAppEnv provides env) {
                    ButtonKeyboardScreen(NavState(listOf(Screen.Home, Screen.ButtonKeyboard)))
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText(app.getString(R.string.kasse_switch)).performScrollTo().assertIsOff().performClick()
        compose.waitForIdle()
        idle()
        assertEquals(1, ShadowDisableSelf.calls)
        assertEquals(0, gebunden())
        compose.onNodeWithText(app.getString(R.string.kasse_switch)).assertIsOn()
        compose.onNodeWithText(app.getString(R.string.kasse_paused_hint)).assertExists()
        compose.onNodeWithText(app.getString(R.string.kasse_limits)).assertExists()

        // Aus = zur Bedienungshilfen-Einstellung; selbst einschalten kann WhisperLoom nicht.
        compose.onNodeWithText(app.getString(R.string.kasse_switch)).performClick()
        compose.waitForIdle()
        assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, shadowOf(app).nextStartedActivity?.action)
        assertEquals("kein zweites disableSelf", 1, ShadowDisableSelf.calls)
    }
}
