package com.mine.mio.feature.browser

import androidx.compose.ui.unit.dp

internal val BrowserTouchTarget = 48.dp

// 对齐 Chromium `chrome/browser/ui/android/toolbar`、`appmenu` 与 `tab_ui` 真实 dimens 比例。
internal object BrowserWindowDimens {
    val edge = 8.dp
    val corner = 22.dp
    val shadow = 12.dp
    val border = 1.dp
    val icon = 20.dp
    val smallIcon = 18.dp
    val topCrownHeight = 24.dp
    val toolbarHeight = 52.dp
    val floatingToolbarHeight = 46.dp
    val omniboxHeight = 38.dp
    val omniboxCorner = 19.dp
    val progressHeight = 2.dp
    val tabBadgeSize = 20.dp
    val tabBadgeCorner = 5.dp
    val overflowMenuWidth = 256.dp
    val overflowMenuCorner = 16.dp
    val tabCardCorner = 20.dp
    val tabCardHeaderHeight = 36.dp
    val tabThumbTopCorner = 10.dp
    val tabThumbBottomCorner = 14.dp
    val capsuleWidth = 216.dp
    val maskBorder = 1.dp
    // 透明底边/角部缩放触区（卡片外沿向下透明外扩 10dp + 内缘 8dp = 18dp 舒适触带）
    val resizeOuterOverhang = 10.dp
    val resizeStripHeight = 18.dp
    val cornerResizeWidth = 38.dp
    val cornerArcSize = 24.dp
}
