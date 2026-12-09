package com.chris.whisperloom.overlay

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.os.Looper
import android.view.WindowManager
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.a11y.FieldFocus
import com.chris.whisperloom.a11y.FieldKey
import com.chris.whisperloom.a11y.TextInserterAccessibilityService
import com.chris.whisperloom.ui.home.HomeScreen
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
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowWindowManagerImpl
import org.robolectric.util.ReflectionHelpers

/**
 * WA-BTN-SETTING: Der schwebende Knopf ist eine Einstellung auf der Seite Knopf & Tastatur, ohne
 * Vordergrunddienst. Geprueft ueber die echte Seite und den echten Start-Weg: Schalter -> Prefs ->
 * Horcher der Bedienungshilfe -> bindService(FloatingMicService). Dazu die Uebernahme des
 * Vorbestands und: ruhend steht keine Benachrichtigung der App in der Leiste.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2400dp-xxhdpi")
class BubbleSettingTest {

    @get:Rule
    val compose = createComposeRule()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val ready = SystemStatus(micGranted = true, canDrawOverlays = true, a11yRunning = true)

    private var a11y: ServiceController<TextInserterAccessibilityService>? = null
    private var bubble: ServiceController<FloatingMicService>? = null

    @Before fun aufbau() {
        sp().edit().clear().commit()
        ShadowSettings.setCanDrawOverlays(true)
    }

    @After fun abbau() {
        ShadowRejectingWindowManager.rejectA11yOverlay = false
        bubble?.destroy()
        a11y?.destroy()
    }

    private fun sp() = app.getSharedPreferences("whisperloom", Context.MODE_PRIVATE)

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** Bedienungshilfe so, wie das System sie verbindet: onCreate, dann onServiceConnected. */
    private fun bedienungshilfeVerbinden() {
        val c = Robolectric.buildService(TextInserterAccessibilityService::class.java).create()
        a11y = c
        ReflectionHelpers.callInstanceMethod<Unit>(c.get(), "onServiceConnected")
        idle()
    }

    /** Robolectric nimmt geloeste Verbindungen aus der Liste: ihre Groesse = gerade gebunden. */
    private fun gebunden() = shadowOf(app).boundServiceConnections.size

    private fun seite(prefs: Prefs, content: @androidx.compose.runtime.Composable (NavState) -> Unit): NavState {
        val nav = NavState(listOf(Screen.Home, Screen.ButtonKeyboard))
        val env = AppEnv(PrefsState(prefs), ready) { ready }
        compose.setContent { WhisperLoomTheme { CompositionLocalProvider(LocalAppEnv provides env) { content(nav) } } }
        compose.waitForIdle()
        return nav
    }

    /** Das System erzeugt den gebundenen Dienst; hier wie in den FloatingMic*-Tests per Robolectric. */
    private fun knopfDienstAnlegen(): FloatingMicService {
        val c = Robolectric.buildService(FloatingMicService::class.java).create()
        bubble = c
        return c.get()
    }

    /** Knopf-Fenster; angelegt ueber den WindowManager der Bedienungshilfe (falls verbunden) bzw. des Dienstes. */
    private fun overlayFenster(service: FloatingMicService): List<WindowManager.LayoutParams> {
        val managers = listOfNotNull(
            TextInserterAccessibilityService.overlayWindowManager(),
            service.getSystemService(Context.WINDOW_SERVICE) as WindowManager,
        )
        return managers.flatMap { (Shadow.extract(it) as ShadowWindowManagerImpl).views }.distinct()
            .map { it.layoutParams as WindowManager.LayoutParams }
            .filter { it.title == FloatingMicService.WINDOW_TITLE }
    }

    @Test fun schalterAufDerSeiteBindetUndLoestDenKnopf() {
        val prefs = Prefs(app)
        bedienungshilfeVerbinden()
        seite(prefs) { ButtonKeyboardScreen(it) }
        assertEquals("aus: die Bedienungshilfe bindet keinen Knopf", 0, gebunden())

        compose.onNodeWithText("Knopf am Textfeld zeigen").assertIsOff().performClick()
        compose.waitForIdle()
        idle()
        assertTrue(Prefs(app).bubbleEnabled)
        assertEquals("an: die Bedienungshilfe bindet den Knopf-Dienst", 1, gebunden())
        val fenster = overlayFenster(knopfDienstAnlegen())
        assertEquals(1, fenster.size)
        assertEquals(
            "Overlay der Bedienungshilfe: keine System-Benachrichtigung 'ueber anderen Apps'",
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, fenster.single().type,
        )
        assertTrue(FloatingMicService.isRunning)

        compose.onNodeWithText("Knopf am Textfeld zeigen").assertIsOn().performClick()
        compose.waitForIdle()
        idle()
        assertFalse(Prefs(app).bubbleEnabled)
        assertEquals("aus: gebunden wird wieder geloest", 0, gebunden())
    }

    @Test fun ohneEinstellungOderOverlayRechtKeinOverlay() {
        bedienungshilfeVerbinden()
        // Fensterwechsel (wie beim Oeffnen einer App) prueft erneut — ohne Einstellung bleibt es bei 0.
        ReflectionHelpers.callInstanceMethod<Unit>(a11y!!.get(), "syncBubble")
        assertEquals(0, gebunden())

        ShadowSettings.setCanDrawOverlays(false)
        Prefs(app).bubbleEnabled = true
        idle()
        assertEquals("ohne Overlay-Recht kein Knopf", 0, gebunden())

        ShadowSettings.setCanDrawOverlays(true)
        ReflectionHelpers.callInstanceMethod<Unit>(a11y!!.get(), "syncBubble")
        assertEquals("Recht nachgereicht: beim naechsten Fensterwechsel gebunden", 1, gebunden())
    }

    @Test fun bedienungshilfeAusLoestDenKnopf() {
        Prefs(app).bubbleEnabled = true
        bedienungshilfeVerbinden()
        assertEquals(1, gebunden())
        a11y!!.destroy()
        a11y = null
        assertEquals(0, gebunden())
    }

    /**
     * K3: Beim Neu-Binden (Bedienungshilfen-Liste umgeschaltet, Update) lehnt Android das Knopf-Fenster ab, weil das
     * Token der Bedienungshilfe schon verworfen ist. Frueher: Absturz in onCreate, Android fuehrt die Bedienungshilfe als
     * abgestuerzt, Knopf in keiner App. Jetzt: Knopf bleibt aus, die naechste Verbindung legt ihn an.
     */
    @Config(shadows = [ShadowRejectingWindowManager::class])
    @Test fun abgelehntesTokenBeimNeuBindenKeinAbsturzNaechsteVerbindungLegtAn() {
        Prefs(app).bubbleEnabled = true
        bedienungshilfeVerbinden()
        ShadowRejectingWindowManager.rejectA11yOverlay = true

        val service = knopfDienstAnlegen() // ohne Fix: BadTokenException aus onCreate
        idle()
        assertTrue("kein Fenster angelegt", overlayFenster(service).isEmpty())
        assertFalse("Knopf meldet sich nicht als laufend", FloatingMicService.isRunning)

        // Android verbindet die Bedienungshilfe neu, das neue Token gilt.
        ShadowRejectingWindowManager.rejectA11yOverlay = false
        a11y!!.get().onUnbind(null)
        a11y!!.destroy()
        bedienungshilfeVerbinden()
        assertEquals(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, overlayFenster(service).single().type)
        assertTrue(FloatingMicService.isRunning)
    }

    /** K3: Nach onUnbind gibt die Bedienungshilfe ihr (ungueltiges) Token nicht mehr heraus und bindet nicht neu. */
    @Test fun nachOnUnbindKeinAltesTokenUndKeinNeuBinden() {
        Prefs(app).bubbleEnabled = true
        bedienungshilfeVerbinden()
        assertEquals(1, gebunden())
        val alt = a11y!!.get()

        alt.onUnbind(null)
        assertNull("kein WindowManager mit verworfenem Token", TextInserterAccessibilityService.overlayWindowManager())
        assertEquals("Knopf-Bindung geloest", 0, gebunden())
        // Ein spaetes Ereignis der alten Verbindung bindet den Knopf nicht wieder an.
        ReflectionHelpers.callInstanceMethod<Unit>(alt, "syncBubble")
        assertEquals(0, gebunden())
    }

    @Test fun vorbestandKnopfAnWirdUebernommenUndUebrigePrefsBleiben() {
        // Bestandsnutzer der Vorversion: Prefs schon auf dem aktuellen Migrationsstand.
        sp().edit()
            .putInt(Prefs.KEY_PREFS_VERSION, Prefs.PREFS_VERSION)
            .putBoolean("welcome_seen", true)
            .putBoolean("trailing_space", false)
            .putInt("float_x", 111)
            .putString("engine", "online")
            .commit()
        val vorher = sp().all.toMap()

        assertTrue("Einrichtung durch, Knopf-Schritt nicht uebersprungen -> an", Prefs(app).bubbleEnabled)
        val nachher = sp().all.toMap()
        assertEquals("nur der neue Schluessel kommt dazu", vorher, nachher - Prefs.KEY_BUBBLE_ENABLED)
        assertEquals(true, nachher[Prefs.KEY_BUBBLE_ENABLED])
    }

    @Test fun vorbestandKnopfAusWirdUebernommenUndUebrigePrefsBleiben() {
        sp().edit()
            .putInt(Prefs.KEY_PREFS_VERSION, Prefs.PREFS_VERSION)
            .putBoolean("welcome_seen", true)
            .putBoolean("overlay_skipped", true)
            .putInt("float_y", 222)
            .commit()
        val vorher = sp().all.toMap()

        assertFalse("Knopf-Schritt uebersprungen -> aus", Prefs(app).bubbleEnabled)
        val nachher = sp().all.toMap()
        assertEquals(vorher, nachher - Prefs.KEY_BUBBLE_ENABLED)
        assertEquals(false, nachher[Prefs.KEY_BUBBLE_ENABLED])
    }

    @Test fun gesetzteEinstellungWirdNichtUeberschrieben() {
        sp().edit().putBoolean("welcome_seen", true).putBoolean(Prefs.KEY_BUBBLE_ENABLED, false).commit()
        assertFalse(Prefs(app).bubbleEnabled)
        assertFalse(Prefs(app).bubbleEnabled)
    }

    @Test fun neuinstallationStartetAus() {
        assertFalse(Prefs(app).bubbleEnabled)
    }

    @Test fun ruhendKeineBenachrichtigungDerApp() {
        Prefs(app).bubbleEnabled = true
        bedienungshilfeVerbinden()
        val service = knopfDienstAnlegen()
        FloatingMicService.focusChanged(FieldFocus(FieldKey(windowId = 7, nodeId = 101), password = false, keyboardOpen = true))
        idle()
        assertEquals(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, overlayFenster(service).single().type)
        val nm = app.getSystemService(NotificationManager::class.java)
        assertTrue("ruhend keine Benachrichtigung", shadowOf(nm).allNotifications.isEmpty())
        assertNull("kein Vordergrunddienst", shadowOf(service).lastForegroundNotification)
    }

    @Test fun homeSchaltetNichtSondernFuehrtZurEinstellung() {
        val prefs = Prefs(app)
        val nav = seite(prefs) { HomeScreen(it) }
        compose.onNodeWithText("Aus — einschalten unter Knopf & Tastatur").assertExists()
        compose.onNodeWithText("Knopf-Einstellungen").performClick()
        compose.waitForIdle()
        assertEquals(Screen.ButtonKeyboard, nav.current)
        assertFalse("das grosse Feld schaltet den Knopf nicht", Prefs(app).bubbleEnabled)
        assertNull("und startet keinen Dienst", shadowOf(app).nextStartedService)
    }
}
