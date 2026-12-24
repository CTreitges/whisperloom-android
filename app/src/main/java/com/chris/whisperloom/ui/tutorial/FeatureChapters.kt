package com.chris.whisperloom.ui.tutorial

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Modifier
import com.chris.whisperloom.R
import com.chris.whisperloom.ui.components.ExpandableCard
import com.chris.whisperloom.ui.components.GuideHeader
import com.chris.whisperloom.ui.nav.NavState
import com.chris.whisperloom.ui.nav.Screen
import com.chris.whisperloom.ui.settings.HelpLine
import com.chris.whisperloom.ui.settings.HelpNavRow

/**
 * Kapitel der neuen Funktionen (WA-TUTORIAL, PR 1): eine Quelle fuer das Heft [TutorialKind.FEATURES] (je Kapitel
 * eine Seite, hinter den Knopf-Kapiteln [BubbleChapter]) und den Hilfe-Abschnitt [FeatureHelpSection]. Bewusst nicht im Einsteiger-Heft: die automatische
 * Tour bleibt kurz (ui-ux-guidelines 03 §3.8, Pruefer-Befund PR 2).
 */
internal enum class FeatureChapter(
    @param:DrawableRes val image: Int,
    @param:StringRes val imageText: Int,
    @param:StringRes val title: Int,
    @param:StringRes val body: Int,
    @param:DrawableRes val icon: Int,
) {
    /** Vier sichtbare Plaetze, "Nach Anweisung", eigene Modi (WA-MODES-CORE, WA-KB-SLOTS). */
    MODES(R.drawable.ill_tutorial_feature_modes, R.string.tut_img_feature_modes, R.string.tut_feature_modes_title, R.string.tut_feature_modes_body, R.drawable.ic_edit_note),

    /** Eingabe-Taste mit der Aktion des Feldes, Verlauf-Taste (WA-KB-SEND). */
    KEYBOARD(R.drawable.ill_tutorial_feature_keyboard, R.string.tut_img_feature_keyboard, R.string.tut_feature_keyboard_title, R.string.tut_feature_keyboard_body, R.drawable.ic_send),

    /** Drei-Punkte-Menue beim Markieren: Anweisung sprechen oder Modus waehlen (WA-SELECT). */
    SELECT(R.drawable.ill_tutorial_feature_select, R.string.tut_img_feature_select, R.string.tut_feature_select_title, R.string.tut_feature_select_body, R.drawable.ic_more_vert),

    /** Geteilte Sprachnachricht mit anderem Modus neu verarbeiten, Ursprungstext bleibt (WA-WHATSAPP). */
    SHARE(R.drawable.ill_tutorial_feature_share, R.string.tut_img_feature_share, R.string.tut_feature_share_title, R.string.tut_feature_share_body, R.drawable.ic_voicemail),
}

/**
 * Seiten des Heftes [TutorialKind.FEATURES]: zuerst die Knopf-Kapitel, dann die uebrigen (Christof 15.12., Kompass
 * 01a25bea-ff99: Bestandsnutzer sollen den neuen Knopf sehen, das Einsteiger-Heft bleibt bei vier Seiten).
 */
internal fun featureTourPages(): List<TutorialPage> =
    bubbleTourPages() + FeatureChapter.entries.map { TutorialPage(it.image, it.imageText, it.title, it.body) }

/**
 * Hilfe-Abschnitt "Modi, Tastatur und Markieren": Kurztext, je Kapitel Titel und Text, dann die Tour (ab der Seite
 * "Modi und Plaetze", hinter den Knopf-Kapiteln) und die
 * Modi-Seite. Die Tour oeffnet nur — das Angebot nach dem Update ist damit ebenfalls erledigt.
 */
@Composable
internal fun FeatureHelpSection(expanded: Boolean, onToggle: () -> Unit, nav: NavState) {
    ExpandableCard(stringResource(R.string.tut_feature_help_title), expanded, onToggle, icon = R.drawable.ic_edit_note) {
        GuideHeader(R.drawable.ill_tutorial_feature_modes, R.string.tut_img_feature_modes, text = stringResource(R.string.tut_feature_help_intro))
        FeatureChapter.entries.forEach { chapter ->
            Text(stringResource(chapter.title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
            HelpLine(chapter.icon, stringResource(chapter.body))
        }
        HelpNavRow(R.drawable.ic_replay, stringResource(R.string.tut_feature_help_tour)) {
            nav.push(Screen.Tutorial(startPage = BubbleChapter.entries.size, kind = TutorialKind.FEATURES))
        }
        HelpNavRow(R.drawable.ic_settings, stringResource(R.string.tut_feature_help_open)) { nav.push(Screen.Modes) }
    }
}
