package io.github.mothlight

import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ReportImportBoundaryTest {
    @Test fun acceptsExactByteAndDepthLimits() {
        val json = operation()
        val atLimit = json.padEnd(MothlightReportImportLimit)
        assertIs<ReportImport.Opened>(read(atLimit))
        reject(atLimit + " ", ReportImportError.TooLarge)
        assertIs<ReportImport.Opened>(read("\uFEFF" + json))
        val prefix = json.dropLast(1) + ",\"extra\":"
        fun nested(depth: Int) = prefix + "[".repeat(depth - 1) + "0" + "]".repeat(depth - 1) + "}"
        assertIs<ReportImport.Opened>(read(nested(12)))
        reject(nested(13))
        reject("]" + json)
        reject(json.dropLast(1))
        reject(json.dropLast(1) + ",\"note\":\"unfinished")
        // Balanced delimiters alone don't make valid JSON.
        reject(json.dropLast(1) + ",}")
    }

    @Test fun framingGuardRejectsAnUnbalancedPrefixBeforeJsonParsing() {
        assertFalse(hasBoundedReportStructure("}{"))
        assertFalse(hasBoundedReportStructure("{"))
        assertFalse(hasBoundedReportStructure("\"incomplete"))
        assertTrue(hasBoundedReportStructure("""["not depth: } [ \""]"""))
    }

    @Test fun validatesStepCountsSequenceAndElapsedBoundaries() {
        val steps = (1..128).joinToString(",") { step(it, 5) }
        val report = opened(operation(steps = steps, elapsed = "5"))
        assertEquals(128, report.steps.size)
        assertEquals(5L, report.elapsedMillis)
        assertEquals(5L, report.steps.last().elapsedMillis)
        assertTrue(report.steps.all { it.outcome == OperationStepOutcome.Succeeded })
        reject(operation(steps = "$steps,${step(129, 5)}", elapsed = "5"))
        for (invalidSteps in listOf(
            step(0, 0), step(1, -1), step(1, 6),
            """{"sequence":1,"outcome":"unknown","elapsedMillis":0}""",
            "${step(1, 0)},${step(1, 1)}",
            "${step(2, 0)},${step(1, 1)}",
            "${step(1, 4)},${step(2, 3)}",
        )) reject(operation(steps = invalidSteps, elapsed = "5"))
        reject(operation(id = "0"))
        reject(operation(id = "-1"))
        reject(operation(id = "\"1\""))
        reject(operation(elapsed = "-1"))
        reject(operation(status = "\"unknown\""))
        reject(operation(status = "0"))
        reject(operation().replace("\"omittedSteps\":3,", ""))
        assertEquals(3L, opened(operation()).omittedSteps)
    }

    @Test fun preservesOnlySafeLabelCharactersAndKeepsTheLengthLimit() {
        val label = "AB\u0000\u001F\u007F\u202A\u202E\u2066\u2069" +
            "\u2029\u202F\u2065\u206A\\\"[]{}tail"
        val expected = "AB\u2029\u202F\u2065\u206A\\\"[]{}tail"
        assertEquals(expected, opened(operation(label = JsonPrimitive(label).toString())).label)
        assertEquals("a".repeat(120), opened(operation(label = JsonPrimitive("a".repeat(120)).toString())).label)
        reject(operation(label = JsonPrimitive("a".repeat(121)).toString()))
        assertEquals("", opened(operation().replace(",\"label\":\"fixture\"", "")).label)
        reject(operation(label = "true"))
    }

    @Test fun readsEverySupportedIncidentEventAndRejectsBadMetadata() {
        val events = listOf(
            """{"kind":"http","outcome":"response","statusCode":999,"durationMillis":7}""",
            """{"kind":"http","outcome":"failed","durationMillis":0}""",
            """{"kind":"http","outcome":"in_progress"}""",
            """{"kind":"http","outcome":"unavailable"}""",
            """{"kind":"sql","outcome":"succeeded","durationMillis":6}""",
            """{"kind":"sql","outcome":"failed","durationMillis":4}""",
            """{"kind":"sql","outcome":"unavailable"}""",
            """{"kind":"log","level":"warn"}""",
            """{"kind":"log","outcome":"unavailable"}""",
        )
        val report = opened(incident(events))
        assertTrue(report.incident)
        assertEquals(2L, report.omittedLinks)
        assertEquals(listOf(
            ImportedReportEvent.HttpResponse(999, 7),
            ImportedReportEvent.HttpFailed(0),
            ImportedReportEvent.HttpPending,
            ImportedReportEvent.Unavailable(ImportedReportEventKind.Http),
            ImportedReportEvent.Sql(true, 6),
            ImportedReportEvent.Sql(false, 4),
            ImportedReportEvent.Unavailable(ImportedReportEventKind.Sql),
            ImportedReportEvent.Log(LogLevel.WARN),
            ImportedReportEvent.Unavailable(ImportedReportEventKind.Log),
        ), report.events)
        val response = assertIs<ImportedReportEvent.HttpResponse>(report.events[0])
        assertEquals(999, response.statusCode)
        assertEquals(7L, response.durationMillis)
        val succeeded = assertIs<ImportedReportEvent.Sql>(report.events[4])
        val failed = assertIs<ImportedReportEvent.Sql>(report.events[5])
        assertTrue(succeeded.succeeded)
        assertFalse(failed.succeeded)
        assertEquals(6L, succeeded.durationMillis)
        val failedHttp = opened(incident(listOf(
            """{"kind":"http","outcome":"failed","durationMillis":11}""",
        )))
        assertEquals(11L, assertIs<ImportedReportEvent.HttpFailed>(failedHttp.events.single()).durationMillis)
        assertEquals(48, opened(incident(List(48) { events[2] })).events.size)
        reject(incident(List(49) { events[2] }))
        reject(incident(events, embedded = operation().replace("operation/1", "operation/2")))
        for (badEvent in listOf(
            events.first().replace("999", "1000"),
            events.first().replace("999", "-1"),
            """{"kind":"http","outcome":"unknown"}""",
            """{"kind":"sql","outcome":"unknown"}""",
            """{"kind":"log","outcome":"unknown"}""",
            """{"kind":"log","level":"unknown"}""",
            """{"kind":"unknown","outcome":"unavailable"}""",
        )) reject(incident(listOf(badEvent)))
    }

    @Test fun attachesComparisonKeysBySequenceRatherThanJsonOrder() {
        val embedded = operation(steps = (1..128).joinToString(",") { step(it, 0) })
        fun checkpoints(sequences: List<Int>) =
            sequences.joinToString(",") { """{"sequence":$it,"key":"phase.$it"}""" }

        val report = opened(comparison(embedded, checkpoints((128 downTo 1).toList())))
        assertEquals(ReportWorkflow.Key("fixture.workflow"), report.workflow)
        assertEquals((1L..128L).toList(), report.checkpoints.map { it.step.sequence })
        assertEquals((1..128).map { OperationStepKey.Checkpoint("phase.$it") }, report.checkpoints.map { it.key })
        reject(comparison(embedded, checkpoints((1..129).toList())))
        reject(comparison(embedded, checkpoints(listOf(1, 1))))
        reject(comparison(embedded, checkpoints(listOf(129))))
        reject(comparison(embedded.replace("operation/1", "operation/2"), checkpoints(listOf(1))))
    }

    @Test fun distinguishesExactFormatAndEventTokensFromSimilarUnknownTokens() {
        // For ASCII tokens these pairs have the same polynomial hash (31a + b),
        // yet the complete format/kind/outcome strings must still match exactly.
        fun differentToken(token: String): String =
            (token[0] + 1).toString() + (token[1] - 31) + token.drop(2)

        for ((token, document) in listOf(
            "mothlight.operation/1" to operation(),
            "mothlight.operation-comparison/1" to comparison(operation(), ""),
            "mothlight.incident/1" to incident(emptyList()),
        )) reject(document.replaceFirst(token, differentToken(token)), ReportImportError.UnsupportedFormat)

        for (kind in listOf("http", "sql", "log")) {
            reject(incident(listOf("""{"kind":"${differentToken(kind)}","outcome":"unavailable"}""")))
        }
        for ((kind, outcomes) in listOf(
            "http" to listOf("response", "failed", "in_progress", "unavailable"),
            "sql" to listOf("succeeded", "failed", "unavailable"),
        )) for (outcome in outcomes) {
            reject(incident(listOf(
                """{"kind":"$kind","outcome":"${differentToken(outcome)}","statusCode":503,"durationMillis":5}""",
            )))
        }
    }

    private fun read(json: String) = importMothlightReport(json.encodeToByteArray())

    private fun opened(json: String) = assertIs<ReportImport.Opened>(read(json)).report

    private fun reject(json: String, error: ReportImportError = ReportImportError.Invalid) =
        assertEquals(ReportImport.Rejected(error), read(json))

    private fun operation(
        id: String = "1",
        status: String = "\"succeeded\"",
        elapsed: String = "5",
        steps: String = "",
        label: String = "\"fixture\"",
    ) = """{"format":"mothlight.operation/1","operationId":$id,"status":$status,"elapsedMillis":$elapsed,"omittedSteps":3,"steps":[$steps],"label":$label}"""

    private fun step(sequence: Int, elapsed: Int) =
        """{"sequence":$sequence,"outcome":"succeeded","elapsedMillis":$elapsed}"""

    private fun incident(events: List<String>, embedded: String = operation()) =
        """{"format":"mothlight.incident/1","operation":$embedded,"omittedLinks":2,"events":[${events.joinToString(",")}]}"""

    private fun comparison(embedded: String, checkpoints: String) =
        """{"format":"mothlight.operation-comparison/1","operation":$embedded,"workflow":"fixture.workflow","checkpoints":[$checkpoints]}"""
}
