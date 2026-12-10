# mothlight-ktor

Observe an existing Ktor client without changing why or when the app makes requests.

**Targets:** Android, JVM 17+, iOS arm64 / arm64 simulator, JavaScript and Wasm.

## Add it

Follow the [repository setup](../README.md#use-from-source), then add this to `commonMain` or the supported platform source set dependencies:

```kotlin
implementation("io.github.roman-n1.mothlight:mothlight-ktor:1.0.0-beta.1")
```

## Use it

Install the adapter once on the client you actually use. `mothlight` is your
app-owned instance; keep the engine configured as you normally would:

```kotlin
import io.github.mothlight.ktor.installMothlight
import io.ktor.client.HttpClient

val client = HttpClient {
    installMothlight(mothlight.network)
}
```

Enable recording, make a request, then open **HTTP** in the panel. Keep your
normal client lifecycle. Payloads are omitted by default. To inspect an
existing WebSocket handler, opt in to its lifecycle or observe its existing
incoming reads without adding a second reader. Use `sendWithMothlight(frame, capture)`
in place of an existing send to observe its normal return, without retaining its
payload or claiming delivery.

**More:** [HTTP data capture and comparison](../docs/http-inspector.md) · [Ktor WebSocket sessions and frames](../docs/websocket.md).
