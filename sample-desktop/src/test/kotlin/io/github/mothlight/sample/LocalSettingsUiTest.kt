package io.github.mothlight.sample

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.mothlight.LocalSettingsSource
import io.github.mothlight.Mothlight
import io.github.mothlight.compose.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class LocalSettingsUiTest {
    @Test fun retriesAfterTheHostReadIsCancelled() = runDesktopComposeUiTest(width = 480, height = 680) {
        val mothlight = Mothlight().apply { setEnabled(true) }
        val cancelled = CompletableDeferred<Map<String, Any>>().apply { cancel() }
        var reads = 0
        val source = LocalSettingsSource(setOf("compact_mode")) {
            if (++reads == 1) cancelled.await() else mapOf("compact_mode" to false)
        }
        setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), MothlightTools(listOf(localSettingsTool(source)))) } }
        onNodeWithText("Could not read this settings store.").assertIsDisplayed()
        onNodeWithTag("local-settings-refresh").assertIsEnabled().performClick()
        onNodeWithText("compact_mode").assertIsDisplayed()
        onNodeWithText("false", substring = true).assertIsDisplayed()
        runOnIdle { assertEquals(2, reads) }
    }

    @Test fun replacingTheSourceCancelsItsOldRead() = runDesktopComposeUiTest(width = 480, height = 680) {
        val mothlight = Mothlight().apply { setEnabled(true) }
        val entered = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val old = LocalSettingsSource {
            entered.complete(Unit)
            try {
                awaitCancellation()
            } finally {
                cancelled.complete(Unit)
            }
        }
        val replacement = LocalSettingsSource { mapOf("replacement_setting" to true) }
        val selected = mutableStateOf(old)
        setContent {
            DemoTheme(false) {
                MothlightPanel(mothlight, Modifier.fillMaxSize(), MothlightTools(listOf(localSettingsTool(selected.value))))
            }
        }
        waitUntil { entered.isCompleted }
        runOnIdle { selected.value = replacement }
        waitUntil { cancelled.isCompleted }
        onNodeWithText("replacement_setting").assertIsDisplayed()
        onNodeWithText("Could not read this settings store.").assertDoesNotExist()
    }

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
