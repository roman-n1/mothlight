package io.github.mothlight.sample

import io.github.mothlight.LogEntry
import io.github.mothlight.LogLevel
import io.github.mothlight.SavedLogCapture
import io.github.mothlight.SavedLogScope
import io.github.mothlight.SavedLogs
import io.github.mothlight.prepareSavedLogReport
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DesktopSavedLogStorageTest {
    @Test fun reopeningLoadsReportsAndOversizeFailsWithoutReplacement() = runBlocking {
        val directory = Files.createTempDirectory("mothlight-report-test")
        try {
            val path = directory.resolve("private").resolve("logs.json")
            val initial = SavedLogs(DesktopSavedLogStorage(path))
            assertTrue(initial.list().isEmpty())
            assertFalse(Files.exists(path))
            val report = assertIs<SavedLogCapture.Ready>(
                prepareSavedLogReport(listOf(LogEntry("source", 1L, LogLevel.ERROR, "private-tag", "private-message")),
                    SavedLogScope.LastError, createdAtMillis = 2L),
            ).report
            initial.save(report)
            assertEquals(listOf(report), SavedLogs(DesktopSavedLogStorage(path)).list())
            assertFalse(Files.readString(path).contains("private-message"))
            assertFails { DesktopSavedLogStorage(path).write("x".repeat(SavedLogs.MAX_STORAGE_BYTES + 1)) }
            assertEquals(listOf(report), SavedLogs(DesktopSavedLogStorage(path)).list())
            initial.delete(report.id)
            assertTrue(SavedLogs(DesktopSavedLogStorage(path)).list().isEmpty())
        } finally {
            directory.toFile().deleteRecursively()
        }
    }
}
