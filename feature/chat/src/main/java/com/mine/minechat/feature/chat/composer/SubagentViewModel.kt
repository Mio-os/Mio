package com.mine.minechat.feature.chat.composer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.SubagentSessionRepository
import com.mine.minechat.core.model.SubagentSession
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn

/**
 * 子代理会话 sheet VM（工具异步 T4）：只看**当前会话**名下的子代理会话（父会话绑定）。
 * 只读查看页（SubagentChatScreen，真路由）直接经仓库 observeMessages 拉取，不经本 VM。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SubagentViewModel(
    private val selection: ChatSelection,
    private val repo: SubagentSessionRepository,
) : ViewModel() {

    val sessions: StateFlow<List<SubagentSession>> = selection.selectedSessionId
        .flatMapLatest { sid ->
            if (sid.isNullOrBlank()) flowOf(emptyList()) else repo.observeByParent(sid)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}
