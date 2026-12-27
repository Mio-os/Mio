package com.mine.mio.core.designsystem.theme

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.motion.rememberSystemReducedMotion
import com.mine.mio.core.designsystem.theme.style.CanvasThemeMode
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.MioMotionMode
import com.mine.mio.core.designsystem.theme.style.MioStyleBorders
import com.mine.mio.core.designsystem.theme.style.MioStyleControls
import com.mine.mio.core.designsystem.theme.style.MioStyleIcons
import com.mine.mio.core.designsystem.theme.style.MioStyleKit
import com.mine.mio.core.designsystem.theme.style.MioStyleKits
import com.mine.mio.core.designsystem.theme.style.MioStyleShapes
import com.mine.mio.core.designsystem.theme.style.MioStyleSpacing
import com.mine.mio.core.designsystem.theme.style.MioTypographyMode
import com.mine.mio.core.designsystem.theme.style.deriveLiquidGlassColors
import com.mine.mio.core.designsystem.theme.style.deriveMonolithColors
import com.mine.mio.core.designsystem.theme.style.prewarmGrainNoiseSource
import com.mine.mio.core.model.CustomTheme
import com.mine.mio.core.model.ThemeSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// 当前是否处于深色模式（供需要分辨明暗的组件读取）
val LocalDarkMode = compositionLocalOf { false }

// 扩展色板（聊天气泡/代码高亮等语义色），读取 MaterialTheme.extendColors
val LocalExtendColors = compositionLocalOf { lightExtendColors() }

// 明暗/主题切换时整屏配色的渐变时长（毫秒），与颜色模式图标的旋转动画时长保持一致
private const val ThemeAnimMs = 360
// 把目标 ColorScheme 做单进度渐变：一个 Animatable 0→1，逐帧 lerp 出整套色板（取代 48 条独立动画）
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

// 整套色板逐槽 lerp（t=1 直接返回目标，省一次构造）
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
// 按 themeId 解析目标色板：先查预设主题，再读自定义主题的冻结产物，均未命中回退默认品牌蓝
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
fun MioTheme(
    themeId: String = ThemeSettings.DEFAULT_THEME_ID,
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    customThemes: List<CustomTheme> = emptyList(),
    // 滚动回弹（overscroll）全局一闸：默认关（false = 硬边界无光效无回弹；true = Compose 默认弹性）
    scrollBounce: Boolean = false,
    styleKit: MioStyleKit = LocalMioStyleKit.current,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    // 后台一次性预解码细颗粒基础噪点贴图，避免任意页面首帧进入组合时在主线程同步解码资源
    LaunchedEffect(context.applicationContext) {
        withContext(Dispatchers.Default) {
            runCatching { prewarmGrainNoiseSource(context.applicationContext) }
        }
    }
    // 解析目标色板：动态颜色优先（取壁纸配色），否则按 themeId 选预设/自定义主题；
    // 按 styleKit.canvasThemeMode 协议覆写画布背景与卡片亮面槽位（零风格 ID 硬编码），且不篡改 surfaceContainer* 源槽。
    val target: ColorScheme = remember(context, themeId, customThemes, darkTheme, dynamicColor, styleKit.canvasThemeMode) {
        val base = when {
            dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            }
            else -> resolveColorScheme(themeId, customThemes, darkTheme)
        }
        when (styleKit.canvasThemeMode) {
            CanvasThemeMode.MonolithBase -> {
                val mono = deriveMonolithColors(base.surfaceContainerHigh, base.surfaceContainer, darkTheme)
                base.copy(background = mono.base, surface = mono.base)
            }
            CanvasThemeMode.LiquidGlassOled -> {
                val lg = deriveLiquidGlassColors(base.surfaceContainer, darkTheme)
                base.copy(background = lg.canvas, surface = lg.canvas, surfaceBright = lg.sheet)
            }
            CanvasThemeMode.Standard -> base
        }
    }

    val extendColors = if (darkTheme) darkExtendColors() else lightExtendColors()
    // 文字颜色语义层：随动画色板逐帧派生（8 色 + 钳制，微秒级）；animatedColorScheme 只调一次，两处共用
    val animated = animatedColorScheme(target)
    val appTextColors = textColors(animated, extendColors)
    // 代码高亮色板的 fallback 槽取主题正文前景色（未着色文本需与气泡正文同色，见 CodeHighlightColors）
    val codeHighlightColors = if (darkTheme) {
        darkCodeHighlightColors(bodyText = target.onSurface)
    } else {
        lightCodeHighlightColors(bodyText = target.onSurface)
    }

    // 回弹闸：关 = 提供空效果 factory（provides null 会回落旧配置仍回弹）
    val overscrollFactory = if (scrollBounce) LocalOverscrollFactory.current else NoOverscrollFactory
    val shapes = remember(styleKit.shapes) { styleKit.shapes.toMaterialShapes() }
    val resolvedTypography = remember(styleKit.typographyMode) {
        if (styleKit.typographyMode == MioTypographyMode.Expressive) expressiveTypography() else AppTypography
    }
    val reducedMotion = rememberSystemReducedMotion()
    val currentContent by rememberUpdatedState(content)
    val stableContent = remember { movableContentOf { currentContent() } }
    CompositionLocalProvider(
        LocalDarkMode provides darkTheme,
        LocalMioStyleKit provides styleKit,
        LocalMioIconPack provides styleKit.iconPack,
        LocalExtendColors provides extendColors,
        LocalCodeHighlightColors provides codeHighlightColors,
        LocalTextColors provides appTextColors,
        // 全局正文兜底：不在任何 Surface 内的文字不再回落 Compose 默认黑（深色主题黑字隐患）
        LocalContentColor provides appTextColors.primary,
        LocalOverscrollFactory provides overscrollFactory,
        LocalReducedMotion provides reducedMotion,
    ) {
        if (styleKit.motionMode == MioMotionMode.Expressive) {
            MaterialExpressiveTheme(
                colorScheme = animated,
                motionScheme = MotionScheme.expressive(),
                typography = resolvedTypography,
                shapes = shapes,
                content = stableContent,
            )
        } else {
            MaterialTheme(
                colorScheme = animated,
                motionScheme = MotionScheme.standard(),
                typography = resolvedTypography,
                shapes = shapes,
                content = stableContent,
            )
        }
    }
}

// 读取扩展色板（聊天气泡/代码高亮等语义色），随 LocalDarkMode 明暗自动切换
val MaterialTheme.extendColors: ExtendColors
    @Composable
    @ReadOnlyComposable
    get() = LocalExtendColors.current

// 读取当前激活 UI 风格（StyleKit）的可替换几何槽位（切换第二套风格时整树实时生效）
val MaterialTheme.mioSpacing: MioStyleSpacing
    @Composable
    @ReadOnlyComposable
    get() = LocalMioStyleKit.current.spacing

val MaterialTheme.mioShapes: MioStyleShapes
    @Composable
    @ReadOnlyComposable
    get() = LocalMioStyleKit.current.shapes

val MaterialTheme.mioIcons: MioStyleIcons
    @Composable
    @ReadOnlyComposable
    get() = LocalMioStyleKit.current.icons

val MaterialTheme.mioControls: MioStyleControls
    @Composable
    @ReadOnlyComposable
    get() = LocalMioStyleKit.current.controls

val MaterialTheme.mioBorders: MioStyleBorders
    @Composable
    @ReadOnlyComposable
    get() = LocalMioStyleKit.current.borders