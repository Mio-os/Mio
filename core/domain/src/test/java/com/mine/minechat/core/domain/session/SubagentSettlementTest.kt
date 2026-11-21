package com.mine.minechat.core.domain.session

import com.mine.minechat.core.domain.tool.AgentEvent
import com.mine.minechat.core.model.ChatMessagePart
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// SubagentSettlement 契约测试：只回直接父级；完成/停止/失败都回；只带最终正文。
class SubagentSettlementTest {

    private fun result(
        status: SessionTurnResult.Status,
        text: String = "",
        error: String? = null,
    ) = SessionTurnResult(
        messageId = "m1",
        parts = if (text.isEmpty()) emptyList() else listOf(ChatMessagePart.Text(text)),
        usage = null,
        status = status,
        error = error,
    )

    @Test
    fun `完成回父级最终正文`() {
        val event = SubagentSettlement.event("sub-1", "parent-1", result(SessionTurnResult.Status.COMPLETED, "报告正文"))
        assertEquals("parent-1", event.sessionId)
        assertEquals(AgentEvent.Kind.FINISHED, event.kind)
        assertTrue(event.text.contains("报告正文"))
        assertTrue(event.text.contains("sub-1"))
    }

    @Test
    fun `停止也回已生成正文`() {
        val event = SubagentSettlement.event("sub-1", "parent-1", result(SessionTurnResult.Status.ABORTED, "半截"))
        assertEquals(AgentEvent.Kind.FINISHED, event.kind)
        assertTrue(event.text.contains("半截"))
        assertTrue(event.text.contains("已停止"))
    }

    @Test
    fun `停止且空正文明确失败`() {
        val event = SubagentSettlement.event("sub-1", "parent-1", result(SessionTurnResult.Status.ABORTED))
        assertEquals(AgentEvent.Kind.FAILED, event.kind)
        assertTrue(event.text.contains("无最终输出"))
    }

    @Test
    fun `失败带错误与已生成内容`() {
        val event = SubagentSettlement.event(
            "sub-1", "parent-1", result(SessionTurnResult.Status.FAILED, "已有内容", "网络断了"),
        )
        assertEquals(AgentEvent.Kind.FAILED, event.kind)
        assertTrue(event.text.contains("网络断了"))
        assertTrue(event.text.contains("已有内容"))
        assertFalse(event.text.contains("思考"))
    }
}