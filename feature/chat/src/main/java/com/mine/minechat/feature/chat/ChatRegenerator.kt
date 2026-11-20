package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.model.ChatRole
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

internal class ChatRegenerator(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<ChatUiState>,
    private val selection: ChatSelection,
    private val greetings: ChatGreetingSeeder,
    private val writer: ChatTimelineWriter,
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
        writer.register(LiveGeneration(
            replyId, sid, assistantId = selection.currentAssistantId.value,
            replacedId = replace?.id, swipeGroupId = replace?.let { it.swipeGroupId ?: it.id },
            modelId = selection.currentModelId.value.ifBlank { null },
        ))
        scope.launch {
            var accepted = false
            try {
                accepted = submit(sid, messageId, replyId) != null
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                onError(error.message ?: "重新生成失败")
            } finally {
                if (!accepted) writer.remove(replyId)
            }
        }
    }
}