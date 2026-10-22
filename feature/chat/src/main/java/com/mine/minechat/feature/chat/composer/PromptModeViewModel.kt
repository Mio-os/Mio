package com.mine.minechat.feature.chat.composer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.model.PromptMode
import com.mine.minechat.core.model.SessionConfig
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 提示词注入模式 sheet VM（#47 快照制：读/写**会话 config**，不再有「跟随」活继承）：
 * [sessionMode] = `session.config.promptMode`（null = 新聊天未落库态，UI 显示层回退助手当前值一次）；
 * [select] 写整包 config（已有 config 就在其上改，没有 = 读助手当时值 [SessionConfig.of] 定型后改）。
 * 生效判定唯一入口 = `PromptRouteResolver.modeOf`，本 VM 只搬运。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PromptModeViewModel(
    private val selection: ChatSelection,
    private val sessionRepo: SessionRepository,
    private val assistantRepo: AssistantRepository,
) : ViewModel() {

    /** 当前会话的注入模式（config 快照值；null = 未落库/无 config ⇒ 调用方按新聊天态显示）。 */
    val sessionMode: StateFlow<PromptMode?> = selection.selectedSessionId
        .flatMapLatest { sid ->
            if (sid.isNullOrBlank()) flowOf(null)
            else sessionRepo.observeById(sid).map { it?.config?.promptMode }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** 写会话 config 的注入模式键（null = 清回未落库态默认；即时 upsert 无保存按钮）。 */
    fun select(mode: PromptMode?) {
        viewModelScope.launch {
            val sid = selection.selectedSessionId.value ?: return@launch
            val session = sessionRepo.getById(sid) ?: return@launch
            val base = session.config ?: SessionConfig.of(
                assistantRepo.getById(session.assistantId) ?: return@launch,
            )
            if (base.promptMode == mode) return@launch
            sessionRepo.upsert(session.copy(config = base.copy(promptMode = mode ?: PromptMode.DEFAULT)))
        }
    }
}
