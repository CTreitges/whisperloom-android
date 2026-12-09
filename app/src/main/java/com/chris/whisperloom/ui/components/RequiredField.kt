package com.chris.whisperloom.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged

/**
 * Pflichtfeld nach Leitlinie 03 §3.4 (WA-FIXES R6): rot erst, wenn es leer verlassen wurde — nicht schon
 * beim Oeffnen der Seite. [modifier] gehoert an ein Textfeld; ein Auswahlfeld ohne Fokus meldet das
 * Verlassen mit [leave] (Auswahl-Dialog geschlossen).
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

@Composable
fun rememberRequiredField(): RequiredField {
    val left = rememberSaveable { mutableStateOf(false) }
    return remember(left) { RequiredField(left) }
}
