# Inspect local settings

Register the Local settings tool with one app-owned settings store. It shows
which keys actually exist in the store, not defaults returned by application
getters. Search by key and use **Refresh** to reread the same store. No write,
background polling, history, sharing or data export.

## Android SharedPreferences

```kotlin
val source = sharedPreferencesSource(
    preferences = context.getSharedPreferences("reader-settings", Context.MODE_PRIVATE),
    visibleValues = setOf("compact_mode", "text_size"),
)
val tools = mothlightTools(mothlight) { tool(localSettingsTool(source)) }
```

The sample Android app has **Toggle demo setting**. Before pressing it the
key is absent, even though its application default is false. Press the
button and refresh the Local settings tab to see the stored value. The
inspector reads Android's current SharedPreferences snapshot, not the XML on
disk; an `apply()` update can be visible before it is durable.

## Kotlin Multiplatform

Pass an explicit snapshot from the store your app already uses. For example,
if your host has Preferences DataStore (no DataStore dependency in Mothlight):

```kotlin
import kotlinx.coroutines.flow.first

val source = LocalSettingsSource(visibleValues = setOf("compact_mode")) {
    dataStore.data.first().asMap().mapKeys { (key, _) -> key.name }
}
val tools = mothlightTools(mothlight) { tool(localSettingsTool(source)) }
```

For another platform store, supply its own read-only snapshot on an
appropriate dispatcher. Use app-owned stores with static, non-sensitive
key names: the tool does not discover files, scan all defaults or read
credential stores. It shows up to 128 bounded key names and types. Values
are hidden by default. Allowlist only known non-sensitive scalar values;
known secret keys stay hidden even if allowlisted. Collection values are
never expanded or stringified.
