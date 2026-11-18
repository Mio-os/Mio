package com.mine.minechat.feature.assistant

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.assistant.AssistantCardImport
import com.mine.minechat.core.domain.assistant.AssistantDeletion
import com.mine.minechat.core.domain.repository.MemoryRepository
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

// 助手列表页 VM 的依赖替身：布局期零调用的成员统一 TODO()，误碰即红。

// 记忆仓库：布局期零调用。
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
    ) = Unit
    override suspend fun reorder(scope: MemoryScope, category: MemoryCategory, orderedNames: List<String>) = Unit
    override suspend fun deleteSessionMemory(sessionId: String) = Unit
    override suspend fun deleteGlobalProgressByMessages(messageIds: List<String>) = Unit
    override fun runsFlow(scope: MemoryScope) = flowOf(emptyList<MemoryConsolidationRun>())
    override suspend fun clearRuns(scope: MemoryScope) = Unit
}

// 会话仓库：布局期零调用。
internal class LayoutSessionRepository : SessionRepository {
    override fun observeByAssistant(assistantId: String) = flowOf(emptyList<ChatSession>())
    override fun observeChildren(parentSessionId: String) = flowOf(emptyList<ChatSession>())
    override fun observeMainSessions() = flowOf(emptyList<ChatSession>())
    override fun observeMemorySessions(parentSessionId: String?) = flowOf(emptyList<ChatSession>())
    override fun observeMemorySessionsOfAssistant(assistantId: String) = flowOf(emptyList<ChatSession>())
    override suspend fun mainSessionIds(): List<String> = emptyList()
    override suspend fun sessionIdsOfAssistant(assistantId: String): List<String> = emptyList()
    override suspend fun getById(id: String): ChatSession? = TODO("布局测试不碰会话读写")
    override fun observeById(id: String) = flowOf(null)
    override suspend fun latestWithMessages(assistantId: String): ChatSession? = null
    override suspend fun upsert(session: ChatSession) = Unit
    override suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig) = Unit
    override suspend fun delete(id: String) = Unit
    override suspend fun delete(ids: List<String>) = Unit
    override suspend fun setPinned(id: String, pinned: Boolean) = Unit
    override suspend fun setPinned(ids: List<String>, pinned: Boolean) = Unit
    override suspend fun rename(id: String, title: String) = Unit
    override suspend fun touch(id: String) = Unit
    override suspend fun sweepOrphanChildren() = Unit
    override suspend fun sweepDerivedSessions(cutoff: Long): Int = 0
    override suspend fun sweepEmptySessions(keep: Collection<String>, graceMs: Long) = Unit
}

// 选中态持久化：恒空镜像（构造期只读 startupSnapshot，不落盘）。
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

// 自动化仓库：布局期零调用（AssistantDeletion 依赖垫片）。
internal class LayoutAutomationRepository : com.mine.minechat.core.domain.repository.AutomationRepository {
    override suspend fun copyTask(id: String, title: String) = error("Unused by this test")

    override fun observeConfigBase(anchorType: String, anchorId: String) = error("Unused by this test")
    override suspend fun createWithBindings(
        task: com.mine.minechat.core.model.AutomationTask, overrides: com.mine.minechat.core.model.AgentConfigOverrides,
        sessionAssistantId: String?,
    ) = error("Unused by this test")
    override suspend fun setScope(id: String, target: com.mine.minechat.core.model.AutomationTarget) = error("Unused by this test")
    override suspend fun claimRounds(task: com.mine.minechat.core.model.AutomationTask, sessionId: String, turns: List<Long>, threshold: Int): Boolean = error("Unexpected rounds claim")
    override suspend fun advanceSchedule(task: com.mine.minechat.core.model.AutomationTask, nextFireAt: Long?, firedAt: Long?): Boolean = error("Unexpected schedule advance")

    override val tasks: kotlinx.coroutines.flow.Flow<List<com.mine.minechat.core.model.AutomationTask>> get() = TODO("布局测试不碰任务读写")
    override suspend fun getById(id: String): com.mine.minechat.core.model.AutomationTask? = TODO("布局测试不碰任务读写")
    override suspend fun upsert(task: com.mine.minechat.core.model.AutomationTask) = TODO("布局测试不碰任务读写")
    override suspend fun delete(id: String) = TODO("布局测试不碰任务读写")
    override fun runsOf(taskId: String): kotlinx.coroutines.flow.Flow<List<com.mine.minechat.core.model.AutomationRun>> = TODO("布局测试不碰任务读写")
    override suspend fun recordRun(run: com.mine.minechat.core.model.AutomationRun) = TODO("布局测试不碰任务读写")
    override suspend fun clearRuns(taskId: String) = TODO("布局测试不碰任务读写")
    override suspend fun deleteByAnchor(anchorId: String) = Unit
    override suspend fun sweepRuns(cutoff: Long) = TODO("布局测试不碰任务读写")
}

// 组一个列表页 VM（seed 为空 = 空态分支）。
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
            automation = LayoutAutomationRepository(),
            todos = TodoListStore(),
            selection = ChatSelection(LayoutSelectionStore(), LayoutSessionRepository()),
        ),
    )
}
