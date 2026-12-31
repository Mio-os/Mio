package com.mine.mio.core.color

import com.mine.mio.core.designsystem.theme.ColorPresetImportError
import com.mine.mio.core.designsystem.theme.ColorPresetImportErrorCode
import com.mine.mio.core.designsystem.theme.ColorPresetImportResult
import com.mine.mio.core.designsystem.theme.ThemeColorSlot
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.core.model.ThemeColorMode
import com.mine.mio.core.model.ThemeSpec
import com.mine.mio.core.model.ThemeVariant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

const val COLOR_PRESET_SCHEMA_VERSION: String = "mio.color.preset.v1"

private const val MAX_PAYLOAD_UTF8_BYTES: Int = 65_536
private const val MAX_NAME_LENGTH: Int = 64
private const val MAX_JSON_DEPTH: Int = 16

private val StrictJson = Json {
    isLenient = false
    allowSpecialFloatingPointValues = false
}

private val ValidIdRegex = Regex("^[a-z0-9][a-z0-9_-]{0,63}$")
private val HexRgb6Regex = Regex("^#[0-9A-Fa-f]{6}$")
private val ForbiddenInjectionRegex = Regex(
    """(?i)(?:[;{}\\]|/\*|\*/|<|@import\b|(?:url|image-set|expression)\s*\()""",
)

private val ForbiddenKeys: Set<String> = setOf(
    "__proto__",
    "constructor",
    "prototype",
)

private val BaseTopLevelKeys: Set<String> = setOf("schemaVersion", "id", "name", "mode")
private val SeedTopLevelKeys: Set<String> = BaseTopLevelKeys + setOf("colorMode", "spec", "variant", "seeds", "contrastLevel")
private val FrozenTopLevelKeys: Set<String> = BaseTopLevelKeys + setOf("light", "dark")
private val AllKnownTopLevelKeys: Set<String> = SeedTopLevelKeys + FrozenTopLevelKeys

private val SlotsByIndex: List<ThemeColorSlot> = ThemeColorSlot.entries.sortedBy(ThemeColorSlot::argbIndex)
private val RequiredSlotKeys: List<String> = SlotsByIndex.map { it.name.replaceFirstChar(Char::lowercaseChar) }
private val RequiredSlotKeySet: Set<String> = RequiredSlotKeys.toSet()

/**
 * Android 端 L1 外部配色预设 JSON（`mio.color.preset.v1`）唯一权威校验与解析咽喉：
 * - O(1) 字符长度预判防超大载荷 OOM + O(n) 迭代深度预判防深嵌套爆栈；
 * - 全量 Fail-Closed，零部分解析、零静默补色；
 * - 校验通过后同步烘焙冻结明暗双 48 槽并返回 [CustomTheme]。
 */
fun parseExternalColorPresetJson(rawJson: String): ColorPresetImportResult {
    if (rawJson.length > MAX_PAYLOAD_UTF8_BYTES) {
        return ColorPresetImportResult.Failure(
            listOf(
                ColorPresetImportError(
                    path = "$",
                    code = ColorPresetImportErrorCode.PAYLOAD_TOO_LARGE,
                    message = "Payload length ${rawJson.length} chars exceeds limit of $MAX_PAYLOAD_UTF8_BYTES bytes",
                ),
            ),
        )
    }
    val utf8Bytes = rawJson.toByteArray(Charsets.UTF_8).size
    if (utf8Bytes > MAX_PAYLOAD_UTF8_BYTES) {
        return ColorPresetImportResult.Failure(
            listOf(
                ColorPresetImportError(
                    path = "$",
                    code = ColorPresetImportErrorCode.PAYLOAD_TOO_LARGE,
                    message = "Payload size $utf8Bytes bytes exceeds limit of $MAX_PAYLOAD_UTF8_BYTES bytes",
                ),
            ),
        )
    }

    if (exceedsRawJsonDepth(rawJson, MAX_JSON_DEPTH)) {
        return ColorPresetImportResult.Failure(
            listOf(
                ColorPresetImportError(
                    path = "$",
                    code = ColorPresetImportErrorCode.INVALID_JSON,
                    message = "JSON nesting depth exceeds maximum allowed depth $MAX_JSON_DEPTH",
                ),
            ),
        )
    }

    val root = try {
        StrictJson.parseToJsonElement(rawJson)
    } catch (e: Exception) {
        return ColorPresetImportResult.Failure(
            listOf(
                ColorPresetImportError(
                    path = "$",
                    code = ColorPresetImportErrorCode.INVALID_JSON,
                    message = "Malformed JSON payload: ${e.message}",
                ),
            ),
        )
    }

    if (root !is JsonObject) {
        return ColorPresetImportResult.Failure(
            listOf(
                ColorPresetImportError(
                    path = "$",
                    code = ColorPresetImportErrorCode.INVALID_JSON,
                    message = "Root JSON element must be an object",
                ),
            ),
        )
    }

    val errors = ArrayList<ColorPresetImportError>()
    scanSecurityIteratively(root, errors = errors)

    val mode = readStringOrNull(root["mode"])
    val allowedTopKeys = when (mode) {
        "seed" -> SeedTopLevelKeys
        "frozen" -> FrozenTopLevelKeys
        else -> AllKnownTopLevelKeys
    }
    for (key in root.keys) {
        if (key !in ForbiddenKeys && key !in allowedTopKeys) {
            errors += ColorPresetImportError(
                path = key,
                code = ColorPresetImportErrorCode.UNKNOWN_KEY,
                message = "Unknown key '$key' at root",
            )
        }
    }

    val schemaVersion = readStringOrNull(root["schemaVersion"])
    if (schemaVersion != COLOR_PRESET_SCHEMA_VERSION) {
        errors += ColorPresetImportError(
            path = "schemaVersion",
            code = ColorPresetImportErrorCode.UNSUPPORTED_SCHEMA,
            message = "Expected schemaVersion '$COLOR_PRESET_SCHEMA_VERSION', got '$schemaVersion'",
        )
    }

    val id = validateId(root["id"], errors)
    val name = validateName(root["name"], errors)

    return when (mode) {
        "seed" -> parseSeedMode(root, id, name, errors)
        "frozen" -> parseFrozenMode(root, id, name, errors)
        else -> {
            errors += ColorPresetImportError(
                path = "mode",
                code = ColorPresetImportErrorCode.INVALID_MODE,
                message = "mode must be 'seed' or 'frozen', got '$mode'",
            )
            ColorPresetImportResult.Failure(errors.toList())
        }
    }
}

private fun exceedsRawJsonDepth(raw: String, maxDepth: Int): Boolean {
    var depth = 0
    var inString = false
    var escaped = false
    for (i in 0 until raw.length) {
        val ch = raw[i]
        if (inString) {
            if (escaped) {
                escaped = false
            } else if (ch == '\\') {
                escaped = true
            } else if (ch == '"') {
                inString = false
            }
        } else {
            when (ch) {
                '"' -> inString = true
                '{', '[' -> {
                    depth++
                    if (depth > maxDepth) return true
                }
                '}', ']' -> if (depth > 0) depth--
            }
        }
    }
    return false
}

private data class ScanFrame(
    val element: JsonElement,
    val path: String,
    val depth: Int,
)

private fun scanSecurityIteratively(
    root: JsonElement,
    errors: MutableList<ColorPresetImportError>,
) {
    val stack = ArrayDeque<ScanFrame>()
    stack.addLast(ScanFrame(root, "", 0))
    while (stack.isNotEmpty()) {
        val frame = stack.removeLast()
        if (frame.depth > MAX_JSON_DEPTH) {
            errors += ColorPresetImportError(
                path = frame.path.ifEmpty { "$" },
                code = ColorPresetImportErrorCode.INVALID_JSON,
                message = "JSON nesting depth exceeds maximum allowed depth $MAX_JSON_DEPTH",
            )
            continue
        }
        when (val elem = frame.element) {
            is JsonObject -> {
                for ((key, value) in elem) {
                    val childPath = if (frame.path.isEmpty()) key else "${frame.path}.$key"
                    if (key in ForbiddenKeys) {
                        errors += ColorPresetImportError(
                            path = childPath,
                            code = ColorPresetImportErrorCode.FORBIDDEN_KEY,
                            message = "Forbidden prototype pollution key '$key'",
                        )
                    }
                    stack.addLast(ScanFrame(value, childPath, frame.depth + 1))
                }
            }
            is JsonArray -> {
                elem.forEachIndexed { idx, item ->
                    val itemPath = if (frame.path.isEmpty()) "[$idx]" else "${frame.path}[$idx]"
                    stack.addLast(ScanFrame(item, itemPath, frame.depth + 1))
                }
            }
            is JsonPrimitive -> {
                if (elem.isString && hasControlOrCssInjection(elem.content)) {
                    errors += ColorPresetImportError(
                        path = frame.path.ifEmpty { "$" },
                        code = ColorPresetImportErrorCode.CSS_INJECTION,
                        message = "String value contains disallowed control character or CSS/script injection sequence",
                    )
                }
            }
        }
    }
}

private fun hasControlOrCssInjection(value: String): Boolean {
    if (value.any { ch -> ch.code in 0x00..0x1F || ch.code == 0x7F }) return true
    return ForbiddenInjectionRegex.containsMatchIn(value)
}

private fun readStringOrNull(elem: JsonElement?): String? =
    (elem as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun validateId(
    elem: JsonElement?,
    errors: MutableList<ColorPresetImportError>,
): String? {
    val raw = readStringOrNull(elem)
    if (raw == null) {
        errors += ColorPresetImportError("id", ColorPresetImportErrorCode.INVALID_ID, "id must be a string")
        return null
    }
    if (hasControlOrCssInjection(raw)) return null
    if (raw in ForbiddenKeys) {
        errors += ColorPresetImportError(
            path = "id",
            code = ColorPresetImportErrorCode.FORBIDDEN_KEY,
            message = "id '$raw' is a forbidden prototype pollution identifier",
        )
        return null
    }
    if (!ValidIdRegex.matches(raw)) {
        errors += ColorPresetImportError(
            path = "id",
            code = ColorPresetImportErrorCode.INVALID_ID,
            message = "id '$raw' must match ^[a-z0-9][a-z0-9_-]{0,63}$",
        )
        return null
    }
    return raw
}

private fun validateName(
    elem: JsonElement?,
    errors: MutableList<ColorPresetImportError>,
): String? {
    val raw = readStringOrNull(elem)
    if (raw == null) {
        errors += ColorPresetImportError("name", ColorPresetImportErrorCode.INVALID_NAME, "name must be a string")
        return null
    }
    if (hasControlOrCssInjection(raw)) return null
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed.length > MAX_NAME_LENGTH) {
        errors += ColorPresetImportError(
            path = "name",
            code = ColorPresetImportErrorCode.INVALID_NAME,
            message = "Trimmed name length must be in 1..$MAX_NAME_LENGTH",
        )
        return null
    }
    return trimmed
}

private fun parseSeedMode(
    root: JsonObject,
    id: String?,
    name: String?,
    errors: MutableList<ColorPresetImportError>,
): ColorPresetImportResult {
    val colorModeRaw = readStringOrNull(root["colorMode"])
    val colorMode = when (colorModeRaw) {
        "one" -> ThemeColorMode.One
        "two" -> ThemeColorMode.Two
        "three" -> ThemeColorMode.Three
        else -> {
            errors += ColorPresetImportError(
                path = "colorMode",
                code = ColorPresetImportErrorCode.INVALID_MODE,
                message = "colorMode must be one of [one, two, three], got '$colorModeRaw'",
            )
            null
        }
    }

    val specRaw = readStringOrNull(root["spec"])
    val spec = when (specRaw) {
        "spec2021" -> ThemeSpec.Spec2021
        "spec2025" -> ThemeSpec.Spec2025
        "fusion" -> ThemeSpec.Fusion
        "spec2026" -> ThemeSpec.Spec2026
        else -> {
            errors += ColorPresetImportError(
                path = "spec",
                code = ColorPresetImportErrorCode.INVALID_MODE,
                message = "spec must be one of [spec2021, spec2025, fusion, spec2026], got '$specRaw'",
            )
            null
        }
    }

    if (colorMode != null && spec != null) {
        val validCombo = when (colorMode) {
            ThemeColorMode.One -> spec == ThemeSpec.Spec2021 || spec == ThemeSpec.Spec2025
            ThemeColorMode.Two -> spec == ThemeSpec.Fusion || spec == ThemeSpec.Spec2026
            ThemeColorMode.Three -> spec == ThemeSpec.Fusion
        }
        if (!validCombo) {
            errors += ColorPresetImportError(
                path = "spec",
                code = ColorPresetImportErrorCode.INVALID_MODE,
                message = "Illegal (colorMode='$colorModeRaw', spec='$specRaw') combination",
            )
        }
    }

    val variantRaw = readStringOrNull(root["variant"])
    val variant = parseThemeVariant(variantRaw)
    if (variant == null) {
        errors += ColorPresetImportError(
            path = "variant",
            code = ColorPresetImportErrorCode.INVALID_MODE,
            message = "Unknown variant '$variantRaw'",
        )
    }

    val seeds = parseSeeds(root["seeds"], colorMode, errors)
    val contrastLevel = parseContrastLevel(root["contrastLevel"], errors)

    if (errors.isNotEmpty() || id == null || name == null || colorMode == null || spec == null || variant == null || seeds == null || contrastLevel == null) {
        return ColorPresetImportResult.Failure(errors.toList())
    }

    val baked = CustomTheme(
        id = id,
        name = name,
        colorMode = colorMode,
        spec = spec,
        variant = variant,
        seedColorsArgb = seeds,
        contrastLevel = contrastLevel,
    ).withBakedSchemes()
    return ColorPresetImportResult.Success(baked)
}

private fun parseThemeVariant(raw: String?): ThemeVariant? = when (raw) {
    "tonal_spot" -> ThemeVariant.TonalSpot
    "vibrant" -> ThemeVariant.Vibrant
    "expressive" -> ThemeVariant.Expressive
    "fruit_salad" -> ThemeVariant.FruitSalad
    "rainbow" -> ThemeVariant.Rainbow
    "monochrome" -> ThemeVariant.Monochrome
    "neutral" -> ThemeVariant.Neutral
    "fidelity" -> ThemeVariant.Fidelity
    "content" -> ThemeVariant.Content
    else -> null
}

private fun parseSeeds(
    elem: JsonElement?,
    colorMode: ThemeColorMode?,
    errors: MutableList<ColorPresetImportError>,
): List<Long>? {
    val array = elem as? JsonArray
    if (array == null) {
        errors += ColorPresetImportError("seeds", ColorPresetImportErrorCode.INVALID_MODE, "seeds must be an array of #RRGGBB strings")
        return null
    }
    val expectedSize = when (colorMode) {
        ThemeColorMode.One -> 1
        ThemeColorMode.Two -> 2
        ThemeColorMode.Three -> 3
        null -> null
    }
    if (expectedSize != null && array.size != expectedSize) {
        errors += ColorPresetImportError(
            path = "seeds",
            code = ColorPresetImportErrorCode.OUT_OF_RANGE,
            message = "Expected $expectedSize seed(s) for colorMode=$colorMode, got ${array.size}",
        )
    } else if (array.isEmpty() || array.size > 3) {
        errors += ColorPresetImportError(
            path = "seeds",
            code = ColorPresetImportErrorCode.OUT_OF_RANGE,
            message = "seeds length must be in 1..3, got ${array.size}",
        )
    }

    val parsed = ArrayList<Long>(array.size)
    array.forEachIndexed { idx, item ->
        val argb = parseHexRgb6(item, "seeds[$idx]", errors)
        if (argb != null) parsed += argb
    }
    return if (parsed.size == array.size) parsed else null
}

private fun parseContrastLevel(
    elem: JsonElement?,
    errors: MutableList<ColorPresetImportError>,
): Double? {
    val primitive = elem as? JsonPrimitive
    val value = if (primitive != null && !primitive.isString) primitive.doubleOrNull else null
    if (value == null || !value.isFinite() || value < -1.0 || value > 1.0) {
        errors += ColorPresetImportError(
            path = "contrastLevel",
            code = ColorPresetImportErrorCode.OUT_OF_RANGE,
            message = "contrastLevel must be a finite number in [-1.0, 1.0], got '$elem'",
        )
        return null
    }
    return value
}

private fun parseFrozenMode(
    root: JsonObject,
    id: String?,
    name: String?,
    errors: MutableList<ColorPresetImportError>,
): ColorPresetImportResult {
    val lightArgb = parseFrozenSchemeObject(root["light"], "light", errors)
    val darkArgb = parseFrozenSchemeObject(root["dark"], "dark", errors)

    if (errors.isNotEmpty() || id == null || name == null || lightArgb == null || darkArgb == null) {
        return ColorPresetImportResult.Failure(errors.toList())
    }

    val theme = CustomTheme(
        id = id,
        name = name,
        colorMode = ThemeColorMode.One,
        spec = ThemeSpec.Spec2025,
        variant = ThemeVariant.TonalSpot,
        seedColorsArgb = listOf(lightArgb[ThemeColorSlot.Primary.argbIndex]),
        contrastLevel = 0.0,
        lightSchemeArgb = lightArgb,
        darkSchemeArgb = darkArgb,
    )
    return ColorPresetImportResult.Success(theme)
}

private fun parseFrozenSchemeObject(
    elem: JsonElement?,
    sectionPath: String,
    errors: MutableList<ColorPresetImportError>,
): List<Long>? {
    val obj = elem as? JsonObject
    if (obj == null) {
        errors += ColorPresetImportError(
            path = sectionPath,
            code = ColorPresetImportErrorCode.MISSING_SLOT,
            message = "$sectionPath must be an object containing all 48 color slots",
        )
        return null
    }
    for (key in obj.keys) {
        if (key !in ForbiddenKeys && key !in RequiredSlotKeySet) {
            errors += ColorPresetImportError(
                path = "$sectionPath.$key",
                code = ColorPresetImportErrorCode.UNKNOWN_KEY,
                message = "Unknown color slot '$key' in $sectionPath",
            )
        }
    }
    val argbSlots = ArrayList<Long>(RequiredSlotKeys.size)
    for (slotKey in RequiredSlotKeys) {
        val valueElem = obj[slotKey]
        if (valueElem == null) {
            errors += ColorPresetImportError(
                path = "$sectionPath.$slotKey",
                code = ColorPresetImportErrorCode.MISSING_SLOT,
                message = "Missing required color slot '$slotKey' in $sectionPath",
            )
        } else {
            val argb = parseHexRgb6(valueElem, "$sectionPath.$slotKey", errors)
            if (argb != null) argbSlots += argb
        }
    }
    return if (argbSlots.size == RequiredSlotKeys.size) argbSlots else null
}

private fun parseHexRgb6(
    elem: JsonElement,
    path: String,
    errors: MutableList<ColorPresetImportError>,
): Long? {
    val raw = readStringOrNull(elem)
    if (raw == null) {
        errors += ColorPresetImportError(path, ColorPresetImportErrorCode.INVALID_COLOR, "Expected #RRGGBB hex color at '$path'")
        return null
    }
    if (hasControlOrCssInjection(raw)) return null
    if (!HexRgb6Regex.matches(raw)) {
        errors += ColorPresetImportError(
            path = path,
            code = ColorPresetImportErrorCode.INVALID_COLOR,
            message = "Color '$raw' at '$path' must strictly match #RRGGBB",
        )
        return null
    }
    val rgb = raw.substring(1).toLong(16)
    return 0xFF000000L or rgb
}
