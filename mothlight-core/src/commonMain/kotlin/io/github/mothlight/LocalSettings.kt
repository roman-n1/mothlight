package io.github.mothlight

enum class LocalSettingKind { Boolean, Integer, Decimal, Text, Collection, Other }

sealed interface LocalSettingValue {
    data object Hidden : LocalSettingValue
    data class Preview(val text: String, val truncated: Boolean) : LocalSettingValue
}

data class LocalSetting(val key: String, val kind: LocalSettingKind, val value: LocalSettingValue)
data class LocalSettingsSnapshot(val entries: List<LocalSetting>, val omitted: Int)

/**
 * Reads one explicitly attached store. Supply only app-owned settings with static,
 * non-sensitive keys. No write, persistence, history or automatic refresh.
 *
 * Values are hidden unless the host explicitly allows their keys. Known secret
 * keys are still hidden. Only scalar data can be previewed; other values are
 * neither traversed nor stringified. Read on an appropriate dispatcher in [readValues].
 */
class LocalSettingsSource(
    visibleValues: Set<String> = emptySet(),
    private val redactor: Redactor = Redactor(),
    private val readValues: suspend () -> Map<String, *>,
) {
    private val visible = visibleValues.toSet()

    suspend fun snapshot(): LocalSettingsSnapshot {
        val values = readValues()
        val keys = values.keys.asSequence().filter { key ->
            key.isNotBlank() && key.length <= 120 && key.none(::unsafeSettingCharacter)
        }.sorted().take(128).toList()
        return LocalSettingsSnapshot(keys.map { key -> setting(key, values.getValue(key) ?: MissingLocalSettingValue) }, values.size - keys.size)
    }

    private fun setting(key: String, value: Any): LocalSetting {
        val kind = when (value) {
            is Boolean -> LocalSettingKind.Boolean
            is Byte, is Short, is Int, is Long -> LocalSettingKind.Integer
            is Float, is Double -> LocalSettingKind.Decimal
            is String -> LocalSettingKind.Text
            is Collection<*>, is Map<*, *> -> LocalSettingKind.Collection
            else -> LocalSettingKind.Other
        }
        val preview = if (key !in visible || redactor.sensitive(key)) LocalSettingValue.Hidden else when (value) {
            is String -> LocalSettingValue.Preview(value.take(160).filterNot(::unsafeSettingCharacter), value.length > 160)
            is Boolean, is Byte, is Short, is Int, is Long, is Float, is Double ->
                LocalSettingValue.Preview(value.toString(), false)
            else -> LocalSettingValue.Hidden
        }
        return LocalSetting(key, kind, preview)
    }
}

private fun unsafeSettingCharacter(char: Char): Boolean =
    char.isISOControl() || char in '\u202A'..'\u202E' || char in '\u2066'..'\u2069'

private data object MissingLocalSettingValue
