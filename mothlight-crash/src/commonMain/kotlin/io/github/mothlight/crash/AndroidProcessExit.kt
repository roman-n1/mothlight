package io.github.mothlight.crash

/** Result of explicitly looking for the previous exit of the current Android process. */
sealed interface AndroidProcessExitOutcome {
    /** Android cannot supply the history, or its receipt could not be stored reliably. */
    data object Unavailable : AndroidProcessExitOutcome

    /** No new eligible record was found in the bounded history. */
    data object NoMatch : AndroidProcessExitOutcome

    data class Observed(val report: CrashReport) : AndroidProcessExitOutcome
}

internal const val ANDROID_EXIT_LIMIT = 32
internal const val ANDROID_EXIT_WINDOW_MILLIS = 86_400_000L

internal enum class AndroidExitCategory(val reportLabel: String) {
    JavaCrash("android-java-crash"),
    NativeCrash("android-native-crash"),
    AppNotResponding("android-anr"),
    LowMemory("android-low-memory"),
    ExcessiveResourceUsage("android-excessive-resource-usage"),
    NotReportable(""),
}

internal data class AndroidExitRecord(
    val processName: String,
    val timestampMillis: Long,
    val category: AndroidExitCategory,
)

/** Android returns the most recent records first. Only the newest matching exit is considered. */
internal fun observeAndroidProcessExit(
    processName: String,
    nowMillis: Long,
    records: List<AndroidExitRecord>,
    readReceipt: () -> Long,
    writeReceipt: (Long) -> Boolean,
): AndroidProcessExitOutcome {
    if (processName.isBlank() || nowMillis <= 0L) return AndroidProcessExitOutcome.Unavailable

    val previous = records.take(ANDROID_EXIT_LIMIT).firstOrNull { it.processName == processName }
        ?: return AndroidProcessExitOutcome.NoMatch
    val time = previous.timestampMillis
    if (time <= 0L || time !in (nowMillis - ANDROID_EXIT_WINDOW_MILLIS)..nowMillis ||
        previous.category == AndroidExitCategory.NotReportable
    ) return AndroidProcessExitOutcome.NoMatch

    // A prior receipt is a high-water mark: don't show an older record if the ring rotates.
    if (time <= readReceipt()) return AndroidProcessExitOutcome.NoMatch
    if (!writeReceipt(time)) return AndroidProcessExitOutcome.Unavailable

    return AndroidProcessExitOutcome.Observed(CrashReport(CrashKind.ProcessExited, time, previous.category.reportLabel))
}
