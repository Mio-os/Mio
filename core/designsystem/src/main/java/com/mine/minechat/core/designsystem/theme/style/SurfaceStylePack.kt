package com.mine.minechat.core.designsystem.theme.style

import androidx.compose.runtime.Immutable

/**
 * 表面风格包：整套协调的槽位填充（一族一起换，对标 PresetThemes 的主题包模式）。
 *
 * **槽位清单 = 冻结契约**（现存玻璃面 9 处收口而来，不由想象背书）：
 * 加槽 = 向后兼容扩张（新表面入族）；改槽语义/删槽 = 所有仓与组件一起翻，禁止。
 * 未来风格族（ColorOS / MIUI X / M3 …）= 新增风格包函数，每槽重新配方，消费组件零改动。
 *
 * 与 themeId（颜色主题）正交：颜色 × 表面两个独立选择，自由搭配。
 */
@Immutable
data class SurfaceStylePack(
    /** 助手正文气泡（surfaceContainerHigh 族） */
    val assistantBubble: SurfaceStyle,
    /** 用户正文气泡（primaryContainer 族） */
    val userBubble: SurfaceStyle,
    /** 输入框气泡壳（surfaceContainerLow 族；键盘态形变由组件持有） */
    val composer: SurfaceStyle,
    /** 思考链卡片 */
    val thinking: SurfaceStyle,
    /** 上下文压缩摘要卡 */
    val summary: SurfaceStyle,
    /** Markdown 代码块（翻面卡） */
    val codeBlock: SurfaceStyle,
    /** Markdown details 折叠卡 */
    val details: SurfaceStyle,
    /** Markdown 图片块（相框） */
    val imageBlock: SurfaceStyle,
    /** 全局提示条（inverseSurface 族；实底态带投影） */
    val snackbar: SurfaceStyle,
)
