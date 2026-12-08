package io.github.mothlight.sample.crash

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
            Surface(Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(stringResource(Res.string.demo_crash_host_hint))
                    // Synthetic termination of this one isolated demo JVM, with no cleanup hooks.
                    Button(onClick = { Runtime.getRuntime().halt(74) }) {
                        Text(stringResource(Res.string.demo_crash_host_button))
                    }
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
                    onShare = { approvedText ->
                        java.awt.Toolkit.getDefaultToolkit().systemClipboard
                            .setContents(java.awt.datatransfer.StringSelection(approvedText), null)
                    },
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
