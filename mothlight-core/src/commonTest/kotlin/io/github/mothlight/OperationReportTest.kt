package io.github.mothlight

import kotlinx.serialization.json.*
import kotlin.test.*

class OperationReportTest {
    @Test fun metadataDefaultsOmitBothLabelKindsAndDoNotIncludeAnotherOperation() {
        val timeline = OperationTimeline(stepCapacity = 1)
        val selected = timeline.begin("private-operation")
        val unrelated = timeline.begin("unrelated-operation")
        selected.step("omitted-step", OperationStepOutcome.Started)
        unrelated.step("unrelated-step", OperationStepOutcome.Succeeded)
        selected.step("private-step", OperationStepOutcome.Failed)
        selected.fail()

        val snapshot = timeline.operations.value.single { it.id == selected.id }
        val text = snapshot.exportReport()
        val decoded = Json.parseToJsonElement(text).jsonObject
        assertEquals("mothlight.operation/1", decoded.getValue("format").jsonPrimitive.content)
        assertEquals(selected.id.value, decoded.getValue("operationId").jsonPrimitive.long)
        assertEquals("failed", decoded.getValue("status").jsonPrimitive.content)
        assertEquals(1L, decoded.getValue("omittedSteps").jsonPrimitive.long)
        val step = decoded.getValue("steps").jsonArray.single().jsonObject
        assertEquals(2L, step.getValue("sequence").jsonPrimitive.long)
        assertEquals("failed", step.getValue("outcome").jsonPrimitive.content)
        assertFalse("label" in decoded)
        assertFalse("label" in step)
        assertFalse(text.contains("private") || text.contains("unrelated") || text.contains("omitted-step"))
    }

    @Test fun explicitLabelsAreEscapedAndReportIsBoundedToNewestSteps() {
        val timeline = OperationTimeline()
        val selected = timeline.begin("report\n\"label\"")
        val snapshot = timeline.operations.value.single().copy(
            steps = (1..150).map { OperationStep(it.toLong(), "step-$it", OperationStepOutcome.Succeeded, it.toLong()) },
            recordedStepCount = 150,
        )

        val decoded = Json.parseToJsonElement(snapshot.exportReport(OperationReportLabels.Include)).jsonObject
        assertEquals("report\n\"label\"", decoded.getValue("label").jsonPrimitive.content)
        assertEquals(selected.id.value, decoded.getValue("operationId").jsonPrimitive.long)
        assertEquals(22L, decoded.getValue("omittedSteps").jsonPrimitive.long)
        val steps = decoded.getValue("steps").jsonArray
        assertEquals(128, steps.size)
        assertEquals("step-23", steps.first().jsonObject.getValue("label").jsonPrimitive.content)
        assertEquals("step-150", steps.last().jsonObject.getValue("label").jsonPrimitive.content)
    }
    @Test fun exportsExactElapsedTimesAndKeepsOmittedCountNonnegative() {
        val timeline = OperationTimeline()
        val handle = timeline.begin("operation")
        val snapshot = timeline.operations.value.single().copy(
            status = OperationStatus.Succeeded,
            elapsedMillis = 18,
            steps = listOf(
                OperationStep(1L, "load", OperationStepOutcome.Started, 3),
                OperationStep(2L, "store", OperationStepOutcome.Succeeded, 11),
            ),
            // A manually constructed snapshot can report fewer recorded steps.
            recordedStepCount = 1,
        )
        val exported = snapshot.exportReport()
        val fields = Json.parseToJsonElement(exported).jsonObject
        assertEquals(setOf("format", "operationId", "status", "elapsedMillis", "omittedSteps", "steps"), fields.keys)
        assertEquals(handle.id.value, fields.getValue("operationId").jsonPrimitive.long)
        assertEquals("succeeded", fields.getValue("status").jsonPrimitive.content)
        assertEquals(18L, fields.getValue("elapsedMillis").jsonPrimitive.long)
        assertEquals(0L, fields.getValue("omittedSteps").jsonPrimitive.long)
        assertTrue(exported.lines().size > 1)
        val steps = fields.getValue("steps").jsonArray.map { it.jsonObject }
        assertEquals(listOf(3L, 11L), steps.map { it.getValue("elapsedMillis").jsonPrimitive.long })
        assertEquals(listOf("started", "succeeded"), steps.map { it.getValue("outcome").jsonPrimitive.content })
        assertTrue(steps.all { it.keys == setOf("sequence", "outcome", "elapsedMillis") })
        val withLargeCount = Json.parseToJsonElement(
            snapshot.copy(recordedStepCount = Long.MAX_VALUE).exportReport(),
        ).jsonObject
        assertEquals(Long.MAX_VALUE - 2, withLargeCount.getValue("omittedSteps").jsonPrimitive.long)
    }

    @Test fun trimsBothOptInLabelsWithoutChangingTheOriginalSnapshot() {
        val timeline = OperationTimeline()
        timeline.begin("operation")
        val operationPrefix = "a".repeat(120)
        val stepPrefix = "b".repeat(120)
        val snapshot = timeline.operations.value.single().copy(
            label = operationPrefix + "operation-tail",
            steps = listOf(OperationStep(1L, stepPrefix + "step-tail", OperationStepOutcome.Started, 0)),
            recordedStepCount = 1,
        )
        val decoded = Json.parseToJsonElement(snapshot.exportReport(OperationReportLabels.Include)).jsonObject
        assertEquals(operationPrefix, decoded.getValue("label").jsonPrimitive.content)
        val step = decoded.getValue("steps").jsonArray.single().jsonObject
        assertEquals(stepPrefix, step.getValue("label").jsonPrimitive.content)
        assertEquals(operationPrefix + "operation-tail", snapshot.label)
        assertEquals(stepPrefix + "step-tail", snapshot.steps.single().label)
    }
}
