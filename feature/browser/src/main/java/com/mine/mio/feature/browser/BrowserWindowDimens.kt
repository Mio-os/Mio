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
    // 外层自由小窗独立手势条（非缩放屏像素，窗口缩到 30% 时依然完整好摸）
    val outerDragBarHeight = 18.dp
    val outerResizeBarHeight = 16.dp
    val handlePillWidth = 34.dp
    val handlePillHeight = 4.dp
    val cornerResizeWidth = 36.dp
}
