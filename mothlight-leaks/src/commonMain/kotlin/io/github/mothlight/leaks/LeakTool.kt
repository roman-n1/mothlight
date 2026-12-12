package io.github.mothlight.leaks

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.mothlight.compose.MothlightTool
import io.github.mothlight.leaks.resources.*
import org.jetbrains.compose.resources.stringResource

fun leakTool(results: LeakResults, id: String = "leaks"): MothlightTool =
    MothlightTool(id, { stringResource(Res.string.leaks_title) }) { modifier ->
        val snapshot by results.snapshot.collectAsState()
        when (val state = snapshot) {
            LeakSnapshot.NotAnalyzed -> Text(stringResource(Res.string.leaks_waiting), modifier)
            LeakSnapshot.AnalysisFailed -> Text(stringResource(Res.string.leaks_failed), modifier,
                color = MaterialTheme.colorScheme.error)
            is LeakSnapshot.Analyzed -> if (state.findings.isEmpty() && state.omittedGroups == 0) {
                Text(stringResource(Res.string.leaks_empty), modifier)
            } else {
                LeakResultsPane(state, modifier)
            }
        }
    }

@Composable
private fun LeakResultsPane(analysis: LeakSnapshot.Analyzed, modifier: Modifier) {
    var selected by remember(analysis) { mutableIntStateOf(-1) }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val wide = maxWidth >= 680.dp
        if (wide) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FindingsList(analysis, selected, { selected = it }, Modifier.weight(0.9f).fillMaxHeight())
                if (selected in analysis.findings.indices) {
                    FindingDetails(analysis.findings[selected], Modifier.weight(1.1f).fillMaxHeight())
                } else {
                    Text(stringResource(Res.string.leaks_select), Modifier.weight(1.1f))
                }
            }
        } else if (selected in analysis.findings.indices) {
            Column(Modifier.fillMaxSize()) {
                TextButton(onClick = { selected = -1 }, modifier = Modifier.testTag("leaks-back")) {
                    Text(stringResource(Res.string.leaks_back))
                }
                FindingDetails(analysis.findings[selected], Modifier.weight(1f).fillMaxWidth())
            }
        } else {
            FindingsList(analysis, selected, { selected = it }, Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun FindingsList(
    analysis: LeakSnapshot.Analyzed, selected: Int, select: (Int) -> Unit, modifier: Modifier,
) {
    LazyColumn(modifier.testTag("leaks-list"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            Text(stringResource(Res.string.leaks_groups, analysis.findings.size.toString()),
                style = MaterialTheme.typography.titleSmall)
            if (analysis.omittedGroups > 0) {
                Text(stringResource(Res.string.leaks_omitted_groups, analysis.omittedGroups.toString()))
            }
        }
        itemsIndexed(analysis.findings) { index, finding ->
            OutlinedButton(onClick = { select(index) }, modifier = Modifier.fillMaxWidth().testTag("leaks-group:$index")) {
                Column(Modifier.fillMaxWidth()) {
                    Text(label(finding.retainedClass))
                    Text(stringResource(
                        if (finding.kind == LeakKind.Application) Res.string.leaks_application else Res.string.leaks_library,
                        finding.instances.toString(),
                    ), style = MaterialTheme.typography.bodySmall)
                    if (index == selected) Text(stringResource(Res.string.leaks_selected))
                }
            }
        }
    }
}

@Composable
private fun FindingDetails(finding: LeakFinding, modifier: Modifier) {
    LazyColumn(modifier.testTag("leaks-details"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text(stringResource(Res.string.leaks_path), style = MaterialTheme.typography.titleSmall)
            if (finding.instances > 1) Text(stringResource(Res.string.leaks_representative))
            Text(stringResource(Res.string.leaks_root, label(finding.root)))
        }
        itemsIndexed(finding.references) { index, reference ->
            Column(Modifier.fillMaxWidth().testTag("leaks-edge:$index")) {
                Text(stringResource(Res.string.leaks_edge, label(reference.originClass), label(reference.reference)))
                if (reference.declaringClass.isNotEmpty() && reference.declaringClass != reference.originClass) {
                    Text(stringResource(Res.string.leaks_declared_in, reference.declaringClass),
                        style = MaterialTheme.typography.bodySmall)
                }
                if (reference.isStaticField) Text(stringResource(Res.string.leaks_static_field),
                    style = MaterialTheme.typography.bodySmall)
                if (reference.suspect) Text(stringResource(Res.string.leaks_suspect),
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (finding.omittedReferences > 0) item {
            Text(stringResource(Res.string.leaks_omitted_references, finding.omittedReferences.toString()))
        }
        item { Text(stringResource(Res.string.leaks_retained, label(finding.retainedClass))) }
    }
}

@Composable
private fun label(identifier: String): String =
    identifier.ifEmpty { stringResource(Res.string.leaks_unknown) }
