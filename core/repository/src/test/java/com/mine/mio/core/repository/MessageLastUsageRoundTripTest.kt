package com.mine.mio.core.repository

import com.mine.mio.core.database.entity.MessageEntity
import com.mine.mio.core.model.TokenUsage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

// MessageEntity.statsJson ↔ ChatMessage.lastUsage 往返保真：未记录 = null，否则完整 TokenUsage。
class MessageLastUsageRoundTripTest {

    @Test
    fun `最后一轮 usage 往返保真`() {
        val lastUsage = TokenUsage(promptTokens = 123_456, cachedTokens = 100, completionTokens = 789)
        val entity = row(lastUsage = lastUsage)
        assertEquals(lastUsage, entity.toDomain().lastUsage)
    }

    @Test
    fun `无统计数据时 lastUsage 为 null`() {
        assertNull(row().toDomain().lastUsage)
    }

    private fun row(lastUsage: TokenUsage? = null) = MessageEntity(
        id = "m1",
        sessionId = "s1",
        role = "Assistant",
        slotId = "m1",
        slotOrder = SLOT_STEP,
        preview = "hi",
        modelId = "model",
        statsJson = encodeMessageStats(lastUsage = lastUsage),
    )
}
