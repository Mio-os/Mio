package com.mine.mio.core.designsystem.theme

/**
 * 风格包对 L1 独立色彩源（[BaseColorInput]）的接收策略契约：
 * - [Full]：全色谱跟随用户配色输入；
 * - [AccentAndTint]：锁定材质物理表面底色，消费强调色、微着色、语义状态色、扩展色与代码高亮；
 * - [Locked]：输出色彩完全独立于输入色相/彩度/亮度（仅响应 `isDark` 与自身 `tuning`），非破坏性保留用户存档。
 */
enum class ColorPolicy {
    Full,
    AccentAndTint,
    Locked,
}
