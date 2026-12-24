package com.chris.whisperloom.ui.access

import com.chris.whisperloom.api.AccessResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** [ServerKey]: Der Key bleibt bei Schema, Host und Port, fuer die er eingetragen wurde (Kompass 01a2a7c1). */
class ServerKeyTest {

    private var url = ""
    private var key = ""
    private val seen = mutableListOf<Pair<String, String>>()

    private fun serverKey(url: String, key: String): ServerKey {
        this.url = url
        this.key = key
        return ServerKey({ this.url }, { this.key }) { this.key = it; seen += this.url to it }
    }

    private fun ServerKey.type(value: String) = changeAddress { url = value; seen += url to key }

    /** Zeichen fuer Zeichen von [url] zu [target], wie beim Tippen: erst loeschen, dann schreiben. */
    private fun ServerKey.retype(target: String) {
        val common = url.commonPrefixWith(target).length
        while (url.length > common) type(url.dropLast(1))
        while (url.length < target.length) type(target.take(url.length + 1))
    }

    @Test fun derAlteKeyStehtNieNebenEinemAnderenServer() {
        val k = serverKey("https://whisper.firma.com/v1", "attrappe-a")
        k.retype("https://whisper.firma.co/v1")
        assertEquals("", key)
        assertEquals("https://whisper.firma.com:443", k.heldFor)
        k.retype("http://whisper.firma.com/v1")
        assertEquals("anderes Schema", "", key)
        k.retype("https://whisper.firma.com:8443/v1")
        assertEquals("anderer Port", "", key)
        val fremd = seen.filter { (u, value) -> value.isNotEmpty() && ServerKey.serverOf(u) != "https://whisper.firma.com:443" }
        assertEquals("kein Zwischenstand", emptyList<Pair<String, String>>(), fremd)
    }

    @Test fun zurueckBeimAltenServerGiltDerKeyWieder() {
        val k = serverKey("https://a.lan/v1", "attrappe-a")
        k.retype("https://b.lan/v1")
        k.retype("https://a.lan/v1")
        assertEquals("attrappe-a", key)
        assertNull(k.heldFor)
    }

    @Test fun andererPfadUndStandardPortSindDerselbeServer() {
        val k = serverKey("https://a.lan", "attrappe-a")
        k.type("https://a.lan/v1")
        assertEquals("attrappe-a", key)
        k.type("https://A.lan:443/v1/")
        assertEquals("attrappe-a", key)
        assertNull(k.heldFor)
    }

    @Test fun bestaetigenGiltNurFuerDieGezeigteAdresse() {
        val k = serverKey("https://a.lan/v1", "attrappe-a")
        k.type("https://b.lan/v1")
        k.confirm()
        assertEquals("attrappe-a", key)
        assertNull(k.heldFor)
        k.type("https://c.lan/v1")
        assertEquals("", key)
        assertEquals("https://b.lan:443", k.heldFor)
    }

    @Test fun jederServerBehaeltSeinenKey() {
        val k = serverKey("https://a.lan/v1", "attrappe-a")
        k.type("https://b.lan/v1")
        k.changeKey("attrappe-b")
        assertNull("eigener Key eingetragen", k.heldFor)
        k.type("https://a.lan/v1")
        assertEquals("attrappe-a", key)
        k.type("https://b.lan/v1")
        assertEquals("attrappe-b", key)
    }

    @Test fun geloeschterKeyKommtNichtZurueck() {
        val k = serverKey("https://a.lan/v1", "attrappe-a")
        k.type("https://b.lan/v1")
        k.type("https://a.lan/v1")
        k.changeKey("")
        assertNull(k.heldFor)
        k.type("https://b.lan/v1")
        k.type("https://a.lan/v1")
        assertEquals("", key)
    }

    /** Ersetzt, dann Anbieter gewechselt und zurueck (Adresse und Key leer): Der alte Key darf nicht wieder erscheinen. */
    @Test fun ersetzterKeyKommtNichtZurueck() {
        val k = serverKey("https://a.lan/v1", "attrappe-alt")
        k.type("https://b.lan/v1")
        k.type("https://a.lan/v1")
        k.changeKey("attrappe-neu")
        url = ""
        key = ""
        k.type("https://a.lan/v1")
        assertEquals("", key)
    }

    /** Neueinrichtung: erst der Key, dann die Adresse. Der Key gehoert noch keinem Server und bleibt beim Tippen stehen. */
    @Test fun keyVorDerAdresseBleibtBeimTippen() {
        val k = serverKey("", "")
        k.changeKey("attrappe-a")
        k.retype("https://a.lan/v1")
        assertEquals("attrappe-a", key)
        assertNull(k.heldFor)
    }

    @Test fun geleerteUndUnlesbareAdresseIstEinAndererServer() {
        val k = serverKey("http://mein_server:8000/v1", "attrappe-a") // Unterstrich: java.net.URI liest keinen Host
        k.type("http://mein_server.fremd.example:8000/v1")
        assertEquals("", key)
        k.type("")
        assertEquals("", key)
        k.type("http://mein_server:8000/v1")
        assertEquals("attrappe-a", key)
    }

    // --- Kompass 01a2a189: fester Anbieter mit eigener Adresse, "nur beim selben Server" -----------------

    private val proxy = AccessResolver.resolveStt("openai", "https://proxy.firma.example/v1", "attrappe-stt", "")

    @Test fun festerAnbieterErbtDenKeyNurBeimSelbenServer() {
        val direkt = AccessResolver.resolveLlm(proxy, "openai", "https://api.openai.com/v1", "", "")
        assertEquals("", direkt.apiKey)
        assertEquals("https://proxy.firma.example:443", ServerKey.keyElsewhere(direkt, proxy))
        val gleich = AccessResolver.resolveLlm(proxy, "openai", "https://proxy.firma.example/openai/v1", "", "")
        assertEquals("attrappe-stt", gleich.apiKey)
        assertNull(ServerKey.keyElsewhere(gleich, proxy))
    }

    @Test fun ersatzZugaengeErbenNurBeimSelbenServer() {
        val stt = AccessResolver.resolveSttFallback(proxy, "openai", "https://api.openai.com/v1", "", "")
        assertEquals("", stt.apiKey)
        assertEquals("https://proxy.firma.example:443", ServerKey.keyElsewhere(stt, proxy))
        val llm = AccessResolver.resolveLlm(proxy, "same", "", "", "")
        val text = AccessResolver.resolveLlmFallback(proxy, llm, "openai", "https://api.openai.com/v1", "", "")
        assertEquals("", text.apiKey)
        assertEquals("https://proxy.firma.example:443", ServerKey.keyElsewhere(text, llm, proxy))
    }

    @Test fun keinHinweisBeiAnderemAnbieterOderEigenemKey() {
        val groq = AccessResolver.resolveLlm(proxy, "groq", "", "", "")
        assertNull(ServerKey.keyElsewhere(groq, proxy))
        val eigener = AccessResolver.resolveLlm(proxy, "openai", "https://api.openai.com/v1", "attrappe-llm", "")
        assertNull(ServerKey.keyElsewhere(eigener, proxy))
    }

    @Test fun anzeigeOhneStandardPort() {
        assertEquals("https://a.lan", ServerKey.display("https://a.lan:443"))
        assertEquals("http://a.lan", ServerKey.display("http://a.lan:80"))
        assertEquals("http://a.lan:443", ServerKey.display("http://a.lan:443"))
        assertEquals("https://a.lan:8443", ServerKey.display("https://a.lan:8443"))
    }
}
