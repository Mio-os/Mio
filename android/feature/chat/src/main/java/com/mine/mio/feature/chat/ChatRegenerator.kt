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
    private val onTruncateCache: (String) -> Unit = {},
) {
    fun regenerate(messageId: String) {
        val view = state.value
        val sid = view.sessionId ?: return
        if (busy(sid) || greetings.isVirtual(messageId)) return
        val target = view.messages.find { it.id == messageId } ?: return
        // 单轨语义：首条用户消息前的纯开场白禁止重生成（直接左右切换即可）。
        val hasUser = view.hasOlder || view.messages.any { it.role == ChatRole.User }
        if (target.role == ChatRole.Assistant && !hasUser) return
        val regenGen = selection.backendGeneration.value
        val replyId = UUID.randomUUID().toString()
        val replace = target.takeIf { it.role == ChatRole.Assistant }
        onTruncateCache(sid)
        store.beginRegenerate(
            sid,
            PendingRegenerate(
                replyId = replyId,
                replacedId = replace?.id,
                slotId = null,
                assistantId = selection.currentAssistantId.value,
                modelId = selection.currentModelId.value.ifBlank { null },
                createdAt = System.currentTimeMillis(),
                targetId = target.id,
                truncateInclusive = replace != null,
            ),
        )
        scope.launch {
            var accepted = false
            try {
                accepted = submit(sid, messageId, replyId) != null
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (selection.backendGeneration.value == regenGen) {
                    onError(error.message ?: "重新生成失败")
                }
            } finally {
                if (!accepted && selection.backendGeneration.value == regenGen) {
                    store.rollbackRegenerate(sid, replyId)
                }
            }
        }
    }
}
