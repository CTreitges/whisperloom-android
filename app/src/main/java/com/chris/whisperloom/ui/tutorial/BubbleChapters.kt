package com.chris.whisperloom.ui.tutorial

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.chris.whisperloom.R
import com.chris.whisperloom.ui.components.ExpandableCard
import com.chris.whisperloom.ui.components.GuideHeader
import com.chris.whisperloom.ui.nav.NavState
import com.chris.whisperloom.ui.nav.Screen
import com.chris.whisperloom.ui.settings.HelpLine
import com.chris.whisperloom.ui.settings.HelpNavRow

/**
 * Knopf-Kapitel (WA-TUTORIAL): was der schwebende Knopf seit dem Umbau kann. Eine Quelle fuer Tour und Hilfe —
 * im Einsteiger-Heft je Kapitel eine Seite hinter den Grundseiten ([bubbleTourPages]), in der Hilfe ein eigener
 * Abschnitt ([BubbleHelpSection]) mit Titel und Text je Kapitel.
 */
internal enum class BubbleChapter(
    @param:DrawableRes val image: Int,
    @param:StringRes val imageText: Int,
    @param:StringRes val title: Int,
    @param:StringRes val body: Int,
    @param:DrawableRes val icon: Int,
) {
    /** Knopf ist eine Einstellung, keine Benachrichtigung (WA-BTN-SETTING). */
    SETTING(R.drawable.ill_tutorial_bubble_switch, R.string.tut_bubble_setting_img, R.string.tut_bubble_setting_title, R.string.tut_bubble_setting_body, R.drawable.ic_settings),

    /** Rechts ueber dem Feld, nach unten ausweichen, gezogener Platz bleibt (WA-BTN-POS). */
    POSITION(R.drawable.ill_tutorial_bubble_place, R.string.tut_bubble_position_img, R.string.tut_bubble_position_title, R.string.tut_bubble_position_body, R.drawable.ic_restart_alt),

    /** Web-Felder von selbst, eigene Editoren hinter dem Schalter, nie Passwortfelder (WA-ALTFIELD-FIX). */
    FIELDS(R.drawable.ill_tutorial_bubble_fields, R.string.tut_bubble_fields_img, R.string.tut_bubble_fields_title, R.string.tut_bubble_fields_body, R.drawable.ic_language),

    /** Doppeltipp aus der Ruhe oeffnet den Verlauf; schliesst beim App-Wechsel (WA-BTN-HISTORY). */
    HISTORY(R.drawable.ill_tutorial_bubble_history, R.string.tut_bubble_history_img, R.string.tut_bubble_history_title, R.string.tut_bubble_history_body, R.drawable.ic_history),

    /** Pause fuer andere Apps: Schalter und Kachel, wieder ein ueber Kachel oder Kurzbefehl (WA-KASSE-BUILD). */
    PAUSE(R.drawable.ill_tutorial_bubble_pause, R.string.tut_bubble_pause_img, R.string.tut_bubble_pause_title, R.string.tut_bubble_pause_body, R.drawable.ic_pause),
}

/** Tour-Seiten der Knopf-Kapitel, in Kapitel-Reihenfolge. */
internal fun bubbleTourPages(): List<TutorialPage> =
    BubbleChapter.entries.map { TutorialPage(it.image, it.imageText, it.title, it.body) }

/** Index der ersten Knopf-Kapitel-Seite im Einsteiger-Heft (die Kapitel stehen am Ende). */
internal fun bubbleFirstPage(): Int = tutorialPageCount(TutorialKind.BASICS) - BubbleChapter.entries.size

/**
 * Hilfe-Abschnitt "Mehr zum schwebenden Knopf": Kurztext, je Kapitel Titel und Text, dann der Sprung in die Tour
 * (direkt auf die Knopf-Kapitel; das Gesehen-Flag bleibt, wie beim Tutorial-Knopf in Abschnitt 1) und zu den
 * Knopf-Einstellungen.
 */
@Composable
internal fun BubbleHelpSection(expanded: Boolean, onToggle: () -> Unit, nav: NavState) {
    ExpandableCard(stringResource(R.string.tut_bubble_help_title), expanded, onToggle, icon = R.drawable.ic_touch_app) {
        GuideHeader(R.drawable.ill_tutorial_bubble_cross, R.string.tut_img_bubble_cross, text = stringResource(R.string.tut_bubble_help_intro))
        BubbleChapter.entries.forEach { chapter ->
            Text(stringResource(chapter.title), style = MaterialTheme.typography.titleSmall)
            HelpLine(chapter.icon, stringResource(chapter.body))
        }
        HelpNavRow(R.drawable.ic_replay, stringResource(R.string.tut_bubble_help_tour)) {
            nav.push(Screen.Tutorial(startPage = bubbleFirstPage()))
        }
        HelpNavRow(R.drawable.ic_settings, stringResource(R.string.tut_bubble_help_open)) { nav.push(Screen.ButtonKeyboard) }
    }
}
