package com.chris.whisperloom.a11y

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.SharedPreferences
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.VisibleForTesting
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.history.HistoryPolicy
import com.chris.whisperloom.overlay.Box
import com.chris.whisperloom.overlay.FieldLayout
import com.chris.whisperloom.overlay.FloatingMicService

/**
 * Bedienungshilfe-Dienst, der erkannten Text an der Cursor-Position in das gerade
 * fokussierte, editierbare Feld einfuegt — OHNE selbst Tastatur zu sein. Dadurch kann
 * der schwebende Mikro-Button diktieren, waehrend Gboard aktiv bleibt.
 *
 * Bewusst clipboard-frei (ACTION_SET_TEXT), da Zwischenablage-Schreibzugriff auf
 * Android 10+ fuer Hintergrund-Prozesse eingeschraenkt ist.
 */
class TextInserterAccessibilityService : AccessibilityService() {

    private var prefs: Prefs? = null

    override fun onServiceConnected() {
        instance = this
        // Verbunden heisst: der Nutzer hat die Bedienungshilfe (wieder) eingeschaltet — eine Pause ist vorbei.
        prefs = Prefs(this).also { it.kassePaused = false; it.observe(onPrefsChange) }
        PauseTileService.refresh(this)
        syncBubble()
        FloatingMicService.overlayConnected() // laeuft der Knopf schon, holt er sein Fenster mit diesem Token nach (K3)
        report()
    }

    /**
     * Android loest die Verbindung (Bedienungshilfe aus, Update): ab hier ist ihr Fenster-Token ungueltig, der Knopf
     * darf ihren WindowManager nicht mehr bekommen (K3, BadTokenException beim Neu-Binden).
     */
    override fun onUnbind(intent: Intent?): Boolean {
        release()
        PauseTileService.refresh(this) // Kachel zeigt "Pausiert" bzw. aus, auch wenn die Einstellung den Dienst trennt
        return super.onUnbind(intent)
    }

    // --- Pause fuer andere Apps (WA-KASSE-BUILD, [KassePause]) --------------------

    /**
     * Erst den Knopf beenden — Bindung loesen und Dienst stoppen, ohne ein Recht zu entziehen —, dann die
     * Bedienungshilfe per disableSelf() aus. Android streicht sie aus `enabled_accessibility_services`; fremde Apps
     * sehen keinen aktiven Dienst mehr, WhisperLoom bekommt keine Ereignisse mehr. Das Overlay-Recht bleibt erteilt.
     */
    private fun pauseForOtherApps() {
        Prefs(this).kassePaused = true
        release()
        stopService(Intent(this, FloatingMicService::class.java))
        disableSelf()
    }

    // --- Schwebender Knopf (WA-BTN-SETTING) ------------------------------------

    /** Der Knopf ist an diese Bedienungshilfe gebunden: kein Vordergrunddienst, keine Dauer-Benachrichtigung. */
    private var bubbleBound = false

    private val bubbleConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) = Unit
        override fun onServiceDisconnected(name: ComponentName?) = Unit
    }

    /** Harte Referenz: SharedPreferences haelt Horcher nur schwach. */
    private val onPrefsChange = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            Prefs.KEY_BUBBLE_ENABLED -> syncBubble()
            Prefs.KEY_BUBBLE_UNKNOWN_FIELDS -> report()
        }
    }

    /**
     * Knopf binden, wenn die Einstellung an ist und das Overlay-Recht da ist, sonst loesen.
     * Ohne Einstellung laeuft nie ein Overlay ([bubbleWanted]).
     */
    private fun syncBubble() {
        // Nach onUnbind (instance geloest) bindet ein spaetes Ereignis den Knopf nicht wieder an das alte Token.
        val want = instance === this && bubbleWanted(prefs?.bubbleEnabled == true, Settings.canDrawOverlays(this))
        if (want && !bubbleBound) {
            bubbleBound = bindService(Intent(this, FloatingMicService::class.java), bubbleConnection, BIND_AUTO_CREATE)
        } else if (!want && bubbleBound) {
            unbindService(bubbleConnection)
            bubbleBound = false
        }
    }

    /**
     * Fokus und Tastatur an den schwebenden Knopf melden (UX-Spec §6.22): er erscheint nur am
     * editierbaren Feld mit offener Bildschirmtastatur. Gelesen werden nur Metadaten — Fenstertyp,
     * Knoten-Kennung, isEditable, isPassword, Eingabetyp —, nie der Inhalt.
     */
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        when (event?.eventType) {
            AccessibilityEvent.TYPE_VIEW_FOCUSED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            -> {
                syncBubble() // Overlay-Recht kann inzwischen erteilt oder entzogen sein
                searchedSelection = null // neues Fenster oder neuer Fokus: das naechste Auswahl-Ereignis darf suchen
                report()
            }
            // Web-Felder (K1): Chromium meldet den Feldwechsel in der WebView nur so. Nur bei einem anderen
            // Feld neu melden, nicht bei jedem Tastendruck; gelesen werden nur Flags und Kennung der Quelle.
            AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED -> {
                val source = event.source ?: return
                if (!selectionMovedField(lastField, source)) return
                // Findet die Aufloesung das Feld nicht (hinter der Knoten-Grenze, ohne isFocused), bleibt lastField
                // null: dann je Quelle hoechstens eine Suche je SELECTION_RETRY_MS statt einer je Tastendruck.
                val key = fieldKeyOf(source.windowId, source)
                val now = SystemClock.uptimeMillis()
                if (key == searchedSelection && now - searchedAt < SELECTION_RETRY_MS) return
                searchedSelection = key
                searchedAt = now
                report()
            }
            // Formular scrollt oder ordnet um, Feld bleibt (FOLGE-BTN-SCROLL): gedrosselt neu melden, damit der Knopf
            // der neuen Feldlage folgt. Neu gesetzt wird er nur, wenn sich die Lage wirklich geaendert hat.
            AccessibilityEvent.TYPE_VIEW_SCROLLED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            -> scheduleMoveCheck()
        }
    }

    /** Zuletzt gemeldetes Feld, damit Auswahl-Ereignisse im selben Feld nichts neu lesen. */
    private var lastField: FieldKey? = null

    /** Quelle und Zeit der letzten Suche aus einem Auswahl-Ereignis (Drossel fuer ungeloeste Web-Felder). */
    private var searchedSelection: FieldKey? = null
    private var searchedAt = 0L

    private val moveHandler = Handler(Looper.getMainLooper())
    private var moveCheckPending = false
    private val moveCheck = Runnable {
        moveCheckPending = false
        if (instance === this) report()
    }

    /** Hoechstens eine Meldung je [MOVE_CHECK_MS], und nur mit Fokusfeld; die letzte Lage kommt immer an. */
    private fun scheduleMoveCheck() {
        if (lastField == null || moveCheckPending) return
        moveCheckPending = true
        moveHandler.postDelayed(moveCheck, MOVE_CHECK_MS)
    }

    private fun report() {
        val focus = currentFocusState()
        lastField = focus.field
        FloatingMicService.focusChanged(focus)
    }

    /** Momentaufnahme ueber alle Fenster (flagRetrieveInteractiveWindows). */
    private fun currentFocusState(): FieldFocus {
        val all = windows
        val focused = inputFocusLookup(this)
        val own = focused != null &&
            ownWindow(all.firstOrNull { it.id == focused.windowId }?.type, focused.packageName, packageName)
        return focusOf(
            all.map { it.type }, focused, prefs?.bubbleUnknownFields == true,
            keyboard = keyboardBox(all), ownWindow = own,
        )
    }

    /** Lage des Tastatur-Fensters (nur das Rechteck); null = keine Tastatur offen. */
    private fun keyboardBox(all: List<AccessibilityWindowInfo>): Box? =
        all.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            ?.let { w -> Rect().also { w.getBoundsInScreen(it) }.let { Box(it.left, it.top, it.right, it.bottom) } }

    /** Lage des Fokusfelds fuer die Knopf-Position (WA-BTN-POS); nur Rechtecke, kein Inhalt. */
    private fun currentFieldLayout(): FieldLayout? {
        val focused = resolveInputFocus(inputFocusLookup(this))?.takeIf { it.isEditable } ?: return null
        return FieldLayout(boxOf(focused), otherEditables(focused.window?.root, focused), keyboardBox(windows))
    }

    /**
     * Kennung des vorderen App-Fensters (aktives zuerst) fuer das Verlaufs-Fenster (WA-BTN-HISTORY): der Paketname.
     * Bild-im-Bild-Fenster liegen immer oben und sind keine vordere App (FOLGE-OVERLAY-OWN): Ist das Panel aktiv,
     * schloesse ein PiP-Video einer fremden App es sonst sofort.
     *
     * Ist der Wurzelknoten nicht lesbar (z. B. Ansicht als accessibilityDataSensitive markiert), steht statt des
     * Pakets [UNKNOWN_APP_PREFIX] + Fenster-Kennung: Eine solche App vorn gilt so als andere App (Kompass 01a25905).
     * Ist nur die Wurzel desselben Fensters kurz nicht lesbar (App beschaeftigt), bleibt es das zuletzt gelesene Paket.
     * Hiess das Fenster schon beim Oeffnen des Panels so ([opened]), behaelt es die Kennung: Eine Wurzel, die erst
     * danach lesbar wird, ist keine andere App.
     */
    private fun currentForegroundApp(opened: String?): String? {
        val apps = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && !it.isInPictureInPictureMode }
        val front = apps.firstOrNull { it.isActive } ?: apps.firstOrNull() ?: return null
        val unknown = "$UNKNOWN_APP_PREFIX${front.id}"
        if (opened == unknown) return unknown
        front.root?.packageName?.toString()?.let {
            lastFront = front.id to it
            return it
        }
        return lastFront?.takeIf { it.first == front.id }?.second ?: unknown
    }

    /** Zuletzt gelesenes vorderes App-Fenster (Kennung, Paket) fuer [currentForegroundApp]. */
    private var lastFront: Pair<Int, String>? = null

    override fun onInterrupt() { /* nicht benoetigt */ }

    override fun onDestroy() {
        release()
        super.onDestroy()
    }

    /** Instanz und Knopf-Bindung loesen; doppelt aufrufbar (onUnbind, dann onDestroy). */
    private fun release() {
        moveHandler.removeCallbacks(moveCheck)
        moveCheckPending = false
        if (instance === this) {
            instance = null
            FloatingMicService.focusChanged(null) // Bedienungshilfe aus: kein Knopf mehr
        }
        prefs?.unobserve(onPrefsChange)
        if (bubbleBound) {
            runCatching { unbindService(bubbleConnection) }
            bubbleBound = false
        }
    }

    /** Fuegt [text] an der Cursor-Position des Fokusfelds ein. */
    fun insert(text: String): InsertResult = insertInto(focusedField(), text)

    /**
     * Das fokussierte, editierbare Feld (Web-Feld aufgeloest, K1); null ohne Fenster oder Fokus. Ein unbekanntes Feld
     * (K2, nicht editierbar) ist nie Einfuegeziel: dort geht das Ergebnis ueber die Zwischenablage.
     */
    private fun focusedField(): AccessibilityNodeInfo? =
        resolveInputFocus(rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT))?.takeIf { it.isEditable }

    companion object {
        @Volatile
        private var instance: TextInserterAccessibilityService? = null

        fun isRunning(): Boolean = instance != null

        /**
         * Eingabefokus ueber alle Fenster (`findFocus(FOCUS_INPUT)` der Bedienungshilfe). Naht fuer Tests: Robolectric
         * bildet diese Abfrage nicht nach; die Entscheidung darueber (Passwort, Wirt, Einfuegen) bleibt echt.
         */
        @VisibleForTesting
        internal var inputFocusLookup: (AccessibilityService) -> AccessibilityNodeInfo? =
            { it.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }

        /** Fuer andere Apps pausieren ([pauseForOtherApps]); false = Bedienungshilfe war schon aus. Nur auf Nutzer-Aktion. */
        fun pause(): Boolean {
            val service = instance ?: return false
            service.pauseForOtherApps()
            return true
        }

        /**
         * WindowManager der verbundenen Bedienungshilfe fuer das Overlay des Knopfs (TYPE_ACCESSIBILITY_OVERLAY,
         * ohne System-Benachrichtigung); null = Bedienungshilfe aus.
         */
        fun overlayWindowManager(): WindowManager? = instance?.getSystemService(WINDOW_SERVICE) as? WindowManager

        /** Overlay nur mit eingeschalteter Einstellung und Overlay-Recht. */
        internal fun bubbleWanted(enabled: Boolean, canDrawOverlays: Boolean): Boolean = enabled && canDrawOverlays

        /** Aktueller Fokus fuer den gerade gestarteten Knopf; null = Bedienungshilfe aus. */
        fun currentFocus(): FieldFocus? = instance?.currentFocusState()

        /**
         * Meldung aus den Fenstertypen und dem Eingabefokus: Tastatur offen = ein Fenster vom Typ
         * [AccessibilityWindowInfo.TYPE_INPUT_METHOD]; Passwort nach Knoten oder Eingabetyp. [keyboard] = Lage des
         * Tastatur-Fensters, damit der Knopf bei neuer Tastatur-Lage im selben Feld neu gesetzt wird.
         */
        internal fun focusOf(
            windowTypes: List<Int>,
            focused: AccessibilityNodeInfo?,
            unknownFields: Boolean = false,
            keyboard: Box? = null,
            ownWindow: Boolean = false,
        ): FieldFocus {
            val keyboardOpen = AccessibilityWindowInfo.TYPE_INPUT_METHOD in windowTypes
            // Eigene Fenster ([ownWindow]: Verlaufs-Panel, Modus-Kreuz, Knopf) sind nie ein Feld, auch nicht mit K2:
            // Das Panel nimmt beim Oeffnen den Fokus und schloesse sich sonst als "Feld in anderem Fenster" selbst.
            // Ohne Tastatur zeigt sich der Knopf ohnehin nicht: dann keine Suche im Teilbaum bei jedem Fokuswechsel.
            val node = when {
                ownWindow -> null
                keyboardOpen -> resolveInputFocus(focused)
                else -> focused
            }
            val field = node?.let { fieldKeyOf(it.windowId, it) }
                ?: node?.takeIf { unknownFields && keyboardOpen }?.let { unknownFieldKeyOf(it) }
            return FieldFocus(
                field = field,
                password = node != null && field != null && isPassword(node),
                keyboardOpen = keyboardOpen,
                unknownHost = node != null && field != null && !node.isEditable,
                keyboard = keyboard.takeIf { keyboardOpen },
                fieldBox = node?.takeIf { field != null }?.let(::boxOf),
            )
        }

        /**
         * Liegt der Eingabefokus in einem eigenen Fenster? [windowType] = Typ seines Fensters (null = nicht in der
         * Liste), [nodePackage] = Paket des Knotens, [own] = eigenes Paket. Eigen sind nur Fenster des eigenen Pakets
         * ausserhalb von App-Fenstern (Overlays der eigenen Bedienungshilfe, App-Overlay ohne Bedienungshilfe); Overlays
         * fremder Bedienungshilfen bleiben Felder (FOLGE-OVERLAY-OWN), ebenso Felder der eigenen App (Einstellungen,
         * Uebung). Gelesen werden nur Fenstertyp und Paketname.
         */
        internal fun ownWindow(windowType: Int?, nodePackage: CharSequence?, own: String): Boolean =
            nodePackage?.toString() == own && windowType != AccessibilityWindowInfo.TYPE_APPLICATION

        /**
         * Unbekanntes Feld (K2, eigener Editor ohne editierbaren Knoten) — nur mit dem Schalter
         * "Knopf auch an unbekannten Feldern" und nur an einem [closedHost]: nie am Passwort und nie an einem Wirt,
         * hinter dem ein Web-Passwort liegen kann. Einfuegen geht dort immer ueber die Zwischenablage
         * ([focusedField] nimmt nur editierbare Knoten).
         */
        private fun unknownFieldKeyOf(node: AccessibilityNodeInfo): FieldKey? =
            node.takeIf(::closedHost)?.let { FieldKey(it.windowId, it.hashCode()) }

        /** Klassenname des Chromium-Wurzelknotens fuer Web-Inhalt (WebView und Chrome). */
        private const val WEB_VIEW_CLASS = "android.webkit.WebView"

        /**
         * Ist der nicht aufgeloeste Fokus [host] samt Teilbaum ohne Passwortfeld und ohne Web-Inhalt? Nur dann darf er
         * als unbekanntes Feld (K2) gelten. Bricht die Suche an [MAX_FOCUS_NODES] ab, gilt der Wirt als unklar: Ein
         * Web-Passwort hinter der Grenze oder ohne isFocused bekommt so nie den Knopf. Gelesen werden nur Flags,
         * Eingabetyp und Klassenname, nie Text.
         */
        internal fun closedHost(host: AccessibilityNodeInfo): Boolean {
            val queue = ArrayDeque<AccessibilityNodeInfo>().apply { add(host) }
            var seen = 0
            while (queue.isNotEmpty()) {
                if (seen++ >= MAX_FOCUS_NODES) return false
                val node = queue.removeFirst()
                if (isPassword(node) || node.className?.toString() == WEB_VIEW_CLASS) return false
                for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
            }
            return true
        }

        /** Obergrenze fuer die Suche nach dem fokussierten Web-Feld unter seinem Wirt (K1). */
        internal const val MAX_FOCUS_NODES = 400

        /**
         * Frueheste erneute Suche fuer dasselbe ungeloeste Web-Feld beim Tippen: Chromium setzt isFocused manchmal
         * erst nach dem ersten Tastendruck, ganz ohne Wiederholung bliebe das Feld bis zum naechsten Fokuswechsel ohne Knopf.
         */
        internal const val SELECTION_RETRY_MS = 2_000L

        /**
         * Eingabefokus aufloesen (K1): Chromium meldet bei `findFocus(FOCUS_INPUT)` den nicht editierbaren
         * WebView-Wirt statt des fokussierten virtuellen Felds. Dann im Teilbaum (Breitensuche, hoechstens
         * [MAX_FOCUS_NODES] Knoten) das Kind mit isFocused und isEditable oder isPassword suchen — Passwort zaehlt
         * mit, damit Web-Passwortfelder gesperrt bleiben. Gelesen werden nur diese Flags, nie Text.
         * Ohne Treffer bleibt es beim gemeldeten Knoten.
         */
        internal fun resolveInputFocus(focused: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (focused == null || focused.isEditable) return focused
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            for (i in 0 until focused.childCount) focused.getChild(i)?.let(queue::add)
            var seen = 0
            while (queue.isNotEmpty() && seen < MAX_FOCUS_NODES) {
                val node = queue.removeFirst()
                seen++
                if (node.isFocused && (node.isEditable || node.isPassword)) return node
                for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
            }
            return focused
        }

        /** Auswahl-Ereignis aus einem anderen editierbaren Feld als dem zuletzt gemeldeten (Feldwechsel in der WebView)? */
        internal fun selectionMovedField(last: FieldKey?, source: AccessibilityNodeInfo?): Boolean {
            val key = source?.let { fieldKeyOf(it.windowId, it) } ?: return false
            return key != last
        }

        /** Kennung eines editierbaren Felds; null fuer alles andere. */
        internal fun fieldKeyOf(windowId: Int, node: AccessibilityNodeInfo?): FieldKey? =
            node?.takeIf { it.isEditable }?.let { FieldKey(windowId, it.hashCode()) }

        /** Versucht den Text einzufuegen; [InsertResult.FAILED], wenn Dienst aus oder kein Fokusfeld. */
        fun tryInsert(text: String): InsertResult = instance?.insert(text) ?: InsertResult.FAILED

        /** Fuegt [text] an der Cursor-Position von [node] ein — nie in ein Passwortfeld (UX-Spec §6.22). */
        internal fun insertInto(node: AccessibilityNodeInfo?, text: String): InsertResult {
            if (text.isEmpty()) return InsertResult.INSERTED
            if (node == null) return InsertResult.FAILED
            if (isPassword(node)) return InsertResult.BLOCKED

            val old = currentText(node)
            val result = TextInsertion.compute(old, node.textSelectionStart, node.textSelectionEnd, text)

            val setArgs = Bundle().apply {
                putCharSequence(
                    AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, result.text,
                )
            }
            if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, setArgs)) return InsertResult.FAILED

            val cursor = result.cursor
            val selArgs = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, cursor)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, cursor)
            }
            node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs)
            return InsertResult.INSERTED
        }

        /**
         * Aktueller Feldinhalt — leer, wenn das Feld nur seinen Platzhalter zeigt.
         *
         * WICHTIG: `AccessibilityNodeInfo.getText()` liefert bei einem LEEREN Feld den
         * Hint-Text (TextView.getTextForAccessibility faellt auf den Hint zurueck). Ohne
         * diese Pruefung landet der Platzhalter als "vorhandener Text" im Feld und das
         * Diktat wird daran angehaengt — genau die Symptome "Nachricht ..." (WhatsApp)
         * oder "Google ..." (Suchleiste) vor dem eigentlichen Text.
         */
        private fun currentText(node: AccessibilityNodeInfo): String {
            val text = node.text?.toString() ?: return ""
            // isShowingHintText ist der offizielle Weg (API 26+); der Hint-Vergleich faengt
            // Felder ab, die das Flag nicht setzen, aber trotzdem den Hint als Text melden.
            if (node.isShowingHintText || text == node.hintText?.toString()) return ""
            return text
        }

        /**
         * Sperre am Diktat-Ende ([passwordFocus]); [startedAtUnknownHost] = der Knopf hing beim Diktat-Start am
         * unbekannten Feld (K2). Gelesen werden nur Flags, Eingabetyp und Klassenname, kein Inhalt.
         * [FocusLock.NONE] = Dienst aus oder kein Fokusfeld.
         */
        fun focusLock(startedAtUnknownHost: Boolean): FocusLock =
            instance?.let {
                passwordFocus(resolveInputFocus(inputFocusLookup(it)), it.focusedField(), startedAtUnknownHost)
            } ?: FocusLock.NONE

        /**
         * [FocusLock.PASSWORD], wenn der Eingabefokus ueber alle Fenster ([anyWindow], wie die Sichtbarkeit ihn
         * sieht — auch Split-Screen oder WebView-Feld ohne isEditable) oder das Fokusfeld des aktiven Fensters
         * ([active], Einfuegeziel) eines ist.
         *
         * Ein nicht aufgeloester Wirt, hinter dem ein Passwort liegen kann (nicht [closedHost]), sperrt nur, wenn das
         * Diktat am unbekannten Feld begann ([startedAtUnknownHost], K2): Dort ist das Ziel ohnehin kein editierbarer
         * Knoten. Ein Diktat vom normalen Feld, dessen Fokus waehrend der Transkription auf eine lange Liste, einen
         * WebView-Wirt oder eine andere App wechselt, geht wie vor #67 in Zwischenablage und Verlauf.
         */
        internal fun passwordFocus(
            anyWindow: AccessibilityNodeInfo?,
            active: AccessibilityNodeInfo?,
            startedAtUnknownHost: Boolean,
        ): FocusLock = when {
            listOfNotNull(anyWindow, active).any(::isPassword) -> FocusLock.PASSWORD
            startedAtUnknownHost && anyWindow != null && !anyWindow.isEditable && !closedHost(anyWindow) ->
                FocusLock.UNCLEAR_HOST
            else -> FocusLock.NONE
        }

        /** Lage von Fokusfeld, Nachbarfeldern und Tastatur fuer die Knopf-Position; null = Dienst aus oder kein Feld. */
        fun fieldLayout(): FieldLayout? = instance?.currentFieldLayout()

        /**
         * Paket der App im Vordergrund (eigene Overlays, Tastatur und System-Fenster zaehlen nicht); null = Dienst aus oder
         * keine. Ohne lesbaren Wurzelknoten [UNKNOWN_APP_PREFIX] + Fenster-Kennung statt des Pakets. [opened] = die
         * Antwort beim Oeffnen des Panels (null = gerade beim Oeffnen).
         */
        fun foregroundApp(opened: String? = null): String? = instance?.currentForegroundApp(opened)

        /** Vordere App ohne lesbaren Wurzelknoten: Kennung statt Paket ([foregroundApp]); kein Paketname enthaelt ":". */
        internal const val UNKNOWN_APP_PREFIX = "window:"

        /** Drosselung der Lage-Pruefung beim Scrollen und Umordnen (FOLGE-BTN-SCROLL). */
        internal const val MOVE_CHECK_MS = 150L

        /** Obergrenze fuer den Gang durch den Fensterbaum: lange Listen sollen den Fokuswechsel nicht bremsen. */
        internal const val MAX_LAYOUT_NODES = 400

        internal fun boxOf(node: AccessibilityNodeInfo): Box =
            Rect().also { node.getBoundsInScreen(it) }.let { Box(it.left, it.top, it.right, it.bottom) }

        /**
         * Rechtecke der uebrigen sichtbaren, editierbaren Felder unter [root] ohne [focused] — gelesen werden nur
         * isEditable, isVisibleToUser und die Lage, nie Text. Breitensuche bis [MAX_LAYOUT_NODES] Knoten.
         */
        internal fun otherEditables(root: AccessibilityNodeInfo?, focused: AccessibilityNodeInfo): List<Box> {
            val out = mutableListOf<Box>()
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            root?.let(queue::add)
            var seen = 0
            while (queue.isNotEmpty() && seen < MAX_LAYOUT_NODES) {
                val node = queue.removeFirst()
                seen++
                if (node.isEditable && node.isVisibleToUser && node != focused) out += boxOf(node)
                for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
            }
            return out
        }

        /** Passwortfeld laut Knoten oder Eingabetyp; ein Inkognito-Flag kennt die Bedienungshilfe nicht. */
        internal fun isPassword(node: AccessibilityNodeInfo): Boolean =
            node.isPassword || HistoryPolicy.isPrivateField(node.inputType, imeOptions = 0)
    }
}
