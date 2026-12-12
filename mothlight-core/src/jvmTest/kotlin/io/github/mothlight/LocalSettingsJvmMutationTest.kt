package io.github.mothlight

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class LocalSettingsJvmMutationTest {
    @Test fun distinguishesJvmScalarTypesAndNeverTraversesOtherValues() = runTest {
        val collection = object : AbstractCollection<Int>() {
            override val size: Int get() = error("do not inspect collection size")
            override fun iterator(): Iterator<Int> = error("do not traverse collection")
        }
        val map = object : AbstractMap<String, Int>() {
            override val entries: Set<Map.Entry<String, Int>> get() = error("do not traverse map")
        }
        val objectValue = object { override fun toString(): String = error("do not stringify objects") }
        val stored = mapOf(
            "boolean" to false, "byte" to 12.toByte(), "short" to 172.toShort(),
            "int" to -70, "long" to 9_000_000_000L, "float" to 1.25f, "double" to -3.125,
            "text" to "hello", "collection" to collection, "map" to map,
            "none" to null, "object" to objectValue,
        )
        val snapshot = LocalSettingsSource(stored.keys) { stored }.snapshot()
        assertEquals(0, snapshot.omitted)
        fun preview(key: String, kind: LocalSettingKind, text: String) =
            LocalSetting(key, kind, LocalSettingValue.Preview(text, false))
        fun hidden(key: String, kind: LocalSettingKind) = LocalSetting(key, kind, LocalSettingValue.Hidden)
        assertEquals(listOf(
            preview("boolean", LocalSettingKind.Boolean, "false"),
            preview("byte", LocalSettingKind.Integer, "12"),
            hidden("collection", LocalSettingKind.Collection),
            preview("double", LocalSettingKind.Decimal, "-3.125"),
            preview("float", LocalSettingKind.Decimal, "1.25"),
            preview("int", LocalSettingKind.Integer, "-70"),
            preview("long", LocalSettingKind.Integer, "9000000000"),
            hidden("map", LocalSettingKind.Collection),
            hidden("none", LocalSettingKind.Other),
            hidden("object", LocalSettingKind.Other),
            preview("short", LocalSettingKind.Integer, "172"),
            preview("text", LocalSettingKind.Text, "hello"),
        ), snapshot.entries)
    }

    @Test fun rejectsUnsafeKeysButPreservesAdjacentSafeCharacters() = runTest {
        val longest = "x".repeat(120)
        val unsafe = listOf("", " ", "s\u0000", "s\u007F", "s\u202A", "s\u202E", "s\u2066", "s\u2069", longest + "x")
        val safe = listOf("s\u2029", "s\u202F", "s\u2065", "s\u206A", longest)
        val source = LocalSettingsSource { (safe + unsafe).associateWith { 9 } }
        val snapshot = source.snapshot()
        assertEquals(unsafe.size, snapshot.omitted)
        assertEquals(safe.sorted(), snapshot.entries.map { it.key })
    }

    @Test fun sanitizesPreviewsAtTheLimitAndCopiesTheOptInKeys() = runTest {
        val eligible = mutableSetOf("exact", "shortened", "text")
        val safe = "a\u2029\u202F\u2065\u206A"
        val source = LocalSettingsSource(eligible) { mapOf(
            "exact" to "x".repeat(160),
            "shortened" to "\u202E" + "x".repeat(160),
            "text" to safe + "\u0000\u007F\u202A\u202E\u2066\u2069",
            "late" to "never allowed",
        ) }
        eligible.clear()
        eligible.add("late")

        val values = source.snapshot().entries.associate { it.key to it.value }
        fun assertPreview(key: String, text: String, truncated: Boolean) {
            val preview = assertIs<LocalSettingValue.Preview>(values.getValue(key))
            assertEquals(text, preview.text, key)
            assertEquals(truncated, preview.truncated, key)
        }
        assertPreview("exact", "x".repeat(160), false)
        assertPreview("shortened", "x".repeat(159), true)
        assertPreview("text", safe, false)
        assertEquals(LocalSettingValue.Hidden, values.getValue("late"))
    }
}
