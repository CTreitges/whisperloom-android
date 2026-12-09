package com.chris.whisperloom.ime

import android.app.Application
import android.inputmethodservice.InputMethodService
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.EditText
import android.widget.ImageButton
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Eingabe-Taste der Tastatur folgt dem Feld (WA-KB-SEND): am echten Dienst, verbunden mit der echten
 * [InputConnection] einer [EditText] — kein Mock an der Editor-Naht. Was die App bekommt, sieht ihr
 * OnEditorActionListener bzw. ihr Text.
 *
 * Die Texte stehen hier woertlich (nicht ueber neue R-Eintraege), damit der Test auch gegen den Stand
 * vor der Aenderung kompiliert und dort rot wird.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KeyboardSendActionTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private lateinit var service: WhisperLoomInputMethodService
    private lateinit var root: View
    private val aktionen = mutableListOf<Int>()

    private val enter: ImageButton get() = root.findViewById(R.id.key_enter)

    @Before fun aufbau() {
        service = Robolectric.buildService(WhisperLoomInputMethodService::class.java).create().get()
        root = service.onCreateInputView()
    }

    @After fun abbau() {
        service.onFinishInputView(true)
        service.onDestroy()
    }

    /** Verbindet den Dienst mit dem Feld wie das System: EditorInfo und InputConnection aus der View. */
    private fun feld(inputType: Int, imeOptions: Int, text: String = "Hallo"): EditText {
        val edit = EditText(app).apply {
            this.inputType = inputType
            this.imeOptions = imeOptions
            setText(text)
            setSelection(text.length)
            setOnEditorActionListener { _, actionId, _ ->
                aktionen += actionId
                true
            }
        }
        val info = EditorInfo()
        val ic = edit.onCreateInputConnection(info)
        setze("mStartedInputConnection", ic)
        setze("mInputEditorInfo", info)
        service.onStartInputView(info, false)
        return edit
    }

    private fun setze(name: String, value: Any?) {
        InputMethodService::class.java.getDeclaredField(name).apply {
            isAccessible = true
            set(service, value)
        }
    }

    @Test fun sendenFeldSchicktUeberDieEditorAktionAb() {
        val edit = feld(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_SEND)
        enter.performClick()
        assertEquals("Senden-Feld muss IME_ACTION_SEND bekommen", listOf(EditorInfo.IME_ACTION_SEND), aktionen)
        assertEquals("Senden darf keinen Zeilenumbruch einfuegen", "Hallo", edit.text.toString())
    }

    @Test fun tasteZeigtSendenImSendenFeld() {
        feld(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_SEND)
        assertEquals("Senden", enter.contentDescription.toString())
    }

    @Test fun suchfeldSuchtUndDieTasteSagtEs() {
        feld(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_SEARCH)
        assertEquals("Suchen", enter.contentDescription.toString())
        enter.performClick()
        assertEquals(listOf(EditorInfo.IME_ACTION_SEARCH), aktionen)
    }

    @Test fun mehrzeiligesFeldBekommtEinenZeilenumbruchStattSenden() {
        // TextView setzt mehrzeiligen Feldern IME_FLAG_NO_ENTER_ACTION — auch bei actionSend.
        val edit = feld(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE, EditorInfo.IME_ACTION_SEND)
        assertEquals("Eingabe", enter.contentDescription.toString())
        enter.performClick()
        assertEquals("Mehrzeilig: keine Editor-Aktion", emptyList<Int>(), aktionen)
        assertEquals("Hallo\n", edit.text.toString())
    }

    @Test fun feldOhneAktionBekommtEnter() {
        val edit = feld(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE, EditorInfo.IME_ACTION_NONE)
        assertEquals("Eingabe", enter.contentDescription.toString())
        enter.performClick()
        assertEquals(emptyList<Int>(), aktionen)
        assertEquals("Hallo\n", edit.text.toString())
    }

    @Test fun derFeldwechselSetztDieTasteNeu() {
        feld(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_SEND)
        feld(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE, EditorInfo.IME_ACTION_NONE)
        assertEquals("Nach dem Wechsel gilt das neue Feld", "Eingabe", enter.contentDescription.toString())
        feld(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_GO)
        assertEquals("Los", enter.contentDescription.toString())
    }

    @Test fun eigeneBeschriftungDesFeldesGilt() {
        val edit = EditText(app).apply {
            inputType = InputType.TYPE_CLASS_TEXT
            setImeActionLabel("Posten", 42)
            setOnEditorActionListener { _, actionId, _ ->
                aktionen += actionId
                true
            }
        }
        val info = EditorInfo()
        setze("mStartedInputConnection", edit.onCreateInputConnection(info))
        setze("mInputEditorInfo", info)
        service.onStartInputView(info, false)
        assertEquals("Posten", enter.contentDescription.toString())
        enter.performClick()
        assertEquals(listOf(42), aktionen)
    }
}
