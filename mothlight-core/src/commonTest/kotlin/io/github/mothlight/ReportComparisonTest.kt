package io.github.mothlight

import kotlin.test.*

class ReportComparisonTest {
    private val workflow = ReportWorkflow.Key("reader.refresh")
    private val fetch = OperationStepKey.Checkpoint("reader.refresh.fetch")
    private val decode = OperationStepKey.Checkpoint("reader.refresh.decode")
    private val cache = OperationStepKey.Checkpoint("reader.refresh.cache")

    @Test fun followsBaselineOrderInsteadOfIdsLabelsOrSequencePositions() {
        val baseline = report(workflow, fetch to OperationStepOutcome.Succeeded, decode to OperationStepOutcome.Succeeded,
            cache to OperationStepOutcome.Succeeded)
        val failed = report(workflow, decode to OperationStepOutcome.Failed, fetch to OperationStepOutcome.Failed,
            cache to OperationStepOutcome.Succeeded)
        val result = assertIs<ImportedReportComparison.Ready>(compareImportedReports(baseline, failed))
        assertEquals(3, result.matched)
        assertEquals(listOf(fetch, decode), result.differences.map { it.key })
        assertEquals(2L, result.differences.first().compared.sequence)
        assertFalse(result.partial)
        assertTrue(failed.steps.all { it.label.isEmpty() })
    }

    @Test fun oldReportsAndOtherWorkflowAreNotPaired() {
        val baseline = report(workflow, fetch to OperationStepOutcome.Succeeded)
        val other = report(ReportWorkflow.Key("avatar.refresh"), fetch to OperationStepOutcome.Failed)
        assertEquals(ImportedReportComparison.Unavailable(ReportComparisonError.DifferentWorkflow),
            compareImportedReports(baseline, other))
        val timeline = OperationTimeline().apply { begin("reader").succeed() }
        val legacy = imported(timeline.operations.value.single().exportReport())
        assertEquals(ImportedReportComparison.Unavailable(ReportComparisonError.MissingKeys),
            compareImportedReports(baseline, legacy))
    }

    @Test fun duplicateAndUnpairedKeysAreNotGuessed() {
        val baseline = report(workflow, fetch to OperationStepOutcome.Started, fetch to OperationStepOutcome.Succeeded,
            cache to OperationStepOutcome.Succeeded)
        val failed = report(workflow, fetch to OperationStepOutcome.Failed, cache to OperationStepOutcome.Succeeded)
        val result = assertIs<ImportedReportComparison.Ready>(compareImportedReports(baseline, failed))
        assertEquals(1, result.matched)
        assertTrue(result.partial)
        assertTrue(result.differences.isEmpty())
        val unrelatedKeys = report(workflow, decode to OperationStepOutcome.Failed)
        assertEquals(ImportedReportComparison.Unavailable(ReportComparisonError.NoSharedCheckpoints),
            compareImportedReports(baseline, unrelatedKeys))
    }

    @Test fun rejectsDanglingOrRepeatedSequenceLinks() {
        val timeline = OperationTimeline()
        val handle = timeline.begin("private label")
        handle.checkpoint(fetch, "secret result", OperationStepOutcome.Succeeded)
        handle.succeed()
        val raw = timeline.operations.value.single().exportComparableReport(workflow)
        assertFalse("private label" in raw || "secret result" in raw)
        val dangling = raw.replace("\"sequence\": 1,\n            \"key\"", "\"sequence\": 99,\n            \"key\"")
        assertNotEquals(raw, dangling)
        assertEquals(ReportImport.Rejected(ReportImportError.Invalid), importMothlightReport(dangling.encodeToByteArray()))
        val item = raw.substringAfter("\"checkpoints\": [").substringBeforeLast("]").trim()
        val repeated = raw.replace(item, "$item, $item")
        assertNotEquals(raw, repeated)
        assertEquals(ReportImport.Rejected(ReportImportError.Invalid), importMothlightReport(repeated.encodeToByteArray()))
    }

    @Test fun anExplicitWorkflowWithoutCheckpointsStillHasMissingKeys() {
        val keyed = report(workflow, fetch to OperationStepOutcome.Succeeded)
        val unkeyed = report(workflow)
        val missing = ImportedReportComparison.Unavailable(ReportComparisonError.MissingKeys)

        assertEquals(workflow, unkeyed.workflow)
        assertTrue(unkeyed.checkpoints.isEmpty())
        assertEquals(missing, compareImportedReports(keyed, unkeyed))
        assertEquals(missing, compareImportedReports(unkeyed, keyed))
    }

    @Test fun aCheckpointPresentOnlyInTheComparedReportMakesTheComparisonPartial() {
        val baseline = report(workflow, fetch to OperationStepOutcome.Succeeded)
        val compared = report(workflow, fetch to OperationStepOutcome.Succeeded,
            cache to OperationStepOutcome.Succeeded)

        assertEquals(ImportedReportComparison.Ready(matched = 1, differences = emptyList(), partial = true),
            compareImportedReports(baseline, compared))
        assertEquals(ImportedReportComparison.Ready(matched = 1, differences = emptyList(), partial = true),
            compareImportedReports(compared, baseline))
    }

    private fun report(workflow: ReportWorkflow.Key, vararg steps: Pair<OperationStepKey.Checkpoint, OperationStepOutcome>): ImportedReport {
        val timeline = OperationTimeline()
        val handle = timeline.begin("private label")
        steps.forEach { (key, outcome) -> handle.checkpoint(key, "private detail", outcome) }
        handle.succeed()
        return imported(timeline.operations.value.single().exportComparableReport(workflow))
    }

    private fun imported(raw: String): ImportedReport =
        assertIs<ReportImport.Opened>(importMothlightReport(raw.encodeToByteArray())).report
}
