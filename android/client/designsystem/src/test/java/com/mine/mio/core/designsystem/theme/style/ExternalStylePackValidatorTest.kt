package com.mine.mio.core.designsystem.theme.style

import com.mine.mio.core.designsystem.theme.ColorPolicy
import com.mine.mio.core.designsystem.theme.ThemeColorSlot
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-A05 v1 外部序列化风格包纯校验器正反例单测（先红后绿）。
 */
class ExternalStylePackValidatorTest {

    private val extendSlotNames: List<String> = listOf(
        "red1", "red2", "red3", "red4", "red5", "red6", "red7", "red8", "red9", "red10",
        "orange1", "orange2", "orange3", "orange4", "orange5", "orange6", "orange7", "orange8", "orange9", "orange10",
        "green1", "green2", "green3", "green4", "green5", "green6", "green7", "green8", "green9", "green10",
        "blue1", "blue2", "blue3", "blue4", "blue5", "blue6", "blue7", "blue8", "blue9", "blue10",
        "gray1", "gray2", "gray3", "gray4", "gray5", "gray6", "gray7", "gray8", "gray9", "gray10",
        "onScrim",
        "meshBase", "meshBlob1", "meshBlob2", "meshBlob3",
        "pillGlowBlue", "pillGlowRed", "pillGlowYellow", "pillGlowGreen",
        "comfyModel", "comfyClip", "comfyVae", "comfyConditioning",
        "comfyLatent", "comfyImage", "comfyMask", "comfyVideo", "comfyFallback",
    )

    private val codeHighlightSlotNames: List<String> = listOf(
        "keyword", "string", "number", "comment", "function", "operator", "punctuation",
        "className", "property", "boolean", "variable", "tag", "attrName", "attrValue", "fallback",
    )

    private val semanticsSlotNames: List<String> = listOf(
        "pageCanvasColor", "cardContainerColor", "insetContainerColor", "dialogContainerColor",
        "dividerColor", "badgeContentColor", "etchedDividerDark", "etchedDividerLight",
    )

    private fun String.lowerCamel(): String = replaceFirstChar { it.lowercaseChar() }

    private fun buildValidPayload(
        schemaVersion: Int = 1,
        id: String = "external_zen_pack",
        colorPolicy: String = "full",
        omitLightSchemeKeys: Set<String> = emptySet(),
        omitDarkCodeKeys: Set<String> = emptySet(),
        omitLightSlotKeys: Set<String> = emptySet(),
        lightSchemeOverrides: Map<String, JsonElement> = emptyMap(),
        xsCorner: Double = 6.0,
        badgeElevationDp: Double = 0.0,
    ): String {
        fun modeColors(omitScheme: Set<String>, omitCode: Set<String>, schemeOverrides: Map<String, JsonElement>): JsonObject =
            buildJsonObject {
                put(
                    "scheme",
                    buildJsonObject {
                        for (slot in ThemeColorSlot.entries) {
                            val key = slot.name.lowerCamel()
                            if (key in omitScheme) continue
                            put(key, schemeOverrides[key] ?: JsonPrimitive("#FF223344"))
                        }
                    },
                )
                put(
                    "extend",
                    buildJsonObject {
                        for (key in extendSlotNames) {
                            put(key, "#FF334455")
                        }
                    },
                )
                put(
                    "codeHighlight",
                    buildJsonObject {
                        for (key in codeHighlightSlotNames) {
                            if (key in omitCode) continue
                            put(key, "#FF445566")
                        }
                    },
                )
                put(
                    "semantics",
                    buildJsonObject {
                        for (key in semanticsSlotNames) {
                            put(key, "#FF556677")
                        }
                    },
                )
            }

        fun modeSlots(omitSlots: Set<String>, elevation: Double): JsonObject = buildJsonObject {
            for (slot in SurfaceSlot.entries) {
                val key = slot.name.lowerCamel()
                if (key in omitSlots) continue
                put(
                    key,
                    buildJsonObject {
                        put("fill", "#FFFFFFFF")
                        put("elevationDp", if (slot == SurfaceSlot.Badge) elevation else 0.0)
                    },
                )
            }
        }

        val root = buildJsonObject {
            put("schemaVersion", schemaVersion)
            put("id", id)
            put("label", "External Zen")
            put("description", "A valid external style pack v1 payload")
            put("colorPolicy", colorPolicy)
            put(
                "tokens",
                buildJsonObject {
                    put(
                        "shapes",
                        buildJsonObject {
                            put("xsCorner", xsCorner)
                            put("smallCorner", 8.0)
                            put("mediumCorner", 12.0)
                            put("largeCorner", 16.0)
                            put("groupOuterCorner", 16.0)
                            put("groupInnerCorner", 4.0)
                            put("groupItemSpacing", 2.0)
                            put("bubbleTailCorner", 6.0)
                            put("cornerCurve", "circular")
                        },
                    )
                    put(
                        "motion",
                        buildJsonObject {
                            put("paradigm", "smooth")
                            put("colorTransitionMs", 240)
                        },
                    )
                    put(
                        "typography",
                        buildJsonObject {
                            put("fontFamily", "sans-serif")
                            put("codeFontFamily", "monospace")
                        },
                    )
                    put(
                        "spacing",
                        buildJsonObject {
                            put("xxs", 2.0)
                            put("xs", 4.0)
                            put("sm", 6.0)
                            put("s", 8.0)
                            put("compact", 10.0)
                            put("m", 12.0)
                            put("l", 16.0)
                            put("xl", 20.0)
                            put("xxl", 24.0)
                            put("pageSideInset", 16.0)
                            put("pageBottomInset", 24.0)
                        },
                    )
                    put(
                        "icons",
                        buildJsonObject {
                            put("xs", 14.0)
                            put("sm", 16.0)
                            put("smMd", 18.0)
                            put("md", 20.0)
                            put("lg", 24.0)
                        },
                    )
                    put(
                        "controls",
                        buildJsonObject {
                            put("heightXs", 28.0)
                            put("heightSm", 32.0)
                            put("heightMd", 36.0)
                            put("heightLg", 44.0)
                            put("createToolbarHeight", 48.0)
                            put("dialogMaxWidthSm", 376.0)
                            put("dialogMaxWidthMd", 460.0)
                            put("dialogMaxWidthLg", 600.0)
                            put("popoverMaxHeight", 420.0)
                        },
                    )
                    put(
                        "borders",
                        buildJsonObject {
                            put("hairline", 1.0)
                            put("strong", 2.0)
                        },
                    )
                },
            )
            put(
                "colors",
                buildJsonObject {
                    put("light", modeColors(omitLightSchemeKeys, emptySet(), lightSchemeOverrides))
                    put("dark", modeColors(emptySet(), omitDarkCodeKeys, emptyMap()))
                },
            )
            put(
                "slots",
                buildJsonObject {
                    put("light", modeSlots(omitLightSlotKeys, badgeElevationDp))
                    put("dark", modeSlots(emptySet(), 0.0))
                },
            )
        }
        return Json.encodeToString(JsonObject.serializer(), root)
    }

    @Test
    fun tA05_validFullV1PayloadReturnsValid() {
        val result = validateExternalStylePackPayload(buildValidPayload())
        assertTrue("Expected Valid, got $result", result is ExternalStylePackValidationResult.Valid)
        val valid = result as ExternalStylePackValidationResult.Valid
        assertEquals(1, valid.schemaVersion)
        assertEquals("external_zen_pack", valid.id)
        assertEquals(ColorPolicy.Full, valid.colorPolicy)
    }

    @Test
    fun tA05_missingCoreColorSlotsReturnsInvalidWithExactPaths() {
        val payload = buildValidPayload(
            omitLightSchemeKeys = setOf("surfaceContainerHigh"),
            omitDarkCodeKeys = setOf("keyword"),
        )
        val result = validateExternalStylePackPayload(payload)
        assertTrue("Expected Invalid, got $result", result is ExternalStylePackValidationResult.Invalid)
        val paths = (result as ExternalStylePackValidationResult.Invalid).errors.map { it.path }.toSet()
        assertTrue("Missing light scheme slot path in $paths", "colors.light.scheme.surfaceContainerHigh" in paths)
        assertTrue("Missing dark codeHighlight slot path in $paths", "colors.dark.codeHighlight.keyword" in paths)
    }

    @Test
    fun tA05_missingSurfaceSlotReturnsInvalidWithExactPath() {
        val payload = buildValidPayload(omitLightSlotKeys = setOf("assistantBubble"))
        val result = validateExternalStylePackPayload(payload)
        assertTrue("Expected Invalid, got $result", result is ExternalStylePackValidationResult.Invalid)
        val paths = (result as ExternalStylePackValidationResult.Invalid).errors.map { it.path }.toSet()
        assertTrue("Missing surface slot path in $paths", "slots.light.assistantBubble" in paths)
    }

    @Test
    fun tA05_invalidColorPolicyAndUnsupportedSchemaVersionReturnInvalid() {
        val badPolicy = validateExternalStylePackPayload(buildValidPayload(colorPolicy = "partial"))
        assertTrue(badPolicy is ExternalStylePackValidationResult.Invalid)
        assertTrue(
            (badPolicy as ExternalStylePackValidationResult.Invalid).errors.any { it.path == "colorPolicy" },
        )

        val badVersion = validateExternalStylePackPayload(buildValidPayload(schemaVersion = 2))
        assertTrue(badVersion is ExternalStylePackValidationResult.Invalid)
        assertTrue(
            (badVersion as ExternalStylePackValidationResult.Invalid).errors.any { it.path == "schemaVersion" },
        )
    }

    @Test
    fun tA05_invalidArgbNegativeDimensionAndCssInjectionReturnInvalid() {
        val payload = buildValidPayload(
            id = "__proto__",
            lightSchemeOverrides = mapOf(
                "primary" to JsonPrimitive("url(https://evil.example/x.css)"),
                "secondary" to JsonPrimitive("#ZZZZZZ"),
            ),
            xsCorner = -4.0,
            badgeElevationDp = -2.0,
        )
        val result = validateExternalStylePackPayload(payload)
        assertTrue("Expected Invalid, got $result", result is ExternalStylePackValidationResult.Invalid)
        val paths = (result as ExternalStylePackValidationResult.Invalid).errors.map { it.path }.toSet()
        assertTrue("Expected id error in $paths", "id" in paths)
        assertTrue("Expected primary color error in $paths", "colors.light.scheme.primary" in paths)
        assertTrue("Expected secondary color error in $paths", "colors.light.scheme.secondary" in paths)
        assertTrue("Expected xsCorner error in $paths", "tokens.shapes.xsCorner" in paths)
        assertTrue("Expected badge elevationDp error in $paths", "slots.light.badge.elevationDp" in paths)
    }

    @Test
    fun reviewI3_prototypePollutionKeysRejectedAtRootNestedObjectAndArray() {
        val base = buildValidPayload()
        val withRootProto = base.replaceFirst("{", "{\"__proto__\":{\"admin\":true},")
        val rootResult = validateExternalStylePackPayload(withRootProto)
        assertTrue("Expected Invalid for root __proto__, got $rootResult", rootResult is ExternalStylePackValidationResult.Invalid)
        assertTrue(
            "Expected PROTOTYPE_POLLUTION_KEY for root __proto__",
            (rootResult as ExternalStylePackValidationResult.Invalid).errors.any {
                it.code == "PROTOTYPE_POLLUTION_KEY" && it.path == "__proto__"
            },
        )

        val withNestedConstructor = base.replace(
            "\"cornerCurve\":\"circular\"",
            "\"cornerCurve\":\"circular\",\"constructor\":{\"evil\":1}",
        )
        val nestedResult = validateExternalStylePackPayload(withNestedConstructor)
        assertTrue("Expected Invalid for nested constructor, got $nestedResult", nestedResult is ExternalStylePackValidationResult.Invalid)
        assertTrue(
            "Expected PROTOTYPE_POLLUTION_KEY for tokens.shapes.constructor",
            (nestedResult as ExternalStylePackValidationResult.Invalid).errors.any {
                it.code == "PROTOTYPE_POLLUTION_KEY" && it.path == "tokens.shapes.constructor"
            },
        )

        val withArrayPrototype = base.replaceFirst(
            "{",
            "{\"extraArray\":[{\"prototype\":{\"polluted\":true}}],",
        )
        val arrayResult = validateExternalStylePackPayload(withArrayPrototype)
        assertTrue("Expected Invalid for array element prototype, got $arrayResult", arrayResult is ExternalStylePackValidationResult.Invalid)
        assertTrue(
            "Expected PROTOTYPE_POLLUTION_KEY for extraArray[0].prototype",
            (arrayResult as ExternalStylePackValidationResult.Invalid).errors.any {
                it.code == "PROTOTYPE_POLLUTION_KEY" && it.path == "extraArray[0].prototype"
            },
        )
    }

    @Test
    fun reviewMinor3_controlCharsNewlinesAndStyleTagRejectedInStrings() {
        val base = buildValidPayload()
        val samples = listOf(
            "label" to base.replace("\"External Zen\"", "\"External\\nZen\""),
            "description" to base.replace("\"A valid external style pack v1 payload\"", "\"Line1\\rLine2\""),
            "tokens.typography.fontFamily" to base.replace("\"sans-serif\"", "\"sans\\u0000serif\""),
            "tokens.typography.codeFontFamily" to base.replace("\"monospace\"", "\"mono</Style>space\""),
        )
        for ((expectedPath, json) in samples) {
            val result = validateExternalStylePackPayload(json)
            assertTrue("Expected Invalid for unsafe string at $expectedPath, got $result", result is ExternalStylePackValidationResult.Invalid)
            val errors = (result as ExternalStylePackValidationResult.Invalid).errors
            assertTrue(
                "Expected UNSAFE_VALUE at $expectedPath, got $errors",
                errors.any { it.path == expectedPath && it.code == "UNSAFE_VALUE" },
            )
        }
    }

    @Test
    fun auditD7_missingOrNegativeOrOverflowingSpacingIconsControlsBordersRejectedFailClosed() {
        val baseObj = Json.parseToJsonElement(buildValidPayload()) as JsonObject
        val baseTokens = baseObj["tokens"] as JsonObject

        fun validateWithTokens(newTokens: JsonObject): ExternalStylePackValidationResult.Invalid {
            val payload = JsonObject(baseObj + ("tokens" to newTokens))
            val result = validateExternalStylePackPayload(Json.encodeToString(JsonObject.serializer(), payload))
            assertTrue("Expected Invalid, got $result", result is ExternalStylePackValidationResult.Invalid)
            return result as ExternalStylePackValidationResult.Invalid
        }

        for (section in listOf("spacing", "icons", "controls", "borders")) {
            val inv = validateWithTokens(JsonObject(baseTokens - section))
            assertTrue(
                "Missing tokens.$section must report tokens.$section error, got ${inv.errors}",
                inv.errors.any { it.path == "tokens.$section" },
            )
        }

        val spacingMissingM = JsonObject((baseTokens["spacing"] as JsonObject) - "m")
        val invMissingM = validateWithTokens(JsonObject(baseTokens + ("spacing" to spacingMissingM)))
        assertTrue(invMissingM.errors.any { it.path == "tokens.spacing.m" && it.code == "MISSING_FIELD" })

        val badBorders = JsonObject((baseTokens["borders"] as JsonObject) + ("hairline" to JsonPrimitive(-1.0)))
        val invNeg = validateWithTokens(JsonObject(baseTokens + ("borders" to badBorders)))
        assertTrue(invNeg.errors.any { it.path == "tokens.borders.hairline" && it.code == "INVALID_NUMBER" })

        val overflowIcons = JsonObject((baseTokens["icons"] as JsonObject) + ("sm" to JsonPrimitive(1e100)))
        val invOverflow = validateWithTokens(JsonObject(baseTokens + ("icons" to overflowIcons)))
        assertTrue(invOverflow.errors.any { it.path == "tokens.icons.sm" && it.code == "INVALID_NUMBER" })
    }
}
