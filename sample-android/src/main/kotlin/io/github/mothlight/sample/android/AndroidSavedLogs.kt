package io.github.mothlight.sample.android

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.util.AtomicFile
import androidx.core.content.FileProvider
import io.github.mothlight.SavedLogContents
import io.github.mothlight.SavedLogStorage
import io.github.mothlight.SavedLogs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.TimeUnit

internal class AndroidSavedLogStorage(private val path: File) : SavedLogStorage {
    private val file = AtomicFile(path)

    override suspend fun read(): SavedLogContents = withContext(Dispatchers.IO) {
        val input = try {
            file.openRead()
        } catch (missing: FileNotFoundException) {
            if (!path.exists()) return@withContext SavedLogContents.Empty
            throw missing
        }
        val bytes = input.use {
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = it.read(buffer)
                if (count < 0) break
                check(output.size() + count <= SavedLogs.MAX_STORAGE_BYTES) { "Saved log archive exceeds size limit" }
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        }
        SavedLogContents.Json(bytes.decodeToString(throwOnInvalidSequence = true))
    }

    override suspend fun write(json: String): Unit = withContext(Dispatchers.IO) {
        val bytes = json.encodeToByteArray()
        require(bytes.size <= SavedLogs.MAX_STORAGE_BYTES)
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (failure: Throwable) {
            file.failWrite(stream)
            throw failure
        }
    }
}

class DemoLogFileProvider : FileProvider()

internal suspend fun Activity.shareSavedLogs(json: String) {
    val export = withContext(Dispatchers.IO) {
        val directory = File(cacheDir, "mothlight-log-exports")
        check(directory.isDirectory || directory.mkdirs()) { "Cannot create log export directory" }
        val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
        directory.listFiles().orEmpty().filter { it.isFile && it.name.startsWith("mothlight-logs-") }
            .sortedByDescending { it.lastModified() }.forEachIndexed { index, previous ->
                if (index >= 7 || previous.lastModified() < cutoff) previous.delete()
            }
        File.createTempFile("mothlight-logs-", ".json", directory).also { target ->
            try { target.writeText(json) } catch (failure: Throwable) { target.delete(); throw failure }
        }
    }
    val uri = FileProvider.getUriForFile(this, "${packageName}.mothlight-log-exports", export)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "application/json"
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newUri(contentResolver, export.name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    startActivity(Intent.createChooser(send, null))
}
