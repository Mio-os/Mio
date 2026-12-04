package com.mine.mio.feature.chat

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.TokenUsage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 落屏合并窗口判据单测：排期器注入（手动放行），不依赖真实时间。
class StreamFrameCoalescerTest {

    private data class Flush(
        val key: String,
        val parts: List<ChatMessagePart>,
        val usage: TokenUsage?,
        val stats: GenerationStats?,
    )

    private val flushes = mutableListOf<Flush>()
    private var scheduled = mutableListOf<() -> Unit>()

    private fun coalescer() = StreamFrameCoalescer(
        scheduleFlush = { scheduled += it },
        onFlush = { key, parts, usage, stats -> flushes += Flush(key, parts, usage, stats) },
    )

    // 放行当前已排期的补发（模拟窗口到期）。
    private fun advance() {
        val due = scheduled
        scheduled = mutableListOf()
        due.forEach { it() }
    }

    private fun text(s: String) = listOf(ChatMessagePart.Text(s))
    private fun usage(n: Int) = TokenUsage(completionTokens = n)

    @Test
    fun `首次增量不同步落屏——这正是合并窗口的定义`() {
        val c = coalescer()
        c.submitParts("r1", text("你"))
        assertTrue(flushes.isEmpty())
        assertEquals(1, scheduled.size, "应恰好排了一次补发")
        advance()
        assertEquals(1, flushes.size)
        assertEquals("你", (flushes[0].parts[0] as ChatMessagePart.Text).content)
    }

    @Test
    fun `窗口内多次增量只补发一次且带出最后一份（不丢字）`() {
        val c = coalescer()
        c.submitParts("r1", text("你"))
        c.submitParts("r1", text("你好"))
        c.submitParts("r1", text("你好啊"))
        assertEquals(1, scheduled.size, "同一窗口内不得重复排期")
        advance()
        assertEquals(1, flushes.size)
        assertEquals("你好啊", (flushes[0].parts[0] as ChatMessagePart.Text).content)
    }

    @Test
    fun `一次补发之后新的增量会再排一次（不是永久去重）`() {
        val c = coalescer()
        c.submitParts("r1", text("一"))
        advance()
        c.submitParts("r1", text("一二"))
        assertEquals(1, scheduled.size)
        advance()
        assertEquals(2, flushes.size)
        assertEquals("一二", (flushes[1].parts[0] as ChatMessagePart.Text).content)
    }

    @Test
    fun `clear 之后补发不再回调（收尾不留幽灵写）`() {
        val c = coalescer()
        c.submitParts("r1", text("半截"))
        c.clear("r1")
        advance()
        assertTrue(flushes.isEmpty(), "已收尾的在飞态不得再写回屏上")

        // clear 也解除了排期去重 ⇒ 同一键后来的生成（新一次 send 复用 id 的极端情形）照常工作
        c.submitParts("r1", text("新的一轮"))
        advance()
        assertEquals(1, flushes.size)
    }

    @Test
    fun `不同键互不干扰（跨会话并发）`() {
        val c = coalescer()
        c.submitParts("r1", text("A"))
        c.submitParts("r2", text("B"))
        assertEquals(2, scheduled.size, "两个在飞生成各有自己的窗口")
        advance()
        assertEquals(listOf("r1", "r2"), flushes.map { it.key })
        assertEquals("B", (flushes[1].parts[0] as ChatMessagePart.Text).content)
    }

    // ---- 实时统计槽（与 parts 共帧共窗口）----

    @Test
    fun `统计先到内容未到 - 补发时统计落屏且不清空 parts 槽语义`() {
        val c = coalescer()
        c.submitStats("r1", usage(0), GenerationStats(requestCount = 1))
        advance()
        assertEquals(1, flushes.size)
        assertEquals(1, flushes[0].stats?.requestCount)
        assertTrue(flushes[0].parts.isEmpty(), "首请求已发出还没内容：parts 本就是空占位")
    }

    @Test
    fun `窗口内统计与内容混写 - 各槽各带最后一份`() {
        val c = coalescer()
        c.submitParts("r1", text("你"))
        c.submitStats("r1", usage(3), GenerationStats(requestCount = 1))
        c.submitParts("r1", text("你好"))
        c.submitStats("r1", usage(7), GenerationStats(requestCount = 1, modelTimeMs = 900))
        advance()
        assertEquals(1, flushes.size, "同类窗口只补发一次")
        assertEquals("你好", (flushes[0].parts[0] as ChatMessagePart.Text).content)
        assertEquals(7, flushes[0].usage?.completionTokens)
        assertEquals(900L, flushes[0].stats?.modelTimeMs)
    }

    @Test
    fun `统计单独更新不清掉内容 - parts 槽保持帧内已知值`() {
        val c = coalescer()
        c.submitParts("r1", text("半句"))
        advance()
        c.submitStats("r1", usage(9), GenerationStats(requestCount = 2))
        advance()
        assertEquals(2, flushes.size)
        assertEquals("半句", (flushes[1].parts[0] as ChatMessagePart.Text).content, "统计帧不得把内容槽写空")
        assertEquals(2, flushes[1].stats?.requestCount)
        assertNull(flushes[0].usage, "首帧只有内容：统计槽为空")
    }

    @Test
    fun `flushNow 立即同步落屏未到期的末帧且后续排期不重复补发`() {
        val c = coalescer()
        c.submitParts("r1", text("最后一句"))
        assertTrue(flushes.isEmpty())
        c.flushNow("r1")
        assertEquals(1, flushes.size)
        assertEquals("最后一句", (flushes[0].parts[0] as ChatMessagePart.Text).content)
        c.clear("r1")
        advance()
        assertEquals(1, flushes.size)
    }

    @Test
    fun `思考流式使用 50ms 合并窗而正文流式维持 16ms 窗口`() {
        val delays = mutableListOf<Long>()
        val tasks = mutableListOf<() -> Unit>()
        val c = StreamFrameCoalescer(
            scheduleFlushDelayed = { delayMs, block ->
                delays += delayMs
                tasks += block
            },
            onFlush = { key, parts, usage, stats -> flushes += Flush(key, parts, usage, stats) },
        )

        c.submitParts("r1", listOf(ChatMessagePart.Thinking("正在推理……", finishedAt = null)))
        assertEquals(listOf(THINKING_STREAM_COALESCE_MS), delays)
        tasks.removeFirst().invoke()

        c.submitParts("r1", listOf(ChatMessagePart.Thinking("推理完成", finishedAt = 2L), ChatMessagePart.Text("正文")))
        assertEquals(listOf(THINKING_STREAM_COALESCE_MS, STREAM_COALESCE_MS), delays)
    }

    @Test
    fun `滑动期间暂缓落屏且停手立刻补发最新帧，flushNow 始终穿透`() {
        val c = coalescer()
        c.setScrollPaused(true)
        c.submitParts("r1", text("第一段"))
        c.submitParts("r1", text("第一段+第二段"))
        assertTrue(scheduled.isEmpty(), "滑动暂停期不应空排定时器")
        assertTrue(flushes.isEmpty(), "滑动暂停期不得向 UI 刷出帧")

        // 停手瞬间立即同步落屏最新合并结果
        c.setScrollPaused(false)
        assertEquals(1, flushes.size)
        assertEquals("第一段+第二段", (flushes[0].parts[0] as ChatMessagePart.Text).content)

        // 滑动期收到收尾 flushNow 必须穿透放行，绝不丢尾字
        c.setScrollPaused(true)
        c.submitParts("r1", text("终态全文"))
        assertEquals(1, flushes.size)
        c.flushNow("r1")
        assertEquals(2, flushes.size)
        assertEquals("终态全文", (flushes[1].parts[0] as ChatMessagePart.Text).content)
    }
}
