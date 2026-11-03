package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.ScheduleRepository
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

/**
 * 删除会话的**唯一用例**（单删 / 多选删 / 内核删除口 [deleteAwait] 共用；UI 只触发、不拥有策略）。
 *
 * 顺序即契约：
 *  ① 墓碑登记（`writer.markDeleted`）——先于取消，挡住已越过挂起点的迟到落库；
 *  ② 按会话取消在飞生成并 **join**——生成管线的取消分支用 `NonCancellable` 落半截内容，
 *     不等它跑完就删行 = 迟到写撞 FK（这就是原删除只剩下 `FOREIGN KEY failed` 通知的根因）；
 *  ③ 事务删主库（会话子树 + config；消息由 FK 级联）；
 *  ④ 清会话级附属存储：memory.db 三张表、schedule JSON、todo 文件、换肤快照、通知；
 *  ⑤ 内存清场（缓存/草稿/滚动）+ 当前选中回新聊天。
 *
 * 为什么住在 feature 而不是 `SessionRepositoryImpl`：`core:repository` 看不到 `memory.db`
 * （独立库）也看不到 `ChatGenerationHost` 的 Job（feature 反向依赖是红线）。跨存储的策略
 * 只能由同时看得见两侧的层来编排；仓储只保留「事务 + 级联」这一半机制。
 *
 * 自带进程级 scope（不用 `viewModelScope`）：删除必须比抽屉/页面活得久，半截取消 = 半截删除。
 */
internal class SessionDeletion(
    private val host: ChatGenerationHost,
    private val sessionRepo: SessionRepository,
    private val messageRepo: MessageRepository,
    private val selection: ChatSelection,
    private val memory: MemoryRepository,
    private val schedules: ScheduleRepository,
    private val todos: TodoListStore,
    private val skinSnapshots: DisplaySkinSnapshotStore,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) {

    /** 发起删除（进程级协程；调用方不需要等待，Room Flow 会自行刷新列表）。 */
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

    /**
     * 挂起版删除（**内核删除口 [AgentKernel.deleteSession] 的完成语义需要 await**；抽屉仍走
     * [delete] 的进程级 fire-and-forget）。与 [delete] 共用同一策略体 [deleteNow]：
     * 全进程只允许这一条会话删除策略——历史教训 = `deleteSessionFn` 曾直连 `sessionRepo.delete`，
     * 只删主库行，memory / schedule / todo / 换肤 / run 记录等**会话级附属全部漏清**。
     * `withContext(Main.immediate)`：策略体末段（通知器 / 宿主缓存/草稿表）是主线程独占的。
     * 失败**向上抛**（内核调用方收异常比静默日志更有信息量；原直连实现同样会抛）。
     */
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
                runCatching { schedules.deleteBySession(sid) }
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
        if (selection.selectedSessionId.value in ids) selection.clearSession()
    }

    private companion object {
        const val TAG = "SessionDeletion"
        /** 取消后等收尾的上限：正常只是半截落库的毫秒级；超时说明有工具没理取消。 */
        const val CANCEL_JOIN_TIMEOUT_MS = 5_000L
    }
}