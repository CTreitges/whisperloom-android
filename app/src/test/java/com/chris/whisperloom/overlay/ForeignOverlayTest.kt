package com.chris.whisperloom.overlay

import android.accessibilityservice.AccessibilityService
import android.app.Application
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
import com.chris.whisperloom.R
import com.chris.whisperloom.a11y.FieldKey
import com.chris.whisperloom.a11y.TextInserterAccessibilityService
import com.chris.whisperloom.history.History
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
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowWindowManagerImpl
import org.robolectric.util.ReflectionHelpers
import java.time.Duration

/**
 * FOLGE-OVERLAY-OWN: Ausgenommen werden nur eigene Fenster.
 *
 * 1. Fremde Overlays: `ownWindow` nahm jedes `TYPE_ACCESSIBILITY_OVERLAY` aus, auch das einer fremden
 *    Bedienungshilfe; ein editierbares Feld dort war nie ein Feld und schloss das offene Verlaufs-Fenster nicht.
 * 2. Bild-im-Bild: Bei offenem Verlauf-Fenster ist das Panel aktiv, `currentForegroundApp` nahm dann das oberste
 *    App-Fenster — ein PiP-Fenster einer fremden App liegt immer oben und schloss das Panel sofort.
 *
 * Ueber die echte Ereignis-Naht: AccessibilityEvents an die verbundene Bedienungshilfe, Fensterliste wie das
 * System sie liefert, geoeffnet per Doppeltipp an der echten Touch-Naht des Knopfs. Nachgebildet ist nur die
 * Systemabfrage `findFocus(FOCUS_INPUT)` ([FocusShadow], Robolectric kennt sie nicht); Fensterauswahl, focusOf,
 * closesOn und leftApp laufen echt.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [ForeignOverlayTest.FocusShadow::class])
class ForeignOverlayTest {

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
    private val vorleser = "com.example.screenreader"
    private val video = "com.example.video"

    private val chatId = 21
    private val tastaturId = 22
    private val panelId = 23
    private val fremdOverlayId = 24
    private val pipId = 25
    private val notizenId = 26

    @Before fun aufbau() {
        fixture.setUp()
        History.clear(app)
        ShadowSettings.setCanDrawOverlays(true)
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

    private fun window(
        id: Int, type: Int, pkg: String, active: Boolean = false, pip: Boolean = false,
    ): AccessibilityWindowInfo {
        val w = AccessibilityWindowInfo.obtain()
        val s = Shadow.extract<ShadowAccessibilityWindowInfo>(w)
        s.setId(id)
        s.setType(type)
        s.setActive(active)
        s.setPictureInPicture(pip)
        s.setRoot(AccessibilityNodeInfo().apply { packageName = pkg })
        return w
    }

    private fun chatFenster(active: Boolean = false) = window(chatId, AccessibilityWindowInfo.TYPE_APPLICATION, chat, active)
    private fun tastatur() = window(tastaturId, AccessibilityWindowInfo.TYPE_INPUT_METHOD, "com.example.keyboard")

    /** Das Verlaufs-Panel als Overlay der eigenen Bedienungshilfe; es nimmt beim Oeffnen den Fokus. */
    private fun panelFenster() = window(panelId, AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY, app.packageName, active = true)

    /** Overlay einer fremden Bedienungshilfe (z. B. Vorleser mit eigenem Eingabefeld). */
    private fun fremdesOverlay() = window(fremdOverlayId, AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY, vorleser)

    /** Bild-im-Bild-Fenster einer fremden App: App-Fenster, liegt immer oben, nicht aktiv. */
    private fun pipFenster() = window(pipId, AccessibilityWindowInfo.TYPE_APPLICATION, video, pip = true)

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

    /** Tastatur offen am Chat-Feld, dann Doppeltipp aus der Ruhe (Abstaende wie BubbleHistoryGestureTest). */
    private fun amChatFeldOeffnen() {
        val feld = knoten(chatFenster(active = true), chat, editable = true)
        fenster(tastatur(), chatFenster(active = true))
        ereignis(AccessibilityEvent.TYPE_VIEW_FOCUSED, feld)
        assertEquals("Chat-Feld nicht gemeldet", chatId, focusField()?.windowId)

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

    // --- Fehlerfall 1: fremde Bedienungshilfen-Overlays ------------------------

    @Test fun feldImOverlayEinerFremdenBedienungshilfeIstEinFeld() {
        val overlay = fremdesOverlay()
        fenster(overlay, tastatur(), chatFenster())
        ereignis(AccessibilityEvent.TYPE_VIEW_FOCUSED, knoten(overlay, vorleser, editable = true))

        val focus = TextInserterAccessibilityService.currentFocus()!!
        assertNotNull("Feld im fremden Overlay nicht erkannt", focus.field)
        assertEquals(fremdOverlayId, focus.field!!.windowId)
        assertEquals("Knopf kennt das Feld im fremden Overlay nicht", fremdOverlayId, focusField()?.windowId)
    }

    @Test fun fokusImFremdenOverlayFeldSchliesstDasPanel() {
        amChatFeldOeffnen()
        val overlay = fremdesOverlay()
        fenster(overlay, panelFenster(), tastatur(), chatFenster())
        ereignis(AccessibilityEvent.TYPE_VIEW_FOCUSED, knoten(overlay, vorleser, editable = true))
        assertFalse("Panel blieb bei Fokus im Feld einer fremden Bedienungshilfe offen", panelOffen())
    }

    // --- Fehlerfall 2: Bild-im-Bild einer fremden App -------------------------

    @Test fun pipFensterEinerFremdenAppObenLaesstVerlaufOffen() {
        amChatFeldOeffnen()
        // Panel aktiv (hat den Fokus), darueber das PiP-Video, darunter die Chat-App
        val panel = panelFenster()
        val wurzel = knoten(panel, app.packageName, editable = false)
        fenster(pipFenster(), panel, chatFenster())
        ereignis(AccessibilityEvent.TYPE_WINDOWS_CHANGED, wurzel)
        assertTrue("PiP-Fenster einer fremden App schloss das Verlauf-Fenster", panelOffen())
        ereignis(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, wurzel)
        assertTrue("PiP-Fenster schloss das Verlauf-Fenster nach STATE_CHANGED", panelOffen())
        assertEquals("PiP gilt als vordere App", chat, TextInserterAccessibilityService.foregroundApp())
    }

    // --- Nachbarwege: echter App-Wechsel schliesst, eigene Fenster bleiben ausgenommen ----------

    @Test fun echterAppWechselMitPipObenSchliesstWeiter() {
        amChatFeldOeffnen()
        val notizen = window(notizenId, AccessibilityWindowInfo.TYPE_APPLICATION, "com.example.notes")
        // Panel aktiv, PiP oben, aber unter dem Panel liegt jetzt eine andere App
        fenster(pipFenster(), panelFenster(), notizen, chatFenster())
        ereignis(AccessibilityEvent.TYPE_WINDOWS_CHANGED, null)
        assertFalse("Panel blieb nach Wechsel zu einer anderen App (PiP oben) offen", panelOffen())
    }

    @Test fun aktiveFremdeAppSchliesstWeiter() {
        amChatFeldOeffnen()
        val notizen = window(notizenId, AccessibilityWindowInfo.TYPE_APPLICATION, "com.example.notes", active = true)
        fenster(pipFenster(), notizen, chatFenster())
        ereignis(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, null)
        assertFalse("Panel blieb nach Activity-Start einer fremden App offen", panelOffen())
    }

    @Test fun eigeneOverlaysBleibenAusgenommen() {
        amChatFeldOeffnen()
        // Eigenes Panel mit editierbarem Knoten und eigenes Modus-Kreuz als App-Overlay: kein Feld, Panel bleibt
        val panel = panelFenster()
        fenster(panel, tastatur(), chatFenster())
        ereignis(AccessibilityEvent.TYPE_VIEW_FOCUSED, knoten(panel, app.packageName, editable = true))
        assertNull("eigenes Panel gilt als Feld", TextInserterAccessibilityService.currentFocus()!!.field)
        assertTrue("Panel schloss sich bei Fokus im eigenen Overlay", panelOffen())

        val kreuz = window(27, AccessibilityWindowInfo.TYPE_SYSTEM, app.packageName)
        fenster(kreuz, panel, tastatur(), chatFenster())
        ereignis(AccessibilityEvent.TYPE_VIEW_FOCUSED, knoten(kreuz, app.packageName, editable = true))
        assertNull("eigenes Modus-Kreuz gilt als Feld", TextInserterAccessibilityService.currentFocus()!!.field)
        assertTrue("Panel schloss sich bei Fokus im eigenen Modus-Kreuz", panelOffen())
        assertEquals(chatId, focusField()?.windowId)
    }
}
