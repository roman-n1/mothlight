package io.github.mothlight.sample.crash

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import io.github.mothlight.crash.CrashReport
import io.github.mothlight.crash.DesktopCrashOutcome
import io.github.mothlight.crash.MothlightCrashScreen
import io.github.mothlight.crash.superviseDesktopCrashChild
import io.github.mothlight.sample.crash.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.stringResource
import java.nio.file.Files
import java.nio.file.Path

private const val DEMO_CHILD = "--demo-child"

fun main(args: Array<String>) {
    if (args.contentEquals(arrayOf(DEMO_CHILD))) {
        demoChildWindow()
    } else if (args.isEmpty()) {
        when (val outcome = runBlocking { superviseDesktopCrashChild(::startDemoChild) }) {
            DesktopCrashOutcome.CleanExit -> Unit
            DesktopCrashOutcome.LaunchFailed -> launchFailedWindow()
            is DesktopCrashOutcome.Observed -> crashWindow(outcome.report)
        }
    }
}

/** Executes only this known demo entry point, never a shell or a user-supplied command. */
private fun startDemoChild(): Process {
    val javaBin = Path.of(System.getProperty("java.home"), "bin")
    val java = javaBin.resolve("java")
    val executable = if (Files.isExecutable(java)) java else javaBin.resolve("java.exe")
    return ProcessBuilder(
        executable.toString(),
        "-cp",
        System.getProperty("java.class.path"),
        "io.github.mothlight.sample.crash.CrashDemoMainKt",
        DEMO_CHILD,
    )
        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
        .redirectError(ProcessBuilder.Redirect.DISCARD)
        .start()
}

private fun demoChildWindow() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = stringResource(Res.string.demo_crash_host_title),
        state = rememberWindowState(width = 600.dp, height = 400.dp),
    ) {
        MaterialTheme {
            DemoCrashLab(
                haltChild = { Runtime.getRuntime().halt(74) },
                closeNormally = ::exitApplication,
                shareApproved = ::copyApprovedText,
            )
        }
    }
}

@Composable
internal fun DemoCrashLab(haltChild: () -> Unit, closeNormally: () -> Unit, shareApproved: (String) -> Unit) {
    var state by remember { mutableStateOf<CrashLabState>(CrashLabState.Controls) }
    fun dispatch(action: CrashLabAction) {
        val transition = moveCrashLab(state, action)
        state = transition.state
        when (transition.effect) {
            CrashLabEffect.None -> Unit
            CrashLabEffect.HaltChild -> haltChild()
            CrashLabEffect.CloseNormally -> closeNormally()
        }
    }

    Surface(Modifier.fillMaxSize()) {
        when (val current = state) {
            is CrashLabState.Handled -> MothlightCrashScreen(
                report = current.report,
                onShare = shareApproved,
                onContinue = { dispatch(CrashLabAction.Continue) },
                modifier = Modifier.fillMaxSize(),
            )
            CrashLabState.Controls, CrashLabState.ConfirmTermination -> {
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(stringResource(Res.string.demo_crash_host_hint))
                    Button(
                        onClick = { dispatch(CrashLabAction.TriggerHandled) },
                        modifier = Modifier.fillMaxWidth().testTag("lab-handled"),
                    ) { Text(stringResource(Res.string.demo_crash_handled_button)) }
                    OutlinedButton(
                        onClick = { dispatch(CrashLabAction.RequestHalt) },
                        modifier = Modifier.fillMaxWidth().testTag("lab-request-halt"),
                    ) { Text(stringResource(Res.string.demo_crash_host_button)) }
                    TextButton(
                        onClick = { dispatch(CrashLabAction.Close) },
                        modifier = Modifier.fillMaxWidth().testTag("lab-close"),
                    ) { Text(stringResource(Res.string.demo_crash_close_button)) }
                }
                if (current == CrashLabState.ConfirmTermination) {
                    AlertDialog(
                        onDismissRequest = { dispatch(CrashLabAction.CancelHalt) },
                        title = { Text(stringResource(Res.string.demo_crash_confirm_title)) },
                        text = { Text(stringResource(Res.string.demo_crash_confirm_hint)) },
                        confirmButton = {
                            TextButton(
                                onClick = { dispatch(CrashLabAction.ConfirmHalt) },
                                modifier = Modifier.testTag("lab-confirm-halt"),
                            ) { Text(stringResource(Res.string.demo_crash_confirm_button)) }
                        },
                        dismissButton = {
                            TextButton(
                                onClick = { dispatch(CrashLabAction.CancelHalt) },
                                modifier = Modifier.testTag("lab-cancel-halt"),
                            ) { Text(stringResource(Res.string.demo_crash_cancel_button)) }
                        },
                    )
                }
            }
        }
    }
}

private fun crashWindow(report: CrashReport) = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = stringResource(Res.string.demo_crash_report_title),
        state = rememberWindowState(width = 640.dp, height = 520.dp),
    ) {
        MaterialTheme {
            Surface(Modifier.fillMaxSize()) {
                MothlightCrashScreen(
                    report = report,
                    onShare = ::copyApprovedText,
                    onContinue = ::exitApplication,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

private fun launchFailedWindow() = application {
    Window(onCloseRequest = ::exitApplication, title = stringResource(Res.string.demo_crash_report_title)) {
        MaterialTheme {
            Text(stringResource(Res.string.demo_crash_launch_failed), Modifier.padding(24.dp))
        }
    }
}

private fun copyApprovedText(text: String) {
    java.awt.Toolkit.getDefaultToolkit().systemClipboard
        .setContents(java.awt.datatransfer.StringSelection(text), null)
}
