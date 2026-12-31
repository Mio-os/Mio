package com.mine.mio.core.designsystem.theme.style

import androidx.compose.runtime.Immutable
import com.mine.mio.core.designsystem.theme.BaseColorInput
import com.mine.mio.core.designsystem.theme.ResolvedStyleColors
import com.mine.mio.core.model.StyleTuningValue

/**
 * 风格包编译后的通用光学与宿主语义通道：
 * 13 个宿主语义色槽全部编译期非空必填、零静默兜底。
 */
@Immutable
data class CompiledSurfaceSemantics(
    val supportsGlass: Boolean,
    val usesChromaticNavLens: Boolean,
    val staticBackdropBlurDp: Float,
    val pageCanvasColor: ColorSpec,
    val cardContainerColor: ColorSpec,
    val insetContainerColor: ColorSpec,
    val dialogContainerColor: ColorSpec,
    val dividerColor: ColorSpec,
    val badgeContentColor: ColorSpec,
    val etchedDividerDark: ColorSpec,
    val etchedDividerLight: ColorSpec,
    val selectedCardContentColor: ColorSpec,
    val fieldContainerColor: ColorSpec,
    val fieldBorderColor: ColorSpec,
    val fieldFocusedBorderColor: ColorSpec,
    val fieldReadOnlyBorderColor: ColorSpec,
    val userBubbleNeutralOnSurface: Boolean,
)

@Immutable
data class CompiledSurfacePack(
    val glassAllowedSlots: SurfaceSpecPack,
    val opaqueFallbackSlots: SurfaceSpecPack,
    val semantics: CompiledSurfaceSemantics,
)

@Immutable
data class ResolvedStylePack(
    val pack: StylePack,
    val sanitizedTuning: Map<String, StyleTuningValue>,
    val colors: ResolvedStyleColors,
    val compiledSurface: CompiledSurfacePack,
    val isDark: Boolean,
    val allowGlass: Boolean,
)

/**
 * 唯一风格解析管线：`pack.tuningSchema.sanitize` -> `pack.resolveColors` -> `pack.surfaceCompiler`。
 */
object StyleResolver {
    fun resolve(
        pack: StylePack,
        rawTuning: Map<String, StyleTuningValue> = emptyMap(),
        baseInput: BaseColorInput,
        allowGlass: Boolean = true,
    ): ResolvedStylePack {
        val sanitized = pack.tuningSchema.sanitize(rawTuning)
        val colors = pack.resolveColors(baseInput, sanitized)
        val compiled = pack.surfaceCompiler(colors, baseInput.isDark, sanitized, allowGlass)
        val errors = collectCompiledSurfaceErrors(pack.id, compiled, colors)
        if (errors.isNotEmpty()) {
            throw StylePackValidationException(pack.id, errors)
        }
        return ResolvedStylePack(
            pack = pack,
            sanitizedTuning = sanitized,
            colors = colors,
            compiledSurface = compiled,
            isDark = baseInput.isDark,
            allowGlass = allowGlass,
        )
    }
}
