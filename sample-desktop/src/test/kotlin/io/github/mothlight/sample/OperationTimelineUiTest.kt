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
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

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

    @Test fun panelControlsLeaveOperationsAloneButLocalClearDiscardsRunningHistory() {
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ru"))
            runDesktopComposeUiTest(width = 320, height = 700) {
                val mothlight = Mothlight().apply { setEnabled(true) }
                val timeline = OperationTimeline()
                val running = timeline.begin("Synthetic running operation")
                val tools = MothlightTools(listOf(operationTimelineTool(timeline)))
                setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), tools) } }

                onNodeWithTag("panel-record").assertTextEquals("Пауза встроенной записи").performClick()
                runOnIdle {
                    assertFalse(mothlight.enabled.value)
                    running.step("Still recorded", OperationStepOutcome.Started)
                }
                onNodeWithTag("panel-record").assertTextEquals("Начать встроенную запись")
                onNodeWithTag("panel-options").performClick()
                onNodeWithTag("panel-clear-all").assertTextEquals("Очистить встроенные данные").performClick()
                onNodeWithTag("operation-row:${running.id.value}").performClick()
                onNodeWithText("Still recorded").assertIsDisplayed()
                onNodeWithTag("operation-back").performClick()
                onNodeWithTag("operation-clear").assertTextEquals("Очистить историю операций").performClick()
                runOnIdle {
                    running.step("Late step", OperationStepOutcome.Succeeded)
                    running.succeed()
                    assertTrue(timeline.operations.value.isEmpty())
                    timeline.begin("Fresh operation")
                }
                onNodeWithTag("operation-row:${running.id.value}").assertDoesNotExist()
                onNodeWithText("Fresh operation", substring = true).assertIsDisplayed()
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }
}
