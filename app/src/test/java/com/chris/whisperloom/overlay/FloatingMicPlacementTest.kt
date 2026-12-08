package com.chris.whisperloom.overlay

import android.app.Application
import android.content.Context
import android.graphics.Rect
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.a11y.FieldFocus
import com.chris.whisperloom.a11y.FieldKey
import com.chris.whisperloom.a11y.TextInserterAccessibilityService
import com.chris.whisperloom.llm.OfflineRefineFixture
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowWindowManagerImpl
import org.robolectric.shadows.ShadowSettings
import java.time.Duration

/**
 * Der Dienst setzt den Knopf nach [BubblePlacement] ans Fokusfeld (WA-BTN-POS) und laesst die gemerkte
 * Position in den Prefs unangetastet; die Bedienungshilfe liefert die Nachbarfelder ohne das Fokusfeld.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FloatingMicPlacementTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val fixture = OfflineRefineFixture(app)
    private val originalLayout = FloatingMicService.fieldLayout
    private var controller: ServiceController<FloatingMicService>? = null
    private lateinit var root: View

    private val feldA = FieldKey(windowId = 7, nodeId = 101)
    private val feldB = FieldKey(windowId = 7, nodeId = 102)
    private var layout: FieldLayout? = null

    private fun sp() = app.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)

    @Before fun aufbau() {
        fixture.setUp()
        ShadowSettings.setCanDrawOverlays(true)
        FloatingMicService.fieldLayout = { layout }
    }

    private fun starten() {
        val c = Robolectric.buildService(FloatingMicService::class.java).create()
        controller = c
        val shadowWm: ShadowWindowManagerImpl = Shadow.extract(c.get().getSystemService(Context.WINDOW_SERVICE))
        root = shadowWm.views.single()
    }

    @After fun abbau() {
        controller?.destroy()
        FloatingMicService.fieldLayout = originalLayout
        fixture.tearDown()
    }

    private fun warten() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(0))

    private fun fokus(feld: FieldKey) {
        FloatingMicService.focusChanged(FieldFocus(feld, password = false, keyboardOpen = true))
        warten()
    }

    private fun lage(): BubblePos = (root.layoutParams as WindowManager.LayoutParams).let { BubblePos(it.x, it.y) }

    private fun rahmen(): Int = root.width.takeIf { it > 0 }
        ?: (BubblePosition.BUBBLE_FRAME_DP * app.resources.displayMetrics.density).toInt()

    @Test fun ohneEigenePositionErscheintDerKnopfUeberDemFeld() {
        starten()
        layout = FieldLayout(Box(10, 300, 300, 340), emptyList(), keyboardTop = null)
        fokus(feldA)
        assertEquals(View.VISIBLE, root.visibility)
        assertEquals(BubblePos(300 - rahmen(), 300 - rahmen()), lage())
    }

    @Test fun feldwechselSetztDenKnopfAnsNeueFeld() {
        starten()
        layout = FieldLayout(Box(10, 300, 300, 340), emptyList(), keyboardTop = null)
        fokus(feldA)
        layout = FieldLayout(Box(10, 400, 250, 440), emptyList(), keyboardTop = null)
        fokus(feldB)
        assertEquals(BubblePos(250 - rahmen(), 400 - rahmen()), lage())
    }

    @Test fun ohneFeldlageWieBisherAnDieGemerkteStelle() {
        sp().edit().putInt("float_x", 40).putInt("float_y", 60).commit()
        starten()
        layout = null
        fokus(feldA)
        assertEquals(BubblePos(40, 60), lage())
    }

    @Test fun datenErhalt_gemerktePositionBleibtInDenPrefsUndWirdGenutzt() {
        // Vorbestand der Vorversion: der Nutzer hatte den Knopf verschoben.
        sp().edit().putInt("float_x", 40).putInt("float_y", 60).commit()
        val vorher = sp().all.toMap()
        starten()
        layout = FieldLayout(Box(10, 300, 300, 340), emptyList(), keyboardTop = null)
        fokus(feldA)
        assertEquals("kein Konflikt: gemerkte Stelle bleibt", BubblePos(40, 60), lage())

        // Naechstes Feld genau unter dem Knopf: er rutscht hoch, gespeichert wird das nicht.
        layout = FieldLayout(Box(10, 140, 300, 180), emptyList(), keyboardTop = null)
        fokus(feldB)
        assertEquals(BubblePos(40, 140 - rahmen()), lage())
        assertEquals(vorher - Prefs.KEY_BUBBLE_ENABLED, sp().all.toMap() - Prefs.KEY_BUBBLE_ENABLED)
        assertEquals(40, Prefs(app).floatX)
        assertEquals(60, Prefs(app).floatY)
    }

    @Test fun gleichesFeldSetztNichtNeu() {
        starten()
        layout = FieldLayout(Box(10, 300, 300, 340), emptyList(), keyboardTop = null)
        fokus(feldA)
        val erst = lage()
        layout = FieldLayout(Box(10, 100, 300, 140), emptyList(), keyboardTop = null)
        fokus(feldA) // weiteres Fensterereignis im selben Feld
        assertEquals(erst, lage())
    }

    @Test fun nachbarfelderOhneFokusfeldUndOhneUnsichtbare() {
        val wurzel = knoten(Rect(0, 0, 400, 800), editierbar = false)
        val fokus = knoten(Rect(10, 300, 300, 340), editierbar = true)
        val nachbar = knoten(Rect(10, 200, 300, 240), editierbar = true)
        val versteckt = knoten(Rect(10, 500, 300, 540), editierbar = true, sichtbar = false)
        val text = knoten(Rect(10, 100, 300, 140), editierbar = false)
        listOf(fokus, nachbar, versteckt, text).forEach { shadowOf(wurzel).addChild(it) }

        val andere = TextInserterAccessibilityService.otherEditables(wurzel, fokus)
        assertEquals(listOf(Box(10, 200, 300, 240)), andere)
        assertFalse(Box(10, 300, 300, 340) in andere)
    }

    @Test fun nachbarfelderOhneWurzelLeer() {
        val fokus = knoten(Rect(10, 300, 300, 340), editierbar = true)
        assertEquals(emptyList<Box>(), TextInserterAccessibilityService.otherEditables(null, fokus))
    }

    /** Je Knoten eine eigene Quell-View: Robolectrics equals vergleicht die Quelle (am Geraet: Knoten-Kennung). */
    @Suppress("DEPRECATION") // obtain(View) ist am Geraet ersetzt, Robolectric braucht es fuer die Quelle.
    private fun knoten(r: Rect, editierbar: Boolean, sichtbar: Boolean = true): AccessibilityNodeInfo =
        AccessibilityNodeInfo.obtain(View(app)).apply {
            setBoundsInScreen(r)
            isEditable = editierbar
            isVisibleToUser = sichtbar
        }
}
