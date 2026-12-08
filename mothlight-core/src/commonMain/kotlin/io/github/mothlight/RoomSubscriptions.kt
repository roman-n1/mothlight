package io.github.mothlight

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet

enum class RoomSubscriptionKind { Flow, RxObservable, RxFlowable }

enum class RoomSubscriptionStatus { Active, Completed, Cancelled, UpstreamFailed, CollectorFailed, RecordingPaused }

data class RoomSubscriptionRecord(
    val id: Long,
    val label: String,
    val kind: RoomSubscriptionKind,
    val status: RoomSubscriptionStatus,
    val emissions: Long,
)

/** Bounded retained observations. This is not a global count of all active Room subscriptions. */
data class RoomSubscriptionSnapshot(
    val recording: Boolean,
    val records: List<RoomSubscriptionRecord>,
)

/** Signals for a single actual collection/subscription. The first terminal signal wins. */
class RoomSubscriptionObservation internal constructor(private val update: (RoomSubscriptionStatus) -> Unit) {
    fun emission() = update(RoomSubscriptionStatus.Active)
    fun complete() = update(RoomSubscriptionStatus.Completed)
    fun cancel() = update(RoomSubscriptionStatus.Cancelled)
    fun upstreamFailed() = update(RoomSubscriptionStatus.UpstreamFailed)
    fun collectorFailed() = update(RoomSubscriptionStatus.CollectorFailed)
}

private val unrecordedSubscription = RoomSubscriptionObservation { }

/** Observe subscriptions explicitly at the DAO boundary, without dependencies on any Room or Rx version. */
class RoomSubscriptions internal constructor(private val capacity: Int) {
    init { require(capacity > 0) }

    private val sequence = MutableStateFlow(0L)
    private val state = MutableStateFlow(RoomSubscriptionSnapshot(recording = false, records = emptyList()))
    val snapshot: StateFlow<RoomSubscriptionSnapshot> = state.asStateFlow()

    /**
     * Wrap a DAO Flow without collecting it. Each downstream collector gets a distinct record.
     * Only a static, non-sensitive [label], lifecycle status, and emission count are retained.
     */
    fun <T : Any> observe(label: String, upstream: Flow<T>): Flow<T> = flow {
        val observation = begin(label, RoomSubscriptionKind.Flow)
        if (observation === unrecordedSubscription) {
            upstream.collect { emit(it) }
            return@flow
        }
        try {
            upstream.onEach { observation.emission() }.catch { cause ->
                // A Flow catch operator never catches a downstream collector error.
                if (cause !is CancellationException) observation.upstreamFailed()
                throw cause
            }.collect { emit(it) }
            observation.complete()
        } catch (cause: CancellationException) {
            observation.cancel()
            throw cause
        } catch (cause: Throwable) {
            observation.collectorFailed()
            throw cause
        }
    }

    /**
     * Start recording one actual subscription, not the construction of a stream.
     * Emit before forwarding a value. Record terminal events before callbacks can dispose.
     * A static [label] must not contain SQL, parameters, result values or other private data.
     */
    fun begin(label: String, kind: RoomSubscriptionKind): RoomSubscriptionObservation {
        if (!state.value.recording) return unrecordedSubscription
        val id = sequence.updateAndGet { it + 1 }
        val record = RoomSubscriptionRecord(id, label.trim().take(120).ifEmpty { "Room" }, kind, RoomSubscriptionStatus.Active, 0)
        while (true) {
            val current = state.value
            if (!current.recording) return unrecordedSubscription
            val next = current.copy(records = (current.records + record).takeLast(capacity))
            if (state.compareAndSet(current, next)) return RoomSubscriptionObservation { change(id, it) }
        }
    }

    internal fun setEnabled(enabled: Boolean) {
        state.update { current ->
            if (current.recording == enabled) current
            else if (enabled) current.copy(recording = true)
            else current.copy(recording = false, records = current.records.map { record ->
                if (record.status == RoomSubscriptionStatus.Active) record.copy(status = RoomSubscriptionStatus.RecordingPaused) else record
            })
        }
    }

    internal fun clear() { state.update { it.copy(records = emptyList()) } }

    private fun change(id: Long, next: RoomSubscriptionStatus) {
        state.update { current ->
            val index = current.records.indexOfFirst { it.id == id && it.status == RoomSubscriptionStatus.Active }
            if (index < 0) current
            else {
                val record = current.records[index]
                val changed = if (next == RoomSubscriptionStatus.Active) {
                    record.copy(emissions = if (record.emissions == Long.MAX_VALUE) Long.MAX_VALUE else record.emissions + 1)
                } else record.copy(status = next)
                current.copy(records = current.records.toMutableList().apply { this[index] = changed })
            }
        }
    }
}
