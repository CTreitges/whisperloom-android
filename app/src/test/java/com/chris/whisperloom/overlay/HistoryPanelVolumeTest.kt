package com.chris.whisperloom.overlay

import android.app.Application
import android.content.ClipboardManager
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.R
import com.chris.whisperloom.history.History
import com.chris.whisperloom.history.HistoryEntry
import com.chris.whisperloom.history.HistorySource
import com.chris.whisperloom.history.HistoryVersion
import com.chris.whisperloom.history.Processing
import com.chris.whisperloom.llm.OfflineRefineFixture
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
import java.io.File
import java.security.MessageDigest

/**
 * Mengentest (WA-BTN-HISTORY): 500 Verlaufseintraege als Vorbestand-Dateien im Format des Verlaufs.
 * Das Panel im Knopf-Fenster laedt alle, scrollt bis zum aeltesten, kopiert und verarbeitet einen
 * Eintrag neu. Oeffnen, Scrollen und Kopieren lassen jede Datei byte-gleich; "Neu verarbeiten"
 * schreibt nur ueber den bestehenden Weg (History.reprocess) die neue Fassung in genau einen Eintrag.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HistoryPanelVolumeTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val fixture = OfflineRefineFixture(app)
    private lateinit var controller: ServiceController<FloatingMicService>
    private val panel get() = controller.get().history

    @Before fun aufbau() {
        fixture.setUp()
        History.clear(app)
        Prefs(app).apply {
            historyEnabled = true
            historySize = 500
        }
        vorbestand()
        ShadowSettings.setCanDrawOverlays(true)
        controller = Robolectric.buildService(FloatingMicService::class.java).create()
    }

    @After fun abbau() {
        controller.destroy()
        fixture.tearDown()
        History.clear(app)
    }

    /** 500 Dateien wie History.record sie schreibt: Id = Zeit + 8 Hex, neueste = groesste Id. */
    private fun vorbestand() {
        val dir = History.dir(app).apply { mkdirs() }
        val start = 1_765_000_000_000L
        for (i in 0 until COUNT) {
            val at = start + i * 60_000L
            val id = "%013d-%08x".format(at, i)
            val entry = HistoryEntry(
                id, at, if (i % 2 == 0) HistorySource.BUBBLE else HistorySource.KEYBOARD, "de", 4_000,
                "roh $i also ähm", Processing.POLISH_PLAIN,
                mapOf(Processing.POLISH_PLAIN to HistoryVersion("Diktat $i.", at, "Test")),
            )
            File(dir, "$id.json").writeText(entry.toJson().toString())
        }
    }

    private fun stand(): Map<String, String> =
        History.dir(app).listFiles().orEmpty().associate { f ->
            f.name to MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
        }

    private fun clip(): String? =
        app.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()

    /** Fenstergroesse wie auf einem Handy (Robolectric legt Overlay-Fenster nicht selbst aus). */
    private fun auslegen() {
        val root = generateSequence(panel.list as View?) { it.parent as? View }.last()
        root.measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1400, View.MeasureSpec.EXACTLY),
        )
        root.layout(0, 0, 1080, 1400)
    }

    private fun laden() {
        panel.show()
        fixture.waitFor("Panel hat den Verlauf nicht geladen") { panel.list != null }
        auslegen()
    }

    /** Knopf mit [label] in einer Zeile bzw. im Eintrag. */
    private fun knopf(parent: View, label: String): View? {
        if (parent is TextView && parent.text.toString() == label && parent.isClickable) return parent
        if (parent !is ViewGroup) return null
        for (i in 0 until parent.childCount) knopf(parent.getChildAt(i), label)?.let { return it }
        return null
    }

    private fun zeilenText(row: View): String = ((row as LinearLayout).getChildAt(1) as TextView).text.toString()

    @Test fun ladenScrollenUndKopierenLassenJedeDateiUnveraendert() {
        val vorher = stand()
        assertEquals(COUNT, vorher.size)

        laden()
        val list = checkNotNull(panel.list)
        assertEquals(COUNT, list.adapter.count)
        assertEquals("Diktat ${COUNT - 1}.", zeilenText(list.getChildAt(0))) // neueste zuerst

        list.setSelection(COUNT - 1)
        auslegen()
        assertEquals(COUNT - 1, list.lastVisiblePosition)
        val letzte = list.getChildAt(list.childCount - 1)
        assertEquals("Diktat 0.", zeilenText(letzte)) // aeltester Eintrag erreichbar

        checkNotNull(knopf(letzte, app.getString(R.string.btn_hist_copy))).performClick()
        assertEquals("Diktat 0.", clip())

        assertEquals("Oeffnen, Scrollen und Kopieren haben Verlaufsdateien veraendert", vorher, stand())
        panel.hide()
        assertEquals(vorher, stand())
    }

    @Test fun neuVerarbeitenSchreibtNurDieNeueFassungUeberDenBestehendenWeg() {
        val vorher = stand()
        laden()
        val list = checkNotNull(panel.list)
        val zeile = list.getChildAt(0)
        val id = (list.adapter.getItem(0) as HistoryEntry).id

        checkNotNull(knopf(zeile, app.getString(R.string.btn_hist_reprocess))).performClick()
        val detail = checkNotNull(panel.detail)
        assertTrue("Stufen sind nicht aufgeklappt", detail.stagesOpen)
        assertEquals("Eintrag zeigt zuerst die damalige Fassung", Processing.POLISH_PLAIN, detail.shown)

        val beautify = app.getString(ModeCrossWindow.labelRes(com.chris.whisperloom.RefineMode.BEAUTIFY))
        checkNotNull(knopf(detail.view, beautify)).performClick()
        assertEquals(Processing.BEAUTIFY, detail.busy)
        fixture.waitFor("Neu verarbeiten kam nicht zurueck") { detail.busy == null }

        assertNull("rote Hinweiszeile trotz Erfolg: ${detail.error}", detail.error)
        assertEquals(Processing.BEAUTIFY, detail.shown)
        assertEquals("Lokal verbessert.", detail.visibleText)
        // Chip "Ursprungstext" zeigt den Rohtext, Kopieren nimmt das Sichtbare.
        checkNotNull(knopf(detail.view, app.getString(R.string.btn_hist_original))).performClick()
        assertEquals("roh ${COUNT - 1} also ähm", detail.visibleText)
        checkNotNull(knopf(detail.view, app.getString(R.string.btn_hist_copy))).performClick()
        assertEquals("roh ${COUNT - 1} also ähm", clip())

        val nachher = stand()
        assertEquals(vorher.keys, nachher.keys)
        val geaendert = nachher.filter { (name, hash) -> vorher[name] != hash }.keys
        assertEquals("nur der neu verarbeitete Eintrag aendert sich", setOf("$id.json"), geaendert)
        // Format unveraendert: dieselben Felder, Rohtext und alte Fassung bleiben, neue Fassung dazu.
        val json = JSONObject(File(History.dir(app), "$id.json").readText())
        assertEquals(1, json.getInt("v"))
        val entry = assertNotNullEntry(HistoryEntry.fromJson(id, json))
        assertEquals("roh ${COUNT - 1} also ähm", entry.raw)
        assertEquals("Diktat ${COUNT - 1}.", entry.versions[Processing.POLISH_PLAIN]?.text)
        assertEquals("Lokal verbessert.", entry.versions[Processing.BEAUTIFY]?.text)
    }

    @Test fun scheiterndeKiBehaeltDenBisherigenTextMitHinweis() {
        val vorher = stand()
        Prefs(app).engine = com.chris.whisperloom.Engine.ONLINE // ohne Zugang: keine KI-Rechnung moeglich
        laden()
        val list = checkNotNull(panel.list)
        checkNotNull(knopf(list.getChildAt(0), app.getString(R.string.btn_hist_reprocess))).performClick()
        val detail = checkNotNull(panel.detail)
        val beautify = app.getString(ModeCrossWindow.labelRes(com.chris.whisperloom.RefineMode.BEAUTIFY))
        checkNotNull(knopf(detail.view, beautify)).performClick()
        fixture.waitFor("Neu verarbeiten kam nicht zurueck") { detail.busy == null }

        assertNotNull("keine rote Hinweiszeile", detail.error)
        assertEquals(View.VISIBLE, detail.note.visibility)
        assertEquals("Diktat ${COUNT - 1}.", detail.visibleText)
        assertEquals("gescheitert: keine Datei veraendert", vorher, stand())
    }

    private fun assertNotNullEntry(e: HistoryEntry?): HistoryEntry {
        assertNotNull("Eintrag nach dem Neu-Verarbeiten nicht mehr lesbar", e)
        return e!!
    }

    private companion object {
        const val COUNT = 500
    }
}
