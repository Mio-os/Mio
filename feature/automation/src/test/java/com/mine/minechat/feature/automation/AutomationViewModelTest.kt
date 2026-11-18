package com.mine.minechat.feature.automation

import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.domain.repository.AutomationScopeResult
import com.mine.minechat.core.model.AutomationRun
import com.mine.minechat.core.model.AutomationTarget
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.AutomationTrigger
import com.mine.minechat.core.model.ExecutionKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

// 列表页 / 详情页 VM 契约（2026-11-10 单页化）：启停落库、按 id 取任务并跟随热流、
// 执行类型与范围就地可改（内置任务不再写死）、字段写入互不覆盖。
// 详情页不再有「立即运行 / 删除」入口（启用即进调度器生命周期；删除归列表页三点菜单）。
@OptIn(ExperimentalCoroutinesApi::class)
class AutomationViewModelTest {

    private val mainDispatcher = StandardTestDispatcher()

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // 内存仓库（StateFlow 即真相）
    internal class Repo : AutomationRepository {
        override suspend fun copyTask(id: String, title: String) = error("Unused by this test")

        override fun observeConfigBase(anchorType: String, anchorId: String) = error("Unused by this test")
        override suspend fun createWithBindings(
            task: AutomationTask, overrides: com.mine.minechat.core.model.AgentConfigOverrides,
            sessionAssistantId: String?,
        ) = error("Unused by this test")

        override suspend fun setScope(id: String, target: AutomationTarget): AutomationScopeResult {
            val task = getById(id) ?: return AutomationScopeResult.MISSING_TASK
            upsert(task.copy(anchorType = target.anchorType, anchorId = target.anchorId))
            return AutomationScopeResult.APPLIED
        }

        override suspend fun claimRounds(task: AutomationTask, sessionId: String, turns: List<Long>, threshold: Int): Boolean = error("Unexpected rounds claim")
        override suspend fun advanceSchedule(task: AutomationTask, nextFireAt: Long?, firedAt: Long?): Boolean = error("Unexpected schedule advance")

        val store = MutableStateFlow<List<AutomationTask>>(emptyList())
        val runStore = MutableStateFlow<List<AutomationRun>>(emptyList())

        override val tasks: Flow<List<AutomationTask>> = store
        override suspend fun getById(id: String): AutomationTask? = store.value.firstOrNull { it.id == id }
        override suspend fun upsert(task: AutomationTask) {
            store.value = (store.value.filterNot { it.id == task.id }) + task
        }

        override suspend fun delete(id: String) {
            store.value = store.value.filterNot { it.id == id }
        }

        override fun runsOf(taskId: String): Flow<List<AutomationRun>> = runStore
        override suspend fun recordRun(run: AutomationRun) = Unit
        override suspend fun clearRuns(taskId: String) = Unit
        override suspend fun deleteByAnchor(anchorId: String) = Unit
        override suspend fun sweepRuns(cutoff: Long) = Unit
    }

    @Test
    fun `列表三点删除清场`() = runTest(mainDispatcher) {
        val repo = Repo()
        repo.store.value = listOf(testTask("t1"), testTask("t2"))
        val vm = AutomationViewModel(repo, FakeAutomationSessions())
        vm.delete(repo.store.value.first())
        advanceUntilIdle()
        assertEquals(listOf("t2"), repo.store.value.map { it.id }, "删除只清目标行")
    }

    @Test
    fun `详情页按 id 取任务`() = runTest(mainDispatcher) {
        val repo = Repo()
        repo.store.value = listOf(testTask("t1"))
        val vm = taskVm(repo)
        vm.load("t1")
        val job = launch { vm.task.collect {} }
        advanceUntilIdle()
        assertEquals("t1", vm.task.value?.id, "load 后按 id 现取")
        job.cancel()
    }

    @Test
    fun `内置任务共用执行类型和范围的保存入口`() = runTest(mainDispatcher) {
        val repo = Repo()
        repo.store.value = listOf(
            testTask("t1").copy(
                kind = com.mine.minechat.core.model.AutomationKind.SYSTEM,
                action = com.mine.minechat.core.model.AutomationAction.MEMORY_CONSOLIDATE,
                execution = ExecutionKind.CHILD,
                anchorType = "GLOBAL",
                anchorId = "",
            ),
        )
        val vm = taskVm(repo)
        vm.load("t1")
        val job = launch { vm.task.collect {} }
        advanceUntilIdle()
        vm.saveConfig { it.copy(execution = ExecutionKind.DELIVER) }
        advanceUntilIdle()
        assertEquals(ExecutionKind.DELIVER, repo.store.value.single().execution, "执行类型就地可切")
        assertEquals(AutomationScopeResult.APPLIED, vm.setScope(AutomationTarget.Session("s1", "a1")))
        advanceUntilIdle()
        val updated = repo.store.value.single()
        assertEquals("SESSION", updated.anchorType)
        assertEquals("s1", updated.anchorId)
        assertEquals(com.mine.minechat.core.model.AutomationKind.SYSTEM, updated.kind)
        assertEquals(com.mine.minechat.core.model.AutomationAction.MEMORY_CONSOLIDATE, updated.action)
        job.cancel()
    }

    @Test
    fun `详情页字段写入按字段拆开互不覆盖`() = runTest(mainDispatcher) {
        val repo = Repo()
        val legacyCron = AutomationTrigger.Cron("*/0 * * * *", "Asia/Shanghai")
        val daily = AutomationTrigger.Daily("09:00", "Asia/Shanghai")
        repo.store.value = listOf(testTask("t1").copy(triggers = listOf(legacyCron), nextFireAt = 100))
        val vm = taskVm(repo)
        vm.load("t1")
        val job = launch { vm.task.collect {} }
        advanceUntilIdle()
        vm.saveTrigger(formStateOf(listOf(daily)), TriggerKind.DAILY)
        advanceUntilIdle()
        vm.saveConfig { it.copy(modelId = "m1") }
        advanceUntilIdle()
        vm.toggleToolGroup("memory", true)
        advanceUntilIdle()
        val updated = repo.store.value.single()
        assertEquals(listOf(legacyCron, daily), updated.triggers)
        assertEquals(null, updated.nextFireAt)
        assertEquals("m1", updated.modelId, "模型写入")
        assertEquals(listOf("memory"), updated.toolGroups, "工具写入")
        job.cancel()
    }

    @Test
    fun `工具组开关写入去重移除`() = runTest(mainDispatcher) {
        val repo = Repo()
        repo.store.value = listOf(testTask("t1"))
        val vm = taskVm(repo)
        vm.load("t1")
        val job = launch { vm.task.collect {} }
        advanceUntilIdle()
        vm.toggleToolGroup("memory", true)
        advanceUntilIdle()
        vm.toggleToolGroup("memory", true)
        advanceUntilIdle()
        assertEquals(listOf("memory"), repo.store.value.single().toolGroups, "重复开 = 去重不叠行")
        vm.toggleToolGroup("memory", false)
        advanceUntilIdle()
        assertEquals(emptyList<String>(), repo.store.value.single().toolGroups, "关 = 移除")
        job.cancel()
    }

    @Test
    fun `detail can disable a session task while keeping the original target`() = runTest(mainDispatcher) {
        val repo = Repo()
        repo.store.value = listOf(testTask("local").copy(anchorType = "SESSION", anchorId = "s1"))
        val vm = taskVm(repo)
        vm.load("local")
        vm.saveConfig { it.copy(enabled = false) }
        advanceUntilIdle()
        val updated = repo.store.value.single()
        assertEquals("SESSION", updated.anchorType)
        assertEquals("s1", updated.anchorId)
        assertEquals(false, updated.enabled)
    }

    // 详情族 VM 的构造口（助手/模型/预设走共用 fake）
    private fun taskVm(repo: AutomationRepository) = AutomationTaskViewModel(
        repo,
        FakeAssistantRepo(),
        FakeModelRepo(),
        FakePresetRepo(),
        FakeAutomationSessions(),
    )

    @Test
    fun `session rules show only their own and inherited settings and global deletion removes the same entry`() = runTest(mainDispatcher) {
        val repo = Repo()
        val session = com.mine.minechat.core.model.ChatSession("s1", "Chat", assistantId = "a1")
        val local = testTask("own").copy(anchorType = "SESSION", anchorId = "s1")
        val otherSession = local.copy(id = "other-session", anchorId = "s2")
        val assistant = testTask("assistant").copy(anchorType = "ASSISTANT", anchorId = "a1")
        val otherAssistant = assistant.copy(id = "other-assistant", anchorId = "a2")
        val system = testTask("system").copy(kind = com.mine.minechat.core.model.AutomationKind.SYSTEM, anchorType = "GLOBAL")
        repo.store.value = listOf(otherSession, assistant, system, otherAssistant, local)
        val vm = AutomationViewModel(repo, FakeAutomationSessions(session))

        assertEquals(listOf(local, assistant, system), sessionRules(repo.store.value, session))
        vm.delete(system)
        vm.delete(local)
        advanceUntilIdle()
        assertEquals(listOf(assistant, system), sessionRules(repo.store.value, session))
        assertEquals(listOf(otherSession, assistant, system, otherAssistant), repo.store.value)
    }
}

// 测试任务样本（三个 VM 测试文件共用）
internal fun testTask(
    id: String,
    title: String = "t",
    trigger: AutomationTrigger = AutomationTrigger.Rounds(6),
    execution: ExecutionKind = ExecutionKind.CHILD,
) = AutomationTask(
    id = id,
    title = title,
    triggers = listOf(trigger),
    anchorType = "GLOBAL",
    anchorId = "",
    execution = execution,
)
