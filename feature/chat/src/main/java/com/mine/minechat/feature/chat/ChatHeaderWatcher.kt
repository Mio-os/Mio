package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.SessionRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update

// 顶部标题栏订阅：切会话 / 会话行本身变化（重命名、置顶等）/ 模型 / 助手 → 刷新标题栏（不重载消息）。
// 标题源必须订阅「当前会话行」本身（observeById），否则重命名时拿到的是旧标题快照。
@OptIn(ExperimentalCoroutinesApi::class) // flatMapLatest：随 selectedSessionId 切换会话行订阅
internal class ChatHeaderWatcher(
    private val _uiState: MutableStateFlow<ChatUiState>,
    private val selection: ChatSelection,
    private val sessionRepo: SessionRepository,
) {
    // 常驻收集：任一源变化即刷新标题栏；onChange = 同源触发的附带动作（虚拟开场白重建，代际令牌去重）。
    // currentAssistantId 只当触发器（不参与标题）：新聊天态切助手靠它兜底重建虚拟开场白。
    suspend fun watch(onChange: suspend () -> Unit) {
        val currentSession = selection.selectedSessionId.flatMapLatest { sid ->
            if (sid.isNullOrBlank()) flowOf(null) else sessionRepo.observeById(sid)
        }
        combine(
            currentSession,
            selection.currentModelId,
            selection.currentAssistantId, // 仅作触发器
        ) { session, modelId, _ ->
            HeaderRow(session?.title.orEmpty(), session?.modelId.orEmpty(), modelId)
        }
            .collect { row ->
                // 会话级模型：会话自己的 modelId 优先并同步成选中态（真相源 = session.model_id）。
                // 同步会再触发一次本收集，第二趟两者相等即不再写，天然收敛。
                val effective = row.sessionModelId.ifBlank { row.selectedModelId }
                if (effective.isNotBlank() && effective != row.selectedModelId) selection.selectModel(effective)
                refresh(row.title)
                onChange()
            }
    }

    // 标题栏一眼所需的三个值（combine 超过三元组就落成具名结构）。
    private data class HeaderRow(
        val title: String,
        val sessionModelId: String,
        val selectedModelId: String,
    )

    // 刷新标题栏唯一一行（标题由订阅流携来，不二次读库）。
    private fun refresh(title: String) {
        _uiState.update { it.copy(sessionTitle = title) }
    }
}