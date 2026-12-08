package io.github.mothlight.memory

import android.os.Debug
import java.io.File
import java.io.IOException

actual fun readMemorySnapshot(): MemorySnapshot {
    val runtime = Runtime.getRuntime()
    return MemorySnapshot(
        heapUsedBytes = MemoryReading.bytes(runtime.totalMemory() - runtime.freeMemory()),
        heapLimitBytes = MemoryReading.limit(runtime.maxMemory()),
        auxiliaryBytes = MemoryReading.bytes(Debug.getNativeHeapAllocatedSize()),
        auxiliaryKind = AuxiliaryMemoryKind.NATIVE_HEAP,
        processBytes = processResidentBytes(),
    )
}

private fun processResidentBytes(): MemoryReading = try {
    File("/proc/self/status").bufferedReader().use { reader ->
        parseProcessResidentStatus(reader::read)
    }
} catch (_: IOException) {
    MemoryReading.Unavailable
} catch (_: SecurityException) {
    MemoryReading.Unavailable
}
