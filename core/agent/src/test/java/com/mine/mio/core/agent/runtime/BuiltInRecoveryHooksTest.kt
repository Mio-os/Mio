package com.mine.mio.core.agent.runtime

import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import com.mine.mio.core.domain.repository.ChatStreamRepository
import com.mine.mio.core.domain.tool.AgentHook
import com.mine.mio.core.domain.tool.RequestErrorContext
import com.mine.mio.core.domain.tool.RequestErrorDecision
import com.mine.mio.core.domain.tool.ToolDispatcher
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.GenerationStatsCollector
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.ToolResultContent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BuiltInRecoveryHooksTest {

    private val assistant = Assistant(id = "a1", name = "测试", avatar = "")
    private val primaryModel = ModelInfo(id = "m-primary", wireId = "primary-wire", name = "Primary", providerId = "p1")
    private val backupModel = ModelInfo(id = "m-backup", wireId = "backup-wire", name = "Backup", providerId = "p1")
    private val provider = Provider(id = "p1", name = "P", type = ProviderType.OpenAI)

    @Test
    fun `DefaultLlmRetryHook retries transient failure and propagates permanent failure`() = runTest {
        val hook = DefaultLlmRetryHook()
        val retry = hook.onRequestError(
            RequestErrorContext(
                step = 1,
                modelId = "m1",
                error = LlmRetryPolicy.LlmRequestFailed(503, null, "service unavailable"),
                attempt = 1,
                sawContent = false,
            ),
        )
        assertTrue(retry is RequestErrorDecision.Retry)
        assertTrue((retry as RequestErrorDecision.Retry).consumeTransientAttempt)

        val stopOn400 = hook.onRequestError(
            RequestErrorContext(
                step = 1,
                modelId = "m1",
                error = LlmRetryPolicy.LlmRequestFailed(400, null, "bad request"),
                attempt = 1,
                sawContent = false,
            ),
        )
        assertEquals(RequestErrorDecision.Propagate, stopOn400)

        val stopAfterContent = hook.onRequestError(
            RequestErrorContext(
                step = 1,
                modelId = "m1",
                error = LlmRetryPolicy.LlmRequestFailed(503, null, "service unavailable"),
                attempt = 1,
                sawContent = true,
            ),
        )
        assertEquals(RequestErrorDecision.Propagate, stopAfterContent)
    }

    @Test
    fun `ImageOffloadRecoveryHook offloads oldest image once per run step without consuming transient attempt`() = runTest {
        val hook = ImageOffloadRecoveryHook()
        val messages = listOf(
            PromptMessage(role = "user", texts = listOf("看图"), images = listOf(com.mine.mio.core.model.PromptImage("file:///a.png"))),
            PromptMessage(role = "user", texts = listOf("再看一张"), images = listOf(com.mine.mio.core.model.PromptImage("file:///b.png"))),
        )
        val ctx = RequestErrorContext(
            step = 1,
            modelId = "m1",
            error = LlmRetryPolicy.LlmRequestFailed(400, null, "too many images in request"),
            attempt = 1,
            sawContent = false,
            messages = messages,
            runId = "run-1",
            sessionId = "s-1",
        )
        val first = hook.onRequestError(ctx)
        assertTrue(first is RequestErrorDecision.Retry)
        first as RequestErrorDecision.Retry
        assertFalse(first.consumeTransientAttempt)
        assertNotNull(first.rewrittenMessages)
        assertTrue(first.rewrittenMessages!!.first().images.isEmpty())

        // 同一 runId:step 二次命中不再重复卸载
        val second = hook.onRequestError(ctx)
        assertEquals(RequestErrorDecision.Propagate, second)
    }

    @Test
    fun `plugin request error hook with higher priority preempts built-in retry and switches fallback model`() = runTest {
        val registry = TurnPipelineRegistry().apply {
            registerStepHook(
                id = ImageOffloadRecoveryHook.HOOK_ID,
                hook = ImageOffloadRecoveryHook(),
                priority = ImageOffloadRecoveryHook.DEFAULT_PRIORITY,
            )
            registerStepHook(
                id = DefaultLlmRetryHook.HOOK_ID,
                hook = DefaultLlmRetryHook(),
                priority = DefaultLlmRetryHook.DEFAULT_PRIORITY,
            )
            registerStepHook(
                id = "plugin.fallback_model",
                hook = object : AgentHook {
                    override suspend fun onRequestError(context: RequestErrorContext): RequestErrorDecision {
                        if (context.modelId == primaryModel.id) {
                            return RequestErrorDecision.Retry(
                                delayMs = 0L,
                                reason = "plugin-fallback",
                                fallbackModelId = backupModel.id,
                                consumeTransientAttempt = true,
                            )
                        }
                        return RequestErrorDecision.Propagate
                    }
                },
                priority = 200,
            )
        }

        val seenWireModels = mutableListOf<String>()
        val repo = object : ChatStreamRepository {
            override fun stream(request: ChatStreamRequest): Flow<ChatStreamEvent> = flow {
                seenWireModels += request.modelId
                if (request.modelId == primaryModel.wireId) {
                    emit(ChatStreamEvent.Failed("rate limit", statusCode = 429))
                } else {
                    emit(ChatStreamEvent.TextDelta("from-backup"))
                    emit(ChatStreamEvent.Done(TokenUsage(1, 1)))
                }
            }
        }
        val noopDispatcher = object : ToolDispatcher {
            override suspend fun dispatch(name: String, arguments: JsonObject, identity: TurnIdentity, callId: String?) =
                ToolResultContent("ok")
        }
        val ports = ChatAgentPorts(
            assistant = assistant,
            identity = TurnIdentity(sessionId = "s-1", assistantId = "a1", runId = "r-1"),
            resolveTurn = { ResolvedTurn(primaryModel, provider, null, emptyList()) },
            assembler = { ChatAgentPorts.AssembledPrompt(listOf(PromptMessage("user", listOf("hi")))) },
            chatStreamRepo = repo,
            toolDispatcher = noopDispatcher,
            compactor = null,
            parts = mutableListOf(),
            stats = GenerationStatsCollector(),
            onDelta = {},
            onFirstToken = {},
            onRoundAwaiting = {},
            persist = { _, _, _, _, _, _, _ -> },
            startedAt = 0L,
            hooks = registry.stepHookBusFor("s-1", "a1", "r-1"),
            resolveModelById = { id -> if (id == backupModel.id) backupModel to provider else null },
            includeDefaultRecoveryHooks = !registry.hasStepHook(DefaultLlmRetryHook.HOOK_ID),
        )

        val step = ports.request(1, listOf(PromptMessage("user", listOf("hi"))), keepTailMessages = 0)
        assertEquals("from-backup", step.text)
        assertEquals(listOf("primary-wire", "backup-wire"), seenWireModels)
    }

    @Test
    fun `AgentLoop with ChatAgentPorts evaluates onRequest once per step and applies Modify overrides`() = runTest {
        var onRequestCalls = 0
        var seenRequest: ChatStreamRequest? = null
        val registry = TurnPipelineRegistry().apply {
            registerStepHook(
                id = "test.request_once",
                hook = object : AgentHook {
                    override suspend fun onRequest(step: Int, model: String?) =
                        com.mine.mio.core.domain.tool.RequestDecision.Modify(
                            temperature = 0.25f,
                            extraHeaders = mapOf("X-Hook-Once" to "yes"),
                        ).also { onRequestCalls++ }
                },
                priority = 50,
            )
        }
        val repo = object : ChatStreamRepository {
            override fun stream(request: ChatStreamRequest): Flow<ChatStreamEvent> = flow {
                seenRequest = request
                emit(ChatStreamEvent.TextDelta("ok"))
                emit(ChatStreamEvent.Done(TokenUsage(1, 1)))
            }
        }
        val noopDispatcher = object : ToolDispatcher {
            override suspend fun dispatch(name: String, arguments: JsonObject, identity: TurnIdentity, callId: String?) =
                ToolResultContent("ok")
        }
        val bus = registry.stepHookBusFor("s-once", "a1", "r-once")
        val ports = ChatAgentPorts(
            assistant = assistant,
            identity = TurnIdentity(sessionId = "s-once", assistantId = "a1", runId = "r-once"),
            resolveTurn = { ResolvedTurn(primaryModel, provider, null, emptyList()) },
            assembler = { ChatAgentPorts.AssembledPrompt(listOf(PromptMessage("user", listOf("hi")))) },
            chatStreamRepo = repo,
            toolDispatcher = noopDispatcher,
            compactor = null,
            parts = mutableListOf(),
            stats = GenerationStatsCollector(),
            onDelta = {},
            onFirstToken = {},
            onRoundAwaiting = {},
            persist = { _, _, _, _, _, _, _ -> },
            startedAt = 0L,
            hooks = bus,
            includeDefaultRecoveryHooks = false,
            includeOverflowRecoveryHook = false,
        )
        val loop = com.mine.mio.core.agent.AgentLoop(
            ports = ports,
            info = com.mine.mio.core.agent.AgentSessionInfo("s-once", "a1", primaryModel.wireId, runId = "r-once"),
            hooks = bus,
        )
        val result = loop.run(listOf(ChatMessagePart.Text("hi")))
        assertEquals(com.mine.mio.core.agent.AgentStatus.COMPLETED, result.status)
        assertEquals(1, onRequestCalls, "onRequest 每步只应执行一次，不得在 AgentLoop 与 ChatAgentPorts 双重触发")
        val captured = requireNotNull(seenRequest)
        assertEquals(0.25f, captured.temperature)
        assertEquals("yes", captured.extraHeaders["X-Hook-Once"])
    }
}
