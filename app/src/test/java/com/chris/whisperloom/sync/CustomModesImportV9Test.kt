package com.chris.whisperloom.sync

import android.content.Context
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.CustomMode
import com.chris.whisperloom.CustomModes
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.RefineMode
import com.chris.whisperloom.RefineWay
import com.chris.whisperloom.ui.settings.ImportDialog
import com.chris.whisperloom.ui.theme.WhisperLoomTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Vertrag Nachtrag V9 (F11, Paritaet mit dem Desktop): Bringt ein Import ausdruecklich `customActive: ""` mit und ist
 * ein eigener Modus aktiv, gilt der Import, danach ist kein eigener Modus aktiv, und die Vorschau nennt vorher den
 * beendeten Modus — egal, ob er in der Datei noch vorkommt. Ohne aktiven Modus keine Warnung; V6 bleibt.
 * Ueber die echten Wege [SettingsSync.preview], [SettingsSync.apply], [Prefs] und die Vorschau [ImportDialog].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2400dp-xxhdpi")
class CustomModesImportV9Test {

    @get:Rule
    val compose = createComposeRule()

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Before fun clear() {
        ctx.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).edit().clear().commit()
    }

    private val mail = CustomMode("mail", "E-Mail", "Schreib das als E-Mail.")
    private val kurz = CustomMode("kurz", "Kurz", "Kürzer")

    private val endWarning = "Dieser Import beendet den eigenen Modus „E-Mail“."

    private fun file(modes: List<CustomMode>?, active: String?): String {
        val refine = JSONObject()
        modes?.let { refine.put("customModes", CustomModes.toJson(it)) }
        active?.let { refine.put("customActive", it) }
        return JSONObject().put("schemaVersion", 1).put("refine", refine).toString()
    }

    /** Vorbestand: zwei eigene Modi, „E-Mail“ aktiv, Stufe Verschoenern. */
    private fun device(): Prefs = Prefs(ctx).apply {
        customModes = listOf(mail, kurz)
        customActiveId = "mail"
        refineMode = RefineMode.BEAUTIFY
    }

    private fun import(json: String, prefs: Prefs): ImportPreview {
        val preview = SettingsSync.preview(prefs, json)
        assertEquals(emptyList<String>(), preview.errors)
        runBlocking { SettingsSync.apply(ctx, prefs, preview) }
        return preview
    }

    @Test fun leeresAktivFeldBeendetModusMitWarnungDerModusBleibtInDerDatei() {
        val prefs = device()
        val preview = import(file(listOf(mail, kurz), active = ""), prefs)
        assertTrue(preview.warnings.toString(), endWarning in preview.warnings)
        val after = Prefs(ctx)
        assertEquals("kein eigener Modus aktiv", "", after.customActiveId)
        assertNull(after.activeCustomMode())
        assertNull(after.refinementFor(RefineWay.DICTATION).custom)
        // PFLICHT:daten-erhalt: Modi und Stufe bleiben.
        assertEquals(listOf(mail, kurz), after.customModes)
        assertEquals(RefineMode.BEAUTIFY, after.refineMode)
    }

    @Test fun leeresAktivFeldOhneModusListeBeendetEbenfalls() {
        val prefs = device()
        val preview = import(file(null, active = ""), prefs)
        assertTrue(preview.warnings.toString(), endWarning in preview.warnings)
        assertEquals("", Prefs(ctx).customActiveId)
        assertEquals(listOf(mail, kurz), Prefs(ctx).customModes)
    }

    @Test fun leeresAktivFeldUndModusEntferntNenntDenNamenV6Bleibt() {
        val prefs = device()
        val preview = import(file(listOf(kurz), active = ""), prefs)
        assertTrue(preview.warnings.toString(), endWarning in preview.warnings)
        assertTrue(preview.warnings.toString(), preview.warnings.any { "„E-Mail“ wurde durch den Import entfernt" in it })
        assertEquals("", Prefs(ctx).customActiveId)
    }

    @Test fun ohneAktivenModusKeineWarnung() {
        val prefs = device()
        prefs.customActiveId = ""
        val preview = import(file(listOf(mail, kurz), active = ""), prefs)
        assertTrue(preview.warnings.toString(), preview.warnings.none { "beendet" in it })
        assertEquals("", Prefs(ctx).customActiveId)
    }

    @Test fun ohneAktivFeldInDerDateiKeineWarnungUndModusBleibt() {
        val prefs = device()
        val preview = import(file(listOf(mail, kurz), active = null), prefs)
        assertTrue(preview.warnings.toString(), preview.warnings.none { "beendet" in it })
        assertEquals("mail", Prefs(ctx).customActiveId)
    }

    @Test fun vorschauDialogNenntDenBeendetenModus() {
        val prefs = device()
        val preview = SettingsSync.preview(prefs, file(listOf(mail, kurz), active = ""))
        compose.setContent { WhisperLoomTheme { ImportDialog(preview, onApply = {}, onDismiss = {}) } }
        compose.onNodeWithText(endWarning).assertExists()
        assertEquals("ohne Bestätigung bleibt der Modus", "mail", Prefs(ctx).customActiveId)
    }
}
