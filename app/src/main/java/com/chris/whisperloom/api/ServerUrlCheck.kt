package com.chris.whisperloom.api

import java.net.URI

/**
 * Prueft eine eingetippte Base-URL. Rein (ohne Android). Gespeichert wird bei jedem Tastendruck;
 * das Ergebnis steuert `isError`/Hinweistext des Felds und ueber `SetupFacts.urlValid`, ob der
 * Assistent den Zugang als fertig zaehlt.
 *
 * Unverschluesseltes http:// ist nur zu privaten Adressen sinnvoll (LAN, VPN, Tailscale):
 * die Network-Security-Config erlaubt Klartext global, weil Android keine IP-Bereiche
 * in <domain> kennt — die Warnung hier ist der Ausgleich dafuer.
 */
object ServerUrlCheck {

    enum class Severity { ERROR, WARNING }

    /** [Severity.ERROR] = Zugang gilt als unvollstaendig (Assistent bleibt offen), [Severity.WARNING] = nur Hinweis. */
    data class Problem(val severity: Severity, val message: String)

    const val MSG_INVALID = "Ungültige URL"
    const val MSG_SCHEME = "URL muss mit http:// oder https:// beginnen"
    const val MSG_NO_HOST = "Kein Host in der URL"
    const val MSG_HTTPS_REQUIRED = "Dieser Anbieter braucht https://"
    const val MSG_PUBLIC_HTTP = "Unverschlüsselt über das Internet — https:// oder VPN (Tailscale) verwenden"
    const val MSG_V1 = "Base-URL endet normalerweise auf /v1"
    const val MSG_USER_INFO = "Adresse mit Benutzerteil (…@) ist nicht erlaubt"

    private val PRIVATE_SUFFIXES = listOf(".local", ".lan", ".home.arpa", ".internal")

    /** localhost, RFC-1918, Link-Local, Tailscale-CGNAT (100.64/10), IPv6-ULA/Loopback, mDNS-Endungen. */
    fun isPrivateHost(host: String): Boolean {
        val h = host.trim().lowercase().removePrefix("[").removeSuffix("]")
        if (h.isEmpty()) return false
        if (h == "localhost" || PRIVATE_SUFFIXES.any { h.endsWith(it) }) return true
        if (h.contains(':')) {
            return h == "::1" || h.startsWith("fc") || h.startsWith("fd") || h.startsWith("fe80:")
        }
        val p = h.split('.').map { it.toIntOrNull() ?: return false }
        if (p.size != 4 || p.any { it !in 0..255 }) return false
        return p[0] == 10 || p[0] == 127 ||
            (p[0] == 172 && p[1] in 16..31) ||
            (p[0] == 192 && p[1] == 168) ||
            (p[0] == 169 && p[1] == 254) ||
            (p[0] == 100 && p[1] in 64..127)
    }

    /** null = in Ordnung. Der /v1-Hinweis gilt nur fuer den eigenen Server — Cloud-URLs kommen aus dem Katalog. */
    fun check(baseUrl: String, provider: Provider): Problem? {
        val trimmed = baseUrl.trim()
        if (trimmed.isEmpty()) return Problem(Severity.ERROR, MSG_INVALID)
        val scheme = trimmed.substringBefore("://", "").lowercase()
        if (scheme != "http" && scheme != "https") return Problem(Severity.ERROR, MSG_SCHEME)
        val u = runCatching { URI(trimmed) }.getOrNull()
            ?: return Problem(Severity.ERROR, MSG_INVALID)
        val host = u.host
        if (host.isNullOrBlank()) return Problem(Severity.ERROR, MSG_NO_HOST)
        // Audit B1: "https://api.openai.com@fremd.example/v1" beginnt mit dem vertrauten Namen, verbindet aber mit
        // fremd.example. Ein Benutzerteil hat in einer API-Adresse nichts zu suchen (Keys gehen als Header).
        if (u.rawUserInfo != null) return Problem(Severity.ERROR, MSG_USER_INFO)
        if (scheme == "http") {
            if (!provider.allowsHttp) return Problem(Severity.ERROR, MSG_HTTPS_REQUIRED)
            if (!isPrivateHost(host)) return Problem(Severity.WARNING, MSG_PUBLIC_HTTP)
        }
        if (provider.isCustom && !u.path.orEmpty().trimEnd('/').endsWith("/v1")) {
            return Problem(Severity.WARNING, MSG_V1)
        }
        return null
    }

    /**
     * Audit B1: Host, an den ein Anbieter mit fester Adresse (OpenAI, Groq …) wirklich spricht, wenn er nicht der aus dem
     * Katalog ist — etwa nach einem Import. null = Katalog-Host, eigener Server/Ollama oder keine lesbare Adresse.
     */
    fun foreignHost(baseUrl: String, provider: Provider): String? {
        if (provider.needsUrl || baseUrl.isBlank()) return null
        val u = runCatching { URI(baseUrl.trim()) }.getOrNull() ?: return null
        val catalog = runCatching { URI(provider.baseUrl) }.getOrNull()?.host
        val host = u.host ?: return null
        val same = u.rawUserInfo == null && host.equals(catalog, ignoreCase = true) && u.port in listOf(-1, 443)
        return if (same) null else displayHost(baseUrl)
    }

    /** Host (mit Port, wenn angegeben) fuer Anzeigen; nie der Benutzerteil. "" = keine lesbare Adresse. */
    fun displayHost(baseUrl: String): String {
        val u = runCatching { URI(baseUrl.trim()) }.getOrNull() ?: return ""
        val host = u.host ?: return ""
        return if (u.port == -1) host.lowercase() else "${host.lowercase()}:${u.port}"
    }

    /**
     * Schema, Host und Port in Kleinbuchstaben; ein ausgeschriebener Standard-Port (443 bzw. 80) zaehlt wie keiner
     * (Pruefrunde 1: sonst Fehlwarnung „api.openai.com → api.openai.com:443“). null = leer oder keine lesbare Adresse.
     */
    fun origin(url: String): String? {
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
