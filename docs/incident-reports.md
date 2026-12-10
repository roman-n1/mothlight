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
