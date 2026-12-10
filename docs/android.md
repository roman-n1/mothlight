# Native Android and Retrofit

You can use Mothlight from an Android-only project. Retrofit requires no special
Mothlight converter or call adapter: attach the interceptor to its OkHttp client.
The interceptor module has no Compose dependency.

## Network capture

For a source checkout, follow [repository setup](../README.md#use-from-source).
For debug-only
integration, put Mothlight-specific wiring in `src/debug` and expose an app-owned
interface with a no-op implementation in `src/release`.

```kotlin
// app/build.gradle.kts
// With a source checkout, Gradle resolves these coordinates via composite substitution.
debugImplementation("io.github.roman-n1.mothlight:mothlight-okhttp:1.0.0-beta.1")
debugImplementation("io.github.roman-n1.mothlight:mothlight-android:1.0.0-beta.1")
```

```kotlin
import io.github.mothlight.Mothlight
import io.github.mothlight.okhttp.MothlightInterceptor
import okhttp3.OkHttpClient
import retrofit2.Retrofit

// In src/debug:
val mothlight = Mothlight().apply { setEnabled(true) }
val client = OkHttpClient.Builder()
    .addInterceptor(MothlightInterceptor(mothlight.network))
    .build()
val retrofit = Retrofit.Builder()
    .baseUrl("https://your-api.example/")
    .client(client)
    .build()
```

Use an **application interceptor** (`addInterceptor`). It records the logical call;
individual redirects/retries are not presented as separate network attempts.
Existing Retrofit converters and call adapters remain unchanged. The Mothlight
adapter declares OkHttp **5.5.1**; **4.12** is the baseline declared by
[Retrofit 3.0.0](https://github.com/square/retrofit/releases/tag/3.0.0). To see
which version your app actually resolves, run:

```shell
./gradlew :app:dependencyInsight --configuration debugRuntimeClasspath --dependency com.squareup.okhttp3:okhttp
```

The caller receives its original response body. Request bodies are deliberately
not read or serialized again, including one-shot and duplex uploads. Optional
response capture uses a bounded `peekBody`. Transport errors propagate unchanged;
only the stable `TransportError` category enters the panel.

## Activity or Fragment using Views

```kotlin
import io.github.mothlight.android.createMothlightView

// A ComponentActivity/AppCompatActivity or Fragment view tree owns the lifecycle.
container.addView(createMothlightView(requireContext(), mothlight))
```

The adapter returns a `ComposeView` and disposes its composition with the view-tree
lifecycle. The consuming app does not need composable functions or the Compose
compiler plugin. It does include the Compose runtime transitively.

Java callers can use `MothlightViews.createMothlightView(context, mothlight)`.
Compose apps can use `MothlightPanel` directly and supply their own `MaterialTheme`.

## Application theme

`MothlightPanel`, the memory overlay and grouped custom tools read the surrounding
Material 3 colors, typography and shapes. They do not install an internal theme.
Put the panel inside your application's existing theme, and changes to that theme
propagate while the panel is open.

A View factory creates a separate Compose root; it cannot inherit a Compose theme
from another root or convert an arbitrary XML theme automatically. If your host
has a Compose theme, pass it to both factories from a module with the Compose
compiler plugin:

```kotlin
val panel = createMothlightView(context, mothlight, theme = { content ->
    AppTheme { content() }
})
val overlay = createMemoryOverlayView(context, mothlight, theme = { content ->
    AppTheme { content() }
})
```

`AppTheme` is the host's theme, including its observed light/dark setting. For a
Views-only host, a small Compose integration module can expose these pre-themed
factories; Activities and Fragments still need no composables. Existing callers
without a theme callback use Material 3 colors that follow the system light or dark theme.

## Locale

The panel follows the application's Compose resource environment. English is the
fallback and Russian has a complete resource set. Native sample controls use Android
resources. Configure app languages through the host's locale mechanism; the library
does not change the global application locale.

## Build and shrinking

```shell
./gradlew :sample-android:assembleDebug :sample-android:assembleRelease
```

The native sample has no Compose compiler plugin. Its release build enables R8.
Mothlight uses typed calls and declares no broad keep rules; Retrofit/OkHttp
supply their own consumer rules. The sample is for development and intentionally
includes the panel in both variants to exercise shrinking. Production apps should
keep debug wiring out of release variants.

See [verification](verification.md) for build/device status.

See [minification](minification.md) for the shared consumer rules and automated AAR/R8 verification.
