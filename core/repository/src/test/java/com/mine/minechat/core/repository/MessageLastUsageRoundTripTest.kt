package com.mine.minechat.core.repository

import com.mine.minechat.core.database.entity.MessageEntity
import com.mine.minechat.core.model.TokenUsage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * `MessageEntity.last_*` 三列 ↔ [com.mine.minechat.core.model.ChatMessage.lastUsage] 往返保真
 * （2026-10-22 上下文环）：三列全空 = null（老库/网关没回报），否则完整 [TokenUsage]。
 */
class MessageLastUsageRoundTripTest {

    @Test
    fun `最后一轮 usage 三列往返保真`() {
        val entity = row(
            lastPromptTokens = 123_456,
            lastCompletionTokens = 789,
            lastCachedTokens = 100,
        )
        assertEquals(TokenUsage(promptTokens = 123_456, cachedTokens = 100, completionTokens = 789), entity.toDomain().lastUsage)
    }

    @Test
    fun `三列全空时 lastUsage 为 null`() {
        assertNull(row().toDomain().lastUsage)
    }

    private fun row(
        lastPromptTokens: Int? = null,
        lastCompletionTokens: Int? = null,
        lastCachedTokens: Int? = null,
    ) = MessageEntity(
        id = "m1",
        sessionId = "s1",
        role = "Assistant",
        parentId = null,
        swipeGroupId = "m1",
        content = "hi",
        modelId = "model",
        lastPromptTokens = lastPromptTokens,
        lastCompletionTokens = lastCompletionTokens,
        lastCachedTokens = lastCachedTokens,
    )
}
