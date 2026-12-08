package io.github.mothlight.sample

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.mothlight.Mothlight
import io.github.mothlight.compose.MothlightPanel
import io.github.mothlight.compose.MothlightPanelState
import io.github.mothlight.compose.MothlightTool
import io.github.mothlight.compose.MothlightTools
import io.github.mothlight.compose.defaultMothlightTools
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class PanelToolPickerUiTest {
    @Test
    fun narrowPanelLetsYouFindToolsAndKeepsNetworkFilters() = runDesktopComposeUiTest(width = 420, height = 760) {
        val mothlight = reviewFixture()
        setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize()) } }
        onNodeWithTag("http-search").performTextInput("recommendations")
        onNodeWithTag("panel-tool-picker").performClick()
        onNodeWithTag("panel-tool-option-http").assertIsSelected()
        onNodeWithTag("panel-tool-option-logs").performClick()
        onNodeWithTag("http-search").assertDoesNotExist()
        onNodeWithTag("panel-tool-picker").assertIsDisplayed().performClick()
        onNodeWithTag("panel-tool-option-logs").assertIsSelected()
        onNodeWithTag("panel-tool-option-http").performClick()
        onNodeWithTag("http-search").assertTextContains("recommendations")
    }

    @Test
    fun lastCustomToolIsReachableWithoutHorizontalScrolling() = runDesktopComposeUiTest(width = 1040, height = 760) {
        val mothlight = Mothlight()
        val state = MothlightPanelState()
        val tools = MothlightTools(defaultMothlightTools(mothlight).entries + (1..4).map { index ->
            MothlightTool("extra-$index", { "Custom tool $index" }) { modifier ->
                Text("Tool contents", modifier.testTag("custom-content-$index"))
            }
        })
        setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), tools, state) } }
        onNodeWithTag("panel-tool-picker").performClick()
        onNodeWithTag("panel-tool-option-extra-4").performClick()
        onNodeWithTag("custom-content-4").assertIsDisplayed()
        onNodeWithTag("panel-tool-picker").assertTextContains("Custom tool 4", substring = true)
    }
}
