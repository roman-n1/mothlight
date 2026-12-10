# Operation timeline

Use the optional **Operations** tool to answer “which step of this action
actually happened?” It does not depend on ViewModel, Actron, MVI, Decompose,
a state container, an HTTP client or a database adapter. It does not intercept
calls or infer that nearby events belong together.

Create one diagnostic timeline in the host, register its tool, and start an
explicit handle wherever the application starts the operation. Pass that handle
only to code participating in that operation:

```kotlin
val timeline = OperationTimeline()
val tools = mothlightTools(mothlight) { tool(operationTimelineTool(timeline)) }

// This is ordinary host code; the same calls work from a callback or coroutine.
suspend fun refreshCatalog() {
    val operation = timeline.begin("Refresh catalog")
    try {
        operation.step("HTTP request", OperationStepOutcome.Started)
        val catalog = fetchCatalog()
        operation.step("HTTP request", OperationStepOutcome.Succeeded)
        cacheCatalog(catalog)
        operation.step("Cache write", OperationStepOutcome.Succeeded)
        operation.succeed()
    } catch (cancelled: CancellationException) {
        operation.cancel()
        throw cancelled
    } catch (failure: Exception) {
        operation.fail()
        throw failure
    }
}
```

Record what actually happened: if the host deliberately skips a cache write or
keeps cached results after an error, add that milestone explicitly. Do not infer
a UI render merely because a repository returned a value. The UI can mark the
result it actually observed if the host passes it the same handle. Timings are
monotonic elapsed offsets from the operation start. They are not network
timings, CPU usage or a separately measured duration for each step.

Two overlapping operations with identical names receive different IDs. One
can record a failed fetch and skipped cache write while the other completes a
write, without mixing their steps. This is the intended diagnostic workflow,
not a global timeline of private app data.

Supply static diagnostic labels only, not URL parameters, log bodies, row
values, exception messages or actual screen state. Inputs are bounded. Older
operations and steps fall out of the retained history; the tool labels omitted
steps. Nothing is collected automatically, persisted or sent. Include and call
the tool only in builds where you want these diagnostics.

## Set an expected duration

Leave `begin("Refresh catalog")` as-is for untimed diagnostics, or set a finite,
positive expectation when starting an operation:

```kotlin
import kotlin.time.Duration.Companion.seconds

val operation = timeline.begin("Refresh catalog", expectedDuration = 2.seconds)
```

A visible running operation changes from an expected-duration label to a
still-running warning when monotonic elapsed time reaches the budget, even if
no further milestones arrive. It disappears when the operation completes.
The budget does not time out, cancel, or change the result of the work, and
does not add events or change exported reports. The panel only waits for an
active budget while observing it. `timeBudget(id)` reads the current state
without scheduling anything.

## Compare a failed run with a successful one

For steps worth comparing, supply stable keys in the host. For example, record
one `fetch.result` checkpoint in either outcome:

```kotlin
// Declare once during setup, outside the code performing the operation.
private val fetchResult = OperationStepKey.Checkpoint("fetch.result")

// Successful run:
operation.checkpoint(fetchResult, "Catalog received", OperationStepOutcome.Succeeded)
// Failed run, at the same logical checkpoint:
operation.checkpoint(fetchResult, "HTTP timed out", OperationStepOutcome.Failed)
```

Open the failed operation, choose **Compare with a successful run**, and
select the baseline. The comparison pairs only explicitly keyed checkpoints
that occur exactly once in each retained run. It lists changed outcomes in the
successful run's recorded order and highlights the first visible difference.
Runs, labels, and timing are never automatically associated. If a checkpoint
is not paired, Mothlight does not claim that it did not run. Earlier steps
may have dropped out of the retained history, and the first visible difference
is not necessarily the root cause.

Use a separate key for each phase or attempt, such as `fetch.attempt-2.result`.
Keys accept 1–80 ASCII letters, digits, or `._:-`. Invalid keys are rejected
when declared, not when a checkpoint is recorded. Do not include sensitive
or runtime data. Existing `step` calls still appear in the timeline but
do not participate. Checkpoint keys are not included in exported reports.

## Share one operation

Pass a host share action if users should be able to export a report:

```kotlin
tool(operationTimelineTool(timeline, onShare = { reviewedJson ->
    // Open the app's share chooser or save a user-selected file.
    shareReviewedJson(reviewedJson)
}))
```

Open an operation and choose **Review operation report**. The report contains
only its current snapshot: local ID, result, elapsed offsets, recent steps
and the number omitted. Labels are excluded by default. If users explicitly
include them, they can review the exact text before sharing. Timelines may
contain developer-provided labels and the tool does not guarantee their
redaction. The preview stays frozen if the operation continues in the
background; reopening it collects a new snapshot. Cancel shares nothing.

The application owns the destination. Mothlight does not send, persist, export
nearby log lines, record wall-clock timestamps, or link other operations by
timing.

The panel's built-in recording and clear controls do not affect host-owned
Operations. Use **Clear operation history** on the Operations list to discard
its retained history. Handles for discarded operations cannot restore their
rows, and new operations can still be recorded. Clearing does not delete
saved logs or previously exported files.
