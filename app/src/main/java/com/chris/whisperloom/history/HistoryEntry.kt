package com.chris.whisperloom.history

import com.chris.whisperloom.PolishCleanup
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.RefineMode
import com.chris.whisperloom.RefineWay
import com.chris.whisperloom.Refinement
import org.json.JSONArray
import org.json.JSONObject

/** Woher ein Eintrag kommt. Sprachnachrichten und das Pro-Widget zeichnen nicht auf (E9). */
enum class HistorySource(val key: String) {
    KEYBOARD("keyboard"),
    BUBBLE("bubble");

    companion object {
        /** Unbekanntes gilt als Tastatur. */
        fun fromKey(key: String?): HistorySource = entries.firstOrNull { it.key == key } ?: KEYBOARD
    }
}

/**
 * Eine Verarbeitung im Verlauf: die Stufe, beim Glaetten mit Bereinigung — oder der bearbeitete
 * Ursprung ([EDITED]). Je Verarbeitung hat ein Eintrag hoechstens eine Fassung. Gespeichert ueber
 * [key], nie ueber den Namen.
 */
enum class Processing(val key: String, val stage: RefineMode?, val cleanup: PolishCleanup? = null) {
    OFF("off", RefineMode.OFF),
    POLISH_PLAIN("polish", RefineMode.POLISH, PolishCleanup.PLAIN),
    POLISH_CLEAN("polish_clean", RefineMode.POLISH, PolishCleanup.CLEAN),
    POLISH_READABLE("polish_readable", RefineMode.POLISH, PolishCleanup.READABLE),
    BEAUTIFY("beautify", RefineMode.BEAUTIFY),
    SUMMARIZE("summarize", RefineMode.SUMMARIZE),
    PROMPT("prompt", RefineMode.PROMPT),
    INSTRUCT("instruct", RefineMode.INSTRUCT),

    /** Der Ursprung, im Bearbeiten-Fenster geaendert (E8). Keine Stufe, wird nie neu verarbeitet. */
    EDITED("edited", null);

    /**
     * Die Verarbeitung mit den aktuellen Diktat-Einstellungen (Absaetze, Form) — die Grundlage
     * fuers Neu-Verarbeiten. null fuer [EDITED].
     */
    fun refinement(prefs: Prefs): Refinement? {
        val stage = stage ?: return null
        val way = RefineWay.DICTATION
        return Refinement.of(way, stage, cleanup ?: PolishCleanup.PLAIN, prefs.paragraphsFor(stage), prefs.summarizeFormFor(way))
    }

    companion object {
        /** Die Verarbeitung eines Auftrags: "Lesbar" und "Ohne Fuellwoerter" sind Glaetten mit Bereinigung. */
        fun of(refinement: Refinement): Processing = when (refinement.mode) {
            RefineMode.OFF -> OFF
            RefineMode.POLISH -> if (refinement.smartFillers) POLISH_CLEAN else POLISH_PLAIN
            RefineMode.READABLE -> POLISH_READABLE
            RefineMode.BEAUTIFY -> BEAUTIFY
            RefineMode.SUMMARIZE -> SUMMARIZE
            RefineMode.PROMPT -> PROMPT
            RefineMode.INSTRUCT -> INSTRUCT
        }

        fun fromKey(key: String?): Processing? = entries.firstOrNull { it.key == key }
    }
}

/** Eine Fassung eines Eintrags. */
data class HistoryVersion(
    val text: String,
    /** Wann sie entstand bzw. zuletzt bearbeitet wurde. */
    val createdAt: Long,
    /** Womit verbessert wurde, als Anzeige; null = ohne KI. */
    val model: String? = null,
    /** Warum ohne KI, obwohl eine Stufe gewaehlt war; null = nicht gescheitert. */
    val failed: String? = null,
    /** Im Bearbeiten-Fenster geaendert. */
    val edited: Boolean = false,
) {
    /** Ohne Text: ein `Log.d("$version")` darf nie ein Diktat zeigen. */
    override fun toString(): String =
        "HistoryVersion(text=${text.length} Zeichen, createdAt=$createdAt, model=$model, failed=${failed != null}, edited=$edited)"
}

/**
 * Eine Fassung aus einem eigenen Modus (WA-WHATSAPP). Eigene Modi sind keine [Processing] (die wuerde
 * jeder als "Nach Anweisung" speichern, Name und Anweisung gingen verloren): je Modus-ID hoechstens
 * eine Fassung, mit dem Namen von damals — der Modus kann inzwischen umbenannt oder geloescht sein.
 */
data class CustomVersion(val modeId: String, val name: String, val version: HistoryVersion) {
    override fun toString(): String = "CustomVersion(modeId=$modeId, version=$version)"
}

/**
 * Ein Diktat im Verlauf: der Rohtext der Erkennung (der "Ursprung", nie ueberschrieben) und die
 * Fassungen je [Processing]. [processing] ist die damalige Verarbeitung, ihre Fassung "was damals
 * herauskam". [versions] behaelt die Reihenfolge des Entstehens; Ersetzen bleibt an der Stelle.
 *
 * Format nur additiv: [custom] liegt im eigenen Feld `customVersions` (aeltere Versionen lesen es nicht
 * und stolpern nicht darueber). Was diese Version nicht kennt — unbekannte Felder, Fassungen mit
 * unbekannter Verarbeitung —, bleibt in [unknown] bzw. [foreignVersions] und wird unveraendert
 * zurueckgeschrieben: eine neuere App verliert nichts, wenn eine aeltere den Eintrag neu verarbeitet.
 */
data class HistoryEntry(
    /** "<createdAt, 13 Ziffern>-<8 Hex-Zeichen>" — sortiert wie die Zeit, ohne ':' (Back-Stack). */
    val id: String,
    val createdAt: Long,
    val source: HistorySource,
    /** Wirksame Sprache des Diktats; der Prompt beim Neu-Verarbeiten haengt davon ab. */
    val language: String,
    val durationMs: Long,
    val raw: String,
    val processing: Processing,
    val versions: Map<Processing, HistoryVersion>,
    /** Fassungen aus eigenen Modi, in der Reihenfolge des Entstehens. */
    val custom: List<CustomVersion> = emptyList(),
    /**
     * Modus-ID des eigenen Modus, mit dem das Diktat damals verarbeitet wurde (FOLGE-HISTORY-CUSTOM); seine
     * Fassung liegt in [custom], [processing] bleibt dann "Nach Anweisung". null = eingebaute Verarbeitung
     * (auch jeder Eintrag von vor diesem Feld).
     */
    val customMode: String? = null,
    /** Unbekannte Felder der Datei als JSON-Text ("" = keine); als Text, damit equals vergleichen kann. */
    val unknown: String = "",
    /** Fassungen mit unbekannter Verarbeitung, je als JSON-Text, in ihrer Reihenfolge. */
    val foreignVersions: List<String> = emptyList(),
    /** Formatnummer der Datei; eine neuere bleibt stehen. */
    val format: Int = FORMAT,
) {
    /** Ohne Text, wie [HistoryVersion.toString]. */
    override fun toString(): String =
        "HistoryEntry(id=$id, source=$source, language=$language, durationMs=$durationMs, " +
            "raw=${raw.length} Zeichen, processing=$processing, versions=${versions.keys.map { it.key }}, " +
            "custom=${custom.map { it.modeId }}, customMode=$customMode)"

    /** Die Fassung des eigenen Modus [modeId]; null = keine. */
    fun customVersion(modeId: String): CustomVersion? = custom.firstOrNull { it.modeId == modeId }

    /** Die damalige Fassung, wenn das Diktat mit einem eigenen Modus verarbeitet wurde; sonst null. */
    fun recordedCustom(): CustomVersion? = customMode?.let(::customVersion)

    /** Fassung des eigenen Modus setzen oder an ihrem Platz ersetzen. */
    fun withCustom(cv: CustomVersion): HistoryEntry {
        val at = custom.indexOfFirst { it.modeId == cv.modeId }
        return copy(custom = if (at < 0) custom + cv else custom.toMutableList().also { it[at] = cv })
    }

    fun toJson(): JSONObject {
        val o = if (unknown.isEmpty()) JSONObject() else JSONObject(unknown)
        o.put(K_FORMAT, format)
            .put(K_CREATED, createdAt)
            .put(K_SOURCE, source.key)
            .put(K_LANGUAGE, language)
            .put(K_DURATION, durationMs)
            .put(K_RAW, raw)
            .put(K_PROCESSING, processing.key)
            .put(
                K_VERSIONS,
                JSONArray().apply {
                    versions.forEach { (p, v) -> put(v.toJson(p)) }
                    foreignVersions.forEach { put(JSONObject(it)) }
                },
            )
        if (custom.isNotEmpty()) {
            o.put(K_CUSTOM, JSONArray().apply { custom.forEach { put(it.version.toJson(null).put(K_MODE_ID, it.modeId).put(K_NAME, it.name)) } })
        }
        o.putOpt(K_CUSTOM_MODE, customMode)
        return o
    }

    companion object {
        private const val FORMAT = 1

        /**
         * Tolerant gelesen: fehlt ein Feld, gilt der Standard; Unbekanntes bleibt erhalten ([unknown],
         * [foreignVersions]). Ohne Rohtext unbrauchbar (null).
         */
        fun fromJson(id: String, o: JSONObject): HistoryEntry? {
            val raw = text(o, K_RAW)
            if (raw.isBlank()) return null
            val versions = LinkedHashMap<Processing, HistoryVersion>()
            val foreign = mutableListOf<String>()
            val arr = o.optJSONArray(K_VERSIONS) ?: JSONArray()
            for (i in 0 until arr.length()) {
                val v = arr.optJSONObject(i) ?: continue
                val p = Processing.fromKey(text(v, K_PROCESSING))
                if (p == null) {
                    foreign += v.toString()
                    continue
                }
                versions[p] = version(v)
            }
            val custom = mutableListOf<CustomVersion>()
            val customArr = o.optJSONArray(K_CUSTOM) ?: JSONArray()
            for (i in 0 until customArr.length()) {
                val v = customArr.optJSONObject(i) ?: continue
                val modeId = text(v, K_MODE_ID)
                if (modeId.isEmpty() || custom.any { it.modeId == modeId }) continue
                custom += CustomVersion(modeId, text(v, K_NAME), version(v))
            }
            val unknown = JSONObject()
            o.keys().forEach { k -> if (k !in KNOWN) unknown.put(k, o.get(k)) }
            return HistoryEntry(
                id = id,
                createdAt = o.optLong(K_CREATED, id.substringBefore('-').toLongOrNull() ?: 0L),
                source = HistorySource.fromKey(text(o, K_SOURCE)),
                language = text(o, K_LANGUAGE).ifEmpty { "auto" },
                durationMs = o.optLong(K_DURATION, 0L),
                raw = raw,
                processing = Processing.fromKey(text(o, K_PROCESSING)) ?: Processing.OFF,
                versions = versions,
                custom = custom,
                customMode = text(o, K_CUSTOM_MODE).ifEmpty { null },
                unknown =if (unknown.length() == 0) "" else unknown.toString(),
                foreignVersions = foreign,
                format = maxOf(o.optInt(K_FORMAT, FORMAT), FORMAT),
            )
        }

        private fun version(v: JSONObject) = HistoryVersion(
            text = text(v, K_TEXT),
            createdAt = v.optLong(K_CREATED, 0L),
            model = text(v, K_MODEL).ifEmpty { null },
            failed = text(v, K_FAILED).ifEmpty { null },
            edited = v.optBoolean(K_EDITED, false),
        )

        private fun HistoryVersion.toJson(p: Processing?): JSONObject = JSONObject()
            .putOpt(K_PROCESSING, p?.key)
            .put(K_TEXT, text)
            .put(K_CREATED, createdAt)
            .putOpt(K_MODEL, model)
            .putOpt(K_FAILED, failed)
            .put(K_EDITED, edited)

        /** optString macht aus JSON-null den Text "null" — hier wird daraus "". */
        private fun text(o: JSONObject, key: String): String = if (o.isNull(key)) "" else o.optString(key, "")

        private const val K_FORMAT = "v"
        private const val K_CREATED = "createdAt"
        private const val K_SOURCE = "source"
        private const val K_LANGUAGE = "language"
        private const val K_DURATION = "durationMs"
        private const val K_RAW = "raw"
        private const val K_PROCESSING = "processing"
        private const val K_VERSIONS = "versions"
        private const val K_TEXT = "text"
        private const val K_MODEL = "model"
        private const val K_FAILED = "failed"
        private const val K_EDITED = "edited"
        private const val K_CUSTOM = "customVersions"
        private const val K_MODE_ID = "modeId"
        private const val K_NAME = "name"
        private const val K_CUSTOM_MODE = "customMode"

        /** Felder, die [toJson] selbst schreibt — alles andere bleibt in [unknown]. */
        private val KNOWN = setOf(K_FORMAT, K_CREATED, K_SOURCE, K_LANGUAGE, K_DURATION, K_RAW, K_PROCESSING, K_VERSIONS, K_CUSTOM, K_CUSTOM_MODE)
    }
}
