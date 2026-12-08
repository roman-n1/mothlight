package io.github.mothlight.sample.crash

import io.github.mothlight.crash.CrashKind
import io.github.mothlight.crash.CrashReport

internal sealed interface CrashLabState {
    data object Controls : CrashLabState
    data object ConfirmTermination : CrashLabState
    data class Handled(val report: CrashReport) : CrashLabState
}

internal enum class CrashLabAction { TriggerHandled, RequestHalt, ConfirmHalt, CancelHalt, Continue, Close }
internal enum class CrashLabEffect { None, HaltChild, CloseNormally }
internal data class CrashLabTransition(val state: CrashLabState, val effect: CrashLabEffect = CrashLabEffect.None)

internal fun moveCrashLab(
    state: CrashLabState,
    action: CrashLabAction,
    clockMillis: () -> Long = System::currentTimeMillis,
): CrashLabTransition = when (state) {
    CrashLabState.Controls -> when (action) {
        CrashLabAction.TriggerHandled -> CrashLabTransition(CrashLabState.Handled(handledDemoFailure(clockMillis)))
        CrashLabAction.RequestHalt -> CrashLabTransition(CrashLabState.ConfirmTermination)
        CrashLabAction.Close -> CrashLabTransition(state, CrashLabEffect.CloseNormally)
        else -> CrashLabTransition(state)
    }
    CrashLabState.ConfirmTermination -> when (action) {
        CrashLabAction.ConfirmHalt -> CrashLabTransition(CrashLabState.Controls, CrashLabEffect.HaltChild)
        CrashLabAction.CancelHalt -> CrashLabTransition(CrashLabState.Controls)
        else -> CrashLabTransition(state)
    }
    is CrashLabState.Handled -> if (action == CrashLabAction.Continue) {
        CrashLabTransition(CrashLabState.Controls)
    } else {
        CrashLabTransition(state)
    }
}

private class SyntheticDemoFailure : Exception()

private fun handledDemoFailure(clockMillis: () -> Long): CrashReport =
    try {
        throw SyntheticDemoFailure()
    } catch (_: SyntheticDemoFailure) {
        CrashReport(CrashKind.Recovered, clockMillis(), "synthetic-demo-failure")
    }
