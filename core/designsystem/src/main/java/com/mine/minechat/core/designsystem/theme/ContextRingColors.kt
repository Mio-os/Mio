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
 * 明暗两套（共 6 色）都取 `extendColors` 的蓝 10 阶：数字小 = 贴近表面（弱），数字大 = 贴近前景（强）——
 * 深色主题里就是「暗 → 浅」，浅色主题里是「淡 → 深」（同样的对比递进方向；浅色底上用深蓝才看得见）。
 */
@Immutable
data class ContextRingColors(
    val track: Color,
    val output: Color,
    val input: Color,
)

/** 读取上下文环三档色（随 [LocalDarkMode] 明暗自动切换；浅/深各有三色）。 */
@Composable
@ReadOnlyComposable
fun contextRingColors(): ContextRingColors {
    val ext = MaterialTheme.extendColors
    return if (LocalDarkMode.current) {
        ContextRingColors(track = ext.blue3, output = ext.blue7, input = ext.blue10)
    } else {
        ContextRingColors(track = ext.blue4, output = ext.blue6, input = ext.blue10)
    }
}
