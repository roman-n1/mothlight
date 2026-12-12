# Log inspector

The Logs tab searches messages and tags case-insensitively and combines that
search with one exact severity and one exact tag filter. All levels and all tags
are the defaults. Available tags come from the current bounded buffer; selecting
a tag preserves the filter even if its last entry is later evicted.

Rows show relative time, a text severity label, tag and a two-line message preview.
Open a row to read its complete message, inspect its original timestamp and copy
the record. Opening a row pauses automatic scrolling so incoming logs do not
interrupt reading. Only one message is expanded at a time. The wide panel puts
search, tag selection and follow controls on one row; narrow panels stack them.

## Following and reading

Following starts enabled and shows the newest matching entry first. Pause scrolling
stops following; it does not change Mothlight's recording switch. Scrolling away
from the top also pauses following. Follow new logs returns to the newest matching
entry. The same button shows the number of new matching entries still retained in
the buffer while reading. Its location stays fixed when new entries arrive.

The counter describes the current buffer, not a lifetime count: conflated updates
or more arrivals than the buffer capacity can remove earlier unseen records.
Pause does not freeze or copy the log buffer. Stable item keys preserve the reading
anchor while it remains retained. Eviction can remove that anchor or an expanded
message; clear removes displayed records too. No paused history survives outside
the recorder's retention policy.

`MothlightPanelState` retains query, severity/tag filters, expanded record ID,
follow mode and list position for the current log feed. It keeps bounded sets of
record IDs for the new-entry counter, not extra message snapshots. Leaving the
tool removes its composition and collector. Reopening a paused view counts matching
retained records that arrived while it was hidden. Keep the panel state above a
visibility gate to retain it across panel closure.

## Time and copying

The host owns `LogEntry.timestampMillis`; it can use an epoch or another origin.
The inspector displays `t+MM:SS.mmm` relative to the first buffered entry when
viewing begins. That origin stays fixed through eviction and resets when an empty
buffer is observed or the UI clears logs. Out-of-order timestamps can produce
negative relative times. An expanded row exposes the original millisecond value.

Copy entry exports its original timestamp, severity, tag and complete message.
Copy selection exports matching retained records in display order, newest first,
with a blank line between entries. Larger exports are assembled only when Copy
is clicked. Clear logs affects this feed only; Clear built-in captures remains in panel options.
Copy is disabled when no records match.

Log messages and tags are host-supplied text. The host must scrub them before
recording, as required by `LogEntry`; this UI does not add general-purpose redaction.
The copy actions use recorded text and preserve its line breaks.

## Verification

Common tests cover combined filters, export content, bounded unseen counts and
relative clocks including overflow boundaries. Desktop UI tests cover narrow
controls, combined filters, full-message copying with an in-memory clipboard,
state restoration, a stable reading anchor during new arrivals, automatic pause
on scrolling, resume, eviction and clear. Reproducible light/dark screenshots are
produced by `InspectorReviewScreenshotsTest`. Device rendering and platform
clipboard behavior remain separate checks.

## Saved reports

Add the optional saved-logs tool with an app-private archive and a host export
action. It does not change the live recorder, save automatically, or send data
by itself:

```kotlin
val archive = SavedLogs(privateStorage) // one instance per storage location
val tools = mothlightTools(mothlight) {
    tool(savedLogsTool(mothlight, archive, ::wallClockMillis, onShare = { report, json ->
        // Save the reviewed JSON to a user-selected file or open a platform share chooser.
        shareReviewedJson(report, json)
    }))
}
```

**Saved logs** can save the most recent 100 retained records, or the latest
`ERROR` among the newest 512 with up to 12 records of context on each side.
Reports show whether their own snapshot contains errors; “No errors” does not
mean the entire application session had no errors. Reports capture timestamps
and severity by default, without tags, IDs or messages. The explicit **Include
recorded text** option adds capped host-provided tags and messages. It does not
guarantee redaction. Open the report and review the exact JSON before choosing
**Share**; nothing is transmitted automatically.

If storage cancels a save while the panel is still open, Mothlight checks the
archive once. It shows the original preview only if the same report is found.
Otherwise it shows that the save could not be confirmed and offers a read-only
refresh. It does not repeat the write or share the report automatically.

The archive keeps at most 12 reports and 512 KiB, evicting older reports as
needed. The host's `SavedLogStorage` should cap bytes before materializing them
and atomically replace the previous archive. Opening or deleting an archived
report does not modify the live feed. Read failures remain visible; they do not
silently replace an existing archive. The Desktop sample writes private reports
to a sibling file beside its demo database and opens the native save dialog.
The Android sample keeps reports in app-private files and shares a copy through
a narrowly scoped file provider and the Android Sharesheet. Host apps decide
storage and sharing on other targets.
