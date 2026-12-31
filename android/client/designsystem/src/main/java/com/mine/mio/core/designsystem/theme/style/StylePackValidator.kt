package com.mine.mio.core.designsystem.theme.style

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.mine.mio.core.designsystem.theme.AppTextColors
import com.mine.mio.core.designsystem.theme.BaseColorInput
import com.mine.mio.core.designsystem.theme.BaseFlowColors
import com.mine.mio.core.designsystem.theme.CodeHighlightColors
import com.mine.mio.core.designsystem.theme.ColorPolicy
import com.mine.mio.core.designsystem.theme.ExtendColors
import com.mine.mio.core.designsystem.theme.InkFill
import com.mine.mio.core.designsystem.theme.InkPackDefinition
import com.mine.mio.core.designsystem.theme.InkPackId
import com.mine.mio.core.designsystem.theme.InkPackSlotMap
import com.mine.mio.core.designsystem.theme.InkPackSlotSpec
import com.mine.mio.core.designsystem.theme.InkTone
import com.mine.mio.core.designsystem.theme.ResolvedInkColors
import com.mine.mio.core.designsystem.theme.ResolvedStyleColors
import com.mine.mio.core.designsystem.theme.ThemeColorSlot
import com.mine.mio.core.designsystem.theme.textColors

private const val MaxPackIdLength = 64
private val ValidPackIdRegex = Regex("^[a-zA-Z0-9][a-zA-Z0-9_-]*$")
private val ForbiddenPackIds = setOf(
    "__proto__",
    "constructor",
    "prototype",
)

class StylePackValidationException(
    val packId: String,
    val errors: List<String>,
) : IllegalArgumentException(
    "Invalid StylePack '$packId': ${errors.joinToString("; ")}",
)

private val ProbeExtendLight: ExtendColors = buildProbeExtend(Color(0xFF335577)) // optical-color: synthetic validator probe seed
private val ProbeExtendDark: ExtendColors = buildProbeExtend(Color(0xFF88AACC)) // optical-color: synthetic validator probe seed

private fun buildProbeExtend(c: Color, onScrim: Color = Color.White): ExtendColors = ExtendColors( // optical-color: synthetic validator probe seed
    red1 = c, red2 = c, red3 = c, red4 = c, red5 = c, red6 = c, red7 = c, red8 = c, red9 = c, red10 = c,
    orange1 = c, orange2 = c, orange3 = c, orange4 = c, orange5 = c, orange6 = c, orange7 = c, orange8 = c, orange9 = c, orange10 = c,
    green1 = c, green2 = c, green3 = c, green4 = c, green5 = c, green6 = c, green7 = c, green8 = c, green9 = c, green10 = c,
    blue1 = c, blue2 = c, blue3 = c, blue4 = c, blue5 = c, blue6 = c, blue7 = c, blue8 = c, blue9 = c, blue10 = c,
    gray1 = c, gray2 = c, gray3 = c, gray4 = c, gray5 = c, gray6 = c, gray7 = c, gray8 = c, gray9 = c, gray10 = c,
    onScrim = onScrim,
    meshBase = c, meshBlob1 = c, meshBlob2 = c, meshBlob3 = c,
    pillGlowBlue = c, pillGlowRed = c, pillGlowYellow = c, pillGlowGreen = c,
    comfyModel = c, comfyClip = c, comfyVae = c, comfyConditioning = c,
    comfyLatent = c, comfyImage = c, comfyMask = c, comfyVideo = c, comfyFallback = c,
)

private fun buildProbeCode(bodyText: Color): CodeHighlightColors = CodeHighlightColors(
    keyword = Color(0xFFA626A4), string = Color(0xFF50A14F), number = Color(0xFFC18401), // optical-color: synthetic validator probe seed
    comment = Color(0xFF9CA0A4), function = Color(0xFF4078F2), operator = Color(0xFF0184BC), // optical-color: synthetic validator probe seed
    punctuation = Color(0xFF383A42), className = Color(0xFFC18401), property = Color(0xFFE45649), // optical-color: synthetic validator probe seed
    boolean = Color(0xFFC18401), variable = Color(0xFFE45649), tag = Color(0xFFE45649), // optical-color: synthetic validator probe seed
    attrName = Color(0xFFC18401), attrValue = Color(0xFF50A14F), fallback = bodyText, // optical-color: synthetic validator probe seed
)

private fun buildUniformCode(c: Color): CodeHighlightColors = CodeHighlightColors(
    c, c, c, c, c, c, c, c, c, c, c, c, c, c, c,
)

private fun buildUniformScheme(a: Color, b: Color): ColorScheme = ColorScheme(
    a, b, a, b, a, a, b, a, b, a, b, a, b, b, a, b, a, b, a, a, a, b, a, b, a, b, a, a, a, b, b, b, b, b, b, b,
    a, a, b, b, a, a, b, b, a, a, b, b,
)

private fun buildUniformText(c: Color): AppTextColors = AppTextColors(c, c, c, c, c, c, c, c)

private val ProbeFlowLight = BaseFlowColors(
    active = Color(0xFF2563EB), wait = Color(0xFFD97706), thinking = Color(0xFF7C5CBF), // optical-color: synthetic validator probe seed
    subagent = Color(0xFF0F766E), pinGlow = Color(0xFF2563EB), // optical-color: synthetic validator probe seed
)

private val ProbeFlowDark = BaseFlowColors(
    active = Color(0xFF60A5FA), wait = Color(0xFFFBBF24), thinking = Color(0xFFB794F6), // optical-color: synthetic validator probe seed
    subagent = Color(0xFF2DD4BF), pinGlow = Color(0xFF60A5FA), // optical-color: synthetic validator probe seed
)

private val ProbeFlowAlt = BaseFlowColors(
    active = Color(0xFFFF00FF), wait = Color(0xFF00FFFF), thinking = Color(0xFFFFFF00), // optical-color: synthetic validator probe seed
    subagent = Color(0xFF00FF00), pinGlow = Color(0xFFFF0000), // optical-color: synthetic validator probe seed
)

private val ProbeSolidInkSlots = InkPackSlotMap(
    heading = InkPackSlotSpec.Solid(InkTone.Primary),
    metric = InkPackSlotSpec.Solid(InkTone.Primary),
    assistant = InkPackSlotSpec.Solid(InkTone.Primary),
    thinking = InkPackSlotSpec.Solid(InkTone.Muted),
)

private val ProbeStandardInk = InkPackDefinition(
    id = InkPackId.STANDARD,
    label = "Probe Standard",
    scriptName = "Standard",
    stops = emptyList(),
    starAccent = null,
    backdrop = null,
    light = ProbeSolidInkSlots,
    dark = ProbeSolidInkSlots,
)

private val ProbeGradientInkSpec = InkPackSlotSpec.Gradient(
    stops = listOf(Color(0xFFAA2244), Color(0xFF2244AA)), // optical-color: synthetic validator probe seed
    stopPositions = listOf(0f, 1f),
    angleDeg = 120f,
    tone = InkTone.Primary,
)

private val ProbeGradientInkSlots = InkPackSlotMap(
    heading = ProbeGradientInkSpec,
    metric = ProbeGradientInkSpec,
    assistant = ProbeGradientInkSpec,
    thinking = ProbeGradientInkSpec.copy(tone = InkTone.Muted),
)

private val ProbeGradientInk = InkPackDefinition(
    id = InkPackId.SUNSET_SILK,
    label = "Probe Gradient",
    scriptName = "Probe Gradient",
    stops = listOf(Color(0xFFAA2244), Color(0xFF2244AA)), // optical-color: synthetic validator probe seed
    starAccent = Color(0xFFAA2244), // optical-color: synthetic validator probe seed
    backdrop = null,
    light = ProbeGradientInkSlots,
    dark = ProbeGradientInkSlots,
)

private val ProbeLightInput: BaseColorInput by lazy {
    val scheme = lightColorScheme()
    BaseColorInput(scheme, textColors(scheme, ProbeExtendLight), ProbeExtendLight, buildProbeCode(scheme.onSurface), ProbeFlowLight, ProbeStandardInk, isDark = false)
}

private val ProbeDarkInput: BaseColorInput by lazy {
    val scheme = darkColorScheme()
    BaseColorInput(scheme, textColors(scheme, ProbeExtendDark), ProbeExtendDark, buildProbeCode(scheme.onSurface), ProbeFlowDark, ProbeStandardInk, isDark = true)
}

private val ProbeLightAltInput: BaseColorInput by lazy {
    val scheme = buildUniformScheme(Color(0xFFAA1166), Color(0xFF1166AA)) // optical-color: synthetic validator probe seed
    val extend = buildProbeExtend(Color(0xFFCC3399), onScrim = Color(0xFF224466)) // optical-color: synthetic validator probe seed
    BaseColorInput(scheme, buildUniformText(Color(0xFF771155)), extend, buildUniformCode(Color(0xFF551188)), ProbeFlowAlt, ProbeGradientInk, isDark = false) // optical-color: synthetic validator probe seed
}

private val ProbeDarkAltInput: BaseColorInput by lazy {
    val scheme = buildUniformScheme(Color(0xFF66AA11), Color(0xFF113377)) // optical-color: synthetic validator probe seed
    val extend = buildProbeExtend(Color(0xFF33CC99), onScrim = Color(0xFF664422)) // optical-color: synthetic validator probe seed
    BaseColorInput(scheme, buildUniformText(Color(0xFF559922)), extend, buildUniformCode(Color(0xFF885511)), ProbeFlowAlt, ProbeGradientInk, isDark = true) // optical-color: synthetic validator probe seed
}

internal fun validateStylePack(
    pack: StylePack,
    reservedBuiltInIds: Set<String>,
    reservedLegacyIds: Set<String> = emptySet(),
) {
    val errors = ArrayList<String>()
    val rawId = pack.id
    val trimmed = rawId.trim()
    if (trimmed.isEmpty()) {
        errors += "StylePack id must not be blank"
    } else if (rawId != trimmed) {
        errors += "StylePack id must not contain leading or trailing whitespace: '$rawId'"
    } else {
        if (trimmed.length > MaxPackIdLength) {
            errors += "StylePack id exceeds max length $MaxPackIdLength"
        }
        if (trimmed in ForbiddenPackIds || trimmed in reservedLegacyIds) {
            errors += "Cannot register reserved StylePack id: '$trimmed'"
        }
        if (!ValidPackIdRegex.matches(trimmed)) {
            errors += "StylePack id '$trimmed' contains illegal characters"
        }
        if (trimmed in reservedBuiltInIds) {
            errors += "Cannot override built-in StylePack id: '$trimmed'"
        }
    }

    if (pack.label.isBlank()) {
        errors += "StylePack label must not be blank"
    }
    if (pack.description.isBlank()) {
        errors += "StylePack description must not be blank"
    }

    validateCapabilities(pack, errors)
    validateTokens(pack.tokens, errors)

    if (errors.isEmpty()) {
        val defaults = pack.tuningSchema.defaults()
        val probes = listOf(ProbeLightInput to ProbeLightAltInput, ProbeDarkInput to ProbeDarkAltInput)
        for ((probe, altProbe) in probes) {
            val modeLabel = if (probe.isDark) "dark" else "light"
            val colors = try {
                pack.resolveColors(probe, defaults)
            } catch (e: Exception) {
                errors += "resolveColors($modeLabel) threw ${e::class.simpleName}: ${e.message}"
                continue
            }
            validateResolvedColors(colors, modeLabel, errors)
            if (pack.colorPolicy == ColorPolicy.Locked) {
                val altColors = try {
                    pack.resolveColors(altProbe, defaults)
                } catch (e: Exception) {
                    errors += "resolveColors($modeLabel/locked-alt) threw ${e::class.simpleName}: ${e.message}"
                    null
                }
                if (altColors != null) {
                    validateLockedColorInvariance(colors, altColors, modeLabel, errors)
                }
            }
            for (allowGlass in listOf(true, false)) {
                val compiled = try {
                    pack.surfaceCompiler(colors, probe.isDark, defaults, allowGlass)
                } catch (e: Exception) {
                    errors += "surfaceCompiler($modeLabel, allowGlass=$allowGlass) threw ${e::class.simpleName}: ${e.message}"
                    continue
                }
                errors.addAll(collectCompiledSurfaceErrors(pack.id, compiled, colors, prefix = "$modeLabel/glass=$allowGlass"))
            }
        }
    }

    if (errors.isNotEmpty()) {
        throw StylePackValidationException(pack.id, errors)
    }
}

private fun validateResolvedColors(
    colors: ResolvedStyleColors,
    modeLabel: String,
    errors: MutableList<String>,
) {
    fun checkColor(color: Color, slotPath: String) {
        if (color == Color.Unspecified) {
            errors += "[$modeLabel] $slotPath must not be Color.Unspecified"
        }
    }
    for (slot in ThemeColorSlot.entries) {
        checkColor(slot.read(colors.colorScheme), "colorScheme.${slot.name}")
    }
    val t = colors.textColors
    checkColor(t.primary, "textColors.primary")
    checkColor(t.secondary, "textColors.secondary")
    checkColor(t.tertiary, "textColors.tertiary")
    checkColor(t.disabled, "textColors.disabled")
    checkColor(t.link, "textColors.link")
    checkColor(t.danger, "textColors.danger")
    checkColor(t.success, "textColors.success")
    checkColor(t.warning, "textColors.warning")

    val e = colors.extendColors
    listOf(
        e.red1, e.red2, e.red3, e.red4, e.red5, e.red6, e.red7, e.red8, e.red9, e.red10,
        e.orange1, e.orange2, e.orange3, e.orange4, e.orange5, e.orange6, e.orange7, e.orange8, e.orange9, e.orange10,
        e.green1, e.green2, e.green3, e.green4, e.green5, e.green6, e.green7, e.green8, e.green9, e.green10,
        e.blue1, e.blue2, e.blue3, e.blue4, e.blue5, e.blue6, e.blue7, e.blue8, e.blue9, e.blue10,
        e.gray1, e.gray2, e.gray3, e.gray4, e.gray5, e.gray6, e.gray7, e.gray8, e.gray9, e.gray10,
        e.onScrim, e.meshBase, e.meshBlob1, e.meshBlob2, e.meshBlob3,
        e.pillGlowBlue, e.pillGlowRed, e.pillGlowYellow, e.pillGlowGreen,
        e.comfyModel, e.comfyClip, e.comfyVae, e.comfyConditioning,
        e.comfyLatent, e.comfyImage, e.comfyMask, e.comfyVideo, e.comfyFallback,
    ).forEachIndexed { idx, v -> checkColor(v, "extendColors[$idx]") }

    val c = colors.codeHighlightColors
    listOf(
        "keyword" to c.keyword, "string" to c.string, "number" to c.number, "comment" to c.comment,
        "function" to c.function, "operator" to c.operator, "punctuation" to c.punctuation,
        "className" to c.className, "property" to c.property, "boolean" to c.boolean,
        "variable" to c.variable, "tag" to c.tag, "attrName" to c.attrName,
        "attrValue" to c.attrValue, "fallback" to c.fallback,
    ).forEach { (k, v) -> checkColor(v, "codeHighlightColors.$k") }

    val f = colors.flow
    checkColor(f.active, "flow.active")
    checkColor(f.wait, "flow.wait")
    checkColor(f.thinking, "flow.thinking")
    checkColor(f.subagent, "flow.subagent")
    checkColor(f.pinGlow, "flow.pinGlow")

    validateInkColors(colors.ink, modeLabel, errors)
}

private fun validateInkColors(
    ink: ResolvedInkColors,
    modeLabel: String,
    errors: MutableList<String>,
) {
    fun checkFill(fill: InkFill, slotPath: String) {
        when (fill) {
            is InkFill.Solid -> {
                if (fill.color == Color.Unspecified) {
                    errors += "[$modeLabel] $slotPath.color must not be Color.Unspecified"
                }
            }
            is InkFill.Gradient -> {
                if (fill.stops.size < 2) {
                    errors += "[$modeLabel] $slotPath.stops must have at least 2 colors (was ${fill.stops.size})"
                }
                if (fill.stopPositions.size != fill.stops.size) {
                    errors += "[$modeLabel] $slotPath.stopPositions size (${fill.stopPositions.size}) must match stops size (${fill.stops.size})"
                }
                if (!fill.angleDeg.isFinite()) {
                    errors += "[$modeLabel] $slotPath.angleDeg must be finite (was ${fill.angleDeg})"
                }
                if (fill.fallback == Color.Unspecified) {
                    errors += "[$modeLabel] $slotPath.fallback must not be Color.Unspecified"
                }
                fill.stops.forEachIndexed { idx, stopColor ->
                    if (stopColor == Color.Unspecified) {
                        errors += "[$modeLabel] $slotPath.stops[$idx] must not be Color.Unspecified"
                    }
                }
                fill.stopPositions.forEachIndexed { idx, pos ->
                    if (!pos.isFinite() || pos < 0f || pos > 1f) {
                        errors += "[$modeLabel] $slotPath.stopPositions[$idx] out of 0..1 ($pos)"
                    } else if (idx > 0 && pos < fill.stopPositions[idx - 1]) {
                        errors += "[$modeLabel] $slotPath.stopPositions must be non-decreasing (${fill.stopPositions[idx - 1]} > $pos)"
                    }
                }
            }
        }
    }
    checkFill(ink.heading, "ink.heading")
    checkFill(ink.metric, "ink.metric")
    checkFill(ink.assistant, "ink.assistant")
    checkFill(ink.thinking, "ink.thinking")
}

private fun validateLockedColorInvariance(
    a: ResolvedStyleColors,
    b: ResolvedStyleColors,
    modeLabel: String,
    errors: MutableList<String>,
) {
    for (slot in ThemeColorSlot.entries) {
        if (slot.read(a.colorScheme) != slot.read(b.colorScheme)) {
            errors += "[$modeLabel] ColorPolicy.Locked pack leaked BaseColorInput into colorScheme.${slot.name}"
            break
        }
    }
    if (a.textColors != b.textColors) {
        errors += "[$modeLabel] ColorPolicy.Locked pack leaked BaseColorInput into textColors"
    }
    if (a.extendColors != b.extendColors) {
        errors += "[$modeLabel] ColorPolicy.Locked pack leaked BaseColorInput into extendColors"
    }
    if (a.codeHighlightColors != b.codeHighlightColors) {
        errors += "[$modeLabel] ColorPolicy.Locked pack leaked BaseColorInput into codeHighlightColors"
    }
    if (a.flow != b.flow) {
        errors += "[$modeLabel] ColorPolicy.Locked pack leaked BaseColorInput into flow"
    }
    if (a.ink != b.ink) {
        errors += "[$modeLabel] ColorPolicy.Locked pack leaked BaseColorInput into ink"
    }
    if (a.namedColors != b.namedColors) {
        errors += "[$modeLabel] ColorPolicy.Locked pack leaked BaseColorInput into namedColors"
    }
}

internal fun collectCompiledSurfaceErrors(
    packId: String,
    compiled: CompiledSurfacePack,
    colors: ResolvedStyleColors,
    prefix: String = "runtime",
): List<String> {
    val errors = ArrayList<String>()
    val requiredSlots = SurfaceSlot.entries.toSet()

    val missingGlass = requiredSlots - compiled.glassAllowedSlots.slots.keys
    if (missingGlass.isNotEmpty()) {
        errors += "[$prefix] glassAllowedSlots missing slots: $missingGlass"
    }
    val missingOpaque = requiredSlots - compiled.opaqueFallbackSlots.slots.keys
    if (missingOpaque.isNotEmpty()) {
        errors += "[$prefix] opaqueFallbackSlots missing slots: $missingOpaque"
    }

    val sem = compiled.semantics
    if (!sem.staticBackdropBlurDp.isFinite() || sem.staticBackdropBlurDp < 0f) {
        errors += "[$prefix] semantics.staticBackdropBlurDp must be finite and >= 0 (was ${sem.staticBackdropBlurDp})"
    }

    val namedKeys = colors.namedColors.keys
    fun checkColorSpec(spec: ColorSpec, location: String) {
        when (spec) {
            is ColorSpec.Named -> {
                if (spec.key !in namedKeys) {
                    errors += "[$prefix] $location references missing named color '${spec.key}' in StylePack '$packId'"
                }
            }
            is ColorSpec.Blend -> {
                if (!spec.fraction.isFinite() || spec.fraction < 0f || spec.fraction > 1f) {
                    errors += "[$prefix] $location has invalid blend fraction ${spec.fraction} (must be finite in 0..1)"
                }
                checkColorSpec(spec.base, "$location.base")
                checkColorSpec(spec.overlay, "$location.overlay")
            }
            is ColorSpec.WithAlpha -> {
                if (!spec.alpha.isFinite() || spec.alpha < 0f || spec.alpha > 1f) {
                    errors += "[$prefix] $location has invalid alpha ${spec.alpha} (must be finite in 0..1)"
                }
                checkColorSpec(spec.color, "$location.color")
            }
            is ColorSpec.Scheme, is ColorSpec.Extend, ColorSpec.GlassBorder, is ColorSpec.Absolute -> Unit
        }
    }

    fun checkSurfaceSpec(spec: SurfaceSpec, location: String) {
        if (!spec.elevationDp.isFinite() || spec.elevationDp < 0f) {
            errors += "[$prefix] $location.elevationDp must be finite and >= 0 (was ${spec.elevationDp})"
        }
        when (val fill = spec.fill) {
            FillSpec.None -> Unit
            is FillSpec.Solid -> {
                if (!fill.alpha.isFinite() || fill.alpha < 0f || fill.alpha > 1f) {
                    errors += "[$prefix] $location.fill.alpha out of 0..1 (${fill.alpha})"
                }
                checkColorSpec(fill.color, "$location.fill.color")
            }
            is FillSpec.Gradient -> {
                if (fill.colors.size < 2) {
                    errors += "[$prefix] $location.fill.colors must contain at least 2 colors (was ${fill.colors.size})"
                }
                if (!fill.angleDeg.isFinite()) {
                    errors += "[$prefix] $location.fill.angleDeg must be finite (was ${fill.angleDeg})"
                }
                if (fill.stops.isNotEmpty()) {
                    if (fill.stops.size != fill.colors.size) {
                        errors += "[$prefix] $location.fill.stops size (${fill.stops.size}) must match colors size (${fill.colors.size})"
                    }
                    fill.stops.forEachIndexed { idx, stop ->
                        if (!stop.isFinite() || stop < 0f || stop > 1f) {
                            errors += "[$prefix] $location.fill.stops[$idx] out of 0..1 ($stop)"
                        }
                    }
                }
                fill.colors.forEachIndexed { idx, c -> checkColorSpec(c, "$location.fill.colors[$idx]") }
            }
            is FillSpec.Image -> {
                if (!fill.overlayAlpha.isFinite() || fill.overlayAlpha < 0f || fill.overlayAlpha > 1f) {
                    errors += "[$prefix] $location.fill.overlayAlpha out of 0..1 (${fill.overlayAlpha})"
                }
            }
        }
        spec.effects.forEachIndexed { idx, eff ->
            when (eff) {
                is EffectSpec.Glass -> {
                    if (!eff.blurDp.isFinite() || eff.blurDp < 0f) {
                        errors += "[$prefix] $location.effects[$idx].blurDp must be finite and >= 0"
                    }
                    if (!eff.tintAlpha.isFinite() || eff.tintAlpha < 0f || eff.tintAlpha > 1f) {
                        errors += "[$prefix] $location.effects[$idx].tintAlpha out of 0..1"
                    }
                    checkColorSpec(eff.tint, "$location.effects[$idx].tint")
                }
                is EffectSpec.Grain -> {
                    if (!eff.alpha.isFinite() || eff.alpha < 0f || eff.alpha > 1f) {
                        errors += "[$prefix] $location.effects[$idx].alpha out of 0..1"
                    }
                }
            }
        }
        spec.stroke?.let { s ->
            if (!s.widthDp.isFinite() || s.widthDp < 0f) {
                errors += "[$prefix] $location.stroke.widthDp must be finite and >= 0"
            }
            if (!s.alpha.isFinite() || s.alpha < 0f || s.alpha > 1f) {
                errors += "[$prefix] $location.stroke.alpha out of 0..1 (${s.alpha})"
            }
            checkColorSpec(s.color, "$location.stroke.color")
        }
        spec.outerShadows.forEachIndexed { idx, sh ->
            if (!sh.radiusDp.isFinite() || sh.radiusDp < 0f || !sh.spreadDp.isFinite() || !sh.offsetXDp.isFinite() || !sh.offsetYDp.isFinite()) {
                errors += "[$prefix] $location.outerShadows[$idx] has invalid numeric parameter"
            }
            if (!sh.alpha.isFinite() || sh.alpha < 0f || sh.alpha > 1f) {
                errors += "[$prefix] $location.outerShadows[$idx].alpha out of 0..1 (${sh.alpha})"
            }
            checkColorSpec(sh.color, "$location.outerShadows[$idx].color")
        }
        spec.innerShadows.forEachIndexed { idx, sh ->
            if (!sh.radiusDp.isFinite() || sh.radiusDp < 0f || !sh.spreadDp.isFinite() || !sh.offsetXDp.isFinite() || !sh.offsetYDp.isFinite()) {
                errors += "[$prefix] $location.innerShadows[$idx] has invalid numeric parameter"
            }
            if (!sh.alpha.isFinite() || sh.alpha < 0f || sh.alpha > 1f) {
                errors += "[$prefix] $location.innerShadows[$idx].alpha out of 0..1 (${sh.alpha})"
            }
            checkColorSpec(sh.color, "$location.innerShadows[$idx].color")
        }
        when (val rim = spec.rimStroke) {
            is RimStrokeSpec.Uniform -> {
                if (!rim.widthDp.isFinite() || rim.widthDp < 0f) {
                    errors += "[$prefix] $location.rimStroke.widthDp must be finite and >= 0"
                }
                if (!rim.alpha.isFinite() || rim.alpha < 0f || rim.alpha > 1f) {
                    errors += "[$prefix] $location.rimStroke.alpha out of 0..1 (${rim.alpha})"
                }
                checkColorSpec(rim.color, "$location.rimStroke.color")
            }
            is RimStrokeSpec.DirectionalBevel -> {
                if (!rim.widthDp.isFinite() || rim.widthDp < 0f) {
                    errors += "[$prefix] $location.rimStroke.widthDp must be finite and >= 0"
                }
                if (!rim.angleDeg.isFinite()) {
                    errors += "[$prefix] $location.rimStroke.angleDeg must be finite (${rim.angleDeg})"
                }
                if (!rim.alpha.isFinite() || rim.alpha < 0f || rim.alpha > 1f) {
                    errors += "[$prefix] $location.rimStroke.alpha out of 0..1 (${rim.alpha})"
                }
                checkColorSpec(rim.lightColor, "$location.rimStroke.lightColor")
                checkColorSpec(rim.darkColor, "$location.rimStroke.darkColor")
            }
            null -> Unit
        }
    }

    checkColorSpec(sem.pageCanvasColor, "semantics.pageCanvasColor")
    checkColorSpec(sem.cardContainerColor, "semantics.cardContainerColor")
    checkColorSpec(sem.insetContainerColor, "semantics.insetContainerColor")
    checkColorSpec(sem.dialogContainerColor, "semantics.dialogContainerColor")
    checkColorSpec(sem.dividerColor, "semantics.dividerColor")
    checkColorSpec(sem.badgeContentColor, "semantics.badgeContentColor")
    checkColorSpec(sem.etchedDividerDark, "semantics.etchedDividerDark")
    checkColorSpec(sem.etchedDividerLight, "semantics.etchedDividerLight")
    checkColorSpec(sem.selectedCardContentColor, "semantics.selectedCardContentColor")
    checkColorSpec(sem.fieldContainerColor, "semantics.fieldContainerColor")
    checkColorSpec(sem.fieldBorderColor, "semantics.fieldBorderColor")
    checkColorSpec(sem.fieldFocusedBorderColor, "semantics.fieldFocusedBorderColor")
    checkColorSpec(sem.fieldReadOnlyBorderColor, "semantics.fieldReadOnlyBorderColor")

    compiled.glassAllowedSlots.slots.forEach { (slot, spec) ->
        checkSurfaceSpec(spec, "glassAllowedSlots.$slot")
    }
    compiled.opaqueFallbackSlots.slots.forEach { (slot, spec) ->
        checkSurfaceSpec(spec, "opaqueFallbackSlots.$slot")
    }

    return errors
}
