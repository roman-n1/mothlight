package io.github.mothlight.compose

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.mothlight.*
import io.github.mothlight.compose.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

sealed interface ReportFileSelection {
    data object Cancelled : ReportFileSelection
    data class Bytes(val content: ByteArray) : ReportFileSelection
}

/** Read-only import. The host supplies its file picker; this tool owns no live recorder. */
fun reportViewerTool(
    openFile: suspend () -> ReportFileSelection,
    id: String = "report-viewer",
): MothlightTool = MothlightTool(id, { stringResource(Res.string.report_viewer_title) }) {
    ReportViewer(openFile, it)
}

private sealed interface ViewerState {
    data object Empty : ViewerState
    data class Ready(val report: ImportedReport) : ViewerState
}

private enum class ReportPairView { Comparison, First, Second }

@Composable
private fun ReportViewer(openFile: suspend () -> ReportFileSelection, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<ViewerState>(ViewerState.Empty) }
    var compared by remember { mutableStateOf<ViewerState>(ViewerState.Empty) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var selection by remember { mutableStateOf(0) }
    var secondSelection by remember { mutableStateOf(0) }
    var pairView by remember { mutableStateOf(ReportPairView.Comparison) }
    val tooLarge = stringResource(Res.string.report_viewer_too_large)
    val invalid = stringResource(Res.string.report_viewer_invalid)
    val unsupported = stringResource(Res.string.report_viewer_unsupported)
    val readFailed = stringResource(Res.string.report_viewer_read_failed)
    fun choose(second: Boolean) {
        if (busy) return
        busy = true
        error = ""
        scope.launch {
            try {
                when (val file = openFile()) {
                    ReportFileSelection.Cancelled -> Unit
                    is ReportFileSelection.Bytes -> {
                        val result = importMothlightReport(file.content)
                        ensureActive()
                        when (result) {
                            is ReportImport.Opened -> if (second) {
                                secondSelection = 0
                                pairView = ReportPairView.Comparison
                                compared = ViewerState.Ready(result.report)
                            } else {
                                selection = 0
                                compared = ViewerState.Empty
                                state = ViewerState.Ready(result.report)
                            }
                            is ReportImport.Rejected -> error = when (result.error) {
                                ReportImportError.TooLarge -> tooLarge
                                ReportImportError.Invalid -> invalid
                                ReportImportError.UnsupportedFormat -> unsupported
                            }
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ensureActive()
                error = readFailed
            } finally {
                busy = false
            }
        }
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(
                enabled = !busy, onClick = { choose(false) }, modifier = Modifier.testTag("report-viewer-open"),
            ) { Text(stringResource(Res.string.report_viewer_open)) }
            if (state is ViewerState.Ready) {
                TextButton(
                    enabled = !busy, onClick = { choose(true) }, modifier = Modifier.testTag("report-compare-open"),
                ) { Text(stringResource(Res.string.report_compare_open)) }
                TextButton(
                    enabled = !busy,
                    onClick = { state = ViewerState.Empty; compared = ViewerState.Empty; error = "" },
                    modifier = Modifier.testTag("report-viewer-close"),
                ) { Text(stringResource(Res.string.report_viewer_close)) }
            }
        }
        if (error.isNotEmpty()) Text(error, Modifier.testTag("report-viewer-error"),
            color = MaterialTheme.colorScheme.error)
        when (val current = state) {
            ViewerState.Empty -> Text(stringResource(Res.string.report_viewer_empty))
            is ViewerState.Ready -> when (val second = compared) {
                ViewerState.Empty -> ImportedReportContent(current.report, selection, { selection = it }, Modifier.weight(1f))
                is ViewerState.Ready -> {
                    ReportPairControls(pairView, enabled = !busy) { if (!busy) pairView = it }
                    when (pairView) {
                        ReportPairView.Comparison -> ReportComparisonContent(
                            current.report, second.report, Modifier.weight(1f), canGoBack = !busy,
                        ) {
                            if (!busy) {
                                compared = ViewerState.Empty
                                error = ""
                            }
                        }
                        ReportPairView.First ->
                            ImportedReportContent(current.report, selection, { selection = it }, Modifier.weight(1f))
                        ReportPairView.Second ->
                            ImportedReportContent(second.report, secondSelection, { secondSelection = it }, Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun ReportPairControls(view: ReportPairView, enabled: Boolean, navigate: (ReportPairView) -> Unit) {
    when (view) {
        ReportPairView.Comparison -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(
                enabled = enabled, onClick = { navigate(ReportPairView.First) },
                modifier = Modifier.testTag("report-inspect-first"),
            ) { Text(stringResource(Res.string.report_inspect_first)) }
            TextButton(
                enabled = enabled, onClick = { navigate(ReportPairView.Second) },
                modifier = Modifier.testTag("report-inspect-second"),
            ) { Text(stringResource(Res.string.report_inspect_second)) }
        }
        ReportPairView.First, ReportPairView.Second -> {
            TextButton(
                enabled = enabled, onClick = { navigate(ReportPairView.Comparison) },
                modifier = Modifier.testTag("report-inspect-back"),
            ) { Text(stringResource(Res.string.report_inspect_back)) }
            Text(
                stringResource(if (view == ReportPairView.First) Res.string.report_inspect_first_title
                    else Res.string.report_inspect_second_title),
                style = MaterialTheme.typography.titleSmall,
            )
        }
    }
}

@Composable
private fun ImportedReportContent(report: ImportedReport, selection: Int, select: (Int) -> Unit, modifier: Modifier) {
    LazyColumn(modifier.fillMaxWidth().testTag("report-viewer-details"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text(stringResource(Res.string.report_viewer_summary, report.operationId.toString(),
                stringResource(reportStatus(report.status)), report.elapsedMillis.toString()), style = MaterialTheme.typography.titleSmall)
            if (report.label.isNotEmpty()) Text(report.label)
            if (report.omittedSteps > 0) Text(stringResource(Res.string.report_viewer_omitted_steps, report.omittedSteps.toString()))
        }
        if (report.steps.isNotEmpty()) {
            val step = report.steps[selection]
            item {
                Row {
                    TextButton(onClick = { select(selection - 1) }, enabled = selection > 0,
                        modifier = Modifier.testTag("report-viewer-previous")) { Text(stringResource(Res.string.previous)) }
                    TextButton(onClick = { select(selection + 1) }, enabled = selection < report.steps.lastIndex,
                        modifier = Modifier.testTag("report-viewer-next")) { Text(stringResource(Res.string.next)) }
                }

                Text(stringResource(Res.string.report_viewer_step, step.sequence.toString(), stringResource(reportOutcome(step.outcome)),
                    step.elapsedMillis.toString()), Modifier.testTag("report-viewer-step"))
                if (step.label.isNotEmpty()) Text(step.label)
                for (checkpoint in report.checkpoints) {
                    if (checkpoint.step.sequence == step.sequence) {
                        Text(stringResource(Res.string.report_viewer_checkpoint, checkpoint.key.value),
                            Modifier.testTag("report-viewer-checkpoint"))
                        break
                    }
                }
            }
        }
        if (report.incident) {
            item {
                Text(stringResource(Res.string.report_viewer_events), style = MaterialTheme.typography.titleSmall)
                if (report.omittedLinks > 0) Text(stringResource(Res.string.report_viewer_omitted_links, report.omittedLinks.toString()))
            }
            items(report.events) { event -> Text(importedEventText(event)) }
        }
    }
}

@Composable
private fun importedEventText(event: ImportedReportEvent): String = when (event) {
    is ImportedReportEvent.HttpResponse -> stringResource(Res.string.report_viewer_http_response,
        event.statusCode.toString(), event.durationMillis.toString())
    is ImportedReportEvent.HttpFailed -> stringResource(Res.string.report_viewer_http_failed, event.durationMillis.toString())
    ImportedReportEvent.HttpPending -> stringResource(Res.string.report_viewer_http_pending)
    is ImportedReportEvent.Sql -> stringResource(Res.string.report_viewer_sql,
        stringResource(if (event.succeeded) Res.string.operation_timeline_succeeded else Res.string.operation_timeline_failed),
        event.durationMillis.toString())
    is ImportedReportEvent.Log -> stringResource(Res.string.report_viewer_log, event.level.name)
    is ImportedReportEvent.Unavailable -> stringResource(Res.string.report_viewer_event_unavailable, when (event.kind) {
        ImportedReportEventKind.Http -> "HTTP"
        ImportedReportEventKind.Sql -> "SQL"
        ImportedReportEventKind.Log -> stringResource(Res.string.report_viewer_log_kind)
    })
}

private fun reportStatus(status: OperationStatus) = when (status) {
    OperationStatus.Running -> Res.string.operation_timeline_running
    OperationStatus.Succeeded -> Res.string.operation_timeline_succeeded
    OperationStatus.Failed -> Res.string.operation_timeline_failed
    OperationStatus.Cancelled -> Res.string.operation_timeline_cancelled
}

private fun reportOutcome(outcome: OperationStepOutcome) = when (outcome) {
    OperationStepOutcome.Started -> Res.string.operation_timeline_started
    OperationStepOutcome.Succeeded -> Res.string.operation_timeline_succeeded
    OperationStepOutcome.Failed -> Res.string.operation_timeline_failed
    OperationStepOutcome.Skipped -> Res.string.operation_timeline_skipped
    OperationStepOutcome.Cancelled -> Res.string.operation_timeline_cancelled
}

@Composable
private fun ReportComparisonContent(
    baseline: ImportedReport,
    compared: ImportedReport,
    modifier: Modifier,
    canGoBack: Boolean,
    back: () -> Unit,
) {
    val result = remember(baseline, compared) { compareImportedReports(baseline, compared) }
    val order = remember(baseline, compared, result) {
        if (result is ImportedReportComparison.Ready) firstRecordedOrderChange(baseline, compared)
        else RecordedOrder.Unchanged
    }
    LazyColumn(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            TextButton(onClick = back, enabled = canGoBack, modifier = Modifier.testTag("report-compare-back")) {
                Text(stringResource(Res.string.report_compare_back))
            }
            Text(stringResource(Res.string.report_compare_order), style = MaterialTheme.typography.bodySmall)
            Text(
                stringResource(Res.string.report_compare_baseline_status, stringResource(reportStatus(baseline.status))),
                Modifier.testTag("report-compare-baseline-status"),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                stringResource(Res.string.report_compare_second_status, stringResource(reportStatus(compared.status))),
                Modifier.testTag("report-compare-second-status"),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        when (result) {
            is ImportedReportComparison.Unavailable -> item {
                val message = when (result.reason) {
                    ReportComparisonError.MissingKeys -> Res.string.report_compare_missing
                    ReportComparisonError.DifferentWorkflow -> Res.string.report_compare_different
                    ReportComparisonError.NoSharedCheckpoints -> Res.string.report_compare_no_shared
                }
                Text(stringResource(message), Modifier.testTag("report-compare-unavailable"))
            }
            is ImportedReportComparison.Ready -> {
                item {
                    Text(stringResource(Res.string.report_compare_matched, result.matched.toString()))
                    if (result.partial) Text(stringResource(Res.string.report_compare_partial))
                    if (result.differences.isEmpty()) {
                        val message = if (baseline.status == compared.status) Res.string.report_compare_same
                        else Res.string.report_compare_same_steps_different_status
                        Text(stringResource(message), Modifier.testTag("report-compare-equal-checkpoints"))
                    }
                }
                if (order is RecordedOrder.Reversed) item {
                    Column(Modifier.testTag("report-compare-recorded-order")) {
                        Text(stringResource(Res.string.report_compare_recorded_order),
                            style = MaterialTheme.typography.titleSmall)
                        Text(stringResource(Res.string.report_compare_order_baseline, order.first.value, order.second.value),
                            Modifier.testTag("report-compare-order-baseline"))
                        Text(stringResource(Res.string.report_compare_order_second, order.second.value, order.first.value),
                            Modifier.testTag("report-compare-order-second"))
                    }
                }
                items(result.differences.size) { index ->
                    val differing = result.differences[index]
                    Column {
                        if (index == 0) Text(stringResource(Res.string.report_compare_first),
                            style = MaterialTheme.typography.titleSmall)
                        Text(differing.key.value, Modifier.testTag("report-compare-key:${differing.key.value}"))
                        Text(stringResource(Res.string.report_compare_outcomes,
                            stringResource(reportOutcome(differing.baseline.outcome)),
                            stringResource(reportOutcome(differing.compared.outcome))))
                    }
                }
            }
        }
    }
}

private sealed interface RecordedOrder {
    data object Unchanged : RecordedOrder
    data class Reversed(val first: OperationStepKey.Checkpoint, val second: OperationStepKey.Checkpoint) : RecordedOrder
}

/** Called only for a comparable workflow; imported checkpoints are in recorded sequence order. */
private fun firstRecordedOrderChange(baseline: ImportedReport, compared: ImportedReport): RecordedOrder {
    val baselineByKey = baseline.checkpoints.groupBy { it.key }
    val comparedByKey = compared.checkpoints.groupBy { it.key }
    val matchedInBaselineOrder = buildList {
        baseline.checkpoints.forEach { checkpoint ->
            val other = comparedByKey[checkpoint.key].orEmpty()
            if (baselineByKey[checkpoint.key].orEmpty().size == 1 && other.size == 1) {
                add(MatchedOrder(checkpoint.key, other.single().step.sequence))
            }
        }
    }
    val witness = matchedInBaselineOrder.zipWithNext().firstOrNull { (first, second) ->
        first.comparedSequence > second.comparedSequence
    } ?: return RecordedOrder.Unchanged
    return RecordedOrder.Reversed(witness.first.key, witness.second.key)
}

private data class MatchedOrder(val key: OperationStepKey.Checkpoint, val comparedSequence: Long)
