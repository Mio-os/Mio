package com.mine.mio.core.agent.runtime

import com.mine.mio.core.agent.AgentLoopListener
import com.mine.mio.core.agent.AgentRunResult
import com.mine.mio.core.agent.AgentStatus
import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import com.mine.mio.core.domain.repository.ChatStreamRepository
import com.mine.mio.core.domain.tool.AgentHook
import com.mine.mio.core.domain.tool.RequestDecision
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
import com.mine.mio.core.model.ToolCall
import com.mine.mio.core.model.ToolResultContent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChatAgentRequestHardeningTest {

    private val assistant = Assistant(id = "a1", name = "Mio", avatar = "")
    private val primaryModel = ModelInfo(
        id = "m-primary",
        wireId = "primary-wire",
        name = "Primary",
        providerId = "p-primary",
        contextTokens = 128_000,
    )
    private val backupModel = ModelInfo(
        id = "m-backup",
        wireId = "backup-wire",
        name = "Backup",
        providerId = "p-backup",
        contextTokens = 16_000,
    )
    private val providerNoPassback = Provider(
        id = "p-primary",
        name = "PrimaryProvider",
        type = ProviderType.OpenAI,
        thinkingPassback = false,
    )
    private val providerWithPassback = Provider(
        id = "p-backup",
        name = "BackupProvider",
        type = ProviderType.OpenAI,
        thinkingPassback = true,
    )

    private val noopDispatcher = object : ToolDispatcher {
        override suspend fun dispatch(name: String, arguments: JsonObject, identity: TurnIdentity, callId: String?) =
            ToolResultContent("ok")
    }

    @Test
    fun `fallback effectiveTurn drives compactOnModelSwitch, thinkingPassback, and persisted lastModelId`() = runTest {
        val registry = TurnPipelineRegistry().apply {
            registerStepHook(
                id = "test.fallback",
                hook = object : AgentHook {
                    override suspend fun onRequestError(context: RequestErrorContext): RequestErrorDecision {
                        if (context.modelId == primaryModel.id) {
                            return RequestErrorDecision.Retry(
                                delayMs = 0L,
                                reason = "switch-backup",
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
        val compactionTurns = mutableListOf<ResolvedTurn>()
        val recordingPolicy = object : StepCompactionPolicy {
            override suspend fun compactOnModelSwitch(input: StepCompactionInput): List<PromptMessage> {
                compactionTurns += input.turn
                return input.messages
            }

            override suspend fun compactBeforeNextStep(input: StepCompactionInput): List<PromptMessage> = input.messages
        }
        val repo = object : ChatStreamRepository {
            override fun stream(request: ChatStreamRequest): Flow<ChatStreamEvent> = flow {
                if (request.modelId == primaryModel.wireId) {
                    emit(ChatStreamEvent.Failed("rate limited", statusCode = 429))
                } else {
                    emit(ChatStreamEvent.ThinkingDelta("deep thought"))
                    emit(ChatStreamEvent.TextDelta("backup answer"))
                    emit(ChatStreamEvent.Done(TokenUsage(10, 5)))
                }
            }
        }
        val persistedModels = mutableListOf<String?>()
        val checkpointModels = mutableListOf<String?>()
        val modelChanges = mutableListOf<Pair<String, String>>()
        val parts = mutableListOf<ChatMessagePart>()
        val ports = ChatAgentPorts(
            assistant = assistant,
            identity = TurnIdentity(sessionId = "s-fb", assistantId = "a1", runId = "r-fb"),
            resolveTurn = { ResolvedTurn(primaryModel, providerNoPassback, null, emptyList()) },
            assembler = { ChatAgentPorts.AssembledPrompt(listOf(PromptMessage("user", listOf("hi")))) },
            chatStreamRepo = repo,
            toolDispatcher = noopDispatcher,
            compactor = null,
            parts = parts,
            stats = GenerationStatsCollector(),
            onDelta = {},
            onFirstToken = {},
            onRoundAwaiting = {},
            persist = { _, modelId, _, _, _, _, _ -> persistedModels += modelId },
            startedAt = 0L,
            onCheckpoint = { _, _, modelId, _, _, _, _ -> checkpointModels += modelId },
            streamListener = object : AgentLoopListener {
                override fun onModelChanged(fromModelId: String, toModelId: String) {
                    modelChanges += fromModelId to toModelId
                }
            },
            hooks = registry.stepHookBusFor("s-fb", "a1", "r-fb"),
            resolveModelById = { id -> if (id == backupModel.id) backupModel to providerWithPassback else null },
            includeDefaultRecoveryHooks = false,
            includeOverflowRecoveryHook = false,
            compactionPolicy = recordingPolicy,
        )

        val step = ports.request(1, listOf(PromptMessage("user", listOf("hi"))), keepTailMessages = 0)
        // 1. effectiveTurn 在 compactOnModelSwitch 之前解析，换模回调收到 backupModel 及其窗口
        assertEquals(listOf(primaryModel.id to backupModel.id), modelChanges)
        assertEquals(1, compactionTurns.size)
        assertEquals(backupModel.id, compactionTurns.single().model.id)
        assertEquals(16_000, compactionTurns.single().windowTokens)

        // 2. reasoning 严格检查 effectiveTurn.provider.thinkingPassback (true)，而非原 cur.provider (false)
        assertEquals("deep thought", step.assistant?.reasoning)

        // 3. checkpoint / finish / finishSegment 全部落盘 lastModelId ("m-backup") 而非 resolveTurn 的 "m-primary"
        ports.executeTools(1, listOf(ToolCall("c1", "echo", buildJsonObject {})))
        assertEquals(listOf(backupModel.id), checkpointModels)
        ports.finishSegment(AgentRunResult(AgentStatus.COMPLETED, 1, "backup answer"))
        ports.finish(AgentRunResult(AgentStatus.COMPLETED, 1, "backup answer"))
        assertEquals(listOf(backupModel.id, backupModel.id), persistedModels)
    }

    @Test
    fun `request before hook override disables thinkingPassback when effectiveTurn provider turns it off`() = runTest {
        val registry = TurnPipelineRegistry().apply {
            registerStepHook(
                id = "test.override_no_passback",
                hook = object : AgentHook {
                    override suspend fun onRequest(step: Int, model: String?) =
                        RequestDecision.Modify(modelId = primaryModel.id)
                },
                priority = 100,
            )
        }
        val repo = object : ChatStreamRepository {
            override fun stream(request: ChatStreamRequest): Flow<ChatStreamEvent> = flow {
                emit(ChatStreamEvent.ThinkingDelta("secret-chain-of-thought"))
                emit(ChatStreamEvent.TextDelta("visible"))
                emit(ChatStreamEvent.Done(TokenUsage(5, 5)))
            }
        }
        val ports = ChatAgentPorts(
            assistant = assistant,
            identity = TurnIdentity(sessionId = "s-ov", assistantId = "a1", runId = "r-ov"),
            // 原 cur.provider 开启 thinkingPassback=true，钩子覆写切到 thinkingPassback=false 的服务商
            resolveTurn = { ResolvedTurn(backupModel, providerWithPassback, null, emptyList()) },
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
            hooks = registry.stepHookBusFor("s-ov", "a1", "r-ov"),
            resolveModelById = { id -> if (id == primaryModel.id) primaryModel to providerNoPassback else null },
            includeDefaultRecoveryHooks = false,
            includeOverflowRecoveryHook = false,
        )

        val step = ports.request(1, listOf(PromptMessage("user", listOf("hi"))), keepTailMessages = 0)
        assertEquals("", step.assistant?.reasoning, "effectiveTurn.provider.thinkingPassback=false 时绝不可泄漏思考回传")
    }

    @Test
    fun `retry loop enforces hard MAX_TOTAL_ATTEMPTS ceiling even when hook never consumes transient attempts`() = runTest {
        var streamCalls = 0
        val registry = TurnPipelineRegistry().apply {
            registerStepHook(
                id = "test.infinite_retry_hook",
                hook = object : AgentHook {
                    override suspend fun onRequestError(context: RequestErrorContext): RequestErrorDecision =
                        RequestErrorDecision.Retry(
                            delayMs = 0L,
                            reason = "always-retry",
                            consumeTransientAttempt = false,
                        )
                },
                priority = 200,
            )
        }
        val repo = object : ChatStreamRepository {
            override fun stream(request: ChatStreamRequest): Flow<ChatStreamEvent> = flow {
                streamCalls++
                emit(ChatStreamEvent.Failed("still failing", statusCode = 500))
            }
        }
        val ports = ChatAgentPorts(
            assistant = assistant,
            identity = TurnIdentity(sessionId = "s-cap", assistantId = "a1", runId = "r-cap"),
            resolveTurn = { ResolvedTurn(primaryModel, providerNoPassback, null, emptyList()) },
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
            hooks = registry.stepHookBusFor("s-cap", "a1", "r-cap"),
            includeDefaultRecoveryHooks = false,
            includeOverflowRecoveryHook = false,
        )

        val err = runCatching {
            ports.request(1, listOf(PromptMessage("user", listOf("hi"))), keepTailMessages = 0)
        }.exceptionOrNull()
        assertTrue(err != null, "达到重试硬上限后必须抛出最后一次异常")
        assertEquals(
            ChatAgentRequestExecutor.MAX_TOTAL_ATTEMPTS,
            streamCalls,
            "重试循环必须在 MAX_TOTAL_ATTEMPTS 硬顶停止，绝不可无限循环计费",
        )
    }

    @Test
    fun `failed partial attempt rolls back parts and resets sawRoundContent and streamStarted before retry`() = runTest {
        val sawContentHistory = mutableListOf<Boolean>()
        var attempts = 0
        var firstTokenCount = 0
        val registry = TurnPipelineRegistry().apply {
            registerStepHook(
                id = "test.retry_partial",
                hook = object : AgentHook {
                    override suspend fun onRequestError(context: RequestErrorContext): RequestErrorDecision {
                        sawContentHistory += context.sawContent
                        return if (attempts < 3) {
                            RequestErrorDecision.Retry(delayMs = 0L, reason = "retry-after-partial", consumeTransientAttempt = true)
                        } else {
                            RequestErrorDecision.Propagate
                        }
                    }
                },
                priority = 200,
            )
        }
        val repo = object : ChatStreamRepository {
            override fun stream(request: ChatStreamRequest): Flow<ChatStreamEvent> = flow {
                attempts++
                when (attempts) {
                    1 -> {
                        // 第 1 次吐出半截思考与正文后断流
                        emit(ChatStreamEvent.ThinkingDelta("stale-thought"))
                        emit(ChatStreamEvent.TextDelta("partial-junk-"))
                        emit(ChatStreamEvent.Failed("mid-stream reset", statusCode = 502))
                    }
                    2 -> {
                        // 第 2 次尚未产出任何 token 即失败：验证 sawRoundContent 已被复位为 false
                        emit(ChatStreamEvent.Failed("pre-token fail", statusCode = 503))
                    }
                    else -> {
                        // 第 3 次成功
                        emit(ChatStreamEvent.TextDelta("clean-answer"))
                        emit(ChatStreamEvent.Done(TokenUsage(4, 3)))
                    }
                }
            }
        }
        val preexistingTool = ChatMessagePart.Tool("prev_tool", running = false, content = "done", toolCallId = "t0")
        val parts = mutableListOf<ChatMessagePart>(preexistingTool)
        val deltaSnapshots = mutableListOf<List<ChatMessagePart>>()
        val ports = ChatAgentPorts(
            assistant = assistant,
            identity = TurnIdentity(sessionId = "s-rb", assistantId = "a1", runId = "r-rb"),
            resolveTurn = { ResolvedTurn(primaryModel, providerNoPassback, null, emptyList()) },
            assembler = { ChatAgentPorts.AssembledPrompt(listOf(PromptMessage("user", listOf("hi")))) },
            chatStreamRepo = repo,
            toolDispatcher = noopDispatcher,
            compactor = null,
            parts = parts,
            stats = GenerationStatsCollector(),
            onDelta = { deltaSnapshots += it },
            onFirstToken = { firstTokenCount++ },
            onRoundAwaiting = {},
            persist = { _, _, _, _, _, _, _ -> },
            startedAt = 0L,
            hooks = registry.stepHookBusFor("s-rb", "a1", "r-rb"),
            includeDefaultRecoveryHooks = false,
            includeOverflowRecoveryHook = false,
        )

        val step = ports.request(2, listOf(PromptMessage("user", listOf("hi"))), keepTailMessages = 0)
        assertEquals("clean-answer", step.text)
        // 验证：第 1 次失败时 sawContent=true，第 2 次重试前已复位所以第 2 次失败时 sawContent=false
        assertEquals(listOf(true, false), sawContentHistory)
        // 验证：重试前清空了第 1 次的半截残字，且保留本步之前的已有 part（prev_tool）
        assertEquals(2, parts.size)
        assertEquals(preexistingTool, parts[0])
        assertEquals("clean-answer", (parts[1] as ChatMessagePart.Text).content)
        assertFalse(parts.any { it is ChatMessagePart.Thinking }, "第 1 次失败的半截思考不得残留")
        // 验证：streamStarted 在重试时复位，因此第 1 次和第 3 次均正确触发 onFirstToken
        assertEquals(2, firstTokenCount)
        assertTrue(deltaSnapshots.any { it == listOf(preexistingTool) }, "回滚快照必须同步广播给订阅方")
    }

    @Test
    fun `model-switch compaction is preserved across transient 503 retry without sending uncompacted prompt`() = runTest {
        val observedMessageCounts = mutableListOf<Int>()
        var compactCalls = 0
        val shrinkingPolicy = object : StepCompactionPolicy {
            override suspend fun compactOnModelSwitch(input: StepCompactionInput): List<PromptMessage> {
                compactCalls++
                return input.messages.takeLast(2)
            }

            override suspend fun compactBeforeNextStep(input: StepCompactionInput): List<PromptMessage> = input.messages
        }
        var backupAttempts = 0
        val repo = object : ChatStreamRepository {
            override fun stream(request: ChatStreamRequest): Flow<ChatStreamEvent> = flow {
                observedMessageCounts += request.messages.size
                if (request.modelId == primaryModel.wireId) {
                    emit(ChatStreamEvent.TextDelta("step1"))
                    emit(ChatStreamEvent.Done(TokenUsage(10, 5)))
                } else {
                    backupAttempts++
                    if (backupAttempts == 1) {
                        // 换到小窗口模型后的第 1 次尝试遭遇瞬态 503
                        emit(ChatStreamEvent.Failed("service unavailable", statusCode = 503))
                    } else {
                        emit(ChatStreamEvent.TextDelta("step2-ok"))
                        emit(ChatStreamEvent.Done(TokenUsage(4, 3)))
                    }
                }
            }
        }
        var currentTurn = ResolvedTurn(primaryModel, providerNoPassback, null, emptyList())
        val ports = ChatAgentPorts(
            assistant = assistant,
            identity = TurnIdentity(sessionId = "s-comp-retry", assistantId = "a1", runId = "r-comp-retry"),
            resolveTurn = { currentTurn },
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
            hooks = TurnPipelineRegistry().apply {
                registerStepHook(
                    id = "test.zero_delay_transient",
                    hook = object : AgentHook {
                        override suspend fun onRequestError(context: RequestErrorContext): RequestErrorDecision {
                            val code = (context.error as? LlmRetryPolicy.LlmRequestFailed)?.statusCode
                            return if (code == 503 && context.attempt <= 2) {
                                RequestErrorDecision.Retry(delayMs = 0L, reason = "503", consumeTransientAttempt = true)
                            } else {
                                RequestErrorDecision.Propagate
                            }
                        }
                    },
                    priority = 200,
                )
            }.stepHookBusFor("s-comp-retry", "a1", "r-comp-retry"),
            includeDefaultRecoveryHooks = false,
            includeOverflowRecoveryHook = false,
            compactionPolicy = shrinkingPolicy,
        )

        val fourMessages = listOf(
            PromptMessage("system", listOf("sys")),
            PromptMessage("user", listOf("old-1")),
            PromptMessage("assistant", listOf("old-2")),
            PromptMessage("user", listOf("latest")),
        )
        // Step 1：主模型（128K）建立 lastModelId = m-primary
        ports.request(1, fourMessages, keepTailMessages = 1)
        // Step 2：切到小窗口模型（16K），先预压缩 4 -> 2 条，第 1 次 503 后重试第 2 次必须继续发压缩后的 2 条
        currentTurn = ResolvedTurn(backupModel, providerWithPassback, null, emptyList())
        val step2 = ports.request(2, fourMessages, keepTailMessages = 1)

        assertEquals("step2-ok", step2.text)
        assertEquals(1, compactCalls, "换模预压缩只执行一次且产物在重试间保留")
        assertEquals(listOf(4, 2, 2), observedMessageCounts, "503 重试第 2 次必须继续发送已压缩的 2 条消息，绝不可退回未压缩的 4 条")
        assertEquals(2, step2.rewritten?.size, "最终返回值必须携带压缩后的重写历史")
    }
}
