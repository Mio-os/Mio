package com.mine.minechat.core.designsystem.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color

/**
 * 输入栏发送按钮的「上下文环」三档色（2026-10-22）：
 * [track] = 整圈轨道（最弱），[output] = 最后一轮输出占比（中间），[input] = 最后一轮输入占比（最强）。
 *
 * **中性灰阶**（2026-10-22 晚由蓝阶改）：与发送按钮的灰黑/灰白底同族，避免蓝紫与主题撞色。
 * 取 `extendColors.gray*`——数字小 = 贴近表面（弱），数字大 = 贴近前景（强）：
 * 深色主题「深灰 → 浅灰 → 近白」，浅色主题「浅灰 → 中灰 → 近黑」，两套都只靠明度分层。
 */
@Immutable
data class ContextRingColors(
    val track: Color,
    val output: Color,
    val input: Color,
)

/** 读取上下文环三档色（`extendColors` 随 [LocalDarkMode] 自动换算明暗灰阶）。 */
@Composable
@ReadOnlyComposable
fun contextRingColors(): ContextRingColors {
    val ext = MaterialTheme.extendColors
    return ContextRingColors(track = ext.gray4, output = ext.gray7, input = ext.gray10)
}
