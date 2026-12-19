package com.mine.mio.core.network.chat

import com.mine.mio.core.domain.harness.HarnessContext
import com.mine.mio.core.domain.harness.HarnessEvents
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.network.debug.NetworkDebugInterceptor
import com.mine.mio.core.network.debug.NetworkLogStore
import com.mine.mio.core.network.http.HttpClients
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class ChatProtocolRegistryTest {

    private fun sampleRequest(
        type: ProviderType = ProviderType.OpenAI,
        modelId: String = "gpt-5",
    ): ChatStreamRequest = ChatStreamRequest(
        provider = Provider(id = "p1", name = "Test", type = type),
        modelId = modelId,
        messages = listOf(PromptMessage("user", listOf("hi"))),
    )

    private class FakeFormat(private val tag: String) : ChatStreamFormat {
        override fun buildRequest(request: ChatStreamRequest): Request =
            Request.Builder().url("https://example.invalid/$tag").build()

        override fun accumulateToolCalls(payload: String, acc: MutableMap<Int, ToolCallAcc>) = Unit
        override fun parseDelta(payload: String): List<ChatStreamEvent> = emptyList()
        override fun parseUsage(payload: String): TokenUsage? = null
        override fun wrapStream(
            request: ChatStreamRequest,
            executeOnce: (ChatStreamRequest) -> Flow<ChatStreamEvent>,
        ): Flow<ChatStreamEvent> = flowOf(
            ChatStreamEvent.TextDelta("$tag:${request.modelId}"),
            ChatStreamEvent.Done(),
        )
    }

    @Test
    fun `ChatProtocolRegistry 预注册五协议并支持按 protocolId 与匹配器热覆写及卸载回退`() {
        val registry = ChatProtocolRegistry.withBuiltins()
        assertSame(OpenAiStreamFormat, registry.resolve(sampleRequest(ProviderType.OpenAI)))
        assertSame(OpenAiResponsesStreamFormat, registry.resolve(sampleRequest(ProviderType.OpenAIResponses)))
        assertSame(ClaudeStreamFormat, registry.resolve(sampleRequest(ProviderType.Claude)))
        assertSame(GeminiStreamFormat, registry.resolve(sampleRequest(ProviderType.Google)))
        assertSame(GeminiInteractionsStreamFormat, registry.resolve(sampleRequest(ProviderType.GeminiInteractions)))

        val custom = FakeFormat("custom-openai")
        val idReg = registry.register(ProviderType.OpenAI, custom)
        assertSame(custom, registry.resolve(sampleRequest(ProviderType.OpenAI)))

        val matcherFmt = FakeFormat("virtual-router")
        val matchReg = registry.registerMatcher(
            id = "m.virtual",
            priority = 10,
            predicate = { it.modelId.startsWith("virtual/") },
            format = matcherFmt,
        )
        assertSame(matcherFmt, registry.resolve(sampleRequest(ProviderType.OpenAI, modelId = "virtual/auto")))
        assertSame(custom, registry.resolve(sampleRequest(ProviderType.OpenAI, modelId = "gpt-5")))

        matchReg.dispose()
        assertSame(custom, registry.resolve(sampleRequest(ProviderType.OpenAI, modelId = "virtual/auto")))

        idReg.dispose()
        assertSame(OpenAiStreamFormat, registry.resolve(sampleRequest(ProviderType.OpenAI)))
    }

    @Test
    fun `ChatStreamRepositoryImpl 经 LLM_STREAM waterfall 支持请求改写、流事件包装与虚拟短路`() = runBlocking {
        val root = HarnessContext.root()
        val protocols = ChatProtocolRegistry.withBuiltins()
        protocols.register(ProviderType.OpenAI, FakeFormat("proto"))

        val repo = ChatStreamRepositoryImpl(
            http = HttpClients(NetworkDebugInterceptor(NetworkLogStore())),
            protocols = protocols,
            harnessEventsProvider = { root.events },
        )

        // 外层中间件：改写 modelId 并在 TextDelta 外套一层前缀
        root.waterfall(HarnessEvents.LLM_STREAM, priority = 10) { inv, next ->
            val stream = next(inv.copy(request = inv.request.copy(modelId = inv.request.modelId + "-v2")))
            stream.map { ev ->
                if (ev is ChatStreamEvent.TextDelta) ChatStreamEvent.TextDelta("[obs:${ev.text}]") else ev
            }
        }
        // 内层中间件：对 mock/* 模型直接短路返回虚拟流，不触达真实协议
        root.waterfall(HarnessEvents.LLM_STREAM, priority = 20) { inv, next ->
            if (inv.request.modelId.startsWith("mock/")) {
                flowOf(ChatStreamEvent.TextDelta("short:${inv.request.modelId}"), ChatStreamEvent.Done())
            } else {
                next(inv)
            }
        }

        val normal = repo.stream(sampleRequest(modelId = "gpt-5")).toList()
        assertEquals("[obs:proto:gpt-5-v2]", (normal[0] as ChatStreamEvent.TextDelta).text)

        val mocked = repo.stream(sampleRequest(modelId = "mock/echo")).toList()
        assertEquals("[obs:short:mock/echo-v2]", (mocked[0] as ChatStreamEvent.TextDelta).text)
    }
}
