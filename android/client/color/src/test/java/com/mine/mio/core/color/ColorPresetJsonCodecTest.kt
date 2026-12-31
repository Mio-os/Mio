package com.mine.mio.core.color

import com.mine.mio.core.designsystem.theme.ColorPresetImportErrorCode
import com.mine.mio.core.designsystem.theme.ColorPresetImportResult
import com.mine.mio.core.designsystem.theme.ThemeColorSlot
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.core.model.ThemeColorMode
import com.mine.mio.core.model.ThemeSpec
import com.mine.mio.core.model.ThemeVariant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Wave 1 Task A2 前置测试题（T5, T7, T8, T9, T10）：
 * L1 外部配色 JSON 唯一权威咽喉 `parseExternalColorPresetJson` 全量正向与敌对负向回归。
 */
class ColorPresetJsonCodecTest {

    private fun slotKey(slot: ThemeColorSlot): String =
        slot.name.replaceFirstChar { it.lowercaseChar() }

    private fun buildFrozenSchemeJson(
        baseArgbList: List<Long>,
        dropSlot: String? = null,
        overrides: Map<String, String> = emptyMap(),
        extraEntries: Map<String, String> = emptyMap(),
    ): String {
        val slotsByIndex = ThemeColorSlot.entries.sortedBy(ThemeColorSlot::argbIndex)
        val pairs = ArrayList<String>()
        for (slot in slotsByIndex) {
            val key = slotKey(slot)
            if (key == dropSlot) continue
            val hex = overrides[key] ?: String.format("#%06X", baseArgbList[slot.argbIndex] and 0xFFFFFFL)
            pairs += "\"$key\": \"$hex\""
        }
        for ((k, v) in extraEntries) {
            pairs += "\"$k\": $v"
        }
        return "{${pairs.joinToString(",")}}"
    }

    private fun assertFailureCode(
        rawJson: String,
        expectedCode: ColorPresetImportErrorCode,
        context: String,
    ) {
        val result = parseExternalColorPresetJson(rawJson)
        assertTrue(
            result is ColorPresetImportResult.Failure,
            "$context: expected Failure($expectedCode), got $result",
        )
        val errors = (result as ColorPresetImportResult.Failure).errors
        assertTrue(
            errors.any { it.code == expectedCode },
            "$context: expected error code $expectedCode in $errors",
        )
    }

    @Test
    fun `T5_合法seed模式1_2_3种子全部规范组合解析成功且烘焙48槽与MCU同源一致`() {
        data class SeedCase(
            val id: String,
            val colorModeJson: String,
            val specJson: String,
            val variantJson: String,
            val seedsJson: List<String>,
            val contrast: Double,
            val expectedMode: ThemeColorMode,
            val expectedSpec: ThemeSpec,
            val expectedVariant: ThemeVariant,
            val expectedSeeds: List<Long>,
        )

        val cases = listOf(
            SeedCase(
                id = "seed_v1",
                colorModeJson = "one",
                specJson = "spec2021",
                variantJson = "tonal_spot",
                seedsJson = listOf("#6750A4"),
                contrast = 0.0,
                expectedMode = ThemeColorMode.One,
                expectedSpec = ThemeSpec.Spec2021,
                expectedVariant = ThemeVariant.TonalSpot,
                expectedSeeds = listOf(0xFF6750A4L),
            ),
            SeedCase(
                id = "seed_v2",
                colorModeJson = "one",
                specJson = "spec2025",
                variantJson = "expressive",
                seedsJson = listOf("#B85434"),
                contrast = 0.5,
                expectedMode = ThemeColorMode.One,
                expectedSpec = ThemeSpec.Spec2025,
                expectedVariant = ThemeVariant.Expressive,
                expectedSeeds = listOf(0xFFB85434L),
            ),
            SeedCase(
                id = "seed_v5",
                colorModeJson = "two",
                specJson = "spec2026",
                variantJson = "tonal_spot",
                seedsJson = listOf("#6750A4", "#E4906E"),
                contrast = 0.0,
                expectedMode = ThemeColorMode.Two,
                expectedSpec = ThemeSpec.Spec2026,
                expectedVariant = ThemeVariant.TonalSpot,
                expectedSeeds = listOf(0xFF6750A4L, 0xFFE4906EL),
            ),
            SeedCase(
                id = "seed_v6",
                colorModeJson = "three",
                specJson = "fusion",
                variantJson = "neutral",
                seedsJson = listOf("#6750A4", "#E4906E", "#2E7D5B"),
                contrast = -0.5,
                expectedMode = ThemeColorMode.Three,
                expectedSpec = ThemeSpec.Fusion,
                expectedVariant = ThemeVariant.Neutral,
                expectedSeeds = listOf(0xFF6750A4L, 0xFFE4906EL, 0xFF2E7D5BL),
            ),
        )

        for (c in cases) {
            val payload = """
                {
                  "schemaVersion": "mio.color.preset.v1",
                  "id": "${c.id}",
                  "name": "  My ${c.id}  ",
                  "mode": "seed",
                  "colorMode": "${c.colorModeJson}",
                  "spec": "${c.specJson}",
                  "variant": "${c.variantJson}",
                  "seeds": [${c.seedsJson.joinToString(",") { "\"$it\"" }}],
                  "contrastLevel": ${c.contrast}
                }
            """.trimIndent()
            val result = AndroidColorCatalogFacade.importColorPresetJson(payload)
            assertTrue(result is ColorPresetImportResult.Success, "${c.id}: expected Success, got $result")
            val theme = (result as ColorPresetImportResult.Success).theme
            val reference = CustomTheme(
                id = c.id,
                name = "My ${c.id}",
                colorMode = c.expectedMode,
                spec = c.expectedSpec,
                variant = c.expectedVariant,
                seedColorsArgb = c.expectedSeeds,
                contrastLevel = c.contrast,
            ).withBakedSchemes()

            assertEquals(reference.id, theme.id)
            assertEquals(reference.name, theme.name)
            assertEquals(reference.colorMode, theme.colorMode)
            assertEquals(reference.spec, theme.spec)
            assertEquals(reference.variant, theme.variant)
            assertEquals(reference.seedColorsArgb, theme.seedColorsArgb)
            assertEquals(reference.contrastLevel, theme.contrastLevel)
            assertEquals(48, theme.lightSchemeArgb.size)
            assertEquals(48, theme.darkSchemeArgb.size)
            assertEquals(reference.lightSchemeArgb, theme.lightSchemeArgb)
            assertEquals(reference.darkSchemeArgb, theme.darkSchemeArgb)
        }
    }

    @Test
    fun `T5_合法frozen模式完整48加48槽解析成功且逐槽无损保真`() {
        val claudeLight = PresetThemes.first().standardLight.toArgbList()
        val claudeDark = PresetThemes.first().standardDark.toArgbList()
        val payload = """
            {
              "schemaVersion": "mio.color.preset.v1",
              "id": "frozen_claude_copy",
              "name": "Frozen Claude",
              "mode": "frozen",
              "light": ${buildFrozenSchemeJson(claudeLight)},
              "dark": ${buildFrozenSchemeJson(claudeDark)}
            }
        """.trimIndent()

        val result = parseExternalColorPresetJson(payload)
        assertTrue(result is ColorPresetImportResult.Success, "Expected Success, got $result")
        val theme = (result as ColorPresetImportResult.Success).theme
        assertEquals("frozen_claude_copy", theme.id)
        assertEquals("Frozen Claude", theme.name)
        assertEquals(claudeLight, theme.lightSchemeArgb)
        assertEquals(claudeDark, theme.darkSchemeArgb)
    }

    @Test
    fun `T7_超过64KB载荷与非法JSON和非对象根原子拒载`() {
        val oversizedAscii = """{"schemaVersion":"mio.color.preset.v1","id":"big","name":"${"a".repeat(66_000)}"}"""
        assertFailureCode(oversizedAscii, ColorPresetImportErrorCode.PAYLOAD_TOO_LARGE, "oversized ASCII >64KB")

        // Multi-byte UTF-8: <65536 chars but >65536 UTF-8 bytes
        val oversizedUtf8 = """{"name":"${"中".repeat(22_000)}"}"""
        assertTrue(oversizedUtf8.length < 65_536)
        assertTrue(oversizedUtf8.toByteArray(Charsets.UTF_8).size > 65_536)
        assertFailureCode(oversizedUtf8, ColorPresetImportErrorCode.PAYLOAD_TOO_LARGE, "oversized UTF-8 bytes >64KB")

        assertFailureCode("{not-valid-json", ColorPresetImportErrorCode.INVALID_JSON, "malformed JSON")
        assertFailureCode("[]", ColorPresetImportErrorCode.INVALID_JSON, "array root")
        assertFailureCode("\"hello\"", ColorPresetImportErrorCode.INVALID_JSON, "string root")
        assertFailureCode("12345", ColorPresetImportErrorCode.INVALID_JSON, "number root")
    }

    @Test
    fun `T8_顶层与嵌套原型污染键及未知多余字段严格拦截`() {
        val claudeLight = PresetThemes.first().standardLight.toArgbList()
        val claudeDark = PresetThemes.first().standardDark.toArgbList()

        for (poisonKey in listOf("__proto__", "constructor", "prototype")) {
            val topLevel = """
                {
                  "schemaVersion": "mio.color.preset.v1",
                  "id": "valid_id",
                  "name": "Valid",
                  "mode": "seed",
                  "colorMode": "one",
                  "spec": "spec2025",
                  "variant": "tonal_spot",
                  "seeds": ["#6750A4"],
                  "contrastLevel": 0.0,
                  "$poisonKey": {"polluted": true}
                }
            """.trimIndent()
            assertFailureCode(topLevel, ColorPresetImportErrorCode.FORBIDDEN_KEY, "top-level $poisonKey")

            val nestedInLight = """
                {
                  "schemaVersion": "mio.color.preset.v1",
                  "id": "valid_id",
                  "name": "Valid",
                  "mode": "frozen",
                  "light": ${buildFrozenSchemeJson(claudeLight, extraEntries = mapOf(poisonKey to "\"#112233\""))},
                  "dark": ${buildFrozenSchemeJson(claudeDark)}
                }
            """.trimIndent()
            assertFailureCode(nestedInLight, ColorPresetImportErrorCode.FORBIDDEN_KEY, "nested $poisonKey")
        }

        val unknownTopKey = """
            {
              "schemaVersion": "mio.color.preset.v1",
              "id": "valid_id",
              "name": "Valid",
              "mode": "seed",
              "colorMode": "one",
              "spec": "spec2025",
              "variant": "tonal_spot",
              "seeds": ["#6750A4"],
              "contrastLevel": 0.0,
              "unexpectedField": 123
            }
        """.trimIndent()
        assertFailureCode(unknownTopKey, ColorPresetImportErrorCode.UNKNOWN_KEY, "unknown top-level key")

        val unknownFrozenSlot = """
            {
              "schemaVersion": "mio.color.preset.v1",
              "id": "valid_id",
              "name": "Valid",
              "mode": "frozen",
              "light": ${buildFrozenSchemeJson(claudeLight, extraEntries = mapOf("rogueSlot" to "\"#112233\""))},
              "dark": ${buildFrozenSchemeJson(claudeDark)}
            }
        """.trimIndent()
        assertFailureCode(unknownFrozenSlot, ColorPresetImportErrorCode.UNKNOWN_KEY, "unknown frozen slot")
    }

    @Test
    fun `T9_name与id与色槽携带CSS脚本或控制字符注入全部原子拦截`() {
        val injections = listOf(
            "foo; background: url(https://evil.example)",
            "foo expression(alert(1))",
            "foo <script>alert(1)</script>",
            "foo <img onerror=1>",
            "foo { color: red }",
            "foo /* comment */ bar",
            "foo */ bar",
            "foo @import url(x)",
            "foo image-set(a 1x)",
            "foo\\\\bar",
            "foo\\u0000bar",
            "foo\\u001Fbar",
            "foo\\u007Fbar",
        )
        for (payloadValue in injections) {
            val badName = """
                {
                  "schemaVersion": "mio.color.preset.v1",
                  "id": "safe_id",
                  "name": "$payloadValue",
                  "mode": "seed",
                  "colorMode": "one",
                  "spec": "spec2025",
                  "variant": "tonal_spot",
                  "seeds": ["#6750A4"],
                  "contrastLevel": 0.0
                }
            """.trimIndent()
            assertFailureCode(badName, ColorPresetImportErrorCode.CSS_INJECTION, "name injection: $payloadValue")

            val badColor = """
                {
                  "schemaVersion": "mio.color.preset.v1",
                  "id": "safe_id",
                  "name": "Safe",
                  "mode": "seed",
                  "colorMode": "one",
                  "spec": "spec2025",
                  "variant": "tonal_spot",
                  "seeds": ["#6750A4$payloadValue"],
                  "contrastLevel": 0.0
                }
            """.trimIndent()
            assertFailureCode(badColor, ColorPresetImportErrorCode.CSS_INJECTION, "seed injection: $payloadValue")
        }
    }

    @Test
    fun `T10_缺槽与越界对比度与非法模式规范组合和非法ID名称全量原子拒载`() {
        val claudeLight = PresetThemes.first().standardLight.toArgbList()
        val claudeDark = PresetThemes.first().standardDark.toArgbList()

        // 47/48 missing slot
        val missingLightSlot = """
            {
              "schemaVersion": "mio.color.preset.v1",
              "id": "missing_slot",
              "name": "Missing Slot",
              "mode": "frozen",
              "light": ${buildFrozenSchemeJson(claudeLight, dropSlot = "onTertiaryFixedVariant")},
              "dark": ${buildFrozenSchemeJson(claudeDark)}
            }
        """.trimIndent()
        assertFailureCode(missingLightSlot, ColorPresetImportErrorCode.MISSING_SLOT, "47/48 light missing slot")

        val missingDarkSlot = """
            {
              "schemaVersion": "mio.color.preset.v1",
              "id": "missing_dark_slot",
              "name": "Missing Dark Slot",
              "mode": "frozen",
              "light": ${buildFrozenSchemeJson(claudeLight)},
              "dark": ${buildFrozenSchemeJson(claudeDark, dropSlot = "primary")}
            }
        """.trimIndent()
        assertFailureCode(missingDarkSlot, ColorPresetImportErrorCode.MISSING_SLOT, "47/48 dark missing slot")

        // Out-of-range contrastLevel
        for (badContrast in listOf("1.5", "-1.1", "1e309", "\"NaN\"")) {
            val badContrastJson = """
                {
                  "schemaVersion": "mio.color.preset.v1",
                  "id": "bad_contrast",
                  "name": "Bad Contrast",
                  "mode": "seed",
                  "colorMode": "one",
                  "spec": "spec2025",
                  "variant": "tonal_spot",
                  "seeds": ["#6750A4"],
                  "contrastLevel": $badContrast
                }
            """.trimIndent()
            assertFailureCode(badContrastJson, ColorPresetImportErrorCode.OUT_OF_RANGE, "contrast=$badContrast")
        }

        // colorMode="one" with 2 seeds
        val mismatchSeedCount = """
            {
              "schemaVersion": "mio.color.preset.v1",
              "id": "seed_count_err",
              "name": "Seed Count Err",
              "mode": "seed",
              "colorMode": "one",
              "spec": "spec2025",
              "variant": "tonal_spot",
              "seeds": ["#6750A4", "#E4906E"],
              "contrastLevel": 0.0
            }
        """.trimIndent()
        assertFailureCode(mismatchSeedCount, ColorPresetImportErrorCode.OUT_OF_RANGE, "one with 2 seeds")

        // colorMode="two" with illegal spec="spec2025"
        val illegalSpecCombo = """
            {
              "schemaVersion": "mio.color.preset.v1",
              "id": "bad_spec_combo",
              "name": "Bad Spec Combo",
              "mode": "seed",
              "colorMode": "two",
              "spec": "spec2025",
              "variant": "tonal_spot",
              "seeds": ["#6750A4", "#E4906E"],
              "contrastLevel": 0.0
            }
        """.trimIndent()
        assertFailureCode(illegalSpecCombo, ColorPresetImportErrorCode.INVALID_MODE, "two + spec2025")

        // Unsupported schemaVersion
        val badSchema = """
            {
              "schemaVersion": "mio.color.preset.v99",
              "id": "bad_schema",
              "name": "Bad Schema",
              "mode": "seed",
              "colorMode": "one",
              "spec": "spec2025",
              "variant": "tonal_spot",
              "seeds": ["#6750A4"],
              "contrastLevel": 0.0
            }
        """.trimIndent()
        assertFailureCode(badSchema, ColorPresetImportErrorCode.UNSUPPORTED_SCHEMA, "unsupported schema")

        // Invalid ID & Invalid Name & Invalid Color
        val badId = """
            {
              "schemaVersion": "mio.color.preset.v1",
              "id": "UpperCase_Bad",
              "name": "Valid",
              "mode": "seed",
              "colorMode": "one",
              "spec": "spec2025",
              "variant": "tonal_spot",
              "seeds": ["#6750A4"],
              "contrastLevel": 0.0
            }
        """.trimIndent()
        assertFailureCode(badId, ColorPresetImportErrorCode.INVALID_ID, "uppercase id")

        val badName = """
            {
              "schemaVersion": "mio.color.preset.v1",
              "id": "valid_id",
              "name": "   ",
              "mode": "seed",
              "colorMode": "one",
              "spec": "spec2025",
              "variant": "tonal_spot",
              "seeds": ["#6750A4"],
              "contrastLevel": 0.0
            }
        """.trimIndent()
        assertFailureCode(badName, ColorPresetImportErrorCode.INVALID_NAME, "blank name")

        val badColorHex = """
            {
              "schemaVersion": "mio.color.preset.v1",
              "id": "valid_id",
              "name": "Valid",
              "mode": "seed",
              "colorMode": "one",
              "spec": "spec2025",
              "variant": "tonal_spot",
              "seeds": ["#GGGGGG"],
              "contrastLevel": 0.0
            }
        """.trimIndent()
        assertFailureCode(badColorHex, ColorPresetImportErrorCode.INVALID_COLOR, "non-hex color")
    }

    @Test
    fun `T7_T8_T10_深嵌套5000层数组防爆栈且id禁原型污染词与seeds非数组返回INVALID_MODE`() {
        // 5,000-level nested array (~10KB < 64KB) must fail closed with INVALID_JSON and never StackOverflowError
        val deepNested = "[".repeat(5_000) + "]".repeat(5_000)
        assertFailureCode(deepNested, ColorPresetImportErrorCode.INVALID_JSON, "5000-level nested JSON array")

        val deepNestedObject = "{\"a\":".repeat(500) + "1" + "}".repeat(500)
        assertFailureCode(deepNestedObject, ColorPresetImportErrorCode.INVALID_JSON, "500-level nested JSON object")

        // Reserved prototype pollution words as `id` value must return FORBIDDEN_KEY
        for (reservedId in listOf("__proto__", "constructor", "prototype")) {
            val badIdPayload = """
                {
                  "schemaVersion": "mio.color.preset.v1",
                  "id": "$reservedId",
                  "name": "Valid",
                  "mode": "seed",
                  "colorMode": "one",
                  "spec": "spec2025",
                  "variant": "tonal_spot",
                  "seeds": ["#6750A4"],
                  "contrastLevel": 0.0
                }
            """.trimIndent()
            assertFailureCode(badIdPayload, ColorPresetImportErrorCode.FORBIDDEN_KEY, "reserved id=$reservedId")
        }

        // Non-array `seeds` must return INVALID_MODE (cross-platform aligned)
        val nonArraySeeds = """
            {
              "schemaVersion": "mio.color.preset.v1",
              "id": "valid_id",
              "name": "Valid",
              "mode": "seed",
              "colorMode": "one",
              "spec": "spec2025",
              "variant": "tonal_spot",
              "seeds": "bad",
              "contrastLevel": 0.0
            }
        """.trimIndent()
        assertFailureCode(nonArraySeeds, ColorPresetImportErrorCode.INVALID_MODE, "non-array seeds")
    }
}
