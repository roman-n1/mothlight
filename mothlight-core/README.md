# mothlight-core

Own a single diagnostic recorder in your app without adding a UI or committing to an app architecture.

**Targets:** Android, JVM 17+, iOS arm64 / arm64 simulator, JavaScript and Wasm.

## Add it

Follow the [repository setup](../README.md#use-from-source), then add this to `commonMain` or the supported platform source set dependencies:

```kotlin
implementation("io.github.roman-n1.mothlight:mothlight-core:1.0.0-beta.1")
```

## Use it

Create one instance in your app graph. Recording is off until you enable it in
a development build. This records a synthetic startup message without a panel:

```kotlin
import io.github.mothlight.LogEntry
import io.github.mothlight.LogLevel
import io.github.mothlight.Mothlight

fun createDebugRecorder(): Mothlight {
    val mothlight = Mothlight().apply { setEnabled(true) }
    mothlight.logs.record(LogEntry("diagnostic-1", 0L, LogLevel.INFO, "Startup", "Ready"))
    return mothlight
}
```

In app code use a unique log ID, your clock, a safe tag and a message you have
already scrubbed. Records stay in bounded instance-owned buffers. Call
`setEnabled(false)` to stop enabled capture and `clear()` to discard the built-in
recordings. A host-owned operation timeline has its own lifecycle.

For HTTP use `network.captureSnapshot` to read retained rows and their
`interrupted` IDs together. These rows were still in progress when recording
paused; their final outcome was not observed. The legacy `network.transactions`
feed omits interrupted rows rather than treating them as live waits. Incident
reports represent interrupted outcomes as unavailable in the existing format.

**More:** [Log inspector](../docs/log-inspector.md) · [Operation timeline](../docs/operation-timeline.md) · [Incident reports](../docs/incident-reports.md).
