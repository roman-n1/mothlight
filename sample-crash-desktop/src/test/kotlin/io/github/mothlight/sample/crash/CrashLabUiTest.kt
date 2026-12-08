package io.github.mothlight.sample.crash

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class CrashLabUiTest {
    @Test fun handledErrorOpensCustomScreenAndContinueReturnsToDemo() = runComposeUiTest {
        setContent {
            MaterialTheme {
                DemoCrashLab(haltChild = { error("Unexpected halt") }, closeNormally = { error("Unexpected close") }, shareApproved = {})
            }
        }
        onNodeWithTag("crash-screen-title").assertDoesNotExist()
        onNodeWithTag("lab-handled").performClick()
        onNodeWithTag("crash-screen-title").assertIsDisplayed()
        onNodeWithTag("lab-handled").assertDoesNotExist()
        onNodeWithTag("crash-continue").performClick()
        onNodeWithTag("lab-handled").assertIsDisplayed()
        onNodeWithTag("crash-screen-title").assertDoesNotExist()
    }

    @Test fun haltRequiresConfirmationAndCleanCloseIsADifferentAction() = runComposeUiTest {
        var halts = 0
        var closes = 0
        setContent {
            MaterialTheme {
                DemoCrashLab(haltChild = { halts++ }, closeNormally = { closes++ }, shareApproved = {})
            }
        }
        onNodeWithTag("lab-request-halt").performClick()
        onNodeWithTag("lab-confirm-halt").assertIsDisplayed()
        runOnIdle { assertEquals(0, halts) }
        onNodeWithTag("lab-cancel-halt").performClick()
        onNodeWithTag("lab-confirm-halt").assertDoesNotExist()
        runOnIdle { assertEquals(0, halts) }
        onNodeWithTag("lab-request-halt").performClick()
        onNodeWithTag("lab-confirm-halt").performClick()
        runOnIdle { assertEquals(1, halts); assertEquals(0, closes) }
        onNodeWithTag("lab-close").performClick()
        runOnIdle { assertEquals(1, halts); assertEquals(1, closes) }
    }
}
