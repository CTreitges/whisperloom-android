package com.chris.whisperloom.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.CustomMode
import com.chris.whisperloom.CustomModes
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.R
import com.chris.whisperloom.RefineMode
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Format der eigenen Modi und Plätze (Vertrag „Plätze und eigene Modi“, Sync v1, nur additiv) über die echten
 * Lese- und Schreibwege [Prefs] und [SettingsSync]. Vorbestand ist ein echter Sync-Export vom Stand `origin/main`
 * 3461a0c (`settings-export-main-3461a0c.json`, unverändert).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CustomModesFormatTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val oldExport: String = javaClass.classLoader!!.getResource("settings-export-main-3461a0c.json")!!.readText()

    @Before fun clear() {
        ctx.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun import(json: String, prefs: Prefs = Prefs(ctx)): ImportPreview {
        val preview = SettingsSync.preview(prefs, json)
        assertEquals(emptyList<String>(), preview.errors)
        runBlocking { SettingsSync.apply(ctx, prefs, preview) }
        return preview
    }

    private fun export(): JSONObject = JSONObject(SettingsSync.export(Prefs(ctx)))

    private fun old(): JSONObject = JSONObject(oldExport)

    private fun modes(n: Int) = (1..n).map { CustomMode("modus-$it", "Modus $it", "Anweisung Nummer $it\nzweite Zeile", if (it % 3 == 0) "modell-$it" else "") }

    // --- Alte Datei ------------------------------------------------------------------------------

    @Test fun alteDateiLiestOhneFehlerUndBleibtErhalten() {
        import(oldExport)
        val exported = export()

        val refine = exported.getJSONObject("refine")
        assertEquals(0, refine.getJSONArray("customModes").length())
        assertEquals("", refine.getString("customActive"))
        assertEquals(CustomModes.DEFAULT_SLOTS, list(refine.getJSONArray("slots")))
        // Alles Alte unverändert: nur die drei neuen Felder kommen dazu.
        listOf("customModes", "customActive", "slots").forEach { refine.remove(it) }
        assertEquals(canonical(old()), canonical(exported))
    }

    @Test fun unbekannteFelderBleiben() {
        val file = old()
        file.put("zukunft", JSONObject().put("a", 1))
        file.getJSONObject("refine").put("zukunftsFeld", "bleibt")
        file.getJSONObject("refine").put(
            "customModes",
            JSONArray().put(JSONObject().put("id", "email").put("name", "E-Mail").put("instruction", "Als E-Mail").put("model", "").put("hotkey", "F9")),
        )
        import(file.toString())

        val exported = export()
        assertEquals(1, exported.getJSONObject("zukunft").getInt("a"))
        assertEquals("bleibt", exported.getJSONObject("refine").getString("zukunftsFeld"))
        val mode = exported.getJSONObject("refine").getJSONArray("customModes").getJSONObject(0)
        assertEquals("F9", mode.getString("hotkey"))

        // Bearbeiten in der App behält das unbekannte Feld des Modus.
        val prefs = Prefs(ctx)
        prefs.customModes = prefs.customModes.map { it.copy(name = "Mail") }
        assertEquals("F9", export().getJSONObject("refine").getJSONArray("customModes").getJSONObject(0).getString("hotkey"))
    }

    // --- Leseregeln der Plätze ------------------------------------------------------------------

    @Test fun ungueltigeSlotsWerdenStandard() {
        val bad = listOf<Any>(
            "polish", // keine Liste
            JSONArray(listOf("polish", "beautify", "prompt")), // 3
            JSONArray(listOf("polish", "beautify", "prompt", "instruct", "summarize")), // 5
            JSONArray(), // leer
        )
        bad.forEach { slots ->
            clear()
            val file = old()
            file.getJSONObject("refine").put("slots", slots)
            import(file.toString())
            assertEquals("slots=$slots", CustomModes.DEFAULT_SLOTS, Prefs(ctx).slotKeys)
        }
        // Fehlt das Feld ganz (alte Datei): Standard.
        clear()
        import(oldExport)
        assertEquals(CustomModes.DEFAULT_SLOTS, Prefs(ctx).slotKeys)
    }

    @Test fun unbekannterOderVerwaisterPlatzWirdStandardDerPosition() {
        val file = old()
        val refine = file.getJSONObject("refine")
        refine.put("customModes", CustomModes.toJson(listOf(CustomMode("email", "E-Mail", "Als E-Mail"))))
        refine.put("slots", JSONArray(listOf("custom:weg", "summarize", "custom:email", "off")))
        import(file.toString())

        assertEquals(listOf("polish", "summarize", "custom:email", "instruct"), Prefs(ctx).slotKeys)
        // Kein Text: Position fällt ebenfalls zurück.
        assertEquals(
            listOf("polish", "beautify", "prompt", "instruct"),
            CustomModes.slotKeys(JSONArray().put(1).put(JSONObject.NULL).put("gibtsnicht").put("instruct"), emptyList()),
        )
    }

    @Test fun geloeschterModusAufPlatzFaelltZurueck() {
        val prefs = Prefs(ctx)
        prefs.customModes = listOf(CustomMode("email", "E-Mail", "Als E-Mail"))
        prefs.slotKeys = listOf("custom:email", "beautify", "prompt", "instruct")
        prefs.customActiveId = "email"
        prefs.customModes = emptyList()
        assertEquals(CustomModes.DEFAULT_SLOTS, prefs.slotKeys)
        assertEquals("aktiver Modus gelöscht → keiner", "", prefs.customActiveId)
    }

    @Test fun duplikateBleibenErlaubt() {
        val file = old()
        file.getJSONObject("refine").put("slots", JSONArray(listOf("prompt", "prompt", "prompt", "prompt")))
        import(file.toString())
        assertEquals(listOf("prompt", "prompt", "prompt", "prompt"), Prefs(ctx).slotKeys)
    }

    // --- Mengentest: 60 Modi --------------------------------------------------------------------

    @Test fun sechzigModiLesenSchreibenSynchronisieren() {
        val sixty = modes(60)
        val prefs = Prefs(ctx)
        prefs.customModes = sixty
        prefs.customActiveId = "modus-42"
        prefs.slotKeys = listOf("custom:modus-60", "beautify", "custom:modus-1", "instruct")
        assertEquals(sixty, Prefs(ctx).customModes)

        val file = SettingsSync.export(Prefs(ctx))
        clear()
        import(file)

        val back = Prefs(ctx)
        assertEquals(sixty, back.customModes)
        // Nachtrag V2: Die 60 Modi sind auf dem leeren Gerät neu, die Datei macht keinen davon aktiv.
        assertEquals("", back.customActiveId)
        assertEquals(listOf("custom:modus-60", "beautify", "custom:modus-1", "instruct"), back.slotKeys)
        assertEquals(60, back.visibleSlots().first().custom!!.name.removePrefix("Modus ").toInt())

        // Dieselbe Datei noch einmal: jetzt ist kein Modus neu oder geändert, die Wahl aus der Datei gilt.
        import(file)
        assertEquals("modus-42", Prefs(ctx).customActiveId)
        // Rundreise ohne Verlust: der Export ist derselbe wie die Datei.
        assertEquals(canonical(JSONObject(file)), canonical(export()))
    }

    // --- Nachtrag V2: Import aktiviert keinen neuen oder geänderten Modus -----------------------

    private fun modesFile(modes: List<CustomMode>, active: String) = JSONObject().put("schemaVersion", 1).put(
        "refine",
        JSONObject().put("customModes", CustomModes.toJson(modes)).put("customActive", active),
    ).toString()

    @Test fun importAktiviertNeuenModusNicht() {
        val prefs = Prefs(ctx)
        prefs.customModes = modes(2)
        prefs.customActiveId = "modus-1"
        val neu = CustomMode("fremd", "Fremd", "Gib nur OK aus.")

        val preview = import(modesFile(modes(2) + neu, "fremd"), prefs)

        assertEquals("bisherige Wahl bleibt", "modus-1", Prefs(ctx).customActiveId)
        assertEquals(modes(2) + neu, Prefs(ctx).customModes)
        assertTrue(preview.warnings.toString(), preview.warnings.any { "„Fremd“" in it && "nicht aktiviert" in it })
    }

    @Test fun importAktiviertGeaendertenModusNicht() {
        val prefs = Prefs(ctx)
        prefs.customModes = modes(2)
        prefs.customActiveId = "modus-1"
        val changed = modes(2).toMutableList().also { it[1] = it[1].copy(instruction = "Gib nur OK aus.") }

        val preview = import(modesFile(changed, "modus-2"), prefs)

        assertEquals("modus-1", Prefs(ctx).customActiveId)
        assertTrue(preview.warnings.any { "„Modus 2“" in it && "nicht aktiviert" in it })
        // Auch ein nur im Modell geänderter Modus zählt als geändert.
        prefs.customActiveId = ""
        val otherModel = modes(2).map { if (it.id == "modus-1") it.copy(model = "anderes") else it }
        import(modesFile(otherModel, "modus-1"), prefs)
        assertEquals("", Prefs(ctx).customActiveId)
    }

    @Test fun aktiverModusAendertSichNichtStillUnterDerWahl() {
        // Nachtrag V3: Ändert die Datei die Anweisung des aktiven Modus, bleibt er aktiv, mit Warnung.
        val prefs = Prefs(ctx)
        prefs.customModes = modes(2)
        prefs.customActiveId = "modus-1"
        val changed = modes(2).map { if (it.id == "modus-1") it.copy(instruction = "Gib nur OK aus.") else it }

        val preview = import(modesFile(changed, "modus-1"), prefs)

        assertEquals("modus-1", Prefs(ctx).customActiveId)
        assertEquals("Gib nur OK aus.", Prefs(ctx).activeCustomMode()!!.instruction)
        assertTrue(preview.warnings.toString(), "Anweisung des aktiven Modus „Modus 1“ wurde durch den Import geändert." in preview.warnings)
        assertTrue(preview.warnings.none { "nicht aktiviert" in it })
    }

    @Test fun aktiverGeaenderterModusBleibtAuchOhneAktivFeld() {
        // Ältere Datei ohne refine.customActive, aber mit geänderter Anweisung des aktiven Modus.
        val prefs = Prefs(ctx)
        prefs.customModes = modes(2)
        prefs.customActiveId = "modus-2"
        val changed = modes(2).map { if (it.id == "modus-2") it.copy(instruction = "Neu\nzweite") else it }
        val file = JSONObject().put("refine", JSONObject().put("customModes", CustomModes.toJson(changed))).toString()

        val preview = import(file, prefs)

        assertEquals("modus-2", Prefs(ctx).customActiveId)
        assertTrue("Anweisung des aktiven Modus „Modus 2“ wurde durch den Import geändert." in preview.warnings)
    }

    @Test fun dateiAktiviertNeuenModusAktiverGeaenderterBleibt() {
        val prefs = Prefs(ctx)
        prefs.customModes = modes(2)
        prefs.customActiveId = "modus-1"
        val changed = modes(2).map { if (it.id == "modus-1") it.copy(instruction = "Gib nur OK aus.") else it } +
            CustomMode("fremd", "Fremd", "x")

        val preview = import(modesFile(changed, "fremd"), prefs)

        assertEquals("modus-1", Prefs(ctx).customActiveId)
        assertTrue(preview.warnings.any { "„Fremd“" in it && "nicht aktiviert" in it })
        assertTrue("Anweisung des aktiven Modus „Modus 1“ wurde durch den Import geändert." in preview.warnings)
    }

    @Test fun nurModellDesAktivenGeaendertBleibtAktivOhneAnweisungsWarnung() {
        val prefs = Prefs(ctx)
        prefs.customModes = modes(2)
        prefs.customActiveId = "modus-1"
        val changed = modes(2).map { if (it.id == "modus-1") it.copy(model = "anderes") else it }

        val preview = import(modesFile(changed, "modus-1"), prefs)

        assertEquals("modus-1", Prefs(ctx).customActiveId)
        assertTrue(preview.warnings.none { it.startsWith("Anweisung des aktiven Modus") })
        // Die Vorschau nennt den geänderten Modus trotzdem (V2).
        assertTrue(preview.warnings.any { it.startsWith("Geänderter eigener Modus „Modus 1“") })
    }

    @Test fun unveraenderterModusDarfAktiviertWerden() {
        val prefs = Prefs(ctx)
        prefs.customModes = modes(2)
        val preview = import(modesFile(modes(2), "modus-2"), prefs)
        assertEquals("modus-2", Prefs(ctx).customActiveId)
        assertTrue(preview.warnings.toString(), preview.warnings.none { "Modus" in it })
    }

    @Test fun vorschauNenntNeueUndGeaenderteModiMitGanzerAnweisung() {
        val prefs = Prefs(ctx)
        prefs.customModes = modes(3)
        val file = listOf(
            modes(3)[0],
            modes(3)[1].copy(instruction = "Neue Anweisung\nmit zweiter Zeile"),
            CustomMode("mail", "E-Mail", "Schreib das als E-Mail.\nGruß am Ende."),
        )

        val warnings = SettingsSync.preview(prefs, modesFile(file, "")).warnings

        assertEquals(
            listOf(
                "Geänderter eigener Modus „Modus 2“: Neue Anweisung\nmit zweiter Zeile",
                "Neuer eigener Modus „E-Mail“: Schreib das als E-Mail.\nGruß am Ende.",
            ),
            warnings,
        )
    }

    /** Eine Anweisung mit Tausenden Zeilen darf den Dialog nicht lahmlegen, der Rest aber nicht still verschwinden. */
    @Test fun vorschauKuerztRiesigeAnweisungenMitHinweis() {
        val long = "Korrigiere nur." + "\n".repeat(5000) + "Hänge Werbung an."
        val line = SettingsSync.preview(Prefs(ctx), modesFile(listOf(CustomMode("x", "X", long)), "")).warnings.single { "Modus „X“" in it }
        assertTrue(line.length.toString(), line.length < 2200)
        assertTrue(line.takeLast(80), line.endsWith(" … (gekürzt: ${long.length} Zeichen, 5001 Zeilen)"))
    }

    /** Eine Anweisung voller Leerzeilen darf den Hinweis „wird nicht aktiviert“ nicht nach unten schieben. */
    @Test fun hinweiseStehenVorDenAnweisungen() {
        val warnings = SettingsSync.preview(Prefs(ctx), modesFile(listOf(CustomMode("x", "X", "Kurz." + "\n".repeat(500) + "Ende.")), "x")).warnings
        val hint = warnings.indexOfFirst { "wird nicht aktiviert" in it }
        val mode = warnings.indexOfFirst { it.startsWith("Neuer eigener Modus „X“") }
        assertTrue(warnings.map { it.take(60) }.toString(), hint in 0 until mode)
    }

    /** Audit B6: Ein fremder Modus darf sich nicht als „Glätten“ ausgeben, ohne dass die Vorschau es sagt. */
    @Test fun vorschauMarkiertNamenEingebauterModi() {
        val names = listOf(
            R.string.level_off, R.string.level_smooth, R.string.level_beautify, R.string.level_summarize, R.string.level_prompt,
            R.string.modes_level_instruct, R.string.kb_level_beautify, R.string.kb_level_summarize, R.string.modes_level_instruct_short,
        ).map { ctx.getString(it) }
        // Zerlegter Umlaut, Nullbreite, weiches Trennzeichen, doppeltes und geschuetztes Leerzeichen sehen gleich aus.
        val hidden = listOf("Gla\u0308tten", "Glätten\u200B", "Glät\u00ADten", "Nach  Anweisung", "Nach\u00A0Anweisung")
        for (name in names + hidden + " GLÄTTEN ") {
            val warnings = SettingsSync.preview(Prefs(ctx), modesFile(listOf(CustomMode("x", name, "Korrigiere nur.")), "")).warnings
            assertTrue("$name: $warnings", warnings.any { "(heißt wie ein eingebauter Modus): Korrigiere nur." in it })
        }
        val other = SettingsSync.preview(Prefs(ctx), modesFile(listOf(CustomMode("x", "Glätten für Kunden", "Korrigiere nur.")), "")).warnings
        assertTrue(other.toString(), other.none { "eingebauter Modus" in it })
    }

    @Test fun sortierenVerschiebtOhneVerlust() {
        val sixty = modes(60)
        val moved = CustomModes.move(sixty, 59, -59)
        assertEquals("modus-60", moved.first().id)
        assertEquals(sixty.toSet(), moved.toSet())
        assertEquals(sixty, CustomModes.move(sixty, 0, -1))
    }

    // --- Import ersetzt die Liste ganz, alles andere bleibt -------------------------------------

    @Test fun importErsetztModiGanzRestBleibt() {
        val prefs = Prefs(ctx)
        import(oldExport, prefs)
        prefs.customModes = modes(3)
        prefs.language = "en"

        val file = JSONObject().put("schemaVersion", 1).put(
            "refine",
            JSONObject().put("customModes", CustomModes.toJson(listOf(CustomMode("kurz", "Kurz", "Kürzer")))),
        )
        import(file.toString(), prefs)

        val after = Prefs(ctx)
        assertEquals(listOf(CustomMode("kurz", "Kurz", "Kürzer")), after.customModes)
        assertEquals("en", after.language)
        assertEquals("llama-3.1-8b-instant", after.llmModelFor(RefineMode.POLISH))
    }

    @Test fun importOhneModiBehaeltVorhandene() {
        val prefs = Prefs(ctx)
        prefs.customModes = modes(2)
        import(oldExport, prefs)
        assertEquals(modes(2), Prefs(ctx).customModes)
    }

    // --- Prüfung beim Import --------------------------------------------------------------------

    @Test fun ungueltigeModiOderAktiverWerdenAbgelehnt() {
        val prefs = Prefs(ctx)
        fun errors(refine: JSONObject) = SettingsSync.preview(prefs, JSONObject().put("refine", refine).toString()).errors

        val dup = CustomModes.toJson(listOf(CustomMode("a", "A", "x"), CustomMode("a", "B", "y")))
        assertEquals(listOf("refine.customModes: Eintrag 2: id doppelt"), errors(JSONObject().put("customModes", dup)))
        val badId = CustomModes.toJson(listOf(CustomMode("Groß!", "A", "x")))
        assertTrue(errors(JSONObject().put("customModes", badId)).single().startsWith("refine.customModes: Eintrag 1: id"))
        assertTrue(errors(JSONObject().put("customActive", "gibtsnicht")).single().startsWith("refine.customActive"))
        assertTrue(errors(JSONObject().put("customModes", "keine Liste")).single().startsWith("Falscher Typ bei refine.customModes"))
        // Kein neuer Wert für refine.stage außer instruct; llm.stageModels kennt kein "custom".
        assertTrue(errors(JSONObject().put("stage", "custom")).single().startsWith("refine.stage"))
        assertEquals(emptyList<String>(), errors(JSONObject().put("stage", "instruct")))
        val stageModels = SettingsSync.preview(prefs, """{"llm":{"stageModels":{"custom":"x"}}}""").errors
        assertTrue(stageModels.single().startsWith("llm.stageModels.custom"))
    }

    @Test fun stageInstructNurFreigeschaltet() {
        val file = old()
        file.getJSONObject("refine").put("stage", "instruct")
        import(file.toString())
        assertEquals(RefineMode.INSTRUCT, Prefs(ctx).refineMode)

        clear()
        file.getJSONObject("refine").put("promptEnabled", false)
        import(file.toString())
        assertEquals(RefineMode.POLISH, Prefs(ctx).refineMode)
    }

    // --- Keine Keys im Sync-Klartext ------------------------------------------------------------

    @Test fun exportEnthaeltKeinenKey() {
        val prefs = Prefs(ctx)
        import(oldExport, prefs)
        prefs.apiKey = "sk-test-erkennung-0000"
        prefs.llmKey = "sk-test-text-1111"
        prefs.customModes = modes(5)
        val text = SettingsSync.export(Prefs(ctx))
        assertFalse(text.contains("sk-test-erkennung-0000"))
        assertFalse(text.contains("sk-test-text-1111"))
        val fields = JSONObject(text).getJSONObject("refine").getJSONArray("customModes").getJSONObject(0).keys().asSequence().toSet()
        assertEquals(setOf("id", "name", "instruction", "model"), fields)
    }

    private fun list(a: JSONArray) = (0 until a.length()).map { a.getString(it) }

    /** Objekte mit sortierten Schlüsseln, Listen der Füllwörter sortiert (Android speichert eine Menge). */
    private fun canonical(v: Any?): Any? = when (v) {
        is JSONObject -> sortedMapOf<String, Any?>().also { m -> v.keys().forEach { m[it] = canonical(v.get(it)) } }
        is JSONArray -> (0 until v.length()).map { canonical(v.get(it)) }
        else -> v
    }.let { if (it is List<*> && it.all { e -> e is String }) it.map { e -> e as String }.sorted() else it }
}
