package com.mine.mio.core.agent.orchestrate

import com.mine.mio.core.domain.repository.*
import com.mine.mio.core.domain.task.agent.*
import com.mine.mio.core.domain.tool.*
import com.mine.mio.core.model.*
import com.mine.mio.core.session.SessionRecorder
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*

internal class InterventionActions(
    private val models: ModelRepository,
    private val providers: ProviderRepository,
    private val streams: ChatStreamRepository,
    private val catalog: ToolCatalog,
    private val dispatcher: ToolDispatcher,
    private val servers: McpServerRepository,
    private val reveals: ToolRevealRegistry,
    private val recorder: SessionRecorder,
) {
    suspend fun execute(
        runId: String?, binding: RunActionBinding, input: JsonObject, identity: TurnIdentity, config: SessionConfig,
    ): ActionValue {
        fun record(status: String, detail: String? = null) = recorder.custom(identity.sessionId, "intervention/action", buildJsonObject {
            put("runId", runId ?: identity.replyId.orEmpty()); put("action", binding.action)
            put("output", binding.output); put("status", status)
            detail?.let { put("reason", it) }
        })
        record("started")
        try {
            val value = if (binding.action == "model") {
                val model = requireNotNull(models.getById(config.chatModelId)) { "未选择有效模型" }
                val provider = requireNotNull(providers.getById(model.providerId)) { "模型渠道不可用" }
                val prompt = (input["prompt"] as? JsonPrimitive)?.content
                val material = if (prompt == null) input else JsonObject(input - "prompt")
                val texts = listOfNotNull(prompt, material.takeIf { it.isNotEmpty() }?.toString())
                require(texts.isNotEmpty()) { "模型动作需要提示词或材料" }
                val outcome = TaskAgentRunner(streams).run(TaskAgentSpec(listOf(PromptMessage("user", texts)), model, provider))
                val result = when (outcome) {
                    is TaskAgentOutcome.Success -> outcome.result.text
                    is TaskAgentOutcome.Failed -> error(outcome.reason)
                    is TaskAgentOutcome.StepsExhausted -> error("模型动作未完成")
                }
                ActionValue.parts(listOf(ChatMessagePart.Text(result)))
            } else {
                val revealed = reveals.revealed(identity.toolScopeId ?: identity.sessionId)
                val serverIds = if (revealed.isNotEmpty()) servers.servers.first().filter { it.enabled }.map { it.id } else emptyList()
                val tools = residentToolsWithRevealed(catalog.poolTools(serverIds), config.localTools, revealed)
                val offers = tools.map { it.definitionFor(config) }.filter { modelVisibleTool(it, identity) }
                val names = dispatcher.filterOffers(identity, offers).map { it.name }.toSet()
                require(binding.action in names) { "本轮未启用工具：${binding.action}" }
                ActionValue.tool(dispatcher.dispatch(binding.action, input, identity.copy(offeredToolNames = names)))
            }
            record("completed")
            return value
        } catch (failure: Exception) {
            record(if (failure is kotlinx.coroutines.CancellationException) "cancelled" else "failed", failure.message)
            throw failure
        }
    }
}
