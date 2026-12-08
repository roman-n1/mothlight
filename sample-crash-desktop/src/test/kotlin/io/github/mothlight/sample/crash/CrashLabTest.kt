package io.github.mothlight.sample.crash

import io.github.mothlight.crash.CrashKind
import io.github.mothlight.crash.CrashReport
import kotlin.test.Test
import kotlin.test.assertEquals

class CrashLabTest {
    @Test fun handledExceptionShowsItsOwnReportAndContinueReturnsToControls() {
        val report = CrashReport(CrashKind.Recovered, 1234L, "synthetic-demo-failure")
        val shown = moveCrashLab(CrashLabState.Controls, CrashLabAction.TriggerHandled) { 1234L }
        assertEquals(CrashLabTransition(CrashLabState.Handled(report)), shown)
        assertEquals(CrashLabTransition(CrashLabState.Controls), moveCrashLab(shown.state, CrashLabAction.Continue))
    }

    @Test fun noHaltEffectWithoutAnExplicitConfirmation() {
        val ready = CrashLabState.Controls
        assertEquals(CrashLabTransition(ready), moveCrashLab(ready, CrashLabAction.ConfirmHalt))
        val review = moveCrashLab(ready, CrashLabAction.RequestHalt)
        assertEquals(CrashLabTransition(CrashLabState.ConfirmTermination), review)
        assertEquals(CrashLabTransition(ready), moveCrashLab(review.state, CrashLabAction.CancelHalt))
        assertEquals(
            CrashLabTransition(ready, CrashLabEffect.HaltChild),
            moveCrashLab(review.state, CrashLabAction.ConfirmHalt),
        )
    }

    @Test fun closeDoesNotRequestAnAbnormalExitOrAReport() {
        val ready = CrashLabState.Controls
        assertEquals(CrashLabTransition(ready, CrashLabEffect.CloseNormally), moveCrashLab(ready, CrashLabAction.Close))
    }
}
