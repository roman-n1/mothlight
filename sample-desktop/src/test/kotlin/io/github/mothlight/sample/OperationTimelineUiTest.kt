package io.github.mothlight.sample

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.mothlight.Mothlight
import io.github.mothlight.OperationStepOutcome
import io.github.mothlight.OperationTimeline
import io.github.mothlight.compose.MothlightPanel
import io.github.mothlight.compose.MothlightTools
import io.github.mothlight.compose.operationTimelineTool
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class OperationTimelineUiTest {
    @Test fun openingConcurrentOperationsShowsOnlyTheirOwnRecordedStages() =
        runDesktopComposeUiTest(width = 420, height = 720) {
            val mothlight = Mothlight()
            val timeline = OperationTimeline()
            val failed = timeline.begin("Refresh")
            failed.step("First request sent", OperationStepOutcome.Started)
            val completed = timeline.begin("Refresh")
            completed.step("Second request sent", OperationStepOutcome.Started)
            failed.step("Cached rows kept", OperationStepOutcome.Skipped)
            failed.fail()
            completed.step("Fresh cache committed", OperationStepOutcome.Succeeded)
            completed.succeed()

            val tools = MothlightTools(listOf(operationTimelineTool(timeline)))
            setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), tools = tools) } }
            onNodeWithTag("operation-row:${failed.id.value}").performClick()
            onNodeWithTag("operation-details:${failed.id.value}").assertIsDisplayed()
            onNodeWithTag("operation-report-open").assertDoesNotExist()
            onNodeWithText("Cached rows kept").assertIsDisplayed()
            onNodeWithText("Fresh cache committed").assertDoesNotExist()

            onNodeWithTag("operation-back").performClick()
            onNodeWithTag("operation-row:${completed.id.value}").performClick()
            onNodeWithTag("operation-details:${completed.id.value}").assertIsDisplayed()
            onNodeWithText("Fresh cache committed").assertIsDisplayed()
            onNodeWithText("Cached rows kept").assertDoesNotExist()
            runOnIdle { timeline.clear() }
            onNodeWithTag("operation-list").assertIsDisplayed()
            onNodeWithTag("operation-details:${completed.id.value}").assertDoesNotExist()
        }
}
