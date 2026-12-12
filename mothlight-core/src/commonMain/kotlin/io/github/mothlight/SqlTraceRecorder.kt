package io.github.mothlight

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet

data class SqlExecution(val id: Long, val sql: String, val startedAtMillis: Long, val durationMillis: Long, val outcome: SqlOutcome)
data class SqlQueryStat(val sql: String, val executions: Long, val failures: Long, val totalDurationMillis: Long, val lastDurationMillis: Long)
data class SqlTraceSnapshot(val events: List<SqlExecution> = emptyList(), val queries: List<SqlQueryStat> = emptyList())

/** SQL templates only; bind values are never recorded. Hosts must avoid sensitive SQL literals.
 * Query totals survive event eviction; the least recently used query is evicted at queryCapacity.
 */
class SqlTraceRecorder(private val capacity: Int = 200, private val queryCapacity: Int = 100, private val enabled: () -> Boolean = { true }) {
    init { require(capacity > 0); require(queryCapacity > 0) }
    private val sequence = MutableStateFlow(0L)
    /** Opaque identity for one recorder's current capture window. */
    class CaptureWindow internal constructor()

    private data class History(
        val window: CaptureWindow = CaptureWindow(),
        val capturing: Boolean = true,
        val snapshot: SqlTraceSnapshot = SqlTraceSnapshot(),
    )

    private val state = MutableStateFlow(History())
    val snapshot: StateFlow<SqlTraceSnapshot> = state.projectState { it.snapshot }

    internal fun setCaptureEnabled(value: Boolean) {
        state.update { history ->
            if (history.capturing == value) history
            else history.copy(window = CaptureWindow(), capturing = value)
        }
    }

    /** For deferred adapters: sample before starting the observed execution. */
    fun captureWindow(): CaptureWindow = state.value.window

    /** Record a deferred execution only if it still belongs to this history. */
    fun record(
        window: CaptureWindow, sql: String, startedAtMillis: Long, durationMillis: Long,
        outcome: SqlOutcome = SqlOutcome.Succeeded,
    ) = recordInWindow(window, sql, startedAtMillis, durationMillis, outcome) { }

    fun record(sql: String, startedAtMillis: Long, durationMillis: Long, outcome: SqlOutcome = SqlOutcome.Succeeded) =
        recordWithId(sql, startedAtMillis, durationMillis, outcome) { }

    internal fun recordWithId(
        sql: String, startedAtMillis: Long, durationMillis: Long, outcome: SqlOutcome, onRecorded: (Long) -> Unit,
    ) = recordInWindow(captureWindow(), sql, startedAtMillis, durationMillis, outcome, onRecorded)

    private fun recordInWindow(
        window: CaptureWindow, sql: String, startedAtMillis: Long, durationMillis: Long,
        outcome: SqlOutcome, onRecorded: (Long) -> Unit,
    ) {
        val started = state.value
        if (started.window !== window || !started.capturing || !enabled() || sql.startsWith(PANEL_MARKER)) return
        val template = sql.take(4096)
        val duration = durationMillis.coerceAtLeast(0)
        val event = SqlExecution(sequence.updateAndGet { it + 1 }, template, startedAtMillis, duration, when (outcome) {
            SqlOutcome.Succeeded -> outcome
            is SqlOutcome.Failed -> SqlOutcome.Failed(outcome.category.take(120))
        })
        val previousHistory = state.getAndUpdate { history ->
            if (history.window !== window) return@getAndUpdate history
            val current = history.snapshot
            val previous = current.queries.firstOrNull { it.sql == template } ?: SqlQueryStat(template, 0, 0, 0, 0)
            val stat = SqlQueryStat(template, previous.executions + 1,
                previous.failures + if (outcome == SqlOutcome.Succeeded) 0 else 1,
                previous.totalDurationMillis + duration, duration)
            history.copy(snapshot = SqlTraceSnapshot((current.events + event).takeLast(capacity),
                (current.queries.filterNot { it.sql == template } + stat).takeLast(queryCapacity)))
        }
        if (previousHistory.window === window) onRecorded(event.id)
    }
    fun record(sql: String, startedAtMillis: Long, durationMillis: Long, errorType: String) =
        record(sql, startedAtMillis, durationMillis, SqlOutcome.Failed(errorType))
    fun clear() { state.update { History(capturing = it.capturing) } }
    companion object { const val PANEL_MARKER = "/* mothlight */ " }
}
