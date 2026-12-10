# Inspect Ktor WebSocket activity

Attach the recorder to the reads your app already performs. Mothlight does not open
a socket, install a second reader, send frames on its own, replay frames, or alter the frame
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
protocol overhead). It does not show protocol frames Ktor handles internally,
and is not a TCP or Socket.IO inspector. Recording follows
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

## Observe a default Ktor session

If a quiet connection and a closed one look identical, wrap the handler you
already pass to Ktor, once per connection. Do not switch to a raw session:

```kotlin
import io.github.mothlight.ktor.recordIncomingFrame
import io.github.mothlight.ktor.withMothlightWebSocketSession

client.webSocket(urlString = endpoint) {
    withMothlightWebSocketSession(mothlight, "chat") {
        for (frame in incoming) {
            recordIncomingFrame(frame)
            handle(frame)
        }
    }
}
```

For a one-frame receive, use `incoming.receiveWithMothlight(this)` inside
the observation block instead of the loop recording call. Both paths use
the same host channel; the wrapper does not consume, await, send or close
anything. The frame-only integration above still works without this wrapper.

Open **Sessions** in the WebSocket tab. A handler can appear here even if it
received no data frames. An ID is local to the Mothlight instance; two
connections with the same label receive separate IDs. Retained frames recorded
through the session handle also show that ID. A buffered frame delivered after
Ktor's close observation does not reopen the connection or move it to a new ID.

The session shows entry and the handler outcome (return, cancellation or
failure) separately from the result reported by Ktor's `closeReason`. Ktor
can synthesize a close code. This is not a statement that the peer sent a
particular close frame, and a handler returning is not evidence that the peer
closed. If the result has not arrived or has no code, the panel says so.
Failed handshakes never enter the handler and are not represented. Only the
numeric code is retained; not the close text, endpoint or exception message.

Session, incoming and outgoing histories are bounded separately. Clearing discards all three.
Pausing interrupts incomplete observations; resuming does not recreate a
session that started before the pause or during it. Late events from an
interrupted session do not enter the resumed recording. This affects the
inspector only, not the underlying socket or the host handler.

## Observe an existing outgoing send

Inside a session observation, use `connection.sendWithMothlight(frame, capture)`
in place of `connection.send(frame)`. If you already call `outgoing.send(frame)`,
use `outgoing.sendWithMothlight(frame, capture)` instead. Use just one wrapper per
send. Both helpers delegate once to the original API.

```kotlin
import io.github.mothlight.ktor.sendWithMothlight
import io.github.mothlight.ktor.withMothlightWebSocketSession
import io.ktor.websocket.Frame

client.webSocket(urlString = endpoint) {
    val connection = this
    withMothlightWebSocketSession(mothlight, "chat") {
        connection.sendWithMothlight(Frame.Text("hello"), this)
        // Keep the host's existing receive path here.
    }
}
```

Open **Outgoing** to see text or binary sends whose local call returned normally:
session ID, label, size, kind and observation time. No outgoing payload is read
or retained. The separate feed does not evict incoming frames. Cancelled or
failed calls add no row; absence of a row is not evidence that the peer did
not receive the data. A normal [Ktor send return](https://github.com/ktorio/ktor/blob/3.6.1/ktor-shared/ktor-websockets/common/src/io/ktor/websocket/WebSocketSession.kt)
does not prove delivery, and the helper never flushes or retries.
