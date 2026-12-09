package com.chris.whisperloom

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.UUID

/**
 * Ein eigener Modus (Konzept `docs/design/custom-modes.md` §4, Vertrag „Plätze und eigene Modi“):
 * Name und Anweisung an das Textmodell, Modell je Modus (`""` = Modell der Stufe „Glätten“).
 *
 * @param extra unbekannte Felder aus einer Datei (neuere App-Version, Desktop) als JSON-Objekt-Text,
 *   `""` = keine. Sie bleiben beim Lesen und Zurückschreiben erhalten.
 */
data class CustomMode(
    val id: String,
    val name: String,
    val instruction: String,
    val model: String = "",
    val extra: String = "",
)

/** Ein sichtbarer Platz: ein eingebauter Modus oder ein eigener. Genau eins von beiden ist gesetzt. */
data class ModeSlot(val key: String, val builtin: RefineMode?, val custom: CustomMode?) {
    /** Freigeschaltet wie „Prompt“ ([ProFeature.PROMPT]); gesperrt bleibt der Platz sichtbar mit Hinweis. */
    val needsPro: Boolean get() = custom != null || builtin == RefineMode.PROMPT || builtin == RefineMode.INSTRUCT
}

/**
 * Format und Leseregeln der eigenen Modi und Plätze (Sync v1, nur additiv). Reine Logik ohne Android-Klassen
 * außer `org.json`, damit Prefs, Sync und Einstellungsseite dieselben Regeln nutzen.
 */
object CustomModes {
    const val CUSTOM_PREFIX = "custom:"

    /** Eingebaute Modi, die auf einem Platz stehen dürfen (`off` ist kein Platz). */
    val SLOT_BUILTINS = listOf(RefineMode.POLISH, RefineMode.BEAUTIFY, RefineMode.SUMMARIZE, RefineMode.PROMPT, RefineMode.INSTRUCT)

    /** Standard der 4 Plätze laut Vertrag. */
    val DEFAULT_SLOTS = listOf("polish", "beautify", "prompt", "instruct")
    const val SLOT_COUNT = 4

    private val ID = Regex("[a-z0-9-]{1,32}")
    private val KNOWN_FIELDS = setOf("id", "name", "instruction", "model")

    fun isValidId(id: String): Boolean = ID.matches(id)

    /**
     * Neue ID aus dem Namen plus Zufallsteil (a–z, 0–9, `-`, höchstens 32), eindeutig gegenüber [taken].
     * Der Zufallsteil sorgt dafür, dass ein neuer Modus nie die ID eines gelöschten bekommt: sonst säße er still auf
     * dessen Platz und dessen alte Verlauf-Fassungen passten auf ihn (FOLGE-SLOTS-DELETED).
     */
    fun newId(name: String, taken: Collection<String>, random: () -> String = { UUID.randomUUID().toString().take(8) }): String {
        val base = name.lowercase()
            .replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss")
            .replace(Regex("[^a-z0-9]+"), "-").take(23).trim('-').ifEmpty { "modus" }
        while (true) {
            val id = "$base-${random()}"
            if (id !in taken) return id
        }
    }

    /** Liste aus dem gespeicherten bzw. importierten JSON-Array; Einträge ohne Objekt-Form fallen weg. */
    fun fromJson(array: JSONArray): List<CustomMode> = (0 until array.length()).mapNotNull { i ->
        (array.opt(i) as? JSONObject)?.let(::modeOf)
    }

    fun fromJsonText(text: String): List<CustomMode> = if (text.isBlank()) emptyList() else try {
        fromJson(JSONArray(text))
    } catch (_: JSONException) {
        emptyList()
    }

    fun toJson(modes: List<CustomMode>): JSONArray = JSONArray().also { a -> modes.forEach { a.put(toJson(it)) } }

    fun toJson(mode: CustomMode): JSONObject {
        val o = JSONObject()
            .put("id", mode.id)
            .put("name", mode.name)
            .put("instruction", mode.instruction)
            .put("model", mode.model)
        if (mode.extra.isNotEmpty()) {
            val extra = try {
                JSONObject(mode.extra)
            } catch (_: JSONException) {
                JSONObject()
            }
            extra.keys().forEach { if (it !in KNOWN_FIELDS) o.put(it, extra.get(it)) }
        }
        return o
    }

    private fun modeOf(o: JSONObject): CustomMode {
        val extra = JSONObject()
        o.keys().forEach { if (it !in KNOWN_FIELDS) extra.put(it, o.get(it)) }
        return CustomMode(
            id = o.opt("id") as? String ?: "",
            name = o.opt("name") as? String ?: "",
            instruction = o.opt("instruction") as? String ?: "",
            model = o.opt("model") as? String ?: "",
            extra = if (extra.length() == 0) "" else extra.toString(),
        )
    }

    /**
     * Fehler einer importierten Liste (Pfad + Regel, nie Werte); leer = gültig. Jede Meldung beginnt mit "[path]: ",
     * weil der Import nur Meldungen zu Pfaden aus der Datei zeigt (die Liste ist dort ein Blatt).
     */
    fun validate(modes: List<CustomMode>, path: String = "refine.customModes"): List<String> {
        val errors = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        modes.forEachIndexed { i, m ->
            val at = "$path: Eintrag ${i + 1}"
            if (!isValidId(m.id)) errors += "$at: id nur a–z, 0–9, „-“, höchstens 32 Zeichen"
            else if (!seen.add(m.id)) errors += "$at: id doppelt"
            if (m.name.isBlank()) errors += "$at: Name darf nicht leer sein"
        }
        return errors
    }

    /**
     * Die Leseregel der Plätze (Vertrag): fehlt [stored], ist es keine Liste oder nicht genau [SLOT_COUNT] lang → Standard.
     * Unbekannter Schlüssel oder `custom:<id>` ohne Modus → Standard derselben Position. Doppelte bleiben erlaubt.
     */
    fun slotKeys(stored: Any?, modes: List<CustomMode>): List<String> {
        val list = (stored as? JSONArray)?.takeIf { it.length() == SLOT_COUNT } ?: return DEFAULT_SLOTS
        val ids = modes.mapTo(HashSet()) { it.id }
        return (0 until SLOT_COUNT).map { i ->
            val key = list.opt(i) as? String
            when {
                key == null -> DEFAULT_SLOTS[i]
                key.startsWith(CUSTOM_PREFIX) -> key.takeIf { it.removePrefix(CUSTOM_PREFIX) in ids } ?: DEFAULT_SLOTS[i]
                SLOT_BUILTINS.any { it.key == key } -> key
                else -> DEFAULT_SLOTS[i]
            }
        }
    }

    /** Wie [slotKeys] für den gespeicherten Text (JSON-Array) bzw. `""` = nie gespeichert. */
    fun slotKeysFromText(text: String, modes: List<CustomMode>): List<String> = slotKeys(
        if (text.isBlank()) null else try {
            JSONArray(text)
        } catch (_: JSONException) {
            null
        },
        modes,
    )

    /**
     * Gespeicherte Plätze [text] nach dem Entfernen von Modi: jeder `custom:<id>`-Platz ohne Modus in [modes] wird
     * frei (Standard derselben Position), alles andere bleibt roh stehen. `null` = nichts zu ändern.
     */
    fun freeRemovedSlots(text: String, modes: List<CustomMode>): String? {
        val list = try {
            JSONArray(text)
        } catch (_: JSONException) {
            return null
        }
        if (list.length() != SLOT_COUNT) return null
        val ids = modes.mapTo(HashSet()) { it.id }
        var changed = false
        for (i in 0 until SLOT_COUNT) {
            val key = list.opt(i) as? String ?: continue
            if (key.startsWith(CUSTOM_PREFIX) && key.removePrefix(CUSTOM_PREFIX) !in ids) {
                list.put(i, DEFAULT_SLOTS[i])
                changed = true
            }
        }
        return if (changed) list.toString() else null
    }

    /** Die 4 Plätze als Modi — die eine Lese-Funktion für Tastatur (WA-KB-SLOTS) und Markieren-Menü (WA-SELECT). */
    fun slots(keys: List<String>, modes: List<CustomMode>): List<ModeSlot> = keys.map { key ->
        if (key.startsWith(CUSTOM_PREFIX)) {
            ModeSlot(key, null, modes.first { it.id == key.removePrefix(CUSTOM_PREFIX) })
        } else {
            ModeSlot(key, RefineMode.fromKey(key), null)
        }
    }

    /** Verschiebt den Modus an [index] um [delta] Plätze (Pfeil-Knöpfe statt Ziehen); am Rand bleibt alles. */
    fun move(modes: List<CustomMode>, index: Int, delta: Int): List<CustomMode> {
        val target = index + delta
        if (index !in modes.indices || target !in modes.indices) return modes
        return modes.toMutableList().apply { add(target, removeAt(index)) }
    }

    /** Aktiver eigener Modus: nur eine vorhandene ID zählt, sonst keiner. */
    fun active(id: String, modes: List<CustomMode>): CustomMode? = if (id.isEmpty()) null else modes.firstOrNull { it.id == id }
}
