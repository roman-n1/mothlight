package io.github.mothlight.sample

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.mothlight.*
import io.github.mothlight.compose.*
import java.nio.file.Files
import kotlin.test.*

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

    @Test fun desktopFileReadStopsAfterOneByteBeyondTheCap() {
        val path = Files.createTempFile("mothlight-report-limit-", ".json")
        try {
            Files.write(path, ByteArray(MothlightReportImportLimit * 3))
            assertEquals(MothlightReportImportLimit + 1, readDesktopReport(path).size)
        } finally { Files.deleteIfExists(path) }
    }
}
