package io.github.mothlight.sample

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.mothlight.LocalSettingsSource
import io.github.mothlight.Mothlight
import io.github.mothlight.compose.*
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class LocalSettingsUiTest {
    @Test fun searchesAndRefreshesOnlyStoredSettings() = runDesktopComposeUiTest(width = 480, height = 680) {
        val mothlight = Mothlight().apply { setEnabled(true) }
        val store = mutableMapOf<String, Any>("compact_mode" to false, "api_token" to "fixture-sensitive-value")
        val source = LocalSettingsSource(setOf("compact_mode", "api_token")) { store }
        setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), MothlightTools(listOf(localSettingsTool(source)))) } }
        onNodeWithText("api_token").assertIsDisplayed()
        onNodeWithText("fixture-sensitive-value", substring = true).assertDoesNotExist()
        onNodeWithTag("local-settings-search").performTextInput("compact")
        onNodeWithText("api_token").assertDoesNotExist()
        onNodeWithText("false", substring = true).assertIsDisplayed()
        runOnIdle { store["compact_mode"] = true }
        onNodeWithText("false", substring = true).assertIsDisplayed()
        onNodeWithTag("local-settings-refresh").performClick()
        onNodeWithText("true", substring = true).assertIsDisplayed()
        onNodeWithText("api_token").assertDoesNotExist()
    }
}
