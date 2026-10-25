package com.mine.minechat.core.designsystem.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color

/**
 * 输入栏胶囊外沿「上下文环」两档色（2026-10-22 立，2026-10-25 自发送按钮迁到胶囊缝上）：
 * [input] = 最后一轮输入占比（最强），[output] = 最后一轮输出占比（次强）。
 *
 * **没有轨道档**（用户拍板）：空着的部分就是胶囊四周那条 1dp 透明缝本身，不画任何底色。
 *
 * **中性灰阶**（2026-10-22 晚由蓝阶改）：与输入栏的灰黑/灰白底同族，避免蓝紫与主题撞色。
 * 取 `extendColors.gray*`——数字大 = 贴近前景（强）：
 * 深色主题「中灰 → 近白」，浅色主题「中灰 → 近黑」，两套都只靠明度分层。
 */
@Immutable
data class ContextRingColors(
    val output: Color,
    val input: Color,
)

/** 读取上下文环两档色（`extendColors` 随 [LocalDarkMode] 自动换算明暗灰阶）。 */
@Composable
@ReadOnlyComposable
fun contextRingColors(): ContextRingColors {
    val ext = MaterialTheme.extendColors
    return ContextRingColors(output = ext.gray7, input = ext.gray10)
}