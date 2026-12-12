package io.github.mothlight

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking

class RoomCaptureWindowTest {
    @Test fun delayedAdmissionCannotEvictNewHistoryAfterClear() =
        verifyDelayedStart(boundary = { clear() })

    @Test fun delayedAdmissionCannotEvictNewHistoryAfterPauseAndResume() =
        verifyDelayedStart(boundary = { setEnabled(false); setEnabled(true) })

    @Test fun clearOnEmptyHistoryStillEndsAdmission() =
        verifyDelayedStart(boundary = { clear() }, addNew = false)

    @Test fun redundantEnableDoesNotInvalidateAnAdmittedStart() =
        verifyDelayedStart(boundary = { setEnabled(true) }, addNew = false, expectOld = true)

    private fun verifyDelayedStart(
        boundary: RoomSubscriptions.() -> Unit,
        addNew: Boolean = true,
        expectOld: Boolean = false,
    ) = runBlocking {
        val admitted = CountDownLatch(1)
        val publish = CountDownLatch(1)
        val firstAdmission = AtomicBoolean(true)
        val room = RoomSubscriptions(1, TimeSource.Monotonic) {
            if (firstAdmission.getAndSet(false)) {
                admitted.countDown()
                check(publish.await(5, TimeUnit.SECONDS)) { "Test did not release the admitted observation" }
            }
        }
        room.setEnabled(true)
        assertTrue(room.snapshot.value.recording)
        val old = async(Dispatchers.Default) { room.observe("old", flowOf(1, 2)).toList() }
        try {
            assertTrue(admitted.await(5, TimeUnit.SECONDS))
            assertTrue(room.snapshot.value.records.isEmpty())
            room.boundary()
            if (addNew) {
                assertEquals(listOf(3, 4, 5), room.observe("new", flowOf(3, 4, 5)).toList())
                assertEquals("new", room.snapshot.value.records.single().label)
            }
        } finally {
            publish.countDown()
        }
        assertEquals(listOf(1, 2), old.await())
        val records = room.snapshot.value.records
        when {
            expectOld -> {
                assertEquals("old", records.single().label)
                assertEquals(2L, records.single().emissions)
            }
            addNew -> {
                assertEquals("new", records.single().label)
                assertEquals(3L, records.single().emissions)
                assertEquals(RoomSubscriptionStatus.Completed, records.single().status)
            }
            else -> assertTrue(records.isEmpty())
        }
    }
}
