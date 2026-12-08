package io.github.mothlight.crash

/** What the host or external observer actually knows, not an inferred cause. */
enum class CrashKind { Recovered, ProcessExited }

/**
 * Minimal metadata for a crash screen. [category] is a short, non-sensitive label supplied
 * by the host or observer, not an exception message, stack trace, or log payload.
 */
data class CrashReport(
    val kind: CrashKind,
    val occurredAtMillis: Long,
    val category: String,
)
