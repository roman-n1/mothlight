package io.github.mothlight.sample

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import io.github.mothlight.*
import io.github.mothlight.compose.*
import io.github.mothlight.sqlite.SQLiteDatabaseSource
import io.github.mothlight.sqlite.SqlReadExecutor
import io.github.mothlight.sqlite.readResult
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.*
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class DatabaseSchemaUiTest {
    @Test fun switchesBetweenRowsAndSchemaWithoutKeepingHiddenCollectors() = runDesktopComposeUiTest(width = 900, height = 850) {
        var active = 0
        var schemaReads = 0
        val source = object : DatabaseSource {
            override suspend fun tables() = listOf("items")
            override suspend fun page(table: String, limit: Int, offset: Int) = DatabasePage(table, listOf("name"), listOf(listOf(DatabaseCell.Text("row value"))), 1, offset, limit)
            override suspend fun schema(table: String): DatabaseSchema {
                schemaReads++
                return DatabaseSchema.Available(listOf(
                    DatabaseColumn("id", "INTEGER", true, 1),
                    DatabaseColumn("display_name", "TEXT", false, 0, DatabaseColumnKind.GeneratedVirtual),
                ))
            }
            override fun changes() = flow {
                active++
                try { emit(Unit); awaitCancellation() } finally { active-- }
            }
        }
        val tools = MothlightTools(listOf(databaseTool(source)))
        val mothlight = Mothlight()
        setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), tools) } }
        onNodeWithTag("database-picker").performClick()
        onNodeWithText("items").performClick()
        onNodeWithText("row value").assertIsDisplayed()
        runOnIdle { assertEquals(1, schemaReads); assertEquals(2, active) }
        onNodeWithTag("database-schema").performClick()
        onNodeWithText("INTEGER").assertIsDisplayed()
        onNodeWithText("display_name").assertIsDisplayed()
        onNodeWithText("row value").assertDoesNotExist()
        runOnIdle { assertEquals(2, schemaReads); assertEquals(2, active) }
        val screenshot = File("build/reports/demo-ui/database-schema.png")
        screenshot.parentFile.mkdirs()
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", screenshot)
        onNodeWithTag("database-schema-Indexes").performClick()
        onNodeWithTag("database-structure-unsupported").assertIsDisplayed()
        onNodeWithText("display_name").assertDoesNotExist()
        runOnIdle { assertEquals(2, schemaReads); assertEquals(2, active) }
        onNodeWithTag("database-data").performClick()
        onNodeWithText("row value").assertIsDisplayed()
        runOnIdle { assertEquals(2, active) }
    }

    @Test fun refreshesCurrentPageWithoutInvalidationOrExtraCollectors() = runDesktopComposeUiTest(width = 900, height = 850) {
        var active = 0
        var latest = "second page before"
        var fail = false
        val offsets = mutableListOf<Int>()
        val source = object : DatabaseSource {
            override suspend fun tables() = listOf("items")
            override suspend fun page(table: String, limit: Int, offset: Int): DatabasePage {
                offsets += offset
                check(!fail) { "Fixture page read failed" }
                val rows = listOf(listOf(DatabaseCell.Text((offset + 1).toString()),
                    DatabaseCell.Text(if (offset == 0) "first page" else latest)))
                return DatabasePage(table, listOf("id", "name"), rows, 51, offset, limit)
            }
            override suspend fun schema(table: String) = DatabaseSchema.Available(listOf(
                DatabaseColumn("id", "INTEGER", true, 1),
                DatabaseColumn("name", "TEXT", false, 0),
            ))
            override fun changes() = flow {
                active++
                try { emit(Unit); awaitCancellation() } finally { active-- }
            }
        }
        val tools = MothlightTools(listOf(databaseTool(source)))
        val mothlight = Mothlight()
        setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), tools) } }

        onNodeWithTag("database-picker").performClick()
        onNodeWithText("items").performClick()
        onNodeWithText("first page").assertIsDisplayed()
        onNodeWithTag("database-next-page").performClick()
        onNodeWithText("second page before").assertIsDisplayed()
        runOnIdle { latest = "second page after" }
        onNodeWithText("second page before").assertIsDisplayed()

        onNodeWithTag("database-refresh-page").performClick()
        onNodeWithText("second page after").assertIsDisplayed()
        runOnIdle { assertEquals(listOf(0, 50, 50), offsets); assertEquals(2, active); fail = true }
        onNodeWithTag("database-refresh-page").performClick()
        onNodeWithText("second page after").assertDoesNotExist()
        runOnIdle { assertEquals(1, active); fail = false; latest = "second page recovered" }

        onNodeWithTag("database-refresh-page").performClick()
        onNodeWithText("second page recovered").assertIsDisplayed()
        runOnIdle { assertEquals(listOf(0, 50, 50, 50, 50), offsets); assertEquals(2, active) }
    }

    @Test fun displaysRealIndexAndForeignKeyMetadataOnNarrowDesktop() = runDesktopComposeUiTest(width = 390, height = 780) {
        BundledSQLiteDriver().open(":memory:").use { connection ->
            connection.execSQL("CREATE TABLE parent (a TEXT NOT NULL, b INTEGER NOT NULL, PRIMARY KEY(a, b))")
            connection.execSQL("CREATE TABLE child (parent_a TEXT, parent_b INTEGER, FOREIGN KEY(parent_a, parent_b) REFERENCES parent(a, b) ON DELETE CASCADE)")
            connection.execSQL("CREATE INDEX child_lookup ON child (parent_a, parent_b DESC) WHERE parent_b > 0")
            val source = SQLiteDatabaseSource(
                SqlReadExecutor { sql, maxRows -> connection.prepare(sql).use { readResult(it, maxRows, it::step) } },
                { flowOf(Unit) },
            )
            val tools = MothlightTools(listOf(databaseTool(source)))
            val mothlight = Mothlight()
            setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), tools) } }
            onNodeWithTag("database-picker").performClick()
            onNodeWithText("child").performClick()
            onNodeWithTag("database-schema").performClick()
            onNodeWithTag("database-schema-Indexes").performClick().assertIsSelected()
            onNodeWithText("child_lookup").assertIsDisplayed()
            onNodeWithText("parent_b · DESC").assertIsDisplayed()
            onNodeWithTag("database-schema-ForeignKeys").performClick().assertIsSelected()
            onNodeWithText("parent_a → a").assertIsDisplayed()
            onNodeWithText("parent_b → b").assertIsDisplayed()
            onNodeWithText("CASCADE", substring = true).assertIsDisplayed()
            onNodeWithText("child_lookup").assertDoesNotExist()
            onNodeWithTag("database-data").performClick()
            onNodeWithTag("database-schema-ForeignKeys").assertDoesNotExist()
        }
    }

}
