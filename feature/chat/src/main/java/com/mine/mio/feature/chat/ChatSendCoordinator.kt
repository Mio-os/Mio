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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class ChatSendCoordinator(
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<ChatUiState>,
    private val selection: ChatSelection,
    private val sessions: ChatSessionManager,
    private val greetings: ChatGreetingSeeder,
    private val writer: ChatTimelineWriter,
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
        if (assistantId.isBlank()) {
            errors.tryEmit("未选择助手，请在侧边栏选择助手")
            return
        }
        val parts = state.attachments + state.draft.trim().takeIf(String::isNotEmpty)
            ?.let { listOf(ChatMessagePart.Text(it)) }.orEmpty()
        if (parts.isEmpty()) return

        val workspace = selection.draftWorkspace.value
        val request = SendChat(sid, NewChat(assistantId, selection.currentModelId.value, workspace),
            parts, sessions.nextId(), greetings.previewForSend(assistantId))
        val modelId = request.newChat.modelId.ifBlank { null }
        val now = System.currentTimeMillis()
        writer.register(LiveGeneration(request.requestId, sid, assistantId = assistantId, modelId = modelId, createdAt = now))
        val message = ChatMessage(request.messageId, ChatRole.User, parts, swipeGroupId = request.messageId, createdAt = now)
        sessions.cancelPage()
        if (!sid.isNullOrBlank()) sessions.sessionDrafts.remove(sid)
        uiState.update {
            it.copy(draft = "", attachments = emptyList(),
                sentMessageId = message.id,
                messages = if (it.newerCount == 0) it.messages + message else it.messages)
        }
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
                        selection.draftWorkspace.compareAndSet(workspace, null)
                        selection.selectSession(result.sessionId)
                    }
                    if (result.queued) {
                        writer.remove(request.requestId)
                        uiState.update {
                            it.copy(messages = it.messages.filterNot { item -> item.id == message.id },
                                sentMessageId = it.sentMessageId.takeUnless { id -> id == message.id })
                        }
                    } else writer.attachSession(request.requestId, result.sessionId)
                    if (state.newerCount > 0) sessions.jumpToLatest(result.sessionId)
                }
                is SendChatResult.Rejected -> {
                    writer.remove(request.requestId)
                    if (uiState.value.sessionId == sid && (sid != null || selection.currentAssistantId.value == assistantId)) {
                        uiState.update {
                            it.copy(messages = it.messages.filterNot { item -> item.id == request.messageId },
                                sentMessageId = it.sentMessageId.takeUnless { id -> id == message.id },
                                draft = it.draft.ifBlank { state.draft },
                                attachments = state.attachments + it.attachments)
                        }
                    } else if (sid != null && sessions.sessionDrafts[sid]?.isBlank() == true) {
                        sessions.sessionDrafts.set(sid, state.draft)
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
