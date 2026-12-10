package io.github.mothlight.compose

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.mothlight.OperationReportLabels
import io.github.mothlight.OperationSnapshot
import io.github.mothlight.OperationStepKey
import io.github.mothlight.ReportWorkflow
import io.github.mothlight.exportComparableReport
import io.github.mothlight.compose.resources.*
import io.github.mothlight.exportReport
import org.jetbrains.compose.resources.stringResource

private sealed interface OperationReportDestination {
    data object Closed : OperationReportDestination
    data class Preview(val snapshot: OperationSnapshot, val workflow: ReportWorkflow) : OperationReportDestination
}

@Composable
internal fun OperationReportButton(
    operation: OperationSnapshot,
    onShare: (String) -> Unit,
    workflowFor: (OperationSnapshot) -> ReportWorkflow,
    canShare: () -> Boolean,
) {
    var destination by remember(operation.id) { mutableStateOf<OperationReportDestination>(OperationReportDestination.Closed) }
    TextButton(
        onClick = { destination = OperationReportDestination.Preview(operation, workflowFor(operation)) },
        modifier = Modifier.testTag("operation-report-open"),
    ) { Text(stringResource(Res.string.operation_report_preview)) }
    when (val current = destination) {
        OperationReportDestination.Closed -> Unit
        is OperationReportDestination.Preview -> OperationReportDialog(current.snapshot, current.workflow, onShare, canShare) {
            destination = OperationReportDestination.Closed
        }
    }
}

@Composable
private fun OperationReportDialog(
    snapshot: OperationSnapshot,
    workflow: ReportWorkflow,
    onShare: (String) -> Unit,
    canShare: () -> Boolean,
    onDismiss: () -> Unit,
) {
    var labels by remember(snapshot) { mutableStateOf(OperationReportLabels.Omit) }
    var shareFailed by remember(snapshot) { mutableStateOf(false) }
    var comparable by remember(snapshot) { mutableStateOf(false) }
    val supportsComparison = workflow is ReportWorkflow.Key && snapshot.steps.any { it.key is OperationStepKey.Checkpoint }
    val exported = remember(snapshot, workflow, labels, comparable) {
        if (comparable && workflow is ReportWorkflow.Key) snapshot.exportComparableReport(workflow)
        else snapshot.exportReport(labels)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.operation_report_preview)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(Res.string.operation_report_hint), style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = !comparable && labels == OperationReportLabels.Include,
                        enabled = !comparable,
                        onCheckedChange = { labels = if (it) OperationReportLabels.Include else OperationReportLabels.Omit },
                        modifier = Modifier.testTag("operation-report-labels"),
                    )
                    Text(stringResource(Res.string.operation_report_labels), style = MaterialTheme.typography.bodySmall)
                }
                if (supportsComparison) Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = comparable,
                        onCheckedChange = { comparable = it },
                        modifier = Modifier.testTag("operation-report-comparable"),
                    )
                    Text(stringResource(Res.string.report_compare_export_toggle), style = MaterialTheme.typography.bodySmall)
                }
                if (shareFailed) Text(stringResource(Res.string.operation_report_share_failed), color = MaterialTheme.colorScheme.error)
                SelectionContainer {
                    Text(
                        exported,
                        Modifier.fillMaxWidth().heightIn(max = 200.dp).verticalScroll(rememberScrollState()).testTag("operation-report-json"),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    try {
                        if (canShare()) onShare(exported)
                        onDismiss()
                    } catch (_: Exception) {
                        shareFailed = true
                    }
                },
                modifier = Modifier.testTag("operation-report-share"),
            ) { Text(stringResource(Res.string.operation_report_share)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("operation-report-cancel")) {
                Text(stringResource(Res.string.operation_report_cancel))
            }
        },
    )
}
