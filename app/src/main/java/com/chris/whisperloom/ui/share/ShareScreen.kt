package com.chris.whisperloom.ui.share

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.chris.whisperloom.Formats
import com.chris.whisperloom.R
import com.chris.whisperloom.RefineMode
import com.chris.whisperloom.ui.components.ActionBarButton
import com.chris.whisperloom.ui.components.FillerToggleBar
import com.chris.whisperloom.ui.components.TranscriptActionBar
import com.chris.whisperloom.ui.components.TranscriptHeadCard
import com.chris.whisperloom.ui.components.TranscriptNote
import com.chris.whisperloom.ui.components.TranscriptText
import com.chris.whisperloom.ui.components.transcriptParagraphs
import com.chris.whisperloom.ui.components.levelLabel
import com.chris.whisperloom.ui.components.needsOwnCopyConfirmation
import com.chris.whisperloom.ui.theme.loom
import kotlinx.coroutines.launch

/** Dauer, solange noch keine Datei entpackt ist. */
private const val UNKNOWN_DURATION = "–:––"

/**
 * S — Transkription (Share-Ziel), UX-Spec §2.9. Zeichnet nur [state]; jede Aktion geht
 * als Callback an die Activity bzw. den [ShareController].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareScreen(
    state: ShareUiState,
    onClose: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onRetryFile: (Int) -> Unit,
    onRetryAll: () -> Unit,
    onHideFillersChange: (Boolean) -> Unit,
    onOpenSetup: () -> Unit,
    onOpenRefine: () -> Unit,
    modes: List<ShareModeOption> = emptyList(),
    onReprocess: (ShareModeOption) -> Unit = {},
    onShowOriginalChange: (Boolean) -> Unit = {},
) {
    var showSheet by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val copiedText = stringResource(R.string.share_copied)
    // Kopieren: Aktion der Activity, Rueckmeldung als Snackbar (nie Toast, Spec §1.3) — ab Android 13
    // bestaetigt das System selbst.
    val copy: () -> Unit = {
        onCopy()
        if (needsOwnCopyConfirmation()) scope.launch { snackbar.showSnackbar(copiedText) }
    }
    val done = state.phase == SharePhase.DONE

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.share_title)) },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(
                            painter = painterResource(R.drawable.ic_close),
                            contentDescription = stringResource(R.string.cd_close),
                        )
                    }
                },
                actions = {
                    if (done) {
                        IconButton(onClick = copy) {
                            Icon(
                                painter = painterResource(R.drawable.ic_content_copy),
                                contentDescription = stringResource(R.string.share_cd_copy),
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (done) {
                TranscriptActionBar {
                    ActionBarButton(R.drawable.ic_content_copy, stringResource(R.string.share_copy), copy)
                    ActionBarButton(R.drawable.ic_share, stringResource(R.string.share_forward), onShare, primary = true)
                    if (modes.isNotEmpty()) {
                        ActionBarButton(
                            R.drawable.ic_refresh,
                            stringResource(R.string.wa_share_reprocess),
                            { showSheet = true },
                            enabled = !state.reprocessing && state.results.isNotEmpty(),
                        )
                    }
                    if (state.hasErrors) {
                        IconButton(onClick = onRetryAll, modifier = Modifier.size(56.dp)) {
                            Icon(
                                painter = painterResource(R.drawable.ic_refresh),
                                contentDescription = stringResource(R.string.share_retry_all),
                            )
                        }
                    }
                }
            }
        },
    ) { padding ->
        when (state.phase) {
            SharePhase.NO_FILE -> NoFileCard(padding, onClose)
            SharePhase.NOT_CONFIGURED -> NotConfiguredCard(padding, onOpenSetup, onClose)
            SharePhase.ALL_FAILED -> AllFailedCard(padding, state.failure, state.files.any { it.retryable }, onRetryAll, onClose)
            SharePhase.LOADING, SharePhase.DONE -> TranscriptContent(state, padding, onRetryFile, onHideFillersChange, onOpenRefine, onShowOriginalChange)
        }
    }

    if (showSheet && done) {
        ReprocessSheet(modes, onDismiss = { showSheet = false }) { option ->
            showSheet = false
            onReprocess(option)
        }
    }
}

// --- LADEN / FERTIG ------------------------------------------------------------------

@Composable
private fun TranscriptContent(
    state: ShareUiState,
    padding: PaddingValues,
    onRetryFile: (Int) -> Unit,
    onHideFillersChange: (Boolean) -> Unit,
    onOpenRefine: () -> Unit,
    onShowOriginalChange: (Boolean) -> Unit,
) {
    val loading = state.phase == SharePhase.LOADING
    val done = state.phase == SharePhase.DONE
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding)
            .padding(start = 20.dp, end = 20.dp, top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        HeadCard(state)
        AnimatedVisibility(visible = loading) {
            // Waehrend der Ausblend-Animation ist progress schon null — dann ein leerer Platzhalter.
            ProgressBlock(state.progress ?: ShareProgress(0, state.files.size, 0, 1, ""))
        }
        // Ursprungstext und KI-Fassung umschalten (WA-WHATSAPP) — nur wenn es eine KI-Fassung gibt.
        if (done && (state.hasRefined || state.reprocessing)) {
            OriginChips(state.showOriginal, refineLabel(state), state.reprocessing, onShowOriginalChange)
        }
        TranscriptList(state, onRetryFile, Modifier.weight(1f))
        if (done) {
            state.reprocessFailed?.let { TranscriptNote(stringResource(R.string.wa_share_reprocess_failed, it), error = true) }
            if (!state.showOriginal) RefineNote(state, onOpenRefine)
            // Zeigt jede Datei ihre KI-Fassung, gibt es nichts umzuschalten — die Stufe waehlt
            // man in den Einstellungen, nicht hier. Beim Ursprungstext gilt der Schalter wieder.
            if (state.hasUnrefined || state.showOriginal) FillerToggleBar(state.hideFillers, onHideFillersChange)
        }
    }
}

/**
 * Hinweiszeile zur KI-Stufe fuer geteilte Audios: aktiv (mit Link zur Textverbesserung, 3.9.0),
 * online gescheitert und lokal verbessert, gescheitert (mit Grund) oder bei mehreren Dateien nur
 * teilweise gescheitert — dann mit Anzahl, sonst saehe die KI-Fassung der anderen Dateien wie
 * gescheitert aus. Bei "Aus" nichts.
 */
/** Name der KI-Fassung: der eigene Modus oder die eingebaute Stufe. */
@Composable
private fun refineLabel(state: ShareUiState): String = when {
    !state.hasRefined -> stringResource(R.string.wa_share_reprocess_busy)
    else -> state.refineCustomName ?: levelLabel(state.refineMode)
}

@Composable
private fun RefineNote(state: ShareUiState, onOpenRefine: () -> Unit) {
    val mode = state.refineMode
    if (mode == RefineMode.OFF) return
    // Eigener Modus nach "Neu verarbeiten": der Link fuehrte zur Stufe der Einstellungen, die hier nicht gilt.
    state.refineCustomName?.let { name ->
        if (state.refineSkipped == null) {
            TranscriptNote(stringResource(R.string.wa_share_custom_note, name))
            return
        }
    }
    val skipped = state.refineSkipped
    val failures = state.refineFailures
    if (skipped == null && !state.refineLocalFallback) {
        val link = stringResource(R.string.share_refine_link)
        val text = stringResource(R.string.share_refine_note, levelLabel(mode), link)
        val start = text.indexOf(link)
        val linkStyle = TextLinkStyles(SpanStyle(color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline))
        // Context7: Compose ui 1.12 – LinkAnnotation.Clickable/addLink: ein Link im Text, TalkBack bietet ihn als Link an.
        val note = buildAnnotatedString {
            append(text)
            addLink(LinkAnnotation.Clickable(REFINE_LINK_TAG, linkStyle) { onOpenRefine() }, start, start + link.length)
        }
        TranscriptNote(note)
        return
    }
    TranscriptNote(
        when {
            skipped == null -> stringResource(R.string.share_refine_local_fallback, levelLabel(mode))
            failures < state.results.size ->
                stringResource(R.string.share_refine_partly, levelLabel(mode), failures, state.results.size, skipped)
            else -> stringResource(R.string.refine_skipped, skipped)
        },
        error = skipped != null,
    )
}

/** Tag des Links "Einstellungen › Textverbesserung" im Hinweis. */
private const val REFINE_LINK_TAG = "refine"

/** Kopf-Karte: Quelle, "Dauer · 1 Datei" bzw. "n Dateien · Dauer gesamt". */
@Composable
private fun HeadCard(state: ShareUiState) {
    val multi = state.files.size > 1
    val unknown = stringResource(R.string.share_unknown_source)
    val source = if (multi) unknown else state.files.firstOrNull()?.name?.ifBlank { unknown } ?: unknown
    val duration = if (state.phase == SharePhase.LOADING) UNKNOWN_DURATION else Formats.duration(state.totalDurationMs)
    val subtitle = if (multi) {
        stringResource(R.string.share_head_multi, state.files.size, duration)
    } else {
        stringResource(R.string.share_head_single, duration)
    }
    TranscriptHeadCard(R.drawable.ic_voicemail, source, subtitle)
}

/** Determinierter Balken (fileIndex + chunk/chunks)/files und Statuszeile als Live-Region. */
@Composable
private fun ProgressBlock(progress: ShareProgress) {
    val animated by animateFloatAsState(
        targetValue = progress.fraction,
        animationSpec = tween(durationMillis = 300),
        label = "progress",
    )
    val text = if (progress.isSingle) {
        progress.label
    } else {
        stringResource(
            R.string.share_progress,
            progress.fileIndex + 1,
            progress.files,
            progress.displayChunk,
            progress.chunks,
            progress.label,
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LinearProgressIndicator(
            progress = { animated },
            modifier = Modifier.fillMaxWidth().height(6.dp),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            strokeCap = StrokeCap.Round,
        )
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

/**
 * Text-Bereich: je Datei ein Abschnitt (Ueberschrift nur bei mehreren Dateien oder Fehlern),
 * Absaetze mit 12 dp Abstand ([TranscriptText]), Skeleton fuer die laufende Datei, Fehlerkarte je Datei.
 */
@Composable
private fun TranscriptList(state: ShareUiState, onRetryFile: (Int) -> Unit, modifier: Modifier = Modifier) {
    val showHeadings = state.files.size > 1 || state.hasErrors
    val running = if (state.phase == SharePhase.LOADING) state.progress?.fileIndex else null
    val nothing = stringResource(R.string.share_nothing_recognised)
    val retry = stringResource(R.string.share_retry_file)
    val unknown = stringResource(R.string.share_unknown_source)
    TranscriptText(modifier) {
        state.files.forEachIndexed { index, file ->
            if (showHeadings) {
                item(key = "h$index") { DisableSelection { SectionHeading(file, unknown) } }
            }
            val result = file.result
            when {
                result != null -> transcriptParagraphs("t$index", ShareText.paragraphs(result, state.hideFillers, state.showOriginal), nothing)
                file.error != null -> item(key = "f$index") {
                    DisableSelection {
                        ErrorCard(
                            message = if (file.retryable) stringResource(R.string.share_one_failed, file.error) else file.error,
                            retryLabel = retry,
                            onRetry = if (file.retryable) ({ onRetryFile(index) }) else null,
                            retryEnabled = running == null,
                        )
                    }
                }
                index == running -> item(key = "s$index") { DisableSelection { SkeletonLines() } }
            }
        }
    }
}

/** 16 dp Abstand + Divider + titleSmall primary "Quelle · Dauer" (ohne Dauer, solange keine da ist). */
@Composable
private fun SectionHeading(file: ShareFile, unknown: String) {
    val name = file.name.ifBlank { unknown }
    val text = file.result?.let { stringResource(R.string.share_section, name, Formats.duration(it.durationMs)) } ?: name
    Column(Modifier.padding(top = 4.dp)) {
        HorizontalDivider()
        Text(
            text,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

// --- Globale Zustaende ------------------------------------------------------------------

@Composable
private fun NoFileCard(padding: PaddingValues, onClose: () -> Unit) {
    StatusCard(
        icon = painterResource(R.drawable.ic_music_off),
        iconTint = MaterialTheme.colorScheme.outline,
        title = stringResource(R.string.share_no_audio),
        body = stringResource(R.string.share_no_audio_body),
        modifier = Modifier.padding(padding),
    ) {
        PrimaryButton(stringResource(R.string.common_close), onClose)
    }
}

@Composable
private fun NotConfiguredCard(padding: PaddingValues, onOpenSetup: () -> Unit, onClose: () -> Unit) {
    StatusCard(
        icon = painterResource(R.drawable.ic_key),
        iconTint = MaterialTheme.loom.warning,
        title = stringResource(R.string.share_not_configured),
        body = stringResource(R.string.share_not_configured_body),
        modifier = Modifier.padding(padding),
    ) {
        PrimaryButton(stringResource(R.string.share_open_setup), onOpenSetup)
        TertiaryButton(stringResource(R.string.common_close), onClose)
    }
}

@Composable
private fun AllFailedCard(padding: PaddingValues, reason: String?, retryable: Boolean, onRetry: () -> Unit, onClose: () -> Unit) {
    StatusCard(
        icon = painterResource(R.drawable.ic_error),
        iconTint = MaterialTheme.colorScheme.error,
        title = stringResource(R.string.share_all_failed),
        // Der Titel sagt schon „fehlgeschlagen“ — der Grund steht ohne Vorsatz darunter (WA-FIXES R5).
        body = reason ?: "",
        modifier = Modifier.padding(padding),
    ) {
        // Eine unlesbare Datei bleibt beim zweiten Versuch unlesbar: dann ist „Schließen“ die Hauptaktion.
        if (retryable) {
            PrimaryButton(stringResource(R.string.common_retry), onRetry)
            TertiaryButton(stringResource(R.string.common_close), onClose)
        } else {
            PrimaryButton(stringResource(R.string.common_close), onClose)
        }
    }
}
