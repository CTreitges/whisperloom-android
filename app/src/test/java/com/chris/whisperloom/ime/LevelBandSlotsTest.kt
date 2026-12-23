package com.chris.whisperloom.ime

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.Button
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.AppNav
import com.chris.whisperloom.CustomMode
import com.chris.whisperloom.Engine
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.R
import com.chris.whisperloom.RefineMode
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
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * Modus-Leiste der Tastatur (WA-KB-SLOTS): „Aus“ + 4 Plätze aus `refine.slots` + „Eigene“, am echten Dienst über die
 * echte Touch-Naht (MotionEvent an die echte Taste, Klick und langes Drücken laufen durch View.onTouchEvent).
 *
 * Die Tasten werden über ihre Position in der Leiste und ihren Text gesucht, Routen und Texte wörtlich: so kompiliert
 * der Test auch gegen den Stand vor der Änderung und ist dort rot (Rot-Lauf).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class LevelBandSlotsTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val prefs = Prefs(app)
    private lateinit var service: WhisperLoomInputMethodService
    private lateinit var root: View

    private val row: ViewGroup get() = root.findViewById(R.id.refine_row)
    private val statusText: String get() = root.findViewById<TextView>(R.id.status).text.toString()

    private fun modus(n: Int) = CustomMode(id = "m$n", name = "Modus $n", instruction = "Anweisung $n")

    @Before fun aufbau() {
        // KI-Zugang vollständig (eigener Server ohne Schlüssel); ins Netz geht der Test nie.
        prefs.language = "de"
        prefs.engine = Engine.ONLINE
        prefs.sttProviderId = "custom"
        prefs.apiBaseUrl = "http://127.0.0.1:9/v1"
        prefs.llmModel = "zugang-modell"
        prefs.promptLevelEnabled = true
    }

    @After fun abbau() {
        if (::service.isInitialized) {
            service.onFinishInputView(true)
            service.onDestroy()
        }
    }

    /**
     * Die echte Tastatur-View in einem echten Fenster: Klick und langes Drücken laufen in View.onTouchEvent über
     * post()/postDelayed() — ohne Fenster blieben sie in der Warteschlange der View liegen.
     */
    private fun tastatur() {
        service = Robolectric.buildService(WhisperLoomInputMethodService::class.java).create().get()
        root = service.onCreateInputView()
        Robolectric.buildActivity(Activity::class.java).setup().get().setContentView(root)
        auslegen()
    }

    private fun auslegen() = idle()

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun event(v: View, action: Int, down: Long) {
        val ev = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, v.width / 2f, v.height / 2f, 0)
        assertTrue("Taste nimmt die Berührung nicht an", v.dispatchTouchEvent(ev) || action != MotionEvent.ACTION_DOWN)
        ev.recycle()
    }

    /** Tipp: ACTION_DOWN + ACTION_UP an die echte View, dann den Klick ausführen lassen. */
    private fun tippe(v: View) {
        assertTrue("Taste nicht ausgelegt", v.width > 0 && v.height > 0)
        val down = SystemClock.uptimeMillis()
        event(v, MotionEvent.ACTION_DOWN, down)
        event(v, MotionEvent.ACTION_UP, down)
        idle()
        auslegen()
    }

    /** Langes Drücken: ACTION_DOWN, die Long-Press-Zeit verstreichen lassen, ACTION_UP. */
    private fun halte(v: View) {
        val down = SystemClock.uptimeMillis()
        event(v, MotionEvent.ACTION_DOWN, down)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ViewConfiguration.getLongPressTimeout() + 100L))
        event(v, MotionEvent.ACTION_UP, down)
        idle()
        auslegen()
    }

    private fun leisteAuf() {
        tippe(root.findViewById(R.id.key_refine))
        assertEquals("Leiste nicht aufgeklappt", View.VISIBLE, row.visibility)
    }

    private fun taste(i: Int): Button? = row.getChildAt(i) as? Button
    private fun sichtbar(): List<Button> = (0 until row.childCount).mapNotNull { taste(it) }.filter { it.visibility == View.VISIBLE }
    private fun texte(): List<String> = sichtbar().map { it.text.toString() }
    private fun eigene(): Button = taste(5) ?: error("Kein Platz „Eigene“ in der Leiste")

    /** Wie TalkBack: nur, was samt Eltern sichtbar ist. */
    private fun finde(v: View, pred: (View) -> Boolean): View? {
        if (v.visibility != View.VISIBLE) return null
        if (pred(v)) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) finde(v.getChildAt(i), pred)?.let { return it }
        return null
    }

    private fun mitText(text: String): View? = finde(root) { it is TextView && it.text.toString() == text }

    private fun alleWerte(): Map<String, Any?> = app.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).all.toMap()

    // --- Plätze aus refine.slots ------------------------------------------------------------------

    @Test fun ohneGespeichertePlaetzeAusUndDieVierStandardPlaetze() {
        tastatur()
        leisteAuf()
        assertEquals(listOf("Aus", "Glätten", "Schöner", "Prompt", "Anweisung"), texte())
    }

    @Test fun plaetzeKommenAusRefineSlotsAuchEigeneModi() {
        prefs.customModes = listOf(modus(1), CustomMode("brief", "Brief", "Schreib einen Brief"))
        prefs.slotKeys = listOf("summarize", "custom:brief", "polish", "beautify")
        tastatur()
        leisteAuf()
        assertEquals(listOf("Aus", "Kürzen", "Brief", "Glätten", "Schöner", "Eigene"), texte())
    }

    @Test fun ungueltigeSlotsFallenAufDenStandard() {
        // Nicht genau 4 lang: ganz Standard.
        app.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).edit().putString("refine_slots", "[\"summarize\",\"polish\"]").commit()
        tastatur()
        leisteAuf()
        assertEquals(listOf("Aus", "Glätten", "Schöner", "Prompt", "Anweisung"), texte())
        service.onDestroy()

        // Unbekannter Schlüssel und eigener Modus ohne Eintrag: nur diese Plätze auf den Standard derselben Position.
        app.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).edit()
            .putString("refine_slots", "[\"gibtsnicht\",\"custom:weg\",\"summarize\",\"polish\"]").commit()
        tastatur()
        leisteAuf()
        assertEquals(listOf("Aus", "Glätten", "Schöner", "Kürzen", "Glätten"), texte())
    }

    @Test fun tippAufEinenPlatzWaehltIhnUndLoeschtDenEigenenModus() {
        prefs.customModes = listOf(modus(1))
        prefs.customActiveId = "m1"
        tastatur()
        leisteAuf()
        assertTrue("aktiver eigener Modus nicht markiert", eigene().isSelected)

        tippe(taste(4)!!) // Anweisung
        assertEquals(RefineMode.INSTRUCT, prefs.refineMode)
        assertEquals("", prefs.customActiveId)
        assertTrue(taste(4)!!.isSelected)
        assertEquals(1, sichtbar().count { it.isSelected })
        assertEquals("Textverbesserung: Nach Anweisung", statusText)

        tippe(taste(0)!!)
        assertEquals(RefineMode.OFF, prefs.refineMode)
        assertTrue(taste(0)!!.isSelected)
    }

    @Test fun aktiverModusOhnePlatzBleibtAktivOhneMarkierung() {
        prefs.refineMode = RefineMode.SUMMARIZE
        tastatur()
        leisteAuf()
        assertEquals("Vertrag V1: kein Platz markiert", 0, sichtbar().count { it.isSelected })
        assertEquals(RefineMode.SUMMARIZE, prefs.refineMode)
    }

    // --- Platz „Eigene“ -----------------------------------------------------------------------------

    @Test fun ohneEigeneModiIstEigeneAusgeblendet() {
        tastatur()
        leisteAuf()
        assertFalse("Eigene ohne eigene Modi sichtbar", texte().contains("Eigene"))
        assertEquals(5, sichtbar().size)
    }

    @Test fun tippWaehltErneuterTippSchaltetWeiter() {
        prefs.customModes = listOf(modus(1), modus(2), modus(3))
        tastatur()
        leisteAuf()
        assertEquals("Eigene", eigene().text.toString())

        tippe(eigene())
        assertEquals("m1", prefs.customActiveId)
        assertTrue(eigene().isSelected)
        assertEquals("Modus 1", eigene().text.toString())
        assertEquals("Textverbesserung: Modus 1", statusText)

        tippe(eigene())
        assertEquals("m2", prefs.customActiveId)
        assertEquals("Modus 2", eigene().text.toString())
        tippe(eigene())
        tippe(eigene())
        assertEquals("nach dem letzten wieder der erste", "m1", prefs.customActiveId)
    }

    @Test fun langesDrueckenListetAlleUndBearbeitenOeffnetDieModi() {
        prefs.customModes = listOf(modus(1), modus(2))
        tastatur()
        leisteAuf()
        halte(eigene())
        assertEquals("langes Drücken wählt nichts", "", prefs.customActiveId)
        assertNotNull("Liste zeigt Modus 2 nicht", mitText("Modus 2"))

        tippe(mitText("Modus 2")!!)
        assertEquals("m2", prefs.customActiveId)
        assertNull("Liste bleibt nach der Wahl offen", mitText("Bearbeiten …"))

        halte(eigene())
        val bearbeiten = mitText("Bearbeiten …")
        assertNotNull("Kein „Bearbeiten …“ in der Liste", bearbeiten)
        tippe(bearbeiten!!)
        val started = shadowOf(app).nextStartedActivity
        assertEquals("modes", started?.getStringExtra(AppNav.EXTRA_ROUTE))
        assertEquals("m2", prefs.customActiveId)
    }

    // --- „Eigene“ startet mit dem zuletzt benutzten Modus (Konzept custom-modes.md §2.1 Punkt 1) -------

    @Test fun nachEinerStufeStartetEigeneMitDemZuletztBenutzten() {
        prefs.customModes = listOf(modus(1), modus(2), modus(3))
        tastatur()
        leisteAuf()
        tippe(eigene())
        tippe(eigene())
        assertEquals("m2", prefs.customActiveId)

        tippe(taste(1)!!) // Glätten
        assertEquals("", prefs.customActiveId)
        assertEquals(RefineMode.POLISH, prefs.refineMode)

        tippe(eigene())
        assertEquals("m2", prefs.customActiveId)
        assertEquals("Textverbesserung: Modus 2", statusText)
        tippe(eigene())
        assertEquals("danach weiter der Reihe nach", "m3", prefs.customActiveId)
    }

    /** Die Stufe kann auch am Knopf-Kreuz oder in den Einstellungen gewählt sein ([Prefs.selectStage]). */
    @Test fun auchNachEinerStufenwahlAusserhalbDerTastatur() {
        prefs.customModes = listOf(modus(1), modus(2))
        prefs.customActiveId = "m2"
        prefs.selectStage(RefineMode.OFF)
        tastatur()
        leisteAuf()
        tippe(eigene())
        assertEquals("m2", prefs.customActiveId)
    }

    /** Update: Die Version davor hat nur den aktiven Modus gespeichert, keinen zuletzt benutzten. */
    @Test fun derAktiveModusAusEinerAelterenVersionZaehltAlsZuletztBenutzt() {
        prefs.customModes = listOf(modus(1), modus(2))
        app.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).edit().putString("refine_custom_active", "m2").commit()
        tastatur()
        leisteAuf()
        tippe(taste(0)!!) // Aus
        assertEquals("", prefs.customActiveId)
        tippe(eigene())
        assertEquals("m2", prefs.customActiveId)
    }

    @Test fun istDerZuletztBenutzteGeloeschtStartetEigeneMitEinemVorhandenen() {
        prefs.customModes = listOf(modus(1), modus(2), modus(3))
        prefs.customActiveId = "m2"
        prefs.selectStage(RefineMode.POLISH)
        prefs.customModes = listOf(modus(1), modus(3))
        tastatur()
        leisteAuf()
        tippe(eigene())
        assertEquals("m1", prefs.customActiveId)
        assertEquals("Textverbesserung: Modus 1", statusText)
    }

    /** Auch der gerade aktive Modus kann gelöscht werden; kommt seine ID per Import wieder, ist er nicht vorgemerkt. */
    @Test fun derGeloeschteAktiveModusBleibtNichtVorgemerkt() {
        prefs.customModes = listOf(modus(1), modus(2))
        prefs.customActiveId = "m2"
        prefs.customModes = listOf(modus(1))
        prefs.customModes = listOf(modus(1), modus(2))
        tastatur()
        leisteAuf()
        tippe(eigene())
        assertEquals("m1", prefs.customActiveId)
    }

    @Test fun ohneEigeneModiSchreibtDieStufenwahlNichtsNeues() {
        tastatur()
        leisteAuf()
        tippe(taste(1)!!)
        tippe(taste(0)!!)
        assertEquals(emptySet<String>(), alleWerte().keys.filter { it.startsWith("refine_custom") }.toSet() - "refine_custom_active")
    }

    // --- Mengentest: 60 eigene Modi ------------------------------------------------------------------

    @Test fun sechzigEigeneModiDurchschaltbarUndInDerListeErreichbar() {
        prefs.customModes = (1..60).map(::modus)
        tastatur()
        leisteAuf()
        for (n in 1..60) {
            tippe(eigene())
            assertEquals("Durchschalten bei $n", "m$n", prefs.customActiveId)
        }
        tippe(eigene())
        assertEquals("nach 60 wieder der erste", "m1", prefs.customActiveId)

        halte(eigene())
        for (n in listOf(1, 30, 60)) assertNotNull("Modus $n fehlt in der Liste", mitText("Modus $n"))
        val letzter = mitText("Modus 60")!!
        val scroll = finde(root) { it is ScrollView } as ScrollView
        assertTrue("Liste mit 60 Modi nicht scrollbar", scroll.getChildAt(0).height > scroll.height)
        scroll.scrollTo(0, letzter.top)
        idle()
        tippe(letzter)
        assertEquals("m60", prefs.customActiveId)
    }

    // --- Gesperrt (Freischaltung wie „Prompt“) und ohne KI-Zugang (Befund R14) --------------------------

    @Test fun gesperrterPlatzSichtbarMitHinweisOhneAufruf() {
        prefs.promptLevelEnabled = false
        prefs.customModes = listOf(modus(1))
        prefs.refineMode = RefineMode.BEAUTIFY
        tastatur()
        leisteAuf()
        val prompt = taste(3)!!
        assertEquals("Prompt", prompt.text.toString())
        assertEquals(View.VISIBLE, prompt.visibility)
        assertTrue("gesperrter Platz ohne Hinweiszeichen", prompt.compoundDrawablesRelative[1] != null)
        assertTrue("Beschreibung sagt nicht „gesperrt“", prompt.contentDescription.toString().contains("gesperrt"))
        val vorher = alleWerte()

        tippe(prompt)
        tippe(taste(4)!!)
        tippe(eigene())
        halte(eigene())
        assertEquals("gesperrter Tipp hat Einstellungen geschrieben", vorher, alleWerte())
        assertEquals(RefineMode.BEAUTIFY, prefs.refineMode)
        assertNull("Liste trotz Sperre offen", mitText("Bearbeiten …"))
        assertEquals("Modus gesperrt — tippe, um ihn unter Erweitert freizuschalten", statusText)
        root.findViewById<View>(R.id.status).performClick()
        assertEquals(AppNav.ROUTE_ADVANCED, shadowOf(app).nextStartedActivity?.getStringExtra(AppNav.EXTRA_ROUTE))
    }

    @Test fun gesperrtePlaetzeSindLesbar() {
        prefs.promptLevelEnabled = false
        tastatur()
        leisteAuf()
        val prompt = taste(3)!!
        val grund = app.getColor(R.color.loom_surfaceContainerHigh)
        val kontrast = ColorUtils.calculateContrast(prompt.currentTextColor, grund)
        assertTrue("Kontrast gesperrt $kontrast < 4,5", kontrast >= 4.5)
    }

    @Test fun ohneKiZugangFuehrtDerTippZumKiZugang() {
        prefs.llmModel = ""
        tastatur()
        leisteAuf()
        val glaetten = taste(1)!!
        assertTrue("Platz ohne Zugang nicht antippbar", glaetten.isEnabled)
        assertTrue("ohne Zugang kein Hinweiszeichen", glaetten.compoundDrawablesRelative[1] != null)
        val kontrast = ColorUtils.calculateContrast(glaetten.currentTextColor, app.getColor(R.color.loom_surfaceContainerHigh))
        assertTrue("Kontrast ohne Zugang $kontrast < 4,5", kontrast >= 4.5)
        val vorher = alleWerte()
        tippe(glaetten)
        assertEquals(vorher, alleWerte())
        assertEquals(AppNav.ROUTE_LLM_ACCESS, shadowOf(app).nextStartedActivity?.getStringExtra(AppNav.EXTRA_ROUTE))
        tippe(taste(0)!!)
        assertEquals("Aus bleibt wählbar", RefineMode.OFF, prefs.refineMode)
    }

    // --- Daten-Erhalt: nur refine.stage und refine.customActive -----------------------------------------

    @Test fun tastaturSchreibtNurStufeUndAktivenEigenenModus() {
        prefs.customModes = listOf(modus(1), modus(2).copy(extra = "{\"farbe\":\"blau\"}"))
        prefs.slotKeys = listOf("custom:m2", "summarize", "prompt", "instruct")
        prefs.refineMode = RefineMode.POLISH
        app.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).edit().putString("fremd_neuer", "bleibt").commit()
        val vorher = alleWerte()
        tastatur()
        leisteAuf()

        tippe(taste(1)!!) // custom:m2
        tippe(taste(2)!!) // Kürzen
        tippe(eigene())
        halte(eigene())
        tippe(mitText("Modus 2")!!)

        val nachher = alleWerte()
        val geaendert = (vorher.keys + nachher.keys).filter { vorher[it] != nachher[it] }.toSet()
        assertTrue("fremde Felder geändert: $geaendert", (geaendert - setOf("refine_mode", "refine_custom_active", "refine_custom_last")).isEmpty())
        assertEquals("m2", prefs.customActiveId)
        assertEquals(RefineMode.SUMMARIZE, prefs.refineMode)
        assertEquals("{\"farbe\":\"blau\"}", prefs.customModes[1].extra)
    }
}
