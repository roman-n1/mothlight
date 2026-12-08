package io.github.mothlight.sqlite

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import io.github.mothlight.*
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class DatabaseStructureTest {
    @Test fun inspectsCompositeMetadataWithoutCapturingSqlOrAuxiliaryTerms() = runTest {
        BundledSQLiteDriver().open(":memory:").use { connection ->
            val table = "child'\";DROP TABLE parent;--"
            val indexName = "idx'\";DROP TABLE parent;--"
            val identifier = quote(table)
            connection.execute("CREATE TABLE parent (x TEXT, y INTEGER, PRIMARY KEY (x, y)) WITHOUT ROWID")
            connection.execute(
                "CREATE TABLE $identifier (a TEXT, b INTEGER, c TEXT, PRIMARY KEY (a, b), UNIQUE(c), " +
                    "FOREIGN KEY (b, a) REFERENCES parent (y, x) ON UPDATE CASCADE ON DELETE SET NULL, " +
                    "FOREIGN KEY (a, b) REFERENCES parent ON UPDATE RESTRICT ON DELETE SET DEFAULT)",
            )
            connection.execute("CREATE UNIQUE INDEX ${quote(indexName)} ON $identifier (b DESC, substr(c, 1) || 'private-expression') WHERE a != 'private-predicate'")
            // A temp object with the same name must not be inspected instead of the main table.
            connection.execute("CREATE TEMP TABLE $identifier (wrong TEXT UNIQUE)")
            val statements = mutableListOf<String>()
            val source = source(connection) { sql, _ -> statements += sql }
            val result = assertIs<DatabaseStructure.Available>(source.structure(table))
            assertFalse(result.truncated)
            assertEquals(3, result.indexes.size)
            assertEquals(
                DatabaseIndex(indexName, unique = true, partial = true, origin = DatabaseIndexOrigin.Created, columns = listOf(
                    DatabaseIndexColumn(DatabaseIndexKey.Column("b"), descending = true),
                    DatabaseIndexColumn(DatabaseIndexKey.Expression, descending = false),
                )),
                result.indexes.single { it.origin == DatabaseIndexOrigin.Created },
            )
            assertEquals(listOf(DatabaseIndexKey.Column("a"), DatabaseIndexKey.Column("b")),
                result.indexes.single { it.origin == DatabaseIndexOrigin.PrimaryKey }.columns.map { it.key })
            assertEquals(listOf(DatabaseIndexKey.Column("c")),
                result.indexes.single { it.origin == DatabaseIndexOrigin.UniqueConstraint }.columns.map { it.key })
            assertEquals(2, result.foreignKeys.size)
            val explicit = result.foreignKeys.single { it.onUpdate == DatabaseForeignKeyAction.Cascade }
            assertEquals("parent", explicit.targetTable)
            assertEquals(DatabaseForeignKeyAction.SetNull, explicit.onDelete)
            assertEquals(listOf(
                DatabaseForeignKeyColumn("b", DatabaseForeignKeyTarget.Column("y")),
                DatabaseForeignKeyColumn("a", DatabaseForeignKeyTarget.Column("x")),
            ), explicit.columns)
            val implicit = result.foreignKeys.single { it.onUpdate == DatabaseForeignKeyAction.Restrict }
            assertEquals(DatabaseForeignKeyAction.SetDefault, implicit.onDelete)
            assertEquals(listOf(
                DatabaseForeignKeyColumn("a", DatabaseForeignKeyTarget.ImplicitPrimaryKey),
                DatabaseForeignKeyColumn("b", DatabaseForeignKeyTarget.ImplicitPrimaryKey),
            ), implicit.columns)
            assertFalse(result.toString().contains("private-"))
            assertTrue(statements.all { it.startsWith(SqlTraceRecorder.PANEL_MARKER) })
            assertFalse(statements.any { it.contains(indexName) || it.contains("private-") || it.contains("SELECT *") })
            assertFailsWith<IllegalArgumentException> { source.structure("parent; DROP TABLE") }
            connection.execute("CREATE TABLE plain (id INTEGER)")
            assertEquals(DatabaseStructure.Available(emptyList(), emptyList()), source.structure("plain"))
        }
    }

    @Test fun capsTermsAndNeverReturnsPartialCompositeDefinitions() = runTest {
        BundledSQLiteDriver().open(":memory:").use { connection ->
            connection.execute("CREATE TABLE parent (a TEXT PRIMARY KEY)")
            val names = (0..512).map { "c$it" }
            val declaration = names.joinToString { "$it TEXT" }
            val allTerms = names.joinToString()
            connection.execute("CREATE TABLE wide ($declaration, FOREIGN KEY ($allTerms) REFERENCES composite_parent ($allTerms), FOREIGN KEY (c0) REFERENCES parent (a))")
            connection.execute("CREATE INDEX large ON wide ($allTerms)")
            connection.execute("CREATE INDEX small ON wide (c0)")
            val boundedReads = mutableListOf<Int>()
            val source = source(connection) { sql, limit -> if (sql.contains("pragma_")) boundedReads += limit }
            val result = assertIs<DatabaseStructure.Available>(source.structure("wide"))
            assertTrue(result.truncated)
            assertEquals(listOf("small"), result.indexes.map { it.name })
            assertEquals(listOf("parent"), result.foreignKeys.map { it.targetTable })
            assertEquals(DatabaseForeignKeyAction.NoAction, result.foreignKeys.single().onUpdate)
            assertEquals(listOf(513, 513), boundedReads)
        }
    }

    private fun source(connection: SQLiteConnection, onRead: (String, Int) -> Unit) = SQLiteDatabaseSource(
        SqlReadExecutor { sql, maxRows ->
            onRead(sql, maxRows)
            connection.prepare(sql).use { readResult(it, maxRows) { it.step() } }
        },
        { flowOf(Unit) },
    )

    private fun SQLiteConnection.execute(sql: String) = prepare(sql).use { it.step() }
    private fun quote(identifier: String): String = "\"" + identifier.replace("\"", "\"\"") + "\""
}
