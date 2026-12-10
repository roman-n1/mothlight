package io.github.mothlight.sample

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.mothlight.*
import io.github.mothlight.compose.*
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class ReportComparisonUiTest {
    private val workflow = ReportWorkflow.Key("reader.refresh")
    private val checkpoint = OperationStepKey.Checkpoint("reader.refresh.decode")

    @Test fun comparesSecondFileWithoutTouchingTheFirstReportOrLiveOperations() =
        runDesktopComposeUiTest(width = 480, height = 680) {
            val mothlight = Mothlight().apply { setEnabled(true) }
            val live = OperationTimeline().apply { begin("live only").succeed() }
            val before = live.operations.value
            val files = ArrayDeque(listOf(
                file(OperationStepOutcome.Succeeded, workflow),
                file(OperationStepOutcome.Failed, workflow),
                file(OperationStepOutcome.Failed, ReportWorkflow.Key("avatar.refresh")),
            ))
            val tool = reportViewerTool({ ReportFileSelection.Bytes(files.removeFirst().encodeToByteArray()) })
            setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), MothlightTools(listOf(tool))) } }
            onNodeWithTag("report-viewer-open").performClick()
            onNodeWithTag("report-compare-open").performClick()
            onNodeWithTag("report-compare-key:reader.refresh.decode").assertIsDisplayed()
            onNodeWithTag("report-compare-back").performClick()
            onNodeWithTag("report-viewer-step").assertIsDisplayed()
            onNodeWithTag("report-compare-open").performClick()
            onNodeWithTag("report-compare-unavailable").assertIsDisplayed()
            onNodeWithTag("report-compare-key:reader.refresh.decode").assertDoesNotExist()
            runOnIdle { assertEquals(before, live.operations.value) }
        }

    @Test fun exportsComparisonIdsOnlyAfterExplicitOptInAndSharesExactPreview() =
        runDesktopComposeUiTest(width = 480, height = 680) {
            val mothlight = Mothlight().apply { setEnabled(true) }
            val timeline = timeline(OperationStepOutcome.Failed)
            val shares = mutableListOf<String>()
            val tool = comparableOperationTimelineTool(timeline, { workflow }, { shares += it })
            setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), MothlightTools(listOf(tool))) } }
            onNodeWithTag("operation-row:${timeline.operations.value.single().id.value}").performClick()
            onNodeWithTag("operation-report-open").performClick()
            val preview = onNodeWithTag("operation-report-json")
            preview.assertTextContains("mothlight.operation/1", substring = true)
            onNodeWithTag("operation-report-comparable").performClick()
            val reviewed = preview.fetchSemanticsNode().config[SemanticsProperties.Text].single().text
            assertContains(reviewed, "reader.refresh.decode")
            assertFalse("private-operation" in reviewed || "private-step" in reviewed)
            runOnIdle { assertTrue(shares.isEmpty()) }
            onNodeWithTag("operation-report-share").performClick()
            runOnIdle { assertEquals(listOf(reviewed), shares) }
        }

    private fun timeline(outcome: OperationStepOutcome) = OperationTimeline().apply {
        begin("private-operation").apply {
            checkpoint(checkpoint, "private-step", outcome)
            if (outcome == OperationStepOutcome.Failed) fail() else succeed()
        }
    }

    private fun file(outcome: OperationStepOutcome, workflow: ReportWorkflow.Key): String =
        timeline(outcome).operations.value.single().exportComparableReport(workflow)
}
