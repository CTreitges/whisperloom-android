package com.chris.whisperloom.a11y

import android.content.Context
import android.os.Looper
import android.text.InputType
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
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
import org.robolectric.shadows.ShadowAccessibilityRecord
import org.robolectric.shadows.ShadowAccessibilityWindowInfo
import org.robolectric.util.ReflectionHelpers
import java.time.Duration

/**
 * FOLGE-ALTFIELD-PERF (Pruefer-Fund #67): Findet die K1-Aufloesung das fokussierte Web-Feld nicht (hinter der
 * Knoten-Grenze oder ohne isFocused), loeste jedes TYPE_VIEW_TEXT_SELECTION_CHANGED aus diesem Feld — also jeder
 * Tastendruck — eine neue Breitensuche ueber bis zu [TextInserterAccessibilityService.MAX_FOCUS_NODES] Knoten auf dem
 * Hauptthread aus.
 *
 * Ueber die echte Ereignis-Naht: AccessibilityEvents an die verbundene Bedienungshilfe, Quelle wie am Geraet am
 * Ereignis, Fensterliste mit Tastatur. Nachgebildet sind nur die Systemabfrage `findFocus(FOCUS_INPUT)` (Naht
 * [TextInserterAccessibilityService.inputFocusLookup]) und der Kind-Abruf der Knoten (am Geraet IPC); gezaehlt wird
 * jeder Start einer Teilbaum-Suche am WebView-Wirt (erster Kind-Abruf), die Suche selbst laeuft echt.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FocusSearchBudgetTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val view = View(ctx)
    private var nextId = 1
    private lateinit var a11y: ServiceController<TextInserterAccessibilityService>
    private var fokus: AccessibilityNodeInfo? = null
    private val vorherLookup = TextInserterAccessibilityService.inputFocusLookup

    /** Echter Knoten mit eigener Kennung; Kinder wie am Geraet ueber getChild, Text lesen ist verboten. */
    private open inner class Knoten(
        editable: Boolean = false,
        focused: Boolean = false,
        password: Boolean = false,
        inputType: Int = InputType.TYPE_NULL,
        val kinder: List<AccessibilityNodeInfo> = emptyList(),
    ) : AccessibilityNodeInfo() {
        init {
            setSource(view, nextId++)
            isEditable = editable
            isFocused = focused
            isPassword = password
            this.inputType = inputType
        }

        override fun getChildCount(): Int = kinder.size
        override fun getChild(index: Int): AccessibilityNodeInfo? = kinder.getOrNull(index)
        override fun getText(): CharSequence = throw AssertionError("Feldinhalt gelesen")
        override fun getHintText(): CharSequence = throw AssertionError("Platzhalter gelesen")
    }

    /** WebView-Wirt (nicht editierbar, fokussiert); zaehlt jeden Start einer Suche in seinem Teilbaum. */
    private inner class Wirt(kinder: List<AccessibilityNodeInfo>) : Knoten(focused = true, kinder = kinder) {
        var suchen = 0
        override fun getChild(index: Int): AccessibilityNodeInfo? {
            if (index == 0) suchen++
            return super.getChild(index)
        }
    }

    /** Fokussiertes Web-Feld hinter der Grenze: die Aufloesung findet es nie (Fund #67). */
    private fun wirtHinterGrenze(vararg felder: AccessibilityNodeInfo) =
        Wirt(List(TextInserterAccessibilityService.MAX_FOCUS_NODES) { Knoten() } + felder)

    @Before fun aufbau() {
        TextInserterAccessibilityService.inputFocusLookup = { fokus }
        a11y = Robolectric.buildService(TextInserterAccessibilityService::class.java).create()
        shadowOf(a11y.get()).setWindows(listOf(
            window(1, AccessibilityWindowInfo.TYPE_APPLICATION),
            window(2, AccessibilityWindowInfo.TYPE_INPUT_METHOD),
        ))
        ReflectionHelpers.callInstanceMethod<Unit>(a11y.get(), "onServiceConnected")
        idle()
    }

    @After fun abbau() {
        a11y.destroy()
        TextInserterAccessibilityService.inputFocusLookup = vorherLookup
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun window(id: Int, type: Int): AccessibilityWindowInfo {
        val w = AccessibilityWindowInfo.obtain()
        val s = Shadow.extract<ShadowAccessibilityWindowInfo>(w)
        s.setId(id)
        s.setType(type)
        return w
    }

    /** Ereignis an die echte Bedienungshilfe, [quelle] wie am Geraet an `event.source`. */
    private fun ereignis(type: Int, quelle: AccessibilityNodeInfo? = null) {
        val event = AccessibilityEvent(type)
        quelle?.let { Shadow.extract<ShadowAccessibilityRecord>(event).setSourceNode(it) }
        a11y.get().onAccessibilityEvent(event)
        idle()
    }

    private fun tippen(feld: AccessibilityNodeInfo, mal: Int = 100) =
        repeat(mal) { ereignis(AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED, feld) }

    private fun key(n: AccessibilityNodeInfo) = FieldKey(n.windowId, n.hashCode())

    // --- Fund #67: Tippen im selben Feld sucht hoechstens einmal -------------------

    @Test fun hundertTastendrueckeImSelbenWebfeldSuchenHoechstensEinmal() {
        val feld = Knoten(editable = true, focused = true)
        val wirt = wirtHinterGrenze(feld).also { fokus = it }
        ereignis(AccessibilityEvent.TYPE_WINDOWS_CHANGED)
        val nachFenster = wirt.suchen
        assertEquals("Fensterwechsel sucht einmal", 1, nachFenster)
        tippen(feld)
        assertTrue("100 Tastendruecke: ${wirt.suchen - nachFenster} Suchen", wirt.suchen - nachFenster <= 1)
        assertNull("Erkennung unveraendert: Feld hinter der Grenze bleibt ungeloest", TextInserterAccessibilityService.currentFocus()?.field)
    }

    @Test fun webfeldOhneIsFocusedSuchtBeimTippenHoechstensEinmal() {
        // Chromium meldet isFocused spaet oder gar nicht: die Aufloesung findet kein Kind.
        val feld = Knoten(editable = true, focused = false)
        val wirt = Wirt(listOf(Knoten(kinder = List(50) { Knoten() } + feld))).also { fokus = it }
        ereignis(AccessibilityEvent.TYPE_VIEW_FOCUSED)
        val vorher = wirt.suchen
        tippen(feld)
        assertTrue(wirt.suchen - vorher <= 1)
    }

    @Test fun scrollUndInhaltsaenderungImUngeloestenWebfeldSuchenNicht() {
        // Zusammenspiel mit FOLGE-BTN-SCROLL: Scroll- und Inhalts-Ereignisse melden die Feldlage nur mit gefundenem
        // Feld neu; im ungeloesten Web-Feld (lastField null) umgehen sie die Drossel der Auswahl-Ereignisse nicht.
        val feld = Knoten(editable = true, focused = true)
        val wirt = wirtHinterGrenze(feld).also { fokus = it }
        ereignis(AccessibilityEvent.TYPE_WINDOWS_CHANGED)
        val vorher = wirt.suchen
        repeat(50) {
            ereignis(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED, feld)
            ereignis(AccessibilityEvent.TYPE_VIEW_SCROLLED, feld)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(TextInserterAccessibilityService.MOVE_CHECK_MS))
        }
        assertEquals("ungeloestes Feld: Scrollen und Inhaltsaenderung suchen nicht", vorher, wirt.suchen)
    }

    // --- Invalidierung: Fenster-, Fokus- und Feldwechsel suchen neu ---------------

    @Test fun nachFensterwechselWirdNeuGesucht() {
        val feld = Knoten(editable = true, focused = true)
        val wirt = wirtHinterGrenze(feld).also { fokus = it }
        ereignis(AccessibilityEvent.TYPE_WINDOWS_CHANGED)
        tippen(feld)
        val vorher = wirt.suchen
        ereignis(AccessibilityEvent.TYPE_WINDOWS_CHANGED)
        assertEquals("Fensterwechsel sucht neu", vorher + 1, wirt.suchen)
        ereignis(AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED, feld)
        assertEquals("erstes Auswahl-Ereignis danach darf einmal suchen", vorher + 2, wirt.suchen)
        tippen(feld)
        assertEquals("danach wieder ruhig", vorher + 2, wirt.suchen)
        ereignis(AccessibilityEvent.TYPE_VIEW_FOCUSED)
        ereignis(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
        assertEquals("Fokus- und Fensterzustand suchen neu", vorher + 4, wirt.suchen)
    }

    @Test fun feldwechselInDerWebViewSuchtNeu() {
        val a = Knoten(editable = true, focused = true)
        val b = Knoten(editable = true, focused = true)
        val wirt = wirtHinterGrenze(a, b).also { fokus = it }
        ereignis(AccessibilityEvent.TYPE_WINDOWS_CHANGED)
        tippen(a)
        val vorher = wirt.suchen
        tippen(b)
        assertEquals("anderes Feld: genau eine neue Suche", vorher + 1, wirt.suchen)
        tippen(a, mal = 1)
        assertEquals("zurueck ins erste Feld: wieder eine", vorher + 2, wirt.suchen)
    }

    @Test fun gedrosseltSuchtImSelbenFeldSpaeterNochmal() {
        // Chromium setzt isFocused manchmal erst nach dem ersten Tastendruck: nach der Drosselzeit wird erneut
        // gesucht, damit das Feld (K1) doch noch gefunden wird.
        val feld = Knoten(editable = true, focused = false)
        val wirt = Wirt(listOf(Knoten(kinder = listOf(feld)))).also { fokus = it }
        ereignis(AccessibilityEvent.TYPE_WINDOWS_CHANGED)
        tippen(feld)
        assertNull(TextInserterAccessibilityService.currentFocus()?.field)
        val vorher = wirt.suchen
        feld.isFocused = true
        tippen(feld)
        assertEquals("innerhalb der Drosselzeit keine Suche", vorher, wirt.suchen)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(TextInserterAccessibilityService.SELECTION_RETRY_MS))
        tippen(feld)
        assertEquals("nach der Drosselzeit genau eine", vorher + 1, wirt.suchen)
        tippen(feld)
        assertEquals("gefunden: weitere Tastendruecke suchen nicht", vorher + 1, wirt.suchen)
        assertEquals(key(feld), TextInserterAccessibilityService.currentFocus()?.field)
    }

    // --- K1-Erkennung und Passwort-Sperre unveraendert -----------------------------

    @Test fun k1WebfeldWirdErkanntUndTippenSuchtNicht() {
        val feld = Knoten(editable = true, focused = true, inputType = InputType.TYPE_CLASS_TEXT)
        val wirt = Wirt(listOf(Knoten(kinder = List(3) { Knoten(editable = true) } + Knoten(kinder = listOf(feld))))).also { fokus = it }
        ereignis(AccessibilityEvent.TYPE_WINDOWS_CHANGED)
        val vorher = wirt.suchen
        tippen(feld)
        assertEquals("aufgeloestes Feld: Tippen sucht nicht", vorher, wirt.suchen)
        val focus = TextInserterAccessibilityService.currentFocus()
        assertEquals(key(feld), focus?.field)
        assertEquals(false, focus?.password)
    }

    @Test fun webPasswortBleibtGesperrt() {
        val pw = Knoten(editable = true, focused = true, password = true,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)
        val wirt = Wirt(listOf(Knoten(kinder = listOf(pw)))).also { fokus = it }
        ereignis(AccessibilityEvent.TYPE_WINDOWS_CHANGED)
        val vorher = wirt.suchen
        tippen(pw)
        assertEquals(vorher, wirt.suchen)
        assertEquals("Passwort gemeldet: kein Knopf", true, TextInserterAccessibilityService.currentFocus()?.password)
        assertEquals(FocusLock.PASSWORD, TextInserterAccessibilityService.focusLock(startedAtUnknownHost = false))
        // Passwort ohne isEditable (Chromium): Auswahl-Quelle nicht editierbar, nie Knopf, Sperre bleibt.
        val pwOhne = Knoten(focused = true, password = true)
        fokus = Wirt(listOf(Knoten(kinder = listOf(pwOhne))))
        ereignis(AccessibilityEvent.TYPE_VIEW_FOCUSED)
        tippen(pwOhne)
        assertNull(TextInserterAccessibilityService.currentFocus()?.field)
        assertEquals(FocusLock.PASSWORD, TextInserterAccessibilityService.focusLock(startedAtUnknownHost = false))
    }
}
