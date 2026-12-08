package io.github.mothlight.sample

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import io.github.mothlight.*
import io.github.mothlight.compose.MothlightPanel
import io.github.mothlight.compose.MothlightTools
import io.github.mothlight.compose.databaseTool
import io.github.mothlight.sqlite.SQLiteDatabaseSource
import io.github.mothlight.sqlite.SqlReadExecutor
import io.github.mothlight.sqlite.readResult
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flowOf
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class DatabasePlanUiTest {
    @Test fun explainsSelectedColumnOnlyWhenRequested() = runDesktopComposeUiTest(width = 400, height = 760) {
        BundledSQLiteDriver().open(":memory:").use { connection ->
            connection.execSQL("CREATE TABLE demo_items (indexed TEXT, plain TEXT)")
            connection.execSQL("CREATE INDEX idx_demo ON demo_items(indexed)")
            var calls = 0
            val source = SQLiteDatabaseSource(SqlReadExecutor { sql, maxRows ->
                if (sql.contains("EXPLAIN QUERY PLAN")) calls++
                connection.prepare(sql).use { readResult(it, maxRows, it::step) }
            }, { flowOf(Unit) })
            val mothlight = Mothlight()
            val tools = MothlightTools(listOf(databaseTool(source)))
            setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), tools) } }
            onNodeWithTag("database-picker").performClick()
            onNodeWithText("demo_items").performClick()
            onNodeWithTag("database-plan").performClick()
            onNodeWithTag("database-plan-run").assertIsNotEnabled()
            onNodeWithTag("database-plan-column").performClick()
            onNodeWithText("indexed").performClick()
            runOnIdle { assertEquals(0, calls) }
            onNodeWithTag("database-plan-run").performClick()
            onNodeWithText("idx_demo", substring = true).assertIsDisplayed()
            onNodeWithTag("database-plan-column").performClick()
            onNodeWithText("plain").performClick()
            onNodeWithText("idx_demo", substring = true).assertDoesNotExist()
            runOnIdle { assertEquals(1, calls) }
            onNodeWithTag("database-plan-run").performClick()
            onNodeWithText("SCAN", substring = true).assertIsDisplayed()
            runOnIdle { assertEquals(2, calls) }
        }
    }

    @Test fun leavingPlannerCancelsTheRead() = runDesktopComposeUiTest(width = 400, height = 760) {
        var active = 0
        val source = object : DatabaseSource, DatabaseLookupPlanner {
            override fun changes() = flowOf(Unit)
            override suspend fun tables() = listOf("demo_items")
            override suspend fun page(table: String, limit: Int, offset: Int) =
                DatabasePage(table, listOf("indexed"), emptyList(), 0, offset, limit)
            override suspend fun schema(table: String): DatabaseSchema =
                DatabaseSchema.Available(listOf(DatabaseColumn("indexed", "TEXT", false, 0)))
            override suspend fun explainLookup(table: String, column: String): DatabaseLookupPlan {
                active++
                try { awaitCancellation() } finally { active-- }
            }
        }
        val mothlight = Mothlight()
        val tools = MothlightTools(listOf(databaseTool(source)))
        setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), tools) } }
        onNodeWithTag("database-picker").performClick()
        onNodeWithText("demo_items").performClick()
        onNodeWithTag("database-plan").performClick()
        onNodeWithTag("database-plan-column").performClick()
        onNodeWithText("indexed").performClick()
        onNodeWithTag("database-plan-run").performClick()
        runOnIdle { assertEquals(1, active) }
        onNodeWithTag("database-data").performClick()
        runOnIdle { assertEquals(0, active) }
    }

}
