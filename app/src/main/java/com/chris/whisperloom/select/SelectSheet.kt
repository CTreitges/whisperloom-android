package com.chris.whisperloom.select

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.chris.whisperloom.R
import com.chris.whisperloom.ui.components.InfoCard
import com.chris.whisperloom.ui.components.LoomIcon
import com.chris.whisperloom.ui.components.LoomRow
import com.chris.whisperloom.ui.components.LoomSheet
import com.chris.whisperloom.ui.components.PrimaryButton
import com.chris.whisperloom.ui.components.levelLabel

/**
 * Sheet des Markieren-Menues: oben „Anweisung sprechen“, darunter die Modi (scrollt, keine Obergrenze).
 * Waehrend der Aufnahme „Fertig“, waehrend der Arbeit ein Fortschrittsbalken; schreibgeschuetzt das Ergebnis mit
 * „Kopieren“. Hinweise (nichts geaendert, gesperrt) stehen als Karte ueber der Auswahl.
 */
@Composable
internal fun SelectSheet(
    state: SelectState,
    choices: List<SelectionProcessor.Choice>,
    instructionLocked: Boolean,
    isLocked: (SelectionProcessor.Choice) -> Boolean,
    onSpeak: () -> Unit,
    onStop: () -> Unit,
    onPick: (SelectionProcessor.Choice) -> Unit,
    onCopy: (String) -> Unit,
    onClose: () -> Unit,
) {
    LoomSheet(title = stringResource(R.string.select_label), onDismiss = onClose, scroll = false) {
        when (state) {
            is SelectState.Choose -> {
                state.hint?.let { InfoCard(it) }
                PrimaryButton(
                    text = stringResource(R.string.select_speak),
                    onClick = onSpeak,
                    enabled = !instructionLocked,
                    leadingIcon = if (instructionLocked) R.drawable.ic_lock else R.drawable.ic_mic,
                )
                Text(
                    stringResource(if (instructionLocked) R.string.select_locked_row else R.string.select_speak_sub),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (choices.isNotEmpty()) {
                    Text(stringResource(R.string.select_modes), style = MaterialTheme.typography.titleSmall)
                    LazyColumn(Modifier.weight(1f, fill = false).testTag("select_modes")) {
                        items(choices, key = { it.key }) { choice ->
                            val locked = isLocked(choice)
                            LoomRow(
                                headline = choice.custom?.name ?: levelLabel(choice.builtin!!),
                                supporting = if (locked) stringResource(R.string.select_locked_row) else null,
                                leading = if (locked) {
                                    { LoomIcon(R.drawable.ic_lock, null, Modifier.size(24.dp), MaterialTheme.colorScheme.onSurfaceVariant) }
                                } else null,
                                onClick = { onPick(choice) },
                            )
                        }
                    }
                }
            }
            SelectState.Recording -> {
                Text(stringResource(R.string.select_listening), style = MaterialTheme.typography.bodyLarge)
                PrimaryButton(text = stringResource(R.string.select_done), onClick = onStop, leadingIcon = R.drawable.ic_mic)
                PrimaryButton(text = stringResource(R.string.select_cancel), onClick = onClose, tonal = true)
            }
            SelectState.Working -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.select_working), style = MaterialTheme.typography.bodyLarge)
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            is SelectState.Result -> {
                InfoCard(stringResource(R.string.select_readonly))
                Text(state.text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).testTag("select_result"))
                PrimaryButton(
                    text = stringResource(R.string.select_copy),
                    onClick = { onCopy(state.text) },
                    leadingIcon = R.drawable.ic_content_copy,
                )
                PrimaryButton(text = stringResource(R.string.select_close), onClick = onClose, tonal = true)
            }
        }
    }
}
