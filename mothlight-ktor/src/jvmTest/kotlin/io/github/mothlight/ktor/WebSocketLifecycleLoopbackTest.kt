package io.github.mothlight.ktor

import io.github.mothlight.CapturedBody
import io.github.mothlight.Mothlight
import io.github.mothlight.WebSocketCloseReport
import io.github.mothlight.WebSocketFrameSession
import io.github.mothlight.WebSocketHandlerState
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO as ClientCio
import io.ktor.client.plugins.websocket.WebSockets as ClientWebSockets
import io.ktor.client.plugins.websocket.webSocket as clientWebSocket
import io.ktor.server.cio.CIO as ServerCio
import io.ktor.server.engine.embeddedServer
import io.ktor.server.application.install
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets as ServerWebSockets
import io.ktor.server.websocket.webSocket as serverWebSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.*

class WebSocketLifecycleLoopbackTest {
    @Test fun silentCloseAndSameLabelReconnectRetainSeparateSessions() = runBlocking {
        val mothlight = Mothlight().also { it.setEnabled(true) }
        val server = embeddedServer(ServerCio, host = "127.0.0.1", port = 0) {
            install(ServerWebSockets)
            routing {
                serverWebSocket("/silent") { close(CloseReason(4001, "private reason A")) }
                serverWebSocket("/message") {
                    outgoing.send(Frame.Text("private payload"))
                    close(CloseReason(4002, "private reason B"))
                }
            }
        }.start(wait = false)
        val client = HttpClient(ClientCio) { install(ClientWebSockets) }
        try {
            withTimeout(10_000) {
                val port = server.engine.resolvedConnectors().single().port
                client.clientWebSocket("ws://127.0.0.1:$port/silent") {
                    withMothlightWebSocketSession(mothlight, "chat") {
                        assertTrue(incoming.receiveCatching().isClosed)
                    }
                }
                val quiet = mothlight.webSockets.snapshot.first { snapshot ->
                    snapshot.sessions.single().close is WebSocketCloseReport.Reported
                }
                assertTrue(quiet.frames.isEmpty())
                assertEquals(WebSocketCloseReport.Reported(4001), quiet.sessions.single().close)
                assertEquals(WebSocketHandlerState.Returned, quiet.sessions.single().handler)

                client.clientWebSocket("ws://127.0.0.1:$port/message") {
                    withMothlightWebSocketSession(mothlight, "chat") {
                        // Allow the transport closure observation before consuming the buffered message.
                        mothlight.webSockets.snapshot.first { it.sessions.last().close == WebSocketCloseReport.Reported(4002) }
                        assertEquals(WebSocketHandlerState.Running, mothlight.webSockets.snapshot.value.sessions.last().handler)
                        val buffered = assertIs<Frame.Text>(incoming.receiveWithMothlight(this))
                        assertEquals("private payload", buffered.readText())
                        assertTrue(incoming.receiveCatching().isClosed)
                    }
                }
                val snapshot = mothlight.webSockets.snapshot.value
                assertEquals(listOf("chat", "chat"), snapshot.sessions.map { it.label })
                assertEquals(listOf(1L, 2L), snapshot.sessions.map { it.id })
                assertEquals(listOf(WebSocketHandlerState.Returned, WebSocketHandlerState.Returned), snapshot.sessions.map { it.handler })
                val received = snapshot.frames.single()
                assertEquals(WebSocketFrameSession.Tracked(2), snapshot.sessionForFrame(received.sequence))
                assertEquals(CapturedBody.NotCaptured, received.preview)
                assertFalse(snapshot.toString().contains("private"))
            }
        } finally {
            client.close()
            server.stop(gracePeriodMillis = 0, timeoutMillis = 1_000)
        }
    }

    @Test fun aHostSendAndExistingReceiveKeepTheirFrameAndSessionIdentity() = runBlocking {
        val mothlight = Mothlight().also { it.setEnabled(true) }
        val appMessage = "界"
        val server = embeddedServer(ServerCio, host = "127.0.0.1", port = 0) {
            install(ServerWebSockets)
            routing {
                serverWebSocket("/echo") {
                    val message = incoming.receive() as Frame.Text
                    outgoing.send(Frame.Text(message.readText()))
                }
            }
        }.start(wait = false)
        val client = HttpClient(ClientCio) { install(ClientWebSockets) }
        try {
            withTimeout(10_000) {
                val port = server.engine.resolvedConnectors().single().port
                client.clientWebSocket("ws://127.0.0.1:$port/echo") {
                    val connection = this
                    withMothlightWebSocketSession(mothlight, "chat") {
                        connection.sendWithMothlight(Frame.Text(appMessage), this)
                        assertEquals(appMessage, assertIs<Frame.Text>(incoming.receiveWithMothlight(this)).readText())
                    }
                }
            }
            val trace = mothlight.webSockets
            val outgoing = trace.outgoing.value.single()
            assertEquals(3, outgoing.sizeBytes)
            assertFalse(outgoing.toString().contains(appMessage))
            val inbound = trace.snapshot.value.frames.single()
            assertEquals(WebSocketFrameSession.Tracked(outgoing.sessionId), trace.snapshot.value.sessionForFrame(inbound.sequence))
        } finally {
            client.close()
            server.stop(gracePeriodMillis = 0, timeoutMillis = 1_000)
        }
    }
}
