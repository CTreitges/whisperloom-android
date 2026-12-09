package com.chris.whisperloom.ime

import android.view.inputmethod.EditorInfo
import com.chris.whisperloom.R

/**
 * Was die Eingabe-Taste im aktuellen Feld tut und zeigt — wie bei Gboard entscheidet das Feld:
 *
 * - **Aktion des Feldes** (Senden, Los, Suchen, Fertig, Weiter, Zurueck): `performEditorAction`, die
 *   Taste traegt das passende Symbol. So schickt ein Messenger-Feld mit `imeOptions=actionSend` den
 *   Text ab, ohne dass die App eine Enter-Taste deuten muss.
 * - **Zeilenumbruch**: Feld ohne Aktion oder mit `IME_FLAG_NO_ENTER_ACTION`. Mehrzeilige Felder fallen
 *   hierunter, weil `TextView` ihnen das Flag selbst setzt; nur eine App, die es bewusst weglaesst,
 *   bekommt auch im mehrzeiligen Feld ihre Aktion (so verlangt sie es von jeder Tastatur).
 * - `IME_ACTION_UNSPECIFIED` bleibt wie bisher eine Editor-Aktion: das Feld waehlt selbst, was passiert.
 *
 * Reine Logik ohne Views (JVM-testbar); die Konstanten sind Compile-Zeit-Ints.
 */
object EnterKey {

    enum class Icon { RETURN, SEND, GO, SEARCH, DONE, NEXT, PREVIOUS }

    /** [editorAction] `null` = Zeilenumbruch einfuegen; [label] = eigene Beschriftung des Feldes. */
    data class Plan(val icon: Icon, val editorAction: Int?, val label: CharSequence? = null)

    private val NEWLINE = Plan(Icon.RETURN, null)

    fun plan(info: EditorInfo?): Plan =
        if (info == null) NEWLINE else plan(info.imeOptions, info.actionId, info.actionLabel)

    fun plan(imeOptions: Int, actionId: Int = 0, actionLabel: CharSequence? = null): Plan {
        if (imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) return NEWLINE
        val action = imeOptions and EditorInfo.IME_MASK_ACTION
        val icon = iconFor(action)
        // Eigene Aktion der App (TextView.setImeActionLabel): deren Id und Text gelten.
        if (!actionLabel.isNullOrBlank() && actionId != 0) return Plan(icon, actionId, actionLabel)
        return when (action) {
            EditorInfo.IME_ACTION_NONE -> NEWLINE
            else -> Plan(icon, action)
        }
    }

    /** Symbol der Taste (eigene Vektor-XML). */
    fun drawableRes(icon: Icon): Int = when (icon) {
        Icon.RETURN -> R.drawable.ic_keyboard_return
        Icon.SEND -> R.drawable.ic_send
        Icon.GO, Icon.NEXT -> R.drawable.ic_arrow_forward
        Icon.SEARCH -> R.drawable.ic_search
        Icon.DONE -> R.drawable.ic_check
        Icon.PREVIOUS -> R.drawable.ic_arrow_back
    }

    /** Beschreibung fuer Bedienungshilfen; eine eigene Beschriftung des Feldes geht vor. */
    fun descriptionRes(icon: Icon): Int = when (icon) {
        Icon.RETURN -> R.string.cd_kb_enter
        Icon.SEND -> R.string.kb_send_cd_send
        Icon.GO -> R.string.kb_send_cd_go
        Icon.SEARCH -> R.string.kb_send_cd_search
        Icon.DONE -> R.string.kb_send_cd_done
        Icon.NEXT -> R.string.kb_send_cd_next
        Icon.PREVIOUS -> R.string.kb_send_cd_previous
    }

    private fun iconFor(action: Int): Icon = when (action) {
        EditorInfo.IME_ACTION_SEND -> Icon.SEND
        EditorInfo.IME_ACTION_GO -> Icon.GO
        EditorInfo.IME_ACTION_SEARCH -> Icon.SEARCH
        EditorInfo.IME_ACTION_DONE -> Icon.DONE
        EditorInfo.IME_ACTION_NEXT -> Icon.NEXT
        EditorInfo.IME_ACTION_PREVIOUS -> Icon.PREVIOUS
        else -> Icon.RETURN
    }
}
