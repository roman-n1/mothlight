package io.github.mothlight

/** An observation of Ktor's session API, not a wire-level assertion about the peer. */
sealed interface WebSocketCloseReport {
    data object NotObserved : WebSocketCloseReport
    data object Unavailable : WebSocketCloseReport
    data class Reported(val code: Int) : WebSocketCloseReport
}

enum class WebSocketHandlerState { Running, Returned, Cancelled, Failed }

sealed interface WebSocketFrameSession {
    data object Untracked : WebSocketFrameSession
    data class Tracked(val id: Long) : WebSocketFrameSession
}

data class WebSocketSessionObservation(
    val id: Long,
    val label: String,
    val enteredAtMillis: Long,
    val handler: WebSocketHandlerState = WebSocketHandlerState.Running,
    val close: WebSocketCloseReport = WebSocketCloseReport.NotObserved,
    val recordingInterrupted: Boolean = false,
)

data class WebSocketTraceSnapshot(
    val frames: List<IncomingWebSocketFrame> = emptyList(),
    val sessions: List<WebSocketSessionObservation> = emptyList(),
    internal val frameSessions: Map<Long, WebSocketFrameSession.Tracked> = emptyMap(),
) {
    fun sessionForFrame(sequence: Long): WebSocketFrameSession =
        frameSessions[sequence] ?: WebSocketFrameSession.Untracked
}

/** A session-scoped capture handle; it never opens or owns the underlying connection. */
class WebSocketSessionCapture internal constructor(
    private val trace: WebSocketTrace,
    internal val generation: Long,
    internal val id: Long,
    internal val label: String,
) {
    val initiallyRecorded: Boolean get() = id != 0L
    val captureJsonPreviews: Boolean get() = trace.captureJsonPreviews
    val previewLimitBytes: Int get() = trace.previewLimitBytes

    fun recordIncoming(
        kind: WebSocketFrameKind,
        sizeBytes: Int,
        timestampMillis: Long,
        preview: CapturedBody = CapturedBody.NotCaptured,
    ) = trace.recordScopedFrame(this, kind, sizeBytes, timestampMillis, preview)

    /** Record a normally returning, host-instrumented data send, not a delivery receipt. */
    fun recordOutgoingSendReturn(kind: WebSocketFrameKind, sizeBytes: Int, timestampMillis: Long) =
        trace.recordOutgoingSendReturn(this, kind, sizeBytes, timestampMillis)

    fun reportClose(report: WebSocketCloseReport) = trace.updateSession(this) {
        if (it.close == WebSocketCloseReport.NotObserved) it.copy(close = report) else it
    }

    fun finishHandler(outcome: WebSocketHandlerState) = trace.updateSession(this) {
        if (it.handler == WebSocketHandlerState.Running) it.copy(handler = outcome) else it
    }
}
