package io.github.mothlight.ktor

import io.github.mothlight.CapturedBody
import io.github.mothlight.Mothlight
import io.github.mothlight.Redactor
import io.github.mothlight.WebSocketFrameKind
import io.ktor.websocket.Frame
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class MothlightWebSocketsTest {
    @Test fun sameFramesAreDeliveredOnceInOrderAndHistoryIsBounded() = runTest {
        val mothlight = Mothlight(capacity = 2)
        val incoming = Channel<Frame>(Channel.UNLIMITED)
        val text = Frame.Text("my private text")
        val binary = Frame.Binary(true, byteArrayOf(10, 20, 30))
        val last = Frame.Text("last")
        val inactive = Frame.Text("before recording")
        for (item in listOf(inactive, text, binary, last)) incoming.send(item)
        incoming.close()
        assertSame(inactive, incoming.receiveWithMothlight(mothlight, "session"))
        assertTrue(mothlight.webSockets.frames.value.isEmpty())
        mothlight.setEnabled(true)
        assertTrue(mothlight.webSockets.frames.value.isEmpty())
        assertSame(text, incoming.receiveWithMothlight(mothlight, "session"))
        assertSame(binary, incoming.receiveWithMothlight(mothlight, "session"))
        assertSame(last, incoming.receiveWithMothlight(mothlight, "other"))
        assertFailsWith<ClosedReceiveChannelException> { incoming.receiveWithMothlight(mothlight, "other") }
        val recorded = mothlight.webSockets.frames.value
        assertEquals(listOf(2L, 3L), recorded.map { it.sequence })
        assertEquals(listOf(WebSocketFrameKind.Binary, WebSocketFrameKind.Text), recorded.map { it.kind })
        assertEquals(listOf(3, 4), recorded.map { it.sizeBytes })
        assertEquals(listOf("session", "other"), recorded.map { it.session })
        assertTrue(recorded.all { it.preview == CapturedBody.NotCaptured })
        assertTrue(mothlight.network.transactions.value.isEmpty())
        mothlight.clear()
        assertTrue(mothlight.webSockets.frames.value.isEmpty())
        mothlight.recordIncomingFrame("session", Frame.Text("after clear"))
        assertEquals(4L, mothlight.webSockets.frames.value.single().sequence)
    }

    @Test fun recordedJsonPreviewNeedsBothOptInsAndDoesNotExposeInvalidOrLargeFrames() = runTest {
        val mothlight = Mothlight(redactor = Redactor(captureJsonBodies = true, bodyLimit = 64))
        val defaultMothlight = Mothlight()
        mothlight.setEnabled(true)
        defaultMothlight.setEnabled(true)
        val message = Frame.Text("""{"token":"secret-value","event":"updated"}""")
        defaultMothlight.recordIncomingFrame("session", message, captureJsonPreview = true)
        assertEquals(CapturedBody.NotCaptured, defaultMothlight.webSockets.frames.value.single().preview)
        mothlight.recordIncomingFrame("session", message)
        mothlight.recordIncomingFrame("session", message, captureJsonPreview = true)
        mothlight.recordIncomingFrame("session", Frame.Text("private plaintext"), captureJsonPreview = true)
        mothlight.recordIncomingFrame("session", Frame.Text("界".repeat(24)), captureJsonPreview = true)
        mothlight.recordIncomingFrame("session", Frame.Text(true, byteArrayOf(0xff.toByte())), captureJsonPreview = true)
        mothlight.recordIncomingFrame("session", Frame.Text(false, "{}".encodeToByteArray()), captureJsonPreview = true)
        mothlight.recordIncomingFrame("session", Frame.Binary(true, "{}".encodeToByteArray()), captureJsonPreview = true)
        val previews = mothlight.webSockets.frames.value.map { it.preview }
        assertEquals(listOf(
            CapturedBody.NotCaptured,
            CapturedBody.Text("""{"token":"***","event":"updated"}"""),
            CapturedBody.NotJson,
            CapturedBody.TooLarge,
            CapturedBody.NotJson,
            CapturedBody.NotCaptured,
            CapturedBody.NotCaptured,
        ), previews)
        assertFalse(previews.toString().contains("secret-value"))
        assertFalse(previews.toString().contains("private plaintext"))
    }

    @Test fun cancellationDoesNotConsumeAnotherFrameOrCreateAnObservation() = runTest {
        val mothlight = Mothlight().also { it.setEnabled(true) }
        val incoming = Channel<Frame>(Channel.UNLIMITED)
        val cancelledReader = launch(start = CoroutineStart.UNDISPATCHED) {
            incoming.receiveWithMothlight(mothlight, "session")
            fail("cancelled wait must not complete")
        }
        cancelledReader.cancelAndJoin()
        assertTrue(mothlight.webSockets.frames.value.isEmpty())
        val frame = Frame.Text("next")
        incoming.send(frame)
        assertSame(frame, incoming.receiveWithMothlight(mothlight, "session"))
        assertEquals(1L, mothlight.webSockets.frames.value.single().sequence)
    }

    @Test fun webSocketPreviewLimitCannotBeRaisedByHttpConfiguration() {
        val mothlight = Mothlight(redactor = Redactor(captureJsonBodies = true, bodyLimit = 16384))
        mothlight.setEnabled(true)
        val frame = Frame.Text("{\"value\":\"" + "a".repeat(8192) + "\"}")
        mothlight.recordIncomingFrame("session", frame, captureJsonPreview = true)
        assertEquals(CapturedBody.TooLarge, mothlight.webSockets.frames.value.single().preview)
    }
}
