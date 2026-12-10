package io.github.mothlight.ktor

import io.github.mothlight.CapturedBody
import io.github.mothlight.Mothlight
import io.github.mothlight.WebSocketCloseReport
import io.github.mothlight.WebSocketFrameKind
import io.github.mothlight.WebSocketHandlerState
import io.github.mothlight.WebSocketSessionCapture
import io.ktor.util.date.getTimeMillis
import io.ktor.websocket.DefaultWebSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.FrameType
import io.ktor.websocket.WebSocketSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.SendChannel

/**
 * Observe an already opened default Ktor session while running the original handler.
 * This never establishes, closes or reads the connection and never awaits its close reason.
 * The reported close code and the host handler's outcome are independent observations.
 */
@OptIn(ExperimentalCoroutinesApi::class)
suspend fun <T : Any> DefaultWebSocketSession.withMothlightWebSocketSession(
    mothlight: Mothlight,
    label: String,
    block: suspend WebSocketSessionCapture.() -> T,
): T {
    val capture = mothlight.webSockets.beginSession(label, getTimeMillis())
    if (capture.initiallyRecorded) {
        val reported = closeReason
        reported.invokeOnCompletion { cause ->
            val evidence = if (cause is Throwable) WebSocketCloseReport.Unavailable
                else reported.getCompleted()?.let { WebSocketCloseReport.Reported(it.code.toInt()) } ?: WebSocketCloseReport.Unavailable
            capture.reportClose(evidence)
        }
    }
    return try {
        capture.block().also { capture.finishHandler(WebSocketHandlerState.Returned) }
    } catch (cancelled: CancellationException) {
        capture.finishHandler(WebSocketHandlerState.Cancelled)
        throw cancelled
    } catch (failure: Throwable) {
        capture.finishHandler(WebSocketHandlerState.Failed)
        throw failure
    }
}

/**
 * Receives exactly one frame from the app's original channel and returns it unchanged.
 * Channel closure, cancellation, receive order and backpressure remain owned by the host.
 */
suspend fun ReceiveChannel<Frame>.receiveWithMothlight(
    mothlight: Mothlight,
    session: String,
    captureJsonPreview: Boolean = false,
): Frame = receive().also { mothlight.recordIncomingFrame(session, it, captureJsonPreview) }

/** Same receive operation, with an explicit capture handle for connection attribution. */
suspend fun ReceiveChannel<Frame>.receiveWithMothlight(
    session: WebSocketSessionCapture,
    captureJsonPreview: Boolean = false,
): Frame = receive().also { session.recordIncomingFrame(it, captureJsonPreview) }

/**
 * Alternative for an existing `for (frame in incoming)` loop. Record once after delivery;
 * do not combine it with [receiveWithMothlight] for the same frame.
 */
fun Mothlight.recordIncomingFrame(session: String, frame: Frame, captureJsonPreview: Boolean = false) {
    if (!enabled.value) return
    val kind = frame.mothlightKind()
    webSockets.recordIncoming(session, kind, frame.data.size, getTimeMillis(),
        frame.mothlightPreview(kind, captureJsonPreview && webSockets.captureJsonPreviews, webSockets.previewLimitBytes))
}

/** Record one host-delivered frame on this connection only. Incoming frames are not consumed here. */
fun WebSocketSessionCapture.recordIncomingFrame(frame: Frame, captureJsonPreview: Boolean = false) {
    if (!initiallyRecorded) return
    val kind = frame.mothlightKind()
    recordIncoming(kind, frame.data.size, getTimeMillis(),
        frame.mothlightPreview(kind, captureJsonPreview && captureJsonPreviews, previewLimitBytes))
}

/** Use in place of session.send(frame). Does not flush, retry or acknowledge delivery. */
suspend fun WebSocketSession.sendWithMothlight(frame: Frame, session: WebSocketSessionCapture) {
    send(frame)
    session.observeSendReturn(frame)
}

/** Use in place of channel.send(frame). Failed or cancelled calls do not create a return observation. */
suspend fun SendChannel<Frame>.sendWithMothlight(frame: Frame, session: WebSocketSessionCapture) {
    send(frame)
    session.observeSendReturn(frame)
}

private fun WebSocketSessionCapture.observeSendReturn(frame: Frame) {
    if (!initiallyRecorded) return
    try {
        recordOutgoingSendReturn(frame.mothlightKind(), frame.data.size, getTimeMillis())
    } catch (_: Exception) {
        // A recorder failure must not turn a normally returning host send into an error.
    }
}

private fun Frame.mothlightKind() = when (frameType) {
    FrameType.TEXT -> WebSocketFrameKind.Text
    FrameType.BINARY -> WebSocketFrameKind.Binary
    FrameType.CLOSE -> WebSocketFrameKind.Close
    FrameType.PING -> WebSocketFrameKind.Ping
    FrameType.PONG -> WebSocketFrameKind.Pong
}

private fun Frame.mothlightPreview(kind: WebSocketFrameKind, enabled: Boolean, limit: Int): CapturedBody = when {
    !enabled || kind != WebSocketFrameKind.Text -> CapturedBody.NotCaptured
    data.size > limit -> CapturedBody.TooLarge
    !fin -> CapturedBody.NotCaptured
    else -> {
        // Parse only opt-in, complete, bounded text; malformed bytes still reach the host.
        try { CapturedBody.Text(data.decodeToString(throwOnInvalidSequence = true)) }
        catch (_: CharacterCodingException) { CapturedBody.NotJson }
    }
}
