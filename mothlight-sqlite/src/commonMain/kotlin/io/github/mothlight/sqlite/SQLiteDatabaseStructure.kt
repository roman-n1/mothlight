package io.github.mothlight.sqlite

import io.github.mothlight.*

private const val STRUCTURE_LIMIT = 512
private const val STRUCTURE_WITH_SENTINEL = STRUCTURE_LIMIT + 1

internal suspend fun readDatabaseStructure(
    table: String,
    read: suspend (String, Int) -> SqlResult,
): DatabaseStructure.Available {
    val literal = "'" + table.replace("'", "''") + "'"
    // i.name goes directly back to SQLite; even a quoted index name never becomes SQL text.
    // xinfo includes auxiliary rowid/PK terms; only key=1 terms belong to the index definition.
    val indexes = read(
        """
        SELECT i.seq, i.name, i."unique", i.origin, i.partial, k.cid, k.name, k."desc"
        FROM (SELECT seq, name, "unique", origin, partial
              FROM pragma_index_list($literal, 'main') ORDER BY seq LIMIT $STRUCTURE_WITH_SENTINEL) i
        JOIN pragma_index_xinfo(i.name, 'main') k ON k."key" = 1
        ORDER BY i.seq, k.seqno LIMIT $STRUCTURE_WITH_SENTINEL
        """.trimIndent(),
        STRUCTURE_WITH_SENTINEL,
    ).rows
    val foreignKeys = read(
        """
        SELECT id, "table", "from", "to", on_update, on_delete
        FROM pragma_foreign_key_list($literal, 'main')
        ORDER BY id, seq LIMIT $STRUCTURE_WITH_SENTINEL
        """.trimIndent(),
        STRUCTURE_WITH_SENTINEL,
    ).rows
    return DatabaseStructure.Available(
        completeGroups(indexes).map(::readIndex),
        completeGroups(foreignKeys).map(::readForeignKey),
        truncated = indexes.size > STRUCTURE_LIMIT || foreignKeys.size > STRUCTURE_LIMIT,
    )
}

/** A sentinel from the last retained group means the entire group must be omitted. */
private fun completeGroups(rows: List<List<DatabaseCell>>): Collection<List<List<DatabaseCell>>> {
    val groups = rows.take(STRUCTURE_LIMIT).groupBy { it.int(0) }
    return if (rows.size > STRUCTURE_LIMIT) (groups - rows[STRUCTURE_LIMIT].int(0)).values else groups.values
}

private fun readIndex(rows: List<List<DatabaseCell>>): DatabaseIndex {
    val first = rows.first()
    val origin = when (first.text(3)) {
        "c" -> DatabaseIndexOrigin.Created
        "u" -> DatabaseIndexOrigin.UniqueConstraint
        "pk" -> DatabaseIndexOrigin.PrimaryKey
        else -> error("Invalid index origin")
    }
    return DatabaseIndex(first.text(1), first.flag(2), first.flag(4), origin, rows.map { row ->
        val key = when (val id = row.int(5)) {
            -1 -> DatabaseIndexKey.RowId
            -2 -> DatabaseIndexKey.Expression
            else -> {
                check(id >= 0) { "Invalid index key column ID" }
                DatabaseIndexKey.Column(row.text(6))
            }
        }
        DatabaseIndexColumn(key, row.flag(7))
    })
}

private fun readForeignKey(rows: List<List<DatabaseCell>>): DatabaseForeignKey {
    val first = rows.first()
    return DatabaseForeignKey(
        id = first.int(0),
        targetTable = first.text(1),
        columns = rows.map { row ->
            val target = when (val cell = row[3]) {
                DatabaseCell.SqlNull -> DatabaseForeignKeyTarget.ImplicitPrimaryKey
                is DatabaseCell.Text -> DatabaseForeignKeyTarget.Column(cell.value)
                DatabaseCell.Blob -> error("Invalid foreign key target")
            }
            DatabaseForeignKeyColumn(row.text(2), target)
        },
        onUpdate = foreignKeyAction(first.text(4)),
        onDelete = foreignKeyAction(first.text(5)),
    )
}

private fun foreignKeyAction(value: String): DatabaseForeignKeyAction = when (value) {
    "NO ACTION" -> DatabaseForeignKeyAction.NoAction
    "RESTRICT" -> DatabaseForeignKeyAction.Restrict
    "SET NULL" -> DatabaseForeignKeyAction.SetNull
    "SET DEFAULT" -> DatabaseForeignKeyAction.SetDefault
    "CASCADE" -> DatabaseForeignKeyAction.Cascade
    else -> error("Invalid foreign key action")
}

private fun List<DatabaseCell>.text(index: Int): String {
    val cell = this[index]
    check(cell is DatabaseCell.Text) { "Invalid database structure metadata" }
    return cell.value
}

private fun List<DatabaseCell>.int(index: Int): Int =
    text(index).toIntOrNull() ?: error("Invalid database structure integer")

private fun List<DatabaseCell>.flag(index: Int): Boolean = when (text(index)) {
    "0" -> false
    "1" -> true
    else -> error("Invalid database structure flag")
}
