package com.mine.mio.core.designsystem.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.FontFamily

// 暂用 Material3 默认字体；后续引入自定义字体（res/font）时在此覆盖
val AppTypography = Typography()

// Material 3 Expressive 字体方案：复用 material3 1.5.0 官方 Emphasized 强调槽位。
// 必须显式调用 Typography(fontFamily = FontFamily.SansSerif) 命中 31 参 Expressive 构造器（由 TypographyTokens 生成真正的
// Medium/Bold Emphasized 字重）；无参 Typography() 会落到 15 参兼容构造器并把 *Emphasized 复制回普通槽位。
fun expressiveTypography(): Typography {
    val base = Typography(fontFamily = FontFamily.SansSerif)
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
