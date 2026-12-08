package io.github.mothlight.memory

import kotlin.test.*

class ProcessResidentStatusTest {
    @Test fun readsOnlyVmRssAndConvertsKibibytes() {
        assertEquals(MemoryReading.Bytes(4_096L), parse("VmSize:\t256 kB\nVmHWM: 8 kB\nVmRSS:\t4 kB\nRssAnon: 3 kB"))
        assertEquals(MemoryReading.Bytes(0), parse("VmRSS: 0 kB"))
        assertEquals(MemoryReading.Bytes(10_240), parse("VmRSS:\t10\t kB\r\n"))
        assertEquals(MemoryReading.Unavailable, parse("VmHWM: 8 kB\nRssAnon: 3 kB"))
    }

    @Test fun rejectsMalformedUnitSignedAmountAndOverflow() {
        for (input in listOf("9", "9 KB", "9 MB", "9 bytes", "9kB", "9 kB extra", "-1 kB", "+1 kB", "3.1 kB",
            "9223372036854775808 kB", "9007199254740992 kB")) {
            assertEquals(MemoryReading.Unavailable, parse("VmRSS: $input"), input)
        }
        assertEquals(MemoryReading.Bytes((Long.MAX_VALUE / 1024) * 1024), parse("VmRSS: ${Long.MAX_VALUE / 1024} kB"))
    }

    @Test fun boundsTheInputAndSkipsAnUnrelatedLongLine() {
        assertEquals(MemoryReading.Bytes(1_024), parse("Groups: " + "1 ".repeat(200) + "\nVmRSS: 1 kB"))
        assertEquals(MemoryReading.Unavailable, parse("VmRSS: " + "0".repeat(200) + " kB"))
        var calls = 0
        assertEquals(MemoryReading.Unavailable, parseProcessResidentStatus { calls++; ' '.code })
        assertEquals(32 * 1024, calls)
    }

    private fun parse(status: String): MemoryReading {
        var index = 0
        return parseProcessResidentStatus { if (index < status.length) status[index++].code else -1 }
    }
}
