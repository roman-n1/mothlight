package io.github.mothlight.sample

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.mothlight.Mothlight
import io.github.mothlight.RoomSubscriptionKind
import io.github.mothlight.compose.MothlightPanel
import io.github.mothlight.compose.mothlightTools
import io.github.mothlight.compose.roomSubscriptionsTool
import java.util.Locale
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class RoomSubscriptionsUiTest {
    @Test fun toolDistinguishesTransportsStatusesAndSqlAtPhoneWidth() {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.ENGLISH)
        try {
            runDesktopComposeUiTest(width = 420, height = 760) {
                val mothlight = Mothlight().apply { setEnabled(true) }
                val flow = mothlight.roomSubscriptions.begin("Items DAO", RoomSubscriptionKind.Flow).also { it.emission() }
                mothlight.roomSubscriptions.begin("Other DAO", RoomSubscriptionKind.RxFlowable).also { it.complete() }
                mothlight.sql.record("SELECT name FROM items", 0, 1)
                val tools = mothlightTools(mothlight) { tool(roomSubscriptionsTool(mothlight)) }
                setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), tools = tools) } }
                onNodeWithTag("panel-tool-picker").performClick()
                onNodeWithTag("panel-tool-option-room-subscriptions").performClick()
                onNodeWithTag("room-subscriptions").assertIsDisplayed()
                onNodeWithText("#1 · Flow").assertIsDisplayed()
                onNodeWithTag("room-subscription-status:1").assertTextEquals("Active")
                onNodeWithTag("room-subscription-emissions:1").assertTextEquals("Values observed: 1")
                onNodeWithText("#2 · RxJava Flowable").assertIsDisplayed()
                onNodeWithTag("room-subscription-status:2").assertTextEquals("Completed")
                onNodeWithText("SELECT name FROM items").assertDoesNotExist()
                runOnIdle { flow.cancel() }
                onNodeWithTag("room-subscription-status:1").assertTextEquals("Cancelled")
            }
        } finally {
            Locale.setDefault(previous)
        }
    }
    @Test fun overlappingLabelsDisappearWhenOnlyOneSubscriptionStaysActive() {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.ENGLISH)
        try {
            runDesktopComposeUiTest(width = 420, height = 760) {
                val mothlight = Mothlight().apply { setEnabled(true) }
                val flow = mothlight.roomSubscriptions.begin("Items DAO", RoomSubscriptionKind.Flow)
                mothlight.roomSubscriptions.begin("Items DAO", RoomSubscriptionKind.RxObservable)
                val tools = mothlightTools(mothlight) { tool(roomSubscriptionsTool(mothlight)) }
                setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), tools = tools) } }
                onNodeWithTag("panel-tool-picker").performClick()
                onNodeWithTag("panel-tool-option-room-subscriptions").performClick()
                onNodeWithTag("room-subscription-shared-label:1").assertTextEquals("Active with this label: 2")
                onNodeWithTag("room-subscription-shared-label:2").assertTextEquals("Active with this label: 2")
                onNodeWithTag("room-subscription-burst:1").assertDoesNotExist()
                runOnIdle { flow.cancel() }
                onNodeWithTag("room-subscription-shared-label:1").assertDoesNotExist()
                onNodeWithTag("room-subscription-shared-label:2").assertDoesNotExist()
                onNodeWithTag("room-subscription-status:1").assertTextEquals("Cancelled")
            }
        } finally {
            Locale.setDefault(previous)
        }
    }
}
