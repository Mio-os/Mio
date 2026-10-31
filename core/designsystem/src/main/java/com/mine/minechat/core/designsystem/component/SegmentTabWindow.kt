package com.mine.minechat.core.designsystem.component

import kotlin.math.min

/**
 * 分段页签条的**滑动窗口**数学。
 *
 * 规则（用户原话复述）：最多同时显示 [SegmentTabRow.maxVisible] 段，选中项尽量停在**中格**；
 * 越靠左/右时窗口被夹住、选中项随之外移到首/末格。10 段 / 3 档的落法：
 * `1→[1,2,3]`、`2→[1,2,3]`（不动）、`3→[2,3,4]`、`4→[3,4,5]`、`8→[7,8,9]`、`9→[8,9,10]`、`10→[8,9,10]`。
 *
 * 偶数档（如 4）取**偏左**（选中项落在第 `(visible−1)/2` 格）：向左多留一位，向右还有余量，
 * 与编辑器页签条同族手感。
 */

/** 实际同屏段数：`min(总段数, maxVisible)`（`maxVisible ≤ 0` 时按 1 段处理）。 */
internal fun segmentVisibleCount(count: Int, maxVisible: Int): Int =
    if (count <= 0) 0 else min(count, maxVisible.coerceAtLeast(1))

/**
 * 窗口起点：`clamp(selected − (visible−1)/2, 0, count − visible)`。
 * 总段数不足一窗时恒为 0（= 与「全部铺开」的旧形态逐像素一致）。
 */
internal fun segmentWindowStart(selected: Int, count: Int, visible: Int): Int {
    if (visible <= 0 || count <= visible) return 0
    val half = (visible - 1) / 2
    return (selected - half).coerceIn(0, count - visible)
}

/**
 * **连续**窗口起点（2026-10-31 定稿：窗口与指示器必须同一个时钟）。
 *
 * 与整数版 [segmentWindowStart] 同一条规则，只是输入是连续位置：
 * `clamp(position − (visible−1)/2, 0, count − visible)`。
 *
 * 为什么必须连续：整数版只能配一个 260ms 补间去「追」，而指示器是连续量 ⇒ 跨半格那一帧
 * 指示器局部坐标瞬间减一格（闪一格），字条还在 260ms 的路上。用连续窗口后，字条与指示器
 * 由同一个 `position` 推导，跨窗口边界**没有任何跳变**，也不需要任何补间。
 */
internal fun segmentWindowStartContinuous(position: Float, count: Int, visible: Int): Float {
    if (visible <= 0 || count <= visible) return 0f
    val half = (visible - 1) / 2f
    return (position - half).coerceIn(0f, (count - visible).toFloat())
}
