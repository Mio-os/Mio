package com.mine.minechat.core.repository

import com.mine.minechat.core.model.ModelInfo
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// ModelInfo.contextTokens 往返保真：0（未配置）与真值两态都不丢，防映射清单漏列的静默丢失
class ModelContextTokensRoundTripTest {

    @Test
    fun `未配置态 0 往返不丢`() {
        val model = model(contextTokens = 0)
        assertEquals(0, model.toEntity().toDomain(PROVIDER).contextTokens)
    }

    @Test
    fun `真值 128000 往返不丢`() {
        val model = model(contextTokens = 128_000)
        assertEquals(128_000, model.toEntity().toDomain(PROVIDER).contextTokens)
        assertEquals(128_000, model.toEntity().contextTokens)
    }

    // 其余字段往返一遍，确认加列没挤错位
    @Test
    fun `同批字段一并往返`() {
        val entity = model(contextTokens = 128_000).toEntity()
        val back = entity.toDomain(PROVIDER)
        assertEquals("m1", back.id)
        assertEquals("gpt-4o", back.wireId)
        assertEquals("GPT-4o", back.name)
        assertEquals(PROVIDER, back.providerName)
    }

    private fun model(contextTokens: Int) = ModelInfo(
        id = "m1",
        wireId = "gpt-4o",
        name = "GPT-4o",
        providerId = "p1",
        providerName = PROVIDER,
        contextTokens = contextTokens,
    )

    private companion object {
        const val PROVIDER = "提供商甲"
    }
}