package com.mine.mio.feature.browser

import androidx.compose.ui.unit.dp

internal val BrowserTouchTarget = 48.dp

internal object BrowserWindowDimens {
    val edge = 8.dp
    val corner = 20.dp
    val shadow = 12.dp
    val border = 1.dp
    val icon = 20.dp
    val smallIcon = 18.dp
    val topBarHeight = 48.dp
    val bottomBarHeight = 48.dp
    val addressCorner = 14.dp
    val progressHeight = 2.dp
    val tabBadgeSize = 20.dp
    val tabBadgeCorner = 6.dp
    val capsuleWidth = 208.dp
    val maskBorder = 1.dp
    // 透明底边/角部缩放触区（不增加任何卡片视觉高度：卡片外沿向下透明外扩 10dp + 内缘 8dp = 18dp 舒适触带）
    val resizeOuterOverhang = 10.dp
    val resizeStripHeight = 18.dp
    val cornerResizeWidth = 38.dp
    val topGripWidth = 32.dp
    val topGripHeight = 3.dp
}
