package com.mine.mio.core.domain.tool

import com.mine.mio.core.model.TodoItem
import kotlinx.coroutines.flow.Flow

// 会话级待办只读观察面：经统一 SSE 事件流 + 状态盒投影。
interface SessionTodoSource {
    fun list(sessionId: String): Flow<List<TodoItem>>
    suspend fun preload(sessionId: String)
}
