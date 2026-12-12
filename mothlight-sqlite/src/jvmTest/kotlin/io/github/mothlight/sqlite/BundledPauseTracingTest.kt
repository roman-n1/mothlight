package io.github.mothlight.sqlite

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import io.github.mothlight.Mothlight
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BundledPauseTracingTest {
    @Test fun pendingExecutionCannotEnterTheResumedHistory() {
        val mothlight = Mothlight()
        mothlight.setEnabled(true)
        val driver = TracingSQLiteDriver(BundledSQLiteDriver(), mothlight.sql, { mothlight.enabled.value })
        driver.open(":memory:").use { connection ->
            connection.prepare("SELECT 1").use { assertTrue(it.step()) }
            connection.prepare("SELECT ?").use { statement ->
                statement.bindLong(1, 41)
                assertTrue(statement.step())
                assertEquals(41L, statement.getLong(0))
                mothlight.setEnabled(false)
                mothlight.setEnabled(true)
                statement.reset()
                assertEquals(listOf("SELECT 1"), mothlight.sql.snapshot.value.events.map { it.sql })
                assertEquals(listOf("SELECT 1"), mothlight.sql.snapshot.value.queries.map { it.sql })
                statement.bindLong(1, 42)
                assertTrue(statement.step())
                assertEquals(42L, statement.getLong(0))
            }
        }
        assertEquals(listOf("SELECT 1", "SELECT ?"), mothlight.sql.snapshot.value.events.map { it.sql })
        assertEquals(1L, mothlight.sql.snapshot.value.queries.last().executions)
    }

    @Test fun executionStartedWhilePausedStaysUnrecordedAfterResume() {
        val mothlight = Mothlight()
        mothlight.setEnabled(true)
        val driver = TracingSQLiteDriver(BundledSQLiteDriver(), mothlight.sql, { mothlight.enabled.value })
        driver.open(":memory:").use { connection ->
            connection.prepare("SELECT ?").use { statement ->
                statement.bindLong(1, 1)
                assertTrue(statement.step())
                mothlight.setEnabled(false)
                statement.reset()
                statement.bindLong(1, 2)
                assertTrue(statement.step())
                assertEquals(2L, statement.getLong(0))
                mothlight.setEnabled(true)
                statement.reset()
                assertTrue(mothlight.sql.snapshot.value.events.isEmpty())
                assertTrue(mothlight.sql.snapshot.value.queries.isEmpty())
                statement.bindLong(1, 3)
                assertTrue(statement.step())
                assertEquals(3L, statement.getLong(0))
            }
        }
        assertEquals("SELECT ?", mothlight.sql.snapshot.value.events.single().sql)
        assertEquals(1L, mothlight.sql.snapshot.value.queries.single().executions)
    }
}
