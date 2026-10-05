package com.mine.minechat.feature.chat.message.parts

import androidx.compose.ui.unit.dp

/**
 * 思考链时间线（ChainOfThought）尺寸：只在 `feature/chat/message/parts` 内部共享（对齐 MR ChainOfThought 的硬编码值）。
 */
internal object ChatPartsDimens {
    val timelineLineX = 12.dp        // 左竖线 x（图标槽中心）
    val lineTopInset = 18.dp         // 竖线上下端留白
    val lineStrokeWidth = 1.dp       // 竖线线宽
    val iconSlotWidth = 24.dp        // 步骤图标槽宽
    val iconCircleSize = 20.dp       // 图标圆底
    val stepIconSize = 16.dp         // 步骤图标字形 / 展开指示箭头
    val iconDotSize = 8.dp           // 无图标占位点
    val contentIndent = 32.dp        // 展开内容左缩进（对齐 label）
    val labelRowVertical = 8.dp      // 步骤行纵向内边距
    val contentTopPadding = 4.dp     // 展开内容顶距
    val contentBottomPadding = 8.dp  // 展开内容底距
}