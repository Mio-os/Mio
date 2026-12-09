package com.mine.mio.feature.chat

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.session.NewChat
import com.mine.mio.core.domain.session.SendChat
import com.mine.mio.core.domain.session.SendChatResult
import com.mine.mio.core.domain.session.SessionSendCommands
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

internal class ChatSendCoordinator(
    private val scope: CoroutineScope,
    private val uiState: StateFlow<ChatUiState>,
    private val selection: ChatSelection,
    private val sessions: ChatSessionManager,
    private val greetings: ChatGreetingSeeder,
    private val store: ChatTimelineStore,
    private val commands: SessionSendCommands,
    private val errors: MutableSharedFlow<String>,
    private val steer: ChatSteerController,
    private val busy: (String?) -> Boolean,
    private val held: (String) -> Boolean,
) {
    fun send() {
        val state = uiState.value
        val sid = state.sessionId
        if ((busy(sid) || steer.hasWaiting(sid)) && (sid == null || !held(sid))) {
            queueNextTurn()
            return
        }
        val assistantId = selection.currentAssistantId.value
        val parts = state.attachments + state.draft.trim().takeIf(String::isNotEmpty)
            ?.let { listOf(ChatMessagePart.Text(it)) }.orEmpty()
        if (parts.isEmpty()) return

        val draftWorkspace = selection.draftWorkspace.value
        val activeWs = selection.currentWorkspaceId.value.trim().ifBlank { "default" }
        val workspace = draftWorkspace?.copy(workspaceId = draftWorkspace.workspaceId.ifBlank { activeWs })
            ?: com.mine.mio.core.model.SessionConfig(workspaceId = activeWs)
        val request = SendChat(sid, NewChat(assistantId, selection.currentModelId.value, workspace),
            parts, sessions.nextId(), greetings.previewForSend(assistantId))
        val modelId = request.newChat.modelId.ifBlank { null }
        val now = System.currentTimeMillis()
        val message = ChatMessage(request.messageId, ChatRole.User, parts, slotId = request.messageId, createdAt = now)
        sessions.cancelPage()
        if (!sid.isNullOrBlank()) sessions.sessionDrafts.remove(sid)
        // 只追用户行 + 置独立 PendingSend 回合态，不往消息表塞空壳假助手气泡。
        store.beginSend(sid, PendingSend(request.requestId, message, assistantId, modelId, now))
        scope.launch {
            val result = try {
                commands.send(request)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SendChatResult.Rejected(e.message ?: "发送失败")
            }
            when (result) {
                is SendChatResult.Accepted -> {
                    if (sid == null && selection.selectedSessionId.value == null &&
                        selection.currentAssistantId.value == assistantId
                    ) {
                        sessions.adoptSession(result.sessionId, state.messages + message)
                        if (draftWorkspace != null) selection.draftWorkspace.compareAndSet(draftWorkspace, null)
                        selection.selectSession(result.sessionId)
                    }
                    if (result.queued) {
                        store.rollbackSend(result.sessionId, request.requestId)
                    }
                    if (state.newerCount > 0) sessions.jumpToLatest(result.sessionId)
                }
                is SendChatResult.Rejected -> {
                    val sameActive = uiState.value.sessionId == sid &&
                        (sid != null || selection.currentAssistantId.value == assistantId)
                    if (sameActive) {
                        store.rollbackSend(sid, request.requestId, restoreDraft = state.draft, restoreAttachments = state.attachments)
                    } else {
                        store.rollbackSend(sid, request.requestId)
                        if (sid != null && sessions.sessionDrafts[sid]?.isBlank() == true) {
                            sessions.sessionDrafts.set(sid, state.draft)
                        }
                    }
                    errors.tryEmit(result.message)
                }
            }
        }
    }

    fun queueNextTurn() = steer.queueNextTurn()
    fun removePending(id: String) = steer.remove(id)
    fun editPending(id: String) = steer.edit(id)
}
