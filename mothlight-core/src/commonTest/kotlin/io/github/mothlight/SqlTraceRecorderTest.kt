package io.github.mothlight

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SqlTraceRecorderTest {
    @Test fun boundedEventsAndQueryTotalsUseIndependentRetention() {
        val recorder = SqlTraceRecorder(capacity = 2, queryCapacity = 2)
        recorder.record("select first", 10, 4)
        recorder.record("select second", 20, 8, "constraint")
        recorder.record("select first", 30, 6, SqlOutcome.Failed("io"))

        val before = recorder.snapshot.value
        assertEquals(listOf(2L, 3L), before.events.map { it.id })
        assertEquals(listOf("select second", "select first"), before.queries.map { it.sql })
        val second = before.events.first()
        assertEquals("select second", second.sql)
        assertEquals(20L, second.startedAtMillis)
        assertEquals(8L, second.durationMillis)
        assertEquals("constraint", assertIs<SqlOutcome.Failed>(second.outcome).category)
        val firstTotals = before.queries.last()
        assertEquals(2L, firstTotals.executions)
        assertEquals(1L, firstTotals.failures)
        assertEquals(10L, firstTotals.totalDurationMillis)
        assertEquals(6L, firstTotals.lastDurationMillis)

        recorder.record("select third", 40, 11)
        val after = recorder.snapshot.value
        assertEquals(listOf(3L, 4L), after.events.map { it.id })
        assertEquals(listOf("select first", "select third"), after.queries.map { it.sql })
        assertEquals(firstTotals, after.queries.first())
        assertEquals(listOf(2L, 3L), before.events.map { it.id })
        assertEquals(0L, after.queries.last().failures)
    }

    @Test fun validatesCapacityAndBoundsTheTemplateCategoryAndDuration() {
        assertFailsWith<IllegalArgumentException> { SqlTraceRecorder(capacity = 0) }
        assertFailsWith<IllegalArgumentException> { SqlTraceRecorder(queryCapacity = 0) }
        val recorder = SqlTraceRecorder()
        val template = "x".repeat(4096)
        val category = "y".repeat(120)
        recorder.record(template + "-tail", 17, -9, SqlOutcome.Failed(category + "-tail"))

        val event = recorder.snapshot.value.events.single()
        assertEquals(template, event.sql)
        assertEquals(17L, event.startedAtMillis)
        assertEquals(0L, event.durationMillis)
        assertEquals(category, assertIs<SqlOutcome.Failed>(event.outcome).category)
        assertEquals(SqlQueryStat(template, 1, 1, 0, 0), recorder.snapshot.value.queries.single())
    }

    @Test fun ignoresDisabledPanelStaleAndForeignCaptureWithoutPublishingACallback() {
        var enabled = false
        val recorder = SqlTraceRecorder(enabled = { enabled })
        val ids = mutableListOf<Long>()
        recorder.recordWithId("disabled", 0, 1, SqlOutcome.Succeeded, ids::add)
        enabled = true
        recorder.recordWithId(SqlTraceRecorder.PANEL_MARKER + "select 1", 0, 1, SqlOutcome.Succeeded, ids::add)

        val old = recorder.captureWindow()
        recorder.clear()
        assertNotSame(old, recorder.captureWindow())
        recorder.record(old, "stale", 0, 4)
        recorder.record(SqlTraceRecorder().captureWindow(), "foreign", 0, 4)
        assertEquals(emptyList(), ids)
        assertEquals(SqlTraceSnapshot(), recorder.snapshot.value)

        val current = recorder.captureWindow()
        recorder.record(current, "fresh", 0, 4)
        assertEquals("fresh", recorder.snapshot.value.events.single().sql)
        recorder.recordWithId("callback", 1, 3, SqlOutcome.Succeeded) {
            assertEquals(recorder.snapshot.value.events.last().id, it)
            ids.add(it)
        }
        assertEquals(listOf(recorder.snapshot.value.events.last().id), ids)
    }

    @Test fun clearDuringAdmissionDoesNotRepopulateTheNewWindowOrCallTheLinker() {
        lateinit var recorder: SqlTraceRecorder
        var clearOnRead = true
        recorder = SqlTraceRecorder(enabled = {
            if (clearOnRead) {
                clearOnRead = false
                recorder.clear()
            }
            true
        })
        val links = mutableListOf<Long>()
        recorder.recordWithId("before clear", 10, 6, SqlOutcome.Succeeded, links::add)
        assertTrue(links.isEmpty())
        assertEquals(SqlTraceSnapshot(), recorder.snapshot.value)
        recorder.recordWithId("after clear", 20, 9, SqlOutcome.Succeeded, links::add)
        val retained = recorder.snapshot.value.events.single()
        assertEquals("after clear", retained.sql)
        assertEquals(listOf(retained.id), links)
        assertEquals("after clear", recorder.snapshot.value.queries.single().sql)
    }

    @Test fun pauseAndResumeFenceDeferredExecutionsWithoutEvictingHistory() {
        val recorder = SqlTraceRecorder()
        recorder.record("retained", 1, 2)
        val active = recorder.captureWindow()
        recorder.setCaptureEnabled(true)
        assertSame(active, recorder.captureWindow())

        recorder.setCaptureEnabled(false)
        val paused = recorder.captureWindow()
        assertNotSame(active, paused)
        recorder.setCaptureEnabled(false)
        assertSame(paused, recorder.captureWindow())
        recorder.record(paused, "paused", 3, 4)
        assertEquals(listOf("retained"), recorder.snapshot.value.events.map { it.sql })

        recorder.setCaptureEnabled(true)
        assertNotSame(paused, recorder.captureWindow())
        recorder.record(active, "before pause", 5, 6)
        recorder.record(paused, "during pause", 7, 8)
        recorder.record("resumed", 9, 10)
        assertEquals(listOf("retained", "resumed"), recorder.snapshot.value.events.map { it.sql })
        assertEquals(listOf("retained", "resumed"), recorder.snapshot.value.queries.map { it.sql })
    }

    @Test fun clearingWhilePausedDoesNotResumeRecording() {
        val recorder = SqlTraceRecorder()
        recorder.record("old", 0, 1)
        recorder.setCaptureEnabled(false)
        val paused = recorder.captureWindow()
        recorder.clear()
        assertNotSame(paused, recorder.captureWindow())
        recorder.record("still paused", 1, 2)
        assertEquals(SqlTraceSnapshot(), recorder.snapshot.value)
        recorder.setCaptureEnabled(true)
        recorder.record("fresh", 2, 3)
        assertEquals("fresh", recorder.snapshot.value.events.single().sql)
    }

    @Test fun pauseAndResumeDuringAdmissionCannotPublishOrCallTheLinker() {
        lateinit var recorder: SqlTraceRecorder
        var pauseOnRead = true
        recorder = SqlTraceRecorder(enabled = {
            if (pauseOnRead) {
                pauseOnRead = false
                recorder.setCaptureEnabled(false)
                recorder.setCaptureEnabled(true)
            }
            true
        })
        val links = mutableListOf<Long>()
        recorder.recordWithId("old", 0, 1, SqlOutcome.Succeeded, links::add)
        assertEquals(SqlTraceSnapshot(), recorder.snapshot.value)
        assertTrue(links.isEmpty())
        recorder.recordWithId("fresh", 1, 2, SqlOutcome.Succeeded, links::add)
        assertEquals(listOf(recorder.snapshot.value.events.single().id), links)
    }

    @Test fun inspectorOwnsTheSqlCaptureWindowFromStartup() {
        val mothlight = Mothlight()
        val initial = mothlight.sql.captureWindow()
        mothlight.setEnabled(true)
        assertNotSame(initial, mothlight.sql.captureWindow())
        mothlight.sql.record(initial, "before enable", 0, 1)
        val active = mothlight.sql.captureWindow()
        mothlight.sql.record("retained", 1, 2)
        mothlight.setEnabled(false)
        val paused = mothlight.sql.captureWindow()
        assertNotSame(active, paused)
        mothlight.setEnabled(true)
        assertNotSame(paused, mothlight.sql.captureWindow())
        mothlight.sql.record(active, "stale", 2, 3)
        mothlight.sql.record("new", 3, 4)
        assertEquals(listOf("retained", "new"), mothlight.sql.snapshot.value.events.map { it.sql })
    }

    @Test fun inspectorStillHonorsTheExistingEnabledPredicate() {
        val mothlight = Mothlight()
        mothlight.setEnabled(true)
        mothlight.network.setEnabled(false)
        mothlight.sql.record("disabled by network", 0, 1)
        assertEquals(SqlTraceSnapshot(), mothlight.sql.snapshot.value)
        mothlight.network.setEnabled(true)
        mothlight.sql.record("enabled", 1, 2)
        assertEquals("enabled", mothlight.sql.snapshot.value.events.single().sql)
    }
}
