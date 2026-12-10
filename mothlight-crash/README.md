# mothlight-crash

Show a host-owned failure report in a Compose UI that can still render.

**Targets:** Android, JVM 17+, iOS arm64 / arm64 simulator, JavaScript and Wasm.

## Add it

Follow the [repository setup](../README.md#use-from-source), then add this to `commonMain` or the supported platform source set dependencies:

```kotlin
implementation("io.github.roman-n1.mothlight:mothlight-crash:1.0.0-beta.1")
```

## Use it

Opt in to the separate module, then call this from an existing composable
after your host has safely handled a failure:

```kotlin
import io.github.mothlight.crash.CrashKind
import io.github.mothlight.crash.CrashReport
import io.github.mothlight.crash.MothlightCrashScreen

MothlightCrashScreen(
    report = CrashReport(CrashKind.Recovered, occurredAtMillis, "catalog-load"),
    onShare = ::shareApprovedReport,
    onContinue = ::dismissCrashScreen,
)
```

Supply the event time in epoch milliseconds and your own callbacks. Sharing
requires preview and confirmation. Use a constant category, not an exception
message. The module does not install a crash handler or render in a dead
process. On Android 11+, the host may retrieve bounded previous-exit metadata
from a new running process; on Desktop, run `./gradlew :sample-crash-desktop:run`
for the separate supervisor demonstration.

**More:** [Customize the crash screen or inspect an Android exit](../docs/crash-screen.md).
