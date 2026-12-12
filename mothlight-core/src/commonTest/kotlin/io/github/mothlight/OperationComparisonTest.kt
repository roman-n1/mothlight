package io.github.mothlight

import kotlinx.coroutines.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class OperationComparisonTest {
    private val fetchResult = OperationStepKey.Checkpoint("fetch.result")
    private val decodeResult = OperationStepKey.Checkpoint("decode.result")
    private val presentResult = OperationStepKey.Checkpoint("present.result")
    private val duplicatedLeft = OperationStepKey.Checkpoint("duplicated-left")
    private val duplicatedRight = OperationStepKey.Checkpoint("duplicated-right")
    private val leftOnly = OperationStepKey.Checkpoint("left-only")
    private val rightOnly = OperationStepKey.Checkpoint("right-only")
    private val fetch = OperationStepKey.Checkpoint("fetch")
    private val read = OperationStepKey.Checkpoint("read")
    private val fetchResultAttempt2 = OperationStepKey.Checkpoint("fetch.result:attempt_2")

    @Test fun comparesExplicitKeysInBaselineOrderNotLabelTimeOrPosition() {
        val clock = TestTimeSource()
        val timeline = OperationTimeline(timeSource = clock)
        val baseline = timeline.begin("Refresh")
        val failed = timeline.begin("Refresh")
        baseline.step("Repeated label", OperationStepOutcome.Started)
        baseline.checkpoint(fetchResult, "Repeated label", OperationStepOutcome.Succeeded)
        baseline.checkpoint(decodeResult, "Repeated label", OperationStepOutcome.Succeeded)
        baseline.checkpoint(presentResult, "Before state", OperationStepOutcome.Succeeded)
        baseline.succeed()

        clock += 1.seconds
        failed.checkpoint(decodeResult, "Decode skipped", OperationStepOutcome.Skipped)
        failed.checkpoint(presentResult, "After state", OperationStepOutcome.Succeeded)
        failed.step("Repeated label", OperationStepOutcome.Failed)
        failed.checkpoint(fetchResult, "HTTP timed out", OperationStepOutcome.Failed)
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
        baseline.checkpoint(duplicatedLeft, "Send", OperationStepOutcome.Started)
        baseline.checkpoint(duplicatedLeft, "Send", OperationStepOutcome.Succeeded)
        baseline.checkpoint(duplicatedRight, "Read", OperationStepOutcome.Succeeded)
        baseline.checkpoint(leftOnly, "Store", OperationStepOutcome.Succeeded)
        baseline.step("Same label", OperationStepOutcome.Succeeded)
        baseline.succeed()
        val failed = timeline.begin("Refresh")
        failed.checkpoint(duplicatedLeft, "Send", OperationStepOutcome.Failed)
        failed.checkpoint(duplicatedRight, "Read", OperationStepOutcome.Started)
        failed.checkpoint(duplicatedRight, "Read", OperationStepOutcome.Failed)
        failed.checkpoint(rightOnly, "Store", OperationStepOutcome.Failed)
        failed.step("Same label", OperationStepOutcome.Failed)
        failed.fail()

        val result = compareOperationCheckpoints(timeline.operations.value[0], timeline.operations.value[1])
        assertEquals(0, result.matchedCheckpointCount)
        assertTrue(result.differences.isEmpty())
    }

    @Test fun reportsPartialHistoryAndDoesNotCompareDroppedSteps() {
        val timeline = OperationTimeline(stepCapacity = 1)
        val baseline = timeline.begin("Refresh")
        baseline.checkpoint(fetch, "Fetch", OperationStepOutcome.Succeeded)
        baseline.checkpoint(read, "Read", OperationStepOutcome.Succeeded)
        baseline.succeed()
        val failed = timeline.begin("Refresh")
        failed.checkpoint(fetch, "Fetch", OperationStepOutcome.Failed)
        failed.checkpoint(read, "Read", OperationStepOutcome.Succeeded)
        failed.fail()

        val result = compareOperationCheckpoints(timeline.operations.value[0], timeline.operations.value[1])
        assertEquals(1, result.matchedCheckpointCount)
        assertTrue(result.hasDroppedSteps)
        assertTrue(result.differences.isEmpty())
    }

    @Test fun recognizesDroppedStepsWhenOnlyTheComparedRunLostHistory() {
        val timeline = OperationTimeline(stepCapacity = 1)
        val baseline = timeline.begin("Refresh")
        baseline.checkpoint(read, "Read", OperationStepOutcome.Succeeded)
        baseline.succeed()
        val compared = timeline.begin("Refresh")
        compared.checkpoint(fetch, "Fetch", OperationStepOutcome.Succeeded)
        compared.checkpoint(read, "Read", OperationStepOutcome.Failed)
        compared.fail()

        val a = timeline.operations.value.single { it.id == baseline.id }
        val b = timeline.operations.value.single { it.id == compared.id }
        val result = compareOperationCheckpoints(a, b)
        assertTrue(result.hasDroppedSteps)
        assertEquals(1, result.matchedCheckpointCount)
        assertEquals(read, result.differences.single().key)
    }

    @Test fun stableKeysAreBoundedAndNotSerializedInOperationReports() {
        for (invalid in listOf("", "a".repeat(81), "fetch result", "query?token=value", "ключ")) {
            assertFailsWith<IllegalArgumentException> { OperationStepKey.Checkpoint(invalid) }
        }
        val timeline = OperationTimeline()
        val operation = timeline.begin("Refresh")
        operation.checkpoint(fetchResultAttempt2, "Fetch result", OperationStepOutcome.Failed)
        operation.fail()
        val snapshot = timeline.operations.value.single()
        assertEquals(1, snapshot.steps.size)
        assertFalse(snapshot.exportReport(OperationReportLabels.Include).contains("fetch.result:attempt_2"))
    }

    @Test fun predeclaredCheckpointPreservesHostResultFailureAndCancellation() {
        val timeline = OperationTimeline()
        fun refresh(fetch: () -> String): String {
            val operation = timeline.begin("Refresh")
            try {
                val result = fetch()
                operation.checkpoint(fetchResult, "Catalog received", OperationStepOutcome.Succeeded)
                operation.succeed()
                return result
            } catch (cancelled: CancellationException) {
                operation.checkpoint(fetchResult, "Fetch cancelled", OperationStepOutcome.Cancelled)
                operation.cancel()
                throw cancelled
            } catch (failure: Exception) {
                operation.checkpoint(fetchResult, "Fetch failed", OperationStepOutcome.Failed)
                operation.fail()
                throw failure
            }
        }

        val failure = IllegalStateException("Origin failed")
        val cancellation = CancellationException("Host cancelled")
        assertEquals("catalog", refresh { "catalog" })
        assertSame(failure, assertFailsWith<IllegalStateException> { refresh { throw failure } })
        assertSame(cancellation, assertFailsWith<CancellationException> { refresh { throw cancellation } })
        val runs = timeline.operations.value
        assertEquals(listOf(OperationStatus.Succeeded, OperationStatus.Failed, OperationStatus.Cancelled), runs.map { it.status })
        assertEquals(List(3) { fetchResult }, runs.map { it.steps.single().key })
    }
}
