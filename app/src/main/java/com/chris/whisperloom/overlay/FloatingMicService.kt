package com.chris.whisperloom.overlay

import android.Manifest
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Toast
import androidx.annotation.VisibleForTesting
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import com.chris.whisperloom.AppNav
import com.chris.whisperloom.AudioRecorder
import com.chris.whisperloom.Engine
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.R
import com.chris.whisperloom.RefineMode
import com.chris.whisperloom.RefineSkip
import com.chris.whisperloom.TranscriptionEngine
import com.chris.whisperloom.a11y.FieldFocus
import com.chris.whisperloom.a11y.FieldKey
import com.chris.whisperloom.a11y.FocusLock
import com.chris.whisperloom.a11y.InsertResult
import com.chris.whisperloom.a11y.TextInserterAccessibilityService
import com.chris.whisperloom.api.ApiNotConfiguredException
import com.chris.whisperloom.api.isRetryable
import com.chris.whisperloom.history.History
import com.chris.whisperloom.history.HistorySource
import com.chris.whisperloom.ime.DictationSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Schwebender Mikro-Knopf (Overlay ueber allen Apps, UX-Spec §5.1/§5.2). Tippen startet und
 * beendet das Diktat, der erkannte Text wird per Bedienungshilfe ins fokussierte Feld
 * eingefuegt — Gboard bleibt dabei die aktive Tastatur.
 *
 * Der Knopf zeigt vier Zustaende ([BubbleState]), weil die Transkription ueber das Netz
 * laeuft und spuerbar dauert: bereit, nimmt auf (mit Timer), sendet, fehlgeschlagen.
 * Ein fehlgeschlagenes Diktat bleibt gepuffert und kann per Tippen erneut gesendet
 * werden; Ziehen auf das Abbrechen-Ziel am unteren Rand verwirft es. Laeuft die
 * Textverbesserung, fuegt ein Tipp den erkannten Text sofort ohne KI ein ([RefineSkip]).
 *
 * Optik: [BubbleVisuals] beschreibt den Zustand, [BubbleRenderer] zeichnet ihn,
 * [CancelTarget] ist das Abbrechen-Ziel.
 *
 * Kein Vordergrunddienst und keine Benachrichtigung (WA-BTN-SETTING): Die Bedienungshilfe
 * ([TextInserterAccessibilityService]) bindet den Dienst, solange die Einstellung "Schwebender Knopf"
 * an ist, und haelt ihn damit am Leben; Einstellung aus oder Bedienungshilfe aus = Dienst weg.
 */
class FloatingMicService : Service() {

    private lateinit var wm: WindowManager

    /**
     * Fenstertyp aller Knopf-Fenster: als Overlay der Bedienungshilfe (TYPE_ACCESSIBILITY_OVERLAY) zeigt Android
     * keine eigene Benachrichtigung "wird ueber anderen Apps angezeigt", die TYPE_APPLICATION_OVERLAY ohne
     * Vordergrunddienst ausloest. Ohne verbundene Bedienungshilfe (Tests) bleibt es beim App-Overlay.
     */
    @VisibleForTesting
    internal var windowType = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        private set
    private lateinit var prefs: Prefs
    private val recorder = AudioRecorder()
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "loom-float-io") }
    private val main = Handler(Looper.getMainLooper())

    private var bubbleView: View? = null
    private var renderer: BubbleRenderer? = null
    private lateinit var cancelTarget: CancelTarget
    private lateinit var lp: WindowManager.LayoutParams

    @Volatile private var state = BubbleState.IDLE

    /** IDLE-Hinweis "Kopiert — einfuegen" (2 s nach dem Clipboard-Fallback). */
    private var copiedHint = false

    /** Audio des letzten fehlgeschlagenen Versuchs — Grundlage fuer den Wiederholen-Tipp. */
    private var pendingSamples: FloatArray? = null

    /** Ausweg der laufenden Uebertragung; null = keine. */
    @Volatile private var refineSkip: RefineSkip? = null

    /** SENDING in der Textverbesserung: Tippen fuegt den Text ohne KI ein. */
    private var refining = false

    private var recordingStartedAt = 0L

    /** Timer + Blink-Punkt im 500-ms-Takt, auf die Sekundengrenze ausgerichtet. */
    private val tick = object : Runnable {
        override fun run() {
            if (state != BubbleState.RECORDING) return
            // Der Aufnahme-Thread ist an einem Fehler gestorben: senden, was schon aufgenommen ist,
            // statt ins geschlossene Mikrofon weiterzuzaehlen.
            if (!recorder.isRecording) {
                stopRec()
                return
            }
            val elapsed = elapsedMs()
            // Grenzen der IME (UX-Spec §6.22): online ab 10 min ein Hinweis, bei 12 min senden.
            when (DictationSession.length(elapsed, lengthLimited)) {
                DictationSession.Length.MAX -> {
                    toast(getString(R.string.float_too_long_sent))
                    stopRec()
                    return
                }
                DictationSession.Length.LONG -> if (!longWarned) {
                    longWarned = true
                    renderer?.haptic(BubbleMotion.Haptic.REJECT)
                    toast(getString(R.string.float_too_long_soon))
                }
                DictationSession.Length.OK -> Unit
            }
            renderer?.updateTimer(elapsed)
            main.postDelayed(this, BubbleUi.DOT_PERIOD_MS - elapsed % BubbleUi.DOT_PERIOD_MS)
        }
    }

    /**
     * Die laufende Aufnahme geht an die Online-Erkennung und hat damit eine Hoechstdauer. Gemessen
     * wird die Zeit seit offenem Mikrofon — der Knopf kennt keine Pause, sie ist also die Tonlaenge.
     */
    private var lengthLimited = false

    /** Der Hinweis "noch 2 Minuten" kam schon. */
    private var longWarned = false

    /** Touch-Geste am Knopf: Tipp, Halten zum Sprechen, Modus-Kreuz, Ziehen ([BubbleGesture]). */
    private val gesture = BubbleGesture()

    /** Druckpunkt der laufenden Geste in Bildschirm-Pixeln; Mitte des Modus-Kreuzes. */
    private var downX = 0f
    private var downY = 0f

    /**
     * Halte-Zeit abgelaufen (nur in IDLE): Modus-Kreuz oeffnen und mit "Halten zum Sprechen" die
     * Aufnahme starten. Ohne Mikrofonrecht oder Einrichtung nur das Kreuz — der Hinweis kommt beim
     * Loslassen ohne Ziel (wie ein Tipp), nicht mitten in der Geste (docs/design/bubble-textfeld.md §1).
     */
    private val holdStart = Runnable {
        if (!gesture.holdElapsed(state == BubbleState.IDLE)) return@Runnable
        if (prefs.holdToTalk && canRecord()) {
            startRec()
            if (state == BubbleState.RECORDING) gesture.recordingStarted()
        }
        openCross()
    }

    private val clearCopiedHint = Runnable {
        if (state == BubbleState.IDLE && copiedHint) {
            copiedHint = false
            render()
            updateAlpha()
        }
    }

    override fun onBind(intent: Intent?): IBinder = Binder()

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        useWindowManager(TextInserterAccessibilityService.overlayWindowManager())
        // Die Bedienungshilfe bindet nur mit Overlay-Recht; entzogen zwischen Pruefung und Start: kein Knopf.
        if (!Settings.canDrawOverlays(this)) {
            toast(getString(R.string.float_no_overlay))
            return
        }
        registerHistoryClose()
        prefs.observe(onPrefsChange)
        instance = this
        attachBubble()
    }

    /**
     * Fenster ueber die WindowManager-Instanz der Bedienungshilfe: nur sie darf TYPE_ACCESSIBILITY_OVERLAY anlegen.
     * Ohne verbundene Bedienungshilfe (Tests) bleibt es beim App-Overlay.
     */
    private fun useWindowManager(a11yWm: WindowManager?) {
        wm = a11yWm ?: getSystemService(WINDOW_SERVICE) as WindowManager
        windowType = if (a11yWm != null) {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        }
        cancelTarget = CancelTarget(this, wm, windowType)
        crossWindow = ModeCrossWindow(this, wm, windowType)
        // Verlaufs-Fenster auf demselben WindowManager wie der Knopf; ein frueheres Panel gibt seinen Faden frei.
        if (::historyPanel.isInitialized) historyPanel.release()
        historyPanel = HistoryPanel(this, wm, windowType)
    }

    /** Knopf-Fenster anlegen; lehnt Android das Fenster ab, bleibt der Knopf aus, bis die Bedienungshilfe neu verbindet. */
    private fun attachBubble() {
        if (bubbleView == null) addBubble()
        _running.value = bubbleView != null
    }

    /**
     * Die Bedienungshilfe hat (neu) verbunden (K3): Fehlte das Fenster, weil ihr Fenster-Token beim Anlegen
     * schon ungueltig war, jetzt mit ihrem WindowManager erneut versuchen. Steht der Knopf noch auf dem
     * WindowManager einer frueheren Verbindung, in Ruhe umziehen — nie mitten in Aufnahme oder Geste.
     */
    private fun overlayOwnerChanged() {
        val a11yWm = TextInserterAccessibilityService.overlayWindowManager() ?: return
        if (bubbleView != null && (a11yWm === wm || state != BubbleState.IDLE || touching)) return
        removeWindows()
        useWindowManager(a11yWm)
        attachBubble()
    }

    /** Alle Knopf-Fenster weg; ein Token, das Android schon verworfen hat, wirft hier nicht. */
    private fun removeWindows() {
        cancelTarget.hide()
        crossWindow.hide()
        historyPanel.hide()
        renderer?.release()
        renderer = null
        runCatching { bubbleView?.let { wm.removeView(it) } }
        bubbleView = null
    }

    /**
     * Modus, eigener Modus oder Prompt-Schalter aenderten sich ausserhalb des Knopfs (Tastatur-Leiste, Einstellungen):
     * TalkBack-Ansage und -Aktionen nachziehen. Harte Referenz, SharedPreferences haelt Horcher nur schwach.
     */
    private val onPrefsChange = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        // KEY_CUSTOM_MODES: Umbenennen des laufenden eigenen Modus aendert nur die Liste, nicht die aktive ID.
        if (key in REFRESH_KEYS) refreshActions()
    }

    // --- Bubble --------------------------------------------------------------

    @SuppressLint("InflateParams") // Overlay-Fenster ohne Elternteil; die LayoutParams setzt wm.addView.
    private fun addBubble() {
        val v = LayoutInflater.from(this).inflate(R.layout.floating_mic, null)
        val r = BubbleRenderer(v) { BubbleAnimators.reduceMotion(this) }
        renderer = r
        // Gemerkte Position wiederherstellen; die Bubble-Groesse steht vor dem Layout
        // noch nicht fest, deshalb hier mit 0 clampen (haelt sie im Bildschirm) und
        // beim ersten Ziehen exakt nachziehen.
        val start = clampToScreen(prefs.floatX, prefs.floatY, 0, 0)
        lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = start.x
            y = start.y
            title = WINDOW_TITLE
        }
        // Touch-Ziel ist der 68-dp-Kreis; der Klick-Listener bedient TalkBacks Doppeltipp.
        r.bubble.setOnTouchListener(dragTapListener())
        r.bubble.setOnClickListener { onTap() }
        recorder.onAmplitude = { amp -> r.level = amp }
        // Erst am naechsten Textfeld mit offener Tastatur sichtbar, nicht sofort auf dem Home-Screen.
        v.visibility = View.GONE
        try {
            wm.addView(v, lp)
        } catch (e: WindowManager.BadTokenException) {
            // Token der Bedienungshilfe schon ungueltig (Neu-Binden nach Umschalten oder Update): kein Absturz,
            // sonst fuehrt Android die Bedienungshilfe als abgestuerzt und bindet sie nicht neu (K3).
            Log.w(TAG, "Knopf-Fenster abgelehnt, warte auf neue Verbindung der Bedienungshilfe", e)
            renderer = null
            return
        }
        bubbleView = v
        applyState(BubbleState.IDLE)
        refreshActions()
        onFocus(TextInserterAccessibilityService.currentFocus())
    }

    private fun clampToScreen(x: Int, y: Int, width: Int, height: Int): BubblePos {
        val dm = resources.displayMetrics
        return BubblePosition.clamp(x, y, width, height, dm.widthPixels, dm.heightPixels)
    }

    private fun savePosition() {
        prefs.floatX = lp.x
        prefs.floatY = lp.y
    }

    // --- Abbrechen-Ziel ------------------------------------------------------

    /** Nur zeigen, wenn es auch etwas zu verwerfen gibt. */
    private fun canDiscard() = state == BubbleState.RECORDING || state == BubbleState.ERROR

    private fun isOverCancelTarget(): Boolean {
        val cancel = cancelTarget.circleRect() ?: return false
        val frame = renderer?.frameRect() ?: return false
        val radius = (BubblePosition.CANCEL_HIT_RADIUS_DP * resources.displayMetrics.density).toInt()
        return BubblePosition.isOverCancel(
            lp.x + frame.left, lp.y + frame.top, frame.width(), frame.height(),
            cancel.left, cancel.top, cancel.width(), cancel.height(),
            radius,
        )
    }

    /** Magnet-Optik + Haptik CONFIRM beim Eintritt in den Treffer-Radius. */
    private fun updateCancelHit() {
        if (!cancelTarget.isShown) return
        val over = isOverCancelTarget()
        if (over == cancelTarget.isHit) return
        cancelTarget.setHit(over)
        if (over) renderer?.haptic(BubbleMotion.Haptic.CONFIRM)
    }

    private fun dragTapListener() = object : View.OnTouchListener {
        // Systemweite Schwelle statt fester Pixelzahl: 12 px sind auf einem dichten
        // Display nur ~3 dp — dann galt schon ein leichtes Zittern beim Tippen als
        // Ziehen (Diktat startete nicht), waehrend eine bewusste kleine Korrektur der
        // Position umgekehrt als Tippen durchging und die Aufnahme startete.
        private val touchSlop = ViewConfiguration.get(this@FloatingMicService).scaledTouchSlop

        var startX = 0
        var startY = 0

        // Kein performClick(): es spielte den System-Klickton ab — genau zum Aufnahmestart, also
        // mit im Diktat. TalkBack bedient den Knopf ueber den OnClickListener (addBubble).
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(view: View, e: MotionEvent): Boolean {
            val root = bubbleView ?: return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y
                    crossMoved = false
                    touching = true
                    updateAlpha()
                    gesture.down(idle = state == BubbleState.IDLE, time = e.eventTime)
                    main.removeCallbacks(holdStart) // nie zwei Halte-Zeiten (verlorenes UP/CANCEL)
                    main.postDelayed(holdStart, holdTimeout())
                }
                MotionEvent.ACTION_MOVE -> {
                    // Nach der Halte-Zeit waehlt Bewegung nur ein Ziel im Kreuz, sie verschiebt nichts.
                    if (gesture.phase == BubbleGesture.Phase.HELD) {
                        aimCross(e.rawX, e.rawY, touchSlop.toFloat())
                        return true
                    }
                    val dx = (e.rawX - downX).toInt()
                    val dy = (e.rawY - downY).toInt()
                    if ((abs(dx) > touchSlop || abs(dy) > touchSlop) && gesture.beyondSlop()) {
                        main.removeCallbacks(holdStart)
                        when {
                            canDiscard() -> cancelTarget.show(CancelTarget.Kind.DISCARD)
                            state == BubbleState.IDLE -> cancelTarget.show(CancelTarget.Kind.HIDE)
                        }
                    }
                    if (!gesture.dragging) return true // unter der Schwelle: noch nicht verschieben
                    val p = clampToScreen(startX + dx, startY + dy, root.width, root.height)
                    lp.x = p.x
                    lp.y = p.y
                    runCatching { wm.updateViewLayout(root, lp) }
                    updateCancelHit()
                }
                MotionEvent.ACTION_UP -> {
                    main.removeCallbacks(holdStart)
                    touching = false
                    crossWindow.hide()
                    when (gesture.up(e.eventTime)) {
                        // Halten ohne Aufnahme und nach Bewegung im Kreuz: nur schliessen (umentschieden).
                        BubbleGesture.Release.TAP -> if (!crossMoved) onTap()
                        BubbleGesture.Release.HISTORY -> onDoubleTap()
                        // Kurz nach dem Start losgelassen = langsamer Tipp: weiter aufnehmen statt
                        // einen fast leeren Clip zu senden, den die Erkennung mit Erfundenem fuellt.
                        BubbleGesture.Release.SEND -> releaseHeld(e)
                        BubbleGesture.Release.DROP -> drop()
                        BubbleGesture.Release.PICK ->
                            (gesture.armed as? ModeCross.CrossTarget.Mode)?.let { pickMode(it.mode) }
                        BubbleGesture.Release.DISCARD -> if (state == BubbleState.RECORDING) {
                            renderer?.haptic(BubbleMotion.Haptic.REJECT)
                            discard()
                        }
                        BubbleGesture.Release.NONE -> Unit
                    }
                    endTouch()
                }
                MotionEvent.ACTION_CANCEL -> {
                    main.removeCallbacks(holdStart)
                    touching = false
                    val dragged = gesture.dragging
                    val onDiscard = gesture.armed == ModeCross.CrossTarget.Discard
                    val send = gesture.cancel()
                    cancelTarget.hide()
                    crossWindow.hide()
                    if (dragged) savePosition()
                    // Ein abgefangener Touch soll kein gehaltenes Diktat fressen (wie die IME) — ausser der
                    // Finger lag schon auf dem ✕; ohne Sprache geht nichts raus. Ging die Aufnahme waehrend
                    // des Haltens schon in SENDING (totes Mikrofon, 12-min-Grenze), wird nichts verworfen.
                    if (send && onDiscard) {
                        if (state == BubbleState.RECORDING) discard()
                    } else if (send) {
                        stopRec(requireSpeech = true)
                    }
                    endTouch()
                }
            }
            return true
        }
    }

    /** Finger weg: Deckkraft zurueck, und was waehrend der Geste aufgeschoben war, jetzt verstecken. */
    private fun endTouch() {
        updateAlpha()
        updateVisibility()
    }

    /** Halte-Zeit des Systems: folgt der Einstellung "Beruehrungs- und Haltedauer". */
    private fun holdTimeout() = ViewConfiguration.getLongPressTimeout().toLong()

    /** Loslassen nach einem Zug (vor der Halte-Zeit begonnen, also nie mit gehaltener Aufnahme). */
    private fun drop() {
        if (cancelTarget.isHit && cancelTarget.kind == CancelTarget.Kind.HIDE && state == BubbleState.IDLE) {
            renderer?.haptic(BubbleMotion.Haptic.CONFIRM)
            cancelTarget.hide()
            restorePosition() // kommt beim naechsten Feld an der gemerkten Stelle zurueck
            hideUntilNextField()
        } else if (cancelTarget.isHit && canDiscard()) {
            // canDiscard: das Ziel blieb stehen, waehrend die Aufnahme schon in SENDING ging
            // (12-min-Grenze, totes Mikrofon) — dann nichts verwerfen, die Uebertragung laeuft.
            renderer?.haptic(BubbleMotion.Haptic.REJECT)
            cancelTarget.hide()
            // Der Knopf soll nach dem Verwerfen nicht ueber dem Ziel liegen
            // bleiben — zurueck an die gemerkte Position.
            restorePosition()
            discard()
        } else {
            cancelTarget.hide()
            savePosition()
        }
    }

    // --- Modus-Kreuz (docs/design/bubble-textfeld.md §2/§3) --------------------

    private lateinit var crossWindow: ModeCrossWindow

    /** Modi im Kreuz und in den TalkBack-Aktionen ([ModeCross.modes]). */
    private fun crossModes() = ModeCross.modes(prefs.promptLevelEnabled)

    private fun canRecord() =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
            TranscriptionEngine.isConfigured(this)

    /** Der Finger hat im offenen Kreuz den Touch-Slop verlassen: Loslassen ist dann kein langsamer Tipp mehr. */
    private var crossMoved = false

    /** Kreuz um den Druckpunkt, kaum sichtbar, solange der Finger auf dem Knopf liegt. */
    private fun openCross() {
        crossMoved = false
        val modes = crossModes()
        val layout = ModeCross.layout(
            downX, downY, safeArea(), modes, resources.displayMetrics.density, ModeCrossWindow.pillWidthDp(this, modes),
        )
        crossWindow.show(layout, prefs.activeStage())
    }

    /** Bildschirm ohne Status-, Navigationsleiste und Kamera-Aussparung, in Bildschirm-Pixeln wie rawX/rawY. */
    private fun safeArea(): ModeCross.Area {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = wm.currentWindowMetrics
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
            )
            val b = metrics.bounds
            return ModeCross.Area(b.left + insets.left, b.top + insets.top, b.right - insets.right, b.bottom - insets.bottom)
        }
        val dm = resources.displayMetrics
        return ModeCross.Area(0, (STATUS_BAR_FALLBACK_DP * dm.density).toInt(), dm.widthPixels, dm.heightPixels)
    }

    /** Finger bewegt sich im Halten: Deckkraft nach Fingerweg, Ziel waehlen, beim Einrasten Haptik. */
    private fun aimCross(x: Float, y: Float, slopPx: Float) {
        val layout = crossWindow.layout ?: return
        val density = resources.displayMetrics.density
        val travel = hypot(x - downX, y - downY)
        if (travel > slopPx) crossMoved = true
        val target = ModeCross.pick(x, y, downX, downY, layout, gesture.armed, density)
        if (target != gesture.armed && target != null) renderer?.haptic(BubbleMotion.Haptic.CONTEXT_CLICK)
        gesture.aim(target)
        crossWindow.update(ModeCross.alpha(travel, slopPx, density), target)
    }

    /**
     * Loslassen im Halten ohne Ziel: Hat der Finger das Kreuz nie verlassen und kam das Loslassen frueh,
     * war es ein langsamer Tipp (Aufnahme laeuft weiter); sonst senden, ohne Sprache nichts.
     */
    private fun releaseHeld(e: MotionEvent) {
        if (!crossMoved && BubbleGesture.isSlowTap(e.downTime, e.eventTime, holdTimeout())) return
        stopRec(requireSpeech = true)
    }

    /** Modus dauerhaft setzen; laeuft die gehaltene Aufnahme, mit ihm senden — ohne Sprache nur der Wechsel. */
    private fun pickMode(mode: RefineMode) {
        setMode(mode)
        if (state == BubbleState.RECORDING) stopRec(requireSpeech = true, haptic = false)
    }

    private fun setMode(mode: RefineMode) {
        // Zentrale Wahl: beendet auch einen aktiven eigenen Modus, sonst liefe still dessen Anweisung (M4).
        prefs.selectStage(mode)
        renderer?.haptic(BubbleMotion.Haptic.CONFIRM)
        toast(getString(R.string.float_mode_set, getString(ModeCrossWindow.labelRes(mode))))
        refreshActions()
    }

    // --- TalkBack (N11): je Modus eine Aktion, dazu Ausblenden bzw. Verwerfen ---

    private val actionIds = mutableListOf<Int>()

    private fun refreshActions() {
        val view = renderer?.bubble ?: return
        // Der aktive Modus gehoert zur Ansage am Knopf, nicht erst ins Aktionsmenue; ein laufender eigener Modus mit Namen.
        val stage = prefs.activeStage()
        val modeName = stage?.let { getString(ModeCrossWindow.labelRes(it)) } ?: prefs.activeCustomMode()?.name.orEmpty()
        ViewCompat.setStateDescription(view, getString(R.string.float_mode_set, modeName))
        actionIds.forEach { ViewCompat.removeAccessibilityAction(view, it) }
        actionIds.clear()
        for (action in BubbleActions.of(state, crossModes(), stage)) {
            val label = when (action) {
                is BubbleAction.SetMode -> getString(
                    if (action.active) R.string.cd_bubble_action_mode_active else R.string.cd_bubble_action_mode,
                    getString(ModeCrossWindow.labelRes(action.mode)),
                )
                BubbleAction.Hide -> getString(R.string.cd_hide)
                BubbleAction.Discard -> getString(R.string.cd_bubble_action_discard)
                BubbleAction.History -> getString(R.string.btn_hist_action)
            }
            actionIds += ViewCompat.addAccessibilityAction(view, label) { _, _ ->
                when (action) {
                    is BubbleAction.SetMode -> setMode(action.mode)
                    BubbleAction.Hide -> if (state == BubbleState.IDLE) {
                        restorePosition()
                        hideUntilNextField()
                    }
                    BubbleAction.Discard -> if (canDiscard()) discard()
                    BubbleAction.History -> if (state == BubbleState.IDLE) openHistory()
                }
                true
            }
        }
    }

    // --- Sichtbar nur am Textfeld, Ausblenden bis zum naechsten Feld (UX-Spec §6.22) ---

    /** Entscheidet aus den Meldungen der Bedienungshilfe, ob der Knopf zu sehen ist. */
    private val visibility = BubbleVisibility()

    /** Finger liegt auf dem Knopf: voll deckend, und waehrend der Geste wird nicht versteckt. */
    private var touching = false

    /** Aufnahme oder Senden: der Knopf bleibt sichtbar, auch ohne Feld oder Tastatur. */
    private fun busy() = state == BubbleState.RECORDING || state == BubbleState.SENDING

    /**
     * Nimmt nur den View weg; der Dienst laeuft weiter — aus dem Hintergrund duerfte er unter
     * Android 15 nicht wieder starten. Keine Frist, kein "Einblenden": zurueck kommt er am naechsten Feld.
     */
    private fun hideUntilNextField() {
        historyPanel.hide()
        visibility.hide()
        updateVisibility()
    }

    private fun onFocus(focus: FieldFocus?) {
        if (historyPanel.isShown) closeHistoryOnChange(focus)
        focus?.field?.let {
            focusField = it
            focusFieldBox = focus.fieldBox
            focusAtUnknownHost = focus.unknownHost
        }
        if (focus?.keyboardOpen == true) keyboard = focus.keyboard
        visibility.onFocus(focus)
        updateVisibility()
        // Anderes Feld oder neue Lage (Tastatur, Drehen) bei sichtbarem Knopf: neu setzen — nicht mitten in Geste,
        // Aufnahme oder Senden. Nicht bei jedem Fensterereignis (der Gang durch den Fensterbaum kostet).
        val shown = bubbleView?.visibility == View.VISIBLE
        if (shown && placementStale() && !touching && !busy()) restorePosition()
    }

    /**
     * Feld, Feldlage (Scrollen, adjustPan/adjustResize; FOLGE-BTN-SCROLL), Tastatur-Lage oder Display haben sich seit
     * dem letzten Setzen geaendert (EXTRA-DREH-KNOPF). Gleiche Meldungen setzen nichts neu: keine Schleife.
     */
    private fun placementStale() = focusField != placedField || focusFieldBox != placedFieldBox ||
        keyboard != placedKeyboard || displayChanged

    /**
     * Drehen, Mehrfenster, andere Bildschirmgroesse: Feld-Kennung gleich, Lage neu. Die App ordnet erst danach um,
     * deshalb setzt die naechste Meldung der Bedienungshilfe den Knopf mit frischer Feld- und Tastatur-Lage neu.
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        displayChanged = true
    }

    /** Zeigt oder versteckt den View nach [visibility]; nie mitten in einer Geste. */
    private fun updateVisibility() {
        val v = bubbleView ?: return
        val show = visibility.visible(busy())
        if (show == (v.visibility == View.VISIBLE) || (!show && touching)) return
        if (show) {
            restorePosition() // ans Feld setzen; das Display kann sich gedreht haben
            refreshActions() // der Modus kann sich in der App geaendert haben
        }
        v.visibility = if (show) View.VISIBLE else View.GONE
    }

    /** Ruhe halb deckend, Beruehrung/Aufnahme/Senden voll ([BubbleVisibility.alpha]). */
    private fun updateAlpha() {
        val v = bubbleView ?: return
        val target = BubbleVisibility.alpha(state, touching, copiedHint)
        v.animate().cancel()
        // Versteckt oder nicht angehaengt laeuft keine Animation: direkt setzen.
        if (BubbleAnimators.reduceMotion(this) || v.visibility != View.VISIBLE || !v.isAttachedToWindow) {
            v.alpha = target
        } else {
            v.animate().alpha(target).setDuration(BubbleMotion.ALPHA_FADE_MS).start()
        }
    }

    /** Feld, an das der Knopf zuletzt gesetzt wurde; ein anderes Feld setzt ihn neu. */
    private var focusField: FieldKey? = null
    private var placedField: FieldKey? = null

    /** Gemeldete und beim Setzen geltende Lage des Fokusfelds; wandert das Feld, setzt er sich neu. */
    private var focusFieldBox: Box? = null
    private var placedFieldBox: Box? = null

    /** [focusField] ist ein unbekanntes Feld (K2); beim Diktat-Start in [recordingAtUnknownHost] gemerkt. */
    private var focusAtUnknownHost = false

    /** Das laufende Diktat begann am K2-Wirt: nur dann sperrt ein unklarer Wirt am Ende ([FocusLock.UNCLEAR_HOST]). */
    @Volatile private var recordingAtUnknownHost = false

    /** Zuletzt gemeldete und beim Setzen geltende Tastatur-Lage; eine neue Lage setzt ihn neu. */
    private var keyboard: Box? = null
    private var placedKeyboard: Box? = null

    /** Konfiguration (Drehen, Groesse) seit dem letzten Setzen geaendert. */
    private var displayChanged = false

    /**
     * Setzt den Knopf ans Fokusfeld ([BubblePlacement]: darueber, hoch aus dem Feld, nach unten ausweichen,
     * sonst bleiben); ohne Feldlage an die gemerkte Stelle. Die gemerkte Position bleibt unangetastet.
     */
    private fun restorePosition() {
        val saved = BubblePos(prefs.floatX, prefs.floatY)
        val layout = fieldLayout()
        val p = if (layout == null) {
            clampToScreen(saved.x, saved.y, 0, 0)
        } else {
            val dm = resources.displayMetrics
            val frame = (BubblePosition.BUBBLE_FRAME_DP * dm.density).toInt()
            val w = bubbleView?.width?.takeIf { it > 0 } ?: frame
            val h = bubbleView?.height?.takeIf { it > 0 } ?: frame
            BubblePlacement.place(layout, w, h, saved, dm.widthPixels, dm.heightPixels).pos
        }
        placedField = focusField
        placedFieldBox = focusFieldBox
        placedKeyboard = keyboard
        displayChanged = false
        lp.x = p.x
        lp.y = p.y
        runCatching { wm.updateViewLayout(bubbleView, lp) }
    }

    // --- Verlauf im Knopf (WA-BTN-HISTORY) -------------------------------------

    private lateinit var historyPanel: HistoryPanel

    /** Panel des Verlaufs (Tests: offen, Liste, Eintrag). */
    @VisibleForTesting internal val history: HistoryPanel get() = historyPanel

    /**
     * Doppeltipp aus der Ruhe: Der erste Tipp hat eine Aufnahme gestartet (hoechstens 2 × 300 ms, ohne
     * Diktat) — still verwerfen, ohne "Diktat verworfen". Nimmt der Knopf nicht mehr auf (Mikrofon tot),
     * gilt der Druck als normaler Tipp.
     */
    private fun onDoubleTap() {
        if (state != BubbleState.RECORDING) {
            onTap()
            return
        }
        // Synchron wie discard(): ein sofortiger neuer Tipp darf keinen halb freigegebenen Recorder sehen.
        recorder.cancel()
        pendingSamples = null
        applyState(BubbleState.IDLE)
        openHistory()
    }

    /** Nie ueber einem Passwortfeld und nie auf dem Sperrbildschirm (Verlauf bleibt privat). */
    private fun openHistory() {
        if (targetIsPassword() || deviceLocked()) {
            renderer?.haptic(BubbleMotion.Haptic.REJECT)
            return
        }
        renderer?.haptic(BubbleMotion.Haptic.CONFIRM)
        historyOpenedIn = focusField
        historyOpenedApp = foregroundApp(null)
        historyPanel.show()
    }

    /** App beim Oeffnen des Panels ([HistoryPanelGuard.leftApp]: eine andere App vorn schliesst). */
    private var historyOpenedApp: String? = null

    /**
     * Jede Meldung der Bedienungshilfe (Fokus, Fensterwechsel, Fensterzustand) prueft das offene Panel: Feld,
     * Sperre und App im Vordergrund ([HistoryPanelGuard.leftApp]).
     */
    private fun closeHistoryOnChange(focus: FieldFocus?) {
        if (HistoryPanelGuard.closesOn(focus, historyOpenedIn, deviceLocked()) ||
            HistoryPanelGuard.leftApp(foregroundApp(historyOpenedApp), historyOpenedApp, packageName)
        ) {
            historyPanel.hide()
        }
    }

    private fun deviceLocked(): Boolean =
        (getSystemService(KEYGUARD_SERVICE) as? KeyguardManager)?.isKeyguardLocked == true

    /** Fokusfeld beim Oeffnen des Panels ([HistoryPanelGuard]: Feld in anderem Fenster schliesst). */
    private var historyOpenedIn: FieldKey? = null

    /** Bildschirm aus (Power-Taste, Zeitlimit; danach Sperre) und Home/Uebersicht/Assistent schliessen das Panel. */
    private val closeHistory = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = historyPanel.hide()
    }
    private var closeHistoryRegistered = false

    private fun registerHistoryClose() {
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
            // Ab Android 12 nur fuer das Senden durch Apps gesperrt; das System sendet es bei Home und Uebersicht weiter.
            @Suppress("DEPRECATION")
            addAction(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)
        }
        ContextCompat.registerReceiver(this, closeHistory, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        closeHistoryRegistered = true
    }

    private fun onTap() = when (state) {
        BubbleState.IDLE -> startRec()
        BubbleState.RECORDING -> stopRec()
        BubbleState.SENDING -> skipRefine() // laeuft schon; nur in der Textverbesserung gibt es den Ausweg
        BubbleState.ERROR -> retry()
    }

    // --- Zustands-Anzeige ----------------------------------------------------

    private fun elapsedMs() = SystemClock.elapsedRealtime() - recordingStartedAt

    private fun render() {
        val visual = BubbleVisuals.visualFor(state, copiedHint, BubbleAnimators.reduceMotion(this), refining)
        renderer?.render(visual, elapsedMs())
    }

    /**
     * Zustand setzen und zeichnen. [copied] zeigt in IDLE fuer 2 s "Kopiert — einfuegen";
     * TalkBack bekommt nur echte Wechsel angesagt.
     */
    private fun applyState(next: BubbleState, copied: Boolean = false) {
        val previous = state
        state = next
        if (next != BubbleState.SENDING) refining = false
        copiedHint = copied
        main.removeCallbacks(tick)
        main.removeCallbacks(clearCopiedHint)
        render()
        updateAlpha()
        updateVisibility() // Ende von Aufnahme/Senden bei geschlossener Tastatur: jetzt weg
        if (previous != next) {
            renderer?.announce()
            refreshActions()
        }
        if (next == BubbleState.RECORDING) main.post(tick)
        if (copied) main.postDelayed(clearCopiedHint, BubbleMotion.COPIED_HINT_MS)
    }

    // --- Aufnahme + Transkription -------------------------------------------

    private fun startRec() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            toast(getString(R.string.kb_need_permission))
            startActivity(AppNav.setup(this, SETUP_STEP_MIC))
            return
        }
        if (!TranscriptionEngine.isConfigured(this)) {
            toast(getString(R.string.float_not_configured))
            startActivity(AppNav.setup(this))
            return
        }
        // Vor dem Mikrofon: die Vibration soll nicht als Ton in der Aufnahme landen.
        renderer?.haptic(BubbleMotion.Haptic.CONFIRM)
        if (recorder.start()) {
            recordingStartedAt = SystemClock.elapsedRealtime()
            recordingAtUnknownHost = focusAtUnknownHost
            pendingSamples = null
            lengthLimited = prefs.engine == Engine.ONLINE
            longWarned = false
            applyState(BubbleState.RECORDING)
            TranscriptionEngine.warmUp(this) // lokales Textmodell parallel zur Aufnahme laden
        } else {
            toast(getString(R.string.kb_error))
        }
    }

    /**
     * Aufnahme beenden und senden. [requireSpeech] (Moduswahl im Kreuz): ohne Sprachpegel nichts senden,
     * keine Anfrage an die Erkennung — dann war es nur ein Moduswechsel (N7) oder ein stilles Halten.
     * [haptic] false, wenn der Aufrufer schon eine Haptik gegeben hat (eine je Loslassen).
     */
    private fun stopRec(requireSpeech: Boolean = false, haptic: Boolean = true) {
        if (state != BubbleState.RECORDING) return
        applyState(BubbleState.SENDING)
        if (haptic) renderer?.haptic(BubbleMotion.Haptic.CONTEXT_CLICK)
        runIo {
            val samples = recorder.stop()
            // Sehr kurze Aufnahmen (< 0,3 s) verwerfen — meist versehentliche Taps.
            if (samples.size < AudioRecorder.SAMPLE_RATE * 3 / 10 || (requireSpeech && !ModeCross.hasSpeech(samples))) {
                main.post { applyState(BubbleState.IDLE) }
                return@runIo
            }
            send(samples)
        }
    }

    private fun retry() {
        val samples = pendingSamples
        if (samples == null) {
            applyState(BubbleState.IDLE)
            return
        }
        applyState(BubbleState.SENDING)
        renderer?.haptic(BubbleMotion.Haptic.CONTEXT_CLICK)
        runIo { send(samples) }
    }

    /**
     * Hintergrundarbeit, die den Knopf garantiert wieder aus SENDING holt: ein Throwable, das
     * kein Exception ist (OutOfMemoryError bei sehr langen Diktaten), versickert sonst im Future
     * von submit(), und der Knopf reagiert bis zum Neustart nicht mehr.
     */
    private fun runIo(block: () -> Unit) {
        io.execute {
            try {
                block()
            } catch (e: Throwable) {
                Log.e(TAG, "Diktat abgebrochen", e)
                pendingSamples = null
                main.post {
                    toast(getString(R.string.kb_error))
                    applyState(BubbleState.IDLE)
                }
            }
        }
    }

    /** Verwirft eine laufende Aufnahme oder das gepufferte Audio. */
    private fun discard() {
        if (state == BubbleState.RECORDING) recorder.cancel()
        pendingSamples = null
        applyState(BubbleState.IDLE)
        toast(getString(R.string.float_discarded))
    }

    /** Tipp waehrend der Textverbesserung: den erkannten Text sofort ohne KI einfuegen. */
    private fun skipRefine() {
        if (!refining) return
        refineSkip?.skip()
        renderer?.haptic(BubbleMotion.Haptic.CONFIRM)
    }

    /** Main-Thread: die Uebertragung ist in der Textverbesserung angekommen — Label und Ansage nennen den Ausweg. */
    private fun showRefining(skip: RefineSkip) {
        if (refineSkip !== skip || state != BubbleState.SENDING) return
        refining = true
        render()
        renderer?.announce()
    }

    /** Laeuft auf dem io-Thread. */
    private fun send(samples: FloatArray) {
        // Passwortfeld schon vor dem Senden (Audit B8): Der Text kaeme ohnehin nirgends an, also geht auch der Ton nicht
        // raus. Ein unklarer Wirt zaehlt hier nicht, er kann sich bis zum Einfuegen klaeren.
        if (targetLock(recordingAtUnknownHost) == FocusLock.PASSWORD) {
            pendingSamples = null
            main.post { showBlocked(FocusLock.PASSWORD) }
            return
        }
        val skip = RefineSkip()
        refineSkip = skip
        try {
            val dictation = TranscriptionEngine.transcribe(
                applicationContext,
                samples,
                skip = skip,
                onRefineStart = { main.post { showRefining(skip) } },
            )
            val text = dictation.text
            val out = if (prefs.trailingSpace && text.isNotEmpty()) "$text " else text
            // Vor dem Einfuegen, nie aus einem Passwortfeld (Ziel = Fokusfeld der Bedienungshilfe). Ein unklarer
            // Wirt sperrt nur, wenn das Diktat am K2-Wirt begann (EXTRA-FOKUS-DIKTAT).
            val lock = targetLock(recordingAtUnknownHost)
            if (lock == FocusLock.NONE) History.record(applicationContext, HistorySource.BUBBLE, dictation)
            pendingSamples = null
            main.post {
                // Gesperrt: weder einfuegen noch in die Zwischenablage (UX-Spec §6.22). Die
                // Bedienungshilfe prueft beim Einfuegen selbst noch einmal (Fokus kann wechseln).
                val result = when {
                    out.isBlank() -> null
                    lock != FocusLock.NONE -> InsertResult.BLOCKED
                    else -> TextInserterAccessibilityService.tryInsert(out)
                }
                if (result == InsertResult.BLOCKED) {
                    showBlocked(lock)
                    return@post
                }
                val copied = result == InsertResult.FAILED
                if (copied) fallbackClipboard(out)
                applyState(BubbleState.IDLE, copied = copied)
                renderer?.flashSuccess()
                dictation.result.skipped?.let { toast(getString(R.string.refine_skipped, it)) }
                    ?: dictation.result.note?.let { toast(it) }
            }
        } catch (e: ApiNotConfiguredException) {
            pendingSamples = null
            main.post {
                toast(getString(R.string.float_not_configured))
                applyState(BubbleState.IDLE)
                startActivity(AppNav.setup(this))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Transkription fehlgeschlagen", e)
            // Nur puffern, wenn ein zweiter Versuch ueberhaupt Sinn hat — sonst
            // haengt der Knopf dauerhaft im Fehlerzustand.
            val retryable = e.isRetryable()
            pendingSamples = if (retryable) samples else null
            main.post {
                toast(e.message ?: getString(R.string.kb_error))
                applyState(if (retryable) BubbleState.ERROR else BubbleState.IDLE)
                renderer?.shake()
                renderer?.haptic(BubbleMotion.Haptic.REJECT)
            }
        } finally {
            refineSkip = null
        }
    }

    /** Main-Thread: gesperrt, nichts eingefuegt — zurueck in Ruhe, mit Grund. */
    private fun showBlocked(lock: FocusLock) {
        applyState(BubbleState.IDLE)
        renderer?.haptic(BubbleMotion.Haptic.REJECT)
        toast(getString(if (lock == FocusLock.UNCLEAR_HOST) R.string.fokus_unclear_blocked else R.string.float_password_blocked))
    }

    private fun fallbackClipboard(text: String) {
        runCatching {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("whisperloom", text.trim()))
        }
        toast(getString(R.string.float_clipboard_fallback))
    }

    private fun toast(msg: String) = main.post {
        Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        _running.value = false
        if (::prefs.isInitialized) prefs.unobserve(onPrefsChange)
        main.removeCallbacks(tick)
        main.removeCallbacks(clearCopiedHint)
        main.removeCallbacks(holdStart)
        if (closeHistoryRegistered) runCatching { unregisterReceiver(closeHistory) }
        removeWindows()
        historyPanel.release()
        if (recorder.hasSession) recorder.cancel()
        io.shutdown()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "FloatingMic"

        /** Einstellungen, die Ansage und TalkBack-Aktionen des Knopfs bestimmen ([onPrefsChange]). */
        private val REFRESH_KEYS = setOf(
            Prefs.KEY_REFINE_MODE, Prefs.KEY_PROMPT_LEVEL, Prefs.KEY_CUSTOM_ACTIVE, Prefs.KEY_CUSTOM_MODES,
        )

        /** Fenstertitel des Knopfs in `dumpsys window` (Emulator-Pruefung tools/bubble_emulator_check.py). */
        const val WINDOW_TITLE = "WhisperLoomBubble"

        /** Assistenten-Schritt "Mikrofon erlauben" (UX-Spec §2.2). */
        private const val SETUP_STEP_MIC = 3

        /** Statusleiste vor Android 11 (ohne WindowMetrics): Modus-Kreuz bleibt darunter. */
        private const val STATUS_BAR_FALLBACK_DP = 24

        /**
         * Sperre am Diktat-Ende (Argument: Diktat begann am K2-Wirt). Naht fuer Tests ohne Bedienungshilfe;
         * ohne Bedienungshilfe ist das Ziel unbekannt ([FocusLock.NONE]).
         */
        @VisibleForTesting
        internal var targetLock: (Boolean) -> FocusLock = TextInserterAccessibilityService::focusLock

        /**
         * Gesperrtes Ziel ohne Diktat-Bezug (Verlauf-Panel u. a.): streng wie vor dieser Aenderung, also auch ein
         * unklarer Wirt sperrt. Setzbare Naht fuer Tests, Standard zeigt auf [targetLock].
         */
        @VisibleForTesting
        internal var targetIsPassword: () -> Boolean = { targetLock(true) != FocusLock.NONE }

        /** Lage von Fokusfeld, Nachbarfeldern und Tastatur (Tests setzen sie direkt). */
        internal var fieldLayout: () -> FieldLayout? = TextInserterAccessibilityService::fieldLayout

        /**
         * App im Vordergrund fuer das Verlaufs-Fenster: Paket oder Fenster-Kennung, wenn die App unlesbar ist (null =
         * Bedienungshilfe aus oder kein App-Fenster). Parameter: die Antwort beim Oeffnen, null beim Oeffnen selbst.
         */
        internal var foregroundApp: (String?) -> String? = TextInserterAccessibilityService::foregroundApp

        private val _running = MutableStateFlow(false)

        /**
         * Ob der schwebende Knopf laeuft (Dienst gebunden, Overlay angelegt) — beobachtbar, damit die App
         * umschaltet, wenn die Bedienungshilfe den Dienst loest.
         */
        val running: StateFlow<Boolean> = _running.asStateFlow()

        /** Momentaufnahme von [running] (SystemStatus.read). */
        val isRunning: Boolean get() = _running.value

        /** Laufender Dienst fuer Meldungen der Bedienungshilfe (gleicher Prozess). */
        @Volatile private var instance: FloatingMicService? = null

        /**
         * Die Bedienungshilfe meldet Fokus und Tastatur (nur Metadaten, kein Inhalt); null = sie ist
         * aus. Ohne Meldung erscheint der Knopf nicht.
         */
        fun focusChanged(focus: FieldFocus?) {
            val service = instance ?: return
            service.main.post { service.onFocus(focus) }
        }

        /** Die Bedienungshilfe hat verbunden: fehlendes oder veraltetes Knopf-Fenster neu anlegen ([overlayOwnerChanged]). */
        fun overlayConnected() {
            val service = instance ?: return
            service.main.post { service.overlayOwnerChanged() }
        }

    }
}
