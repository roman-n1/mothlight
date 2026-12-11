package io.github.mothlight

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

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

/**
 * Hints about retained observations, not proof of duplicate work or a leak.
 * A burst is latched for a row once five values arrive within one second.
 * Same-label groups count retained active subscriptions, across stream types.
 */
data class RoomSubscriptionDiagnostics(
    val snapshot: RoomSubscriptionSnapshot,
    val burstIds: Set<Long>,
    val sharedActiveLabels: Map<String, Int>,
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
class RoomSubscriptions internal constructor(
    private val capacity: Int,
    timeSource: TimeSource,
    private val beforePublish: (Long) -> Unit,
) {
    internal constructor(capacity: Int, timeSource: TimeSource = TimeSource.Monotonic) : this(capacity, timeSource, {})

    init { require(capacity > 0) }

    private val sequence = MutableStateFlow(0L)
    private val state = MutableStateFlow(SubscriptionState(RoomSubscriptionSnapshot(recording = false, records = emptyList())))
    private val origin = timeSource.markNow()
    val snapshot: StateFlow<RoomSubscriptionSnapshot> = SubscriptionStateView(state) { it.snapshot }
    val diagnostics: StateFlow<RoomSubscriptionDiagnostics> = SubscriptionStateView(state) { current ->
        val sharedLabels = current.snapshot.records.asSequence()
            .filter { it.status == RoomSubscriptionStatus.Active }
            .groupingBy { it.label }
            .eachCount()
            .filterValues { it > 1 }
        RoomSubscriptionDiagnostics(current.snapshot, current.burstIds, sharedLabels)
    }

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
     * A start belongs to the recording window at entry; it cannot cross a clear or pause.
     * Emit before forwarding a value. Record terminal events before callbacks can dispose.
     * A static [label] must not contain SQL, parameters, result values or other private data.
     */
    fun begin(label: String, kind: RoomSubscriptionKind): RoomSubscriptionObservation {
        val admitted = state.value
        if (!admitted.snapshot.recording) return unrecordedSubscription
        val window = admitted.captureWindow
        val id = sequence.updateAndGet { it + 1 }
        val record = RoomSubscriptionRecord(id, label.trim().take(120).ifEmpty { "Room" }, kind, RoomSubscriptionStatus.Active, 0)
        beforePublish(id)
        while (true) {
            val current = state.value
            if (current.captureWindow !== window || !current.snapshot.recording) return unrecordedSubscription
            val records = current.snapshot.records
            val nextSnapshot = current.snapshot.copy(records = (records + record).takeLast(capacity))
            val next = if (records.size < capacity) current.copy(snapshot = nextSnapshot) else {
                val evicted = records.first().id
                current.copy(snapshot = nextSnapshot, windows = current.windows - evicted, burstIds = current.burstIds - evicted)
            }
            if (state.compareAndSet(current, next)) return RoomSubscriptionObservation { change(id, it) }
        }
    }

    internal fun setEnabled(enabled: Boolean) {
        state.update { current ->
            val snapshot = current.snapshot
            if (snapshot.recording == enabled) current
            else if (enabled) current.copy(snapshot = snapshot.copy(recording = true))
            else current.copy(
                snapshot = snapshot.copy(recording = false, records = snapshot.records.map { record ->
                    if (record.status == RoomSubscriptionStatus.Active) record.copy(status = RoomSubscriptionStatus.RecordingPaused) else record
                }),
                windows = emptyMap(),
                captureWindow = RoomCaptureWindow(),
            )
        }
    }

    internal fun clear() { state.update { SubscriptionState(it.snapshot.copy(records = emptyList())) } }

    private fun change(id: Long, next: RoomSubscriptionStatus) {
        state.update { current ->
            val records = current.snapshot.records
            val index = records.indexOfFirst { it.id == id && it.status == RoomSubscriptionStatus.Active }
            if (index < 0) current
            else {
                val record = records[index]
                val changed = if (next == RoomSubscriptionStatus.Active) {
                    record.copy(emissions = if (record.emissions == Long.MAX_VALUE) Long.MAX_VALUE else record.emissions + 1)
                } else record.copy(status = next)
                val updated = current.copy(snapshot = current.snapshot.copy(records = records.toMutableList().apply { this[index] = changed }))
                when {
                    next != RoomSubscriptionStatus.Active -> updated.copy(windows = current.windows - id)
                    id in current.burstIds -> updated
                    else -> {
                        val now = origin.elapsedNow()
                        val window = current.windows[id].orEmpty().filter { now - it <= BURST_WINDOW } + now
                        if (window.size >= BURST_SIZE) updated.copy(windows = current.windows - id, burstIds = current.burstIds + id)
                        else updated.copy(windows = current.windows + (id to window))
                    }
                }
            }
        }
    }
}

private data class SubscriptionState(
    val snapshot: RoomSubscriptionSnapshot,
    val windows: Map<Long, List<Duration>> = emptyMap(),
    val burstIds: Set<Long> = emptySet(),
    val captureWindow: RoomCaptureWindow = RoomCaptureWindow(),
)

// Identity keeps even an empty clear or a pause/resume distinct in the CAS loop.
private class RoomCaptureWindow

private const val BURST_SIZE = 5
private val BURST_WINDOW = 1.seconds

// Two read-only projections of the same atomic state; no extra collector or background scope.
@OptIn(ExperimentalForInheritanceCoroutinesApi::class)
private class SubscriptionStateView<T : Any>(
    private val source: StateFlow<SubscriptionState>,
    private val project: (SubscriptionState) -> T,
) : StateFlow<T> {
    override val value: T get() = project(source.value)
    override val replayCache: List<T> get() = listOf(value)

    override suspend fun collect(collector: FlowCollector<T>): Nothing {
        source.map(project).distinctUntilChanged().collect(collector)
        error("Room subscription state flow cannot complete")
    }
}
