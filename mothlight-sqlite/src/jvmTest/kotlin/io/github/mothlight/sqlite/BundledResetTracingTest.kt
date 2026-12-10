package io.github.mothlight.sqlite

import androidx.sqlite.SQLiteDriver
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import io.github.mothlight.SqlOutcome
import io.github.mothlight.SqlTraceRecorder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse

class BundledResetTracingTest {
    @Test fun failedStepAndFailingResetRecordOneFailureWithoutChangingTheDelegate() {
        val bundled = BundledSQLiteDriver()
        val expected = duplicateInsert(bundled)
        val trace = SqlTraceRecorder()
        val actual = duplicateInsert(TracingSQLiteDriver(bundled, trace, { true }))
        assertEquals(expected.map { it::class to it.message }, actual.map { it::class to it.message })

        val events = trace.snapshot.value.events.filter { it.sql == INSERT }
        assertEquals(listOf(SqlOutcome.Failed("SqlError"), SqlOutcome.Succeeded), events.map { it.outcome })
        val stats = trace.snapshot.value.queries.single { it.sql == INSERT }
        assertEquals(2L, stats.executions)
        assertEquals(1L, stats.failures)
    }

    private fun duplicateInsert(driver: SQLiteDriver): List<Throwable> = driver.open(":memory:").use { connection ->
        connection.prepare("CREATE TABLE tracked (id INTEGER PRIMARY KEY)").use { it.step() }
        connection.prepare("INSERT INTO tracked VALUES (1)").use { it.step() }
        val errors = connection.prepare(INSERT).use { statement ->
            statement.bindLong(1, 1)
            val stepError = assertFails { statement.step() }
            val resetError = assertFails { statement.reset() }
            statement.bindLong(1, 2)
            assertFalse(statement.step())
            listOf(stepError, resetError)
        }
        connection.prepare("SELECT COUNT(*) FROM tracked").use { statement ->
            statement.step()
            assertEquals(2L, statement.getLong(0))
        }
        errors
    }

    private companion object {
        const val INSERT = "INSERT INTO tracked VALUES (?)"
    }
}
