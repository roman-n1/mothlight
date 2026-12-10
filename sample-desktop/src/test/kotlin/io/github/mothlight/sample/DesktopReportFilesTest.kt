package io.github.mothlight.sample

import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import kotlin.io.path.createTempDirectory
import kotlin.test.*
import kotlinx.coroutines.runBlocking

class DesktopReportFilesTest {
    @Test fun cancelledSaveCreatesNothingAndAnExistingFileIsNeverReplaced() = runBlocking {
        val dir = createTempDirectory("leaf-report-save")
        try {
            DesktopReportFiles(savePath = { _, _ -> null }).save(null, "Save", "{}")
            Files.list(dir).use { assertEquals(0L, it.count()) }

            val report = dir.resolve("baseline.json")
            val files = DesktopReportFiles(savePath = { _, _ -> report })
            files.save(null, "Save", """{"name":"Лист"}""")
            assertFailsWith<FileAlreadyExistsException> { files.save(null, "Save", "{}") }
            assertContentEquals("""{"name":"Лист"}""".encodeToByteArray(), Files.readAllBytes(report))
        } finally {
            dir.toFile().deleteRecursively()
        }
        Unit
    }
}
