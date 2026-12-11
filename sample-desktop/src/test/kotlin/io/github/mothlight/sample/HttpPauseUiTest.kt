package io.github.mothlight.sample

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.mothlight.CapturedBody
import io.github.mothlight.Mothlight
import io.github.mothlight.compose.MothlightPanel
import java.util.Locale
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class HttpPauseUiTest {
    @Test fun selectedResponseAndBaselineStopShowingAWaitWhenCapturePauses() =
        withLocale(Locale.ENGLISH) {
            runDesktopComposeUiTest(width = 480, height = 900) {
                val mothlight = Mothlight().apply { setEnabled(true) }
                val inspector = mothlight.network
                val completed = inspector.recordStart("GET", "https://example.test/complete", emptyMap(), CapturedBody.NotCaptured, 0)
                inspector.recordSuccess(completed, 200, emptyMap(), CapturedBody.NotCaptured, 1)
                val old = inspector.recordStart("GET", "https://example.test/old", emptyMap(), CapturedBody.NotCaptured, 2)
                setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize()) } }

                onNodeWithTag("http-row-$old").performClick()
                onNodeWithTag("http-set-baseline").performClick()
                onNodeWithTag("http-tab-Response").performClick()
                onNodeWithText("Waiting for a response…").assertIsDisplayed()
                onNodeWithTag("panel-record").performClick()
                onNodeWithTag("http-response-paused").assertTextEquals("Outcome not observed")
                onNodeWithText("Waiting for a response…").assertDoesNotExist()
                onNodeWithTag("panel-record").performClick()
                val fresh = runOnIdle {
                    inspector.recordSuccess(old, 503, emptyMap(), CapturedBody.NotCaptured, 9_000)
                    inspector.recordStart("GET", "https://example.test/new", emptyMap(), CapturedBody.NotCaptured, 9_001)
                }
                onNodeWithTag("http-response-paused").assertIsDisplayed()
                onNodeWithTag("http-back").performClick()
                onNodeWithTag("http-filter-InProgress").performScrollTo().performClick()
                onNodeWithTag("http-row-$fresh").assertIsDisplayed()
                onNodeWithTag("http-row-$old").assertDoesNotExist()
                onNodeWithTag("http-filter-HttpErrors").performScrollTo().performClick()
                onNodeWithTag("http-row-$old").assertDoesNotExist()
                onNodeWithTag("http-filter-Slow").performScrollTo().performClick()
                onNodeWithTag("http-row-$old").assertDoesNotExist()
                onNodeWithTag("http-filter-Paused").performScrollTo().performClick()
                onNodeWithTag("http-row-$old").assertIsDisplayed()
                onNodeWithTag("http-row-$fresh").assertDoesNotExist()
                onNodeWithTag("http-filter-All").performScrollTo().performClick()
                onNodeWithTag("http-row-$completed").performClick()
                onNodeWithTag("http-compare").performClick()
                onNodeWithTag("http-compare-status-baseline").assertTextEquals("Capture paused")
                onNodeWithTag("http-compare-duration-baseline").assertTextEquals("—")
                onNodeWithTag("http-compare-status-current").assertTextContains("200", substring = true)
                onNodeWithTag("http-compare-response-headers-baseline").performScrollTo().assertTextEquals("Outcome not observed")
            }
        }

    @Test fun pausedResponseExplainsTheMissingOutcomeInRussian() =
        withLocale(Locale.forLanguageTag("ru-RU")) {
            runDesktopComposeUiTest(width = 480, height = 800) {
                val mothlight = Mothlight().apply { setEnabled(true) }
                val old = mothlight.network.recordStart("GET", "https://example.test/old", emptyMap(), CapturedBody.NotCaptured, 0)
                mothlight.setEnabled(false)
                setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize()) } }
                onNodeWithTag("http-row-$old").performClick()
                onAllNodesWithText("Запись приостановлена").assertCountEquals(2)
                onNodeWithTag("http-tab-Response").performClick()
                onNodeWithTag("http-response-paused").assertTextEquals("Результат не зафиксирован")
            }
        }

    private fun withLocale(locale: Locale, run: () -> Unit) {
        val previous = Locale.getDefault()
        Locale.setDefault(locale)
        try { run() } finally { Locale.setDefault(previous) }
    }
}
