package com.mine.minechat.feature.chat.composer

import androidx.compose.ui.unit.dp

/** 输入栏（composer/）共享尺寸：跨 ComposerBar / ComposerDecorPill / ComposerBottomRow 使用。 */
internal object ComposerDimens {
    /** 气泡离屏幕左右 / 底部恒距（键盘弹起时底部为 0）；亦为气泡内底部留白与胶囊底边距。 */
    val barMargin = 15.dp
    /** 底部按钮行高度（模型图标 / 装饰胶囊 / 发送按钮三者同高）。 */
    val buttonSize = 32.dp
    /** 居中装饰胶囊宽（高即 [buttonSize]）。 */
    val pillWidth = 128.dp
}
