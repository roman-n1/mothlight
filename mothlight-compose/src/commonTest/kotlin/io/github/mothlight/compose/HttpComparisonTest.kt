package io.github.mothlight.compose

import io.github.mothlight.CapturedBody
import kotlin.test.Test
import kotlin.test.assertEquals

class HttpComparisonTest {
    @Test fun comparisonUsesExactCapturedText() {
        val first = CapturedBody.Text("""{"token":"***","count":1}""")
        val same = CapturedBody.Text("""{"token":"***","count":1}""")
        val changed = CapturedBody.Text("""{"token":"***","count":2}""")
        assertEquals(CapturedTextComparison.Matches, compareCapturedText(first, same))
        assertEquals(CapturedTextComparison.Differs, compareCapturedText(first, changed))
    }

    @Test fun anyOmissionMakesBodyTextIncomparable() {
        val captured = CapturedBody.Text("")
        val omitted = listOf(CapturedBody.NotCaptured, CapturedBody.NotJson, CapturedBody.TooLarge)
        for (missing in omitted) {
            assertEquals(CapturedTextComparison.Unavailable, compareCapturedText(captured, missing))
            assertEquals(CapturedTextComparison.Unavailable, compareCapturedText(missing, captured))
            assertEquals(CapturedTextComparison.Unavailable, compareCapturedText(missing, missing))
        }
    }
}
