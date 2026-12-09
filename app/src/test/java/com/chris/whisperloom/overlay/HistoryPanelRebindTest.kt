package com.chris.whisperloom.overlay

import android.app.Application
import android.content.Context
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.R
import com.chris.whisperloom.a11y.TextInserterAccessibilityService
import com.chris.whisperloom.history.History
import com.chris.whisperloom.llm.OfflineRefineFixture
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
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
import org.robolectric.util.ReflectionHelpers
import java.time.Duration

/**
 * Klasse K3 (BadTokenException beim Neu-Binden der Bedienungshilfe) fuer das Verlaufs-Fenster
 * (WA-BTN-HISTORY): Das Panel haengt am WindowManager der Bedienungshilfe wie der Knopf. Lehnt Android
 * das Fenster ab, stuerzt der Dienst nicht ab und das Panel bleibt zu; zieht der Knopf auf eine neue
 * Verbindung um, oeffnet das Panel dort und nicht auf dem alten WindowManager.
 * Geoeffnet ueber die echte Touch-Naht (Doppeltipp am Knopf).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [ShadowRejectingWindowManager::class])
class HistoryPanelRebindTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val fixture = OfflineRefineFixture(app)
    private var a11y: ServiceController<TextInserterAccessibilityService>? = null
    private var bubble: ServiceController<FloatingMicService>? = null

    @Before fun aufbau() {
        fixture.setUp()
        History.clear(app)
        ShadowSettings.setCanDrawOverlays(true)
    }

    @After fun abbau() {
        ShadowRejectingWindowManager.rejectA11yOverlay = false
        bubble?.destroy()
        a11y?.destroy()
        fixture.tearDown()
        History.clear(app)
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** Bedienungshilfe so, wie das System sie verbindet: onCreate, dann onServiceConnected. */
    private fun bedienungshilfeVerbinden() {
        val c = Robolectric.buildService(TextInserterAccessibilityService::class.java).create()
        a11y = c
        ReflectionHelpers.callInstanceMethod<Unit>(c.get(), "onServiceConnected")
        idle()
    }

    private fun knopfDienstAnlegen(): FloatingMicService {
        val c = Robolectric.buildService(FloatingMicService::class.java).create()
        bubble = c
        return c.get()
    }

    /** Fenster des Knopf-Dienstes auf dem WindowManager der Bedienungshilfe bzw. des Dienstes. */
    private fun fenster(service: FloatingMicService): List<View> = listOfNotNull(
        TextInserterAccessibilityService.overlayWindowManager(),
        service.getSystemService(Context.WINDOW_SERVICE) as WindowManager,
    ).flatMap { (Shadow.extract(it) as ShadowWindowManagerImpl).views }.distinct()

    private fun typ(v: View) = (v.layoutParams as WindowManager.LayoutParams).type

    private fun knopf(service: FloatingMicService): View =
        fenster(service).single { (it.layoutParams as WindowManager.LayoutParams).title == FloatingMicService.WINDOW_TITLE }

    private fun panel(service: FloatingMicService): View? = fenster(service).firstOrNull { it.tag == HistoryPanel.WINDOW_TITLE }

    private var downAt = 0L

    private fun touch(target: View, action: Int, at: Long) {
        if (action == MotionEvent.ACTION_DOWN) downAt = at
        val e = MotionEvent.obtain(downAt, at, action, 10f, 10f, 0)
        target.dispatchTouchEvent(e)
        e.recycle()
    }

    /** Doppeltipp aus der Ruhe an der echten Touch-Naht des Knopfs (Abstaende wie BubbleHistoryGestureTest). */
    private fun doppeltipp(service: FloatingMicService) {
        // Ruhe vor der Geste: ein frueherer Doppeltipp liegt ausserhalb des 300-ms-Fensters.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        val b = knopf(service).findViewById<View>(R.id.bubble)
        val t = SystemClock.uptimeMillis()
        touch(b, MotionEvent.ACTION_DOWN, t)
        touch(b, MotionEvent.ACTION_UP, t + 50)
        touch(b, MotionEvent.ACTION_DOWN, t + 250)
        touch(b, MotionEvent.ACTION_UP, t + 300)
    }

    @Test fun abgelehntesTokenBeimOeffnenKeinAbsturzPanelBleibtZu() {
        bedienungshilfeVerbinden()
        val service = knopfDienstAnlegen()
        assertEquals(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, typ(knopf(service)))
        // Token der Bedienungshilfe inzwischen verworfen (Neu-Binden laeuft), der Knopf steht noch.
        ShadowRejectingWindowManager.rejectA11yOverlay = true

        doppeltipp(service) // ohne Abfangen: BadTokenException aus HistoryPanel.show
        idle()
        assertFalse("Panel meldet sich offen ohne Fenster", service.history.isShown)
        assertNull("Panel-Fenster angelegt", panel(service))
        assertNotNull("Knopf weg", knopf(service))
    }

    @Test fun umzugAufNeueVerbindungSchliesstDasPanelUndOeffnetEsDort() {
        // Knopf startet vor der Bedienungshilfe als App-Overlay; Panel offen.
        val service = knopfDienstAnlegen()
        assertEquals(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, typ(knopf(service)))
        doppeltipp(service)
        assertTrue("Doppeltipp hat das Panel nicht geoeffnet", service.history.isShown)
        // Robolectric teilt einen WindowManager zwischen allen Diensten; auf dem Geraet hat jede Verbindung ihren
        // eigenen. Der Knopf steht hier wie nach einer frueheren Verbindung auf einem anderen WindowManager.
        val frueher = app.createConfigurationContext(app.resources.configuration)
            .getSystemService(Context.WINDOW_SERVICE) as WindowManager
        assertNotSame(service.getSystemService(Context.WINDOW_SERVICE), frueher)
        ReflectionHelpers.setField(service, "wm", frueher)

        bedienungshilfeVerbinden() // overlayConnected -> Umzug in Ruhe
        assertEquals(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, typ(knopf(service)))
        assertFalse("Panel blieb auf der alten Verbindung offen", service.history.isShown)
        assertNull(panel(service))

        doppeltipp(service)
        val p = panel(service)
        assertNotNull("Doppeltipp hat das Panel nicht geoeffnet", p)
        assertEquals("Panel nicht auf dem WindowManager der Bedienungshilfe", WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, typ(p!!))
    }
}
