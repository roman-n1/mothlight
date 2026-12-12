package io.github.mothlight

import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest

class NetworkInspectorTest {
    @Test fun disabledInspectorDoesNotRecord() {
        val inspector = NetworkInspector()
        inspector.recordStart("GET", "https://example.test", emptyMap(), CapturedBody.NotCaptured, 0)
        assertEquals(emptyList(), inspector.transactions.value)
    }
    @Test fun redactionHappensBeforePublicationAndNestedJsonIsMasked() {
        val inspector = NetworkInspector(redactor = Redactor(captureJsonBodies = true))
        inspector.setEnabled(true)
        val id = inspector.recordStart("POST", "https://user:secret@example.test/items?token=hidden#hidden", mapOf("aUtHoRiZaTiOn" to "secret", "X-Api-Key" to "secret", "Accept" to "application/json"), """{"nested":[{"access_token":"secret","name":"visible"}],"password":42}""", 10)
        inspector.recordSuccess(id, 201, mapOf("Set-Cookie" to "secret"), """{"ok":true}""", 35)
        val tx = inspector.transactions.value.single()
        assertEquals("https://example.test/items", tx.url)
        assertEquals(mapOf("aUtHoRiZaTiOn" to "***", "X-Api-Key" to "***", "Accept" to "application/json"), tx.requestHeaders)
        assertEquals(CapturedBody.Text("""{"nested":[{"access_token":"***","name":"visible"}],"password":"***"}"""), tx.requestBody)
        assertEquals(mapOf("Set-Cookie" to "***"), tx.responseHeaders)
        assertEquals(Status.Completed(201, 25), tx.status)
    }
    @Test fun bodiesAreOptInAndMalformedOrOversizedBodiesAreNotRetained() {
        assertEquals(CapturedBody.NotCaptured, Redactor().body("""{"message":"private"}"""))
        val redactor = Redactor(captureJsonBodies = true, bodyLimit = 40)
        assertEquals(CapturedBody.NotJson, redactor.body("password=private"))
        assertEquals(CapturedBody.TooLarge, redactor.body("s".repeat(41)))
        assertEquals(CapturedBody.Text("""{"x":"***"}"""), Redactor(true, additionalSensitiveKeys = setOf("x")).body("""{"x":"private"}"""))
    }
    @Test fun lateResponseDoesNotResurrectEvictedOrClearedRequest() {
        val inspector = NetworkInspector(capacity = 1)
        inspector.setEnabled(true)
        val first = inspector.recordStart("GET", "/first", emptyMap(), CapturedBody.NotCaptured, 0)
        val second = inspector.recordStart("GET", "/second", emptyMap(), CapturedBody.NotCaptured, 1)
        inspector.recordSuccess(first, 200, emptyMap(), CapturedBody.NotCaptured, 2)
        assertEquals(listOf(second), inspector.transactions.value.map { it.id })
        assertEquals(Status.InProgress, inspector.transactions.value.single().status)
        inspector.clear()
        inspector.recordSuccess(second, 200, emptyMap(), CapturedBody.NotCaptured, 3)
        assertEquals(emptyList(), inspector.transactions.value)
        val third = inspector.recordStart("GET", "/third", emptyMap(), CapturedBody.NotCaptured, 4)
        assertNotEquals(first, third)
        assertNotEquals(second, third)
    }
    @Test fun previewBeforeCompletionIsRedactedAndPreservedByTheResponse() {
        val inspector = NetworkInspector(redactor = Redactor(captureJsonBodies = true)).apply { setEnabled(true) }
        val id = inspector.recordStart("GET", "/early", emptyMap(), CapturedBody.NotCaptured, 10)
        val expectedBody = CapturedBody.Text("""{"password":"***","value":42}""")
        inspector.recordResponsePreview(id, CapturedBody.Text("""{"password":"private","value":42}"""))
        val early = inspector.transactions.value.single()
        assertEquals(Status.InProgress, early.status)
        assertTrue(early.responseHeaders.isEmpty())
        assertEquals(expectedBody, early.responseBody)

        inspector.recordSuccess(id, 202, mapOf("Set-Cookie" to "private"), CapturedBody.NotCaptured, 35)
        inspector.recordResponsePreview(id, CapturedBody.NotCaptured)
        val complete = inspector.transactions.value.single()
        assertEquals(Status.Completed(202, 25), complete.status)
        assertEquals(mapOf("Set-Cookie" to "***"), complete.responseHeaders)
        assertEquals(expectedBody, complete.responseBody)
    }

    @Test fun previewCannotReviveFailedEvictedOrClearedRequests() {
        val inspector = NetworkInspector(capacity = 1, redactor = Redactor(captureJsonBodies = true)).apply { setEnabled(true) }
        val first = inspector.recordStart("GET", "/first", emptyMap(), CapturedBody.NotCaptured, 0)
        val second = inspector.recordStart("GET", "/second", emptyMap(), CapturedBody.NotCaptured, 1)
        inspector.recordFailure(second, "TransportError", 5)
        val before = inspector.transactions.value
        inspector.recordResponsePreview(first, CapturedBody.TooLarge)
        inspector.recordResponsePreview(second, CapturedBody.TooLarge)
        assertEquals(before, inspector.transactions.value)

        inspector.clear()
        inspector.recordResponsePreview(second, CapturedBody.TooLarge)
        assertTrue(inspector.transactions.value.isEmpty())
    }

    @Test fun pausedRowsKeepRequestEvidenceUntilEvictedWithoutAcceptingLateOutcomes() {
        val inspector = NetworkInspector(capacity = 2).apply { setEnabled(true) }
        val finished = inspector.recordStart("GET", "/finished", emptyMap(), CapturedBody.NotCaptured, 1)
        inspector.recordSuccess(finished, 200, emptyMap(), CapturedBody.NotCaptured, 3)
        val unfinished = inspector.recordStart("POST", "/pending", mapOf("Authorization" to "secret"), CapturedBody.NotCaptured, 4)
        inspector.setEnabled(true)
        assertTrue(inspector.captureSnapshot.value.interrupted.isEmpty())

        inspector.setEnabled(false)
        val disabled = inspector.recordStart("GET", "/disabled", emptyMap(), CapturedBody.NotCaptured, 5)
        val paused = inspector.captureSnapshot.value
        assertEquals(listOf(finished, unfinished), paused.rows.map { it.id })
        assertEquals(setOf(unfinished), paused.interrupted)
        assertEquals(mapOf("Authorization" to "***"), paused.rows.last().requestHeaders)
        assertEquals(listOf(finished), inspector.transactions.value.map { it.id })

        inspector.setEnabled(true)
        inspector.recordFailure(unfinished, "TransportError", 8)
        inspector.recordSuccess(disabled, 200, emptyMap(), CapturedBody.NotCaptured, 9)
        assertEquals(paused, inspector.captureSnapshot.value)
        val fresh = inspector.recordStart("GET", "/new", emptyMap(), CapturedBody.NotCaptured, 10)
        assertEquals(listOf(unfinished, fresh), inspector.captureSnapshot.value.rows.map { it.id })
        val newest = inspector.recordStart("GET", "/newer", emptyMap(), CapturedBody.NotCaptured, 11)
        assertEquals(listOf(fresh, newest), inspector.captureSnapshot.value.rows.map { it.id })
        assertTrue(inspector.captureSnapshot.value.interrupted.isEmpty())
        inspector.clear()
        assertEquals(NetworkCaptureSnapshot(emptyList(), emptySet()), inspector.captureSnapshot.value)
    }

    @Test fun twoSessionsHaveIndependentGatesAndBuffers() {
        val first = Mothlight()
        val second = Mothlight()
        first.setEnabled(true)
        first.network.recordStart("GET", "/a", emptyMap(), CapturedBody.NotCaptured, 0)
        second.network.recordStart("GET", "/b", emptyMap(), CapturedBody.NotCaptured, 0)
        first.logs.record(LogEntry("1", 0, LogLevel.INFO, "test", "message"))
        assertEquals(1, first.network.transactions.value.size)
        assertEquals(1, first.logs.items.value.size)
        assertTrue(second.network.transactions.value.isEmpty())
        first.setEnabled(false)
        first.logs.record(LogEntry("2", 0, LogLevel.INFO, "test", "discarded"))
        assertEquals(1, first.logs.items.value.size)
        first.clear()
        assertTrue(first.logs.items.value.isEmpty())
        assertTrue(first.network.transactions.value.isEmpty())
    }
    @Test fun concurrentRequestsKeepUniqueIdsAndAllCompletions() = runTest {
        val inspector = NetworkInspector(capacity = 100)
        inspector.setEnabled(true)
        coroutineScope {
            repeat(100) { index -> launch(Dispatchers.Default) {
                val id = inspector.recordStart("GET", "/$index", emptyMap(), CapturedBody.NotCaptured, 10)
                inspector.recordSuccess(id, 200, emptyMap(), CapturedBody.NotCaptured, 30)
            } }
        }
        assertEquals(100, inspector.transactions.value.map { it.id }.toSet().size)
        assertTrue(inspector.transactions.value.all { it.status is Status.Completed })
    }

    @Test fun explicitElapsedTimePreservesStartAndClampsOnlyTheNewPath() {
        val inspector = NetworkInspector().apply { setEnabled(true) }
        fun start() = inspector.recordStart("GET", "https://example.test", emptyMap(), CapturedBody.NotCaptured, 10_000)
        val success = start()
        inspector.recordSuccessElapsed(success, 200, emptyMap(), CapturedBody.NotCaptured, -17)
        val failed = start()
        inspector.recordFailureElapsed(failed, "TransportError", -17)
        val measured = start()
        inspector.recordSuccessElapsed(measured, 202, emptyMap(), CapturedBody.NotCaptured, 18)
        val measuredFailure = start()
        inspector.recordFailureElapsed(measuredFailure, "TransportError", 23)
        val legacy = start()
        inspector.recordSuccess(legacy, 201, emptyMap(), CapturedBody.NotCaptured, 9_018)
        val legacyFailure = start()
        inspector.recordFailure(legacyFailure, "legacy", 9_018)
        val rows = inspector.transactions.value.associateBy { it.id }
        assertEquals(Status.Completed(200, 0), rows.getValue(success).status)
        assertEquals(Status.Failed("TransportError", 0), rows.getValue(failed).status)
        assertEquals(Status.Completed(202, 18), rows.getValue(measured).status)
        assertEquals(Status.Failed("TransportError", 23), rows.getValue(measuredFailure).status)
        assertEquals(Status.Completed(201, -982), rows.getValue(legacy).status)
        assertEquals(Status.Failed("legacy", -982), rows.getValue(legacyFailure).status)
        assertTrue(rows.values.all { it.startedAtMillis == 10_000L })
    }

    @Test fun capacityAndReservedIdsAreExactAcrossDisabledClearAndResume() {
        assertFailsWith<IllegalArgumentException> { NetworkInspector(0) }
        assertFailsWith<IllegalArgumentException> { NetworkInspector(-1) }
        val inspector = NetworkInspector(1)
        val unread = unreadableHeaders()
        assertEquals("1", inspector.recordStart("GET", "/off", unread, CapturedBody.NotCaptured, 0))
        inspector.setEnabled(true)
        assertEquals("2", inspector.recordStart("GET", "/active", emptyMap(), CapturedBody.NotCaptured, 1))
        assertEquals(2L, inspector.transactions.value.single().sequenceNumber)
        inspector.clear()
        inspector.setEnabled(false)
        assertEquals("3", inspector.recordStart("GET", "/off-again", unread, CapturedBody.NotCaptured, 2))
        inspector.setEnabled(true)
        assertEquals("4", inspector.recordStart("GET", "/fresh", emptyMap(), CapturedBody.NotCaptured, 3))
        assertEquals(4L, inspector.transactions.value.single().sequenceNumber)
    }

    @Test fun disabledCompletionsDoNotReadHeadersOrChangeARecordedRow() {
        val inspector = NetworkInspector().apply { setEnabled(true) }
        val id = inspector.recordStart("GET", "/pending", emptyMap(), CapturedBody.NotCaptured, 0)
        inspector.setEnabled(false)
        val snapshot = inspector.captureSnapshot.value
        inspector.recordSuccessElapsed(id, 200, unreadableHeaders(), CapturedBody.NotCaptured, 12)
        inspector.recordFailureElapsed(id, "TransportError", 12)
        assertEquals(snapshot, inspector.captureSnapshot.value)
    }

    private fun unreadableHeaders(): Map<String, String> = object : Map<String, String> by emptyMap() {
        override val entries: Set<Map.Entry<String, String>> get() = error("Disabled capture read headers")
    }
}
