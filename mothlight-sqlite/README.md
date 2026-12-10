# mothlight-sqlite

Trace execution through an existing AndroidX SQLite driver or attach a read-only table source.

**Targets:** Android, JVM 17+, iOS arm64 / arm64 simulator.

## Add it

Follow the [repository setup](../README.md#use-from-source), then add this to a source set targeting Android, JVM or iOS's dependencies:

```kotlin
implementation("io.github.roman-n1.mothlight:mothlight-sqlite:1.0.0-beta.1")
```

## Use it

Wrap the driver used by your app:

```kotlin
import io.github.mothlight.sqlite.TracingSQLiteDriver

val tracedDriver = TracingSQLiteDriver(
    appDriver, mothlight.sql, { mothlight.enabled.value },
)
```

Use `tracedDriver` where your app supplied `appDriver` (for example,
`RoomDatabase.Builder.setDriver(tracedDriver)`). Enable recording and open
**SQL**. Bound arguments are not copied; SQL text can still contain the
literals your app puts into statements, so parameterize sensitive values.
The wrapper does not own your database lifecycle.

To browse instead of tracing, use `SQLiteDatabaseSource` with your own
`SqlReadExecutor` and invalidation flow; the executor owns connection lifetime.

**More:** [Database browsing, query plans and SQL tracing](../docs/database.md) · [Library contracts](../docs/stability.md).
