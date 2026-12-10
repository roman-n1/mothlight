package io.github.mothlight.rxjava3

import io.reactivex.rxjava3.core.Flowable
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.subjects.PublishSubject
import io.github.mothlight.Mothlight
import io.github.mothlight.RoomSubscriptionKind
import io.github.mothlight.RoomSubscriptionStatus
import kotlin.test.*

class RoomObservationTest {
    @Test fun observableTracksOnlyRealSubscriptionsAndKeepsCollectorsIndependent() {
        val mothlight = recording()
        val source = PublishSubject.create<Int>()
        var subscriptions = 0
        val stream = source.doOnSubscribe { subscriptions++ }.observeRoomSubscription(mothlight, "Items")
        assertTrue(mothlight.roomSubscriptions.snapshot.value.records.isEmpty())
        val first = stream.test()
        val second = stream.test()
        assertEquals(2, subscriptions)
        assertEquals(mapOf("Items" to 2), mothlight.roomSubscriptions.diagnostics.value.sharedActiveLabels)
        source.onNext(10)
        first.dispose()
        assertTrue(mothlight.roomSubscriptions.diagnostics.value.sharedActiveLabels.isEmpty())
        source.onNext(20)
        source.onComplete()
        first.assertValues(10).assertNotComplete()
        second.assertResult(10, 20)
        val records = mothlight.roomSubscriptions.snapshot.value.records.associateBy { it.emissions }
        assertEquals(2, records.size)
        assertNotEquals(records.getValue(1L).id, records.getValue(2L).id)
        assertEquals(RoomSubscriptionStatus.Cancelled, records.getValue(1L).status)
        assertEquals(RoomSubscriptionStatus.Completed, records.getValue(2L).status)
        assertTrue(records.values.all { it.kind == RoomSubscriptionKind.RxObservable && it.label == "Items" })
    }

    @Test fun synchronousCompletionAndOriginalErrorReachDownstream() {
        val mothlight = recording()
        Observable.just(10).observeRoomSubscription(mothlight, "Complete").test().assertResult(10)
        val failure = IllegalStateException("private failure")
        Observable.error<Int>(failure).observeRoomSubscription(mothlight, "Observable error").test().assertError(failure)
        Flowable.error<Int>(failure).observeRoomSubscription(mothlight, "Flowable error").test().assertError(failure)
        val records = mothlight.roomSubscriptions.snapshot.value.records.associateBy { it.label }
        assertEquals(RoomSubscriptionStatus.Completed, records.getValue("Complete").status)
        assertEquals(1L, records.getValue("Complete").emissions)
        assertEquals(RoomSubscriptionStatus.UpstreamFailed, records.getValue("Observable error").status)
        assertEquals(RoomSubscriptionStatus.UpstreamFailed, records.getValue("Flowable error").status)
        assertEquals(0L, records.getValue("Flowable error").emissions)
        assertFalse(records.toString().contains("private failure"))
    }

    @Test fun flowablePreservesDemandCancellationAndCompletion() {
        val mothlight = recording()
        val upstreamRequests = mutableListOf<Long>()
        val upstream = Flowable.range(1, 2).doOnRequest { upstreamRequests += it }
        val cancelled = upstream.observeRoomSubscription(mothlight, "Cancel").test(0L)
        cancelled.assertNoValues()
        assertTrue(upstreamRequests.isEmpty())
        cancelled.request(1)
        cancelled.assertValues(1).assertNotComplete()
        cancelled.cancel()
        assertEquals(listOf(1L), upstreamRequests)

        val completed = upstream.observeRoomSubscription(mothlight, "Complete").test(0L)
        completed.request(2)
        completed.assertResult(1, 2)
        assertEquals(listOf(1L, 2L), upstreamRequests)
        val records = mothlight.roomSubscriptions.snapshot.value.records.associateBy { it.label }
        assertEquals(RoomSubscriptionStatus.Cancelled, records.getValue("Cancel").status)
        assertEquals(1L, records.getValue("Cancel").emissions)
        assertEquals(RoomSubscriptionStatus.Completed, records.getValue("Complete").status)
        assertEquals(2L, records.getValue("Complete").emissions)
        assertTrue(records.values.all { it.kind == RoomSubscriptionKind.RxFlowable })
    }

    private fun recording() = Mothlight().apply { setEnabled(true) }
}
