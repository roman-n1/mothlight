# Crash screen, Desktop supervision and Android exit history

The optional `mothlight-crash` module is independent of the main Mothlight panel
and does nothing until the host calls it. Its Compose screen can show a report
after the host has handled a recoverable failure and can still safely render,
or in an independent process that remains alive after a host process exits.
It does not install an uncaught-exception handler, observe unrelated processes,
replace OS dialogs, or send reports.

## Supply your own Compose screen

Opt in to `io.github.roman-n1.mothlight:mothlight-crash:<version>` in the
application that hosts the screen. With a repository checkout, use
`implementation(project(":mothlight-crash"))` instead. The main panel does not
bring this module in.

```kotlin
import io.github.mothlight.crash.MothlightCrashScreen

MothlightCrashScreen(
    report = report,
    onShare = ::shareApprovedReport,
    onContinue = ::dismissCrashScreen,
    content = { current, actions ->
        MyCrashScreen(
            report = current,
            onShareClick = actions.previewShare,
            onContinueClick = actions.continueToApp,
        )
    },
)
```

`MyCrashScreen` is your composable. Calling `previewShare` opens a review dialog;
only its explicit confirmation reaches `shareApprovedReport`.
`continueToApp` invokes the action chosen by the host, such as dismissing the
report; it does not restart a process on its own.

## Desktop demo: observe a real process exit

Run `./gradlew :sample-crash-desktop:run`. The supervisor starts only the known,
isolated demo JVM with tokenized arguments and no shell. Nothing crashes on
launch. The demo provides three controls:

- **Show a handled error** throws and catches a synthetic exception and opens
  the crash screen in the child itself. **Continue** returns to its controls.
- **Terminate demo process** opens a confirmation first. **Cancel** leaves the
  demo running. Confirming halts only the isolated child; the still-running
  supervisor opens its own crash screen without relaunching the child.
- **Close normally** ends the demo and supervisor without a crash report.

Dismiss the external report with Continue or by closing it. The OS/window manager may
control the focus or keep its own dialog on top. If an OS crash dialog delays
the child exit, the supervisor cannot show a confirmed exit until the OS
reports it. Earlier notice would require an explicit signal from the host or
an external observer; this exit-only supervisor does not fake that signal.

A host can use the JVM-only `superviseDesktopCrashChild { ProcessBuilder(...).start() }`
with an app-owned child and explicit argument tokens. Pass the resulting
`DesktopCrashOutcome.Observed.report` to the Compose screen in the process that
outlives the child. A nonzero status is evidence of process exit, not of the
failure's cause. The function owns one child; cancelling it terminates only
that child. The demo discards child output and does not use the network.

## Android 11+: previous process exit

In a **new, running app process**, optionally call the suspending
`consumePreviousAndroidProcessExit(context)` once from a startup effect or
another explicit host action. The function performs I/O off the main thread.

```kotlin
when (val exit = consumePreviousAndroidProcessExit(context)) {
    is AndroidProcessExitOutcome.Observed -> showCrashReport(exit.report)
    AndroidProcessExitOutcome.NoMatch -> Unit
    AndroidProcessExitOutcome.Unavailable -> Unit
}
```

Pass the observed report to `MothlightCrashScreen` if appropriate. It uses
Android's bounded history: the newest record for this exact app process name
and UID among at most 32 entries, within the last 24 hours. An observed category
is Android's recorded reason (managed/native crash, ANR, low memory, or excessive
resource usage), not a root-cause diagnosis. A newer non-reportable exit never
reopens an older failure. No match can also mean no record is retained or that
the record has already been consumed. Older Android versions and read/storage
failures return Unavailable instead.

A successful lookup claims the record before returning it by storing a timestamp
in app-private, non-backed-up storage. This prevents repeated consumption across
normal relaunches. It is at most once: if the app stops before rendering, the
screen may never be shown. No system descriptions, traces, state summaries,
process identifiers, or logs are included. This is not a crash handler, does not
automatically launch UI, and cannot interact with an already-dead process.

## Metadata, sharing and platform boundaries

The default report contains only a kind, occurrence/observation timestamp, and
short category. Provide a constant safe category rather than an exception
message or stack trace. An application may supply a prepared, sanitized
excerpt explicitly, but the module never reads files or logs itself. Sharing
shows a preview before invoking the host callback; the Desktop demo copies the
confirmed text to the clipboard, not to a network service.

On Android, iOS and the Web the shared Compose screen requires a living host
UI. This module does not ship a mobile process supervisor, relaunch, service
or browser-crash interception. A hard process death cannot be caught and
rendered by that same dead process. Only a process with its own lifetime can
offer the Desktop behavior described above.
