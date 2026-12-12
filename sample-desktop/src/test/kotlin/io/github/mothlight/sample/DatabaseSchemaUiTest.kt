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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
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
        onNodeWithTag("database-changes").assertTextContains("Changes (1)").performClick()
        onNodeWithText("id = 51").assertIsDisplayed()
        onNodeWithTag("database-changes").performClick()
        runOnIdle { assertEquals(listOf(0, 50, 50), offsets); assertEquals(2, active); fail = true }
        onNodeWithTag("database-refresh-page").performClick()
        onNodeWithText("second page after").assertDoesNotExist()
        runOnIdle { assertEquals(1, active); fail = false; latest = "second page recovered" }

        onNodeWithTag("database-refresh-page").performClick()
        onNodeWithText("second page recovered").assertIsDisplayed()
        runOnIdle { assertEquals(listOf(0, 50, 50, 50, 50), offsets); assertEquals(2, active) }
    }

    @Test fun layoutChangeStartsAFreshBaselineWithTheRevisedPrimaryKey() =
        runDesktopComposeUiTest(width = 900, height = 850) {
            val fixture = ReloadableKeySource()
            val tools = MothlightTools(listOf(databaseTool(fixture)))
            val mothlight = Mothlight()
            setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), tools) } }
            onNodeWithTag("database-picker").performClick()
            onNodeWithText("items").performClick()
            onNodeWithText("Draft").assertIsDisplayed()

            runOnIdle { fixture.update(key = "slug", expanded = true, invalidate = true) }
            onNodeWithText("source").assertIsDisplayed()
            onNodeWithTag("database-changes").assertTextContains("Changes (0)").performClick()
            runOnIdle { fixture.update(key = "slug", expanded = true, slug = "new", title = "Final", invalidate = true) }
            onNodeWithText("slug = new").assertIsDisplayed()
            onNodeWithText("slug = old").assertIsDisplayed()
            onNodeWithText("Appeared on page").assertIsDisplayed()
            onNodeWithText("Left page").assertIsDisplayed()
            onNodeWithText("Updated").assertDoesNotExist()
            runOnIdle { assertEquals(2, fixture.schemaReads) }
        }

    @Test fun manualRefreshWithSameColumnsDoesNotCompareAcrossChangedKeys() =
        runDesktopComposeUiTest(width = 900, height = 850) {
            val fixture = ReloadableKeySource()
            val tools = MothlightTools(listOf(databaseTool(fixture)))
            val mothlight = Mothlight()
            setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), tools) } }
            onNodeWithTag("database-picker").performClick()
            onNodeWithText("items").performClick()
            onNodeWithText("Draft").assertIsDisplayed()
            runOnIdle { fixture.update(key = "slug", slug = "new", title = "Final") }
            onNodeWithTag("database-refresh-page").performClick()
            onNodeWithText("Final").assertIsDisplayed()
            onNodeWithTag("database-changes").assertTextContains("Changes (0)").performClick()

            runOnIdle { fixture.update(key = "slug", slug = "new", title = "Edited") }
            onNodeWithTag("database-refresh-page").performClick()
            onNodeWithText("slug = new").assertIsDisplayed()
            onNodeWithText("title · Final → Edited").assertIsDisplayed()
            onNodeWithText("Updated").assertIsDisplayed()
            runOnIdle { assertEquals(3, fixture.schemaReads) }
        }

    @Test fun manualRefreshRecoversOptionalKeyMetadataWithoutLeavingThePage() =
        runDesktopComposeUiTest(width = 900, height = 850) {
            val fixture = ReloadableKeySource(failOnFirstRead = true)
            val tools = MothlightTools(listOf(databaseTool(fixture)))
            val mothlight = Mothlight()
            setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), tools) } }
            onNodeWithTag("database-picker").performClick()
            onNodeWithText("items").performClick()
            onNodeWithText("Draft").assertIsDisplayed()
            onNodeWithText("Current page · row matching unavailable").assertIsDisplayed()
            runOnIdle { fixture.update(key = "id", title = "Final") }
            onNodeWithTag("database-refresh-page").performClick()
            onNodeWithText("Final").assertIsDisplayed()
            onNodeWithText("Current page · rows matched by primary key").assertIsDisplayed()
            onNodeWithTag("database-changes").assertTextContains("Changes (0)")
            runOnIdle { assertEquals(2, fixture.schemaReads) }
        }

    @Test fun independentlyCancelledSchemaDoesNotHideTheFirstPage() =
        runDesktopComposeUiTest(width = 900, height = 850) {
            val fixture = ReloadableKeySource()
            val gate = CompletableDeferred<Unit>()
            fixture.schemaGate = gate
            val tools = MothlightTools(listOf(databaseTool(fixture)))
            val mothlight = Mothlight()
            setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), tools) } }
            onNodeWithTag("database-picker").performClick()
            onNodeWithText("items").performClick()
            runOnIdle {
                assertEquals(1, fixture.schemaReads)
                gate.cancel()
            }
            onNodeWithText("Draft").assertIsDisplayed()
            onNodeWithText("Current page · row matching unavailable").assertIsDisplayed()
        }

    @Test fun independentlyCancelledSchemaRefreshKeepsFollowingRowsAndAllowsRecovery() =
        runDesktopComposeUiTest(width = 900, height = 850) {
            val fixture = ReloadableKeySource()
            val gate = CompletableDeferred<Unit>()
            val tools = MothlightTools(listOf(databaseTool(fixture)))
            val mothlight = Mothlight()
            setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), tools) } }
            onNodeWithTag("database-picker").performClick()
            onNodeWithText("items").performClick()
            onNodeWithText("Draft").assertIsDisplayed()
            onNodeWithText("Current page · rows matched by primary key").assertIsDisplayed()

            runOnIdle {
                fixture.update(key = "id", title = "Current")
                fixture.schemaGate = gate
            }
            onNodeWithTag("database-refresh-page").performClick()
            runOnIdle {
                assertEquals(2, fixture.schemaReads)
                gate.cancel()
            }
            onNodeWithText("Current").assertIsDisplayed()
            onNodeWithText("Current page · row matching unavailable").assertIsDisplayed()
            runOnIdle { fixture.update(key = "id", title = "Newer", invalidate = true) }
            onNodeWithText("Newer").assertIsDisplayed()
            runOnIdle { assertEquals(2, fixture.schemaReads) }

            runOnIdle { fixture.update(key = "id", title = "Recovered") }
            onNodeWithTag("database-refresh-page").performClick()
            onNodeWithText("Recovered").assertIsDisplayed()
            onNodeWithText("Current page · rows matched by primary key").assertIsDisplayed()
            onNodeWithTag("database-changes").assertTextContains("Changes (0)")
            runOnIdle { assertEquals(3, fixture.schemaReads) }
        }

    @Test fun leavingDataCancelsItsPendingSchemaRead() =
        runDesktopComposeUiTest(width = 900, height = 850) {
            val fixture = ReloadableKeySource()
            val gate = CompletableDeferred<Unit>()
            fixture.schemaGate = gate
            val tools = MothlightTools(listOf(databaseTool(fixture)))
            val mothlight = Mothlight()
            setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), tools) } }
            onNodeWithTag("database-picker").performClick()
            onNodeWithText("items").performClick()
            runOnIdle { assertEquals(1, fixture.schemaReads) }

            onNodeWithTag("database-schema").performClick().assertIsSelected()
            runOnIdle {
                assertEquals(1, fixture.cancelledSchemaCallers)
                assertTrue(gate.isActive)
                fixture.update(key = "id", title = "After leaving")
                gate.complete(Unit)
            }
            onNodeWithText("Draft").assertDoesNotExist()
            onNodeWithTag("database-data").performClick()
            onNodeWithText("After leaving").assertIsDisplayed()
            onNodeWithText("Draft").assertDoesNotExist()
        }

    private class ReloadableKeySource(private val failOnFirstRead: Boolean = false) : DatabaseSource {
        private val revisions = MutableStateFlow(0)
        private var pageColumns = listOf("id", "slug", "title")
        private var primaryKey = "id"
        private var cells = listOf("7", "old", "Draft")
        var schemaGate: CompletableDeferred<Unit>? = null
        var cancelledSchemaCallers = 0
            private set
        var schemaReads = 0
            private set

        fun update(
            key: String, expanded: Boolean = false, slug: String = "old", title: String = "Draft",
            invalidate: Boolean = false,
        ) {
            pageColumns = listOf("id", "slug", "title") + if (expanded) listOf("source") else emptyList()
            primaryKey = key
            cells = listOf("7", slug, title) + if (expanded) listOf("local") else emptyList()
            if (invalidate) revisions.value++
        }

        override suspend fun tables() = listOf("items")
        override suspend fun page(table: String, limit: Int, offset: Int) =
            DatabasePage(table, pageColumns, listOf(cells.map { DatabaseCell.Text(it) }), 1, offset, limit)
        override suspend fun schema(table: String): DatabaseSchema {
            schemaReads++
            schemaGate?.let { gate ->
                schemaGate = null
                try {
                    gate.await()
                } finally {
                    if (!currentCoroutineContext().isActive) cancelledSchemaCallers++
                }
            }
            check(!failOnFirstRead || schemaReads != 1) { "Synthetic metadata failure" }
            return DatabaseSchema.Available(pageColumns.map { DatabaseColumn(it, "TEXT", true, if (it == primaryKey) 1 else 0) })
        }
        override fun changes() = revisions.map { Unit }
    }

    @Test fun openedRowKeepsCapturedNamesAndCellsAcrossPageInvalidation() =
        runDesktopComposeUiTest(width = 1040, height = 850) {
            val padding = (6..32).map { "field_$it" }
            val oldColumns = listOf("id", "title", "state", "note", "api_token") + padding + "last_old"
            val newColumns = listOf("id", "state", "title", "note", "api_token", "source") + padding + "last_new"
            val oldCells = listOf(DatabaseCell.Text("7"), DatabaseCell.Text("Draft"), DatabaseCell.Text("queued"),
                DatabaseCell.SqlNull, DatabaseCell.Text("[REDACTED]")) + padding.map { DatabaseCell.Text("old-$it") } +
                DatabaseCell.Text("beyond-grid-before")
            val newCells = listOf(DatabaseCell.Text("7"), DatabaseCell.Text("sent"), DatabaseCell.Text("Final"),
                DatabaseCell.Text("present"), DatabaseCell.Text("[REDACTED]"), DatabaseCell.Text("local")) +
                padding.map { DatabaseCell.Text("new-$it") } + DatabaseCell.Text("beyond-grid-after")
            val revisions = MutableStateFlow(false)
            val source = object : DatabaseSource {
                override suspend fun tables() = listOf("items")
                override suspend fun page(table: String, limit: Int, offset: Int): DatabasePage =
                    if (revisions.value) DatabasePage(table, newColumns, listOf(newCells), 1, offset, limit)
                    else DatabasePage(table, oldColumns, listOf(oldCells), 1, offset, limit)

                override fun changes() = revisions.map { Unit }
            }
            val tools = MothlightTools(listOf(databaseTool(source)))
            val mothlight = Mothlight()
            setContent { DemoTheme(false) { MothlightPanel(mothlight, Modifier.fillMaxSize(), tools) } }

            val inDialog = hasAnyAncestor(isDialog())
            fun checkField(index: Int, name: String, value: String) {
                val field = hasAnyAncestor(hasTestTag("database-row-field:$index"))
                onNode(inDialog and field and hasText(name), useUnmergedTree = true).assertIsDisplayed()
                onNode(inDialog and field and hasText(value), useUnmergedTree = true).assertIsDisplayed()
            }
            onNodeWithTag("database-picker").performClick()
            onNodeWithText("items").performClick()
            onNodeWithText("Draft").performClick()
            onNode(inDialog and hasText("Captured row")).assertIsDisplayed()
            checkField(1, "title", "Draft")

            runOnIdle { revisions.value = true }
            waitUntilAtLeastOneExists(hasText("Final") and !inDialog, timeoutMillis = 5_000)
            checkField(1, "title", "Draft")
            checkField(2, "state", "queued")
            checkField(3, "note", "NULL")
            checkField(4, "api_token", "[REDACTED]")
            onNode(inDialog and hasText("source")).assertDoesNotExist()
            onNode(inDialog and hasScrollToIndexAction()).performScrollToIndex(32)
            checkField(32, "last_old", "beyond-grid-before")

            onNode(inDialog and hasText("Close")).performClick()
            onNodeWithText("Final").performClick()
            checkField(2, "title", "Final")
            checkField(1, "state", "sent")
            checkField(5, "source", "local")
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
