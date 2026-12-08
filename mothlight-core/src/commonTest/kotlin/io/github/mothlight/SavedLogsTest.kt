package io.github.mothlight

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlinx.serialization.SerializationException
import kotlin.test.*

class SavedLogsTest {
    @Test fun metadataIsDefaultAndExactPreviewSurvivesReload() = runTest {
        val store = MemoryStorage()
        val input = listOf(entry(1), entry(2, LogLevel.ERROR))
        val report = ready(prepareSavedLogReport(input, SavedLogScope.Current, createdAtMillis = 101))
        val preview = report.exportJson()
        assertTrue(preview.contains("\n"))
        assertTrue(preview.contains("\"version\": 1"))
        assertTrue(preview.contains("\"severity\": \"ERROR\""))
        assertFalse(preview.contains("\"tag\""))
        assertFalse(preview.contains("\"message\""))
        assertFalse(preview.contains("private-"))
        assertEquals(1, report.errorCount)
        assertEquals(0, store.writes)

        SavedLogs(store).save(report)
        val afterReload = SavedLogs(store).list().single()
        assertEquals(report, afterReload)
        assertEquals(preview, afterReload.exportJson())
        assertFalse(assertIs<SavedLogContents.Json>(store.read()).text.contains("private-"))

        SavedLogs(store).delete(report.id)
        assertTrue(SavedLogs(store).list().isEmpty())
    }

    @Test fun lastErrorKeepsOnlyItsNearbyContextInRecordingOrder() {
        val entries = List(61) { number ->
            entry(number, if (number == 10 || number == 24) LogLevel.ERROR else LogLevel.INFO)
        }
        val report = ready(prepareSavedLogReport(entries, SavedLogScope.LastError, SavedLogContent.IncludeText, 22))
        assertEquals((12L..36L).toList(), report.rows.map { it.timestampMillis })
        assertEquals(1, report.errorCount)
        assertTrue(report.truncated)
        val errorRow = assertIs<SavedLogRow.Text>(report.rows[12])
        assertEquals("private-message-24", errorRow.message)
        assertEquals("private-tag-24", errorRow.tag)
        assertTrue(report.exportJson().contains("private-message-24"))
        assertFalse(report.exportJson().contains("private-message-10"))

        val noErrors = listOf(entry(1))
        assertEquals(SavedLogCapture.NoErrors, prepareSavedLogReport(noErrors, SavedLogScope.LastError, createdAtMillis = 1))
        assertEquals(SavedLogCapture.Empty, prepareSavedLogReport(emptyList(), SavedLogScope.Current, createdAtMillis = 1))
        val clean = ready(prepareSavedLogReport(noErrors, SavedLogScope.Current, createdAtMillis = 1))
        assertEquals(0, clean.errorCount)
        assertFalse(clean.truncated)
    }

    @Test fun inputAndTextAreBoundedWithoutSplittingSurrogatePairs() {
        val entries = listOf(entry(0, LogLevel.ERROR)) + List(700) { entry(it + 1) }
        assertEquals(SavedLogCapture.NoErrors, prepareSavedLogReport(entries, SavedLogScope.LastError, createdAtMillis = 1))
        val current = ready(prepareSavedLogReport(entries, SavedLogScope.Current, createdAtMillis = 1))
        assertEquals((601L..700L).toList(), current.rows.map { it.timestampMillis })
        assertTrue(current.truncated)
        val long = LogEntry("1", 1, LogLevel.ERROR, "a".repeat(63) + "😀more", "m".repeat(255) + "😀more")
        val report = ready(prepareSavedLogReport(listOf(long), SavedLogScope.Current, SavedLogContent.IncludeText, 1))
        val text = assertIs<SavedLogRow.Text>(report.rows.single())
        assertEquals(63, text.tag.length)
        assertEquals(255, text.message.length)
        assertTrue(report.truncated)
    }

    @Test fun malformedSurrogatesHaveStableUtf8PreviewAndStorage() = runTest {
        val entry = LogEntry("1", 1, LogLevel.ERROR, "\uDC00", "ok\uD800!")
        val report = ready(prepareSavedLogReport(listOf(entry), SavedLogScope.Current, SavedLogContent.IncludeText, 1))
        val row = assertIs<SavedLogRow.Text>(report.rows.single())
        assertEquals("\uFFFD", row.tag)
        assertEquals("ok\uFFFD!", row.message)
        val store = MemoryStorage()
        SavedLogs(store).save(report)
        val encoded = assertIs<SavedLogContents.Json>(store.read()).text.encodeToByteArray()
        store.contents = SavedLogContents.Json(encoded.decodeToString())
        assertEquals(report.exportJson(), SavedLogs(store).list().single().exportJson())
    }

    @Test fun archiveEvictsOldReportsByCountAndUtf8Bytes() = runTest {
        val store = MemoryStorage()
        val archive = SavedLogs(store)
        val reports = List(14) { number ->
            ready(prepareSavedLogReport(listOf(entry(number)), SavedLogScope.Current, createdAtMillis = number.toLong()))
        }
        reports.forEach { archive.save(it) }
        assertEquals(reports.takeLast(12).asReversed(), archive.list())

        val escaped = List(100) {
            LogEntry(it.toString(), it.toLong(), LogLevel.ERROR, "\u0001".repeat(64), "\u0002".repeat(256))
        }
        val large = List(5) { number ->
            ready(prepareSavedLogReport(escaped, SavedLogScope.Current, SavedLogContent.IncludeText, number.toLong()))
        }
        large.forEach { archive.save(it) }
        val retained = archive.list()
        assertEquals(large.last(), retained.first())
        assertTrue(retained.size < large.size)
        val persisted = assertIs<SavedLogContents.Json>(store.read()).text
        assertTrue(persisted.encodeToByteArray().size <= SavedLogs.MAX_STORAGE_BYTES)
    }

    @Test fun malformedOrUnsupportedStorageIsNeverOverwritten() = runTest {
        val store = MemoryStorage()
        val archive = SavedLogs(store)
        val report = ready(prepareSavedLogReport(listOf(entry(1)), SavedLogScope.Current, createdAtMillis = 1))

        store.contents = SavedLogContents.Json("{invalid")
        assertFailsWith<SerializationException> { archive.list() }
        assertFailsWith<SerializationException> { archive.save(report) }
        store.contents = SavedLogContents.Json("""{"version":999,"reports":[]}""")
        assertFailsWith<IllegalArgumentException> { archive.delete(report.id) }
        store.contents = SavedLogContents.Json("é".repeat(SavedLogs.MAX_STORAGE_BYTES / 2 + 1))
        assertFailsWith<IllegalArgumentException> { archive.list() }
        assertEquals(0, store.writes)
    }

    @Test fun readWriteFailureAndCancellationRemainObservable() = runTest {
        val report = ready(prepareSavedLogReport(listOf(entry(1)), SavedLogScope.Current, createdAtMillis = 1))
        val failed = SavedLogs(object : SavedLogStorage {
            override suspend fun read(): SavedLogContents = SavedLogContents.Empty
            override suspend fun write(json: String) { error("write failure") }
        })
        assertEquals("write failure", assertFailsWith<IllegalStateException> { failed.save(report) }.message)
        val cancelled = SavedLogs(object : SavedLogStorage {
            override suspend fun read(): SavedLogContents = throw CancellationException("read cancelled")
            override suspend fun write(json: String) { error("Unexpected write") }
        })
        assertFailsWith<CancellationException> { cancelled.save(report) }
    }

    @Test fun concurrentSavesDoNotLoseReportsAndRepeatedSaveDoesNotDuplicate() = runTest {
        val store = MemoryStorage()
        val archive = SavedLogs(store)
        val first = ready(prepareSavedLogReport(listOf(entry(1)), SavedLogScope.Current, createdAtMillis = 1))
        val second = ready(prepareSavedLogReport(listOf(entry(2)), SavedLogScope.Current, createdAtMillis = 2))
        val firstCommit = async { archive.save(first) }
        val secondCommit = async { archive.save(second) }
        firstCommit.await()
        secondCommit.await()
        assertEquals(setOf(first, second), archive.list().toSet())
        archive.save(first)
        assertEquals(listOf(first, second), archive.list())
    }

    private fun ready(result: SavedLogCapture) = assertIs<SavedLogCapture.Ready>(result).report
    private fun entry(number: Int, level: LogLevel = LogLevel.INFO) =
        LogEntry(number.toString(), number.toLong(), level, "private-tag-$number", "private-message-$number")

    private class MemoryStorage : SavedLogStorage {
        var contents: SavedLogContents = SavedLogContents.Empty
        var writes = 0
        override suspend fun read(): SavedLogContents {
            yield()
            return contents
        }
        override suspend fun write(json: String) {
            yield()
            contents = SavedLogContents.Json(json)
            writes++
        }
    }
}
