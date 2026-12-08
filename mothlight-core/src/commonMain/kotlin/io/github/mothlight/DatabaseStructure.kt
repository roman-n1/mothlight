package io.github.mothlight

/** Read-only index and relationship metadata. Definitions, predicates and table data are omitted. */
sealed interface DatabaseStructure {
    data object Unsupported : DatabaseStructure

    /** When truncated, some complete indexes or relationships were omitted. */
    data class Available(
        val indexes: List<DatabaseIndex>,
        val foreignKeys: List<DatabaseForeignKey>,
        val truncated: Boolean = false,
    ) : DatabaseStructure
}

data class DatabaseIndex(
    val name: String,
    val unique: Boolean,
    val partial: Boolean,
    val origin: DatabaseIndexOrigin,
    /** Ordered declared key terms only; auxiliary columns are excluded. */
    val columns: List<DatabaseIndexColumn>,
)

enum class DatabaseIndexOrigin { Created, UniqueConstraint, PrimaryKey }

data class DatabaseIndexColumn(val key: DatabaseIndexKey, val descending: Boolean)

sealed interface DatabaseIndexKey {
    data class Column(val name: String) : DatabaseIndexKey
    data object Expression : DatabaseIndexKey
    data object RowId : DatabaseIndexKey
}

data class DatabaseForeignKey(
    /** SQLite's per-table relationship ID, not a schema-stable name. */
    val id: Int,
    val targetTable: String,
    val columns: List<DatabaseForeignKeyColumn>,
    val onUpdate: DatabaseForeignKeyAction,
    val onDelete: DatabaseForeignKeyAction,
)

data class DatabaseForeignKeyColumn(val sourceColumn: String, val target: DatabaseForeignKeyTarget)

sealed interface DatabaseForeignKeyTarget {
    data class Column(val name: String) : DatabaseForeignKeyTarget
    data object ImplicitPrimaryKey : DatabaseForeignKeyTarget
}

enum class DatabaseForeignKeyAction { NoAction, Restrict, SetNull, SetDefault, Cascade }
