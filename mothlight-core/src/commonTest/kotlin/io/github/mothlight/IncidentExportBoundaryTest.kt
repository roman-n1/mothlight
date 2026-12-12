package io.github.mothlight

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class IncidentExportBoundaryTest {
    @Test fun linkedHttpUsesOnlyAvailableMetadataAndClampsStatusAndDuration() {
        val mothlight = Mothlight().apply { setEnabled(true) }
        val timeline = OperationTimeline()
        val handle = timeline.begin("operation")
        val recorder = IncidentRecorder(timeline, mothlight)
        val network = mothlight.network
        fun request() = network.recordStart("GET", "https://example.test", emptyMap(), "", 100).also {
            recorder.linkHttp(handle, network, it)
        }

        request()
        network.recordFailure(request(), "unused", 114)
        network.recordFailure(request(), "unused", 99)
        network.recordSuccess(request(), 1000, emptyMap(), "", 99)
        network.recordSuccess(request(), -1, emptyMap(), "", 112)
        val preview = report(recorder, handle.id)
        assertEquals(handle.id, preview.operationId)
        assertEquals(listOf(
            ImportedReportEvent.HttpPending,
            ImportedReportEvent.HttpFailed(14),
            ImportedReportEvent.HttpFailed(0),
            ImportedReportEvent.HttpResponse(999, 0),
            ImportedReportEvent.HttpResponse(0, 12),
        ), imported(preview).events)
        network.clear()
        assertEquals(List(5) { ImportedReportEvent.Unavailable(ImportedReportEventKind.Http) },
            imported(report(recorder, handle.id)).events)
        assertIs<ImportedReportEvent.HttpPending>(imported(preview).events.first())
    }

    @Test fun linksAnExactSqlIdAndDoesNotSubstituteAQueryAfterClear() {
        val mothlight = Mothlight().apply { setEnabled(true) }
        val timeline = OperationTimeline()
        val handle = timeline.begin("operation")
        val recorder = IncidentRecorder(timeline, mothlight)
        mothlight.sql.record("select 1", 0, 2)
        mothlight.sql.record("select 2", 0, 4)
        val linked = mothlight.sql.snapshot.value.events.last().id
        recorder.linkSql(handle, linked)
        recorder.linkSql(handle, linked)
        assertEquals(listOf(ImportedReportEvent.Sql(true, 4)), imported(report(recorder, handle.id)).events)
        mothlight.sql.clear()
        mothlight.sql.record("select 2", 0, 8)
        assertEquals(listOf(ImportedReportEvent.Unavailable(ImportedReportEventKind.Sql)),
            imported(report(recorder, handle.id)).events)
    }

    @Test fun requiresLogIdentityTimestampAndLevelAndReportsAmbiguousIds() {
        val mothlight = Mothlight().apply { setEnabled(true) }
        val timeline = OperationTimeline()
        val handle = timeline.begin("operation")
        val recorder = IncidentRecorder(timeline, mothlight)
        val shared = "i".repeat(128)
        fun log(id: String, time: Long, level: LogLevel) = LogEntry(id, time, level, "tag", "message")
        mothlight.logs.record(log("", 1, LogLevel.ERROR))
        mothlight.logs.record(log(shared + "x", 1, LogLevel.ERROR))
        recorder.linkLog(handle, "")
        recorder.linkLog(handle, shared + "x")
        recorder.recordLog(handle, log(shared, 1, LogLevel.INFO))
        assertEquals(listOf(ImportedReportEvent.Log(LogLevel.INFO)), imported(report(recorder, handle.id)).events)
        val unavailable = listOf(ImportedReportEvent.Unavailable(ImportedReportEventKind.Log))
        mothlight.logs.record(log(shared, 1, LogLevel.INFO))
        assertEquals(unavailable, imported(report(recorder, handle.id)).events)
        mothlight.logs.clear()
        mothlight.logs.record(log(shared, 2, LogLevel.INFO))
        assertEquals(unavailable, imported(report(recorder, handle.id)).events)
        mothlight.logs.clear()
        mothlight.logs.record(log(shared, 1, LogLevel.WARN))
        assertEquals(unavailable, imported(report(recorder, handle.id)).events)
    }

    @Test fun disabledCaptureDoesNotLinkAnExistingLogWithTheSameId() {
        val mothlight = Mothlight().apply { setEnabled(true) }
        val timeline = OperationTimeline()
        val handle = timeline.begin("operation")
        val recorder = IncidentRecorder(timeline, mothlight)
        val entry = LogEntry("x", 1, LogLevel.INFO, "tag", "message")
        mothlight.logs.record(entry)
        mothlight.setEnabled(false)
        recorder.recordLog(handle, entry)
        assertTrue(imported(report(recorder, handle.id)).events.isEmpty())
        mothlight.setEnabled(true)
        recorder.linkLog(handle, entry.id)
        assertEquals(listOf(ImportedReportEvent.Log(LogLevel.INFO)), imported(report(recorder, handle.id)).events)
    }

    @Test fun recognizesOnlyRetainedOperationsAndCountsOnlyLinksDroppedAtCapacity() {
        val mothlight = Mothlight().apply { setEnabled(true) }
        val timeline = OperationTimeline(capacity = 1)
        val first = timeline.begin("first")
        val recorder = IncidentRecorder(timeline, mothlight)
        first.succeed()
        assertTrue(recorder.isRetained(first.id))
        repeat(47) { recorder.recordLog(first, LogEntry("event-$it", it.toLong(), LogLevel.INFO, "tag", "message")) }
        assertEquals(0L, imported(report(recorder, first.id)).omittedLinks)
        recorder.recordLog(first, LogEntry("event-47", 47, LogLevel.INFO, "tag", "message"))
        assertEquals(0L, imported(report(recorder, first.id)).omittedLinks)
        val next = timeline.begin("next")
        assertFalse(recorder.isRetained(first.id))
        assertTrue(recorder.isRetained(next.id))
        assertEquals(IncidentPreview.Unavailable, recorder.preview(first.id))
        assertEquals(1, recorder.linkedOperationCount)
        recorder.recordLog(first, LogEntry("late", 48, LogLevel.INFO, "tag", "message"))
        assertEquals(0, recorder.linkedOperationCount)
        recorder.recordLog(next, LogEntry("live", 49, LogLevel.WARN, "tag", "message"))
        assertEquals(1, recorder.linkedOperationCount)
        assertEquals(listOf(ImportedReportEvent.Log(LogLevel.WARN)), imported(report(recorder, next.id)).events)
    }

    private fun report(recorder: IncidentRecorder, id: OperationId) =
        assertIs<IncidentPreview.Ready>(recorder.preview(id))

    private fun imported(preview: IncidentPreview.Ready) =
        assertIs<ReportImport.Opened>(importMothlightReport(preview.json.encodeToByteArray())).report
}
