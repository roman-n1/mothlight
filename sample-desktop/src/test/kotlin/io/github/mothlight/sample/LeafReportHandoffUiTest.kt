package io.github.mothlight.sample

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.mothlight.ImportedReportComparison
import io.github.mothlight.OperationId
import io.github.mothlight.OperationStatus
import io.github.mothlight.ReportImport
import io.github.mothlight.Status
import io.github.mothlight.compareImportedReports
import io.github.mothlight.importMothlightReport
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.createTempDirectory
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class LeafReportHandoffUiTest {
    @Test fun savesRealFixtureRunsAndComparesTheirFilesWithoutReplayingOperations() =
        runDesktopComposeUiTest(width = 1240, height = 900) {
            val directory = createTempDirectory("leaf-handoff")
            val baselineFile = directory.resolve("baseline.json")
            val failedFile = directory.resolve("failed.json")
            val saveTargets = ArrayDeque(listOf(baselineFile, failedFile))
            val openTargets = ArrayDeque(listOf(baselineFile, failedFile))
            val saves = AtomicInteger()
            val files = DesktopReportFiles(
                openPath = { _, _ -> openTargets.removeFirst() },
                savePath = { _, _ -> saves.incrementAndGet(); saveTargets.removeFirst() },
            )
            val lab = ReaderRefreshLab()
            val demo = lab.demo
            try {
                setContent {
                    DemoTheme(false) {
                        ReaderApp(false, {}, demo = demo, armRefreshFault = lab::armFault, reportFiles = files)
                    }
                }
                waitUntil(timeoutMillis = 15_000) {
                    demo.articles.value.any { it.title == ReaderRefreshLab.TITLE_A } && !demo.busy.value
                }
                val baseline = demo.operationTimeline.operations.value.single()
                assertEquals(OperationStatus.Succeeded, baseline.status)
                val before = demo.mothlight.network.transactions.value.map { it.sequenceNumber }.toSet()
                onNodeWithTag("leaf-refresh-fault").performClick()
                waitUntil(timeoutMillis = 10_000) { demo.error.value && !demo.busy.value }
                val captured = demo.operationTimeline.operations.value
                val failed = captured.last()
                assertEquals(OperationStatus.Failed, failed.status)
                assertEquals(listOf(200, 200, 200), demo.mothlight.network.transactions.value
                    .filterNot { it.sequenceNumber in before }.map { (it.status as Status.Completed).code })
                assertEquals(ReaderRefreshLab.TITLE_A, demo.articles.value.single().title)

                onNodeWithTag("debug-toggle").performClick()
                onNodeWithTag("dock-placement").performClick()
                onNodeWithTag("panel-tool-picker").performClick()
                onNodeWithTag("panel-tool-option-operations").performClick()
                onNodeWithTag("operation-row:${baseline.id.value}").performClick()
                onNodeWithTag("operation-report-open").performClick()
                onNodeWithTag("operation-report-comparable").performClick()
                onNodeWithTag("operation-report-cancel").performClick()
                runOnIdle { assertEquals(0, saves.get()); assertTrue(Files.notExists(baselineFile)) }
                onNodeWithTag("operation-back").performClick()

                saveReviewedComparison(baseline.id, baselineFile)
                saveReviewedComparison(failed.id, failedFile)
                assertEquals(2, saves.get())
                val first = assertIs<ReportImport.Opened>(importMothlightReport(Files.readAllBytes(baselineFile))).report
                val second = assertIs<ReportImport.Opened>(importMothlightReport(Files.readAllBytes(failedFile))).report
                val comparison = assertIs<ImportedReportComparison.Ready>(compareImportedReports(first, second))
                assertEquals(listOf("refresh.webdev.decode", "refresh.commit"), comparison.differences.map { it.key.value })
                onNodeWithTag("panel-tool-picker").performClick()
                onNodeWithTag("panel-tool-option-report-viewer").performClick()
                onNodeWithTag("report-viewer-open").performClick()
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodesWithTag("report-compare-open").fetchSemanticsNodes().isNotEmpty()
                }
                onNodeWithTag("report-compare-open").performClick()
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodesWithTag("report-compare-key:refresh.webdev.decode").fetchSemanticsNodes().isNotEmpty()
                }
                onNodeWithTag("report-compare-key:refresh.webdev.decode").assertIsDisplayed()
                onNodeWithTag("report-compare-key:refresh.design.http").assertDoesNotExist()
                onNodeWithTag("report-compare-key:refresh.kotlin.http").assertDoesNotExist()
                onNodeWithTag("report-compare-key:refresh.webdev.http").assertDoesNotExist()
                runOnIdle {
                    assertEquals(captured, demo.operationTimeline.operations.value)
                    assertEquals(ReaderRefreshLab.TITLE_A, demo.articles.value.single().title)
                }
            } finally {
                demo.close()
                directory.toFile().deleteRecursively()
            }
        }

    private fun ComposeUiTest.saveReviewedComparison(id: OperationId, file: Path) {
        onNodeWithTag("operation-row:${id.value}").performClick()
        onNodeWithTag("operation-report-open").performClick()
        val preview = onNodeWithTag("operation-report-json")
        preview.assertTextContains("mothlight.operation/1", substring = true)
        onNodeWithTag("operation-report-comparable").performClick()
        val reviewed = preview.fetchSemanticsNode().config[SemanticsProperties.Text].single().text
        assertContains(reviewed, "refresh.webdev.decode")
        assertFalse("Field notes" in reviewed || "Validate catalog" in reviewed)
        assertTrue(Files.notExists(file))
        onNodeWithTag("operation-report-share").performClick()
        waitUntil(timeoutMillis = 10_000) { file.toFile().length() == reviewed.encodeToByteArray().size.toLong() }
        assertContentEquals(reviewed.encodeToByteArray(), Files.readAllBytes(file))
        onNodeWithTag("operation-back").performClick()
    }
}
