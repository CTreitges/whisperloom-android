package com.chris.whisperloom.overlay

import android.accessibilityservice.AccessibilityService
import android.app.Application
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
import com.chris.whisperloom.a11y.FieldKey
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
import org.junit.Assert.assertNotNull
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
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowAccessibilityNodeInfo
import org.robolectric.shadows.ShadowAccessibilityService
import org.robolectric.shadows.ShadowAccessibilityWindowInfo
import org.robolectric.shadows.ShadowWindowManagerImpl
import org.robolectric.shadows.ShadowSettings
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.time.Duration

/**
 * EXTRA-PANEL-K2: Mit dem Schalter "Knopf auch an unbekannten Feldern" (K2) hielt WhisperLoom das eigene
 * Verlaufs-Panel fuer ein unbekanntes Feld: Das Panel nimmt beim Oeffnen den Eingabefokus, die Tastatur ist noch
 * gemeldet, `focusOf` machte aus der Panel-Wurzel ein Feld in einem anderen Fenster, und
 * [HistoryPanelGuard.closesOn] schloss das Panel sofort.
 *
 * Ueber die echte Ereignis-Naht: AccessibilityEvents an die verbundene Bedienungshilfe, Fensterliste wie das
 * System sie liefert, geoeffnet per Doppeltipp an der echten Touch-Naht des Knopfs. Nachgebildet ist nur die
 * Systemabfrage `findFocus(FOCUS_INPUT)` (Robolectric kennt sie nicht, [FocusShadow]); die Entscheidung darueber
 * (focusOf, K2, closesOn, focusField) laeuft echt.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [HistoryPanelK2Test.FocusShadow::class])
class HistoryPanelK2Test {

    /** Eingabefokus der Bedienungshilfe wie am Geraet; sonst die Shadow-Fensterliste von Robolectric. */
    @Implements(AccessibilityService::class)
    class FocusShadow : ShadowAccessibilityService() {
        @Implementation
        protected fun findFocus(@Suppress("UNUSED_PARAMETER") focus: Int): AccessibilityNodeInfo? = inputFocus

        companion object {
            var inputFocus: AccessibilityNodeInfo? = null
        }
    }

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val fixture = OfflineRefineFixture(app)
    private lateinit var a11y: ServiceController<TextInserterAccessibilityService>
    private lateinit var bubble: ServiceController<FloatingMicService>

    private val chat = "com.example.chat"

    // Fenster-Kennungen wie am Geraet: jedes Fenster eine eigene
    private val chatId = 11
    private val tastaturId = 12
    private val panelId = 13
    private val kreuzId = 14
    private val fremdId = 15

    @Before fun aufbau() {
        fixture.setUp()
        History.clear(app)
        ShadowSettings.setCanDrawOverlays(true)
        Prefs(app).bubbleUnknownFields = true // K2 an
        FocusShadow.inputFocus = null
        a11y = Robolectric.buildService(TextInserterAccessibilityService::class.java).create()
        fenster(chatFenster(active = true))
        ReflectionHelpers.callInstanceMethod<Unit>(a11y.get(), "onServiceConnected")
        bubble = Robolectric.buildService(FloatingMicService::class.java).create()
        idle()
    }

    @After fun abbau() {
        FocusShadow.inputFocus = null
        bubble.destroy()
        a11y.destroy()
        fixture.tearDown()
        History.clear(app)
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    // --- Fenster und Knoten wie am Geraet ------------------------------------

    private fun window(id: Int, type: Int, pkg: String, active: Boolean = false): AccessibilityWindowInfo {
        val w = AccessibilityWindowInfo.obtain()
        val s = Shadow.extract<ShadowAccessibilityWindowInfo>(w)
        s.setId(id)
        s.setType(type)
        s.setActive(active)
        s.setRoot(AccessibilityNodeInfo().apply { packageName = pkg })
        return w
    }

    private fun chatFenster(active: Boolean = false) = window(chatId, AccessibilityWindowInfo.TYPE_APPLICATION, chat, active)
    private fun tastatur() = window(tastaturId, AccessibilityWindowInfo.TYPE_INPUT_METHOD, "com.example.keyboard")

    /** Das Verlaufs-Panel als Overlay der Bedienungshilfe (so legt FloatingMicService es an). */
    private fun panelFenster() = window(panelId, AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY, app.packageName, active = true)

    /** Fensterliste der Bedienungshilfe, oberstes zuerst (wie getWindows). */
    private fun fenster(vararg w: AccessibilityWindowInfo) = shadowOf(a11y.get()).setWindows(w.toList())

    /** Knoten in [w] mit Paket; Text lesen ist verboten (die Erkennung darf nur Flags lesen). */
    private fun knoten(w: AccessibilityWindowInfo, pkg: String, editable: Boolean): AccessibilityNodeInfo {
        val n = object : AccessibilityNodeInfo() {
            override fun getText(): CharSequence = throw AssertionError("Feldinhalt gelesen")
        }
        n.packageName = pkg
        n.isEditable = editable
        n.isFocused = true
        Shadow.extract<ShadowAccessibilityNodeInfo>(n).setAccessibilityWindowInfo(w)
        return n
    }

    /** Ereignis an die echte Bedienungshilfe, danach laufen die Meldungen an den Knopf. */
    private fun ereignis(type: Int, fokus: AccessibilityNodeInfo?) {
        FocusShadow.inputFocus = fokus
        a11y.get().onAccessibilityEvent(AccessibilityEvent(type))
        idle()
    }

    // --- Knopf und Panel ----------------------------------------------------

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

    private fun focusField(): FieldKey? = ReflectionHelpers.getField(bubble.get(), "focusField")
    private fun openedIn(): FieldKey? = ReflectionHelpers.getField(bubble.get(), "historyOpenedIn")

    /** Tastatur offen am Chat-Feld, dann Doppeltipp aus der Ruhe (Abstaende wie BubbleHistoryGestureTest). */
    private fun amChatFeldOeffnen(): FieldKey {
        val feld = knoten(chatFenster(active = true), chat, editable = true)
        fenster(tastatur(), chatFenster(active = true))
        ereignis(AccessibilityEvent.TYPE_VIEW_FOCUSED, feld)
        val key = focusField()
        assertNotNull("Chat-Feld nicht gemeldet", key)
        assertEquals(chatId, key!!.windowId)

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        val b = knopf()
        val t = SystemClock.uptimeMillis()
        touch(b, MotionEvent.ACTION_DOWN, t)
        touch(b, MotionEvent.ACTION_UP, t + 50)
        touch(b, MotionEvent.ACTION_DOWN, t + 250)
        touch(b, MotionEvent.ACTION_UP, t + 300)
        idle()
        assertTrue("Doppeltipp hat das Panel nicht geoeffnet", panelOffen())
        return key
    }

    /** closesOn mit der Meldung, die die echte Bedienungshilfe gerade liefert. */
    private fun schliesstNachGuard(): Boolean =
        HistoryPanelGuard.closesOn(TextInserterAccessibilityService.currentFocus(), openedIn(), locked = false)

    // --- Fehlerfall und Klasse ------------------------------------------------

    @Test fun fokusAufPanelWurzelMitK2UndTastaturSchliesstNicht() {
        val feld = amChatFeldOeffnen()

        // Das Panel nimmt den Fokus; die Tastatur ist noch gemeldet (geht erst danach zu)
        val panel = panelFenster()
        val wurzel = knoten(panel, app.packageName, editable = false)
        fenster(panel, tastatur(), chatFenster())
        ereignis(AccessibilityEvent.TYPE_VIEW_FOCUSED, wurzel)
        ereignis(AccessibilityEvent.TYPE_WINDOWS_CHANGED, wurzel)

        assertFalse("closesOn schliesst bei Fokus auf der Panel-Wurzel", schliesstNachGuard())
        assertNull("Panel-Wurzel gilt als Feld", TextInserterAccessibilityService.currentFocus()!!.field)
        assertTrue("Panel schloss sich bei Fokus auf seiner Wurzel", panelOffen())
        assertEquals("focusField hat sich geaendert", feld, focusField())

        // Bedienbar: Eintrag kopieren geht
        kopierenGeht(panel, wurzel)
    }

    @Test fun anderesEigenesFensterAlsAppOverlaySchliesstNicht() {
        val feld = amChatFeldOeffnen()

        // Zweiter Fall der Klasse: Modus-Kreuz-Fenster ohne Bedienungshilfen-Overlay (App-Overlay = TYPE_SYSTEM)
        val kreuz = window(kreuzId, AccessibilityWindowInfo.TYPE_SYSTEM, app.packageName)
        val knopfKnoten = knoten(kreuz, app.packageName, editable = false)
        fenster(kreuz, panelFenster(), tastatur(), chatFenster())
        ereignis(AccessibilityEvent.TYPE_VIEW_FOCUSED, knopfKnoten)

        assertFalse("closesOn schliesst bei Fokus im eigenen Modus-Kreuz-Fenster", schliesstNachGuard())
        assertTrue("Panel schloss sich bei Fokus im eigenen Fenster", panelOffen())
        assertEquals("focusField hat sich geaendert", feld, focusField())

        // Auch ein editierbarer Knoten in einem eigenen Overlay ist kein Feld
        val panel = panelFenster()
        fenster(panel, tastatur(), chatFenster())
        ereignis(AccessibilityEvent.TYPE_VIEW_FOCUSED, knoten(panel, app.packageName, editable = true))
        assertTrue("Panel schloss sich bei editierbarem Knoten im eigenen Overlay", panelOffen())
        assertEquals(feld, focusField())
    }

    // --- Nachbarwege: fremde App schliesst weiter, K2 an fremden Feldern bleibt ----------

    @Test fun wechselZuFremderAppSchliesstWeiter() {
        amChatFeldOeffnen()
        val fremd = window(fremdId, AccessibilityWindowInfo.TYPE_APPLICATION, "com.example.notes", active = true)
        fenster(tastatur(), fremd, chatFenster())
        ereignis(AccessibilityEvent.TYPE_VIEW_FOCUSED, knoten(fremd, "com.example.notes", editable = true))
        assertFalse("Panel blieb nach Wechsel zu fremder App offen", panelOffen())
        assertEquals(fremdId, focusField()!!.windowId)
    }

    @Test fun k2AnFremdemUnbekanntenFeldBleibtUndSchliesstDasPanel() {
        amChatFeldOeffnen()
        // Eigener Editor einer fremden App (Terminal): nicht editierbar, ohne Passwort, Tastatur offen
        val terminal = window(fremdId, AccessibilityWindowInfo.TYPE_APPLICATION, "com.example.terminal", active = true)
        fenster(tastatur(), terminal, chatFenster())
        ereignis(AccessibilityEvent.TYPE_VIEW_FOCUSED, knoten(terminal, "com.example.terminal", editable = false))
        val focus = TextInserterAccessibilityService.currentFocus()!!
        assertNotNull("K2 erkennt das fremde unbekannte Feld nicht mehr", focus.field)
        assertEquals(fremdId, focus.field!!.windowId)
        assertFalse("Panel blieb am fremden unbekannten Feld offen", panelOffen())
    }

    @Test fun felderDerEigenenAppBleibenFelder() {
        // Einstellungen/Uebung der eigenen App: App-Fenster, kein Overlay
        val eigeneApp = window(fremdId, AccessibilityWindowInfo.TYPE_APPLICATION, app.packageName, active = true)
        fenster(tastatur(), eigeneApp)
        ereignis(AccessibilityEvent.TYPE_VIEW_FOCUSED, knoten(eigeneApp, app.packageName, editable = true))
        assertEquals(fremdId, TextInserterAccessibilityService.currentFocus()!!.field?.windowId)
    }

    // --- Kopieren -----------------------------------------------------------

    private fun kopierenGeht(panel: AccessibilityWindowInfo, wurzel: AccessibilityNodeInfo) {
        Prefs(app).historyEnabled = true
        val at = 1_765_000_000_000L
        val id = "%013d-%08x".format(at, 1)
        val entry = HistoryEntry(
            id, at, HistorySource.BUBBLE, "de", 4_000, "roh", Processing.POLISH_PLAIN,
            mapOf(Processing.POLISH_PLAIN to HistoryVersion("Diktat im Verlauf.", at, "Test")),
        )
        File(History.dir(app).apply { mkdirs() }, "$id.json").writeText(entry.toJson().toString())
        val p = bubble.get().history
        p.hide()
        p.show()
        fixture.waitFor("Panel hat den Verlauf nicht geladen") { p.list != null }
        p.showDetail(p.entries!!.single(), stagesOpen = false)
        fenster(panel, tastatur(), chatFenster())
        ereignis(AccessibilityEvent.TYPE_WINDOWS_CHANGED, wurzel)

        val copy = app.getString(R.string.btn_hist_copy)
        val button = alleViews(panelWindow()!!).single { (it as? android.widget.TextView)?.text?.toString() == copy }
        assertTrue(button.performClick())
        idle()
        val clip = app.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()
        assertEquals("Diktat im Verlauf.", clip)
        assertTrue("Panel schloss sich nach dem Kopieren", panelOffen())
    }

    private fun alleViews(v: View): List<View> =
        listOf(v) + ((v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).flatMap { alleViews(g.getChildAt(it)) } } ?: emptyList())
}
