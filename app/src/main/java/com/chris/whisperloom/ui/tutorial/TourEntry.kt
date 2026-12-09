package com.chris.whisperloom.ui.tutorial

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.chris.whisperloom.R
import com.chris.whisperloom.ui.components.OutlinedSection
import com.chris.whisperloom.ui.settings.HelpNavRow

/**
 * Tour-Einstieg ganz oben in der Hilfe (WA-TUTORIAL: "Hilfe/Tour-Knopf gut auffindbar"): beide Touren ohne
 * Aufklappen. Oeffnen setzt kein Flag zurueck — wie "Tutorial erneut ansehen" in Abschnitt 1.
 */
@Composable
internal fun TourEntry(onBasics: () -> Unit, onFeatures: () -> Unit) {
    OutlinedSection {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(R.string.tut_entry_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            HelpNavRow(R.drawable.ic_replay, stringResource(R.string.tut_entry_basics), onBasics)
            HelpNavRow(R.drawable.ic_star, stringResource(R.string.tut_entry_features), onFeatures)
        }
    }
}
