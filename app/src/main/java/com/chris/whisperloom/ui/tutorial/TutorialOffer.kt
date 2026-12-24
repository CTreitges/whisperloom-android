package com.chris.whisperloom.ui.tutorial

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.chris.whisperloom.Prefs
import com.chris.whisperloom.R
import com.chris.whisperloom.ui.components.LoomIcon

/**
 * "Neu: Tour ansehen?" (WA-TUTORIAL, Christof Runde 3: "Erststart + einmal nach Update"). Ein Bestandsnutzer hat das
 * Einsteiger-Heft gesehen ([Prefs.tutorialSeen]), aber eine aeltere Tour-Ausgabe ([Prefs.tutorialEdition]) — er
 * bekommt auf Home genau einmal das Angebot fuer die Tour [TutorialKind.FEATURES]. Neue Nutzer sehen das
 * Einsteiger-Heft automatisch und nie das Angebot ([TutorialKind.markSeen] setzt die Ausgabe mit).
 */
object TutorialOffer {
    /**
     * Aktuelle Tour-Ausgabe; erhoehen, wenn neue Kapitel ein neues Angebot rechtfertigen. 0 = vor WA-TUTORIAL,
     * 1 = 4.0.0 (ohne Knopf-Kapitel im Heft), 2 = mit Knopf-Kapiteln.
     */
    const val EDITION = 2

    fun shouldOffer(prefs: Prefs): Boolean = prefs.tutorialSeen && prefs.tutorialEdition < EDITION

    /** Angebot erledigt: angezeigt, angenommen oder abgelehnt. Nur hochzaehlen, nie zuruecksetzen. */
    fun markHandled(prefs: Prefs) {
        if (prefs.tutorialEdition < EDITION) prefs.tutorialEdition = EDITION
    }
}

/**
 * Karte auf Home. Sie gilt als erledigt, sobald sie einmal erscheint (genau einmal, auch wenn der Nutzer sie
 * uebergeht); sichtbar bleibt sie, bis er antwortet oder Home verlaesst. [onTop]: Beim Kaltstart ueber einen
 * Deep-Link (Zahnrad oder Verlauf der Tastatur) baut sich Home nur fuer einen Moment auf; das zaehlt nicht.
 */
@Composable
fun TutorialOfferCard(prefs: Prefs, onTop: () -> Boolean, onOpen: () -> Unit) {
    var visible by rememberSaveable { mutableStateOf(TutorialOffer.shouldOffer(prefs)) }
    if (!visible) return
    LaunchedEffect(Unit) { if (onTop()) TutorialOffer.markHandled(prefs) }
    Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 20.dp, end = 12.dp, top = 16.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LoomIcon(R.drawable.ic_star, null, Modifier.size(24.dp), MaterialTheme.colorScheme.onPrimaryContainer)
                Text(
                    stringResource(R.string.tut_offer_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.semantics { heading() },
                )
            }
            Text(
                stringResource(R.string.tut_offer_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextButton(onClick = { visible = false }) { Text(stringResource(R.string.tut_offer_later)) }
                FilledTonalButton(onClick = {
                    visible = false
                    onOpen()
                }) { Text(stringResource(R.string.tut_offer_open)) }
            }
        }
    }
}
