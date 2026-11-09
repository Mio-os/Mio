package com.mine.minechat.feature.automation

import com.mine.minechat.core.automation.engine.AutomationDispatcher
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.model.AutomationEvent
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

// 列表页 / 详情页 VM 契约（2026-11-09 路由化后）：启停落库、按 id 取任务并跟随热流、
// 事件条件开关增删、立即运行经派发口、删除清场并回调外壳弹栈。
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
    }

    @Test
    fun `列表启停开关落库`() = runTest(mainDispatcher) {
        val repo = Repo()
        repo.store.value = listOf(testTask("t1"))
        val vm = AutomationViewModel(repo)
        vm.toggleEnabled(repo.store.value.single(), false)
        advanceUntilIdle()
        assertFalse(repo.store.value.single().enabled, "关开关 = enabled 落 false")
    }

    @Test
    fun `详情页按 id 取任务且事件条件开关增删事件集`() = runTest(mainDispatcher) {
        val repo = Repo()
        repo.store.value = listOf(testTask("t1", trigger = AutomationTrigger.Event(setOf(AutomationEvent.APP_HIDDEN))))
        val vm = AutomationTaskViewModel(repo, FakeDispatcher())
        vm.load("t1")
        val job = launch { vm.task.collect {} }
        advanceUntilIdle()
        assertEquals("t1", vm.task.value?.id, "load 后按 id 现取")
        // 开一条
        vm.setTriggerEvent(AutomationEvent.TURN_FINISHED, true)
        advanceUntilIdle()
        val opened = repo.store.value.single().trigger as AutomationTrigger.Event
        assertEquals(
            setOf(AutomationEvent.APP_HIDDEN, AutomationEvent.TURN_FINISHED),
            opened.events,
            "开条件 = 事件集加项",
        )
        // 关一条
        vm.setTriggerEvent(AutomationEvent.APP_HIDDEN, false)
        advanceUntilIdle()
        val closed = repo.store.value.single().trigger as AutomationTrigger.Event
        assertEquals(setOf(AutomationEvent.TURN_FINISHED), closed.events, "关条件 = 事件集删项（OR 组合）")
        job.cancel()
    }

    @Test
    fun `立即运行经派发口且删除清场回调`() = runTest(mainDispatcher) {
        val repo = Repo()
        repo.store.value = listOf(testTask("t1"))
        val dispatcher = FakeDispatcher()
        val vm = AutomationTaskViewModel(repo, dispatcher)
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
}

// 测试任务样本（三个 VM 测试文件共用）
internal fun testTask(
    id: String,
    title: String = "t",
    trigger: AutomationTrigger = AutomationTrigger.After(60),
) = AutomationTask(
    id = id,
    title = title,
    prompt = "p",
    trigger = trigger,
    anchorType = "GLOBAL",
    anchorId = "",
    execution = ExecutionKind.ISOLATED,
    returnPolicy = ReturnPolicy.SILENT,
)
