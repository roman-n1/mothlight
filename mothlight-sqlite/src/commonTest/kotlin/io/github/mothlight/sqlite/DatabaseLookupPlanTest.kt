package io.github.mothlight.sqlite

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import io.github.mothlight.*
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class DatabaseLookupPlanTest {
    @Test fun explainsIndexedAndNonindexedReadsWithoutExecutingThem() = runTest {
        val recorder = SqlTraceRecorder()
        TracingSQLiteDriver(BundledSQLiteDriver(), recorder, enabled = { true }).open(":memory:").use { connection ->
            connection.execute("CREATE TABLE items (lookup TEXT, unindexed TEXT)")
            connection.execute("INSERT INTO items VALUES ('private-value', 'also-private')")
            connection.execute("CREATE INDEX idx_lookup ON items(lookup)")
            connection.execute("CREATE TEMP TABLE items (wrong_column TEXT)")

            val statements = mutableListOf<String>()
            val source = SQLiteDatabaseSource(SqlReadExecutor { sql, maxRows ->
                statements += sql
                connection.prepare(sql).use { statement -> readResult(statement, maxRows) { statement.step() } }
            }, { flowOf(Unit) })
            val before = recorder.snapshot.value

            val indexed = source.explainLookup("items", "lookup")
            val scan = source.explainLookup("items", "unindexed")
            assertTrue(indexed.steps.any { "idx_lookup" in it && "SEARCH" in it }, indexed.toString())
            assertTrue(scan.steps.any { "SCAN" in it }, scan.toString())
            assertFalse(indexed.truncated)
            assertFalse(indexed.steps.any { it.contains("private") })
            assertFalse(scan.steps.any { it.contains("private") })
            assertFailsWith<IllegalArgumentException> { source.explainLookup("items", "wrong_column") }
            assertFailsWith<IllegalArgumentException> { source.explainLookup("items", "lookup; select 1") }
            assertTrue(statements.all { it.startsWith(SqlTraceRecorder.PANEL_MARKER) })
            val explains = statements.filter { it.contains("EXPLAIN QUERY PLAN") }
            assertEquals(2, explains.size)
            assertTrue(explains.all { it.endsWith("= ? LIMIT 1") })
            assertEquals(before, recorder.snapshot.value)
            val page = source.page("items", limit = 1, offset = 0)
            assertEquals(listOf("lookup", "unindexed"), page.columns)
            assertEquals(1L, page.totalRows)
            assertEquals(before, recorder.snapshot.value)

            connection.prepare("SELECT lookup, unindexed FROM main.items").use { statement ->
                assertTrue(statement.step())
                assertEquals("private-value", statement.getText(0))
                assertEquals("also-private", statement.getText(1))
                assertFalse(statement.step())
            }
        }
    }

    @Test fun capsDescriptionsAndRows() = runTest {
        val source = SQLiteDatabaseSource(SqlReadExecutor { sql, maxRows ->
            when {
                sql.contains("sqlite_master") -> SqlResult(listOf("name"), listOf(listOf(DatabaseCell.Text("items"))))
                sql.contains("pragma_table_xinfo") -> SqlResult(emptyList(), listOf(
                    listOf("lookup", "TEXT", "0", "0", "0").map { DatabaseCell.Text(it) },
                ))
                else -> {
                    assertEquals(65, maxRows)
                    val row = List(4) { DatabaseCell.Text("x".repeat(513)) }
                    SqlResult(emptyList(), List(maxRows) { row })
                }
            }
        }, { flowOf(Unit) })
        val plan = source.explainLookup("items", "lookup")
        assertEquals(64, plan.steps.size)
        assertTrue(plan.steps.all { it.length == 512 })
        assertTrue(plan.truncated)
    }

    private fun SQLiteConnection.execute(sql: String) = prepare(sql).use { it.step() }
}
