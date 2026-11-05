package com.mine.minechat.core.designsystem.theme.style

import androidx.compose.runtime.Immutable

// 表面风格包：整套协调的槽位填充（一族一起换，与 themeId 颜色主题正交）。
// 槽位清单 = 冻结契约（13 槽）：加槽 = 向后兼容扩张，改槽语义/删槽禁止
@Immutable
data class SurfaceStylePack(
    // 助手正文气泡（surfaceContainerHigh 族）
    val assistantBubble: SurfaceStyle,
    // 用户正文气泡（primaryContainer 族）
    val userBubble: SurfaceStyle,
    // 输入框气泡壳（surfaceContainerLow 族）
    val composer: SurfaceStyle,
    // 思考链卡片
    val thinking: SurfaceStyle,
    // 上下文压缩摘要卡
    val summary: SurfaceStyle,
    // Markdown 代码块（翻面卡）
    val codeBlock: SurfaceStyle,
    // Markdown details 折叠卡
    val details: SurfaceStyle,
    // Markdown 图片块（相框）
    val imageBlock: SurfaceStyle,
    // 全局提示条·成功（语义绿；恒 MineSolid 配方）
    val snackbarSuccess: SurfaceStyle,
    // 全局提示条·报错（语义红；恒 MineSolid 配方）
    val snackbarError: SurfaceStyle,
    // 悬浮底栏：surfaceContainer 实底 + softNoise 颗粒 + 发丝描边，恒 Grain 配方（不走玻璃线）
    val bottomBar: SurfaceStyle,
    // 装箱盒头卡（消息流内「已收起 N 块」卡）：跟随玻璃闸
    val foldedBox: SurfaceStyle,
    // 装箱盒弹窗外壳：恒 Grain 配方——独立窗口一律不做跨窗口 haze 采样（观感错位且全价重模糊）
    val foldedBoxDialog: SurfaceStyle,
)
