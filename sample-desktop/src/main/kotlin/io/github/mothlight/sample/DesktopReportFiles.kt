package io.github.mothlight.sample

import io.github.mothlight.MothlightReportImportLimit
import io.github.mothlight.compose.ReportFileSelection
import java.awt.FileDialog
import java.awt.Frame
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext

internal suspend fun openDesktopReport(owner: Frame?, title: String): ReportFileSelection {
    val selected = withContext(Dispatchers.Swing) {
        val dialog = FileDialog(owner, title, FileDialog.LOAD)
        try {
            dialog.isVisible = true
            dialog.files.singleOrNull()?.toPath()
        } finally {
            dialog.dispose()
        }
    } ?: return ReportFileSelection.Cancelled
    return withContext(Dispatchers.IO) { ReportFileSelection.Bytes(readDesktopReport(selected)) }
}

internal fun readDesktopReport(path: Path): ByteArray =
    Files.newInputStream(path).use { it.readNBytes(MothlightReportImportLimit + 1) }
