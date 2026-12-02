package com.mine.mio.core.runtime

import com.mine.mio.core.domain.repository.ChatStreamRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.tool.PluginAgentTaskInput
import com.mine.mio.core.domain.tool.PluginLlmCompleteInput
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.domain.tool.ToolDispatcher
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.ToolCall
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Test

class PluginLlmAndTaskRunnerTest {

    private val testProvider = Provider(
        id = "p1",
        name = "Test",
        type = ProviderType.OpenAI,
        baseUrl = "https://example.invalid",
        apiKey = "sk-secret-do-not-leak",
    )

    private val testModel = ModelInfo(
        id = "m1",
        name = "GPT Test",
        providerId = "p1",
        providerName = "Test",
        wireId = "gpt-test",
    )

    private val fakeModels = object : ModelRepository {
        override val models = MutableStateFlow(listOf(testModel))
        override fun modelsSnapshot() = listOf(testModel)
        override suspend fun getByProvider(providerId: String) = if (providerId == "p1") listOf(testModel) else emptyList()
        override suspend fun getById(id: String) = if (id == "m1") testModel else null
        override suspend fun upsert(model: ModelInfo) = Unit
        override suspend fun delete(id: String) = Unit
    }

    private val fakeProviders = object : ProviderRepository {
        override val providers = MutableStateFlow(listOf(testProvider))
        override suspend fun getById(id: String) = if (id == "p1") testProvider else null
        override suspend fun upsert(provider: Provider) = Unit
        override suspend fun delete(id: String) = Unit
        override suspend fun reorder(orderedIds: List<String>) = Unit
    }

    @Test
    fun `llmComplete supports concurrent Promise-all style fan-out`() = runBlocking {
        val stream = object : ChatStreamRepository {
            override fun stream(request: ChatStreamRequest) = flow {
                val prompt = request.messages.last().texts.joinToString("")
                emit(ChatStreamEvent.ThinkingDelta("think:$prompt"))
                emit(ChatStreamEvent.TextDelta("reply:$prompt"))
                emit(ChatStreamEvent.Done(TokenUsage(promptTokens = 10, completionTokens = 5)))
            }
        }
        val runner = PluginLlmAndTaskRunner(fakeModels, fakeProviders, stream, fallbackModelId = { "m1" })
        val results = listOf("A", "B", "C").map { tag ->
            async { runner.llmComplete("p_fanout", PluginLlmCompleteInput(prompt = tag)) }
        }.awaitAll()

        assertEquals(listOf("reply:A", "reply:B", "reply:C"), results.map { it.text })
        assertEquals(listOf("think:A", "think:B", "think:C"), results.map { it.reasoning })
        assertTrue(results.all { it.totalTokens == 15 && it.modelId == "m1" })
    }

    @Test
    fun `runAgentTask executes whitelisted tools and enforces recursion and permission guardrails`() = runBlocking {
        var callCount = 0
        val stream = object : ChatStreamRepository {
            override fun stream(request: ChatStreamRequest) = flow {
                callCount++
                if (callCount == 1) {
                    assertEquals(listOf("calc"), request.tools.map { it.name })
                    emit(
                        ChatStreamEvent.ToolCalls(
                            listOf(ToolCall("c1", "calc", buildJsonObject { put("x", 21) })),
                        ),
                    )
                    emit(ChatStreamEvent.Done(TokenUsage(promptTokens = 20, completionTokens = 10)))
                } else {
                    val toolMsg = request.messages.last { it.role == "tool" }.texts.joinToString("")
                    emit(ChatStreamEvent.TextDelta("final:$toolMsg"))
                    emit(ChatStreamEvent.Done(TokenUsage(promptTokens = 25, completionTokens = 8)))
                }
            }
        }
        val calcTool = object : Tool {
            override val definition = ToolDefinition(
                name = "calc",
                description = "calc",
                inputSchema = JsonObject(emptyMap()),
                source = ToolSource.LOCAL,
            )
            override suspend fun invoke(arguments: JsonObject, context: com.mine.mio.core.domain.tool.ToolCallContext) =
                ToolResultContent("42")
        }
        val catalog = object : ToolCatalog {
            override fun all() = listOf(calcTool)
            override fun findByName(name: String) = if (name == "calc") calcTool else null
            override suspend fun refreshMCP(serverIds: List<String>) = Unit
        }
        val dispatcher = object : ToolDispatcher {
            override suspend fun dispatch(name: String, arguments: JsonObject, identity: TurnIdentity, callId: String?) =
                ToolResultContent("42")
        }
        val runner = PluginLlmAndTaskRunner(
            models = fakeModels,
            providers = fakeProviders,
            chatStream = stream,
            fallbackModelId = { "m1" },
            toolCatalog = { catalog },
            toolDispatcher = { dispatcher },
        )

        // 1. 缺 tools.invoke 权限请求工具白名单 -> 拒绝
        try {
            runner.runAgentTask("p1", PluginAgentTaskInput(prompt = "compute", allowedTools = listOf("calc")), allowToolInvoke = false)
            fail("expected IllegalStateException")
        } catch (e: IllegalStateException) {
            assertTrue(e.message.orEmpty().contains("tools.invoke"))
        }

        // 2. 递归深度超限 -> 拒绝
        try {
            withContext(HookTaskDepth(depth = 1, originPluginId = "p1")) {
                runner.runAgentTask("p1", PluginAgentTaskInput(prompt = "nested"))
            }
            fail("expected IllegalStateException")
        } catch (e: IllegalStateException) {
            assertTrue(e.message.orEmpty().contains("递归深度超限"))
        }

        // 3. 正常多步工具闭环
        val res = runner.runAgentTask(
            pluginId = "p1",
            input = PluginAgentTaskInput(prompt = "compute", allowedTools = listOf("calc", "agent")),
            allowToolInvoke = true,
        )
        assertEquals("final:42", res.text)
        assertEquals(2, res.steps)
        assertEquals(1, res.toolCallsUsed)
        assertEquals(63, res.totalTokens)
    }
}
