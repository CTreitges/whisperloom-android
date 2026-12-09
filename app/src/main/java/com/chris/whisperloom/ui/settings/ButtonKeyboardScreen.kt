package com.chris.whisperloom.ui.settings

import android.Manifest
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.chris.whisperloom.R
import com.chris.whisperloom.a11y.KassePause
import com.chris.whisperloom.a11y.TextInserterAccessibilityService
import com.chris.whisperloom.ime.DictationGesture
import com.chris.whisperloom.ui.components.DetailScaffold
import com.chris.whisperloom.ui.components.DisclosureKind
import com.chris.whisperloom.ui.components.GuideHeader
import com.chris.whisperloom.ui.components.KeyboardRows
import com.chris.whisperloom.ui.components.OutlinedSection
import com.chris.whisperloom.ui.components.ScrollColumn
import com.chris.whisperloom.ui.components.SectionCard
import com.chris.whisperloom.ui.components.StatusIcon
import com.chris.whisperloom.ui.components.SwitchRow
import com.chris.whisperloom.ui.components.SystemIntents
import com.chris.whisperloom.ui.components.Tone
import com.chris.whisperloom.ui.components.LoomIcon
import com.chris.whisperloom.ui.components.LoomRow
import com.chris.whisperloom.ui.components.openOrSnack
import com.chris.whisperloom.ui.components.rememberDisclosureGate
import com.chris.whisperloom.ui.components.rememberPermissionRequest
import com.chris.whisperloom.ui.components.rememberSnack
import com.chris.whisperloom.ui.home.HomeStatus
import com.chris.whisperloom.ui.nav.NavState
import com.chris.whisperloom.ui.setup.HowToRow
import com.chris.whisperloom.ui.state.LocalAppEnv
import com.chris.whisperloom.ui.theme.loom

/**
 * E3 — Knopf & Tastatur (UX-Spec §2.6): Kurzanleitung mit Illustration, dann die Einstellungen
 * (Schwebender Knopf, Diktat-Tastatur, Einfuegen), unten die Berechtigungen als Status (3.9.0).
 */
@Composable
fun ButtonKeyboardScreen(nav: NavState) {
    val ctx = LocalContext.current
    val env = LocalAppEnv.current
    val prefs = env.prefs
    val status = env.status
    val snack = rememberSnack()
    val mic = rememberPermissionRequest(Manifest.permission.RECORD_AUDIO)
    val notif = rememberPermissionRequest(POST_NOTIFICATIONS)
    // Prominent Disclosure vor Mikrofon-Request bzw. Bedienungshilfe-Einstellungen (Play-Pflicht).
    val micGate = rememberDisclosureGate(DisclosureKind.MICROPHONE, onAccept = mic.request)
    val a11yGate = rememberDisclosureGate(
        DisclosureKind.ACCESSIBILITY,
        onAccept = { openOrSnack(ctx, SystemIntents.accessibility(), snack) },
    )
    val positionReset = stringResource(R.string.button_pos_reset_done)

    DetailScaffold(title = stringResource(R.string.button_title), onBack = { nav.pop() }, snack = snack) { padding ->
        ScrollColumn(padding) {
            // Kurzanleitung oben: Illustration mit Modus-Kreuz, darunter die Handgriffe (R12: Feld, Halten, Kreuz, Ausblenden).
            OutlinedSection(gap = 4.dp) {
                Text(stringResource(R.string.button_card_howto), style = MaterialTheme.typography.titleMedium)
                GuideHeader(R.drawable.ill_tutorial_bubble_cross, R.string.tut_img_bubble_cross, Modifier.padding(vertical = 8.dp))
                Column {
                    HowToRow(1, stringResource(R.string.tut_howto_field))
                    HowToRow(2, stringResource(R.string.help_dictate_1))
                    HowToRow(3, stringResource(R.string.help_dictate_2))
                    HowToRow(4, stringResource(R.string.tut_howto_hold))
                    HowToRow(5, stringResource(R.string.tut_howto_cross))
                    HowToRow(6, stringResource(R.string.help_dictate_3))
                    HowToRow(7, stringResource(R.string.tut_howto_hide))
                    HowToRow(8, stringResource(R.string.help_dictate_4))
                }
            }

            SectionCard(title = stringResource(R.string.button_card_bubble), gap = 4.dp) {
                // Der Knopf ist eine Einstellung (WA-BTN-SETTING): an = die Bedienungshilfe zeigt ihn am Textfeld.
                // Fehlt dafuer ein Recht, nennt die Unterzeile es; die Zeilen dazu stehen unter Berechtigungen.
                val on = prefs.bubbleEnabled
                val blocked = HomeStatus.blocked(status.micGranted, status.canDrawOverlays, status.a11yRunning, prefs.prefs.kassePaused)
                SwitchRow(
                    headline = stringResource(R.string.btn_set_switch),
                    supporting = stringResource(bubbleSupporting(on, blocked)),
                    checked = on,
                    onCheckedChange = { prefs.bubbleEnabled = it },
                )
                SwitchRow(
                    headline = stringResource(R.string.button_hold_to_talk),
                    supporting = stringResource(R.string.button_hold_to_talk_sub),
                    checked = prefs.holdToTalk,
                    onCheckedChange = { prefs.holdToTalk = it },
                )
                // Erweiterte Feld-Erkennung (WA-ALTFIELD-FIX, K2): eigene Editoren; Ergebnis immer per Zwischenablage.
                SwitchRow(
                    headline = stringResource(R.string.altfield_unknown_switch),
                    supporting = stringResource(R.string.altfield_unknown_sub),
                    checked = prefs.bubbleUnknownFields,
                    onCheckedChange = { prefs.bubbleUnknownFields = it },
                )
                LoomRow(
                    headline = stringResource(R.string.button_reset_pos),
                    supporting = stringResource(R.string.button_reset_pos_sub),
                    leading = { LoomIcon(R.drawable.ic_restart_alt, null, Modifier.size(24.dp), MaterialTheme.colorScheme.onSurfaceVariant) },
                    onClick = {
                        prefs.resetBubblePosition()
                        snack.show(positionReset)
                    },
                )
                // Fuehrt zur Bedienungshilfe: einschalten mit Hinweis vorab (Play-Pflicht), ausschalten direkt.
                // Pausiert: Zustimmung liegt schon vor, direkt in die Einstellung (wie der Pause-Schalter).
                val outputPaused = KassePause.isPaused(prefs.prefs.kassePaused, status.a11yRunning)
                LoomRow(
                    headline = stringResource(R.string.button_text_output),
                    supporting = stringResource(
                        when {
                            status.a11yRunning -> R.string.button_text_output_a11y
                            outputPaused -> R.string.hst_text_output_paused
                            else -> R.string.button_text_output_clip
                        },
                    ),
                    leading = {
                        StatusIcon(
                            when {
                                status.a11yRunning -> Tone.SUCCESS
                                outputPaused -> Tone.NEUTRAL
                                else -> Tone.WARNING
                            },
                        )
                    },
                    trailing = { LoomIcon(R.drawable.ic_open_in_new, null, Modifier.size(24.dp), MaterialTheme.colorScheme.onSurfaceVariant) },
                    onClick = {
                        if (status.a11yRunning || outputPaused) openOrSnack(ctx, SystemIntents.accessibility(), snack) else a11yGate.request()
                    },
                )
            }

            // Pause fuer andere Apps (WA-KASSE-BUILD, KassePause): an = Bedienungshilfe per disableSelf() aus und Knopf
            // beendet; aus = zur Bedienungshilfen-Einstellung, denn einschalten kann nur der Nutzer selbst.
            SectionCard(title = stringResource(R.string.kasse_card_title), gap = 4.dp) {
                val paused = KassePause.isPaused(prefs.prefs.kassePaused, status.a11yRunning)
                val alreadyOff = stringResource(R.string.kasse_already_off)
                SwitchRow(
                    headline = stringResource(R.string.kasse_switch),
                    supporting = stringResource(if (paused) R.string.kasse_paused_hint else R.string.kasse_switch_sub),
                    checked = paused,
                    onCheckedChange = { on ->
                        if (!on) {
                            openOrSnack(ctx, SystemIntents.accessibility(), snack)
                        } else if (!TextInserterAccessibilityService.pause()) {
                            snack.show(alreadyOff)
                        }
                        env.refreshStatus()
                    },
                )
                Text(
                    stringResource(R.string.kasse_limits),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            SectionCard(title = stringResource(R.string.button_card_keyboard), gap = 8.dp) {
                Text(stringResource(R.string.button_keyboard_intro), style = MaterialTheme.typography.bodyMedium)
                KeyboardRows(tryFieldMinLines = 3, snack = snack)
                val tap = prefs.micLockMode == DictationGesture.LockMode.TAP
                SwitchRow(
                    headline = stringResource(R.string.pref_mic_lock_tap),
                    supporting = stringResource(if (tap) R.string.pref_mic_lock_tap_on else R.string.pref_mic_lock_tap_off),
                    checked = tap,
                    onCheckedChange = {
                        prefs.micLockMode = if (it) DictationGesture.LockMode.TAP else DictationGesture.LockMode.SWIPE
                    },
                )
            }

            // Einfuege-Verhalten von Tastatur und Knopf (bis 3.8.6 unter Text › Regeln ohne KI).
            SectionCard(title = stringResource(R.string.button_card_insert), gap = 4.dp) {
                SwitchRow(
                    headline = stringResource(R.string.pref_trailing_space),
                    checked = prefs.trailingSpace,
                    onCheckedChange = { prefs.trailingSpace = it },
                )
            }

            SectionCard(title = stringResource(R.string.button_card_permissions), gap = 4.dp) {
                PermissionRow(stringResource(R.string.perm_mic), status.micGranted, stringResource(R.string.perm_allow), onAction = micGate.request)
                PermissionRow(stringResource(R.string.perm_overlay), status.canDrawOverlays, stringResource(R.string.perm_open)) {
                    openOrSnack(ctx, SystemIntents.overlay(ctx), snack)
                }
                // Pausiert: nicht "fehlt", sondern der Weg zurueck ueber die Pause-Karte oben.
                val a11yPaused = KassePause.isPaused(prefs.prefs.kassePaused, status.a11yRunning)
                PermissionRow(
                    stringResource(R.string.perm_a11y), status.a11yRunning, stringResource(R.string.perm_open),
                    supporting = stringResource(if (a11yPaused) R.string.hst_perm_a11y_paused else R.string.perm_a11y_sub),
                ) { a11yGate.request() }
                if (status.notifNeeded) {
                    PermissionRow(stringResource(R.string.perm_notif), status.notifGranted, stringResource(R.string.perm_allow), onAction = notif.request)
                }
            }
        }
    }
}

/** Unterzeile des Schalters "Schwebender Knopf": aus, an, pausiert oder das erste fehlende Recht. */
internal fun bubbleSupporting(on: Boolean, blocked: HomeStatus.Blocked): Int = when {
    !on -> R.string.btn_set_switch_off
    blocked == HomeStatus.Blocked.MIC -> R.string.btn_set_needs_mic
    blocked == HomeStatus.Blocked.OVERLAY -> R.string.btn_set_needs_overlay
    blocked == HomeStatus.Blocked.A11Y -> R.string.btn_set_needs_a11y
    blocked == HomeStatus.Blocked.PAUSED -> R.string.hst_btn_paused
    else -> R.string.btn_set_switch_on
}

/** Berechtigungszeile: Status-Icon links; rechts Haekchen (erledigt) oder Aktions-Button. */
@Composable
private fun PermissionRow(headline: String, done: Boolean, actionLabel: String, supporting: String? = null, onAction: () -> Unit) {
    LoomRow(
        headline = headline,
        supporting = supporting,
        leading = { StatusIcon(if (done) Tone.SUCCESS else Tone.WARNING) },
        stateDescription = stringResource(if (done) R.string.setup_status_done else R.string.setup_status_missing),
        trailing = {
            if (done) {
                LoomIcon(R.drawable.ic_check_circle, null, Modifier.size(24.dp), MaterialTheme.loom.success)
            } else {
                FilledTonalButton(onClick = onAction) { Text(actionLabel) }
            }
        },
    )
}

private const val POST_NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS"
