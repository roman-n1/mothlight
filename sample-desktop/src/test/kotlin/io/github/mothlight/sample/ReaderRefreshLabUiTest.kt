package io.github.mothlight.sample

import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.mothlight.OperationStatus
import io.github.mothlight.OperationStepOutcome
import io.github.mothlight.Status
import io.github.mothlight.compareOperationCheckpoints
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ReaderRefreshLabUiTest {
    @Test fun allHttpResponsesCanSucceedWhileTheFeedStaysStaleUntilRetry() =
        runDesktopComposeUiTest(width = 1240, height = 900) {
            val lab = ReaderRefreshLab()
            val demo = lab.demo
            try {
                setContent { DemoTheme(false) { ReaderApp(false, {}, demo = demo, armRefreshFault = lab::armFault) } }
                waitUntil(timeoutMillis = 15_000) {
                    demo.articles.value.any { it.title == ReaderRefreshLab.TITLE_A } && !demo.busy.value
                }
                onNodeWithText(ReaderRefreshLab.TITLE_A).assertIsDisplayed()
                val baseline = demo.operationTimeline.operations.value.single()
                assertEquals(OperationStatus.Succeeded, baseline.status)
                val before = demo.mothlight.network.transactions.value.map { it.sequenceNumber }.toSet()

                onNodeWithTag("leaf-bookmark:${ReaderRefreshLab.ARTICLE_ID}").performClick()
                waitUntil(timeoutMillis = 10_000) { demo.bookmarks.value.isNotEmpty() && !demo.busy.value }
                onNodeWithTag("leaf-refresh-fault").performClick()
                waitUntil(timeoutMillis = 10_000) { demo.error.value && !demo.busy.value }
                val failed = demo.operationTimeline.operations.value.last()
                assertEquals(OperationStatus.Failed, failed.status)
                val responseStatuses = demo.mothlight.network.transactions.value
                    .filterNot { it.sequenceNumber in before }.map { it.status }
                assertEquals(3, responseStatuses.size)
                assertEquals(listOf(200, 200, 200), responseStatuses.map { (it as Status.Completed).code })
                val diff = compareOperationCheckpoints(baseline, failed).differences
                assertEquals(listOf("refresh.webdev.decode", "refresh.commit"), diff.map { it.key.value })
                assertEquals(OperationStepOutcome.Skipped, diff.last().compared.outcome)
                assertEquals(ReaderRefreshLab.TITLE_A, demo.articles.value.single().title)
                assertEquals(listOf(ReaderRefreshLab.ARTICLE_ID), demo.bookmarks.value.map { it.articleId })
                onNodeWithText(ReaderRefreshLab.TITLE_A).assertIsDisplayed()
                onNodeWithText(ReaderRefreshLab.TITLE_B).assertDoesNotExist()

                onNodeWithTag("debug-toggle").performClick()
                onNodeWithTag("dock-placement").performClick()
                onNodeWithTag("panel-tool-picker").performClick()
                onNodeWithTag("panel-tool-option-operations").performClick()
                onNodeWithTag("operation-row:${failed.id.value}").performClick()
                onNodeWithTag("operation-compare-open").performClick()
                onNodeWithTag("operation-row:${baseline.id.value}").performClick()
                onNodeWithTag("operation-difference:refresh.webdev.decode").assertIsDisplayed()
                onNodeWithTag("dock-close").performClick()

                onNodeWithTag("leaf-refresh-retry").performClick()
                waitUntil(timeoutMillis = 10_000) {
                    demo.articles.value.any { it.title == ReaderRefreshLab.TITLE_B } && !demo.busy.value
                }
                onNodeWithText(ReaderRefreshLab.TITLE_B).assertIsDisplayed()
                onNodeWithText(ReaderRefreshLab.TITLE_A).assertDoesNotExist()
                assertEquals(OperationStatus.Succeeded, demo.operationTimeline.operations.value.last().status)
                assertEquals(listOf(ReaderRefreshLab.ARTICLE_ID), demo.bookmarks.value.map { it.articleId })
            } finally {
                demo.close()
            }
        }
}
