package com.chris.whisperloom.ui.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.chris.whisperloom.BuildConfig
import com.chris.whisperloom.Engine
import com.chris.whisperloom.OfflineRefineRule
import com.chris.whisperloom.R
import com.chris.whisperloom.RefineMode
import com.chris.whisperloom.RefineWay
import com.chris.whisperloom.SetupState
import com.chris.whisperloom.api.RefineBlock
import com.chris.whisperloom.overlay.BubbleAnimators
import com.chris.whisperloom.ui.components.HeroLabelStyle
import com.chris.whisperloom.ui.components.HeroShape
import com.chris.whisperloom.ui.components.OutlinedSection
import com.chris.whisperloom.ui.components.PrimaryButton
import com.chris.whisperloom.ui.components.ScrollColumn
import com.chris.whisperloom.ui.components.SectionCard
import com.chris.whisperloom.ui.components.SmallTopBar
import com.chris.whisperloom.ui.components.StatusIcon
import com.chris.whisperloom.ui.components.VersionWithPatchnotes
import com.chris.whisperloom.ui.components.Tone
import com.chris.whisperloom.ui.components.LoomIcon
import com.chris.whisperloom.ui.components.LoomRow
import com.chris.whisperloom.ui.components.levelLabel
import com.chris.whisperloom.ui.components.modelLabel
import com.chris.whisperloom.ui.components.offlineModelLabel
import com.chris.whisperloom.ui.components.providerShortName
import com.chris.whisperloom.ui.components.rememberSnack
import com.chris.whisperloom.ui.components.SystemIntents
import com.chris.whisperloom.ui.components.openOrSnack
import com.chris.whisperloom.ui.models.localModelMissing
import com.chris.whisperloom.ui.models.offlineRule
import com.chris.whisperloom.ui.nav.NavState
import com.chris.whisperloom.ui.nav.Screen
import com.chris.whisperloom.ui.nav.SetupRouter
import com.chris.whisperloom.ui.settings.anyAiStage
import com.chris.whisperloom.ui.settings.recognitionValue
import com.chris.whisperloom.ui.state.LocalAppEnv
import com.chris.whisperloom.ui.theme.loom
import com.chris.whisperloom.ui.tutorial.TutorialKind
import com.chris.whisperloom.ui.tutorial.TutorialOfferCard

/** H — Home (UX-Spec §2.1): Hero-Karte, ReadinessBanner, Status-Karte, Teilen-Hinweis, Fusszeile. */
@Composable
fun HomeScreen(nav: NavState) {
    val env = LocalAppEnv.current
    val prefs = env.prefs
    val status = env.status
    val snack = rememberSnack()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            SmallTopBar(title = stringResource(R.string.app_name)) {
                IconButton(onClick = { nav.push(Screen.History) }) {
                    LoomIcon(R.drawable.ic_history, stringResource(R.string.home_cd_history))
                }
                IconButton(onClick = { nav.push(Screen.Help(1)) }) {
                    LoomIcon(R.drawable.ic_help, stringResource(R.string.home_cd_help))
                }
                IconButton(onClick = { nav.push(Screen.SettingsHub) }) {
                    LoomIcon(R.drawable.ic_settings, stringResource(R.string.home_cd_settings))
                }
            }
        },
        snackbarHost = { SnackbarHost(snack.host) },
    ) { padding ->
        ScrollColumn(padding) {
            // Bestandsnutzer nach dem Update: einmal "Neu: Tour ansehen?" (WA-TUTORIAL).
            TutorialOfferCard(prefs.prefs, onTop = { nav.current == Screen.Home }) { nav.push(Screen.Tutorial(kind = TutorialKind.FEATURES)) }
            val ctx = LocalContext.current
            // Pause fuer andere Apps: einschalten kann nur der Nutzer in der Bedienungshilfen-Einstellung.
            val resume = { openOrSnack(ctx, SystemIntents.accessibility(), snack) }
            val kassePaused = prefs.prefs.kassePaused
            HeroCard(
                on = prefs.bubbleEnabled,
                blocked = HomeStatus.blocked(status.micGranted, status.canDrawOverlays, status.a11yRunning, kassePaused),
                onOpen = { nav.push(Screen.ButtonKeyboard) },
                onFix = { nav.push(Screen.Setup(it)) },
                onResume = resume,
            )

            val modelInstalled = prefs.offlineModel in status.installedModels
            val banner = HomeStatus.banner(
                status.a11yRunning, prefs.engine, modelInstalled,
                textModelMissing = localModelMissing(prefs, status),
                kassePaused = kassePaused,
            )
            if (banner != HomeStatus.Banner.NONE) {
                // "Online, ohne Netz lokal" mit eigenem Zugang: mit Netz geht der Text online, ohne KI nur ohne Netz.
                val onlineFirst = offlineRule(prefs, status) == OfflineRefineRule.ONLINE_LOCAL && SetupState.llmReady(prefs.llmAccess())
                ReadinessBanner(banner, onlineFirst) {
                    when (banner) {
                        HomeStatus.Banner.A11Y -> nav.push(Screen.Setup(SetupRouter.STEP_A11Y))
                        HomeStatus.Banner.PAUSED -> resume()
                        // Die Whisper-Modelle stehen in der Spracherkennung, die Textmodelle samt Regel auf
                        // der Offline-Textverbesserung (bis 3.9.1 beides unter "Offline-Modelle").
                        HomeStatus.Banner.MODEL -> nav.push(Screen.Recognition)
                        HomeStatus.Banner.TEXT_MODEL -> nav.push(Screen.OfflineText)
                        HomeStatus.Banner.NONE -> Unit
                    }
                }
            }

            StatusCard(nav, modelInstalled, kassePaused)

            OutlinedSection(contentPadding = PaddingValues(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    LoomIcon(R.drawable.ic_voicemail, null, Modifier.size(24.dp), MaterialTheme.colorScheme.tertiary)
                    Text(
                        stringResource(R.string.home_share_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { nav.push(Screen.Tutorial(Screen.Tutorial.PAGE_SHARE)) }) { Text(stringResource(R.string.common_more)) }
                }
            }

            Footer(nav)
        }
    }
}

/**
 * Fusszeile: Version mit (?) zu den Patchnotes und "Einrichtung erneut oeffnen". Bei 360 dp passt
 * beides nicht in eine Zeile — FlowRow bricht dann um, jede Zeile zentriert.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Footer(nav: NavState) {
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        VersionWithPatchnotes(
            stringResource(R.string.home_version, BuildConfig.VERSION_NAME),
            MaterialTheme.typography.bodySmall,
            MaterialTheme.colorScheme.outline,
            onClick = { nav.push(Screen.Patchnotes) },
            modifier = Modifier.align(Alignment.CenterVertically),
        )
        TextButton(onClick = { nav.push(Screen.Setup(SetupRouter.STEP_ENGINE)) }, modifier = Modifier.align(Alignment.CenterVertically)) {
            Text(stringResource(R.string.home_rerun_setup), style = MaterialTheme.typography.bodySmall)
        }
    }
}

/**
 * Hero-Karte: Icon-Kreis (Puls, wenn der Knopf an ist), Titel/Untertitel, 64-dp-Button, Warn-Chip.
 * Der Knopf ist eine Einstellung (WA-BTN-SETTING): die Karte zeigt nur den Stand und fuehrt zur Seite
 * Knopf & Tastatur, sie schaltet ihn nicht selbst. Der Chip nennt, was einem eingeschalteten Knopf fehlt.
 */
@Composable
private fun HeroCard(on: Boolean, blocked: HomeStatus.Blocked, onOpen: () -> Unit, onFix: (Int) -> Unit, onResume: () -> Unit) {
    val loom = MaterialTheme.loom
    val running = on
    SectionCard(shape = HeroShape) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            HeroIcon(running)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.home_hero_title), style = MaterialTheme.typography.titleLarge)
                Text(
                    stringResource(if (running) R.string.btn_set_switch_on else R.string.btn_set_hero_sub_off),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        val label = stringResource(R.string.btn_set_hero_btn)
        val state = stringResource(if (running) R.string.btn_set_state_on else R.string.home_state_stopped)
        PrimaryButton(
            text = label,
            onClick = onOpen,
            leadingIcon = R.drawable.ic_settings,
            height = 64.dp,
            tonal = running,
            textStyle = HeroLabelStyle,
            modifier = Modifier.semantics {
                contentDescription = label
                stateDescription = state
            },
        )
        if (running && blocked != HomeStatus.Blocked.NONE) {
            // A11Y fuehrt in den Assistenten-Schritt: dort steht der Hinweis vorab (Prominent Disclosure).
            // PAUSED: Zustimmung liegt schon vor, der Chip fuehrt direkt zur Bedienungshilfen-Einstellung.
            val (step, text) = when (blocked) {
                HomeStatus.Blocked.MIC -> SetupRouter.STEP_MIC to R.string.home_blocked_mic
                HomeStatus.Blocked.OVERLAY -> SetupRouter.STEP_OVERLAY to R.string.home_blocked_overlay
                HomeStatus.Blocked.PAUSED -> null to R.string.hst_blocked_paused
                else -> SetupRouter.STEP_A11Y to R.string.home_blocked_a11y
            }
            AssistChip(
                onClick = { if (step == null) onResume() else onFix(step) },
                label = { Text(stringResource(text)) },
                leadingIcon = { LoomIcon(R.drawable.ic_warning, null, Modifier.size(18.dp)) },
                colors = AssistChipDefaults.assistChipColors(
                    containerColor = loom.warningContainer,
                    labelColor = loom.onWarningContainer,
                    leadingIconContentColor = loom.onWarningContainer,
                ),
                border = null,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

@Composable
private fun HeroIcon(running: Boolean) {
    val ctx = LocalContext.current
    val loom = MaterialTheme.loom
    val cs = MaterialTheme.colorScheme
    val reduceMotion = remember { BubbleAnimators.reduceMotion(ctx) }
    val fill by animateColorAsState(if (running) loom.recordingContainer else cs.primaryContainer, tween(250), label = "fill")
    val tint by animateColorAsState(if (running) loom.recordingText else cs.onPrimaryContainer, tween(250), label = "tint")
    Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
        if (running && !reduceMotion) PulseRing()
        Box(
            Modifier
                .size(56.dp)
                .background(fill, CircleShape)
                .then(if (running) Modifier.border(2.dp, loom.recording, CircleShape) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            LoomIcon(R.drawable.ic_mic, null, Modifier.size(28.dp), tint)
        }
    }
}

/** Aufnahme-Puls (Spec §5.4): Ring 1,0 -> 1,35, Alpha 0,45 -> 0, 1200 ms, LinearOutSlowIn, Restart. */
@Composable
private fun PulseRing() {
    val transition = rememberInfiniteTransition(label = "pulse")
    val fraction by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1200, easing = LinearOutSlowInEasing), RepeatMode.Restart),
        label = "fraction",
    )
    val color = MaterialTheme.loom.recording
    Box(
        Modifier
            .size(56.dp)
            .graphicsLayer {
                val s = 1f + 0.35f * fraction
                scaleX = s
                scaleY = s
                alpha = 0.45f * (1f - fraction)
            }
            .border(2.dp, color, CircleShape),
    )
}

@Composable
private fun ReadinessBanner(banner: HomeStatus.Banner, onlineFirst: Boolean, onFix: () -> Unit) {
    val loom = MaterialTheme.loom
    Column(
        Modifier
            .fillMaxWidth()
            .background(loom.warningContainer, com.chris.whisperloom.ui.components.CardShape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LoomIcon(R.drawable.ic_warning, null, Modifier.size(24.dp), loom.onWarningContainer)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val paused = banner == HomeStatus.Banner.PAUSED
                Text(
                    stringResource(if (paused) R.string.hst_banner_paused_title else R.string.home_banner_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = loom.onWarningContainer,
                )
                Text(
                    stringResource(
                        when (banner) {
                            HomeStatus.Banner.MODEL -> R.string.home_banner_model
                            HomeStatus.Banner.TEXT_MODEL ->
                                if (onlineFirst) R.string.home_banner_text_model_online else R.string.home_banner_text_model
                            HomeStatus.Banner.PAUSED -> R.string.hst_banner_paused
                            else -> R.string.home_banner_a11y
                        },
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = loom.onWarningContainer,
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            // Mindesthoehe statt fester Hoehe: bei 200 % Schrift sonst abgeschnitten (WA-FIXES R1, gleiche Klasse).
            FilledTonalButton(onClick = onFix, modifier = Modifier.heightIn(min = 40.dp)) {
                Text(stringResource(if (banner == HomeStatus.Banner.PAUSED) R.string.hst_resume else R.string.home_banner_fix))
            }
        }
    }
}

/**
 * Status-Karte: vier klickbare Zeilen mit Status-Icon, Wert als stateDescription — dieselben Seiten wie
 * im Hub (Spracherkennung, Textverbesserung, Knopf & Tastatur). Die Zeile "Offline-Modelle" (bis 3.9.1)
 * ist in der Spracherkennung aufgegangen: ihr Wert nennt das Modell bzw. "kein Modell geladen".
 */
@Composable
private fun StatusCard(nav: NavState, modelInstalled: Boolean, kassePaused: Boolean) {
    val env = LocalAppEnv.current
    val prefs = env.prefs
    val status = env.status

    val recognitionText = recognitionValue(prefs, status)
    // Das naechste Diktat: ein laufender eigener Modus gilt vor der gespeicherten Stufe, auch wenn dort "Aus" steht.
    val refinement = prefs.refinementFor(RefineWay.DICTATION)
    // Das Modell, mit dem es rechnet: das des eigenen Modus, sonst das der Stufe (gleich welche Bereinigung).
    val llm = prefs.llmAccess(refinement.mode, refinement.custom?.model.orEmpty())
    val level = refinement.custom?.name ?: levelLabel(prefs.refineMode)
    // Offline erkannt: die Regel entscheidet (lokal, online mit Ausweg, uebersprungen) — "wie Erkennung" zaehlt nie.
    // Auch wenn nur die Stufe fuer geteilte Sprachnachrichten an ist: fehlt das Modell, warnt die Zeile wie das Banner.
    val offlineRefine = if (prefs.engine == Engine.OFFLINE && anyAiStage(prefs)) {
        HomeStatus.offlineRefine(offlineRule(prefs, status), SetupState.llmReady(llm), status.textModelReady(prefs.localLlmModel))
    } else {
        null
    }
    // Gleiches Kriterium wie TextRefiner: ElevenLabs "wie Erkennung" hat keinen Chat, Together/
    // DeepInfra ohne eingetragenes Modell auch nicht — sonst stuende hier "Glaetten · " ohne Modell.
    val refineText = when {
        refinement.mode == RefineMode.OFF ->
            if (offlineRefine != null && HomeStatus.offlineRefineTone(offlineRefine) == Tone.WARNING) {
                stringResource(R.string.home_val_refine_off_share_missing)
            } else {
                stringResource(R.string.home_val_refine_off)
            }
        offlineRefine != null -> when (offlineRefine) {
            HomeStatus.OfflineRefine.LOCAL -> stringResource(R.string.home_val_refine_local, level, offlineModelLabel(prefs.localLlmModel))
            HomeStatus.OfflineRefine.ONLINE_LOCAL -> stringResource(R.string.home_val_refine_online_local, level, modelLabel(llm))
            HomeStatus.OfflineRefine.ONLINE -> stringResource(R.string.home_val_refine, level, modelLabel(llm))
            HomeStatus.OfflineRefine.SKIPPED -> stringResource(R.string.home_val_refine_skip_offline, level)
            HomeStatus.OfflineRefine.MISSING -> stringResource(R.string.home_val_refine_local_missing, level)
            HomeStatus.OfflineRefine.ONLINE_MISSING -> stringResource(R.string.home_val_refine_online_no_local, level, modelLabel(llm))
        }
        llm.refineBlock == RefineBlock.NO_CHAT ->
            stringResource(R.string.home_val_refine_no_llm, level, providerShortName(llm.provider))
        llm.refineBlock == RefineBlock.NO_MODEL -> stringResource(R.string.home_val_refine_no_model, level)
        else -> stringResource(R.string.home_val_refine, level, modelLabel(llm))
    }
    val refineTone = if (offlineRefine != null) HomeStatus.offlineRefineTone(offlineRefine) else HomeStatus.refineTone(refinement.mode, llm.refineBlock)
    val permTone = HomeStatus.permissionsTone(status.micGranted, status.canDrawOverlays, status.a11yRunning)
    val permText = when (permTone) {
        Tone.SUCCESS -> stringResource(R.string.home_val_perms_ok)
        Tone.WARNING -> stringResource(if (kassePaused) R.string.hst_val_perms_paused else R.string.home_val_perms_a11y_missing)
        else -> stringResource(R.string.home_val_perms_missing)
    }
    val keyboard = HomeStatus.keyboard(status.imeEnabled, status.imeSelected)
    val keyboardText = stringResource(
        when (keyboard) {
            HomeStatus.Keyboard.ACTIVE -> R.string.home_val_kb_active
            HomeStatus.Keyboard.ENABLED -> R.string.home_val_kb_enabled
            HomeStatus.Keyboard.OFF -> R.string.home_val_kb_off
        },
    )

    OutlinedSection(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp), gap = 0.dp) {
        Text(
            stringResource(R.string.home_status_title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        StatusRow(stringResource(R.string.home_row_recognition), recognitionText, HomeStatus.recognitionTone(prefs.engine, modelInstalled)) {
            nav.push(Screen.Recognition)
        }
        StatusRow(stringResource(R.string.home_row_refine), refineText, refineTone, R.drawable.ic_auto_fix_high) {
            nav.push(Screen.Refine)
        }
        StatusRow(stringResource(R.string.home_row_permissions), permText, permTone) { nav.push(Screen.ButtonKeyboard) }
        StatusRow(
            stringResource(R.string.home_row_keyboard), keyboardText,
            if (keyboard == HomeStatus.Keyboard.ACTIVE) Tone.SUCCESS else Tone.NEUTRAL, R.drawable.ic_keyboard,
        ) { nav.push(Screen.ButtonKeyboard) }
    }
}

@Composable
private fun StatusRow(headline: String, value: String, tone: Tone, neutralIcon: Int = R.drawable.ic_info, onClick: () -> Unit) {
    LoomRow(
        headline = headline,
        supporting = value,
        leading = { StatusIcon(tone, neutralIcon) },
        trailing = { LoomIcon(R.drawable.ic_chevron_right, null, Modifier.size(24.dp), MaterialTheme.colorScheme.onSurfaceVariant) },
        onClick = onClick,
        stateDescription = value,
    )
}
