package com.mine.minechat.core.designsystem.theme

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.mine.minechat.core.model.CustomTheme
import com.mine.minechat.core.model.ThemeSettings

/** 当前是否处于深色模式（供需要分辨明暗的组件读取） */
val LocalDarkMode = compositionLocalOf { false }

/** 扩展色板（聊天气泡/代码高亮等语义色），读取 `MaterialTheme.extendColors` */
val LocalExtendColors = compositionLocalOf { lightExtendColors() }

// 明暗/主题切换时整屏配色的渐变时长（毫秒），与颜色模式图标的旋转动画时长保持一致
private const val ThemeAnimMs = 360
private val ThemeColorSpec = tween<Color>(durationMillis = ThemeAnimMs, easing = FastOutSlowInEasing)

/**
 * 取目标 [ColorScheme] 里同一色槽的颜色，并对其做渐变动画。
 * 目标切换时，该色槽会从旧值平滑过渡到新值，而不是一帧跳变。
 */
@Composable
private fun animateSchemeColor(
    target: ColorScheme,
    selector: (ColorScheme) -> Color,
): State<Color> = animateColorAsState(
    targetValue = selector(target),
    animationSpec = ThemeColorSpec,
    label = "schemeColor",
)

/**
 * 把目标 [ColorScheme] 逐槽做渐变动画，返回一整套「正在过渡中」的色板。
 * 覆盖 Material3 全部色槽，这样深色↔浅色、主题↔主题切换时背景、文字、卡片、气泡都平滑渐变。
 */
@Composable
private fun animatedColorScheme(target: ColorScheme): ColorScheme {
    val primary by animateSchemeColor(target) { it.primary }
    val onPrimary by animateSchemeColor(target) { it.onPrimary }
    val primaryContainer by animateSchemeColor(target) { it.primaryContainer }
    val onPrimaryContainer by animateSchemeColor(target) { it.onPrimaryContainer }
    val inversePrimary by animateSchemeColor(target) { it.inversePrimary }
    val secondary by animateSchemeColor(target) { it.secondary }
    val onSecondary by animateSchemeColor(target) { it.onSecondary }
    val secondaryContainer by animateSchemeColor(target) { it.secondaryContainer }
    val onSecondaryContainer by animateSchemeColor(target) { it.onSecondaryContainer }
    val tertiary by animateSchemeColor(target) { it.tertiary }
    val onTertiary by animateSchemeColor(target) { it.onTertiary }
    val tertiaryContainer by animateSchemeColor(target) { it.tertiaryContainer }
    val onTertiaryContainer by animateSchemeColor(target) { it.onTertiaryContainer }
    val background by animateSchemeColor(target) { it.background }
    val onBackground by animateSchemeColor(target) { it.onBackground }
    val surface by animateSchemeColor(target) { it.surface }
    val onSurface by animateSchemeColor(target) { it.onSurface }
    val surfaceVariant by animateSchemeColor(target) { it.surfaceVariant }
    val onSurfaceVariant by animateSchemeColor(target) { it.onSurfaceVariant }
    val surfaceTint by animateSchemeColor(target) { it.surfaceTint }
    val inverseSurface by animateSchemeColor(target) { it.inverseSurface }
    val inverseOnSurface by animateSchemeColor(target) { it.inverseOnSurface }
    val error by animateSchemeColor(target) { it.error }
    val onError by animateSchemeColor(target) { it.onError }
    val errorContainer by animateSchemeColor(target) { it.errorContainer }
    val onErrorContainer by animateSchemeColor(target) { it.onErrorContainer }
    val outline by animateSchemeColor(target) { it.outline }
    val outlineVariant by animateSchemeColor(target) { it.outlineVariant }
    val scrim by animateSchemeColor(target) { it.scrim }
    val surfaceBright by animateSchemeColor(target) { it.surfaceBright }
    val surfaceDim by animateSchemeColor(target) { it.surfaceDim }
    val surfaceContainer by animateSchemeColor(target) { it.surfaceContainer }
    val surfaceContainerHigh by animateSchemeColor(target) { it.surfaceContainerHigh }
    val surfaceContainerHighest by animateSchemeColor(target) { it.surfaceContainerHighest }
    val surfaceContainerLow by animateSchemeColor(target) { it.surfaceContainerLow }
    val surfaceContainerLowest by animateSchemeColor(target) { it.surfaceContainerLowest }
    val primaryFixed by animateSchemeColor(target) { it.primaryFixed }
    val primaryFixedDim by animateSchemeColor(target) { it.primaryFixedDim }
    val onPrimaryFixed by animateSchemeColor(target) { it.onPrimaryFixed }
    val onPrimaryFixedVariant by animateSchemeColor(target) { it.onPrimaryFixedVariant }
    val secondaryFixed by animateSchemeColor(target) { it.secondaryFixed }
    val secondaryFixedDim by animateSchemeColor(target) { it.secondaryFixedDim }
    val onSecondaryFixed by animateSchemeColor(target) { it.onSecondaryFixed }
    val onSecondaryFixedVariant by animateSchemeColor(target) { it.onSecondaryFixedVariant }
    val tertiaryFixed by animateSchemeColor(target) { it.tertiaryFixed }
    val tertiaryFixedDim by animateSchemeColor(target) { it.tertiaryFixedDim }
    val onTertiaryFixed by animateSchemeColor(target) { it.onTertiaryFixed }
    val onTertiaryFixedVariant by animateSchemeColor(target) { it.onTertiaryFixedVariant }

    return ColorScheme(
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        inversePrimary = inversePrimary,
        secondary = secondary,
        onSecondary = onSecondary,
        secondaryContainer = secondaryContainer,
        onSecondaryContainer = onSecondaryContainer,
        tertiary = tertiary,
        onTertiary = onTertiary,
        tertiaryContainer = tertiaryContainer,
        onTertiaryContainer = onTertiaryContainer,
        background = background,
        onBackground = onBackground,
        surface = surface,
        onSurface = onSurface,
        surfaceVariant = surfaceVariant,
        onSurfaceVariant = onSurfaceVariant,
        surfaceTint = surfaceTint,
        inverseSurface = inverseSurface,
        inverseOnSurface = inverseOnSurface,
        error = error,
        onError = onError,
        errorContainer = errorContainer,
        onErrorContainer = onErrorContainer,
        outline = outline,
        outlineVariant = outlineVariant,
        scrim = scrim,
        surfaceBright = surfaceBright,
        surfaceDim = surfaceDim,
        surfaceContainer = surfaceContainer,
        surfaceContainerHigh = surfaceContainerHigh,
        surfaceContainerHighest = surfaceContainerHighest,
        surfaceContainerLow = surfaceContainerLow,
        surfaceContainerLowest = surfaceContainerLowest,
        primaryFixed = primaryFixed,
        primaryFixedDim = primaryFixedDim,
        onPrimaryFixed = onPrimaryFixed,
        onPrimaryFixedVariant = onPrimaryFixedVariant,
        secondaryFixed = secondaryFixed,
        secondaryFixedDim = secondaryFixedDim,
        onSecondaryFixed = onSecondaryFixed,
        onSecondaryFixedVariant = onSecondaryFixedVariant,
        tertiaryFixed = tertiaryFixed,
        tertiaryFixedDim = tertiaryFixedDim,
        onTertiaryFixed = onTertiaryFixed,
        onTertiaryFixedVariant = onTertiaryFixedVariant,
    )
}

/**
 * 按 themeId 解析目标色板：先查预设主题，再读自定义主题的**冻结产物**，均未命中回退默认品牌蓝。
 * 自定义主题不在渲染期重算——色板在创建/编辑保存时一次性生成并冻结（见 withBakedSchemes）。
 */
private fun resolveColorScheme(
    themeId: String,
    customThemes: List<CustomTheme>,
    dark: Boolean,
): ColorScheme {
    PresetThemes.find { it.id == themeId }?.let { return it.getColorScheme(dark) }
    customThemes.find { it.id == themeId }?.frozenColorScheme(dark)?.let { return it }
    return PresetThemes.first().getColorScheme(dark)
}

@Composable
fun MineChatTheme(
    themeId: String = ThemeSettings.DEFAULT_THEME_ID,
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    customThemes: List<CustomTheme> = emptyList(),
    /**
     * 滚动回弹（overscroll）：**默认关**（2026-10-29 用户令「感觉太弹了」，对齐 rikkahub）。
     * false ⇒ `LocalOverscrollFactory provides null`：全局所有 LazyColumn/verticalScroll 变硬边界，
     * 滚到头到哪停哪、无拉伸光效、无回弹；true ⇒ Compose 默认弹性 + Android 12+ 拉伸光效。
     * **全局一闸**：设置页开关改的是这里，所有页面同步生效。
     */
    scrollBounce: Boolean = false,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    // 解析目标色板：动态颜色优先（取壁纸配色），否则按 themeId 选预设/自定义主题
    val target: ColorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        else -> resolveColorScheme(themeId, customThemes, darkTheme)
    }

    val extendColors = if (darkTheme) darkExtendColors() else lightExtendColors()
    // 代码高亮色板的 fallback 槽取主题正文前景色（未着色文本需与气泡正文同色，见 CodeHighlightColors）
    val codeHighlightColors = if (darkTheme) {
        darkCodeHighlightColors(bodyText = target.onSurface)
    } else {
        lightCodeHighlightColors(bodyText = target.onSurface)
    }

    // 回弹闸：关 = 提供**空效果 factory**（不是 null！见 NoOverscrollFactory KDoc：
    // provides null 会回落到旧 LocalOverscrollConfiguration，默认仍回弹 ⇒ 用户实测「关了还在弹」）
    val overscrollFactory = if (scrollBounce) LocalOverscrollFactory.current else NoOverscrollFactory
    CompositionLocalProvider(
        LocalDarkMode provides darkTheme,
        LocalExtendColors provides extendColors,
        LocalCodeHighlightColors provides codeHighlightColors,
        LocalOverscrollFactory provides overscrollFactory,
    ) {
        MaterialTheme(
            colorScheme = animatedColorScheme(target),
            typography = AppTypography,
            shapes = AppShapes,
            content = content,
        )
    }
}

/** 读取扩展色板（聊天气泡/代码高亮等语义色），随 [LocalDarkMode] 明暗自动切换 */
val MaterialTheme.extendColors: ExtendColors
    @Composable
    @ReadOnlyComposable
    get() = LocalExtendColors.current