package io.github.mothlight.crash

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class CrashScreenUiTest {
    @Test fun defaultScreenSharesOnlyThePreviewExplicitlyConfirmedInTheDialog() =
        runDesktopComposeUiTest(width = 360, height = 480) {
            val report = CrashReport(CrashKind.ProcessExited, 0, "process_exit_17")
            val shared = mutableListOf<String>()
            var continued = 0
            var excerpt by mutableStateOf("reviewed log")
            setContent {
                MaterialTheme {
                    MothlightCrashScreen(report, { shared += it }, { continued++ },
                        Modifier.fillMaxSize(), preparedLogExcerpt = excerpt)
                }
            }
            onNodeWithTag("crash-screen-title").assertIsDisplayed()
            onNodeWithTag("crash-preview-text").assertDoesNotExist()
            runOnIdle { assertTrue(shared.isEmpty()) }
            onNodeWithTag("crash-preview").performClick()
            val preview = onNodeWithTag("crash-preview-text").assertIsDisplayed().fetchSemanticsNode()
                .config[SemanticsProperties.Text].single().text
            assertContains(preview, "process_exit_17")
            assertContains(preview, "1970-01-01T00:00:00Z")
            assertContains(preview, "reviewed log")
            runOnIdle {
                assertTrue(shared.isEmpty())
                excerpt = "later, not in the preview"
            }
            onNodeWithTag("crash-confirm-share").performClick()
            runOnIdle {
                assertEquals(listOf(preview), shared)
                assertEquals(0, continued)
            }
            onNodeWithTag("crash-preview").performClick()
            onNodeWithTag("crash-cancel-share").performClick()
            onNodeWithTag("crash-continue").performClick()
            runOnIdle {
                assertEquals(listOf(preview), shared)
                assertEquals(1, continued)
            }
        }

    @Test fun customContentGetsTheReportAndCannotSkipReviewThroughTheProvidedShareAction() =
        runDesktopComposeUiTest(width = 360, height = 480) {
            val report = CrashReport(CrashKind.Recovered, 0, "offline")
            val shared = mutableListOf<String>()
            var continued = 0
            setContent {
                MaterialTheme {
                    MothlightCrashScreen(report, { shared += it }, { continued++ }, Modifier.fillMaxSize()) { current, actions ->
                        Column {
                            Text("Custom: ${current.category}")
                            Button(onClick = actions.previewShare, modifier = Modifier.testTag("custom-preview")) {
                                Text("Support")
                            }
                            Button(onClick = actions.continueToApp, modifier = Modifier.testTag("custom-continue")) {
                                Text("Back")
                            }
                        }
                    }
                }
            }
            onNodeWithText("Custom: offline").assertIsDisplayed()
            onNodeWithTag("crash-screen-title").assertDoesNotExist()
            onNodeWithTag("custom-preview").performClick()
            runOnIdle { assertTrue(shared.isEmpty()) }
            val preview = onNodeWithTag("crash-preview-text").fetchSemanticsNode()
                .config[SemanticsProperties.Text].single().text
            assertContains(preview, "offline")
            onNodeWithTag("crash-confirm-share").performClick()
            onNodeWithTag("custom-continue").performClick()
            runOnIdle {
                assertEquals(listOf(preview), shared)
                assertEquals(1, continued)
            }
        }
}
