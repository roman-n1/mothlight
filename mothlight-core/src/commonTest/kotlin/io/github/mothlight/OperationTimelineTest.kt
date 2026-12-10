package io.github.mothlight

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.*
import kotlin.time.AbstractLongTimeSource
import kotlin.time.Duration
import kotlin.time.DurationUnit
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

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun crossesBudgetWithoutMilestonesThenFinishesNormally() = runTest {
        val clock = object : AbstractLongTimeSource(DurationUnit.MILLISECONDS) {
            override fun read(): Long = testScheduler.currentTime
        }
        val timeline = OperationTimeline(timeSource = clock)
        val expected = 200.milliseconds
        val operation = timeline.begin("Refresh feed", expectedDuration = expected)
        val observed = mutableListOf<OperationTimeBudget>()
        val observer = backgroundScope.launch { timeline.observeTimeBudget(operation.id).collect { observed.add(it) } }
        runCurrent()
        assertEquals(listOf<OperationTimeBudget>(OperationTimeBudget.Within(expected)), observed)
        advanceTimeBy(199)
        runCurrent()
        assertEquals(OperationTimeBudget.Within(expected), timeline.timeBudget(operation.id))
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(OperationTimeBudget.Within(expected), OperationTimeBudget.Overdue(expected)), observed)
        val stillRunning = timeline.operations.value.single()
        assertEquals(OperationStatus.Running, stillRunning.status)
        assertEquals(0L, stillRunning.elapsedMillis)
        assertTrue(stillRunning.steps.isEmpty())
        operation.succeed()
        runCurrent()
        assertEquals(OperationTimeBudget.NotActive, observed.last())
        assertEquals(OperationStatus.Succeeded, timeline.operations.value.single().status)
        assertEquals(200L, timeline.operations.value.single().elapsedMillis)
        observer.cancelAndJoin()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun untimedFinishedEvictedAndClearedOperationsDoNotScheduleBudgetWakes() = runTest {
        val clock = object : AbstractLongTimeSource(DurationUnit.MILLISECONDS) {
            override fun read(): Long = testScheduler.currentTime
        }
        val timeline = OperationTimeline(capacity = 2, timeSource = clock)
        val untimed = timeline.begin("Untimed")
        val untimedObserver = launch { timeline.observeTimeBudget(untimed.id).collect() }
        advanceUntilIdle()
        assertEquals(0L, testScheduler.currentTime)
        assertEquals(OperationTimeBudget.NotActive, timeline.timeBudget(untimed.id))

        val finished = timeline.begin("Finished before limit", 100.milliseconds)
        val evicted = timeline.begin("Old budget", 200.milliseconds)
        val clear = timeline.begin("Pending clear", 300.milliseconds)
        val updates = mutableMapOf<OperationId, OperationTimeBudget>()
        val collectors = listOf(evicted, clear).map { handle ->
            launch { timeline.observeTimeBudget(handle.id).collect { updates[handle.id] = it } }
        }
        runCurrent()
        assertEquals(OperationTimeBudget.Within(200.milliseconds), updates[evicted.id])
        assertEquals(OperationTimeBudget.Within(300.milliseconds), updates[clear.id])
        val next = timeline.begin("Replacement", 400.milliseconds)
        runCurrent()
        assertEquals(OperationTimeBudget.NotActive, updates[evicted.id])
        assertEquals(OperationTimeBudget.NotActive, timeline.timeBudget(finished.id))
        next.fail()
        assertEquals(OperationTimeBudget.NotActive, timeline.timeBudget(next.id))
        timeline.clear()
        advanceUntilIdle()
        assertEquals(0L, testScheduler.currentTime)
        assertEquals(OperationTimeBudget.NotActive, updates[clear.id])
        assertTrue(timeline.operations.value.isEmpty())
        untimedObserver.cancelAndJoin()
        collectors.forEach { it.cancelAndJoin() }
    }

    @Test fun rejectsNonPositiveAndInfiniteBudgetsBeforeRecording() {
        val timeline = OperationTimeline()
        for (invalid in listOf(Duration.ZERO, (-1).milliseconds, Duration.INFINITE)) {
            assertFailsWith<IllegalArgumentException> { timeline.begin("Invalid", invalid) }
        }
        assertTrue(timeline.operations.value.isEmpty())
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
