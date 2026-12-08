package io.github.mothlight

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet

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

/** A bounded feed. No sockets or frame bytes are owned by the recorder. */
class WebSocketTrace(
    private val capacity: Int = 200,
    private val redactor: Redactor = Redactor(),
    private val enabled: () -> Boolean = { true },
) {
    init { require(capacity > 0) }

    private val sequence = MutableStateFlow(0L)
    private val state = MutableStateFlow<List<IncomingWebSocketFrame>>(emptyList())
    val frames = state.asStateFlow()
    val captureJsonPreviews: Boolean get() = redactor.captureJsonBodies
    val previewLimitBytes: Int get() = minOf(redactor.bodyLimit, MAX_WEBSOCKET_PREVIEW_BYTES)

    /**
     * Use a static, non-sensitive label, distinct for sessions you want to distinguish.
     * Text previews are redacted before entering the observable feed.
     */
    fun recordIncoming(
        session: String,
        kind: WebSocketFrameKind,
        sizeBytes: Int,
        timestampMillis: Long,
        preview: CapturedBody = CapturedBody.NotCaptured,
    ) {
        if (!enabled()) return
        require(sizeBytes >= 0)
        val captured = when {
            kind != WebSocketFrameKind.Text || !captureJsonPreviews || preview == CapturedBody.NotCaptured -> CapturedBody.NotCaptured
            sizeBytes > previewLimitBytes -> CapturedBody.TooLarge
            else -> boundedPreview(redactor.body(boundedPreview(preview)))
        }
        val item = IncomingWebSocketFrame(
            sequence.updateAndGet { it + 1 }, session.take(128), kind, sizeBytes, timestampMillis, captured,
        )
        // Do not let a delayed concurrent publication reorder or evict newer observations.
        state.update { (it + item).sortedBy(IncomingWebSocketFrame::sequence).takeLast(capacity) }
    }

    private fun boundedPreview(body: CapturedBody): CapturedBody = when {
        body !is CapturedBody.Text -> body
        body.value.length > previewLimitBytes || body.value.encodeToByteArray().size > previewLimitBytes -> CapturedBody.TooLarge
        else -> body
    }

    fun clear() { state.value = emptyList() }
}
