package com.mine.minechat.core.designsystem.component

import kotlin.math.min

/**
 * 分段页签条的**滑动窗口**数学（纯函数，JVM 可测；2026-10-26 用户拍板）。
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
