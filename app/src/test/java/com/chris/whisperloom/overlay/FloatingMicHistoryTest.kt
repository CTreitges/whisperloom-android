package com.chris.whisperloom.overlay

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import android.os.Looper
import android.text.InputType
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.R
import com.chris.whisperloom.a11y.FocusLock
import com.chris.whisperloom.a11y.TextInserterAccessibilityService
import com.chris.whisperloom.history.History
import com.chris.whisperloom.history.HistorySource
import com.chris.whisperloom.history.Processing
import com.chris.whisperloom.llm.OfflineRefineFixture
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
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
import org.robolectric.shadows.ShadowToast
import org.robolectric.shadows.ShadowWindowManagerImpl
import java.time.Duration

/**
 * Der schwebende Knopf schreibt jedes Diktat VOR dem Einfuegen in den Verlauf — nie, wenn das
 * Fokusfeld der Bedienungshilfe ein Passwortfeld ist. Ohne Bedienungshilfe landet der Text in der
 * Zwischenablage (Ziel unbekannt) und kommt in den Verlauf.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FloatingMicHistoryTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val fixture = OfflineRefineFixture(app)
    private val originalTarget = FloatingMicService.targetLock
    private lateinit var controller: ServiceController<FloatingMicService>
    private lateinit var bubble: View

    @Before fun aufbau() {
        fixture.setUp()
        History.clear(app)
        ShadowSettings.setCanDrawOverlays(true)
        controller = Robolectric.buildService(FloatingMicService::class.java).create()
        val wm = controller.get().getSystemService(Context.WINDOW_SERVICE)
        bubble = Shadow.extract<ShadowWindowManagerImpl>(wm).views.single().findViewById(R.id.bubble)
    }

    @After fun abbau() {
        FloatingMicService.targetLock = originalTarget
        fixture.tearDown()
        controller.destroy()
        History.clear(app)
    }

    private fun clip(): String? =
        app.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()

    /** Tippen (Aufnahme), Tippen (senden) — bis der Text in der Zwischenablage liegt. */
    private fun diktieren() {
        bubble.performClick()
        fixture.awaitRecorded()
        bubble.performClick()
        fixture.waitFor("Text nicht eingefuegt") { clip() != null }
    }

    @Test fun diktatLandetImVerlauf() {
        diktieren()

        val entry = History.list(app).single()
        assertEquals(HistorySource.BUBBLE, entry.source)
        assertEquals("also ähm hallo welt", entry.raw)
        assertEquals("Lokal verbessert.", entry.versions.getValue(Processing.POLISH_PLAIN).text)
    }

    /** Stirbt der Aufnahme-Thread, sendet der Knopf das Aufgenommene, statt weiter "Aufnahme" zu zeigen. */
    @Test fun mikrofonFaelltWegUndDerKnopfSendetDasAufgenommene() {
        fixture.micFails = true
        bubble.performClick()
        fixture.awaitRecorded()
        val until = System.currentTimeMillis() + 5_000
        while (clip() == null) {
            if (System.currentTimeMillis() > until) fail("Knopf bleibt in der Aufnahme")
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
            Thread.sleep(10)
        }
        assertEquals("also ähm hallo welt", History.list(app).single().raw)
    }

    /**
     * Passwortfeld (UX-Spec §6.22): nicht einfuegen, nicht in die Zwischenablage, nicht in den
     * Verlauf — nur ein Hinweis. Bis CTR-274 wurde hier trotzdem eingefuegt.
     */
    @Test fun ausDemPasswortfeldNicht() {
        FloatingMicService.targetLock = { FocusLock.PASSWORD }
        val blocked = app.getString(R.string.float_password_blocked)
        bubble.performClick()
        fixture.awaitRecorded()
        bubble.performClick()
        fixture.waitFor("Kein Hinweis aufs Passwortfeld") { ShadowToast.getTextOfLatestToast() == blocked }
        assertNull("nichts in der Zwischenablage", clip())
        assertEquals(0, History.count(app))
        assertEquals(app.getString(R.string.cd_bubble_idle), bubble.contentDescription?.toString())
        assertEquals("die Aufnahme geht nicht an die Erkennung (Audit B8)", 0, fixture.transcriptions.get())
    }

    /** Der Fokus springt erst waehrend der Erkennung ins Passwortfeld: die Sperre vor dem Einfuegen gilt weiter. */
    @Test fun springtDerFokusBeimSendenInsPasswortfeldBleibtAllesGesperrt() {
        FloatingMicService.targetLock = { if (fixture.transcriptions.get() == 0) FocusLock.NONE else FocusLock.PASSWORD }
        val blocked = app.getString(R.string.float_password_blocked)
        bubble.performClick()
        fixture.awaitRecorded()
        bubble.performClick()
        fixture.waitFor("Kein Hinweis aufs Passwortfeld") { ShadowToast.getTextOfLatestToast() == blocked }
        assertEquals(1, fixture.transcriptions.get())
        assertNull("nichts in der Zwischenablage", clip())
        assertEquals(0, History.count(app))
    }

    /** Ein unklarer Wirt kann sich bis zum Einfuegen klaeren: Er haelt die Erkennung nicht auf. */
    @Test fun unklarerWirtHaeltDieErkennungNichtAuf() {
        FloatingMicService.targetLock = { if (fixture.transcriptions.get() == 0) FocusLock.UNCLEAR_HOST else FocusLock.NONE }
        diktieren()
        assertEquals(1, fixture.transcriptions.get())
        assertEquals(1, History.count(app))
    }

    @Test fun verlaufAusSchreibtNichts() {
        History.setEnabled(app, false)
        diktieren()
        assertEquals(0, History.count(app))
    }

    @Test fun passwortfeldLautKnotenOderEingabetyp() {
        fun knoten(password: Boolean, inputType: Int) = AccessibilityNodeInfo().apply {
            isPassword = password
            this.inputType = inputType
        }
        val text = InputType.TYPE_CLASS_TEXT
        assertTrue(TextInserterAccessibilityService.isPassword(knoten(true, text)))
        assertTrue(TextInserterAccessibilityService.isPassword(knoten(false, text or InputType.TYPE_TEXT_VARIATION_PASSWORD)))
        assertFalse(TextInserterAccessibilityService.isPassword(knoten(false, text)))
        assertFalse(TextInserterAccessibilityService.isPassword(knoten(false, text or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)))
    }

    /** Naht fuer Wege ohne Diktat (Verlauf-Panel, #65): folgt [FloatingMicService.targetLock], unklarer Wirt sperrt mit. */
    @Test fun targetIsPasswordFolgtDerSperreStreng() {
        val originalIsPassword = FloatingMicService.targetIsPassword
        try {
            FloatingMicService.targetLock = { strict -> if (strict) FocusLock.UNCLEAR_HOST else FocusLock.NONE }
            assertTrue("unklarer Wirt sperrt das Panel", FloatingMicService.targetIsPassword())
            FloatingMicService.targetLock = { FocusLock.PASSWORD }
            assertTrue(FloatingMicService.targetIsPassword())
            FloatingMicService.targetLock = { FocusLock.NONE }
            assertFalse(FloatingMicService.targetIsPassword())
            FloatingMicService.targetIsPassword = { true }
            assertTrue("setzbar wie vorher", FloatingMicService.targetIsPassword())
        } finally {
            FloatingMicService.targetIsPassword = originalIsPassword
        }
    }

    @Test fun ohneBedienungshilfeIstDasZielUnbekannt() {
        assertEquals(FocusLock.NONE, TextInserterAccessibilityService.focusLock(startedAtUnknownHost = true))
    }
}
