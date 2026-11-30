package com.mine.mio.core.agent.orchestrate

import com.mine.mio.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.mio.core.domain.repository.*
import com.mine.mio.core.domain.task.agent.*
import com.mine.mio.core.domain.tool.*
import com.mine.mio.core.model.*
import com.mine.mio.core.session.SessionRecorder
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

internal class InterventionStepRunner(
    private val models: ModelRepository,
    private val providers: ProviderRepository,
    private val streams: ChatStreamRepository,
    private val declarations: ToolDeclarations,
    private val dispatcher: ToolDispatcher,
    private val reveals: ToolRevealRegistry,
    private val assembler: ChatPromptAssembler,
    private val recorder: SessionRecorder,
    private val store: InterventionStepStore?,
    private val hooksProvider: (sessionId: String?, assistantId: String?, runId: String?) -> AgentHookBus = { _, _, _ -> AgentHookBus.EMPTY },
) {
    suspend fun run(runId: String, phase: RunPhase, step: InterventionStep, identity: TurnIdentity, assistant: Assistant,
        host: SessionConfig, history: List<ChatMessage>, input: List<ChatMessagePart>): List<ChatMessagePart> {
        val config = host.copy(localTools = step.toolGroups ?: host.localTools,
            presetId = step.presetId.ifBlank { host.presetId }, chatModelId = step.modelId.ifBlank { host.chatModelId })
        fun record(status: String, parts: List<ChatMessagePart> = emptyList(), detail: String? = null) {
            recorder.custom(identity.sessionId, "intervention/step", buildJsonObject {
                put("runId", runId); put("phase", phase.name); put("stepId", step.id); put("task", step.instruction); put("status", status)
                put("presetId", config.presetId); put("modelId", config.chatModelId); put("context", step.context.name)
                put("historyMessages", history.size)
                put("attachments", Json.encodeToJsonElement(parts.filter { it.isInterventionAttachment() }))
                detail?.let { put("detail", it) }
            })
        }
        val scopeId = "$runId/intervention/${step.id}"
        if (step.toolGroups == null && step.toolNames == null) {
            reveals.reveal(scopeId, reveals.revealed(identity.toolScopeId ?: identity.sessionId))
        }
        record("started")
        try {
            val scoped = identity.copy(toolScopeId = scopeId, workspaceConfig = config, acceptsRequiredReceipts = false)
            suspend fun work() = execute(step, scoped, assistant, config, history, input) { tool ->
                record("tool", detail = tool)
            }
            val parts = store?.once(identity.sessionId, runId, step.id, ::work) ?: work()
            record("completed", parts)
            return parts
        } catch (e: CancellationException) {
            record("cancelled")
            throw e
        } catch (e: Exception) {
            record("failed", detail = e.message)
            val label = step.instruction.takeIf { it.isNotBlank() }?.take(36)?.let { "步骤「$it」" }
                ?: if (phase == RunPhase.BEFORE_MAIN) "前置步骤" else "后置步骤"
            throw IllegalStateException("${label}失败：${e.message}", e)
        } finally {
            reveals.clear(scopeId)
        }
    }

    private suspend fun execute(step: InterventionStep, identity: TurnIdentity, assistant: Assistant, config: SessionConfig,
        history: List<ChatMessage>, input: List<ChatMessagePart>, used: (String) -> Unit): List<ChatMessagePart> {
        val model = requireNotNull(models.getById(config.chatModelId)) { "请选择可用的聊天模型" }
        val provider = requireNotNull(providers.getById(model.providerId)) { "模型渠道不可用" }
        val attachments = mutableListOf<ChatMessagePart>()
        suspend fun toolsForRound(round: Int): List<Tool> {
            val resolved = declarations.resolveWithOffers(identity, config.localTools, model, provider, config = config, selectedNames = step.toolNames)
            val offers = resolved.definitions
            val names = offers.mapTo(mutableSetOf()) { it.name }
            val scope = identity.copy(offeredToolNames = names, toolRound = round, comfyOffers = resolved.comfyOffers)
            return offers.map { offer ->
                object : Tool {
                    override val definition = offer
                    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
                        val result = dispatcher.dispatch(offer.name, arguments, scope, call.callId)
                        // 工具错误一律回传模型自纠重试，禁止在步骤内直接抛错中止 Agent 循环（只有模型请求失败或取消才停止）。
                        used(offer.name)
                        if (!result.isError) {
                            attachments += result.images.map { ChatMessagePart.Image(it) }
                            attachments += result.deliverables
                        }
                        return result
                    }
                }
            }
        }
        val tools = toolsForRound(1)
        val names = tools.mapTo(mutableSetOf()) { it.definition.name }
        val parts = input.forInterventionModel(model)
        val userInput = if (step.instruction.isBlank()) parts else parts + ChatMessagePart.Text("\n本步骤任务：${step.instruction}")
        val seed = assembler.assemble(assistant, config, model.wireId, history,
            userInput, identity.sessionId, provider.thinkingPassback,
            toolNames = names, workspace = identity.workspace, requireSelectedPreset = step.presetId.isNotEmpty()).messages
        val outcome = TaskAgentRunner(streams).run(TaskAgentSpec(seed, model, provider, tools,
            maxSteps = if (tools.isEmpty()) 1 else 32, toolIdentity = identity,
            toolsForStep = { round -> if (round == 1) tools else toolsForRound(round) },
            hooks = hooksProvider(identity.sessionId, assistant.id, identity.runId)))
        val result = when (outcome) {
            is TaskAgentOutcome.Success -> outcome.result.text
            is TaskAgentOutcome.Failed -> error(outcome.reason)
            is TaskAgentOutcome.StepsExhausted -> error("超过步骤内模型请求次数")
        }
        return buildList {
            if (result.isNotBlank()) add(ChatMessagePart.Text(result))
            addAll(attachments.distinct())
        }.also { check(it.isNotEmpty()) { "步骤未产生结果" } }
    }
}
