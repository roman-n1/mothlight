# Memory usage overlay

For objects retained after a heap analysis, see the optional
[Memory leaks viewer](../mothlight-leaks/README.md). This overlay shows usage,
not retention paths.

The panel's **Show memory usage** switch belongs to `mothlight.memoryOverlay`.
It starts off, is independent of event recording, and is not reset by `clear()`.
Each Mothlight instance owns its setting. No global registry or architecture
framework is involved.

Place the floating overlay once at the application boundary, above the host
navigation. It stays in the same corner when screens change or the debug panel
closes; it is not an operating-system window.

```kotlin
Box(Modifier.fillMaxSize()) {
    AppContent()
    FloatingMemoryOverlay(mothlight)
}
```

Import `io.github.mothlight.compose.FloatingMemoryOverlay`. The badge starts
in the lower right, follows a drag within the available host bounds, then snaps
to the closest corner. It avoids safe-drawing insets and can take explicit
window insets from a host that already handles them. Only the badge captures
drag gestures; the rest of the overlay does not handle pointer input. Mount
one instance per host window. Corner placement survives screen changes and
turning the widget off and back on while this root is mounted.

The badge prefers a measured process footprint or resident memory, where
available. When only a heap reading is available, the label explicitly says
**Heap** rather than presenting it as total application memory. A reading
starts immediately when enabled, updates once a second, and stops when the
overlay is disabled or removed. No history is retained.

For a native Android Views application, add
`createFloatingMemoryOverlayView(context, mothlight)` as the last match-parent
child of a bounded root `FrameLayout`. Both this helper and the fixed
`createMemoryOverlayView` need a view-tree lifecycle owner. They dispose
the composition on detach. No Compose plugin is required by the using app.
The existing fixed `MemoryUsageOverlay` is still available for custom position
or for displaying several metrics separately.

## Persistence

The default setting lives only for the Mothlight instance's lifetime. To restore
it across launches, pass a `MemoryOverlayStore` to the constructor:

```kotlin
val mothlight = Mothlight(memoryOverlayStore = object : MemoryOverlayStore {
    override fun read() = preferences.getBoolean("mothlight.memory", false)
    override fun write(enabled: Boolean) {
        preferences.edit().putBoolean("mothlight.memory", enabled).apply()
    }
})
```

The example uses Android SharedPreferences. Other platforms can supply their own
store. Store access is synchronous; use fast cached preferences and own any
asynchronous persistence in the host. Programmatic control uses
`mothlight.memoryOverlay.setEnabled(true)`.

## What the numbers mean

| Platform | Available metrics |
| --- | --- |
| Android | Current-process RSS from `/proc/self/status` when readable; ART heap used/limit; allocated native heap |
| JVM | Managed heap used/limit; JVM non-heap (metaspace/code cache, not all native allocations) |
| JVM on Linux | Additionally current-process resident memory from `/proc/self/status` |
| JVM on Windows | Heap and non-heap; process working set requires a host adapter |
| JVM on macOS | Heap and non-heap; no built-in process footprint reader |
| iOS | Current-process physical footprint via Mach; no invented JVM heap or limit |
| JS / Wasm | Explicit unavailable message; no portable process-memory API used |

RSS is the Linux kernel’s approximate resident set for the current process; it
includes resident shared mappings and is not PSS or total device memory. If the
Android process cannot read valid RSS, this metric is absent. See the [Linux
kernel’s procfs documentation](https://www.kernel.org/doc/html/latest/filesystems/proc.html).

Heap, native/non-heap and process metrics overlap or measure different things.
They are displayed separately and **must not be added**. Child/helper processes
are excluded. Heap limits are runtime limits, not the machine's RAM. Native
allocations are not constrained by that heap limit.

Values use binary MiB/GiB. The background changes strictly above 60% and 80% of
the heap limit. These are visual heap-usage thresholds, not OS memory-pressure
notifications or leak detection. Unknown metrics stay absent; a failed read
clears the previous sample and a later tick can recover. Cancellation propagates.

The source (`MemorySource`) and dispatcher can be supplied to the Compose overlay.
Headless consumers may use the `mothlight-memory` module and collect
`observeMemory(settings, source)` with their own scope. Each collector owns its
polling; mount one overlay per host window to avoid duplicate reads.

## Platform dependencies

The module has no JNA dependency or reflective native binding. Android calls are
direct. The iOS Mach reader is built through cinterop; it calls a system API and
ships no third-party native binary. On JVM 17, Windows process working set is
unavailable without a native host adapter; virtual committed memory is never
substituted for physical resident memory. JVM heap and non-heap still work.

A host can use the existing typed `MemorySource` interface to combine standard
JVM metrics with a native process reading:

```kotlin
fun withNativeResidentReader(readResidentBytes: () -> MemoryReading): MemorySource = MemorySource {
    PlatformMemorySource.read().copy(
        processBytes = readResidentBytes(),
        processKind = ProcessMemoryKind.RESIDENT,
    )
}
```

`MemoryReading.Bytes(value)` represents a non-negative measurement, including zero.
Return `MemoryReading.Unavailable` when the host cannot measure a value.
`MemoryReading.bytes(rawValue)` normalizes negative platform readings to unavailable.

Pass that source to `MemoryUsageOverlay` or `createMemoryOverlayView`. The callback
must use the host's typed native bridge; Mothlight does not load a DLL or start a
shell process on every sample. See [minification](minification.md) for packaged
consumer rules and their verification.
