package com.mine.mio.feature.chat

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.model.ChatRole
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

internal class ChatRegenerator(
    private val scope: CoroutineScope,
    private val state: StateFlow<ChatUiState>,
    private val selection: ChatSelection,
    private val greetings: ChatGreetingSeeder,
    private val store: ChatTimelineStore,
    private val busy: (String) -> Boolean,
    private val submit: suspend (String, String, String) -> String?,
    private val onError: (String) -> Unit,
) {
    fun regenerate(messageId: String) {
        val view = state.value
        val sid = view.sessionId ?: return
        if (busy(sid) || greetings.isVirtual(messageId)) return
        val target = view.messages.find { it.id == messageId } ?: return
        val replyId = UUID.randomUUID().toString()
        val replace = target.takeIf { it.role == ChatRole.Assistant }
        store.beginRegenerate(
            sid,
            PendingRegenerate(
                replyId = replyId,
                replacedId = replace?.id,
                slotId = replace?.let { it.slotId ?: it.id },
                assistantId = selection.currentAssistantId.value,
                modelId = selection.currentModelId.value.ifBlank { null },
                createdAt = System.currentTimeMillis(),
            ),
        )
        scope.launch {
            var accepted = false
            try {
                accepted = submit(sid, messageId, replyId) != null
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                onError(error.message ?: "重新生成失败")
            } finally {
                if (!accepted) store.rollbackRegenerate(sid, replyId)
            }
        }
    }
}
