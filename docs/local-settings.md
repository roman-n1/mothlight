# Inspect local settings

Register the Local settings tool with one app-owned settings store. It shows
which keys actually exist in the store, not defaults returned by application
getters. Search by key and use **Refresh** to reread the same store. Mothlight
provides no settings writer, background polling, history, sharing or export.

## Android SharedPreferences

```kotlin
val source = sharedPreferencesSource(
    preferences = context.getSharedPreferences("reader-settings", Context.MODE_PRIVATE),
    visibleValues = setOf("compact_mode", "text_size"),
)
val tools = mothlightTools(mothlight) { tool(localSettingsTool(source)) }
```

In the Android sample, **Cycle demo setting** changes only its own
`compact_mode` key: **unset → stored false → stored true → unset**. After
each press, choose **Refresh** in **Local settings** to see the current
snapshot. This works from a previously used profile too; no need to clear app
data. The app reads `false` both when the key is absent and when `false` was
explicitly stored. The inspector shows no row in the first case and a Boolean
`false` row in the second.

The demo button belongs to the host app. The inspector never writes settings;
it reads Android's current SharedPreferences snapshot, not the XML on disk.
An `apply()` update can be visible before it is durable. The Android emulator
test exercises the adapter against a real, separate preference store.

## Kotlin Multiplatform

Read from the store your app already uses. For example, if your host has
Preferences DataStore (no DataStore dependency in Mothlight):

```kotlin
import kotlinx.coroutines.flow.first

val source = LocalSettingsSource(visibleValues = setOf("compact_mode")) {
    dataStore.data.first().asMap().mapKeys { (key, _) -> key.name }
}
val tools = mothlightTools(mothlight) { tool(localSettingsTool(source)) }
```

This recipe performs a normal DataStore read when the tab opens or is
refreshed. That read can trigger migrations or corruption recovery configured
by your app. It is not a passive view of the pre-migration store.

If opening the inspector must not initiate storage access, supply a snapshot
the host has already read. Until one is available, show the source as
unavailable rather than treating the store as empty.

For another platform store, supply its own read-only snapshot on an
appropriate dispatcher. Use app-owned stores with static, non-sensitive
key names: the tool does not discover files, scan all defaults or read
credential stores. It shows up to 128 bounded key names and types. Values
are hidden by default. Allowlist only known non-sensitive scalar values;
known secret keys stay hidden even if allowlisted. Collection values are
never expanded or stringified.
