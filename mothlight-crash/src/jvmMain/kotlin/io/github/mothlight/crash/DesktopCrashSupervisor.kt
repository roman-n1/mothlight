package io.github.mothlight.crash

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.io.IOException
import java.util.concurrent.TimeUnit

sealed interface DesktopCrashOutcome {
    data object CleanExit : DesktopCrashOutcome
    data object LaunchFailed : DesktopCrashOutcome
    data class Observed(val report: CrashReport) : DesktopCrashOutcome
}

/**
 * Starts and owns one JVM/desktop application child using [startChild]. Construct the process with
 * tokenized arguments (e.g. ProcessBuilder), and redirect its output yourself if it can be noisy.
 * No process is started before this function is explicitly called. A nonzero exit is observed,
 * not diagnosed. Cancelling the caller terminates only its own child.
 */
suspend fun superviseDesktopCrashChild(startChild: () -> Process): DesktopCrashOutcome =
    superviseDesktopCrashChild(startChild, System::currentTimeMillis)

internal suspend fun superviseDesktopCrashChild(
    startChild: () -> Process,
    clockMillis: () -> Long,
): DesktopCrashOutcome = runInterruptible(Dispatchers.IO) {
    val child = try {
        startChild()
    } catch (_: IOException) {
        return@runInterruptible DesktopCrashOutcome.LaunchFailed
    }
    val runtime = Runtime.getRuntime()
    val cleanupOnShutdown = Thread({ stopOwnedChild(child) }, "mothlight-stop-demo-child")
    try {
        runtime.addShutdownHook(cleanupOnShutdown)
        try {
            val exitCode = child.waitFor()
            if (exitCode == 0) DesktopCrashOutcome.CleanExit
            else DesktopCrashOutcome.Observed(CrashReport(CrashKind.ProcessExited, clockMillis(), "exit-$exitCode"))
        } finally {
            // An external shutdown can already be running this hook.
            try {
                runtime.removeShutdownHook(cleanupOnShutdown)
            } catch (_: IllegalStateException) {
                // JVM shutdown is in progress; the hook owns cleanup.
            }
        }
    } finally {
        stopOwnedChild(child)
    }
}

private fun stopOwnedChild(child: Process) {
    if (child.isAlive) {
        child.destroyForcibly()
        try {
            child.waitFor(2, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }
}
