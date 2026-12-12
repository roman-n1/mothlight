package io.github.mothlight

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*

/** Max UTF-8 bytes accepted by [importMothlightReport]. File adapters should bound reads too. */
const val MothlightReportImportLimit = 128 * 1024

enum class ReportImportError { TooLarge, Invalid, UnsupportedFormat }

sealed interface ReportImport {
    data class Opened(val report: ImportedReport) : ReportImport
    data class Rejected(val error: ReportImportError) : ReportImport
}

/** A read-only view of reported metadata, not a replayable operation or a trusted log. */
data class ImportedReport(
    val operationId: Long,
    val status: OperationStatus,
    val elapsedMillis: Long,
    val label: String,
    val omittedSteps: Long,
    val steps: List<ImportedReportStep>,
    val incident: Boolean,
    val omittedLinks: Long,
    val events: List<ImportedReportEvent>,
    val workflow: ReportWorkflow = ReportWorkflow.Unspecified,
    val checkpoints: List<ImportedCheckpoint> = emptyList(),
)

data class ImportedReportStep(val sequence: Long, val outcome: OperationStepOutcome, val elapsedMillis: Long, val label: String)

sealed interface ImportedReportEvent {
    data class HttpResponse(val statusCode: Int, val durationMillis: Long) : ImportedReportEvent
    data class HttpFailed(val durationMillis: Long) : ImportedReportEvent
    data object HttpPending : ImportedReportEvent
    data class Sql(val succeeded: Boolean, val durationMillis: Long) : ImportedReportEvent
    data class Log(val level: LogLevel) : ImportedReportEvent
    data class Unavailable(val kind: ImportedReportEventKind) : ImportedReportEvent
}

enum class ImportedReportEventKind { Http, Sql, Log }

/** Decode the two version-1 report formats without touching a recorder, database or network. */
fun importMothlightReport(bytes: ByteArray): ReportImport {
    if (bytes.size > MothlightReportImportLimit) return ReportImport.Rejected(ReportImportError.TooLarge)
    return try {
        val raw = bytes.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF")
        if (!hasBoundedReportStructure(raw)) return ReportImport.Rejected(ReportImportError.Invalid)
        val root = Json.parseToJsonElement(raw).jsonObject
        when (root.string("format")) {
            "mothlight.operation/1" -> ReportImport.Opened(root.operation(false, 0, emptyList()))
            "mothlight.operation-comparison/1" -> ReportImport.Opened(root.comparableOperation())
            "mothlight.incident/1" -> {
                val embedded = root.field("operation").jsonObject
                require(embedded.string("format") == "mothlight.operation/1")
                val events = root.boundedArray("events", 48)
                ReportImport.Opened(embedded.operation(true, root.nonnegative("omittedLinks"), events.map { it.jsonObject.event() }))
            }
            else -> ReportImport.Rejected(ReportImportError.UnsupportedFormat)
        }
    } catch (_: SerializationException) {
        ReportImport.Rejected(ReportImportError.Invalid)
    } catch (_: IllegalArgumentException) {
        ReportImport.Rejected(ReportImportError.Invalid)
    } catch (_: CharacterCodingException) {
        ReportImport.Rejected(ReportImportError.Invalid)
    }
}

private fun JsonObject.comparableOperation(): ImportedReport {
    val embedded = field("operation").jsonObject
    require(embedded.string("format") == "mothlight.operation/1")
    val operation = embedded.operation(false, 0, emptyList())
    val workflow = ReportWorkflow.Key(string("workflow"))
    val bySequence = operation.steps.associateBy { it.sequence }
    val keys = boundedArray("checkpoints", 128)
    val attached = keys.map {
        val checkpoint = it.jsonObject
        val step = bySequence[checkpoint.nonnegative("sequence")] ?: invalid()
        ImportedCheckpoint(OperationStepKey.Checkpoint(checkpoint.string("key")), step)
    }.sortedBy { it.step.sequence }
    require(attached.map { it.step.sequence }.distinct().size == attached.size)
    return operation.copy(workflow = workflow, checkpoints = attached)
}

private fun JsonObject.operation(incident: Boolean, omittedLinks: Long, events: List<ImportedReportEvent>): ImportedReport {
    val elapsed = nonnegative("elapsedMillis")
    var previousSequence = 0L
    var previousElapsed = 0L
    val steps = boundedArray("steps", 128).map {
        val step = it.jsonObject
        val sequence = step.nonnegative("sequence")
        val stepElapsed = step.nonnegative("elapsedMillis")
        require(sequence > previousSequence && stepElapsed in previousElapsed..elapsed)
        previousSequence = sequence
        previousElapsed = stepElapsed
        ImportedReportStep(sequence, parseEnum<OperationStepOutcome>(step.string("outcome")), stepElapsed, step.label())
    }
    return ImportedReport(nonnegative("operationId").also { require(it > 0) },
        parseEnum<OperationStatus>(string("status")), elapsed, label(), nonnegative("omittedSteps"),
        steps, incident, omittedLinks, events)
}

private fun JsonObject.event(): ImportedReportEvent = when (string("kind")) {
    "http" -> when (string("outcome")) {
        "response" -> ImportedReportEvent.HttpResponse(nonnegative("statusCode").also { require(it <= 999) }.toInt(),
            nonnegative("durationMillis"))
        "failed" -> ImportedReportEvent.HttpFailed(nonnegative("durationMillis"))
        "in_progress" -> ImportedReportEvent.HttpPending
        "unavailable" -> ImportedReportEvent.Unavailable(ImportedReportEventKind.Http)
        else -> invalid()
    }
    "sql" -> when (string("outcome")) {
        "succeeded" -> ImportedReportEvent.Sql(true, nonnegative("durationMillis"))
        "failed" -> ImportedReportEvent.Sql(false, nonnegative("durationMillis"))
        "unavailable" -> ImportedReportEvent.Unavailable(ImportedReportEventKind.Sql)
        else -> invalid()
    }
    "log" -> if ("level" in this) ImportedReportEvent.Log(parseEnum<LogLevel>(string("level")))
        else if (string("outcome") == "unavailable") ImportedReportEvent.Unavailable(ImportedReportEventKind.Log) else invalid()
    else -> invalid()
}

private fun JsonObject.field(name: String): JsonElement = this[name] ?: invalid()
private fun JsonObject.boundedArray(name: String, limit: Int): JsonArray =
    field(name).jsonArray.also { require(it.size <= limit) }
private fun JsonObject.string(name: String): String = field(name).jsonPrimitive.also { require(it.isString) }.content
private fun JsonObject.nonnegative(name: String): Long = field(name).jsonPrimitive.also { require(!it.isString) }
    .content.toLongOrNull()?.takeIf { it >= 0 } ?: invalid()

private fun JsonObject.label(): String = if ("label" !in this) "" else string("label").also { require(it.length <= 120) }
    .filterNot { it.isISOControl() || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' }

private inline fun <reified E : Enum<E>> parseEnum(value: String): E =
    enumValues<E>().firstOrNull { it.name.lowercase() == value } ?: invalid()
private fun invalid(): Nothing = throw IllegalArgumentException("Invalid Mothlight report")

// Guard parser depth even for irrelevant foreign fields. Escaped quotes do not end strings.
internal fun hasBoundedReportStructure(raw: String): Boolean {
    var depth = 0
    var quoted = false
    var escaped = false
    for (char in raw) {
        if (quoted) {
            if (escaped) escaped = false
            else if (char == '\\') escaped = true
            else if (char == '"') quoted = false
        } else when (char) {
            '"' -> quoted = true
            '{', '[' -> if (++depth > 12) return false
            '}', ']' -> if (--depth < 0) return false
        }
    }
    return depth == 0 && !quoted
}
