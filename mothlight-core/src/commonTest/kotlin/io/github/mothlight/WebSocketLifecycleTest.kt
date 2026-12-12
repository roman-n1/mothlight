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

    @Test fun standaloneFramesAreUntrackedAndKeepTheirBoundedMetadata() {
        assertFailsWith<IllegalArgumentException> { WebSocketTrace(0) }
        assertFailsWith<IllegalArgumentException> { WebSocketTrace(-1) }
        val trace = WebSocketTrace(2)
        val label = "w".repeat(128)
        trace.recordIncoming(label + "ignored", WebSocketFrameKind.Ping, 4, 17)
        val frames = trace.frames.value
        assertEquals(listOf(IncomingWebSocketFrame(1, label, WebSocketFrameKind.Ping, 4, 17, CapturedBody.NotCaptured)), frames)
        assertEquals(WebSocketFrameSession.Untracked, trace.snapshot.value.sessionForFrame(1))
        assertEquals(label, frames.single().session)
        assertEquals(4, frames.single().sizeBytes)
        assertEquals(17L, frames.single().timestampMillis)
        assertEquals(listOf(frames), trace.frames.replayCache)
        assertEquals(listOf(trace.snapshot.value), trace.snapshot.replayCache)
        assertEquals(listOf(emptyList<OutgoingWebSocketSendReturn>()), trace.outgoing.replayCache)
        assertFailsWith<IllegalArgumentException> { trace.recordIncoming("bad", WebSocketFrameKind.Text, -1, 21) }
    }

    @Test fun previewRequiresTextOptInAndRespectsInputAndOutputByteLimits() {
        val secret = CapturedBody.Text("""{"token":0}""")
        val small = WebSocketTrace(redactor = Redactor(captureJsonBodies = true, bodyLimit = 12))
        small.recordIncoming("capture", WebSocketFrameKind.Text, 11, 0, secret)
        assertEquals(CapturedBody.TooLarge, small.frames.value.last().preview)
        val redacted = """{"token":"***"}"""
        val exact = WebSocketTrace(redactor = Redactor(captureJsonBodies = true, bodyLimit = redacted.encodeToByteArray().size))
        exact.recordIncoming("capture", WebSocketFrameKind.Text, 11, 0, secret)
        assertEquals(CapturedBody.Text(redacted), exact.frames.value.single().preview)
        val trace = WebSocketTrace(redactor = Redactor(captureJsonBodies = true, bodyLimit = 32))
        val session = trace.beginSession("s".repeat(129), 10)
        session.recordIncoming(WebSocketFrameKind.Text, 32, 11, secret)
        session.recordIncoming(WebSocketFrameKind.Text, 33, 12, secret)
        session.recordIncoming(WebSocketFrameKind.Binary, 9, 13, secret)
        session.recordIncoming(WebSocketFrameKind.Text, 33, 14)
        session.recordIncoming(WebSocketFrameKind.Text, 10, 15, CapturedBody.Text("Ж".repeat(17)))
        session.recordIncoming(WebSocketFrameKind.Text, 10, 16, CapturedBody.Text("x".repeat(33)))
        val expected = listOf(CapturedBody.Text("""{"token":"***"}"""), CapturedBody.TooLarge,
            CapturedBody.NotCaptured, CapturedBody.NotCaptured, CapturedBody.TooLarge, CapturedBody.TooLarge)
        assertEquals(expected, trace.frames.value.map { it.preview })
        assertEquals("s".repeat(128), trace.snapshot.value.sessions.single().label)
        assertEquals(10L, trace.snapshot.value.sessions.single().enteredAtMillis)
        assertTrue(trace.captureJsonPreviews)
        assertEquals(32, trace.previewLimitBytes)
        val default = WebSocketTrace()
        default.recordIncoming("capture", WebSocketFrameKind.Text, 11, 0, secret)
        assertEquals(CapturedBody.NotCaptured, default.frames.value.single().preview)
        assertFalse(default.captureJsonPreviews)
        assertEquals(8192, WebSocketTrace(redactor = Redactor(bodyLimit = 20_000)).previewLimitBytes)
    }

    @Test fun disablePredicateAndPauseDoNotAllowOutgoingOrLifecycleUpdates() {
        var enabled = false
        val trace = WebSocketTrace(enabled = { enabled })
        val disabled = trace.beginSession("off", 0)
        assertFalse(disabled.initiallyRecorded)
        enabled = true
        disabled.recordOutgoingSendReturn(WebSocketFrameKind.Text, 1, 1)
        disabled.finishHandler(WebSocketHandlerState.Returned)
        assertTrue(trace.outgoing.value.isEmpty())
        val live = trace.beginSession("on", 2)
        assertTrue(live.initiallyRecorded)
        live.recordOutgoingSendReturn(WebSocketFrameKind.Text, -1, 3)
        live.recordOutgoingSendReturn(WebSocketFrameKind.Ping, 0, 3)
        enabled = false
        live.recordOutgoingSendReturn(WebSocketFrameKind.Text, 1, 3)
        live.recordIncoming(WebSocketFrameKind.Text, 1, 3)
        live.finishHandler(WebSocketHandlerState.Returned)
        assertEquals(WebSocketHandlerState.Running, trace.snapshot.value.sessions.single().handler)
        assertTrue(trace.frames.value.isEmpty())
        assertTrue(trace.outgoing.value.isEmpty())
        enabled = true
        trace.setCaptureEnabled(false)
        live.recordOutgoingSendReturn(WebSocketFrameKind.Binary, 1, 4)
        live.finishHandler(WebSocketHandlerState.Returned)
        trace.setCaptureEnabled(true)
        live.recordOutgoingSendReturn(WebSocketFrameKind.Binary, 1, 5)
        assertTrue(trace.outgoing.value.isEmpty())
        assertTrue(trace.snapshot.value.sessions.single().recordingInterrupted)
        val fresh = trace.beginSession("new", 6)
        fresh.recordOutgoingSendReturn(WebSocketFrameKind.Text, 0, 7)
        val send = trace.outgoing.value.single()
        assertEquals(OutgoingWebSocketSendReturn(1, 2, "new", WebSocketFrameKind.Text, 0, 7), send)
        assertEquals("new", send.session)
        assertEquals(7L, send.timestampMillis)
        fresh.recordOutgoingSendReturn(WebSocketFrameKind.Binary, 9, 8)
        assertEquals(9, trace.outgoing.value.last().sizeBytes)
    }

    @Test fun pauseOnlyMarksSessionsWithAnUnobservedPartAndCombinedBoundariesRejectOldHandles() {
        val trace = WebSocketTrace()
        val finished = trace.beginSession("finished", 0)
        finished.finishHandler(WebSocketHandlerState.Returned)
        finished.reportClose(WebSocketCloseReport.Reported(1000))
        val handlerPending = trace.beginSession("handler", 1)
        handlerPending.reportClose(WebSocketCloseReport.Unavailable)
        val closePending = trace.beginSession("close", 2)
        closePending.finishHandler(WebSocketHandlerState.Cancelled)
        trace.setCaptureEnabled(false)
        assertEquals(listOf(false, true, true), trace.snapshot.value.sessions.map { it.recordingInterrupted })
        trace.setCaptureEnabled(true)
        trace.clear()
        handlerPending.recordIncoming(WebSocketFrameKind.Binary, 1, 3)
        closePending.recordOutgoingSendReturn(WebSocketFrameKind.Text, 1, 4)
        assertTrue(trace.frames.value.isEmpty())
        assertTrue(trace.outgoing.value.isEmpty())
    }

    @Test fun incomingAdmissionChecksTheGateAgainBeforePublishing() {
        var calls = 0
        val trace = WebSocketTrace(enabled = { ++calls == 1 })
        trace.recordIncoming("standalone", WebSocketFrameKind.Text, 0, 1)
        assertEquals(2, calls)
        assertTrue(trace.frames.value.isEmpty())
        trace.recordIncoming("disabled", WebSocketFrameKind.Text, -1, 2)
        assertEquals(3, calls)
        assertTrue(trace.frames.value.isEmpty())
    }

    @Test fun sessionAdmissionRechecksAfterAPauseDuringTheGateCallback() {
        lateinit var trace: WebSocketTrace
        var injectPause = true
        trace = WebSocketTrace(enabled = {
            if (injectPause) {
                injectPause = false
                trace.setCaptureEnabled(false)
            }
            true
        })
        val discarded = trace.beginSession("discard", 4)
        assertFalse(discarded.initiallyRecorded)
        assertTrue(trace.snapshot.value.sessions.isEmpty())
        trace.setCaptureEnabled(true)
        assertTrue(trace.beginSession("record", 5).initiallyRecorded)
        assertEquals(1L, trace.snapshot.value.sessions.single().id)
    }

    @Test fun firstCloseAndFirstHandlerOutcomeAreIndependentAndSticky() {
        val trace = WebSocketTrace()
        val finishedFirst = trace.beginSession("handler first", 31)
        finishedFirst.finishHandler(WebSocketHandlerState.Returned)
        finishedFirst.finishHandler(WebSocketHandlerState.Failed)
        assertEquals(WebSocketCloseReport.NotObserved, trace.snapshot.value.sessions.first().close)
        finishedFirst.reportClose(WebSocketCloseReport.Reported(1001))
        finishedFirst.reportClose(WebSocketCloseReport.Unavailable)

        val closedFirst = trace.beginSession("close first", 32)
        closedFirst.reportClose(WebSocketCloseReport.Unavailable)
        closedFirst.reportClose(WebSocketCloseReport.Reported(1000))
        assertEquals(WebSocketHandlerState.Running, trace.snapshot.value.sessions.last().handler)
        closedFirst.finishHandler(WebSocketHandlerState.Cancelled)
        closedFirst.finishHandler(WebSocketHandlerState.Returned)

        val rows = trace.snapshot.value.sessions
        assertEquals("handler first", rows.first().label)
        assertEquals(31L, rows.first().enteredAtMillis)
        assertEquals(WebSocketHandlerState.Returned, rows.first().handler)
        val reported = assertIs<WebSocketCloseReport.Reported>(rows.first().close)
        assertEquals(1001, reported.code)
        assertFalse(rows.first().recordingInterrupted)
        assertEquals("close first", rows.last().label)
        assertEquals(32L, rows.last().enteredAtMillis)
        assertEquals(WebSocketHandlerState.Cancelled, rows.last().handler)
        assertEquals(WebSocketCloseReport.Unavailable, rows.last().close)
        assertFalse(rows.last().recordingInterrupted)
    }

    @Test fun captureHandleExposesRecorderPreviewPolicyBeforeAndAfterPause() {
        val enabled = WebSocketTrace(redactor = Redactor(captureJsonBodies = true, bodyLimit = 96))
        val active = enabled.beginSession("active", 31)
        assertTrue(active.initiallyRecorded)
        assertTrue(active.captureJsonPreviews)
        assertEquals(96, active.previewLimitBytes)
        enabled.setCaptureEnabled(false)
        val inactive = enabled.beginSession("inactive", 32)
        assertFalse(inactive.initiallyRecorded)
        assertTrue(inactive.captureJsonPreviews)
        assertEquals(96, inactive.previewLimitBytes)
        val default = WebSocketTrace().beginSession("not opted in", 33)
        assertFalse(default.captureJsonPreviews)
        assertEquals(8192, default.previewLimitBytes)
    }

    @Test fun appendingFramesKeepsOlderAssociationsUntilEachFrameLeavesTheBuffer() {
        val trace = WebSocketTrace(2)
        val first = trace.beginSession("same label", 1)
        val second = trace.beginSession("same label", 2)
        first.recordIncoming(WebSocketFrameKind.Text, 4, 3)
        second.recordIncoming(WebSocketFrameKind.Binary, 5, 4)
        val before = trace.snapshot.value
        assertEquals(1L, assertIs<WebSocketFrameSession.Tracked>(before.sessionForFrame(before.frames.first().sequence)).id)
        assertEquals(2L, assertIs<WebSocketFrameSession.Tracked>(before.sessionForFrame(before.frames.last().sequence)).id)
        trace.recordIncoming("standalone", WebSocketFrameKind.Ping, 0, 5)
        val after = trace.snapshot.value
        assertEquals(listOf(2L, 3L), after.frames.map { it.sequence })
        assertEquals(WebSocketFrameSession.Untracked, after.sessionForFrame(1))
        assertEquals(2L, assertIs<WebSocketFrameSession.Tracked>(after.sessionForFrame(2)).id)
        assertEquals(WebSocketFrameSession.Untracked, after.sessionForFrame(3))
        assertEquals(1L, assertIs<WebSocketFrameSession.Tracked>(before.sessionForFrame(1)).id)
    }
}
