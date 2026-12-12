package io.github.mothlight.sample

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.mothlight.*
import io.github.mothlight.compose.*
import java.nio.file.Files
import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource

@OptIn(ExperimentalTestApi::class)
class ReportViewerUiTest {
    @Test fun opensStepsSeparatelyAndKeepsLastReportOnInvalidFile() =
        runDesktopComposeUiTest(width = 480, height = 680) {
            val mothlight = Mothlight().apply { setEnabled(true) }
            val live = OperationTimeline()
            live.begin("Current operations").succeed()
            val frozenLive = live.operations.value
            val file = OperationTimeline()
            val operation = file.begin("Imported Catalog")
            operation.step("Test first action", OperationStepOutcome.Started)
            operation.step("Test second action", OperationStepOutcome.Failed)
            operation.fail()
            val path = Files.createTempFile("mothlight-report-fixture-", ".json")
            try {
                Files.writeString(path, file.operations.value.single().exportReport(OperationReportLabels.Include))
                val tool = reportViewerTool({ ReportFileSelection.Bytes(readDesktopReport(path)) })
                setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), MothlightTools(listOf(tool))) } }
                onNodeWithTag("report-viewer-open").performClick()
                onNodeWithText("Imported Catalog").assertIsDisplayed()
                onNodeWithText("Test first action").assertIsDisplayed()
                onNodeWithTag("report-viewer-checkpoint").assertDoesNotExist()
                onNodeWithTag("report-viewer-next").performClick()
                onNodeWithText("Test second action").assertIsDisplayed()
                onNodeWithTag("report-viewer-previous").performClick()
                onNodeWithText("Test first action").assertIsDisplayed()
                runOnIdle { Files.writeString(path, "not a report") }
                onNodeWithTag("report-viewer-open").performClick()
                onNodeWithTag("report-viewer-error").assertIsDisplayed()
                onNodeWithText("Imported Catalog").assertIsDisplayed()
                onNodeWithTag("report-viewer-close").performClick()
                onNodeWithTag("report-viewer-details").assertDoesNotExist()
                runOnIdle { assertEquals(frozenLive, live.operations.value) }
            } finally { Files.deleteIfExists(path) }
        }

    @Test fun identifiesTheFailedLeafCheckpointWithoutASecondReport() =
        runDesktopComposeUiTest(width = 480, height = 680) {
            val clock = TestTimeSource()
            val timeline = OperationTimeline(timeSource = clock)
            with(timeline.begin("Fixture catalog refresh")) {
                clock += 60.milliseconds
                checkpoint(OperationStepKey.Checkpoint("reader.catalog.http"), "Fixture request", OperationStepOutcome.Succeeded)
                clock += 7.milliseconds
                checkpoint(OperationStepKey.Checkpoint("reader.catalog.decode"), "Fixture validation", OperationStepOutcome.Failed)
                clock += 4.milliseconds
                checkpoint(OperationStepKey.Checkpoint("reader.catalog.commit"), "Fixture database write", OperationStepOutcome.Skipped)
                fail()
            }
            val report = timeline.operations.value.single().exportComparableReport(ReportWorkflow.Key("reader.catalog.refresh"))
            val mothlight = Mothlight()
            var opens = 0
            val tool = reportViewerTool({
                opens++
                ReportFileSelection.Bytes(report.encodeToByteArray())
            })
            setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), MothlightTools(listOf(tool))) } }
            onNodeWithTag("report-viewer-open").performClick()
            onNodeWithTag("report-viewer-next").performClick()
            onNodeWithTag("report-viewer-step").assertTextEquals("Step 2 · Failed · +67 ms")
            onNodeWithTag("report-viewer-checkpoint").assertIsDisplayed().assertTextEquals("Recorded checkpoint: reader.catalog.decode")
            onNodeWithText("Fixture validation").assertDoesNotExist()
            runOnIdle { assertEquals(1, opens) }
        }

    @Test fun followsSelectedSequenceAcrossUnkeyedStepsAndWrapsLongKeys() =
        runDesktopComposeUiTest(width = 320, height = 680) {
            val longKey = "a".repeat(80)
            val timeline = OperationTimeline(stepCapacity = 3)
            with(timeline.begin("Fixture workflow")) {
                step("Evicted step", OperationStepOutcome.Succeeded)
                checkpoint(OperationStepKey.Checkpoint(longKey), "Long checkpoint", OperationStepOutcome.Succeeded)
                step("Unkeyed step", OperationStepOutcome.Succeeded)
                checkpoint(OperationStepKey.Checkpoint("finalize"), "Last checkpoint", OperationStepOutcome.Succeeded)
                succeed()
            }
            val report = timeline.operations.value.single().exportComparableReport(ReportWorkflow.Key("fixture.workflow"))
            val mothlight = Mothlight()
            val tool = reportViewerTool({ ReportFileSelection.Bytes(report.encodeToByteArray()) })
            setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), MothlightTools(listOf(tool))) } }
            onNodeWithTag("report-viewer-open").performClick()
            val checkpoint = onNodeWithTag("report-viewer-checkpoint")
            onNodeWithTag("report-viewer-step").assertTextContains("Step 2", substring = true)
            checkpoint.assertIsDisplayed().assertTextEquals("Recorded checkpoint: $longKey")
            val layouts = mutableListOf<TextLayoutResult>()
            checkpoint.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertTrue(layouts.single().lineCount > 1)
            assertFalse(layouts.single().hasVisualOverflow)

            onNodeWithTag("report-viewer-next").performClick()
            onNodeWithTag("report-viewer-step").assertTextContains("Step 3", substring = true)
            checkpoint.assertDoesNotExist()
            onNodeWithTag("report-viewer-next").performClick()
            checkpoint.assertTextEquals("Recorded checkpoint: finalize")
            onNodeWithTag("report-viewer-previous").performClick()
            checkpoint.assertDoesNotExist()
            onNodeWithTag("report-viewer-previous").performClick()
            checkpoint.assertTextEquals("Recorded checkpoint: $longKey")
        }

    @Test fun desktopFileReadStopsAfterOneByteBeyondTheCap() {
        val path = Files.createTempFile("mothlight-report-limit-", ".json")
        try {
            Files.write(path, ByteArray(MothlightReportImportLimit * 3))
            assertEquals(MothlightReportImportLimit + 1, readDesktopReport(path).size)
        } finally { Files.deleteIfExists(path) }
    }
}
