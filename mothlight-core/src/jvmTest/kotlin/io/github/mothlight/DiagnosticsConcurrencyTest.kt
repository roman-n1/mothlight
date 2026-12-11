package io.github.mothlight

import java.util.AbstractMap.SimpleImmutableEntry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.*

class DiagnosticsConcurrencyTest {
    @Test fun boundaryDuringRedactionCannotPublishAnOldStart() {
        for (clear in listOf(false, true)) {
            val inspector = NetworkInspector().apply { setEnabled(true) }
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            val executor = Executors.newSingleThreadExecutor()
            val headers = object : Map<String, String> by mapOf("Accept" to "application/json") {
                override val entries: Set<Map.Entry<String, String>>
                    get() {
                        entered.countDown()
                        check(release.await(10, TimeUnit.SECONDS))
                        return setOf(SimpleImmutableEntry("Accept", "application/json"))
                    }
            }
            try {
                val started = executor.submit<String> {
                    inspector.recordStart("GET", "/old", headers, CapturedBody.NotCaptured, 1)
                }
                assertTrue(entered.await(10, TimeUnit.SECONDS))
                if (clear) inspector.clear() else {
                    inspector.setEnabled(false)
                    inspector.setEnabled(true)
                }
                val fresh = inspector.recordStart("GET", "/fresh", emptyMap(), CapturedBody.NotCaptured, 2)
                release.countDown()
                assertNotEquals(fresh, started.get(10, TimeUnit.SECONDS))
                assertEquals(listOf(fresh), inspector.captureSnapshot.value.rows.map { it.id })
                assertTrue(inspector.captureSnapshot.value.interrupted.isEmpty())
            } finally {
                release.countDown()
                executor.shutdownNow()
            }
        }
    }

    @Test fun simultaneousWritersDoNotLoseStartupMilestones() {
        val startup = StartupTrace(400)
        val executor = Executors.newFixedThreadPool(4)
        val start = CountDownLatch(1)
        try {
            val jobs = (0 until 4).map { worker -> executor.submit {
                start.await()
                repeat(100) { index ->
                    val timestamp = (worker * 100 + index).toLong()
                    startup.mark("stage", timestamp)
                }
            } }
            start.countDown()
            jobs.forEach { it.get(30, TimeUnit.SECONDS) }
            assertEquals((0L until 400L).toList(), startup.spans.value.map { it.startedAtMillis })
            assertEquals(List(399) { 1L } + 0L, startup.spans.value.map { it.durationMillis })
        } finally { executor.shutdownNow() }
    }
}
