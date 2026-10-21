package com.mine.minechat.core.domain.task

import com.mine.minechat.core.model.DEFAULT_CONTEXT_TOKENS
import com.mine.minechat.core.model.ModelInfo
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * [TaskModelResolver.chatWindowTokens] 契约测试（2026-10-22 用户令「所有模型统一 262000」）：
 * 模型存在且未手填（0）⇒ 默认 262000；手填正数 ⇒ 原值优先；模型行不存在（未选 / 已删）⇒ 0。
 */
class TaskModelResolverTest {

    @Test
    fun `未手填时回落默认 262000`() {
        assertEquals(262_000, DEFAULT_CONTEXT_TOKENS)
        assertEquals(DEFAULT_CONTEXT_TOKENS, TaskModelResolver.chatWindowTokens(model(contextTokens = 0)))
        assertEquals(DEFAULT_CONTEXT_TOKENS, TaskModelResolver.chatWindowTokens(model(contextTokens = -1)))
    }

    @Test
    fun `手填正数覆盖默认`() {
        assertEquals(128_000, TaskModelResolver.chatWindowTokens(model(contextTokens = 128_000)))
        assertEquals(1_000_000, TaskModelResolver.chatWindowTokens(model(contextTokens = 1_000_000)))
    }

    @Test
    fun `模型行不存在仍为 0`() {
        assertEquals(0, TaskModelResolver.chatWindowTokens(null))
    }

    private fun model(contextTokens: Int) = ModelInfo(
        id = "m1",
        wireId = "gpt-4o",
        name = "GPT-4o",
        providerId = "p1",
        contextTokens = contextTokens,
    )
}
