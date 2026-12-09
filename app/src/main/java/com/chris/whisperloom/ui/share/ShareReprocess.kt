package com.chris.whisperloom.ui.share

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.chris.whisperloom.R
import com.chris.whisperloom.RefineMode
import com.chris.whisperloom.RefineWay
import com.chris.whisperloom.ui.components.LoomIcon
import com.chris.whisperloom.ui.components.LoomRow
import com.chris.whisperloom.ui.components.LoomSheet
import com.chris.whisperloom.ui.components.SectionHeader
import com.chris.whisperloom.ui.components.levelLabel
import com.chris.whisperloom.ui.settings.levelSubtitle

/**
 * Fenster "Neu verarbeiten" (WA-WHATSAPP): oben die sichtbaren Plaetze, darunter die eigenen Modi ohne
 * Platz. Gesperrte Eintraege bleiben sichtbar, mit Hinweis statt Aufruf. Bedienmuster fuer den Verlauf
 * im schwebenden Knopf (WA-BTN-HISTORY): Liste -> Tipp schliesst das Fenster und rechnet, der Text oben
 * zeigt eine Ladezeile, danach die neue Fassung; der Chip "Ursprungstext" zeigt jederzeit die Erkennung.
 */
@Composable
fun ReprocessSheet(options: List<ShareModeOption>, onDismiss: () -> Unit, onPick: (ShareModeOption) -> Unit) {
    LoomSheet(title = stringResource(R.string.wa_share_reprocess_title), onDismiss = onDismiss) {
        Text(
            stringResource(R.string.wa_share_reprocess_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val (slotted, custom) = options.partition { it.slot }
        if (slotted.isNotEmpty()) SectionHeader(stringResource(R.string.wa_share_reprocess_slots), inset = 0.dp)
        slotted.forEach { ModeOption(it, onPick) }
        if (custom.isNotEmpty()) SectionHeader(stringResource(R.string.wa_share_reprocess_custom), inset = 0.dp)
        custom.forEach { ModeOption(it, onPick) }
    }
}

@Composable
private fun ModeOption(option: ShareModeOption, onPick: (ShareModeOption) -> Unit) {
    val custom = option.custom
    val headline = custom?.name ?: levelLabel(option.builtin ?: RefineMode.OFF)
    val supporting = when {
        option.locked -> stringResource(R.string.wa_share_reprocess_locked)
        custom != null -> custom.instruction.lineSequence().firstOrNull().orEmpty()
        else -> stringResource(levelSubtitle(option.builtin ?: RefineMode.OFF, RefineWay.SHARE))
    }
    LoomRow(
        headline = headline,
        supporting = supporting,
        supportingMaxLines = 2,
        onClick = { onPick(option) },
        enabled = !option.locked,
    )
}

/**
 * Chips ueber dem Text: "Ursprungstext" und die KI-Fassung ([label]); waehrend des Neu-Verarbeitens mit
 * Ladeanzeige. Ohne KI-Fassung nichts — dann ist der Text ohnehin der Ursprungstext.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OriginChips(showOriginal: Boolean, label: String, busy: Boolean, onChange: (Boolean) -> Unit) {
    val busyLabel = stringResource(R.string.wa_share_reprocess_busy)
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip(stringResource(R.string.wa_share_original), selected = showOriginal, busy = false, busyLabel = busyLabel) { onChange(true) }
        Chip(label, selected = !showOriginal, busy = busy, busyLabel = busyLabel) { onChange(false) }
    }
}

@Composable
private fun Chip(label: String, selected: Boolean, busy: Boolean, busyLabel: String, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = when {
            busy -> { { CircularProgressIndicator(Modifier.size(FilterChipDefaults.IconSize), strokeWidth = 2.dp) } }
            selected -> { { LoomIcon(R.drawable.ic_check, null, Modifier.size(FilterChipDefaults.IconSize)) } }
            else -> null
        },
        modifier = if (busy) Modifier.semantics { stateDescription = busyLabel } else Modifier,
    )
}
