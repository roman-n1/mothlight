package io.github.mothlight.memory

/**
 * Read Linux/Android's current-process VmRSS, a kernel resident-size counter,
 * not proportional set size or independently additive to heap measurements.
 */
internal fun parseProcessResidentStatus(read: () -> Int): MemoryReading {
    val line = StringBuilder()
    var tooLong = false
    repeat(MAX_STATUS_CHARS) {
        val next = read()
        if (next < 0 || next == '\n'.code) {
            if (line.startsWith(VM_RSS_PREFIX)) {
                return if (tooLong) MemoryReading.Unavailable else parseResidentLine(line.toString())
            }
            if (next < 0) return MemoryReading.Unavailable
            line.clear()
            tooLong = false
        } else if (line.length < MAX_LINE_CHARS) {
            line.append(next.toChar())
        } else {
            tooLong = true
        }
    }
    return MemoryReading.Unavailable
}

private fun parseResidentLine(line: String): MemoryReading {
    val value = line.substring(VM_RSS_PREFIX.length).trim()
    val separator = value.indexOfFirst { it == ' ' || it == '\t' }
    if (separator < 1 || value.substring(separator).trim() != "kB") return MemoryReading.Unavailable
    val amount = value.substring(0, separator)
    if (amount.any { it !in '0'..'9' }) return MemoryReading.Unavailable
    val kib = amount.toLongOrNull() ?: return MemoryReading.Unavailable
    if (kib > Long.MAX_VALUE / BYTES_PER_KIB) return MemoryReading.Unavailable
    return MemoryReading.Bytes(kib * BYTES_PER_KIB)
}

private const val VM_RSS_PREFIX = "VmRSS:"
private const val BYTES_PER_KIB = 1024L
private const val MAX_STATUS_CHARS = 32 * 1024
private const val MAX_LINE_CHARS = 128
