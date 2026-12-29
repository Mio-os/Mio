package com.mine.mio.core.designsystem.theme.style

import androidx.compose.runtime.Immutable
import com.mine.mio.core.designsystem.theme.ColorPolicy
import com.mine.mio.core.designsystem.theme.ThemeColorSlot
import com.mine.mio.core.model.EffectSettings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

private const val SupportedSchemaVersion = 1
private const val MaxStylePackIdLength = 64
private const val MaxUnsignedArgb = 0xFFFFFFFFL

private val SafePackIdRegex = Regex("^[a-zA-Z0-9][a-zA-Z0-9_-]*$")
private val HexColorRegex = Regex("^#(?:[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$")
private val ForbiddenCssInjectionRegex = Regex(
    """(?i)(?:url\s*\(|@import|expression\s*\(|javascript\s*:|</\s*style|[;{}])""",
)
private val PrototypePollutionKeys = setOf(
    "__proto__",
    "constructor",
    "prototype",
)
private val ReservedPackIds = PrototypePollutionKeys + EffectSettings.RESERVED_LEGACY_STYLE_KIT_IDS

private val RequiredSchemeSlotNames: List<String> =
    ThemeColorSlot.entries.map { it.name.replaceFirstChar(Char::lowercaseChar) }

private val RequiredExtendSlotNames: List<String> = listOf(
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

private val RequiredCodeHighlightSlotNames: List<String> = listOf(
    "keyword", "string", "number", "comment", "function", "operator", "punctuation",
    "className", "property", "boolean", "variable", "tag", "attrName", "attrValue", "fallback",
)

private val RequiredSemanticsSlotNames: List<String> = listOf(
    "pageCanvasColor", "cardContainerColor", "insetContainerColor", "dialogContainerColor",
    "dividerColor", "badgeContentColor", "etchedDividerDark", "etchedDividerLight",
)

private val RequiredSurfaceSlotNames: List<String> =
    SurfaceSlot.entries.map { it.name.replaceFirstChar(Char::lowercaseChar) }

private val RequiredShapeNumberKeys: List<String> = listOf(
    "xsCorner", "smallCorner", "mediumCorner", "largeCorner",
    "groupOuterCorner", "groupInnerCorner", "groupItemSpacing", "bubbleTailCorner",
)

private val RequiredSpacingNumberKeys: List<String> = listOf(
    "xxs", "xs", "sm", "s", "compact", "m", "l", "xl", "xxl", "pageSideInset", "pageBottomInset",
)

private val RequiredIconNumberKeys: List<String> = listOf(
    "xs", "sm", "smMd", "md", "lg",
)

private val RequiredControlNumberKeys: List<String> = listOf(
    "heightXs", "heightSm", "heightMd", "heightLg", "createToolbarHeight",
    "dialogMaxWidthSm", "dialogMaxWidthMd", "dialogMaxWidthLg", "popoverMaxHeight",
)

private val RequiredBorderNumberKeys: List<String> = listOf(
    "hairline", "strong",
)

private val AllowedCornerCurves = setOf("circular", "squircle", "cut")
private val AllowedMotionParadigms = setOf("smooth", "expressive", "stepped", "instant")

@Immutable
data class ExternalStylePackValidationError(
    val path: String,
    val code: String,
    val message: String,
)

@Immutable
sealed interface ExternalStylePackValidationResult {
    @Immutable
    data class Valid(
        val schemaVersion: Int,
        val id: String,
        val label: String,
        val description: String,
        val colorPolicy: ColorPolicy,
    ) : ExternalStylePackValidationResult

    @Immutable
    data class Invalid(
        val errors: List<ExternalStylePackValidationError>,
    ) : ExternalStylePackValidationResult
}

/**
 * v1 序列化外部风格包纯校验器（零默认值、零静默清洗、全量 Fail-Closed 拒载）。
 */
fun validateExternalStylePackPayload(rawJson: String): ExternalStylePackValidationResult {
    val root = try {
        Json.parseToJsonElement(rawJson)
    } catch (e: Exception) {
        return ExternalStylePackValidationResult.Invalid(
            listOf(ExternalStylePackValidationError("$", "INVALID_JSON", "Malformed JSON payload: ${e.message}")),
        )
    }
    if (root !is JsonObject) {
        return ExternalStylePackValidationResult.Invalid(
            listOf(ExternalStylePackValidationError("$", "INVALID_ROOT", "Root JSON element must be an object")),
        )
    }

    val errors = ArrayList<ExternalStylePackValidationError>()
    scanPrototypePollutionKeys(root, path = "", errors = errors)
    val schemaVersion = validateSchemaVersion(root, errors)
    val id = validatePackId(root, errors)
    val label = requireSafeNonBlankString(root, "label", "label", errors)
    val description = requireSafeNonBlankString(root, "description", "description", errors)
    val colorPolicy = validateColorPolicy(root, errors)

    validateTokensSection(root["tokens"], errors)
    validateColorsSection(root["colors"], errors)
    validateSlotsSection(root["slots"], errors)

    if (errors.isNotEmpty() || schemaVersion == null || id == null || label == null || description == null || colorPolicy == null) {
        return ExternalStylePackValidationResult.Invalid(errors.toList())
    }
    return ExternalStylePackValidationResult.Valid(
        schemaVersion = schemaVersion,
        id = id,
        label = label,
        description = description,
        colorPolicy = colorPolicy,
    )
}

private fun validateSchemaVersion(
    root: JsonObject,
    errors: MutableList<ExternalStylePackValidationError>,
): Int? {
    val elem = root["schemaVersion"]
    if (elem == null) {
        errors += ExternalStylePackValidationError("schemaVersion", "MISSING_FIELD", "Missing required schemaVersion")
        return null
    }
    val primitive = elem as? JsonPrimitive
    val parsed = if (primitive != null && !primitive.isString) primitive.intOrNull else null
    if (parsed == null) {
        errors += ExternalStylePackValidationError("schemaVersion", "INVALID_TYPE", "schemaVersion must be an integer")
        return null
    }
    if (parsed != SupportedSchemaVersion) {
        errors += ExternalStylePackValidationError(
            "schemaVersion",
            "UNSUPPORTED_SCHEMA_VERSION",
            "Unsupported schemaVersion=$parsed (expected $SupportedSchemaVersion)",
        )
        return null
    }
    return parsed
}

private fun validatePackId(
    root: JsonObject,
    errors: MutableList<ExternalStylePackValidationError>,
): String? {
    val elem = root["id"]
    if (elem == null) {
        errors += ExternalStylePackValidationError("id", "MISSING_FIELD", "Missing required id")
        return null
    }
    val primitive = elem as? JsonPrimitive
    val raw = if (primitive != null && primitive.isString) primitive.content else null
    if (raw == null) {
        errors += ExternalStylePackValidationError("id", "INVALID_TYPE", "id must be a string")
        return null
    }
    if (raw.isBlank() || raw != raw.trim()) {
        errors += ExternalStylePackValidationError("id", "INVALID_ID", "id must be non-blank and trimmed")
        return null
    }
    if (raw.length > MaxStylePackIdLength || raw in ReservedPackIds || !SafePackIdRegex.matches(raw)) {
        errors += ExternalStylePackValidationError("id", "INVALID_ID", "id '$raw' violates identifier or safety rules")
        return null
    }
    return raw
}

private fun validateColorPolicy(
    root: JsonObject,
    errors: MutableList<ExternalStylePackValidationError>,
): ColorPolicy? {
    val elem = root["colorPolicy"]
    if (elem == null) {
        errors += ExternalStylePackValidationError("colorPolicy", "MISSING_FIELD", "Missing required colorPolicy")
        return null
    }
    val primitive = elem as? JsonPrimitive
    val value = if (primitive != null && primitive.isString) primitive.content else null
    return when (value) {
        "full" -> ColorPolicy.Full
        "accent_and_tint" -> ColorPolicy.AccentAndTint
        "locked" -> ColorPolicy.Locked
        else -> {
            errors += ExternalStylePackValidationError(
                "colorPolicy",
                "INVALID_COLOR_POLICY",
                "colorPolicy must be one of [full, accent_and_tint, locked], got '$value'",
            )
            null
        }
    }
}

private fun validateTokensSection(
    elem: JsonElement?,
    errors: MutableList<ExternalStylePackValidationError>,
) {
    val tokens = requireObject(elem, "tokens", errors) ?: return
    val shapes = requireObject(tokens["shapes"], "tokens.shapes", errors)
    if (shapes != null) {
        for (key in RequiredShapeNumberKeys) {
            requireNonNegativeFiniteNumber(shapes[key], "tokens.shapes.$key", errors)
        }
        val curveElem = shapes["cornerCurve"]
        val curve = (curveElem as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (curve == null) {
            errors += ExternalStylePackValidationError("tokens.shapes.cornerCurve", "MISSING_FIELD", "Missing required cornerCurve")
        } else if (curve !in AllowedCornerCurves) {
            errors += ExternalStylePackValidationError("tokens.shapes.cornerCurve", "INVALID_ENUM", "Invalid cornerCurve '$curve'")
        }
    }
    val motion = requireObject(tokens["motion"], "tokens.motion", errors)
    if (motion != null) {
        val paradigm = (motion["paradigm"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (paradigm == null) {
            errors += ExternalStylePackValidationError("tokens.motion.paradigm", "MISSING_FIELD", "Missing required motion.paradigm")
        } else if (paradigm !in AllowedMotionParadigms) {
            errors += ExternalStylePackValidationError("tokens.motion.paradigm", "INVALID_ENUM", "Invalid motion.paradigm '$paradigm'")
        }
        val transitionElem = motion["colorTransitionMs"]
        val transitionMs = (transitionElem as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
        if (transitionElem == null) {
            errors += ExternalStylePackValidationError("tokens.motion.colorTransitionMs", "MISSING_FIELD", "Missing colorTransitionMs")
        } else if (transitionMs == null || transitionMs < 0) {
            errors += ExternalStylePackValidationError("tokens.motion.colorTransitionMs", "INVALID_NUMBER", "colorTransitionMs must be an integer >= 0")
        }
    }
    val typography = requireObject(tokens["typography"], "tokens.typography", errors)
    if (typography != null) {
        requireSafeNonBlankString(typography, "fontFamily", "tokens.typography.fontFamily", errors)
        requireSafeNonBlankString(typography, "codeFontFamily", "tokens.typography.codeFontFamily", errors)
    }
    validateRequiredNumberSection(tokens["spacing"], "tokens.spacing", RequiredSpacingNumberKeys, errors)
    validateRequiredNumberSection(tokens["icons"], "tokens.icons", RequiredIconNumberKeys, errors)
    validateRequiredNumberSection(tokens["controls"], "tokens.controls", RequiredControlNumberKeys, errors)
    validateRequiredNumberSection(tokens["borders"], "tokens.borders", RequiredBorderNumberKeys, errors)
}

private fun validateRequiredNumberSection(
    elem: JsonElement?,
    sectionPath: String,
    requiredKeys: List<String>,
    errors: MutableList<ExternalStylePackValidationError>,
) {
    val obj = requireObject(elem, sectionPath, errors) ?: return
    for (key in requiredKeys) {
        requireNonNegativeFiniteNumber(obj[key], "$sectionPath.$key", errors)
    }
}

private fun validateColorsSection(
    elem: JsonElement?,
    errors: MutableList<ExternalStylePackValidationError>,
) {
    val colors = requireObject(elem, "colors", errors) ?: return
    for (mode in listOf("light", "dark")) {
        val modeObj = requireObject(colors[mode], "colors.$mode", errors) ?: continue
        validateColorMap(modeObj["scheme"], "colors.$mode.scheme", RequiredSchemeSlotNames, errors)
        validateColorMap(modeObj["extend"], "colors.$mode.extend", RequiredExtendSlotNames, errors)
        validateColorMap(modeObj["codeHighlight"], "colors.$mode.codeHighlight", RequiredCodeHighlightSlotNames, errors)
        validateColorMap(modeObj["semantics"], "colors.$mode.semantics", RequiredSemanticsSlotNames, errors)
    }
}

private fun validateColorMap(
    elem: JsonElement?,
    path: String,
    requiredKeys: List<String>,
    errors: MutableList<ExternalStylePackValidationError>,
) {
    val obj = requireObject(elem, path, errors) ?: return
    for (key in requiredKeys) {
        val slotPath = "$path.$key"
        val value = obj[key]
        if (value == null) {
            errors += ExternalStylePackValidationError(slotPath, "MISSING_COLOR_SLOT", "Missing required color slot '$key'")
        } else {
            validateColorValue(value, slotPath, errors)
        }
    }
}

private fun validateSlotsSection(
    elem: JsonElement?,
    errors: MutableList<ExternalStylePackValidationError>,
) {
    val slots = requireObject(elem, "slots", errors) ?: return
    for (mode in listOf("light", "dark")) {
        val modeObj = requireObject(slots[mode], "slots.$mode", errors) ?: continue
        for (slotKey in RequiredSurfaceSlotNames) {
            val slotPath = "slots.$mode.$slotKey"
            val slotElem = modeObj[slotKey]
            if (slotElem == null) {
                errors += ExternalStylePackValidationError(slotPath, "MISSING_SURFACE_SLOT", "Missing required surface slot '$slotKey'")
                continue
            }
            val slotObj = slotElem as? JsonObject
            if (slotObj == null) {
                errors += ExternalStylePackValidationError(slotPath, "INVALID_TYPE", "Surface slot '$slotKey' must be an object")
                continue
            }
            val fillElem = slotObj["fill"]
            if (fillElem == null) {
                errors += ExternalStylePackValidationError("$slotPath.fill", "MISSING_FIELD", "Missing required fill for slot '$slotKey'")
            } else {
                val fillStr = (fillElem as? JsonPrimitive)?.takeIf { it.isString }?.content
                if (fillStr != "none") {
                    validateColorValue(fillElem, "$slotPath.fill", errors)
                }
            }
            slotObj["elevationDp"]?.let { requireNonNegativeFiniteNumber(it, "$slotPath.elevationDp", errors) }
            slotObj["strokeWidthDp"]?.let { requireNonNegativeFiniteNumber(it, "$slotPath.strokeWidthDp", errors) }
            slotObj["blurDp"]?.let { requireNonNegativeFiniteNumber(it, "$slotPath.blurDp", errors) }
            slotObj["strokeColor"]?.let { validateColorValue(it, "$slotPath.strokeColor", errors) }
        }
    }
}

private fun scanPrototypePollutionKeys(
    element: JsonElement,
    path: String,
    errors: MutableList<ExternalStylePackValidationError>,
) {
    when (element) {
        is JsonObject -> {
            for ((key, value) in element) {
                val childPath = if (path.isEmpty()) key else "$path.$key"
                if (key in PrototypePollutionKeys) {
                    errors += ExternalStylePackValidationError(
                        path = childPath,
                        code = "PROTOTYPE_POLLUTION_KEY",
                        message = "Disallowed prototype pollution key '$key' at '$childPath'",
                    )
                }
                scanPrototypePollutionKeys(value, childPath, errors)
            }
        }
        is JsonArray -> {
            element.forEachIndexed { index, item ->
                val itemPath = if (path.isEmpty()) "[$index]" else "$path[$index]"
                scanPrototypePollutionKeys(item, itemPath, errors)
            }
        }
        is JsonPrimitive -> Unit
    }
}

private fun requireObject(
    elem: JsonElement?,
    path: String,
    errors: MutableList<ExternalStylePackValidationError>,
): JsonObject? {
    if (elem == null) {
        errors += ExternalStylePackValidationError(path, "MISSING_FIELD", "Missing required object at '$path'")
        return null
    }
    if (elem !is JsonObject) {
        errors += ExternalStylePackValidationError(path, "INVALID_TYPE", "Expected JSON object at '$path'")
        return null
    }
    return elem
}

private fun requireSafeNonBlankString(
    obj: JsonObject,
    key: String,
    path: String,
    errors: MutableList<ExternalStylePackValidationError>,
): String? {
    val elem = obj[key]
    if (elem == null) {
        errors += ExternalStylePackValidationError(path, "MISSING_FIELD", "Missing required string at '$path'")
        return null
    }
    val primitive = elem as? JsonPrimitive
    val value = if (primitive != null && primitive.isString) primitive.content else null
    if (value == null || value.isBlank()) {
        errors += ExternalStylePackValidationError(path, "INVALID_STRING", "Expected non-blank string at '$path'")
        return null
    }
    if (value.any { ch -> ch.code < 0x20 || ch.code == 0x7F } || ForbiddenCssInjectionRegex.containsMatchIn(value)) {
        errors += ExternalStylePackValidationError(path, "UNSAFE_VALUE", "Disallowed control/CSS/HTML injection sequence at '$path'")
        return null
    }
    return value
}

private fun requireNonNegativeFiniteNumber(
    elem: JsonElement?,
    path: String,
    errors: MutableList<ExternalStylePackValidationError>,
) {
    if (elem == null) {
        errors += ExternalStylePackValidationError(path, "MISSING_FIELD", "Missing required number at '$path'")
        return
    }
    val primitive = elem as? JsonPrimitive
    val num = if (primitive != null && !primitive.isString) primitive.doubleOrNull else null
    if (num == null || !num.isFinite() || num < 0.0 || num > Float.MAX_VALUE.toDouble()) {
        errors += ExternalStylePackValidationError(
            path,
            "INVALID_NUMBER",
            "Expected finite Float-representable number >= 0 at '$path'",
        )
    }
}

private fun validateColorValue(
    elem: JsonElement,
    path: String,
    errors: MutableList<ExternalStylePackValidationError>,
) {
    val primitive = elem as? JsonPrimitive
    if (primitive == null) {
        errors += ExternalStylePackValidationError(path, "INVALID_COLOR", "Expected hex string or ARGB integer at '$path'")
        return
    }
    if (primitive.isString) {
        val str = primitive.content
        if (ForbiddenCssInjectionRegex.containsMatchIn(str)) {
            errors += ExternalStylePackValidationError(path, "UNSAFE_COLOR", "Disallowed CSS sequence in color at '$path'")
            return
        }
        if (!HexColorRegex.matches(str)) {
            errors += ExternalStylePackValidationError(path, "INVALID_COLOR", "Color '$str' must match #RRGGBB or #AARRGGBB")
        }
    } else {
        val argb = primitive.longOrNull
        if (argb == null || argb < 0L || argb > MaxUnsignedArgb) {
            errors += ExternalStylePackValidationError(path, "INVALID_COLOR", "ARGB integer out of 0..0xFFFFFFFF range at '$path'")
        }
    }
}
