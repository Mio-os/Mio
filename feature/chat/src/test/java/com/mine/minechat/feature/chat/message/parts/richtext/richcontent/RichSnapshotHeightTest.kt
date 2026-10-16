package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * [captureHeightPx] **一屏规则**单测（快照一屏化与手动定格 D1，表驱动）：
 * 内容超一屏 ⇒ 封顶一屏（折叠线下内容不进快照）；内容不足一屏 ⇒ 按实际内容高收（**白底一寸
 * 不留**——用户两次纠正的硬裁定）；一屏本身超硬上限 ⇒ 按上限；非正输入 ⇒ 兜底 1。
 */
class RichSnapshotHeightTest {

    @Test
    fun `一屏规则表驱动`() {
        val cases = listOf(
            // 超一屏（1024 × 2 = 2048）⇒ 封顶一屏
            Triple(9_999, 1024, 2f) to 2_048,
            // 恰等一屏 ⇒ 一屏
            Triple(2_048, 1024, 2f) to 2_048,
            // 不足一屏 ⇒ 按内容高收（不补白）
            Triple(500, 1024, 2f) to 500,
            Triple(1, 1024, 2f) to 1,
            // 横屏屏比（高 < 宽）⇒ 一屏照样按比例
            Triple(9_999, 1024, 0.5f) to 512,
            // 一屏超单边硬上限（4096 × 4 = 16384 > 4096）⇒ 按上限
            Triple(9_999, 4_096, 4f) to 4_096,
            // 内容非正 ⇒ 兜底 1（位图零高非法）
            Triple(0, 1024, 2f) to 1,
            Triple(-5, 1024, 2f) to 1,
            // 屏比非正（量不到的兜底路径）⇒ 一屏夹 1 ⇒ 结果 1
            Triple(500, 1024, 0f) to 1,
            Triple(500, 1024, -1f) to 1,
        )
        cases.forEach { (input, expected) ->
            val (contentPx, widthPx, aspect) = input
            assertEquals(expected, captureHeightPx(contentPx, widthPx, aspect), "content=$contentPx width=$widthPx aspect=$aspect")
        }
    }
}
