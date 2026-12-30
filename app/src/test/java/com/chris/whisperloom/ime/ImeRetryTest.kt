package com.chris.whisperloom.ime

import android.Manifest
import android.app.Application
import android.inputmethodservice.InputMethodService
import android.os.Looper
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.widget.ImageButton
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.chris.whisperloom.AppNav
import com.chris.whisperloom.Engine
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.R
import com.chris.whisperloom.RefineMode
import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioRecord
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * „Tippe zum Wiederholen“ am echten Dienst: Nach einem Netz- oder Serverfehler schickt der Finger auf
 * der Mikro-Taste dieselbe Aufnahme noch einmal, statt sie mit einer neuen zu ueberschreiben. Weg ist
 * sie erst ueber das ✕. Der Server ist ein lokaler [HttpServer], das Mikrofon liefert nur, was ein
 * Test bereitstellt (wie [ImePauseTest]).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ImeRetryTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val mikro = Mikro()
    private val eingefuegt = mutableListOf<String>()

    /** Die WAV-Datei jeder Anfrage. */
    private val anfragen = CopyOnWriteArrayList<ByteArray>()

    /** Antwort-Codes der Reihe nach; danach immer 200. */
    private val codes = ArrayDeque<Int>()
    private var server: HttpServer? = null

    private lateinit var service: WhisperLoomInputMethodService
    private lateinit var root: View
    private lateinit var mic: ImageButton

    private val statusText: String get() = root.findViewById<TextView>(R.id.status).text.toString()
    private val discard: ImageButton get() = root.findViewById(R.id.gesture_discard)
    private val send: ImageButton get() = root.findViewById(R.id.gesture_lock)
    private val verlauf: View get() = root.findViewById(R.id.key_history)
    private val band: LevelBandView get() = root.findViewById(R.id.level)

    @Before fun aufbau() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        Prefs(app).apply {
            engine = Engine.ONLINE
            sttProviderId = "custom"
            refineMode = RefineMode.OFF
            trailingSpace = false
        }
        ShadowAudioRecord.setSource(mikro)
        service = Robolectric.buildService(WhisperLoomInputMethodService::class.java).create().get()
        aufbauen()
        val feld = object : BaseInputConnection(root, false) {
            override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
                eingefuegt += text.toString()
                return true
            }

            override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence = ""
        }
        setzen("mStartedInputConnection", feld)
        feld(CHAT, TEXT)
    }

    @After fun abbau() {
        service.onFinishInputView(true)
        service.onDestroy()
        ShadowAudioRecord.clearSource()
        server?.stop(0)
    }

    private fun aufbauen() {
        root = service.onCreateInputView()
        root.measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(660, View.MeasureSpec.EXACTLY),
        )
        root.layout(0, 0, root.measuredWidth, root.measuredHeight)
        mic = root.findViewById(R.id.mic)
    }

    private fun setzen(name: String, wert: Any) {
        InputMethodService::class.java.getDeclaredField(name).apply {
            isAccessible = true
            set(service, wert)
        }
    }

    /** Das Feld, das der Dienst als aktuelles meldet. */
    private fun feld(paket: String, typ: Int, id: Int = 7) = EditorInfo().also {
        it.packageName = paket
        it.fieldId = id
        it.inputType = typ
        setzen("mInputEditorInfo", it)
    }

    private fun serverStarten(port: Int = 0, vararg antworten: Int) {
        codes.addAll(antworten.toList())
        server = HttpServer.create(InetSocketAddress("127.0.0.1", port), 0).apply {
            createContext("/") { ex ->
                anfragen += wav(ex.requestBody.readBytes())
                val body = """{"text":"Hallo Welt."}""".toByteArray()
                ex.sendResponseHeaders(codes.removeFirstOrNull() ?: 200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            start()
            Prefs(app).apiBaseUrl = "http://127.0.0.1:${address.port}/v1"
        }
    }

    /** Die WAV-Datei aus dem Multipart-Koerper (die Trennzeile ist je Anfrage eine andere). */
    private fun wav(body: ByteArray): ByteArray {
        val kopf = "RIFF".toByteArray()
        val start = body.indices.firstOrNull { i -> i + 8 <= body.size && kopf.indices.all { body[i + it] == kopf[it] } }
            ?: return ByteArray(0)
        val laenge = (0..3).sumOf { (body[start + 4 + it].toInt() and 0xff) shl (8 * it) } + 8
        return body.copyOfRange(start, minOf(start + laenge, body.size))
    }

    /** Liefert nur bereitgestellten Ton. Er wiederholt sich nicht im Sekundentakt — so sind zwei Aufnahmen nie gleich. */
    private class Mikro : ShadowAudioRecord.AudioRecordSource {
        private var rest = 0L
        private var leer = CountDownLatch(0)
        private var wert = 0

        @get:Synchronized var gelesen = 0L
            private set

        @Synchronized
        override fun readInShortArray(data: ShortArray, offset: Int, size: Int, blocking: Boolean): Int {
            if (rest <= 0) {
                leer.countDown()
                return 0
            }
            val n = minOf(size.toLong(), rest).toInt()
            for (i in 0 until n) data[offset + i] = (wert++ * 7919 % 15_991 - 8_000).toShort()
            rest -= n
            gelesen += n
            return n
        }

        /** Ton bereitstellen, ohne dass ihn jemand lesen muss. */
        @Synchronized fun bereitstellen(ms: Long) {
            rest += ms * 16 // 16 kHz
        }

        fun sprechen(ms: Long) {
            val fertig = synchronized(this) {
                bereitstellen(ms)
                CountDownLatch(1).also { leer = it }
            }
            assertTrue("Aufnahme hat den Ton nicht gelesen", fertig.await(10, TimeUnit.SECONDS))
        }
    }

    private fun event(action: Int, dx: Float = 0f) {
        val ev = MotionEvent.obtain(0L, 0L, action, mic.width / 2f + dx, mic.height / 2f, 0)
        mic.dispatchTouchEvent(ev)
        ev.recycle()
    }

    private fun down() = event(MotionEvent.ACTION_DOWN)
    private fun up() = event(MotionEvent.ACTION_UP)

    private fun warteAufEnde() {
        val bis = System.currentTimeMillis() + 20_000
        while (statusText == app.getString(R.string.kb_transcribing)) {
            if (System.currentTimeMillis() > bis) fail("Uebertragung endet nicht")
            Thread.sleep(10)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    /** Eine Sekunde halten, sprechen, loslassen — bis die Uebertragung zu Ende ist. */
    private fun diktieren() {
        down()
        mikro.sprechen(1_000)
        up()
        warteAufEnde()
    }

    private fun diktierenBisZumServerfehler() {
        serverStarten(antworten = intArrayOf(500))
        diktieren()
        assertFehler()
        assertEquals(1, anfragen.size)
    }

    private fun assertFehler() = assertEquals(app.getString(R.string.cd_mic_error), mic.contentDescription)

    private fun assertRuhe() = assertEquals(app.getString(R.string.cd_mic), mic.contentDescription)

    /** Zweite Anfrage mit genau derselben Aufnahme, der Text steht im Feld, das Mikrofon blieb zu. */
    private fun assertDieselbeAufnahmeKamAn() {
        assertEquals("Zweite Anfrage", 2, anfragen.size)
        assertTrue("Aufnahme fehlt in der Anfrage", anfragen[0].size > 16_000)
        assertArrayEquals("Nicht dieselbe Aufnahme", anfragen[0], anfragen[1])
        assertEquals(listOf("Hallo Welt."), eingefuegt)
        assertEquals("Neue Aufnahme gestartet", SEKUNDE, mikro.gelesen)
        assertRuhe()
    }

    // --- Wiederholen ------------------------------------------------------------

    @Test fun nachServerfehlerSendetDerTippDieselbeAufnahme() {
        diktierenBisZumServerfehler()
        mikro.bereitstellen(1_000) // eine neue Aufnahme laese das

        down()
        assertEquals(app.getString(R.string.kb_transcribing), statusText)
        assertFalse("Pegelband einer neuen Aufnahme", band.isActive)
        up()
        warteAufEnde()

        assertDieselbeAufnahmeKamAn()
    }

    @Test fun ohneNetzSendetDerTippDieselbeAufnahme() {
        val port = ServerSocket(0).use { it.localPort }
        Prefs(app).apiBaseUrl = "http://127.0.0.1:$port/v1" // dort lauscht niemand
        diktieren()
        assertFehler()
        assertEquals(0, anfragen.size)
        mikro.bereitstellen(1_000)

        serverStarten(port)
        down()
        up()
        warteAufEnde()

        assertEquals(1, anfragen.size)
        // Die ganze Sekunde, 2 Bytes je Sample.
        assertTrue("Aufnahme unvollstaendig: ${anfragen[0].size}", anfragen[0].size >= SEKUNDE * 2)
        assertEquals(listOf("Hallo Welt."), eingefuegt)
        assertEquals("Neue Aufnahme gestartet", SEKUNDE, mikro.gelesen)
    }

    /** Wer aus Gewohnheit haelt oder wischt, startet auch dann keine neue Aufnahme. */
    @Test fun haltenUndWischenNachDemFehlerNimmtNichtNeuAuf() {
        diktierenBisZumServerfehler()
        mikro.bereitstellen(1_000)

        down()
        event(MotionEvent.ACTION_MOVE, 400f)
        warteAufEnde()
        event(MotionEvent.ACTION_UP, 400f)

        assertDieselbeAufnahmeKamAn()
        assertEquals("Nichts festgestellt", View.GONE, send.visibility)
    }

    @Test fun nachDerPauseGesendetUndGescheitertSendetDerTippErneut() {
        serverStarten(antworten = intArrayOf(500))
        down()
        event(MotionEvent.ACTION_MOVE, 400f)
        event(MotionEvent.ACTION_UP, 400f) // festgestellt
        mikro.sprechen(1_000)
        down()
        up() // Pause
        send.performClick()
        warteAufEnde()
        assertFehler()
        assertEquals("Senden-Taste weg", View.GONE, send.visibility)

        down()
        up()
        warteAufEnde()

        assertDieselbeAufnahmeKamAn()
    }

    /** Scheitert auch der zweite Versuch, waehrend der Finger noch liegt, bleibt der Weg zum Verwerfen. */
    @Test fun zweiterFehlerBehaeltAufnahmeUndVerwerfen() {
        serverStarten(antworten = intArrayOf(500, 503))
        diktieren()
        down()
        warteAufEnde()
        up()
        assertFehler()
        assertEquals(View.VISIBLE, discard.visibility)

        down()
        up()
        warteAufEnde()
        assertEquals(3, anfragen.size)
        assertArrayEquals(anfragen[0], anfragen[2])
        assertEquals(listOf("Hallo Welt."), eingefuegt)
        assertEquals("Nach dem Erfolg ist das ✕ weg", View.GONE, discard.visibility)
    }

    /** Fehlt der Zugang, fuehrt der Tipp wie in Ruhe in den Assistenten — ohne die Aufnahme zu verlieren. */
    @Test fun ohneZugangOeffnetDerTippDieEinrichtungUndBehaeltDieAufnahme() {
        diktierenBisZumServerfehler()
        val adresse = Prefs(app).apiBaseUrl
        Prefs(app).apiBaseUrl = ""
        down()
        up()
        assertEquals(app.getString(R.string.kb_not_configured), statusText)
        assertEquals("setup", shadowOf(app).nextStartedActivity?.getStringExtra(AppNav.EXTRA_ROUTE))
        assertFehler()

        Prefs(app).apiBaseUrl = adresse
        down()
        up()
        warteAufEnde()
        assertDieselbeAufnahmeKamAn()
    }

    // --- Verwerfen ----------------------------------------------------------------

    @Test fun dasKreuzVerwirftUndDanachBeginntEineNeueAufnahme() {
        assertEquals("In Ruhe kein ✕", View.GONE, discard.visibility)
        diktierenBisZumServerfehler()
        assertEquals(View.VISIBLE, discard.visibility)
        assertTrue(discard.isClickable)
        assertEquals("Nur Verwerfen, kein Senden daneben", View.GONE, send.visibility)
        assertEquals("Die Verlauf-Taste laege unter dem ✕", View.GONE, verlauf.visibility)

        discard.performClick()
        assertEquals(app.getString(R.string.kb_discarded), statusText)
        assertRuhe()
        assertEquals(View.GONE, discard.visibility)
        assertEquals(View.VISIBLE, verlauf.visibility)

        diktieren()
        assertEquals(2, anfragen.size)
        assertFalse("Neue Aufnahme erwartet", anfragen[0].contentEquals(anfragen[1]))
        assertEquals(listOf("Hallo Welt."), eingefuegt)
    }

    @Test fun talkBackSendetPerKlickUndVerwirftPerAktion() {
        diktierenBisZumServerfehler()
        assertNull("Senden ist der Klick selbst", aktion(R.string.cd_kb_send))
        assertNotNull("Verwerfen fehlt", aktion(R.string.cd_kb_discard))
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_YES, discard.importantForAccessibility)

        mic.performClick()
        warteAufEnde()
        assertDieselbeAufnahmeKamAn()
        assertNull(aktion(R.string.cd_kb_discard))

        codes.add(500)
        diktieren()
        assertFehler()
        assertTrue(mic.performAccessibilityAction(aktion(R.string.cd_kb_discard)!!.id, null))
        assertEquals(app.getString(R.string.kb_discarded), statusText)
        assertRuhe()
    }

    private fun aktion(label: Int) = mic.createAccessibilityNodeInfo().actionList
        .firstOrNull { it.label?.toString() == app.getString(label) }

    // --- Neuaufbau und Feldwechsel ------------------------------------------------

    @Test fun nachNeuaufbauUndWiederoeffnenStehtBeidesNochDa() {
        diktierenBisZumServerfehler()
        aufbauen() // Drehen
        assertEquals(app.getString(R.string.kb_error_kept), statusText)
        assertEquals(View.VISIBLE, discard.visibility)

        service.onFinishInputView(false)
        service.onStartInputView(feld(CHAT, TEXT), false)
        assertEquals(app.getString(R.string.kb_error_kept), statusText)
        assertEquals(View.VISIBLE, discard.visibility)
        assertTrue(discard.isClickable)

        down()
        up()
        warteAufEnde()
        assertDieselbeAufnahmeKamAn()
    }

    @Test fun anderesFeldBeginntFrisch() {
        diktierenBisZumServerfehler()
        service.onFinishInputView(true)
        service.onStartInputView(feld(CHAT, TEXT, id = 8), false)
        assertRuhe()
        assertEquals("Nicht still verworfen", app.getString(R.string.kb_discarded), statusText)
        assertEquals(View.GONE, discard.visibility)
        assertEquals(View.VISIBLE, verlauf.visibility)
    }

    /** Drehen auf dem Umweg ueber die eigene App: zurueck im Chat ist die Aufnahme noch da. */
    @Test fun neuaufbauInDerEigenenAppBehaeltDieAufnahme() {
        diktierenBisZumServerfehler()
        service.onFinishInputView(true)
        service.onStartInputView(feld(app.packageName, TEXT, id = 3), false)
        aufbauen()

        service.onFinishInputView(true)
        service.onStartInputView(feld(CHAT, TEXT), false)
        assertFehler()
        down()
        up()
        warteAufEnde()
        assertDieselbeAufnahmeKamAn()
    }

    /** Scheitert die Uebertragung erst im Passwortfeld, lockt dort kein „Tippe zum Wiederholen“. */
    @Test fun feldwechselWaehrendDesSendensZeigtImPasswortfeldDieSperre() {
        serverStarten(antworten = intArrayOf(500))
        down()
        mikro.sprechen(1_000)
        up()
        service.onStartInputView(feld(CHAT, PASSWORT), true)
        warteAufEnde()
        assertFehler()
        assertEquals(app.getString(R.string.kb_retry_private), statusText)
    }

    @Test fun dieModusLeisteSchliesstBeimWiederholen() {
        diktierenBisZumServerfehler()
        root.findViewById<View>(R.id.key_refine).performClick()
        assertEquals(View.VISIBLE, root.findViewById<View>(R.id.refine_row).visibility)
        down()
        assertFalse("Ausloeser zeigt die Leiste noch als offen", root.findViewById<View>(R.id.key_refine).isSelected)
        up()
        warteAufEnde()
        assertDieselbeAufnahmeKamAn()
    }

    /**
     * Webseiten und Compose melden den Wechsel zwischen zwei Feldern als Neustart desselben Felds. Im
     * Passwortfeld geht die alte Aufnahme nicht raus und kommt nichts Altes hinein; zurueck im
     * Textfeld ist sie noch da.
     */
    @Test fun imPasswortfeldWirdNichtsAltesEingefuegt() {
        diktierenBisZumServerfehler()
        service.onStartInputView(feld(CHAT, PASSWORT), true)
        assertEquals(app.getString(R.string.kb_retry_private), statusText)
        assertEquals("Verwerfen geht auch hier", View.VISIBLE, discard.visibility)

        down()
        up()
        mic.performClick()
        assertEquals(app.getString(R.string.kb_retry_private), statusText)
        assertFehler()
        assertEquals("Nichts gesendet", 1, anfragen.size)
        assertEquals(emptyList<String>(), eingefuegt)

        service.onStartInputView(feld(CHAT, TEXT), true)
        down()
        up()
        warteAufEnde()
        assertDieselbeAufnahmeKamAn()
    }

    @Test fun imInkognitoFeldWirdNichtsAltesEingefuegt() {
        diktierenBisZumServerfehler()
        val inkognito = feld(CHAT, TEXT).also { it.imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING }
        service.onStartInputView(inkognito, true)
        down()
        up()
        assertEquals(app.getString(R.string.kb_retry_private), statusText)
        assertEquals("Nichts gesendet", 1, anfragen.size)
    }

    /** Das Feld fuer den Schluessel in der eigenen App ist ein Passwortfeld: Umweg ja, Einfuegen nein. */
    @Test fun imSchluesselfeldDerEigenenAppBleibtDieAufnahmeLiegen() {
        diktierenBisZumServerfehler()
        service.onFinishInputView(true)
        service.onStartInputView(feld(app.packageName, PASSWORT, id = 3), false)
        down()
        up()
        assertFehler()
        assertEquals("Nichts gesendet", 1, anfragen.size)

        service.onFinishInputView(true)
        service.onStartInputView(feld(CHAT, TEXT), false)
        down()
        up()
        warteAufEnde()
        assertDieselbeAufnahmeKamAn()
    }

    /** Im Passwortfeld gesprochen: dort darf der Tipp wiederholen, in jedem anderen Feld ist es weg. */
    @Test fun ausDemPasswortfeldKommtNichtsInEinAnderesFeld() {
        service.onStartInputView(feld(CHAT, PASSWORT), false)
        serverStarten(antworten = intArrayOf(500, 500))
        diktieren()
        down()
        up()
        warteAufEnde()
        assertEquals("Im selben Passwortfeld geht der zweite Versuch", 2, anfragen.size)
        assertFehler()

        // Auch nicht in ein Feld der eigenen App, dort nur gesperrt.
        service.onStartInputView(feld(app.packageName, TEXT, id = 3), false)
        down()
        up()
        assertEquals(app.getString(R.string.kb_retry_private), statusText)
        assertEquals("Nichts gesendet", 2, anfragen.size)

        service.onStartInputView(feld(CHAT, TEXT), true)
        assertRuhe()
        assertEquals("Nicht still verworfen", app.getString(R.string.kb_discarded), statusText)
        assertEquals(View.GONE, discard.visibility)
        assertEquals(emptyList<String>(), eingefuegt)
    }

    /** Feldwechsel erst waehrend der zweiten Uebertragung: das Gesagte steht nicht im Chat. */
    @Test fun feldwechselBeimWiederholenBringtNichtsAusDemPasswortfeldHeraus() {
        service.onStartInputView(feld(CHAT, PASSWORT), false)
        diktierenBisZumServerfehler()
        down()
        up()
        service.onStartInputView(feld(CHAT, TEXT), true)
        warteAufEnde()
        assertEquals(2, anfragen.size)
        assertEquals(emptyList<String>(), eingefuegt)
        assertEquals(app.getString(R.string.kb_not_inserted), statusText)
    }

    /** Tastatur zu, andere App: das neue Feld ist verbunden, ohne dass die Tastatur aufgeht. */
    @Test fun appWechselBeimWiederholenBringtNichtsAusDemPasswortfeldHeraus() {
        service.onStartInputView(feld(CHAT, PASSWORT), false)
        diktierenBisZumServerfehler()
        down()
        up()
        service.onFinishInputView(true)
        service.onStartInput(feld("com.example.mail", TEXT, id = 9), false)
        warteAufEnde()
        assertEquals(2, anfragen.size)
        assertEquals(emptyList<String>(), eingefuegt)
    }

    /** Dasselbe andersherum: nichts Altes ins Passwortfeld. */
    @Test fun feldwechselBeimWiederholenBringtNichtsInsPasswortfeld() {
        diktierenBisZumServerfehler()
        down()
        up()
        service.onStartInputView(feld(CHAT, PASSWORT), true)
        warteAufEnde()
        assertEquals(2, anfragen.size)
        assertEquals(emptyList<String>(), eingefuegt)
    }

    private companion object {
        const val CHAT = "com.example.chat"
        const val TEXT = InputType.TYPE_CLASS_TEXT
        const val PASSWORT = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD

        /** Samples einer Sekunde. */
        const val SEKUNDE = 16_000L
    }
}
