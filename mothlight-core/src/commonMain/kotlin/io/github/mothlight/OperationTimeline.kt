package io.github.mothlight

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlin.jvm.JvmInline
import kotlin.time.Duration
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Identifies one host-started operation within a timeline instance. */
@JvmInline
value class OperationId(val value: Long)

enum class OperationStatus { Running, Succeeded, Failed, Cancelled }
enum class OperationStepOutcome { Started, Succeeded, Failed, Skipped, Cancelled }

/** Only explicitly keyed steps participate in comparisons. */
sealed interface OperationStepKey {
    data object Unkeyed : OperationStepKey

    /**
     * Static, non-sensitive identifier. Declare and validate it during setup, not while
     * recording host work. Give each phase or attempt its own key within a run.
     */
    data class Checkpoint(val value: String) : OperationStepKey {
        init {
            require(value.length in 1..80 && value.all {
                it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in "._:-"
            })
        }
    }
}

/** A host-recorded milestone, not an inference about what ran. */
data class OperationStep(
    val sequence: Long,
    val label: String,
    val outcome: OperationStepOutcome,
    val elapsedMillis: Long,
    val key: OperationStepKey = OperationStepKey.Unkeyed,
)

data class OperationSnapshot(
    val id: OperationId,
    val label: String,
    val status: OperationStatus,
    /** Elapsed at the latest recorded event (or completion), not a continuously updated timer. */
    val elapsedMillis: Long,
    val steps: List<OperationStep>,
    val recordedStepCount: Long,
) {
    val droppedStepCount: Long get() = recordedStepCount - steps.size
}

/** A diagnostic expectation for a running operation, never a timeout or cancellation policy. */
sealed interface OperationTimeBudget {
    data object NotActive : OperationTimeBudget
    data class Within(val expected: Duration) : OperationTimeBudget
    data class Overdue(val expected: Duration) : OperationTimeBudget
}

private sealed interface RunningBudget {
    data object Unspecified : RunningBudget
    data class Timed(val expected: Duration, val started: TimeMark) : RunningBudget
}

private data class OperationRecord(val snapshot: OperationSnapshot, val budget: RunningBudget)

/** Keeps budget metadata atomic with history without changing the existing public snapshot API. */
@OptIn(ExperimentalForInheritanceCoroutinesApi::class)
private class OperationSnapshots(private val records: StateFlow<List<OperationRecord>>) :
    StateFlow<List<OperationSnapshot>> {
    override val value get() = records.value.map(OperationRecord::snapshot)
    override val replayCache get() = listOf(value)

    override suspend fun collect(collector: FlowCollector<List<OperationSnapshot>>): Nothing =
        records.collect(FlowCollector { collector.emit(it.map(OperationRecord::snapshot)) })
}

/**
 * Host-owned, bounded diagnostic history. Callers explicitly identify their own operation and
 * milestones. Only supply static non-sensitive labels; raw I/O, exceptions and state are not captured.
 * There are no scopes, hooks, payloads or background work.
 */
class OperationTimeline(
    private val capacity: Int = 100,
    private val stepCapacity: Int = 20,
    private val timeSource: TimeSource = TimeSource.Monotonic,
) {
    init {
        require(capacity in 1..512)
        require(stepCapacity in 1..128)
    }

    private val sequence = MutableStateFlow(0L)
    private val state = MutableStateFlow<List<OperationRecord>>(emptyList())
    val operations: StateFlow<List<OperationSnapshot>> = OperationSnapshots(state)

    /** Starts a separate operation even when another operation uses the same label. */
    fun begin(label: String): OperationHandle = begin(label, timeSource.markNow(), RunningBudget.Unspecified)

    /** Adds a positive, finite diagnostic expectation without changing the operation's outcome. */
    fun begin(label: String, expectedDuration: Duration): OperationHandle {
        require(expectedDuration.isPositive() && expectedDuration.isFinite())
        val started = timeSource.markNow()
        return begin(label, started, RunningBudget.Timed(expectedDuration, started))
    }

    private fun begin(label: String, started: TimeMark, budget: RunningBudget): OperationHandle {
        val id = OperationId(sequence.updateAndGet { it + 1 })
        val operation = OperationSnapshot(id, label.take(120), OperationStatus.Running, 0, emptyList(), 0)
        state.update { records ->
            (records + OperationRecord(operation, budget)).sortedBy { it.snapshot.id.value }.takeLast(capacity)
        }
        return OperationHandle(this, id, started)
    }

    /** Reads the current budget without starting a timer or recording an event. */
    fun timeBudget(id: OperationId): OperationTimeBudget = when (val budget = state.value.runningBudget(id)) {
        RunningBudget.Unspecified -> OperationTimeBudget.NotActive
        is RunningBudget.Timed -> if (budget.started.elapsedNow() >= budget.expected) {
            OperationTimeBudget.Overdue(budget.expected)
        } else OperationTimeBudget.Within(budget.expected)
    }

    /** Cold observer: only an active budget schedules a wake, and only while collected. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeTimeBudget(id: OperationId): Flow<OperationTimeBudget> =
        state.map { it.runningBudget(id) }.distinctUntilChanged().transformLatest { budget ->
            when (budget) {
                RunningBudget.Unspecified -> emit(OperationTimeBudget.NotActive)
                is RunningBudget.Timed -> {
                    if (budget.started.elapsedNow() < budget.expected) emit(OperationTimeBudget.Within(budget.expected))
                    while (state.value.runningBudget(id) == budget) {
                        val remaining = budget.expected - budget.started.elapsedNow()
                        if (!remaining.isPositive()) {
                            emit(OperationTimeBudget.Overdue(budget.expected))
                            break
                        }
                        // A supplied TimeSource, or early resumption, may not have reached the limit.
                        delay(remaining)
                    }
                }
            }
        }

    private fun List<OperationRecord>.runningBudget(id: OperationId): RunningBudget {
        val index = indexOfFirst { it.snapshot.id == id }
        return if (index >= 0) this[index].budget else RunningBudget.Unspecified
    }

    /** Discards history. Existing handles cannot revive removed records. */
    fun clear() { state.value = emptyList() }

    internal fun recordStep(
        id: OperationId,
        label: String,
        outcome: OperationStepOutcome,
        elapsedMillis: Long,
        key: OperationStepKey,
    ) {
        changeRunning(id) { current ->
            val elapsed = maxOf(current.elapsedMillis, elapsedMillis)
            val position = current.recordedStepCount + 1
            val step = OperationStep(position, label.take(120), outcome, elapsed, key)
            current.copy(elapsedMillis = elapsed, steps = (current.steps + step).takeLast(stepCapacity), recordedStepCount = position)
        }
    }

    internal fun finish(id: OperationId, status: OperationStatus, elapsedMillis: Long) {
        changeRunning(id) { current ->
            current.copy(status = status, elapsedMillis = maxOf(current.elapsedMillis, elapsedMillis))
        }
    }

    private fun changeRunning(id: OperationId, update: (OperationSnapshot) -> OperationSnapshot) {
        state.update { records ->
            val index = records.indexOfFirst { it.snapshot.id == id }
            if (index < 0 || records[index].snapshot.status != OperationStatus.Running) records
            else records.toMutableList().apply {
                val record = this[index]
                val next = update(record.snapshot)
                this[index] = record.copy(
                    snapshot = next,
                    budget = if (next.status == OperationStatus.Running) record.budget else RunningBudget.Unspecified,
                )
            }
        }
    }
}

/** Pass this handle only to stages belonging to this operation. The first terminal result wins. */
class OperationHandle internal constructor(
    private val timeline: OperationTimeline,
    val id: OperationId,
    private val started: TimeMark,
) {
    internal fun belongsTo(owner: OperationTimeline): Boolean = timeline === owner

    fun step(label: String, outcome: OperationStepOutcome) {
        timeline.recordStep(id, label, outcome, started.elapsedNow().inWholeMilliseconds, OperationStepKey.Unkeyed)
    }

    /** Records a comparable checkpoint with a prevalidated key shared by equivalent phases across runs. */
    fun checkpoint(key: OperationStepKey.Checkpoint, label: String, outcome: OperationStepOutcome) {
        timeline.recordStep(id, label, outcome, started.elapsedNow().inWholeMilliseconds, key)
    }

    fun succeed() = timeline.finish(id, OperationStatus.Succeeded, started.elapsedNow().inWholeMilliseconds)
    fun fail() = timeline.finish(id, OperationStatus.Failed, started.elapsedNow().inWholeMilliseconds)
    fun cancel() = timeline.finish(id, OperationStatus.Cancelled, started.elapsedNow().inWholeMilliseconds)
}
