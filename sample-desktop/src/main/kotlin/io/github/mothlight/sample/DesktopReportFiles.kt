package io.github.mothlight.sample

import io.github.mothlight.MothlightReportImportLimit
import io.github.mothlight.compose.ReportFileSelection
import java.awt.FileDialog
import java.awt.Frame
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext

/** The host owns file dialogs; the report tools only receive or emit reviewed bytes. */
internal class DesktopReportFiles(
    private val openPath: suspend (Frame?, String) -> Path? = ::chooseReportToOpen,
    private val savePath: suspend (Frame?, String) -> Path? = ::chooseReportToSave,
) {
    suspend fun open(owner: Frame?, title: String): ReportFileSelection {
        val selected = openPath(owner, title) ?: return ReportFileSelection.Cancelled
        return withContext(Dispatchers.IO) { ReportFileSelection.Bytes(readDesktopReport(selected)) }
    }

    suspend fun save(owner: Frame?, title: String, preview: String) {
        val selected = savePath(owner, title) ?: return
        withContext(Dispatchers.IO) {
            // Do not replace an earlier baseline, even if a platform picker permits it.
            Files.write(selected, preview.encodeToByteArray(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
        }
    }
}

private suspend fun chooseReportToOpen(owner: Frame?, title: String): Path? =
    chooseReportPath(owner, title, FileDialog.LOAD)

private suspend fun chooseReportToSave(owner: Frame?, title: String): Path? =
    chooseReportPath(owner, title, FileDialog.SAVE)

private suspend fun chooseReportPath(owner: Frame?, title: String, mode: Int): Path? =
    withContext(Dispatchers.Swing) {
        val dialog = FileDialog(owner, title, mode)
        try {
            if (mode == FileDialog.SAVE) dialog.file = "mothlight-operation.json"
            dialog.isVisible = true
            dialog.files.singleOrNull()?.toPath()
        } finally {
            dialog.dispose()
        }
    }

internal fun readDesktopReport(path: Path): ByteArray =
    Files.newInputStream(path).use { it.readNBytes(MothlightReportImportLimit + 1) }
