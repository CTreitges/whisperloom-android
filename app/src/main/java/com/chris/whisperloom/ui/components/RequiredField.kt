package com.chris.whisperloom.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged

/**
 * Pflichtfeld nach Leitlinie 03 §3.4 (WA-FIXES R6): rot erst, wenn es leer verlassen oder abgeschickt
 * wurde — nicht schon beim Oeffnen der Seite. [modifier] gehoert an ein Textfeld; ein Auswahlfeld ohne
 * Fokus meldet das Verlassen mit [leave] (Auswahl-Dialog geschlossen); Absenden ueber [submitRequired].
 */
class RequiredField internal constructor(private val left: MutableState<Boolean>) {
    private var hadFocus = false

    val modifier: Modifier = Modifier.onFocusChanged {
        if (it.isFocused) hadFocus = true else if (hadFocus) left.value = true
    }

    fun leave() {
        left.value = true
    }

    /** Rot nur leer und nach dem ersten Verlassen. */
    fun error(blank: Boolean): Boolean = blank && left.value
}

/**
 * Absenden (z. B. „Zugang pruefen“): jedes fehlende Pflichtfeld wird rot, auch wenn es nie angetippt
 * wurde. Je Paar das Feld und ob es fehlt (Pflicht und leer). true = nichts fehlt, Absenden darf laufen.
 */
fun submitRequired(vararg fields: Pair<RequiredField, Boolean>): Boolean {
    fields.forEach { (field, missing) -> if (missing) field.leave() }
    return fields.none { it.second }
}

@Composable
fun rememberRequiredField(): RequiredField {
    val left = rememberSaveable { mutableStateOf(false) }
    return remember(left) { RequiredField(left) }
}
