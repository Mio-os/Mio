package com.mine.mio.core.designsystem.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.FontFamily
import com.mine.mio.core.designsystem.theme.style.StyleTypographyTokens

/**
 * 1 包 1 字体排版构建器（强制命中 Material3 1.5.0 的 31 参 `Typography(fontFamily = ...)` 构造器）：
 * - 严防无参 15 参兼容构造器 `Typography()` 把全部 `*Emphasized` 槽位退化为普通字重；
 * - 无论标准风格还是 Expressive 风格，全部 15 常规槽 + 15 Emphasized 槽统一继承 `tokens.fontFamily`；
 * - 当 `tokens.useExpressiveTypography == true` 时，主标题与强调标签位直接提升为对应 `*Emphasized` 槽位。
 */
fun buildPackTypography(tokens: StyleTypographyTokens): Typography {
    val base = Typography(fontFamily = tokens.fontFamily)
    if (!tokens.useExpressiveTypography) return base
    return base.copy(
        displayLarge = base.displayLargeEmphasized,
        displayMedium = base.displayMediumEmphasized,
        displaySmall = base.displaySmallEmphasized,
        headlineLarge = base.headlineLargeEmphasized,
        headlineMedium = base.headlineMediumEmphasized,
        headlineSmall = base.headlineSmallEmphasized,
        titleLarge = base.titleLargeEmphasized,
        titleMedium = base.titleMediumEmphasized,
        labelLarge = base.labelLargeEmphasized,
    )
}

val AppTypography: Typography = buildPackTypography(
    StyleTypographyTokens(
        fontFamily = FontFamily.SansSerif,
        codeFontFamily = JetBrainsMono,
        useExpressiveTypography = false,
    ),
)

fun expressiveTypography(fontFamily: FontFamily = FontFamily.SansSerif): Typography =
    buildPackTypography(
        StyleTypographyTokens(
            fontFamily = fontFamily,
            codeFontFamily = JetBrainsMono,
            useExpressiveTypography = true,
        ),
    )
