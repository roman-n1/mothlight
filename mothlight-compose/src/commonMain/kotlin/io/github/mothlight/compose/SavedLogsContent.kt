package io.github.mothlight.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.mothlight.*
import io.github.mothlight.compose.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

/** Optional archive. The host decides how a reviewed report is shared. */
fun savedLogsTool(
    mothlight: Mothlight,
    archive: SavedLogs,
    nowMillis: () -> Long,
    onShare: suspend (report: SavedLogReport, exportedJson: String) -> Unit,
    id: String = "saved-logs",
): MothlightTool =
    MothlightTool(id, { stringResource(Res.string.saved_logs) }) { modifier ->
        SavedLogsContent(mothlight, archive, nowMillis, onShare, modifier)
    }

private sealed interface ArchiveLoad {
    data object Loading : ArchiveLoad
    data object Failed : ArchiveLoad
    data class Ready(val reports: List<SavedLogReport>) : ArchiveLoad
}

private sealed interface ArchiveDestination {
    data object Reports : ArchiveDestination
    data class Preview(val report: SavedLogReport, val json: String) : ArchiveDestination
}

private enum class ArchiveFilter { All, WithErrors, NoErrors }
private enum class ArchiveFeedback { Idle, Empty, NoErrors, SaveFailed, SaveUnconfirmed, DeleteFailed, ShareFailed }

@Composable
private fun SavedLogsContent(
    mothlight: Mothlight,
    archive: SavedLogs,
    nowMillis: () -> Long,
    onShare: suspend (report: SavedLogReport, exportedJson: String) -> Unit,
    modifier: Modifier,
) {
    val live by mothlight.logs.items.collectAsState()
    val actions = rememberCoroutineScope()
    var load by remember(archive) { mutableStateOf<ArchiveLoad>(ArchiveLoad.Loading) }
    var destination by remember(archive) { mutableStateOf<ArchiveDestination>(ArchiveDestination.Reports) }
    var filter by remember(archive) { mutableStateOf(ArchiveFilter.All) }
    var includeText by remember(archive) { mutableStateOf(false) }
    var confirmDelete by remember(archive) { mutableStateOf(false) }
    var feedback by remember(archive) { mutableStateOf(ArchiveFeedback.Idle) }
    var busy by remember(archive) { mutableStateOf(false) }

    suspend fun readArchive(): ArchiveLoad {
        val result = try {
            ArchiveLoad.Ready(archive.list())
        } catch (_: Exception) {
            ArchiveLoad.Failed
        }
        // Host storage can cancel its own read without cancelling this screen's caller.
        currentCoroutineContext().ensureActive()
        return result
    }

    suspend fun reload() { load = readArchive() }

    fun perform(onFailure: ArchiveFeedback, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        feedback = ArchiveFeedback.Idle
        actions.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                feedback = onFailure
            } finally {
                busy = false
            }
        }
    }

    fun refresh() = perform(ArchiveFeedback.Idle) {
        load = ArchiveLoad.Loading
        reload()
    }

    fun save(scope: SavedLogScope) = perform(ArchiveFeedback.SaveFailed) {
        val content = if (includeText) SavedLogContent.IncludeText else SavedLogContent.MetadataOnly
        when (val capture = prepareSavedLogReport(mothlight.logs.items.value, scope, content, nowMillis())) {
            SavedLogCapture.Empty -> feedback = ArchiveFeedback.Empty
            SavedLogCapture.NoErrors -> feedback = ArchiveFeedback.NoErrors
            is SavedLogCapture.Ready -> {
                val report = capture.report
                val preview = ArchiveDestination.Preview(report, report.exportJson())
                try {
                    archive.save(report)
                } catch (_: CancellationException) {
                    // The write may have committed before storage cancelled its own result.
                    currentCoroutineContext().ensureActive()
                    includeText = false
                    val checked = readArchive()
                    if (checked is ArchiveLoad.Ready) {
                        load = checked
                        if (report in checked.reports) {
                            destination = preview
                            return@perform
                        }
                    }
                    feedback = ArchiveFeedback.SaveUnconfirmed
                    return@perform
                }
                currentCoroutineContext().ensureActive()
                includeText = false
                destination = preview
                reload()
            }
        }
    }

    LaunchedEffect(archive) { reload() }
    Column(modifier.testTag("saved-logs"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val message = feedback
        if (message != ArchiveFeedback.Idle) {
            Text(stringResource(message.label()), Modifier.testTag("saved-logs-feedback"), style = MaterialTheme.typography.bodySmall)
        }
        if (message == ArchiveFeedback.SaveUnconfirmed) {
            TextButton(
                onClick = ::refresh,
                enabled = !busy,
                modifier = Modifier.testTag("saved-logs-refresh"),
            ) { Text(stringResource(Res.string.saved_logs_refresh)) }
        }
        when (val shown = destination) {
            ArchiveDestination.Reports -> SavedReports(
                load = load,
                liveCount = live.size,
                hasLiveErrors = live.any { it.level == LogLevel.ERROR },
                busy = busy,
                includeText = includeText,
                onIncludeText = { includeText = !includeText },
                onSave = ::save,
                filter = filter,
                onFilter = { filter = it },
                onOpen = { report ->
                    feedback = ArchiveFeedback.Idle
                    destination = ArchiveDestination.Preview(report, report.exportJson())
                },
                onRetry = ::refresh,
                modifier = Modifier.weight(1f),
            )
            is ArchiveDestination.Preview -> {
                SavedReportPreview(
                    preview = shown,
                    busy = busy,
                    onBack = { feedback = ArchiveFeedback.Idle; destination = ArchiveDestination.Reports },
                    onShare = { perform(ArchiveFeedback.ShareFailed) { onShare(shown.report, shown.json) } },
                    onDelete = { confirmDelete = true },
                    modifier = Modifier.weight(1f),
                )
                if (confirmDelete) {
                    AlertDialog(
                        onDismissRequest = { confirmDelete = false },
                        title = { Text(stringResource(Res.string.saved_logs_delete)) },
                        text = { Text(stringResource(Res.string.saved_logs_delete_confirm)) },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    confirmDelete = false
                                    perform(ArchiveFeedback.DeleteFailed) {
                                        archive.delete(shown.report.id)
                                        destination = ArchiveDestination.Reports
                                        reload()
                                    }
                                },
                                modifier = Modifier.testTag("saved-logs-confirm-delete"),
                            ) { Text(stringResource(Res.string.saved_logs_delete)) }
                        },
                        dismissButton = {
                            TextButton(onClick = { confirmDelete = false }) {
                                Text(stringResource(Res.string.saved_logs_cancel))
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SavedReports(
    load: ArchiveLoad,
    liveCount: Int,
    hasLiveErrors: Boolean,
    busy: Boolean,
    includeText: Boolean,
    onIncludeText: () -> Unit,
    onSave: (SavedLogScope) -> Unit,
    filter: ArchiveFilter,
    onFilter: (ArchiveFilter) -> Unit,
    onOpen: (SavedLogReport) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier,
) {
    LazyColumn(modifier.fillMaxWidth().testTag("saved-logs-list"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text(stringResource(Res.string.saved_logs_capture_title), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(Res.string.saved_logs_live_count, liveCount.toString()), style = MaterialTheme.typography.bodySmall)
            FilterChip(
                selected = includeText,
                enabled = !busy,
                onClick = onIncludeText,
                modifier = Modifier.testTag("saved-logs-include-text"),
                label = { Text(stringResource(Res.string.saved_logs_include_text)) },
            )
            Text(stringResource(Res.string.saved_logs_message_warning), style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(
                    enabled = liveCount > 0 && !busy && load != ArchiveLoad.Loading,
                    onClick = { onSave(SavedLogScope.Current) },
                    modifier = Modifier.testTag("saved-logs-save-current"),
                ) { Text(stringResource(Res.string.saved_logs_save_current)) }
                OutlinedButton(
                    enabled = hasLiveErrors && !busy && load != ArchiveLoad.Loading,
                    onClick = { onSave(SavedLogScope.LastError) },
                    modifier = Modifier.testTag("saved-logs-save-error"),
                ) { Text(stringResource(Res.string.saved_logs_save_error)) }
            }
        }
        item {
            HorizontalDivider()
            Text(stringResource(Res.string.saved_logs_archive), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (option in ArchiveFilter.entries) {
                    FilterChip(
                        selected = filter == option,
                        onClick = { onFilter(option) },
                        modifier = Modifier.testTag("saved-logs-filter-${option.name}"),
                        label = { Text(stringResource(option.label())) },
                    )
                }
            }
        }
        when (load) {
            ArchiveLoad.Loading -> item { Text(stringResource(Res.string.loading)) }
            ArchiveLoad.Failed -> item {
                Text(stringResource(Res.string.saved_logs_load_failed))
                TextButton(onClick = onRetry, enabled = !busy) { Text(stringResource(Res.string.saved_logs_retry)) }
            }
            is ArchiveLoad.Ready -> {
                val rows = load.reports.filter { report ->
                    when (filter) {
                        ArchiveFilter.All -> true
                        ArchiveFilter.WithErrors -> report.errorCount > 0
                        ArchiveFilter.NoErrors -> report.errorCount == 0
                    }
                }
                if (rows.isEmpty()) item {
                    Text(stringResource(if (load.reports.isEmpty()) Res.string.saved_logs_empty else Res.string.saved_logs_no_matches))
                }
                items(rows, key = { it.id }) { report ->
                    Column(
                        Modifier.fillMaxWidth().testTag("saved-logs-report:${report.id}")
                            .clickable(enabled = !busy) { onOpen(report) }.padding(vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        SavedReportSummary(report)
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun SavedReportSummary(report: SavedLogReport) {
    val hasErrors = report.errorCount > 0
    Text(
        stringResource(if (hasErrors) Res.string.saved_logs_with_errors else Res.string.saved_logs_no_errors),
        modifier = Modifier.testTag("saved-logs-status:${report.id}"),
        color = if (hasErrors) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        style = MaterialTheme.typography.titleSmall,
    )
    val time = Instant.fromEpochMilliseconds(report.createdAtMillis).toString().replace('T', ' ').removeSuffix("Z")
    Text(
        stringResource(Res.string.saved_logs_time, time),
        style = MaterialTheme.typography.bodySmall,
    )
    Text(
        stringResource(Res.string.saved_logs_counts, report.rows.size.toString(), report.errorCount.toString()),
        style = MaterialTheme.typography.bodySmall,
    )
    if (report.truncated) Text(stringResource(Res.string.saved_logs_truncated), style = MaterialTheme.typography.bodySmall)
    val scope = stringResource(when (report.scope) {
        SavedLogScope.Current -> Res.string.saved_logs_scope_current
        SavedLogScope.LastError -> Res.string.saved_logs_scope_error
    })
    val content = stringResource(when (report.content) {
        SavedLogContent.MetadataOnly -> Res.string.saved_logs_metadata_only
        SavedLogContent.IncludeText -> Res.string.saved_logs_messages_included
    })
    Text(stringResource(Res.string.saved_logs_scope_format, scope, content), style = MaterialTheme.typography.labelMedium)
}

@Composable
private fun SavedReportPreview(
    preview: ArchiveDestination.Preview,
    busy: Boolean,
    onBack: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier,
) {
    Column(modifier.testTag("saved-logs-preview"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TextButton(onClick = onBack, enabled = !busy, modifier = Modifier.testTag("saved-logs-back")) {
                Text(stringResource(Res.string.saved_logs_back))
            }
            Button(onClick = onShare, enabled = !busy, modifier = Modifier.testTag("saved-logs-share")) {
                Text(stringResource(Res.string.saved_logs_share))
            }
            TextButton(onClick = onDelete, enabled = !busy, modifier = Modifier.testTag("saved-logs-delete")) {
                Text(stringResource(Res.string.saved_logs_delete))
            }
        }
        SavedReportSummary(preview.report)
        HorizontalDivider()
        Text(stringResource(Res.string.saved_logs_preview_title), style = MaterialTheme.typography.titleSmall)
        val lines = remember(preview.json) { preview.json.lines() }
        SelectionContainer(Modifier.fillMaxWidth().weight(1f)) {
            LazyColumn(Modifier.fillMaxSize().testTag("saved-logs-preview-json")) {
                items(lines) { line ->
                    Text(line, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                }
            }
        }
    }
}

private fun ArchiveFilter.label() = when (this) {
    ArchiveFilter.All -> Res.string.saved_logs_filter_all
    ArchiveFilter.WithErrors -> Res.string.saved_logs_with_errors
    ArchiveFilter.NoErrors -> Res.string.saved_logs_no_errors
}

private fun ArchiveFeedback.label() = when (this) {
    ArchiveFeedback.Idle -> Res.string.saved_logs
    ArchiveFeedback.Empty -> Res.string.saved_logs_no_live_logs
    ArchiveFeedback.NoErrors -> Res.string.saved_logs_no_live_errors
    ArchiveFeedback.SaveFailed -> Res.string.saved_logs_save_failed
    ArchiveFeedback.SaveUnconfirmed -> Res.string.saved_logs_save_unconfirmed
    ArchiveFeedback.DeleteFailed -> Res.string.saved_logs_delete_failed
    ArchiveFeedback.ShareFailed -> Res.string.saved_logs_share_failed
}
