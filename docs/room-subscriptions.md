# Room subscription diagnostics

Use **Room subscriptions** to see which instrumented DAO streams actually have a
collector, how many values each collector has seen, and how observations end.
The **SQL** tool still shows individual executions, including one-shot reads and
queries run internally by Room. An SQL execution alone is not evidence of a
subscription, and this panel does not try to link subscriptions to SQL statements.

## Kotlin Flow (Room 2 and 3)

Wrap the DAO result where the shared collection starts. A typical list-valued
query can be used unchanged by its callers:

```kotlin
val items = mothlight.roomSubscriptions
    .observe("ItemDao.observeItems", dao.observeItems())
    .stateIn(screenScope, SharingStarted.WhileSubscribed(), emptyList())
```

Observing before `stateIn` measures the single upstream Room collection, not
the separate UI collectors of the resulting state. Wrapping or opening the panel
does not start a collection. When several callers collect the same wrapped cold
Flow directly, each gets its own record. The Kotlin wrapper accepts non-null
values; if a single-row DAO exposes a nullable value, map it to the app's
explicit absent/present state before wrapping to count both kinds of result.

## RxJava Observable and Flowable (Android/JVM)

Add the optional `mothlight-rxjava2` or `mothlight-rxjava3` adapter from the
same Mothlight build. Import the extension from
`io.github.mothlight.rxjava2` or `io.github.mothlight.rxjava3`, respectively:

```kotlin
val items = dao.observeItems()
    .observeRoomSubscription(mothlight, "ItemDao.observeItems")
```

Apply the extension before sharing the stream to observe the DAO subscription,
not each subscriber to the shared stream. The adapter does not request extra
values, add buffering, or change schedulers. No adapter is installed for
`Single`, `Maybe` or `Completable`; these are one-shot operations.

## Add the panel

Register the tool in the same scope where you configure Mothlight. The default
tool set is unchanged.

```kotlin
import io.github.mothlight.compose.mothlightTools
import io.github.mothlight.compose.roomSubscriptionsTool

val tools = mothlightTools(mothlight) {
    tool(roomSubscriptionsTool(mothlight))
}
```

Pass `tools` to `MothlightPanel` and switch recording through
`mothlight.setEnabled(true)` or the panel. The desktop demo instruments its
Room 3 articles, publications and bookmarks collections.

## Reading the results

- A value is counted as it crosses the wrapper toward the consumer. It is not a
  row count, an invalidation count, or a count of SQL executions.
- **Burst observed** means at least five values crossed one wrapper within
  any one-second monotonic window. The marker stays on that retained row even
  after the stream slows or ends; it does not report a live rate or prove
  redundant work. A synchronous first load can legitimately produce a burst.
- **Active with this label** counts the retained active rows with the same
  displayed label, across Flow and RxJava. The hint disappears when only one
  remains. It can reveal overlapping collectors, but does not prove a leak:
  independent screens may intentionally observe the same DAO.
- Flow distinguishes normal completion, cancellation (including short-circuit
  operators such as `first`), source failure, and collector failure. Rx records
  completion, source error, and disposal/cancellation signalled at the adapter.
  The source and consumer receive the same signals; the recorder does not retry,
  catch-and-swallow errors, or stop subscriptions.
- Pausing recording ends observation without cancelling app subscriptions.
  Resuming observes only new subscriptions. An observation admitted before a pause
  or clear cannot appear in the fresh history, even if its wrapper was still
  starting. Clearing or evicting a record never causes a still-running subscription
  to reappear. The list is bounded and isn't a complete inventory of live Room observers.
- The recorder retains a static label (up to 120 characters), local ID, transport,
  status, emission count, and a bounded burst marker. No emission times are
  exported. Use a constant label such as the DAO method name:
  results, values bound to SQL, exceptions, and exception messages are not
  captured, but the label itself is deliberately displayed as supplied.
