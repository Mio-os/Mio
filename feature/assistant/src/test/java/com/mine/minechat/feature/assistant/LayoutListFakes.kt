package com.mine.minechat.feature.assistant

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.assistant.AssistantCardImport
import com.mine.minechat.core.domain.assistant.AssistantDeletion
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.domain.repository.ScheduleRepository
import com.mine.minechat.core.domain.repository.SelectionStore
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.tool.TodoListStore
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.MemoryWriteResult
import com.mine.minechat.core.model.Schedule
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.StartupSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf

/**
 * 助手**列表页**（`AssistantScreen`）的 VM 依赖替身。
 *
 * 列表页的 VM 收 6 个依赖，其中 `AssistantDeletion` 是具体类（非接口）⇒ 连它的两个依赖
 * （记忆仓库 / 选中态）也得一起构造出来。这些成员在布局期**一次都不会被调用**
 * （不点任何东西），故统一 `TODO()`：一旦哪天布局期真的碰了写路径，测试会以
 * `NotImplementedError` 红掉——比静默通过更有价值。
 */

/** 记忆仓库：布局期零调用。 */
internal class LayoutMemoryRepository : MemoryRepository {
    override fun filesFlow(scope: MemoryScope) = flowOf(emptyList<MemoryFile>())
    override suspend fun getFiles(scope: MemoryScope): List<MemoryFile> = TODO("布局测试不碰记忆读写")
    override suspend fun getFile(scope: MemoryScope, category: MemoryCategory, name: String): MemoryFile? =
        TODO("布局测试不碰记忆读写")
    override suspend fun writeFile(
        scope: MemoryScope,
        category: MemoryCategory,
        name: String,
        content: String,
        ifVersion: String?,
    ): MemoryWriteResult = TODO("布局测试不碰记忆读写")
    override suspend fun replaceInFile(
        scope: MemoryScope,
        category: MemoryCategory,
        name: String,
        oldStr: String,
        newStr: String,
        ifVersion: String?,
    ): MemoryWriteResult = TODO("布局测试不碰记忆读写")
    override suspend fun appendToFile(
        scope: MemoryScope,
        category: MemoryCategory,
        name: String,
        line: String,
        ifVersion: String?,
    ): MemoryWriteResult = TODO("布局测试不碰记忆读写")
    override suspend fun deleteFile(
        scope: MemoryScope,
        category: MemoryCategory,
        name: String,
        ifVersion: String?,
    ): MemoryWriteResult = TODO("布局测试不碰记忆读写")
    override suspend fun updateFileFields(
        scope: MemoryScope,
        category: MemoryCategory,
        name: String,
        newName: String,
        description: String,
        aliases: List<String>,
        body: String,
    ): MemoryWriteResult = TODO("布局测试不碰记忆读写")
    override suspend fun deleteScopeFiles(scope: MemoryScope) = Unit
    override suspend fun setPinned(
        scope: MemoryScope,
        category: MemoryCategory,
        name: String,
        pinned: Boolean,
        sortOrder: Int,
    ) = Unit
    override suspend fun reorderPinned(scope: MemoryScope, category: MemoryCategory, orderedNames: List<String>) = Unit
    override suspend fun deleteSessionMemory(sessionId: String) = Unit
    override suspend fun deleteGlobalProgressByMessages(messageIds: List<String>) = Unit
    override fun runsFlow(scope: MemoryScope) = flowOf(emptyList<MemoryConsolidationRun>())
    override suspend fun clearRuns(scope: MemoryScope) = Unit
}

/** 会话仓库：布局期零调用。 */
internal class LayoutSessionRepository : SessionRepository {
    override fun observeByAssistant(assistantId: String) = flowOf(emptyList<ChatSession>())
    override fun observeChildren(parentSessionId: String) = flowOf(emptyList<ChatSession>())
    override suspend fun sessionIdsOfAssistant(assistantId: String): List<String> = emptyList()
    override suspend fun getById(id: String): ChatSession? = TODO("布局测试不碰会话读写")
    override fun observeById(id: String) = flowOf(null)
    override suspend fun upsert(session: ChatSession) = Unit
    override suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig) = Unit
    override suspend fun delete(id: String) = Unit
    override suspend fun delete(ids: List<String>) = Unit
    override suspend fun setPinned(id: String, pinned: Boolean) = Unit
    override suspend fun setPinned(ids: List<String>, pinned: Boolean) = Unit
    override suspend fun rename(id: String, title: String) = Unit
    override suspend fun touch(id: String) = Unit
    override suspend fun sweepOrphanChildren() = Unit
    override suspend fun sweepEmptySessions(keep: Collection<String>, graceMs: Long) = Unit
}

/** 选中态持久化：恒空镜像（`ChatSelection` 构造期只读 [startupSnapshot]，不落盘）。 */
internal class LayoutSelectionStore : SelectionStore {
    override val modelId = MutableStateFlow("")
    override val assistantId = MutableStateFlow("")
    override val sessionId = MutableStateFlow("")
    override suspend fun setModelId(id: String) = Unit
    override suspend fun setAssistantId(id: String) = Unit
    override suspend fun setSessionId(id: String) = Unit
    override suspend fun setAssistantAndSession(assistantId: String, sessionId: String) = Unit
    override fun startupSnapshot(): StartupSnapshot = StartupSnapshot()
    override fun syncStartupMirror(snapshot: StartupSnapshot) = Unit
}

/** 定时唤醒仓库：布局期零调用（AssistantDeletion 新增依赖的垫片）。 */
internal class LayoutScheduleRepository : ScheduleRepository {
    override suspend fun all(): List<Schedule> = TODO("布局测试不碰日程读写")
    override suspend fun get(id: String): Schedule? = TODO("布局测试不碰日程读写")
    override suspend fun add(schedule: Schedule) = TODO("布局测试不碰日程读写")
    override suspend fun update(schedule: Schedule) = TODO("布局测试不碰日程读写")
    override suspend fun delete(id: String) = TODO("布局测试不碰日程读写")
    override suspend fun deleteBySession(sessionId: String) = Unit
}

/** 组一个列表页 VM（[seed] 为空 = 空态分支）。 */
internal fun layoutListViewModel(seed: List<Assistant> = emptyList()): AssistantViewModel {
    val assistantRepo = LayoutAssistantRepository(seed)
    val worldBookRepo = LayoutWorldBookRepository()
    val regexRepo = LayoutRegexRepository()
    return AssistantViewModel(
        assistantRepo = assistantRepo,
        modelRepo = LayoutModelRepository(),
        worldBookRepo = worldBookRepo,
        regexRepo = regexRepo,
        cardImport = AssistantCardImport(assistantRepo, worldBookRepo, regexRepo),
        deletion = AssistantDeletion(
            assistantRepo = assistantRepo,
            memoryRepo = LayoutMemoryRepository(),
            sessionRepo = LayoutSessionRepository(),
            schedules = LayoutScheduleRepository(),
            todos = TodoListStore(),
            selection = ChatSelection(LayoutSelectionStore(), LayoutSessionRepository()),
        ),
    )
}