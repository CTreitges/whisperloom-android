package com.chris.whisperloom.a11y


import android.content.Context
import android.text.InputType
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser
import java.io.File

/**
 * Alternative Textfelder (WA-ALTFIELD-FIX, Matrix WA-ALTFIELD-REPRO).
 *
 * K1 Web-Felder: `findFocus(FOCUS_INPUT)` liefert bei WebView/Chromium den nicht editierbaren Wirt; das fokussierte
 * HTML-Feld ist ein virtuelles Kind. Die Knoten hier sind echte [AccessibilityNodeInfo] mit echten Flags und
 * Kennungen (`setSource`); ersetzt ist nur der Kind-Abruf, der am Geraet ueber die Bedienungshilfen-Verbindung laeuft.
 * Jeder Knoten wirft, wenn sein Text gelesen wird — die Erkennung darf nur Flags lesen (Bedrohungsmodell).
 *
 * K2 eigene Editoren: nur mit dem Schalter "Knopf auch an unbekannten Feldern" (Standard aus), nie Passwort,
 * Einfuegen immer ueber die Zwischenablage.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AltFieldDetectionTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val view = View(ctx)
    private var nextId = 1

    /** Echter Knoten mit eigener Kennung; Kinder wie am Geraet ueber getChild, Text lesen ist verboten. */
    private inner class Knoten(
        editable: Boolean = false,
        focused: Boolean = false,
        password: Boolean = false,
        inputType: Int = InputType.TYPE_NULL,
        val kinder: List<AccessibilityNodeInfo> = emptyList(),
        klasse: String? = null,
    ) : AccessibilityNodeInfo() {
        init {
            setSource(view, nextId++)
            isEditable = editable
            isFocused = focused
            isPassword = password
            this.inputType = inputType
            className = klasse
        }

        override fun getChildCount(): Int = kinder.size
        override fun getChild(index: Int): AccessibilityNodeInfo? = kinder.getOrNull(index)
        override fun getText(): CharSequence = throw AssertionError("Feldinhalt gelesen")
        override fun getHintText(): CharSequence = throw AssertionError("Platzhalter gelesen")
    }

    private val ime = AccessibilityWindowInfo.TYPE_INPUT_METHOD
    private val app = AccessibilityWindowInfo.TYPE_APPLICATION

    /** WebView-Wirt (nicht editierbar) → Seite → Formular → fokussiertes HTML-Feld, wie im uiautomator-Dump (logs/16). */
    private fun webView(feld: AccessibilityNodeInfo, nachbarn: Int = 2) = Knoten(
        focused = true,
        kinder = listOf(
            Knoten(kinder = List(nachbarn) { Knoten(editable = true) } + Knoten(kinder = listOf(feld))),
        ),
    )

    // --- K1 Web-Felder: Knopf ------------------------------------------------

    @Test fun k1WebInputZeigtKnopfAmFokussiertenKind() {
        val input = Knoten(editable = true, focused = true, inputType = InputType.TYPE_CLASS_TEXT)
        val focus = TextInserterAccessibilityService.focusOf(listOf(app, ime), webView(input))
        assertEquals(FieldKey(input.windowId, input.hashCode()), focus.field)
        assertFalse(focus.password)
        assertFalse("aufgeloestes Web-Feld ist kein K2-Wirt", focus.unknownHost)
        assertTrue(focus.keyboardOpen)
    }

    @Test fun k1TextareaUndContenteditableZeigenKnopf() {
        val textarea = Knoten(editable = true, focused = true, inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        val contentEditable = Knoten(editable = true, focused = true) // Chromium: EditText ohne Eingabetyp
        for (feld in listOf(textarea, contentEditable)) {
            val focus = TextInserterAccessibilityService.focusOf(listOf(ime), webView(feld))
            assertEquals(FieldKey(feld.windowId, feld.hashCode()), focus.field)
        }
    }

    @Test fun k1NichtFokussierteNachbarfelderZaehlenNicht() {
        // Nur das Kind mit isFocused ist das Feld; editierbare Nachbarn ohne Fokus nicht.
        val wirt = Knoten(focused = true, kinder = listOf(Knoten(editable = true), Knoten(editable = true)))
        assertNull(TextInserterAccessibilityService.focusOf(listOf(ime), wirt).field)
    }

    // --- K1 Web-Felder: Passwort bleibt gesperrt (Negativfall) ---------------

    @Test fun k1WebPasswortfeldBleibtOhneKnopf() {
        val pw = Knoten(editable = true, focused = true, password = true,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)
        val focus = TextInserterAccessibilityService.focusOf(listOf(ime), webView(pw))
        assertTrue("Web-Passwort muss als Passwort gemeldet werden", focus.password)
        assertNotNull(focus.field)
    }

    @Test fun k1WebPasswortOhneEditierbarSperrtVerlaufUndEinfuegen() {
        // Chromium meldet Passwort manchmal ohne isEditable: Verlauf und Einfuegen bleiben trotzdem gesperrt.
        val pw = Knoten(focused = true, password = true)
        val aufgeloest = TextInserterAccessibilityService.resolveInputFocus(webView(pw))
        assertEquals(FocusLock.PASSWORD, TextInserterAccessibilityService.passwordFocus(aufgeloest, null, startedAtUnknownHost = false))
        assertEquals(InsertResult.BLOCKED, TextInserterAccessibilityService.insertInto(pw, "geheim"))
        val focus = TextInserterAccessibilityService.focusOf(listOf(ime), webView(pw), unknownFields = true)
        assertNull("auch mit Schalter kein Knopf am Web-Passwort", focus.field)
    }

    // --- K1 Ereignisweg: Feldwechsel in der WebView ---------------------------

    @Test fun k1DienstAbonniertAuswahlEreignis() {
        val parser = ctx.resources.getXml(R.xml.accessibility_service_config)
        var types = 0
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == XmlPullParser.START_TAG && parser.name == "accessibility-service") {
                types = parser.getAttributeIntValue(ANDROID_NS, "accessibilityEventTypes", 0)
            }
        }
        assertTrue("typeViewTextSelectionChanged fehlt", types and AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED != 0)
        assertTrue(types and AccessibilityEvent.TYPE_VIEW_FOCUSED != 0)
    }

    @Test fun k1AuswahlInAnderemFeldMeldetNeu() {
        val a = Knoten(editable = true, focused = true)
        val b = Knoten(editable = true, focused = true)
        val bisher = FieldKey(a.windowId, a.hashCode())
        assertTrue(TextInserterAccessibilityService.selectionMovedField(bisher, b))
        assertTrue("ohne gemeldetes Feld", TextInserterAccessibilityService.selectionMovedField(null, a))
        assertFalse("Tippen im selben Feld liest nichts neu", TextInserterAccessibilityService.selectionMovedField(bisher, a))
        assertFalse("nicht editierbare Quelle", TextInserterAccessibilityService.selectionMovedField(null, Knoten()))
    }

    // --- Bedrohungsmodell: begrenzt, nur Flags, keine Logs --------------------

    @Test fun suchtHoechstensMaxKnoten() {
        val tief = Knoten(editable = true, focused = true)
        val viele = List(TextInserterAccessibilityService.MAX_FOCUS_NODES) { Knoten() }
        val wirt = Knoten(focused = true, kinder = viele + tief)
        assertEquals("hinter der Grenze wird nicht gesucht", wirt, TextInserterAccessibilityService.resolveInputFocus(wirt))
        val nah = Knoten(focused = true, kinder = viele.take(10) + tief)
        assertEquals(tief, TextInserterAccessibilityService.resolveInputFocus(nah))
    }

    @Test fun ohneTastaturKeineSucheImTeilbaum() {
        val wirt = Knoten(focused = true, kinder = listOf(object : AccessibilityNodeInfo() {
            override fun getChildCount(): Int = throw AssertionError("Teilbaum ohne Tastatur gelesen")
            override fun isFocused(): Boolean = throw AssertionError("Teilbaum ohne Tastatur gelesen")
        }))
        val focus = TextInserterAccessibilityService.focusOf(listOf(app), wirt)
        assertNull(focus.field)
        assertFalse(focus.keyboardOpen)
    }

    @Test fun editierbarerFokusBleibtUnveraendert() {
        val feld = Knoten(editable = true, focused = true)
        assertEquals(feld, TextInserterAccessibilityService.resolveInputFocus(feld))
        assertNull(TextInserterAccessibilityService.resolveInputFocus(null))
    }

    @Test fun feldErkennungSchreibtKeineLogs() {
        val dir = listOf("src/main/java/com/chris/whisperloom/a11y", "app/src/main/java/com/chris/whisperloom/a11y")
            .map { File(it) }.first { it.isDirectory }
        val treffer = dir.listFiles()!!.filter { f ->
            val code = f.readText()
            listOf("Log.", "println(", "Timber").any(code::contains)
        }
        assertEquals("Bedienungshilfe darf nichts loggen", emptyList<File>(), treffer)
    }

    // --- K2 eigene Editoren: nur mit Schalter ---------------------------------

    private fun eigenerEditor(password: Boolean = false, inputType: Int = InputType.TYPE_NULL) =
        Knoten(focused = true, password = password, inputType = inputType) // android.view.View mit InputConnection

    @Test fun k2OhneSchalterKeinKnopf() {
        assertNull(TextInserterAccessibilityService.focusOf(listOf(ime), eigenerEditor()).field)
    }

    @Test fun k2MitSchalterKnopfBeiOffenerTastatur() {
        val editor = eigenerEditor()
        val focus = TextInserterAccessibilityService.focusOf(listOf(app, ime), editor, unknownFields = true)
        assertEquals(FieldKey(editor.windowId, editor.hashCode()), focus.field)
        assertFalse(focus.password)
        assertTrue("K2-Wirt fuer das Diktat-Ende gemerkt", focus.unknownHost)
        assertNull("ohne Tastatur kein Feld", TextInserterAccessibilityService.focusOf(listOf(app), editor, unknownFields = true).field)
    }

    @Test fun k2NiePasswort() {
        val pin = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        for (editor in listOf(eigenerEditor(password = true), eigenerEditor(inputType = pin))) {
            assertNull(TextInserterAccessibilityService.focusOf(listOf(ime), editor, unknownFields = true).field)
        }
    }

    // --- K2 nie an einem Wirt, hinter dem ein Passwort liegen kann (Pruefer review-1) ---

    /** Knopf und Verlauf am Fokus [wirt] mit eingeschaltetem K2-Schalter, so wie Sichtbarkeit und Diktat sie sehen. */
    private fun k2Knopf(wirt: AccessibilityNodeInfo) =
        TextInserterAccessibilityService.focusOf(listOf(app, ime), wirt, unknownFields = true).field
    private fun verlaufGesperrt(wirt: AccessibilityNodeInfo) =
        TextInserterAccessibilityService.passwordFocus(TextInserterAccessibilityService.resolveInputFocus(wirt), null, startedAtUnknownHost = true) != FocusLock.NONE

    @Test fun k2KeinKnopfAmWebWirtMitPasswortHinterDerGrenze() {
        // Die K1-Aufloesung bricht an der Grenze ab; das fokussierte Web-Passwort dahinter bleibt ungesehen.
        val pw = Knoten(focused = true, password = true)
        val viele = List(TextInserterAccessibilityService.MAX_FOCUS_NODES) { Knoten() }
        val wirt = Knoten(focused = true, kinder = viele + pw, klasse = WEB_VIEW)
        assertNull("kein Knopf", k2Knopf(wirt))
        // Diktat endet hier: Passwort-Weg → kein Verlauf, BLOCKED statt Zwischenablage (FloatingMicService).
        assertTrue("kein Verlauf, keine Zwischenablage", verlaufGesperrt(wirt))
        // Ohne Klassennamen (Chromium-Wirt anderer Art) entscheidet die Grenze allein.
        val ohneKlasse = Knoten(focused = true, kinder = viele + Knoten(focused = true, password = true))
        assertNull(k2Knopf(ohneKlasse))
        assertTrue(verlaufGesperrt(ohneKlasse))
    }

    @Test fun k2KeinKnopfAmWirtMitPasswortOhneFokus() {
        // Aufloesung findet kein Kind mit isFocused (Chromium meldet den Fokus spaet): Passwort im Teilbaum sperrt.
        val wirt = Knoten(focused = true, kinder = listOf(Knoten(kinder = listOf(Knoten(editable = true, password = true)))))
        assertNull(k2Knopf(wirt))
        assertTrue(verlaufGesperrt(wirt))
        val pin = Knoten(focused = true, kinder = listOf(
            Knoten(inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD),
        ))
        assertNull("Passwort nur nach Eingabetyp", k2Knopf(pin))
    }

    @Test fun k2KeinKnopfAmWirtMitWebInhalt() {
        // Web-Inhalt ist K1; findet die Aufloesung dort kein Feld, ist es kein eigener Editor.
        val wirt = Knoten(focused = true, kinder = listOf(Knoten(klasse = WEB_VIEW, kinder = listOf(Knoten()))))
        assertNull(k2Knopf(wirt))
        assertNull(k2Knopf(Knoten(focused = true, klasse = WEB_VIEW)))
    }

    @Test fun k2EigenerEditorMitKindernBehaeltKnopf() {
        // Termux/Docs-artig: eigener Editor mit ein paar nicht editierbaren Kindern, kein Web, kein Passwort.
        val editor = Knoten(focused = true, kinder = List(5) { Knoten(kinder = listOf(Knoten())) }, klasse = "com.termux.view.TerminalView")
        assertEquals(FieldKey(editor.windowId, editor.hashCode()), k2Knopf(editor))
        assertFalse("Verlauf bleibt", verlaufGesperrt(editor))
        assertFalse(verlaufGesperrt(eigenerEditor()))
    }

    @Test fun k2EinfuegenNieDirektSondernZwischenablage() {
        // Einfuegeziel ist nur ein editierbarer Knoten: das unbekannte Feld faellt durch → FAILED → "Kopiert — einfuegen".
        val ziel = TextInserterAccessibilityService.resolveInputFocus(eigenerEditor())?.takeIf { it.isEditable }
        assertNull(ziel)
        assertEquals(InsertResult.FAILED, TextInserterAccessibilityService.insertInto(ziel, "Hallo"))
    }

    // --- Einstellung: additiv, Standard aus (Daten-Erhalt) ---------------------

    @Test fun schalterStandardAusUndVorbestandBleibt() {
        val sp = ctx.getSharedPreferences("whisperloom", Context.MODE_PRIVATE)
        sp.edit().clear().putBoolean(Prefs.KEY_BUBBLE_ENABLED, true).putBoolean("hold_to_talk", false).commit()
        val p = Prefs(ctx)
        val vorher = sp.all.toMap() // nach der Migration beim Start
        assertFalse("Standard aus", p.bubbleUnknownFields)
        assertEquals("Lesen schreibt nichts", vorher, sp.all.toMap())
        p.bubbleUnknownFields = true
        assertTrue(Prefs(ctx).bubbleUnknownFields)
        assertEquals(vorher + (Prefs.KEY_BUBBLE_UNKNOWN_FIELDS to true), sp.all.toMap())
        assertTrue(p.bubbleEnabled)
        assertFalse(p.holdToTalk)
    }

    private companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
        const val WEB_VIEW = "android.webkit.WebView" // Klassenname des Chromium-Wurzelknotens (WebView und Chrome)
    }
}
