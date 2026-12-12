package io.github.mothlight

import kotlinx.serialization.json.*

/** A static, non-sensitive identifier for equivalent runs of one workflow. */
sealed interface ReportWorkflow {
    data object Unspecified : ReportWorkflow
    data class Key(val value: String) : ReportWorkflow {
        init { OperationStepKey.Checkpoint(value) }
    }
}

data class ImportedCheckpoint(val key: OperationStepKey.Checkpoint, val step: ImportedReportStep)

/**
 * Explicit comparison export. Includes workflow/checkpoint identifiers, but never
 * labels or payloads. Normal exports still omit these identifiers.
 */
fun OperationSnapshot.exportComparableReport(workflow: ReportWorkflow.Key): String {
    val operation = Json.parseToJsonElement(exportReport()).jsonObject
    val report = buildJsonObject {
        put("format", "mothlight.operation-comparison/1")
        put("operation", operation)
        put("workflow", workflow.value)
        putJsonArray("checkpoints") {
            steps.takeLast(128).forEach { step ->
                val key = step.key
                if (key is OperationStepKey.Checkpoint) addJsonObject {
                    put("sequence", step.sequence)
                    put("key", key.value)
                }
            }
        }
    }
    return comparisonJson.encodeToString(JsonObject.serializer(), report)
}

enum class ReportComparisonError { MissingKeys, DifferentWorkflow, NoSharedCheckpoints }
data class ImportedCheckpointDifference(
    val key: OperationStepKey.Checkpoint,
    val baseline: ImportedReportStep,
    val compared: ImportedReportStep,
)

sealed interface ImportedReportComparison {
    data class Unavailable(val reason: ReportComparisonError) : ImportedReportComparison
    data class Ready(
        val matched: Int,
        val differences: List<ImportedCheckpointDifference>,
        val partial: Boolean,
    ) : ImportedReportComparison
}

/** Matches only unique explicit keys in equivalent workflows, in baseline order. */
fun compareImportedReports(baseline: ImportedReport, compared: ImportedReport): ImportedReportComparison {
    if (baseline.workflow is ReportWorkflow.Unspecified || compared.workflow is ReportWorkflow.Unspecified ||
        baseline.checkpoints.isEmpty() || compared.checkpoints.isEmpty()
    ) return ImportedReportComparison.Unavailable(ReportComparisonError.MissingKeys)
    if (baseline.workflow != compared.workflow)
        return ImportedReportComparison.Unavailable(ReportComparisonError.DifferentWorkflow)
    val left = baseline.checkpoints.groupBy { it.key }
    val right = compared.checkpoints.groupBy { it.key }
    var matched = 0
    val differences = buildList {
        // groupBy preserves the first appearance of each key in the baseline.
        for ((key, group) in left) {
            if (group.size != 1) continue
            val candidates = right[key].orEmpty()
            if (candidates.size != 1) continue
            val original = group.single().step
            val other = candidates.single().step
            matched++
            if (original.outcome != other.outcome)
                add(ImportedCheckpointDifference(key, original, other))
        }
    }
    if (matched == 0) return ImportedReportComparison.Unavailable(ReportComparisonError.NoSharedCheckpoints)
    val partial = baseline.omittedSteps > 0 || compared.omittedSteps > 0 ||
        matched < baseline.checkpoints.size || matched < compared.checkpoints.size
    return ImportedReportComparison.Ready(matched, differences, partial)
}

private val comparisonJson = Json { prettyPrint = true }
