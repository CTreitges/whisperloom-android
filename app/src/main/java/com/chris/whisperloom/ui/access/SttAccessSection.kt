package com.chris.whisperloom.ui.access

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.chris.whisperloom.R
import com.chris.whisperloom.Vocabulary
import com.chris.whisperloom.api.ModelKind
import com.chris.whisperloom.api.Provider
import com.chris.whisperloom.api.ProviderCatalog
import com.chris.whisperloom.api.ServerUrlCheck
import com.chris.whisperloom.ui.components.ApiKeyField
import com.chris.whisperloom.ui.components.SnackController
import com.chris.whisperloom.ui.components.LoomDropdown
import com.chris.whisperloom.ui.components.LoomIcon
import com.chris.whisperloom.ui.components.LoomPickerField
import com.chris.whisperloom.ui.components.modelLabel
import com.chris.whisperloom.ui.components.providerLabel
import com.chris.whisperloom.ui.components.providerShortName
import com.chris.whisperloom.ui.components.rememberRequiredField
import com.chris.whisperloom.ui.components.submitRequired
import com.chris.whisperloom.ui.state.LocalAppEnv

/**
 * Zugang zum Transkriptions-Dienst — identisch in Schritt 2a und E1 (Spec §2.2/§2.4):
 * Anbieter, Base-URL (Preset-Zeile bzw. Feld beim eigenen Server), API-Key, Modell,
 * "Wo bekomme ich einen Key?", "Zugang pruefen", Datenschutz-Zeile. Mit Pro "Modelle vom Server"
 * waehlt [ModelPickerSheet] das Modell aus der Liste des Anbieters.
 */
@Composable
fun SttAccessSection(snack: SnackController, showPrivacy: Boolean = true) {
    val prefs = LocalAppEnv.current.prefs
    val access = prefs.sttAccess()
    val provider = access.provider
    val providers = ProviderCatalog.sttProviders
    val labels = providers.associate { it.id to providerLabel(it) }
    var showKeySheet by rememberSaveable { mutableStateOf(false) }
    var showCustomModel by rememberSaveable { mutableStateOf(false) }
    var showPicker by rememberSaveable { mutableStateOf(false) }
    // Pflichtfelder (WA-FIXES R6): rot nach dem Verlassen oder beim Tipp auf „Zugang pruefen“.
    // Eigener Server: Adresse und Modell (kein Default, speaches/LocalAI lehnen ein leeres model ab);
    // Katalog-Anbieter: der Key.
    val urlField = rememberRequiredField()
    val keyField = rememberRequiredField()
    val modelField = rememberRequiredField()
    val urlMissing = provider.isCustom && prefs.apiBaseUrl.isBlank()
    val keyMissing = provider.needsKey && !provider.isCustom && prefs.apiKey.isBlank()
    val modelMissing = provider.isCustom && prefs.apiModel.isBlank()
    val urlError = urlField.error(urlMissing)
    val modelError = modelField.error(modelMissing)
    val modelSupport: @Composable () -> Unit = {
        Text(stringResource(if (modelError) R.string.fix_err_model_missing else R.string.model_custom_info))
    }
    val pro = prefs.serverModelsEnabled
    val server = rememberServerModels(access, ModelKind.STT)
    val serverKey = rememberServerKey(prefs.sttProviderId, { prefs.sttAccess().baseUrl }, { prefs.apiKey }) { prefs.apiKey = it }
    val focus = LocalFocusManager.current
    val res = LocalResources.current
    // Neue Adresse oder neuer Anbieter: Zugaenge, die beides hier erben, aber einen eigenen Key haben, bleiben beim alten Server.
    fun changeTarget(change: () -> Unit) {
        if (prefs.keepFollowersAt(serverKey.settled, prefs::sttAccess, change)) snack.show(res.getString(R.string.key_server_followers))
    }
    AutoLoadModels(
        server,
        ready = pro && !serverKey.typing && access.baseUrl.isNotBlank() && (!provider.needsKey || access.apiKey.isNotBlank()),
        apiKey = access.apiKey,
    ) { prefs.sttAccess() }

    // Adresse, Key und Modell je Anbieter, solange die Seite offen ist: Zurueckwechseln holt sie wieder. Bewusst nur
    // remember — ein Key gehoert nicht in den gespeicherten Zustand der Activity.
    val left = remember { mutableMapOf<String, Triple<String, String, String>>() }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LoomDropdown(
            label = stringResource(R.string.rec_provider),
            value = labels[provider.id] ?: provider.name,
            options = providers,
            optionLabel = { labels[it.id] ?: it.name },
            onSelect = { p ->
                if (p.id != prefs.sttProviderId) changeTarget {
                    left[prefs.sttProviderId] = Triple(prefs.apiBaseUrl, prefs.apiKey, prefs.apiModel)
                    val (url, key, model) = left[p.id] ?: Triple("", "", "")
                    // Kein Key darf an einen anderen Anbieter gehen (Kompass 01a2a153): zuerst weg, der neue zuletzt.
                    prefs.apiKey = ""
                    // Anbieter-Wechsel: Preset-URL und erstes Modell (leer = Anbieter-Default, wp2 §4).
                    prefs.sttProviderId = p.id
                    prefs.apiBaseUrl = url
                    prefs.apiModel = model
                    prefs.apiKey = key
                    // "Wie Erkennung": die Textmodelle gehoerten zum alten Anbieter.
                    if (!prefs.llmUseOwn) prefs.clearLlmModels()
                }
            },
            supportingText = if (!provider.isCustom) ({ CatalogUrlText(access.baseUrl, provider) }) else null,
        )

        if (provider.isCustom) {
            val problem = if (prefs.apiBaseUrl.isBlank()) null else ServerUrlCheck.check(prefs.apiBaseUrl, provider)
            OutlinedTextField(
                value = prefs.apiBaseUrl,
                onValueChange = { url -> changeTarget { serverKey.changeAddress { prefs.apiBaseUrl = url } } },
                modifier = Modifier.fillMaxWidth().then(urlField.modifier).then(serverKey.modifier),
                label = { Text(stringResource(R.string.rec_base_url)) },
                placeholder = { Text("https://server:8000/v1") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                isError = urlError || problem?.severity == ServerUrlCheck.Severity.ERROR,
                supportingText = {
                    Text(
                        when {
                            problem != null -> urlProblemText(problem)
                            urlError -> stringResource(R.string.fix_err_url_invalid)
                            else -> stringResource(R.string.rec_base_url_hint)
                        },
                    )
                },
            )
        }

        ApiKeyField(
            value = prefs.apiKey,
            onValueChange = serverKey::changeKey,
            modifier = keyField.modifier,
            optional = provider.isCustom,
            error = if (keyField.error(keyMissing)) stringResource(R.string.fix_err_key_missing) else null,
        )
        ServerKeyNote(serverKey, access.baseUrl, provider)

        if (pro) {
            LoomPickerField(
                label = stringResource(R.string.rec_model),
                value = modelLabel(access),
                onClick = { showPicker = true },
                isError = provider.isCustom && modelError,
                supportingText = if (provider.isCustom) modelSupport else null,
            )
            // Ohne Adresse nicht still gesperrt: der Tipp markiert das Adressfeld (WA-FIXES Runde 3).
            LoadModelsButton(server, validate = { focus.clearFocus(); submitRequired(urlField to urlMissing) }, snack = snack) { prefs.sttAccess() }
        } else if (provider.isCustom) {
            OutlinedTextField(
                value = prefs.apiModel,
                onValueChange = { prefs.apiModel = it },
                modifier = Modifier.fillMaxWidth().then(modelField.modifier),
                label = { Text(stringResource(R.string.rec_model)) },
                placeholder = { Text("whisper-1") },
                singleLine = true,
                // Kein Default beim eigenen Server: speaches/LocalAI lehnen ein leeres model mit 422 ab.
                // Rot erst nach dem Verlassen (WA-FIXES R6).
                isError = modelError,
                supportingText = modelSupport,
            )
        } else {
            LoomDropdown(
                label = stringResource(R.string.rec_model),
                value = modelLabel(access),
                options = provider.sttModels,
                optionLabel = { it.label },
                onSelect = { prefs.apiModel = it.id },
                extraOption = stringResource(R.string.rec_model_custom),
                onExtra = { showCustomModel = true },
            )
        }

        TextButton(onClick = { showKeySheet = true }) {
            LoomIcon(R.drawable.ic_help, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.rec_key_where))
        }

        TestAccessRow(
            label = stringResource(R.string.rec_test),
            // Der Tipp nimmt dem Adressfeld den Fokus nicht: verlassen, damit sich ein neuer Key an diese Adresse bindet.
            validate = {
                focus.clearFocus()
                submitRequired(urlField to urlMissing, keyField to keyMissing, modelField to modelMissing)
            },
        ) {
            AccessTest.stt(prefs.sttAccess(), Vocabulary.prompt(Vocabulary.entries(prefs.apiPrompt)).text, prefs.language)
        }

        if (showPrivacy) PrivacyLine(stringResource(R.string.rec_privacy_online, providerShortName(provider)))
    }

    if (showKeySheet) KeySheet(providers, snack) { showKeySheet = false }
    if (showPicker) {
        ModelPickerSheet(
            recommended = provider.sttModels,
            server = server.entry,
            selected = access.model,
            onSelect = { prefs.apiModel = it },
            onCustom = {
                showPicker = false
                showCustomModel = true
            },
            onDismiss = {
                showPicker = false
                modelField.leave()
            },
            checkListed = provider.id != ProviderCatalog.ELEVENLABS_ID,
        )
    }
    if (showCustomModel) {
        CustomModelSheet(
            placeholder = "whisper-1",
            // Nicht im Katalog = eigene ID (auch mit abgeleiteten Flags) -> zum Bearbeiten vorbelegen.
            initial = if (provider.sttModel(access.model) == null) access.model else "",
            onApply = { prefs.apiModel = it },
            onDismiss = { showCustomModel = false },
        )
    }
}

/** bodySmall-Zeile mit ic_privacy_tip 16 dp (Spec §2.4). */
@Composable
fun PrivacyLine(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LoomIcon(R.drawable.ic_privacy_tip, null, Modifier.size(16.dp), MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Klartext zu ServerUrlCheck-Problemen (Spec §6.1 err_url_*). */
@Composable
fun urlProblemText(problem: ServerUrlCheck.Problem): String = when (problem.message) {
    // Als Anweisung, was einzutragen ist (WA-FIXES R6), statt „Ungültige URL“.
    ServerUrlCheck.MSG_INVALID, ServerUrlCheck.MSG_NO_HOST, ServerUrlCheck.MSG_SCHEME -> stringResource(R.string.fix_err_url_invalid)
    ServerUrlCheck.MSG_HTTPS_REQUIRED -> stringResource(R.string.err_url_https_required)
    ServerUrlCheck.MSG_PUBLIC_HTTP -> stringResource(R.string.err_url_cleartext_public)
    ServerUrlCheck.MSG_V1 -> stringResource(R.string.err_url_v1)
    ServerUrlCheck.MSG_USER_INFO -> stringResource(R.string.sec_err_url_user_info)
    else -> problem.message
}

/**
 * Hilfstext unter einem Anbieter mit fester Adresse (Audit B1): normal die Adresse; kommt sie nicht aus dem Katalog
 * (etwa nach einem Import), deutlich „Eigener Server: <host>“, eine Adresse mit Benutzerteil als Fehler.
 */
@Composable
fun CatalogUrlText(baseUrl: String, provider: Provider) {
    val problem = ServerUrlCheck.check(baseUrl, provider)?.takeIf { it.severity == ServerUrlCheck.Severity.ERROR }
    val foreign = ServerUrlCheck.foreignHost(baseUrl, provider)
    when {
        problem != null -> Text(urlProblemText(problem), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
        foreign != null -> Text(stringResource(R.string.sec_foreign_server, foreign), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
        else -> Text(baseUrl)
    }
}
