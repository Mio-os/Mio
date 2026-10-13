package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Tailwind 编译就绪门（[TailwindReadyGate]）单测（2026-10-12 P0，GPT 边界 B）：
 * 三态分明 + **超时绝不当成功**（宁缺勿假）。
 */
class TailwindReadyGateTest {

    private val tailwindSource = "<script src=\"https://cdn.tailwindcss.com\"></script><div class=\"p-4\"></div>"

    @Test
    fun `未引 Tailwind 时免等（唯一免等出口）`() = runBlocking {
        var called = 0
        val outcome = TailwindReadyGate.await(
            source = "<html><body>纯静态</body></html>",
            eval = { called++; "1|1:10:loaded" },
            timeoutMs = 200,
        )
        assertEquals(TailwindReadyGate.Outcome.NotNeeded, outcome)
        assertEquals(0, called, "免等出口不得产生任何探针调用")
    }

    @Test
    fun `编译产物出现且连续收敛后放行`() = runBlocking {
        // 首两次探针仍在增长（未收敛），第三次起签名稳定 ⇒ 需连续 3 轮稳定才 Ready
        val signatures = ArrayDeque(listOf("1|1:100:loaded", "1|1:200:loaded", "1|1:300:loaded"))
        val outcome = TailwindReadyGate.await(
            source = tailwindSource,
            eval = { signatures.removeFirstOrNull() ?: "1|1:300:loaded" },
            timeoutMs = 5_000,
        )
        assertEquals(TailwindReadyGate.Outcome.Ready, outcome)
    }

    @Test
    fun `始终未见编译产物则超时——按失败处理不当成功`() = runBlocking {
        val outcome = TailwindReadyGate.await(
            source = tailwindSource,
            eval = { "0|1:50:loaded" }, // Tailwind 未编译（无 --tw- 产物）
            timeoutMs = 300,
        )
        assertEquals(TailwindReadyGate.Outcome.TimedOut, outcome)
    }

    @Test
    fun `产物持续增长（未收敛）也判超时——不拿增长中的帧当就绪`() = runBlocking {
        var n = 0
        val outcome = TailwindReadyGate.await(
            source = tailwindSource,
            eval = { "1|1:${(n++) * 100}:loading" }, // 签名每轮都变 ⇒ 永不收敛
            timeoutMs = 400,
        )
        assertEquals(TailwindReadyGate.Outcome.TimedOut, outcome)
    }

    @Test
    fun `探针空回执不误判就绪`() = runBlocking {
        val outcome = TailwindReadyGate.await(
            source = tailwindSource,
            eval = { null },
            timeoutMs = 300,
        )
        assertEquals(TailwindReadyGate.Outcome.TimedOut, outcome)
    }
}