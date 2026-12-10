package io.github.mothlight.ktor

import io.github.mothlight.CapturedBody
import io.github.mothlight.Mothlight
import io.github.mothlight.Redactor
import io.github.mothlight.WebSocketFrameKind
import io.github.mothlight.WebSocketTrace
import io.ktor.websocket.Frame
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class MothlightWebSocketsTest {
    // A custom field makes this fixture ineligible for JVM coroutine stack-trace copying.
    private class TestSendFailure(val marker: Int) : IllegalStateException("test closure")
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

    @Test fun suspendedSendKeepsItsOriginalChannelAndCannotCrossARecordingPause() = runTest {
        val mothlight = Mothlight().also { it.setEnabled(true) }
        val trace = mothlight.webSockets
        val old = trace.beginSession("chat", 1)
        val channel = Channel<Frame>()
        val pending = Frame.Text("old")
        val deferred = launch(start = CoroutineStart.UNDISPATCHED) { channel.sendWithMothlight(pending, old) }

        assertTrue(trace.outgoing.value.isEmpty())
        mothlight.setEnabled(false)
        mothlight.setEnabled(true)
        val current = trace.beginSession("chat", 2)
        assertSame(pending, channel.receive())
        deferred.join()
        assertTrue(trace.outgoing.value.isEmpty())

        val buffer = Channel<Frame>(1)
        val message = Frame.Text("界")
        buffer.sendWithMothlight(message, current)
        assertSame(message, buffer.receive())
        assertTrue(buffer.tryReceive().isFailure)
        val seen = trace.outgoing.value.single()
        assertEquals(2L, seen.sessionId)
        assertEquals(WebSocketFrameKind.Text, seen.kind)
        assertEquals(3, seen.sizeBytes)
    }

    @Test fun failuresAndPostHandoffCancellationNeverLookLikeNormalSendReturns() = runTest {
        val mothlight = Mothlight().also { it.setEnabled(true) }
        val trace = mothlight.webSockets
        val session = trace.beginSession("chat", 1)
        val frame = Frame.Text("message")
        val closed = Channel<Frame>()
        val failure = TestSendFailure(41)
        closed.close(failure)
        assertSame(failure, assertFailsWith<TestSendFailure> { closed.sendWithMothlight(frame, session) })

        val rendezvous = Channel<Frame>()
        var sawCancellation = false
        val sender = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                rendezvous.sendWithMothlight(frame, session)
                fail("sender must observe cancellation")
            } catch (cancelled: CancellationException) {
                sawCancellation = true
                throw cancelled
            }
        }
        // The channel consumer already got the frame, but the sender continuation has not run.
        assertSame(frame, rendezvous.tryReceive().getOrThrow())
        sender.cancelAndJoin()
        assertTrue(sawCancellation)
        assertTrue(trace.outgoing.value.isEmpty())
        assertTrue(rendezvous.tryReceive().isFailure)
    }

    @Test fun anObservationFailureCannotReplaceAnAlreadySuccessfulSend() = runTest {
        var recorderHealthy = true
        val trace = WebSocketTrace(enabled = { check(recorderHealthy); true })
        val session = trace.beginSession("chat", 1)
        val frame = Frame.Text("message")
        val channel = Channel<Frame>(1)
        recorderHealthy = false
        channel.sendWithMothlight(frame, session)
        assertSame(frame, channel.receive())
        assertTrue(trace.outgoing.value.isEmpty())
    }
}
