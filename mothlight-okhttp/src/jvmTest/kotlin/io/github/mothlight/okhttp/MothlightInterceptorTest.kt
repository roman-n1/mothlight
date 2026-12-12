package io.github.mothlight.okhttp

import io.github.mothlight.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSink
import okio.Source
import okio.Timeout
import okio.buffer
import retrofit2.Call
import retrofit2.Retrofit
import retrofit2.http.GET
import java.io.IOException
import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource

class MothlightInterceptorTest {
    interface Api { @GET("items?token=secret") fun items(): Call<ResponseBody> }
    private fun client(inspector: NetworkInspector, terminal: Interceptor): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(MothlightInterceptor(inspector)).addInterceptor(terminal).build()
    private fun response(chain: Interceptor.Chain, body: String = """{"token":"secret","ok":true}"""): Response =
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .header("Set-Cookie", "session=secret").body(body.toResponseBody("application/json".toMediaType())).build()
    @Test fun retrofitReceivesOriginalResponseWhilePanelGetsRedactedCopy() {
        val inspector = NetworkInspector(redactor = Redactor(captureJsonBodies = true))
        inspector.setEnabled(true)
        val client = client(inspector) { response(it) }
        val api = Retrofit.Builder().baseUrl("https://example.test/").client(client).build().create(Api::class.java)
        val result = api.items().execute()
        result.body()!!.use { assertEquals("""{"token":"secret","ok":true}""", it.string()) }
        val tx = inspector.transactions.value.single()
        assertTrue(tx.startedAtMillis > 0)
        assertIs<Status.Completed>(tx.status)
        assertEquals("https://example.test/items", tx.url)
        assertEquals("***", tx.responseHeaders["set-cookie"] ?: tx.responseHeaders["Set-Cookie"])
        assertEquals(CapturedBody.Text("""{"token":"***","ok":true}"""), tx.responseBody)
    }
    @Test fun synchronousJsonPeekAddsNoTimeToTheRecordedResponseBoundary() {
        for (capture in listOf(false, true)) {
            val inspector = NetworkInspector(redactor = Redactor(captureJsonBodies = capture)).apply { setEnabled(true) }
            val original = """{"token":"secret","ok":true}"""
            val upstream = Buffer().writeUtf8(original)
            var clock = 100L
            val time = TestTimeSource()
            var bodyReads = 0
            var hostCalls = 0
            val body = object : ResponseBody() {
                private val stream = object : Source {
                    override fun read(sink: Buffer, byteCount: Long): Long {
                        if (upstream.size > 0) {
                            bodyReads++
                            clock += 1_500
                            time += 1_500.milliseconds
                        }
                        return upstream.read(sink, byteCount)
                    }
                    override fun timeout(): Timeout = Timeout.NONE
                    override fun close() = Unit
                }.buffer()
                override fun source() = stream
                override fun contentType(): MediaType = "application/json".toMediaType()
                override fun contentLength(): Long = original.encodeToByteArray().size.toLong()
            }
            val client = OkHttpClient.Builder()
                .addInterceptor(MothlightInterceptor(inspector, { clock }, time))
                .addInterceptor {
                    hostCalls++
                    clock += 18
                    time += 18.milliseconds
                    response(it).newBuilder().body(body).build()
                }.build()
            client.newCall(Request.Builder().url("https://example.test/items").build()).execute().use {
                assertSame(body, it.body)
                assertEquals(if (capture) 1 else 0, bodyReads)
                assertEquals(original, it.body.string())
            }
            assertEquals(1, hostCalls)
            assertEquals(1, bodyReads)
            assertEquals(1_618L, clock)
            val tx = inspector.transactions.value.single()
            assertEquals(Status.Completed(200, 18), tx.status, "JSON capture enabled: $capture")
            assertEquals(if (capture) CapturedBody.Text("""{"token":"***","ok":true}""") else CapturedBody.NotCaptured, tx.responseBody)
        }
    }

    @Test fun transportFailureUsesTheTimeItWasObserved() {
        val inspector = NetworkInspector().apply { setEnabled(true) }
        val failure = IOException("private secret")
        var clock = 100L
        val time = TestTimeSource()
        val client = OkHttpClient.Builder()
            .addInterceptor(MothlightInterceptor(inspector, { clock }, time))
            .addInterceptor {
                clock += 18
                time += 18.milliseconds
                throw failure
            }.build()
        val caught = assertFailsWith<IOException> {
            client.newCall(Request.Builder().url("https://example.test").build()).execute()
        }
        assertSame(failure, caught)
        assertEquals(Status.Failed("TransportError", 18), inspector.transactions.value.single().status)
    }

    @Test fun brokenCaptureMetadataDoesNotReplaceSuccessfulResponse() {
        val inspector = NetworkInspector(redactor = Redactor(captureJsonBodies = true))
        inspector.setEnabled(true)
        val body = object : ResponseBody() {
            private val data = Buffer().writeUtf8("original")
            override fun contentType(): MediaType = error("metadata unavailable")
            override fun contentLength() = 8L
            override fun source() = data
        }
        client(inspector) { response(it).newBuilder().body(body).build() }
            .newCall(Request.Builder().url("https://example.test").build()).execute().use {
                assertEquals(200, it.code)
                assertSame(body, it.body)
                assertEquals("original", it.body.source().readUtf8())
            }
        val tx = inspector.transactions.value.single()
        assertIs<Status.Completed>(tx.status)
        assertEquals(CapturedBody.NotCaptured, tx.responseBody)
    }

    @Test fun disabledInterceptorStillReturnsResponseWithoutRecording() {
        val inspector = NetworkInspector()
        client(inspector) { response(it) }.newCall(Request.Builder().url("https://example.test").build()).execute().use {
            assertEquals(200, it.code)
            assertNotNull(it.body.string())
        }
        assertTrue(inspector.transactions.value.isEmpty())
    }
    @Test fun transportFailureIsRethrownAndMessageIsNotRetained() {
        val inspector = NetworkInspector()
        inspector.setEnabled(true)
        val failure = IOException("private secret")
        val client = client(inspector) { throw failure }
        val caught = assertFailsWith<IOException> {
            client.newCall(Request.Builder().url("https://example.test").build()).execute()
        }
        assertSame(failure, caught)
        assertEquals("TransportError", assertIs<Status.Failed>(inspector.transactions.value.single().status).error)
    }
    @Test fun oneShotUploadIsNotReadByInspector() {
        val inspector = NetworkInspector(redactor = Redactor(captureJsonBodies = true))
        inspector.setEnabled(true)
        var writes = 0
        val body = object : RequestBody() {
            override fun contentType(): MediaType = "application/json".toMediaType()
            override fun isOneShot(): Boolean = true
            override fun writeTo(sink: BufferedSink) { writes++; sink.writeUtf8("upload") }
        }
        val client = client(inspector) {
            val sent = Buffer()
            it.request().body!!.writeTo(sent)
            assertEquals("upload", sent.readUtf8())
            response(it)
        }
        client.newCall(Request.Builder().url("https://example.test").post(body).build()).execute().close()
        assertEquals(1, writes)
        assertEquals(CapturedBody.NotCaptured, inspector.transactions.value.single().requestBody)
    }
    @Test fun largeBodyIsOmittedAndOriginalRemainsReadable() {
        val inspector = NetworkInspector(redactor = Redactor(captureJsonBodies = true, bodyLimit = 32))
        inspector.setEnabled(true)
        val original = """{"data":"${"a".repeat(100)}"}"""
        client(inspector) { response(it, original) }.newCall(Request.Builder().url("https://example.test").build()).execute().use {
            assertEquals(original, it.body.string())
        }
        assertEquals(CapturedBody.TooLarge, inspector.transactions.value.single().responseBody)
    }

    @Test fun responseAndFailureDurationDoNotUseWallClockCorrections() {
        for (wallFinish in listOf(9_018L, 20_018L)) {
            for (fails in listOf(false, true)) {
                val inspector = NetworkInspector().apply { setEnabled(true) }
                val failure = IOException("private")
                var wall = 10_000L
                val time = TestTimeSource()
                val client = OkHttpClient.Builder()
                    .addInterceptor(MothlightInterceptor(inspector, { wall }, time))
                    .addInterceptor {
                        wall = wallFinish
                        time += 18.milliseconds
                        if (fails) throw failure
                        response(it)
                    }.build()
                val call = client.newCall(Request.Builder().url("https://example.test/clock").build())
                if (fails) assertSame(failure, assertFailsWith<IOException> { call.execute() })
                else call.execute().use { assertEquals(200, it.code) }
                val row = inspector.transactions.value.single()
                assertEquals(10_000L, row.startedAtMillis)
                assertEquals(if (fails) Status.Failed("TransportError", 18) else Status.Completed(200, 18), row.status)
            }
        }
    }
}
