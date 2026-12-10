# mothlight-room3

Browse an explicitly attached app-owned `androidx.room3` 3.0.3 database.

**Targets:** Android, JVM 17+, iOS arm64 / arm64 simulator.

## Add it

Follow the [repository setup](../README.md#use-from-source), then add this to a source set targeting Android, JVM or iOS's dependencies:

```kotlin
implementation("io.github.roman-n1.mothlight:mothlight-room3:1.0.0-beta.1")
```

## Use it

Use the existing Room database built with `setDriver`. With
[`mothlight-compose`](../mothlight-compose/README.md), pass it to the database tool:

```kotlin
import io.github.mothlight.room3.RoomDatabaseSource
import io.github.mothlight.compose.databaseTool
import io.github.mothlight.compose.mothlightTools

val tools = mothlightTools(mothlight) {
    tool(databaseTool(RoomDatabaseSource(database)))
}
```

Pass `tools` to `MothlightPanel` or Android's `createMothlightView`, then open
**Database**. The inspector reads the same app-owned database without closing
it. Extra SQLite tables can be browsed, but writes to them alone do not trigger
Room refresh. To count DAO Flow collections, explicitly wrap the DAO stream
with `mothlight.roomSubscriptions.observe("ItemDao.observeItems", dao.observeItems())`.
This does not collect the stream on its own or retain emitted values.

**More:** [Database setup and SQLite scope](../docs/database.md) · [Flow and Rx subscription diagnostics](../docs/room-subscriptions.md).
