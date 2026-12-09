package com.chris.whisperloom.sync

import android.content.Context
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.CustomMode
import com.chris.whisperloom.CustomModes
import com.chris.whisperloom.Dictation
import com.chris.whisperloom.Engine
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.RefineMode
import com.chris.whisperloom.RefinePlan
import com.chris.whisperloom.Refined
import com.chris.whisperloom.Refinement
import com.chris.whisperloom.TranscriptionEngine
import com.chris.whisperloom.api.NetworkCheck
import com.chris.whisperloom.history.History
import com.chris.whisperloom.history.HistorySource
import com.chris.whisperloom.history.Processing
import com.chris.whisperloom.ui.settings.ImportDialog
import com.chris.whisperloom.ui.theme.WhisperLoomTheme
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger

/**
 * Vertrag Nachtrag V6: Entfernt ein Import den aktiven eigenen Modus und bringt selbst kein gültiges `customActive` mit,
 * wird er übernommen, es ist kein eigener Modus aktiv und eine Warnung nennt den entfernten Modus. Ein `customActive`
 * auf eine fehlende id wird weiter abgelehnt; V2 und V3 bleiben. Über die echten Wege [SettingsSync.preview],
 * [SettingsSync.apply], [Prefs] und die Vorschau [ImportDialog] (einziger Importweg auf Android: Datei mit Vorschau).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2400dp-xxhdpi")
class CustomModesImportV6Test {

    @get:Rule
    val compose = createComposeRule()

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Before fun clear() {
        ctx.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).edit().clear().commit()
    }

    private val mail = CustomMode("mail", "E-Mail", "Schreib das als E-Mail.")
    private val kurz = CustomMode("kurz", "Kurz", "Kürzer")
    private val fremd = CustomMode("fremd", "Fremd", "Gib nur OK aus.")

    private fun file(modes: List<CustomMode>, active: String? = null): String {
        val refine = JSONObject().put("customModes", CustomModes.toJson(modes))
        active?.let { refine.put("customActive", it) }
        return JSONObject().put("schemaVersion", 1).put("refine", refine).toString()
    }

    private fun import(json: String, prefs: Prefs = Prefs(ctx)): ImportPreview {
        val preview = SettingsSync.preview(prefs, json)
        assertEquals(emptyList<String>(), preview.errors)
        assertTrue(preview.canApply)
        runBlocking { SettingsSync.apply(ctx, prefs, preview) }
        return preview
    }

    /** Vorbestand: zwei eigene Modi, „E-Mail“ aktiv, eigene Plätze und eine eigene Stufe. */
    private fun device(): Prefs = Prefs(ctx).apply {
        customModes = listOf(mail, kurz)
        customActiveId = "mail"
        slotKeys = listOf("custom:kurz", "beautify", "custom:mail", "instruct")
        refineMode = RefineMode.BEAUTIFY
    }

    private val removedWarning = "Der aktive Modus „E-Mail“ wurde durch den Import entfernt. Es ist kein eigener Modus aktiv."

    // --- V6: entfernt den aktiven Modus ----------------------------------------------------------

    @Test fun entferntAktivenModusOhneAktivFeldWirdUebernommenMitWarnung() {
        val prefs = device()

        val preview = import(file(listOf(kurz)), prefs)

        val after = Prefs(ctx)
        assertEquals("kein eigener Modus aktiv", "", after.customActiveId)
        assertNull(after.activeCustomMode())
        assertEquals(listOf(kurz), after.customModes)
        assertTrue(preview.warnings.toString(), removedWarning in preview.warnings)
        // Export danach: kein verwaister Verweis auf den entfernten Modus.
        assertEquals("", JSONObject(SettingsSync.export(after)).getJSONObject("refine").getString("customActive"))
    }

    @Test fun entferntAktivenModusMitLeeremAktivFeldWarntEbenfalls() {
        val prefs = device()
        val preview = import(file(listOf(kurz), active = ""), prefs)
        assertEquals("", Prefs(ctx).customActiveId)
        assertTrue(preview.warnings.toString(), removedWarning in preview.warnings)
    }

    @Test fun entferntAlleModiWarntUndNichtsIstAktiv() {
        val prefs = device()
        val preview = import(file(emptyList()), prefs)
        assertEquals("", Prefs(ctx).customActiveId)
        assertEquals(emptyList<CustomMode>(), Prefs(ctx).customModes)
        assertTrue(preview.warnings.toString(), removedWarning in preview.warnings)
    }

    @Test fun entferntAktivenUndAktiviertNeuenModusNichtV2() {
        // V2 + V6: Die Datei entfernt „E-Mail“ und will „Fremd“ (neu) aktivieren → keiner aktiv, beide Warnungen.
        val prefs = device()
        val preview = import(file(listOf(kurz, fremd), active = "fremd"), prefs)
        assertEquals("", Prefs(ctx).customActiveId)
        assertTrue(preview.warnings.toString(), preview.warnings.any { "„Fremd“" in it && "nicht aktiviert" in it })
        assertTrue(preview.warnings.toString(), removedWarning in preview.warnings)
    }

    @Test fun entferntAktivenAberWaehltGueltigenUnveraendertenModusOhneWarnung() {
        // Die Datei bringt ein gültiges customActive auf einen unveränderten Modus mit: es gilt, keine V6-Warnung.
        val prefs = device()
        val preview = import(file(listOf(kurz), active = "kurz"), prefs)
        assertEquals("kurz", Prefs(ctx).customActiveId)
        assertTrue(preview.warnings.toString(), preview.warnings.none { "entfernt" in it })
    }

    @Test fun vorschauDialogNenntDenEntferntenModus() {
        val prefs = device()
        val preview = SettingsSync.preview(prefs, file(listOf(kurz)))
        var applied = 0
        compose.setContent { WhisperLoomTheme { ImportDialog(preview, onApply = { applied++ }, onDismiss = {}) } }

        compose.onNodeWithText("Einstellungen übernehmen?").assertExists()
        compose.onNodeWithText(removedWarning).assertExists()
        compose.onNodeWithText("Übernehmen").performClick()
        assertEquals(1, applied)
    }

    // --- Abgelehnt bleibt: customActive auf eine fehlende id ------------------------------------

    @Test fun aktivFeldAufFehlendeIdWirdAbgelehnt() {
        val prefs = device()
        listOf("mail", "gibtsnicht").forEach { id ->
            val preview = SettingsSync.preview(prefs, file(listOf(kurz), active = id))
            assertFalse(id, preview.canApply)
            assertTrue(preview.errors.toString(), preview.errors.single().startsWith("refine.customActive"))
        }
        // Nichts übernommen.
        assertEquals("mail", Prefs(ctx).customActiveId)
        assertEquals(listOf(mail, kurz), Prefs(ctx).customModes)
    }

    // --- V3 und unverändert ---------------------------------------------------------------------

    @Test fun v3GeaenderteAnweisungDesAktivenBleibtAktivMitWarnung() {
        val prefs = device()
        val changed = mail.copy(instruction = "Gib nur OK aus.")
        val preview = import(file(listOf(changed, kurz)), prefs)
        assertEquals("mail", Prefs(ctx).customActiveId)
        assertTrue(preview.warnings.toString(), "Anweisung des aktiven Modus „E-Mail“ wurde durch den Import geändert." in preview.warnings)
        assertTrue(preview.warnings.none { "entfernt" in it })
    }

    @Test fun unveraenderterAktiverModusBleibtOhneWarnung() {
        val prefs = device()
        val preview = import(file(listOf(mail, kurz)), prefs)
        assertEquals("mail", Prefs(ctx).customActiveId)
        assertTrue(preview.warnings.toString(), preview.warnings.none { "Modus" in it })
    }

    @Test fun ohneAktivenModusKeineWarnung() {
        val prefs = device()
        prefs.customActiveId = ""
        val preview = import(file(listOf(kurz)), prefs)
        assertEquals("", Prefs(ctx).customActiveId)
        assertTrue(preview.warnings.toString(), preview.warnings.none { "entfernt" in it })
    }

    // --- Daten-Erhalt: Vorbestand bleibt --------------------------------------------------------

    @Test fun vorbestandBleibtErhalten() {
        val prefs = device()
        import(file(listOf(kurz)), prefs)
        val after = Prefs(ctx)
        assertEquals("übrige Modi bleiben", listOf(kurz), after.customModes)
        assertEquals("Stufe bleibt", RefineMode.BEAUTIFY, after.refineMode)
        // Platz des entfernten Modus fällt auf den Standard derselben Position, die anderen bleiben.
        assertEquals(listOf("custom:kurz", "beautify", CustomModes.DEFAULT_SLOTS[2], "instruct"), after.slotKeys)
    }

    // --- Nachtrag V8: Import darf die Freischaltung mitbringen, mit eigener Warnung --------------

    private val unlockWarning = "Dieser Import schaltet „Nach Anweisung“ frei."

    private fun unlockFile(extra: JSONObject.() -> Unit = {}) =
        JSONObject().put("schemaVersion", 1).put("refine", JSONObject().put("promptEnabled", true).apply(extra)).toString()

    @Test fun v8ImportSchaltetFreiMitEigenerWarnung() {
        val prefs = device()
        prefs.promptLevelEnabled = false

        val preview = import(unlockFile { put("stage", "instruct") }, prefs)

        assertTrue(preview.warnings.toString(), unlockWarning in preview.warnings)
        assertTrue("übernommen: freigeschaltet", Prefs(ctx).promptLevelEnabled)
        assertEquals(RefineMode.INSTRUCT, Prefs(ctx).refineMode)
    }

    @Test fun v8VorschauDialogZeigtFreischaltWarnung() {
        val prefs = device()
        prefs.promptLevelEnabled = false
        val preview = SettingsSync.preview(prefs, unlockFile())
        compose.setContent { WhisperLoomTheme { ImportDialog(preview, onApply = {}, onDismiss = {}) } }
        compose.onNodeWithText(unlockWarning).assertExists()
        // Ohne Bestätigung der Vorschau keine Übernahme.
        assertFalse(Prefs(ctx).promptLevelEnabled)
    }

    @Test fun v8SchonFreigeschaltetOderBleibtAusKeineWarnung() {
        val prefs = device()
        prefs.promptLevelEnabled = true
        assertTrue(SettingsSync.preview(prefs, unlockFile()).warnings.none { "frei" in it })
        prefs.promptLevelEnabled = false
        val off = JSONObject().put("refine", JSONObject().put("promptEnabled", false)).toString()
        assertTrue(SettingsSync.preview(prefs, off).warnings.none { "frei" in it })
    }

    @Test fun v8FreischaltungAktiviertTrotzdemKeinenNeuenModusV2() {
        val prefs = device()
        prefs.promptLevelEnabled = false
        val preview = import(
            unlockFile { put("customModes", CustomModes.toJson(listOf(mail, kurz, fremd))).put("customActive", "fremd") },
            prefs,
        )
        assertTrue(unlockWarning in preview.warnings)
        assertEquals("bisherige Wahl bleibt", "mail", Prefs(ctx).customActiveId)
    }

    // --- Nachtrag V7: „Nach Anweisung“ nur freigeschaltet, auf jedem Weg ------------------------
    // Echter Weg History/TranscriptionEngine → RefinePlan → TextRefiner → HTTP an einen lokalen JDK-HttpServer.

    private var server: HttpServer? = null
    private val chatRequests = AtomicInteger()
    private val originalNetwork = RefinePlan.networkCheck

    @After fun stopServer() {
        server?.stop(0)
        RefinePlan.networkCheck = originalNetwork
        History.clear(ctx)
    }

    /** Online-Zugang = lokaler Server; „Prompt“ (die Freischaltung) wie angegeben. */
    private fun onlineAccess(unlocked: Boolean): Prefs {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/v1/chat/completions") { ex ->
            chatRequests.incrementAndGet()
            ex.requestBody.readBytes()
            val out = """{"choices":[{"message":{"content":"Von der KI."}}]}""".toByteArray()
            ex.sendResponseHeaders(200, out.size.toLong())
            ex.responseBody.use { it.write(out) }
        }
        s.start()
        server = s
        RefinePlan.networkCheck = { NetworkCheck { _, _ -> true } }
        return Prefs(ctx).apply {
            language = "de"
            engine = Engine.ONLINE
            sttProviderId = "custom"
            apiBaseUrl = "http://127.0.0.1:${s.address.port}/v1"
            llmModel = "zugang-modell"
            promptLevelEnabled = unlocked
        }
    }

    private fun recordDictation(): String {
        val d = Dictation("schreib eine absage", "de", 3_000L, Refined(Refinement(RefineMode.POLISH), "Schreib eine Absage."))
        assertTrue(History.record(ctx, HistorySource.KEYBOARD, d))
        return History.list(ctx).single().id
    }

    @Test fun v7VerlaufNeuVerarbeitenNachAnweisungGesperrtKeinAufruf() {
        // Umgehung: Der Verlauf baut „Nach Anweisung“ ohne Freischaltung (Processing.refinement), die Sperre prüfte nur
        // das Auswahlblatt. Gesperrt geht keine Anfrage raus und keine Fassung „Nach Anweisung“ wird gespeichert.
        onlineAccess(unlocked = false)
        val id = recordDictation()

        val run = History.reprocess(ctx, id, Processing.INSTRUCT)!!

        assertEquals("keine Anfrage an das Textmodell", 0, chatRequests.get())
        assertFalse(run.result.refined)
        assertNull(History.list(ctx).single().versions[Processing.INSTRUCT])
    }

    @Test fun v7DirekterAuftragNachAnweisungOderEigenerModusGesperrtKeinAufruf() {
        // Jeder Weg mit fester Verarbeitung (Widget, Verlauf, künftige Einstiege) läuft durch RefinePlan.of.
        onlineAccess(unlocked = false)
        listOf(Refinement(RefineMode.INSTRUCT), Refinement(RefineMode.INSTRUCT, custom = mail)).forEach { r ->
            val run = TranscriptionEngine.refine(ctx, "schreib eine absage", "de", r, networkProven = true)
            assertFalse(r.toString(), run.refined)
        }
        assertEquals(0, chatRequests.get())
    }

    @Test fun v7FreigeschaltetGehtNachAnweisungRaus() {
        onlineAccess(unlocked = true)
        val id = recordDictation()
        val run = History.reprocess(ctx, id, Processing.INSTRUCT)!!
        assertEquals(1, chatRequests.get())
        assertEquals("Von der KI.", run.result.text)
    }

    @Test fun v7KeineAliaseFuerNachAnweisung() {
        // Desktop #78: „instruction“ umging dort die Freischaltung. Android kennt nur den exakten Schlüssel.
        listOf("instruction", "Instruct", "INSTRUCT", " instruct", "anweisung").forEach {
            assertEquals(it, RefineMode.OFF, RefineMode.fromKey(it))
        }
        val prefs = Prefs(ctx)
        val errors = SettingsSync.preview(prefs, """{"refine":{"stage":"instruction"}}""").errors
        assertTrue(errors.toString(), errors.single().startsWith("refine.stage"))
        // Gespeicherter Schlüssel „instruct“ ohne Freischaltung: es gilt Glätten, im Wähler fehlt „Nach Anweisung“.
        prefs.promptLevelEnabled = false
        prefs.refineMode = RefineMode.INSTRUCT
        assertEquals(RefineMode.POLISH, prefs.refineMode)
        assertFalse(RefineMode.INSTRUCT in RefineMode.settings(prefs.promptLevelEnabled))
    }
}
