package io.github.mothlight.compose

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize

internal enum class FloatingMemoryCorner { TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT }

internal class FloatingMemoryBounds(viewport: IntSize, badge: IntSize) {
    private val right = (viewport.width - badge.width).coerceAtLeast(0).toFloat()
    private val bottom = (viewport.height - badge.height).coerceAtLeast(0).toFloat()

    fun position(corner: FloatingMemoryCorner): Offset = when (corner) {
        FloatingMemoryCorner.TOP_LEFT -> Offset.Zero
        FloatingMemoryCorner.TOP_RIGHT -> Offset(right, 0f)
        FloatingMemoryCorner.BOTTOM_LEFT -> Offset(0f, bottom)
        FloatingMemoryCorner.BOTTOM_RIGHT -> Offset(right, bottom)
    }

    fun constrain(value: Offset) = Offset(value.x.coerceIn(0f, right), value.y.coerceIn(0f, bottom))

    fun nearest(value: Offset, current: FloatingMemoryCorner): FloatingMemoryCorner {
        val useRight = if (right > 0f) value.x >= right / 2f
        else current == FloatingMemoryCorner.TOP_RIGHT || current == FloatingMemoryCorner.BOTTOM_RIGHT
        val useBottom = if (bottom > 0f) value.y >= bottom / 2f
        else current == FloatingMemoryCorner.BOTTOM_LEFT || current == FloatingMemoryCorner.BOTTOM_RIGHT
        return when {
            useRight && useBottom -> FloatingMemoryCorner.BOTTOM_RIGHT
            useRight -> FloatingMemoryCorner.TOP_RIGHT
            useBottom -> FloatingMemoryCorner.BOTTOM_LEFT
            else -> FloatingMemoryCorner.TOP_LEFT
        }
    }
}
