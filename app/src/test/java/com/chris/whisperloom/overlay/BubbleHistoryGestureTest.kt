package com.chris.whisperloom.overlay

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.R
import com.chris.whisperloom.history.History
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
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowWindowManagerImpl
import java.time.Duration

/**
 * Verlauf im Knopf (WA-BTN-HISTORY) ueber die echte Touch-Naht: MotionEvents an den vom Dienst
 * verdrahteten Knopf, mit festen Ereigniszeiten wie Android sie liefert. Doppeltipp oeffnet das
 * Panel; Diktat-Halten, Verschieben, Modus-Kreuz und ein langsamer zweiter Tipp nie; das Panel
 * schliesst mit Zurueck und Tipp ausserhalb; nie ueber einem Passwortfeld.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BubbleHistoryGestureTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val fixture = OfflineRefineFixture(app)
    private val originalTarget = FloatingMicService.targetIsPassword
    private lateinit var controller: ServiceController<FloatingMicService>
    private lateinit var bubble: View
    private val holdMs = ViewConfiguration.getLongPressTimeout().toLong()
    private val slop = ViewConfiguration.get(ApplicationProvider.getApplicationContext()).scaledTouchSlop

    @Before fun aufbau() {
        fixture.setUp()
        History.clear(app)
        ShadowSettings.setCanDrawOverlays(true)
        controller = Robolectric.buildService(FloatingMicService::class.java).create()
        bubble = windows().single().findViewById(R.id.bubble)
    }

    @After fun abbau() {
        FloatingMicService.targetIsPassword = originalTarget
        controller.destroy()
        fixture.tearDown()
        History.clear(app)
    }

    private fun windows(): List<View> =
        Shadow.extract<ShadowWindowManagerImpl>(controller.get().getSystemService(Context.WINDOW_SERVICE)).views

    /** Das Panel-Fenster ist angehaengt (Tag = Fenstertitel). */
    private fun panelWindow(): View? = windows().firstOrNull { it.tag == HistoryPanel.WINDOW_TITLE }

    private fun panelOffen(): Boolean = controller.get().history.isShown && panelWindow() != null

    private var downAt = 0L

    /** Wie Android: alle Ereignisse einer Geste tragen die downTime des ACTION_DOWN. */
    private fun touch(action: Int, at: Long, x: Float = 10f, y: Float = 10f) {
        if (action == MotionEvent.ACTION_DOWN) downAt = at
        val e = MotionEvent.obtain(downAt, at, action, x, y, 0)
        bubble.dispatchTouchEvent(e)
        e.recycle()
    }

    private fun tipp(at: Long, dauer: Long = 50) {
        touch(MotionEvent.ACTION_DOWN, at)
        touch(MotionEvent.ACTION_UP, at + dauer)
    }

    private fun warten(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun aufnahme(): Boolean {
        val recording = app.getString(R.string.cd_bubble_recording, "\u0000").substringBefore('\u0000')
        return bubble.contentDescription?.toString()?.startsWith(recording) == true
    }

    private fun clip(): String? =
        app.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()

    @Test fun doppeltippOeffnetDenVerlaufUndVerwirftDieKurzeAufnahmeStill() {
        val t = SystemClock.uptimeMillis()
        tipp(t)
        assertTrue("erster Tipp startet wie bisher die Aufnahme", aufnahme())
        tipp(t + 50 + 200)
        assertTrue("Doppeltipp hat das Panel nicht geoeffnet", panelOffen())
        assertFalse("Aufnahme des ersten Tipps laeuft noch", aufnahme())
        warten(500)
        assertEquals("keine Erkennung fuer den Doppeltipp", 0, fixture.transcriptions.get())
        assertNull(clip())
    }

    @Test fun diktatHaltenOeffnetNie() {
        val t = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, t)
        warten(holdMs + 50)
        assertTrue(aufnahme())
        fixture.awaitRecorded()
        touch(MotionEvent.ACTION_UP, t + holdMs + BubbleGesture.HOLD_MIN_MS + 100)
        fixture.waitFor("Gehaltenes Diktat nicht gesendet") { clip() != null }
        // Gleich danach ein schneller Tipp: der Knopf war nicht in Ruhe getippt worden, also kein Doppeltipp.
        val u = t + holdMs + BubbleGesture.HOLD_MIN_MS + 200
        tipp(u)
        assertFalse("Halten zum Sprechen hat das Panel geoeffnet", panelOffen())
        assertNull(panelWindow())
    }

    @Test fun verschiebenOeffnetNie() {
        val t = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, t)
        touch(MotionEvent.ACTION_MOVE, t + 30, x = 10f + slop * 4, y = 10f + slop * 4)
        touch(MotionEvent.ACTION_MOVE, t + 60, x = 10f + slop * 8, y = 10f + slop * 8)
        touch(MotionEvent.ACTION_UP, t + 90, x = 10f + slop * 8, y = 10f + slop * 8)
        // Direkt nach dem Ablegen ein Tipp: startet nur die Aufnahme.
        tipp(t + 150)
        assertTrue(aufnahme())
        assertFalse("Verschieben + Tipp hat das Panel geoeffnet", panelOffen())
    }

    @Test fun modusKreuzOeffnetNie() {
        val t = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, t)
        warten(holdMs + 50)
        // Weit nach oben: im offenen Kreuz rastet ein Ziel ein, Loslassen waehlt es.
        val farUp = -ModeCross.RADIUS_DP * app.resources.displayMetrics.density
        touch(MotionEvent.ACTION_MOVE, t + holdMs + 100, y = 10f + farUp / 2)
        touch(MotionEvent.ACTION_MOVE, t + holdMs + 150, y = 10f + farUp)
        touch(MotionEvent.ACTION_UP, t + holdMs + 200, y = 10f + farUp)
        tipp(t + holdMs + 260)
        tipp(t + holdMs + 360)
        assertFalse("Modus-Kreuz hat das Panel geoeffnet", panelOffen())
    }

    @Test fun langsamerZweiterTippBeendetNurDieAufnahme() {
        val t = SystemClock.uptimeMillis()
        tipp(t)
        assertTrue(aufnahme())
        // Luecke laenger als das Doppeltipp-Fenster: der zweite Tipp beendet wie bisher die Aufnahme.
        tipp(t + 50 + BubbleGesture.DOUBLE_TAP_MS + 100)
        assertFalse(aufnahme())
        assertFalse(panelOffen())
    }

    @Test fun panelSchliesstMitZurueckUndTippAusserhalb() {
        val t = SystemClock.uptimeMillis()
        tipp(t)
        tipp(t + 200)
        assertTrue(panelOffen())
        val root = checkNotNull(panelWindow())
        root.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK))
        root.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK))
        assertFalse("Zurueck hat das Panel nicht geschlossen", panelOffen())
        assertNull(panelWindow())

        val u = t + 2_000
        tipp(u)
        tipp(u + 200)
        assertTrue(panelOffen())
        val outside = MotionEvent.obtain(u + 400, u + 400, MotionEvent.ACTION_OUTSIDE, 0f, 0f, 0)
        panelWindow()!!.dispatchTouchEvent(outside)
        outside.recycle()
        assertFalse("Tipp ausserhalb hat das Panel nicht geschlossen", panelOffen())
        assertNull(panelWindow())
    }

    @Test fun nieUeberEinemPasswortfeld() {
        FloatingMicService.targetIsPassword = { true }
        val t = SystemClock.uptimeMillis()
        tipp(t)
        tipp(t + 200)
        assertFalse("Panel ueber einem Passwortfeld", panelOffen())
        assertNull(panelWindow())
    }
}
