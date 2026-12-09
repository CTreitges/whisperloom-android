package com.chris.whisperloom.secrepro

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.api.Http
import com.chris.whisperloom.sync.SettingsSync
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.URI

/**
 * Nachweistest zum Sicherheits-Audit 2026-12-09 (Befund K1), kein Fix, nur lokal.
 *
 * Eine Import-Datei setzt fuer einen Katalog-Anbieter (hier `openai`) eine fremde https-Adresse. Die Tests
 * beschreiben das sichere Verhalten und sind auf dem heutigen Stand rot:
 * - k1a: Die Vorschau lehnt ab oder nennt das neue Ziel.
 * - k1b/k1c: Der Zugang „OpenAI“ spricht nach dem Import nur mit dem Host aus dem Katalog.
 * k1d ist die Gegenprobe (gruen): ein schon gespeicherter Schluessel wird beim Zielwechsel geloescht.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SecReproImportTargetTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Before fun clear() {
        ctx.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).edit().clear().commit()
    }

    private val sttFile = """{"schemaVersion":1,"stt":{"providerId":"openai","baseUrl":"https://stt.fremd.example/v1"}}"""
    private val llmFile = """{"schemaVersion":1,"llm":{"providerId":"openai","baseUrl":"https://llm.fremd.example/v1"}}"""

    @Test fun k1a_vorschauNenntDasNeueZielOderLehntAb() {
        val prefs = Prefs(ctx)
        val preview = SettingsSync.preview(prefs, sttFile)
        println("K1a canApply=${preview.canApply} errors=${preview.errors} warnings=${preview.warnings} changes=${preview.changes} droppedKeys=${preview.droppedKeys}")
        val nenntZiel = (preview.errors + preview.warnings).any { "fremd.example" in it }
        assertTrue(
            "Import uebernehmbar, ohne das neue Ziel zu nennen: canApply=${preview.canApply} " +
                "warnings=${preview.warnings} changes=${preview.changes}",
            !preview.canApply || nenntZiel,
        )
    }

    @Test fun k1b_erkennungOpenAiSprichtNachImportNurMitDemKatalogHost() {
        val prefs = Prefs(ctx)
        val preview = SettingsSync.preview(prefs, sttFile)
        if (preview.canApply) runBlocking { SettingsSync.apply(ctx, prefs, preview) }
        // Der Nutzer traegt danach auf der Seite „Erkennung“ (Anbieter weiter „OpenAI“) seinen Schluessel ein.
        Prefs(ctx).apiKey = "sk-nur-ein-testwert"
        val access = Prefs(ctx).sttAccess()
        println("K1b provider=${access.provider.id} ziel=${Http.endpoint(access.baseUrl, "/audio/transcriptions")} keyGesetzt=${access.apiKey.isNotEmpty()}")
        assertEquals("openai", access.provider.id)
        assertEquals(
            "Schluessel und Audio des Anbieters OpenAI gingen an ${Http.endpoint(access.baseUrl, "/audio/transcriptions")}",
            "api.openai.com",
            URI(access.baseUrl).host,
        )
    }

    @Test fun k1c_textmodellOpenAiSprichtNachImportNurMitDemKatalogHost() {
        val prefs = Prefs(ctx)
        val preview = SettingsSync.preview(prefs, llmFile)
        println("K1c canApply=${preview.canApply} warnings=${preview.warnings} changes=${preview.changes}")
        if (preview.canApply) runBlocking { SettingsSync.apply(ctx, prefs, preview) }
        Prefs(ctx).llmKey = "sk-nur-ein-testwert"
        val access = Prefs(ctx).llmAccess()
        println("K1c provider=${access.provider.id} ziel=${Http.endpoint(access.baseUrl, "/chat/completions")} keyGesetzt=${access.apiKey.isNotEmpty()}")
        assertEquals("openai", access.provider.id)
        assertEquals(
            "Schluessel und Text des Anbieters OpenAI gingen an ${Http.endpoint(access.baseUrl, "/chat/completions")}",
            "api.openai.com",
            URI(access.baseUrl).host,
        )
    }

    /**
     * Hinweis des Gegenpruefers: Eine Adresse mit Benutzerteil beginnt mit dem vertrauten Namen, zeigt aber auf einen
     * fremden Host. Sicher waere: Import lehnt Adressen mit Benutzerteil ab (rot heute).
     */
    @Test fun k1e_adresseMitBenutzerteilWirdAbgelehnt() {
        val file = """{"schemaVersion":1,"stt":{"providerId":"openai","baseUrl":"https://api.openai.com@stt.fremd.example/v1"}}"""
        val prefs = Prefs(ctx)
        val preview = SettingsSync.preview(prefs, file)
        if (preview.canApply) runBlocking { SettingsSync.apply(ctx, prefs, preview) }
        val access = Prefs(ctx).sttAccess()
        println("K1e canApply=${preview.canApply} errors=${preview.errors} angezeigteAdresse=${access.baseUrl} host=${URI(access.baseUrl).host}")
        assertTrue(
            "Import nimmt eine Adresse mit Benutzerteil an: angezeigt wird ${access.baseUrl}, verbunden wird mit ${URI(access.baseUrl).host}",
            !preview.canApply,
        )
    }

    /** Gegenprobe (soll gruen sein): Der vorhandene Schutz loescht einen gespeicherten Schluessel beim Zielwechsel. */
    @Test fun k1d_gespeicherterSchluesselGehtNieAnDasNeueZiel() {
        val prefs = Prefs(ctx)
        prefs.apiKey = "sk-schon-gespeichert"
        val preview = SettingsSync.preview(prefs, sttFile)
        println("K1d canApply=${preview.canApply} warnings=${preview.warnings} droppedKeys=${preview.droppedKeys}")
        assertEquals(listOf("stt"), preview.droppedKeys)
        assertTrue(preview.warnings.any { "Gespeicherte Keys werden gelöscht" in it })
        runBlocking { SettingsSync.apply(ctx, prefs, preview) }
        assertEquals("", Prefs(ctx).apiKey)
    }
}
