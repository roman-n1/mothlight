package io.github.mothlight.room3

import androidx.room3.RoomDatabase
import androidx.room3.deferredTransaction
import androidx.room3.useReaderConnection
import androidx.sqlite.async.step
import io.github.mothlight.*
import io.github.mothlight.sqlite.*
import kotlinx.coroutines.flow.*

/** Attach the app-owned database; this adapter never closes it or creates a global registry. */
class RoomDatabaseSource(private val database: RoomDatabase, private val redactor: Redactor = Redactor()) : DatabaseSource, DatabaseLookupPlanner, DatabasePageInvalidationSource {
    private val reader = SQLiteDatabaseSource(SqlReadExecutor { sql, maxRows ->
        database.useReaderConnection { connection ->
            connection.usePrepared(sql) { statement -> readResult(statement, maxRows) { statement.step() } }
        }
    }, { changes() }, redactor)
    override suspend fun tables() = reader.tables()
    override suspend fun page(table: String, limit: Int, offset: Int) = database.useReaderConnection { connection ->
        // Catalog, count, column discovery and row reads must use the same SQLite snapshot.
        connection.deferredTransaction {
            val inSnapshot = SQLiteDatabaseSource(SqlReadExecutor { sql, maxRows ->
                usePrepared(sql) { statement -> readResult(statement, maxRows) { statement.step() } }
            }, { changes() }, redactor)
            inSnapshot.page(table, limit, offset)
        }
    }
    override suspend fun schema(table: String) = reader.schema(table)
    override suspend fun structure(table: String) = reader.structure(table)
    override suspend fun explainLookup(table: String, column: String) = reader.explainLookup(table, column)
    override fun pageChanges(table: String): Flow<Unit> = flow {
        val observed = try {
            database.invalidationTracker.createFlow(table, emitInitialState = true)
        } catch (_: IllegalArgumentException) {
            // Preserve catalog-based refresh for an untracked selection.
            emitAll(changes())
            return@flow
        }
        emitAll(observed.map { Unit })
    }
    override fun changes(): Flow<Unit> = flow {
        val names = tables()
        if (names.isEmpty()) { emit(Unit); return@flow }
        val tracker = database.invalidationTracker
        val observed = try {
            tracker.createFlow(*names.toTypedArray(), emitInitialState = true)
        } catch (_: IllegalArgumentException) {
            // Room validates names synchronously. An uncollected flow installs no observer.
            // Keep every physical table readable, but collect only one flow for tracked names.
            val tracked = names.filter { name ->
                try {
                    tracker.createFlow(name, emitInitialState = false)
                    true
                } catch (_: IllegalArgumentException) {
                    false
                }
            }
            if (tracked.isEmpty()) { emit(Unit); return@flow }
            tracker.createFlow(*tracked.toTypedArray(), emitInitialState = true)
        }
        emitAll(observed.map { Unit })
    }
}
