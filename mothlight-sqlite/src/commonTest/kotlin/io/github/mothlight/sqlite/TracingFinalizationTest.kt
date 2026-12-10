package io.github.mothlight.sqlite

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import io.github.mothlight.SqlOutcome
import io.github.mothlight.SqlTraceRecorder
import kotlinx.coroutines.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class TracingFinalizationTest {
    @Test fun firstErrorAtResetIsCountedAndReuseStartsNewTiming() {
        val trace = SqlTraceRecorder()
        val failure = IllegalStateException("reset failure after successful step")
        var time = 0L
        val connection = connectionWith(trace, { time }) { statement ->
            object : SQLiteStatement by statement {
                override fun reset() {
                    statement.reset()
                    throw failure
                }
            }
        }
        try {
            val statement = connection.prepare("SELECT 1")
            assertTrue(statement.step())
            time = 7L
            assertSame(failure, assertFailsWith<IllegalStateException> { statement.reset() })
            assertEquals(SqlOutcome.Failed("SqlError"), trace.snapshot.value.events.single().outcome)
            assertTrue(statement.step())
            time = 12L
            statement.close()

            val events = trace.snapshot.value.events
            assertEquals(listOf(0L, 7L), events.map { it.startedAtMillis })
            assertEquals(listOf(7L, 5L), events.map { it.durationMillis })
            assertEquals(listOf(SqlOutcome.Failed("SqlError"), SqlOutcome.Succeeded), events.map { it.outcome })
            assertEquals(1L, trace.snapshot.value.queries.single().failures)
        } finally { connection.close() }
    }

    @Test fun failedCloseCountsOnlySteppedStatements() {
        val trace = SqlTraceRecorder()
        val failure = IllegalStateException("close failure")
        val connection = connectionWith(trace, { 0L }) { statement ->
            object : SQLiteStatement by statement {
                override fun close() {
                    statement.close()
                    throw failure
                }
            }
        }
        try {
            val unstepped = connection.prepare("SELECT 1")
            assertSame(failure, assertFailsWith<IllegalStateException> { unstepped.close() })
            assertTrue(trace.snapshot.value.events.isEmpty())
            val stepped = connection.prepare("SELECT 1")
            assertTrue(stepped.step())
            assertSame(failure, assertFailsWith<IllegalStateException> { stepped.close() })
            assertEquals(SqlOutcome.Failed("SqlError"), trace.snapshot.value.events.single().outcome)
            assertEquals(1L, trace.snapshot.value.queries.single().failures)
        } finally { connection.close() }
    }

    @Test fun diagnosticCancellationCannotMaskAnExistingDelegateFailure() {
        val trace = SqlTraceRecorder()
        val failure = IllegalStateException("original reset failure")
        var failClock = false
        val connection = connectionWith(trace, { if (failClock) throw CancellationException("observer") else 0L }) { statement ->
            object : SQLiteStatement by statement {
                override fun reset() {
                    statement.reset()
                    throw failure
                }
            }
        }
        try {
            val statement = connection.prepare("SELECT 1")
            assertTrue(statement.step())
            failClock = true
            assertSame(failure, assertFailsWith<IllegalStateException> { statement.reset() })
            failClock = false
            statement.close()
            assertTrue(trace.snapshot.value.events.isEmpty())
        } finally { connection.close() }
    }

    private fun connectionWith(
        trace: SqlTraceRecorder,
        clock: () -> Long,
        decorate: (SQLiteStatement) -> SQLiteStatement,
    ): SQLiteConnection {
        val bundled = BundledSQLiteDriver()
        val driver = object : SQLiteDriver by bundled {
            override fun open(fileName: String): SQLiteConnection {
                val connection = bundled.open(fileName)
                return object : SQLiteConnection by connection {
                    override fun prepare(sql: String): SQLiteStatement = decorate(connection.prepare(sql))
                }
            }
        }
        return TracingSQLiteDriver(driver, trace, { true }, clock).open(":memory:")
    }
}
