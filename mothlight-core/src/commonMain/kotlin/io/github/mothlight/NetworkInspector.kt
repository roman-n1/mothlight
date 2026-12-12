package io.github.mothlight

import kotlinx.coroutines.flow.*
import kotlin.math.absoluteValue

/**
 * One bounded HTTP capture view. [interrupted] identifies retained rows whose
 * observation stopped on pause: their [Status.InProgress] is the last observed
 * status, not a claim that the request is still running.
 */
data class NetworkCaptureSnapshot(
    val rows: List<NetworkTransaction>,
    val interrupted: Set<String>,
)

/** Instance-owned HTTP recorder adapted from the original Debug panel. */
class NetworkInspector(
    private val capacity: Int = 200,
    val redactor: Redactor = Redactor(),
) {
    init { require(capacity > 0) }
    private class CaptureWindow
    private data class Retained(val row: NetworkTransaction, val window: CaptureWindow)
    private data class Recorder(
        val enabled: Boolean = false,
        val window: CaptureWindow = CaptureWindow(),
        val sequence: Long = 0,
        val retained: List<Retained> = emptyList(),
    ) {
        fun isInterrupted(entry: Retained) = entry.row.status == Status.InProgress && entry.window !== window
    }
    private val state = MutableStateFlow(Recorder())
    val enabled: StateFlow<Boolean> = state.projectState { it.enabled }
    /** Legacy feed; omits interrupted rows rather than reporting them as still in progress. */
    val transactions: StateFlow<List<NetworkTransaction>> = state.projectState { snapshot ->
        snapshot.retained.filterNot(snapshot::isInterrupted).map { it.row }
    }
    /** Read rows and interruption markers together, including after recording resumes. */
    val captureSnapshot: StateFlow<NetworkCaptureSnapshot> = state.projectState { snapshot ->
        NetworkCaptureSnapshot(
            snapshot.retained.map { it.row },
            snapshot.retained.filter(snapshot::isInterrupted).map { it.row.id }.toSet(),
        )
    }

    /** Pause ends unfinished observations without affecting host requests. Resume starts a new capture window. */
    fun setEnabled(value: Boolean) {
        state.update { if (it.enabled && !value) it.copy(enabled = false, window = CaptureWindow())
            else it.copy(enabled = value) }
    }

    fun clear() { state.update { it.copy(window = CaptureWindow(), retained = emptyList()) } }

    /** Record a start with an atomic, monotonically increasing ID, even across clear(). */
    fun recordStart(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: CapturedBody,
        now: Long,
    ): String {
        val start = state.getAndUpdate { it.copy(sequence = it.sequence + 1) }
        val seq = start.sequence + 1
        val id = seq.toString()
        if (!start.enabled) return id
        val tx = NetworkTransaction(
            id = id,
            sequenceNumber = seq,
            method = method,
            url = redactor.url(url),
            requestHeaders = redactor.headers(headers),
            requestBody = redactor.body(body),
            responseHeaders = emptyMap(),
            responseBody = CapturedBody.NotCaptured,
            startedAtMillis = now,
            status = Status.InProgress,
        )
        state.update { current ->
            if (!current.enabled || current.window !== start.window) return@update current
            // Redaction may finish out of order. Insert by the unique reserved sequence.
            val ordered = current.retained.toMutableList()
            val match = ordered.binarySearchBy(seq) { it.row.sequenceNumber }
            // An absent key is encoded as -insertionPoint - 1; an exact match goes just before the new row.
            val insertionPoint = (match + 1).absoluteValue
            ordered.add(insertionPoint, Retained(tx, start.window))
            current.copy(retained = ordered.takeLast(capacity))
        }
        return id
    }

    fun recordStart(method: String, url: String, headers: Map<String, String>, body: String, now: Long): String =
        recordStart(method, url, headers, CapturedBody.Text(body), now)

    fun recordSuccess(id: String, code: Int, headers: Map<String, String>, body: String, now: Long) =
        recordSuccess(id, code, headers, CapturedBody.Text(body), now)

    /** Complete only a retained request; late responses never resurrect evicted entries. */
    fun recordSuccess(
        id: String,
        code: Int,
        headers: Map<String, String>,
        body: CapturedBody,
        now: Long,
    ) = completeWith(id, code, headers, body) { now - it.startedAtMillis }

    /** Complete with an independently measured elapsed duration, not a wall-clock timestamp. */
    fun recordSuccessElapsed(
        id: String,
        code: Int,
        headers: Map<String, String>,
        body: CapturedBody,
        elapsedMillis: Long,
    ) = completeWith(id, code, headers, body) { elapsedMillis.coerceAtLeast(0) }

    private fun completeWith(
        id: String,
        code: Int,
        headers: Map<String, String>,
        body: CapturedBody,
        durationMillis: (NetworkTransaction) -> Long,
    ) {
        if (!state.value.enabled) return
        val scrubbedHeaders = redactor.headers(headers)
        val preview = redactor.body(body)
        updateRow(id) { tx ->
            tx.copy(responseHeaders = scrubbedHeaders,
                responseBody = if (preview == CapturedBody.NotCaptured) tx.responseBody else preview,
                status = Status.Completed(code, durationMillis(tx)))
        }
    }

    /**
     * Attach a preview to the retained request without changing its response status, headers
     * or duration. The preview may arrive before [recordSuccess], but cannot complete the request.
     * Disabled capture and requests that are from a previous capture window, already failed, cleared or evicted are ignored.
     */
    fun recordResponsePreview(id: String, body: CapturedBody) {
        val preview by lazy(LazyThreadSafetyMode.NONE) { redactor.body(body) }
        updateRow(id) { tx ->
            if (tx.status is Status.Failed) tx
            else {
                val captured = preview
                if (captured == CapturedBody.NotCaptured) tx else tx.copy(responseBody = captured)
            }
        }
    }

    /** The host must pass a scrubbed error label, not an exception message containing secrets. */
    fun recordFailure(id: String, error: String, now: Long) {
        updateRow(id) { tx -> tx.copy(status = Status.Failed(error, now - tx.startedAtMillis)) }
    }

    /** The error label must be scrubbed; elapsed time is independent of the wall-clock start. */
    fun recordFailureElapsed(id: String, error: String, elapsedMillis: Long) {
        updateRow(id) { tx -> tx.copy(status = Status.Failed(error, elapsedMillis.coerceAtLeast(0))) }
    }

    private fun updateRow(id: String, transform: (NetworkTransaction) -> NetworkTransaction) {
        state.update { current ->
            // While paused, no retained request belongs to the new window yet.
            current.copy(retained = current.retained.map { entry ->
                if (entry.row.id != id || entry.window !== current.window) entry
                else entry.copy(row = transform(entry.row))
            })
        }
    }
}
