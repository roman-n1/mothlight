package io.github.mothlight

import kotlin.test.*

class WebSocketLifecycleTest {
    @Test fun lateEndAndBufferedFramesAreAttributedWithoutChangingTransportObservation() {
        val trace = WebSocketTrace()
        val first = trace.beginSession("chat", 1)
        val second = trace.beginSession("chat", 2)
        first.reportClose(WebSocketCloseReport.Reported(1000))
        first.recordIncoming(WebSocketFrameKind.Text, 4, 3)
        first.finishHandler(WebSocketHandlerState.Returned)
        val snapshot = trace.snapshot.value
        assertEquals(listOf(1L, 2L), snapshot.sessions.map { it.id })
        assertEquals(listOf(WebSocketHandlerState.Returned, WebSocketHandlerState.Running), snapshot.sessions.map { it.handler })
        assertEquals(listOf(WebSocketCloseReport.Reported(1000), WebSocketCloseReport.NotObserved), snapshot.sessions.map { it.close })
        assertEquals(WebSocketFrameSession.Tracked(1), snapshot.sessionForFrame(snapshot.frames.single().sequence))
    }

    @Test fun pausedOrClearedSessionsCannotResurrectOrAttachToNewSessions() {
        val mothlight = Mothlight().also { it.setEnabled(true) }
        val trace = mothlight.webSockets
        val first = trace.beginSession("chat", 1)
        mothlight.setEnabled(false)
        val whilePaused = trace.beginSession("chat", 2)
        mothlight.setEnabled(true)
        first.reportClose(WebSocketCloseReport.Reported(1000))
        first.recordIncoming(WebSocketFrameKind.Text, 4, 3)
        whilePaused.recordIncoming(WebSocketFrameKind.Text, 4, 3)
        val interrupted = trace.snapshot.value.sessions.single()
        assertTrue(interrupted.recordingInterrupted)
        assertEquals(WebSocketCloseReport.NotObserved, interrupted.close)
        assertTrue(trace.frames.value.isEmpty())
        val preClear = trace.beginSession("chat", 4)
        mothlight.clear()
        val current = trace.beginSession("chat", 5)
        preClear.finishHandler(WebSocketHandlerState.Cancelled)
        preClear.recordIncoming(WebSocketFrameKind.Text, 4, 6)
        current.recordIncoming(WebSocketFrameKind.Binary, 1, 7)
        val snapshot = trace.snapshot.value
        assertEquals(3L, snapshot.sessions.single().id)
        assertEquals(WebSocketHandlerState.Running, snapshot.sessions.single().handler)
        assertEquals(WebSocketFrameSession.Tracked(3), snapshot.sessionForFrame(snapshot.frames.single().sequence))
    }

    @Test fun bothFeedsAndFrameAssociationsAreBounded() {
        val trace = WebSocketTrace(capacity = 1)
        val first = trace.beginSession("chat", 1)
        first.recordIncoming(WebSocketFrameKind.Text, 4, 2)
        val second = trace.beginSession("chat", 3)
        first.finishHandler(WebSocketHandlerState.Failed)
        second.recordIncoming(WebSocketFrameKind.Text, 7, 4)
        val snapshot = trace.snapshot.value
        assertEquals(2L, snapshot.sessions.single().id)
        assertEquals(2L, snapshot.frames.single().sequence)
        assertEquals(WebSocketFrameSession.Untracked, snapshot.sessionForFrame(1))
        assertEquals(WebSocketFrameSession.Tracked(2), snapshot.sessionForFrame(2))
    }

    @Test fun outgoingIsIndependentlyBoundedAndClearedWithoutReusingAnObservationId() {
        val trace = WebSocketTrace(capacity = 1)
        val session = trace.beginSession("chat", 1)
        session.recordIncoming(WebSocketFrameKind.Text, 4, 2)
        session.recordOutgoingSendReturn(WebSocketFrameKind.Text, 5, 3)
        session.recordOutgoingSendReturn(WebSocketFrameKind.Binary, 9, 4)
        session.recordOutgoingSendReturn(WebSocketFrameKind.Close, 3, 5)
        assertEquals(1L, trace.frames.value.single().sequence)
        assertEquals(
            OutgoingWebSocketSendReturn(2, 1, "chat", WebSocketFrameKind.Binary, 9, 4),
            trace.outgoing.value.single(),
        )

        trace.clear()
        assertTrue(trace.outgoing.value.isEmpty())
        session.recordOutgoingSendReturn(WebSocketFrameKind.Text, 7, 6)
        assertTrue(trace.outgoing.value.isEmpty())
        trace.beginSession("chat", 7).recordOutgoingSendReturn(WebSocketFrameKind.Text, 8, 8)
        assertEquals(3L, trace.outgoing.value.single().sequence)
        assertEquals(2L, trace.outgoing.value.single().sessionId)
    }
}
