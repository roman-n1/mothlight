package io.github.mothlight.sample

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.mothlight.Mothlight
import io.github.mothlight.Redactor
import io.github.mothlight.WebSocketCloseReport
import io.github.mothlight.WebSocketFrameKind
import io.github.mothlight.WebSocketHandlerState
import io.github.mothlight.compose.*
import io.github.mothlight.ktor.recordIncomingFrame
import io.ktor.websocket.Frame
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class WebSocketInspectorUiTest {
    @Test fun inboundMetadataAndOptInPreviewAppearInTheDedicatedPanel() = runDesktopComposeUiTest(width = 640, height = 760) {
        val mothlight = Mothlight(redactor = Redactor(captureJsonBodies = true)).also { it.setEnabled(true) }
        val tools = MothlightTools(listOf(webSocketTool(mothlight)))
        setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), tools) } }
        onNodeWithTag("websocket-frame-1").assertDoesNotExist()
        runOnIdle {
            mothlight.recordIncomingFrame("chat", Frame.Text("""{"token":"secret-value","event":"updated"}"""),
                captureJsonPreview = true)
        }
        onNodeWithTag("websocket-frame-1").assertIsDisplayed()
        onNodeWithText("chat").assertIsDisplayed()
        onNodeWithText("""{"token":"***","event":"updated"}""").assertDoesNotExist()
        onNodeWithTag("websocket-preview-1").performClick()
        onNodeWithText("""{"token":"***","event":"updated"}""").assertIsDisplayed()
        onNodeWithText("secret-value", substring = true).assertDoesNotExist()
        runOnIdle { mothlight.clear() }
        onNodeWithTag("websocket-frame-1").assertDoesNotExist()
    }

    @Test fun quietClosedSessionAndReconnectAppearWithoutInventingFrames() = runDesktopComposeUiTest(width = 640, height = 760) {
        val mothlight = Mothlight().also { it.setEnabled(true) }
        val tools = MothlightTools(listOf(webSocketTool(mothlight)))
        setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), tools) } }

        runOnIdle {
            val first = mothlight.webSockets.beginSession("chat", 1)
            first.reportClose(WebSocketCloseReport.Reported(1000))
            first.finishHandler(WebSocketHandlerState.Returned)
            val second = mothlight.webSockets.beginSession("chat", 2)
            second.recordIncomingFrame(Frame.Text("host-only payload"))
        }
        onNodeWithTag("websocket-show-sessions").performClick()
        onNodeWithTag("websocket-session-1").assertIsDisplayed()
        onNodeWithTag("websocket-session-2").assertIsDisplayed()
        onNodeWithText("Close code reported by Ktor: 1000").assertIsDisplayed()
        onNodeWithText("Handler entered; end not observed").assertIsDisplayed()

        onNodeWithTag("websocket-show-frames").performClick()
        onNodeWithTag("websocket-frame-1").assertTextEquals("#2 · chat")
        onNodeWithTag("websocket-frame-2").assertDoesNotExist()
        onNodeWithText("host-only payload").assertDoesNotExist()
    }

    @Test fun showsSendReturnSeparatelyFromIncomingFramesAndClearsBoth() = runDesktopComposeUiTest(width = 420, height = 560) {
        val mothlight = Mothlight().also { it.setEnabled(true) }
        val tools = MothlightTools(listOf(webSocketTool(mothlight)))
        setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), tools) } }

        runOnIdle {
            val session = mothlight.webSockets.beginSession("chat", 1)
            session.recordIncomingFrame(Frame.Text("inbound"))
            session.recordOutgoingSendReturn(WebSocketFrameKind.Text, 3, 2)
        }
        onNodeWithTag("websocket-frame-1").assertIsDisplayed()
        onNodeWithTag("websocket-outgoing-1").assertDoesNotExist()
        onNodeWithTag("websocket-show-outgoing").performClick()
        onNodeWithTag("websocket-outgoing-1").assertTextEquals("#1 · chat")
        onNodeWithText("delivery is unknown", substring = true).assertIsDisplayed()
        onNodeWithTag("websocket-frame-1").assertDoesNotExist()
        onNodeWithTag("websocket-preview-1").assertDoesNotExist()
        runOnIdle { mothlight.clear() }
        onNodeWithTag("websocket-outgoing-1").assertDoesNotExist()
        onNodeWithTag("websocket-show-frames").performClick()
        onNodeWithTag("websocket-frame-1").assertDoesNotExist()
    }
}
