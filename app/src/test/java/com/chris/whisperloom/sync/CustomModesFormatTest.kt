package com.chris.whisperloom.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.CustomMode
import com.chris.whisperloom.CustomModes
import com.chris.whisperloom.Prefs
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
        assertEquals("modus-42", back.customActiveId)
        assertEquals(listOf("custom:modus-60", "beautify", "custom:modus-1", "instruct"), back.slotKeys)
        assertEquals(60, back.visibleSlots().first().custom!!.name.removePrefix("Modus ").toInt())
        // Rundreise ohne Verlust: der zweite Export ist derselbe.
        assertEquals(canonical(JSONObject(file)), canonical(export()))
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
