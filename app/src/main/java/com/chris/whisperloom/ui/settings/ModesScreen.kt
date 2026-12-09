package com.chris.whisperloom.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.chris.whisperloom.CustomMode
import com.chris.whisperloom.CustomModes
import com.chris.whisperloom.ModeSlot
import com.chris.whisperloom.R
import com.chris.whisperloom.RefineMode
import com.chris.whisperloom.ui.components.LoomDropdown
import com.chris.whisperloom.ui.components.LoomIcon
import com.chris.whisperloom.ui.components.SectionCard
import com.chris.whisperloom.ui.components.levelLabel
import com.chris.whisperloom.ui.history.ConfirmDialog
import com.chris.whisperloom.ui.nav.NavState
import com.chris.whisperloom.ui.state.LocalAppEnv

/** Test-Tags der Seite „Modi“. */
const val MODES_SLOTS_TAG = "modes-slots"
const val MODES_LIST_TAG = "modes-list"
const val MODES_ADD_TAG = "modes-add"

/**
 * Eigene Einstellungsseite „Modi“ (Vertrag „Plätze und eigene Modi“, Nachtrag V1): oben „Sichtbare Plätze“ (4 Auswahlen aus
 * eingebauten und eigenen Modi, „Standard wiederherstellen“), darunter die eigenen Modi (anlegen, bearbeiten,
 * löschen, sortieren; keine Obergrenze). Freigeschaltet wie „Prompt“; gesperrt bleibt alles sichtbar, mit Hinweis.
 */
@Composable
fun ModesScreen(nav: NavState) {
    val prefs = LocalAppEnv.current.prefs.prefs
    var modes by remember { mutableStateOf(prefs.customModes) }
    var slotKeys by remember { mutableStateOf(prefs.slotKeys) }
    // Offene Dialoge ueberstehen das Drehen (MainActivity ohne configChanges, WA-FIXES G2): gemerkt wird die ID,
    // nicht der Modus; `""` = neuer Modus. Ist der Modus inzwischen weg, bleibt der Dialog zu.
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }
    val editing = editingId?.let { id -> if (id.isEmpty()) CustomMode("", "", "") else modes.find { it.id == id } }
    val deleting = deletingId?.let { id -> modes.find { it.id == id } }

    fun save(next: List<CustomMode>) {
        prefs.customModes = next
        modes = next
        // Ein Platz mit einem gelöschten Modus fällt nach der Leseregel auf den Standard zurück.
        slotKeys = prefs.slotKeys
    }

    SettingsPageScaffold(R.string.modes_title, nav) {
        if (!prefs.promptLevelEnabled) {
            Text(
                stringResource(R.string.modes_locked_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        SectionCard(modifier = Modifier.testTag(MODES_SLOTS_TAG), title = stringResource(R.string.modes_slots_title), gap = 8.dp) {
            Text(
                stringResource(R.string.modes_slots_intro),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val options = CustomModes.SLOT_BUILTINS.map { it.key } + modes.map { CustomModes.CUSTOM_PREFIX + it.id }
            val labels = options.associateWith { key -> slotLabel(CustomModes.slots(listOf(key), modes).single()) }
            slotKeys.forEachIndexed { i, slotKey ->
                LoomDropdown(
                    label = stringResource(R.string.modes_slot_label, i + 1),
                    value = labels[slotKey].orEmpty(),
                    options = options,
                    optionLabel = { key -> labels[key].orEmpty() },
                    onSelect = { key ->
                        prefs.slotKeys = slotKeys.toMutableList().also { it[i] = key }
                        slotKeys = prefs.slotKeys
                    },
                )
            }
            OutlinedButton(onClick = {
                prefs.resetSlots()
                slotKeys = prefs.slotKeys
            }) { Text(stringResource(R.string.modes_slots_reset)) }
        }

        SectionCard(modifier = Modifier.testTag(MODES_LIST_TAG), title = stringResource(R.string.modes_list_title), gap = 4.dp) {
            if (modes.isEmpty()) {
                Text(
                    stringResource(R.string.modes_list_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            modes.forEachIndexed { i, mode ->
                ModeRow(
                    mode = mode,
                    canUp = i > 0,
                    canDown = i < modes.lastIndex,
                    onUp = { save(CustomModes.move(modes, i, -1)) },
                    onDown = { save(CustomModes.move(modes, i, 1)) },
                    onEdit = { editingId = mode.id },
                    onDelete = { deletingId = mode.id },
                )
            }
            Button(modifier = Modifier.testTag(MODES_ADD_TAG), onClick = { editingId = "" }) {
                Text(stringResource(R.string.modes_add))
            }
        }
    }

    editing?.let { mode ->
        ModeEditDialog(
            mode = mode,
            onSave = { edited ->
                val next = if (mode.id.isEmpty()) {
                    modes + edited.copy(id = CustomModes.newId(edited.name, modes.map { it.id }))
                } else {
                    modes.map { if (it.id == mode.id) edited.copy(id = mode.id, extra = mode.extra) else it }
                }
                save(next)
                editingId = null
            },
            onDismiss = { editingId = null },
        )
    }
    deleting?.let { mode ->
        ConfirmDialog(
            title = stringResource(R.string.modes_delete_title),
            body = stringResource(R.string.modes_delete_body, mode.name),
            confirm = stringResource(R.string.modes_delete),
            onConfirm = {
                save(modes.filter { it.id != mode.id })
                deletingId = null
            },
            onDismiss = { deletingId = null },
        )
    }
}

@Composable
private fun slotLabel(slot: ModeSlot): String = slot.custom?.name ?: levelLabel(slot.builtin ?: RefineMode.OFF)

@Composable
private fun ModeRow(
    mode: CustomMode,
    canUp: Boolean,
    canDown: Boolean,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().testTag("mode:${mode.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(mode.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                mode.instruction.lineSequence().firstOrNull().orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onUp, enabled = canUp) {
            LoomIcon(R.drawable.ic_arrow_back, stringResource(R.string.modes_move_up, mode.name), Modifier.size(20.dp).rotate(90f))
        }
        IconButton(onClick = onDown, enabled = canDown) {
            LoomIcon(R.drawable.ic_arrow_back, stringResource(R.string.modes_move_down, mode.name), Modifier.size(20.dp).rotate(-90f))
        }
        IconButton(onClick = onEdit) {
            LoomIcon(R.drawable.ic_edit, stringResource(R.string.modes_edit, mode.name), Modifier.size(20.dp))
        }
        IconButton(onClick = onDelete) {
            LoomIcon(R.drawable.ic_delete, stringResource(R.string.modes_delete_named, mode.name), Modifier.size(20.dp))
        }
    }
}

@Composable
private fun ModeEditDialog(mode: CustomMode, onSave: (CustomMode) -> Unit, onDismiss: () -> Unit) {
    // Getippte Eingaben ueberstehen das Drehen wie der offene Dialog selbst (WA-FIXES G2).
    var name by rememberSaveable { mutableStateOf(mode.name) }
    var instruction by rememberSaveable { mutableStateOf(mode.instruction) }
    var model by rememberSaveable { mutableStateOf(mode.model) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        title = { Text(stringResource(if (mode.id.isEmpty()) R.string.modes_add else R.string.modes_edit_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.modes_field_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("mode-name"),
                )
                OutlinedTextField(
                    value = instruction,
                    onValueChange = { instruction = it },
                    label = { Text(stringResource(R.string.modes_field_instruction)) },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth().testTag("mode-instruction"),
                )
                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it },
                    label = { Text(stringResource(R.string.modes_field_model)) },
                    supportingText = { Text(stringResource(R.string.modes_field_model_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("mode-model"),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(mode.copy(name = name.trim(), instruction = instruction.trim(), model = model.trim())) },
                enabled = name.isNotBlank() && instruction.isNotBlank(),
                modifier = Modifier.testTag("mode-save"),
            ) { Text(stringResource(R.string.modes_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}
