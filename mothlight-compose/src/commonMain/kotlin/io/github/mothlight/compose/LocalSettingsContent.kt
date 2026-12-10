package io.github.mothlight.compose

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.mothlight.*
import io.github.mothlight.compose.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.jetbrains.compose.resources.stringResource

/** Add an explicit, read-only snapshot of one host-selected local settings store. */
fun localSettingsTool(source: LocalSettingsSource, id: String = "local-settings"): MothlightTool =
    MothlightTool(id, { stringResource(Res.string.local_settings_title) }) { modifier ->
        key(source) { LocalSettingsContent(source, modifier) }
    }

private sealed interface SettingsState {
    data object Loading : SettingsState
    data object Unavailable : SettingsState
    data class Ready(val snapshot: LocalSettingsSnapshot) : SettingsState
}

@Composable
private fun LocalSettingsContent(source: LocalSettingsSource, modifier: Modifier) {
    var generation by remember { mutableStateOf(0L) }
    var query by remember { mutableStateOf("") }
    val state by produceState<SettingsState>(SettingsState.Loading, source, generation) {
        value = SettingsState.Loading
        value = try {
            val snapshot = source.snapshot()
            currentCoroutineContext().ensureActive()
            SettingsState.Ready(snapshot)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            SettingsState.Unavailable
        }
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(query, { query = it.take(120) },
                Modifier.weight(1f).testTag("local-settings-search"), singleLine = true,
                label = { Text(stringResource(Res.string.local_settings_find)) })
            TextButton(onClick = { generation++ }, enabled = state !is SettingsState.Loading,
                modifier = Modifier.testTag("local-settings-refresh")) {
                Text(stringResource(Res.string.local_settings_refresh))
            }
        }
        when (val current = state) {
            SettingsState.Loading -> Text(stringResource(Res.string.loading))
            SettingsState.Unavailable -> Text(stringResource(Res.string.local_settings_unavailable),
                color = MaterialTheme.colorScheme.error)
            is SettingsState.Ready -> {
                val snapshot = current.snapshot
                if (snapshot.omitted > 0) Text(stringResource(Res.string.local_settings_omitted, snapshot.omitted.toString()))
                val filtered = remember(snapshot, query) { snapshot.entries.filter { it.key.contains(query.trim(), ignoreCase = true) } }
                if (filtered.isEmpty()) Text(stringResource(
                    if (snapshot.entries.isEmpty() && snapshot.omitted == 0) Res.string.local_settings_empty
                    else Res.string.local_settings_no_matches,
                ))
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    items(filtered, key = { it.key }) { row ->
                        Column(Modifier.fillMaxWidth()) {
                            Text(row.key, style = MaterialTheme.typography.titleSmall)
                            val type = stringResource(when (row.kind) {
                                LocalSettingKind.Boolean -> Res.string.local_settings_bool
                                LocalSettingKind.Integer -> Res.string.local_settings_integer
                                LocalSettingKind.Decimal -> Res.string.local_settings_decimal
                                LocalSettingKind.Text -> Res.string.local_settings_text
                                LocalSettingKind.Collection -> Res.string.local_settings_collection
                                LocalSettingKind.Other -> Res.string.local_settings_other
                            })
                            val preview = when (val value = row.value) {
                                LocalSettingValue.Hidden -> stringResource(Res.string.local_settings_hidden)
                                is LocalSettingValue.Preview -> if (value.truncated) value.text + "…" else value.text
                            }
                            Text(stringResource(Res.string.local_settings_row_value, type, preview),
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}
