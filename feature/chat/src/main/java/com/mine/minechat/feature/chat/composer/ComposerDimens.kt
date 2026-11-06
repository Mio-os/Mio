package com.mine.minechat.feature.chat.composer

import androidx.compose.ui.unit.dp

// 输入栏（composer/）共享尺寸：跨 ComposerBar / ComposerDecorPill / ComposerBottomRow 使用。
internal object ComposerDimens {
    // 输入栏统一边距：气泡离屏幕左右/底部，兼胶囊底距与底部按钮行内距；也决定键盘跟随坡长。
    val barMargin = 12.dp
    // 底部按钮行高度（模型图标 / 装饰胶囊 / 发送按钮三者同高）。
    val buttonSize = 32.dp
    // 居中装饰胶囊宽（高即 buttonSize）。
    val pillWidth = 128.dp
    // 输入区悬浮卡（待发送/任务清单）：圆角与底距；两侧边距与气泡同槽走 barMargin。
    val cardCorner = 14.dp
    val cardBottomGap = 6.dp
}