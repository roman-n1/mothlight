# mothlight-android

Mount the Mothlight panel in an Android Activity or Fragment that uses Views.

**Targets:** Android API 23+; the host does not need Compose source or the Compose compiler plugin.

## Add it

Follow the [repository setup](../README.md#use-from-source), then add this to the Android app module's dependencies:

```kotlin
implementation("io.github.roman-n1.mothlight:mothlight-android:1.0.0-beta.1")
```

## Use it

In an Activity with a view-tree lifecycle owner, create the view in
`onCreate` after calling `super.onCreate`. Here `mothlight` is the same enabled
instance used by your instrumentation:

```kotlin
import io.github.mothlight.android.createMothlightView

// In your Activity:
setContentView(createMothlightView(this, mothlight))
```

In a Fragment, add the view to the Fragment's own view hierarchy. The panel
composition follows the view-tree lifecycle. Pass custom `tools` when needed
and use `createFloatingMemoryOverlayView` only if you want a separate overlay.

**More:** [Native Android setup and theming](../docs/android.md) · [Memory measurements](../docs/memory.md) · [Android shrinker rules](../docs/minification.md).
