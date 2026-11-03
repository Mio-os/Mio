package com.mine.minechat.core.domain.assistant

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.domain.repository.ScheduleRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.tool.TodoListStore
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.log.MineLog

/**
 * 删助手级联：
 *  - 回落目标在**删除前**直查库真值（[AssistantRepository.assistantsNow]，非 Flow 快照）——
 *    删除后 Room invalidation → Flow 重发射是异步的，删后读列表会撞上仍含已删行的旧值，
 *    竞态选回已删 id = 悬空指针原地复活；
 *  - **会话 id 在删除前收集**（[SessionRepository.sessionIdsOfAssistant]）：助手行一删，
 *    session 行随 FK 级联消失，删后就枚举不到了；
 *  - 删助手 = 仓库层 FK 级联删其全部会话（[AssistantRepository.delete]）；
 *  - 附属存储逐项清理（跨桶/跨文件**没有外键可级联**，只能这里补）：
 *    角色记忆域（ASSISTANT）+ 逐会话的 memory 三件（文件+进度 / 沉淀历史）、schedule、todo——
 *    runCatching：失败仅记日志**不阻断**删除主链（残留无害，与角色记忆同口径）；
 *  - 明确不清两项（写死口径，防将来误加）：GLOBAL 域 progress（锚 = 消息 id，孤儿行 =
 *    永不再命中的整理标记，无害；要清需对全部会话做 timeline 大读，代价不值）与
 *    feature:chat 的换肤快照（视图临时缓存，core:domain 够不着且不承重）；
 *  - 删的是当前选中 → 完整切换到回落目标（内存 + 落盘 + 新聊天态），指针不悬空（悬空 =
 *    侧边栏兜底头像 + 发送静默吞消息，根治）。无回落（正常不可达：内置助手不可删）
 *    则留待下次冷启兜底（悬空校验当空重选）。
 */
class AssistantDeletion(
    private val assistantRepo: AssistantRepository,
    private val memoryRepo: MemoryRepository,
    private val sessionRepo: SessionRepository,
    private val schedules: ScheduleRepository,
    private val todos: TodoListStore,
    private val selection: ChatSelection,
) {

    suspend fun delete(id: String) {
        val fallback = assistantRepo.assistantsNow().firstOrNull { it.id != id }
        // ⚠ 顺序即契约：先收集会话清单，再删助手行——FK 级联会把 session 行一并带走。
        val sessionIds = sessionRepo.sessionIdsOfAssistant(id)
        assistantRepo.delete(id)
        runCatching { memoryRepo.deleteScopeFiles(MemoryScope.assistant(id)) }
            .onFailure { MineLog.w("Memory", "删除助手时清理角色记忆失败", it) }
        // 会话级附属补删（主库行已级联消失，独立存储不会跟着走）。
        sessionIds.forEach { sid ->
            runCatching { memoryRepo.deleteSessionMemory(sid) }
                .onFailure { MineLog.w("Memory", "删除助手时清理会话记忆失败（$sid）", it) }
            runCatching { memoryRepo.clearRuns(MemoryScope.session(sid)) }
                .onFailure { MineLog.w("Memory", "删除助手时清理沉淀历史失败（$sid）", it) }
            runCatching { schedules.deleteBySession(sid) }
                .onFailure { MineLog.w("Schedule", "删除助手时清理定时唤醒失败（$sid）", it) }
            runCatching { todos.delete(sid) }
                .onFailure { MineLog.w("Todo", "删除助手时清理任务清单失败（$sid）", it) }
        }
        if (selection.currentAssistantId.value == id) {
            fallback?.let { selection.selectAssistant(it.id) }
        }
    }
}
