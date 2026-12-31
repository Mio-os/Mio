package com.mine.mio.core.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable

/**
 * L1 色彩源产出给 L2 风格包的唯一只读原始色板原料（148 槽全量超集，业务 UI 禁止直接消费）。
 */
@Immutable
data class BaseColorInput(
    val scheme: ColorScheme,
    val textColors: AppTextColors,
    val extendColors: ExtendColors,
    val codeHighlightColors: CodeHighlightColors,
    val flow: BaseFlowColors,
    val ink: InkPackDefinition,
    val isDark: Boolean,
)
