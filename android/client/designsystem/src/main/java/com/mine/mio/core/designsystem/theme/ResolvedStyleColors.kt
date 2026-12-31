package com.mine.mio.core.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * 风格包唯一对外色彩出口（148 槽全槽非空必填，零静默兜底）：
 * - [colorScheme]：48 槽语义色板（向下投影给 MaterialTheme，全槽无穿透）；
 * - [textColors]：8 槽文字语义角色；
 * - [extendColors]：68 槽扩展色板；
 * - [codeHighlightColors]：15 槽代码语法高亮色板；
 * - [flow]：5 槽实况拓扑纯色流色；
 * - [ink]：4 槽文字墨水（纯色或渐变）；
 * - [namedColors]：本风格包自持命名色表（供 `ColorSpec.Named` 严格解析，缺键 Fail-Fast）。
 */
@Immutable
data class ResolvedStyleColors(
    val colorScheme: ColorScheme,
    val textColors: AppTextColors,
    val extendColors: ExtendColors,
    val codeHighlightColors: CodeHighlightColors,
    val flow: BaseFlowColors,
    val ink: ResolvedInkColors,
    val namedColors: Map<String, Color>,
)

val LocalStyleColors = staticCompositionLocalOf<ResolvedStyleColors> {
    error("No StyleColors provided. Wrap UI in ProvideMioStyleHost.")
}

val MaterialTheme.styleColors: ResolvedStyleColors
    @Composable
    @ReadOnlyComposable
    get() = LocalStyleColors.current

val MaterialTheme.flowColors: BaseFlowColors
    @Composable
    @ReadOnlyComposable
    get() = LocalStyleColors.current.flow

val MaterialTheme.inkColors: ResolvedInkColors
    @Composable
    @ReadOnlyComposable
    get() = LocalStyleColors.current.ink
