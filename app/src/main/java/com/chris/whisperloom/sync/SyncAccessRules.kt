package com.chris.whisperloom.sync

import com.chris.whisperloom.Prefs
import com.chris.whisperloom.api.AccessResolver
import com.chris.whisperloom.api.ApiAccess
import com.chris.whisperloom.api.ProviderCatalog
import com.chris.whisperloom.api.ServerUrlCheck
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

/**
 * Was ein Import an den vier Zugaengen zusaetzlich zu den Feldern der Datei aendert — dieselben Regeln wie beim
 * Anbieterwechsel in der UI (`LlmAccessSection`, `FallbackSection`, `SttAccessSection`) und `KeyRoutes` auf dem Desktop.
 */
internal object SyncAccessRules {
    const val STT = "stt"
    const val STT_FALLBACK = "sttFallback"
    const val LLM = "llm"
    const val LLM_FALLBACK = "llmFallback"

    private const val PROVIDER = "providerId"
    private const val BASE_URL = "baseUrl"
    private const val MODEL = "model"
    private const val STAGE_MODELS = "stageModels"
    private const val KEY_MARKER = "key:"
    private const val PROVIDERS = "providers"
    private const val CUSTOM_ENTRIES = "custom"
    private const val CUSTOM_PREFIX = "custom:"
    private const val LOCAL_PREFIX = "local:"
    private const val OPENAI_PROTOCOL = "openai"

    /** Felder, die den Zugang ausmachen; `stt.vocabulary` und der Timeout gelten auch ohne ihn. */
    private val ACCESS_FIELDS = listOf(PROVIDER, BASE_URL, MODEL, STAGE_MODELS, "enabled")

    /**
     * Eigene Anbieter des Desktops in [incoming], vor dem Mischen: `custom:<id>` mit Eintrag in `providers.custom`,
     * Protokoll `openai` und Adresse wird zum Android-Anbieter `custom` mit der Adresse des Eintrags (sie gilt immer,
     * nie `*.baseUrl`). Alles andere gibt es auf Android nicht; dann bleibt der Zugang des Geraets.
     *
     * @return die uebersprungenen Zugaenge
     */
    fun mapDesktopProviders(before: JSONObject, incoming: JSONObject): List<String> {
        val entries = customEntries(incoming) ?: customEntries(before)
        return listOf(STT, STT_FALLBACK, LLM, LLM_FALLBACK).filter { name ->
            val section = incoming.opt(name) as? JSONObject ?: return@filter false
            val id = section.opt(PROVIDER) as? String ?: return@filter false
            if (!id.startsWith(CUSTOM_PREFIX) && !id.startsWith(LOCAL_PREFIX)) return@filter false
            val url = if (id.startsWith(CUSTOM_PREFIX)) openAiEntryUrl(entries, id.removePrefix(CUSTOM_PREFIX)) else null
            if (url != null) {
                section.put(PROVIDER, ProviderCatalog.CUSTOM_ID).put(BASE_URL, url)
            } else {
                ACCESS_FIELDS.forEach { section.remove(it) }
            }
            url == null
        }
    }

    private fun customEntries(tree: JSONObject): JSONArray? =
        (tree.opt(PROVIDERS) as? JSONObject)?.opt(CUSTOM_ENTRIES) as? JSONArray

    /** Adresse des Eintrags, null = nicht abbildbar. Ohne `protocol` gilt wie im Format `openai`. */
    private fun openAiEntryUrl(entries: JSONArray?, id: String): String? {
        if (entries == null) return null
        val entry = (0 until entries.length()).mapNotNull { entries.opt(it) as? JSONObject }
            .firstOrNull { it.opt("id") == id } ?: return null
        if ((entry.opt("protocol") ?: OPENAI_PROTOCOL) != OPENAI_PROTOCOL) return null
        return (entry.opt(BASE_URL) as? String)?.takeIf { it.isNotBlank() }
    }

    /**
     * Neuer Anbieter: Adresse und Modelle gehoeren zum alten, gelten also nur noch, wenn die Datei sie selbst nennt
     * ([STAGE_MODELS] ganz statt feldweise). Bei "wie Erkennung" haengen die Textmodelle am Anbieter der Erkennung.
     */
    fun resetOnProviderChange(before: JSONObject, incoming: JSONObject, merged: JSONObject) {
        listOf(STT, STT_FALLBACK, LLM, LLM_FALLBACK).forEach { name ->
            val section = merged.opt(name) as? JSONObject ?: return@forEach
            if (before.getJSONObject(name).opt(PROVIDER) == section.opt(PROVIDER)) return@forEach
            val file = incoming.optJSONObject(name)
            if (file?.has(BASE_URL) != true) section.put(BASE_URL, "")
            if (name != LLM && file?.has(MODEL) != true) section.put(MODEL, "")
        }
        val llm = merged.opt(LLM) as? JSONObject ?: return
        if (llmProvider(before) == llmProvider(merged)) return
        val file = incoming.optJSONObject(LLM)
        if (file?.has(MODEL) != true) llm.put(MODEL, "")
        llm.put(STAGE_MODELS, file?.opt(STAGE_MODELS) ?: JSONObject())
    }

    /**
     * Abgeschaltete OpenAI-Modelle werden still zum Nachfolger ([ProviderCatalog.successorOf], wie `PrefsMigration` v8,
     * die nach einem Import nicht mehr laeuft). Erst auf dem gemischten Stand ist der Anbieter jedes Felds bekannt.
     */
    fun migrateRetiredModels(tree: JSONObject) {
        fun migrate(obj: JSONObject?, field: String, providerId: String?) {
            if (obj == null || providerId == null) return
            val model = obj.opt(field) as? String ?: return
            ProviderCatalog.successorOf(providerId, model)?.let { obj.put(field, it) }
        }
        fun section(name: String) = tree.opt(name) as? JSONObject
        listOf(STT, STT_FALLBACK, LLM_FALLBACK).forEach { migrate(section(it), MODEL, section(it)?.opt(PROVIDER) as? String) }
        val provider = llmProvider(tree)
        migrate(section(LLM), MODEL, provider)
        val stages = section(LLM)?.opt(STAGE_MODELS) as? JSONObject ?: return
        stages.keys().asSequence().toList().forEach { migrate(stages, it, provider) }
    }

    /** Anbieter, bei dem die Textverbesserung wirklich laeuft; null bei falschem Typ (meldet [SyncSettings.read]). */
    fun llmProvider(tree: JSONObject): String? {
        val id = tree.optJSONObject(LLM)?.opt(PROVIDER) as? String ?: return null
        return if (id.isBlank() || id == AccessResolver.LLM_SAME) tree.optJSONObject(STT)?.opt(PROVIDER) as? String else id
    }

    /**
     * Namen der gespeicherten Keys, die nach dem Import ein Ziel haetten, das sie vorher nicht hatten. Die Ziele kommen
     * aus derselben Aufloesung wie beim Diktat, also zaehlt auch ein geerbter Key; abgeschaltete Fallbacks zaehlen mit.
     */
    fun droppedKeys(prefs: Prefs, after: SyncSettings): List<String> {
        val stored = mapOf(
            STT to prefs.apiKey,
            STT_FALLBACK to prefs.sttFallbackKey,
            LLM to prefs.llmKey,
            LLM_FALLBACK to prefs.llmFallbackKey,
        ).filterValues { it.isNotBlank() }.keys
        val old = routes(
            stored,
            SyncAccess(true, prefs.sttProviderId, prefs.apiBaseUrl, prefs.apiModel),
            SyncAccess(true, prefs.sttFallbackProviderId, prefs.sttFallbackUrl, prefs.sttFallbackModel),
            SyncAccess(true, prefs.llmProviderId, prefs.llmUrl, prefs.llmModel),
            SyncAccess(true, prefs.llmFallbackProviderId, prefs.llmFallbackUrl, prefs.llmFallbackModel),
        )
        val new = routes(stored, after.stt, after.sttFallback, after.llm, after.llmFallback)
        return stored.filter { (new[it].orEmpty() - old[it].orEmpty()).isNotEmpty() }
    }

    fun clearKeys(prefs: Prefs, names: List<String>) = names.forEach {
        when (it) {
            STT -> prefs.apiKey = ""
            STT_FALLBACK -> prefs.sttFallbackKey = ""
            LLM -> prefs.llmKey = ""
            LLM_FALLBACK -> prefs.llmFallbackKey = ""
        }
    }

    /** Zugang [access] schickt nach dem Import Diktate an [newHost], an den vorher keiner der vier Zugaenge ging. */
    data class NewTarget(
        val access: String,
        val provider: String,
        val oldHost: String,
        val newHost: String,
        /** Der Zugang war aus und geht an dasselbe Ziel wie vorher: er wird nur eingeschaltet (Kompass 01a25c56-84c1). */
        val turnedOn: Boolean = false,
        /** Das Ziel als Schema://host:port; danach gruppiert die Vorschau, auch wenn [newHost] verschieden aussieht. */
        val target: String = newHost,
    )

    /**
     * Audit B1, wie `KeyRoutes.NewDictationTargets` auf dem Desktop: Hosts, an die [after] Diktate schickt und der
     * Stand von [prefs] nicht — unabhaengig von Keys (ein spaeter eingegebener Key ginge auch dorthin) und aus den
     * gelesenen Werten, nicht aus der Vorschau-Liste (B17).
     *
     * Nachtrag N10 (n7): „Bekannt“ ist ein Host nur, wenn ein EINGESCHALTETER Zugang des Geraets ihn schon nutzt — ein
     * abgeschalteter Fallback (etwa aus einem frueheren Import) macht ihn nicht vertraut. Die neue Seite prueft alle
     * vier Zugaenge, auch abgeschaltete Fallbacks; ein Fallback, der abgeschaltet bleibt und sein Ziel nicht aendert,
     * ist kein neues Ziel (sonst warnte jeder Re-Import des eigenen Exports).
     */
    fun newTargets(prefs: Prefs, after: SyncSettings): List<NewTarget> {
        val before = listOf(
            SyncAccess(true, prefs.sttProviderId, prefs.apiBaseUrl, prefs.apiModel),
            SyncAccess(prefs.sttFallbackEnabled, prefs.sttFallbackProviderId, prefs.sttFallbackUrl, prefs.sttFallbackModel),
            SyncAccess(true, prefs.llmProviderId, prefs.llmUrl, prefs.llmModel),
            SyncAccess(prefs.llmFallbackEnabled, prefs.llmFallbackProviderId, prefs.llmFallbackUrl, prefs.llmFallbackModel),
        )
        val old = resolve(before[0], before[1], before[2], before[3]) { "" }
        val new = resolve(after.stt, after.sttFallback, after.llm, after.llmFallback) { "" }
        val enabledBefore = mapOf(STT to true, STT_FALLBACK to before[1].enabled, LLM to true, LLM_FALLBACK to before[3].enabled)
        val enabledAfter = mapOf(STT to true, STT_FALLBACK to after.sttFallback.enabled, LLM to true, LLM_FALLBACK to after.llmFallback.enabled)
        val known = old.filterKeys { enabledBefore.getValue(it) }.values.mapNotNull { origin(it.baseUrl) }.toSet()
        return new.mapNotNull { (name, access) ->
            val origin = origin(access.baseUrl) ?: return@mapNotNull null
            if (origin in known) return@mapNotNull null
            val unchangedOff = !enabledAfter.getValue(name) && origin == origin(old.getValue(name).baseUrl)
            if (unchangedOff) return@mapNotNull null
            val oldUrl = old.getValue(name).baseUrl
            var oldHost = ServerUrlCheck.displayHost(oldUrl)
            var newHost = ServerUrlCheck.displayHost(access.baseUrl)
            val oldOrigin = origin(oldUrl)
            // Gleicher Host, anderes Schema (https -> http): Schema und Port zeigen, auch wenn die Datei den Port
            // ausschreibt oder aendert (https://server.lan -> http://server.lan:80).
            if (oldOrigin != null && hostOf(oldOrigin) == hostOf(origin) && schemeOf(oldOrigin) != schemeOf(origin)) {
                oldHost = oldOrigin
                newHost = origin
            }
            val turnedOn = !enabledBefore.getValue(name) && enabledAfter.getValue(name) && oldOrigin == origin
            NewTarget(name, access.provider.name, oldHost, newHost, turnedOn, target = origin)
        }
    }

    /** Teile eines Ziels aus [origin] (Schema://host:port). */
    private fun schemeOf(origin: String) = origin.substringBefore("://")
    private fun hostOf(origin: String) = origin.substringAfter("://").substringBeforeLast(":")

    /** Die vier Zugaenge wie beim Diktat aufgeloest; [key] liefert je Name den Key (oder eine Marke). */
    private fun resolve(
        stt: SyncAccess,
        sttFallback: SyncAccess,
        llm: SyncAccess,
        llmFallback: SyncAccess,
        key: (String) -> String,
    ): Map<String, ApiAccess> {
        val sttAccess = AccessResolver.resolveStt(stt.providerId, stt.baseUrl, key(STT), stt.model)
        val llmAccess = AccessResolver.resolveLlm(sttAccess, llm.providerId, llm.baseUrl, key(LLM), llm.model)
        return linkedMapOf(
            STT to sttAccess,
            STT_FALLBACK to AccessResolver.resolveSttFallback(sttAccess, sttFallback.providerId, sttFallback.baseUrl, key(STT_FALLBACK), sttFallback.model),
            LLM to llmAccess,
            LLM_FALLBACK to AccessResolver.resolveLlmFallback(sttAccess, llmAccess, llmFallback.providerId, llmFallback.baseUrl, key(LLM_FALLBACK), llmFallback.model),
        )
    }

    /** Je Key-Name die Ziele. Statt der Keys laufen Marken durch den [AccessResolver]. */
    private fun routes(
        stored: Set<String>,
        stt: SyncAccess,
        sttFallback: SyncAccess,
        llm: SyncAccess,
        llmFallback: SyncAccess,
    ): Map<String, Set<String>> =
        resolve(stt, sttFallback, llm, llmFallback) { name -> if (name in stored) KEY_MARKER + name else "" }.values
            .filter { it.apiKey.startsWith(KEY_MARKER) }
            .groupBy({ it.apiKey.removePrefix(KEY_MARKER) }, ::target)
            .mapValues { it.value.toSet() }

    /** Ein anderer Anbieter ist immer ein neues Ziel (wie in der UI), sonst zaehlt der Host (wie auf dem Desktop). */
    private fun target(access: ApiAccess): String {
        val url = access.baseUrl.trim()
        return "${access.provider.id}|${origin(url) ?: url.lowercase()}"
    }

    /**
     * Schema, Host und Port in Kleinbuchstaben; ein ausgeschriebener Standard-Port (443 bzw. 80) zaehlt wie keiner
     * (Pruefrunde 1: sonst Fehlwarnung „api.openai.com → api.openai.com:443“). null = leer oder keine lesbare Adresse.
     */
    private fun origin(url: String): String? {
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
        val host = uri.host ?: return null
        val scheme = uri.scheme.orEmpty().lowercase()
        val port = when {
            uri.port != -1 -> uri.port
            scheme == "https" -> 443
            scheme == "http" -> 80
            else -> -1
        }
        return "$scheme://${host.lowercase()}:$port"
    }
}
