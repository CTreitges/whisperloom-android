package com.chris.whisperloom.overlay

import android.content.ClipboardManager
import android.content.Context
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.CustomMode
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.R
import com.chris.whisperloom.RefineMode
import com.chris.whisperloom.RefinePlan
import com.chris.whisperloom.RefineRoute
import com.chris.whisperloom.RefineWay
import com.chris.whisperloom.llm.OfflineRefineFixture
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
import org.robolectric.shadows.ShadowToast
import org.robolectric.shadows.ShadowWindowManagerImpl
import java.time.Duration

/**
 * INTEGRATION-B M4: Ein eigener Modus ist aktiv (Tastatur-Leiste oder Seite Modi), dann waehlt der Knopf im
 * Modus-Kreuz bzw. per TalkBack-Aktion eine eingebaute Stufe. Vorher setzte der Knopf nur `refine.stage`; der
 * eigene Modus galt weiter vor der Stufe ([Prefs.refinementFor]) — der Toast sagte "Aus", und der Text ging
 * mit der Anweisung des eigenen Modus an das Textmodell. Echte Naht: Touch an den echten Knopf des Dienstes,
 * Diktat ueber Erkennung und lokales Textmodell der [OfflineRefineFixture] (das Textmodell zeichnet jeden
 * Aufruf mit Systemtext und Nutzertext auf).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FloatingMicCustomModeTest {

    private val app: android.app.Application = ApplicationProvider.getApplicationContext()
    private val fixture = OfflineRefineFixture(app)
    private var controller: ServiceController<FloatingMicService>? = null
    private lateinit var bubble: View
    private lateinit var wm: Any
    private val holdMs = ViewConfiguration.getLongPressTimeout().toLong()
    private val prefs get() = Prefs(app)

    private val cx get() = app.resources.displayMetrics.widthPixels / 2f
    private val cy get() = app.resources.displayMetrics.heightPixels / 2f
    private val reach get() = 110 * app.resources.displayMetrics.density

    private val brief = CustomMode("brief", "Brief", ANWEISUNG)

    @Before fun aufbau() {
        fixture.setUp()
        ShadowSettings.setCanDrawOverlays(true)
        // Eigener Modus aktiv wie nach einer Wahl in der Tastatur-Leiste; freigeschaltet wie "Prompt" (V7).
        prefs.apply {
            promptLevelEnabled = true
            customModes = listOf(brief)
            customActiveId = brief.id
            slotKeys = listOf("polish", "custom:brief", "summarize", "prompt")
        }
    }

    @After fun abbau() {
        controller?.destroy()
        fixture.tearDown()
    }

    private fun starten() {
        val c = Robolectric.buildService(FloatingMicService::class.java).create()
        controller = c
        wm = c.get().getSystemService(Context.WINDOW_SERVICE)
        bubble = Shadow.extract<ShadowWindowManagerImpl>(wm).views.first().findViewById(R.id.bubble)
    }

    private var downAt = 0L

    private fun touch(action: Int, x: Float = cx, y: Float = cy, at: Long = SystemClock.uptimeMillis()) {
        if (action == MotionEvent.ACTION_DOWN) downAt = at
        val e = MotionEvent.obtain(downAt, at, action, x, y, 0)
        bubble.dispatchTouchEvent(e)
        e.recycle()
    }

    private fun warten(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    /** Mit "Prompt" fuenf Ziele im Bogen nach oben: links = Aus, links oben = Glaetten. */
    private fun haltenUndWischen(dx: Float, dy: Float) {
        touch(MotionEvent.ACTION_DOWN)
        warten(holdMs + 50)
        fixture.awaitRecorded()
        for (step in 1..4) touch(MotionEvent.ACTION_MOVE, cx + dx * reach * step / 4, cy + dy * reach * step / 4)
        touch(MotionEvent.ACTION_UP, cx + dx * reach, cy + dy * reach, at = downAt + holdMs + 2_000)
    }

    private fun clip(): String? =
        app.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()

    /** Alle Aufrufe des Textmodells (Systemtext + Nutzertext). */
    private fun modellAufrufe(): List<Pair<String, String>> = fixture.made.flatMap { m -> synchronized(m.calls) { m.calls.toList() } }

    private fun mitAnweisung() = modellAufrufe().filter { (system, user) -> ANWEISUNG in system || ANWEISUNG in user }

    private fun modeToast(mode: RefineMode) =
        app.getString(R.string.float_mode_set, app.getString(ModeCrossWindow.labelRes(mode)))

    @Test fun vorbedingungDerEigeneModusLaeuftVorDerStufe() {
        assertEquals(RefineMode.INSTRUCT, prefs.refinementFor(RefineWay.DICTATION).mode)
        assertEquals(brief, prefs.refinementFor(RefineWay.DICTATION).custom)
    }

    @Test fun kreuzAufAusBeendetDenEigenenModusUndSendetOhneAnweisung() {
        starten()
        haltenUndWischen(dx = -1f, dy = 0f)
        fixture.waitFor("Diktat mit Aus nicht gesendet") { clip() != null }

        // "Aus": kein Aufruf des Textmodells mit der Anweisung des eigenen Modus (zuerst, damit ein Rot-Lauf den Abfluss zeigt).
        assertEquals("Anweisung ging trotz Aus an das Textmodell", 0, mitAnweisung().size)
        // Nach dem Modus-Toast kommt der Kopier-Hinweis (ohne Bedienungshilfe): gezeigt wurde er trotzdem.
        assertTrue(ShadowToast.showedToast(modeToast(RefineMode.OFF)))
        assertEquals(RefineMode.OFF, prefs.refineMode)
        assertEquals("eigener Modus beendet", "", prefs.customActiveId)
        assertEquals(RefineMode.OFF, prefs.refinementFor(RefineWay.DICTATION).mode)
        assertNull(prefs.refinementFor(RefineWay.DICTATION).custom)
        assertEquals(RefineRoute.Raw(null), RefinePlan.of(app, prefs, prefs.refinementFor(RefineWay.DICTATION).mode).route)
        // "Aus": ueberhaupt kein Aufruf des Textmodells.
        assertEquals(0, modellAufrufe().size)
        assertNotEquals("Lokal verbessert.", clip())
        assertEquals(1, fixture.transcriptions.get())
    }

    @Test fun kreuzAufGlaettenGlaettetStattDieAnweisungZuSchicken() {
        starten()
        haltenUndWischen(dx = -0.7071f, dy = -0.7071f)
        fixture.waitFor("Diktat mit Glaetten nicht gesendet") { clip() != null }

        assertEquals("Anweisung des eigenen Modus ging statt Glaetten an das Textmodell", 0, mitAnweisung().size)
        assertTrue(ShadowToast.showedToast(modeToast(RefineMode.POLISH)))
        assertEquals("", prefs.customActiveId)
        assertEquals(RefineMode.POLISH, prefs.refinementFor(RefineWay.DICTATION).mode)
        assertTrue("Glaetten lief nicht ueber das Textmodell", modellAufrufe().isNotEmpty())
        assertEquals("Lokal verbessert.", clip())
    }

    @Test fun talkBackZeigtDenEigenenModusUndDieStufenwahlBeendetIhn() {
        starten()
        val info = bubble.createAccessibilityNodeInfo()
        assertEquals(app.getString(R.string.float_mode_set, brief.name), info.stateDescription?.toString())
        val labels = info.actionList.mapNotNull { it.label?.toString() }
        for (mode in ModeCross.modes(promptEnabled = true)) {
            val active = app.getString(R.string.cd_bubble_action_mode_active, app.getString(ModeCrossWindow.labelRes(mode)))
            assertFalse("$active angesagt, obwohl der eigene Modus laeuft: $labels", active in labels)
        }

        val summarize = app.getString(R.string.cd_bubble_action_mode, app.getString(R.string.kb_level_summarize))
        val id = info.actionList.single { it.label?.toString() == summarize }.id
        assertTrue(bubble.performAccessibilityAction(id, null))
        warten(0)
        assertEquals("", prefs.customActiveId)
        assertEquals(RefineMode.SUMMARIZE, prefs.refinementFor(RefineWay.DICTATION).mode)
        assertEquals(modeToast(RefineMode.SUMMARIZE), bubble.createAccessibilityNodeInfo().stateDescription?.toString())
    }

    /** Todo 01a25c16-4a05: eigener Modus aus- oder eingeschaltet ausserhalb des Knopfs (Tastatur-Leiste) → Ansage sofort neu. */
    @Test fun eigenerModusAusDerTastaturLeisteAktualisiertTalkBack() {
        starten()
        prefs.customActiveId = "" // z. B. Stufe in der Leiste der eigenen Tastatur gewaehlt
        warten(0)
        val stage = prefs.activeStage()!!
        val info = bubble.createAccessibilityNodeInfo()
        assertEquals(modeToast(stage), info.stateDescription?.toString())
        val active = app.getString(R.string.cd_bubble_action_mode_active, app.getString(ModeCrossWindow.labelRes(stage)))
        assertTrue("Stufe als aktive Aktion: ${info.actionList.map { it.label }}", info.actionList.any { it.label?.toString() == active })

        prefs.customActiveId = brief.id
        warten(0)
        assertEquals(app.getString(R.string.float_mode_set, brief.name), bubble.createAccessibilityNodeInfo().stateDescription?.toString())
    }

    /** Umbenennen des laufenden eigenen Modus (Modi-Seite, Sync) aendert nur die Liste: Ansage nennt sofort den neuen Namen. */
    @Test fun umbenennenDesEigenenModusAktualisiertTalkBack() {
        starten()
        prefs.customModes = listOf(brief.copy(name = "Brief an Oma"))
        warten(0)
        assertEquals(app.getString(R.string.float_mode_set, "Brief an Oma"), bubble.createAccessibilityNodeInfo().stateDescription?.toString())
    }

    /** Daten-Erhalt: die Wahl beendet nur den aktiven Modus; eigene Modi und Plaetze bleiben, wie sie waren. */
    @Test fun stufenwahlLaesstEigeneModiUndPlaetzeStehen() {
        val slotsVorher = prefs.slotKeys
        starten()
        val summarize = app.getString(R.string.cd_bubble_action_mode, app.getString(R.string.kb_level_summarize))
        val id = bubble.createAccessibilityNodeInfo().actionList.single { it.label?.toString() == summarize }.id
        bubble.performAccessibilityAction(id, null)
        warten(0)
        assertEquals(listOf(brief), prefs.customModes)
        assertEquals(slotsVorher, prefs.slotKeys)
        assertTrue(prefs.promptLevelEnabled)
    }

    private companion object {
        const val ANWEISUNG = "Schreib das als Brief an Oma."
    }
}
