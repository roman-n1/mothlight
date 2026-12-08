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
}
