package io.github.mothlight

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource

class RoomSubscriptionsTest {
    @Test fun wrappingDoesNotCollectAndEachCollectorHasItsOwnRow() = runTest {
        val mothlight = Mothlight().apply { setEnabled(true) }
        var collections = 0
        val observed = mothlight.roomSubscriptions.observe("Items DAO", flow<String> {
            collections++
            emit("private-result")
            awaitCancellation()
        })
        assertEquals(0, collections)
        assertTrue(mothlight.roomSubscriptions.snapshot.value.records.isEmpty())
        val firstResults = Channel<String>()
        val secondResults = Channel<String>()
        val first = backgroundScope.launch { observed.collect { firstResults.send(it) } }
        val second = backgroundScope.launch { observed.collect { secondResults.send(it) } }
        assertEquals("private-result", firstResults.receive())
        assertEquals("private-result", secondResults.receive())
        val active = mothlight.roomSubscriptions.snapshot.value.records
        assertEquals(2, collections)
        assertEquals(2, active.map { it.id }.distinct().size)
        assertTrue(active.all { it.kind == RoomSubscriptionKind.Flow && it.status == RoomSubscriptionStatus.Active && it.emissions == 1L })
        assertFalse(active.toString().contains("private-result"))
        first.cancelAndJoin()
        assertEquals(setOf(RoomSubscriptionStatus.Cancelled, RoomSubscriptionStatus.Active),
            mothlight.roomSubscriptions.snapshot.value.records.map { it.status }.toSet())
        second.cancelAndJoin()
        assertTrue(mothlight.roomSubscriptions.snapshot.value.records.all { it.status == RoomSubscriptionStatus.Cancelled })
    }

    @Test fun leavesErrorsAndShortCircuitSemanticsAlone() = runTest {
        val mothlight = Mothlight().apply { setEnabled(true) }
        val recorder = mothlight.roomSubscriptions
        val upstreamError = IllegalStateException("private-upstream-message")
        val collectorError = IllegalArgumentException("private-collector-message")
        assertEquals(listOf(1, 2), recorder.observe("complete", flowOf(1, 2)).toList())
        assertEquals(1, recorder.observe("first only", flowOf(1, 2)).first())
        assertSame(upstreamError, assertFailsWith<IllegalStateException> {
            recorder.observe("source failure", flow<Int> { throw upstreamError }).toList()
        })
        assertSame(collectorError, assertFailsWith<IllegalArgumentException> {
            recorder.observe("recipient failed", flowOf(9)).collect { throw collectorError }
        })
        assertEquals(listOf(RoomSubscriptionStatus.Completed, RoomSubscriptionStatus.Cancelled,
            RoomSubscriptionStatus.UpstreamFailed, RoomSubscriptionStatus.CollectorFailed),
            recorder.snapshot.value.records.map { it.status })
        assertEquals(listOf(2L, 1L, 0L, 1L), recorder.snapshot.value.records.map { it.emissions })
        assertFalse(recorder.snapshot.value.toString().contains("private-"))
    }

    @Test fun burstIsOneSlidingMonotonicWindowAndStaysOnTheRetainedRow() = runTest {
        val clock = TestTimeSource()
        val recorder = RoomSubscriptions(capacity = 2, timeSource = clock).apply { setEnabled(true) }
        val run = recorder.begin("fast", RoomSubscriptionKind.RxObservable)
        val id = recorder.snapshot.value.records.single().id

        run.emission()
        clock += 1001.milliseconds // The first emission must not count in a new window.
        run.emission()
        repeat(3) { clock += 250.milliseconds; run.emission() }
        assertEquals(5L, recorder.snapshot.value.records.single().emissions)
        assertTrue(recorder.diagnostics.value.burstIds.isEmpty())
        clock += 250.milliseconds // Fifth value exactly one second after the new window started.
        run.emission()
        assertEquals(setOf(id), recorder.diagnostics.value.burstIds)
        assertEquals(recorder.snapshot.value, recorder.diagnostics.value.snapshot)
        run.complete()
        clock += 1001.milliseconds
        assertEquals(setOf(id), recorder.diagnostics.value.burstIds)
    }

    @Test fun sharedLabelsCountOnlyRetainedActiveRowsAcrossKinds() = runTest {
        val recorder = RoomSubscriptions(capacity = 3).apply { setEnabled(true) }
        val a = recorder.begin(" Items ", RoomSubscriptionKind.Flow)
        val b = recorder.begin("Items", RoomSubscriptionKind.RxObservable)
        val c = recorder.begin("Items", RoomSubscriptionKind.RxFlowable)
        assertEquals(mapOf("Items" to 3), recorder.diagnostics.value.sharedActiveLabels)
        b.complete()
        assertEquals(mapOf("Items" to 2), recorder.diagnostics.value.sharedActiveLabels)
        recorder.begin("Other", RoomSubscriptionKind.Flow) // Evicts the oldest matching row.
        assertTrue(recorder.diagnostics.value.sharedActiveLabels.isEmpty())
        a.cancel() // No resurrection after eviction.
        recorder.begin("Items", RoomSubscriptionKind.Flow)
        assertEquals(mapOf("Items" to 2), recorder.diagnostics.value.sharedActiveLabels)
        recorder.setEnabled(false)
        assertTrue(recorder.diagnostics.value.sharedActiveLabels.isEmpty())
        c.complete()
        recorder.setEnabled(true)
        assertTrue(recorder.diagnostics.value.sharedActiveLabels.isEmpty())
    }

    @Test fun burstWindowsAndMarkersCannotOutliveTheirRows() = runTest {
        val recorder = RoomSubscriptions(capacity = 1, timeSource = TestTimeSource()).apply { setEnabled(true) }
        val burst = recorder.begin("first", RoomSubscriptionKind.RxObservable)
        val firstId = recorder.snapshot.value.records.single().id
        repeat(5) { burst.emission() }
        assertEquals(setOf(firstId), recorder.diagnostics.value.burstIds)
        val evicting = recorder.begin("second", RoomSubscriptionKind.RxFlowable)
        repeat(4) { evicting.emission() }
        repeat(5) { burst.emission() }
        assertTrue(recorder.diagnostics.value.burstIds.isEmpty())
        recorder.setEnabled(false)
        evicting.emission()
        assertTrue(recorder.diagnostics.value.burstIds.isEmpty())
        recorder.setEnabled(true)
        val cleared = recorder.begin("cleared", RoomSubscriptionKind.Flow)
        repeat(5) { cleared.emission() }
        assertTrue(recorder.diagnostics.value.burstIds.isNotEmpty())
        recorder.clear()
        cleared.emission()
        assertTrue(recorder.diagnostics.value.burstIds.isEmpty())
        assertTrue(recorder.diagnostics.value.snapshot.records.isEmpty())
    }

    @Test fun wrappedFlowEmissionsContributeToTheSameClassifier() = runTest {
        val recorder = RoomSubscriptions(capacity = 1, timeSource = TestTimeSource()).apply { setEnabled(true) }
        assertEquals(listOf(1, 2, 3, 4, 5), recorder.observe("Flow", flowOf(1, 2, 3, 4, 5)).toList())
        val record = recorder.snapshot.value.records.single()
        assertEquals(RoomSubscriptionStatus.Completed, record.status)
        assertEquals(setOf(record.id), recorder.diagnostics.value.burstIds)
    }

    @Test fun pauseClearAndEvictionCannotResurrectAnOldRecord() = runTest {
        val mothlight = Mothlight(capacity = 2)
        val recorder = mothlight.roomSubscriptions
        val beforeEnabled = recorder.begin("not captured", RoomSubscriptionKind.RxObservable)
        mothlight.setEnabled(true)
        beforeEnabled.emission()
        beforeEnabled.complete()
        assertTrue(recorder.snapshot.value.records.isEmpty())
        val beforePause = recorder.begin("paused", RoomSubscriptionKind.RxFlowable)
        beforePause.emission()
        mothlight.setEnabled(false)
        beforePause.upstreamFailed()
        assertFalse(recorder.snapshot.value.recording)
        assertEquals(RoomSubscriptionStatus.RecordingPaused, recorder.snapshot.value.records.single().status)
        mothlight.setEnabled(true)
        beforePause.emission()
        assertEquals(1L, recorder.snapshot.value.records.single().emissions)

        val evicted = recorder.begin("evicted", RoomSubscriptionKind.RxObservable)
        val retained = recorder.begin("retained", RoomSubscriptionKind.RxObservable)
        val latest = recorder.begin("latest", RoomSubscriptionKind.RxFlowable)
        evicted.emission()
        evicted.cancel()
        retained.complete()
        retained.cancel()
        retained.emission()
        assertEquals(listOf("retained", "latest"), recorder.snapshot.value.records.map { it.label })
        assertEquals(RoomSubscriptionStatus.Completed, recorder.snapshot.value.records.first().status)
        assertEquals(0L, recorder.snapshot.value.records.first().emissions)
        mothlight.clear()
        latest.emission()
        latest.complete()
        assertTrue(recorder.snapshot.value.records.isEmpty())
        assertTrue(recorder.snapshot.value.recording)
        recorder.begin("new collection", RoomSubscriptionKind.Flow)
        assertEquals("new collection", recorder.snapshot.value.records.single().label)
    }
}
