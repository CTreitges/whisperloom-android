package com.chris.whisperloom.overlay

import android.accessibilityservice.AccessibilityService
import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import android.os.Looper
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.R
import com.chris.whisperloom.a11y.TextInserterAccessibilityService
import com.chris.whisperloom.history.History
import com.chris.whisperloom.llm.OfflineRefineFixture
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowToast
import org.robolectric.shadows.ShadowWindowManagerImpl
import org.robolectric.util.ReflectionHelpers

/**
 * Diktat bei Fokuswechsel waehrend der Transkription (EXTRA-FOKUS-DIKTAT, Folge von #67).
 *
 * Echte Naht: Knopf-Dienst und Bedienungshilfe laufen beide; der Knopf startet am gemeldeten Feld, das Diktat-Ende
 * fragt die echte Bedienungshilfe (Passwort, Wirt, Einfuegen). Ersetzt ist nur die Plattform-Abfrage
 * `findFocus(FOCUS_INPUT)` ([TextInserterAccessibilityService.inputFocusLookup]), die Robolectric nicht nachbildet,
 * und der Kind-Abruf der Knoten. Fokuswechsel kommen wie am Geraet als Ereignis an die Bedienungshilfe.
 *
 * Seit #67 sperrte jeder nicht editierbare Fokus mit grossem Teilbaum oder WebView beim Diktat-Ende Verlauf und
 * Zwischenablage mit der Meldung "Passwortfeld". Gesperrt bleibt nur ein Diktat, das am K2-Wirt begann, und ein
 * Diktat, dessen Fokus jetzt wirklich in einem Passwortfeld steht.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FocusLossDictationTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val fixture = OfflineRefineFixture(app)
    private val view = View(app)
    private var nextId = 1
    private val originalLookup = TextInserterAccessibilityService.inputFocusLookup
    private var a11y: ServiceController<TextInserterAccessibilityService>? = null
    private var bubbleController: ServiceController<FloatingMicService>? = null
    private lateinit var bubble: View

    /** Fokus, den die Bedienungshilfe gerade sieht (ueber alle Fenster und im aktiven Fenster). */
    private var fokus: AccessibilityNodeInfo? = null

    /** Echter Knoten mit eigener Kennung; Kinder wie am Geraet ueber getChild, Text lesen ist verboten. */
    private inner class Knoten(
        editable: Boolean = false,
        focused: Boolean = false,
        password: Boolean = false,
        inputType: Int = InputType.TYPE_NULL,
        val kinder: List<AccessibilityNodeInfo> = emptyList(),
        klasse: String? = null,
        windowId: Int = APP_FENSTER,
    ) : AccessibilityNodeInfo() {
        init {
            setSource(view, nextId++)
            ReflectionHelpers.setField(this, "mWindowId", windowId)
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

    /** Wurzel des aktiven Fensters: ihr findFocus liefert den aktuellen Fokus (wie am Geraet). */
    private inner class Wurzel : AccessibilityNodeInfo() {
        init { setSource(view, nextId++) }
        override fun findFocus(focus: Int): AccessibilityNodeInfo? = fokus
    }

    private fun fenster(type: Int): AccessibilityWindowInfo = AccessibilityWindowInfo().also {
        ReflectionHelpers.callInstanceMethod<Unit>(
            it, "setType", ReflectionHelpers.ClassParameter.from(Int::class.javaPrimitiveType, type),
        )
    }

    @Before fun aufbau() {
        fixture.setUp()
        History.clear(app)
        ShadowSettings.setCanDrawOverlays(true)
        TextInserterAccessibilityService.inputFocusLookup = { fokus }
    }

    @After fun abbau() {
        TextInserterAccessibilityService.inputFocusLookup = originalLookup
        fixture.tearDown()
        bubbleController?.destroy()
        a11y?.destroy()
        History.clear(app)
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun clip(): String? =
        app.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()

    /**
     * Bedienungshilfe verbinden (Fenster: App + Tastatur, Fokus [start]), dann den Knopf-Dienst anlegen.
     * [unknownFields] = Schalter "Knopf auch an unbekannten Feldern" (K2).
     */
    private fun starten(start: AccessibilityNodeInfo, unknownFields: Boolean = false) {
        Prefs(app).bubbleUnknownFields = unknownFields
        fokus = start
        val c = Robolectric.buildService(TextInserterAccessibilityService::class.java).create()
        a11y = c
        val shadow = Shadow.extract<org.robolectric.shadows.ShadowAccessibilityService>(c.get())
        shadow.setWindows(listOf(fenster(AccessibilityWindowInfo.TYPE_APPLICATION), fenster(AccessibilityWindowInfo.TYPE_INPUT_METHOD)))
        shadow.setRootInActiveWindow(Wurzel())
        ReflectionHelpers.callInstanceMethod<Unit>(c.get(), "onServiceConnected")
        idle()
        bubbleController = Robolectric.buildService(FloatingMicService::class.java).create()
        idle()
        bubble = knopf()
        assertNotNull("Knopf-Dienst hat das Feld gemeldet bekommen", TextInserterAccessibilityService.currentFocus()?.field)
    }

    /** Knopf-View im Overlay (WindowManager der Bedienungshilfe oder des Dienstes). */
    private fun knopf(): View {
        val managers = listOfNotNull(
            TextInserterAccessibilityService.overlayWindowManager(),
            bubbleController!!.get().getSystemService(Context.WINDOW_SERVICE) as WindowManager,
        )
        return managers.flatMap { Shadow.extract<ShadowWindowManagerImpl>(it).views }.distinct()
            .single { (it.layoutParams as WindowManager.LayoutParams).title == FloatingMicService.WINDOW_TITLE }
            .findViewById(R.id.bubble)
    }

    /** Fokus wechselt, die Bedienungshilfe bekommt das Ereignis wie am Geraet. */
    private fun fokusWechselt(neu: AccessibilityNodeInfo?) {
        fokus = neu
        a11y!!.get().onAccessibilityEvent(AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED))
        idle()
    }

    /** Tippen (Aufnahme), Fokus wechselt waehrend der Aufnahme bzw. vor dem Ende, Tippen (senden), bis eine Meldung kommt. */
    private fun diktierenMitFokuswechsel(neu: AccessibilityNodeInfo?) {
        bubble.performClick()
        fixture.awaitRecorded()
        fokusWechselt(neu)
        val vorher = ShadowToast.shownToastCount()
        bubble.performClick()
        fixture.waitFor("Diktat-Ende ohne Meldung") { ShadowToast.shownToastCount() > vorher }
    }

    private fun normalesFeld() = Knoten(editable = true, focused = true, inputType = InputType.TYPE_CLASS_TEXT)

    private fun grosseListe() = Knoten(focused = true, kinder = List(TextInserterAccessibilityService.MAX_FOCUS_NODES + 1) { Knoten() })

    private val passwortGesperrt get() = app.getString(R.string.float_password_blocked)

    private fun assertKopiertUndImVerlauf() {
        val toast = ShadowToast.getTextOfLatestToast()
        assertTrue("Diktat kopiert statt verworfen, Meldung war: $toast", clip() != null)
        assertEquals("Diktat im Verlauf", 1, History.count(app))
        assertFalse("keine Passwort-Meldung", toast == passwortGesperrt)
    }

    // --- Fehlerklasse: Fokuswechsel auf nicht editierbaren Knoten, Start an normalem Feld -------------

    @Test fun listeMitMehrAls400KnotenVerwirftDasDiktatNicht() {
        starten(normalesFeld())
        diktierenMitFokuswechsel(grosseListe())
        assertKopiertUndImVerlauf()
    }

    @Test fun appWechselZuWebViewWirtVerwirftDasDiktatNicht() {
        starten(normalesFeld())
        // Andere App (Browser) im Vordergrund: Fokus auf dem nicht editierbaren WebView-Wirt, kein Feld fokussiert.
        val browser = Knoten(focused = true, klasse = "android.webkit.WebView", windowId = ANDERES_FENSTER,
            kinder = listOf(Knoten(windowId = ANDERES_FENSTER, kinder = listOf(Knoten(windowId = ANDERES_FENSTER)))))
        diktierenMitFokuswechsel(browser)
        assertKopiertUndImVerlauf()
    }

    @Test fun bildschirmAusVerwirftDasDiktatNicht() {
        starten(normalesFeld())
        diktierenMitFokuswechsel(null)
        assertKopiertUndImVerlauf()
    }

    // --- Negativfaelle: gesperrt bleibt, wer im Passwortfeld steht oder am K2-Wirt begann ---------------

    @Test fun passwortfeldAmEndeBleibtGesperrt() {
        starten(normalesFeld())
        diktierenMitFokuswechsel(Knoten(editable = true, focused = true, password = true, inputType = InputType.TYPE_CLASS_TEXT))
        assertEquals(passwortGesperrt, ShadowToast.getTextOfLatestToast())
        assertNull("nichts in der Zwischenablage", clip())
        assertEquals(0, History.count(app))
    }

    @Test fun k2WirtUndPasswortfeldAmEndeBleibtGesperrt() {
        starten(Knoten(focused = true), unknownFields = true) // eigener Editor ohne editierbaren Knoten
        diktierenMitFokuswechsel(Knoten(editable = true, focused = true, password = true, inputType = InputType.TYPE_CLASS_TEXT))
        assertEquals(passwortGesperrt, ShadowToast.getTextOfLatestToast())
        assertNull("nichts in der Zwischenablage", clip())
        assertEquals(0, History.count(app))
    }

    /** Start am K2-Wirt, Ende an einem unklaren Wirt: weiter gesperrt, aber mit eigener Meldung ohne Passwortbezug. */
    @Test fun k2WirtUndUnklarerWirtAmEndeSperrtOhnePasswortMeldung() {
        starten(Knoten(focused = true), unknownFields = true)
        diktierenMitFokuswechsel(grosseListe())
        val toast = ShadowToast.getTextOfLatestToast()
        assertNull("nichts in der Zwischenablage", clip())
        assertEquals(0, History.count(app))
        assertFalse("Meldung ohne Passwortbezug, war: $toast", toast.contains("Passwort"))
    }

    private companion object {
        const val APP_FENSTER = 7
        const val ANDERES_FENSTER = 8
    }
}
