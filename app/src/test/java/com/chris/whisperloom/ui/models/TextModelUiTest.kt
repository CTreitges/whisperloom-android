package com.chris.whisperloom.ui.models

import android.app.Application
import android.content.Context
import android.content.Intent
import android.text.format.Formatter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.CustomMode
import com.chris.whisperloom.Engine
import com.chris.whisperloom.OfflineRefineRule
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.RefineMode
import com.chris.whisperloom.llm.installSparse
import com.chris.whisperloom.ui.home.HomeScreen
import com.chris.whisperloom.ui.nav.NavState
import com.chris.whisperloom.ui.nav.SetupRouter
import com.chris.whisperloom.ui.nav.Screen
import com.chris.whisperloom.ui.nav.SystemStatus
import com.chris.whisperloom.ui.settings.OfflineTextScreen
import com.chris.whisperloom.ui.settings.RecognitionScreen
import com.chris.whisperloom.ui.settings.SettingsHubScreen
import com.chris.whisperloom.ui.settings.LlmAccessScreen
import com.chris.whisperloom.ui.setup.SetupScreen
import com.chris.whisperloom.ui.state.AppEnv
import com.chris.whisperloom.ui.state.LocalAppEnv
import com.chris.whisperloom.ui.state.PrefsState
import com.chris.whisperloom.ui.theme.WhisperLoomTheme
import com.chris.whisperloom.whisper.DownloadState
import com.chris.whisperloom.whisper.ModelCatalog
import com.chris.whisperloom.whisper.ModelDownloadService
import com.chris.whisperloom.whisper.ModelDownloads
import com.chris.whisperloom.whisper.ModelStore
import com.chris.whisperloom.whisper.TextModelCatalog
import java.io.File
import java.io.RandomAccessFile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Das lokale Textmodell in der Oberflaeche (Spec §4), Compose-Semantik unter Robolectric:
 * E4 Abschnitt Textverbesserung mit der Regel bei Offline-Erkennung (3.9.0, vorher Text › Offline-Erkennung),
 * Pflichtkarte "Offline ohne Textmodell", KI-Zugang je Regel, Assistent 2b, Home-Zeile und -Banner.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2400dp-xxhdpi")
class TextModelUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private lateinit var prefs: Prefs

    @Before fun setUp() {
        ctx.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        prefs = Prefs(ctx)
    }

    @After fun tearDown() {
        ModelStore(ctx).dir.deleteRecursively()
    }

    private fun env(status: SystemStatus = SystemStatus()) = AppEnv(PrefsState(prefs), status) { status }

    private fun screen(env: AppEnv, content: @Composable (NavState) -> Unit): NavState {
        val nav = NavState(listOf(Screen.Home, Screen.SettingsHub))
        compose.setContent {
            WhisperLoomTheme { CompositionLocalProvider(LocalAppEnv provides env) { content(nav) } }
        }
        compose.waitForIdle()
        return nav
    }

    private fun size(bytes: Long) = Formatter.formatShortFileSize(ctx, bytes)

    /** Der zuletzt gestartete Dienst (ShadowApplication), null = keiner. */
    private fun startedService(): Intent? = shadowOf(ctx as Application).nextStartedService

    // --- E4 Offline-Modelle: Abschnitt Textverbesserung --------------------------------------

    @Test fun whisperModelleStehenInDerSpracherkennung() {
        // Neuaufbau: die Seite "Offline-Modelle" ist geteilt — offline gewaehlt zeigt die Spracherkennung
        // die Whisper-Liste, die Textmodelle stehen auf der Offline-Textverbesserung.
        prefs.engine = Engine.OFFLINE
        screen(env()) { RecognitionScreen(it) }
        val reihenfolge = listOf("OFFLINE-MODELL", "Small", "Quelle: huggingface.co/ggerganov/whisper.cpp")
        val oben = reihenfolge.map { compose.onNodeWithText(it).fetchSemanticsNode().boundsInRoot.top }
        assertEquals("Von oben nach unten: $reihenfolge", oben.sorted(), oben)
        compose.onNodeWithText("Gemma 4 E2B").assertDoesNotExist()
        // Ueberschrift: TalkBack liest normale Schreibung und springt per Ueberschrift.
        compose.onNodeWithText("OFFLINE-MODELL")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Offline-Modell")))
    }

    @Test fun onlineZeigtDieSpracherkennungKeineWhisperListe() {
        prefs.engine = Engine.ONLINE
        screen(env()) { RecognitionScreen(it) }
        compose.onNodeWithText("Transkription").assertExists()
        listOf("OFFLINE-MODELL", "Small", "Noch kein Modell geladen").forEach { compose.onNodeWithText(it).assertDoesNotExist() }
    }

    @Test fun offlineTextverbesserungZeigtNurDieTextmodelle() {
        screen(env()) { OfflineTextScreen(it) }
        val reihenfolge = listOf("Gemma 4 E2B", "Gemma 4 E4B", "Quelle: huggingface.co/litert-community (Gemma 4, Apache 2.0)")
        val oben = reihenfolge.map { compose.onNodeWithText(it).fetchSemanticsNode().boundsInRoot.top }
        assertEquals("Von oben nach unten: $reihenfolge", oben.sorted(), oben)
        listOf("Small", "SPRACHERKENNUNG", "Online-Dienst").forEach { compose.onNodeWithText(it).assertDoesNotExist() }
    }

    @Test fun textmodelleNennenGroesseInklusiveCacheUndE4bIstUnter8GbGedimmt() {
        screen(env(SystemStatus(totalRamBytes = 6L shl 30))) { OfflineTextScreen(it) }
        val e2b = TextModelCatalog.GEMMA4_E2B
        compose.onNodeWithText(
            "${size(e2b.bytes)} · +${size(e2b.extraDiskBytes)} beim ersten Start · ~1,8 GB RAM · Gerät ab 6 GB RAM",
        ).assertExists()
        compose.onNodeWithContentDescription("Gemma 4 E2B herunterladen").assertIsEnabled()
        compose.onNodeWithContentDescription("Gemma 4 E4B herunterladen").assertIsNotEnabled()
        compose.onNodeWithText("Für dieses Gerät zu groß").assertExists()
        // Auch ein Tipp auf die Zeile laedt das zu grosse Modell nicht.
        compose.onNode(isSelectable() and hasText("Gemma 4 E2B")).assertIsEnabled()
        compose.onNode(isSelectable() and hasText("Gemma 4 E4B")).assertIsNotEnabled()
    }

    @Test fun ladenStartetDenDownloadDesTextmodellsNachDemDialogFuerMobileDaten() {
        screen(env()) { OfflineTextScreen(it) }
        compose.onNodeWithContentDescription("Gemma 4 E2B herunterladen").performClick()
        compose.waitForIdle()
        // Robolectric meldet ein Mobilfunknetz: erst D2, ohne Bestaetigung kein Download.
        compose.onNodeWithText("${size(TextModelCatalog.GEMMA4_E2B.bytes)} werden heruntergeladen. Im WLAN ist das kostenlos.").assertExists()
        assertEquals(null, startedService())
        compose.onNodeWithText("Laden").performClick()
        compose.waitForIdle()
        val started = startedService()
        assertEquals(ModelDownloadService::class.java.name, started?.component?.className)
        assertEquals("gemma4_e2b", started?.getStringExtra(ModelDownloadService.EXTRA_MODEL_ID))
    }

    @Test fun installiertesTextmodellIstWaehlbarUndSetztDasLokaleModell() {
        installSparse(ctx, TextModelCatalog.GEMMA4_E4B)
        screen(env()) { OfflineTextScreen(it) }
        compose.onNode(isSelectable() and hasText("Gemma 4 E2B")).assertIsEnabled().assertIsSelected() // Standard, nicht geladen: Tipp laedt
        compose.onNode(isSelectable() and hasText("Gemma 4 E4B")).assertIsEnabled().performClick()
        compose.waitForIdle()
        assertEquals("gemma4_e4b", Prefs(ctx).localLlmModel)
        assertEquals("whisper-Auswahl unberuehrt", "small", Prefs(ctx).offlineModel)
    }

    /** Der Fall des Nutzers (16 GB): E4B war erst nach einem Download per Radio waehlbar. */
    @Test fun e4bIstAufGrossemGeraetTippbarUndDerTippLaedtEs() {
        installSparse(ctx, TextModelCatalog.GEMMA4_E2B)
        screen(env(SystemStatus(installedTextModels = setOf("gemma4_e2b"), totalRamBytes = 16L shl 30))) { OfflineTextScreen(it) }
        compose.onNode(isSelectable() and hasText("Gemma 4 E4B")).assertIsEnabled().assertIsNotSelected().performClick()
        compose.waitForIdle()
        // wie "Laden": ueber mobile Daten erst D2
        compose.onNodeWithText("${size(TextModelCatalog.GEMMA4_E4B.bytes)} werden heruntergeladen. Im WLAN ist das kostenlos.").assertExists()
        compose.onNodeWithText("Laden").performClick()
        compose.waitForIdle()
        assertEquals("gemma4_e4b", startedService()?.getStringExtra(ModelDownloadService.EXTRA_MODEL_ID))
        assertEquals("das geladene E2B bleibt aktiv, bis E4B fertig ist", "gemma4_e2b", Prefs(ctx).localLlmModel)
    }

    @Test fun ohneGeladenesTextmodellWaehltDerTippDasLadendeSofort() {
        screen(env(SystemStatus(totalRamBytes = 16L shl 30))) { OfflineTextScreen(it) }
        compose.onNode(isSelectable() and hasText("Gemma 4 E4B")).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Laden").performClick() // D2
        compose.waitForIdle()
        assertEquals("gemma4_e4b", startedService()?.getStringExtra(ModelDownloadService.EXTRA_MODEL_ID))
        assertEquals("gemma4_e4b", Prefs(ctx).localLlmModel)
        compose.onNode(isSelectable() and hasText("Gemma 4 E4B")).assertIsSelected()
    }

    @Test fun laeuftEinAndererDownloadSagtDieTextzeileWarumLadenGesperrtIst() {
        ModelDownloads.update("small", DownloadState.Running(1_000, ModelCatalog.SMALL.bytes, 500))
        try {
            screen(env(SystemStatus(totalRamBytes = 16L shl 30))) { OfflineTextScreen(it) }
            compose.onNodeWithContentDescription("Gemma 4 E4B herunterladen").assertIsNotEnabled()
            compose.onNode(isSelectable() and hasText("Gemma 4 E4B")).assertIsNotEnabled()
            // Je Textzeile (E2B, E4B) ein Hinweis (die whisper-Liste steht seit dem Neuaufbau in der Spracherkennung).
            compose.onAllNodesWithText("Laden geht, sobald der laufende Download fertig ist.").assertCountEquals(2)
        } finally {
            ModelDownloads.clear("small")
        }
    }

    @Test fun whisperLadenIstWaehrendEinesTextmodellDownloadsGesperrt() {
        // Der Dienst laedt immer nur eins: ein laufender Textmodell-Download sperrt auch die Whisper-Zeilen in der Spracherkennung.
        ModelDownloads.update("gemma4_e2b", DownloadState.Running(1_000, TextModelCatalog.GEMMA4_E2B.bytes, 500))
        try {
            prefs.engine = Engine.OFFLINE
            screen(env(SystemStatus(totalRamBytes = 16L shl 30))) { RecognitionScreen(it) }
            compose.onNodeWithContentDescription("Base herunterladen").assertIsNotEnabled()
            compose.onNodeWithContentDescription("Small herunterladen").assertIsNotEnabled()
        } finally {
            ModelDownloads.clear("gemma4_e2b")
        }
    }

    @Test fun whisperZeileWirdErstNachDemLadenWaehlbar() {
        prefs.engine = Engine.OFFLINE
        screen(env()) { RecognitionScreen(it) }
        compose.onNode(isSelectable() and hasText("Base")).assertIsNotEnabled()
        compose.onNodeWithText("Laden geht, sobald der laufende Download fertig ist.").assertDoesNotExist()
    }

    @Test fun textmodellLoeschenSagtWasOfflineDannPassiert() {
        installSparse(ctx, TextModelCatalog.GEMMA4_E2B)
        screen(env()) { OfflineTextScreen(it) }
        compose.onNodeWithContentDescription("Gemma 4 E2B löschen").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(
            "${size(TextModelCatalog.GEMMA4_E2B.bytes)} werden frei. Für die lokale Textverbesserung muss dann wieder ein Textmodell geladen werden." +
                "\n\nDies ist das aktive Textmodell — offline kommt der Text danach ohne KI.",
        ).assertExists()
        compose.onNodeWithText("Löschen").performClick()
        compose.waitForIdle()
        assertEquals(false, ModelStore(ctx).isInstalled(TextModelCatalog.GEMMA4_E2B))
    }

    /** Systemstatus wie in der App aus den Dateien — nach dem Loeschen zieht die Liste ihn nach. */
    private fun statusAusDateien(store: ModelStore) = SystemStatus(
        installedModels = setOf("small"),
        installedTextModels = TextModelCatalog.models.filter { store.isInstalled(it) }.map { it.id }.toSet(),
        totalRamBytes = 16L shl 30,
    )

    /** E2B und E4B geladen, E4B gewaehlt und geloescht: E2B gilt, offline nicht ohne KI. */
    @Test fun gewaehltesTextmodellLoeschenWaehltDasAndereGeladene() {
        offlineOhneTextmodell()
        prefs.localLlmModel = "gemma4_e4b"
        installSparse(ctx, TextModelCatalog.GEMMA4_E2B)
        installSparse(ctx, TextModelCatalog.GEMMA4_E4B)
        val store = ModelStore(ctx)
        screen(AppEnv(PrefsState(prefs), statusAusDateien(store)) { statusAusDateien(store) }) { OfflineTextScreen(it) }
        compose.onNodeWithContentDescription("Gemma 4 E4B löschen").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Löschen").performClick()
        compose.waitForIdle()
        assertEquals("gemma4_e2b", Prefs(ctx).localLlmModel)
        compose.onNode(isSelectable() and hasText("Gemma 4 E2B")).assertIsSelected()
        pflichtkarte.assertCountEquals(0)
    }

    @Test fun textmodellLoeschenNenntDateiUndZwischenspeicher() {
        val e2b = TextModelCatalog.GEMMA4_E2B
        installSparse(ctx, e2b)
        // Den Zwischenspeicher legt LiteRT-LM beim ersten Laden an (gemessen 788 MB).
        val cache = File(ModelStore(ctx).cacheDir(e2b).apply { mkdirs() }, "gemma.xnnpack_cache")
        RandomAccessFile(cache, "rw").use { it.setLength(788_000_000) }
        screen(env()) { OfflineTextScreen(it) }
        compose.onNodeWithContentDescription("Gemma 4 E2B löschen").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(
            "${size(e2b.bytes)} Modell und ${size(788_000_000)} Zwischenspeicher werden frei.",
            substring = true,
        ).assertExists()
        compose.onNodeWithText("Löschen").performClick()
        compose.waitForIdle()
        assertEquals(false, cache.exists())
    }

    // --- Pflichtkarte "Offline ohne Textmodell" ----------------------------------------------

    /** Offline mit Stufe "Glaetten", Regel [rule], kein Textmodell. */
    private fun offlineOhneTextmodell(rule: OfflineRefineRule = OfflineRefineRule.LOCAL) {
        prefs.engine = Engine.OFFLINE
        prefs.refineMode = RefineMode.POLISH
        prefs.offlineRefine = rule
    }

    private val pflichtkarte get() = compose.onAllNodesWithTag(LOCAL_MODEL_REQUIRED_TAG)

    @Test fun ladeModellIstDasGewaehlteOderDasEmpfohleneWennEsNichtPasst() {
        assertEquals(TextModelCatalog.GEMMA4_E4B, textModelToLoad("gemma4_e4b", 8L shl 30))
        assertEquals(TextModelCatalog.GEMMA4_E2B, textModelToLoad("gemma4_e4b", 6L shl 30))
        assertEquals(TextModelCatalog.GEMMA4_E2B, textModelToLoad("unbekannt", 8L shl 30))
    }

    private fun eigenerModusLaeuft() {
        prefs.promptLevelEnabled = true
        prefs.customModes = listOf(CustomMode("brief", "Brief", "Als Brief."))
        prefs.customActiveId = "brief"
    }

    /** Gespeicherte Stufe "Aus", aber ein eigener Modus laeuft: auch er braucht offline das Textmodell. */
    @Test fun pflichtkarteAuchFuerDenLaufendenEigenenModus() {
        offlineOhneTextmodell()
        prefs.refineMode = RefineMode.OFF
        eigenerModusLaeuft()
        screen(env(SystemStatus(installedModels = setOf("small")))) { OfflineTextScreen(it) }
        pflichtkarte.assertCountEquals(1)
        compose.onNodeWithText("Braucht einen Modus über „Aus“.").assertDoesNotExist()
    }

    @Test fun pflichtkarteInDerErkennungBeiOfflineOhneTextmodell() {
        offlineOhneTextmodell()
        screen(env(SystemStatus(installedModels = setOf("small")))) { RecognitionScreen(it) }
        pflichtkarte.assertCountEquals(1)
        compose.onNodeWithText("Offline ohne Textmodell").assertExists()
        compose.onNodeWithText("Textmodell laden (${size(TextModelCatalog.GEMMA4_E2B.bytes)})").assertIsEnabled()
    }

    @Test fun ueberspringenSetztDieRegelUndDieKarteVerschwindet() {
        offlineOhneTextmodell(OfflineRefineRule.ONLINE_LOCAL)
        screen(env(SystemStatus(installedModels = setOf("small")))) { RecognitionScreen(it) }
        compose.onNodeWithText("Überspringen").performClick()
        compose.waitForIdle()
        assertEquals(OfflineRefineRule.SKIP, Prefs(ctx).offlineRefine)
        pflichtkarte.assertCountEquals(0)
    }

    @Test fun keinePflichtkarteWennNichtsFehlt() {
        // Online erkannt: die Regel gilt nicht.
        offlineOhneTextmodell()
        prefs.engine = Engine.ONLINE
        screen(env()) { RecognitionScreen(it) }
        pflichtkarte.assertCountEquals(0)
    }

    @Test fun keinePflichtkarteMitGeladenemTextmodellOderOhneStufe() {
        offlineOhneTextmodell()
        val ready = SystemStatus(installedModels = setOf("small"), installedTextModels = setOf("gemma4_e2b"))
        screen(env(ready)) { RecognitionScreen(it) }
        pflichtkarte.assertCountEquals(0)
    }

    @Test fun keinePflichtkarteWennBeideStufenAusSind() {
        offlineOhneTextmodell()
        prefs.refineMode = RefineMode.OFF
        screen(env(SystemStatus(installedModels = setOf("small")))) { RecognitionScreen(it) }
        pflichtkarte.assertCountEquals(0)
    }

    @Test fun pflichtkarteAuchBeiNurDerShareStufe() {
        offlineOhneTextmodell()
        prefs.refineMode = RefineMode.OFF
        prefs.shareRefineMode = RefineMode.SUMMARIZE
        screen(env(SystemStatus(installedModels = setOf("small")))) { OfflineTextScreen(it) }
        pflichtkarte.assertCountEquals(1)
    }

    /** Stehen die Textmodelle direkt darunter, laedt deren Zeile — die Pflichtkarte warnt nur. */
    @Test fun offlineModellePflichtkarteOhneEigenenLadenKnopf() {
        offlineOhneTextmodell()
        screen(env(SystemStatus(installedModels = setOf("small")))) { OfflineTextScreen(it) }
        pflichtkarte.assertCountEquals(1)
        // Der Knopf der Pflichtkarte, nicht die gleichnamige Option der Regel darunter.
        compose.onNode(hasText("Überspringen") and !isSelectable()).assertIsEnabled()
        compose.onNodeWithText("Textmodell laden (${size(TextModelCatalog.GEMMA4_E2B.bytes)})").assertDoesNotExist()
        compose.onNodeWithContentDescription("Gemma 4 E2B herunterladen").assertIsEnabled()
    }

    @Test fun pflichtkarteLaedtDasEmpfohleneWennDasGewaehlteZuGrossIst() {
        offlineOhneTextmodell()
        prefs.localLlmModel = "gemma4_e4b"
        screen(env(SystemStatus(installedModels = setOf("small"), totalRamBytes = 6L shl 30))) { RecognitionScreen(it) }
        compose.onNodeWithText("Textmodell laden (${size(TextModelCatalog.GEMMA4_E2B.bytes)})").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Laden").performClick() // D2, Robolectric meldet Mobilfunk
        compose.waitForIdle()
        assertEquals("gemma4_e2b", startedService()?.getStringExtra(ModelDownloadService.EXTRA_MODEL_ID))
        assertEquals("gemma4_e2b", Prefs(ctx).localLlmModel)
    }

    @Test fun waehrendDesDownloadsFortschrittStattKnoepfe() {
        offlineOhneTextmodell()
        ModelDownloads.update("gemma4_e2b", DownloadState.Running(1_294_073_856, TextModelCatalog.GEMMA4_E2B.bytes, 5_000_000))
        try {
            screen(env(SystemStatus(installedModels = setOf("small")))) { RecognitionScreen(it) }
            pflichtkarte.assertCountEquals(1)
            compose.onNodeWithText("50 %", substring = true).assertExists()
            compose.onNodeWithText("Überspringen").assertDoesNotExist()
        } finally {
            ModelDownloads.clear("gemma4_e2b")
        }
    }

    @Test fun ladenIstGesperrtSolangeEinAndererDownloadLaeuft() {
        offlineOhneTextmodell()
        ModelDownloads.update("small", DownloadState.Running(1_000, ModelCatalog.SMALL.bytes, 500))
        try {
            screen(env(SystemStatus(installedModels = setOf("base")))) { RecognitionScreen(it) }
            compose.onNodeWithText("Textmodell laden (${size(TextModelCatalog.GEMMA4_E2B.bytes)})").assertIsNotEnabled()
            compose.onNodeWithText("Überspringen").assertIsEnabled()
        } finally {
            ModelDownloads.clear("small")
        }
    }

    // --- Geraet, auf das kein Textmodell passt (4 GB: offline ja, Gemma nein) -----------------

    private val vierGb = 4L shl 30

    @Test fun passtKeinTextmodellGibtEsKeinePflichtkarte() {
        offlineOhneTextmodell()
        screen(env(SystemStatus(installedModels = setOf("small"), totalRamBytes = vierGb))) { RecognitionScreen(it) }
        pflichtkarte.assertCountEquals(0)
    }

    @Test fun passtKeinTextmodellWarntHomeNicht() {
        offlineOhneTextmodell()
        screen(env(homeStatus().copy(totalRamBytes = vierGb))) { HomeScreen(it) }
        compose.onNodeWithText("Glätten · offline übersprungen").assertExists()
        compose.onNodeWithText("Beheben").assertDoesNotExist()
    }

    @Test fun passtKeinTextmodellSindDieLokalenRegelnMitGrundGesperrt() {
        offlineOhneTextmodell()
        screen(env(SystemStatus(installedModels = setOf("small"), totalRamBytes = vierGb))) { OfflineTextScreen(it) }
        pflichtkarte.assertCountEquals(0)
        compose.onNodeWithText("Für ein lokales Textmodell braucht das Gerät mindestens 6 GB RAM.").assertExists()
        compose.onNodeWithContentDescription("Gemma 4 E2B herunterladen").assertIsNotEnabled()
        compose.onNode(isSelectable() and hasText("Lokales Textmodell")).assertIsNotEnabled()
        compose.onNode(isSelectable() and hasText("Online, ohne Netz lokal")).assertIsNotEnabled()
        compose.onNode(isSelectable() and hasText("Überspringen")).assertIsEnabled().assertIsSelected()
    }

    @Test fun passtKeinTextmodellErklaertDerOnlineZugangUeberspringen() {
        offlineOhneTextmodell()
        screen(env(SystemStatus(installedModels = setOf("small"), totalRamBytes = vierGb))) { LlmAccessScreen(it) }
        // Der Online-Zugang erklaert "Ueberspringen", nicht das lokale Textmodell.
        compose.onNodeWithText("Ohne eigenen Zugang kommt der Text bei Offline-Erkennung ohne KI.", substring = true).assertExists()
    }

    // --- E4 Regel bei Offline-Erkennung (3.9.0 bei den Offline-Modellen) und KI-Zugang ------------

    @Test fun dieRegelStehtUnterDenTextmodellen() {
        screen(env()) { OfflineTextScreen(it) }
        val reihenfolge = listOf(
            "Gemma 4 E2B", "Gemma 4 E4B", "Quelle: huggingface.co/litert-community (Gemma 4, Apache 2.0)",
            "Textverbesserung bei Offline-Erkennung",
        )
        val oben = reihenfolge.map { compose.onNodeWithText(it).fetchSemanticsNode().boundsInRoot.top }
        assertEquals("Von oben nach unten: $reihenfolge", oben.sorted(), oben)
    }

    @Test fun regelStandardIstLokalUndDasRadioSchreibtDiePref() {
        screen(env()) { OfflineTextScreen(it) }
        compose.onNode(isSelectable() and hasText("Lokales Textmodell")).assertIsSelected()
        compose.onNode(isSelectable() and hasText("Online, ohne Netz lokal")).performClick()
        compose.waitForIdle()
        assertEquals(OfflineRefineRule.ONLINE_LOCAL, Prefs(ctx).offlineRefine)
        compose.onNode(isSelectable() and hasText("Überspringen")).performClick()
        compose.waitForIdle()
        assertEquals(OfflineRefineRule.SKIP, Prefs(ctx).offlineRefine)
        compose.onNode(isSelectable() and hasText("Überspringen")).assertIsSelected()
    }

    @Test fun textKarteZeigtPflichtkarteUndBeideTextmodelle() {
        offlineOhneTextmodell()
        screen(env(SystemStatus(installedModels = setOf("small")))) { OfflineTextScreen(it) }
        pflichtkarte.assertCountEquals(1)
        compose.onNode(isSelectable() and hasText("Gemma 4 E2B")).assertIsEnabled().assertIsSelected()
        compose.onNode(isSelectable() and hasText("Gemma 4 E4B")).assertIsEnabled()
        // Laden nur an der Zeile, nicht doppelt in der Pflichtkarte.
        compose.onNodeWithText("Textmodell laden (${size(TextModelCatalog.GEMMA4_E2B.bytes)})").assertDoesNotExist()
        compose.onAllNodesWithText("Laden (${size(TextModelCatalog.GEMMA4_E2B.bytes)})").assertCountEquals(1)
    }

    @Test fun textKarteZeigtDenFortschrittNurEinmal() {
        offlineOhneTextmodell()
        ModelDownloads.update("gemma4_e2b", DownloadState.Running(1_294_073_856, TextModelCatalog.GEMMA4_E2B.bytes, 5_000_000))
        try {
            screen(env(SystemStatus(installedModels = setOf("small")))) { OfflineTextScreen(it) }
            pflichtkarte.assertCountEquals(0)
            compose.onAllNodesWithText("50 %", substring = true).assertCountEquals(1)
        } finally {
            ModelDownloads.clear("gemma4_e2b")
        }
    }

    @Test fun ohnePflichtLaedtDieModellzeileOhneDieRegelZuAendern() {
        offlineOhneTextmodell(OfflineRefineRule.SKIP)
        screen(env(SystemStatus(installedModels = setOf("small")))) { OfflineTextScreen(it) }
        pflichtkarte.assertCountEquals(0)
        compose.onNodeWithContentDescription("Gemma 4 E2B herunterladen").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Laden").performClick() // D2
        compose.waitForIdle()
        assertEquals("gemma4_e2b", startedService()?.getStringExtra(ModelDownloadService.EXTRA_MODEL_ID))
        assertEquals("Regel bleibt, wie gewaehlt", OfflineRefineRule.SKIP, Prefs(ctx).offlineRefine)
    }

    @Test fun textKarteZeigtBeideTextmodelleUndE4bIstWaehlbar() {
        prefs.engine = Engine.OFFLINE
        installSparse(ctx, TextModelCatalog.GEMMA4_E2B)
        installSparse(ctx, TextModelCatalog.GEMMA4_E4B)
        val status = SystemStatus(installedModels = setOf("small"), installedTextModels = setOf("gemma4_e2b", "gemma4_e4b"), totalRamBytes = 16L shl 30)
        screen(env(status)) { OfflineTextScreen(it) }
        compose.onNode(isSelectable() and hasText("Gemma 4 E2B")).assertIsSelected()
        compose.onNode(isSelectable() and hasText("Gemma 4 E4B")).assertIsEnabled().performClick()
        compose.waitForIdle()
        assertEquals("gemma4_e4b", Prefs(ctx).localLlmModel)
        assertEquals("geladen: kein Download", null, startedService())
    }

    @Test fun textKarteLaedtE4bPerTipp() {
        prefs.engine = Engine.OFFLINE
        installSparse(ctx, TextModelCatalog.GEMMA4_E2B)
        val status = SystemStatus(installedModels = setOf("small"), installedTextModels = setOf("gemma4_e2b"), totalRamBytes = 16L shl 30)
        screen(env(status)) { OfflineTextScreen(it) }
        compose.onNode(isSelectable() and hasText("Gemma 4 E4B")).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Laden").performClick() // D2
        compose.waitForIdle()
        assertEquals("gemma4_e4b", startedService()?.getStringExtra(ModelDownloadService.EXTRA_MODEL_ID))
    }

    @Test fun onlineZugangOfflineMitLokalBrauchtKeinenZugang() {
        prefs.engine = Engine.OFFLINE
        screen(env()) { LlmAccessScreen(it) }
        compose.onNodeWithText("Bei Offline-Erkennung verbessert das lokale Textmodell — dafür brauchst du keinen Online-Zugang.")
            .assertExists()
        compose.onNodeWithText("Eigenen Zugang eintragen").assertDoesNotExist()
    }

    @Test fun schalterSagtOfflineNichtDassDerZugangDerErkennungGenutztWird() {
        prefs.engine = Engine.OFFLINE
        screen(env()) { LlmAccessScreen(it) }
        compose.onNodeWithText("Bei Offline-Erkennung geht ohne eigenen Zugang kein Text online.").assertExists()
        compose.onNodeWithText("Nutzt Anbieter und Key der Erkennung", substring = true).assertDoesNotExist()
    }

    @Test fun schalterNenntOnlineDenZugangDerErkennung() {
        prefs.engine = Engine.ONLINE
        screen(env()) { LlmAccessScreen(it) }
        compose.onNodeWithText("Nutzt Anbieter und Key der Erkennung", substring = true).assertExists()
    }

    @Test fun onlineZugangOfflineMitOnlineLokalOderUeberspringenBietetEigenenZugangAn() {
        prefs.engine = Engine.OFFLINE
        prefs.offlineRefine = OfflineRefineRule.ONLINE_LOCAL
        val e = env()
        screen(e) { LlmAccessScreen(it) }
        compose.onNodeWithText("Ohne eigenen Zugang verbessert bei Offline-Erkennung das lokale Textmodell.", substring = true)
            .assertExists()
        compose.runOnIdle { e.prefs.offlineRefine = OfflineRefineRule.SKIP } // Regel bei den Offline-Modellen
        compose.waitForIdle()
        compose.onNodeWithText("Ohne eigenen Zugang kommt der Text bei Offline-Erkennung ohne KI.", substring = true).assertExists()
        compose.onNodeWithText("Eigenen Zugang eintragen").performClick()
        compose.waitForIdle()
        assertEquals("eigener Zugang an", true, PrefsState(Prefs(ctx)).llmUseOwn)
    }

    @Test fun dieRegelFehltWennOfflineAufDemGeraetNichtGeht() {
        screen(env(SystemStatus(offlineSupported = false))) { OfflineTextScreen(it) }
        compose.onNodeWithText("Textverbesserung bei Offline-Erkennung").assertDoesNotExist()
        compose.onNodeWithText("Gemma 4 E2B").assertExists()
    }

    // --- Assistent 2b ------------------------------------------------------------------------

    private fun schritt2b(status: SystemStatus = SystemStatus(installedModels = setOf("small"))) {
        prefs.welcomeSeen = true
        prefs.engine = Engine.OFFLINE
        screen(env(status)) { SetupScreen(SetupRouter.STEP_ACCESS, it) }
    }

    /** 6 GB: nur E2B passt — "Lokales Textmodell" laedt es gleich. */
    private val nurE2b = SystemStatus(installedModels = setOf("small"), totalRamBytes = 6L shl 30)

    @Test fun schritt2bWeiterErstNachDerWahl() {
        schritt2b()
        compose.onNodeWithText("Textverbesserung ohne Netz").assertExists()
        compose.onNodeWithText("Textmodell laden oder „Überspringen“ wählen.").assertExists()
        compose.onNodeWithText("Weiter").assertIsNotEnabled()
        compose.onNode(isSelectable() and hasText("Überspringen")).performClick()
        compose.waitForIdle()
        assertEquals(OfflineRefineRule.SKIP, Prefs(ctx).offlineRefine)
        compose.onNode(isSelectable() and hasText("Überspringen")).assertIsSelected()
        compose.onNodeWithText("Weiter").assertIsEnabled()
    }

    @Test fun schritt2bLokalStartetDenDownloadUndSchaltetGlaettenEin() {
        // Neuinstallation: beide Stufen ab Werk "Aus" — ohne Stufe bewirkte das Textmodell nichts.
        prefs.offlineRefine = OfflineRefineRule.SKIP
        schritt2b(nurE2b)
        compose.onNodeWithText("verbessert den Text auf dem Gerät und schaltet „Glätten“ ein.", substring = true).assertExists()
        compose.onNode(isSelectable() and hasText("Lokales Textmodell")).performClick()
        compose.waitForIdle()
        assertEquals("erst nach D2", RefineMode.OFF, Prefs(ctx).refineMode)
        compose.onNodeWithText("Laden").performClick() // D2
        compose.waitForIdle()
        assertEquals("gemma4_e2b", startedService()?.getStringExtra(ModelDownloadService.EXTRA_MODEL_ID))
        assertEquals("Klick ist die Wahl", OfflineRefineRule.LOCAL, Prefs(ctx).offlineRefine)
        assertEquals("Glätten", RefineMode.POLISH, Prefs(ctx).refineMode)
    }

    @Test fun schritt2bLokalLaesstEineGewaehlteStufe() {
        // Nur die Stufe fuer geteilte Sprachnachrichten ist an: die Diktat-Stufe bleibt "Aus".
        prefs.offlineRefine = OfflineRefineRule.SKIP
        prefs.shareRefineMode = RefineMode.SUMMARIZE
        schritt2b(nurE2b)
        compose.onNodeWithText("schaltet „Glätten“ ein", substring = true).assertDoesNotExist()
        compose.onNode(isSelectable() and hasText("Lokales Textmodell")).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Laden").performClick() // D2
        compose.waitForIdle()
        assertEquals(OfflineRefineRule.LOCAL, Prefs(ctx).offlineRefine)
        assertEquals("Stufe bleibt", RefineMode.OFF, Prefs(ctx).refineMode)
    }

    /** Ein laufender eigener Modus nutzt das Textmodell schon: kein "Glaetten", weder versprochen noch gespeichert. */
    @Test fun schritt2bLokalLaesstDenLaufendenEigenenModus() {
        prefs.offlineRefine = OfflineRefineRule.SKIP
        eigenerModusLaeuft()
        schritt2b(SystemStatus(installedModels = setOf("small"), installedTextModels = setOf("gemma4_e2b")))
        compose.onNodeWithText("schaltet „Glätten“ ein", substring = true).assertDoesNotExist()
        compose.onNode(isSelectable() and hasText("Lokales Textmodell")).performClick()
        compose.waitForIdle()
        assertEquals(OfflineRefineRule.LOCAL, Prefs(ctx).offlineRefine)
        assertEquals("Stufe bleibt", RefineMode.OFF, Prefs(ctx).refineMode)
        assertEquals("brief", Prefs(ctx).customActiveId)
    }

    @Test fun schritt2bLokalMitGeladenemModellSchaltetGlaettenEin() {
        prefs.offlineRefine = OfflineRefineRule.SKIP
        schritt2b(SystemStatus(installedModels = setOf("small"), installedTextModels = setOf("gemma4_e2b")))
        compose.onNode(isSelectable() and hasText("Lokales Textmodell")).performClick()
        compose.waitForIdle()
        assertEquals(OfflineRefineRule.LOCAL, Prefs(ctx).offlineRefine)
        assertEquals(RefineMode.POLISH, Prefs(ctx).refineMode)
        assertEquals("schon geladen", null, startedService())
    }

    @Test fun schritt2bGescheiterterDownloadZeigtDenGrundUndErneutLaden() {
        schritt2b(nurE2b)
        compose.onNode(isSelectable() and hasText("Lokales Textmodell")).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Laden").performClick() // D2
        compose.waitForIdle()
        try {
            ModelDownloads.update("gemma4_e2b", DownloadState.Failed("Nicht genug Speicherplatz", retryable = false))
            compose.waitForIdle()
            // Grund und "Erneut" einmal, in der Zeile von E2B; die Pflichtkarte warnt nur.
            compose.onAllNodesWithText("Fehlgeschlagen: Nicht genug Speicherplatz").assertCountEquals(1)
            compose.onNodeWithText("Erneut").assertIsEnabled()
            compose.onNodeWithText("Textmodell laden (${size(TextModelCatalog.GEMMA4_E2B.bytes)})").assertDoesNotExist()
            compose.onNodeWithText("Überspringen").assertIsEnabled()
            compose.onNodeWithText("Weiter").assertIsNotEnabled()
        } finally {
            ModelDownloads.clear("gemma4_e2b")
        }
    }

    /**
     * 2b auf 16 GB: "Lokales Textmodell" laedt noch nichts, sondern zeigt beide Textmodelle — erst der
     * Tipp auf E2B oder E4B laedt (vorher lud E2B sofort, und E4B war bis zum Ende gesperrt).
     */
    @Test fun schritt2bLokalAuf16GbLaedtErstDasGetippteTextmodell() {
        schritt2b(SystemStatus(installedModels = setOf("small"), totalRamBytes = 16L shl 30))
        compose.onNode(isSelectable() and hasText("Gemma 4 E2B")).assertDoesNotExist() // erst nach der Wahl
        compose.onNode(isSelectable() and hasText("Lokales Textmodell")).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Laden").assertDoesNotExist() // kein D2: es startet noch kein Download
        assertEquals(null, startedService())
        assertEquals(OfflineRefineRule.LOCAL, Prefs(ctx).offlineRefine)
        assertEquals("Glätten", RefineMode.POLISH, Prefs(ctx).refineMode)
        compose.onNode(isSelectable() and hasText("Gemma 4 E2B")).assertIsEnabled().assertIsSelected()
        compose.onNode(isSelectable() and hasText("Gemma 4 E4B")).assertIsEnabled()
        compose.onNodeWithText("Weiter").assertIsNotEnabled()

        compose.onNode(isSelectable() and hasText("Gemma 4 E4B")).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Laden").performClick() // D2
        compose.waitForIdle()
        assertEquals("gemma4_e4b", startedService()?.getStringExtra(ModelDownloadService.EXTRA_MODEL_ID))
        assertEquals("das ladende E4B ist gewaehlt", "gemma4_e4b", Prefs(ctx).localLlmModel)
        try {
            ModelDownloads.update("gemma4_e4b", DownloadState.Running(1_000, TextModelCatalog.GEMMA4_E4B.bytes, 500))
            compose.waitForIdle()
            compose.onNode(isSelectable() and hasText("Lokales Textmodell")).assertIsSelected()
            compose.onNode(isSelectable() and hasText("Gemma 4 E4B")).assertIsSelected()
            compose.onNodeWithText("Weiter").assertIsEnabled()
        } finally {
            ModelDownloads.clear("gemma4_e4b")
        }
    }

    @Test fun schritt2bE4bUnter8GbNichtWaehlbar() {
        prefs.refineMode = RefineMode.POLISH // Pflichtkarte: die Wahl gilt schon, die Zeilen stehen darunter
        schritt2b(SystemStatus(installedModels = setOf("small"), totalRamBytes = 6L shl 30))
        pflichtkarte.assertCountEquals(1)
        compose.onNode(isSelectable() and hasText("Gemma 4 E2B")).assertIsEnabled()
        compose.onNode(isSelectable() and hasText("Gemma 4 E4B")).assertIsNotEnabled()
        compose.onNodeWithText("Für dieses Gerät zu groß").assertExists()
    }

    @Test fun schritt2bMitStufeBleibtDieWahlWaehrendDesDownloads() {
        prefs.refineMode = RefineMode.POLISH
        ModelDownloads.update("gemma4_e2b", DownloadState.Running(1_000, TextModelCatalog.GEMMA4_E2B.bytes, 500))
        try {
            schritt2b()
            pflichtkarte.assertCountEquals(0)
            compose.onNode(isSelectable() and hasText("Lokales Textmodell")).assertIsSelected()
            compose.onNodeWithText("Lädt im Hintergrund weiter — du kannst schon weitermachen.").assertExists()
        } finally {
            ModelDownloads.clear("gemma4_e2b")
        }
    }

    @Test fun schritt2bWeiterWaehrendDasTextmodellImHintergrundLaedt() {
        ModelDownloads.update("gemma4_e2b", DownloadState.Running(1_000, TextModelCatalog.GEMMA4_E2B.bytes, 500))
        try {
            schritt2b()
            compose.onNode(isSelectable() and hasText("Lokales Textmodell")).assertIsSelected()
            compose.onNodeWithText("Lädt im Hintergrund weiter — du kannst schon weitermachen.").assertExists()
            compose.onNodeWithText("Weiter").assertIsEnabled()
        } finally {
            ModelDownloads.clear("gemma4_e2b")
        }
    }

    @Test fun schritt2bZurueckZuLokalWaehrendDasTextmodellLaedt() {
        prefs.offlineRefine = OfflineRefineRule.SKIP
        ModelDownloads.update("gemma4_e2b", DownloadState.Running(1_000, TextModelCatalog.GEMMA4_E2B.bytes, 500))
        try {
            schritt2b()
            compose.onNode(isSelectable() and hasText("Überspringen")).assertIsSelected()
            compose.onNode(isSelectable() and hasText("Lokales Textmodell")).assertIsEnabled().performClick()
            compose.waitForIdle()
            assertEquals(OfflineRefineRule.LOCAL, Prefs(ctx).offlineRefine)
            assertEquals("kein zweiter Start, der Download laeuft schon", null, startedService())
        } finally {
            ModelDownloads.clear("gemma4_e2b")
        }
    }

    @Test fun schritt2bLokalErstNachDemErkennungsmodell() {
        ModelDownloads.update("small", DownloadState.Running(1_000, ModelCatalog.SMALL.bytes, 500))
        try {
            schritt2b(SystemStatus())
            compose.onNode(isSelectable() and hasText("Lokales Textmodell")).assertIsNotEnabled()
            compose.onNode(isSelectable() and hasText("Überspringen")).assertIsEnabled()
        } finally {
            ModelDownloads.clear("small")
        }
    }

    @Test fun schritt2bOhneErkennungsmodellBleibtWeiterGesperrt() {
        prefs.offlineRefine = OfflineRefineRule.SKIP
        schritt2b(SystemStatus())
        compose.onNodeWithText("Weiter").assertIsNotEnabled()
    }

    @Test fun schritt2bMitStufeZeigtDiePflichtkarte() {
        prefs.refineMode = RefineMode.POLISH
        schritt2b()
        pflichtkarte.assertCountEquals(1)
        compose.onNode(isSelectable() and hasText("Lokales Textmodell")).assertDoesNotExist()
        compose.onNodeWithText("Weiter").assertIsNotEnabled()
    }

    @Test fun schritt2bZuWenigRamNurUeberspringenUndDasIstSchonGewaehlt() {
        schritt2b(SystemStatus(installedModels = setOf("small"), totalRamBytes = 4L shl 30))
        compose.onNode(isSelectable() and hasText("Lokales Textmodell")).assertIsNotEnabled()
        compose.onNode(isSelectable() and hasText("Überspringen")).assertIsEnabled().assertIsSelected()
        compose.onNodeWithText("Weiter").assertIsEnabled()
    }

    // --- Home und Hub ------------------------------------------------------------------------

    /** Alles, was Home braucht, offline mit whisper-Modell; [textModels] = geladene Textmodelle. */
    private fun homeStatus(textModels: Set<String> = emptySet()) = SystemStatus(
        micGranted = true, canDrawOverlays = true, a11yRunning = true,
        installedModels = setOf("small"), installedTextModels = textModels,
    )

    @Test fun homeWarntOhneTextmodellUndDasBannerFuehrtZurOfflineSeite() {
        offlineOhneTextmodell()
        val nav = screen(env(homeStatus())) { HomeScreen(it) }
        compose.onNodeWithText("Glätten · Textmodell fehlt — Text ohne KI").assertExists()
        compose.onNodeWithText("Offline ohne Textmodell — der Text kommt ohne KI.").assertExists()
        compose.onNodeWithText("Beheben").performClick()
        compose.waitForIdle()
        // Zu den Offline-Modellen: Textmodelle und Regel stehen seit 3.9.0 dort.
        assertEquals(Screen.OfflineText, nav.current)
    }

    @Test fun homeNurMitShareStufeWarnenZeileUndBannerGemeinsam() {
        offlineOhneTextmodell()
        prefs.refineMode = RefineMode.OFF
        prefs.shareRefineMode = RefineMode.SUMMARIZE
        screen(env(homeStatus())) { HomeScreen(it) }
        compose.onNodeWithText("Aus · geteilte Sprachnachrichten: Textmodell fehlt").assertExists()
        compose.onNodeWithText("Offline ohne Textmodell — der Text kommt ohne KI.").assertExists()
    }

    @Test fun homeNurMitShareStufeUndTextmodellIstNeutralAus() {
        offlineOhneTextmodell()
        prefs.refineMode = RefineMode.OFF
        prefs.shareRefineMode = RefineMode.SUMMARIZE
        screen(env(homeStatus(setOf("gemma4_e2b")))) { HomeScreen(it) }
        compose.onNodeWithText("Aus").assertExists()
        compose.onNodeWithText("Beheben").assertDoesNotExist()
    }

    /** Gespeicherte Stufe "Aus", ein eigener Modus laeuft: Zeile und Banner sagen dasselbe (Kompass 01a2a187). */
    @Test fun homeMitEigenemModusOhneTextmodellWarnenZeileUndBannerGemeinsam() {
        offlineOhneTextmodell()
        prefs.refineMode = RefineMode.OFF
        eigenerModusLaeuft()
        screen(env(homeStatus())) { HomeScreen(it) }
        compose.onNodeWithText("Brief · Textmodell fehlt — Text ohne KI").assertExists()
        compose.onNodeWithText("Offline ohne Textmodell — der Text kommt ohne KI.").assertExists()
        compose.onNodeWithText("Aus").assertDoesNotExist()
    }

    @Test fun homeMitEigenemModusUndTextmodellRechnetLokal() {
        offlineOhneTextmodell()
        prefs.refineMode = RefineMode.OFF
        eigenerModusLaeuft()
        screen(env(homeStatus(setOf("gemma4_e2b")))) { HomeScreen(it) }
        compose.onNodeWithText("Brief · lokal · Gemma 4 E2B").assertExists()
        compose.onNodeWithText("Beheben").assertDoesNotExist()
    }

    @Test fun homeMitGeladenemTextmodellRechnetLokalOhneBanner() {
        offlineOhneTextmodell()
        screen(env(homeStatus(setOf("gemma4_e2b")))) { HomeScreen(it) }
        compose.onNodeWithText("Glätten · lokal · Gemma 4 E2B").assertExists()
        compose.onNodeWithText("Beheben").assertDoesNotExist()
    }

    @Test fun homeUeberspringenOhneEigenenZugangIstNeutral() {
        offlineOhneTextmodell(OfflineRefineRule.SKIP)
        screen(env(homeStatus())) { HomeScreen(it) }
        compose.onNodeWithText("Glätten · offline übersprungen").assertExists()
        compose.onNodeWithText("Beheben").assertDoesNotExist()
    }

    /** Eigener, vollstaendiger Online-Zugang fuer die Textverbesserung. */
    private fun eigenerZugang() {
        prefs.llmProviderId = "groq"
        prefs.llmKey = "gsk"
    }

    @Test fun homeOnlineOhneNetzLokalMitZugangOhneTextmodellSagtNichtTextOhneKi() {
        offlineOhneTextmodell(OfflineRefineRule.ONLINE_LOCAL)
        eigenerZugang()
        screen(env(homeStatus())) { HomeScreen(it) }
        // Mit Netz geht der Text online — nur ohne Netz kommt er ohne KI.
        compose.onNodeWithText(" · ohne Netz ohne KI", substring = true).assertExists()
        compose.onNodeWithText("Offline ohne Textmodell — ohne Netz kommt der Text ohne KI.").assertExists()
        compose.onNodeWithText("Glätten · Textmodell fehlt — Text ohne KI").assertDoesNotExist()
        compose.onNodeWithText("Offline ohne Textmodell — der Text kommt ohne KI.").assertDoesNotExist()
    }

    @Test fun pflichtkarteMitEigenemZugangSagtWasUeberspringenBewirkt() {
        offlineOhneTextmodell(OfflineRefineRule.ONLINE_LOCAL)
        eigenerZugang()
        screen(env(SystemStatus(installedModels = setOf("small")))) { RecognitionScreen(it) }
        compose.onNodeWithText("Mit Netz verbessert dein Online-Zugang, ohne Netz ein lokales Modell:", substring = true).assertExists()
        compose.onNodeWithText("dann kommt der Text ohne Netz ohne KI.", substring = true).assertExists()
    }

    @Test fun pflichtkarteLokalMitEigenemZugangUeberspringenGehtOnline() {
        offlineOhneTextmodell(OfflineRefineRule.LOCAL)
        eigenerZugang()
        screen(env(SystemStatus(installedModels = setOf("small")))) { RecognitionScreen(it) }
        compose.onNodeWithText("dann verbessert mit Netz dein Online-Zugang, sonst kommt der Text ohne KI.", substring = true).assertExists()
    }

    @Test fun homeOnlineOhneNetzLokalNenntDasOnlineModell() {
        offlineOhneTextmodell(OfflineRefineRule.ONLINE_LOCAL)
        prefs.llmProviderId = "groq"
        prefs.llmKey = "gsk"
        screen(env(homeStatus(setOf("gemma4_e2b")))) { HomeScreen(it) }
        compose.onNodeWithText(" · ohne Netz lokal", substring = true).assertExists()
    }

    @Test fun hubNenntDieRegelNurOfflineMitStufe() {
        offlineOhneTextmodell(OfflineRefineRule.ONLINE_LOCAL)
        prefs.removeFillers = false
        prefs.autoCapitalize = false
        prefs.trailingSpace = false
        screen(env(homeStatus())) { SettingsHubScreen(it) }
        compose.onNodeWithText("Diktat: Glätten · Sprachnachrichten: Aus · online, ohne Netz lokal").assertExists()
    }

    @Test fun hubOhneRegelBeiStufeAus() {
        offlineOhneTextmodell()
        prefs.refineMode = RefineMode.OFF
        prefs.removeFillers = true
        screen(env(homeStatus())) { SettingsHubScreen(it) }
        compose.onNodeWithText("lokal bei Offline", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Diktat: Aus · Sprachnachrichten: Aus").assertExists()
    }

    @Test fun hubNenntDasOfflineModellInDerSpracherkennung() {
        // Neuaufbau: keine Zeile "Offline-Modelle" mehr — die Spracherkennung nennt das geladene Modell.
        prefs.engine = Engine.OFFLINE
        val status = SystemStatus(installedModels = setOf("small"), installedTextModels = setOf("gemma4_e2b"), modelsUsedBytes = 3_000_000_000)
        screen(env(status)) { SettingsHubScreen(it) }
        compose.onNodeWithText("Offline · Small (${size(ModelCatalog.SMALL.bytes)})").assertExists()
        compose.onNodeWithText("Offline-Modelle").assertDoesNotExist()
    }

    @Test fun hubSagtOfflineOhneGeladenesModell() {
        prefs.engine = Engine.OFFLINE
        screen(env(SystemStatus(totalRamBytes = 16L shl 30))) { SettingsHubScreen(it) }
        compose.onNodeWithText("Offline · kein Modell geladen").assertExists()
    }
}
