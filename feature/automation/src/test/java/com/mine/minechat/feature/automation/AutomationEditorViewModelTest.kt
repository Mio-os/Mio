package com.mine.minechat.feature.automation

import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.AutomationKind
import com.mine.minechat.core.model.AutomationRun
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.AutomationTrigger
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.ExecutionKind
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.SessionType
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

// 编辑器 VM 契约（2026-11-09 v2 四轴）：新建不等库直接 Ready(null)、保存四轴全量落库；
// 编辑既有任务先加载库快照（表单初值来源）再保存更新；SYSTEM 任务身份锁（触发器/三件套可改，
// 标题/提示词/类型/范围锁死）。
@OptIn(ExperimentalCoroutinesApi::class)
class AutomationEditorViewModelTest {

    private val mainDispatcher = StandardTestDispatcher()

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // ---- 候选源 fake（编辑器 VM 的五个构造参数）----

    private class FakeSessionRepo : SessionRepository {
        override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> = flowOf(emptyList())
        override fun observeMainSessions(): Flow<List<ChatSession>> = flowOf(emptyList())
        override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> = flowOf(emptyList())
        override fun observeMemorySessions(parentSessionId: String?): Flow<List<ChatSession>> = flowOf(emptyList())
        override fun observeMemorySessionsOfAssistant(assistantId: String): Flow<List<ChatSession>> = flowOf(emptyList())
        override suspend fun sessionIdsOfAssistant(assistantId: String): List<String> = emptyList()
        override suspend fun mainSessionIds(): List<String> = emptyList()
        override suspend fun getById(id: String): ChatSession? = null
        override fun observeById(id: String): Flow<ChatSession?> = flowOf(null)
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

    private class FakeAssistantRepo : AssistantRepository {
        override val assistants: Flow<List<Assistant>> = flowOf(emptyList())
        override fun assistantsSnapshot(): List<Assistant> = emptyList()
        override suspend fun assistantsNow(): List<Assistant> = emptyList()
        override suspend fun getById(id: String): Assistant? = null
        override suspend fun upsert(assistant: Assistant) = Unit
        override suspend fun delete(id: String) = Unit
        override suspend fun copy(id: String): Assistant? = null
        override suspend fun assistantConfig(id: String): SessionConfig = SessionConfig()
        override suspend fun updateAssistantConfig(id: String, transform: (SessionConfig) -> SessionConfig) = Unit
    }

    private class FakeModelRepo : ModelRepository {
        override val models: Flow<List<ModelInfo>> = flowOf(emptyList())
        override fun modelsSnapshot(): List<ModelInfo> = emptyList()
        override suspend fun getById(id: String): ModelInfo? = null
        override suspend fun getByProvider(providerId: String): List<ModelInfo> = emptyList()
        override suspend fun upsert(model: ModelInfo) = Unit
        override suspend fun delete(id: String) = Unit
    }

    private class FakePresetRepo : PresetRepository {
        override val presets: Flow<List<TavernPreset>> = flowOf(emptyList())
        override suspend fun getById(id: String): TavernPreset? = null
        override suspend fun upsert(preset: TavernPreset) = Unit
        override suspend fun delete(id: String) = Unit
    }

    private class FakeToolCatalog : ToolCatalog {
        override fun all(): List<Tool> = emptyList()
        override fun findByName(name: String): Tool? = null
        override suspend fun refreshMCP(serverIds: List<String>) = Unit
    }

    private fun editorVm(repo: AutomationRepository) = AutomationEditorViewModel(
        repo = repo,
        sessionRepo = FakeSessionRepo(),
        assistantRepo = FakeAssistantRepo(),
        modelRepo = FakeModelRepo(),
        presetRepo = FakePresetRepo(),
        toolCatalog = FakeToolCatalog(),
    )

    @Test
    fun `新建四轴全量落库`() = runTest(mainDispatcher) {
        val repo = AutomationViewModelTest.Repo()
        val vm = editorVm(repo)
        vm.load(null)
        assertEquals(AutomationEditorState.Ready(null), vm.state.value, "新建不等库，直接 Ready(null)")
        var saved = false
        vm.save(
            existingId = null,
            title = "日报",
            prompt = "总结今天",
            execution = ExecutionKind.DELIVER,
            anchorType = "SESSION",
            anchorId = "s1",
            triggers = listOf(AutomationTrigger.Daily("09:00", "Asia/Shanghai")),
            modelId = "",
            presetId = "",
            toolGroups = listOf("memory"),
            onSaved = { saved = true },
        )
        advanceUntilIdle()
        assertTrue(saved, "保存后回调外壳弹栈")
        val task = repo.store.value.single()
        assertEquals("日报", task.title)
        assertEquals(ExecutionKind.DELIVER, task.execution, "主线程型")
        assertEquals("SESSION", task.anchorType, "指定会话锚")
        assertEquals("s1", task.anchorId)
        assertEquals(1, task.triggers.size, "触发器集合")
        assertEquals(listOf("memory"), task.toolGroups, "三件套工具组")
        assertEquals(AutomationKind.USER, task.kind, "新建 = 用户任务")
    }

    @Test
    fun `编辑既有任务先加载快照再保存更新`() = runTest(mainDispatcher) {
        val repo = AutomationViewModelTest.Repo()
        repo.store.value = listOf(testTask("t1", title = "旧"))
        val vm = editorVm(repo)
        vm.load("t1")
        advanceUntilIdle()
        val ready = vm.state.value as AutomationEditorState.Ready
        assertEquals("旧", ready.task?.title, "编辑态初值来自库快照")
        vm.save(
            existingId = "t1",
            title = "新",
            prompt = "p2",
            execution = ExecutionKind.CHILD,
            anchorType = "GLOBAL",
            anchorId = "",
            triggers = listOf(AutomationTrigger.Rounds(3)),
            modelId = "m1",
            presetId = "",
            toolGroups = emptyList(),
            onSaved = {},
        )
        advanceUntilIdle()
        val updated = repo.store.value.single()
        assertEquals("新", updated.title)
        assertEquals(ExecutionKind.CHILD, updated.execution)
        assertEquals(listOf(AutomationTrigger.Rounds(3)), updated.triggers, "触发器集合更新")
        assertEquals("m1", updated.modelId, "三件套模型更新")
        assertEquals(1, repo.store.value.size, "编辑不新增行")
    }

    @Test
    fun `SYSTEM 任务身份锁：触发器与三件套可改，标题类型范围锁死`() = runTest(mainDispatcher) {
        val repo = AutomationViewModelTest.Repo()
        val systemTask = testTask("sys", title = "记忆沉淀").copy(
            kind = AutomationKind.SYSTEM,
            execution = ExecutionKind.MEMORY,
        )
        repo.store.value = listOf(systemTask)
        val vm = editorVm(repo)
        vm.load("sys")
        advanceUntilIdle()
        vm.save(
            existingId = "sys",
            title = "改名尝试",
            prompt = "改提示词尝试",
            execution = ExecutionKind.DELIVER,
            anchorType = "SESSION",
            anchorId = "s1",
            triggers = listOf(AutomationTrigger.Rounds(10), AutomationTrigger.Daily("03:00", "Asia/Shanghai")),
            modelId = "m9",
            presetId = "p9",
            toolGroups = listOf("memory"),
            onSaved = {},
        )
        advanceUntilIdle()
        val updated = repo.store.value.single()
        assertEquals("记忆沉淀", updated.title, "SYSTEM 标题锁死")
        assertEquals("p", updated.prompt, "SYSTEM 提示词锁死")
        assertEquals(ExecutionKind.MEMORY, updated.execution, "SYSTEM 类型锁死")
        assertEquals("GLOBAL", updated.anchorType, "SYSTEM 范围锁死")
        assertEquals(2, updated.triggers.size, "触发器集合用户可改")
        assertEquals("m9", updated.modelId, "三件套可改")
        assertEquals("p9", updated.presetId)
    }
}
