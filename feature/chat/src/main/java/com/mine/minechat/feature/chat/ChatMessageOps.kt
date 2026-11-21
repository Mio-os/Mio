package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.model.ChatRole
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

// 消息级操作：左右切版本、删除、编辑。门卫 = ChatTimelineWriter.isGenerating（按显示会话判定）；
// 协程用宿主 scope（进 Home 不中断落库），重载用显式 reloadCurrent()。
internal class ChatMessageOps(
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<ChatUiState>,
    private val selection: ChatSelection,
    private val greetings: ChatGreetingSeeder,
    private val commands: com.mine.minechat.core.domain.session.AgentCommands,
) {

    // 左右切换版本：沿同组版本列表移动 delta（-1 上一个 / +1 下一个），越界忽略；虚拟开场白走内存预览切换（不落库）。
    fun onSwipeVersion(messageId: String, delta: Int) {
        if (greetings.swipeIfVirtual(messageId, delta)) return
        val state = uiState.value
        val sid = state.sessionId ?: return
        val versions = state.versions[messageId] ?: return
        val target = versions.getOrNull(versions.indexOf(messageId) + delta) ?: return
        scope.launch { commands.selectVersion(sid, target) }
    }

    fun onDeleteMessage(messageId: String) {
        if (greetings.dismissIfVirtual(messageId)) return
        val sid = uiState.value.sessionId ?: return
        scope.launch { commands.deleteMessage(sid, messageId) }
    }

    fun onEditMessage(messageId: String, newText: String) {
        if (greetings.editIfVirtual(messageId, newText)) return
        val sid = uiState.value.sessionId ?: return
        scope.launch { commands.edit(sid, messageId, newText) }
    }

    fun onModelSelect(modelId: String) {
        if (modelId.isBlank()) return
        val sid = uiState.value.sessionId ?: selection.selectedSessionId.value
        val assistantId = selection.currentAssistantId.value
        selection.selectModel(modelId)
        scope.launch { commands.chooseModel(sid, assistantId, modelId) }
    }
}
