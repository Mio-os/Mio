package com.mine.mio.core.runtime

import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.AgentCommands
import com.mine.mio.core.domain.session.BudgetOutcome
import com.mine.mio.core.domain.tool.PluginAgentCompactResult
import com.mine.mio.core.domain.tool.PluginAgentRegenerateResult
import com.mine.mio.core.domain.tool.PluginAgentSendInput
import com.mine.mio.core.domain.tool.PluginAgentSendResult
import com.mine.mio.core.domain.tool.PluginAgentStatus
import com.mine.mio.core.domain.tool.PluginAgentSteerInput
import com.mine.mio.core.domain.tool.PluginAgentSteerResult
import com.mine.mio.core.domain.tool.PluginAppendMessageInput
import com.mine.mio.core.domain.tool.PluginAssistantConfigSummary
import com.mine.mio.core.domain.tool.PluginAssistantSummary
import com.mine.mio.core.domain.tool.PluginCreateAssistantInput
import com.mine.mio.core.domain.tool.PluginCreateSessionInput
import com.mine.mio.core.domain.tool.PluginConfigAndProviderApi
import com.mine.mio.core.domain.tool.PluginHostApi
import com.mine.mio.core.domain.tool.PluginHostExtendedApi
import com.mine.mio.core.domain.tool.PluginMediaApi
import com.mine.mio.core.domain.tool.PluginSystemApi
import com.mine.mio.core.domain.tool.PluginVoiceApi
import com.mine.mio.core.domain.tool.PluginWorkspaceApi
import com.mine.mio.core.domain.tool.PluginMessageSummary
import com.mine.mio.core.domain.tool.PluginModelSummary
import com.mine.mio.core.domain.tool.PluginSessionSummary
import com.mine.mio.core.domain.tool.PluginUpdateAssistantInput
import com.mine.mio.core.domain.tool.PluginUpdateSessionInput
import com.mine.mio.core.domain.tool.userRunContext
import com.mine.mio.core.kernel.RunId
import com.mine.mio.core.kernel.SessionMode
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.MessageSource
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import java.util.UUID

// Mio 内部宿主 API 实现（core:runtime）：
// 统一封装 core:domain 仓库与 AgentRuntime，向外部插件提供干净、脱敏、无 UI 依赖的标准能力。
class PluginHostApiImpl(
    private val sessions: SessionRepository,
    private val assistants: AssistantRepository,
    private val messages: MessageRepository,
    private val models: ModelRepository,
    private val runtime: AgentRuntime,
    private val fallbackModelId: () -> String? = { null },
    private val onRunSubmitted: (runId: String, sessionId: String, pluginId: String) -> Unit = { _, _, _ -> },
    private val onRunSubmitFailed: (runId: String, sessionId: String) -> Unit = { _, _ -> },
    private val onSessionCreated: (sessionId: String, assistantId: String?) -> Unit = { _, _ -> },
    private val onSessionUpdated: (sessionId: String, assistantId: String?) -> Unit = { _, _ -> },
    private val onSessionDeleted: (sessionId: String) -> Unit = {},
    private val deleteSessionCascade: (suspend (String) -> Unit)? = null,
    private val deleteAssistantCascade: (suspend (String) -> Unit)? = null,
    override val extended: PluginHostExtendedApi? = null,
    override val media: PluginMediaApi? = null,
    override val voice: PluginVoiceApi? = null,
    override val workspace: PluginWorkspaceApi? = null,
    override val configAndProviders: PluginConfigAndProviderApi? = null,
    override val system: PluginSystemApi? = null,
    private val llmAndTaskRunner: PluginLlmAndTaskRunner? = null,
    private val agentCommandsProvider: () -> AgentCommands? = { null },
) : PluginHostApi {

    private val configJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    override fun log(pluginId: String, level: String, message: String) {
        val tag = "Plugin:$pluginId"
        when (level.lowercase()) {
            "error" -> MineLog.e(tag, message)
            else -> MineLog.w(tag, message)
        }
    }

    override suspend fun listSessions(assistantId: String?, limit: Int): List<PluginSessionSummary> {
        val all = if (assistantId.isNullOrBlank()) {
            sessions.observeMainSessions().first()
        } else {
            sessions.observeByAssistant(assistantId).first()
        }
        return all.take(limit.coerceIn(1, 200)).map(::toSessionSummary)
    }

    override suspend fun getSession(sessionId: String): PluginSessionSummary? =
        sessions.getById(sessionId)?.let(::toSessionSummary)

    override suspend fun getSessionConfig(sessionId: String): JsonObject? {
        val session = sessions.getById(sessionId) ?: return null
        val cfg = session.config ?: assistants.assistantConfig(session.assistantId)
        return configJson.encodeToJsonElement(SessionConfig.serializer(), cfg) as JsonObject
    }

    override suspend fun createSession(input: PluginCreateSessionInput): PluginSessionSummary {
        val assistantId = input.assistantId?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw IllegalArgumentException("未绑定助手，请先选择助手")
        val assistant = assistants.getById(assistantId)
            ?: throw IllegalArgumentException("指定的助手不存在：$assistantId")

        val baseConfig = assistants.assistantConfig(assistant.id)
        val resolvedModelId = input.modelId?.trim().orEmpty()
            .ifBlank { assistant.modelId.trim() }
            .ifBlank { baseConfig.chatModelId.trim() }
            .ifBlank { null }
        val now = System.currentTimeMillis()
        val created = sessions.createSession(
            ChatSession(UUID.randomUUID().toString(), input.title.trim().ifBlank { assistant.name.ifBlank { "新会话" } },
                assistant.id, resolvedModelId, createdAt = now, updatedAt = now),
        ) {
            if (resolvedModelId != null && baseConfig.chatModelId.isBlank()) baseConfig.copy(chatModelId = resolvedModelId) else baseConfig
        }
        onSessionCreated(created.id, created.assistantId)
        return toSessionSummary(created)
    }

    override suspend fun updateSession(sessionId: String, input: PluginUpdateSessionInput): PluginSessionSummary {
        val existing = sessions.getById(sessionId) ?: throw IllegalArgumentException("会话不存在：$sessionId")
        val nextTitle = input.title?.trim()?.takeIf { it.isNotEmpty() } ?: existing.title
        val rawModelId = input.modelId
        val nextModelId = if (rawModelId != null) rawModelId.trim().ifBlank { null } else existing.modelId
        val updated = existing.copy(title = nextTitle, modelId = nextModelId, updatedAt = System.currentTimeMillis())
        sessions.upsert(updated)
        if (rawModelId != null) {
            sessions.updateConfig(sessionId) { cfg ->
                (cfg ?: SessionConfig()).copy(chatModelId = nextModelId.orEmpty())
            }
        }
        onSessionUpdated(updated.id, updated.assistantId)
        return toSessionSummary(updated)
    }

    override suspend fun updateSessionConfig(sessionId: String, patch: JsonObject): JsonObject {
        val existing = sessions.getById(sessionId) ?: throw IllegalArgumentException("会话不存在：$sessionId")
        val current = existing.config ?: assistants.assistantConfig(existing.assistantId)
        val baseObj = configJson.encodeToJsonElement(SessionConfig.serializer(), current) as JsonObject
        val merged = JsonObject(baseObj + patch)
        val updated = try {
            configJson.decodeFromJsonElement(SessionConfig.serializer(), merged)
        } catch (e: Throwable) {
            throw IllegalArgumentException("SessionConfig 补丁字段非法：${e.message ?: "格式错误"}")
        }
        sessions.updateConfig(sessionId) { updated }
        if ("chatModelId" in patch) {
            val nextModel = updated.chatModelId.trim().ifBlank { null }
            sessions.upsert(existing.copy(modelId = nextModel, updatedAt = System.currentTimeMillis()))
        } else {
            sessions.touch(sessionId)
        }
        onSessionUpdated(sessionId, existing.assistantId)
        return configJson.encodeToJsonElement(SessionConfig.serializer(), updated) as JsonObject
    }

    override suspend fun deleteSession(sessionId: String): Boolean {
        if (sessions.getById(sessionId) == null) return false
        if (deleteSessionCascade != null) deleteSessionCascade.invoke(sessionId)
        else { runtime.kernel.cancelSession(sessionId); sessions.delete(sessionId) }
        onSessionDeleted(sessionId)
        return true
    }

    override suspend fun listAssistants(): List<PluginAssistantSummary> = assistants.assistantsNow().map(::toAssistantSummary)
    override suspend fun getAssistant(assistantId: String): PluginAssistantSummary? = assistants.getById(assistantId)?.let(::toAssistantSummary)
    override suspend fun getDefaultAssistant(): PluginAssistantSummary? = assistants.assistantsNow().firstOrNull()?.let(::toAssistantSummary)

    override suspend fun getAssistantConfig(assistantId: String): PluginAssistantConfigSummary? {
        if (assistants.getById(assistantId) == null) return null
        val cfg = assistants.assistantConfig(assistantId)
        return PluginAssistantConfigSummary(cfg.chatModelId, cfg.presetId, cfg.workenvId, cfg.knowledgeBaseId, cfg.localTools)
    }

    override suspend fun createAssistant(input: PluginCreateAssistantInput): PluginAssistantSummary {
        val name = input.name.trim()
        if (name.isBlank()) throw IllegalArgumentException("助手名称不能为空")
        val assistant = Assistant(UUID.randomUUID().toString(), name, "", input.modelId.trim(), input.description, presetId = input.presetId.trim())
        assistants.upsert(assistant)
        return toAssistantSummary(assistant)
    }

    override suspend fun updateAssistant(assistantId: String, input: PluginUpdateAssistantInput): PluginAssistantSummary {
        val existing = assistants.getById(assistantId) ?: throw IllegalArgumentException("助手不存在：$assistantId")
        val updated = existing.copy(
            name = input.name?.trim()?.takeIf { it.isNotEmpty() } ?: existing.name,
            description = input.description ?: existing.description,
            modelId = input.modelId?.trim() ?: existing.modelId,
            presetId = input.presetId?.trim() ?: existing.presetId,
        )
        assistants.upsert(updated)
        return toAssistantSummary(updated)
    }

    override suspend fun deleteAssistant(assistantId: String): Boolean {
        if (assistants.getById(assistantId) == null) return false
        val sessionIds = sessions.sessionIdsOfAssistant(assistantId)
        if (deleteAssistantCascade != null) {
            deleteAssistantCascade.invoke(assistantId)
        } else {
            val kernel = runtime.awaitReady()
            holdSessionTree(kernel, sessions, sessionIds.toSet()) { affected ->
                assistants.delete(assistantId)
                affected.forEach { sid -> if (sessions.getById(sid) == null) kernel.forget(sid) }
            }
        }
        sessionIds.forEach(onSessionDeleted)
        return true
    }

    override suspend fun listModels(): List<PluginModelSummary> =
        models.models.first().map(::toModelSummary)

    override suspend fun getDefaultModel(): PluginModelSummary? {
        val id = fallbackModelId()?.takeIf { it.isNotBlank() } ?: return null
        return models.getById(id)?.let(::toModelSummary)
    }

    override suspend fun listMessages(sessionId: String, limit: Int, role: String?): List<PluginMessageSummary> {
        val normalizedRole = role?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val timeline = messages.getTimeline(sessionId).messages
        val filtered = when (normalizedRole) {
            "user" -> timeline.filter { it.role == ChatRole.User }
            "assistant" -> timeline.filter { it.role == ChatRole.Assistant }
            else -> timeline
        }
        return filtered.takeLast(limit.coerceIn(1, 200)).map { toMessageSummary(sessionId, it) }
    }

    override suspend fun getMessage(sessionId: String, messageId: String): PluginMessageSummary? =
        messages.getTimeline(sessionId).messages.firstOrNull { it.id == messageId }
            ?.let { toMessageSummary(sessionId, it) }

    override suspend fun appendMessage(sessionId: String, input: PluginAppendMessageInput): PluginMessageSummary {
        if (sessions.getById(sessionId) == null) throw IllegalArgumentException("会话不存在：$sessionId")
        val parts = buildParts(input.text, input.images)
        if (parts.isEmpty()) throw IllegalArgumentException("消息内容不能为空")
        val timeline = messages.getTimeline(sessionId).messages
        val msgId = UUID.randomUUID().toString()
        val created = when (input.role.trim().lowercase()) {
            "assistant" -> {
                if (timeline.isEmpty()) throw IllegalStateException("空会话无法直接追加助手消息，请先有前置用户消息")
                messages.appendAssistant(sessionId = sessionId, id = msgId, parts = parts, modelId = null)
            }
            else -> messages.appendUser(
                sessionId = sessionId,
                id = msgId,
                parts = parts,
                source = MessageSource.EXTERNAL,
            )
        }
        sessions.touch(sessionId)
        return toMessageSummary(sessionId, created)
    }

    override suspend fun deleteMessage(sessionId: String, messageId: String): Boolean {
        val existing = messages.getTimeline(sessionId).messages.firstOrNull { it.id == messageId } ?: return false
        messages.delete(existing.id)
        return true
    }

    override suspend fun sendAgentMessage(
        pluginId: String,
        sessionId: String,
        input: PluginAgentSendInput,
    ): PluginAgentSendResult {
        val session = sessions.getById(sessionId) ?: throw IllegalArgumentException("会话不存在：$sessionId")
        if (session.assistantId.isBlank() || assistants.getById(session.assistantId) == null) {
            throw IllegalStateException("会话绑定的助手已不存在，无法回复")
        }
        val parts = buildParts(input.text, input.images)
        if (parts.isEmpty()) throw IllegalArgumentException("发送内容不能为空")
        val reserved = RunId(UUID.randomUUID().toString())
        onRunSubmitted(reserved.value, sessionId, pluginId)
        val runId = try {
            runtime.awaitReady().submit(
                TurnRequest.Send(
                    sessionId = sessionId,
                    input = parts,
                    source = RunSource.EXTERNAL,
                    context = sessions.userRunContext(sessionId).copy(
                        outputOrigin = com.mine.mio.core.model.RunOutputOrigin(pluginId, reserved.value),
                    ),
                ),
                reservedRun = reserved,
            )
        } catch (e: Throwable) {
            onRunSubmitFailed(reserved.value, sessionId)
            throw e
        }
        return PluginAgentSendResult(runId = runId.value, sessionId = sessionId)
    }

    override suspend fun stopAgent(sessionId: String): Boolean =
        runtime.kernel.cancelSession(sessionId) != null

    override suspend fun agentStatus(sessionId: String): PluginAgentStatus {
        val snap = runtime.kernel.observe(sessionId).value
        return PluginAgentStatus(
            running = snap.mode == SessionMode.RUNNING || snap.mode == SessionMode.STOPPING,
            runId = snap.activeRunId?.value,
        )
    }

    override suspend fun steerAgent(
        pluginId: String,
        sessionId: String,
        input: PluginAgentSteerInput,
    ): PluginAgentSteerResult {
        if (sessions.getById(sessionId) == null) throw IllegalArgumentException("会话不存在：$sessionId")
        val parts = buildParts(input.text, input.images)
        if (parts.isEmpty()) throw IllegalArgumentException("插话内容不能为空")
        val queued = runtime.awaitReady().enqueueUserInput(sessionId, parts)
        return PluginAgentSteerResult(queued = queued, sessionId = sessionId)
    }

    override suspend fun regenerateAgent(
        pluginId: String,
        sessionId: String,
        messageId: String?,
    ): PluginAgentRegenerateResult {
        if (sessions.getById(sessionId) == null) throw IllegalArgumentException("会话不存在：$sessionId")
        val commands = agentCommandsProvider() ?: throw UnsupportedOperationException("当前宿主未启用 mio.agent.regenerate")
        val timeline = messages.getTimeline(sessionId).messages
        val targetId = messageId?.trim()?.takeIf { it.isNotEmpty() }
            ?: timeline.lastOrNull { it.role == ChatRole.Assistant }?.id
            ?: throw IllegalStateException("会话中没有可重新生成的助手消息")
        val replyId = UUID.randomUUID().toString()
        val runId = commands.regenerate(sessionId, targetId, replyId)
        if (runId != null) onRunSubmitted(runId, sessionId, pluginId)
        return PluginAgentRegenerateResult(
            started = runId != null,
            runId = runId,
            sessionId = sessionId,
            targetMessageId = targetId,
        )
    }

    override suspend fun compactSession(sessionId: String): PluginAgentCompactResult {
        if (sessions.getById(sessionId) == null) throw IllegalArgumentException("会话不存在：$sessionId")
        val commands = agentCommandsProvider() ?: throw UnsupportedOperationException("当前宿主未启用 mio.agent.compact")
        return when (val outcome = commands.compress(sessionId)) {
            null -> PluginAgentCompactResult(compacted = false, sessionId = sessionId, reason = "会话正忙或不可压缩")
            is BudgetOutcome.Compressed -> {
                val summary = outcome.chain.asReversed()
                    .firstNotNullOfOrNull { msg -> msg.parts.filterIsInstance<ChatMessagePart.Summary>().firstOrNull()?.content }
                    .orEmpty()
                PluginAgentCompactResult(
                    compacted = true,
                    sessionId = sessionId,
                    summary = summary,
                    foldedCount = outcome.foldedCount,
                )
            }
            is BudgetOutcome.Pruned -> PluginAgentCompactResult(
                compacted = false,
                sessionId = sessionId,
                reason = "pruned:${outcome.prunedCalls}",
            )
            is BudgetOutcome.Skipped -> PluginAgentCompactResult(
                compacted = false,
                sessionId = sessionId,
                reason = outcome.reason?.name ?: "skipped",
            )
            is BudgetOutcome.Failed -> PluginAgentCompactResult(
                compacted = false,
                sessionId = sessionId,
                reason = outcome.reason ?: "压缩失败",
            )
        }
    }

    override suspend fun llmComplete(
        pluginId: String,
        input: com.mine.mio.core.domain.tool.PluginLlmCompleteInput,
    ): com.mine.mio.core.domain.tool.PluginLlmCompleteResult {
        val runner = llmAndTaskRunner ?: throw UnsupportedOperationException("当前宿主未启用 mio.llm.complete")
        return runner.llmComplete(pluginId, input)
    }

    override suspend fun runAgentTask(
        pluginId: String,
        input: com.mine.mio.core.domain.tool.PluginAgentTaskInput,
        allowToolInvoke: Boolean,
    ): com.mine.mio.core.domain.tool.PluginAgentTaskResult {
        val runner = llmAndTaskRunner ?: throw UnsupportedOperationException("当前宿主未启用 mio.agent.runTask")
        return runner.runAgentTask(pluginId, input, allowToolInvoke)
    }

    private fun buildParts(text: String, images: List<String>): List<ChatMessagePart> = buildList {
        if (text.isNotBlank()) add(ChatMessagePart.Text(text))
        images.forEach { if (it.isNotBlank()) add(ChatMessagePart.Image(it)) }
    }

    private fun toSessionSummary(s: ChatSession) = PluginSessionSummary(s.id, s.title, s.assistantId, s.modelId, s.pinned, s.createdAt, s.updatedAt)
    private fun toAssistantSummary(a: Assistant) = PluginAssistantSummary(a.id, a.name, a.description, a.modelId, a.presetId)
    private fun toModelSummary(m: ModelInfo) = PluginModelSummary(m.id, m.displayName, m.providerId, m.providerName, m.wireId)
    private fun toMessageSummary(sessionId: String, m: ChatMessage) = PluginMessageSummary(
        id = m.id, sessionId = sessionId, role = if (m.role == ChatRole.User) "user" else "assistant",
        text = m.parts.filterIsInstance<ChatMessagePart.Text>().joinToString("\n") { it.content },
        images = m.parts.filterIsInstance<ChatMessagePart.Image>().map { it.url }.filter { it.isNotBlank() },
        parts = m.parts.map(PluginMessagePartMapper::toDto),
        createdAt = m.createdAt,
    )
}
