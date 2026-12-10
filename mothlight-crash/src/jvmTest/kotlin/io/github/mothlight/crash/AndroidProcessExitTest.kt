package io.github.mothlight.crash

import kotlin.test.*

class AndroidProcessExitTest {
    @Test fun exactCurrentProcessWinsAndOnlySafeFieldsEnterReport() {
        val records = listOf(
            record(now - 1, "app:worker", AndroidExitCategory.NativeCrash),
            record(now - 2, "application", AndroidExitCategory.AppNotResponding),
            record(now - 3, "app", AndroidExitCategory.LowMemory),
            record(now - 4, "app"),
        )
        val receipt = Receipt()
        val observed = assertIs<AndroidProcessExitOutcome.Observed>(observe(records, receipt))
        assertEquals(CrashReport(CrashKind.ProcessExited, now - 3, "android-low-memory"), observed.report)
        assertFalse("app:worker" in observed.report.toString())
        assertEquals(now - 3, receipt.saved)
        assertEquals(1, receipt.writes)
    }

    @Test fun previouslyConsumedRecordIsNotRepeatedAndOlderRecordsAreNotResurrected() {
        val first = record(now - 1)
        val older = record(now - 2)
        val receipt = Receipt()
        assertIs<AndroidProcessExitOutcome.Observed>(observe(listOf(first, older), receipt))
        assertEquals(AndroidProcessExitOutcome.NoMatch, observe(listOf(first, older), receipt))
        assertEquals(AndroidProcessExitOutcome.NoMatch, observe(listOf(older), receipt))
        assertIs<AndroidProcessExitOutcome.Observed>(observe(listOf(record(now), first), receipt))
        assertEquals(2, receipt.writes)
    }

    @Test fun newerOrdinaryExitBlocksAnOlderAbnormalOne() {
        val receipt = Receipt()
        assertEquals(AndroidProcessExitOutcome.NoMatch, observe(listOf(
            record(now - 1, category = AndroidExitCategory.NotReportable),
            record(now - 2),
        ), receipt))
        assertEquals(0, receipt.writes)
    }

    @Test fun boundsCoverAgeFutureAndPlatformRecordLimit() {
        val edge = now - ANDROID_EXIT_WINDOW_MILLIS
        assertIs<AndroidProcessExitOutcome.Observed>(observe(listOf(record(edge)), Receipt()))
        for (timestamp in listOf(edge - 1, now + 1, 0L)) {
            val receipt = Receipt()
            assertEquals(AndroidProcessExitOutcome.NoMatch, observe(listOf(record(timestamp)), receipt))
            assertEquals(0, receipt.writes)
        }
        val siblings = List(ANDROID_EXIT_LIMIT) { record(now - it, "app:worker") }
        assertEquals(AndroidProcessExitOutcome.NoMatch, observe(siblings + record(now - 100), Receipt()))
        assertIs<AndroidProcessExitOutcome.Observed>(observe(siblings.dropLast(1) + record(now - 100), Receipt()))
    }

    @Test fun availableEmptyHistoryDiffersFromAnUnavailableOrFailedClaim() {
        val receipt = Receipt()
        assertEquals(AndroidProcessExitOutcome.NoMatch, observe(emptyList(), receipt))
        assertEquals(AndroidProcessExitOutcome.Unavailable, observeAndroidProcessExit(
            "", now, listOf(record(now)), receipt::read, receipt::write,
        ))
        assertEquals(AndroidProcessExitOutcome.Unavailable, observe(listOf(record(now)), Receipt(writable = false)))
        assertEquals(0, receipt.writes)
    }

    private class Receipt(private val writable: Boolean = true) {
        var saved = 0L
            private set
        var writes = 0
            private set
        fun read() = saved
        fun write(timestamp: Long): Boolean {
            writes++
            if (writable) saved = timestamp
            return writable
        }
    }

    private fun observe(records: List<AndroidExitRecord>, receipt: Receipt) =
        observeAndroidProcessExit("app", now, records, receipt::read, receipt::write)

    private fun record(
        time: Long,
        name: String = "app",
        category: AndroidExitCategory = AndroidExitCategory.JavaCrash,
    ) = AndroidExitRecord(name, time, category)

    private val now = 1718000000000L
}
