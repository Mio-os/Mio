package com.mine.minechat.core.designsystem.theme

import android.os.Build
import androidx.compose.animation.core.Animatable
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import com.mine.minechat.core.model.CustomTheme
import com.mine.minechat.core.model.ThemeSettings

/** 当前是否处于深色模式（供需要分辨明暗的组件读取） */
val LocalDarkMode = compositionLocalOf { false }

/** 扩展色板（聊天气泡/代码高亮等语义色），读取 `MaterialTheme.extendColors` */
val LocalExtendColors = compositionLocalOf { lightExtendColors() }

// 明暗/主题切换时整屏配色的渐变时长（毫秒），与颜色模式图标的旋转动画时长保持一致
private const val ThemeAnimMs = 360
/**
 * 把目标 [ColorScheme] 做**单进度**渐变：一个 Animatable 0→1，逐帧 lerp 出整套色板。
 *
 * 取代 48 个独立 `animateColorAsState`——旧机上后者每帧要跑 48 条动画协程、读 48 个 State，
 * 切主题肉眼可见「一帧一帧」地跳（2026-11-01 老真机取证）。视觉结果不变：同样 360ms 与缓动。
 */
@Composable
private fun animatedColorScheme(target: ColorScheme): ColorScheme {
    val progress = remember { Animatable(1f) }
    var from by remember { mutableStateOf(target) }
    var to by remember { mutableStateOf(target) }
    LaunchedEffect(target) {
        if (to != target) {
            // 从「当前正在显示的颜色」起步：快速连点切换时不会跳回上一轮起点
            from = lerpScheme(from, to, progress.value)
            to = target
            progress.snapTo(0f)
            progress.animateTo(1f, tween(ThemeAnimMs, easing = FastOutSlowInEasing))
        }
    }
    return lerpScheme(from, to, progress.value)
}

/** 整套色板逐槽 lerp（t=1 直接返回目标，省一次构造）。 */
private fun lerpScheme(a: ColorScheme, b: ColorScheme, t: Float): ColorScheme {
    if (t >= 1f) return b
    if (t <= 0f) return a
    return ColorScheme(
        primary = lerp(a.primary, b.primary, t),
        onPrimary = lerp(a.onPrimary, b.onPrimary, t),
        primaryContainer = lerp(a.primaryContainer, b.primaryContainer, t),
        onPrimaryContainer = lerp(a.onPrimaryContainer, b.onPrimaryContainer, t),
        inversePrimary = lerp(a.inversePrimary, b.inversePrimary, t),
        secondary = lerp(a.secondary, b.secondary, t),
        onSecondary = lerp(a.onSecondary, b.onSecondary, t),
        secondaryContainer = lerp(a.secondaryContainer, b.secondaryContainer, t),
        onSecondaryContainer = lerp(a.onSecondaryContainer, b.onSecondaryContainer, t),
        tertiary = lerp(a.tertiary, b.tertiary, t),
        onTertiary = lerp(a.onTertiary, b.onTertiary, t),
        tertiaryContainer = lerp(a.tertiaryContainer, b.tertiaryContainer, t),
        onTertiaryContainer = lerp(a.onTertiaryContainer, b.onTertiaryContainer, t),
        background = lerp(a.background, b.background, t),
        onBackground = lerp(a.onBackground, b.onBackground, t),
        surface = lerp(a.surface, b.surface, t),
        onSurface = lerp(a.onSurface, b.onSurface, t),
        surfaceVariant = lerp(a.surfaceVariant, b.surfaceVariant, t),
        onSurfaceVariant = lerp(a.onSurfaceVariant, b.onSurfaceVariant, t),
        surfaceTint = lerp(a.surfaceTint, b.surfaceTint, t),
        inverseSurface = lerp(a.inverseSurface, b.inverseSurface, t),
        inverseOnSurface = lerp(a.inverseOnSurface, b.inverseOnSurface, t),
        error = lerp(a.error, b.error, t),
        onError = lerp(a.onError, b.onError, t),
        errorContainer = lerp(a.errorContainer, b.errorContainer, t),
        onErrorContainer = lerp(a.onErrorContainer, b.onErrorContainer, t),
        outline = lerp(a.outline, b.outline, t),
        outlineVariant = lerp(a.outlineVariant, b.outlineVariant, t),
        scrim = lerp(a.scrim, b.scrim, t),
        surfaceBright = lerp(a.surfaceBright, b.surfaceBright, t),
        surfaceDim = lerp(a.surfaceDim, b.surfaceDim, t),
        surfaceContainer = lerp(a.surfaceContainer, b.surfaceContainer, t),
        surfaceContainerHigh = lerp(a.surfaceContainerHigh, b.surfaceContainerHigh, t),
        surfaceContainerHighest = lerp(a.surfaceContainerHighest, b.surfaceContainerHighest, t),
        surfaceContainerLow = lerp(a.surfaceContainerLow, b.surfaceContainerLow, t),
        surfaceContainerLowest = lerp(a.surfaceContainerLowest, b.surfaceContainerLowest, t),
        primaryFixed = lerp(a.primaryFixed, b.primaryFixed, t),
        primaryFixedDim = lerp(a.primaryFixedDim, b.primaryFixedDim, t),
        onPrimaryFixed = lerp(a.onPrimaryFixed, b.onPrimaryFixed, t),
        onPrimaryFixedVariant = lerp(a.onPrimaryFixedVariant, b.onPrimaryFixedVariant, t),
        secondaryFixed = lerp(a.secondaryFixed, b.secondaryFixed, t),
        secondaryFixedDim = lerp(a.secondaryFixedDim, b.secondaryFixedDim, t),
        onSecondaryFixed = lerp(a.onSecondaryFixed, b.onSecondaryFixed, t),
        onSecondaryFixedVariant = lerp(a.onSecondaryFixedVariant, b.onSecondaryFixedVariant, t),
        tertiaryFixed = lerp(a.tertiaryFixed, b.tertiaryFixed, t),
        tertiaryFixedDim = lerp(a.tertiaryFixedDim, b.tertiaryFixedDim, t),
        onTertiaryFixed = lerp(a.onTertiaryFixed, b.onTertiaryFixed, t),
        onTertiaryFixedVariant = lerp(a.onTertiaryFixedVariant, b.onTertiaryFixedVariant, t),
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