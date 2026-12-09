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
import com.chris.whisperloom.history.CustomVersion
import com.chris.whisperloom.history.History
import com.chris.whisperloom.history.HistoryEntry
import com.chris.whisperloom.history.HistorySource
import com.chris.whisperloom.history.HistoryVersion
import com.chris.whisperloom.history.Processing
import com.chris.whisperloom.llm.OfflineRefineFixture
import org.junit.After
import org.junit.Assert.assertEquals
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
 * INTEGRATION-B M5: Diktate mit eigenem Modus legt der Verlauf seit FOLGE-HISTORY-CUSTOM (#78) in `customVersions`
 * mit `customMode` ab, nicht in `versions`. Das Verlaufs-Panel im Knopf las nur `versions` und zeigte und kopierte
 * dann den Rohtext statt des Ergebnisses. Echte Naht: Vorbestand-Datei im Format von [History.record], geladen vom
 * Panel des echten Dienstes; Zeile, Eintrag und Kopieren laufen ueber die echten Views.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HistoryPanelCustomModeTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val fixture = OfflineRefineFixture(app)
    private lateinit var controller: ServiceController<FloatingMicService>
    private val panel get() = controller.get().history

    @Before fun aufbau() {
        fixture.setUp()
        History.clear(app)
        Prefs(app).historyEnabled = true
        vorbestand()
        ShadowSettings.setCanDrawOverlays(true)
        controller = Robolectric.buildService(FloatingMicService::class.java).create()
    }

    @After fun abbau() {
        controller.destroy()
        fixture.tearDown()
        History.clear(app)
    }

    /** Ein Diktat mit eigenem Modus und ein aelteres mit eingebauter Stufe, wie History.record sie schreibt. */
    private fun vorbestand() {
        val dir = History.dir(app).apply { mkdirs() }
        val alt = HistoryEntry(
            "%013d-%08x".format(AT - 60_000, 1), AT - 60_000, HistorySource.BUBBLE, "de", 3_000,
            "roh alt", Processing.POLISH_PLAIN, mapOf(Processing.POLISH_PLAIN to HistoryVersion("Geglaettet.", AT - 60_000, "Test")),
        )
        val eigen = HistoryEntry(
            ID, AT, HistorySource.BUBBLE, "de", 4_000, ROH, Processing.INSTRUCT, emptyMap(),
            custom = listOf(CustomVersion("brief", "Brief", HistoryVersion(ERGEBNIS, AT, "Test"))),
            customMode = "brief",
        )
        listOf(alt, eigen).forEach { File(dir, "${it.id}.json").writeText(it.toJson().toString()) }
    }

    private fun stand(): Map<String, String> =
        History.dir(app).listFiles().orEmpty().associate { f ->
            f.name to MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
        }

    private fun clip(): String? =
        app.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()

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

    private fun knopf(parent: View, label: String): View? {
        if (parent is TextView && parent.text.toString() == label && parent.isClickable) return parent
        if (parent !is ViewGroup) return null
        for (i in 0 until parent.childCount) knopf(parent.getChildAt(i), label)?.let { return it }
        return null
    }

    private fun zeilenText(row: View): String = ((row as LinearLayout).getChildAt(1) as TextView).text.toString()

    @Test fun vorbedingungDasFormatAus78HatKeineFassungInVersions() {
        val entry = checkNotNull(History.get(app, ID))
        assertEquals(emptyMap<Processing, HistoryVersion>(), entry.versions)
        assertEquals(ERGEBNIS, entry.recordedCustom()?.version?.text)
    }

    @Test fun zeileZeigtUndKopiertDasErgebnisDesEigenenModus() {
        val vorher = stand()
        laden()
        val list = checkNotNull(panel.list)
        val zeile = list.getChildAt(0) // neueste zuerst
        assertEquals(ERGEBNIS, zeilenText(zeile))
        assertEquals("Geglaettet.", zeilenText(list.getChildAt(1)))

        checkNotNull(knopf(zeile, app.getString(R.string.btn_hist_copy))).performClick()
        assertEquals(ERGEBNIS, clip())
        assertEquals("Anzeigen und Kopieren haben Verlaufsdateien veraendert", vorher, stand())
    }

    @Test fun eintragZeigtErstDasErgebnisUndDerUrsprungBleibtWaehlbar() {
        val vorher = stand()
        laden()
        panel.showDetail(panel.entries!!.first { it.id == ID }, stagesOpen = false)
        val detail = checkNotNull(panel.detail)
        assertEquals(ERGEBNIS, detail.visibleText)
        assertEquals(ERGEBNIS, detail.text.text.toString())
        assertTrue("Chip mit dem Namen des Modus fehlt", knopf(detail.chips, "Brief") != null)

        checkNotNull(knopf(detail.view, app.getString(R.string.btn_hist_copy))).performClick()
        assertEquals(ERGEBNIS, clip())

        checkNotNull(knopf(detail.chips, app.getString(R.string.btn_hist_original))).performClick()
        assertEquals(ROH, detail.visibleText)
        checkNotNull(knopf(detail.chips, "Brief")).performClick()
        assertEquals(ERGEBNIS, detail.visibleText)
        assertEquals(vorher, stand())
    }

    private companion object {
        const val AT = 1_765_000_000_000L
        val ID = "%013d-%08x".format(AT, 2)
        const val ROH = "also ähm liebe oma danke fuer das paket"
        const val ERGEBNIS = "Liebe Oma, danke für das Paket!"
    }
}
