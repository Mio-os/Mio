package com.mine.mio.core.runtime

import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.AgentCommands
import com.mine.mio.core.domain.session.ContextBudget
import com.mine.mio.core.domain.session.PendingMessage
import com.mine.mio.core.domain.session.SessionResolution
import com.mine.mio.core.domain.session.SessionTaskResolver
import com.mine.mio.core.domain.task.Trigger
import com.mine.mio.core.domain.tool.userRunContext
import com.mine.mio.core.kernel.InteractiveResult
import com.mine.mio.core.kernel.RejectReason
import com.mine.mio.core.kernel.RunId
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.RunSource
import java.util.UUID
import kotlinx.serialization.json.put
import kotlinx.coroutines.flow.map

class RuntimeAgentCommands(
    private val runtime: AgentRuntime,
    private val sessions: SessionRepository,
    private val messages: MessageRepository,
    private val assistants: AssistantRepository,
    private val resolver: SessionTaskResolver,
    private val budget: ContextBudget,
    private val assembler: ChatPromptAssembler,
    private val timeline: RuntimeTimeline,
    private val configs: com.mine.mio.core.domain.repository.ConfigRepository? = null,
) : AgentCommands {
    private val kernel get() = runtime.kernel

    override suspend fun submitExternal(sessionId: String, parts: List<ChatMessagePart>): String {
        runtime.awaitReady()
        require(parts.isNotEmpty() && sessions.getById(sessionId) != null) { "会话或消息不可用" }
        return kernel.submit(TurnRequest.Send(sessionId, parts, RunSource.EXTERNAL)).value
    }

    override suspend fun submitCard(sessionId: String, text: String) {
        runtime.awaitReady()
        if (text.isBlank() || sessions.getById(sessionId) == null) return
        val token = UUID.randomUUID().toString()
        val result = kernel.runInteractive(sessionId, token) {
            if (sessions.getById(sessionId) == null) return@runInteractive null
            TurnRequest.Send(sessionId, listOf(ChatMessagePart.Text(text)), RunSource.EXTERNAL,
                replyId = token, context = sessions.userRunContext(sessionId))
        }
        if (result is InteractiveResult.Rejected && result.reason == RejectReason.BUSY) {
            kernel.submit(TurnRequest.Send(sessionId, listOf(ChatMessagePart.Text(text)), RunSource.EXTERNAL,
                context = sessions.userRunContext(sessionId)))
        }
    }

    override suspend fun cancelRun(runId: String): Boolean = runtime.awaitReady().cancel(RunId(runId))
    override suspend fun cancelSession(sessionId: String): Boolean = runtime.awaitReady().cancelSession(sessionId) != null
    override fun stopSession(sessionId: String) { kernel.stopSession(sessionId) }
    override fun stopAndSendPending(sessionId: String, expectedRunId: String, pendingId: String): Boolean =
        kernel.interruptAndRunPending(sessionId, RunId(expectedRunId), pendingId)
    override fun held(sessionId: String) = kernel.isSendHeld(sessionId)
    override fun busy(sessionId: String) = kernel.observe(sessionId).value.isBusy

    override suspend fun regenerate(sessionId: String, messageId: String, replyId: String): String? {
        runtime.awaitReady()
        val result = kernel.runInteractive(sessionId, replyId) {
            val session = sessions.getById(sessionId) ?: return@runInteractive null
            val chain = messages.getTimeline(sessionId).messages
            val target = chain.firstOrNull { it.id == messageId } ?: return@runInteractive null
            // 首条用户消息前的开场白不允许重生成（直接左右切换即可）。
            if (target.role == ChatRole.Assistant && chain.none { it.role == ChatRole.User }) {
                return@runInteractive null
            }
            TurnRequest.Regenerate(sessionId, messageId, replyId = replyId,
                assistantId = session.assistantId, promptHistory = chain.takeWhile { it.id != messageId },
                context = sessions.userRunContext(sessionId))
        }
        return (result as? InteractiveResult.Started)?.runId?.value
    }

    override suspend fun edit(sessionId: String, messageId: String, text: String) {
        runtime.awaitReady()
        if (busy(sessionId)) return
        val session = sessions.getById(sessionId) ?: return
        val chain = messages.getTimeline(sessionId).messages
        val target = chain.find { it.id == messageId } ?: return
        val assistant = session.assistantId.takeIf { it.isNotBlank() }?.let { assistants.getById(it) }
        val parts = assembler.applyEditReceipt(assistant, session.modelId.orEmpty(), sessionId, chain, target.parts, text)
        messages.editMessage(messageId, parts)
        timeline.changed(sessionId)
    }

    override suspend fun deleteMessage(sessionId: String, messageId: String) {
        runtime.awaitReady()
        if (busy(sessionId) || messages.getTimeline(sessionId).messages.none { it.id == messageId }) return
        messages.delete(messageId)
        sessions.touch(sessionId)
        timeline.changed(sessionId)
    }

    override suspend fun selectVersion(sessionId: String, versionId: String) {
        runtime.awaitReady()
        if (busy(sessionId) || messages.hasUserMessage(sessionId)) return
        val versions = messages.getTimeline(sessionId).versions
        if (versions.values.any { versionId in it }) {
            messages.selectVersion(versionId)
            timeline.changed(sessionId)
        }
    }

    override suspend fun chooseModel(sessionId: String?, assistantId: String, modelId: String) {
        if (modelId.isBlank()) return
        if (sessionId == null) {
            configs?.updateGlobal { if (it.chatModelId == modelId) it else it.copy(chatModelId = modelId) }
        } else {
            val session = sessions.getById(sessionId) ?: return
            if (session.modelId != modelId) sessions.upsert(session.copy(modelId = modelId, config = null))
        }
    }

    override suspend fun compress(sessionId: String): com.mine.mio.core.domain.session.BudgetOutcome? {
        runtime.awaitReady()
        if (busy(sessionId)) return null
        val resolved = resolver.resolve(sessionId) as? SessionResolution.Resolved ?: return null
        val trace = com.mine.mio.core.domain.session.SessionTrace(sessionId, { type, data ->
            kernel.sessionRecorder.custom(sessionId, type, data)
        }, { kotlinx.serialization.json.buildJsonObject { put("source", "manual") } })
        return kotlinx.coroutines.withContext(trace + com.mine.mio.core.domain.session.RequestSnapshot(kernel.sessionRecorder::snapshot)) {
            budget.fold(resolved.effectiveAssistant, sessionId, messages.getTimeline(sessionId).messages, Trigger.Manual, "")
        }.also { if (it is com.mine.mio.core.domain.session.BudgetOutcome.Compressed) timeline.changed(sessionId) }
    }

    override fun pending(sessionId: String) = kernel.inboxFor(sessionId).pending.map { items ->
        items.map { PendingMessage(it.id, it.preview, PendingMessage.Kind.valueOf(it.kind.name), it.source, it.parts, it.message) }
    }

    override suspend fun enqueue(sessionId: String, parts: List<ChatMessagePart>) = kernel.enqueueUserInput(sessionId, parts)

    override fun promote(sessionId: String, id: String) = kernel.inboxFor(sessionId).promote(id)
    override fun removePending(sessionId: String, id: String): Boolean =
        kernel.inboxFor(sessionId).removeAndGet(id) != null

    override fun takePending(sessionId: String, id: String): List<ChatMessagePart>? {
        val item = kernel.inboxFor(sessionId).removeAndGet(id) ?: return null
        return item.parts ?: (item.message.texts.map { ChatMessagePart.Text(it) } +
            item.message.images.map { ChatMessagePart.Image(it.url) })
    }
}
