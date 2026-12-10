package io.github.mothlight

import kotlinx.serialization.json.*
import kotlin.test.*

class IncidentReportTest {
    @Test fun onlyExplicitlyLinkedEventsAreReadAndNoFreeformDataLeavesTheReport() {
        val mothlight = Mothlight().apply { setEnabled(true) }
        val timeline = OperationTimeline()
        val recorder = IncidentRecorder(timeline, mothlight)
        val operation = timeline.begin("private-operation")
        val unrelated = timeline.begin("private-other")
        operation.step("private-step", OperationStepOutcome.Started)
        val network = mothlight.network
        val linked = network.recordStart("private-method", "https://private-url.test/path", mapOf("private-header" to "raw"), "private-payload", 100)
        val notLinked = network.recordStart("GET", "https://other.test/", emptyMap(), "", 100)
        recorder.linkHttp(operation, network, linked)
        recorder.linkHttp(unrelated, network, notLinked)
        recorder.linkHttp(operation, network, linked)
        network.recordSuccess(linked, 503, emptyMap(), "private-result", 134)
        network.recordSuccess(notLinked, 200, emptyMap(), "", 101)
        recorder.recordSql(operation, "select 'private-sql'", 100, 13, SqlOutcome.Failed("private-error"))
        mothlight.sql.record("select 'nearby'", 100, 99)
        recorder.recordLog(operation, LogEntry("private-id", 100, LogLevel.ERROR, "private-tag", "private-message"))
        mothlight.logs.record(LogEntry("another", 100, LogLevel.DEBUG, "secondary", "not linked"))
        operation.fail()

        val preview = assertIs<IncidentPreview.Ready>(recorder.preview(operation.id))
        assertFalse(preview.json.contains("private") || preview.json.contains("http://") || preview.json.contains("https://"))
        val report = Json.parseToJsonElement(preview.json).jsonObject
        assertEquals("mothlight.incident/1", report.getValue("format").jsonPrimitive.content)
        assertEquals("failed", report.getValue("operation").jsonObject.getValue("status").jsonPrimitive.content)
        val events = report.getValue("events").jsonArray.map { it.jsonObject }
        assertEquals(listOf("http", "sql", "log"), events.map { it.getValue("kind").jsonPrimitive.content })
        assertEquals(setOf("kind", "statusCode", "durationMillis", "outcome"), events[0].keys)
        assertEquals("response", events[0].getValue("outcome").jsonPrimitive.content)
        assertEquals(503, events[0].getValue("statusCode").jsonPrimitive.int)
        assertEquals(34, events[0].getValue("durationMillis").jsonPrimitive.int)
        assertEquals(setOf("kind", "durationMillis", "outcome"), events[1].keys)
        assertEquals("failed", events[1].getValue("outcome").jsonPrimitive.content)
        assertEquals(13, events[1].getValue("durationMillis").jsonPrimitive.int)
        assertEquals(setOf("kind", "level"), events[2].keys)
        assertEquals("error", events[2].getValue("level").jsonPrimitive.content)
    }

    @Test fun boundedReferencesReportMissingEventsAndDoNotResurrectClearedOperations() {
        val mothlight = Mothlight(capacity = 2).apply { setEnabled(true) }
        val timeline = OperationTimeline(capacity = 1)
        val recorder = IncidentRecorder(timeline, mothlight)
        val op = timeline.begin("example")
        repeat(50) { recorder.recordLog(op, LogEntry("log-$it", it.toLong(), LogLevel.INFO, "tag", "message")) }
        val preview = assertIs<IncidentPreview.Ready>(recorder.preview(op.id))
        val json = Json.parseToJsonElement(preview.json).jsonObject
        val events = json.getValue("events").jsonArray.map { it.jsonObject }
        assertEquals(48, events.size)
        assertEquals(2, json.getValue("omittedLinks").jsonPrimitive.int)
        assertEquals(46, events.count { it["outcome"]?.jsonPrimitive?.content == "unavailable" })
        assertTrue(preview.json.length < 24_000)

        mothlight.logs.clear()
        mothlight.logs.record(LogEntry("log-49", 9, LogLevel.ERROR, "different tag", "different event"))
        val latest = assertIs<IncidentPreview.Ready>(recorder.preview(op.id))
        assertFalse(latest.json.contains("\"level\""))
        assertTrue(preview.json.contains("\"level\"")) // First review stays frozen.

        timeline.clear()
        recorder.recordSql(op, "select 1", 0, 0)
        assertEquals(IncidentPreview.Unavailable, recorder.preview(op.id))
        val new = timeline.begin("new")
        assertTrue(assertIs<IncidentPreview.Ready>(recorder.preview(new.id)).json.contains("\"events\": []"))
    }

    @Test fun rejectsDifferentInspectorTimelineAndInvalidIdsEvenWhenNumericIdsOverlap() {
        val mothlight = Mothlight().apply { setEnabled(true) }
        val other = Mothlight().apply { setEnabled(true) }
        val timeline = OperationTimeline()
        val operation = timeline.begin("correct")
        val foreign = OperationTimeline().begin("foreign")
        val recorder = IncidentRecorder(timeline, mothlight)
        val actual = mothlight.network.recordStart("GET", "https://test.example", emptyMap(), "", 0)
        val incorrect = other.network.recordStart("GET", "https://test.example", emptyMap(), "", 0)
        assertEquals(actual, incorrect)
        assertEquals(foreign.id, operation.id)
        recorder.linkHttp(foreign, mothlight.network, actual)
        recorder.linkHttp(operation, other.network, incorrect)
        recorder.linkHttp(operation, mothlight.network, "missing")
        recorder.linkSql(operation, 999)
        recorder.linkLog(operation, "missing")
        recorder.recordSql(operation, SqlTraceRecorder.PANEL_MARKER + "select 1", 0, 1)
        assertTrue(assertIs<IncidentPreview.Ready>(recorder.preview(operation.id)).json.contains("\"events\": []"))
    }
}
