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

@Composable
private fun ReportViewer(openFile: suspend () -> ReportFileSelection, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<ViewerState>(ViewerState.Empty) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var selection by remember { mutableStateOf(0) }
    val tooLarge = stringResource(Res.string.report_viewer_too_large)
    val invalid = stringResource(Res.string.report_viewer_invalid)
    val unsupported = stringResource(Res.string.report_viewer_unsupported)
    val readFailed = stringResource(Res.string.report_viewer_read_failed)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(
                enabled = !busy,
                onClick = {
                    if (busy) return@TextButton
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
                                        is ReportImport.Opened -> {
                                            selection = 0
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
                            error = readFailed
                        } finally {
                            busy = false
                        }
                    }
                },
                modifier = Modifier.testTag("report-viewer-open"),
            ) { Text(stringResource(Res.string.report_viewer_open)) }
            if (state is ViewerState.Ready) {
                TextButton(
                    enabled = !busy,
                    onClick = { state = ViewerState.Empty; error = "" },
                    modifier = Modifier.testTag("report-viewer-close"),
                ) { Text(stringResource(Res.string.report_viewer_close)) }
            }
        }
        if (error.isNotEmpty()) Text(error, Modifier.testTag("report-viewer-error"),
            color = MaterialTheme.colorScheme.error)
        when (val current = state) {
            ViewerState.Empty -> Text(stringResource(Res.string.report_viewer_empty))
            is ViewerState.Ready -> ImportedReportContent(current.report, selection, { selection = it }, Modifier.weight(1f))
        }
    }
}

@Composable
private fun ImportedReportContent(report: ImportedReport, selection: Int, select: (Int) -> Unit, modifier: Modifier) {
    val status = when (report.status) {
        OperationStatus.Running -> Res.string.operation_timeline_running
        OperationStatus.Succeeded -> Res.string.operation_timeline_succeeded
        OperationStatus.Failed -> Res.string.operation_timeline_failed
        OperationStatus.Cancelled -> Res.string.operation_timeline_cancelled
    }
    LazyColumn(modifier.fillMaxWidth().testTag("report-viewer-details"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text(stringResource(Res.string.report_viewer_summary, report.operationId.toString(),
                stringResource(status), report.elapsedMillis.toString()), style = MaterialTheme.typography.titleSmall)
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
                val outcome = when (step.outcome) {
                    OperationStepOutcome.Started -> Res.string.operation_timeline_started
                    OperationStepOutcome.Succeeded -> Res.string.operation_timeline_succeeded
                    OperationStepOutcome.Failed -> Res.string.operation_timeline_failed
                    OperationStepOutcome.Skipped -> Res.string.operation_timeline_skipped
                    OperationStepOutcome.Cancelled -> Res.string.operation_timeline_cancelled
                }
                Text(stringResource(Res.string.report_viewer_step, step.sequence.toString(), stringResource(outcome),
                    step.elapsedMillis.toString()), Modifier.testTag("report-viewer-step"))
                if (step.label.isNotEmpty()) Text(step.label)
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
