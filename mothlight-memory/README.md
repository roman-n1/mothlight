# mothlight-memory

Read current-process memory metrics without bringing in Compose.

**Targets:** Android, JVM 17+, iOS arm64 / arm64 simulator, JavaScript and Wasm.

## Add it

Follow the [repository setup](../README.md#use-from-source), then add this to `commonMain` or the supported platform source set dependencies:

```kotlin
implementation("io.github.roman-n1.mothlight:mothlight-memory:1.0.0-beta.1")
```

## Use it

Read a one-off measurement with the active platform implementation:

```kotlin
import io.github.mothlight.memory.PlatformMemorySource

val currentMemory = PlatformMemorySource.read()
```

Run sampling off the UI thread, or collect the cold
`observeMemory(mothlight.memoryOverlay, PlatformMemorySource)` flow in a
host-owned scope. Enable that independent setting with
`mothlight.memoryOverlay.setEnabled(true)`. Each collector owns its own
sampling. Use `FloatingMemoryOverlay` from the Compose module for a visible badge.

Heap usage is not the whole process footprint. Browser JS/Wasm reports
explicitly unavailable metrics; see the platform table before interpreting values.

**More:** [Metric definitions and overlay setup](../docs/memory.md).
