package com.chris.whisperloom.ime

import android.app.Application
import android.content.Intent
import android.inputmethodservice.InputMethodService
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.AppNav
import com.chris.whisperloom.Engine
import com.chris.whisperloom.ui.MainActivity
import com.chris.whisperloom.ui.applyRoute
import com.chris.whisperloom.ui.nav.NavState
import com.chris.whisperloom.ui.nav.RouteRequest
import com.chris.whisperloom.ui.nav.Screen
import com.chris.whisperloom.ui.nav.SetupFacts
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Verlauf-Taste der Tastatur (WA-KB-SEND): der echte Klick am echten Dienst startet die App im Verlauf,
 * und in Passwortfeldern gibt es die Taste nicht.
 *
 * Gesucht wird die Taste ueber ihre Beschreibung und die Route woertlich, damit der Test auch gegen den
 * Stand vor der Aenderung kompiliert und dort rot wird.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KeyboardHistoryKeyTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private lateinit var service: WhisperLoomInputMethodService
    private lateinit var root: View

    @Before fun aufbau() {
        service = Robolectric.buildService(WhisperLoomInputMethodService::class.java).create().get()
        root = service.onCreateInputView()
    }

    @After fun abbau() {
        service.onFinishInputView(true)
        service.onDestroy()
    }

    private fun feld(inputType: Int) {
        val edit = EditText(app).apply { this.inputType = inputType }
        val info = EditorInfo()
        val ic = edit.onCreateInputConnection(info)
        for ((name, value) in listOf("mStartedInputConnection" to ic, "mInputEditorInfo" to info)) {
            InputMethodService::class.java.getDeclaredField(name).apply {
                isAccessible = true
                set(service, value)
            }
        }
        service.onStartInputView(info, false)
    }

    /** Die Verlauf-Taste, gefunden wie TalkBack sie findet: ueber ihre Beschreibung. */
    private fun verlaufTaste(): View? = finde(root) { it.contentDescription?.toString() == "Verlauf öffnen" }

    private fun finde(v: View, pred: (View) -> Boolean): View? {
        if (pred(v)) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) finde(v.getChildAt(i), pred)?.let { return it }
        return null
    }

    @Test fun klickOeffnetDieAppImVerlauf() {
        feld(InputType.TYPE_CLASS_TEXT)
        val taste = verlaufTaste()
        assertNotNull("Keine Verlauf-Taste in der Tastatur", taste)
        assertEquals(View.VISIBLE, taste!!.visibility)
        assertTrue("Verlauf-Taste ohne Klick-Weg", taste.performClick())

        val intent = shadowOf(app).nextStartedActivity
        assertNotNull("Klick startet keine Activity", intent)
        assertEquals(MainActivity::class.java.name, intent.component?.className)
        assertEquals("history", intent.getStringExtra(AppNav.EXTRA_ROUTE))
        assertTrue("Aus dem Dienst braucht es einen eigenen Task", intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    @Test fun dieRouteLandetImVerlaufMitHomeDarunter() {
        val nav = NavState(listOf(Screen.Home))
        val facts = SetupFacts(
            engine = Engine.ONLINE, sttComplete = true, urlValid = true,
            micGranted = true, overlayGranted = true, welcomeSeen = true,
        )
        applyRoute(nav, RouteRequest("history"), facts)
        assertEquals(listOf(Screen.Home, Screen.History), nav.snapshot())
    }

    @Test fun imPasswortfeldGibtEsKeineVerlaufTaste() {
        for (typ in listOf(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD,
        )) {
            feld(InputType.TYPE_CLASS_TEXT)
            assertNotNull("Vorbedingung: im normalen Feld ist die Taste da", verlaufTaste())
            assertEquals(View.VISIBLE, verlaufTaste()!!.visibility)
            feld(typ)
            assertEquals("Passwortfeld (inputType $typ): Taste muss weg sein", View.GONE, verlaufTaste()!!.visibility)
            verlaufTaste()!!.performClick()
            assertNull("Auch ein Klick darf im Passwortfeld nichts oeffnen", shadowOf(app).nextStartedActivity)
        }
    }

    @Test fun nachDemPasswortfeldKommtDieTasteZurueck() {
        feld(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        feld(InputType.TYPE_CLASS_TEXT)
        assertEquals(View.VISIBLE, verlaufTaste()?.visibility)
    }
}
