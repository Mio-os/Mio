package com.mine.minechat.core.repository

import com.mine.minechat.core.model.ModelInfo
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * `ModelInfo.contextTokens` 往返保真（2026-09-29，模型上下文窗口第一步的验收 ①）。
 *
 * 要守的是一条**静默丢失**：`toEntity` / `toDomain` 是两处手写清单，漏一列不会编译错——
 * 存进去的窗口读回来变 0（= 未配置），表单看着是空的，将来压缩按「未配置」退化而不报错。
 * 所以两态都钉：`0`（未配置，也是唯一「不显示标签」态）与 `128000`（真值）。
 *
 * 唯一权威是 DB 列（`model.context_tokens`，v21→v22 迁移）；本测试只管映射两侧不漏。
 */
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

    /** 其余字段往返一遍，确认加列没有挤错位（映射是位置无关的具名参数，防的是手滑写错字段名）。 */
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