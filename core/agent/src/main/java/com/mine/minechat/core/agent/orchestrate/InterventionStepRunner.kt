package com.mine.minechat.core.agent.orchestrate

import com.mine.minechat.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.minechat.core.domain.repository.*
import com.mine.minechat.core.domain.task.agent.*
import com.mine.minechat.core.domain.tool.*
import com.mine.minechat.core.model.*
import com.mine.minechat.core.session.SessionRecorder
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
) {
    suspend fun run(runId: String, phase: RunPhase, step: InterventionStep, identity: TurnIdentity, assistant: Assistant,
        host: SessionConfig, history: List<ChatMessage>, input: List<ChatMessagePart>): List<ChatMessagePart> {
        val config = host.copy(presetId = step.presetId.ifBlank { host.presetId }, chatModelId = step.modelId.ifBlank { host.chatModelId })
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
        reveals.reveal(scopeId, reveals.revealed(identity.toolScopeId ?: identity.sessionId))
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
        val completed = mutableSetOf<String>()
        val attachments = mutableListOf<ChatMessagePart>()
        suspend fun toolsForRound(round: Int): List<Tool> {
            val offers = declarations.resolve(identity, config.localTools, model, provider, config = config, selectedNames = step.toolNames)
            val names = offers.mapTo(mutableSetOf()) { it.name }
            val missing = step.requiredTools - completed - names
            require(missing.isEmpty()) { "必用工具当前不可用：${missing.joinToString()}" }
            val scope = identity.copy(offeredToolNames = names, toolRound = round,
                comfyOffers = offers.mapNotNull { def -> def.comfyOffer?.let { def.name to it } }.toMap())
            return offers.map { offer ->
                object : Tool {
                    override val definition = offer
                    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
                        val result = dispatcher.dispatch(offer.name, arguments, scope, call.callId)
                        check(!result.isError) { "${offer.name}：${result.text}" }
                        completed += offer.name
                        used(offer.name)
                        attachments += result.images.map { ChatMessagePart.Image(it) }
                        attachments += result.deliverables
                        return result
                    }
                }
            }
        }
        val tools = toolsForRound(1)
        val names = tools.mapTo(mutableSetOf()) { it.definition.name }
        val parts = input.forInterventionModel(model)
        val userInput = if (step.instruction.isBlank()) parts else parts + ChatMessagePart.Text("\n本步骤任务：${step.instruction}")
        val toolRequirement = if (step.requiredTools.isEmpty()) "" else "必须成功调用：${step.requiredTools.joinToString()}"
        val seed = assembler.assemble(assistant, config, model.wireId, history,
            userInput, identity.sessionId, provider.thinkingPassback, systemPromptOverride = toolRequirement,
            toolNames = names, workspace = identity.workspace, requireSelectedPreset = step.presetId.isNotEmpty()).messages
        val outcome = TaskAgentRunner(streams).run(TaskAgentSpec(seed, model, provider, tools,
            maxSteps = if (tools.isEmpty()) 1 else 32, toolIdentity = identity,
            toolsForStep = { round -> if (round == 1) tools else toolsForRound(round) }))
        val result = when (outcome) {
            is TaskAgentOutcome.Success -> outcome.result.text
            is TaskAgentOutcome.Failed -> error(outcome.reason)
            is TaskAgentOutcome.StepsExhausted -> error("超过步骤内模型请求次数")
        }
        check(completed.containsAll(step.requiredTools)) { "未成功调用必用工具：${(step.requiredTools - completed).joinToString()}" }
        return buildList {
            if (result.isNotBlank()) add(ChatMessagePart.Text(result))
            addAll(attachments.distinct())
        }.also { check(it.isNotEmpty()) { "步骤未产生结果" } }
    }
}
