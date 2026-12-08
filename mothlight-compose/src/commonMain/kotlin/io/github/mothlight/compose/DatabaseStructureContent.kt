package io.github.mothlight.compose

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.mothlight.*
import io.github.mothlight.compose.resources.*
import kotlinx.coroutines.flow.catch
import org.jetbrains.compose.resources.stringResource

private sealed interface StructureState {
    data object Loading : StructureState
    data object Failed : StructureState
    data class Ready(val structure: DatabaseStructure) : StructureState
}

@Composable
internal fun DatabaseStructureContent(browser: DatabaseBrowser, table: String, section: SchemaSection, modifier: Modifier) {
    val state by produceState<StructureState>(StructureState.Loading, browser, table) {
        value = StructureState.Loading
        browser.structure(table)
            .catch { value = StructureState.Failed }
            .collect { value = StructureState.Ready(it) }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (val current = state) {
            StructureState.Loading -> Text(stringResource(Res.string.loading))
            StructureState.Failed -> Text(stringResource(Res.string.database_error))
            is StructureState.Ready -> when (val structure = current.structure) {
                DatabaseStructure.Unsupported -> Text(stringResource(Res.string.database_structure_unsupported),
                    Modifier.testTag("database-structure-unsupported"))
                is DatabaseStructure.Available -> {
                    if (structure.truncated) Text(stringResource(Res.string.database_structure_truncated))
                    SelectionContainer(Modifier.weight(1f)) {
                        key(section) {
                            LazyColumn(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                when (section) {
                                    SchemaSection.Indexes -> {
                                        if (structure.indexes.isEmpty() && !structure.truncated) item {
                                            Text(stringResource(Res.string.database_indexes_empty), Modifier.testTag("database-indexes-empty"))
                                        }
                                        items(structure.indexes, key = { it.name }) { IndexEntry(it) }
                                    }
                                    SchemaSection.ForeignKeys -> {
                                        if (structure.foreignKeys.isEmpty() && !structure.truncated) item {
                                            Text(stringResource(Res.string.database_foreign_keys_empty), Modifier.testTag("database-foreign-keys-empty"))
                                        }
                                        items(structure.foreignKeys, key = { it.id }) { ForeignKeyEntry(it) }
                                    }
                                    SchemaSection.Columns -> Unit
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun IndexEntry(index: DatabaseIndex) {
    val origin = stringResource(when (index.origin) {
        DatabaseIndexOrigin.Created -> Res.string.database_index_created
        DatabaseIndexOrigin.UniqueConstraint -> Res.string.database_index_unique_constraint
        DatabaseIndexOrigin.PrimaryKey -> Res.string.database_index_primary_key
    })
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(index.name, style = MaterialTheme.typography.titleSmall)
        val attributes = buildList {
            add(origin)
            if (index.unique) add(stringResource(Res.string.database_index_unique))
            if (index.partial) add(stringResource(Res.string.database_index_partial))
        }
        Text(attributes.joinToString(" · "), style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        index.columns.forEach { column ->
            val name = when (val term = column.key) {
                is DatabaseIndexKey.Column -> term.name
                DatabaseIndexKey.Expression -> stringResource(Res.string.database_index_expression)
                DatabaseIndexKey.RowId -> "rowid"
            }
            Text(stringResource(if (column.descending) Res.string.database_index_desc else Res.string.database_index_asc, name),
                style = MaterialTheme.typography.bodySmall)
        }
        HorizontalDivider()
    }
}

@Composable
private fun ForeignKeyEntry(key: DatabaseForeignKey) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(Res.string.database_foreign_key_target, key.targetTable), style = MaterialTheme.typography.titleSmall)
        key.columns.forEach { column ->
            val target = when (val destination = column.target) {
                is DatabaseForeignKeyTarget.Column -> destination.name
                DatabaseForeignKeyTarget.ImplicitPrimaryKey -> stringResource(Res.string.database_foreign_key_implicit_pk)
            }
            Text(stringResource(Res.string.database_foreign_key_mapping, column.sourceColumn, target),
                style = MaterialTheme.typography.bodyMedium)
        }
        Text(stringResource(Res.string.database_foreign_key_actions, key.onUpdate.sql, key.onDelete.sql),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        HorizontalDivider()
    }
}

private val DatabaseForeignKeyAction.sql: String
    get() = when (this) {
        DatabaseForeignKeyAction.NoAction -> "NO ACTION"
        DatabaseForeignKeyAction.Restrict -> "RESTRICT"
        DatabaseForeignKeyAction.SetNull -> "SET NULL"
        DatabaseForeignKeyAction.SetDefault -> "SET DEFAULT"
        DatabaseForeignKeyAction.Cascade -> "CASCADE"
    }
