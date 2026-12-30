package com.mine.mio.core.designsystem.theme.style

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.mine.mio.core.designsystem.theme.BaseColorInput
import com.mine.mio.core.designsystem.theme.CodeHighlightColors
import com.mine.mio.core.designsystem.theme.ExtendColors
import com.mine.mio.core.designsystem.theme.ResolvedStyleColors
import com.mine.mio.core.model.EffectSettings

private const val MaxPackIdLength = 64
private val ValidPackIdRegex = Regex("^[a-zA-Z0-9][a-zA-Z0-9_-]*$")
private val ForbiddenPackIds = setOf(
    "__proto__",
    "constructor",
    "prototype",
) + EffectSettings.RESERVED_LEGACY_STYLE_KIT_IDS

class StylePackValidationException(
    val packId: String,
    val errors: List<String>,
) : IllegalArgumentException(
    "Invalid StylePack '$packId': ${errors.joinToString("; ")}",
)

private val ProbeExtendLight: ExtendColors = buildProbeExtend(Color(0xFF335577)) // optical-color: synthetic validator probe seed
private val ProbeExtendDark: ExtendColors = buildProbeExtend(Color(0xFF88AACC)) // optical-color: synthetic validator probe seed

private fun buildProbeExtend(c: Color): ExtendColors = ExtendColors(
    red1 = c, red2 = c, red3 = c, red4 = c, red5 = c, red6 = c, red7 = c, red8 = c, red9 = c, red10 = c,
    orange1 = c, orange2 = c, orange3 = c, orange4 = c, orange5 = c, orange6 = c, orange7 = c, orange8 = c, orange9 = c, orange10 = c,
    green1 = c, green2 = c, green3 = c, green4 = c, green5 = c, green6 = c, green7 = c, green8 = c, green9 = c, green10 = c,
    blue1 = c, blue2 = c, blue3 = c, blue4 = c, blue5 = c, blue6 = c, blue7 = c, blue8 = c, blue9 = c, blue10 = c,
    gray1 = c, gray2 = c, gray3 = c, gray4 = c, gray5 = c, gray6 = c, gray7 = c, gray8 = c, gray9 = c, gray10 = c,
    onScrim = Color.White, // optical-color: synthetic validator probe seed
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

private val ProbeLightInput: BaseColorInput by lazy {
    val scheme = lightColorScheme()
    BaseColorInput(scheme, ProbeExtendLight, buildProbeCode(scheme.onSurface), isDark = false)
}

private val ProbeDarkInput: BaseColorInput by lazy {
    val scheme = darkColorScheme()
    BaseColorInput(scheme, ProbeExtendDark, buildProbeCode(scheme.onSurface), isDark = true)
}

internal fun validateStylePack(
    pack: StylePack,
    reservedBuiltInIds: Set<String>,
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
        if (trimmed in ForbiddenPackIds) {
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

    validateTokens(pack.tokens, errors)

    if (errors.isEmpty()) {
        val defaults = pack.tuningSchema.defaults()
        for (probe in listOf(ProbeLightInput, ProbeDarkInput)) {
            val modeLabel = if (probe.isDark) "dark" else "light"
            val colors = try {
                pack.resolveColors(probe, defaults)
            } catch (e: Exception) {
                errors += "resolveColors($modeLabel) threw ${e::class.simpleName}: ${e.message}"
                continue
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

private fun validateTokens(tokens: StylePackTokens, errors: MutableList<String>) {
    val shapes = tokens.shapes
    val spacing = tokens.spacing
    val icons = tokens.icons
    val controls = tokens.controls
    val borders = tokens.borders
    val dpChecks = listOf(
        "shapes.xsCorner" to shapes.xsCorner.value,
        "shapes.smallCorner" to shapes.smallCorner.value,
        "shapes.mediumCorner" to shapes.mediumCorner.value,
        "shapes.largeCorner" to shapes.largeCorner.value,
        "shapes.groupOuterCorner" to shapes.groupOuterCorner.value,
        "shapes.groupInnerCorner" to shapes.groupInnerCorner.value,
        "shapes.groupItemSpacing" to shapes.groupItemSpacing.value,
        "shapes.bubbleTailCorner" to shapes.bubbleTailCorner.value,
        "spacing.xxs" to spacing.xxs.value,
        "spacing.xs" to spacing.xs.value,
        "spacing.sm" to spacing.sm.value,
        "spacing.s" to spacing.s.value,
        "spacing.compact" to spacing.compact.value,
        "spacing.m" to spacing.m.value,
        "spacing.l" to spacing.l.value,
        "spacing.xl" to spacing.xl.value,
        "spacing.xxl" to spacing.xxl.value,
        "spacing.pageSideInset" to spacing.pageSideInset.value,
        "spacing.pageBottomInset" to spacing.pageBottomInset.value,
        "icons.xs" to icons.xs.value,
        "icons.sm" to icons.sm.value,
        "icons.smMd" to icons.smMd.value,
        "icons.md" to icons.md.value,
        "icons.lg" to icons.lg.value,
        "controls.heightXs" to controls.heightXs.value,
        "controls.heightSm" to controls.heightSm.value,
        "controls.heightMd" to controls.heightMd.value,
        "controls.heightLg" to controls.heightLg.value,
        "controls.createToolbarHeight" to controls.createToolbarHeight.value,
        "controls.dialogMaxWidthSm" to controls.dialogMaxWidthSm.value,
        "controls.dialogMaxWidthMd" to controls.dialogMaxWidthMd.value,
        "controls.dialogMaxWidthLg" to controls.dialogMaxWidthLg.value,
        "controls.popoverMaxHeight" to controls.popoverMaxHeight.value,
        "borders.hairline" to borders.hairline.value,
        "borders.strong" to borders.strong.value,
    )
    for ((name, value) in dpChecks) {
        if (!value.isFinite() || value < 0f) {
            errors += "$name must be finite and >= 0 (was $value)"
        }
    }
    if (tokens.motion.colorTransitionMs < 0) {
        errors += "motion.colorTransitionMs must be >= 0 (was ${tokens.motion.colorTransitionMs})"
    }
    when (val fb = tokens.motion.pressFeedback) {
        is PressFeedback.Scale -> {
            if (!fb.factor.isFinite() || fb.factor <= 0f || fb.factor > 2f) {
                errors += "motion.pressFeedback.factor must be finite and in (0, 2] (was ${fb.factor})"
            }
        }
        is PressFeedback.HardOffset -> {
            if (!fb.dx.value.isFinite() || !fb.dy.value.isFinite()) {
                errors += "motion.pressFeedback HardOffset dx/dy must be finite (was ${fb.dx}, ${fb.dy})"
            }
        }
        PressFeedback.FlipInset, PressFeedback.InvertFlash, PressFeedback.None -> Unit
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

    compiled.glassAllowedSlots.slots.forEach { (slot, spec) ->
        checkSurfaceSpec(spec, "glassAllowedSlots.$slot")
    }
    compiled.opaqueFallbackSlots.slots.forEach { (slot, spec) ->
        checkSurfaceSpec(spec, "opaqueFallbackSlots.$slot")
    }

    return errors
}
