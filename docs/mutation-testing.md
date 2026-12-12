# Mutation testing

A pull request should not introduce surviving non-equivalent mutations on JVM
logic. The required `jvm-android` check reports and blocks any survivor, uncovered
mutant, timeout, or unexpected status on changed lines. It also fails on a
missing report or a changed JVM source file absent from the report. An unchanged
legacy survivor in a modified file remains visible in HTML/XML, but does not
block that change. Improve those separately, a component at a time.

The runner compiles the changed modules, matches each source to JVM classes by
their package and compiled `SourceFile` attribute, and uses those exact classes
as PIT targets. It still runs the owning module's unit tests, including tests
whose names do not resemble the changed class. PIT may generate mutations on
older lines of those classes; only changed-line outcomes gate the PR.

```sh
python3 scripts/mutation_diff.py --base origin/main --plan
python3 scripts/mutation_diff.py --base origin/main
python3 scripts/mutation_diff.py --full-component reports
python3 scripts/mutation_diff.py --full-component settings
python3 scripts/mutation_diff.py --full-component sql-trace
python3 scripts/mutation_diff.py --full-component live-operations
python3 scripts/mutation_diff.py --full-component http-recorder
python3 scripts/mutation_diff.py --full-component room-subscriptions
python3 scripts/mutation_diff.py --full-component websocket-trace
python3 scripts/mutation_diff.py --full-component websocket-lifecycle
```

Run on the commit to check, with a clean checkout and full Git history. The
first command lists the source scope; the second runs the module JVM tests and
PIT. See `<module>/build/reports/pitest-diff/index.html`, or the CI test-results
artifact. The diff uses the merge base and marks post-change lines. For a pure
deletion within a file it checks the adjacent surviving lines; removed files
can only be checked for regression by the ordinary tests. Reports are fresh,
with separate directories from full-component reports.

PIT measures Kotlin compiled for JVM (including shared Kotlin compiled for
that target), using the configured operators. Compose rendering methods
identified by a compiled `Composer` parameter are reported separately rather
than credited as tested. Put decisions in ordinary testable Kotlin functions;
a package name or an exemption annotation alone does not exclude them.
It checks generated mutants,
not that every executable line was reached. It runs the whole owning
module's test suite; tests should assert observable behavior. Don't change
code or filters just to raise the number. If PIT reports no mutations at all
for a changed source, inspect the compiler/target selection rather than
assuming the code was exercised. A genuine equivalence must be demonstrated
and matched by exact bytecode identity and current source hash, not waived by
a broad percentage or class exclusion.

Android-only, iOS, JS and Wasm source sets are listed as platform-only; normal
platform verification still applies. These source sets do not gain mutation
coverage from the JVM gate. The full-component leak job remains separate: see
[`mothlight-leaks`](../mothlight-leaks/README.md).

## Rollout

| Component and measured JVM scope | Before | After |
| --- | ---: | ---: |
| Leak snapshot/helpers and Shark adapter | 30/39 | 38/39, one proven equivalent |
| Offline report comparison (`ReportComparison.kt`, all PIT-emitted classes) | 24/27 | 27/27 |
| Report import (`ReportImport.kt`, all PIT-emitted classes) | 60/126 | 116/116 |
| Operation report export (`OperationReport.kt`) | 4/4 | 4/4 |
| Incident report export (`IncidentReport.kt`) | 45/59 | 60/60 |
| Local settings JVM snapshot and value policy (`LocalSettings.kt`) | 30/52 | 51/52, one proven equivalent |
| SQL trace recorder (`SqlTraceRecorder.kt`) | 30/39 | 39/39 |
| Live operation checkpoint comparison (`OperationComparison.kt`) | 13/15 | 15/15 |
| HTTP recorder (`NetworkInspector.kt`) | 46/61 | 53/53 |
| Room subscription recorder (`RoomSubscriptions.kt`) | 42/59 | 54/54 |
| WebSocket recorder (`WebSocketTrace.kt`) | 41/80 | 72/72 |
| WebSocket lifecycle model (`WebSocketLifecycle.kt`) | 21/27 | 27/27 |

These are measured scopes, not whole-module or whole-library scores. The
first pilot stays green only when all real mutants in its scope are killed.
The report-comparison pass added tests for a keyed workflow without
checkpoints and an extra checkpoint on only the compared side; it also
removed a redundant lookup in an already grouped collection. The import
pass covers format and event dispatch, input limits, and step and checkpoint
validation; duplicate step traversals were replaced with one validation pass.
Operation report export now also asserts exact elapsed values, omitted-step
arithmetic and the independent opt-in label limits. Incident export covers
pending, failed and cleared sources, stale or ambiguous log identity,
disabled capture and pruning links to evicted operations. The required CI check
runs these complete report scopes, including when a PR changes only their
tests. None of these report scopes uses an exception.

The local settings scope exercises exact key/preview limits, Unicode filtering,
stored null and all JVM scalar types, opt-in snapshots and hidden non-scalars.
The remaining equivalent feeds JVM null rather than an internal sentinel to
the classifier; both produce `Other` with `Hidden`. The PIT identity and exact
source hash are in `mothlight-core/pitest-equivalents.json`, and the mutation is
not counted as killed. The required JVM job checks this scope alongside the
report scopes; this does not measure the platform storage adapters or rendering.

The SQL recorder scope checks event versus query retention, validation and
bounded metadata, exact callback IDs, and both stale-before-admission and
clear-during-admission cases. It does not measure a driver or statement adapter.

The live comparison scope checks ordered, uniquely keyed checkpoints and
incomplete history on either run. It measures the matcher, not Compose
rendering or the separate comparison of imported reports.

The full HTTP recorder scope checks reservation IDs, bounded order after late
publication, pause/clear windows and response outcomes. It does not measure
the full client adapters, HTTP transports or inspector UI.

The Room subscription scope covers deferred admission, downstream and upstream
Flow outcomes, retained diagnostics, and the burst/count boundaries. The same
recorder serves RxJava integrations; their adapter bytecode is not in this scope.

The WebSocket recorder scope checks metadata, guarded publication, pause and
clear boundaries, bounded incoming/outgoing histories, and input/output preview
limits. It does not cover the transport adapter or UI bytecode.

The separate WebSocket lifecycle scope covers the first observed close and
handler outcome, session association across retained and evicted frames, and
preview policy exposed through session handles. It does not interpret wire
level delivery or run the transport through mutation testing.
