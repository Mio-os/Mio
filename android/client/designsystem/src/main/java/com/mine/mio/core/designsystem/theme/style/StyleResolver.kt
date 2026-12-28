package com.mine.mio.core.designsystem.theme.style

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.mine.mio.core.designsystem.theme.CodeHighlightColors
import com.mine.mio.core.designsystem.theme.ExtendColors
import com.mine.mio.core.model.StyleTuningValue

private const val DefaultStaticBackdropBlurDp = 20f

/**
 * 风格包色板派生结果：覆写后的语义 ColorScheme、扩展色板、可选代码高亮色板与本包自持命名色表（内核零特判）。
 */
@Immutable
data class ResolvedPackPalette(
    val colorScheme: ColorScheme,
    val extendColors: ExtendColors,
    val namedColors: Map<String, Color> = emptyMap(),
    val codeHighlightColors: CodeHighlightColors? = null,
)

/**
 * 风格包编译后的通用光学与宿主语义通道（内核完全去基底枚举硬编码）。
 */
@Immutable
data class CompiledSurfaceSemantics(
    val supportsGlass: Boolean = false,
    val usesChromaticNavLens: Boolean = false,
    val staticBackdropBlurDp: Float = DefaultStaticBackdropBlurDp,
    val pageCanvasColor: ColorSpec? = null,
    val cardContainerColor: ColorSpec? = null,
    val insetContainerColor: ColorSpec? = null,
    val dialogContainerColor: ColorSpec? = null,
    val dividerColor: ColorSpec? = null,
    val badgeContentColor: ColorSpec? = null,
    val etchedDividerDark: ColorSpec? = null,
    val etchedDividerLight: ColorSpec? = null,
    val userBubbleNeutralOnSurface: Boolean = false,
)

@Immutable
data class CompiledSurfacePack(
    val glassAllowedSlots: SurfaceSpecPack,
    val opaqueFallbackSlots: SurfaceSpecPack,
    val semantics: CompiledSurfaceSemantics = CompiledSurfaceSemantics(),
)

@Immutable
data class ResolvedStylePack(
    val pack: StylePack,
    val sanitizedTuning: Map<String, StyleTuningValue>,
    val palette: ResolvedPackPalette,
    val compiledSurface: CompiledSurfacePack,
    val isDark: Boolean,
    val allowGlass: Boolean,
)

internal fun emptySurfaceSpecPack(): SurfaceSpecPack =
    SurfaceSpecPack(SurfaceSlot.entries.associateWith { SurfaceSpec() })

/**
 * 唯一风格解析管线：`pack.tuningSchema.sanitize` -> `pack.paletteTransform` -> `pack.surfaceCompiler`。
 */
object StyleResolver {
    fun resolve(
        pack: StylePack,
        rawTuning: Map<String, StyleTuningValue> = emptyMap(),
        baseScheme: ColorScheme,
        extendColors: ExtendColors,
        isDark: Boolean,
        allowGlass: Boolean = true,
    ): ResolvedStylePack {
        val sanitized = pack.tuningSchema.sanitize(rawTuning)
        val palette = pack.paletteTransform(baseScheme, extendColors, isDark, sanitized)
        val compiled = pack.surfaceCompiler(palette, isDark, sanitized, allowGlass)
        return ResolvedStylePack(
            pack = pack,
            sanitizedTuning = sanitized,
            palette = palette,
            compiledSurface = compiled,
            isDark = isDark,
            allowGlass = allowGlass,
        )
    }
}
