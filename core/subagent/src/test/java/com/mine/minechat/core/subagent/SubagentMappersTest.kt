package com.mine.minechat.core.subagent

import com.mine.minechat.core.model.SubagentStatus
import com.mine.minechat.core.model.TokenUsage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** 子代理会话桶映射（T4）：实体 ↔ 域三态往返（含 usage 两列 / 状态枚举 / 坏状态兜底）。 */
class SubagentMappersTest {

    @Test
    fun `会话行往返含 usage 与终态`() {
        val domain = com.mine.minechat.core.model.SubagentSession(
            id = "sub-1",
            parentSessionId = "s1",
            parentSubagentId = null,
            depth = 0,
            task = "任务",
            status = SubagentStatus.FINISHED,
            modelId = "m1",
            providerId = "p1",
            createdAt = 100L,
            finishedAt = 900L,
            error = null,
            finalText = "报告",
            usage = TokenUsage(promptTokens = 120, completionTokens = 30),
        )

        val back = domain.toEntity().toDomain()

        assertEquals(domain, back)
        assertEquals(120, back.usage?.promptTokens)
        assertEquals(30, back.usage?.completionTokens)
    }

    @Test
    fun `无 usage 回 null 不硬造 0 账`() {
        val domain = com.mine.minechat.core.model.SubagentSession(
            id = "sub-2", parentSessionId = "s1", task = "t", status = SubagentStatus.FAILED, createdAt = 1L,
        )
        assertNull(domain.toEntity().toDomain().usage)
    }

    @Test
    fun `坏状态兜底 interrupted`() {
        val entity = com.mine.minechat.core.subagent.entity.SubagentSessionEntity(
            id = "sub-3", parentSessionId = "s1", parentSubagentId = null, depth = 0, task = "t",
            status = "BOGUS", modelId = null, providerId = null, createdAt = 1L, finishedAt = null,
            error = null, finalText = null, usagePromptTokens = null, usageCompletionTokens = null,
        )
        assertEquals(SubagentStatus.INTERRUPTED, entity.toDomain().status)
    }

    @Test
    fun `消息行往返`() {
        val message = com.mine.minechat.core.model.SubagentMessage(
            id = "m1", subagentId = "sub-1", seq = 2, role = "tool", text = "结果",
            toolCallsJson = null, toolCallId = "c1", toolName = "moegirl_search", createdAt = 5L,
        )
        assertEquals(message, message.toEntity().toDomain())
    }
}
