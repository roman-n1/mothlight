package io.github.mothlight

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

sealed interface IncidentPreview {
    data object Unavailable : IncidentPreview
    data class Ready(val operationId: OperationId, val json: String) : IncidentPreview
}

/**
 * Explicit links to this panel's existing recordings, not an automatic collector.
 * Link the actual event ID, never a guess based on timestamps. One recorder is
 * scoped to one timeline and Mothlight instance; it stores only bounded references.
 */
class IncidentRecorder(private val timeline: OperationTimeline, private val mothlight: Mothlight) {
    val operations get() = timeline.operations
    private val references = MutableStateFlow<Map<OperationId, History>>(emptyMap())

    /** Diagnostics for the bounded incident history, including entries awaiting the next link to prune. */
    internal val linkedOperationCount: Int get() = references.value.size

    fun linkHttp(operation: OperationHandle, inspector: NetworkInspector, id: String) {
        if (inspector !== mothlight.network || !inspector.transactions.value.any { it.id == id }) return
        link(operation, Reference.Http(id))
    }

    /** For a host that can identify the exact retained SQL event. No scan by SQL text or age. */
    fun linkSql(operation: OperationHandle, id: Long) {
        if (!mothlight.sql.snapshot.value.events.any { it.id == id }) return
        link(operation, Reference.Sql(id))
    }

    /** Like [SqlTraceRecorder.record], but links the specific result without a race over the feed tail. */
    fun recordSql(
        operation: OperationHandle,
        sql: String,
        startedAtMillis: Long,
        durationMillis: Long,
        outcome: SqlOutcome = SqlOutcome.Succeeded,
    ) {
        mothlight.sql.recordWithId(sql, startedAtMillis, durationMillis, outcome) { link(operation, Reference.Sql(it)) }
    }

    /** Link only an unambiguous log ID. No tag or message is retained by this recorder. */
    fun linkLog(operation: OperationHandle, id: String) {
        if (id.length !in 1..128) return
        mothlight.logs.items.value.singleOrNull { it.id == id }?.let {
            link(operation, Reference.Log(id, it.timestampMillis, it.level))
        }
    }

    /** Record the host-scrubbed log as usual, then link it if recording is active. */
    fun recordLog(operation: OperationHandle, entry: LogEntry) {
        if (!mothlight.enabled.value) return
        mothlight.logs.record(entry)
        linkLog(operation, entry.id)
    }

    fun isRetained(id: OperationId): Boolean = operations.value.any { it.id == id }

    /** Assemble a frozen metadata snapshot on request. Source feeds are read independently. */
    fun preview(id: OperationId): IncidentPreview {
        val retained = operations.value.filter { it.id == id }
        if (retained.isEmpty()) return IncidentPreview.Unavailable
        val operation = retained.single()
        val history = references.value[id] ?: History()
        val http = mothlight.network.transactions.value
        val sql = mothlight.sql.snapshot.value.events
        val logs = mothlight.logs.items.value
        val report = buildJsonObject {
            put("format", "mothlight.incident/1")
            put("operation", Json.parseToJsonElement(operation.exportReport()))
            put("omittedLinks", history.omitted)
            putJsonArray("events") {
                history.recent.forEach { reference ->
                    addJsonObject {
                        when (reference) {
                            is Reference.Http -> {
                                put("kind", "http")
                                http.firstOrNull { it.id == reference.id }?.let { match ->
                                    when (val status = match.status) {
                                        Status.InProgress -> put("outcome", "in_progress")
                                        is Status.Completed -> {
                                            put("outcome", "response")
                                            put("statusCode", status.code.coerceIn(0, 999))
                                            put("durationMillis", status.durationMillis.coerceAtLeast(0))
                                        }
                                        is Status.Failed -> {
                                            put("outcome", "failed")
                                            put("durationMillis", status.durationMillis.coerceAtLeast(0))
                                        }
                                    }
                                    Unit
                                } ?: put("outcome", "unavailable")
                            }
                            is Reference.Sql -> {
                                put("kind", "sql")
                                sql.firstOrNull { it.id == reference.id }?.let {
                                    put("outcome", if (it.outcome == SqlOutcome.Succeeded) "succeeded" else "failed")
                                    put("durationMillis", it.durationMillis)
                                    Unit
                                } ?: put("outcome", "unavailable")
                            }
                            is Reference.Log -> {
                                put("kind", "log")
                                logs.singleOrNull { it.id == reference.id }?.takeIf {
                                    it.timestampMillis == reference.recordedAt && it.level == reference.level
                                }?.let {
                                    put("level", it.level.name.lowercase())
                                    Unit
                                } ?: put("outcome", "unavailable")
                            }
                        }
                    }
                }
            }
        }
        return IncidentPreview.Ready(id, reportJson.encodeToString(JsonObject.serializer(), report))
    }

    private fun link(operation: OperationHandle, reference: Reference) {
        if (!operation.belongsTo(timeline)) return
        references.update { current ->
            val ids = operations.value.mapTo(mutableSetOf()) { it.id }
            val live = current.filterKeys { it in ids }
            if (operation.id !in ids) live
            else {
                val history = live[operation.id] ?: History()
                if (reference in history.recent) live
                else live + (operation.id to History(
                    (history.recent + reference).takeLast(LINK_LIMIT),
                    history.omitted + if (history.recent.size == LINK_LIMIT) 1 else 0,
                ))
            }
        }
    }

    private sealed interface Reference {
        data class Http(val id: String) : Reference
        data class Sql(val id: Long) : Reference
        data class Log(val id: String, val recordedAt: Long, val level: LogLevel) : Reference
    }

    private data class History(val recent: List<Reference> = emptyList(), val omitted: Long = 0)
}

private val reportJson = Json { prettyPrint = true }
private const val LINK_LIMIT = 48
