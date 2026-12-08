package io.github.mothlight.crash

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.mothlight.crash.resources.*
import kotlin.time.Instant
import org.jetbrains.compose.resources.stringResource

private const val MAX_LOG_EXCERPT_CHARS = 4096

class CrashScreenActions internal constructor(
    /** Opens a preview. Only confirmation in that preview invokes the host's share action. */
    val previewShare: () -> Unit,
    /** Returns control to the host, which decides what continuing means. */
    val continueToApp: () -> Unit,
)

/**
 * Show a host-provided crash report in a surviving UI. This does not install a handler,
 * restart a process, or transmit reports.
 *
 * [preparedLogExcerpt] is empty by default. Only supply text already sanitized by the host.
 * [onShare] receives the exact text accepted in the preview, without any hidden fields.
 * Use [content] to replace the landing screen while keeping the same preview and actions.
 */
@Composable
fun MothlightCrashScreen(
    report: CrashReport,
    onShare: (String) -> Unit,
    onContinue: () -> Unit,
    modifier: Modifier = Modifier,
    preparedLogExcerpt: String = "",
    content: @Composable (CrashReport, CrashScreenActions) -> Unit = { current, actions ->
        DefaultCrashScreen(current, actions)
    },
) {
    var preview by remember(report) { mutableStateOf<CrashSharePreview>(CrashSharePreview.Closed) }
    val previewText = crashPreviewText(report, preparedLogExcerpt)
    val actions = CrashScreenActions(
        previewShare = { preview = CrashSharePreview.Open(previewText) },
        continueToApp = onContinue,
    )
    Surface(modifier) { content(report, actions) }
    when (val current = preview) {
        CrashSharePreview.Closed -> Unit
        is CrashSharePreview.Open -> key(current) {
            CrashShareDialog(
                text = current.text,
                onDismiss = { preview = CrashSharePreview.Closed },
                onConfirm = {
                    val confirmed = preview
                    if (confirmed is CrashSharePreview.Open) {
                        preview = CrashSharePreview.Closed
                        onShare(confirmed.text)
                    }
                },
            )
        }
    }
}

private sealed interface CrashSharePreview {
    data object Closed : CrashSharePreview
    data class Open(val text: String) : CrashSharePreview
}

@Composable
private fun DefaultCrashScreen(report: CrashReport, actions: CrashScreenActions) {
    Box(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(Modifier.widthIn(max = 480.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(when (report.kind) {
                    CrashKind.Recovered -> Res.string.crash_recovered_title
                    CrashKind.ProcessExited -> Res.string.crash_process_exited_title
                }),
                Modifier.testTag("crash-screen-title").semantics { heading() },
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(stringResource(Res.string.crash_review_hint), style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = actions.previewShare, modifier = Modifier.fillMaxWidth().testTag("crash-preview")) {
                Text(stringResource(Res.string.crash_preview))
            }
            Button(onClick = actions.continueToApp, modifier = Modifier.fillMaxWidth().testTag("crash-continue")) {
                Text(stringResource(Res.string.crash_continue))
            }
        }
    }
}

@Composable
private fun CrashShareDialog(text: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.crash_preview), Modifier.semantics { heading() }) },
        text = {
            Column(Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState())) {
                SelectionContainer {
                    Text(text, Modifier.testTag("crash-preview-text"), style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag("crash-confirm-share")) {
                Text(stringResource(Res.string.crash_share))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("crash-cancel-share")) {
                Text(stringResource(Res.string.crash_cancel_share))
            }
        },
    )
}

@Composable
private fun crashPreviewText(report: CrashReport, preparedLogExcerpt: String): String {
    val kind = stringResource(when (report.kind) {
        CrashKind.Recovered -> Res.string.crash_kind_recovered
        CrashKind.ProcessExited -> Res.string.crash_kind_process_exited
    })
    val metadata = listOf(
        stringResource(Res.string.crash_kind_field, kind),
        stringResource(Res.string.crash_category_field, report.category),
        stringResource(Res.string.crash_time_field, Instant.fromEpochMilliseconds(report.occurredAtMillis).toString()),
    ).joinToString("\n")
    if (preparedLogExcerpt.isBlank()) return metadata

    val excerptTitle = stringResource(Res.string.crash_log_excerpt)
    val excerpt = preparedLogExcerpt.take(MAX_LOG_EXCERPT_CHARS)
    val clipped = if (excerpt.length < preparedLogExcerpt.length) {
        val truncation = stringResource(Res.string.crash_log_excerpt_truncated)
        "\n$truncation"
    } else ""
    return "$metadata\n\n$excerptTitle\n$excerpt$clipped"
}
