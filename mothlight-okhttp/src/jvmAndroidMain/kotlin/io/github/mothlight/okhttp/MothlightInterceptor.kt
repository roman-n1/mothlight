package io.github.mothlight.okhttp

import io.github.mothlight.NetworkInspector
import io.github.mothlight.CapturedBody
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException

/**
 * Application interceptor for OkHttp and Retrofit. No Compose dependency.
 * Never reads or replays request bodies. Optional JSON response capture uses a bounded peek.
 */
class MothlightInterceptor internal constructor(
    private val inspector: NetworkInspector,
    private val nowMillis: () -> Long,
    private val timeSource: TimeSource,
) : Interceptor {
    constructor(inspector: NetworkInspector) : this(inspector, System::currentTimeMillis, TimeSource.Monotonic)

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!inspector.enabled.value) return chain.proceed(request)
        val start = timeSource.markNow()
        val id = inspector.recordStart(
            method = request.method,
            url = request.url.toString(),
            headers = request.headers.names().associateWith { request.headers.values(it).joinToString(", ") },
            body = CapturedBody.NotCaptured,
            now = nowMillis(),
        )
        try {
            val response = chain.proceed(request)
            // Measure the observed response before the optional synchronous body peek.
            val elapsedMillis = start.elapsedNow().inWholeMilliseconds
            inspector.recordSuccessElapsed(
                id = id,
                code = response.code,
                headers = response.headers.names().associateWith { response.headers.values(it).joinToString(", ") },
                body = capturedBody(response),
                elapsedMillis = elapsedMillis,
            )
            return response
        } catch (cause: IOException) {
            // Stable category: no credential-bearing message or reflective class name.
            inspector.recordFailureElapsed(id, "TransportError", start.elapsedNow().inWholeMilliseconds)
            throw cause
        }
    }

    private fun capturedBody(response: Response): CapturedBody {
        if (!inspector.redactor.captureJsonBodies) return CapturedBody.NotCaptured
        return try {
            val subtype = response.body.contentType()?.subtype ?: return CapturedBody.NotCaptured
            if (subtype != "json" && !subtype.endsWith("+json")) return CapturedBody.NotCaptured
            // Extra byte lets the redactor distinguish an oversized ASCII body from a complete one.
            response.peekBody(inspector.redactor.bodyLimit.toLong() + 1).use { CapturedBody.Text(it.string()) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Diagnostics must not replace a response with an observation failure.
            CapturedBody.NotCaptured
        }
    }
}
