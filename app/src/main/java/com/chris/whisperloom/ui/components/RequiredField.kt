package com.chris.whisperloom.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import com.chris.whisperloom.R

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

/**
 * Ansage nach einem Absenden mit fehlenden Feldern (WA-FIXES Runde 3, Leitlinie 03): sichtbar unter dem
 * Knopf und als Live-Region, damit TalkBack den Fehler sofort meldet, nicht erst beim Wischen zum Feld.
 *
 * Der Live-Region-Knoten ist immer da und wechselt nur seinen Text (FOLGE-MODI-UI): TalkBack spricht
 * Text-Änderungen einer bestehenden Live-Region; ein erst beim Absenden eingefügter Knoten meldet Compose nur
 * als Änderung des Elternknotens. Ohne Ansage ist der Knoten leer und belegt keinen Platz.
 */
@Composable
fun MissingFieldsNote(visible: Boolean) {
    val message = if (visible) stringResource(R.string.fix_err_fields_missing) else null
    Box(
        Modifier.clearAndSetSemantics {
            testTag = MISSING_FIELDS_TAG
            liveRegion = LiveRegionMode.Polite
            if (message != null) text = AnnotatedString(message)
        },
    ) {
        if (message != null) {
            StatusChip(
                message,
                R.drawable.ic_error,
                MaterialTheme.colorScheme.errorContainer,
                MaterialTheme.colorScheme.onErrorContainer,
            )
        }
    }
}

const val MISSING_FIELDS_TAG = "missing-fields"
