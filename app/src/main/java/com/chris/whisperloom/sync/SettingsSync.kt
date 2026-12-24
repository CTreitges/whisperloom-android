package com.chris.whisperloom.sync

import android.content.Context
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.whisper.ModelCatalog
import com.chris.whisperloom.whisper.TextModelCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.Normalizer

/** Ergebnis der Import-Vorschau. Uebernehmen ([SettingsSync.apply]) nur, wenn [canApply]. */
class ImportPreview internal constructor(
    /** Meldungen mit Pfad ("history.size: eine von …"), nie mit Werten aus der Datei. */
    val errors: List<String>,
    /** Hinweise, die das Uebernehmen nicht verhindern (secrets/policy ignoriert, Verlauf wird geloescht). */
    val warnings: List<String>,
    /** Geaenderte Pfade, sortiert; ohne den Abschnitt `desktop`. */
    val changes: List<String>,
    internal val settings: SyncSettings?,
    /** Zugaenge, deren gespeicherter Key beim Uebernehmen geloescht wird (neues Ziel). */
    internal val droppedKeys: List<String> = emptyList(),
) {
    val canApply: Boolean get() = settings != null && errors.isEmpty()
}

/**
 * Export und Import der Einstellungen im Format v1 von WhisperLoom Desktop (`docs/settings-format.md` in
 * `CTreitges/whisperloom-desktop`): Stufen, Modell je Stufe, Kontext-Woerter, Fuellwoerter, Anbieter — nie Keys.
 *
 * Import wie auf dem Desktop: die Felder der Datei ersetzen die aktuellen, fehlende bleiben (Objekte feldweise,
 * Listen ganz); geprueft wird streng, bei einem Fehler wird nichts uebernommen. `secrets` und `policy` (Provisioning)
 * gelten nur auf dem Desktop und werden mit Hinweis ignoriert.
 */
object SettingsSync {
    const val SCHEMA_VERSION = 1

    /** Groesste Datei, die der Import liest (eine echte Datei hat wenige KB). */
    const val MAX_FILE_BYTES = 1_000_000

    fun export(prefs: Prefs): String = SyncJson.write(SyncTree.of(prefs)) + "\n"

    /**
     * Prueft [json] gegen den Stand von [prefs]. Wirft nie: Jede Formatverletzung (auch eine Pfad-Kollision aus
     * [SyncJson.leaves], Pruefrunde 1) wird eine abgelehnte Vorschau — der Import-Dialog ruft das in einer Coroutine auf.
     */
    fun preview(prefs: Prefs, json: String): ImportPreview = try {
        checkedPreview(prefs, json)
    } catch (e: SyncFormatException) {
        ImportPreview(listOf(e.message.orEmpty()), emptyList(), emptyList(), null)
    }

    private fun checkedPreview(prefs: Prefs, json: String): ImportPreview {
        val incoming = SyncJson.parseObject(json).also { migrate(it) }
        provisioningError(incoming)?.let { return ImportPreview(listOf(it), emptyList(), emptyList(), null) }
        val warnings = mutableListOf<String>()
        if (incoming.has(SyncTree.SECRETS) || incoming.has(SyncTree.POLICY)) {
            warnings += "Keys und Richtlinie (secrets, policy) gelten nur für WhisperLoom Desktop und werden hier ignoriert."
        }
        listOf(SyncTree.SECRETS, SyncTree.POLICY, SyncTree.SCHEMA_VERSION).forEach { incoming.remove(it) }
        // Audit B17: "llm.baseUrl" als eigener Schluessel (oder "" mit llm darunter) traegt denselben Pfad wie
        // llm.baseUrl und verdeckte die Zeile der Vorschau. Das Format kennt Punkte nur in policy.levels (oben entfernt).
        SyncJson.badKeyError(incoming)?.let { return ImportPreview(listOf(it), warnings, emptyList(), null) }
        // V9: ausdruecklich "" in der Datei beendet einen aktiven eigenen Modus (fehlt das Feld, gilt V6).
        val endsCustomMode = incoming.optJSONObject("refine")?.opt("customActive") == ""

        val before = SyncTree.of(prefs)
        SyncAccessRules.mapDesktopProviders(before, incoming).forEach {
            warnings += "$it: Diesen Anbieter gibt es auf dem Gerät nicht, der bisherige Zugang bleibt."
        }
        val merged = SyncJson.copy(before) as JSONObject
        SyncJson.merge(merged, incoming)
        SyncAccessRules.resetOnProviderChange(before, incoming, merged)
        SyncAccessRules.migrateRetiredModels(merged)
        keepDeviceOfflineModels(before, merged, warnings)
        val errors = mutableListOf<String>()
        val settings = SyncSettings.read(merged, errors)
        // Nur Werte aus der Datei: Das Geraet speichert bei jedem Tastendruck, auch eine halb getippte Adresse.
        val fromFile = SyncJson.leaves(incoming).keys
        settings?.let { s -> errors += s.validate().filter { e -> fromFile.any { e.startsWith("$it: ") } } }
        if (settings == null || errors.isNotEmpty()) return ImportPreview(errors, warnings, emptyList(), null)

        if (!settings.historyEnabled && prefs.historyEnabled) {
            warnings += "Der Verlauf wird ausgeschaltet, gespeicherte Diktate werden gelöscht."
        } else if (settings.historyEnabled && settings.historySize < prefs.historySize) {
            warnings += "Der Verlauf wird auf ${settings.historySize} Einträge verkleinert, ältere werden gelöscht."
        }
        // Vertrag Nachtrag V8: Die Datei darf die Freischaltung mitbringen, aber nie nur als Feldaenderung.
        if (settings.promptEnabled && !prefs.promptLevelEnabled) {
            warnings += "Dieser Import schaltet „Nach Anweisung“ frei."
        }
        // Audit B1 (wie Desktop KeyRoutes.NewDictationTargets): je neuem Host eine Zeile, auch ohne gespeicherten Key.
        // Zugaenge desselben Anbieters erben die Adresse, darum nennt eine Zeile alle Zugaenge, die dorthin gehen.
        // Gruppiert nach dem Ziel (Schema, Host, Port); angezeigt wird die laengste Form, bei Schemawechsel mit Schema.
        SyncAccessRules.newTargets(prefs, settings).groupBy { it.target }.forEach { (_, targets) ->
            val host = targets.maxBy { it.newHost.length }.newHost
            val who = targets.joinToString(", ") { "${ACCESS_LABELS.getValue(it.access)} (${it.provider})" }
            // Unverschluesselt immer nennen: Der Vergleich alt/neu kennt nur den alten Host DESSELBEN Zugangs.
            val plain = if (targets.first().target.startsWith("http://")) "unverschlüsselt (http) " else ""
            val next = "Diktate und ein dort eingegebener Key gehen künftig ${plain}an $host. Nur übernehmen, wenn du diesem Server vertraust."
            warnings += if (targets.all { it.turnedOn }) {
                // Kompass 01a25c56-84c1: ein abgeschalteter Zugang mit unveraendertem Ziel wird nur eingeschaltet.
                "$who wird eingeschaltet: aus → $host. $next"
            } else {
                val old = targets.map { if (it.turnedOn) "aus" else it.oldHost.ifEmpty { "—" } }.distinct().joinToString(", ")
                "Neues Ziel für $who: $old → $host. $next"
            }
        }
        val droppedKeys = SyncAccessRules.droppedKeys(prefs, settings)
        if (droppedKeys.isNotEmpty()) {
            warnings += "Gespeicherte Keys werden gelöscht (${droppedKeys.joinToString(", ")}): Die Datei schickt sie an ein neues Ziel. Bei Bedarf neu eingeben."
        }
        val written = guardCustomModes(prefs, settings, endsCustomMode, warnings).normalized(prefs.engine?.key)
        val changed = changes(before, SyncTree.of(written))
        // Audit B17/s5: Der Abschnitt desktop gilt hier nicht, wird aber gemerkt und exportiert — nicht still.
        if (changed.any { it.startsWith(SyncTree.DESKTOP + ".") }) {
            warnings += "Der Abschnitt „desktop“ gilt nur für WhisperLoom Desktop. Er wird hier nicht angewendet, aber gemerkt und beim Export wieder ausgegeben."
        }
        val visible = changed.filter { !it.startsWith(SyncTree.DESKTOP + ".") }
        return ImportPreview(emptyList(), warnings, visible, written, droppedKeys)
    }

    /** Namen der eingebauten Modi, lang und kurz, klein geschrieben (Audit B6); ein Test gleicht sie mit strings.xml ab. */
    private val BUILTIN_NAMES = setOf(
        "aus", "glätten", "verschönern", "schöner", "zusammenfassen", "kürzen", "prompt", "nach anweisung", "anweisung",
    )

    /** Die ganze Anweisung; eine uebergrosse gekuerzt, aber nie still (der Dialog muss sie darstellen koennen). */
    private fun shown(instruction: String): String = if (instruction.length <= MAX_SHOWN) instruction else
        instruction.take(MAX_SHOWN) + " … (gekürzt: ${instruction.length} Zeichen, ${instruction.count { it == '\n' } + 1} Zeilen)"

    private const val MAX_SHOWN = 2000

    /** Sieht [name] aus wie ein eingebauter Modus? Unsichtbare Zeichen, zerlegte Umlaute und Leerraum zaehlen nicht. */
    private fun looksBuiltin(name: String): Boolean = Normalizer.normalize(name, Normalizer.Form.NFKC)
        .replace(Regex("\\p{Cf}"), "").replace(Regex("\\s+"), " ").trim().lowercase() in BUILTIN_NAMES

    /** Namen der Zugaenge in Warnungen (wie die Seiten der App). */
    private val ACCESS_LABELS = mapOf(
        SyncAccessRules.STT to "Erkennung",
        SyncAccessRules.STT_FALLBACK to "Fallback der Erkennung",
        SyncAccessRules.LLM to "Textverbesserung",
        SyncAccessRules.LLM_FALLBACK to "Fallback der Textverbesserung",
    )

    /** @throws IllegalStateException fuer eine Vorschau mit Fehlern — dann bleibt alles, wie es ist. */
    suspend fun apply(context: Context, prefs: Prefs, preview: ImportPreview) {
        val settings = checkNotNull(preview.settings.takeIf { preview.canApply }) { "Import mit Fehlern" }
        // Auf IO: History kuerzt bzw. loescht Dateien und blockiert unter seiner Sperre.
        withContext(Dispatchers.IO) { settings.writeTo(context, prefs, preview.droppedKeys) }
    }

    /**
     * Hebt die Datei auf [SCHEMA_VERSION] (wie `SyncMigration` auf dem Desktop).
     * @throws SyncFormatException ungueltige oder neuere Version
     */
    private fun migrate(root: JSONObject) {
        val version = when (val v = root.opt(SyncTree.SCHEMA_VERSION)) {
            null, JSONObject.NULL -> 0
            is Int -> v.takeIf { it >= 0 }
            else -> null
        } ?: throw SyncFormatException("schemaVersion muss eine ganze Zahl ≥ 0 sein.")
        if (version > SCHEMA_VERSION) {
            throw SyncFormatException(
                "Die Datei hat Schema $version, diese Version kennt nur bis $SCHEMA_VERSION. Bitte WhisperLoom aktualisieren.",
            )
        }
        if (version == 0) {
            // v0 → v1: fruehere Stufe "Absaetze" ist Glaetten. Die Fuellwoerter normalisiert Prefs beim Schreiben.
            listOf("refine", "share").forEach { section ->
                root.optJSONObject(section)?.let { if (it.opt("stage") == "paragraphs") it.put("stage", "polish") }
            }
        }
    }

    /**
     * Android uebernimmt `secrets`/`policy` nicht, prueft ihre Form aber wie `SyncDocument` auf dem Desktop: eine
     * Datei ist auf beiden Seiten gueltig oder auf beiden ungueltig. Meldungen ohne Werte (Keys!).
     */
    private fun provisioningError(root: JSONObject): String? {
        root.opt(SyncTree.SECRETS)?.let { secrets ->
            if (secrets !is JSONObject) return "secrets muss ein Objekt sein (Anbieter → Key)."
            for (name in secrets.keys()) {
                val key = secrets.get(name) as? String
                if (key.isNullOrBlank()) return "secrets.$name muss ein nicht leerer Text sein."
                if (key.trim().any { it.isWhitespace() }) return "secrets.$name enthält Leerraum."
            }
        }
        root.opt(SyncTree.POLICY)?.let { if (it !is JSONObject) return "policy muss ein Objekt sein." }
        return null
    }

    /**
     * Offline-Modelle, die Android nicht kennt (z. B. `custom:<name>` vom Desktop): Eine unbekannte ID gilt hier als nie
     * installiert und wuerde die Offline-Erkennung lahmlegen. Der Rest der Datei gilt trotzdem, die Wahl des Geraets bleibt.
     */
    private fun keepDeviceOfflineModels(before: JSONObject, merged: JSONObject, warnings: MutableList<String>) {
        val offline = merged.opt("offline") as? JSONObject ?: return
        val device = before.getJSONObject("offline")
        fun check(field: String, known: (String) -> Boolean) {
            val id = offline.opt(field) as? String ?: return
            if (id == device.opt(field) || known(id)) return
            offline.put(field, device.get(field))
            warnings += "offline.$field: Dieses Modell gibt es auf dem Gerät nicht, die bisherige Auswahl bleibt."
        }
        check("model") { ModelCatalog.find(it) != null }
        check("localLlmModel") { TextModelCatalog.find(it) != null }
    }

    /**
     * Vertrag Nachtrag V2 / Konzept §4: Eine Datei tauscht keine Anweisung still aus. Die Vorschau nennt neue und
     * geaenderte eigene Modi mit Namen und ganzer Anweisung (Audit B6: weitere Zeilen blieben sonst unsichtbar) und sagt
     * es, wenn einer wie ein eingebauter Modus heisst; der Import macht nie einen davon aktiv
     * (Warnung, die bisherige Wahl bleibt). Nachtrag V3: Aendert die Datei die Anweisung des bisher aktiven Modus,
     * bleibt er aktiv, mit Warnung. Nachtrag V6: Entfernt die Datei den aktiven Modus und bringt kein gueltiges
     * `customActive` mit, gilt der Import, kein eigener Modus ist aktiv, und eine Warnung nennt den entfernten Modus.
     * (Ein `customActive` der Datei auf eine fehlende id lehnt schon [SyncSettings.validate] ab.)
     */
    private fun guardCustomModes(
        prefs: Prefs,
        settings: SyncSettings,
        endsCustomMode: Boolean,
        warnings: MutableList<String>,
    ): SyncSettings {
        val before = prefs.customModes.associateBy { it.id }
        val touched = settings.customModes.filter { m ->
            val old = before[m.id]
            old == null || old.name != m.name || old.instruction != m.instruction || old.model != m.model
        }
        val touchedIds = touched.map { it.id }.toSet()
        // Die bisherige Wahl: nur ein Modus, den es vor dem Import schon gab.
        val previous = prefs.customActiveId.takeIf { it in before }.orEmpty()
        val previousRemoved = previous.isNotEmpty() && settings.customModes.none { it.id == previous }
        // Nachtrag V9: ausdruecklich "" beendet den aktiven Modus, gilt, aber nie still (auch wenn V6 dazu warnt).
        if (endsCustomMode && previous.isNotEmpty()) {
            warnings += "Dieser Import beendet den eigenen Modus „${before.getValue(previous).name}“."
        }
        var active = settings.customActive
        if (active in touchedIds && active != previous) {
            val name = settings.customModes.first { it.id == active }.name
            val keeps = if (previousRemoved) "" else " Die bisherige Wahl bleibt."
            warnings += "Der Modus „$name“ ist neu oder geändert und wird nicht aktiviert.$keeps"
            active = previous.takeIf { !previousRemoved }.orEmpty()
        }
        // Nachtrag V6: Ohne customActive in der Datei gilt die Wahl des Geraets weiter — zeigt sie auf keinen Modus
        // der Datei mehr, ist keiner aktiv (nie eine verwaiste id speichern).
        if (settings.customModes.none { it.id == active }) active = ""
        if (previousRemoved && active.isEmpty()) {
            warnings += "Der aktive Modus „${before.getValue(previous).name}“ wurde durch den Import entfernt. Es ist kein eigener Modus aktiv."
        }
        // Nachtrag V3: Der bisher aktive Modus bleibt aktiv, auch wenn die Datei ihn aendert, aber nicht still.
        val kept = settings.customModes.firstOrNull { it.id == active && it.id == previous }
        if (kept != null && kept.instruction != before.getValue(kept.id).instruction) {
            warnings += "Anweisung des aktiven Modus „${kept.name}“ wurde durch den Import geändert."
        }
        // Zuletzt: Eine lange Anweisung soll die Hinweise darueber nicht aus dem Bild schieben.
        touched.forEach { m ->
            val kind = if (m.id in before) "Geänderter" else "Neuer"
            val alias = if (looksBuiltin(m.name)) " (heißt wie ein eingebauter Modus)" else ""
            warnings += "$kind eigener Modus „${m.name}“$alias: ${shown(m.instruction.trim())}"
        }
        return if (active == settings.customActive) settings else settings.copy(customActive = active)
    }

    /** Geaenderte Pfade, sortiert, einschliesslich `desktop.` (die Vorschau trennt sie). */
    private fun changes(before: JSONObject, after: JSONObject): List<String> {
        val a = SyncJson.leaves(before)
        val b = SyncJson.leaves(after)
        return (a.keys + b.keys).filter { a[it] != b[it] }.sorted()
    }
}
