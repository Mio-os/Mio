package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.tool.TodoListStore
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.feature.chat.message.DisplaySkinSnapshotStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

// 删除会话的唯一用例（单删/多选删/内核 deleteAwait 共用；UI 只触发、不拥有策略）。顺序即契约：
// 墓碑登记 → 按会话取消在飞并 join → 事务删主库 → 清会话级附属存储（memory/schedule/todo/换肤/通知）
// → 内存清场（缓存/草稿/滚动）+ 当前选中回退（有真实会话切最近一条，无则回新聊天）。自带进程级 scope（删除必须比页面活得久）。
internal class SessionDeletion(
    private val host: ChatGenerationHost,
    private val sessionRepo: SessionRepository,
    private val messageRepo: MessageRepository,
    private val selection: ChatSelection,
    private val memory: MemoryRepository,
    private val automation: AutomationRepository,
    private val todos: TodoListStore,
    private val skinSnapshots: DisplaySkinSnapshotStore,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) {

    // 发起删除（进程级协程；调用方不需要等待，Room Flow 会自行刷新列表）。
    fun delete(ids: List<String>): Job {
        val targets = ids.filter { it.isNotBlank() }.distinct()
        return scope.launch {
            // 进程级 scope 兜底：删除失败（DB/IO）只留日志，绝不让异常走到默认处理器崩进程
            runCatching { deleteNow(targets) }
                .onFailure {
                    MineLog.w(TAG, "删除会话失败 ids=$targets", it)
                    host.postErrorInternal("删除会话失败，请重试")
                }
        }
    }

    // 挂起版删除（内核删除口的完成语义需要 await；抽屉仍走 delete 的 fire-and-forget），与 delete 共用同一策略体；
    // withContext(Main.immediate)：末段（通知器/宿主缓存草稿表）主线程独占；失败向上抛（调用方收异常比静默日志更有信息量）。
    suspend fun deleteAwait(ids: List<String>) = withContext(Dispatchers.Main.immediate) {
        deleteNow(ids.filter { it.isNotBlank() }.distinct())
    }

    private suspend fun deleteNow(ids: List<String>) {
        if (ids.isEmpty()) return
        ids.forEach { host.writer.markDeleted(it) }
        val jobs = ids.flatMap { host.launcher.cancelForSession(it) }
        if (jobs.isNotEmpty()) {
            // 等取消收尾，但绝不无限等：工具阻塞不看取消时，墓碑已挡住迟到写，删除照常继续
            val joined = withTimeoutOrNull(CANCEL_JOIN_TIMEOUT_MS) { jobs.forEach { it.join() } }
            if (joined == null) MineLog.w(TAG, "取消生成超时，继续删除 ids=$ids")
        }

        // 全局记忆进度按消息 id 存：删库前先取回（只取选中路径，属卫生清理，取不全也不影响主链）
        val messageIds = ids.flatMap { sid ->
            runCatching { messageRepo.getTimeline(sid).messages.map { it.id } }.getOrDefault(emptyList())
        }

        sessionRepo.delete(ids)

        // 附属存储清理：文件/JSON 的读写挪到 IO（schedule/todo 是阻塞文件 IO），别占主线程
        withContext(Dispatchers.IO) {
            ids.forEach { sid ->
                runCatching { memory.deleteSessionMemory(sid) }
                runCatching { memory.clearRuns(MemoryScope.session(sid)) }
                runCatching { automation.deleteByAnchor(sid) }
                runCatching { todos.delete(sid) }
                runCatching { skinSnapshots.remove(sid) }
                runCatching { host.forgetSession(sid) }
            }
            if (messageIds.isNotEmpty()) {
                runCatching { memory.deleteGlobalProgressByMessages(messageIds) }
            }
        }
        // 主线程独占的两个：通知器与宿主的会话缓存/草稿/滚动表
        ids.forEach { sid ->
            runCatching { host.notifier.cancelForSession(sid) }
            host.sessions.evictSession(sid)
        }
        // 删中当前选中：回退到同助手最近一条有真实消息的会话；无真实会话才回新聊天
        if (selection.selectedSessionId.value in ids) {
            val aid = selection.currentAssistantId.value
            val fallback = if (aid.isBlank()) null
                else runCatching { sessionRepo.latestWithMessages(aid) }.getOrNull()
            if (fallback == null) selection.clearSession() else selection.selectSession(fallback.id)
        }
    }

    private companion object {
        const val TAG = "SessionDeletion"
        // 取消后等收尾的上限：正常只是半截落库的毫秒级；超时说明有工具没理取消。
        const val CANCEL_JOIN_TIMEOUT_MS = 5_000L
    }
}