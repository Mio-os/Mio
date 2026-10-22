package com.mine.minechat.feature.chat.composer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.model.PromptMode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 提示词注入模式 sheet VM（B5）：当前会话的 [ChatSession.promptMode] 覆盖值
 * （null = 跟随助手）+ 就地写入。生效模式解析（覆盖 → 助手 → SIMPLE）唯一入口 =
 * `PromptRouteResolver.effectiveMode`，本 VM 只搬运覆盖值、不自算合并。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PromptModeViewModel(
    private val selection: ChatSelection,
    private val sessionRepo: SessionRepository,
) : ViewModel() {

    /** 当前会话的注入模式覆盖（null = 未覆盖 ⇒ 跟随助手）。 */
    val sessionMode: StateFlow<PromptMode?> = selection.selectedSessionId
        .flatMapLatest { sid ->
            if (sid.isNullOrBlank()) flowOf(null)
            else sessionRepo.observeById(sid).map { it?.promptMode }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** 写会话级覆盖（null = 清除覆盖、回到跟随助手）；即时 upsert 无保存按钮（对齐绑定页交互）。 */
    fun select(mode: PromptMode?) {
        viewModelScope.launch {
            val sid = selection.selectedSessionId.value ?: return@launch
            val session = sessionRepo.getById(sid) ?: return@launch
            if (session.promptMode == mode) return@launch
            sessionRepo.upsert(session.copy(promptMode = mode))
        }
    }
}
