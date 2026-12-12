package io.github.mothlight.sample

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.mothlight.*
import io.github.mothlight.compose.*
import kotlinx.coroutines.CompletableDeferred
import java.io.IOException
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

    @Test fun readsSecondIncidentWithoutReplacingBaselineOrPickingItAgain() =
        runDesktopComposeUiTest(width = 320, height = 780) {
            val incident = """
                {"format":"mothlight.incident/1","operation":{"format":"mothlight.operation/1","operationId":2,
                "status":"failed","elapsedMillis":71,"omittedSteps":0,"steps":[
                  {"sequence":1,"outcome":"succeeded","elapsedMillis":60},
                  {"sequence":2,"outcome":"failed","elapsedMillis":71}]},
                "omittedLinks":0,"events":[{"kind":"http","outcome":"response","statusCode":503,"durationMillis":12}]}
            """.trimIndent()
            val files = ArrayDeque(listOf(orderedFile("fetch", "decode"), incident))
            val tool = reportViewerTool({ ReportFileSelection.Bytes(files.removeFirst().encodeToByteArray()) })
            val mothlight = Mothlight()
            setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), MothlightTools(listOf(tool))) } }
            onNodeWithTag("report-viewer-open").performClick()
            onNodeWithTag("report-viewer-next").performClick()
            onNodeWithTag("report-viewer-checkpoint").assertTextEquals("Recorded checkpoint: decode")
            onNodeWithTag("report-compare-open").performClick()
            onNodeWithTag("report-compare-unavailable").assertIsDisplayed()

            onNodeWithTag("report-inspect-second").performClick()
            onNodeWithText("Second report", substring = false).assertIsDisplayed()
            onNodeWithText("HTTP 503 · 12 ms").assertIsDisplayed()
            onNodeWithTag("report-viewer-next").performClick()
            onNodeWithTag("report-viewer-step").assertTextEquals("Step 2 · Failed · +71 ms")
            onNodeWithTag("report-inspect-back").performClick()
            onNodeWithTag("report-compare-unavailable").assertIsDisplayed()
            onNodeWithTag("report-inspect-first").performClick()
            onNodeWithTag("report-viewer-checkpoint").assertTextEquals("Recorded checkpoint: decode")
            onNodeWithText("HTTP 503 · 12 ms").assertDoesNotExist()
            onNodeWithTag("report-viewer-previous").performClick()
            onNodeWithTag("report-inspect-back").performClick()
            onNodeWithTag("report-inspect-second").performClick()
            onNodeWithTag("report-viewer-step").assertTextEquals("Step 2 · Failed · +71 ms")
            runOnIdle { assertTrue(files.isEmpty()) }
        }

    @Test fun preservesEachSelectionOnCancelledReplacementAndResetsOnlyTheNewSecondReport() =
        runDesktopComposeUiTest(width = 360, height = 780) {
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            var calls = 0
            val tool = reportViewerTool({
                when (++calls) {
                    1 -> ReportFileSelection.Bytes(orderedFile("fetch", "decode").encodeToByteArray())
                    2 -> ReportFileSelection.Bytes(orderedFile("fetch", "decode", failedKey = "decode").encodeToByteArray())
                    3 -> {
                        entered.complete(Unit)
                        release.await()
                        ReportFileSelection.Cancelled
                    }
                    4 -> ReportFileSelection.Bytes(orderedFile("decode").encodeToByteArray())
                    else -> error("Unexpected file open")
                }
            })
            val mothlight = Mothlight()
            setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), MothlightTools(listOf(tool))) } }
            onNodeWithTag("report-viewer-open").performClick()
            onNodeWithTag("report-viewer-next").performClick()
            onNodeWithTag("report-compare-open").performClick()
            onNodeWithTag("report-inspect-second").performClick()
            onNodeWithTag("report-viewer-next").performClick()
            onNodeWithTag("report-viewer-step").assertTextContains("Step 2 · Failed", substring = true)

            onNodeWithTag("report-compare-open").performClick()
            waitUntil { entered.isCompleted }
            onNodeWithTag("report-inspect-back").assertIsNotEnabled()
            runOnIdle { release.complete(Unit) }
            onNodeWithTag("report-viewer-step").assertTextContains("Step 2 · Failed", substring = true)
            onNodeWithTag("report-inspect-back").assertIsEnabled().performClick()
            onNodeWithTag("report-inspect-first").performClick()
            onNodeWithTag("report-viewer-step").assertTextContains("Step 2 · Succeeded", substring = true)
            onNodeWithTag("report-inspect-back").performClick()

            onNodeWithTag("report-compare-open").performClick()
            onNodeWithTag("report-inspect-second").performClick()
            onNodeWithTag("report-viewer-step").assertTextContains("Step 1 · Succeeded", substring = true)
            onNodeWithTag("report-viewer-next").assertIsNotEnabled()
            onNodeWithTag("report-inspect-back").performClick()
            onNodeWithTag("report-compare-back").performClick()
            onNodeWithTag("report-viewer-step").assertTextContains("Step 2 · Succeeded", substring = true)
            onNodeWithTag("report-inspect-second").assertDoesNotExist()
            runOnIdle { assertEquals(4, calls) }
        }

    @Test fun backIsRestoredAfterReadingTheReplacement() = backAfterReplacement(
        finish = { ReportFileSelection.Bytes(file(OperationStepOutcome.Succeeded, workflow, OperationStatus.Cancelled).encodeToByteArray()) },
        expectedSecondStatus = "Cancelled",
    )

    @Test fun backIsRestoredAfterCancellingTheReplacement() = backAfterReplacement(
        finish = { ReportFileSelection.Cancelled },
        expectedSecondStatus = "Failed",
    )

    @Test fun backIsRestoredAfterTheReplacementReadFails() = backAfterReplacement(
        finish = { throw IOException("synthetic read failure") },
        expectedSecondStatus = "Failed",
        failed = true,
    )

    private fun backAfterReplacement(
        finish: () -> ReportFileSelection,
        expectedSecondStatus: String,
        failed: Boolean = false,
    ) = runDesktopComposeUiTest(width = 480, height = 720) {
        val mothlight = Mothlight().apply { setEnabled(true) }
        val baseline = timeline(OperationStepOutcome.Succeeded).operations.value.single().exportComparableReport(workflow)
        val second = file(OperationStepOutcome.Failed, workflow)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var calls = 0
        val tool = reportViewerTool({
            when (++calls) {
                1 -> ReportFileSelection.Bytes(baseline.encodeToByteArray())
                2 -> ReportFileSelection.Bytes(second.encodeToByteArray())
                3 -> {
                    entered.complete(Unit)
                    release.await()
                    finish()
                }
                else -> error("Overlapping file selection")
            }
        })
        setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), MothlightTools(listOf(tool))) } }
        onNodeWithTag("report-viewer-open").performClick()
        val baselineStepText = onNodeWithTag("report-viewer-step").fetchSemanticsNode().config[SemanticsProperties.Text]
        onNodeWithTag("report-compare-open").performClick()
        onNodeWithTag("report-compare-open").performClick()
        waitUntil { entered.isCompleted }
        onNodeWithTag("report-compare-back").assertIsNotEnabled()
        onNodeWithTag("report-viewer-open").assertIsNotEnabled()
        onNodeWithTag("report-compare-open").assertIsNotEnabled()
        onNodeWithTag("report-viewer-close").assertIsNotEnabled()
        runOnIdle { release.complete(Unit) }

        onNodeWithTag("report-compare-back").assertIsEnabled()
        onNodeWithTag("report-compare-second-status").assertTextEquals("Second report status: $expectedSecondStatus")
        val error = onNodeWithTag("report-viewer-error")
        if (failed) error.assertIsDisplayed() else error.assertDoesNotExist()
        onNodeWithTag("report-compare-back").performClick()
        error.assertDoesNotExist()
        onNodeWithTag("report-compare-back").assertDoesNotExist()
        assertEquals(baselineStepText, onNodeWithTag("report-viewer-step").fetchSemanticsNode().config[SemanticsProperties.Text])
        runOnIdle { assertEquals(3, calls) }
    }

    @Test fun showsBothReportedStatusesEvenWhenIdenticalCheckpointsCannotExplainTheFailure() =
        runDesktopComposeUiTest(width = 360, height = 680) {
            val mothlight = Mothlight().apply { setEnabled(true) }
            val files = ArrayDeque(listOf(
                file(OperationStepOutcome.Succeeded, workflow),
                file(OperationStepOutcome.Succeeded, workflow, OperationStatus.Failed),
                file(OperationStepOutcome.Succeeded, ReportWorkflow.Key("avatar.refresh"), OperationStatus.Running),
                file(OperationStepOutcome.Succeeded, workflow),
            ))
            val tool = reportViewerTool({ ReportFileSelection.Bytes(files.removeFirst().encodeToByteArray()) })
            setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), MothlightTools(listOf(tool))) } }
            onNodeWithTag("report-viewer-open").performClick()
            onNodeWithTag("report-compare-open").performClick()
            onNodeWithTag("report-compare-baseline-status").assertIsDisplayed().assertTextEquals("Baseline report status: Succeeded")
            onNodeWithTag("report-compare-second-status").assertIsDisplayed().assertTextEquals("Second report status: Failed")
            onNodeWithTag("report-compare-equal-checkpoints").assertIsDisplayed().assertTextEquals(
                "The reports show different overall statuses. No outcome differences among matched checkpoints.",
            )
            onNodeWithTag("report-compare-key:reader.refresh.decode").assertDoesNotExist()
            onNodeWithTag("report-compare-open").performClick()
            onNodeWithTag("report-compare-unavailable").assertIsDisplayed()
            onNodeWithTag("report-compare-baseline-status").assertTextEquals("Baseline report status: Succeeded")
            onNodeWithTag("report-compare-second-status").assertTextEquals("Second report status: Running")
            onNodeWithTag("report-compare-equal-checkpoints").assertDoesNotExist()
            onNodeWithTag("report-compare-open").performClick()
            onNodeWithTag("report-compare-second-status").assertTextEquals("Second report status: Succeeded")
            onNodeWithTag("report-compare-equal-checkpoints").assertTextEquals("No outcome differences among matched checkpoints.")
        }

    @Test fun showsRecordedOrderSeparatelyFromMatchingOutcomes() =
        runDesktopComposeUiTest(width = 360, height = 720) {
            val files = ArrayDeque(listOf(
                orderedFile("fetch", "decode", "commit"),
                orderedFile("fetch", "commit", "decode"),
                orderedFile("fetch", "decode", "commit"),
            ))
            val tool = reportViewerTool({ ReportFileSelection.Bytes(files.removeFirst().encodeToByteArray()) })
            val mothlight = Mothlight().apply { setEnabled(true) }
            setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), MothlightTools(listOf(tool))) } }
            onNodeWithTag("report-viewer-open").performClick()
            onNodeWithTag("report-compare-open").performClick()
            onNodeWithTag("report-compare-baseline-status").assertTextEquals("Baseline report status: Succeeded")
            onNodeWithTag("report-compare-second-status").assertTextEquals("Second report status: Succeeded")
            onNodeWithTag("report-compare-equal-checkpoints").assertTextEquals("No outcome differences among matched checkpoints.")
            onNodeWithTag("report-compare-recorded-order").assertIsDisplayed()
            onNodeWithTag("report-compare-order-baseline").assertTextEquals("First report: decode → commit")
            onNodeWithTag("report-compare-order-second").assertTextEquals("Second report: commit → decode")
            onNodeWithTag("report-compare-open").performClick()
            onNodeWithTag("report-compare-recorded-order").assertDoesNotExist()
        }

    @Test fun ignoresUnmatchedAndRepeatedKeysButShowsAReversalInPartialCaptures() =
        runDesktopComposeUiTest(width = 360, height = 720) {
            val files = ArrayDeque(listOf(
                orderedFile("fetch", "decode", "commit", "publish"),
                orderedFile("fetch", "unkeyed", "publish", "publish", "commit"),
                orderedFile("commit", "unkeyed", "publish", "publish", "fetch", failedKey = "fetch"),
            ))
            val tool = reportViewerTool({ ReportFileSelection.Bytes(files.removeFirst().encodeToByteArray()) })
            val mothlight = Mothlight().apply { setEnabled(true) }
            setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), MothlightTools(listOf(tool))) } }
            onNodeWithTag("report-viewer-open").performClick()
            onNodeWithTag("report-compare-open").performClick()
            onNodeWithTag("report-compare-recorded-order").assertDoesNotExist()
            onNodeWithTag("report-compare-open").performClick()
            onNodeWithTag("report-compare-recorded-order").assertIsDisplayed()
            onNodeWithTag("report-compare-order-baseline").assertTextEquals("First report: fetch → commit")
            onNodeWithTag("report-compare-order-second").assertTextEquals("Second report: commit → fetch")
            onNodeWithText("First outcome difference").assertIsDisplayed()
            onNodeWithTag("report-compare-key:fetch").assertIsDisplayed()
        }

    private fun orderedFile(vararg keys: String, failedKey: String = ""): String = OperationTimeline().apply {
        begin("Synthetic report").apply {
            keys.forEach { key ->
                if (key == "unkeyed") step("Unkeyed", OperationStepOutcome.Succeeded)
                else checkpoint(OperationStepKey.Checkpoint(key), key,
                    if (key == failedKey) OperationStepOutcome.Failed else OperationStepOutcome.Succeeded)
            }
            if (failedKey.isEmpty()) succeed() else fail()
        }
    }.operations.value.single().exportComparableReport(workflow)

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

    private fun terminalStatusFor(outcome: OperationStepOutcome) =
        if (outcome == OperationStepOutcome.Failed) OperationStatus.Failed else OperationStatus.Succeeded

    private fun timeline(
        outcome: OperationStepOutcome,
        status: OperationStatus = terminalStatusFor(outcome),
    ) = OperationTimeline().apply {
        begin("private-operation").apply {
            checkpoint(checkpoint, "private-step", outcome)
            when (status) {
                OperationStatus.Running -> Unit
                OperationStatus.Succeeded -> succeed()
                OperationStatus.Failed -> fail()
                OperationStatus.Cancelled -> cancel()
            }
        }
    }

    private fun file(
        outcome: OperationStepOutcome,
        workflow: ReportWorkflow.Key,
        status: OperationStatus = terminalStatusFor(outcome),
    ): String = timeline(outcome, status).operations.value.single().exportComparableReport(workflow)
}
