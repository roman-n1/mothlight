package io.github.mothlight.crash

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopCrashSupervisorTest {
    @Test fun observesAbruptNonzeroExitFromActualChild() = runBlocking {
        val outcome = withTimeout(10_000) {
            superviseDesktopCrashChild({ fixture("halt") }, { 1234L })
        }
        assertEquals(
            DesktopCrashOutcome.Observed(CrashReport(CrashKind.ProcessExited, 1234, "exit-74")),
            outcome,
        )
    }

    @Test fun aNormalChildCloseDoesNotProduceCrashMetadata() = runBlocking {
        assertEquals(
            DesktopCrashOutcome.CleanExit,
            withTimeout(10_000) { superviseDesktopCrashChild { fixture("close") } },
        )
    }

    @Test fun aLaunchFailureIsNotMisclassifiedAsAProcessExit() = runBlocking {
        assertEquals(
            DesktopCrashOutcome.LaunchFailed,
            superviseDesktopCrashChild { throw IOException("Do not retain this message") },
        )
    }

    @Test fun cancellingWaitTerminatesOnlyTheOwnedChild() = runBlocking {
        val started = CompletableDeferred<Process>()
        val monitoring = async {
            superviseDesktopCrashChild { fixture("wait").also { started.complete(it) } }
        }
        val child = withTimeout(10_000) { started.await() }
        try {
            assertTrue(child.isAlive)
            withTimeout(10_000) { monitoring.cancelAndJoin() }
            assertFalse(child.isAlive)
        } finally {
            if (child.isAlive) child.destroyForcibly()
        }
    }

    private fun fixture(mode: String): Process {
        val javaBin = Path.of(System.getProperty("java.home"), "bin")
        val java = javaBin.resolve("java")
        val executable = if (Files.isExecutable(java)) java else javaBin.resolve("java.exe")
        val classpath = listOf(DesktopCrashChildFixture::class.java, KotlinVersion::class.java)
            .joinToString(File.pathSeparator) { Path.of(it.protectionDomain.codeSource.location.toURI()).toString() }
        return ProcessBuilder(executable.toString(), "-cp", classpath, DesktopCrashChildFixture::class.java.name, mode)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
    }
}

internal object DesktopCrashChildFixture {
    @JvmStatic fun main(args: Array<String>) {
        when (args.single()) {
            "halt" -> Runtime.getRuntime().halt(74)
            "close" -> Unit
            "wait" -> Thread.sleep(Long.MAX_VALUE)
            else -> error("Unknown fixture mode")
        }
    }
}
