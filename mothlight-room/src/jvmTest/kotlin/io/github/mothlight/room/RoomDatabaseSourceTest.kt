package io.github.mothlight.room

import androidx.room.*
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlin.io.path.createTempDirectory
import io.github.mothlight.DatabaseBrowser
import io.github.mothlight.DatabaseCell
import io.github.mothlight.DatabaseForeignKeyAction
import io.github.mothlight.DatabaseForeignKeyTarget
import io.github.mothlight.DatabaseIndexKey
import io.github.mothlight.DatabaseStructure
import io.github.mothlight.Mothlight
import io.github.mothlight.RoomSubscriptionStatus
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*
import kotlin.test.*

@Entity(tableName = "items")
data class Item(@PrimaryKey val id: Int, val name: String, val token: String)
@Entity(
    tableName = "item_notes",
    indices = [Index(value = ["itemId"], name = "item_notes_by_item")],
    foreignKeys = [ForeignKey(entity = Item::class, parentColumns = ["id"], childColumns = ["itemId"], onDelete = ForeignKey.CASCADE)],
)
data class ItemNote(@PrimaryKey val id: Int, val itemId: Int)

@Dao interface ItemDao {
    @Insert suspend fun insert(item: Item)
    @Insert suspend fun insertNote(note: ItemNote)
    @Query("UPDATE items SET name = :name WHERE id = 1") suspend fun rename(name: String)
    @Query("SELECT name FROM items ORDER BY id") fun observeNames(): Flow<List<String>>
    @Query("SELECT name FROM items ORDER BY id") suspend fun readNames(): List<String>
}
@Database(entities = [Item::class, ItemNote::class], version = 1, exportSchema = false)
abstract class TestDatabase : RoomDatabase() { abstract fun items(): ItemDao }

class RoomDatabaseSourceTest {
    @Test fun explainsLookupOnTheAppOwnedDatabase() = runTest {
        val db = Room.inMemoryDatabaseBuilder<TestDatabase>()
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(StandardTestDispatcher(testScheduler)).build()
        try {
            db.items().insert(Item(1, "item", "private"))
            val source = RoomDatabaseSource(db)
            val byId = source.explainLookup("items", "id")
            val byName = source.explainLookup("items", "name")
            assertTrue(byId.steps.any { "SEARCH" in it }, byId.toString())
            assertTrue(byName.steps.any { "SCAN" in it }, byName.toString())
            assertFalse(byName.steps.any { "private" in it })
        } finally { db.close() }
    }

    @Test fun observesDaoFlowWithoutTreatingPlainReadsAsSubscriptions() = runTest {
        val db = Room.inMemoryDatabaseBuilder<TestDatabase>()
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(StandardTestDispatcher(testScheduler)).build()
        try {
            val mothlight = Mothlight().apply { setEnabled(true) }
            val dao = db.items()
            dao.insert(Item(1, "before-private", "private"))
            val names = Channel<List<String>>()
            val observed = mothlight.roomSubscriptions.observe("Item names", dao.observeNames())
            assertEquals(listOf("before-private"), dao.readNames())
            assertTrue(mothlight.roomSubscriptions.snapshot.value.records.isEmpty())
            val job = backgroundScope.launch { observed.collect { names.send(it) } }
            assertEquals(listOf("before-private"), names.receive())
            val first = mothlight.roomSubscriptions.snapshot.value.records.single()
            assertEquals(RoomSubscriptionStatus.Active, first.status)
            assertEquals(1L, first.emissions)
            dao.rename("after-private")
            assertEquals(listOf("after-private"), names.receive())
            job.cancelAndJoin()
            val final = mothlight.roomSubscriptions.snapshot.value.records.single()
            assertEquals(first.id, final.id)
            assertEquals(RoomSubscriptionStatus.Cancelled, final.status)
            assertEquals(2L, final.emissions)
            assertFalse(final.toString().contains("private"))
        } finally { db.close() }
    }

    @Test fun unmanagedTableDoesNotBlockBrowsingOrManagedInvalidation() = runTest {
        val db = Room.inMemoryDatabaseBuilder<TestDatabase>()
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(StandardTestDispatcher(testScheduler)).build()
        try {
            val dao = db.items()
            dao.insert(Item(1, "before", "private"))
            db.useWriterConnection { connection ->
                connection.execSQL("CREATE TABLE sync_metadata (revision TEXT NOT NULL)")
                connection.execSQL("INSERT INTO sync_metadata VALUES ('checkpoint-A')")
            }
            assertFailsWith<IllegalArgumentException> {
                db.invalidationTracker.createFlow("sync_metadata")
            }

            val browser = DatabaseBrowser(RoomDatabaseSource(db))
            assertEquals(listOf("item_notes", "items", "sync_metadata"), browser.tables().first())
            assertEquals(
                listOf(DatabaseCell.Text("checkpoint-A")),
                browser.page("sync_metadata").first().rows.single(),
            )

            val snapshots = Channel<io.github.mothlight.DatabasePage>(Channel.UNLIMITED)
            val job = backgroundScope.launch { browser.page("items").collect { snapshots.send(it) } }
            try {
                assertEquals(DatabaseCell.Text("before"), snapshots.receive().rows.single()[1])
                dao.rename("after")
                assertEquals(DatabaseCell.Text("after"), snapshots.receive().rows.single()[1])
            } finally { job.cancelAndJoin() }
        } finally { db.close() }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun unrelatedInvalidationDoesNotRefreshSelectedPage() = runTest {
        val db = Room.inMemoryDatabaseBuilder<TestDatabase>()
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(StandardTestDispatcher(testScheduler)).build()
        try {
            val dao = db.items()
            dao.insert(Item(1, "before", "private"))
            val browser = DatabaseBrowser(RoomDatabaseSource(db))
            var pagesRead = 0
            val pages = Channel<io.github.mothlight.DatabasePage>(Channel.UNLIMITED)
            val noteSignals = Channel<Set<String>>(Channel.UNLIMITED)
            val pageJob = backgroundScope.launch {
                browser.page("items").collect { pagesRead++; pages.send(it) }
            }
            val witness = backgroundScope.launch {
                db.invalidationTracker.createFlow("item_notes").collect { noteSignals.send(it) }
            }
            try {
                assertEquals(DatabaseCell.Text("before"), pages.receive().rows.single()[1])
                assertEquals(setOf("item_notes"), noteSignals.receive())
                dao.insertNote(ItemNote(1, 1))
                assertEquals(setOf("item_notes"), noteSignals.receive())
                runCurrent()
                assertEquals(1, pagesRead)
                dao.rename("after")
                assertEquals(DatabaseCell.Text("after"), pages.receive().rows.single()[1])
                assertEquals(2, pagesRead)
            } finally {
                pageJob.cancelAndJoin()
                witness.cancelAndJoin()
            }
        } finally { db.close() }
    }

    @Test fun pageCountAndRowsShareOneSnapshotDuringConcurrentCommit() = runTest {
        val folder = createTempDirectory("mothlight-room-page").toFile()
        val path = folder.resolve("test.db").absolutePath
        val sqlite = BundledSQLiteDriver()
        var inserted = false
        val driver = object : SQLiteDriver {
            override fun open(fileName: String): SQLiteConnection {
                val connection = sqlite.open(fileName)
                return object : SQLiteConnection by connection {
                    override fun prepare(sql: String): SQLiteStatement {
                        // This executes after the inspector finished its COUNT, but before reading rows.
                        if (!inserted && sql.endsWith("""SELECT * FROM main."items" LIMIT 0""")) {
                            sqlite.open(path).use { writer ->
                                writer.execSQL("INSERT INTO items VALUES (2, 'after', 'private')")
                            }
                            inserted = true
                        }
                        return connection.prepare(sql)
                    }
                }
            }
        }
        try {
            val db = Room.databaseBuilder<TestDatabase>(path)
                .setDriver(driver).setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
                .setQueryCoroutineContext(StandardTestDispatcher(testScheduler)).build()
            try {
                db.items().insert(Item(1, "before", "private"))
                val source = RoomDatabaseSource(db)
                val before = source.page("items", limit = 50, offset = 1)
                assertTrue(inserted)
                assertEquals(1L, before.totalRows)
                assertTrue(before.rows.isEmpty())
                val after = source.page("items", limit = 50, offset = 1)
                assertEquals(2L, after.totalRows)
                assertEquals(DatabaseCell.Text("after"), after.rows.single()[1])
            } finally { db.close() }
        } finally { folder.deleteRecursively() }
    }

    @Test fun actualRoomInvalidationRefreshesVisibleRows() = runTest {
        val db = Room.inMemoryDatabaseBuilder<TestDatabase>()
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(StandardTestDispatcher(testScheduler)).build()
        try {
            db.items().insert(Item(1, "before", "private"))
            val source = RoomDatabaseSource(db)
            assertEquals(listOf("item_notes", "items"), source.tables())
            val schema = assertIs<io.github.mothlight.DatabaseSchema.Available>(source.schema("items"))
            assertEquals(listOf("id", "name", "token"), schema.columns.map { it.name })
            assertEquals(1, schema.columns.first().primaryKeyPosition)
            assertTrue(schema.columns.all { it.notNull })
            val structure = assertIs<DatabaseStructure.Available>(source.structure("item_notes"))
            val index = structure.indexes.single()
            assertEquals("item_notes_by_item", index.name)
            assertEquals(DatabaseIndexKey.Column("itemId"), index.columns.single().key)
            val relationship = structure.foreignKeys.single()
            assertEquals("items", relationship.targetTable)
            assertEquals(DatabaseForeignKeyTarget.Column("id"), relationship.columns.single().target)
            assertEquals(DatabaseForeignKeyAction.Cascade, relationship.onDelete)
            val snapshots = Channel<io.github.mothlight.DatabasePage>(Channel.UNLIMITED)
            val job = backgroundScope.launch { DatabaseBrowser(source).page("items").collect { snapshots.send(it) } }
            assertEquals(listOf(DatabaseCell.Text("1"), DatabaseCell.Text("before"), DatabaseCell.Text("***")), snapshots.receive().rows.single())
            db.items().rename("after")
            // An observable invalidation signal, not a delay or real-time polling.
            assertEquals(listOf(DatabaseCell.Text("1"), DatabaseCell.Text("after"), DatabaseCell.Text("***")), snapshots.receive().rows.single())
            job.cancelAndJoin()
        } finally { db.close() }
    }
}
