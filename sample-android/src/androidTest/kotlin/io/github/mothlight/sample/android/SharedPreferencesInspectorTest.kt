package io.github.mothlight.sample.android

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mothlight.LocalSetting
import io.github.mothlight.LocalSettingKind
import io.github.mothlight.LocalSettingValue
import io.github.mothlight.android.sharedPreferencesSource
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SharedPreferencesInspectorTest {
    @Test
    fun distinguishesAbsentFromStoredFalseAndReadsOnlyTheAttachedStore() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fixture = "mothlight-settings-${UUID.randomUUID()}"
        val attached = context.getSharedPreferences(fixture, Context.MODE_PRIVATE)
        val sibling = context.getSharedPreferences("$fixture-sibling", Context.MODE_PRIVATE)
        try {
            sibling.edit().putBoolean(DemoCompactModeKey, true).apply()
            attached.edit().putInt("text_size", 16).apply()
            val source = sharedPreferencesSource(attached, visibleValues = setOf(DemoCompactModeKey))
            assertFalse(attached.getBoolean(DemoCompactModeKey, false))
            assertFalse(attached.contains(DemoCompactModeKey))
            val unset = source.snapshot()
            assertEquals(
                listOf(LocalSetting("text_size", LocalSettingKind.Integer, LocalSettingValue.Hidden)),
                unset.entries,
            )

            attached.advanceDemoCompactMode()
            assertFalse(attached.getBoolean(DemoCompactModeKey, false))
            assertTrue(attached.contains(DemoCompactModeKey))
            val storedFalse = source.snapshot()
            assertEquals(LocalSetting(DemoCompactModeKey, LocalSettingKind.Boolean,
                LocalSettingValue.Preview("false", false)), storedFalse.entries.first())
            assertEquals(LocalSettingValue.Hidden,
                sharedPreferencesSource(attached).snapshot().entries.first().value)

            attached.advanceDemoCompactMode()
            assertTrue(attached.getBoolean(DemoCompactModeKey, false))
            assertEquals(LocalSettingValue.Preview("true", false), source.snapshot().entries.first().value)

            attached.advanceDemoCompactMode()
            assertFalse(attached.contains(DemoCompactModeKey))
            assertEquals(unset, source.snapshot())
            assertTrue(sibling.getBoolean(DemoCompactModeKey, false))
            assertEquals(LocalSettingValue.Preview("false", false), storedFalse.entries.first().value)
        } finally {
            // Complete cleanup of only the two per-test preference stores on the API 35 runner.
            attached.edit().clear().commit()
            sibling.edit().clear().commit()
        }
        Unit
    }
}
