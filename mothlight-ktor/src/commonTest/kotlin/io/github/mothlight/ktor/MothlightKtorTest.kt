package io.github.mothlight.ktor

import io.github.mothlight.*
import io.ktor.client.*
import io.ktor.client.engine.mock.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.http.content.*
import kotlinx.coroutines.test.*
import kotlinx.coroutines.*
import io.ktor.utils.io.*
import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource

@OptIn(ExperimentalCoroutinesApi::class)
class MothlightKtorTest {
    @Test fun pauseEndsOnlyObservationAndNeverAttachesOldKtorResults() = runTest {
        val mothlight = Mothlight(redactor = Redactor(captureJsonBodies = true)).apply { setEnabled(true) }
        val inspector = mothlight.network
        val timeline = OperationTimeline()
        val op = timeline.begin("synthetic capture pause")
        val incidents = IncidentRecorder(timeline, mothlight)
        val enteredA = CompletableDeferred<Unit>()
        val enteredB = CompletableDeferred<Unit>()
        val releaseA = CompletableDeferred<Unit>()
        val releaseB = CompletableDeferred<Unit>()
        val receivedC = CompletableDeferred<Unit>()
        val bodyC = ByteChannel(autoFlush = true)
        val headers = headersOf("Content-Type", "application/json")
        val engine = MockEngine(MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { request ->
                when (request.url.encodedPath) {
                    "/a" -> { enteredA.complete(Unit); releaseA.await(); respond("a", HttpStatusCode.OK) }
                    "/b" -> { enteredB.complete(Unit); releaseB.await(); respond("b", HttpStatusCode.Created) }
                    "/c" -> respond(bodyC, HttpStatusCode.Accepted, headers)
                    "/d" -> respond("d", HttpStatusCode.NonAuthoritativeInformation)
                    else -> error("Unknown fixture")
                }
            }
        })
        val client = HttpClient(engine) { installMothlight(inspector) }
        val a = async { client.get("https://example.test/a") { linkMothlightIncident(incidents, op) }.bodyAsText() }
        val b = async { client.get("https://example.test/b") { linkMothlightIncident(incidents, op) }.bodyAsText() }
        val c = async {
            client.prepareGet("https://example.test/c") { linkMothlightIncident(incidents, op) }.execute { response ->
                receivedC.complete(Unit)
                response.bodyAsText()
            }
        }
        fun row(path: String) = inspector.transactions.value.single { it.url.endsWith(path) }
        try {
            enteredA.await()
            enteredB.await()
            receivedC.await()
            assertEquals(listOf(Status.InProgress, Status.InProgress), listOf(row("/a").status, row("/b").status))
            val beforeC = row("/c")
            assertIs<Status.Completed>(beforeC.status)
            assertEquals(CapturedBody.NotCaptured, beforeC.responseBody)
            mothlight.setEnabled(false)
            releaseA.complete(Unit)
            assertEquals("a", a.await())
            mothlight.setEnabled(true)
            releaseB.complete(Unit)
            assertEquals("b", b.await())
            val hostC = """{"password":"fixture-secret","data":3}"""
            bodyC.writeStringUtf8(hostC)
            bodyC.close()
            assertEquals(hostC, c.await())
            check(client.get("https://example.test/d") { linkMothlightIncident(incidents, op) }.bodyAsText() == "d")
            advanceUntilIdle()
            val snapshot = inspector.captureSnapshot.value
            val interrupted = snapshot.rows.filter { it.id in snapshot.interrupted }
            assertEquals(setOf("a", "b"), interrupted.map { it.url.substringAfterLast('/') }.toSet())
            check(interrupted.all { it.status == Status.InProgress })
            assertEquals(setOf("c", "d"), inspector.transactions.value.map { it.url.substringAfterLast('/') }.toSet())
            assertEquals(beforeC, row("/c"))
            assertEquals(203, (row("/d").status as Status.Completed).code)
            op.succeed()
            val exported = assertIs<IncidentPreview.Ready>(incidents.preview(op.id)).json
            check(exported.contains("mothlight.incident/1"))
            assertEquals(2, Regex("unavailable").findAll(exported).count())
            assertEquals(2, Regex("statusCode").findAll(exported).count())
            assertFalse(exported.contains("in_progress"))
            inspector.clear()
            check(inspector.captureSnapshot.value.rows.isEmpty())
            check(inspector.captureSnapshot.value.interrupted.isEmpty())
        } finally {
            a.cancelAndJoin()
            b.cancelAndJoin()
            c.cancelAndJoin()
            bodyC.cancel()
            client.close()
            engine.close()
        }
    }

    @Test fun onlyExplicitlyLinkedRequestAppearsInIncident() = runTest {
        val mothlight = Mothlight().apply { setEnabled(true) }
        val timeline = OperationTimeline()
        val case = timeline.begin("synthetic run")
        val incidents = IncidentRecorder(timeline, mothlight)
        val client = HttpClient(MockEngine { request ->
            respond("unchanged", if (request.url.encodedPath == "/linked") HttpStatusCode.ServiceUnavailable else HttpStatusCode.OK)
        }) { installMothlight(mothlight.network) }
        try {
            assertEquals("unchanged", client.get("https://example.test/unlinked").bodyAsText())
            assertEquals("unchanged", client.get("https://example.test/linked") {
                linkMothlightIncident(incidents, case)
            }.bodyAsText())
            case.fail()
            assertEquals(2, mothlight.network.transactions.value.size)
            val reviewed = assertIs<IncidentPreview.Ready>(incidents.preview(case.id)).json
            assertContains(reviewed, "\"statusCode\": 503")
            assertFalse("\"statusCode\": 200" in reviewed || "example.test" in reviewed)
        } finally { client.close() }
    }

    @Test fun responseIsUnchangedAndCapturedSecretsAreMasked() = runTest {
        val inspector = NetworkInspector(redactor = Redactor(captureJsonBodies = true))
        inspector.setEnabled(true)
        val body = """{"access_token":"secret","items":[1,2]}"""
        val client = HttpClient(MockEngine { respond(body, HttpStatusCode.OK, headersOf("Content-Type", "application/json")) }) {
            installMothlight(inspector)
        }
        try {
            assertEquals(body, client.get("https://example.test/data?secret=hidden") {
                header("Authorization", "Bearer secret")
            }.bodyAsText())
            advanceUntilIdle()
            val tx = inspector.transactions.value.single()
            assertTrue(tx.startedAtMillis > 0)
            assertIs<Status.Completed>(tx.status)
            assertEquals(200, assertIs<Status.Completed>(tx.status).code)
            assertEquals("https://example.test/data", tx.url)
            assertEquals("***", tx.requestHeaders.entries.first { it.key.equals("Authorization", true) }.value)
            assertEquals(CapturedBody.Text("""{"access_token":"***","items":[1,2]}"""), tx.responseBody)
        } finally { client.close() }
    }
    @Test fun customByteArrayUploadIsReadOnlyByTransport() = runTest {
        val inspector = NetworkInspector(redactor = Redactor(captureJsonBodies = true)).apply { setEnabled(true) }
        var reads = 0
        val upload = object : OutgoingContent.ByteArrayContent() {
            override val contentType = ContentType.Application.Json
            override fun bytes(): ByteArray {
                reads++
                check(reads == 1) { "upload replayed" }
                return "{}".encodeToByteArray()
            }
        }
        val client = HttpClient(MockEngine { request ->
            assertEquals("{}", (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString())
            respond("ok")
        }) { installMothlight(inspector) }
        try {
            assertEquals("ok", client.post("https://example.test") { setBody(upload) }.bodyAsText())
            assertEquals(1, reads)
            assertEquals(CapturedBody.NotCaptured, inspector.transactions.value.single().requestBody)
        } finally { client.close() }
    }

    @Test fun lateJsonPreviewChangesNeitherResponseDurationNorIncidentReport() = runTest {
        val mothlight = Mothlight(redactor = Redactor(captureJsonBodies = true)).apply { setEnabled(true) }
        val inspector = mothlight.network
        val timeline = OperationTimeline()
        val operation = timeline.begin("Stream a fixture")
        val incidents = IncidentRecorder(timeline, mothlight)
        val channel = ByteChannel(autoFlush = true)
        val releaseBody = CompletableDeferred<Unit>()
        val responseReceived = CompletableDeferred<Unit>()
        val body = """{"access_token":"private","value":42}"""
        var now = 100L
        val time = TestTimeSource()
        val engine = MockEngine(MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler {
                now = 112L
                time += 12.milliseconds
                respond(channel, HttpStatusCode.OK, headersOf("Content-Type", "application/json"))
            }
        })
        val client = HttpClient(engine) { installMothlight(inspector, { now }, time) }
        val producer = launch {
            releaseBody.await()
            channel.writeStringUtf8(body)
            channel.close()
        }
        val call = async {
            client.prepareGet("https://example.test/stream") {
                linkMothlightIncident(incidents, operation)
            }.execute { response ->
                responseReceived.complete(Unit)
                response.bodyAsText()
            }
        }
        try {
            responseReceived.await()
            val before = inspector.transactions.value.single()
            assertEquals(Status.Completed(200, 12), before.status)
            assertEquals(CapturedBody.NotCaptured, before.responseBody)
            operation.succeed()
            val report = assertIs<IncidentPreview.Ready>(incidents.preview(operation.id)).json
            assertContains(report, "\"durationMillis\": 12")

            now = 1_600L
            time += 1_488.milliseconds
            releaseBody.complete(Unit)
            assertEquals(body, call.await())
            advanceUntilIdle()
            val after = inspector.transactions.value.single()
            assertEquals(CapturedBody.Text("""{"access_token":"***","value":42}"""), after.responseBody)
            assertEquals(before.copy(responseBody = after.responseBody), after)
            assertEquals(report, assertIs<IncidentPreview.Ready>(incidents.preview(operation.id)).json)
        } finally {
            releaseBody.complete(Unit)
            call.cancelAndJoin()
            producer.cancelAndJoin()
            client.close()
            engine.close()
        }
    }

    @Test fun oversizedStreamCaptureFinishesBeforeTheStreamEnds() = runTest {
        val inspector = NetworkInspector(redactor = Redactor(captureJsonBodies = true, bodyLimit = 32)).apply { setEnabled(true) }
        val channel = ByteChannel(autoFlush = true)
        val releasePrefix = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val received = CompletableDeferred<Unit>()
        val prefix = "{\"data\":\"" + "a".repeat(24) // Exactly bodyLimit + 1 bytes, with no following bytes yet.
        val producer = launch {
            releasePrefix.await()
            channel.writeStringUtf8(prefix)
            release.await()
            channel.writeStringUtf8("\"}")
            channel.close()
        }
        val engine = MockEngine(MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { respond(channel, HttpStatusCode.OK, headersOf("Content-Type", "application/json")) }
        })
        var now = 100L
        val time = TestTimeSource()
        val client = HttpClient(engine) { installMothlight(inspector, { now }, time) }
        val request = async {
            client.prepareGet("https://example.test").execute { response ->
                received.complete(Unit)
                release.await()
                response.bodyAsText()
            }
        }
        try {
            received.await()
            val recorded = assertIs<Status.Completed>(inspector.transactions.value.single().status)
            now += 1_500
            time += 1_500.milliseconds
            releasePrefix.complete(Unit)
            advanceUntilIdle()
            val preview = inspector.transactions.value.single()
            assertEquals(CapturedBody.TooLarge, preview.responseBody)
            assertEquals(recorded, preview.status)
            release.complete(Unit)
            assertEquals(prefix + "\"}", request.await())
        } finally {
            releasePrefix.complete(Unit)
            release.complete(Unit)
            producer.join()
            request.cancelAndJoin()
            client.close()
            engine.close()
        }
    }

    @Test fun disabledPluginPreservesResponseAndRecordsNothing() = runTest {
        val inspector = NetworkInspector()
        val client = HttpClient(MockEngine { respond("original") }) { installMothlight(inspector) }
        try {
            assertEquals("original", client.get("https://example.test").bodyAsText())
            advanceUntilIdle()
            assertTrue(inspector.transactions.value.isEmpty())
        } finally { client.close() }
    }
    @Test fun defaultCaptureOmitsBodyWhileRecordingStatus() = runTest {
        val inspector = NetworkInspector()
        inspector.setEnabled(true)
        val client = HttpClient(MockEngine { respond("private", HttpStatusCode.Created) }) { installMothlight(inspector) }
        try {
            assertEquals("private", client.get("https://example.test").bodyAsText())
            val tx = inspector.transactions.value.single()
            assertEquals(201, assertIs<Status.Completed>(tx.status).code)
            assertEquals(CapturedBody.NotCaptured, tx.responseBody)
        } finally { client.close() }
    }
    @Test fun transportFailureIsRethrownWithoutPublishingExceptionMessage() = runTest {
        val inspector = NetworkInspector()
        inspector.setEnabled(true)
        val failure = IllegalStateException("private token")
        val client = HttpClient(MockEngine { throw failure }) { installMothlight(inspector) }
        val referenceClient = HttpClient(MockEngine { throw failure })
        try {
            val expected = assertFailsWith<IllegalStateException> { referenceClient.get("https://example.test") }
            val caught = assertFailsWith<IllegalStateException> { client.get("https://example.test") }
            // Coroutine stack recovery may copy exceptions. Compare the observable client contract.
            assertEquals(expected::class, caught::class)
            assertEquals(expected.message, caught.message)
            assertEquals("TransportError", assertIs<Status.Failed>(inspector.transactions.value.single().status).error)
        } finally {
            client.close()
            referenceClient.close()
        }
    }

    @Test fun durationAndIncidentDoNotUseWallClockCorrections() = runTest {
        for (wallFinish in listOf(9_018L, 20_018L)) {
            for (fails in listOf(false, true)) {
                val mothlight = Mothlight().apply { setEnabled(true) }
                val timeline = OperationTimeline()
                val operation = timeline.begin("clock fixture")
                val incidents = IncidentRecorder(timeline, mothlight)
                val failure = IllegalStateException("private")
                var wall = 10_000L
                val time = TestTimeSource()
                val client = HttpClient(MockEngine {
                    wall = wallFinish
                    time += 18.milliseconds
                    if (fails) throw failure
                    respond("original", HttpStatusCode.OK)
                }) { installMothlight(mothlight.network, { wall }, time) }
                try {
                    if (fails) {
                        val caught = assertFailsWith<IllegalStateException> {
                            client.get("https://example.test/clock") { linkMothlightIncident(incidents, operation) }
                        }
                        assertEquals(failure.message, caught.message)
                        operation.fail()
                    } else {
                        assertEquals("original", client.get("https://example.test/clock") {
                            linkMothlightIncident(incidents, operation)
                        }.bodyAsText())
                        operation.succeed()
                    }
                    val row = mothlight.network.transactions.value.single()
                    assertEquals(10_000L, row.startedAtMillis)
                    assertEquals(if (fails) Status.Failed("TransportError", 18) else Status.Completed(200, 18), row.status)
                    assertContains(assertIs<IncidentPreview.Ready>(incidents.preview(operation.id)).json, "\"durationMillis\": 18")
                } finally { client.close() }
            }
        }
    }
}
