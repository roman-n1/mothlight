package io.github.mothlight

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import kotlin.test.*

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
