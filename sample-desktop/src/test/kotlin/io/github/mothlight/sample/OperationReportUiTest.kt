package io.github.mothlight.sample

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.mothlight.*
import io.github.mothlight.compose.MothlightPanel
import io.github.mothlight.compose.MothlightTools
import io.github.mothlight.compose.operationTimelineTool
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class OperationReportUiTest {
    @Test fun onlyConfirmedFrozenPreviewReachesHost() = runDesktopComposeUiTest(width = 420, height = 720) {
        val mothlight = Mothlight()
        val timeline = OperationTimeline()
        val selected = timeline.begin("selected-label")
        selected.step("reviewed-step", OperationStepOutcome.Started)
        val other = timeline.begin("other-operation")
        other.step("other-secret-step", OperationStepOutcome.Failed)
        val deliveries = mutableListOf<String>()
        val tools = MothlightTools(listOf(operationTimelineTool(timeline, onShare = { deliveries += it })))
        setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), tools) } }

        onNodeWithTag("operation-row:${selected.id.value}").performClick()
        onNodeWithTag("operation-report-open").performClick()
        val preview = onNodeWithTag("operation-report-json")
        preview.assertTextContains("mothlight.operation/1", substring = true)
        val initial = preview.fetchSemanticsNode().config[SemanticsProperties.Text].single().text
        assertFalse(initial.contains("selected-label") || initial.contains("reviewed-step") || initial.contains("other-operation"))
        runOnIdle { assertTrue(deliveries.isEmpty()) }
        onNodeWithTag("operation-report-cancel").performClick()
        runOnIdle { assertTrue(deliveries.isEmpty()) }

        onNodeWithTag("operation-report-open").performClick()
        onNodeWithTag("operation-report-labels").performClick()
        preview.assertTextContains("reviewed-step", substring = true)
        val reviewed = preview.fetchSemanticsNode().config[SemanticsProperties.Text].single().text
        runOnIdle {
            selected.step("unreviewed-later-step", OperationStepOutcome.Succeeded)
            selected.succeed()
            assertTrue(deliveries.isEmpty())
        }
        preview.assertTextEquals(reviewed)
        onNodeWithTag("operation-report-share").performClick()
        runOnIdle {
            assertEquals(listOf(reviewed), deliveries)
            assertFalse(reviewed.contains("unreviewed-later-step") || reviewed.contains("other-secret-step"))
        }
        preview.assertDoesNotExist()
    }

    @Test fun clearedOperationCannotBeSharedEvenBeforePreviewRecomposition() =
        runDesktopComposeUiTest(width = 420, height = 720) {
            val mothlight = Mothlight()
            val timeline = OperationTimeline()
            val operation = timeline.begin("Synthetic operation")
            val deliveries = mutableListOf<String>()
            val tools = MothlightTools(listOf(operationTimelineTool(timeline, onShare = { deliveries += it })))
            setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), tools) } }

            onNodeWithTag("operation-row:${operation.id.value}").performClick()
            onNodeWithTag("operation-report-open").performClick()
            val share = onNodeWithTag("operation-report-share").fetchSemanticsNode().config[SemanticsActions.OnClick]
            runOnIdle {
                timeline.clear()
                checkNotNull(share.action).invoke()
                assertTrue(deliveries.isEmpty())
            }
            onNodeWithTag("operation-report-json").assertDoesNotExist()
            onNodeWithTag("operation-list").assertIsDisplayed()
        }
}
