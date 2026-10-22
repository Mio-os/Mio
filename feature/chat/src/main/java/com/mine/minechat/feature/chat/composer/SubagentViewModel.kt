package com.mine.minechat.feature.chat.composer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.model.ChatSession
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn

/**
 * 子代理面板 VM（真会话化 2026-10-22）：子代理 = 主库真会话——面板 = 当前会话名下的
 * 子会话列表（observeChildren，parentSessionId 过滤）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SubagentViewModel(
    private val selection: ChatSelection,
    private val sessions: SessionRepository,
) : ViewModel() {

    val children: StateFlow<List<ChatSession>> = selection.selectedSessionId
        .flatMapLatest { sid ->
            if (sid.isNullOrBlank()) flowOf(emptyList()) else sessions.observeChildren(sid)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}
