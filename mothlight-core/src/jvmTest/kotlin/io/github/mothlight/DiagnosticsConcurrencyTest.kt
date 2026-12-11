package io.github.mothlight

import java.util.AbstractMap.SimpleImmutableEntry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.*

class DiagnosticsConcurrencyTest {
    @Test fun boundaryDuringRedactionCannotPublishAnOldStart() {
        for (clear in listOf(false, true)) {
            val inspector = NetworkInspector().apply { setEnabled(true) }
            val (old, fresh) = overtakenStart(inspector) {
                if (clear) clear() else {
                    setEnabled(false)
                    setEnabled(true)
                }
                recordStart("GET", "/fresh", emptyMap(), CapturedBody.NotCaptured, 2)
            }
            assertNotEquals(fresh, old)
            assertEquals(listOf(fresh), inspector.captureSnapshot.value.rows.map { it.id })
            assertTrue(inspector.captureSnapshot.value.interrupted.isEmpty())
        }
    }

    @Test fun olderRedactionCannotEvictNewerLinkedResponseAtCapacityOne() {
        val mothlight = Mothlight(capacity = 1).apply { setEnabled(true) }
        val inspector = mothlight.network
        val timeline = OperationTimeline()
        val incident = IncidentRecorder(timeline, mothlight)
        val operation = timeline.begin("linked request")
        val (_, newer) = overtakenStart(inspector) {
            recordStart("GET", "/newer", emptyMap(), CapturedBody.NotCaptured, 100).also {
                incident.linkHttp(operation, inspector, it)
            }
        }
        inspector.recordSuccess(newer, 204, emptyMap(), CapturedBody.NotCaptured, 104)
        operation.succeed()
        val preview = assertIs<IncidentPreview.Ready>(incident.preview(operation.id))
        val report = assertIs<ReportImport.Opened>(importMothlightReport(preview.json.encodeToByteArray())).report
        assertEquals(ImportedReportEvent.HttpResponse(204, 4), report.events.single())
        assertEquals(listOf(newer), inspector.captureSnapshot.value.rows.map { it.id })
        assertEquals(listOf(newer), inspector.transactions.value.map { it.id })
    }

    @Test fun earlierReservedSequenceIsKeptBeforeTheNewerRowEvenWithReversedTimes() {
        val inspector = NetworkInspector(capacity = 2).apply { setEnabled(true) }
        val (older, newer) = overtakenStart(inspector) {
            recordStart("GET", "/newer", emptyMap(), CapturedBody.NotCaptured, 100)
        }
        assertEquals(listOf(older, newer), inspector.captureSnapshot.value.rows.map { it.id })
        assertEquals(listOf(200L, 100L), inspector.transactions.value.map { it.startedAtMillis })
    }

    @Test fun outOfOrderPublicationDisplacesOnlyTheOldestSequenceInAFullBuffer() {
        val inspector = NetworkInspector(capacity = 2).apply { setEnabled(true) }
        val oldest = inspector.recordStart("GET", "/oldest", emptyMap(), CapturedBody.NotCaptured, 300)
        val (middle, newest) = overtakenStart(inspector) {
            recordStart("GET", "/newest", emptyMap(), CapturedBody.NotCaptured, 100)
        }
        val rows = inspector.captureSnapshot.value.rows
        assertEquals(listOf(middle, newest), rows.map { it.id })
        assertFalse(rows.any { it.id == oldest })
    }

    private fun overtakenStart(
        inspector: NetworkInspector,
        whileRedacting: NetworkInspector.() -> String,
    ): Pair<String, String> {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val executor = Executors.newSingleThreadExecutor()
        val headers = object : Map<String, String> by mapOf("Accept" to "application/json") {
            override val entries: Set<Map.Entry<String, String>>
                get() {
                    entered.countDown()
                    check(release.await(10, TimeUnit.SECONDS))
                    return setOf(SimpleImmutableEntry("Accept", "application/json"))
                }
        }
        try {
            val started = executor.submit<String> {
                inspector.recordStart("GET", "/older", headers, CapturedBody.NotCaptured, 200)
            }
            assertTrue(entered.await(10, TimeUnit.SECONDS))
            val newer = inspector.whileRedacting()
            release.countDown()
            return started.get(10, TimeUnit.SECONDS) to newer
        } finally {
            release.countDown()
            executor.shutdownNow()
        }
    }

    @Test fun simultaneousWritersDoNotLoseStartupMilestones() {
        val startup = StartupTrace(400)
        val executor = Executors.newFixedThreadPool(4)
        val start = CountDownLatch(1)
        try {
            val jobs = (0 until 4).map { worker -> executor.submit {
                start.await()
                repeat(100) { index ->
                    val timestamp = (worker * 100 + index).toLong()
                    startup.mark("stage", timestamp)
                }
            } }
            start.countDown()
            jobs.forEach { it.get(30, TimeUnit.SECONDS) }
            assertEquals((0L until 400L).toList(), startup.spans.value.map { it.startedAtMillis })
            assertEquals(List(399) { 1L } + 0L, startup.spans.value.map { it.durationMillis })
        } finally { executor.shutdownNow() }
    }
}
