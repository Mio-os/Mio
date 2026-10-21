package com.mine.minechat.core.domain.tool

import com.mine.minechat.core.model.TodoItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 任务清单内存态（T2 任务清单，方案 §1 D7）：按会话 id 隔离的内存流，**零持久化**
 * （进程死即失——与 DSH `todo_write` 同口径，不碰主库不写文件）。
 * 写入方 = `todo_write` 工具（core:tools）；读取方 = 聊天页进度卡（feature:chat）。
 */
class TodoListStore {

    private val lists = mutableMapOf<String, MutableStateFlow<List<TodoItem>>>()

    /** 会话级清单流（首次访问即建空表，同会话引用稳定）。 */
    fun list(sessionId: String): StateFlow<List<TodoItem>> = synchronized(lists) {
        lists.getOrPut(sessionId) { MutableStateFlow(emptyList()) }
    }

    /** 整表替换（工具语义：新表即真相，旧表不回滚）。 */
    fun replace(sessionId: String, items: List<TodoItem>) {
        synchronized(lists) {
            lists.getOrPut(sessionId) { MutableStateFlow(emptyList()) }.value = items
        }
    }

    /** 清空（工具收到空表 = 收工清单）。 */
    fun clear(sessionId: String) = replace(sessionId, emptyList())
}
