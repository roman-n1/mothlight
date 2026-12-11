package io.github.mothlight.sqlite

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import io.github.mothlight.SqlOutcome
import io.github.mothlight.SqlTraceRecorder
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BundledClearTracingTest {
    @Test fun clearDropsPendingExecutionButKeepsTheSameStatementUsable() {
        val trace = SqlTraceRecorder()
        TracingSQLiteDriver(BundledSQLiteDriver(), trace, { true }).open(":memory:").use { connection ->
            connection.prepare("SELECT ?").use { statement ->
                statement.bindLong(1, 41)
                assertTrue(statement.step())
                assertEquals(41L, statement.getLong(0))
                trace.clear()
                statement.reset()
                assertTrue(trace.snapshot.value.events.isEmpty())
                assertTrue(trace.snapshot.value.queries.isEmpty())

                statement.bindLong(1, 42)
                assertTrue(statement.step())
                assertEquals(42L, statement.getLong(0))
            }
        }
        assertEquals("SELECT ?", trace.snapshot.value.events.single().sql)
        assertEquals(1L, trace.snapshot.value.queries.single().executions)
    }

    @Test fun clearDiscardsFailureWithoutChangingBundledResetErrors() {
        val bundled = BundledSQLiteDriver()
        val trace = SqlTraceRecorder()
        val expected = failThenReuse(bundled.open(":memory:")) { }
        val actual = failThenReuse(TracingSQLiteDriver(bundled, trace, { true }).open(":memory:")) {
            trace.clear()
        }
        assertEquals(expected, actual)
        val snapshot = trace.snapshot.value
        assertEquals(SqlOutcome.Succeeded, snapshot.events.single().outcome)
        assertEquals(1L, snapshot.queries.single().executions)
        assertEquals(0L, snapshot.queries.single().failures)
    }

    @Test fun clearDuringPublicationStillWins() {
        var beforePublish: () -> Unit = {}
        val trace = SqlTraceRecorder(enabled = {
            beforePublish()
            true
        })
        TracingSQLiteDriver(BundledSQLiteDriver(), trace, { true }).open(":memory:").use { connection ->
            connection.prepare("SELECT 1").use { statement ->
                assertTrue(statement.step())
                beforePublish = trace::clear
            }
        }
        assertTrue(trace.snapshot.value.events.isEmpty())
        assertTrue(trace.snapshot.value.queries.isEmpty())
    }

    private fun failThenReuse(
        connection: SQLiteConnection,
        afterStepError: () -> Unit,
    ): List<Pair<KClass<out Throwable>, String>> = connection.use {
        it.prepare("CREATE TABLE tracked (id INTEGER PRIMARY KEY)").use { statement -> statement.step() }
        it.prepare("INSERT INTO tracked VALUES (1)").use { statement -> statement.step() }
        it.prepare("INSERT INTO tracked VALUES (?)").use { statement ->
            statement.bindLong(1, 1)
            val stepError = assertFails { statement.step() }
            afterStepError()
            val resetError = assertFails { statement.reset() }
            statement.bindLong(1, 2)
            assertFalse(statement.step())
            listOf(stepError, resetError).map { error -> error::class to error.message.orEmpty() }
        }
    }
}
