package com.mine.minechat.feature.chat

import com.mine.minechat.core.model.ChatMessagePart
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 落屏合并窗口判据单测（[StreamFrameCoalescer]，性能债务 #10）。
 *
 * 为什么值一条测试：合并这类「削次数」的改动，写错的形态全是**静默**的——要么少写一次（内容缺一块）、
 * 要么根本没合并上（白改），要么收尾后还补写一次（幽灵回落）。三种都不报错、不崩，只在屏幕上看出来。
 * 排期器注入（[scheduled] 手动放行）⇒ 不依赖真实时间，也不引 kotlinx-coroutines-test。
 */
class StreamFrameCoalescerTest {

    private val flushes = mutableListOf<Pair<String, List<ChatMessagePart>>>()
    private var scheduled = mutableListOf<() -> Unit>()

    private fun coalescer() = StreamFrameCoalescer(
        scheduleFlush = { scheduled += it },
        onFlush = { key, parts -> flushes += key to parts },
    )

    /** 放行当前已排期的补发（模拟窗口到期）。 */
    private fun advance() {
        val due = scheduled
        scheduled = mutableListOf()
        due.forEach { it() }
    }

    private fun text(s: String) = listOf(ChatMessagePart.Text(s))

    @Test
    fun `首次增量不同步落屏——这正是合并窗口的定义`() {
        val c = coalescer()
        c.submit("r1", text("你"))
        assertTrue(flushes.isEmpty())
        assertEquals(1, scheduled.size, "应恰好排了一次补发")
        advance()
        assertEquals(listOf("r1" to text("你")), flushes)
    }

    @Test
    fun `窗口内多次增量只补发一次且带出最后一份（不丢字）`() {
        val c = coalescer()
        c.submit("r1", text("你"))
        c.submit("r1", text("你好"))
        c.submit("r1", text("你好啊"))
        assertEquals(1, scheduled.size, "同一窗口内不得重复排期")
        advance()
        assertEquals(1, flushes.size)
        assertEquals("你好啊", (flushes[0].second[0] as ChatMessagePart.Text).content)
    }

    @Test
    fun `一次补发之后新的增量会再排一次（不是永久去重）`() {
        val c = coalescer()
        c.submit("r1", text("一"))
        advance()
        c.submit("r1", text("一二"))
        assertEquals(1, scheduled.size)
        advance()
        assertEquals(2, flushes.size)
        assertEquals("一二", (flushes[1].second[0] as ChatMessagePart.Text).content)
    }

    @Test
    fun `clear 之后补发不再回调（收尾不留幽灵写）`() {
        val c = coalescer()
        c.submit("r1", text("半截"))
        c.clear("r1")
        advance()
        assertTrue(flushes.isEmpty(), "已收尾的在飞态不得再写回屏上")

        // clear 也解除了排期去重 ⇒ 同一键后来的生成（新一次 send 复用 id 的极端情形）照常工作
        c.submit("r1", text("新的一轮"))
        advance()
        assertEquals(1, flushes.size)
    }

    @Test
    fun `不同键互不干扰（跨会话并发）`() {
        val c = coalescer()
        c.submit("r1", text("A"))
        c.submit("r2", text("B"))
        assertEquals(2, scheduled.size, "两个在飞生成各有自己的窗口")
        advance()
        assertEquals(listOf("r1", "r2"), flushes.map { it.first })
        assertEquals("B", (flushes[1].second[0] as ChatMessagePart.Text).content)
    }
}