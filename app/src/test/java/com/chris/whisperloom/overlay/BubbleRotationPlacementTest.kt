package com.chris.whisperloom.overlay

import android.app.Application
import android.content.Context
import android.os.Looper
import android.view.View
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.a11y.FieldFocus
import com.chris.whisperloom.a11y.FieldKey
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowWindowManagerImpl
import java.time.Duration

/**
 * EXTRA-DREH-KNOPF: Aendert sich die Fenstergeometrie bei gleichem Fokusfeld (Drehen, Groesse, Tastatur-Modus),
 * setzt der echte Dienst den Knopf mit frischer Feld- und Tastatur-Lage neu und haelt die Platzregel ein
 * (anderes Feld im Weg → nach unten). Eine schwebende Tastatur (Gboards Leiste nach Maus-Eingabe, im Emulator
 * gemessen: Box 21,928–169,1488) ist kein Boden. Ein vom Nutzer verschobener Knopf bleibt, wo er ist.
 *
 * Eingabe ist nur, was die Bedienungshilfe meldet (Fokus mit Tastatur-Fenster, Feldlage); Platzierung,
 * Neuberechnung und Konfigurationswechsel laufen durch den echten [FloatingMicService] und [BubblePlacement].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h800dp-port-mdpi")
class BubbleRotationPlacementTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val fixture = OfflineRefineFixture(app)
    private val originalLayout = FloatingMicService.fieldLayout
    private var controller: ServiceController<FloatingMicService>? = null
    private lateinit var root: View

    private val nachname = FieldKey(windowId = 7, nodeId = 102)
    private var layout: FieldLayout? = null

    // Hochformat 400 × 800: Vorname, Nachname (Fokus), Firma; Tastatur unten angedockt.
    private val hochVorname = Box(20, 300, 380, 350)
    private val hochNachname = Box(20, 370, 380, 420)
    private val hochFirma = Box(20, 520, 380, 570)
    private val hochTastatur = Box(0, 560, 400, 800)

    // Querformat 800 × 400 nach dem Umordnen: Firma liegt unter der Tastatur (nicht sichtbar).
    private val querVorname = Box(20, 40, 780, 90)
    private val querNachname = Box(20, 110, 780, 160)
    private val querTastatur = Box(0, 280, 800, 400)

    private fun sp() = app.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)

    @Before fun aufbau() {
        fixture.setUp()
        ShadowSettings.setCanDrawOverlays(true)
        FloatingMicService.fieldLayout = { layout }
    }

    @After fun abbau() {
        controller?.destroy()
        FloatingMicService.fieldLayout = originalLayout
        fixture.tearDown()
    }

    private fun starten() {
        val c = Robolectric.buildService(FloatingMicService::class.java).create()
        controller = c
        val shadowWm: ShadowWindowManagerImpl = Shadow.extract(c.get().getSystemService(Context.WINDOW_SERVICE))
        root = shadowWm.views.single()
    }

    private fun warten() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(0))

    /** Meldung der Bedienungshilfe: gleiches Feld, Tastatur offen, mit der Lage ihres Fensters. */
    private fun melden(tastatur: Box?) {
        FloatingMicService.focusChanged(FieldFocus(nachname, password = false, keyboardOpen = true, keyboard = tastatur))
        warten()
    }

    /** Display wechselt (Drehen, Mehrfenster): Robolectric stellt die Konfiguration um, der Dienst bekommt sie. */
    private fun konfiguration(qualifiers: String) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        controller!!.get().onConfigurationChanged(app.resources.configuration)
        warten()
    }

    private fun lage(): BubblePos = (root.layoutParams as WindowManager.LayoutParams).let { BubblePos(it.x, it.y) }

    private fun rahmen(): Int = root.width.takeIf { it > 0 }
        ?: (BubblePosition.BUBBLE_FRAME_DP * app.resources.displayMetrics.density).toInt()

    private fun knopf(): Box = lage().let { Box(it.x, it.y, it.x + rahmen(), it.y + rahmen()) }

    /** Platzregel: kein anderes Feld und nicht das Fokusfeld verdeckt, nicht unter einer angedockten Tastatur. */
    private fun regelEingehalten(fokus: Box, andere: List<Box>, tastatur: Box?) {
        val k = knopf()
        andere.forEach { assertFalse("Knopf $k verdeckt Feld $it", k.overlaps(it)) }
        assertFalse("Knopf $k verdeckt das Fokusfeld $fokus", k.overlaps(fokus))
        if (tastatur != null) assertFalse("Knopf $k liegt unter der Tastatur $tastatur", k.overlaps(tastatur))
        val dm = app.resources.displayMetrics
        assertTrue("Knopf $k ausserhalb des Bildschirms", k.left >= 0 && k.top >= 0 && k.right <= dm.widthPixels && k.bottom <= dm.heightPixels)
    }

    @Test fun drehenHochQuerHoch_knopfFolgtDemFeldUndVerdecktKeinFeld() {
        starten()
        layout = FieldLayout(hochNachname, listOf(hochVorname, hochFirma), hochTastatur)
        melden(hochTastatur)
        assertEquals(View.VISIBLE, root.visibility)
        // Vorname im Weg → nach unten ausgewichen: direkt unter das Fokusfeld, Firma bleibt frei.
        assertEquals(BubblePos(380 - rahmen(), 420), lage())
        regelEingehalten(hochNachname, listOf(hochVorname, hochFirma), hochTastatur)

        konfiguration("+land")
        val dm = app.resources.displayMetrics
        assertTrue("Vorbedingung Querformat", dm.widthPixels > dm.heightPixels)
        layout = FieldLayout(querNachname, listOf(querVorname), querTastatur)
        melden(querTastatur)
        assertEquals(BubblePos(780 - rahmen(), 160), lage())
        regelEingehalten(querNachname, listOf(querVorname), querTastatur)

        konfiguration("+port")
        layout = FieldLayout(hochNachname, listOf(hochVorname, hochFirma), hochTastatur)
        melden(hochTastatur)
        assertEquals(BubblePos(380 - rahmen(), 420), lage())
        regelEingehalten(hochNachname, listOf(hochVorname, hochFirma), hochTastatur)
    }

    @Test fun groesseAendertSichOhneNeueTastaturLage_mehrfensterSetztNeu() {
        starten()
        layout = FieldLayout(hochNachname, listOf(hochVorname, hochFirma), hochTastatur)
        melden(hochTastatur)
        assertEquals(BubblePos(380 - rahmen(), 420), lage())

        // Mehrfenster: App schmaler, Felder weiter oben; die Tastatur meldet dieselbe Lage.
        konfiguration("w300dp-h800dp")
        val vorname = Box(10, 100, 280, 150)
        val feld = Box(10, 170, 280, 220)
        layout = FieldLayout(feld, listOf(vorname), hochTastatur)
        melden(hochTastatur)
        assertEquals(BubblePos(280 - rahmen(), 220), lage())
        regelEingehalten(feld, listOf(vorname), hochTastatur)
    }

    @Test fun tastaturWirdSchwebendeLeiste_gleichesFeldSetztNeuUndLeisteIstKeinBoden() {
        starten()
        layout = FieldLayout(hochNachname, listOf(hochVorname, hochFirma), hochTastatur)
        melden(hochTastatur)
        assertEquals(BubblePos(380 - rahmen(), 420), lage())

        // Gboard wechselt auf die schwebende Leiste links; die App bekommt Platz und ordnet die Felder tiefer an.
        val leiste = Box(8, 350, 60, 560)
        val vorname = Box(20, 500, 380, 550)
        val feld = Box(20, 570, 380, 620)
        layout = FieldLayout(feld, listOf(vorname), leiste)
        melden(leiste)
        assertEquals(BubblePos(380 - rahmen(), 620), lage())
        regelEingehalten(feld, listOf(vorname, leiste), tastatur = null)

        // Und zurueck zur vollen Tastatur: die App schiebt die Felder wieder hoch.
        layout = FieldLayout(hochNachname, listOf(hochVorname, hochFirma), hochTastatur)
        melden(hochTastatur)
        assertEquals(BubblePos(380 - rahmen(), 420), lage())
        regelEingehalten(hochNachname, listOf(hochVorname, hochFirma), hochTastatur)
    }

    @Test fun schwebendeLeisteVonAnfangAn_knopfWeichtNachUntenAus() {
        // Emulator-Befund: Oberkante der Leiste (928) galt als Tastatur-Oberkante, der Knopf landete auf „First name“.
        starten()
        val leiste = Box(8, 350, 60, 560)
        layout = FieldLayout(hochNachname, listOf(hochVorname), leiste)
        melden(leiste)
        regelEingehalten(hochNachname, listOf(hochVorname, leiste), tastatur = null)
        assertEquals(BubblePos(380 - rahmen(), 420), lage())
    }

    @Test fun schwebendeLeisteImQuerformat_reichtFastBisUntenUndIstTrotzdemKeinBoden() {
        // Emulator-Befund quer: Leiste (21,268)-(169,828) bei 1080 Hoehe; ohne Breiten-Regel galt sie als angedockt.
        starten()
        konfiguration("+land")
        val leiste = Box(8, 100, 60, 380)
        layout = FieldLayout(querNachname, listOf(querVorname), leiste)
        melden(leiste)
        regelEingehalten(querNachname, listOf(querVorname, leiste), tastatur = null)
        assertEquals(BubblePos(780 - rahmen(), 160), lage())
    }

    @Test fun gegenprobe_verschobenerKnopfBleibtNachDrehenUndTastaturWechsel() {
        sp().edit().putInt("float_x", 40).putInt("float_y", 170).commit()
        val vorher = sp().all.toMap()
        starten()
        layout = FieldLayout(hochNachname, listOf(hochVorname, hochFirma), hochTastatur)
        melden(hochTastatur)
        assertEquals(BubblePos(40, 170), lage())

        konfiguration("+land")
        layout = FieldLayout(querNachname, listOf(querVorname), querTastatur)
        melden(querTastatur)
        assertEquals("gemerkte Stelle bleibt im Querformat", BubblePos(40, 170), lage())

        konfiguration("+port")
        layout = FieldLayout(hochNachname, listOf(hochVorname, hochFirma), Box(8, 350, 60, 560))
        melden(Box(8, 350, 60, 560))
        assertEquals("gemerkte Stelle bleibt mit schwebender Leiste", BubblePos(40, 170), lage())
        assertEquals(vorher - Prefs.KEY_BUBBLE_ENABLED, sp().all.toMap() - Prefs.KEY_BUBBLE_ENABLED)
    }

    @Test fun angedocktOderSchwebend() {
        assertTrue("Hochformat, Navigationsleiste darunter", BubblePlacement.isDocked(Box(0, 1580, 1080, 2337), 1080, 2400))
        assertTrue("Querformat mit Drei-Tasten-Leiste", BubblePlacement.isDocked(Box(0, 560, 2400, 954), 2400, 1080))
        assertTrue("Einhand-Modus unten", BubblePlacement.isDocked(Box(120, 1600, 1080, 2400), 1080, 2400))
        assertFalse("Gboard-Leiste links (Emulator)", BubblePlacement.isDocked(Box(21, 928, 169, 1488), 1080, 2400))
        assertFalse("Gboard-Leiste links quer (Emulator)", BubblePlacement.isDocked(Box(21, 268, 169, 828), 2400, 1080))
        assertFalse("schwebende Tastatur mitten im Bild", BubblePlacement.isDocked(Box(100, 700, 900, 1300), 1080, 2400))
    }
}
