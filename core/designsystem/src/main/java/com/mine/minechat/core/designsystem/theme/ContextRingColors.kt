package com.mine.minechat.core.designsystem.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color

// 输入栏胶囊外沿「上下文环」两档色：input = 输入占比（最强），output = 输出占比（次强）；
// 无轨道档，中性灰阶取 extendColors.gray*（明暗各靠明度分层）
@Immutable
data class ContextRingColors(
    val output: Color,
    val input: Color,
)

// 读取上下文环两档色（随 LocalDarkMode 自动换算明暗灰阶）
@Composable
@ReadOnlyComposable
fun contextRingColors(): ContextRingColors {
    val ext = MaterialTheme.extendColors
    return ContextRingColors(output = ext.gray7, input = ext.gray10)
}