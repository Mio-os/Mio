package com.mine.minechat.core.agent.runtime

import com.mine.minechat.core.model.ChatMessagePart
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 收尾归一单测（[finalParts]，落库门槛收紧）：
 * 全空/纯空白返回空列表——空响应由收尾处判错走底部 Snackbar，不再落「（空回复）」入库；
 * 正常内容保留、思考段补结束时间、工具行去执行中态。
 */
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
}
