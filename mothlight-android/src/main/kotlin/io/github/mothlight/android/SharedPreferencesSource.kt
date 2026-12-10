package io.github.mothlight.android

import android.content.SharedPreferences
import io.github.mothlight.LocalSettingsSource
import io.github.mothlight.Redactor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Attach only the specific preference store that the host chose to inspect. */
fun sharedPreferencesSource(
    preferences: SharedPreferences,
    visibleValues: Set<String> = emptySet(),
    redactor: Redactor = Redactor(),
): LocalSettingsSource = LocalSettingsSource(visibleValues, redactor) {
    withContext(Dispatchers.IO) { preferences.all }
}
