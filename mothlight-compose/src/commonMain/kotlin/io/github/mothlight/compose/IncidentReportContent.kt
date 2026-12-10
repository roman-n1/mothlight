package io.github.mothlight.compose

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.mothlight.IncidentPreview
import io.github.mothlight.IncidentRecorder
import io.github.mothlight.compose.resources.*
import kotlinx.coroutines.CancellationException
import org.jetbrains.compose.resources.stringResource

/** Preview an explicitly linked, metadata-only incident; only the host can share the reviewed JSON. */
fun incidentReportTool(
    recorder: IncidentRecorder,
    onShare: (String) -> Unit,
    id: String = "incidents",
): MothlightTool = MothlightTool(id, { stringResource(Res.string.incident_title) }) { modifier ->
    IncidentReportContent(recorder, onShare, modifier)
}

@Composable
private fun IncidentReportContent(recorder: IncidentRecorder, onShare: (String) -> Unit, modifier: Modifier) {
    val operations by recorder.operations.collectAsState()
    var preview by remember(recorder) { mutableStateOf<IncidentPreview>(IncidentPreview.Unavailable) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(Res.string.incident_hint), style = MaterialTheme.typography.bodySmall)
        if (operations.isEmpty()) Text(stringResource(Res.string.operation_timeline_empty))
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(operations.asReversed(), key = { it.id.value }) { operation ->
                TextButton(
                    onClick = { preview = recorder.preview(operation.id) },
                    modifier = Modifier.fillMaxWidth().testTag("incident-preview:${operation.id.value}"),
                ) {
                    Text(stringResource(Res.string.operation_timeline_summary, operation.id.value.toString(),
                        operation.label.ifBlank { stringResource(Res.string.operation_timeline_unnamed) }))
                }
            }
        }
    }
    when (val current = preview) {
        IncidentPreview.Unavailable -> Unit
        is IncidentPreview.Ready -> if (operations.any { it.id == current.operationId }) {
            IncidentDialog(current.json, canShare = { recorder.isRetained(current.operationId) }, onShare = onShare) {
                preview = IncidentPreview.Unavailable
            }
        } else {
            // Clearing/evicting the operation closes its preview.
            LaunchedEffect(current) { preview = IncidentPreview.Unavailable }
        }
    }
}

@Composable
private fun IncidentDialog(json: String, canShare: () -> Boolean, onShare: (String) -> Unit, onDismiss: () -> Unit) {
    var failed by remember(json) { mutableStateOf(false) }
    var shared by remember(json) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.incident_review)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (failed) Text(stringResource(Res.string.operation_report_share_failed), color = MaterialTheme.colorScheme.error)
                SelectionContainer {
                    Text(
                        json,
                        Modifier.fillMaxWidth().heightIn(max = 280.dp).verticalScroll(rememberScrollState()).testTag("incident-json"),
                        style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    try {
                        if (shared) return@TextButton
                        shared = true
                        if (canShare()) onShare(json)
                        onDismiss()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        shared = false
                        failed = true
                    }
                },
                enabled = !shared,
                modifier = Modifier.testTag("incident-share"),
            ) { Text(stringResource(Res.string.operation_report_share)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("incident-cancel")) {
                Text(stringResource(Res.string.operation_report_cancel))
            }
        },
    )
}
