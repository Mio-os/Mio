package com.mine.mio.core.designsystem.theme.style.packs.debug

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.mine.mio.core.designsystem.theme.BaseColorInput
import com.mine.mio.core.designsystem.theme.BaseFlowColors
import com.mine.mio.core.designsystem.theme.CodeHighlightColors
import com.mine.mio.core.designsystem.theme.ExtendColors
import com.mine.mio.core.designsystem.theme.ResolvedStyleColors
import com.mine.mio.core.designsystem.theme.buildSolidInkSlots
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.StyleTuningValue

internal val BrutalistYellow = Color(0xFFFFE600)
internal val BrutalistFailedBg = Color(0xFFC40000)
private val BrutalistYellowDim = Color(0xFFE6CE00)
private val BrutalistCreamBg = Color(0xFFFFF8D6)
private val BrutalistLightSurfaceLow = Color(0xFFFFFBE6)
private val BrutalistLightSurfaceHigh = Color(0xFFFFF199)
private val BrutalistLightVariant = Color(0xFFF3F0DC)
private val BrutalistLightSecondaryText = Color(0xFF1A1A1A)
private val BrutalistLightError = Color(0xFFC40000)
private val BrutalistLightErrorContainer = Color(0xFFFFD6D6)
private val BrutalistLightSuccess = Color(0xFF006B1D)
private val BrutalistAccentRed = Color(0xFFC42B00)

private val BrutalistDarkBg = Color(0xFF0E0E0E)
private val BrutalistDarkSurface = Color(0xFF161616)
private val BrutalistDarkSurfaceHigh = Color(0xFF222222)
private val BrutalistDarkSurfaceHighest = Color(0xFF302D00)
private val BrutalistDarkVariant = Color(0xFF1F1F1F)
private val BrutalistDarkSecondaryText = Color(0xFFE6E6E6)
private val BrutalistDarkError = Color(0xFFFF6B6B)
private val BrutalistDarkErrorContainer = Color(0xFF5A0000)
private val BrutalistDarkSuccess = Color(0xFF4ADE80)
private val BrutalistDarkDimAccent = Color(0xFF2B2B2B)

// High-contrast Brutalist syntax highlight tokens (>= 5.4:1 against CodeBlock surfaceVariant in both modes)
private val BrutalistLightCodeKeyword = Color(0xFFC40000)
private val BrutalistLightCodeString = Color(0xFF005C1A)
private val BrutalistLightCodeNumber = Color(0xFF0033CC)
private val BrutalistLightCodeComment = Color(0xFF555246)
private val BrutalistLightCodeFunction = Color(0xFF002699)
private val BrutalistLightCodeOperator = Color(0xFF8A1C00)
private val BrutalistLightCodePunctuation = Color(0xFF1A1A1A)
private val BrutalistLightCodeClassName = Color(0xFF6B00A8)
private val BrutalistLightCodeProperty = Color(0xFF9E1F00)
private val BrutalistLightCodeBoolean = Color(0xFF7A3E00)
private val BrutalistLightCodeVariable = Color(0xFF111111)
private val BrutalistLightCodeTag = Color(0xFFB30000)
private val BrutalistLightCodeAttrName = Color(0xFF5C3D00)
private val BrutalistLightCodeAttrValue = Color(0xFF005238)

private val BrutalistDarkCodeNumber = Color(0xFF38BDF8)
private val BrutalistDarkCodeComment = Color(0xFFA8A89A)
private val BrutalistDarkCodeFunction = Color(0xFF60D5FF)
private val BrutalistDarkCodeOperator = Color(0xFFFF8A4C)
private val BrutalistDarkCodeClassName = Color(0xFFFFF066)
private val BrutalistDarkCodeBoolean = Color(0xFFF472B6)
private val BrutalistDarkCodeTag = Color(0xFFFF5E5B)
private val BrutalistDarkCodeAttrName = Color(0xFFFACC15)
private val BrutalistDarkCodeAttrValue = Color(0xFF86EFAC)

internal object BrutalistColorKeys {
    const val BORDER = "brutalist.border"
    const val SHADOW = "brutalist.shadow"
    const val BADGE_CONTENT = "brutalist.badgeContent"
}

private val BrutalistDarkColorScheme: ColorScheme = darkColorScheme(
    primary = BrutalistYellow,
    onPrimary = Color.Black,
    primaryContainer = BrutalistYellow,
    onPrimaryContainer = Color.Black,
    inversePrimary = Color.Black,
    secondary = Color.White,
    onSecondary = Color.Black,
    secondaryContainer = BrutalistDarkSurfaceHighest,
    onSecondaryContainer = BrutalistYellow,
    tertiary = BrutalistAccentRed,
    onTertiary = Color.White,
    tertiaryContainer = BrutalistYellow,
    onTertiaryContainer = Color.Black,
    background = BrutalistDarkBg,
    onBackground = Color.White,
    surface = BrutalistDarkSurface,
    onSurface = Color.White,
    surfaceVariant = BrutalistDarkVariant,
    onSurfaceVariant = BrutalistDarkSecondaryText,
    surfaceTint = BrutalistYellow,
    inverseSurface = BrutalistYellow,
    inverseOnSurface = Color.Black,
    error = BrutalistDarkError,
    onError = Color.Black,
    errorContainer = BrutalistDarkErrorContainer,
    onErrorContainer = Color.White,
    outline = BrutalistYellow,
    outlineVariant = Color.White,
    scrim = Color.Black,
    surfaceBright = BrutalistDarkSurfaceHigh,
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = BrutalistDarkSurface,
    surfaceContainer = BrutalistDarkSurface,
    surfaceContainerHigh = BrutalistDarkSurfaceHigh,
    surfaceContainerHighest = BrutalistDarkSurfaceHighest,
    primaryFixed = BrutalistYellow,
    primaryFixedDim = BrutalistYellowDim,
    onPrimaryFixed = Color.Black,
    onPrimaryFixedVariant = BrutalistLightSecondaryText,
    secondaryFixed = BrutalistLightSurfaceHigh,
    secondaryFixedDim = BrutalistYellowDim,
    onSecondaryFixed = Color.Black,
    onSecondaryFixedVariant = BrutalistLightSecondaryText,
    tertiaryFixed = BrutalistDarkDimAccent,
    tertiaryFixedDim = BrutalistDarkSurfaceHigh,
    onTertiaryFixed = Color.White,
    onTertiaryFixedVariant = BrutalistDarkSecondaryText,
)

private val BrutalistLightColorScheme: ColorScheme = lightColorScheme(
    primary = Color.Black,
    onPrimary = BrutalistYellow,
    primaryContainer = BrutalistYellow,
    onPrimaryContainer = Color.Black,
    inversePrimary = BrutalistYellow,
    secondary = Color.Black,
    onSecondary = BrutalistYellow,
    secondaryContainer = BrutalistLightSurfaceHigh,
    onSecondaryContainer = Color.Black,
    tertiary = BrutalistAccentRed,
    onTertiary = Color.White,
    tertiaryContainer = BrutalistYellow,
    onTertiaryContainer = Color.Black,
    background = BrutalistCreamBg,
    onBackground = Color.Black,
    surface = Color.White,
    onSurface = Color.Black,
    surfaceVariant = BrutalistLightVariant,
    onSurfaceVariant = BrutalistLightSecondaryText,
    surfaceTint = Color.Black,
    inverseSurface = Color.Black,
    inverseOnSurface = BrutalistYellow,
    error = BrutalistLightError,
    onError = Color.White,
    errorContainer = BrutalistLightErrorContainer,
    onErrorContainer = Color.Black,
    outline = Color.Black,
    outlineVariant = Color.Black,
    scrim = Color.Black,
    surfaceBright = Color.White,
    surfaceDim = BrutalistLightVariant,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = BrutalistLightSurfaceLow,
    surfaceContainer = Color.White,
    surfaceContainerHigh = BrutalistLightSurfaceHigh,
    surfaceContainerHighest = BrutalistYellow,
    primaryFixed = BrutalistYellow,
    primaryFixedDim = BrutalistYellowDim,
    onPrimaryFixed = Color.Black,
    onPrimaryFixedVariant = BrutalistLightSecondaryText,
    secondaryFixed = BrutalistLightSurfaceHigh,
    secondaryFixedDim = BrutalistYellowDim,
    onSecondaryFixed = Color.Black,
    onSecondaryFixedVariant = BrutalistLightSecondaryText,
    tertiaryFixed = BrutalistLightErrorContainer,
    tertiaryFixedDim = BrutalistLightVariant,
    onTertiaryFixed = Color.Black,
    onTertiaryFixedVariant = BrutalistLightSecondaryText,
)

// 严格确定性 68 槽浅色扩展色板（ColorPolicy.Locked：零输入色源依赖）
private val BrutalistLightExtendColors: ExtendColors = ExtendColors(
    red1 = Color(0xFFFFECE8), red2 = Color(0xFFFDCBC5), red3 = Color(0xFFFBACA3),
    red4 = Color(0xFFF98981), red5 = Color(0xFFF76560), red6 = BrutalistLightError,
    red7 = Color(0xFFB50000), red8 = BrutalistLightError, red9 = Color(0xFF8C0000),
    red10 = Color(0xFF5C0000),
    orange1 = Color(0xFFFFF7E0), orange2 = Color(0xFFFFE5A8), orange3 = Color(0xFFFFCF70),
    orange4 = Color(0xFFFFB83D), orange5 = Color(0xFFFF9A1F), orange6 = Color(0xFFE67300),
    orange7 = Color(0xFFB85400), orange8 = Color(0xFF8F3E00), orange9 = Color(0xFF6E2D00),
    orange10 = Color(0xFF4D1E00),
    green1 = Color(0xFFE8FFEC), green2 = Color(0xFFAFF0BA), green3 = Color(0xFF7BE18F),
    green4 = Color(0xFF4CD267), green5 = Color(0xFF23B847), green6 = Color(0xFF00962C),
    green7 = BrutalistLightSuccess, green8 = Color(0xFF005E1A), green9 = BrutalistLightSuccess,
    green10 = Color(0xFF004513),
    blue1 = Color(0xFFE8F4FF), blue2 = Color(0xFFC3E0FE), blue3 = Color(0xFF99C8FD),
    blue4 = Color(0xFF6EAEFC), blue5 = Color(0xFF428EFB), blue6 = Color(0xFF1A6AF0),
    blue7 = Color(0xFF004CC7), blue8 = Color(0xFF003599), blue9 = Color(0xFF002470),
    blue10 = Color(0xFF001647),
    gray1 = Color(0xFFFAF9F0), gray2 = Color(0xFFF3F0DC), gray3 = Color(0xFFE0DDC8),
    gray4 = Color(0xFFC2BFB0), gray5 = Color(0xFF9E9B8F), gray6 = Color(0xFF78766D),
    gray7 = Color(0xFF57554E), gray8 = Color(0xFF383732), gray9 = Color(0xFF1F1E1C),
    gray10 = Color(0xFF0E0E0E),
    onScrim = Color.White,
    meshBase = BrutalistCreamBg, meshBlob1 = BrutalistYellow,
    meshBlob2 = BrutalistLightSurfaceHigh, meshBlob3 = BrutalistLightErrorContainer,
    pillGlowBlue = Color(0xFF0033CC), pillGlowRed = BrutalistLightError,
    pillGlowYellow = BrutalistYellow, pillGlowGreen = BrutalistLightSuccess,
    comfyModel = Color(0xFF6B00A8), comfyClip = Color(0xFFB85400), comfyVae = BrutalistLightError,
    comfyConditioning = Color(0xFF8A1C00), comfyLatent = Color(0xFF9E006B), comfyImage = Color(0xFF0033CC),
    comfyMask = BrutalistLightSuccess, comfyVideo = Color(0xFF005238), comfyFallback = Color(0xFF383732),
)

// 严格确定性 68 槽深色扩展色板（ColorPolicy.Locked：零输入色源依赖）
private val BrutalistDarkExtendColors: ExtendColors = ExtendColors(
    red1 = Color(0xFF4D0008), red2 = Color(0xFF73000E), red3 = Color(0xFF9E0D1B),
    red4 = Color(0xFFC72630), red5 = Color(0xFFE8484D), red6 = BrutalistDarkError,
    red7 = Color(0xFFFF8A8A), red8 = BrutalistDarkError, red9 = Color(0xFFFFC7C7),
    red10 = Color(0xFFFFEBE8),
    orange1 = Color(0xFF4D1B00), orange2 = Color(0xFF783000), orange3 = Color(0xFFA64B0A),
    orange4 = Color(0xFFD26913), orange5 = Color(0xFFFF8D1F), orange6 = Color(0xFFFFA038),
    orange7 = Color(0xFFFFBC66), orange8 = Color(0xFFFFD499), orange9 = Color(0xFFFFE6C2),
    orange10 = Color(0xFFFFF5E6),
    green1 = Color(0xFF004513), green2 = Color(0xFF006620), green3 = Color(0xFF088A30),
    green4 = Color(0xFF14AD42), green5 = Color(0xFF22C755), green6 = Color(0xFF34D86A),
    green7 = BrutalistDarkSuccess, green8 = Color(0xFF86EFAC), green9 = BrutalistDarkSuccess,
    green10 = Color(0xFFE6FFEC),
    blue1 = Color(0xFF001647), blue2 = Color(0xFF042D78), blue3 = Color(0xFF104BA3),
    blue4 = Color(0xFF2470CF), blue5 = Color(0xFF3B97FA), blue6 = Color(0xFF5CB2FF),
    blue7 = Color(0xFF85C8FF), blue8 = Color(0xFFADDBFF), blue9 = Color(0xFFD1ECFF),
    blue10 = Color(0xFFEBF7FF),
    gray1 = Color(0xFF121212), gray2 = Color(0xFF1F1F1F), gray3 = Color(0xFF333333),
    gray4 = Color(0xFF4D4D4D), gray5 = Color(0xFF6B6B6B), gray6 = Color(0xFF8C8C8C),
    gray7 = Color(0xFFADADAD), gray8 = Color(0xFFCCCCCC), gray9 = Color(0xFFE6E6E6),
    gray10 = Color(0xFFF7F7F7),
    onScrim = Color.White,
    meshBase = BrutalistDarkBg, meshBlob1 = BrutalistDarkSurfaceHighest,
    meshBlob2 = BrutalistDarkSurfaceHigh, meshBlob3 = BrutalistDarkErrorContainer,
    pillGlowBlue = BrutalistDarkCodeNumber, pillGlowRed = BrutalistDarkError,
    pillGlowYellow = BrutalistYellow, pillGlowGreen = BrutalistDarkSuccess,
    comfyModel = BrutalistDarkCodeBoolean, comfyClip = BrutalistDarkCodeAttrName, comfyVae = BrutalistDarkError,
    comfyConditioning = BrutalistDarkCodeOperator, comfyLatent = BrutalistDarkCodeClassName, comfyImage = BrutalistDarkCodeFunction,
    comfyMask = BrutalistDarkSuccess, comfyVideo = BrutalistDarkCodeAttrValue, comfyFallback = BrutalistDarkSecondaryText,
)

private fun buildBrutalistCodeHighlightColors(isDark: Boolean, bodyText: Color): CodeHighlightColors =
    if (isDark) {
        CodeHighlightColors(
            keyword = BrutalistYellow,
            string = BrutalistDarkSuccess,
            number = BrutalistDarkCodeNumber,
            comment = BrutalistDarkCodeComment,
            function = BrutalistDarkCodeFunction,
            operator = BrutalistDarkCodeOperator,
            punctuation = BrutalistDarkSecondaryText,
            className = BrutalistDarkCodeClassName,
            property = BrutalistDarkError,
            boolean = BrutalistDarkCodeBoolean,
            variable = Color.White,
            tag = BrutalistDarkCodeTag,
            attrName = BrutalistDarkCodeAttrName,
            attrValue = BrutalistDarkCodeAttrValue,
            fallback = bodyText,
        )
    } else {
        CodeHighlightColors(
            keyword = BrutalistLightCodeKeyword,
            string = BrutalistLightCodeString,
            number = BrutalistLightCodeNumber,
            comment = BrutalistLightCodeComment,
            function = BrutalistLightCodeFunction,
            operator = BrutalistLightCodeOperator,
            punctuation = BrutalistLightCodePunctuation,
            className = BrutalistLightCodeClassName,
            property = BrutalistLightCodeProperty,
            boolean = BrutalistLightCodeBoolean,
            variable = BrutalistLightCodeVariable,
            tag = BrutalistLightCodeTag,
            attrName = BrutalistLightCodeAttrName,
            attrValue = BrutalistLightCodeAttrValue,
            fallback = bodyText,
        )
    }

private val BrutalistLightFlowColors = BaseFlowColors(
    active = Color(0xFF0033CC),
    wait = Color(0xFFB85400),
    thinking = Color(0xFF6B00A8),
    subagent = Color(0xFF005C1A),
    pinGlow = Color(0xFF0033CC),
)

private val BrutalistDarkFlowColors = BaseFlowColors(
    active = BrutalistYellow,
    wait = BrutalistDarkCodeOperator,
    thinking = BrutalistDarkCodeBoolean,
    subagent = BrutalistDarkSuccess,
    pinGlow = BrutalistYellow,
)

internal fun transformBrutalistPalette(
    baseInput: BaseColorInput,
    @Suppress("UNUSED_PARAMETER") tuning: Map<String, StyleTuningValue>,
): ResolvedStyleColors {
    val isDark = baseInput.isDark
    val scheme = if (isDark) BrutalistDarkColorScheme else BrutalistLightColorScheme
    val lockedExtend = if (isDark) BrutalistDarkExtendColors else BrutalistLightExtendColors
    val resolvedText = textColors(scheme, lockedExtend)
    val named = mapOf(
        BrutalistColorKeys.BORDER to if (isDark) BrutalistYellow else Color.Black,
        BrutalistColorKeys.SHADOW to if (isDark) BrutalistYellow else Color.Black,
        BrutalistColorKeys.BADGE_CONTENT to if (isDark) scheme.onSecondaryContainer else scheme.onPrimaryContainer,
    )
    return ResolvedStyleColors(
        colorScheme = scheme,
        textColors = resolvedText,
        extendColors = lockedExtend,
        codeHighlightColors = buildBrutalistCodeHighlightColors(isDark, scheme.onSurface),
        flow = if (isDark) BrutalistDarkFlowColors else BrutalistLightFlowColors,
        ink = buildSolidInkSlots(primaryColor = resolvedText.primary, mutedColor = resolvedText.secondary),
        namedColors = named,
    )
}
