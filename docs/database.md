# Database and SQL tools

## Room 2 and Room 3

Add `mothlight-room` for `androidx.room` 2.8.5, or `mothlight-room3` for
`androidx.room3` 3.0.3. Each module targets Android, JVM and iOS. Neither is
required for HTTP, logs or a custom database source. Room dependencies
remain outside `mothlight-core` and `mothlight-compose`.

Use a database built with `setDriver`, then attach that same app-owned instance:

```kotlin
import io.github.mothlight.room.RoomDatabaseSource // or .room3.RoomDatabaseSource
import io.github.mothlight.sqlite.TracingSQLiteDriver
import io.github.mothlight.compose.databaseTool

val driver = TracingSQLiteDriver(
    BundledSQLiteDriver(), mothlight.sql, { mothlight.enabled.value },
)
val database = /* your existing Room builder */
    .setDriver(driver)
    .build()
val source = RoomDatabaseSource(database)
val tools = MothlightTools(defaultMothlightTools(mothlight).entries + databaseTool(source))
```

Pass `tools` to `MothlightPanel` or Android's `createMothlightView`. A native
Android host does not need Compose source or the Compose compiler plugin.
Remember the tools in Compose. To attach multiple databases, give each tool a
unique ID, for example `databaseTool(cache, id = "cache-database")`.

The Room adapters use reader connections and InvalidationTracker. All discovered
tables are browsable, including tables outside Room's entity model. For a tracked
table, the Data page refreshes only when Room reports a change to that table, not
on a write to an unrelated table. Table-list and schema observation are unchanged.
A write to an untracked table alone does not trigger a refresh. Use **Refresh
current page** to reread the same table and offset, including after a read error.
No polling, global registry or retained collector is created. Switching away or
removing the panel cancels observation.
The host closes its database when appropriate; Mothlight never closes it.
Errors produce a localized unavailable state rather than a silent frozen view.
Legacy Room databases built with SupportSQLiteOpenHelper rather than setDriver
are not supported by these adapters.

The browser has a searchable table picker and a grid with a fixed header.
Select a row to read and copy its full captured cells, including columns past
the first 32 shown in the grid. The row detail keeps the column names and
values from when you opened it, even as the grid updates. Close and reopen
a row to inspect the current capture. The grid reads pages
(50 rows by default, capped at 200). Identifiers must match discovered tables and are quoted. Paging orders by
all columns for stable ordering in an unchanged table; inserts/deletes can shift
offsets. The Room 2 and Room 3 adapters read the catalog, count and rows inside
one deferred reader transaction for each page. This snapshot does not span
different pages. With the generic SQLite adapter, count and rows are separate
reads unless the host supplies its own consistent read scope.
There is no arbitrary SQL execution or mutation API in the browser.

NULL is preserved; BLOB bytes are not retained. Cell text is capped and known
sensitive column names are masked through `Redactor`. Supply additional sensitive
keys for your schema. This is not general-purpose anonymization: non-sensitive
columns can still contain private application data.

## Compare row changes

On **Data**, the first read establishes a baseline for the current table and
page. On subsequent invalidations or a manual refresh, the inspector compares captured cells by
primary key, including composite keys. Changed cells are highlighted in the
grid. **Changes** shows the latest non-empty batch with old and new values,
as well as rows that appeared or left the page. Other invalidations with no
visible differences preserve that batch.

The inspector reads key metadata again on manual refresh or when the visible
column layout changes. A different layout or primary key starts a fresh
comparison baseline rather than matching rows across the change. Invalidation
alone doesn't detect key changes that leave the column layout unchanged.

The comparison covers the current page and resets when you change table or
page, open Schema or leave the inspector. Room may combine writes into one
invalidation. Rows can cross page boundaries, so appearing and leaving describe
page membership. Unavailable schema or ambiguous keys still allow page refresh,
but without matching rows. Masked values, omitted BLOB bytes and text beyond the capture limit
cannot be compared.

## Column schema

Select a table, then **Schema** to inspect column names, declared types, the
declared NOT NULL flag, primary-key positions and hidden/generated column kinds.
Room 2, Room 3 and SQLite sources provide this metadata without extra setup.
The view follows the source invalidations while visible and stops collecting
when switching back to Data or leaving the tool.

`DatabaseSource.schema(table)` is an optional capability with a default
`DatabaseSchema.Unsupported` result, so existing custom sources need no changes.
Implement it to return `DatabaseSchema.Available` for custom backends;
`DatabaseBrowser.schema(table)` observes it using the same cold changes flow.

SQLite uses a generated read of `pragma_table_xinfo`, validates the table against
discovered names and escapes its argument. It returns at most 512 columns and
explicitly marks truncation. Defaults and generation expressions are never
selected; schema reads carry the panel marker to exclude them from SQL traces.
Types are SQLite declarations, not inferred types of stored values. NOT NULL is
the declared flag; a primary key does not necessarily set that flag in SQLite.
See [SQLite PRAGMA documentation](https://www.sqlite.org/pragma.html#pragma_table_xinfo).
### Indexes and foreign keys

From **Schema**, open **Indexes** or **Foreign keys**. Indexes show their
origin, uniqueness, whether they only cover part of the table, and their
ordered key terms. An expression is labeled without capturing its SQL.
Foreign keys show the referenced table, ordered column pairs and declared
update/delete actions. An omitted target column is shown as an implicit
primary key; Mothlight does not guess which column SQLite will use.

SQLite, Room 2 and Room 3 provide the metadata through generated, bounded
read-only queries. Truncation is explicit. The view does not collect index
predicates, creation SQL, default values or row data, and does not say
whether foreign key enforcement is enabled on the app's connection.
Custom sources can implement `DatabaseSource.structure(table)`; otherwise
the new sections display that metadata is unavailable. See [SQLite's PRAGMA
reference](https://www.sqlite.org/pragma.html#pragma_index_list).

## Current lookup plan

Choose a table and **Query plan**, pick a column, and select **Show current plan**.
SQLite and both Room adapters explain a generated lookup on the selected database:
`SELECT 1 FROM main.<table> WHERE <table>.<column> = ? LIMIT 1`. The placeholder is
unbound. The inspector does not run the lookup, read row values, replay an app
query, or claim which plan a historical statement used. This is not a timing
measurement: SQLite's [plan descriptions](https://sqlite.org/eqp.html) depend on
its current schema and version. Mothlight shows bounded descriptions in SQLite's
order and keeps this diagnostic out of the SQL trace.

Custom database sources can opt in with `DatabaseLookupPlanner`: this is a
separate capability, not a requirement for implementing `DatabaseSource`.

## SQL trace

Wrap an AndroidX SQLiteDriver with `TracingSQLiteDriver` before giving it to
Room or another SQLite consumer. No reflection or host keep rules are needed by
the wrapper. Room's normal generated implementation rules still apply.

The trace reports each stepped statement execution at reset/close, including
reused prepared statements, errors, execution count and total/last duration.
Duration is statement lifetime from prepare/reset to reset/close, **not CPU time**.
A long-lived open statement has no completed event yet. Bind arguments are never
captured. SQL itself can contain literal values: use prepared parameters and
avoid sensitive literals when enabling diagnostics. Connection/prepare failures
before a statement exists are not recorded. Errors from step, reset or close
still reach the caller. A reset that repeats a step error records one failed
execution, not two. A trace describes the attempted statement, not a commit.
Clearing SQL history also discards pending observations from before the clear.
It does not cancel statements; an execution timed from a subsequent reset can
appear in the fresh history.

Pausing recording in the panel or with `mothlight.setEnabled(false)` keeps
existing SQL history and totals. A pending observation from before or during
the pause is not published after recording resumes. This does not cancel SQL;
an execution timed from a reset after resuming can be recorded again.

The event feed and distinct-query statistics have independent bounds. Totals
survive event eviction until their query is evicted or history is cleared.
Mothlight's own reads carry a marker and are excluded. Repeated SQL is observable;
it is not proof of a Flow subscription. The original app's timing-based
subscription heuristic is deliberately not presented as a fact.

## Custom databases

Implement `DatabaseSource` with `tables`, bounded `page`, and cold `changes`.
`changes` must emit an initial signal after registering observation, followed by
invalidations. It must release listeners on cancellation. Return sanitized cells.
`DatabaseBrowser` refreshes on those signals without starting a background scope.

For an AndroidX SQLite connection, `SQLiteDatabaseSource` takes a `SqlReadExecutor`
and an invalidation-flow factory. The executor owns dispatching and connection
lifetime. Use `readResult` on the statement to cap results and omit blobs.

## Scope

The common contracts and UI also compile for JS/Wasm. Room and synchronous
SQLite adapters in this tranche target Android/JVM/iOS; web hosts can implement
DatabaseSource. Runtime browser/database and physical-device smoke remain separate
from compilation and host tests.
