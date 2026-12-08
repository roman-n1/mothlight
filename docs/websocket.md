# Inspect incoming Ktor WebSocket frames

Attach the recorder to the reads your app already performs. Mothlight does not open
a socket, install a second reader, send or replay frames, or alter the frame
returned to your application. Keep one `Mothlight` per application graph and use
static, non-sensitive session labels to identify the connections in the panel.

Replace a call to `incoming.receive()` in your existing
[Ktor WebSocket client](https://ktor.io/docs/client-websockets.html) with:

```kotlin
import io.github.mothlight.ktor.receiveWithMothlight

val frame = incoming.receiveWithMothlight(mothlight, "chat")
```

For an existing loop, keep its original close and cancellation behavior and add
the recording call after each receive, instead of wrapping the channel:

```kotlin
import io.github.mothlight.ktor.recordIncomingFrame

for (frame in incoming) {
    mothlight.recordIncomingFrame("chat", frame)
    handle(frame)
}
```

Register the optional tool alongside the rest of your panel tools:

```kotlin
val tools = mothlightTools(mothlight) {
    tool(webSocketTool(mothlight))
}
```

The WebSocket tab shows a bounded list of incoming frames delivered to the app,
with observed sequence, timestamp, kind, session label and data size (without
protocol overhead). It does not show outbound traffic or protocol frames Ktor
handles internally, and is not a TCP or Socket.IO inspector. Recording follows
the panel's existing recording switch. Closing the panel does not close
the host's connection.

By default the recorder neither decodes nor retains a payload. To inspect JSON,
enable `Redactor(captureJsonBodies = true)` on the Mothlight instance **and** pass
`captureJsonPreview = true` at the observation site. Only valid, bounded text
frames marked final can yield a preview. The limit is the smaller of the configured
redactor limit and 8 KiB. The recorder does not assemble fragments.
The existing JSON redactor masks configured keys before any preview is stored;
binary, arbitrary text, malformed and oversized data are never retained. Do not
enable previews if unmasked JSON fields might contain sensitive data.
