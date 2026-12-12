package io.github.mothlight

import kotlinx.coroutines.flow.StateFlow

/** Own one instance in your application graph. No process-global registries or collectors. */
class Mothlight(capacity: Int = 200, redactor: Redactor = Redactor(), memoryOverlayStore: MemoryOverlayStore = TransientMemoryOverlayStore) {
    val memoryOverlay = MemoryOverlaySettings(memoryOverlayStore)
    val network = NetworkInspector(capacity, redactor)
    val enabled: StateFlow<Boolean> = network.enabled
    val webSockets = WebSocketTrace(capacity, redactor) { enabled.value }
    val logs = ProbeFeed<LogEntry>(capacity) { enabled.value }
    val sql = SqlTraceRecorder(capacity, enabled = { enabled.value }).also { it.setCaptureEnabled(enabled.value) }
    val startup = StartupTrace(capacity) { enabled.value }
    val roomSubscriptions = RoomSubscriptions(capacity)
    fun setEnabled(value: Boolean) {
        sql.setCaptureEnabled(value)
        roomSubscriptions.setEnabled(value)
        network.setEnabled(value)
        webSockets.setCaptureEnabled(value)
    }
    fun clear() {
        network.clear()
        webSockets.clear()
        logs.clear()
        sql.clear()
        startup.clear()
        roomSubscriptions.clear()
    }
}

enum class LogLevel { DEBUG, INFO, WARN, ERROR }

/** Messages must be scrubbed by the host before recording. IDs must be unique within a feed. */
data class LogEntry(val id: String, val timestampMillis: Long, val level: LogLevel, val tag: String, val message: String)
