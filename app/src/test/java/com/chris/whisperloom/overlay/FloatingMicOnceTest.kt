package com.chris.whisperloom.overlay

import android.app.Application
import android.content.ClipboardManager
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.RefineMode
import com.chris.whisperloom.llm.OfflineRefineFixture
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings

/**
 * Schnellstart mit Einmal-Stufe (FV-ASCHNELL Stufe A, Schritt 1) ueber die echte Naht: der Intent
 * [FloatingMicService.dictateOnceIntent] geht durch onStartCommand, die Aufnahme laeuft, der zweite
 * Aufruf sendet. Die gespeicherte Stufe darf sich dabei nie aendern.
 * Das Fixture verbessert lokal zu "Lokal verbessert."; ohne KI-Stufe bleibt der erkannte Text.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FloatingMicOnceTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val fixture = OfflineRefineFixture(app)
    private var controller: ServiceController<FloatingMicService>? = null

    @Before fun aufbau() {
        fixture.setUp()
        ShadowSettings.setCanDrawOverlays(true)
    }

    @After fun abbau() {
        controller?.destroy()
        fixture.tearDown()
    }

    private fun service(): FloatingMicService =
        (controller ?: Robolectric.buildService(FloatingMicService::class.java).create().also { controller = it }).get()

    private fun clip(): String? =
        app.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()

    /** Ein ganzes Schnellstart-Diktat: Aufruf startet, Mikrofon liefert, zweiter Aufruf sendet. */
    private fun diktatMit(mode: RefineMode?): String {
        val intent = if (mode != null) {
            FloatingMicService.dictateOnceIntent(app, mode)
        } else {
            FloatingMicService.dictateOnceIntent(app, RefineMode.OFF).putExtra(FloatingMicService.EXTRA_MODE, "quatsch")
        }
        app.getSystemService(ClipboardManager::class.java).clearPrimaryClip()
        service().onStartCommand(intent, 0, 1)
        fixture.awaitRecorded()
        service().onStartCommand(intent, 0, 2)
        fixture.waitFor("Schnellstart-Diktat nicht gesendet") { clip() != null }
        return clip()!!
    }

    @Test fun einmalStufeVerbessertOhneDieGespeicherteZuAendern() {
        Prefs(app).refineMode = RefineMode.OFF
        assertEquals("Lokal verbessert.", diktatMit(RefineMode.POLISH))
        assertEquals("gespeicherte Stufe unveraendert", RefineMode.OFF, Prefs(app).refineMode)
    }

    @Test fun einmalAusUebergehtDieGespeicherteKiStufe() {
        // Fixture: gespeichert ist "Glaetten" (lokal verbessert).
        val text = diktatMit(RefineMode.OFF)
        assertNotEquals("Einmal-Stufe Aus darf nicht verbessern", "Lokal verbessert.", text)
        assertTrue("Erkannter Text fehlt: $text", text.contains("hallo", ignoreCase = true))
        assertEquals(RefineMode.POLISH, Prefs(app).refineMode)
    }

    @Test fun einmalStufeGiltNurFuerDiesesDiktat() {
        Prefs(app).refineMode = RefineMode.POLISH
        assertNotEquals("Lokal verbessert.", diktatMit(RefineMode.OFF))
        // Das Fixture-Mikrofon liefert nur einmal Ton, ein zweites Diktat waere leer. Deshalb direkt:
        // mit der Ruhe nach dem Senden ist die Einmal-Stufe weg, das naechste Diktat nimmt die gespeicherte.
        fixture.waitFor("Knopf nicht zurueck in Ruhe") { einmalStufe() == null }
    }

    @Test fun unbekannterSchluesselNimmtDieGespeicherteStufe() {
        Prefs(app).refineMode = RefineMode.POLISH
        assertEquals("Lokal verbessert.", diktatMit(null))
    }

    @Test fun lesbarIstKeineEinmalStufe() {
        // "Lesbar" ist intern (nie gespeichert) und gilt wie ein unbekannter Schluessel.
        Prefs(app).refineMode = RefineMode.POLISH
        val intent = FloatingMicService.dictateOnceIntent(app, RefineMode.READABLE)
        service().onStartCommand(intent, 0, 1)
        assertNull(einmalStufe())
        // Aufraeumen: senden und auf die Ruhe warten, sonst laeuft die Uebertragung in den naechsten Test.
        fixture.awaitRecorded()
        service().onStartCommand(intent, 0, 2)
        fixture.waitFor("Knopf nicht zurueck in Ruhe") { feld("state") == BubbleState.IDLE }
    }

    @Test fun ohneOverlayRechtStartetKeinDiktat() {
        // onCreate bricht ab (stopSelf), der Start-Intent kommt trotzdem an: kein Mikrofon ohne Knopf.
        ShadowSettings.setCanDrawOverlays(false)
        service().onStartCommand(FloatingMicService.dictateOnceIntent(app, RefineMode.POLISH), 0, 1)
        assertNull(einmalStufe())
        assertEquals(BubbleState.IDLE, feld("state"))
    }

    private fun feld(name: String): Any? = FloatingMicService::class.java.getDeclaredField(name)
        .apply { isAccessible = true }.get(service())

    private fun einmalStufe(): Any? = FloatingMicService::class.java.getDeclaredField("oneShot")
        .apply { isAccessible = true }.get(service())
}
