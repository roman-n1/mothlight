package io.github.mothlight

import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource

class OperationTimelineTest {
    @Test fun interleavedRefreshesKeepTheirOwnCacheOutcomeAndMonotonicTime() {
        val clock = TestTimeSource()
        val timeline = OperationTimeline(timeSource = clock)
        var cache = "last good rows"
        val failed = timeline.begin("Refresh feed")
        failed.step("HTTP request", OperationStepOutcome.Started)
        clock += 10.milliseconds
        val completed = timeline.begin("Refresh feed")
        completed.step("HTTP request", OperationStepOutcome.Started)

        clock += 20.milliseconds
        failed.step("HTTP request", OperationStepOutcome.Failed)
        failed.step("Cache retained", OperationStepOutcome.Skipped)
        failed.fail()
        assertEquals("last good rows", cache)

        clock += 15.milliseconds
        completed.step("HTTP request", OperationStepOutcome.Succeeded)
        cache = "fresh rows"
        completed.step("Cache written", OperationStepOutcome.Succeeded)
        completed.succeed()
        failed.succeed()
        assertEquals("fresh rows", cache)

        val rows = timeline.operations.value
        assertEquals(listOf(failed.id, completed.id), rows.map { it.id })
        assertEquals(listOf(OperationStatus.Failed, OperationStatus.Succeeded), rows.map { it.status })
        assertEquals(listOf(30L, 35L), rows.map { it.elapsedMillis })
        assertEquals(listOf("HTTP request", "HTTP request", "Cache retained"), rows.first().steps.map { it.label })
        assertEquals(listOf("HTTP request", "HTTP request", "Cache written"), rows.last().steps.map { it.label })
        assertEquals(listOf(0L, 30L, 30L), rows.first().steps.map { it.elapsedMillis })
        assertEquals(listOf(0L, 35L, 35L), rows.last().steps.map { it.elapsedMillis })
    }

    @Test fun capsHistoriesAndExpiredHandlesCannotReviveRecords() {
        val clock = TestTimeSource()
        val timeline = OperationTimeline(capacity = 2, stepCapacity = 2, timeSource = clock)
        val evicted = timeline.begin("first")
        val running = timeline.begin("x".repeat(300))
        val cancelled = timeline.begin("third")
        repeat(5) { index ->
            clock += 2.milliseconds
            running.step("step $index", OperationStepOutcome.Started)
        }
        cancelled.cancel()
        cancelled.succeed()
        cancelled.step("after terminal", OperationStepOutcome.Succeeded)
        evicted.fail()
        assertEquals(listOf(running.id, cancelled.id), timeline.operations.value.map { it.id })
        assertEquals(120, timeline.operations.value.first().label.length)
        assertEquals(listOf(4L, 5L), timeline.operations.value.first().steps.map { it.sequence })
        assertEquals(3L, timeline.operations.value.first().droppedStepCount)
        assertEquals(OperationStatus.Cancelled, timeline.operations.value.last().status)
        assertTrue(timeline.operations.value.last().steps.isEmpty())

        timeline.clear()
        running.cancel()
        assertTrue(timeline.operations.value.isEmpty())
        assertTrue(timeline.begin("new").id.value > cancelled.id.value)
    }
}
