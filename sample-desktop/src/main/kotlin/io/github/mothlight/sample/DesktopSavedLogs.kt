package io.github.mothlight.sample

import io.github.mothlight.SavedLogContents
import io.github.mothlight.SavedLogReport
import io.github.mothlight.SavedLogStorage
import io.github.mothlight.SavedLogs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

internal class DesktopSavedLogStorage(private val path: Path) : SavedLogStorage {
    override suspend fun read(): SavedLogContents = withContext(Dispatchers.IO) {
        if (Files.notExists(path)) return@withContext SavedLogContents.Empty
        val bytes = Files.newInputStream(path).use { it.readNBytes(SavedLogs.MAX_STORAGE_BYTES + 1) }
        check(bytes.size <= SavedLogs.MAX_STORAGE_BYTES) { "Saved log archive exceeds size limit" }
        SavedLogContents.Json(bytes.decodeToString(throwOnInvalidSequence = true))
    }

    override suspend fun write(json: String): Unit = withContext(Dispatchers.IO) {
        val bytes = json.encodeToByteArray()
        require(bytes.size <= SavedLogs.MAX_STORAGE_BYTES)
        val parent = path.toAbsolutePath().parent
        Files.createDirectories(parent)
        val temporary = Files.createTempFile(parent, ".mothlight-logs-", ".tmp")
        try {
            Files.write(temporary, bytes)
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }
}

internal suspend fun exportDesktopSavedLogs(owner: Frame?, title: String, report: SavedLogReport, json: String) {
    val target = withContext(Dispatchers.Swing) {
        val dialog = FileDialog(owner, title, FileDialog.SAVE)
        try {
            dialog.file = "mothlight-logs-${report.createdAtMillis}.json"
            dialog.isVisible = true
            val name = dialog.file
            val directory = dialog.directory
            if (name == null || directory == null) null else File(directory, name).toPath()
        } finally {
            dialog.dispose()
        }
    } ?: return
    withContext(Dispatchers.IO) { Files.writeString(target, json) }
}
