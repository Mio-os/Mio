package com.mine.mio.core.agent.orchestrate

import com.mine.mio.core.domain.chat.ChainWindow
import com.mine.mio.core.domain.lifecycle.HookExecutionMode
import com.mine.mio.core.domain.lifecycle.TurnCommittedContext
import com.mine.mio.core.domain.lifecycle.TurnLifecycleHook
import com.mine.mio.core.domain.memory.MemoryExtractionPort
import com.mine.mio.core.domain.observability.FlowTelemetryHub
import com.mine.mio.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.ChatStreamRepository
import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.ToolDescriptionRepository
import com.mine.mio.core.domain.session.AgentConfigResolver
import com.mine.mio.core.domain.task.agent.TaskAgentOutcome
import com.mine.mio.core.domain.task.agent.TaskAgentRunner
import com.mine.mio.core.domain.task.agent.TaskAgentSpec
import com.mine.mio.core.domain.tool.MEMORY_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.domain.tool.ToolDeclarations
import com.mine.mio.core.domain.tool.ToolDispatcher
import com.mine.mio.core.domain.tool.ToolRevealRegistry
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.MEMORY_PRESET_ID
import com.mine.mio.core.model.RunContext
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.SessionType
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.observability.FlowModules
import com.mine.mio.core.model.observability.FlowPhase
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import com.mine.mio.core.domain.coroutines.runSuspendCatching

// 记忆轮后后台提取钩子（借鉴 ZCode extraction.ts，同时严守 Mio「预设是唯一提示词来源」原则）：
// 1. 挂在 TurnPipelineRegistry 的 BACKGROUND 提交后插槽，彻底脱离 core:automation。
// 2. 按会话维护单游标（MemoryExtractionPort）与同会话合并防抖，避免并发重提。
// 3. 跳过非人类主会话轮、本轮已主动写记忆、过短闲聊；提取提示词完全由绑定预设承载（默认 builtin_memory）。
// 4. 在独立受限批次内仅暴露记忆工具，不创建多余子会话、不污染聊天列表。
class MemoryExtractionTurnHook(
    private val sessions: SessionRepository,
    private val assistants: AssistantRepository,
    private val messages: MessageRepository,
    private val models: ModelRepository,
    private val providers: ProviderRepository,
    private val presets: PresetRepository,
    private val streams: ChatStreamRepository,
    private val assembler: ChatPromptAssembler,
    private val catalog: Lazy<ToolCatalog>,
    private val dispatcher: Lazy<ToolDispatcher>,
    private val descriptions: ToolDescriptionRepository,
    private val servers: McpServerRepository,
    private val reveals: ToolRevealRegistry,
    private val memoryPort: MemoryExtractionPort,
    private val hooksProvider: (sessionId: String?, assistantId: String?, runId: String?) -> com.mine.mio.core.domain.tool.AgentHookBus = { _, _, _ ->
        com.mine.mio.core.domain.tool.AgentHookBus.EMPTY
    },
    private val flowHub: FlowTelemetryHub = FlowTelemetryHub.shared,
) : TurnLifecycleHook {

    override val id: String = HOOK_ID
    override val priority: Int = 80
    override val committedExecutionMode: HookExecutionMode = HookExecutionMode.BACKGROUND

    private val declarations by lazy { ToolDeclarations(catalog.value, dispatcher.value, descriptions, servers, reveals) }
    private val queueLock = Any()
    private val activeSessions = mutableSetOf<String>()
    private val pendingReplies = mutableMapOf<String, String>()

    override suspend fun onTurnCommittedAsync(context: TurnCommittedContext) {
        if (!context.context.capabilities(context.source).allowMemoryExtraction) {
            return
        }
        val sessionId = context.sessionId
        // 本轮模型已直接调用记忆写工具：直接前推游标，跳过重复提取。
        if (context.parts.any { it is ChatMessagePart.Tool && it.name in MEMORY_WRITE_TOOLS }) {
            runSuspendCatching { memoryPort.setCursor(sessionId, context.replyId) }
            return
        }
        val shouldStart = synchronized(queueLock) {
            pendingReplies[sessionId] = context.replyId
            activeSessions.add(sessionId)
        }
        if (!shouldStart) return
        try {
            while (true) {
                val targetReplyId = synchronized(queueLock) {
                    val next = pendingReplies.remove(sessionId)
                    if (next == null) activeSessions.remove(sessionId)
                    next
                } ?: break
                extractSession(sessionId, targetReplyId)
            }
        } catch (e: CancellationException) {
            synchronized(queueLock) { activeSessions.remove(sessionId) }
            throw e
        } catch (t: Throwable) {
            synchronized(queueLock) { activeSessions.remove(sessionId) }
            MineLog.w("MemoryExtractionHook", "记忆后台提取失败 session=$sessionId", t)
        }
    }

    private suspend fun extractSession(sessionId: String, replyId: String) {
        val session = sessions.getById(sessionId)?.takeIf { it.sessionType == SessionType.MAIN } ?: return
        val assistant = assistants.getById(session.assistantId) ?: return
        val config = AgentConfigResolver.forSession(session)
        if (!config.memoryAutoExtract) return

        val presetId = config.memoryExtractPresetId.ifBlank { MEMORY_PRESET_ID }
        // 预设是唯一提示词来源：预设缺失时静默跳过，绝不在代码中硬编码兜底提示词。
        if (presets.getById(presetId) == null) return

        val modelId = config.memoryExtractModelId.ifBlank { config.chatModelId }
        if (modelId.isBlank()) return
        val model = models.getById(modelId) ?: return
        val provider = providers.getById(model.providerId)?.takeIf { it.enabled } ?: return

        val branch = messages.automationBranch(sessionId, replyId).ifEmpty { messages.getTimeline(sessionId).messages }
        val completed = ChainWindow.completedUserTurns(branch)
        if (completed.isEmpty()) return

        val cursor = memoryPort.getCursor(sessionId)
        val incremental = if (cursor == null) {
            completed
        } else {
            val idx = completed.indexOfLast { it.id == cursor }
            if (idx >= 0) completed.drop(idx + 1) else completed
        }
        val forgotten = memoryPort.forgottenSources(sessionId)
        val window = filterOutForgotten(incremental, forgotten)
        val latestBoundaryId = completed.lastOrNull()?.id ?: replyId
        if (window.isEmpty()) {
            memoryPort.setCursor(sessionId, latestBoundaryId)
            return
        }
        val userChars = window
            .filter { it.role == ChatRole.User }
            .flatMap { it.parts }
            .filterIsInstance<ChatMessagePart.Text>()
            .sumOf { it.content.count { ch -> !ch.isWhitespace() } }
        if (userChars < MIN_USER_CHARS) {
            memoryPort.setCursor(sessionId, latestBoundaryId)
            return
        }

        val extractConfig = AgentConfigResolver.forDelegation(config, modelId).copy(
            presetId = presetId,
            localTools = listOf(MEMORY_TOOL_ID),
            regexEnabled = false,
        )
        val batchId = UUID.randomUUID().toString()
        val toolScope = UUID.randomUUID().toString()
        val identity = TurnIdentity(
            sessionId = batchId,
            replyId = replyId,
            runSource = RunSource.MEMORY,
            rootSessionId = sessionId,
            toolScopeId = toolScope,
            context = RunContext(overrideConfig = extractConfig, silentBackgroundJobs = true),
        )
        try {
            val definitions = declarations.resolve(identity, listOf(MEMORY_TOOL_ID), model, provider, config = extractConfig)
            val offeredNames = definitions.mapTo(hashSetOf()) { it.name }
            val dispatchScope = identity.copy(offeredToolNames = offeredNames)
            val tools = definitions.map { offer ->
                object : Tool {
                    override val definition = offer
                    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext) =
                        dispatcher.value.dispatch(offer.name, arguments, dispatchScope, call.callId)
                }
            }
            val prompt = assembler.assemble(
                assistant = assistant,
                sessionConfig = extractConfig,
                modelWireId = model.wireId,
                history = window,
                userInput = emptyList(),
                sessionId = sessionId,
                thinkingPassback = provider.thinkingPassback,
                toolNames = offeredNames,
                deferWorkspace = true,
            )
            if (prompt.messages.isEmpty()) return

            val outcome = flowHub.withFlow(
                from = FlowModules.MEMORY,
                to = FlowModules.STORAGE,
                label = "后台提炼长期记忆",
                sessionId = sessionId,
                runId = replyId,
                subTarget = "memory.extract",
            ) { handle ->
                val res = memoryPort.runBatch(
                    batchId = batchId,
                    sessionId = sessionId,
                    assistantId = assistant.id,
                    messages = window,
                    shouldCommit = { it is TaskAgentOutcome.Success },
                ) {
                    TaskAgentRunner(streams).run(
                        TaskAgentSpec(
                            seed = prompt.messages,
                            model = model,
                            provider = provider,
                            maxSteps = MAX_EXTRACTION_STEPS,
                            toolIdentity = dispatchScope,
                            toolsForStep = { tools },
                            hooks = hooksProvider(sessionId, assistant.id, null),
                        ),
                    )
                }
                handle.finish(
                    phase = if (res is TaskAgentOutcome.Success) FlowPhase.OK else FlowPhase.ERROR,
                    label = if (res is TaskAgentOutcome.Success) "记忆提炼完成" else "记忆提炼未落盘",
                )
                res
            }
            if (outcome is TaskAgentOutcome.Success) {
                memoryPort.setCursor(sessionId, latestBoundaryId)
            }
        } finally {
            reveals.clear(toolScope)
        }
    }

    private fun filterOutForgotten(
        messages: List<com.mine.mio.core.model.ChatMessage>,
        forgotten: Set<String>,
    ): List<com.mine.mio.core.model.ChatMessage> {
        if (forgotten.isEmpty()) return messages
        val out = ArrayList<com.mine.mio.core.model.ChatMessage>(messages.size)
        var skipReplies = false
        for (m in messages) {
            when (m.role) {
                ChatRole.User -> {
                    skipReplies = m.id in forgotten
                    if (!skipReplies) out += m
                }
                ChatRole.Assistant -> if (!skipReplies && m.id !in forgotten) out += m
            }
        }
        return out
    }

    companion object {
        const val HOOK_ID = "builtin.memory_extraction"
        private const val MAX_EXTRACTION_STEPS = 6
        private const val MIN_USER_CHARS = 4
        private val MEMORY_WRITE_TOOLS = setOf("memory_write", "memory_edit", "memory_delete")
    }
}
