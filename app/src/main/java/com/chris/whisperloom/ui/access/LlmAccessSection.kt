package com.chris.whisperloom.ui.access

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.chris.whisperloom.Engine
import com.chris.whisperloom.ModelCache
import com.chris.whisperloom.OfflineRefineRule
import com.chris.whisperloom.R
import com.chris.whisperloom.RefineMode
import com.chris.whisperloom.api.AccessResolver
import com.chris.whisperloom.api.ModelKind
import com.chris.whisperloom.api.Provider
import com.chris.whisperloom.api.ProviderCatalog
import com.chris.whisperloom.api.RefineBlock
import com.chris.whisperloom.api.ServerUrlCheck
import com.chris.whisperloom.ui.components.ApiKeyField
import com.chris.whisperloom.ui.components.InfoCard
import com.chris.whisperloom.ui.components.SnackController
import com.chris.whisperloom.ui.components.SwitchRow
import com.chris.whisperloom.ui.components.LoomDropdown
import com.chris.whisperloom.ui.components.LoomIcon
import com.chris.whisperloom.ui.components.LoomPickerField
import com.chris.whisperloom.ui.components.modelLabel
import com.chris.whisperloom.ui.components.providerLabel
import com.chris.whisperloom.ui.components.providerShortName
import com.chris.whisperloom.ui.components.rememberRequiredField
import com.chris.whisperloom.ui.components.submitRequired
import com.chris.whisperloom.ui.models.offlineRule
import com.chris.whisperloom.ui.state.LocalAppEnv
import com.chris.whisperloom.ui.theme.loom

/**
 * Karte "Online-Zugang fuer die Textverbesserung" (E2, Spec §2.5): Schalter, eigener Anbieter, Test. Ein
 * Modell gibt es hier seit 3.9.1 nur noch ohne Katalog (eigener Server, Ollama lokal) — sonst waehlt es
 * jede Stufe. Ollama laedt seine Modelle immer vom Server; mit Pro "Modelle vom Server" jeder Anbieter
 * ([ModelPickerSheet]).
 */
@Composable
fun LlmAccessSection(snack: SnackController) {
    val prefs = LocalAppEnv.current.prefs
    val status = LocalAppEnv.current.status
    val stt = prefs.sttAccess()
    val llm = prefs.llmAccess()
    val provider = llm.provider
    val useOwn = prefs.llmUseOwn
    val offlineWithoutOwn = prefs.engine == Engine.OFFLINE && !useOwn
    // ElevenLabs hat keinen Chat — "wie Erkennung" hiesse dort: keine Textverbesserung. Together
    // und DeepInfra koennen Chat, nur ohne Katalog-Modell: dort bleibt das freie Modellfeld.
    val noChatWithoutOwn = !useOwn && llm.refineBlock == RefineBlock.NO_CHAT
    val noLlmWithoutOwn = offlineWithoutOwn || noChatWithoutOwn
    val providers = ProviderCatalog.llmProviders
    val labels = providers.associate { it.id to providerLabel(it) }
    var showKeySheet by rememberSaveable { mutableStateOf(false) }
    var showCustomModel by rememberSaveable { mutableStateOf(false) }
    var showPicker by rememberSaveable { mutableStateOf(false) }
    // Anbieter mit Katalog: das Modell waehlt seit 3.9.1 jede Stufe ("Standard" = Empfehlung je Stufe) —
    // hier gibt es keins mehr. Ohne Katalog (eigener Server, Ollama lokal, Together/DeepInfra "wie
    // Erkennung") ist das Modell des Zugangs Pflicht und der Standard aller Stufen.
    val catalog = provider.llmModels.isNotEmpty()
    // Pflichtfelder (WA-FIXES R6): rot nach dem Verlassen oder beim Tipp auf „Zugang pruefen“, nicht
    // schon beim Oeffnen. Adresse und Key nur im eigenen Zugang (sonst gelten die der Erkennung).
    val urlField = rememberRequiredField()
    val keyField = rememberRequiredField()
    val modelField = rememberRequiredField()
    val urlMissing = useOwn && provider.needsUrl && prefs.llmUrl.isBlank()
    val keyMissing = useOwn && provider.needsKey && prefs.llmKey.isBlank()
    val modelMissing = !noLlmWithoutOwn && !catalog && llm.model.isBlank()
    val urlError = urlField.error(urlMissing)
    val modelError = modelField.error(modelMissing)
    val modelSupport: @Composable () -> Unit = {
        Text(stringResource(if (modelError) R.string.fix_err_model_missing else R.string.text_llm_model_all))
    }
    val pro = prefs.serverModelsEnabled
    // Modelle vom Server (Cache je Anbieter und Adresse); Anbieter- oder Adresswechsel = andere Liste.
    val server = rememberServerModels(llm, ModelKind.LLM)
    // Together/DeepInfra "wie Erkennung": ihre Liste taugt nur fuer die Erkennung (ModelLists) —
    // also kein Picker, sondern das freie Feld wie ohne Pro.
    val pickable = pro && provider.hasLlm
    // "Wie Erkennung" ohne Adresse der Erkennung: hier gibt es kein Feld dafuer, also auch keinen Knopf.
    val loadable = !noLlmWithoutOwn && (pickable || provider.isOllama) && (useOwn || llm.baseUrl.isNotBlank())
    val modelValue = if (llm.model.isBlank()) "" else modelLabel(llm)

    // Lokal gibt es kein Default-Modell: das erste gefundene uebernehmen.
    val takeFirst: (ModelCache.Entry) -> Unit = { e ->
        if (provider.isOllama && e.models.isNotEmpty() && prefs.llmModel.isBlank() && provider.llmModels.isEmpty()) {
            prefs.llmModel = e.models.first().id
        }
    }
    // Zugang steht (Adresse da, bei Bedarf der Key): Liste still nachladen — Ollama bei jedem
    // Oeffnen wie bisher, damit das Auswahlfeld sofort die Server-Modelle zeigt; mit Pro jeder
    // andere Anbieter, wenn die Liste fehlt oder aelter als ein Tag ist.
    val serverKey = rememberServerKey(prefs.llmProviderId, { prefs.llmAccess().baseUrl }, { prefs.llmKey }) { prefs.llmKey = it }
    val focus = LocalFocusManager.current
    val res = LocalResources.current
    // Neue Adresse oder neuer Anbieter: Zugaenge, die beides hier erben, aber einen eigenen Key haben, bleiben beim alten Server.
    fun changeTarget(change: () -> Unit) {
        if (prefs.keepFollowersAt(serverKey.settled, prefs::llmAccess, change)) snack.show(res.getString(R.string.key_server_followers))
    }
    AutoLoadModels(
        server,
        ready = loadable && !serverKey.typing && llm.baseUrl.isNotBlank() && (!provider.needsKey || llm.apiKey.isNotBlank()),
        apiKey = llm.apiKey,
        always = provider.isOllama,
        onLoaded = takeFirst,
    ) { prefs.llmAccess() }

    // Eigener Zugang: den Erkennungs-Anbieter uebernehmen, wenn er Textmodelle hat, sonst OpenAI.
    // Alte Felder leeren wie beim Anbieterwechsel: sonst ginge nach aus/an z. B. die Ollama-Adresse
    // mit dem Groq-Key (oder der ollama.com-Key an Groq) raus — Review 3.5.0, HOCH. Die Modelle
    // (Zugang und Stufen) gehoeren zum alten Anbieter.
    fun switchToOwn() {
        prefs.llmProviderId = if (stt.provider.hasLlm) stt.provider.id else ProviderCatalog.OPENAI_ID
        prefs.llmUrl = ""
        prefs.llmKey = ""
        prefs.clearLlmModels()
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SwitchRow(
            headline = stringResource(R.string.text_own_access),
            supporting = when {
                useOwn -> stringResource(R.string.text_own_access_on)
                // Offline bekommt der Zugang der Erkennung nie Text (RefineBlock.OFFLINE) — nicht "Nutzt …".
                offlineWithoutOwn -> stringResource(R.string.text_own_access_off_offline)
                else -> stringResource(R.string.text_own_access_off, providerShortName(stt.provider))
            },
            checked = useOwn,
            onCheckedChange = { on ->
                if (on) {
                    switchToOwn()
                } else changeTarget {
                    prefs.llmProviderId = AccessResolver.LLM_SAME
                    prefs.clearLlmModels()
                }
            },
        )

        AnimatedVisibility(visible = useOwn) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                LoomDropdown(
                    label = stringResource(R.string.text_llm_provider),
                    value = labels[provider.id] ?: provider.name,
                    options = providers,
                    optionLabel = { labels[it.id] ?: it.name },
                    onSelect = { p ->
                        if (p.id != prefs.llmProviderId) changeTarget {
                            // Kein Key darf versehentlich an einen anderen Anbieter gehen.
                            prefs.llmProviderId = p.id
                            prefs.llmUrl = ""
                            prefs.llmKey = ""
                            prefs.clearLlmModels()
                        }
                    },
                    supportingText = if (!provider.needsUrl) ({ CatalogUrlText(llm.baseUrl, provider) }) else null,
                )
                if (provider.needsUrl) {
                    val problem = if (prefs.llmUrl.isBlank()) null else ServerUrlCheck.check(prefs.llmUrl, provider)
                    OutlinedTextField(
                        value = prefs.llmUrl,
                        onValueChange = { url -> changeTarget { serverKey.changeAddress { prefs.llmUrl = url } } },
                        modifier = Modifier.fillMaxWidth().then(urlField.modifier).then(serverKey.modifier),
                        label = { Text(stringResource(if (provider.isOllama) R.string.text_ollama_url else R.string.rec_base_url)) },
                        placeholder = { Text(if (provider.isOllama) "http://homeserver:11434" else "http://server:11434/v1") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                        // Leer = Pflichtfeld offen: ohne URL ginge die Anfrage an "/chat/completions".
                        isError = urlError || problem?.severity == ServerUrlCheck.Severity.ERROR,
                        supportingText = {
                            Text(
                                when {
                                    problem != null -> urlProblemText(problem)
                                    urlError -> stringResource(R.string.fix_err_url_invalid)
                                    provider.isOllama -> stringResource(R.string.text_ollama_url_hint)
                                    else -> stringResource(R.string.rec_base_url_hint)
                                },
                            )
                        },
                    )
                }
                ApiKeyField(
                    value = prefs.llmKey,
                    onValueChange = serverKey::changeKey,
                    modifier = keyField.modifier,
                    optional = !provider.needsKey,
                    error = if (keyField.error(keyMissing)) stringResource(R.string.fix_err_key_missing) else null,
                )
                ServerKeyNote(serverKey, llm.baseUrl, provider, elsewhere = ServerKey.keyElsewhere(llm, stt))
                ProviderNote(provider)
                TextButton(onClick = { showKeySheet = true }) {
                    LoomIcon(R.drawable.ic_help, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.rec_key_where))
                }
            }
        }

        when {
            offlineWithoutOwn -> OfflineAccessNote(offlineRule(prefs, status)) { switchToOwn() }
            noChatWithoutOwn -> InfoCard(
                text = stringResource(R.string.text_no_llm, providerShortName(stt.provider)),
                icon = R.drawable.ic_warning,
                container = MaterialTheme.loom.warningContainer,
                onContainer = MaterialTheme.loom.onWarningContainer,
                action = {
                    FilledTonalButton(onClick = { switchToOwn() }) { Text(stringResource(R.string.text_add_access)) }
                },
            )
            // Katalog: das Modell steht auf den Seiten der Stufen (Uebersicht "Modell je Stufe" darunter).
            catalog -> Unit
            pickable -> LoomPickerField(
                label = stringResource(R.string.text_llm_model),
                value = modelValue,
                onClick = { showPicker = true },
                isError = modelError,
                supportingText = modelSupport,
            )
            provider.isOllama && server.ids.isNotEmpty() -> LoomDropdown(
                label = stringResource(R.string.text_llm_model),
                value = modelValue,
                options = server.ids,
                optionLabel = { it },
                onSelect = { prefs.llmModel = it },
                extraOption = stringResource(R.string.text_model_custom),
                onExtra = { showCustomModel = true },
                supportingText = modelSupport,
            )
            else -> OutlinedTextField(
                value = prefs.llmModel,
                onValueChange = { prefs.llmModel = it },
                modifier = Modifier.fillMaxWidth().then(modelField.modifier),
                label = { Text(stringResource(R.string.text_llm_model)) },
                placeholder = { Text(stringResource(R.string.text_llm_model_placeholder)) },
                singleLine = true,
                isError = modelError,
                supportingText = modelSupport,
            )
        }

        if (loadable) {
            // Ohne Pro nur Ollama, mit Knopftext wie bisher.
            // Ohne Adresse nicht still gesperrt: der Tipp markiert das Adressfeld (WA-FIXES Runde 3).
            LoadModelsButton(
                server,
                validate = { focus.clearFocus(); submitRequired(urlField to urlMissing) },
                snack = snack,
                label = if (pro) R.string.models_refresh else R.string.text_ollama_load_models,
                icon = if (pro) R.drawable.ic_refresh else R.drawable.ic_download_for_offline,
                noneText = if (provider.isOllama) R.string.text_ollama_no_models else R.string.models_none,
                onLoaded = takeFirst,
            ) { prefs.llmAccess() }
        }

        // Ohne Modell (eigener Server, Together/DeepInfra "wie Erkennung") ginge die Pruefung ins Leere:
        // der Knopf bleibt aktiv und markiert das leere Feld mit Anweisung, statt still gesperrt zu sein
        // (WA-FIXES R6). Gesperrt nur, wo es gar keinen Textzugang gibt (Offline, ElevenLabs).
        TestAccessRow(
            label = stringResource(R.string.text_test),
            enabled = !noLlmWithoutOwn && llm.refineBlock.let { it == null || it == RefineBlock.NO_MODEL },
            validate = {
                focus.clearFocus()
                submitRequired(urlField to urlMissing, keyField to keyMissing, modelField to modelMissing)
            },
        ) {
            AccessTest.llm(prefs.llmAccess(), prefs.language, prefs.prefs.modelCache::rememberNoTemperature)
        }
    }

    if (showKeySheet) KeySheet(providers, snack) { showKeySheet = false }
    if (showPicker) {
        ModelPickerSheet(
            recommended = provider.llmModels,
            server = server.entry,
            selected = prefs.llmModel.trim(),
            onSelect = { prefs.llmModel = it },
            onCustom = {
                showPicker = false
                showCustomModel = true
            },
            onDismiss = {
                showPicker = false
                modelField.leave()
            },
        )
    }
    if (showCustomModel) {
        CustomModelSheet(
            placeholder = stringResource(R.string.text_llm_model_placeholder),
            initial = if (provider.llmModel(llm.model) == null) llm.model else "",
            onApply = { prefs.llmModel = it },
            onDismiss = { showCustomModel = false },
        )
    }
}

/** Name der Empfehlung des Anbieters fuer die Stufe von [mode] ("Claude Haiku 5.5"). */
internal fun recommendedLabel(provider: Provider, mode: RefineMode): String =
    provider.recommendedLlmModel(mode).let { id -> provider.llmModel(id)?.label ?: id }

/**
 * Offline ohne eigenen Zugang: was bei Offline-Erkennung mit dem Text passiert, je nach Regel
 * (Spec §4). "Lokal" fragt den Online-Zugang offline nie — dort ist nichts zu tun, also kein Knopf.
 */
@Composable
private fun OfflineAccessNote(rule: OfflineRefineRule, onAddAccess: () -> Unit) {
    val loom = MaterialTheme.loom
    val add: @Composable () -> Unit = {
        FilledTonalButton(onClick = onAddAccess) { Text(stringResource(R.string.text_add_access)) }
    }
    when (rule) {
        OfflineRefineRule.LOCAL -> InfoCard(stringResource(R.string.text_access_offline_local))
        OfflineRefineRule.ONLINE_LOCAL -> InfoCard(stringResource(R.string.text_access_offline_online_local), action = add)
        OfflineRefineRule.SKIP -> InfoCard(
            text = stringResource(R.string.text_access_offline_skip),
            icon = R.drawable.ic_warning,
            container = loom.warningContainer,
            onContainer = loom.onWarningContainer,
            action = add,
        )
    }
}

/** Hinweis-Chips zu Gemini (Training), DeepSeek (China), Anthropic (Kompatibilitaetsschicht). */
@Composable
private fun ProviderNote(provider: Provider) {
    val loom = MaterialTheme.loom
    when (provider.id) {
        "gemini" -> InfoCard(stringResource(R.string.text_gemini_warning), icon = R.drawable.ic_warning, container = loom.warningContainer, onContainer = loom.onWarningContainer)
        "deepseek" -> InfoCard(stringResource(R.string.text_deepseek_warning), icon = R.drawable.ic_warning, container = loom.warningContainer, onContainer = loom.onWarningContainer)
        "anthropic" -> InfoCard(stringResource(R.string.text_anthropic_note))
        ProviderCatalog.OLLAMA_ID -> InfoCard(stringResource(R.string.text_ollama_local_note))
        ProviderCatalog.OLLAMA_CLOUD_ID -> InfoCard(stringResource(R.string.text_ollama_cloud_note))
    }
}
