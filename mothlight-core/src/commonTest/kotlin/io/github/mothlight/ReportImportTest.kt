package io.github.mothlight

import kotlin.test.*

class ReportImportTest {
    @Test fun exportedOperationOpensWithRecordedStepsOnly() {
        val live = OperationTimeline()
        val handle = live.begin("Catalog")
        handle.step("HTTP request", OperationStepOutcome.Started)
        handle.step("Read cache", OperationStepOutcome.Skipped)
        handle.fail()
        val before = live.operations.value
        val report = assertIs<ReportImport.Opened>(importMothlightReport(
            before.single().exportReport(OperationReportLabels.Include).encodeToByteArray(),
        )).report
        assertEquals(handle.id.value, report.operationId)
        assertEquals(OperationStatus.Failed, report.status)
        assertEquals(listOf("HTTP request", "Read cache"), report.steps.map { it.label })
        assertEquals(listOf(1L, 2L), report.steps.map { it.sequence })
        assertFalse(report.incident)
        assertEquals(before, live.operations.value)
    }

    @Test fun actualIncidentRoundTripOnlyRetainsKnownMetadata() {
        val mothlight = Mothlight().apply { setEnabled(true) }
        val timeline = OperationTimeline()
        val recorder = IncidentRecorder(timeline, mothlight)
        val operation = timeline.begin("secret-name")
        val network = mothlight.network
        val http = network.recordStart("GET", "https://private.example", emptyMap(), "secret-body", 0)
        recorder.linkHttp(operation, network, http)
        network.recordSuccess(http, 503, emptyMap(), "", 42)
        recorder.recordSql(operation, "select 'secret-sql'", 14, 8, SqlOutcome.Failed("fixture"))
        recorder.recordLog(operation, LogEntry("secret-id", 1, LogLevel.ERROR, "secret-tag", "secret-message"))
        operation.fail()
        val json = assertIs<IncidentPreview.Ready>(recorder.preview(operation.id)).json
        val report = assertIs<ReportImport.Opened>(importMothlightReport(json.encodeToByteArray())).report
        assertTrue(report.incident)
        assertEquals(listOf(ImportedReportEvent.HttpResponse(503, 42), ImportedReportEvent.Sql(false, 8),
            ImportedReportEvent.Log(LogLevel.ERROR)), report.events)
        assertTrue(report.label.isEmpty())
        assertFalse("secret" in report.toString())
    }

    @Test fun rejectsOversizeInvalidUtf8UnknownVersionAndExcessiveDepth() {
        fun rejected(bytes: ByteArray, expected: ReportImportError) =
            assertEquals(ReportImport.Rejected(expected), importMothlightReport(bytes))
        rejected(ByteArray(MothlightReportImportLimit + 1), ReportImportError.TooLarge)
        rejected(byteArrayOf(0xC0.toByte(), 0xAF.toByte()), ReportImportError.Invalid)
        rejected("""{"format":"mothlight.operation/2"}""".encodeToByteArray(), ReportImportError.UnsupportedFormat)
        val hostile = """{"format":"mothlight.operation/1","nested":""" + "[".repeat(64) + "0" + "]".repeat(64) + "}"
        rejected(hostile.encodeToByteArray(), ReportImportError.Invalid)
        rejected("""{"format":"mothlight.operation/1","operationId":true}""".encodeToByteArray(), ReportImportError.Invalid)
    }

    @Test fun escapedBracketsAndQuotesInLabelsDoNotCountTowardDepth() {
        val timeline = OperationTimeline()
        val label = """a { quoted " label with ] bracket""" + '\u202E'
        timeline.begin(label).succeed()
        val bytes = timeline.operations.value.single().exportReport(OperationReportLabels.Include).encodeToByteArray()
        val report = assertIs<ReportImport.Opened>(importMothlightReport(bytes)).report
        assertEquals(label.dropLast(1), report.label)
    }
}
