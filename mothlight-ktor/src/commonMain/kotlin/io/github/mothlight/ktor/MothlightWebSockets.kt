package io.github.mothlight.ktor

import io.github.mothlight.CapturedBody
import io.github.mothlight.Mothlight
import io.github.mothlight.WebSocketFrameKind
import io.ktor.util.date.getTimeMillis
import io.ktor.websocket.Frame
import io.ktor.websocket.FrameType
import kotlinx.coroutines.channels.ReceiveChannel

/**
 * Receives exactly one frame from the app's original channel and returns it unchanged.
 * Channel closure, cancellation, receive order and backpressure remain owned by the host.
 */
suspend fun ReceiveChannel<Frame>.receiveWithMothlight(
    mothlight: Mothlight,
    session: String,
    captureJsonPreview: Boolean = false,
): Frame = receive().also { mothlight.recordIncomingFrame(session, it, captureJsonPreview) }

/**
 * Alternative for an existing `for (frame in incoming)` loop. Record once after delivery;
 * do not combine it with [receiveWithMothlight] for the same frame.
 */
fun Mothlight.recordIncomingFrame(session: String, frame: Frame, captureJsonPreview: Boolean = false) {
    if (!enabled.value) return
    val observedAtMillis = getTimeMillis()
    val kind = when (frame.frameType) {
        FrameType.TEXT -> WebSocketFrameKind.Text
        FrameType.BINARY -> WebSocketFrameKind.Binary
        FrameType.CLOSE -> WebSocketFrameKind.Close
        FrameType.PING -> WebSocketFrameKind.Ping
        FrameType.PONG -> WebSocketFrameKind.Pong
    }
    val size = frame.data.size
    val preview = when {
        !captureJsonPreview || !webSockets.captureJsonPreviews || kind != WebSocketFrameKind.Text -> CapturedBody.NotCaptured
        size > webSockets.previewLimitBytes -> CapturedBody.TooLarge
        !frame.fin -> CapturedBody.NotCaptured
        else -> {
            // Parse only opt-in, complete, bounded text; malformed bytes still reach the host.
            try { CapturedBody.Text(frame.data.decodeToString(throwOnInvalidSequence = true)) }
            catch (_: CharacterCodingException) { CapturedBody.NotJson }
        }
    }
    webSockets.recordIncoming(session, kind, size, observedAtMillis, preview)
}
