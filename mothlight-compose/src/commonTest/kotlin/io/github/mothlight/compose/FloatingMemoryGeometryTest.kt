package io.github.mothlight.compose

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import kotlin.test.*

class FloatingMemoryGeometryTest {
    @Test fun dragClampsInBothDirectionsAndChoosesTheNearestPhysicalCorner() {
        val bounds = FloatingMemoryBounds(IntSize(220, 360), IntSize(128, 48))
        assertEquals(Offset(92f, 312f), bounds.position(FloatingMemoryCorner.BOTTOM_RIGHT))
        assertEquals(Offset(0f, 312f), bounds.constrain(Offset(-70f, 900f)))
        assertEquals(Offset(92f, 0f), bounds.constrain(Offset(800f, -20f)))
        assertEquals(FloatingMemoryCorner.TOP_RIGHT, bounds.nearest(Offset(90f, 60f), FloatingMemoryCorner.BOTTOM_LEFT))
        assertEquals(FloatingMemoryCorner.BOTTOM_LEFT, bounds.nearest(Offset(27f, 160f), FloatingMemoryCorner.TOP_RIGHT))
    }

    @Test fun whenBadgeFillsOneAxisItsPhysicalCornerSurvivesUntilTheViewportGrows() {
        val small = FloatingMemoryBounds(IntSize(40, 160), IntSize(40, 48))
        val corner = small.nearest(Offset.Zero, FloatingMemoryCorner.BOTTOM_RIGHT)
        assertEquals(FloatingMemoryCorner.TOP_RIGHT, corner)
        assertEquals(Offset.Zero, small.position(corner))
        val resized = FloatingMemoryBounds(IntSize(240, 320), IntSize(130, 48))
        assertEquals(Offset(110f, 0f), resized.position(corner))
    }
}
