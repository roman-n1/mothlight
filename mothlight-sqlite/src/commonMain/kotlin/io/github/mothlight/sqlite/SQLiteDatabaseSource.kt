package io.github.mothlight.sqlite

import androidx.sqlite.SQLITE_DATA_BLOB
import androidx.sqlite.SQLITE_DATA_NULL
import androidx.sqlite.SQLiteStatement
import io.github.mothlight.*
import kotlinx.coroutines.flow.Flow

data class SqlResult(val columns: List<String>, val rows: List<List<DatabaseCell>>)

/** Executes the generated read on a host-owned connection and dispatcher. */
fun interface SqlReadExecutor { suspend fun read(sql: String, maxRows: Int): SqlResult }

/** Bounded table browser. No raw query or mutation entry point. */
class SQLiteDatabaseSource(
    private val executor: SqlReadExecutor,
    private val invalidations: () -> Flow<Unit>,
    private val redactor: Redactor = Redactor(),
) : DatabaseSource, DatabaseLookupPlanner {
    override suspend fun tables(): List<String> = read(
        "SELECT name FROM main.sqlite_master WHERE type='table' AND name NOT GLOB 'sqlite_*' " +
            "AND name NOT GLOB 'room_*' AND name NOT GLOB 'android_*' ORDER BY name", 1024,
    ).rows.flatMap { row -> row.take(1).filterIsInstance<DatabaseCell.Text>().map { it.value } }

    override suspend fun schema(table: String): DatabaseSchema {
        require(table in tables()) { "Unknown table" }
        val literal = "'" + table.replace("'", "''") + "'"
        // Project metadata explicitly: defaults can contain secrets and must never be captured.
        val result = read(
            "SELECT name, type, \"notnull\", pk, hidden FROM pragma_table_xinfo($literal, 'main') ORDER BY cid LIMIT 513", 513,
        )
        check(result.rows.isNotEmpty()) { "Table metadata unavailable" }
        val columns = result.rows.take(512).map { row ->
            fun text(index: Int): String {
                val cell = row[index]
                check(cell is DatabaseCell.Text) { "Invalid table metadata" }
                return cell.value
            }
            val notNull = text(2)
            check(notNull == "0" || notNull == "1") { "Invalid NOT NULL metadata" }
            val pk = text(3).toIntOrNull() ?: error("Invalid primary key metadata")
            check(pk >= 0) { "Invalid primary key metadata" }
            val kind = when (text(4)) {
                "0" -> DatabaseColumnKind.Regular
                "1" -> DatabaseColumnKind.Hidden
                "2" -> DatabaseColumnKind.GeneratedVirtual
                "3" -> DatabaseColumnKind.GeneratedStored
                else -> error("Unknown column kind")
            }
            DatabaseColumn(text(0), text(1), notNull == "1", pk, kind)
        }
        return DatabaseSchema.Available(columns, truncated = result.rows.size > 512)
    }

    override suspend fun structure(table: String): DatabaseStructure {
        require(table in tables()) { "Unknown table" }
        return readDatabaseStructure(table, ::read)
    }

    override suspend fun explainLookup(table: String, column: String): DatabaseLookupPlan {
        val metadata = schema(table)
        require(metadata is DatabaseSchema.Available && metadata.columns.any {
            it.name == column && it.kind != DatabaseColumnKind.Hidden
        }) { "Unknown or hidden lookup column" }
        // The qualified column cannot fall back to SQLite's double-quoted string syntax.
        val tableIdentifier = quoteIdentifier(table)
        val rows = read(
            "EXPLAIN QUERY PLAN SELECT 1 FROM main.$tableIdentifier " +
                "WHERE $tableIdentifier.${quoteIdentifier(column)} = ? LIMIT 1", PLAN_LIMIT + 1,
        ).rows
        val descriptions = rows.take(PLAN_LIMIT).map { row ->
            check(row.size == 4) { "Unexpected SQLite plan layout" }
            val detail = row[3]
            check(detail is DatabaseCell.Text) { "Missing SQLite plan detail" }
            detail.value
        }
        return DatabaseLookupPlan(
            descriptions.map { it.take(PLAN_TEXT_LIMIT) },
            truncated = rows.size > PLAN_LIMIT || descriptions.any { it.length > PLAN_TEXT_LIMIT },
        )
    }

    override suspend fun page(table: String, limit: Int, offset: Int): DatabasePage {
        require(limit > 0); require(offset >= 0)
        require(table in tables()) { "Unknown table" }
        val boundedLimit = limit.coerceAtMost(200)
        val identifier = "main.${quoteIdentifier(table)}"
        val count = readCount(read("SELECT COUNT(*) FROM $identifier", 1))
        val columns = read("SELECT * FROM $identifier LIMIT 0", 0).columns
        val order = columns.indices.joinToString(",") { (it + 1).toString() }
        val result = read("SELECT * FROM $identifier ORDER BY $order LIMIT $boundedLimit OFFSET $offset", boundedLimit)
        val safeRows = result.rows.map { row ->
            row.mapIndexed { index, value ->
                when (value) {
                    is DatabaseCell.Text -> DatabaseCell.Text(redactor.headers(mapOf(result.columns[index] to value.value)).values.single())
                    else -> value
                }
            }
        }
        return DatabasePage(table, result.columns, safeRows, count, offset, boundedLimit)
    }
    override fun changes() = invalidations()
    private suspend fun read(sql: String, maxRows: Int) = executor.read(SqlTraceRecorder.PANEL_MARKER + sql, maxRows)
}

private const val PLAN_LIMIT = 64
private const val PLAN_TEXT_LIMIT = 512

private fun quoteIdentifier(name: String): String = "\"" + name.replace("\"", "\"\"") + "\""

/** Shared by synchronous Room 2 and suspending Room 3 reader blocks. Does not close the statement. */
inline fun readResult(statement: SQLiteStatement, maxRows: Int, step: () -> Boolean): SqlResult {
    require(maxRows >= 0)
    val columns = List(statement.getColumnCount()) { statement.getColumnName(it) }
    val rows = mutableListOf<List<DatabaseCell>>()
    while (rows.size < maxRows.coerceAtMost(1024) && step()) {
        rows += columns.indices.map { index ->
            when (statement.getColumnType(index)) {
                SQLITE_DATA_NULL -> DatabaseCell.SqlNull
                SQLITE_DATA_BLOB -> DatabaseCell.Blob
                else -> DatabaseCell.Text(statement.getText(index).take(8192))
            }
        }
    }
    return SqlResult(columns, rows)
}

private fun readCount(result: SqlResult): Long {
    val message = "COUNT query must return one non-negative integer cell"
    check(result.rows.size == 1 && result.rows[0].size == 1) { message }
    val cell = result.rows[0][0]
    check(cell is DatabaseCell.Text) { message }
    val count = cell.value.toLongOrNull() ?: error(message)
    check(count >= 0) { message }
    return count
}
