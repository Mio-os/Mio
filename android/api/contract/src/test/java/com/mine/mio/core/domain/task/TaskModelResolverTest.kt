package com.mine.mio.core.domain.task

import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.DEFAULT_CONTEXT_TOKENS
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.SessionConfig
import kotlin.test.Test
import kotlin.test.assertEquals

// chatWindowTokens 契约测试：未手填回落默认 162000，手填正数原值优先不截断，模型行不存在为 0
class TaskModelResolverTest {

    @Test
    fun `未手填时回落默认 162000`() {
        assertEquals(162_000, DEFAULT_CONTEXT_TOKENS)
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

    @Test
    fun `会话快照压缩模型优先且空串回落全局默认`() {
        assertEquals("session-model", TaskModelResolver.compressModelId(SessionConfig(compressModelId = "session-model")))
        assertEquals("", TaskModelResolver.compressModelId(SessionConfig()))
        assertEquals("global-model", TaskModelResolver.compressModelId(SessionConfig(), globalDefault = "global-model"))
    }

    private fun model(contextTokens: Int) = ModelInfo(
        id = "m1",
        wireId = "gpt-4o",
        name = "GPT-4o",
        providerId = "p1",
        contextTokens = contextTokens,
    )
}