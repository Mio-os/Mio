package com.mine.minechat.core.repository

import com.mine.minechat.core.model.Assistant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// Assistant.workenvId 往返保真：空串（未绑定）与真值 id 两态都不丢，防映射清单漏列的静默丢失
class AssistantWorkEnvRoundTripTest {

    @Test
    fun `未绑定空串往返不丢`() {
        val back = assistant(workenvId = "").roundTrip()
        assertEquals("", back.workenvId)
    }

    @Test
    fun `真值 id 往返不丢`() {
        val back = assistant(workenvId = "9f8e7d6c-5b4a-3928-1706-f5e4d3c2b1a0").roundTrip()
        assertEquals("9f8e7d6c-5b4a-3928-1706-f5e4d3c2b1a0", back.workenvId)
    }

    // 同批软引用列一并往返，确认加列没挤错位
    @Test
    fun `同批软引用列一并往返`() {
        val back = assistant(workenvId = "w1").roundTrip()
        assertEquals("kb1", back.knowledgeBaseId)
        assertEquals("p1", back.presetId)
        assertEquals("m1", back.modelId)
        assertEquals("a1", back.id)
    }

    private fun assistant(workenvId: String) = Assistant(
        id = "a1",
        name = "助手甲",
        avatar = "av.png",
        modelId = "m1",
        knowledgeBaseId = "kb1",
        workenvId = workenvId,
        presetId = "p1",
    )

    // 配置住 agent_config 表：往返 = 助手实体 + 该助手的 config payload
    private fun Assistant.roundTrip() = toEntity().toDomain(config = com.mine.minechat.core.model.SessionConfig.of(this))
}
