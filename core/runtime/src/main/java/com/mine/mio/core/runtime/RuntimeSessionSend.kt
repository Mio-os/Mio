package com.mine.mio.core.runtime

import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.agent.UserSendPreparation
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.NewChat
import com.mine.mio.core.domain.session.SendChat
import com.mine.mio.core.domain.session.SendChatResult
import com.mine.mio.core.domain.session.SessionSendCommands
import com.mine.mio.core.domain.tool.userRunContext
import com.mine.mio.core.kernel.InteractiveResult
import com.mine.mio.core.kernel.RejectReason
import com.mine.mio.core.kernel.RunState
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.applySparsePatch
import com.mine.mio.core.model.sanitizeSessionConfigPatch
import kotlinx.serialization.json.JsonPrimitive
import java.util.UUID

class RuntimeSessionSend(
    private val runtime: AgentRuntime,
    private val sessions: SessionRepository,
    private val assistants: AssistantRepository,
    private val configs: com.mine.mio.core.domain.repository.ConfigRepository? = null,
) : SessionSendCommands {
    override suspend fun create(input: NewChat): ChatSession {
        runtime.awaitReady()
        val sanitizedDraft = input.draftConfig?.let { sanitizeSessionConfigPatch(it, allowWorkspaceId = true) }
        val draftWs = (sanitizedDraft?.get("workspaceId") as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
        val resolvedWsId = input.workspaceId?.trim()?.takeIf { it.isNotEmpty() }
            ?: draftWs?.takeIf { it.isNotEmpty() }
            ?: input.workspace?.workspaceId?.trim()?.takeIf { it.isNotEmpty() }
            ?: ""
        val lookupWsId = resolvedWsId.ifEmpty { "default" }
        val wsBase = configs?.workspaceConfig(lookupWsId)?.effective
            ?: (configs?.global() ?: SessionConfig()).copy(workspaceId = lookupWsId)
        val legacy = input.workspace
        val mergedDraft = when {
            sanitizedDraft != null -> wsBase.applySparsePatch(sanitizedDraft).copy(workspaceId = resolvedWsId)
            legacy != null -> {
                // 1:1 对齐 Rust session_birth.rs：仅吸收出厂默认本就为空/空数组/false 的 13 项非空字段，
                // 阻断旧客户端 encodeDefaults=true 附带的 11 项默认非空字段冲毁全局/工作区默认。
                wsBase.copy(
                    workspaceId = resolvedWsId,
                    workenvId = legacy.workenvId.trim().ifEmpty { wsBase.workenvId },
                    workspaceCwd = legacy.workspaceCwd.trim().ifEmpty { wsBase.workspaceCwd },
                    workspaceBindingId = legacy.workspaceBindingId.trim().ifEmpty { wsBase.workspaceBindingId },
                    presetId = legacy.presetId.trim().ifEmpty { wsBase.presetId },
                    knowledgeBaseId = legacy.knowledgeBaseId.trim().ifEmpty { wsBase.knowledgeBaseId },
                    imageModelId = legacy.imageModelId.trim().ifEmpty { wsBase.imageModelId },
                    advancedImageProfileId = legacy.advancedImageProfileId.trim().ifEmpty { wsBase.advancedImageProfileId },
                    videoProfileId = legacy.videoProfileId.trim().ifEmpty { wsBase.videoProfileId },
                    compressModelId = legacy.compressModelId.trim().ifEmpty { wsBase.compressModelId },
                    localTools = legacy.localTools.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                        .ifEmpty { wsBase.localTools },
                    regexGroupIds = legacy.regexGroupIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                        .ifEmpty { wsBase.regexGroupIds },
                    enabledHooks = legacy.enabledHooks.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                        .ifEmpty { wsBase.enabledHooks },
                    workspaceContext = if (legacy.workspaceContext) true else wsBase.workspaceContext,
                )
            }
            else -> wsBase.copy(workspaceId = resolvedWsId)
        }
        val explicitDraftAssistant = sanitizedDraft?.get("defaultAssistantId")
            ?.let { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.trim() }
        val candidateAssistant = when {
            input.assistantId.trim().isNotEmpty() -> input.assistantId.trim()
            explicitDraftAssistant != null -> explicitDraftAssistant
            mergedDraft.defaultAssistantId.trim().isNotEmpty() -> mergedDraft.defaultAssistantId.trim()
            else -> ""
        }
        val assistant = candidateAssistant.takeIf { it.isNotEmpty() }?.let { assistants.getById(it) }
        val resolvedModelId = input.modelId.trim()
            .ifBlank { mergedDraft.chatModelId.trim() }
            .ifBlank { null }
        val snapshot = mergedDraft.copy(
            workspaceId = resolvedWsId,
            chatModelId = resolvedModelId.orEmpty(),
        )
        return sessions.createSession(ChatSession(
            id = UUID.randomUUID().toString(),
            title = "",
            assistantId = assistant?.id.orEmpty(),
            modelId = resolvedModelId,
        )) { snapshot }
    }

    override suspend fun send(input: SendChat): SendChatResult {
        if (input.parts.isEmpty()) return SendChatResult.Rejected("请输入消息")
        val kernel = runtime.kernel
        val sid = input.sessionId ?: create(input.newChat).id
        var rejectMessage: String? = null
        val result = kernel.runInteractive(sid, input.requestId) {
            runtime.awaitReady()
            if (sessions.getById(sid) == null) {
                rejectMessage = "会话已不存在"
                return@runInteractive null
            }
            buildRequest(sid, input)
        }
        return when (result) {
            is InteractiveResult.Started -> SendChatResult.Accepted(sid, result.runId.value, queued = false)
            is InteractiveResult.Rejected -> when (result.reason) {
                RejectReason.BUSY -> {
                    runtime.awaitReady()
                    if (sessions.getById(sid) == null) return SendChatResult.Rejected("会话已不存在")
                    val run = kernel.submit(buildRequest(sid, input))
                    SendChatResult.Accepted(sid, run.value, kernel.getRun(run)?.state == RunState.QUEUED)
                }
                RejectReason.SUSPENDED -> SendChatResult.Rejected("正在切换工作区，请稍后重试。")
                RejectReason.CANCELLED_BY_STOP -> SendChatResult.Rejected("已停止")
                RejectReason.DESTROYED, RejectReason.NOTHING_TO_RUN ->
                    SendChatResult.Rejected(rejectMessage ?: "会话已不存在")
            }
        }
    }

    private suspend fun buildRequest(sessionId: String, input: SendChat): TurnRequest.Send = TurnRequest.Send(
        sessionId = sessionId,
        input = input.parts,
        source = RunSource.USER,
        replyId = input.requestId,
        context = sessions.userRunContext(sessionId),
        prepareUser = UserSendPreparation(input.messageId, input.greeting),
    )
}
