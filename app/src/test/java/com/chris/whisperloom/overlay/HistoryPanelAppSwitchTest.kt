package com.chris.whisperloom.overlay

import android.app.Application
import android.app.KeyguardManager
import android.content.ClipboardManager
import android.content.Context
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.R
import com.chris.whisperloom.a11y.TextInserterAccessibilityService
import com.chris.whisperloom.history.History
import com.chris.whisperloom.history.HistoryEntry
import com.chris.whisperloom.history.HistorySource
import com.chris.whisperloom.history.HistoryVersion
import com.chris.whisperloom.history.Processing
import com.chris.whisperloom.llm.OfflineRefineFixture
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowAccessibilityWindowInfo
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowWindowManagerImpl
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.time.Duration

/**
 * Nachtrag H-PANEL (WA-BTN-HISTORY): Das Verlaufs-Fenster schliesst, sobald eine andere App nach vorn kommt —
 * auch ohne Textfeld und ohne Fokus-Meldung (Activity-Start aus Benachrichtigung, Link, Anruf). Ueber die echte
 * Ereignis-Naht: AccessibilityEvents an die verbundene Bedienungshilfe, Fensterliste wie das System sie liefert;
 * geoeffnet per Doppeltipp an der echten Touch-Naht des Knopfs. Eigene Fenster, Tastatur und System-Fenster
 * (Zwischenablage-Hinweis beim Kopieren) schliessen nicht; Kopieren geht weiter.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HistoryPanelAppSwitchTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val fixture = OfflineRefineFixture(app)
    private lateinit var a11y: ServiceController<TextInserterAccessibilityService>
    private lateinit var bubble: ServiceController<FloatingMicService>

    private val chat = "com.example.chat"
    private val einstellungen = "com.android.settings"

    @Before fun aufbau() {
        fixture.setUp()
        History.clear(app)
        ShadowSettings.setCanDrawOverlays(true)
        // Bedienungshilfe so, wie das System sie verbindet; vorn die Chat-App mit ihrem Feld.
        a11y = Robolectric.buildService(TextInserterAccessibilityService::class.java).create()
        fenster(appFenster(chat, active = true))
        ReflectionHelpers.callInstanceMethod<Unit>(a11y.get(), "onServiceConnected")
        bubble = Robolectric.buildService(FloatingMicService::class.java).create()
        idle()
    }

    @After fun abbau() {
        bubble.destroy()
        a11y.destroy()
        fixture.tearDown()
        History.clear(app)
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** Fensterliste der Bedienungshilfe, oberstes zuerst (wie getWindows). */
    private fun fenster(vararg w: AccessibilityWindowInfo) = shadowOf(a11y.get()).setWindows(w.toList())

    private fun appFenster(pkg: String, active: Boolean = false, id: Int? = null) =
        window(AccessibilityWindowInfo.TYPE_APPLICATION, pkg, active, id = id)

    private fun window(type: Int, pkg: String?, active: Boolean = false, pip: Boolean = false, id: Int? = null): AccessibilityWindowInfo {
        val w = AccessibilityWindowInfo.obtain()
        val s = Shadow.extract<ShadowAccessibilityWindowInfo>(w)
        s.setType(type)
        s.setActive(active)
        s.setPictureInPicture(pip)
        id?.let { s.setId(it) }
        // pkg null: App ohne lesbaren Wurzelknoten (z. B. Ansicht als accessibilityDataSensitive markiert)
        if (pkg != null) s.setRoot(AccessibilityNodeInfo().apply { packageName = pkg })
        return w
    }

    /** App-Fenster, dessen Wurzelknoten die Bedienungshilfe nicht lesen kann: Paket unbekannt. */
    private fun appFensterOhneWurzel(id: Int, active: Boolean = false) =
        window(AccessibilityWindowInfo.TYPE_APPLICATION, null, active, id = id)

    /** Ereignis an die echte Bedienungshilfe, danach laufen die Meldungen an den Knopf. */
    private fun ereignis(type: Int) {
        a11y.get().onAccessibilityEvent(AccessibilityEvent(type))
        idle()
    }

    private fun views(): List<View> =
        Shadow.extract<ShadowWindowManagerImpl>(bubble.get().getSystemService(Context.WINDOW_SERVICE)).views

    private fun panelWindow(): View? = views().firstOrNull { it.tag == HistoryPanel.WINDOW_TITLE }

    private fun panelOffen(): Boolean = bubble.get().history.isShown && panelWindow() != null

    private fun knopf(): View = views().single {
        (it.layoutParams as WindowManager.LayoutParams).title == FloatingMicService.WINDOW_TITLE
    }.findViewById(R.id.bubble)

    private var downAt = 0L

    private fun touch(target: View, action: Int, at: Long) {
        if (action == MotionEvent.ACTION_DOWN) downAt = at
        val e = MotionEvent.obtain(downAt, at, action, 10f, 10f, 0)
        target.dispatchTouchEvent(e)
        e.recycle()
    }

    /** Doppeltipp aus der Ruhe (Abstaende wie BubbleHistoryGestureTest). */
    private fun oeffnen() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        val b = knopf()
        val t = SystemClock.uptimeMillis()
        touch(b, MotionEvent.ACTION_DOWN, t)
        touch(b, MotionEvent.ACTION_UP, t + 50)
        touch(b, MotionEvent.ACTION_DOWN, t + 250)
        touch(b, MotionEvent.ACTION_UP, t + 300)
        idle()
        assertTrue("Doppeltipp hat das Panel nicht geoeffnet", panelOffen())
    }

    private fun assertGeschlossen(grund: String) {
        assertFalse("$grund: Panel noch offen", panelOffen())
        assertNull("$grund: Panel-Fenster haengt noch", panelWindow())
    }

    private fun assertOffen(grund: String) = assertTrue("$grund: Panel schloss sich", panelOffen())

    /** Das eigene Panel liegt als Overlay ueber der App (nimmt den Fokus). */
    private fun eigenesOverlay() = window(AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY, app.packageName, active = true)

    @Test fun activityStartEinerFremdenAppOhneTextfeldSchliesst() {
        oeffnen()
        // am start Einstellungen: neues App-Fenster vorn, kein Eingabefeld, kein Fokus-Ereignis
        fenster(eigenesOverlay(), appFenster(einstellungen, active = true), appFenster(chat))
        ereignis(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
        assertGeschlossen("Einstellungen per Activity-Start vorn")
    }

    @Test fun fensterwechselOhneZustandsmeldungSchliesst() {
        oeffnen()
        // Nur TYPE_WINDOWS_CHANGED (z. B. App-Wechsel per Geste, Vollbild-Anruf), kein STATE_CHANGED
        fenster(eigenesOverlay(), appFenster("com.example.dialer"))
        ereignis(AccessibilityEvent.TYPE_WINDOWS_CHANGED)
        assertGeschlossen("andere App nach Fensterwechsel")
    }

    @Test fun eigeneFensterTastaturUndSystemFensterSchliessenNicht() {
        oeffnen()
        fenster(eigenesOverlay(), appFenster(chat))
        ereignis(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
        assertOffen("eigenes Overlay vorn")

        // Zwischenablage-Hinweis (System) und Tastatur ueber der Chat-App
        fenster(
            window(AccessibilityWindowInfo.TYPE_SYSTEM, "com.android.systemui"),
            window(AccessibilityWindowInfo.TYPE_INPUT_METHOD, "com.example.keyboard"),
            eigenesOverlay(),
            appFenster(chat),
        )
        ereignis(AccessibilityEvent.TYPE_WINDOWS_CHANGED)
        assertOffen("System-Fenster und Tastatur")

        // Die eigene App kommt nach vorn
        fenster(eigenesOverlay(), appFenster(app.packageName, active = true), appFenster(chat))
        ereignis(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
        assertOffen("eigene App vorn")
    }

    @Test fun homeUndSperreSchliessenWieBisher() {
        oeffnen()
        fenster(appFenster("com.android.launcher3", active = true))
        ereignis(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
        assertGeschlossen("Startbildschirm vorn")

        fenster(appFenster(chat, active = true))
        ereignis(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
        oeffnen()
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(true)
        ereignis(AccessibilityEvent.TYPE_WINDOWS_CHANGED)
        assertGeschlossen("Geraet gesperrt")
    }

    // --- Nachbarwege (Kompass 01a25905): Benachrichtigung, Link, Split-Screen, Bild-im-Bild ---------------

    private val mail = "com.example.mail"
    private val browser = "com.example.browser"

    @Test fun benachrichtigungsTippSchliesst() {
        oeffnen()
        // Benachrichtigungsleiste (System) heruntergezogen: die Chat-App bleibt die vordere App, das Panel bleibt
        fenster(eigenesOverlay(), window(AccessibilityWindowInfo.TYPE_SYSTEM, "com.android.systemui"), appFenster(chat))
        ereignis(AccessibilityEvent.TYPE_WINDOWS_CHANGED)
        assertOffen("Benachrichtigungsleiste offen")
        // Tipp auf die Mail-Benachrichtigung: Leiste zu, Mail-App per Activity-Start oben (das Panel behaelt den Fokus)
        fenster(eigenesOverlay(), appFenster(mail), appFenster(chat))
        ereignis(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
        assertGeschlossen("Mail-App aus der Benachrichtigung")
    }

    @Test fun linkInAndererAppSchliesst() {
        oeffnen()
        // Link aus der Chat-App: Browser (oder Custom Tab eines fremden Pakets) liegt vorn; nur Fensterwechsel
        fenster(eigenesOverlay(), appFenster(browser), appFenster(chat))
        ereignis(AccessibilityEvent.TYPE_WINDOWS_CHANGED)
        assertGeschlossen("Browser per Link vorn")
    }

    @Test fun splitScreenSchliesstErstBeiWechselInsAndereFenster() {
        // Zwei Apps nebeneinander, die Chat-App aktiv
        fenster(appFenster(chat, active = true), appFenster(browser))
        ereignis(AccessibilityEvent.TYPE_WINDOWS_CHANGED)
        oeffnen()
        // Panel nimmt den Fokus: keine App aktiv, die Chat-App liegt oben
        fenster(eigenesOverlay(), appFenster(chat), appFenster(browser))
        ereignis(AccessibilityEvent.TYPE_WINDOWS_CHANGED)
        assertOffen("Split-Screen, Chat-App weiter oben")

        // Activity-Start in der anderen Haelfte: sie liegt jetzt oben (ein Tipp dort schliesst schon per ACTION_OUTSIDE)
        fenster(eigenesOverlay(), appFenster(browser), appFenster(chat))
        ereignis(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
        assertGeschlossen("andere Split-Screen-Haelfte aktiv")
    }

    @Test fun bildImBildFremderAppSchliesstNicht() {
        oeffnen()
        // Video einer fremden App im Bild-im-Bild ueber allem, auch aktiv (angetippt): kein App-Wechsel
        fenster(
            window(AccessibilityWindowInfo.TYPE_APPLICATION, "com.example.video", active = true, pip = true),
            eigenesOverlay(),
            appFenster(chat),
        )
        ereignis(AccessibilityEvent.TYPE_WINDOWS_CHANGED)
        assertOffen("Bild-im-Bild einer fremden App")
        // Die Video-App kommt aus dem Bild-im-Bild in den Vollbildmodus
        fenster(eigenesOverlay(), appFenster("com.example.video"), appFenster(chat))
        ereignis(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
        assertGeschlossen("Video-App im Vollbild")
    }

    // --- Restluecken aus dem Review (Kompass 01a25905): Paket der vorderen App unbekannt ---------------------

    @Test fun appOhneLesbareWurzelVornSchliesst() {
        oeffnen()
        // Banking-App o. ae. per Benachrichtigung vorn; ihr Wurzelknoten ist fuer die Bedienungshilfe nicht lesbar
        fenster(eigenesOverlay(), appFensterOhneWurzel(id = 41), appFenster(chat))
        ereignis(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
        assertGeschlossen("App ohne lesbare Wurzel vorn")
    }

    @Test fun geoeffnetInAppOhneLesbareWurzelSchliesstBeiFremderApp() {
        // Panel in einer App ohne lesbare Wurzel geoeffnet: das Paket ist beim Oeffnen unbekannt
        fenster(appFensterOhneWurzel(id = 41, active = true))
        ereignis(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
        oeffnen()
        fenster(eigenesOverlay(), appFensterOhneWurzel(id = 41))
        ereignis(AccessibilityEvent.TYPE_WINDOWS_CHANGED)
        assertOffen("dieselbe App bleibt vorn")
        // Tipp auf eine Mail-Benachrichtigung: die erste fremde App darf nicht als Ausgangs-App gelten
        fenster(eigenesOverlay(), appFenster(mail), appFensterOhneWurzel(id = 41))
        ereignis(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
        assertGeschlossen("Mail-App nach Oeffnen in App ohne lesbare Wurzel")
    }

    @Test fun wurzelKurzNichtLesbarInDerselbenAppSchliesstNicht() {
        fenster(appFenster(chat, active = true, id = 7))
        ereignis(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
        oeffnen()
        fenster(eigenesOverlay(), appFenster(chat, id = 7))
        ereignis(AccessibilityEvent.TYPE_WINDOWS_CHANGED)
        // Dasselbe App-Fenster, die Wurzel ist einen Moment nicht lesbar (App beschaeftigt): keine andere App
        fenster(eigenesOverlay(), appFensterOhneWurzel(id = 7))
        ereignis(AccessibilityEvent.TYPE_WINDOWS_CHANGED)
        assertOffen("Wurzel derselben App kurz nicht lesbar")
        // Ein anderes Fenster ohne lesbare Wurzel ist eine andere App
        fenster(eigenesOverlay(), appFensterOhneWurzel(id = 41), appFenster(chat, id = 7))
        ereignis(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
        assertGeschlossen("anderes Fenster ohne lesbare Wurzel")
    }

    @Test fun wurzelErstNachDemOeffnenLesbarSchliesstNicht() {
        // Die Chat-App ist beim Oeffnen beschaeftigt: ihre Wurzel ist erst danach lesbar, das Fenster ist dasselbe
        fenster(appFensterOhneWurzel(id = 7, active = true))
        ereignis(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
        oeffnen()
        fenster(eigenesOverlay(), appFenster(chat, id = 7))
        ereignis(AccessibilityEvent.TYPE_WINDOWS_CHANGED)
        assertOffen("Wurzel derselben App jetzt lesbar")
        fenster(eigenesOverlay(), appFenster(mail, id = 41), appFenster(chat, id = 7))
        ereignis(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
        assertGeschlossen("andere App vorn")
    }

    @Test fun vorDemOeffnenUnlesbarBleibtNichtAlsKennungHaengen() {
        // Beim Start der App unlesbar, beim Oeffnen lesbar: Es gilt das Paket, ein neues Fenster derselben App schliesst nicht
        fenster(appFensterOhneWurzel(id = 7, active = true))
        ereignis(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
        fenster(appFenster(chat, active = true, id = 7))
        ereignis(AccessibilityEvent.TYPE_WINDOWS_CHANGED)
        oeffnen()
        fenster(eigenesOverlay(), appFenster(chat, id = 9))
        ereignis(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
        assertOffen("neues Fenster derselben App")
    }

    @Test fun kopierenGehtNachFensterereignissenWeiter() {
        Prefs(app).historyEnabled = true
        val at = 1_765_000_000_000L
        val id = "%013d-%08x".format(at, 1)
        val entry = HistoryEntry(
            id, at, HistorySource.BUBBLE, "de", 4_000, "roh", Processing.POLISH_PLAIN,
            mapOf(Processing.POLISH_PLAIN to HistoryVersion("Diktat im Verlauf.", at, "Test")),
        )
        File(History.dir(app).apply { mkdirs() }, "$id.json").writeText(entry.toJson().toString())
        oeffnen()
        val panel = bubble.get().history
        fixture.waitFor("Panel hat den Verlauf nicht geladen") { panel.list != null }
        panel.showDetail(panel.entries!!.single(), stagesOpen = false)

        // Panel nimmt den Fokus, Tastatur geht zu: Fensterereignisse derselben App
        fenster(eigenesOverlay(), appFenster(chat))
        ereignis(AccessibilityEvent.TYPE_WINDOWS_CHANGED)
        val copy = app.getString(R.string.btn_hist_copy)
        val button = alleViews(panelWindow()!!).single { (it as? android.widget.TextView)?.text?.toString() == copy }
        assertTrue(button.performClick())
        idle()
        // Zwischenablage-Hinweis des Systems erscheint
        fenster(window(AccessibilityWindowInfo.TYPE_SYSTEM, "com.android.systemui"), eigenesOverlay(), appFenster(chat))
        ereignis(AccessibilityEvent.TYPE_WINDOWS_CHANGED)
        val clip = app.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()
        assertEquals("Diktat im Verlauf.", clip)
        assertOffen("nach dem Kopieren")
    }

    private fun alleViews(v: View): List<View> =
        listOf(v) + ((v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).flatMap { alleViews(g.getChildAt(it)) } } ?: emptyList())
}
