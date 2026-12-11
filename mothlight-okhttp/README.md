# mothlight-okhttp

Observe requests made by OkHttp, including calls from Retrofit on the same client.

**Targets:** Android and JVM 17+.

## Add it

Follow the [repository setup](../README.md#use-from-source), then use the dependency configuration for your host:

```kotlin
// Android app: choose this for debug-only instrumentation.
debugImplementation("io.github.roman-n1.mothlight:mothlight-okhttp:1.0.0-beta.1")
```

```kotlin
// JVM app:
implementation("io.github.roman-n1.mothlight:mothlight-okhttp:1.0.0-beta.1")
```

## Use it

In an Android app, keep the Mothlight import and interceptor wiring in `src/debug`
so the release client does not reference it. Add the interceptor to your existing
client builder and use that client for your requests:

```kotlin
import io.github.mothlight.okhttp.MothlightInterceptor
import okhttp3.OkHttpClient

val client = OkHttpClient.Builder()
    .addInterceptor(MothlightInterceptor(mothlight.network))
    .build()
```

`mothlight` is your app-owned instance. Enable recording and open **HTTP**.
For Retrofit, use `Retrofit.Builder().client(client)`; you do not need a
Mothlight call adapter. Payload inspection is off by default. Captured
metadata is for debugging, not authenticated replay.

Recorded duration ends when the downstream interceptor returns a response,
before Mothlight's optional JSON preview. The bounded preview still reads
synchronously and may wait for body bytes. The recorded duration is not
time to first byte, full body-read time, or total time until the caller returns.

**More:** [Android/Retrofit example](../docs/android.md) · [HTTP inspector and redaction](../docs/http-inspector.md).
