package io.github.mothlight

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlin.jvm.JvmInline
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
    private val state = MutableStateFlow<List<OperationSnapshot>>(emptyList())
    val operations = state.asStateFlow()

    /** Starts a separate operation even when another operation uses the same label. */
    fun begin(label: String): OperationHandle {
        val started = timeSource.markNow()
        val id = OperationId(sequence.updateAndGet { it + 1 })
        val operation = OperationSnapshot(id, label.take(120), OperationStatus.Running, 0, emptyList(), 0)
        state.update { operations -> (operations + operation).sortedBy { it.id.value }.takeLast(capacity) }
        return OperationHandle(this, id, started)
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
        state.update { operations ->
            val index = operations.indexOfFirst { it.id == id }
            if (index < 0 || operations[index].status != OperationStatus.Running) operations
            else operations.toMutableList().apply { this[index] = update(this[index]) }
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
