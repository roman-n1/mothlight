package io.github.mothlight.sample.android

import android.content.SharedPreferences

internal const val DemoCompactModeKey = "compact_mode"

/** Host-owned demo control. The inspector remains read-only. */
internal fun SharedPreferences.advanceDemoCompactMode() {
    val update = edit()
    when {
        !contains(DemoCompactModeKey) -> update.putBoolean(DemoCompactModeKey, false)
        !getBoolean(DemoCompactModeKey, false) -> update.putBoolean(DemoCompactModeKey, true)
        else -> update.remove(DemoCompactModeKey)
    }
    update.apply()
}
