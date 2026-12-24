package com.chris.whisperloom.ui

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.R
import com.chris.whisperloom.RefinePlan
import com.chris.whisperloom.api.TextRefiner
import com.chris.whisperloom.whisper.OfflineNotAvailableException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

/**
 * Laengen der Erklaer- und Anleitungstexte (Spec 3.7.1 §0/§8): kurz genug, um sie neben einer
 * Illustration zu lesen. Gezaehlt wird der sichtbare Text; jede Illustration hat einen Bildtext.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AnleitungsTexteTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    /** Alle Strings der App (nonTransitiveRClass: nur die eigenen), Name -> sichtbarer Text. */
    private val texte: Map<String, String> =
        R.string::class.java.fields.associate { it.name to ctx.getString(it.getInt(null)) }

    /** Name -> Laenge aller Texte aus [auswahl], die laenger als [max] sind. */
    private fun zuLang(auswahl: Map<String, String>, max: Int) =
        auswahl.filterValues { it.length > max }.mapValues { it.value.length }

    @Test fun keinErklaertextIstLaengerAls200Zeichen() {
        // Ausnahmen: die Play-Pflichttexte der Prominent Disclosure bleiben wortgleich;
        // "Eigener Server" in der Hilfe darf als drei kurze Zeilen bis 220 Zeichen haben.
        val auswahl = texte.filterKeys { !it.startsWith("disclosure_") && it != "help_s4_body" }
        assertEquals(emptyMap<String, Int>(), zuLang(auswahl, 200))
        assertEquals(emptyMap<String, Int>(), zuLang(texte.filterKeys { it == "help_s4_body" }, 220))
    }

    @Test fun gekuerztesVokabularSagtBeiEinemBegriffWird() {
        // Plural statt String: "1 von 3 Begriffen werden" war falsch. Als <plurals> faellt der Text
        // aus [texte] heraus, deshalb die 200-Zeichen-Grenze hier noch einmal.
        val res = ctx.resources
        val eins = res.getQuantityString(R.plurals.vocab_usage_truncated, 1, 1, 3)
        val mehr = res.getQuantityString(R.plurals.vocab_usage_truncated, 2, 2, 3)
        assertTrue(eins, eins.startsWith("1 von 3 Begriffen wird mitgeschickt:"))
        assertTrue(mehr, mehr.startsWith("2 von 3 Begriffen werden mitgeschickt:"))
        assertEquals(emptyMap<String, Int>(), zuLang(mapOf("one" to eins, "other" to mehr), 200))
    }

    @Test fun ramGrenzenHeissenRamNichtGeraetespeicher() {
        // "Geraetespeicher" ist im Deutschen der Flash-Speicher — die Grenzen (6/8 GB) meinen den Arbeitsspeicher.
        assertEquals(emptyMap<String, String>(), texte.filterValues { it.contains("Gerätespeicher") })
        listOf("models_large_sub", "models_gemma_e2b_sub").forEach { assertTrue(it, texte.getValue(it).contains("ab 6 GB RAM")) }
        assertTrue(texte.getValue("models_gemma_e4b_sub").contains("ab 8 GB RAM"))
    }

    @Test fun lizenzenNennenDasLokaleTextmodell() {
        // 3.8.5: LiteRT-LM (mit Gson) steckt im APK, Gemma 4 wird nachgeladen — beides gehoert in "Ueber" und die Hilfe.
        val lizenz = texte.getValue("about_license")
        listOf("LiteRT-LM", "Gson", "Gemma 4").forEach { assertTrue("$it fehlt: $lizenz", lizenz.contains(it)) }
    }

    @Test fun lizenzhinweiseDerInLiteRtLmGelinktenBibliothekenLiegenImApk() {
        // liblitertlm_jni.so linkt u. a. BSD- und MPL-Komponenten: deren Hinweise muessen mit ins APK.
        val bytes = ctx.assets.open("licenses/litertlm-0.16.1-THIRD_PARTY_NOTICE.txt").use { it.readBytes() }
        assertEquals("unveraendert aus litertlm-android-0.16.1.aar", 2_053_178, bytes.size)
        val notice = bytes.toString(Charsets.UTF_8)
        listOf("Abseil", "XNNPACK", "Protocol Buffers", "Eigen 3", "ICU4C", "Darts-clone").forEach {
            assertTrue("$it fehlt", notice.contains("\n$it:\n"))
        }
        val hinweis = texte.getValue("about_license_litertlm")
        assertTrue(hinweis, hinweis.contains("assets/licenses/"))
    }

    @Test fun datenschutzOfflineNenntDasLokaleTextmodell() {
        // Offline verbessert ab Werk das lokale Textmodell: "mit Textverbesserung geht der Text ins Netz" stimmt nicht mehr.
        val offline = texte.getValue("help_s6_offline")
        assertTrue(offline, offline.contains("lokalen Textmodell"))
    }

    @Test fun bedienungshilfeSagtWasSieVomFeldLiest() {
        // 3.9.0: Sie liest Text und Cursor des Zielfelds und prueft isPassword fuer den Verlauf —
        // "liest nichts mit / speichert nichts" stimmt nicht mehr (Android-Dialog, Play-Hinweis, Hilfe).
        listOf("a11y_description", "disclosure_a11y_body", "help_s6_a11y").forEach { name ->
            val text = texte.getValue(name)
            assertTrue("$name: $text", text.contains("Passwortfeld"))
            listOf("nichts mitgelesen", "liest nichts mit", "speichert nichts").forEach { assertTrue("$name: $it", !text.contains(it)) }
        }
        listOf("a11y_description", "disclosure_a11y_body").forEach { assertTrue(it, texte.getValue(it).contains("Verlauf")) }
    }

    @Test fun verlaufVersprichtBeimKnopfKeinInkognito() {
        // Der Knopf kennt das Zielfeld nur ueber die Bedienungshilfe, und die sieht kein Inkognito-Flag.
        val sub = texte.getValue("history_save_switch_sub")
        assertTrue(sub, sub.contains("beim Knopf Passwortfelder, wenn die Bedienungshilfe an ist"))
    }

    @Test fun tutorialSeitenHabenHoechstens180Zeichen() {
        // Einsteiger-Tour seit 4.0 mit Praefix tut_ (tut_p1_body), Pro Widgets weiter tutorial_pro_.
        val seiten = texte.filterKeys { it.matches(Regex("tut_p\\d+_body|tutorial_(pro_)?p\\d+_body")) }
        assertTrue("tut_p1_body fehlt", "tut_p1_body" in seiten)
        assertEquals("4 Einsteiger- und 6 Pro-Widgets-Seiten", 10, seiten.size)
        assertEquals(emptyMap<String, Int>(), zuLang(seiten, 180))
        // Knopf-Kapitel der Tour und seine Zeile in der Hilfe (WA-TUTORIAL).
        val knopf = texte.filterKeys { it.matches(Regex("tut_bubble_\\w+_body|tut_help_\\w+")) }
        assertTrue("Knopf-Kapitel fehlt", knopf.size >= 6)
        assertEquals(emptyMap<String, Int>(), zuLang(knopf, 180))
        // Heft "Neue Funktionen" (WA-TUTORIAL): neue Texte nur mit Praefix tut_.
        val neu = texte.filterKeys { it.matches(Regex("tut_feature_\\w+_body")) }
        assertEquals("4 Seiten Neue Funktionen", 4, neu.size)
        assertEquals(emptyMap<String, Int>(), zuLang(neu, 180))
    }

    @Test fun textverbesserungHeisstModusUndProFunktionen() {
        // 4.0: aus den Stufen wurden Modi, "Erweitert" heisst seit 3.9.1 "Pro-Funktionen" (Kompass 01a25beb-4555).
        // Robolectric liest values-en, wo es eine Uebersetzung gibt (select_locked): dort "Advanced" und "level".
        val alt = Regex("""\bStufen?\b|Erweitert|Advanced|\blevel\b""")
        assertEquals(emptyMap<String, String>(), texte.filterValues { alt.containsMatchIn(it) })
        listOf("kb_slot_locked_pro", "modes_locked_hint", "select_locked", "wa_share_reprocess_locked").forEach {
            val text = texte.getValue(it)
            assertTrue("$it: $text", text.contains("Pro-Funktionen"))
        }
        // Die deutsche Fassung von select_locked liest Robolectric sonst nicht (en-US mit values-en).
        val de = ctx.createConfigurationContext(Configuration(ctx.resources.configuration).apply { setLocale(Locale.GERMAN) })
        val selectDe = de.getString(R.string.select_locked)
        assertTrue(selectDe, selectDe.contains("Pro-Funktionen") && !alt.containsMatchIn(selectDe))
    }

    @Test fun kurztexteUnterIllustrationenUndImAssistentenHabenHoechstens160Zeichen() {
        val kurz = texte.filterKeys {
            it.matches(Regex("help_(s\\d|widgets)_intro|help_s5_body|welcome_body|setup_s\\d[ab]?_body|a11y_description"))
        }
        assertEquals(emptyMap<String, Int>(), zuLang(kurz, 160))
    }

    @Test fun verweiseNennenDieSeitenDerNeuenOrdnung() {
        // 3.9.0: den Menuepunkt "Text" gibt es nicht mehr, die Erkennung heisst "Spracherkennung",
        // die Tastatur "Diktat-Tastatur" und der Knopf "Schwebender Knopf".
        // Neuaufbau: "Erweitert" heisst "Pro-Funktionen", die Seite "Offline-Modelle" gibt es nicht mehr
        // (Whisper-Modelle in der Spracherkennung, Textmodelle auf der Offline-Textverbesserung).
        val alt = Regex("""[›→] Text(?![a-zäöü])|„Text“|unter Erkennung\b|Diktier-Tastatur|chwebende[rm]? Mikro-Knopf|→ Erweitert|„Erweitert“|Offline-Modelle\b""")
        assertEquals(emptyMap<String, String>(), texte.filterValues { alt.containsMatchIn(it) })
        // Meldungen aus dem Code nennen die Seite, auf der man es beheben kann.
        listOf(TextRefiner.MSG_NO_LLM, TextRefiner.MSG_NO_MODEL, TextRefiner.MSG_OFFLINE).forEach { assertTrue(it, it.contains("„KI-Zugang“")) }
        assertTrue(RefinePlan.MSG_LOCAL_MISSING, RefinePlan.MSG_LOCAL_MISSING.contains("„Offline-Textverbesserung“"))
        listOf(OfflineNotAvailableException.MSG_NO_MODEL, OfflineNotAvailableException.MSG_LOAD_FAILED).forEach {
            assertTrue(it, it.contains("unter Spracherkennung"))
        }
    }

    @Test fun jedeIllustrationHatEinenKurzenBildtext() {
        // ill_tutorial_bubble_x -> tut_img_bubble_x (Knopf-Kapitel) und ill_tutorial_feature_x -> tut_img_feature_x
        // (Neue Funktionen; WA-TUTORIAL: neue Texte nur mit Praefix tut_), ill_tutorial_x -> tutorial_img_x (Bestand),
        // sonst ill_x -> img_x.
        val illustrationen = R.drawable::class.java.fields.map { it.name }.filter { it.startsWith("ill_") }
        assertEquals(32, illustrationen.size)
        val bildtexte = illustrationen.associateWith { ill ->
            val name = when {
                ill.startsWith("ill_tutorial_bubble_") -> ill.replace("ill_tutorial_", "tut_img_")
                ill.startsWith("ill_tutorial_feature_") -> ill.replace("ill_tutorial_", "tut_img_")
                ill.startsWith("ill_tutorial_") -> ill.replace("ill_tutorial_", "tutorial_img_")
                else -> ill.replace("ill_", "img_")
            }
            texte[name]
        }
        assertEquals("ohne Bildtext", emptyList<String>(), bildtexte.filterValues { it == null }.keys.toList())
        // Die neuen Bildtexte (img_*, tut_img_*) sind kurz; tutorial_img_share/_result sind aeltere, laengere Texte.
        assertEquals(emptyMap<String, Int>(), zuLang(texte.filterKeys { it.startsWith("img_") || it.startsWith("tut_img_") }, 120))
    }
}
