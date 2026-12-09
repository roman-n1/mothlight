package io.github.mothlight

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class OperationComparisonTest {
    @Test fun comparesExplicitKeysInBaselineOrderNotLabelTimeOrPosition() {
        val clock = TestTimeSource()
        val timeline = OperationTimeline(timeSource = clock)
        val baseline = timeline.begin("Refresh")
        val failed = timeline.begin("Refresh")
        baseline.step("Repeated label", OperationStepOutcome.Started)
        baseline.checkpoint("fetch.result", "Repeated label", OperationStepOutcome.Succeeded)
        baseline.checkpoint("decode.result", "Repeated label", OperationStepOutcome.Succeeded)
        baseline.checkpoint("present.result", "Before state", OperationStepOutcome.Succeeded)
        baseline.succeed()

        clock += 1.seconds
        failed.checkpoint("decode.result", "Decode skipped", OperationStepOutcome.Skipped)
        failed.checkpoint("present.result", "After state", OperationStepOutcome.Succeeded)
        failed.step("Repeated label", OperationStepOutcome.Failed)
        failed.checkpoint("fetch.result", "HTTP timed out", OperationStepOutcome.Failed)
        failed.fail()

        val result = compareOperationCheckpoints(timeline.operations.value[0], timeline.operations.value[1])
        assertEquals(3, result.matchedCheckpointCount)
        assertFalse(result.hasDroppedSteps)
        assertEquals(listOf("fetch.result", "decode.result"), result.differences.map { it.key.value })
        val first = result.differences.first()
        assertEquals("Repeated label", first.baseline.label)
        assertEquals("HTTP timed out", first.compared.label)
        assertEquals(OperationStepOutcome.Succeeded, first.baseline.outcome)
        assertEquals(OperationStepOutcome.Failed, first.compared.outcome)
    }

    @Test fun unmatchedAndAmbiguousKeysDoNotBecomeDifferences() {
        val timeline = OperationTimeline()
        val baseline = timeline.begin("Refresh")
        baseline.checkpoint("duplicated-left", "Send", OperationStepOutcome.Started)
        baseline.checkpoint("duplicated-left", "Send", OperationStepOutcome.Succeeded)
        baseline.checkpoint("duplicated-right", "Read", OperationStepOutcome.Succeeded)
        baseline.checkpoint("left-only", "Store", OperationStepOutcome.Succeeded)
        baseline.step("Same label", OperationStepOutcome.Succeeded)
        baseline.succeed()
        val failed = timeline.begin("Refresh")
        failed.checkpoint("duplicated-left", "Send", OperationStepOutcome.Failed)
        failed.checkpoint("duplicated-right", "Read", OperationStepOutcome.Started)
        failed.checkpoint("duplicated-right", "Read", OperationStepOutcome.Failed)
        failed.checkpoint("right-only", "Store", OperationStepOutcome.Failed)
        failed.step("Same label", OperationStepOutcome.Failed)
        failed.fail()

        val result = compareOperationCheckpoints(timeline.operations.value[0], timeline.operations.value[1])
        assertEquals(0, result.matchedCheckpointCount)
        assertTrue(result.differences.isEmpty())
    }

    @Test fun reportsPartialHistoryAndDoesNotCompareDroppedSteps() {
        val timeline = OperationTimeline(stepCapacity = 1)
        val baseline = timeline.begin("Refresh")
        baseline.checkpoint("fetch", "Fetch", OperationStepOutcome.Succeeded)
        baseline.checkpoint("read", "Read", OperationStepOutcome.Succeeded)
        baseline.succeed()
        val failed = timeline.begin("Refresh")
        failed.checkpoint("fetch", "Fetch", OperationStepOutcome.Failed)
        failed.checkpoint("read", "Read", OperationStepOutcome.Succeeded)
        failed.fail()

        val result = compareOperationCheckpoints(timeline.operations.value[0], timeline.operations.value[1])
        assertEquals(1, result.matchedCheckpointCount)
        assertTrue(result.hasDroppedSteps)
        assertTrue(result.differences.isEmpty())
    }

    @Test fun stableKeysAreBoundedAndNotSerializedInOperationReports() {
        val timeline = OperationTimeline()
        val operation = timeline.begin("Refresh")
        for (invalid in listOf("", "a".repeat(81), "query?token=value", "ключ")) {
            assertFailsWith<IllegalArgumentException> {
                operation.checkpoint(invalid, "Fetch", OperationStepOutcome.Started)
            }
        }
        operation.checkpoint("fetch.result:attempt_2", "Fetch result", OperationStepOutcome.Failed)
        operation.fail()
        val snapshot = timeline.operations.value.single()
        assertEquals(1, snapshot.steps.size)
        assertFalse(snapshot.exportReport(OperationReportLabels.Include).contains("fetch.result:attempt_2"))
    }
}
