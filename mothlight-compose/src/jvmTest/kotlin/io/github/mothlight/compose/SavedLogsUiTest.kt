package io.github.mothlight.compose

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.mothlight.*
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class SavedLogsUiTest {
    @Test
    fun retriesCancelledStorageReadsWithoutChangingSavedReports() = withEnglishLocale {
        runDesktopComposeUiTest(width = 480, height = 800) {
            val seed = assertIs<SavedLogCapture.Ready>(
                prepareSavedLogReport(
                    listOf(LogEntry("archived", 20, LogLevel.ERROR, "Fixture", "original-archive-fixture")),
                    SavedLogScope.LastError, SavedLogContent.IncludeText, createdAtMillis = 100,
                ),
            ).report
            val persisted = MemoryArchive().let { backing ->
                runBlocking {
                    SavedLogs(backing).save(seed)
                    backing.read()
                }
            }
            val readsEntered = List(2) { CompletableDeferred<Unit>() }
            val blocked = List(2) { CompletableDeferred<SavedLogContents>() }
            var reads = 0
            val archive = SavedLogs(object : SavedLogStorage {
                override suspend fun read(): SavedLogContents {
                    val attempt = reads++
                    if (attempt >= blocked.size) return persisted
                    readsEntered[attempt].complete(Unit)
                    return blocked[attempt].await()
                }
                override suspend fun write(json: String) = error("Listing or opening an archive must not write")
            })
            val mothlight = Mothlight().apply {
                setEnabled(true)
                logs.record(LogEntry("live", 200, LogLevel.ERROR, "Fixture", "live-only"))
            }
            val tools = MothlightTools(listOf(savedLogsTool(mothlight, archive, { 200 }, { _, _ ->
                error("Opening an archive must not share")
            })))
            setContent { MaterialTheme { MothlightPanel(mothlight, Modifier.fillMaxSize(), tools) } }

            waitUntil { readsEntered[0].isCompleted }
            onNodeWithTag("saved-logs-save-current").assertIsNotEnabled()
            runOnIdle { blocked[0].cancel() }
            onNodeWithText("Could not load saved reports.").assertIsDisplayed()
            onNodeWithText("Retry").assertIsEnabled().performClick()
            waitUntil { readsEntered[1].isCompleted }
            runOnIdle { blocked[1].cancel() }
            onNodeWithText("Could not load saved reports.").assertIsDisplayed()
            runOnIdle { assertEquals(2, reads) }
            onNodeWithText("Retry").assertIsEnabled().performClick()

            onNodeWithTag("saved-logs-report:${seed.id}").performClick()
            onNodeWithTag("saved-logs-preview").assertIsDisplayed()
            val original = hasText("original-archive-fixture", substring = true)
            onNodeWithTag("saved-logs-preview-json").performScrollToNode(original)
            onNode(original).assertIsDisplayed()
            onNodeWithText("live-only", substring = true).assertDoesNotExist()
            runOnIdle { assertEquals(3, reads) }
        }
    }

    @Test
    fun replacingTheArchiveCancelsItsOldStorageRead() = withEnglishLocale {
        runDesktopComposeUiTest(width = 480, height = 800) {
            val entered = CompletableDeferred<Unit>()
            val cancelled = CompletableDeferred<Unit>()
            val old = SavedLogs(object : SavedLogStorage {
                override suspend fun read(): SavedLogContents {
                    entered.complete(Unit)
                    try {
                        awaitCancellation()
                    } finally {
                        cancelled.complete(Unit)
                    }
                }
                override suspend fun write(json: String) = error("Reading must not write")
            })
            val replacement = SavedLogs(MemoryArchive())
            val selected = mutableStateOf(old)
            val mothlight = Mothlight()
            setContent {
                val tool = savedLogsTool(mothlight, selected.value, { 200 }, { _, _ -> error("Reading must not share") })
                MaterialTheme { MothlightPanel(mothlight, Modifier.fillMaxSize(), MothlightTools(listOf(tool))) }
            }
            waitUntil { entered.isCompleted }
            runOnIdle { selected.value = replacement }
            waitUntil { cancelled.isCompleted }
            onNodeWithText("No saved reports yet.").assertIsDisplayed()
            onNodeWithText("Could not load saved reports.").assertDoesNotExist()
        }
    }

    @Test
    fun opensTheSamePreviewWhenStorageCommitsBeforeCancelling() = withEnglishLocale {
        runDesktopComposeUiTest(width = 480, height = 800) {
            val storage = InterruptedWriteArchive()
            val archive = SavedLogs(storage)
            val mothlight = mothlightWithLiveReport()
            val shared = mutableListOf<Pair<SavedLogReport, String>>()
            val tool = savedLogsTool(mothlight, archive, { 200 }, { report, json -> shared += report to json })
            setContent { MaterialTheme { MothlightPanel(mothlight, Modifier.fillMaxSize(), MothlightTools(listOf(tool))) } }
            onNodeWithTag("saved-logs-include-text").performClick()
            onNodeWithTag("saved-logs-save-current").performClick()
            waitUntil { storage.entered.isCompleted }
            onNodeWithTag("saved-logs-save-current").assertIsNotEnabled()
            runOnIdle { storage.finish(commit = true) }

            onNodeWithTag("saved-logs-preview").assertIsDisplayed()
            onNodeWithTag("saved-logs-share").performClick()
            val persisted = runOnIdle {
                assertEquals(1, storage.writes)
                assertEquals(3, storage.reads)
                val report = runBlocking { archive.list().single() }
                assertEquals(report to report.exportJson(), shared.single())
                assertEquals(SavedLogContent.IncludeText, report.content)
                report
            }
            onNodeWithTag("saved-logs-back").performClick()
            onNodeWithTag("saved-logs-include-text").assertIsNotSelected()
            onNodeWithTag("saved-logs-report:${persisted.id}").assertExists()
        }
    }

    @Test
    fun cannotConfirmACancelledWriteWithoutTheReportAndOffersReadOnlyRefresh() = withEnglishLocale {
        runDesktopComposeUiTest(width = 480, height = 800) {
            val storage = InterruptedWriteArchive()
            val archive = SavedLogs(storage)
            val mothlight = mothlightWithLiveReport()
            val tool = savedLogsTool(mothlight, archive, { 200 }, { _, _ -> error("Refresh must not share") })
            setContent { MaterialTheme { MothlightPanel(mothlight, Modifier.fillMaxSize(), MothlightTools(listOf(tool))) } }
            onNodeWithTag("saved-logs-save-current").performClick()
            waitUntil { storage.entered.isCompleted }
            runOnIdle { storage.finish(commit = false) }

            onNodeWithText("Could not confirm the save.").assertIsDisplayed()
            onNodeWithTag("saved-logs-preview").assertDoesNotExist()
            runOnIdle {
                assertEquals(1, storage.writes)
                assertEquals(3, storage.reads)
            }
            onNodeWithTag("saved-logs-refresh").performClick()
            onNodeWithText("No saved reports yet.").assertIsDisplayed()
            runOnIdle {
                assertEquals(1, storage.writes)
                assertEquals(4, storage.reads)
            }
        }
    }

    @Test
    fun failedReadBackDoesNotConfirmTheSaveAndRefreshOnlyReads() = withEnglishLocale {
        runDesktopComposeUiTest(width = 480, height = 800) {
            val refreshGate = CompletableDeferred<Unit>()
            val storage = InterruptedWriteArchive(failReadBack = true, refreshGate = refreshGate)
            val archive = SavedLogs(storage)
            val mothlight = mothlightWithLiveReport()
            val tool = savedLogsTool(mothlight, archive, { 200 }, { _, _ -> error("Refresh must not share") })
            setContent { MaterialTheme { MothlightPanel(mothlight, Modifier.fillMaxSize(), MothlightTools(listOf(tool))) } }
            onNodeWithTag("saved-logs-include-text").performClick()
            onNodeWithTag("saved-logs-save-current").performClick()
            waitUntil { storage.entered.isCompleted }
            runOnIdle { storage.finish(commit = true) }

            onNodeWithText("Could not confirm the save.").assertIsDisplayed()
            onNodeWithTag("saved-logs-include-text").assertIsNotSelected()
            onNodeWithTag("saved-logs-preview").assertDoesNotExist()
            onNodeWithTag("saved-logs-refresh").performClick()
            onNodeWithText("Loading…").assertIsDisplayed()
            onNodeWithTag("saved-logs-save-current").assertIsNotEnabled()
            runOnIdle { refreshGate.complete(Unit) }
            onNodeWithText("Loading…").assertDoesNotExist()
            onNodeWithText("No saved reports yet.").assertDoesNotExist()
            runOnIdle {
                assertEquals(1, storage.writes)
                assertEquals(4, storage.reads)
            }
        }
    }

    @Test
    fun leavingTheScreenDuringSaveDoesNotRunAReadBack() = verifyCancelledScreen(ignoreCancellation = false)

    @Test
    fun leavingTheScreenSkipsReloadEvenIfStorageSwallowsCancellation() = verifyCancelledScreen(ignoreCancellation = true)

    private fun verifyCancelledScreen(ignoreCancellation: Boolean) = withEnglishLocale {
        runDesktopComposeUiTest(width = 480, height = 800) {
            val storage = InterruptedWriteArchive(ignoreCancellation = ignoreCancellation)
            val archive = SavedLogs(storage)
            val mothlight = mothlightWithLiveReport()
            val show = mutableStateOf(true)
            val tool = savedLogsTool(mothlight, archive, { 200 }, { _, _ -> error("Leaving must not share") })
            setContent {
                if (show.value) MaterialTheme { MothlightPanel(mothlight, Modifier.fillMaxSize(), MothlightTools(listOf(tool))) }
            }
            onNodeWithTag("saved-logs-save-current").performClick()
            waitUntil { storage.entered.isCompleted }
            runOnIdle { show.value = false }
            waitUntil { storage.exited.isCompleted }
            onNodeWithTag("saved-logs-preview").assertDoesNotExist()
            runOnIdle {
                assertEquals(1, storage.writes)
                assertEquals(2, storage.reads)
            }
        }
    }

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
            setContent { MaterialTheme { MothlightPanel(mothlight, Modifier.fillMaxSize(), tools = tools) } }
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
            setContent { MaterialTheme { MothlightPanel(mothlight, Modifier.fillMaxSize(), tools = tools) } }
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

private fun mothlightWithLiveReport() = Mothlight().apply {
    setEnabled(true)
    logs.record(LogEntry("live", 100, LogLevel.ERROR, "Fixture", "synthetic report text"))
}

private class InterruptedWriteArchive(
    private val failReadBack: Boolean = false,
    private val ignoreCancellation: Boolean = false,
    private val refreshGate: CompletableDeferred<Unit> = CompletableDeferred(Unit),
) : SavedLogStorage {
    private var data: SavedLogContents = SavedLogContents.Empty
    private var pending: SavedLogContents = SavedLogContents.Empty
    private val writeResult = CompletableDeferred<Unit>()
    val entered = CompletableDeferred<Unit>()
    val exited = CompletableDeferred<Unit>()
    var reads = 0
        private set
    var writes = 0
        private set

    override suspend fun read(): SavedLogContents {
        reads++
        if (failReadBack && reads == 3) throw CancellationException("Synthetic read-back cancellation")
        if (reads == 4) refreshGate.await()
        return data
    }

    override suspend fun write(json: String) {
        writes++
        pending = SavedLogContents.Json(json)
        entered.complete(Unit)
        try {
            writeResult.await()
        } catch (cancelled: CancellationException) {
            if (!ignoreCancellation) throw cancelled
        } finally {
            exited.complete(Unit)
        }
    }

    fun finish(commit: Boolean) {
        if (commit) data = pending
        writeResult.cancel()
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
