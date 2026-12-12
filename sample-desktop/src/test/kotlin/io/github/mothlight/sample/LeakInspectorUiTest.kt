package io.github.mothlight.sample

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import io.github.mothlight.Mothlight
import io.github.mothlight.compose.MothlightPanel
import io.github.mothlight.compose.MothlightTools
import io.github.mothlight.leaks.*
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class LeakInspectorUiTest {
    @Test fun usesBothLayoutsAndKeepsTheSelectedPathOnResize() = runDesktopComposeUiTest(width = 1000, height = 750) {
        val width = mutableStateOf(930.dp)
        val results = LeakResults()
        val mothlight = Mothlight()
        val tools = MothlightTools(listOf(leakTool(results)))
        setContent {
            DemoTheme(false) {
                Box(Modifier.width(width.value).fillMaxHeight()) {
                    MothlightPanel(mothlight, Modifier.fillMaxSize(), tools)
                }
            }
        }
        onNodeWithText("No completed analysis yet.", substring = true).assertIsDisplayed()
        runOnIdle { results.replace(listOf(
            LeakFinding(LeakKind.Application, "demo.Screen", 2, "STICKY_CLASS",
                listOf(
                    LeakReference("demo.Cache", "screen", true, "demo.BaseCache"),
                    LeakReference("demo.Cache", "registry", false, "demo.Cache", isStaticField = true),
                    LeakReference("demo.Listener", "<local>", false),
                ), omittedReferences = 3),
            LeakFinding(LeakKind.Library, "demo.View", 1, "THREAD_OBJECT", emptyList()),
        )) }
        onNodeWithTag("leaks-group:0").performClick()
        onNodeWithTag("leaks-list").assertIsDisplayed()
        onNodeWithTag("leaks-details").assertIsDisplayed()
        onNodeWithText("GC root: STICKY_CLASS").assertIsDisplayed()
        onNodeWithText("Suspect reference").assertIsDisplayed()
        onNodeWithText("demo.Cache → screen").assertIsDisplayed()
        onNodeWithText("Declared in: demo.BaseCache").assertIsDisplayed()
        onNodeWithText("Declared in: demo.Cache").assertDoesNotExist()
        onNodeWithText("Static field").assertIsDisplayed()
        onNodeWithText("demo.Listener → <local>").assertIsDisplayed()
        onNodeWithText("References not shown: 3").assertIsDisplayed()
        onNodeWithText("Retained object: demo.Screen").assertIsDisplayed()
        runOnIdle { width.value = 340.dp }
        onNodeWithTag("leaks-list").assertDoesNotExist()
        onNodeWithText("Declared in: demo.BaseCache").assertIsDisplayed()
        onNodeWithText("Static field").assertIsDisplayed()
        onNodeWithText("Retained object: demo.Screen").assertIsDisplayed()
        onNodeWithTag("leaks-back").performClick()
        onNodeWithTag("leaks-group:1").performClick()
        onNodeWithText("Retained object: demo.View").assertIsDisplayed()
        runOnIdle { width.value = 930.dp }
        onNodeWithTag("leaks-list").assertIsDisplayed()
        onNodeWithText("Retained object: demo.View").assertIsDisplayed()
        runOnIdle { results.analysisFailed() }
        onNodeWithText("The latest heap analysis failed.").assertIsDisplayed()
        onNodeWithTag("leaks-details").assertDoesNotExist()
        runOnIdle { results.replace(emptyList()) }
        onNodeWithText("The latest heap analysis reported no leak groups.").assertIsDisplayed()
    }
}
