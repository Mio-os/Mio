package com.mine.minechat.feature.chat.composer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.tool.TodoListStore
import com.mine.minechat.core.model.TodoItem
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn

// 任务清单进度卡 VM：跟当前会话走（selectedSessionId → TodoListStore.list），清单 = 会话级内存态零持久化。
@OptIn(ExperimentalCoroutinesApi::class)
class TodoViewModel(
    private val selection: ChatSelection,
    private val store: TodoListStore,
) : ViewModel() {

    val items: StateFlow<List<TodoItem>> = selection.selectedSessionId
        .flatMapLatest { sid ->
            // 先 IO 预加载再取流，避免切会话那一帧主线程读文件。
            if (sid.isNullOrBlank()) {
                flowOf(emptyList())
            } else {
                flow {
                    store.preload(sid)
                    emitAll(store.list(sid))
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}
