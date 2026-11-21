package com.mine.minechat.core.designsystem.component

import kotlin.math.min

internal const val DefaultVisibleTabs = 3

// 分段页签条的滑动窗口数学：最多同显 maxVisible 段，选中项尽量停在中格，
// 越靠左右时窗口被夹住；偶数档取偏左

// 实际同屏段数：min(总段数, maxVisible)
internal fun segmentVisibleCount(count: Int, maxVisible: Int): Int =
    if (count <= 0) 0 else min(count, maxVisible.coerceAtLeast(1))

// 窗口起点：clamp(selected − (visible−1)/2, 0, count − visible)；不足一窗时恒为 0
internal fun segmentWindowStart(selected: Int, count: Int, visible: Int): Int {
    if (visible <= 0 || count <= visible) return 0
    val half = (visible - 1) / 2
    return (selected - half).coerceIn(0, count - visible)
}

// 连续窗口起点：与整数版同一条规则，输入是连续位置；
// 字条与指示器由同一 position 推导，跨窗口边界零跳变、无需补间
internal fun segmentWindowStartContinuous(position: Float, count: Int, visible: Int): Float {
    if (visible <= 0 || count <= visible) return 0f
    val half = (visible - 1) / 2f
    return (position - half).coerceIn(0f, (count - visible).toFloat())
}
