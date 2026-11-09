package com.mine.minechat.feature.automation

import com.mine.minechat.core.automation.engine.AutomationDispatcher
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.model.AutomationRun
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.AutomationTrigger
import com.mine.minechat.core.model.ExecutionKind
import com.mine.minechat.core.model.ReturnPolicy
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
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

// 列表页 / 详情页 VM 契约（2026-11-09 v2）：启停落库、按 id 取任务并跟随热流、
// 立即运行经派发口、删除清场并回调外壳弹栈。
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

    internal class FakeDispatcher : AutomationDispatcher {
        val fired = mutableListOf<String>()
        override fun runNow(taskId: String) {
            fired += taskId
        }

        override fun evaluateRoundsColdStart() = Unit
    }

    @Test
    fun `列表三点删除清场`() = runTest(mainDispatcher) {
        val repo = Repo()
        repo.store.value = listOf(testTask("t1"), testTask("t2"))
        val vm = AutomationViewModel(repo)
        vm.delete(repo.store.value.first())
        advanceUntilIdle()
        assertEquals(listOf("t2"), repo.store.value.map { it.id }, "删除只清目标行")
    }

    @Test
    fun `详情页按 id 取任务`() = runTest(mainDispatcher) {
        val repo = Repo()
        repo.store.value = listOf(testTask("t1"))
        val vm = taskVm(repo, FakeDispatcher())
        vm.load("t1")
        val job = launch { vm.task.collect {} }
        advanceUntilIdle()
        assertEquals("t1", vm.task.value?.id, "load 后按 id 现取")
        job.cancel()
    }

    @Test
    fun `立即运行经派发口且删除清场回调`() = runTest(mainDispatcher) {
        val repo = Repo()
        repo.store.value = listOf(testTask("t1"))
        val dispatcher = FakeDispatcher()
        val vm = taskVm(repo, dispatcher)
        vm.load("t1")
        val job = launch { vm.task.collect {} }
        advanceUntilIdle()
        vm.runNow()
        assertEquals(listOf("t1"), dispatcher.fired, "runNow 走 AutomationDispatcher 口")
        var deleted = false
        vm.delete { deleted = true }
        advanceUntilIdle()
        assertTrue(deleted, "删除后回调外壳弹回列表")
        assertTrue(repo.store.value.isEmpty(), "删除清场")
        job.cancel()
    }

    @Test
    fun `详情页字段写入按字段拆开互不覆盖`() = runTest(mainDispatcher) {
        val repo = Repo()
        repo.store.value = listOf(testTask("t1"))
        val vm = taskVm(repo, FakeDispatcher())
        vm.load("t1")
        val job = launch { vm.task.collect {} }
        advanceUntilIdle()
        vm.saveTriggers(listOf(AutomationTrigger.Daily("09:00", "Asia/Shanghai")))
        advanceUntilIdle()
        vm.setModel("m1")
        advanceUntilIdle()
        vm.setToolGroups(listOf("memory"))
        advanceUntilIdle()
        val updated = repo.store.value.single()
        assertEquals(1, updated.triggers.size, "触发整组替换")
        assertTrue(updated.triggers.single() is AutomationTrigger.Daily)
        assertEquals("m1", updated.modelId, "模型写入")
        assertEquals(listOf("memory"), updated.toolGroups, "工具写入")
        job.cancel()
    }

    @Test
    fun `工具页清单按组归并`() {
        val vm = taskVm(
            Repo(),
            FakeDispatcher(),
            FakeToolCatalog(
                listOf(
                    fakeTool("memory_read", "memory"),
                    fakeTool("memory_write", "memory"),
                    fakeTool("agent_run", "agent"),
                ),
            ),
        )
        assertEquals(
            listOf(AutomationToolSet("memory", 2), AutomationToolSet("agent", 1)).toSet(),
            vm.toolSets.toSet(),
            "同组工具归并成一组，组内计数",
        )
    }

    // 详情族 VM 的构造口（模型/预设/工具目录走共用 fake）
    private fun taskVm(
        repo: AutomationRepository,
        dispatcher: AutomationDispatcher,
        catalog: FakeToolCatalog = FakeToolCatalog(),
    ) = AutomationTaskViewModel(repo, dispatcher, FakeModelRepo(), FakePresetRepo(), catalog)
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
    prompt = "p",
    triggers = listOf(trigger),
    anchorType = "GLOBAL",
    anchorId = "",
    execution = execution,
    returnPolicy = ReturnPolicy.SILENT,
)
