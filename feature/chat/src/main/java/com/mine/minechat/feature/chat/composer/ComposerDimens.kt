package com.mine.minechat.feature.chat.composer

import androidx.compose.ui.unit.dp

/** 输入栏（composer/）共享尺寸：跨 ComposerBar / ComposerDecorPill / ComposerBottomRow 使用。 */
internal object ComposerDimens {
    /**
     * 输入栏统一边距（2026-10-25 用户拍板 15 → **10**）：气泡离屏幕左右 / 底部，
     * 同时也就是气泡内底部留白（胶囊底距）与底部按钮行的左右内距——
     * 模型图标离气泡左 10、发送按钮离气泡右 10，两者离气泡底也都是 10。
     * 气泡外沿比正文视口（`Dimens.spacingL` 16dp）每侧宽 6dp。
     * ⚠ 兼键盘跟随坡长（键盘弹起时底部收敛到 0 的那段位移），改它会同步改坡长。
     */
    val barMargin = 10.dp
    /** 底部按钮行高度（模型图标 / 装饰胶囊 / 发送按钮三者同高）。 */
    val buttonSize = 32.dp
    /** 居中装饰胶囊宽（高即 [buttonSize]）。 */
    val pillWidth = 128.dp
}