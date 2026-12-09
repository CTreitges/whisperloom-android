package com.chris.whisperloom.ime

import android.content.res.ColorStateList
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.widget.TextViewCompat
import com.chris.whisperloom.CustomMode
import com.chris.whisperloom.R
import com.chris.whisperloom.RefineMode
import com.chris.whisperloom.overlay.BubbleAnimators

/**
 * Modus-Leiste der Diktier-Tastatur (Vertrag „Plätze und eigene Modi“, WA-KB-SLOTS): „Aus“ + die 4 Plätze aus
 * `refine.slots` + „Eigene“ als ausklappbare Zeile über der Tastenreihe. Die Rechnung steckt in [RefineSlots];
 * nach dem Muster von [GestureTargets] eine Klasse um die Views, damit der Dienst nur verdrahtet.
 *
 * Eingeklappt ist die Zeile `GONE` — die Tastatur darf im Ruhezustand nicht hoeher werden.
 *
 * Gesperrte Plätze ([RefineSlots.Lock]) bleiben lesbar (`refine_key_text_locked`, gewählt wie ungewählt ≥ 4,5:1)
 * mit Schloss-Zeichen über der Beschriftung und antippbar: der Tipp meldet [Pick.Locked] statt einer Wahl, der Dienst
 * zeigt den Weg zur Freischaltung.
 * "Aus" ist nie gesperrt.
 */
class RefineBar(
    private val row: ViewGroup,
    private val reduceMotion: () -> Boolean,
) {

    /** Was ein Tipp bzw. langes Druecken bewirken soll. */
    sealed interface Pick {
        data class Stage(val mode: RefineMode) : Pick
        data class Custom(val mode: CustomMode) : Pick

        /** Tipp auf „Eigene“: der Dienst schaltet zum naechsten eigenen Modus ([RefineSlots.nextCustom]). */
        data object NextCustom : Pick
        data class Locked(val lock: RefineSlots.Lock) : Pick

        /** „Bearbeiten …“ in der Liste der eigenen Modi. */
        data object Edit : Pick
    }

    private val ctx = row.context
    private val off: Button = row.findViewById(R.id.refine_off)
    private val slotKeys: List<Button> = listOf(
        row.findViewById(R.id.refine_slot_1),
        row.findViewById(R.id.refine_slot_2),
        row.findViewById(R.id.refine_slot_3),
        row.findViewById(R.id.refine_slot_4),
    )
    private val customKey: Button = row.findViewById(R.id.refine_custom)
    private val allKeys = listOf(off) + slotKeys + customKey

    private val root = row.rootView
    private val panel: View = root.findViewById(R.id.refine_custom_panel)
    private val list: LinearLayout = root.findViewById(R.id.refine_custom_list)
    private val edit: Button = root.findViewById(R.id.refine_custom_edit)

    private val density = ctx.resources.displayMetrics.density
    private val normalText: ColorStateList = off.textColors

    // Gesperrt als Farbliste statt fester Farbe: eine feste Farbe per setTextColor ueberstimmte state_selected,
    // gewaehlt + gesperrt stand loom_onSurfaceVariant auf loom_primaryContainer (4,35:1, WA-FIXES K1).
    private val lockedText: ColorStateList = ContextCompat.getColorStateList(ctx, R.color.refine_key_text_locked)!!

    // Je Taste ein eigenes Schloss: es folgt dem Zustand (gewaehlt) seiner Taste, ein geteiltes Drawable
    // traegt nur den Zustand der zuletzt gesetzten Taste.
    private val lockIcons = allKeys.map {
        ContextCompat.getDrawable(ctx, R.drawable.ic_lock)!!.mutate().apply {
            val size = (14 * density).toInt()
            setBounds(0, 0, size, size)
        }
    }

    // Schloss ueber der Beschriftung: Block aus Schloss + Text mittig in der 48-dp-Taste.
    private val lockedPaddingVertical = (6 * density).toInt()

    init {
        // Sechs Tasten teilen sich eine Zeile: „Anweisung“ passte bei 14 sp nicht (Emulator 1080 px: „Anwei…“).
        // Die Schrift schrumpft bis 10 sp, erst darunter kuerzt die Taste mit „…“ (lange Namen eigener Modi).
        for (key in allKeys) {
            TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(key, 10, 14, 1, TypedValue.COMPLEX_UNIT_SP)
            // Das Schloss in der Farbe der Beschriftung, je nach Zustand der Taste.
            key.compoundDrawableTintList = lockedText
        }
    }

    private var onPick: (Pick) -> Unit = {}
    private var layout: RefineSlots.Layout? = null
    private var modes: List<CustomMode> = emptyList()

    val isShown: Boolean get() = row.isVisible

    /** Ob die Liste der eigenen Modi offen ist. */
    val isListShown: Boolean get() = panel.isVisible

    fun bind(onPick: (Pick) -> Unit) {
        this.onPick = onPick
        allKeys.forEachIndexed { i, key -> key.setOnClickListener { tap(i) } }
        customKey.setOnLongClickListener {
            val lock = layout?.keys?.getOrNull(RefineSlots.CUSTOM_KEY)?.lock
            if (lock != null) onPick(Pick.Locked(lock)) else showList()
            true
        }
        edit.setOnClickListener {
            hideList()
            onPick(Pick.Edit)
        }
    }

    private fun tap(index: Int) {
        val key = layout?.keys?.getOrNull(index) ?: return
        val pick = when {
            key.lock != null -> Pick.Locked(key.lock)
            key.isCustomKey -> Pick.NextCustom
            key.custom != null -> Pick.Custom(key.custom)
            else -> Pick.Stage(key.builtin ?: RefineMode.OFF)
        }
        onPick(pick)
    }

    /**
     * Zeigt die Zeile im Stand [state] (bei jedem Aufklappen neu: Plätze, eigene Modi und Freischaltung koennen sich
     * in der App geaendert haben, waehrend die Tastatur lebte). [modes] fuer die Liste beim langen Druecken.
     */
    fun show(state: RefineSlots.Layout, modes: List<CustomMode>) {
        apply(state, modes)
        if (row.isVisible) return
        row.visibility = View.VISIBLE
        if (reduceMotion()) {
            row.alpha = 1f
            row.scaleX = 1f
            row.scaleY = 1f
        } else {
            BubbleAnimators.appear(row)
        }
    }

    fun hide() {
        hideList()
        row.visibility = View.GONE
    }

    fun hideList() {
        panel.visibility = View.GONE
    }

    private fun apply(state: RefineSlots.Layout, modes: List<CustomMode>) {
        layout = state
        this.modes = modes
        allKeys.forEachIndexed { i, key ->
            val slot = state.keys.getOrNull(i)
            key.visibility = if (slot == null) View.GONE else View.VISIBLE
            if (slot == null) return@forEachIndexed
            key.text = label(slot)
            // `isSelected` statt `isActivated`: TalkBack sagt dazu von sich aus "ausgewaehlt".
            key.isSelected = state.selected == i
            val locked = slot.lock != null
            key.setTextColor(if (locked) lockedText else normalText)
            // Schloss ueber statt vor der Beschriftung: davor nahm es bei sechs Plaetzen auf 1080 px 16 dp der
            // Breite, „Anweisung“ passte selbst bei 10 sp nicht und stand als „Anwei…“ da (WA-FIXES K2).
            key.setCompoundDrawablesRelative(null, if (locked) lockIcons[i] else null, null, null)
            key.compoundDrawablePadding = (2 * density).toInt()
            val vertical = if (locked) lockedPaddingVertical else 0
            key.setPaddingRelative(key.paddingStart, vertical, key.paddingEnd, vertical)
            // Der Tastentext allein sagt nicht, wozu er gehoert — und nicht, dass er gesperrt ist.
            val desc = ctx.getString(R.string.cd_kb_refine_level, key.text)
            key.contentDescription = if (locked) ctx.getString(R.string.kb_slot_cd_locked, desc) else desc
        }
        if (state.keys.getOrNull(RefineSlots.CUSTOM_KEY)?.lock != null || modes.isEmpty()) hideList()
        if (panel.isVisible) fillList()
    }

    private fun label(key: RefineSlots.Key): String = when {
        key.custom != null -> key.custom.name
        key.isCustomKey -> ctx.getString(R.string.kb_slot_custom)
        else -> ctx.getString(shortLabel(key.builtin ?: RefineMode.OFF))
    }

    /** Langes Druecken auf „Eigene“: alle eigenen Modi, der aktive markiert, darunter „Bearbeiten …“. */
    fun showList() {
        fillList()
        panel.visibility = View.VISIBLE
    }

    private fun fillList() {
        list.removeAllViews()
        val activeId = layout?.let { l -> l.selected?.let { l.keys.getOrNull(it)?.custom?.id } }
        val height = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 44f, ctx.resources.displayMetrics).toInt()
        val gap = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 2f, ctx.resources.displayMetrics).toInt()
        val pad = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 16f, ctx.resources.displayMetrics).toInt()
        for (mode in modes) {
            val item = Button(ctx, null, 0, R.style.RefineKey).apply {
                text = mode.name
                // Wie ein Listeneintrag: Name links und mittig in der Zeile (der Button-Stil setzt ihn sonst oben an).
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                setPaddingRelative(pad, 0, pad, 0)
                isSelected = mode.id == activeId
                contentDescription = ctx.getString(R.string.cd_kb_refine_level, mode.name)
                setOnClickListener {
                    hideList()
                    onPick(Pick.Custom(mode))
                }
            }
            list.addView(item, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height).apply {
                topMargin = gap
            })
        }
    }

    companion object {
        /** Kurzform je eingebautem Modus in der Leiste. */
        fun shortLabel(mode: RefineMode): Int = when (mode) {
            RefineMode.OFF -> R.string.kb_level_off
            RefineMode.POLISH, RefineMode.READABLE -> R.string.kb_level_smooth
            RefineMode.BEAUTIFY -> R.string.kb_level_beautify
            RefineMode.SUMMARIZE -> R.string.kb_level_summarize
            RefineMode.PROMPT -> R.string.kb_level_prompt
            RefineMode.INSTRUCT -> R.string.modes_level_instruct_short
        }
    }
}
