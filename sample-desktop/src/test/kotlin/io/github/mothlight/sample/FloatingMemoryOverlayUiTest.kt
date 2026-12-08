package io.github.mothlight.sample

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.mothlight.Mothlight
import io.github.mothlight.compose.FloatingMemoryOverlay
import io.github.mothlight.memory.MemoryReading
import io.github.mothlight.memory.MemorySnapshot
import io.github.mothlight.memory.MemorySource
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class FloatingMemoryOverlayUiTest {
    @Test fun dragSnapsToPhysicalCornersAndDoesNotBlockBackgroundOrResetOnNavigation() =
        runDesktopComposeUiTest(width = 360, height = 520) {
            val mothlight = Mothlight().apply { memoryOverlay.setEnabled(true) }
            val source = MemorySource {
                MemorySnapshot(
                    heapUsedBytes = MemoryReading.Bytes(128L * 1024 * 1024),
                    processBytes = MemoryReading.Bytes(256L * 1024 * 1024),
                )
            }
            var small by mutableStateOf(false)
            var route by mutableStateOf("Home")
            var backgroundClicks = 0
            setContent {
                DemoTheme(false) {
                    Box(Modifier.size(if (small) 220.dp else 340.dp, if (small) 360.dp else 480.dp)
                        .testTag("floating-memory-host")) {
                        Box(Modifier.matchParentSize().testTag("floating-memory-background").clickable {
                            route = "Other screen"
                            backgroundClicks++
                        }) { Text(route) }
                        FloatingMemoryOverlay(mothlight, source = source, dispatcher = Dispatchers.Unconfined,
                            windowInsets = WindowInsets(12, 16, 20, 24))
                    }
                }
            }
            val host = onNodeWithTag("floating-memory-host")
            val badge = onNodeWithTag("floating-memory-badge")
            onNodeWithText("256", substring = true).assertIsDisplayed()
            onNodeWithText("128", substring = true).assertDoesNotExist()
            val firstBounds = badge.fetchSemanticsNode().boundsInRoot
            val hostBounds = host.fetchSemanticsNode().boundsInRoot
            assertTrue(firstBounds.right <= hostBounds.right - 20f)
            assertTrue(firstBounds.bottom <= hostBounds.bottom - 24f)
            assertTrue(firstBounds.center.x > hostBounds.center.x && firstBounds.center.y > hostBounds.center.y)
            onNodeWithTag("floating-memory-background").performTouchInput { click(Offset(80f, 79f)) }
            onNodeWithText("Other screen").assertIsDisplayed()
            runOnIdle { assertEquals(1, backgroundClicks) }

            val move = hostBounds.topLeft + Offset(25f, 26f) - firstBounds.center
            badge.performTouchInput { swipe(center, center + move, durationMillis = 600) }
            val snapped = badge.fetchSemanticsNode().boundsInRoot
            assertTrue(snapped.left >= hostBounds.left + 12f)
            assertTrue(snapped.top >= hostBounds.top + 16f)
            assertTrue(snapped.center.x < hostBounds.center.x && snapped.center.y < hostBounds.center.y)
            runOnIdle { assertEquals(1, backgroundClicks); mothlight.memoryOverlay.setEnabled(false) }
            badge.assertDoesNotExist()
            runOnIdle { small = true; mothlight.memoryOverlay.setEnabled(true) }
            val resizedHost = host.fetchSemanticsNode().boundsInRoot
            val resizedBadge = badge.fetchSemanticsNode().boundsInRoot
            assertTrue(resizedBadge.left >= resizedHost.left + 12f)
            assertTrue(resizedBadge.top >= resizedHost.top + 16f)
            assertTrue(resizedBadge.center.x < resizedHost.center.x && resizedBadge.center.y < resizedHost.center.y)
        }

    @Test fun accessibleCornerActionsWorkAndHeapIsClearlyLabeledAsFallback() = useEnglishForMemoryTest {
        runDesktopComposeUiTest(width = 420, height = 620) {
            val mothlight = Mothlight().apply { memoryOverlay.setEnabled(true) }
            val heap = MemorySource { MemorySnapshot(heapUsedBytes = MemoryReading.Bytes(128L * 1024 * 1024)) }
            setContent {
                DemoTheme(false) {
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                        FloatingMemoryOverlay(mothlight, source = heap, dispatcher = Dispatchers.Unconfined,
                            windowInsets = WindowInsets(0, 0, 0, 0))
                    }
                }
            }
            onNodeWithText("Heap 128 MiB").assertIsDisplayed()
            onNodeWithText("Process RSS", substring = true).assertDoesNotExist()
            val badge = onNodeWithTag("floating-memory-badge")
            val initial = badge.fetchSemanticsNode().boundsInRoot
            assertTrue(initial.center.x > 210f, "RTL must still start in the physical right corner")
            val actions = badge.fetchSemanticsNode().config[SemanticsActions.CustomActions]
            assertEquals(4, actions.size)
            runOnIdle { assertTrue(actions.single { it.label == "Move to top right" }.action()) }
            val final = badge.fetchSemanticsNode().boundsInRoot
            assertEquals(initial.right, final.right)
            assertTrue(final.top < initial.top)
        }
    }
}

private fun useEnglishForMemoryTest(block: () -> Unit) {
    val previous = Locale.getDefault()
    Locale.setDefault(Locale.ENGLISH)
    try { block() } finally { Locale.setDefault(previous) }
}
