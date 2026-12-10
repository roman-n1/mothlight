package io.github.mothlight.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.mothlight.*
import io.github.mothlight.compose.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** Opt-in host diagnostics; no operation is observed unless its handle is explicitly used. */
fun operationTimelineTool(timeline: OperationTimeline, id: String = "operations"): MothlightTool =
    operationTool(timeline, id, OperationSharing.Unavailable)

/** Offers an explicit preview and passes exactly the reviewed JSON to the host on confirmation. */
fun operationTimelineTool(
    timeline: OperationTimeline,
    onShare: (String) -> Unit,
    id: String = "operations",
): MothlightTool = operationTool(timeline, id, OperationSharing.Host(onShare))

/**
 * Enables a comparison export only for operations the host classifies explicitly.
 * The person still chooses whether to include the static identifiers.
 */
fun comparableOperationTimelineTool(
    timeline: OperationTimeline,
    workflowFor: (OperationSnapshot) -> ReportWorkflow,
    onShare: (String) -> Unit,
    id: String = "operations",
): MothlightTool = operationTool(timeline, id, OperationSharing.Host(onShare, workflowFor))

private sealed interface OperationSharing {
    data object Unavailable : OperationSharing
    data class Host(
        val share: (String) -> Unit,
        val workflowFor: (OperationSnapshot) -> ReportWorkflow = { ReportWorkflow.Unspecified },
    ) : OperationSharing
}

private fun operationTool(timeline: OperationTimeline, id: String, sharing: OperationSharing): MothlightTool =
    MothlightTool(id, { stringResource(Res.string.operation_timeline_title) }) { modifier ->
        OperationTimelineContent(timeline, sharing, modifier)
    }

private sealed interface OperationTimelineDestination {
    data object List : OperationTimelineDestination
    data class Details(val id: OperationId) : OperationTimelineDestination
    data class PickBaseline(val failed: OperationId) : OperationTimelineDestination
    data class Compare(val baseline: OperationId, val failed: OperationId) : OperationTimelineDestination
}

@Composable
private fun OperationTimelineContent(timeline: OperationTimeline, sharing: OperationSharing, modifier: Modifier) {
    val operations by timeline.operations.collectAsState()
    var destination by remember(timeline) {
        mutableStateOf<OperationTimelineDestination>(OperationTimelineDestination.List)
    }
    val baselines = operations.filter { it.status == OperationStatus.Succeeded && it.hasCheckpoints() }
    when (val current = destination) {
        OperationTimelineDestination.List -> Unit
        is OperationTimelineDestination.Details -> {
            val index = operations.indexOfFirst { it.id == current.id }
            if (index >= 0) {
                val operation = operations[index]
                val canCompare = operation.status == OperationStatus.Failed &&
                    operation.hasCheckpoints() && baselines.isNotEmpty()
                OperationDetails(
                    operation, timeline, sharing, modifier,
                    canCompare = canCompare,
                    onBack = { destination = OperationTimelineDestination.List },
                    onCompare = { destination = OperationTimelineDestination.PickBaseline(operation.id) },
                )
                return
            }
        }
        is OperationTimelineDestination.PickBaseline -> {
            if (baselines.isNotEmpty() && operations.any { it.id == current.failed }) {
                OperationList(
                    baselines, timeline, modifier, OperationListMode.BaselinePicker {
                        destination = OperationTimelineDestination.Details(current.failed)
                    },
                    onSelect = { destination = OperationTimelineDestination.Compare(it, current.failed) },
                )
                return
            }
        }
        is OperationTimelineDestination.Compare -> {
            val baselineIndex = operations.indexOfFirst { it.id == current.baseline }
            val failedIndex = operations.indexOfFirst { it.id == current.failed }
            if (baselineIndex >= 0 && failedIndex >= 0) {
                OperationComparisonContent(operations[baselineIndex], operations[failedIndex], modifier) {
                    destination = OperationTimelineDestination.PickBaseline(current.failed)
                }
                return
            }
        }
    }
    OperationList(
        operations, timeline, modifier, OperationListMode.History(timeline::clear),
        onSelect = { destination = OperationTimelineDestination.Details(it) },
    )
}

private fun OperationSnapshot.hasCheckpoints() = steps.any { it.key is OperationStepKey.Checkpoint }

private sealed interface OperationListMode {
    data class History(val clear: () -> Unit) : OperationListMode
    data class BaselinePicker(val back: () -> Unit) : OperationListMode
}

@Composable
private fun OperationList(
    operations: List<OperationSnapshot>,
    timeline: OperationTimeline,
    modifier: Modifier,
    mode: OperationListMode,
    onSelect: (OperationId) -> Unit,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (mode) {
            is OperationListMode.BaselinePicker -> {
                TextButton(onClick = mode.back, modifier = Modifier.testTag("operation-compare-back")) {
                    Text(stringResource(Res.string.previous))
                }
                Text(stringResource(Res.string.operation_compare_pick), style = MaterialTheme.typography.bodySmall)
            }
            is OperationListMode.History -> {
                Text(stringResource(Res.string.operation_timeline_hint), style = MaterialTheme.typography.bodySmall)
                if (operations.isEmpty()) {
                    Text(stringResource(Res.string.operation_timeline_empty))
                } else {
                    TextButton(onClick = mode.clear, modifier = Modifier.testTag("operation-clear")) {
                        Text(stringResource(Res.string.operation_timeline_clear))
                    }
                }
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("operation-list")) {
            items(operations.asReversed(), key = { it.id.value }) { operation ->
                Column(
                    Modifier.fillMaxWidth().testTag("operation-row:${operation.id.value}").clickable {
                        onSelect(operation.id)
                    }.padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    OperationSummary(operation)
                    OperationBudgetBadge(timeline, operation)
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun OperationComparisonContent(
    baseline: OperationSnapshot,
    failed: OperationSnapshot,
    modifier: Modifier,
    onBack: () -> Unit,
) {
    val comparison = remember(baseline, failed) { compareOperationCheckpoints(baseline, failed) }
    Column(modifier.testTag("operation-comparison")) {
        TextButton(onClick = onBack, modifier = Modifier.testTag("operation-compare-back")) {
            Text(stringResource(Res.string.previous))
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Text(stringResource(Res.string.operation_compare_title), style = MaterialTheme.typography.titleMedium)
                OperationSummary(baseline)
                OperationSummary(failed)
                if (comparison.hasDroppedSteps) Text(stringResource(Res.string.operation_compare_truncated))
                when {
                    comparison.matchedCheckpointCount == 0 -> Text(stringResource(Res.string.operation_compare_unmatched))
                    comparison.differences.isEmpty() -> Text(stringResource(Res.string.operation_compare_equal))
                    else -> Text(stringResource(Res.string.operation_compare_count, comparison.differences.size.toString()))
                }
            }
            itemsIndexed(comparison.differences, key = { _, difference -> difference.key.value }) { index, difference ->
                Column(Modifier.fillMaxWidth().testTag("operation-difference:${difference.key.value}")) {
                    if (index == 0) {
                        Text(stringResource(Res.string.operation_compare_first), style = MaterialTheme.typography.labelLarge)
                    }
                    Text(difference.key.value, style = MaterialTheme.typography.titleSmall)
                    CompareStep(Res.string.operation_compare_baseline_step, difference.baseline)
                    CompareStep(Res.string.operation_compare_failed_step, difference.compared)
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun CompareStep(format: StringResource, step: OperationStep) {
    Text(
        stringResource(
            format,
            step.label.ifBlank { stringResource(Res.string.operation_timeline_unnamed) },
            stringResource(step.outcome.label()),
        ),
    )
}

@Composable
private fun OperationSummary(operation: OperationSnapshot) {
    Text(
        stringResource(Res.string.operation_timeline_summary, operation.id.value.toString(),
            operation.label.ifBlank { stringResource(Res.string.operation_timeline_unnamed) }),
        style = MaterialTheme.typography.titleSmall,
    )
    Text(stringResource(operation.status.label()), style = MaterialTheme.typography.labelLarge)
}

@Composable
private fun OperationBudgetBadge(timeline: OperationTimeline, operation: OperationSnapshot) {
    if (operation.status != OperationStatus.Running) return
    val initial = remember(timeline, operation.id) { timeline.timeBudget(operation.id) }
    if (initial == OperationTimeBudget.NotActive) return
    val updates = remember(timeline, operation.id) { timeline.observeTimeBudget(operation.id) }
    val budget by updates.collectAsState(initial)
    when (val current = budget) {
        OperationTimeBudget.NotActive -> Unit
        is OperationTimeBudget.Within -> Text(
            stringResource(Res.string.operation_budget_expected, current.expected.toString()),
            Modifier.testTag("operation-budget-expected"),
            style = MaterialTheme.typography.bodySmall,
        )
        is OperationTimeBudget.Overdue -> Text(
            stringResource(Res.string.operation_budget_overdue, current.expected.toString()),
            Modifier.testTag("operation-budget-overdue"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun OperationDetails(
    operation: OperationSnapshot,
    timeline: OperationTimeline,
    sharing: OperationSharing,
    modifier: Modifier,
    canCompare: Boolean,
    onBack: () -> Unit,
    onCompare: () -> Unit,
) {
    Column(modifier.testTag("operation-details:${operation.id.value}"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = onBack, modifier = Modifier.testTag("operation-back")) {
            Text(stringResource(Res.string.previous))
        }
        OperationSummary(operation)
        OperationBudgetBadge(timeline, operation)
        if (canCompare) {
            TextButton(onClick = onCompare, modifier = Modifier.testTag("operation-compare-open")) {
                Text(stringResource(Res.string.operation_compare_open))
            }
        }
        if (sharing is OperationSharing.Host) {
            OperationReportButton(operation, sharing.share, sharing.workflowFor) {
                timeline.operations.value.any { it.id == operation.id }
            }
        }
        Text(
            stringResource(
                if (operation.status == OperationStatus.Running) Res.string.operation_timeline_latest
                else Res.string.operation_timeline_elapsed,
                operation.elapsedMillis.toString(),
            ),
            style = MaterialTheme.typography.bodySmall,
        )
        if (operation.droppedStepCount > 0) {
            Text(stringResource(Res.string.operation_timeline_more, operation.droppedStepCount.toString()),
                style = MaterialTheme.typography.bodySmall)
        }
        if (operation.steps.isEmpty()) Text(stringResource(Res.string.operation_timeline_no_steps))
        LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("operation-steps")) {
            items(operation.steps, key = { it.sequence }) { step ->
                Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(step.label.ifBlank { stringResource(Res.string.operation_timeline_unnamed) })
                    Text(
                        stringResource(Res.string.operation_timeline_step,
                            stringResource(step.outcome.label()), step.elapsedMillis.toString()),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                HorizontalDivider()
            }
        }
    }
}

private fun OperationStatus.label() = when (this) {
    OperationStatus.Running -> Res.string.operation_timeline_running
    OperationStatus.Succeeded -> Res.string.operation_timeline_succeeded
    OperationStatus.Failed -> Res.string.operation_timeline_failed
    OperationStatus.Cancelled -> Res.string.operation_timeline_cancelled
}

private fun OperationStepOutcome.label() = when (this) {
    OperationStepOutcome.Started -> Res.string.operation_timeline_started
    OperationStepOutcome.Succeeded -> Res.string.operation_timeline_succeeded
    OperationStepOutcome.Failed -> Res.string.operation_timeline_failed
    OperationStepOutcome.Skipped -> Res.string.operation_timeline_skipped
    OperationStepOutcome.Cancelled -> Res.string.operation_timeline_cancelled
}
