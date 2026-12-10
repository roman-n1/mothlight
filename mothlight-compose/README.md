# mothlight-compose

Embed the Material 3 inspection panel in a Compose app and register only the extra tools you need.

**Targets:** Android, JVM 17+, iOS arm64 / arm64 simulator, JavaScript and Wasm.

## Add it

Follow the [repository setup](../README.md#use-from-source), then add this to `commonMain` or the supported platform source set dependencies:

```kotlin
implementation("io.github.roman-n1.mothlight:mothlight-compose:1.0.0-beta.1")
```

## Use it

Pass the same app-owned instance to the panel and to your instrumented sources:

```kotlin
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import io.github.mothlight.Mothlight
import io.github.mothlight.compose.MothlightPanel

@Composable
fun DebugScreen(mothlight: Mothlight) {
    MaterialTheme { MothlightPanel(mothlight) }
}
```

Use the panel switch or `mothlight.setEnabled(true)` to start recording. Use
`mothlightTools(mothlight) { tool(...) }` to add app-owned sources. Only the
selected tab is composed. Closing the panel stops UI collection, not the
app-owned recorders; disable those separately if needed.

**More:** [Custom tabs and tool groups](../docs/custom-tools.md) · [Memory overlay](../docs/memory.md) · [Incident reports](../docs/incident-reports.md).
