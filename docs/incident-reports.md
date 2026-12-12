# Incident reports

A report gives the person reviewing one operation a single JSON file with its
recorded milestones and explicitly linked HTTP, SQL and log metadata. Mothlight
does not infer a link from an endpoint, thread, timestamp or nearby event.
Create an incident recorder for the same timeline and Mothlight instance used
by the host, then register an opt-in tool:

```kotlin
val timeline = OperationTimeline()
val incidents = IncidentRecorder(timeline, mothlight)
val tools = mothlightTools(mothlight) {
    tool(incidentReportTool(incidents, onShare = ::openAppShareSheet))
}
```

Use the operation handle only in code performing that operation. For Ktor,
supply it explicitly on the request. This uses the exact ID returned to the
installed HTTP recorder; no matching by URL or time is involved:

```kotlin
val operation = timeline.begin("Refresh catalog")
try {
    val result = client.get(catalogUrl) {
        linkMothlightIncident(incidents, operation)
    }
    // Existing host logic still reads/validates the response and persists it.
    // Instrument the actual completion; receiving HTTP 200 is not enough.
    updateCatalog(result)
    operation.succeed()
} catch (cancelled: CancellationException) {
    operation.cancel()
    throw cancelled
} catch (failure: Exception) {
    operation.fail()
    throw failure
}
```

The Ktor client uses the existing installMothlight(mothlight.network) opt-in.
A different NetworkInspector cannot contribute matching IDs by accident. Hosts
with their own HTTP capture can explicitly link the ID returned by recordStart.
Hosts that explicitly instrument SQL can use incidents.recordSql after the real
call completes (instead of recording it a second time) or link a known event ID.
The generic SQLite driver does not automatically guess which operation executed
a query. For logs, use incidents.recordLog with the same scrubbed, uniquely
identified LogEntry you would ordinarily record, or link a known retained log
ID explicitly.

Open **Incident reports**, choose an operation and review the exact JSON. The
plain report format includes bounded operation status, elapsed offsets and
outcomes, HTTP result/status code/duration, SQL outcome/duration and log level.
It never includes labels, checkpoint keys, URLs, headers, bodies, SQL text or
parameters, log tags or messages, exception strings, raw event IDs or wall-clock
timestamps. At most 48 explicit event links are included; unavailable/evicted
references and omitted links are reported without guessing or substituting
other events.

The preview is frozen when opened. Only explicit confirmation hands those
exact bytes (UTF-8 JSON text) to the host's share callback; cancel sends nothing.
Clearing or evicting the operation closes its preview and prevents sharing.
Separate feeds are read independently, so the preview is not a transactional
snapshot of the entire application. Mothlight does not persist or upload it.

## Open a report from another device

Leaf Desktop: open the debug panel, choose **Open report**, then **Open report
file**. The viewer accepts `mothlight.operation/1`, `mothlight.incident/1` and
`mothlight.operation-comparison/1` JSON. Step forward or back through the
retained steps. If a step has a recorded checkpoint ID, the viewer shows it
even when only one file is open. An incident also shows its linked event
metadata and omitted counts. This opens a read-only session, not a restored
app state. The file is not uploaded or added to live logs, SQL, or Operations.
Closing the tool discards the view.

For another Compose host, register `reportViewerTool(openFile = { /* host file
picker */ })` with `mothlightTools(...)`. The host returns
`ReportFileSelection.Cancelled` or `ReportFileSelection.Bytes(bytes)`; cap
reading at `MothlightReportImportLimit + 1` bytes to detect oversized files.
For a custom UI, use `importMothlightReport(bytes)` from core. Treat a result as
reported metadata, not trusted evidence or code to execute. The importer
keeps only known fields, rejects unsupported versions, malformed or oversized
files, and shows labels only if present in the export. It does not import the
saved-log archive format or replay operations.

## Compare two reports without the live app

Use `comparableOperationTimelineTool(timeline, workflowFor = ..., onShare = ...)`
to enable opt-in comparison exports for host-classified operations. In the
operation's review dialog, choose **Include workflow and checkpoint IDs for
comparison** and review the exact JSON. By default this option is off; ordinary
operation and incident reports still omit identifiers and open normally.

`workflowFor` must return `ReportWorkflow.Key("reader.catalog.refresh")` only
for equivalent runs of that workflow and `ReportWorkflow.Unspecified` for
others. Use static, non-sensitive IDs such as `reader.catalog.decode` for
checkpoints; never use route arguments, account names or run-time values.
The comparable format `mothlight.operation-comparison/1` omits all labels,
even if ordinary label sharing was previously selected in the dialog.
A custom host can call `snapshot.exportComparableReport(workflow)` and
show the same preview/confirmation itself.

In **Open report**, choose the baseline file first, then **Compare with
another file**. Use **Inspect first report** or **Inspect second report** to
read its steps and any linked incident events, even when comparison is not
available. **Back to comparison** keeps both files and their selected steps.
**Return to first report** discards the second file. Only unique checkpoint
keys from the same workflow are matched; differences follow the first report's
saved order. Both statuses reflect each operation at export time, even if the
checkpoints cannot be compared. Different overall statuses with identical matched outcomes do not
identify a failing checkpoint. When two uniquely matched checkpoints reversed
order, the viewer shows one pair in both recorded orders. This is separate
from outcomes and does not imply failure or causality. If nothing can be matched or history is
incomplete, the viewer says so. A missing step does not prove it never ran.
Older files and current incident files are viewable but not comparable
because they do not have these identifiers.
Nothing is uploaded, replayed or added to live history.

Try it with the synthetic [successful catalog report](examples/catalog-success.json)
and [failed catalog report](examples/catalog-failure.json). The HTTP checkpoint
is identical; the first changed outcome is at `reader.catalog.decode`.
