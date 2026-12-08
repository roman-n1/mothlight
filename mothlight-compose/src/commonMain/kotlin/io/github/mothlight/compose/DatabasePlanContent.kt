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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

private sealed interface PlanColumns {
    data object Loading : PlanColumns
    data object Failed : PlanColumns
    data class Ready(val schema: DatabaseSchema) : PlanColumns
}

private sealed interface LookupSelection {
    data object Prompt : LookupSelection
    data class Column(val name: String) : LookupSelection
}

private sealed interface LookupState {
    data object Idle : LookupState
    data object Running : LookupState
    data object Failed : LookupState
    data class Ready(val plan: DatabaseLookupPlan) : LookupState
}

@Composable
internal fun DatabasePlanContent(browser: DatabaseBrowser, planner: DatabaseLookupPlanner, table: String, modifier: Modifier) {
    val columns by produceState<PlanColumns>(PlanColumns.Loading, browser, table) {
        browser.schema(table).catch { value = PlanColumns.Failed }.collect { value = PlanColumns.Ready(it) }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(Res.string.database_plan_scope), style = MaterialTheme.typography.bodySmall)
        when (val current = columns) {
            PlanColumns.Loading -> Text(stringResource(Res.string.loading))
            PlanColumns.Failed -> Text(stringResource(Res.string.database_error))
            is PlanColumns.Ready -> when (val schema = current.schema) {
                DatabaseSchema.Unsupported -> Text(stringResource(Res.string.database_schema_unsupported))
                is DatabaseSchema.Available -> {
                    if (schema.truncated) Text(stringResource(Res.string.database_plan_column_limit))
                    val selectable = remember(schema.columns) { schema.columns.filter { it.kind != DatabaseColumnKind.Hidden }.map { it.name } }
                    if (selectable.isEmpty()) Text(stringResource(Res.string.database_plan_no_columns))
                    else key(table, selectable) { LookupControls(planner, table, selectable, Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun LookupControls(planner: DatabaseLookupPlanner, table: String, columns: List<String>, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    var selection by remember(columns) { mutableStateOf<LookupSelection>(LookupSelection.Prompt) }
    var state by remember(columns) { mutableStateOf<LookupState>(LookupState.Idle) }
    var menu by remember(columns) { mutableStateOf(false) }
    val chosen = selection
    val running = state == LookupState.Running
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box {
            OutlinedButton(onClick = { menu = true }, enabled = !running, modifier = Modifier.testTag("database-plan-column")) {
                Text(when (chosen) {
                    LookupSelection.Prompt -> stringResource(Res.string.database_plan_column)
                    is LookupSelection.Column -> chosen.name
                })
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                columns.forEach { column ->
                    DropdownMenuItem(text = { Text(column) }, onClick = {
                        menu = false
                        if (selection != LookupSelection.Column(column)) {
                            selection = LookupSelection.Column(column)
                            state = LookupState.Idle
                        }
                    })
                }
            }
        }
        Button(enabled = chosen is LookupSelection.Column && !running, modifier = Modifier.testTag("database-plan-run"), onClick = {
            if (chosen is LookupSelection.Column && state != LookupState.Running) {
                state = LookupState.Running
                scope.launch {
                    state = try {
                        LookupState.Ready(planner.explainLookup(table, chosen.name))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        LookupState.Failed
                    }
                }
            }
        }) { Text(stringResource(Res.string.database_plan_run)) }
        when (val current = state) {
            LookupState.Idle -> Unit
            LookupState.Running -> Text(stringResource(Res.string.loading))
            LookupState.Failed -> Text(stringResource(Res.string.database_plan_failed))
            is LookupState.Ready -> {
                if (current.plan.truncated) Text(stringResource(Res.string.database_plan_truncated))
                if (current.plan.steps.isEmpty()) Text(stringResource(Res.string.database_plan_no_steps))
                else SelectionContainer(Modifier.weight(1f)) {
                    LazyColumn(Modifier.testTag("database-plan-steps"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(current.plan.steps) { description -> Text(description, style = MaterialTheme.typography.bodyMedium) }
                    }
                }
            }
        }
    }
}
