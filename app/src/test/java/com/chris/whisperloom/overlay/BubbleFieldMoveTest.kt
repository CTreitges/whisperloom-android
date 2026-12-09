package com.chris.whisperloom.overlay

import android.accessibilityservice.AccessibilityService
import android.app.Application
import android.content.Context
import android.graphics.Rect
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.R
import com.chris.whisperloom.a11y.TextInserterAccessibilityService
import com.chris.whisperloom.llm.OfflineRefineFixture
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import org.xmlpull.v1.XmlPullParser
import java.time.Duration

/**
 * FOLGE-BTN-SCROLL (Pruefer-Befund #62): Der Platz des Knopfs wurde nur beim Einblenden, beim Feldwechsel und bei neuer
 * Tastatur-Lage berechnet. Scrollt das Formular oder schiebt adjustPan/adjustResize dasselbe Feld bei sichtbarem
 * Knopf, blieb der Knopf stehen und konnte das Feld verdecken.
 *
 * Ueber die echte Ereignis-Naht: AccessibilityEvents an die verbundene Bedienungshilfe, Fenster und Feldknoten mit
 * ihrer Lage wie am Geraet; die Lage liest die echte Bedienungshilfe ([TextInserterAccessibilityService.fieldLayout]),
 * gesetzt wird im echten [FloatingMicService] mit [BubblePlacement]. Nachgebildet ist nur `findFocus(FOCUS_INPUT)`
 * ([FocusShadow], Robolectric kennt die Abfrage nicht).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h800dp-port-mdpi", shadows = [BubbleFieldMoveTest.FocusShadow::class])
class BubbleFieldMoveTest {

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
    private val originalLayout = FloatingMicService.fieldLayout
    private var a11y: ServiceController<TextInserterAccessibilityService>? = null
    private var bubble: ServiceController<FloatingMicService>? = null

    /** Wie oft der Knopf seinen Platz neu berechnet hat (jedes Setzen liest die Feldlage genau einmal). */
    private var setzungen = 0

    // Bildschirm 400 × 800, Tastatur unten angedockt; das Fokusfeld liegt darueber.
    private val tastaturBox = Box(0, 560, 400, 800)
    private val feldStart = Box(20, 400, 380, 450)

    private lateinit var appFenster: AccessibilityWindowInfo
    private lateinit var tastatur: AccessibilityWindowInfo
    private lateinit var feld: AccessibilityNodeInfo

    @Before fun aufbau() {
        fixture.setUp()
        ShadowSettings.setCanDrawOverlays(true)
        FocusShadow.inputFocus = null
        // Kein Ersatz: die echte Abfrage der Bedienungshilfe, nur mitgezaehlt.
        FloatingMicService.fieldLayout = { setzungen++; originalLayout() }
        appFenster = window(21, AccessibilityWindowInfo.TYPE_APPLICATION, "com.example.form", Box(0, 0, 400, 800), active = true)
        tastatur = window(22, AccessibilityWindowInfo.TYPE_INPUT_METHOD, "com.example.keyboard", tastaturBox)
        feld = knoten(appFenster, feldStart)
    }

    @After fun abbau() {
        FocusShadow.inputFocus = null
        bubble?.destroy()
        a11y?.destroy()
        FloatingMicService.fieldLayout = originalLayout
        fixture.tearDown()
    }

    // --- Fenster und Knoten wie am Geraet ------------------------------------

    private fun rect(b: Box) = Rect(b.left, b.top, b.right, b.bottom)

    private fun window(id: Int, type: Int, pkg: String, lage: Box, active: Boolean = false): AccessibilityWindowInfo {
        val w = AccessibilityWindowInfo.obtain()
        val s = Shadow.extract<ShadowAccessibilityWindowInfo>(w)
        s.setId(id)
        s.setType(type)
        s.setActive(active)
        s.setBoundsInScreen(rect(lage))
        s.setRoot(AccessibilityNodeInfo().apply { packageName = pkg })
        return w
    }

    /** Editierbares Fokusfeld in [w]; Text lesen ist verboten (gelesen werden nur Flags und Lage). */
    private fun knoten(w: AccessibilityWindowInfo, lage: Box): AccessibilityNodeInfo {
        val n = object : AccessibilityNodeInfo() {
            override fun getText(): CharSequence = throw AssertionError("Feldinhalt gelesen")
        }
        n.packageName = "com.example.form"
        n.isEditable = true
        n.isFocused = true
        n.isVisibleToUser = true
        @Suppress("DEPRECATION")
        n.setBoundsInScreen(rect(lage))
        Shadow.extract<ShadowAccessibilityNodeInfo>(n).setAccessibilityWindowInfo(w)
        return n
    }

    /** Das Formular scrollt bzw. die App wird verschoben: derselbe Knoten, neue Lage. */
    @Suppress("DEPRECATION")
    private fun feldNach(lage: Box) = feld.setBoundsInScreen(rect(lage))

    private fun starten() {
        a11y = Robolectric.buildService(TextInserterAccessibilityService::class.java).create()
        shadowOf(a11y!!.get()).setWindows(listOf(tastatur, appFenster))
        ReflectionHelpers.callInstanceMethod<Unit>(a11y!!.get(), "onServiceConnected")
        bubble = Robolectric.buildService(FloatingMicService::class.java).create()
        warten(0)
        ereignis(AccessibilityEvent.TYPE_VIEW_FOCUSED)
        assertEquals("Vorbedingung: Knopf am Feld sichtbar", View.VISIBLE, root().visibility)
    }

    /** Ereignis an die echte Bedienungshilfe; danach laufen faellige Meldungen an den Knopf. */
    private fun ereignis(type: Int) {
        FocusShadow.inputFocus = feld
        a11y!!.get().onAccessibilityEvent(AccessibilityEvent(type))
        warten(0)
    }

    /** Zeit vergeht (Drosselung der Lage-Pruefung). */
    private fun warten(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    // --- Knopf -----------------------------------------------------------------

    private fun root(): View =
        Shadow.extract<ShadowWindowManagerImpl>(bubble!!.get().getSystemService(Context.WINDOW_SERVICE)).views.single {
            (it.layoutParams as WindowManager.LayoutParams).title == FloatingMicService.WINDOW_TITLE
        }

    private fun lage(): BubblePos = (root().layoutParams as WindowManager.LayoutParams).let { BubblePos(it.x, it.y) }

    private fun rahmen(): Int = root().width.takeIf { it > 0 }
        ?: (BubblePosition.BUBBLE_FRAME_DP * app.resources.displayMetrics.density).toInt()

    private fun knopf(): Box = lage().let { Box(it.x, it.y, it.x + rahmen(), it.y + rahmen()) }

    /** Platzregel ohne eigene Position: rechtsbuendig direkt ueber dem Feld, Feld und Tastatur frei. */
    private fun regelgerechtUeber(fokus: Box) {
        val k = knopf()
        assertFalse("Knopf $k verdeckt das Fokusfeld $fokus", k.overlaps(fokus))
        assertFalse("Knopf $k liegt unter der Tastatur $tastaturBox", k.overlaps(tastaturBox))
        assertEquals("Knopf steht nicht direkt ueber dem Feld $fokus", BubblePos(fokus.right - rahmen(), fokus.top - rahmen()), lage())
    }

    // --- Faelle ----------------------------------------------------------------

    @Test fun feldScrolltUm300NachOben_knopfFolgtNachDerPlatzregel() {
        starten()
        regelgerechtUeber(feldStart)

        val oben = Box(20, 100, 380, 150) // 300 px nach oben gescrollt, gleiches Feld
        feldNach(oben)
        ereignis(AccessibilityEvent.TYPE_VIEW_SCROLLED)
        warten(500)

        regelgerechtUeber(oben)
    }

    @Test fun adjustPanSchiebtFeldUnterDenKnopf_knopfWeichtAus() {
        starten()
        regelgerechtUeber(feldStart)

        // adjustPan: das App-Fenster rutscht 100 px hoch, das Feld laege jetzt unter dem alten Knopf.
        val geschoben = Box(20, 300, 380, 350)
        feldNach(geschoben)
        assertTrue("Vorbedingung: alter Platz verdeckt das Feld", knopf().overlaps(geschoben))
        ereignis(AccessibilityEvent.TYPE_WINDOWS_CHANGED)
        warten(500)

        regelgerechtUeber(geschoben)
    }

    @Test fun verschobenerKnopfBleibt_wennDasFeldWandert() {
        Prefs(app).floatX = 10
        Prefs(app).floatY = 10
        starten()
        assertEquals(BubblePos(10, 10), lage())

        feldNach(Box(20, 150, 380, 200))
        ereignis(AccessibilityEvent.TYPE_VIEW_SCROLLED)
        warten(500)

        assertEquals("vom Nutzer gesetzter Platz bleibt", BubblePos(10, 10), lage())
        assertEquals("gemerkte Position unveraendert", 10, Prefs(app).floatX)
        assertEquals("gemerkte Position unveraendert", 10, Prefs(app).floatY)
    }

    @Test fun fuenfzigScrollEreignisseOhneLageaenderung_keineNeuplatzierung() {
        starten()
        val vorher = lage()
        val gesetzt = setzungen

        repeat(50) {
            ereignis(AccessibilityEvent.TYPE_VIEW_SCROLLED)
            ereignis(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
            warten(50)
        }
        warten(500)

        assertEquals("Neuplatzierung ohne Lageaenderung", gesetzt, setzungen)
        assertEquals(vorher, lage())
    }

    @Test fun fuenfzigScrollSchritteSchnellHintereinander_einmalNeuGesetzt() {
        starten()
        val gesetzt = setzungen

        var lage = feldStart
        repeat(50) { // 50 × 6 px = 300 px nach oben, ohne dass Zeit vergeht
            lage = Box(lage.left, lage.top - 6, lage.right, lage.bottom - 6)
            feldNach(lage)
            ereignis(AccessibilityEvent.TYPE_VIEW_SCROLLED)
        }
        warten(500)

        assertEquals("gedrosselt: einmal neu gesetzt", gesetzt + 1, setzungen)
        regelgerechtUeber(lage)
    }

    @Test fun dienstAbonniertScrollEreignisse() {
        val parser = app.resources.getXml(R.xml.accessibility_service_config)
        var types = 0
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == XmlPullParser.START_TAG && parser.name == "accessibility-service") {
                types = parser.getAttributeIntValue("http://schemas.android.com/apk/res/android", "accessibilityEventTypes", 0)
            }
        }
        assertTrue("typeViewScrolled fehlt", types and AccessibilityEvent.TYPE_VIEW_SCROLLED != 0)
        assertTrue("typeWindowContentChanged fehlt", types and AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED != 0)
    }
}
