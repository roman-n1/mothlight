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
import io.github.mothlight.compose.incidentReportTool
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class IncidentReportUiTest {
    @Test fun onlyExplicitConfirmationHandsExactFrozenReportToHost() =
        runDesktopComposeUiTest(width = 420, height = 720) {
            val mothlight = Mothlight().apply { setEnabled(true) }
            val timeline = OperationTimeline()
            val recorder = IncidentRecorder(timeline, mothlight)
            val operation = timeline.begin("private-operation")
            val network = mothlight.network
            val http = network.recordStart("GET", "https://private-url.test", emptyMap(), "private-body", 0)
            recorder.linkHttp(operation, network, http)
            network.recordSuccess(http, 503, emptyMap(), "", 42)
            recorder.recordSql(operation, "select 'private-sql'", 14, 8)
            recorder.recordLog(operation, LogEntry("private-id", 1, LogLevel.ERROR, "private-tag", "private-message"))
            val deliveries = mutableListOf<String>()
            val tools = MothlightTools(listOf(incidentReportTool(recorder, { deliveries += it })))
            setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), tools) } }

            val selection = onNodeWithTag("incident-preview:${operation.id.value}")
            selection.performClick()
            val preview = onNodeWithTag("incident-json")
            preview.assertTextContains("mothlight.incident/1", substring = true)
            onNodeWithTag("incident-cancel").performClick()
            runOnIdle { assertTrue(deliveries.isEmpty()) }

            selection.performClick()
            val reviewed = preview.fetchSemanticsNode().config[SemanticsProperties.Text].single().text
            assertContains(reviewed, "\"statusCode\": 503")
            assertContains(reviewed, "\"kind\": \"sql\"")
            assertContains(reviewed, "\"level\": \"error\"")
            assertFalse("private" in reviewed)
            runOnIdle {
                recorder.recordLog(operation, LogEntry("later", 2, LogLevel.WARN, "", ""))
                operation.fail()
                assertTrue(deliveries.isEmpty())
            }
            preview.assertTextEquals(reviewed)
            onNodeWithTag("incident-share").performClick()
            runOnIdle { assertEquals(listOf(reviewed), deliveries) }
            preview.assertDoesNotExist()
        }

    @Test fun operationClearedAfterReviewCannotBeShared() =
        runDesktopComposeUiTest(width = 420, height = 720) {
            val mothlight = Mothlight()
            val timeline = OperationTimeline()
            val recorder = IncidentRecorder(timeline, mothlight)
            val operation = timeline.begin("Synthetic operation")
            val deliveries = mutableListOf<String>()
            val tools = MothlightTools(listOf(incidentReportTool(recorder, { deliveries += it })))
            setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), tools) } }

            onNodeWithTag("incident-preview:${operation.id.value}").performClick()
            val share = onNodeWithTag("incident-share").fetchSemanticsNode().config[SemanticsActions.OnClick]
            runOnIdle {
                timeline.clear()
                checkNotNull(share.action).invoke()
                assertTrue(deliveries.isEmpty())
            }
            onNodeWithTag("incident-json").assertDoesNotExist()
        }
}
