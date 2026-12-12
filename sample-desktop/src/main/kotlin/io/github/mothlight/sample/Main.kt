package io.github.mothlight.sample

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import io.github.mothlight.ReportWorkflow
import io.github.mothlight.compose.*
import io.github.mothlight.sample.resources.*
import java.awt.Frame
import java.io.IOException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.jetbrains.compose.resources.stringResource

fun main() = application {
    val leaksLab = System.getenv("MOTHLIGHT_LEAKS_LAB") == "1"
    if (leaksLab) {
        Window(onCloseRequest = ::exitApplication, title = "Mothlight · Memory leaks",
            state = rememberWindowState(width = 950.dp, height = 720.dp)) {
            DemoTheme(false) { LeakLab() }
        }
        return@application
    }
    Window(onCloseRequest = ::exitApplication, title = "Лист · Mothlight demo",
        state = rememberWindowState(width = 1240.dp, height = 900.dp)) {
        var dark by remember { mutableStateOf(false) }
        val lab = remember { if (System.getenv("MOTHLIGHT_REFRESH_LAB") == "1") ReaderRefreshLab() else null }
        DemoTheme(dark) {
            if (lab == null) ReaderApp(dark, { dark = !dark }, ownerFrame = window)
            else ReaderApp(dark, { dark = !dark }, demo = lab.demo, ownerFrame = window, armRefreshFault = lab::armFault)
        }
    }
}

// The lab's operation timeline records only catalog refreshes.
private val leafRefreshWorkflow = ReportWorkflow.Key("leaf.catalog.refresh")

@Composable
internal fun ReaderApp(
    dark: Boolean,
    toggleTheme: () -> Unit,
    demo: DemoSession = remember { DemoSession() },
    ownerFrame: Frame? = null,
    armRefreshFault: (() -> Unit)? = null,
    reportFiles: DesktopReportFiles = remember { DesktopReportFiles() },
) {
    val scope = rememberCoroutineScope()
    val panelState = remember { MothlightPanelState() }
    val dockState = remember { MothlightDockState() }
    var panelVisible by remember { mutableStateOf(false) }
    var placement by remember { mutableStateOf(MothlightDockPlacement.Bottom) }
    val busy by demo.busy.collectAsState()
    val error by demo.error.collectAsState()
    val ready by demo.ready.collectAsState()
    val articles by demo.articles.collectAsState()
    val publications by demo.publications.collectAsState()
    val bookmarks by demo.bookmarks.collectAsState()
    var destination by remember { mutableStateOf(ReaderDestination.Feed) }
    var selectedArticle by remember { mutableStateOf<Article?>(null) }
    DisposableEffect(demo) { onDispose { demo.close() } }
    LaunchedEffect(demo) { demo.firstFrame(); demo.initialize() }
    val exportTitle = stringResource(Res.string.saved_log_export_title)
    val reportOpenTitle = stringResource(Res.string.report_open_file)
    val reportSaveTitle = stringResource(Res.string.report_save_file)
    val reportSaveFailed = stringResource(Res.string.report_save_failed)
    val reportMessages = remember { SnackbarHostState() }
    val reportPicker = remember { Mutex() }
    val refreshLab = armRefreshFault != null
    val tools = remember(demo, ownerFrame, exportTitle, reportOpenTitle, reportSaveTitle, reportSaveFailed,
        reportFiles, refreshLab, scope) {
        val operations = if (refreshLab) comparableOperationTimelineTool(
            demo.operationTimeline,
            workflowFor = { leafRefreshWorkflow },
            onShare = { preview ->
                scope.launch {
                    val failed = reportPicker.withLock {
                        try {
                            reportFiles.save(ownerFrame, reportSaveTitle, preview)
                            false
                        } catch (_: IOException) {
                            true
                        } catch (_: SecurityException) {
                            true
                        }
                    }
                    if (failed) reportMessages.showSnackbar(reportSaveFailed)
                }
            },
        ) else operationTimelineTool(demo.operationTimeline)
        mothlightTools(demo.mothlight) {
            tool(reportViewerTool({ reportFiles.open(ownerFrame, reportOpenTitle) }))
            tool(databaseTool(demo.databaseSource))
            tool(roomSubscriptionsTool(demo.mothlight))
            tool(operations)
            tool(savedLogsTool(demo.mothlight, demo.savedLogs, System::currentTimeMillis, { report, json ->
                exportDesktopSavedLogs(ownerFrame, exportTitle, report, json)
            }))
        }
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column {
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(Res.string.reader_name), style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.primary)
                Text(stringResource(Res.string.reader_tagline), Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = toggleTheme) { Text(stringResource(if (dark) Res.string.light_theme else Res.string.dark_theme)) }
                OutlinedButton(modifier = Modifier.testTag("debug-toggle"), onClick = { panelVisible = !panelVisible }) {
                    Text(stringResource(if (panelVisible) Res.string.hide_debug else Res.string.open_debug))
                }
            }
            if (armRefreshFault != null) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(Res.string.refresh_lab_title), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                    OutlinedButton(
                        modifier = Modifier.testTag("leaf-refresh-fault"),
                        enabled = ready && !busy,
                        onClick = { scope.launch { armRefreshFault(); demo.refresh() } },
                    ) { Text(stringResource(Res.string.refresh_lab_fail)) }
                }
            }
            HorizontalDivider()
            MothlightDock(panelVisible, Modifier.weight(1f).fillMaxWidth(), placement, dockState,
                resizeLabel = stringResource(Res.string.resize_panel),
                panel = {
                    Surface(Modifier.fillMaxSize()) {
                        Column {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(Res.string.developer_tools), Modifier.weight(1f),
                                    style = MaterialTheme.typography.labelLarge)
                                TextButton(modifier = Modifier.testTag("dock-placement"), onClick = {
                                    placement = if (placement == MothlightDockPlacement.Bottom) MothlightDockPlacement.End else MothlightDockPlacement.Bottom
                                }) { Text(stringResource(if (placement == MothlightDockPlacement.Bottom) Res.string.dock_right else Res.string.dock_bottom)) }
                                TextButton(modifier = Modifier.testTag("dock-close"), onClick = { panelVisible = false }) { Text(stringResource(Res.string.close_panel)) }
                            }
                            MothlightPanel(demo.mothlight, Modifier.weight(1f).fillMaxWidth(), tools, panelState)
                        }
                    }
                },
            ) {
                val article = selectedArticle
                if (article == null) {
                    ReaderContent(destination, { destination = it }, articles, publications, bookmarks,
                        busy, error, ready,
                        refresh = { scope.launch { if (ready) demo.refresh() else demo.initialize() } },
                        subscribe = { scope.launch { demo.toggleSubscription(it) } },
                        bookmark = { scope.launch { demo.toggleBookmark(it) } },
                        open = { selectedArticle = it })
                } else {
                    key(article.id) {
                        ArticleReader(demo, article, bookmarks.any { it.articleId == article.id }, busy,
                            back = { selectedArticle = null },
                            bookmark = { scope.launch { demo.toggleBookmark(article.id) } })
                    }
                }
            }
            FloatingMemoryOverlay(demo.mothlight)
            if (refreshLab) SnackbarHost(reportMessages)
        }
    }

}
