package io.github.mothlight.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.mothlight.Mothlight
import io.github.mothlight.compose.resources.*
import io.github.mothlight.memory.MemorySnapshot
import io.github.mothlight.memory.MemorySource
import io.github.mothlight.memory.PlatformMemorySource
import io.github.mothlight.memory.observeMemory
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/**
 * Place once as the final child of a bounded host root, above app navigation. Only the
 * badge handles pointer events. Corner selection is retained while this root stays
 * mounted with the same [mothlight], even while memory sampling is disabled.
 *
 * [windowInsets] reserves unsafe display edges. Layout uses physical corners even in RTL.
 * Do not mount this and [MemoryUsageOverlay] together: each visible widget samples memory.
 */
@Composable
fun FloatingMemoryOverlay(
    mothlight: Mothlight,
    modifier: Modifier = Modifier,
    source: MemorySource = PlatformMemorySource,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    windowInsets: WindowInsets = WindowInsets.safeDrawing,
) {
    val placement = remember(mothlight) { FloatingMemoryPlacement() }
    val enabled by mothlight.memoryOverlay.enabled.collectAsState()
    if (!enabled) return

    DisposableEffect(placement) {
        onDispose { placement.cancelDrag() }
    }
    val readings = remember(mothlight, source, dispatcher) {
        observeMemory(mothlight.memoryOverlay, source, dispatcher = dispatcher)
    }
    val snapshot by readings.collectAsState(MemorySnapshot())
    val preferred = remember(snapshot) {
        val rows = memoryPresentation(snapshot).rows
        rows.firstOrNull { it.metric == MemoryMetric.FOOTPRINT || it.metric == MemoryMetric.RESIDENT }
            ?: rows.firstOrNull { it.metric == MemoryMetric.HEAP }
    }
    val cornerDescription = stringResource(placement.corner.label())
    val accessibilityActions = FloatingMemoryCorner.entries.map { corner ->
        CustomAccessibilityAction(stringResource(corner.moveLabel())) {
            placement.snap(corner)
            true
        }
    }

    Layout(
        modifier = modifier.fillMaxSize().windowInsetsPadding(windowInsets).padding(8.dp)
            .onSizeChanged { placement.viewport = it },
        content = {
            Surface(
                modifier = Modifier
                    .widthIn(max = 240.dp)
                    .heightIn(min = 48.dp)
                    .onSizeChanged { placement.badgeSize = it }
                    .testTag("floating-memory-badge")
                    .semantics(mergeDescendants = true) {
                        stateDescription = cornerDescription
                        customActions = accessibilityActions
                    }
                    .pointerInput(placement) {
                        detectDragGestures(
                            onDragStart = { placement.startDrag() },
                            onDragEnd = placement::finishDrag,
                            onDragCancel = placement::cancelDrag,
                        ) { change, delta ->
                            change.consume()
                            placement.dragBy(delta)
                        }
                    },
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.86f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Box(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = preferred?.let { row ->
                            val metric = stringResource(when (row.metric) {
                                MemoryMetric.FOOTPRINT -> Res.string.memory_footprint
                                MemoryMetric.RESIDENT -> Res.string.memory_resident
                                else -> Res.string.memory_heap
                            })
                            val unit = stringResource(if (row.unit == MemoryUnit.GIB) Res.string.memory_gib else Res.string.memory_mib)
                            stringResource(Res.string.memory_metric_value, metric, row.value, unit)
                        } ?: stringResource(Res.string.memory_unavailable),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
        },
    ) { measurables, constraints ->
        val badge = measurables.single().measure(constraints.copy(minWidth = 0, minHeight = 0))
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else badge.width
        val height = if (constraints.hasBoundedHeight) constraints.maxHeight else badge.height
        val bounds = FloatingMemoryBounds(IntSize(width, height), IntSize(badge.width, badge.height))
        layout(width, height) {
            val position = placement.position(bounds)
            badge.place(position.x.roundToInt(), position.y.roundToInt())
        }
    }
}

private sealed interface FloatingMemoryDrag {
    data object Resting : FloatingMemoryDrag
    data class Active(val position: Offset) : FloatingMemoryDrag
}

private class FloatingMemoryPlacement {
    var corner by mutableStateOf(FloatingMemoryCorner.BOTTOM_RIGHT)
        private set
    var viewport = IntSize.Zero
    var badgeSize = IntSize.Zero
    private var drag by mutableStateOf<FloatingMemoryDrag>(FloatingMemoryDrag.Resting)

    fun position(bounds: FloatingMemoryBounds): Offset = when (val current = drag) {
        FloatingMemoryDrag.Resting -> bounds.position(corner)
        is FloatingMemoryDrag.Active -> bounds.constrain(current.position)
    }

    fun startDrag() { drag = FloatingMemoryDrag.Active(FloatingMemoryBounds(viewport, badgeSize).position(corner)) }

    fun dragBy(delta: Offset) {
        val bounds = FloatingMemoryBounds(viewport, badgeSize)
        drag = FloatingMemoryDrag.Active(bounds.constrain(position(bounds) + delta))
    }

    fun finishDrag() {
        val bounds = FloatingMemoryBounds(viewport, badgeSize)
        snap(bounds.nearest(position(bounds), corner))
    }

    fun cancelDrag() { drag = FloatingMemoryDrag.Resting }

    fun snap(destination: FloatingMemoryCorner) {
        corner = destination
        cancelDrag()
    }
}

private fun FloatingMemoryCorner.label() = when (this) {
    FloatingMemoryCorner.TOP_LEFT -> Res.string.memory_corner_top_left
    FloatingMemoryCorner.TOP_RIGHT -> Res.string.memory_corner_top_right
    FloatingMemoryCorner.BOTTOM_LEFT -> Res.string.memory_corner_bottom_left
    FloatingMemoryCorner.BOTTOM_RIGHT -> Res.string.memory_corner_bottom_right
}

private fun FloatingMemoryCorner.moveLabel() = when (this) {
    FloatingMemoryCorner.TOP_LEFT -> Res.string.memory_move_top_left
    FloatingMemoryCorner.TOP_RIGHT -> Res.string.memory_move_top_right
    FloatingMemoryCorner.BOTTOM_LEFT -> Res.string.memory_move_bottom_left
    FloatingMemoryCorner.BOTTOM_RIGHT -> Res.string.memory_move_bottom_right
}
