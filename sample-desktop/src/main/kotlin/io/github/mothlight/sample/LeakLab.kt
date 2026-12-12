package io.github.mothlight.sample

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.mothlight.Mothlight
import io.github.mothlight.compose.MothlightPanel
import io.github.mothlight.compose.MothlightTools
import io.github.mothlight.leaks.*
import io.github.mothlight.sample.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun LeakLab() {
    val mothlight = remember { Mothlight() }
    val results = remember { LeakResults() }
    val tools = remember { MothlightTools(listOf(leakTool(results))) }
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Text(stringResource(Res.string.leaks_lab_title), style = MaterialTheme.typography.titleLarge)
        FlowRow {
            TextButton(onClick = { results.replace(demoFindings) }) { Text(stringResource(Res.string.leaks_lab_load)) }
            TextButton(onClick = { results.replace(emptyList()) }) { Text(stringResource(Res.string.leaks_lab_empty)) }
        }
        MothlightPanel(mothlight, Modifier.fillMaxWidth().weight(1f), tools)
    }
}

private val demoFindings = listOf(
    LeakFinding(LeakKind.Application, "demo.ReaderScreen", 2, "STICKY_CLASS", listOf(
        LeakReference("demo.ScreenCache", "active", false, "demo.ScreenCache", isStaticField = true),
        LeakReference("demo.CallbackRegistry", "listener", true, "demo.BaseRegistry"),
    )),
    LeakFinding(LeakKind.Library, "demo.LegacyView", 1, "THREAD_OBJECT", listOf(
        LeakReference("demo.LegacyWorker", "oldView", true),
    )),
)
