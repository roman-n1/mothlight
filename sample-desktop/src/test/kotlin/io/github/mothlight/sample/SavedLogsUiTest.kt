package io.github.mothlight.sample

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.mothlight.*
import io.github.mothlight.compose.MothlightPanel
import io.github.mothlight.compose.mothlightTools
import io.github.mothlight.compose.savedLogsTool
import java.util.Locale
import kotlinx.coroutines.runBlocking
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class SavedLogsUiTest {
    @Test
    fun showsCleanAndErrorReportsAndSharesOnlyTheReviewedMetadata() = withEnglishLocale {
        runDesktopComposeUiTest(width = 420, height = 760) {
            val live = listOf(
                LogEntry("context", 10, LogLevel.WARN, "InternalTag", "sensitive-context"),
                LogEntry("error", 20, LogLevel.ERROR, "InternalTag", "sensitive-error"),
            )
            val mothlight = Mothlight().apply { setEnabled(true); live.forEach(logs::record) }
            val storage = MemoryArchive()
            val archive = SavedLogs(storage)
            val clean = assertIs<SavedLogCapture.Ready>(
                prepareSavedLogReport(live.take(1), SavedLogScope.Current, createdAtMillis = 100),
            ).report
            runBlocking { archive.save(clean) }
            val shares = mutableListOf<Pair<SavedLogReport, String>>()
            val tools = mothlightTools(mothlight) {
                tool(savedLogsTool(mothlight, archive, nowMillis = { 200 }, onShare = { report, json -> shares += report to json }))
            }
            setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), tools = tools) } }
            onNodeWithTag("panel-tool-picker").performClick()
            onNodeWithTag("panel-tool-option-saved-logs").performClick()
            onNodeWithTag("saved-logs-include-text").assertIsNotSelected()
            onNodeWithTag("saved-logs-save-error").performClick()
            onNodeWithTag("saved-logs-preview").assertIsDisplayed()
            val error = runOnIdle { runBlocking { archive.list().first() } }
            assertEquals(SavedLogScope.LastError, error.scope)
            assertEquals(SavedLogContent.MetadataOnly, error.content)
            onNodeWithTag("saved-logs-status:${error.id}").assertTextEquals("With errors")
            onNodeWithText("Entries: 2 · Errors: 1").assertIsDisplayed()
            val json = onNodeWithTag("saved-logs-preview-json")
            json.performScrollToNode(hasText("\"errorCount\": 1", substring = true))
            onNodeWithText("\"errorCount\": 1", substring = true).assertIsDisplayed()
            runOnIdle {
                assertTrue(shares.isEmpty())
                mothlight.logs.record(LogEntry("later", 30, LogLevel.ERROR, "InternalTag", "sensitive-later"))
            }
            onNodeWithTag("saved-logs-share").performClick()
            runOnIdle {
                val share = shares.single()
                assertEquals(error, share.first)
                assertEquals(error.exportJson(), share.second)
                assertFalse(share.second.contains("sensitive") || share.second.contains("InternalTag"))
            }
            onNodeWithTag("saved-logs-back").performClick()
            onNodeWithTag("saved-logs-filter-NoErrors").performScrollTo().performClick()
            onNodeWithTag("saved-logs-status:${error.id}", useUnmergedTree = true).assertDoesNotExist()
            val reportList = onNodeWithTag("saved-logs-list")
            reportList.performScrollToNode(hasTestTag("saved-logs-report:${clean.id}"))
            onNodeWithTag("saved-logs-status:${clean.id}", useUnmergedTree = true).assertTextEquals("No errors")
            onNodeWithTag("saved-logs-report:${clean.id}").performClick()
            onNodeWithTag("saved-logs-delete").performClick()
            onNodeWithTag("saved-logs-confirm-delete").performClick()
            onNodeWithText("No reports match this filter.").assertExists()
            runOnIdle {
                assertEquals(listOf(error), runBlocking { archive.list() })
                assertEquals(3, mothlight.logs.items.value.size)
                assertEquals(1, shares.size)
            }
        }
    }

    @Test
    fun textRequiresOptInAndStartsUncheckedForTheNextReport() = withEnglishLocale {
        runDesktopComposeUiTest(width = 420, height = 760) {
            val mothlight = Mothlight().apply {
                setEnabled(true)
                logs.record(LogEntry("example", 10, LogLevel.ERROR, "FixtureTag", "synthetic-opt-in-text"))
            }
            val archive = SavedLogs(MemoryArchive())
            val shared = mutableListOf<String>()
            val tools = mothlightTools(mothlight) {
                tool(savedLogsTool(mothlight, archive, nowMillis = { 100 }, onShare = { _, json -> shared += json }))
            }
            setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), tools = tools) } }
            onNodeWithTag("panel-tool-picker").performClick()
            onNodeWithTag("panel-tool-option-saved-logs").performClick()
            onNodeWithTag("saved-logs-include-text").assertIsNotSelected().performClick().assertIsSelected()
            onNodeWithTag("saved-logs-save-current").performClick()
            onNodeWithTag("saved-logs-preview-json").performScrollToNode(hasText("synthetic-opt-in-text", substring = true))
            onNodeWithText("synthetic-opt-in-text", substring = true).assertIsDisplayed()
            runOnIdle { assertTrue(shared.isEmpty()) }
            onNodeWithTag("saved-logs-share").performClick()
            runOnIdle { assertTrue(shared.single().contains("synthetic-opt-in-text")) }
            onNodeWithTag("saved-logs-back").performClick()
            onNodeWithTag("saved-logs-include-text").assertIsNotSelected()
        }
    }
}

private class MemoryArchive : SavedLogStorage {
    private var data: SavedLogContents = SavedLogContents.Empty
    override suspend fun read(): SavedLogContents = data
    override suspend fun write(json: String) { data = SavedLogContents.Json(json) }
}

private fun withEnglishLocale(action: () -> Unit) {
    val previous = Locale.getDefault()
    Locale.setDefault(Locale.ENGLISH)
    try { action() } finally { Locale.setDefault(previous) }
}
