package com.chris.whisperloom.ui.settings

import android.content.Context
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.chris.whisperloom.CustomMode
import com.chris.whisperloom.CustomModes
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.history.CustomVersion
import com.chris.whisperloom.history.History
import com.chris.whisperloom.history.HistoryVersion
import com.chris.whisperloom.sync.SettingsSync
import com.chris.whisperloom.ui.history.HistoryUi
import com.chris.whisperloom.ui.nav.NavState
import com.chris.whisperloom.ui.nav.Screen
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * FOLGE-SLOTS-DELETED: Ein gelöschter eigener Modus blieb als `custom:<id>` in `refine_slots` stehen, und
 * [CustomModes.newId] vergab die frei gewordene ID wieder. Ein neuer Modus gleichen Namens saß dann still auf dem
 * alten Platz, und alte Verlauf-Fassungen des gelöschten Modus passten auf ihn (Haken „vorhanden“, Neu-Verarbeiten
 * ersetzt sie). Geprüft über die echten Wege: Löschen auf der Seite „Modi“ (Compose), Import über [SettingsSync],
 * Verlauf über [History.record]; gelesen wird roh aus den Prefs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2400dp-xxhdpi")
class DeletedModeSlotTest {

    @get:Rule
    val compose = createComposeRule()

    private val ui = HistoryUi(compose)
    private val brief = CustomMode("brief", "Brief", "Schreib einen Brief")
    private val mail = CustomMode("mail", "Mail", "Schreib eine Mail")
    private lateinit var prefs: Prefs

    @Before fun setUp() {
        ui.setUp()
        prefs = ui.prefs
        prefs.promptLevelEnabled = true
        // Vorbestand: zwei eigene Modi auf Platz 2 und 4, Mail aktiv.
        prefs.customModes = listOf(brief, mail)
        prefs.slotKeys = listOf("polish", "custom:brief", "prompt", "custom:mail")
        prefs.customActiveId = "mail"
    }

    @After fun tearDown() = ui.tearDown()

    private fun rawSlots(): String =
        ui.ctx.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).getString(Prefs.KEY_SLOTS, "").orEmpty()

    private fun deleteOnScreen(mode: CustomMode) {
        compose.setContent { ui.Themed(ui.env()) { ModesScreen(NavState(listOf(Screen.Home, Screen.Modes))) } }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("${mode.name} löschen").performClick()
        compose.onNodeWithText("Löschen").performClick()
        compose.waitForIdle()
    }

    /** Wie die Seite „Modi“ beim Speichern eines neuen Modus (ModesScreen, `onSave` mit leerer ID). */
    private fun addLikeScreen(name: String): CustomMode {
        val modes = prefs.customModes
        val added = CustomMode(CustomModes.newId(name, modes.map { it.id }), name, "Neue Anweisung")
        prefs.customModes = modes + added
        return added
    }

    @Test fun loeschenAufDerSeiteMachtDenPlatzFrei() {
        deleteOnScreen(brief)

        assertEquals(listOf(mail), prefs.customModes)
        assertFalse("roh gespeichert: ${rawSlots()}", rawSlots().contains("custom:brief"))
        assertEquals(listOf("polish", "beautify", "prompt", "custom:mail"), prefs.slotKeys)
        // Platz und Wahl des anderen Modus bleiben.
        assertEquals("mail", prefs.customActiveId)
    }

    @Test fun neuerModusGleichenNamensBekommtNieBenutzteIdUndKeinenAltenPlatz() {
        deleteOnScreen(brief)

        val neu = addLikeScreen("Brief")

        assertNotEquals("ID des gelöschten Modus wiederverwendet", "brief", neu.id)
        assertTrue(CustomModes.isValidId(neu.id))
        assertFalse(rawSlots().contains("custom:${neu.id}"))
        assertTrue(prefs.visibleSlots().none { it.custom?.id == neu.id })
        assertEquals(listOf("polish", "beautify", "prompt", "custom:mail"), prefs.slotKeys)
    }

    @Test fun alteVerlaufFassungPasstNichtAufDenNeuenModus() {
        // Vorbestand: ein Diktat mit einer Fassung aus „Brief“, gespeichert im echten Verlaufsformat.
        val recorded = ui.record()
        val version = CustomVersion("brief", "Brief", HistoryVersion("Sehr geehrte Damen und Herren", recorded.createdAt))
        assertTrue(History.restore(ui.ctx, recorded.copy(custom = listOf(version))))
        val entry = History.list(ui.ctx).first { it.id == recorded.id }
        assertNotNull(entry.customVersion("brief"))

        deleteOnScreen(brief)
        val neu = addLikeScreen("Brief")

        val reread = History.list(ui.ctx).first { it.id == entry.id }
        assertNull("alte Fassung des gelöschten Modus passt auf den neuen", reread.customVersion(neu.id))
        // Daten-Erhalt: die alte Fassung bleibt im Verlauf.
        assertEquals("Sehr geehrte Damen und Herren", reread.customVersion("brief")!!.version.text)
    }

    @Test fun importDerEinenModusEntferntMachtDenPlatzFrei() {
        val file = JSONObject(SettingsSync.export(prefs))
        file.getJSONObject("refine").put("customModes", CustomModes.toJson(listOf(mail)))
        val preview = SettingsSync.preview(prefs, file.toString())
        assertEquals(emptyList<String>(), preview.errors)
        runBlocking { SettingsSync.apply(ui.ctx, prefs, preview) }

        assertEquals(listOf(mail), prefs.customModes)
        assertFalse("roh gespeichert: ${rawSlots()}", rawSlots().contains("custom:brief"))
        assertEquals(listOf("polish", "beautify", "prompt", "custom:mail"), prefs.slotKeys)
        assertEquals("mail", prefs.customActiveId)

        // Auch danach sitzt ein neuer „Brief“ nicht auf dem alten Platz.
        val neu = addLikeScreen("Brief")
        assertNotEquals("brief", neu.id)
        assertTrue(prefs.visibleSlots().none { it.custom?.id == neu.id })
    }

    @Test fun speichernOhneEntfernenLaesstPlaetzeUnberuehrt() {
        // Umbenennen und Sortieren entfernen nichts: Plätze und rohe Liste bleiben gleich.
        val before = rawSlots()
        prefs.customModes = listOf(mail, brief.copy(name = "Brief förmlich"))
        assertEquals(before, rawSlots())
        assertEquals(listOf("polish", "custom:brief", "prompt", "custom:mail"), prefs.slotKeys)
    }

    @Test fun nieGespeichertePlaetzeBleibenUngespeichert() {
        prefs.resetSlots()
        prefs.customModes = listOf(mail)
        assertEquals("", rawSlots())
        assertEquals(CustomModes.DEFAULT_SLOTS, prefs.slotKeys)
    }
}
