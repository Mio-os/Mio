package com.mine.minechat.core.agent.runtime

import com.mine.minechat.core.model.ChatMessagePart
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 收尾归一单测：全空返回空列表、正常内容保留、思考段补结束时间、工具行去执行中态。
class FinalPartsTest {

    @Test
    fun `全空与纯空白返回空列表不落空回复兜底`() {
        assertTrue(finalParts(emptyList()).isEmpty())
        assertTrue(finalParts(listOf(ChatMessagePart.Text("   \n  "))).isEmpty())
    }

    @Test
    fun `正常正文原样保留`() {
        val parts = finalParts(listOf(ChatMessagePart.Text("你好")))
        assertEquals(1, parts.size)
        assertEquals("你好", (parts[0] as ChatMessagePart.Text).content)
    }

    @Test
    fun `思考段未结束收尾补结束时间`() {
        val parts = finalParts(listOf(ChatMessagePart.Thinking("思考内容", createdAt = 100L)))
        assertNotNull((parts[0] as ChatMessagePart.Thinking).finishedAt)
    }

    @Test
    fun `工具执行中态收尾去除`() {
        val parts = finalParts(listOf(ChatMessagePart.Tool("search", running = true)))
        assertEquals(false, (parts[0] as ChatMessagePart.Tool).running)
    }

    @Test
    fun `中断收尾执行中工具写标记且去执行态`() {
        val parts = markInterruptedTools(
            listOf(
                ChatMessagePart.Tool("search", running = true),
                ChatMessagePart.Tool("done_tool", content = "结果", running = false),
                ChatMessagePart.Text("正文"),
            ),
        )
        val interrupted = parts[0] as ChatMessagePart.Tool
        assertEquals(INTERRUPTED_TOOL_RESULT, interrupted.content)
        assertEquals(false, interrupted.running)
        // 已完成的工具行一字不动（空结果不误标——running=false 才是「没收尾」的可靠信号）
        val done = parts[1] as ChatMessagePart.Tool
        assertEquals("结果", done.content)
        assertEquals(false, done.running)
        assertEquals("正文", (parts[2] as ChatMessagePart.Text).content)
    }

    @Test
    fun `中断标记后接 finalParts 不再产出空结果工具行`() {
        val marked = markInterruptedTools(listOf(ChatMessagePart.Tool("search", running = true)))
        val final = finalParts(marked)
        assertEquals(INTERRUPTED_TOOL_RESULT, (final[0] as ChatMessagePart.Tool).content)
    }
}
