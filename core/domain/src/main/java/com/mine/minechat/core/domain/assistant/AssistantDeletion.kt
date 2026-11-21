package com.mine.minechat.core.domain.assistant

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.tool.TodoListStore
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.log.MineLog

// 删助手级联：先收集会话清单与回落目标，删助手行（FK 级联删会话），再补删无外键的附属存储（记忆/定时/待办，失败不阻断）。
// 若删的是当前选中助手则切到回落目标，避免指针悬空。
class AssistantDeletion(
    private val assistantRepo: AssistantRepository,
    private val memoryRepo: MemoryRepository,
    private val sessionRepo: SessionRepository,
    private val automation: AutomationRepository,
    private val todos: TodoListStore,
    private val selection: ChatSelection,
    private val withCascadeStopped: suspend (List<String>, suspend () -> Unit) -> Unit = { _, delete -> delete() },
) {

    suspend fun delete(id: String) {
        val fallback = assistantRepo.assistantsNow().firstOrNull { it.id != id }
        // 先收集会话清单再删助手行：FK 级联会带走 session 行。
        val sessionIds = sessionRepo.sessionIdsOfAssistant(id)
        withCascadeStopped(sessionIds) { deleteData(id, sessionIds) }
        if (selection.currentAssistantId.value == id) {
            fallback?.let { selection.selectAssistant(it.id) }
        }
    }
    private suspend fun deleteData(id: String, sessionIds: List<String>) {
        assistantRepo.delete(id)
        runCatching { memoryRepo.deleteScopeFiles(MemoryScope.assistant(id)) }
            .onFailure { MineLog.w("Memory", "删除助手时清理角色记忆失败", it) }
        // 会话级附属补删（主库行已级联消失，独立存储不会跟着走）。
        sessionIds.forEach { sid ->
            runCatching { memoryRepo.deleteSessionMemory(sid) }
                .onFailure { MineLog.w("Memory", "删除助手时清理会话记忆失败（$sid）", it) }
            runCatching { memoryRepo.clearRuns(MemoryScope.session(sid)) }
                .onFailure { MineLog.w("Memory", "删除助手时清理沉淀历史失败（$sid）", it) }
            runCatching { automation.deleteByAnchor(sid) }
                .onFailure { MineLog.w("Automation", "删除助手时清理自动化任务失败（$sid）", it) }
            runCatching { todos.delete(sid) }
                .onFailure { MineLog.w("Todo", "删除助手时清理任务清单失败（$sid）", it) }
        }
    }
}
