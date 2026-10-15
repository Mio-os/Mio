package com.mine.minechat.core.model.log

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * [MineLog.silence] 契约单测（取证探针总闸，2026-10-14）：被静默标签的两个级别都不到达汇点、
 * 其余标签不受牵连、reset 不清静默集（拼装期一次写入的语义）。
 */
class MineLogTest {

    @Test
    fun `静默标签W与E均不到达汇点其余标签照常`() {
        val seen = mutableListOf<String>()
        MineLog.reset()
        MineLog.silence("RichRepro")
        MineLog.install { _, tag, _, _ -> seen += tag }
        MineLog.w("RichRepro", "应被静默")
        MineLog.e("RichRepro", "应被静默", IllegalStateException("x"))
        MineLog.w("其他标签", "应通过")
        MineLog.e("其他标签", "应通过")
        assertEquals(listOf("其他标签", "其他标签"), seen)
        MineLog.reset()
    }

    @Test
    fun `reset不清静默集拼装期一次写入`() {
        val seen = mutableListOf<String>()
        MineLog.reset()
        MineLog.silence("FrameJank")
        MineLog.reset() // 恢复空汇点不回滚静默（静默集只归拼装期管）
        MineLog.install { _, tag, _, _ -> seen += tag }
        MineLog.w("FrameJank", "仍静默")
        MineLog.w("活标签", "通过")
        assertEquals(listOf("活标签"), seen)
        MineLog.reset()
    }
}
