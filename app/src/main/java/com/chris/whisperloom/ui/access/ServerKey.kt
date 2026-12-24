package com.chris.whisperloom.ui.access

import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import com.chris.whisperloom.R
import com.chris.whisperloom.api.ApiAccess
import com.chris.whisperloom.api.Provider
import com.chris.whisperloom.api.ServerUrlCheck
import com.chris.whisperloom.ui.components.InfoCard
import com.chris.whisperloom.ui.state.PrefsState
import com.chris.whisperloom.ui.theme.loom

/**
 * Bindet den Key eines Zugangs an seinen Server (Schema, Host, Port), solange der Nutzer die Adresse aendert (Kompass
 * 01a2a7c1): Die Einstellungen speichern bei jedem Tastendruck, der alte Key ginge sonst an eine halb getippte oder
 * fremde Adresse. Zeigt die Adresse auf einen anderen Server, verlaesst der Key die Einstellungen und gilt dort erst nach
 * [confirm]; zurueck beim alten Server gilt er sofort wieder. Ein anderer Pfad auf demselben Server aendert nichts.
 *
 * Die Keys liegen nur in diesem Objekt (remember), nie im gespeicherten Zustand der Activity.
 *
 * @param address wirksame Adresse des Zugangs, auch wenn sie geerbt ist
 */
@Stable
class ServerKey(private val address: () -> String, private val key: () -> String, private val setKey: (String) -> Unit) {

    private val kept = mutableStateMapOf<String, String>()

    /** Server, zu dem der Key gehoert; null = noch keiner (Key vor der Adresse eingetragen): Er bindet sich beim Verlassen des Adressfelds. */
    private var home by mutableStateOf(if (key().isBlank()) null else serverOf(address()))

    /** Das Adressfeld hat den Fokus: Die Adresse kann halb getippt sein, die Modell-Liste laedt so lange nicht von selbst. */
    var typing by mutableStateOf(false)
        private set

    private var atFocus = ""

    /** Die Adresse, bevor der Nutzer zu tippen begann; nie eine halb getippte. */
    val settled: String get() = if (typing) atFocus else address()

    /** Fuers Adressfeld. */
    val modifier: Modifier = Modifier.onFocusChanged {
        if (typing && !it.isFocused && key().isNotBlank()) home = serverOf(address())
        if (!typing && it.isFocused) {
            atFocus = address()
            // Ein noch ungebundener Key gehoert zur Adresse, die inzwischen gilt (etwa von der Erkennung geerbt).
            if (home == null && key().isNotBlank()) home = serverOf(atFocus)
        }
        typing = it.isFocused
    }

    /** Server, dessen Key gerade zurueckgehalten wird; null = keiner. */
    val heldFor: String? get() = home?.takeIf { key().isBlank() && it in kept }

    /** Adresse aendern: [write] speichert sie. Nie steht dabei der alte Key neben der neuen Adresse. */
    fun changeAddress(write: () -> Unit) {
        val before = key()
        val from = home
        if (before.isNotBlank()) setKey("")
        write()
        val to = serverOf(address())
        if (before.isNotBlank() && (from == null || from == to)) {
            setKey(before) // noch an keinen Server gebunden, oder derselbe
            return
        }
        if (from != null && before.isNotBlank()) kept[from] = before
        val own = to?.let { kept[it] } ?: return
        home = to
        setKey(own)
    }

    /** Der Nutzer tippt einen Key: Er gehoert zur Adresse, die gerade dasteht. */
    fun changeKey(value: String) {
        val server = serverOf(address())
        server?.let { kept.remove(it) } // geloescht oder ersetzt: der alte kommt nicht wieder
        home = if (value.isBlank()) null else server
        setKey(value)
    }

    /** Bestaetigt: Der zurueckgehaltene Key gilt auch fuer die Adresse, die gerade dasteht. */
    fun confirm() {
        val value = heldFor?.let { kept[it] } ?: return
        home = serverOf(address())
        setKey(value)
    }

    /** Der Abschnitt zeigt diesen Anbieter wieder: Das Feld ist neu und hat keinen Fokus. */
    internal fun reopen() {
        typing = false
    }

    companion object {
        /** Schema, Host und Port; eine unlesbare Adresse ist ihr eigener Server, null = leer. */
        internal fun serverOf(url: String): String? = ServerUrlCheck.origin(url) ?: url.trim().lowercase().ifBlank { null }

        /** Fuer Anzeigen: ohne Standard-Port ("https://server.lan"). */
        internal fun display(server: String): String = when {
            server.startsWith("https://") -> server.removeSuffix(":443")
            server.startsWith("http://") -> server.removeSuffix(":80")
            else -> server
        }

        /**
         * Server, dessen Key [access] frueher geerbt haette: derselbe Anbieter in [donors] hat einen Key, aber eine andere
         * Adresse (Kompass 01a2a189, „nur beim selben Server“). null = hier fehlt deshalb kein Key.
         */
        internal fun keyElsewhere(access: ApiAccess, vararg donors: ApiAccess): String? =
            donors.firstOrNull { it.provider.id == access.provider.id && it.apiKey.isNotBlank() && serverOf(it.baseUrl) != serverOf(access.baseUrl) }
                ?.takeIf { access.apiKey.isBlank() }?.let { serverOf(it.baseUrl) }
    }
}

/** Ein [ServerKey] je Anbieter [providerId]: Nach dem Zurueckwechseln wartet ein zurueckgehaltener Key noch. */
@Composable
internal fun rememberServerKey(providerId: String, address: () -> String, key: () -> String, setKey: (String) -> Unit): ServerKey {
    val currentAddress by rememberUpdatedState(address)
    val currentKey by rememberUpdatedState(key)
    val currentSetKey by rememberUpdatedState(setKey)
    val all = remember { mutableMapOf<String, ServerKey>() }
    return remember(providerId) {
        all.getOrPut(providerId) { ServerKey({ currentAddress() }, { currentKey() }) { currentSetKey(it) } }.also { it.reopen() }
    }
}

/**
 * Zugaenge mit eigenem Key, aber ohne eigene Adresse nutzen die von [from]. Gehen sie nach [change] (neue Adresse oder
 * neuer Anbieter) an einen anderen Server als davor, bekommen sie [settled] fest eingetragen: Ihr Key bleibt bei
 * seinem Server. Verglichen wird mit dem Stand davor, nicht mit [settled]: Ein Zugang, der nur zufaellig dieselbe Adresse
 * hat (OpenAI, waehrend hier https://api.openai.com/v1 getippt wird), bewegt sich nicht und bleibt unberuehrt. Ein Feld,
 * das [change] selbst gefuellt oder geleert hat, bleibt, wie es ist.
 *
 * @return true = mindestens ein Zugang hat die bisherige Adresse bekommen; der Aufrufer sagt es dem Nutzer
 */
internal fun PrefsState.keepFollowersAt(settled: String, from: () -> ApiAccess, change: () -> Unit): Boolean {
    val old = from().baseUrl
    fun moved(access: ApiAccess) = ServerKey.serverOf(access.baseUrl) != ServerKey.serverOf(old)
    var kept = false
    fun keep(access: ApiAccess, setUrl: (String) -> Unit) {
        if (!moved(access)) return
        setUrl(settled)
        kept = true
    }
    val followers = buildList<() -> Unit> {
        if (settled.isBlank()) return@buildList
        if (sttFallbackUrl.isBlank() && sttFallbackKey.isNotBlank() && sttFallbackAccess().baseUrl == old) {
            add { keep(sttFallbackAccess()) { sttFallbackUrl = it } }
        }
        if (llmUseOwn && llmUrl.isBlank() && llmKey.isNotBlank() && llmAccess().baseUrl == old) {
            add { if (llmUseOwn && llmUrl.isBlank() && llmKey.isNotBlank()) keep(llmAccess()) { llmUrl = it } }
        }
        if (llmFallbackUrl.isBlank() && llmFallbackKey.isNotBlank() && llmFallbackAccess().baseUrl == old) {
            add { keep(llmFallbackAccess()) { llmFallbackUrl = it } }
        }
    }
    change()
    followers.forEach { it() }
    return kept
}

/**
 * Hinweise unter einem Key-Feld: Der Key wird zurueckgehalten, weil die Adresse auf einen anderen Server zeigt (Knopf zum
 * Bestaetigen, sobald die Adresse gueltig ist), oder er fehlt, weil der des Zugangs [elsewhere] nur an dessen Server geht.
 */
@Composable
internal fun ServerKeyNote(serverKey: ServerKey, address: String, provider: Provider, elsewhere: String? = null) {
    val held = serverKey.heldFor
    if (held == null && elsewhere != null && !provider.needsKey) {
        // Der Server braucht vielleicht gar keinen: kein Warnkasten.
        Text(
            stringResource(R.string.key_server_own, ServerKey.display(elsewhere)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    val text = when {
        held != null -> stringResource(R.string.key_server_held, ServerKey.display(held))
        elsewhere != null -> stringResource(R.string.key_server_own, ServerKey.display(elsewhere))
        else -> return
    }
    val focus = LocalFocusManager.current
    val valid = ServerUrlCheck.check(address, provider)?.severity != ServerUrlCheck.Severity.ERROR
    val target = ServerKey.serverOf(address)
    InfoCard(
        text = text,
        icon = R.drawable.ic_warning,
        container = MaterialTheme.loom.warningContainer,
        onContainer = MaterialTheme.loom.onWarningContainer,
        action = if (held == null || !valid || target == null) null else ({
            FilledTonalButton(
                onClick = {
                    serverKey.confirm()
                    focus.clearFocus() // die Adresse steht: Die Modell-Liste darf laden
                },
            ) {
                Text(stringResource(R.string.key_server_use, ServerKey.display(target)))
            }
        }),
    )
}
