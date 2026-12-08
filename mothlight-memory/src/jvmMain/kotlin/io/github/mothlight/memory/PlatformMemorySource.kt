package io.github.mothlight.memory

import java.io.File
import java.lang.management.ManagementFactory

actual fun readMemorySnapshot(): MemorySnapshot {
    val runtime = Runtime.getRuntime()
    val nonHeap = try { MemoryReading.bytes(ManagementFactory.getMemoryMXBean().nonHeapMemoryUsage.used) } catch (_: Exception) { MemoryReading.Unavailable }
    return MemorySnapshot(
        heapUsedBytes = MemoryReading.bytes(runtime.totalMemory() - runtime.freeMemory()),
        heapLimitBytes = MemoryReading.limit(runtime.maxMemory()),
        auxiliaryBytes = nonHeap,
        auxiliaryKind = AuxiliaryMemoryKind.JVM_NON_HEAP,
        processBytes = processResidentBytes(),
    )
}

private fun processResidentBytes(): MemoryReading = try {
    val os = System.getProperty("os.name").orEmpty().lowercase()
    when {
        os.contains("linux") -> File("/proc/self/status").bufferedReader().use { reader ->
            parseProcessResidentStatus(reader::read)
        }
        else -> MemoryReading.Unavailable
    }
} catch (_: Exception) {
    MemoryReading.Unavailable
}
