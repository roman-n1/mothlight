package io.github.mothlight.sample

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.mothlight.Mothlight
import io.github.mothlight.Redactor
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
}
