package com.mine.mio.core.domain.toolloop

import com.mine.mio.core.domain.repository.ChatStreamRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.UserProfileRepository
import com.mine.mio.core.domain.task.ContextCompressor
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.model.UserProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy

// KV 缓存复用压缩与连续失败熔断器单测（P1-2）。
class KvCompactAndBreakerTest {

    private val model = ModelInfo(id = "m-main", name = "Main", wireId = "claude-sonnet", providerId = "p1")
    private val provider = Provider(id = "p1", name = "P", type = ProviderType.Claude, apiKey = "k")
    private val assistant = Assistant(id = "a1", name = "Mio", avatar = "")
    private val toolDef = ToolDefinition("read_file", "read", JsonObject(emptyMap()), ToolSource.LOCAL)

    private fun fakeSettings(): UserProfileRepository = Proxy.newProxyInstance(
        UserProfileRepository::class.java.classLoader,
        arrayOf(UserProfileRepository::class.java),
    ) { _, m, _ ->
        if (m.name == "getUserProfile") MutableStateFlow(UserProfile(name = "User"))
        else throw UnsupportedOperationException(m.name)
    } as UserProfileRepository

    private fun fakeModels(): ModelRepository = Proxy.newProxyInstance(
        ModelRepository::class.java.classLoader,
        arrayOf(ModelRepository::class.java),
    ) { _, m, args ->
        when (m.name) {
            "getById" -> if (args?.getOrNull(0) == model.id) model else null
            else -> throw UnsupportedOperationException(m.name)
        }
    } as ModelRepository

    private fun fakeProviders(): ProviderRepository = Proxy.newProxyInstance(
        ProviderRepository::class.java.classLoader,
        arrayOf(ProviderRepository::class.java),
    ) { _, m, args ->
        when (m.name) {
            "getById" -> if (args?.getOrNull(0) == provider.id) provider else null
            else -> throw UnsupportedOperationException(m.name)
        }
    } as ProviderRepository

    private fun longMessages(): List<PromptMessage> = buildList {
        add(PromptMessage("system", listOf("SYS_PREFIX_STATIC")))
        for (i in 1..6) {
            add(PromptMessage("user", listOf("用户消息 $i " + "x".repeat(600))))
            add(PromptMessage("assistant", listOf("助手回复 $i " + "y".repeat(600))))
        }
    }

    @Test
    fun `同模型压缩直复主对话tools与system前缀并在末尾追加user指令`() = runBlocking {
        val captured = mutableListOf<ChatStreamRequest>()
        val streams = object : ChatStreamRepository {
            override fun stream(request: ChatStreamRequest): Flow<ChatStreamEvent> = flow {
                captured += request
                emit(ChatStreamEvent.TextDelta("浓缩进度摘要"))
                emit(ChatStreamEvent.Done())
            }
        }
        val compactor = ToolLoopCompactor(ContextCompressor(fakeModels(), fakeProviders(), streams), fakeSettings())
        val result = compactor.compactPrefix(
            messages = longMessages(),
            assistant = assistant,
            sessionConfig = SessionConfig(compressModelId = ""),
            chatModelId = model.id,
            windowTokens = 2_000,
            toolDefinitions = listOf(toolDef),
        )

        assertNotNull(result)
        assertEquals(1, captured.size, "同模型同前缀直出摘要，无需回退第二次调用")
        val req = captured[0]
        assertEquals(listOf(toolDef), req.tools, "必须原样携带主对话 tools 以命中云端 KV 缓存")
        assertEquals("SYS_PREFIX_STATIC", req.messages.first().texts.first(), "必须原样保留主对话顶部 system")
        assertEquals("user", req.messages.last().role)
        assertTrue(req.messages.last().texts.first().contains("不要调用任何工具"), "末尾挂内置压缩指令")
        assertTrue(result!!.any { it.role == "user" && it.texts.first().contains("浓缩进度摘要") })
    }

    @Test
    fun `连续压缩失败3次触发熔断后续直接跳过LLM调用`() = runBlocking {
        var streamCalls = 0
        val failingStreams = object : ChatStreamRepository {
            override fun stream(request: ChatStreamRequest): Flow<ChatStreamEvent> = flow {
                streamCalls++
                emit(ChatStreamEvent.Failed("upstream 500"))
            }
        }
        val compactor = ToolLoopCompactor(ContextCompressor(fakeModels(), fakeProviders(), failingStreams), fakeSettings())
        repeat(3) {
            assertNull(
                compactor.compactPrefix(longMessages(), assistant, SessionConfig(), model.id, windowTokens = 2_000),
            )
        }
        assertTrue(compactor.isCircuitOpen, "连续失败 3 次必须触发熔断")
        val callsAfterTrip = streamCalls
        assertNull(
            compactor.compactPrefix(longMessages(), assistant, SessionConfig(), model.id, windowTokens = 2_000),
        )
        assertEquals(callsAfterTrip, streamCalls, "熔断开启后不得再发起无效 LLM 摘要请求")

        compactor.resetCircuitBreaker()
        assertFalse(compactor.isCircuitOpen)
    }
}
