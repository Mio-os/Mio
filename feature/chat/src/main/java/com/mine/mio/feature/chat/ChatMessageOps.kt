package com.mine.mio.feature.chat

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

// 消息级操作：开场白左右切版本、删除、编辑、展开摘要原文；门卫 = isGenerating(sessionId)（生成中拒写防竞态）。
internal class ChatMessageOps(
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<ChatUiState>,
    private val selection: ChatSelection,
    private val greetings: ChatGreetingSeeder,
    private val commands: com.mine.mio.core.domain.session.AgentCommands,
    private val messageRepo: MessageRepository,
    private val isGenerating: (String?) -> Boolean = { uiState.value.generating },
    private val onReload: suspend (String) -> Unit = {},
    private val onError: (String) -> Unit = {},
) {

    // 开场白左右切换：仅允许首条用户消息前且非生成态切换，已有用户消息后锁死。
    fun onSwipeVersion(messageId: String, delta: Int) {
        val state = uiState.value
        if (isGenerating(state.sessionId)) return
        if (state.hasOlder || state.messages.any { it.role == ChatRole.User }) return
        if (greetings.swipeIfVirtual(messageId, delta)) return
        val sid = state.sessionId ?: return
        val versions = state.versions[messageId] ?: return
        val target = versions.getOrNull(versions.indexOf(messageId) + delta) ?: return
        scope.launch { commands.selectVersion(sid, target) }
    }

    fun onDeleteMessage(messageId: String) {
        val state = uiState.value
        if (isGenerating(state.sessionId)) return
        if (greetings.dismissIfVirtual(messageId)) return
        val sid = state.sessionId ?: return
        scope.launch { commands.deleteMessage(sid, messageId) }
    }

    fun onEditMessage(messageId: String, newText: String) {
        val state = uiState.value
        if (isGenerating(state.sessionId)) return
        if (greetings.editIfVirtual(messageId, newText)) return
        val sid = state.sessionId ?: return
        scope.launch { commands.edit(sid, messageId, newText) }
    }

    fun onUnfoldSummary(summaryId: String) {
        val state = uiState.value
        if (isGenerating(state.sessionId)) return
        val sid = state.sessionId ?: return
        scope.launch {
            try {
                messageRepo.unfoldSummary(summaryId)
                onReload(sid)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                MineLog.w("ChatMessageOps", "展开摘要原文失败: $summaryId", error)
                onError(error.message ?: "恢复原文失败")
            }
        }
    }

    fun onModelSelect(modelId: String) {
        if (modelId.isBlank()) return
        val sid = uiState.value.sessionId ?: selection.selectedSessionId.value
        val assistantId = selection.currentAssistantId.value
        selection.selectModel(modelId)
        scope.launch { commands.chooseModel(sid, assistantId, modelId) }
    }
}
