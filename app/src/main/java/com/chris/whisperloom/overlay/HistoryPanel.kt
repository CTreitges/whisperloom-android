package com.chris.whisperloom.overlay

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.VisibleForTesting
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.R
import com.chris.whisperloom.history.CustomVersion
import com.chris.whisperloom.history.History
import com.chris.whisperloom.history.HistoryEntry
import com.chris.whisperloom.history.HistorySource
import com.chris.whisperloom.history.Processing
import com.chris.whisperloom.ui.history.HistoryText
import com.chris.whisperloom.ui.settings.cleanupLabel
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Verlauf im schwebenden Knopf (WA-BTN-HISTORY): ein dezentes Overlay-Fenster ueber der fremden App,
 * geoeffnet per Doppeltipp ([BubbleGesture.Release.HISTORY]). Liste der Diktate (neueste zuerst) mit
 * "Kopieren" und "Neu verarbeiten"; der Eintrag zeigt wie das Teilen-Fenster der Sprachnachrichten
 * Chips "Ursprungstext" | <Stufe> ueber dem Text, "Neu verarbeiten" klappt die Stufen auf und rechnet
 * ueber den bestehenden Weg [History.reprocess] (aus dem Rohtext, eine Textanfrage). Scheitert die
 * KI, bleibt der bisherige Text mit roter Hinweiszeile.
 *
 * Liest den Verlauf nur ([History.list], [History.get]); Oeffnen und Kopieren schreiben nichts.
 * Schliesst bei Tipp ausserhalb (ACTION_OUTSIDE) und mit Zurueck. Klassische Views wie das Overlay.
 * Logs nur Metadaten, nie Text.
 */
class HistoryPanel(
    private val ctx: Context,
    private val wm: WindowManager,
    /** Fenstertyp wie der Knopf ([FloatingMicService.windowType]). */
    private val windowType: Int = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
) {

    private val main = Handler(Looper.getMainLooper())

    /** Eigener Faden: eine Neuverarbeitung dauert bis Minuten und darf kein Diktat aufhalten. */
    private val io: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "loom-hist-io") }

    private val dp = ctx.resources.displayMetrics.density
    private val zone: ZoneId = ZoneId.systemDefault()

    private var root: PanelRoot? = null
    private var content: FrameLayout? = null
    private var title: TextView? = null
    private var back: ImageButton? = null

    /** Geladene Eintraege; null = laedt noch. */
    @VisibleForTesting internal var entries: List<HistoryEntry>? = null
        private set

    @VisibleForTesting internal var list: ListView? = null
        private set

    /** Offener Eintrag; null = Liste. */
    @VisibleForTesting internal var detail: Detail? = null
        private set

    /** Zaehlt jedes Oeffnen: Antworten eines geschlossenen Fensters gelten nicht mehr. */
    private var generation = 0

    val isShown: Boolean get() = root != null

    // --- Fenster -------------------------------------------------------------

    fun show() {
        hide()
        generation++
        val r = PanelRoot(ctx).apply {
            tag = WINDOW_TITLE
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = 20 * dp
                setColor(ctx.getColor(R.color.loom_surfaceContainerHigh))
                setStroke(dp.toInt().coerceAtLeast(1), ctx.getColor(R.color.loom_outlineVariant))
            }
            elevation = 6 * dp
            setPadding(px(12), px(8), px(12), px(12))
            isFocusableInTouchMode = true
        }
        r.addView(header())
        val c = FrameLayout(ctx)
        r.addView(c, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        content = c
        val dm = ctx.resources.displayMetrics
        val lp = WindowManager.LayoutParams(
            minOf(dm.widthPixels - px(24), px(MAX_WIDTH_DP)),
            (dm.heightPixels * HEIGHT_FRACTION).toInt(),
            windowType,
            // Fokussierbar fuer Zurueck; Tipps ausserhalb gehen an die App darunter und melden ACTION_OUTSIDE.
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.CENTER
            title = WINDOW_TITLE
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
        }
        if (runCatching { wm.addView(r, lp) }.isFailure) return
        root = r
        r.requestFocus()
        showList()
        load()
    }

    fun hide() {
        root?.let { runCatching { wm.removeView(it) } }
        root = null
        content = null
        list = null
        detail = null
        entries = null
        generation++
    }

    /** Dienst endet: Fenster weg, Faden beenden (eine laufende Rechnung speichert noch selbst). */
    fun release() {
        hide()
        io.shutdown()
    }

    /** Zurueck: im Eintrag zur Liste, sonst schliessen. */
    @VisibleForTesting internal fun onBack() {
        if (detail != null) showList() else hide()
    }

    private inner class PanelRoot(context: Context) : LinearLayout(context) {
        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP) onBack()
                return true
            }
            return super.dispatchKeyEvent(event)
        }

        @SuppressLint("ClickableViewAccessibility") // ACTION_OUTSIDE ist kein Klick
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                hide()
                return true
            }
            return super.onTouchEvent(event)
        }
    }

    private fun header(): View {
        val row = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        val b = iconButton(R.drawable.ic_arrow_back, R.string.btn_hist_back) { showList() }
        b.visibility = View.GONE
        back = b
        row.addView(b)
        val t = TextView(ctx).apply {
            text = ctx.getString(R.string.btn_hist_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTextColor(ctx.getColor(R.color.loom_onSurface))
            setPadding(px(4), 0, 0, 0)
            isFocusable = false
        }
        title = t
        row.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(iconButton(R.drawable.ic_close, R.string.btn_hist_close) { hide() })
        return row
    }

    // --- Liste ---------------------------------------------------------------

    private fun load() {
        val gen = generation
        val app = ctx.applicationContext
        io.execute {
            val loaded = runCatching { History.list(app) }.getOrElse {
                Log.w(TAG, "Verlauf nicht geladen (${it.javaClass.simpleName})")
                emptyList()
            }
            main.post {
                if (gen != generation) return@post
                entries = loaded
                if (detail == null) showList()
            }
        }
    }

    private fun showList() {
        val c = content ?: return
        detail = null
        back?.visibility = View.GONE
        title?.text = ctx.getString(R.string.btn_hist_title)
        c.removeAllViews()
        val loaded = entries
        if (loaded == null || loaded.isEmpty()) {
            val message = when {
                loaded == null -> R.string.btn_hist_loading
                !Prefs(ctx).historyEnabled -> R.string.btn_hist_off
                else -> R.string.btn_hist_empty
            }
            c.addView(body(ctx.getString(message)).apply { setPadding(px(8), px(16), px(8), px(16)) })
            list = null
            return
        }
        val lv = ListView(ctx).apply {
            divider = null
            adapter = Rows(loaded)
            isVerticalScrollBarEnabled = true
        }
        list = lv
        c.addView(lv)
    }

    private inner class Rows(private val items: List<HistoryEntry>) : BaseAdapter() {
        private val today = LocalDate.now(zone)
        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            // Wiederverwendete Zeilen (500 Eintraege): die Zeile haengt am Tag ihrer Wurzel.
            val row = (convertView?.tag as? RowView) ?: RowView()
            row.bind(items[position], today)
            return row.view
        }

        /** Eine Zeile: Datum · Quelle, Text (3 Zeilen), Kopieren | Neu verarbeiten. */
        private inner class RowView {
            val view = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(px(8), px(8), px(8), px(4))
                tag = this@RowView
            }
            private val meta = small("")
            private val text = body("").apply {
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
            }
            private var entry: HistoryEntry? = null

            init {
                view.addView(meta)
                view.addView(text)
                val actions = LinearLayout(ctx).apply { gravity = Gravity.END }
                actions.addView(textButton(R.string.btn_hist_copy) { entry?.let { copy(preview(it)) } })
                actions.addView(textButton(R.string.btn_hist_reprocess) { entry?.let { showDetail(it, stagesOpen = true) } })
                view.addView(actions)
                text.setOnClickListener { entry?.let { showDetail(it, stagesOpen = false) } }
            }

            fun bind(e: HistoryEntry, today: LocalDate) {
                entry = e
                val day = HistoryText.day(e.createdAt, zone)
                val source = ctx.getString(
                    if (e.source == HistorySource.BUBBLE) R.string.history_source_bubble else R.string.history_source_keyboard,
                )
                meta.text = ctx.getString(R.string.btn_hist_meta, HistoryText.date(day, today), HistoryText.time(e.createdAt, zone), source)
                text.text = preview(e)
            }
        }
    }

    // --- Eintrag (Muster des Neu-verarbeiten-Fensters) ------------------------

    /**
     * Offener Eintrag: gezeigte Fassung ([shown], null = Ursprungstext, [showRecorded] = Fassung des damaligen eigenen
     * Modus), laufende Rechnung ([busy]).
     */
    @VisibleForTesting internal inner class Detail(var entry: HistoryEntry) {
        var shown: Processing? = HistoryText.initial(entry)

        /** Diktat mit eigenem Modus: seine Fassung liegt in `custom`, nicht in `versions` (#78, M5). */
        val recorded: CustomVersion? get() = recordedText(entry)
        var showRecorded = shown == null && recorded != null
        var busy: Processing? = null
        var error: String? = null
        var stagesOpen = false
        val view = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val text: TextView = body("").apply { setTextIsSelectable(true) }
        val chips = LinearLayout(ctx)
        val note: TextView = small("").apply { setTextColor(ctx.getColor(R.color.loom_error)) }
        val stages = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        /** Sichtbarer Text: die gezeigte Fassung, sonst der Rohtext. */
        val visibleText: String get() =
            recorded?.takeIf { showRecorded }?.version?.text ?: shown?.let { entry.versions[it]?.text } ?: entry.raw

        fun render() {
            chips.removeAllViews()
            chips.addView(chip(ctx.getString(R.string.btn_hist_original), selected = shown == null && !showRecorded) { select(null) })
            val stage = busy ?: shown
            val mode = recorded
            if (stage != null) {
                val label = if (busy != null) ctx.getString(R.string.btn_hist_busy) else label(stage)
                chips.addView(chip(label, selected = shown != null && busy == null) { select(shown ?: HistoryText.initial(entry)) })
            } else if (mode != null) {
                chips.addView(chip(mode.name, selected = showRecorded) { selectRecorded() })
            }
            text.text = visibleText
            note.text = error.orEmpty()
            note.visibility = if (error == null) View.GONE else View.VISIBLE
            stages.visibility = if (stagesOpen) View.VISIBLE else View.GONE
        }

        fun select(p: Processing?) {
            if (busy != null) return
            shown = p?.takeIf { it in entry.versions }
            showRecorded = false
            render()
        }

        fun selectRecorded() {
            if (busy != null || recorded == null) return
            shown = null
            showRecorded = true
            render()
        }
    }

    @VisibleForTesting internal fun showDetail(entry: HistoryEntry, stagesOpen: Boolean) {
        val c = content ?: return
        val d = Detail(entry)
        d.stagesOpen = stagesOpen
        detail = d
        back?.visibility = View.VISIBLE
        title?.text = ctx.getString(R.string.btn_hist_title)
        c.removeAllViews()
        val scroll = ScrollView(ctx).apply { addView(d.text) }
        d.view.addView(d.chips)
        d.view.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        d.view.addView(d.note)
        val actions = LinearLayout(ctx).apply { gravity = Gravity.END }
        actions.addView(textButton(R.string.btn_hist_copy) { copy(d.visibleText) })
        actions.addView(
            textButton(R.string.btn_hist_reprocess) {
                d.stagesOpen = !d.stagesOpen
                d.render()
            },
        )
        d.view.addView(actions)
        d.stages.addView(small(ctx.getString(R.string.btn_hist_reprocess_hint)))
        d.stages.addView(small(ctx.getString(R.string.btn_hist_stages).uppercase()).apply { setPadding(0, px(8), 0, 0) })
        for (p in HistoryText.stages(Prefs(ctx).promptLevelEnabled)) {
            d.stages.addView(textButton(0, label(p)) { reprocess(d, p) }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
        }
        d.view.addView(d.stages)
        c.addView(d.view)
        d.render()
    }

    /** Rechnet ueber [History.reprocess]; Erfolg zeigt die neue Fassung, sonst bleibt der Text. */
    @VisibleForTesting internal fun reprocess(d: Detail, p: Processing) {
        if (d.busy != null) return
        d.busy = p
        d.error = null
        d.stagesOpen = false
        d.render()
        val gen = generation
        val app = ctx.applicationContext
        val id = d.entry.id
        io.execute {
            val outcome: Pair<HistoryEntry?, String?> = try {
                val r = History.reprocess(app, id, p)
                when {
                    r == null -> null to ctx.getString(R.string.btn_hist_gone)
                    r.kept -> History.get(app, id) to ctx.getString(R.string.btn_hist_kept)
                    p == Processing.OFF || r.result.refined -> History.get(app, id) to null
                    else -> null to (r.result.skipped?.let { ctx.getString(R.string.btn_hist_failed, it) }
                        ?: ctx.getString(R.string.btn_hist_failed_unknown))
                }
            } catch (e: Exception) {
                Log.w(TAG, "Neu verarbeiten fehlgeschlagen (${e.javaClass.simpleName})")
                null to ctx.getString(R.string.btn_hist_failed_unknown)
            }
            main.post {
                if (gen != generation || detail !== d) return@post
                d.busy = null
                val (fresh, error) = outcome
                if (fresh != null) {
                    d.entry = fresh
                    if (error == null) {
                        d.shown = p.takeIf { it in fresh.versions }
                        d.showRecorded = false
                    }
                    // Liste zeigt beim Zurueck die neue Fassung
                    entries = entries?.map { if (it.id == fresh.id) fresh else it }
                }
                d.error = error
                d.render()
            }
        }
    }

    // --- Bausteine -------------------------------------------------------------

    private fun copy(text: String) {
        runCatching {
            val cm = ctx.getSystemService(ClipboardManager::class.java)
            cm.setPrimaryClip(ClipData.newPlainText("whisperloom", text.trim()))
        }
        Toast.makeText(ctx.applicationContext, ctx.getString(R.string.btn_hist_copied), Toast.LENGTH_SHORT).show()
    }

    private fun label(p: Processing): String = when {
        p == Processing.EDITED -> ctx.getString(R.string.history_version_edited)
        p.cleanup != null -> ctx.getString(cleanupLabel(p.cleanup))
        else -> ctx.getString(ModeCrossWindow.labelRes(requireNotNull(p.stage)))
    }

    private fun px(v: Int) = (v * dp).toInt()

    private fun body(s: String) = TextView(ctx).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        setTextColor(ctx.getColor(R.color.loom_onSurface))
    }

    private fun small(s: String) = TextView(ctx).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setTextColor(ctx.getColor(R.color.loom_onSurfaceVariant))
    }

    private fun textButton(res: Int, label: String = ctx.getString(res), onClick: () -> Unit) = TextView(ctx).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setTextColor(ctx.getColor(R.color.loom_primary))
        minHeight = px(TOUCH_DP)
        gravity = Gravity.CENTER
        setPadding(px(12), 0, px(12), 0)
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    private fun chip(label: String, selected: Boolean, onClick: () -> Unit) = TextView(ctx).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setTextColor(ctx.getColor(if (selected) R.color.loom_onSecondaryContainer else R.color.loom_onSurfaceVariant))
        background = GradientDrawable().apply {
            cornerRadius = 8 * dp
            setColor(ctx.getColor(if (selected) R.color.loom_secondaryContainer else R.color.loom_surfaceContainerHigh))
            setStroke(dp.toInt().coerceAtLeast(1), ctx.getColor(R.color.loom_outline))
        }
        minHeight = px(32)
        gravity = Gravity.CENTER
        setPadding(px(12), 0, px(12), 0)
        isSelected = selected
        isClickable = true
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(0, px(4), px(8), px(4)) }
    }

    private fun iconButton(icon: Int, description: Int, onClick: () -> Unit) = ImageButton(ctx).apply {
        setImageDrawable(ctx.getDrawable(icon)?.mutate()?.apply { setTint(ctx.getColor(R.color.loom_onSurface)) })
        contentDescription = ctx.getString(description)
        background = null
        minimumWidth = px(TOUCH_DP)
        minimumHeight = px(TOUCH_DP)
        setOnClickListener { onClick() }
    }

    companion object {
        private const val TAG = "HistoryPanel"

        /** Fenstertitel in `dumpsys window` und Tag der Wurzel (Tests, Emulator-Pruefung). */
        const val WINDOW_TITLE = "WhisperLoomHistory"

        private const val MAX_WIDTH_DP = 420
        private const val HEIGHT_FRACTION = 0.6f
        private const val TOUCH_DP = 48

        /** Text einer Zeile: die damalige Fassung (auch die eines eigenen Modus), ohne sie (oder leer) der Rohtext. */
        fun preview(entry: HistoryEntry): String =
            recordedText(entry)?.version?.text
                ?: entry.versions[entry.processing]?.text?.takeIf { it.isNotBlank() }
                ?: entry.raw

        /** Fassung des damaligen eigenen Modus, wenn sie Text hat; null = eingebaute Verarbeitung oder leer. */
        internal fun recordedText(entry: HistoryEntry): CustomVersion? =
            entry.recordedCustom()?.takeIf { it.version.text.isNotBlank() }
    }
}
