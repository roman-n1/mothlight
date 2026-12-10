package io.github.mothlight.sample

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.mothlight.Mothlight
import io.github.mothlight.OperationStepKey
import io.github.mothlight.OperationStepOutcome
import io.github.mothlight.OperationTimeline
import io.github.mothlight.compose.MothlightPanel
import io.github.mothlight.compose.MothlightTools
import io.github.mothlight.compose.operationTimelineTool
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.AbstractLongTimeSource
import kotlin.time.Duration.Companion.seconds
import kotlin.time.DurationUnit

@OptIn(ExperimentalTestApi::class)
class OperationTimelineUiTest {
    private val fetchResult = OperationStepKey.Checkpoint("fetch.result")
    private val cacheWrite = OperationStepKey.Checkpoint("cache.write")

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

    @Test fun failedRunComparesWithTheChosenBaselineAndClearClosesComparison() =
        runDesktopComposeUiTest(width = 320, height = 700) {
            val timeline = OperationTimeline(stepCapacity = 2)
            val baseline = timeline.begin("Refresh catalog")
            baseline.step("Evicted baseline step", OperationStepOutcome.Started)
            baseline.checkpoint(fetchResult, "Catalog received", OperationStepOutcome.Succeeded)
            baseline.checkpoint(cacheWrite, "Catalog cache written", OperationStepOutcome.Succeeded)
            baseline.succeed()
            val failed = timeline.begin("Refresh catalog")
            failed.checkpoint(fetchResult, "HTTP timed out", OperationStepOutcome.Failed)
            failed.checkpoint(cacheWrite, "Previous cache kept", OperationStepOutcome.Skipped)
            failed.fail()
            val stillRunning = timeline.begin("Refresh catalog")
            stillRunning.checkpoint(fetchResult, "Sending", OperationStepOutcome.Started)

            val mothlight = Mothlight()
            val tools = MothlightTools(listOf(operationTimelineTool(timeline)))
            setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), tools) } }

            onNodeWithTag("operation-row:${failed.id.value}").performClick()
            onNodeWithTag("operation-compare-open").performClick()
            onNodeWithTag("operation-row:${stillRunning.id.value}").assertDoesNotExist()
            onNodeWithTag("operation-row:${failed.id.value}").assertDoesNotExist()
            onNodeWithTag("operation-row:${baseline.id.value}").performClick()
            onNodeWithTag("operation-comparison").assertIsDisplayed()
            onNodeWithText("Earlier steps were dropped", substring = true).assertIsDisplayed()
            onNodeWithText("First visible difference", substring = true).assertIsDisplayed()
            onNodeWithText("Catalog received", substring = true).assertIsDisplayed()
            onNodeWithText("HTTP timed out", substring = true).assertIsDisplayed()

            onNodeWithTag("operation-compare-back").performClick()
            onNodeWithTag("operation-row:${baseline.id.value}").performClick()
            runOnIdle { timeline.clear() }
            onNodeWithTag("operation-comparison").assertDoesNotExist()
            onNodeWithTag("operation-list").assertIsDisplayed()
        }

    @Test fun visibleRunningOperationCrossesBudgetWithoutAnyNewMilestone() =
        runDesktopComposeUiTest(width = 420, height = 720) {
            mainClock.autoAdvance = false
            val clock = object : AbstractLongTimeSource(DurationUnit.MILLISECONDS) {
                override fun read(): Long = mainClock.currentTime
            }
            val timeline = OperationTimeline(timeSource = clock)
            val operation = timeline.begin("Budgeted refresh", expectedDuration = 1.seconds)
            val untimed = timeline.begin("No expected duration")
            val tools = MothlightTools(listOf(operationTimelineTool(timeline)))
            val mothlight = Mothlight()
            setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), tools) } }

            mainClock.advanceTimeByFrame()
            onNodeWithTag("operation-budget-expected", useUnmergedTree = true).assertIsDisplayed()
            onNodeWithTag("operation-budget-overdue", useUnmergedTree = true).assertDoesNotExist()
            mainClock.advanceTimeBy(1_100)
            onNodeWithTag("operation-budget-overdue", useUnmergedTree = true).assertIsDisplayed()
            onNodeWithTag("operation-budget-expected", useUnmergedTree = true).assertDoesNotExist()
            assertTrue(timeline.operations.value.all { it.steps.isEmpty() })
            onNodeWithTag("operation-row:${operation.id.value}").performClick()
            mainClock.advanceTimeByFrame()
            onNodeWithTag("operation-details:${operation.id.value}").assertIsDisplayed()
            onNodeWithTag("operation-budget-overdue", useUnmergedTree = true).assertIsDisplayed()
            runOnIdle { operation.succeed() }
            mainClock.advanceTimeByFrame()
            onNodeWithTag("operation-budget-overdue", useUnmergedTree = true).assertDoesNotExist()

            onNodeWithTag("operation-back").performClick()
            mainClock.advanceTimeByFrame()
            onNodeWithTag("operation-row:${untimed.id.value}").performClick()
            mainClock.advanceTimeByFrame()
            onNodeWithTag("operation-details:${untimed.id.value}").assertIsDisplayed()
            onNodeWithTag("operation-budget-expected", useUnmergedTree = true).assertDoesNotExist()
            onNodeWithTag("operation-budget-overdue", useUnmergedTree = true).assertDoesNotExist()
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
