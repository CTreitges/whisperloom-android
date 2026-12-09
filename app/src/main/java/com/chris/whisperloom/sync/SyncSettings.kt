package com.chris.whisperloom.sync

import android.content.Context
import com.chris.whisperloom.CustomMode
import com.chris.whisperloom.CustomModes
import com.chris.whisperloom.Engine
import com.chris.whisperloom.OfflineRefineRule
import com.chris.whisperloom.PolishCleanup
import com.chris.whisperloom.PolishPlan
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.RefineMode
import com.chris.whisperloom.RefineWay
import com.chris.whisperloom.SummarizeForm
import com.chris.whisperloom.api.AccessResolver
import com.chris.whisperloom.api.ProviderCatalog
import com.chris.whisperloom.api.ServerUrlCheck
import com.chris.whisperloom.history.History
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URISyntaxException

/** Ein Zugang im Format v1 (`stt`, `sttFallback`, `llm`, `llmFallback`). */
internal data class SyncAccess(val enabled: Boolean, val providerId: String, val baseUrl: String, val model: String)

/**
 * Gelesene und gepruefte Einstellungen eines Imports (schon mit den aktuellen gemischt), bereit fuer [writeTo].
 * Pruefregeln und Meldungen wie `SyncValidator` im Desktop-Repo.
 */
internal data class SyncSettings(
    val language: String,
    val engine: String?,
    val stt: SyncAccess,
    val readTimeoutSec: Int,
    val vocabulary: String,
    val sttFallback: SyncAccess,
    val llm: SyncAccess,
    val stageModels: Map<String, String>,
    val llmFallback: SyncAccess,
    val refineStage: String,
    val promptEnabled: Boolean,
    val polishCleanup: String,
    val summarizeForm: String,
    val paragraphsPolish: Boolean,
    val paragraphsBeautify: Boolean,
    /** Eigene Modi (Vertrag "Plaetze und eigene Modi"); beim Import ganz ersetzt. */
    val customModes: List<CustomMode>,
    val customActive: String,
    /** Die 4 Plaetze, schon nach der Leseregel ([CustomModes.slotKeys]): ungueltig = Standard, kein Fehler. */
    val slots: List<String>,
    val shareStage: String,
    val sharePolishCleanup: String,
    val shareSummarizeForm: String,
    val shareHideFillers: Boolean,
    val removeFillers: Boolean,
    val autoCapitalize: Boolean,
    val trailingSpace: Boolean,
    val customFillers: List<String>,
    val disabledFillers: List<String>,
    val offlineModel: String,
    val offlineAccurate: Boolean,
    val offlineRefine: String,
    val localLlmModel: String,
    val historyEnabled: Boolean,
    val historySize: Int,
    val serverModelsEnabled: Boolean,
    val agentEnabled: Boolean,
    val welcomeSeen: Boolean,
    val carry: JSONObject,
) {

    fun validate(): List<String> {
        val errors = mutableListOf<String>()
        if (language != "auto" && language != Prefs.LANG_DE_EN && !(language.length in 2..3 && language.all { it in 'a'..'z' })) {
            errors += "language: \"auto\", \"de+en\" oder ISO-Code (z. B. \"de\")"
        }
        if (engine != null && Engine.fromKey(engine) == null) errors += "engine: \"online\" oder \"offline\""

        provider(errors, "stt.providerId", stt.providerId, stt = true)
        url(errors, "stt.baseUrl", stt.baseUrl, stt.providerId)
        if (readTimeoutSec != 0 && readTimeoutSec !in Prefs.MIN_TIMEOUT_SEC..Prefs.MAX_TIMEOUT_SEC) {
            errors += "stt.readTimeoutSec: 0 oder 30–1800"
        }
        provider(errors, "sttFallback.providerId", sttFallback.providerId, stt = true)
        url(errors, "sttFallback.baseUrl", sttFallback.baseUrl, sttFallback.providerId)

        if (llm.providerId != AccessResolver.LLM_SAME) provider(errors, "llm.providerId", llm.providerId, stt = false)
        url(errors, "llm.baseUrl", llm.baseUrl, if (llm.providerId == AccessResolver.LLM_SAME) stt.providerId else llm.providerId)
        val modelStages = RefineMode.MODEL_STAGES.map { it.key }
        stageModels.keys.filter { it !in modelStages }.forEach {
            errors += "llm.stageModels.$it: Modus unbekannt (${modelStages.joinToString(", ")})"
        }
        provider(errors, "llmFallback.providerId", llmFallback.providerId, stt = false)
        url(errors, "llmFallback.baseUrl", llmFallback.baseUrl, llmFallback.providerId)

        oneOf(errors, "refine.stage", refineStage, RefineMode.entries.map { it.key } + LEGACY_PARAGRAPHS)
        oneOf(errors, "refine.polishCleanup", polishCleanup, PolishCleanup.entries.map { it.key })
        oneOf(errors, "refine.summarizeForm", summarizeForm, SummarizeForm.entries.map { it.key })
        errors += CustomModes.validate(customModes)
        if (customActive.isNotEmpty() && customModes.none { it.id == customActive }) {
            errors += "refine.customActive: leer oder die id eines Modus aus refine.customModes"
        }
        oneOf(errors, "share.stage", shareStage, RefineMode.SETTINGS.map { it.key })
        oneOf(errors, "share.polishCleanup", sharePolishCleanup, PolishCleanup.entries.map { it.key })
        oneOf(errors, "share.summarizeForm", shareSummarizeForm, SummarizeForm.entries.map { it.key })
        oneOf(errors, "offline.refine", offlineRefine, OfflineRefineRule.entries.map { it.key })
        if (historySize !in Prefs.HISTORY_SIZES) errors += "history.size: eine von ${Prefs.HISTORY_SIZES.joinToString(", ")}"
        return errors
    }

    /**
     * Die Werte, wie sie nach dem Schreiben gelten: Was [Prefs] anders speichert oder liest, ist hier schon umgerechnet.
     * Erst nach [validate] aufrufen; [writeTo] bekommt nur das Ergebnis, die Vorschau vergleicht dasselbe.
     *
     * @param deviceEngine die Wahl des Geraets; `engine: null` steht in jedem Desktop-Export, der die Erkennung nie
     *   umgestellt hat, und setzt eine getroffene Wahl nicht zurueck.
     */
    fun normalized(deviceEngine: String?): SyncSettings {
        // "Lesbar" ist auf Android Glaetten mit der Bereinigung "Lesbar" (RefineMode.READABLE), "paragraphs" Glaetten.
        val stage = when (refineStage) {
            LEGACY_PARAGRAPHS, RefineMode.READABLE.key -> RefineMode.POLISH
            // Ohne Pro-Funktion liest Prefs die Stufen "Prompt" und "Nach Anweisung" als Glaetten.
            RefineMode.PROMPT.key -> if (promptEnabled) RefineMode.PROMPT else RefineMode.POLISH
            RefineMode.INSTRUCT.key -> if (promptEnabled) RefineMode.INSTRUCT else RefineMode.POLISH
            else -> RefineMode.fromKey(refineStage)
        }
        return copy(
            engine = Engine.fromKey(engine)?.key ?: deviceEngine,
            stageModels = stageModels.filterValues { it.isNotEmpty() },
            refineStage = stage.key,
            polishCleanup = if (refineStage == RefineMode.READABLE.key) PolishCleanup.READABLE.key else polishCleanup,
            customFillers = PolishPlan.normalizeFillers(customFillers).toList(),
            disabledFillers = PolishPlan.normalizeFillers(disabledFillers).toList(),
        )
    }

    /**
     * Schreibt alles in die vorhandenen [Prefs]-Schluessel. Keys bleiben, ausser denen in [droppedKeys]
     * ([SyncAccessRules.droppedKeys]: sie gingen sonst an ein neues Ziel). Den Verlauf schaltet und
     * kuerzt [History] (Aus loescht, Verkleinern kuerzt — wie die Schalter in den Einstellungen).
     */
    fun writeTo(context: Context, prefs: Prefs, droppedKeys: List<String>) {
        // Zuerst: Zu keinem Zeitpunkt darf ein neues Ziel neben dem alten Key stehen.
        SyncAccessRules.clearKeys(prefs, droppedKeys)
        prefs.language = language
        // Nur noch null, wenn auch das Geraet nichts gewaehlt hat (normalized): dann gibt es nichts zu schreiben.
        Engine.fromKey(engine)?.let { prefs.engine = it }
        prefs.sttProviderId = stt.providerId
        prefs.apiBaseUrl = stt.baseUrl
        prefs.apiModel = stt.model
        prefs.apiReadTimeoutSec = readTimeoutSec
        prefs.apiPrompt = vocabulary
        prefs.sttFallbackEnabled = sttFallback.enabled
        prefs.sttFallbackProviderId = sttFallback.providerId
        prefs.sttFallbackUrl = sttFallback.baseUrl
        prefs.sttFallbackModel = sttFallback.model

        prefs.llmProviderId = llm.providerId
        prefs.llmUrl = llm.baseUrl
        prefs.llmModel = llm.model
        RefineMode.MODEL_STAGES.forEach { prefs.setLlmModelFor(it, stageModels[it.key].orEmpty()) }
        prefs.llmFallbackEnabled = llmFallback.enabled
        prefs.llmFallbackProviderId = llmFallback.providerId
        prefs.llmFallbackUrl = llmFallback.baseUrl
        prefs.llmFallbackModel = llmFallback.model

        prefs.promptLevelEnabled = promptEnabled
        prefs.refineMode = RefineMode.fromKey(refineStage)
        prefs.setPolishCleanupFor(RefineWay.DICTATION, PolishCleanup.fromKey(polishCleanup))
        prefs.setSummarizeFormFor(RefineWay.DICTATION, SummarizeForm.fromKey(summarizeForm))
        prefs.setParagraphsFor(RefineMode.POLISH, paragraphsPolish)
        prefs.setParagraphsFor(RefineMode.BEAUTIFY, paragraphsBeautify)
        // Erst die Modi, dann der aktive (der Setter leert einen aktiven, den es nicht mehr gibt).
        prefs.customModes = customModes
        prefs.customActiveId = customActive
        prefs.slotKeys = slots
        prefs.shareRefineMode = RefineMode.fromKey(shareStage)
        prefs.setPolishCleanupFor(RefineWay.SHARE, PolishCleanup.fromKey(sharePolishCleanup))
        prefs.setSummarizeFormFor(RefineWay.SHARE, SummarizeForm.fromKey(shareSummarizeForm))
        prefs.shareHideFillers = shareHideFillers

        prefs.removeFillers = removeFillers
        prefs.autoCapitalize = autoCapitalize
        prefs.trailingSpace = trailingSpace
        prefs.customFillers = customFillers.toSet()
        prefs.disabledFillers = disabledFillers.toSet()

        prefs.offlineModel = offlineModel
        prefs.offlineAccurate = offlineAccurate
        prefs.offlineRefine = OfflineRefineRule.fromKey(offlineRefine)
        prefs.localLlmModel = localLlmModel
        prefs.serverModelsEnabled = serverModelsEnabled
        prefs.proWidgetsEnabled = agentEnabled
        prefs.welcomeSeen = welcomeSeen
        prefs.syncCarry = if (carry.length() == 0) "" else carry.toString()

        if (historySize != prefs.historySize) History.setSize(context, historySize)
        if (historyEnabled != prefs.historyEnabled) History.setEnabled(context, historyEnabled)
    }

    companion object {
        private const val LEGACY_PARAGRAPHS = "paragraphs"

        /** Der aktuelle Stand des Geraets. */
        fun of(prefs: Prefs): SyncSettings = SyncSettings(
            language = prefs.language,
            engine = prefs.engine?.key,
            stt = SyncAccess(true, prefs.sttProviderId, prefs.apiBaseUrl, prefs.apiModel),
            readTimeoutSec = prefs.apiReadTimeoutSec,
            vocabulary = prefs.apiPrompt,
            sttFallback = SyncAccess(prefs.sttFallbackEnabled, prefs.sttFallbackProviderId, prefs.sttFallbackUrl, prefs.sttFallbackModel),
            llm = SyncAccess(true, prefs.llmProviderId, prefs.llmUrl, prefs.llmModel),
            stageModels = RefineMode.MODEL_STAGES.associate { it.key to prefs.llmModelFor(it) },
            llmFallback = SyncAccess(prefs.llmFallbackEnabled, prefs.llmFallbackProviderId, prefs.llmFallbackUrl, prefs.llmFallbackModel),
            refineStage = prefs.refineMode.key,
            promptEnabled = prefs.promptLevelEnabled,
            polishCleanup = prefs.polishCleanupFor(RefineWay.DICTATION).key,
            summarizeForm = prefs.summarizeFormFor(RefineWay.DICTATION).key,
            paragraphsPolish = prefs.paragraphsFor(RefineMode.POLISH),
            paragraphsBeautify = prefs.paragraphsFor(RefineMode.BEAUTIFY),
            customModes = prefs.customModes,
            customActive = prefs.customActiveId,
            slots = prefs.slotKeys,
            shareStage = prefs.shareRefineMode.key,
            sharePolishCleanup = prefs.polishCleanupFor(RefineWay.SHARE).key,
            shareSummarizeForm = prefs.summarizeFormFor(RefineWay.SHARE).key,
            shareHideFillers = prefs.shareHideFillers,
            removeFillers = prefs.removeFillers,
            autoCapitalize = prefs.autoCapitalize,
            trailingSpace = prefs.trailingSpace,
            customFillers = prefs.customFillers.toList(),
            disabledFillers = prefs.disabledFillers.toList(),
            offlineModel = prefs.offlineModel,
            offlineAccurate = prefs.offlineAccurate,
            offlineRefine = prefs.offlineRefine.key,
            localLlmModel = prefs.localLlmModel,
            historyEnabled = prefs.historyEnabled,
            historySize = prefs.historySize,
            serverModelsEnabled = prefs.serverModelsEnabled,
            agentEnabled = prefs.proWidgetsEnabled,
            welcomeSeen = prefs.welcomeSeen,
            carry = SyncTree.carry(prefs),
        )

        /** Liest den gemischten Baum; Typfehler landen als "Falscher Typ bei <pfad>" in [errors], dann null. */
        fun read(tree: JSONObject, errors: MutableCollection<String>): SyncSettings? {
            val r = Reader(tree)
            listOf(SyncTree.DESKTOP, SyncTree.ANDROID).forEach { r.section(it) }
            val settings = SyncSettings(
                language = r.str("language"),
                engine = r.strOrNull("engine"),
                stt = r.access("stt", switch = false),
                readTimeoutSec = r.int("stt.readTimeoutSec"),
                vocabulary = r.str("stt.vocabulary"),
                sttFallback = r.access("sttFallback"),
                llm = r.access("llm", switch = false),
                stageModels = r.strMap("llm.stageModels"),
                llmFallback = r.access("llmFallback"),
                refineStage = r.str("refine.stage"),
                promptEnabled = r.bool("refine.promptEnabled"),
                polishCleanup = r.str("refine.polishCleanup"),
                summarizeForm = r.str("refine.summarizeForm"),
                paragraphsPolish = r.bool("refine.paragraphsPolish"),
                paragraphsBeautify = r.bool("refine.paragraphsBeautify"),
                customModes = r.modes("refine.customModes"),
                customActive = r.str("refine.customActive"),
                slots = CustomModes.slotKeys(r.opt("refine.slots"), r.modes("refine.customModes")),
                shareStage = r.str("share.stage"),
                sharePolishCleanup = r.str("share.polishCleanup"),
                shareSummarizeForm = r.str("share.summarizeForm"),
                shareHideFillers = r.bool("share.hideFillers"),
                removeFillers = r.bool("polish.removeFillers"),
                autoCapitalize = r.bool("polish.autoCapitalize"),
                trailingSpace = r.bool("polish.trailingSpace"),
                customFillers = r.strList("polish.customFillers"),
                disabledFillers = r.strList("polish.disabledFillers"),
                offlineModel = r.str("offline.model"),
                offlineAccurate = r.bool("offline.accurate"),
                offlineRefine = r.str("offline.refine"),
                localLlmModel = r.str("offline.localLlmModel"),
                historyEnabled = r.bool("history.enabled"),
                historySize = r.int("history.size"),
                serverModelsEnabled = r.bool("serverModelsEnabled"),
                agentEnabled = r.bool("android.${SyncTree.AGENT_ENABLED}"),
                welcomeSeen = r.bool("android.${SyncTree.WELCOME_SEEN}"),
                carry = SyncTree.carryOf(tree),
            )
            if (tree.optJSONObject("stt")?.has("vocabularyFile") == true) r.str("stt.vocabularyFile")
            errors += r.errors
            return settings.takeIf { r.errors.isEmpty() }
        }

        private fun provider(errors: MutableList<String>, path: String, id: String, stt: Boolean) {
            val p = ProviderCatalog.find(id)
            if (p == null || (if (stt) !p.hasStt else !p.hasLlm)) {
                val allowed = (if (stt) ProviderCatalog.sttProviders else ProviderCatalog.llmProviders).map { it.id }
                errors += "$path: Anbieter unbekannt (${allowed.joinToString(", ")})"
            }
        }

        /**
         * Leer oder eine Adresse, die [ServerUrlCheck] durchlaesst. Unverschluesselt ueber das Internet (dort nur ein
         * Hinweis) ist hier ein Fehler wie auf dem Desktop: Eine fremde Datei soll keinen Key im Klartext verschicken.
         */
        private fun url(errors: MutableList<String>, path: String, url: String, providerId: String) {
            // Gekuerzt und Schema ohne Gross-/Kleinschreibung wie zur Laufzeit (ServerUrlCheck) und auf dem Desktop
            // (System.Uri) — sonst liesse sich der eigene Export mit "https://x/v1 " nicht wieder importieren.
            if (url.isBlank()) return
            val ok = try {
                val u = URI(url.trim())
                u.isAbsolute && u.scheme.lowercase() in setOf("http", "https") && !u.host.isNullOrEmpty()
            } catch (_: URISyntaxException) {
                false
            }
            if (!ok) {
                errors += "$path: leer oder http(s)-URL"
                return
            }
            val problem = ProviderCatalog.find(providerId)?.let { ServerUrlCheck.check(url, it) } ?: return
            if (problem.severity == ServerUrlCheck.Severity.ERROR || problem.message == ServerUrlCheck.MSG_PUBLIC_HTTP) {
                errors += "$path: ${problem.message}"
            }
        }

        private fun oneOf(errors: MutableList<String>, path: String, value: String, allowed: List<String>) {
            if (value !in allowed) errors += "$path: eines von ${allowed.joinToString(", ")}"
        }
    }
}

/** Liest Werte nach Pfad ("stt.model") und sammelt Typfehler; liefert dann einen Platzhalter. */
private class Reader(private val root: JSONObject) {
    val errors = linkedSetOf<String>()

    fun str(path: String): String = get(path) as? String ?: "".also { typeError(path) }

    fun strOrNull(path: String): String? = when (val v = get(path)) {
        JSONObject.NULL -> null
        is String -> v
        else -> null.also { typeError(path) }
    }

    fun bool(path: String): Boolean = get(path) as? Boolean ?: false.also { typeError(path) }

    fun int(path: String): Int = when (val v = get(path)) {
        is Int -> v
        is Long -> if (v in Int.MIN_VALUE..Int.MAX_VALUE) v.toInt() else 0.also { typeError(path) }
        else -> 0.also { typeError(path) }
    }

    fun strList(path: String): List<String> {
        val a = get(path) as? JSONArray ?: return emptyList<String>().also { typeError(path) }
        return (0 until a.length()).map { a.get(it) as? String ?: return emptyList<String>().also { typeError(path) } }
    }

    /** Liste eigener Modi: Liste aus Objekten mit Text-Feldern (unbekannte Felder bleiben im Modus). */
    fun modes(path: String): List<CustomMode> {
        val a = get(path) as? JSONArray ?: return emptyList<CustomMode>().also { typeError(path) }
        for (i in 0 until a.length()) {
            val o = a.get(i) as? JSONObject ?: return emptyList<CustomMode>().also { typeError("$path[$i]") }
            listOf("id", "name", "instruction", "model").forEach { f ->
                if (o.opt(f) !is String) return emptyList<CustomMode>().also { typeError("$path[$i].$f") }
            }
        }
        return CustomModes.fromJson(a)
    }

    /** Roher Wert ohne Typpruefung (fuer Felder mit eigener Leseregel wie `refine.slots`); fehlt = null. */
    fun opt(path: String): Any? = get(path).takeIf { it !== MISSING }

    fun strMap(path: String): Map<String, String> {
        val o = get(path) as? JSONObject ?: return emptyMap<String, String>().also { typeError(path) }
        return o.keys().asSequence().associateWith { k -> o.get(k) as? String ?: "".also { typeError("$path.$k") } }
    }

    /** [switch] = der Zugang hat einen Schalter `enabled` (die Fallbacks); sonst gilt er als an. */
    fun access(section: String, switch: Boolean = true): SyncAccess = SyncAccess(
        enabled = if (switch) bool("$section.enabled") else true,
        providerId = str("$section.providerId"),
        baseUrl = str("$section.baseUrl"),
        model = str("$section.model"),
    )

    /** Abschnitt, der fehlen darf, aber sonst ein Objekt sein muss. */
    fun section(name: String) {
        if (root.has(name) && root.get(name) !is JSONObject) typeError(name)
    }

    /** Wert am Pfad; ist ein Abschnitt unterwegs kein Objekt, zaehlt das als Typfehler des Abschnitts. */
    private fun get(path: String): Any? {
        var node: Any? = root
        var at = ""
        for (part in path.split('.')) {
            val obj = node as? JSONObject
            if (obj == null) {
                typeError(at)
                return MISSING
            }
            at = if (at.isEmpty()) part else "$at.$part"
            node = obj.opt(part)
        }
        return node
    }

    private fun typeError(path: String) {
        // Ein kaputter Abschnitt meldet sich einmal, nicht mit jedem Feld darunter.
        if (errors.none { path.startsWith(it.removePrefix(PREFIX) + ".") }) errors += PREFIX + path
    }

    private companion object {
        const val PREFIX = "Falscher Typ bei "
        val MISSING = Any()
    }
}
