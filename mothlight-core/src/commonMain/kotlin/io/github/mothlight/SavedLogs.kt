package io.github.mothlight

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

sealed interface SavedLogContents {
    data object Empty : SavedLogContents
    data class Json(val text: String) : SavedLogContents
}

/** Host-owned private storage. Bound reads to [SavedLogs.MAX_STORAGE_BYTES] and replace writes atomically. */
interface SavedLogStorage {
    suspend fun read(): SavedLogContents
    suspend fun write(json: String)
}

@Serializable
enum class SavedLogScope { Current, LastError }

@Serializable
enum class SavedLogContent { MetadataOnly, IncludeText }

/** Archive severity names are part of the versioned file format. */
@Serializable
enum class SavedLogSeverity { DEBUG, INFO, WARN, ERROR }

@Serializable
sealed interface SavedLogRow {
    val timestampMillis: Long
    val severity: SavedLogSeverity

    @Serializable
    @SerialName("metadata")
    data class Metadata(override val timestampMillis: Long, override val severity: SavedLogSeverity) : SavedLogRow

    @Serializable
    @SerialName("text")
    data class Text(
        override val timestampMillis: Long,
        override val severity: SavedLogSeverity,
        val tag: String,
        val message: String,
    ) : SavedLogRow
}

@Serializable
@ConsistentCopyVisibility
data class SavedLogReport internal constructor(
    val id: String,
    val createdAtMillis: Long,
    val scope: SavedLogScope,
    val content: SavedLogContent,
    val rows: List<SavedLogRow>,
    val errorCount: Int,
    val truncated: Boolean,
) {
    /** Use these exact contents for both the preview and an explicit host share/export request. */
    fun exportJson(): String = prettyJson.encodeToString(SavedLogExport(VERSION, this))
}

sealed interface SavedLogCapture {
    data object Empty : SavedLogCapture
    data object NoErrors : SavedLogCapture
    data class Ready(val report: SavedLogReport) : SavedLogCapture
}

/**
 * Snapshots the caller's retained feed in recording order, with no new collection or I/O.
 * Opt-in text is host-provided and is not guaranteed to be redacted.
 * LastError is the final ERROR in the most recent 512 entries, plus up to 12
 * entries on either side. Truncation means the report covers only part of the
 * input feed or one or more included text fields were shortened.
 */
@OptIn(ExperimentalUuidApi::class)
fun prepareSavedLogReport(
    entries: List<LogEntry>,
    scope: SavedLogScope,
    content: SavedLogContent = SavedLogContent.MetadataOnly,
    createdAtMillis: Long,
): SavedLogCapture {
    if (entries.isEmpty()) return SavedLogCapture.Empty
    val recent = entries.takeLast(INPUT_LIMIT)
    val selected = when (scope) {
        SavedLogScope.Current -> recent.takeLast(ROW_LIMIT)
        SavedLogScope.LastError -> {
            val index = recent.indexOfLast { it.level == LogLevel.ERROR }
            if (index < 0) return SavedLogCapture.NoErrors
            recent.subList((index - ERROR_CONTEXT).coerceAtLeast(0), (index + ERROR_CONTEXT + 1).coerceAtMost(recent.size))
        }
    }
    val rows = selected.map { entry ->
        val severity = when (entry.level) {
            LogLevel.DEBUG -> SavedLogSeverity.DEBUG
            LogLevel.INFO -> SavedLogSeverity.INFO
            LogLevel.WARN -> SavedLogSeverity.WARN
            LogLevel.ERROR -> SavedLogSeverity.ERROR
        }
        when (content) {
            SavedLogContent.MetadataOnly -> SavedLogRow.Metadata(entry.timestampMillis, severity)
            SavedLogContent.IncludeText -> SavedLogRow.Text(
                entry.timestampMillis, severity, boundedText(entry.tag, TAG_LIMIT), boundedText(entry.message, MESSAGE_LIMIT),
            )
        }
    }
    return SavedLogCapture.Ready(SavedLogReport(
        id = Uuid.random().toString(),
        createdAtMillis = createdAtMillis,
        scope = scope,
        content = content,
        rows = rows,
        errorCount = rows.count { it.severity == SavedLogSeverity.ERROR },
        truncated = selected.size < entries.size || (content == SavedLogContent.IncludeText &&
            selected.any { it.tag.length > TAG_LIMIT || it.message.length > MESSAGE_LIMIT }),
    ))
}

/**
 * Private local archive; own one instance per storage location. Read/write
 * failures propagate without substituting an empty archive or destroying it.
 * Save is explicit, newest first, and evicts the oldest entries as needed.
 */
class SavedLogs(private val storage: SavedLogStorage) {
    private val mutex = Mutex()

    suspend fun list(): List<SavedLogReport> = mutex.withLock { readReports() }

    suspend fun save(report: SavedLogReport): Unit = mutex.withLock {
        validate(report)
        val candidates = (listOf(report) + readReports().filterNot { it.id == report.id }).take(REPORT_LIMIT)
        var count = candidates.size
        while (count > 0) {
            val encoded = compactJson.encodeToString(SavedLogArchive(VERSION, candidates.take(count)))
            if (encoded.encodeToByteArray().size <= MAX_STORAGE_BYTES) {
                storage.write(encoded)
                return@withLock
            }
            count--
        }
        error("Saved log report exceeds storage limit")
    }

    suspend fun delete(id: String): Unit = mutex.withLock {
        val current = readReports()
        val kept = current.filterNot { it.id == id }
        if (kept.size != current.size) storage.write(compactJson.encodeToString(SavedLogArchive(VERSION, kept)))
    }

    private suspend fun readReports(): List<SavedLogReport> = when (val stored = storage.read()) {
        SavedLogContents.Empty -> emptyList()
        is SavedLogContents.Json -> {
            require(stored.text.length <= MAX_STORAGE_BYTES && stored.text.encodeToByteArray().size <= MAX_STORAGE_BYTES) {
                "Saved log archive exceeds storage limit"
            }
            val archive = compactJson.decodeFromString<SavedLogArchive>(stored.text)
            require(archive.version == VERSION) { "Unsupported saved log archive version" }
            require(archive.reports.size <= REPORT_LIMIT && archive.reports.map { it.id }.distinct().size == archive.reports.size) {
                "Invalid saved log archive reports"
            }
            archive.reports.forEach(::validate)
            archive.reports
        }
    }

    companion object {
        const val MAX_STORAGE_BYTES = 512 * 1024
    }
}

private fun validate(report: SavedLogReport) {
    require(report.id.length in 1..64 && report.rows.size in 1..ROW_LIMIT) { "Invalid saved log report" }
    require(report.errorCount == report.rows.count { it.severity == SavedLogSeverity.ERROR }) { "Invalid saved log error count" }
    if (report.scope == SavedLogScope.LastError) {
        require(report.errorCount > 0 && report.rows.size <= ERROR_CONTEXT * 2 + 1) { "Invalid error report" }
    }
    require(report.rows.all { row ->
        when (row) {
            is SavedLogRow.Metadata -> report.content == SavedLogContent.MetadataOnly
            is SavedLogRow.Text -> report.content == SavedLogContent.IncludeText &&
                row.tag.length <= TAG_LIMIT && row.message.length <= MESSAGE_LIMIT
        }
    }) { "Invalid saved log report content" }
}

private fun boundedText(value: String, limit: Int): String {
    val size = value.length.coerceAtMost(limit)
    val end = if (size < value.length && value[size - 1].isHighSurrogate() && value[size].isLowSurrogate()) size - 1 else size
    return buildString(end) {
        var index = 0
        while (index < end) {
            val char = value[index++]
            when {
                char.isHighSurrogate() && index < end && value[index].isLowSurrogate() -> {
                    append(char)
                    append(value[index++])
                }
                char.isHighSurrogate() || char.isLowSurrogate() -> append('\uFFFD')
                else -> append(char)
            }
        }
    }
}

@Serializable
private data class SavedLogArchive(val version: Int, val reports: List<SavedLogReport>)

@Serializable
private data class SavedLogExport(val version: Int, val report: SavedLogReport)

private val compactJson = Json { classDiscriminator = "kind" }
private val prettyJson = Json(compactJson) { prettyPrint = true }
private const val VERSION = 1
private const val REPORT_LIMIT = 12
private const val ROW_LIMIT = 100
private const val INPUT_LIMIT = 512
private const val ERROR_CONTEXT = 12
private const val TAG_LIMIT = 64
private const val MESSAGE_LIMIT = 256
