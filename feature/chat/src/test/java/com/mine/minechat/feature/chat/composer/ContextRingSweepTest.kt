package com.mine.minechat.feature.chat.composer

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * [contextRingSweep] 契约测试（2026-10-22 上下文环）：输入/输出各自按窗口百分比换算扫角；
 * 合计超 100% 只夹角度（先保输入、再给输出剩多少算多少）——用户拍板到此为止不再警示。
 */
class ContextRingSweepTest {

    @Test
    fun `输入与输出按窗口百分比换算`() {
        val s = contextRingSweep(inputTokens = 131_000, outputTokens = 26_200, windowTokens = 262_000)
        assertEquals(180f, s.inputDeg, 0.001f)
        assertEquals(36f, s.outputDeg, 0.001f)
    }

    @Test
    fun `合计超百分百时输出只拿剩余角度`() {
        // 80% + 40% ⇒ 输出被夹到 20%（288° + 72° = 360°）
        val s = contextRingSweep(inputTokens = 209_600, outputTokens = 104_800, windowTokens = 262_000)
        assertEquals(288f, s.inputDeg, 0.001f)
        assertEquals(72f, s.outputDeg, 0.001f)
    }

    @Test
    fun `输入满格时输出为 0`() {
        val s = contextRingSweep(inputTokens = 262_000, outputTokens = 5_000, windowTokens = 262_000)
        assertEquals(360f, s.inputDeg, 0.001f)
        assertEquals(0f, s.outputDeg, 0.001f)
    }

    @Test
    fun `窗口未知或 token 为负归零`() {
        assertEquals(ContextRingSweep(0f, 0f), contextRingSweep(1_000, 1_000, 0))
        val s = contextRingSweep(inputTokens = -1, outputTokens = -1, windowTokens = 262_000)
        assertEquals(ContextRingSweep(0f, 0f), s)
    }
}
