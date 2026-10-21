package com.mine.minechat.feature.chat.composer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.SubagentSessionRepository
import com.mine.minechat.core.model.SubagentMessage
import com.mine.minechat.core.model.SubagentSession
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 子代理会话 sheet VM（工具异步 T4）：只看**当前会话**名下的子代理会话（父会话绑定）；
 * 过程回放 = 按 id 拉取该子代理的消息日志（真会话 transcript）。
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

    private val _transcript = MutableStateFlow<List<SubagentMessage>?>(null)
    val transcript: StateFlow<List<SubagentMessage>?> = _transcript.asStateFlow()

    /** 过程回放：拉取该子代理的完整消息日志（按 seq 升序）。 */
    fun openTranscript(subagentId: String) {
        viewModelScope.launch {
            _transcript.value = repo.getMessages(subagentId).sortedBy { it.seq }
        }
    }

    fun closeTranscript() {
        _transcript.value = null
    }
}
