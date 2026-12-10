package io.github.mothlight

import kotlinx.coroutines.test.runTest
import kotlin.test.*

class LocalSettingsTest {
    @Test fun onlyStoredKeysAreShownAndValuesAreHiddenByDefault() = runTest {
        val store = mutableMapOf<String, Any>("theme" to "dark", "compact" to false, "items" to setOf("private"))
        val source = LocalSettingsSource { store }
        val snapshot = source.snapshot()
        assertEquals(listOf("compact", "items", "theme"), snapshot.entries.map { it.key })
        assertEquals(listOf(LocalSettingKind.Boolean, LocalSettingKind.Collection, LocalSettingKind.Text),
            snapshot.entries.map { it.kind })
        assertTrue(snapshot.entries.all { it.value == LocalSettingValue.Hidden })
        store.remove("theme")
        store["font_size"] = 18
        assertEquals(listOf("compact", "font_size", "items"), source.snapshot().entries.map { it.key })
        assertEquals(listOf("compact", "items", "theme"), snapshot.entries.map { it.key })
    }

    @Test fun policyHidesKnownSecretsEvenWhenExplicitlyAllowed() = runTest {
        val values = mapOf("compact_mode" to true, "accessToken" to "token-data", "tenant_dns" to "private-host",
            "label" to "x".repeat(250), "list" to setOf("do-not-format"),
            "unknown" to object { override fun toString(): String = error("don't evaluate") })
        val snapshot = LocalSettingsSource(values.keys, Redactor(additionalSensitiveKeys = setOf("tenant_dns"))) {
            values
        }.snapshot()
        val byKey = snapshot.entries.associateBy { it.key }
        assertEquals(LocalSettingValue.Preview("true", false), byKey.getValue("compact_mode").value)
        assertEquals(LocalSettingValue.Preview("x".repeat(160), true), byKey.getValue("label").value)
        for (hidden in listOf("accessToken", "tenant_dns", "list", "unknown"))
            assertEquals(LocalSettingValue.Hidden, byKey.getValue(hidden).value)
    }

    @Test fun keysAndSurfaceAreBounded() = runTest {
        val values = (0..199).associate { it.toString().padStart(3, '0') to it } + mapOf("x".repeat(121) to 4, "a\nc" to 3)
        val snapshot = LocalSettingsSource { values }.snapshot()
        assertEquals(128, snapshot.entries.size)
        assertEquals(74, snapshot.omitted)
        assertEquals("000", snapshot.entries.first().key)
        assertEquals("127", snapshot.entries.last().key)
    }
}
