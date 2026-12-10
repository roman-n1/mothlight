package io.github.mothlight

import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

private const val MAX_WEBSOCKET_PREVIEW_BYTES = 8192

enum class WebSocketFrameKind { Text, Binary, Close, Ping, Pong }

/** One frame delivered to the host, not a raw wire capture. */
data class IncomingWebSocketFrame(
    val sequence: Long,
    val session: String,
    val kind: WebSocketFrameKind,
    val sizeBytes: Int,
    val timestampMillis: Long,
    val preview: CapturedBody,
)

/** Metadata from a host send call that returned, not a wire capture or delivery receipt. */
data class OutgoingWebSocketSendReturn(
    val sequence: Long,
    val sessionId: Long,
    val session: String,
    val kind: WebSocketFrameKind,
    val sizeBytes: Int,
    val timestampMillis: Long,
)

/** A bounded feed. No sockets or frame bytes are owned by the recorder. */
class WebSocketTrace(
    private val capacity: Int = 200,
    private val redactor: Redactor = Redactor(),
    private val enabled: () -> Boolean = { true },
) {
    init { require(capacity > 0) }

    private data class TraceState(
        val generation: Long = 0,
        val paused: Boolean = false,
        val sequence: Long = 0,
        val lastSessionId: Long = 0,
        val outgoingSequence: Long = 0,
        val outgoing: List<OutgoingWebSocketSendReturn> = emptyList(),
        val observations: WebSocketTraceSnapshot = WebSocketTraceSnapshot(),
    )

    private val state = MutableStateFlow(TraceState())
    val snapshot: StateFlow<WebSocketTraceSnapshot> = state.project { it.observations }
    val frames: StateFlow<List<IncomingWebSocketFrame>> = snapshot.project { it.frames }
    /** Independently bounded from incoming frames, with its own observation sequence. */
    val outgoing: StateFlow<List<OutgoingWebSocketSendReturn>> = state.project { it.outgoing }
    val captureJsonPreviews: Boolean get() = redactor.captureJsonBodies
    val previewLimitBytes: Int get() = minOf(redactor.bodyLimit, MAX_WEBSOCKET_PREVIEW_BYTES)

    /** Use a static, non-sensitive label. The returned handle is unique even if labels repeat. */
    fun beginSession(label: String, enteredAtMillis: Long): WebSocketSessionCapture {
        val safeLabel = label.take(128)
        while (true) {
            val current = state.value
            if (current.paused || !enabled()) return WebSocketSessionCapture(this, current.generation, 0, safeLabel)
            val id = current.lastSessionId + 1
            val row = WebSocketSessionObservation(id, safeLabel, enteredAtMillis)
            val updated = current.copy(lastSessionId = id, observations = current.observations.copy(
                sessions = (current.observations.sessions + row).takeLast(capacity),
            ))
            if (state.compareAndSet(current, updated)) return WebSocketSessionCapture(this, current.generation, id, safeLabel)
        }
    }

    /** Use a static, non-sensitive label. Called by the original frame-only integration. */
    fun recordIncoming(
        session: String,
        kind: WebSocketFrameKind,
        sizeBytes: Int,
        timestampMillis: Long,
        preview: CapturedBody = CapturedBody.NotCaptured,
    ) = recordFrame(state.value.generation, 0, session.take(128), kind, sizeBytes, timestampMillis, preview)

    internal fun recordScopedFrame(
        capture: WebSocketSessionCapture,
        kind: WebSocketFrameKind,
        sizeBytes: Int,
        timestampMillis: Long,
        preview: CapturedBody,
    ) {
        if (capture.id != 0L) recordFrame(capture.generation, capture.id, capture.label, kind, sizeBytes, timestampMillis, preview)
    }

    private fun recordFrame(
        generation: Long,
        id: Long,
        label: String,
        kind: WebSocketFrameKind,
        sizeBytes: Int,
        timestampMillis: Long,
        preview: CapturedBody,
    ) {
        fun accepts(current: TraceState) =
            !current.paused && enabled() && current.generation == generation
        if (!accepts(state.value)) return
        require(sizeBytes >= 0)
        val captured = when {
            kind != WebSocketFrameKind.Text || !captureJsonPreviews || preview == CapturedBody.NotCaptured -> CapturedBody.NotCaptured
            sizeBytes > previewLimitBytes -> CapturedBody.TooLarge
            else -> boundedPreview(redactor.body(boundedPreview(preview)))
        }
        state.update { current ->
            if (!accepts(current)) return@update current
            val sequence = current.sequence + 1
            val item = IncomingWebSocketFrame(sequence, label, kind, sizeBytes, timestampMillis, captured)
            val previousFrames = current.observations.frames
            val retained = (previousFrames + item).takeLast(capacity)
            val previousLinks = current.observations.frameSessions
            val remainingLinks = if (previousFrames.size == capacity) previousLinks - previousFrames.first().sequence else previousLinks
            val links = if (id == 0L) remainingLinks else remainingLinks + (sequence to WebSocketFrameSession.Tracked(id))
            current.copy(sequence = sequence, observations = current.observations.copy(frames = retained, frameSessions = links))
        }
    }

    internal fun recordOutgoingSendReturn(
        capture: WebSocketSessionCapture,
        kind: WebSocketFrameKind,
        sizeBytes: Int,
        timestampMillis: Long,
    ) {
        if (capture.id == 0L || sizeBytes < 0 ||
            (kind != WebSocketFrameKind.Text && kind != WebSocketFrameKind.Binary)) return
        state.update { current ->
            if (current.paused || !enabled() || current.generation != capture.generation) return@update current
            val sequence = current.outgoingSequence + 1
            val observation = OutgoingWebSocketSendReturn(
                sequence, capture.id, capture.label, kind, sizeBytes, timestampMillis,
            )
            current.copy(outgoingSequence = sequence, outgoing = (current.outgoing + observation).takeLast(capacity))
        }
    }

    internal fun updateSession(
        capture: WebSocketSessionCapture,
        update: (WebSocketSessionObservation) -> WebSocketSessionObservation,
    ) {
        state.update { current ->
            if (current.paused || !enabled() || current.generation != capture.generation || capture.id == 0L) return@update current
            val sessions = current.observations.sessions.map { if (it.id == capture.id) update(it) else it }
            current.copy(observations = current.observations.copy(sessions = sessions))
        }
    }

    private fun boundedPreview(body: CapturedBody): CapturedBody = when {
        body !is CapturedBody.Text -> body
        body.value.length > previewLimitBytes || body.value.encodeToByteArray().size > previewLimitBytes -> CapturedBody.TooLarge
        else -> body
    }

    internal fun setCaptureEnabled(value: Boolean) {
        state.update { current ->
            when {
                current.paused == !value -> current
                value -> current.copy(paused = false)
                else -> current.copy(generation = current.generation + 1, paused = true, observations = current.observations.copy(
                    sessions = current.observations.sessions.map {
                        if (it.handler == WebSocketHandlerState.Running || it.close == WebSocketCloseReport.NotObserved)
                            it.copy(recordingInterrupted = true) else it
                    },
                ))
            }
        }
    }

    fun clear() {
        state.update {
            it.copy(generation = it.generation + 1, outgoing = emptyList(), observations = WebSocketTraceSnapshot())
        }
    }
}

@OptIn(ExperimentalForInheritanceCoroutinesApi::class)
private fun <T : Any, U : Any> StateFlow<T>.project(transform: (T) -> U): StateFlow<U> =
    object : StateFlow<U> {
        override val value: U get() = transform(this@project.value)
        override val replayCache: List<U> get() = listOf(value)
        override suspend fun collect(collector: FlowCollector<U>): Nothing {
            this@project.map(transform).distinctUntilChanged().collect(collector)
            error("StateFlow cannot complete")
        }
    }
