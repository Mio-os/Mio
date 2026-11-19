package com.mine.minechat.core.automation.engine

import com.mine.minechat.core.domain.session.AgentConfigResolver
import com.mine.minechat.core.domain.tool.ToolDeclarations
import com.mine.minechat.core.domain.tool.ToolRevealRegistry
import com.mine.minechat.core.domain.repository.ToolDescriptionRepository
import com.mine.minechat.core.domain.repository.McpServerRepository
import com.mine.minechat.core.domain.automation.AutomationRoundsCounter
import com.mine.minechat.core.domain.automation.RoundAutomation
import com.mine.minechat.core.domain.automation.RoundAutomationResult
import com.mine.minechat.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.task.agent.TaskAgentOutcome
import com.mine.minechat.core.domain.task.agent.TaskAgentRunner
import com.mine.minechat.core.domain.task.agent.TaskAgentSpec
import com.mine.minechat.core.domain.tool.SCHEDULE_TOOL_ID
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.domain.tool.ToolDispatcher
import com.mine.minechat.core.domain.tool.TurnIdentity
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.AutomationPosition
import com.mine.minechat.core.model.AutomationRun
import com.mine.minechat.core.model.AutomationRunStatus
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.isSupportedSetup
import com.mine.minechat.core.model.AutomationTrigger
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.ExecutionKind
import com.mine.minechat.core.model.MessageSource
import com.mine.minechat.core.model.RunMode
import com.mine.minechat.core.model.RunSource
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.SessionType
import com.mine.minechat.core.model.appliesTo
import com.mine.minechat.core.model.log.MineLog
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject

internal class RoundAutomationEngine(
    private val tasks: AutomationRepository,
    private val messages: MessageRepository,
    private val sessions: SessionRepository,
    private val assistants: AssistantRepository,
    private val models: ModelRepository,
    private val providers: ProviderRepository,
    private val presets: PresetRepository,
    private val streams: ChatStreamRepository,
    private val assembler: Lazy<ChatPromptAssembler>,
    private val catalog: Lazy<ToolCatalog>,
    private val dispatcher: Lazy<ToolDispatcher>,
    private val children: AutomationChildEngine,
    private val memory: MemoryConsolidationRunner,
    private val pendingMemory: AutomationRoundsCounter,
    descriptions: ToolDescriptionRepository,
    servers: McpServerRepository,
    private val reveals: ToolRevealRegistry,
) : RoundAutomation {
    private val declarations by lazy { ToolDeclarations(catalog.value, dispatcher.value, descriptions, servers, reveals) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val afterRunning = ConcurrentHashMap.newKeySet<String>()

    override suspend fun before(
        identity: TurnIdentity,
        assistant: Assistant,
        config: SessionConfig,
        modelId: String,
        history: List<ChatMessage>,
        input: List<ChatMessagePart>,
    ): RoundAutomationResult {
        if (!identity.context.userInitiated || identity.replyId.isNullOrBlank() ||
            (identity.rootSessionId != null && identity.rootSessionId != identity.sessionId)
        ) return RoundAutomationResult()
        val rules = rules(identity.sessionId, assistant.id.orEmpty(), AutomationPosition.BEFORE_REPLY)
        if (rules.isEmpty() || sessions.getById(identity.sessionId)?.sessionType != SessionType.MAIN) return RoundAutomationResult()
        val pending = identity.userMessageId?.let { messages.automationUser(identity.sessionId, it) }
        val includesInput = pending != null && history.lastOrNull()?.id == pending.id || pending == null && input.isEmpty()
        val results = mutableListOf<RoundAutomationResult>()
        val deadline = System.nanoTime() + 20_000_000_000L
        for (task in rules) {
            val remaining = (deadline - System.nanoTime()) / 1_000_000
            if (remaining <= 0) break
            if (task.usesMemoryRunner()) {
                val threshold = task.roundThreshold() ?: continue
                if (pendingMemory.pendingTurns(identity.sessionId) >= threshold) {
                    withTimeoutOrNull(remaining) {
                        runMemory(task, identity.sessionId)
                    }
                }
                continue
            }
            if (!task.matchesRound(history, includesInput, pending)) continue
            results += runTask(task, identity, assistant, history, input, remaining.coerceAtMost(15_000))
        }
        return RoundAutomationResult(
            results.map { it.text }.filter { it.isNotBlank() }.joinToString("\n\n").take(12_000),
            results.flatMap { it.attachments }.distinct(),
            results.flatMap { it.modelImages }.distinct(),
        )
    }

    override fun after(sessionId: String, replyId: String, source: RunSource?, context: com.mine.minechat.core.model.RunContext, onAttached: suspend () -> Unit) {
        if (!context.userInitiated || !afterRunning.add(replyId)) return
        scope.launch {
            try {
                val session = sessions.getById(sessionId)?.takeIf { it.sessionType == SessionType.MAIN } ?: return@launch
                val config = session.config ?: return@launch
                if (config.runMode == RunMode.FLOW) return@launch
                val rules = rules(sessionId, session.assistantId, AutomationPosition.AFTER_REPLY)
                if (rules.isEmpty()) return@launch
                val assistant = assistants.getById(session.assistantId) ?: return@launch
                val history = messages.automationBranch(sessionId, replyId)
                if (history.isEmpty()) return@launch
                val prior = history.dropLast(1)
                val identity = TurnIdentity(sessionId, replyId, source, rootSessionId = sessionId, context = context)
                var attached = false
                for (task in rules.filter { it.matchesRound(prior, true) }) {
                    val result = runTask(task, identity, assistant, history, emptyList(), 125_000L)
                    val parts = listOfNotNull(result.text.takeIf { it.isNotBlank() }?.let { ChatMessagePart.Text(it) }) + result.attachments
                    if (parts.isNotEmpty() && messages.appendAutomationResult(sessionId, replyId, task.id, parts)) attached = true
                }
                if (attached) onAttached()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                MineLog.w("RoundAutomation", "保存回合自动化结果失败", error)
            } finally {
                afterRunning.remove(replyId)
            }
        }
    }

    private suspend fun rules(sessionId: String, assistantId: String, position: AutomationPosition) =
        tasks.tasks.first().filter {
            it.enabled && it.isSupportedSetup() && it.action.usesSchedule && it.position == position && it.runsInsideReply() &&
                it.appliesTo(sessionId, assistantId) && it.triggers.any { trigger -> trigger is AutomationTrigger.Rounds }
        }.sortedWith(compareBy<AutomationTask> {
            when (it.anchorType) { "SESSION" -> 0; "ASSISTANT" -> 1; else -> 2 }
        }.thenBy { it.createdAt }.thenBy { it.id })

    private suspend fun runMemory(task: AutomationTask, sessionId: String) {
        if (skipWithoutPreset(task, sessionId)) return
        tasks.recordRun(memory.execute(task, TriggerSource.ROUNDS, sessionId))
    }

    private suspend fun skipWithoutPreset(task: AutomationTask, sessionId: String): Boolean {
        if (task.presetId.isNotBlank() && presets.getById(task.presetId) != null) return false
        tasks.recordRun(AutomationRun(taskId = task.id, sessionId = sessionId, startedAt = System.currentTimeMillis(),
            status = AutomationRunStatus.SKIPPED, error = "任务范围缺少有效预设，可更新默认配置或绑定任务预设。"))
        return true
    }

    private suspend fun runTask(
        task: AutomationTask, identity: TurnIdentity, assistant: Assistant,
        history: List<ChatMessage>, input: List<ChatMessagePart>, timeoutMs: Long,
    ): RoundAutomationResult {
        if (skipWithoutPreset(task, identity.sessionId)) return RoundAutomationResult()
        val start = System.currentTimeMillis()
        var status = AutomationRunStatus.COMPLETED
        var error: String? = null
        val output = try {
            withTimeoutOrNull(timeoutMs) {
                if (task.execution == ExecutionKind.CHILD) {
                    val child = children.run(task, identity.sessionId, history.map { it.id }, input)
                    check(child.error == null && child.status == com.mine.minechat.core.domain.session.SessionTurnResult.Status.COMPLETED) {
                        child.error ?: "子代理未完成任务"
                    }
                    RoundAutomationResult(child.parts.filterIsInstance<ChatMessagePart.Text>().joinToString("\n") { it.content },
                        child.parts.filter { it is ChatMessagePart.Image || it is ChatMessagePart.Document || it is ChatMessagePart.Deliverable })
                } else {
                    runInTurn(task, identity, assistant, history, input)
                }
            } ?: error("自动化任务超时")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            status = AutomationRunStatus.FAILED
            error = failure.message ?: "自动化执行失败"
            RoundAutomationResult()
        }
        val end = System.currentTimeMillis()
        tasks.recordRun(AutomationRun(taskId = task.id, sessionId = identity.sessionId,
            startedAt = start, finishedAt = end, status = status, error = error, durationMs = end - start))
        return if (task.returnResult) output else RoundAutomationResult()
    }

    private suspend fun runInTurn(
        task: AutomationTask, identity: TurnIdentity, assistant: Assistant,
        history: List<ChatMessage>, input: List<ChatMessagePart>,
    ): RoundAutomationResult {
        val config = AgentConfigResolver.forAutomation(task).values
        val model = models.getById(config.chatModelId) ?: error("未配置可用的任务模型")
        val provider = providers.getById(model.providerId)?.takeIf { it.enabled } ?: error("任务模型的服务商不可用")
        val workspace = assembler.value.openWorkspace(identity.sessionId, config, temporary = true)
        val toolScope = java.util.UUID.randomUUID().toString()
        val taskIdentity = identity.copy(workspace = workspace, workspaceConfig = config,
            context = identity.context.copy(overrideConfig = config, automationTaskId = task.id), toolScopeId = toolScope)
        try {
            return runConfigured(task, taskIdentity, assistant, config, model, provider, history, input)
        } finally {
            reveals.clear(toolScope)
        }
    }

    private suspend fun runConfigured(
        task: AutomationTask, identity: TurnIdentity, assistant: Assistant, config: SessionConfig,
        model: com.mine.minechat.core.model.ModelInfo, provider: com.mine.minechat.core.model.Provider,
        history: List<ChatMessage>, input: List<ChatMessagePart>,
    ): RoundAutomationResult {
        suspend fun offers() = declarations.resolve(identity, config.localTools, model, provider,
            excludedGroups = setOf(SCHEDULE_TOOL_ID), config = config)

        fun dispatchable(definitions: List<com.mine.minechat.core.model.ToolDefinition>): List<Tool> {
            val scope = identity.copy(offeredToolNames = definitions.mapTo(hashSetOf()) { it.name })
            return definitions.map { offer ->
                object : Tool {
                    override val definition = offer
                    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext) =
                        dispatcher.value.dispatch(offer.name, arguments, scope, call.callId)
                }
            }
        }

        val first = offers()
        val prompt = assembler.value.assemble(
            assistant, config, model.wireId, history, input, sessionId = identity.sessionId,
            thinkingPassback = provider.thinkingPassback, toolNames = first.mapTo(hashSetOf()) { it.name },
            workspace = identity.workspace, deferWorkspace = true,
        )
        val media = mutableListOf<ChatMessagePart>()
        val returnedText = mutableListOf<String>()
        val modelImages = mutableListOf<String>()
        val outcome = TaskAgentRunner(streams).run(TaskAgentSpec(
            seed = prompt.messages, model = model, provider = provider, maxSteps = 8,
            toolIdentity = identity,
            toolsForStep = { step -> dispatchable(if (step == 1) first else offers()) },
            prepareMessages = { messages, names ->
                check(identity.workspace?.files?.isCurrent() != false) { "工作区已变更，请重新发起任务。" }
                prompt.workspacePrompt?.render(messages, names, com.mine.minechat.core.domain.task.TaskModelResolver.chatWindowTokens(model))
                    ?: messages
            },
            onToolResult = { result ->
                if (!result.isError && task.returnResult) {
                    media.addAll(result.images.map { ChatMessagePart.Image(it) })
                    media.addAll(result.deliverables)
                    modelImages.addAll(result.modelImages)
                    if (result.images.isEmpty() && result.deliverables.isEmpty() && result.text.isNotBlank()) {
                        returnedText.add(result.text.take(4_000))
                    }
                }
            },
        ))
        return when (outcome) {
            is TaskAgentOutcome.Success -> RoundAutomationResult(
                if (task.position == AutomationPosition.BEFORE_REPLY) {
                    (listOf(outcome.result.text) + returnedText).filter { it.isNotBlank() }.joinToString("\n\n").take(12_000)
                } else outcome.result.text.take(12_000), media.distinct(), modelImages.distinct(),
            )
            is TaskAgentOutcome.StepsExhausted -> if (media.isNotEmpty()) RoundAutomationResult(attachments = media.distinct())
                else error("达到自动化工具步数上限")
            is TaskAgentOutcome.Failed -> error(outcome.reason)
        }
    }
}

internal fun AutomationTask.matchesRound(
    history: List<ChatMessage>, includesInput: Boolean, pending: ChatMessage? = null,
): Boolean {
    val trigger = roundThreshold() ?: return false
    val before = if (includesInput && history.lastOrNull()?.role == ChatRole.User) history.dropLast(1) else history
    val input = if (includesInput) history.lastOrNull() ?: return false else pending
    if (input != null && (input.role != ChatRole.User || input.source != MessageSource.USER || input.createdAt < createdAt)) return false
    val completed = before.asSequence().filter { it.role == ChatRole.Assistant && it.finishedAt != null }.mapNotNull { it.parentId }.toSet()
    val round = before.count { it.role == ChatRole.User && it.source == MessageSource.USER && it.createdAt >= createdAt && it.id in completed } + 1
    return trigger > 0 && round % trigger == 0
}
