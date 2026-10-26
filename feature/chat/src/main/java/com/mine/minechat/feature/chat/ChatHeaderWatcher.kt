package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update

/**
 * 顶部标题栏订阅（2026-10-09 重命名热更新修复；自 [ChatSessionManager].updateHeader +
 * [ChatGenerationHost] init 订阅块拆出，两处当时都已贴 300 行硬门）：
 * 切会话 / **会话行本身变化（重命名、置顶等）** / 模型 / 助手 → 刷新标题栏（不重载消息）。
 * 第一行 = 会话标题（空白回退「新聊天」由 UI 层做），第二行 =「助手名 / 模型名 (提供商)」（无模型时隐藏）。
 *
 * ⚠ 标题源必须订阅「当前会话行」本身（`SessionRepository.observeById`）：重命名只改会话行、
 * 不碰三个 selection 流，只 combine selection 则本会话改名时顶栏拿到的是旧标题快照（本次修复的 bug）。
 */
@OptIn(ExperimentalCoroutinesApi::class) // flatMapLatest：随 selectedSessionId 切换会话行订阅
internal class ChatHeaderWatcher(
    private val _uiState: MutableStateFlow<ChatUiState>,
    private val selection: ChatSelection,
    private val sessionRepo: SessionRepository,
    private val assistantRepo: AssistantRepository,
    private val modelRepo: ModelRepository,
) {
    /**
     * 常驻收集（挂点 = 宿主 init 的 `scope.launch`）：任一源变化即刷新标题栏。
     * [onChange] = 同源触发的附带动作（宿主挂新聊天态虚拟开场白重建，见 ChatGreetingSeeder）；
     * 会话行变化（如重命名）也会触发它——非强制刷新 + 代际令牌去重，冗余调用是 no-op。
     */
    suspend fun watch(onChange: suspend () -> Unit) {
        val currentSession = selection.selectedSessionId.flatMapLatest { sid ->
            if (sid.isNullOrBlank()) flowOf(null) else sessionRepo.observeById(sid)
        }
        combine(
            currentSession,
            selection.currentModelId,
            selection.currentAssistantId,
        ) { session, modelId, assistantId ->
            HeaderRow(session?.title.orEmpty(), session?.modelId.orEmpty(), modelId, assistantId)
        }
            .collect { row ->
                // 会话级模型（2026-10-26）：会话自己的 modelId 优先，并把选中态**同步**成它——
                // 选中态只是显示/解析用的当前值，真相源是 `session.model_id`（子代理与主会话同一机制）。
                // 同步会再触发一次本收集（modelId 变了），第二趟两者相等即不再写，天然收敛。
                val effective = row.sessionModelId.ifBlank { row.selectedModelId }
                if (effective.isNotBlank() && effective != row.selectedModelId) selection.selectModel(effective)
                refresh(row.title, effective, row.assistantId)
                onChange()
            }
    }

    /** 标题栏一眼所需的这四个值（combine 超过三元组就落成具名结构，免得按位置解构读错）。 */
    private data class HeaderRow(
        val title: String,
        val sessionModelId: String,
        val selectedModelId: String,
        val assistantId: String,
    )

    /** 刷新标题栏两行（标题由订阅流携来，不二次读库；副标题按需读助手/模型）。 */
    private suspend fun refresh(title: String, modelId: String, assistantId: String) {
        val assistantName = assistantRepo.getById(assistantId)?.name.orEmpty()
        val model = modelId.takeIf { it.isNotBlank() }?.let { modelRepo.getById(it) }
        val subtitle = model?.let { m ->
            buildString {
                if (assistantName.isNotBlank()) append(assistantName).append(" / ")
                append(m.name).append(" (").append(m.providerName).append(")")
            }
        }
        _uiState.update { it.copy(sessionTitle = title, headerSubtitle = subtitle) }
    }
}
