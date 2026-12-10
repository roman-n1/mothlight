package io.github.mothlight.sample

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.atomic.AtomicReference
import kotlin.io.path.createTempDirectory

/** The sample-only failure lab never opens the normal Reader database or connects to DEV. */
internal class ReaderRefreshLab {
    private enum class Revision { A, BreakOnce, B }

    private val revision = AtomicReference(Revision.A)
    private val directory = createTempDirectory("mothlight-leaf-lab").toFile()
    val demo = DemoSession(directory.resolve("reader.db"), fixtureEngine(), onClosed = { directory.deleteRecursively() })

    fun armFault() { revision.set(Revision.BreakOnce) }

    private fun fixtureEngine() = MockEngine { request ->
        val body = when (request.url.encodedPath) {
            "/api/articles/1" -> """{"id":1,"body_html":"<p>Fictional article for the local refresh lab.</p>"}"""
            "/api/articles" -> when (request.url.parameters["tag"]) {
                "design" -> designFeed(if (revision.get() == Revision.A) TITLE_A else TITLE_B)
                "kotlin" -> "[]"
                "webdev" -> if (revision.compareAndSet(Revision.BreakOnce, Revision.B)) "{}" else "[]"
                else -> error("Unexpected fixture feed")
            }
            else -> error("Unexpected fixture path")
        }
        respond(body, HttpStatusCode.OK, headersOf("Content-Type", "application/json"))
    }

    private fun designFeed(title: String) = buildJsonArray {
        add(buildJsonObject {
            put("id", ARTICLE_ID)
            put("title", title)
            put("description", "A fictional article stored in the lab database.")
            put("url", "https://dev.to/fixture/mothlight-leaf")
            put("reading_time_minutes", 1)
            put("user", buildJsonObject { put("name", "Leaf fixture") })
        })
    }.toString()

    companion object {
        const val ARTICLE_ID = 1L
        const val TITLE_A = "Field notes · revision A"
        const val TITLE_B = "Field notes · revision B"
    }
}
