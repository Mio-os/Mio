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

// 自动化页 VM 契约（2026-11-09 D3/D4）：页面状态机 + 新建用户任务（GLOBAL/ISOLATED 钉死）+
// 启停/删除/立即运行（经 AutomationDispatcher 口）。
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
    private class Repo : AutomationRepository {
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
    fun `事件条件开关增删事件集`() = runTest(mainDispatcher) {
        val repo = Repo()
        val vm = AutomationViewModel(repo, FakeDispatcher())
        val trigger = AutomationTrigger.Event(setOf(AutomationEvent.APP_HIDDEN))
        vm.saveTask(null, "t", "p", trigger)
        advanceUntilIdle()
        val task = repo.store.value.single()
        // 开一条
        vm.setTriggerEvent(task, AutomationEvent.TURN_FINISHED, true)
        advanceUntilIdle()
        val opened = repo.store.value.single().trigger as AutomationTrigger.Event
        assertEquals(setOf(AutomationEvent.APP_HIDDEN, AutomationEvent.TURN_FINISHED), opened.events, "开条件 = 事件集加项")
        // 关一条
        vm.setTriggerEvent(repo.store.value.single(), AutomationEvent.APP_HIDDEN, false)
        advanceUntilIdle()
        val closed = repo.store.value.single().trigger as AutomationTrigger.Event
        assertEquals(setOf(AutomationEvent.TURN_FINISHED), closed.events, "关条件 = 事件集删项（OR 组合）")
    }

    private class FakeDispatcher : AutomationDispatcher {
        val fired = mutableListOf<String>()
        override fun runNow(taskId: String) {
            fired += taskId
        }
    }

    @Test
    fun `新建任务落库为用户任务且钉死全局锚独立轨`() = runTest(mainDispatcher) {
        val repo = Repo()
        val vm = AutomationViewModel(repo, FakeDispatcher())
        vm.saveTask(existingId = null, title = "日报", prompt = "总结今天", trigger = AutomationTrigger.Daily("09:00", "Asia/Shanghai"))
        advanceUntilIdle()
        val saved = repo.store.value.single()
        assertEquals("日报", saved.title)
        assertEquals("GLOBAL", saved.anchorType, "用户任务 M2 口径：全局锚")
        assertEquals(ExecutionKind.ISOLATED, saved.execution, "用户任务 M2 口径：独立轨")
        assertEquals(ReturnPolicy.SILENT, saved.returnPolicy)
        assertEquals(AutomationPage.ListPage, vm.page.value, "新建保存后回列表")
    }

    @Test
    fun `页面状态机详情编辑返回`() = runTest(mainDispatcher) {
        val repo = Repo()
        val vm = AutomationViewModel(repo, FakeDispatcher())
        vm.saveTask(null, "t", "p", AutomationTrigger.After(60))
        advanceUntilIdle()
        val id = repo.store.value.single().id
        vm.openTask(id)
        assertEquals(AutomationPage.DetailPage(id), vm.page.value)
        vm.openEditor(id)
        assertEquals(AutomationPage.EditorPage(id), vm.page.value)
        vm.back()
        assertEquals(AutomationPage.DetailPage(id), vm.page.value, "编辑态返回 = 详情")
        vm.back()
        assertEquals(AutomationPage.ListPage, vm.page.value, "详情返回 = 列表")
    }

    @Test
    fun `立即运行经派发口且删除清场`() = runTest(mainDispatcher) {
        val repo = Repo()
        val dispatcher = FakeDispatcher()
        val vm = AutomationViewModel(repo, dispatcher)
        vm.saveTask(null, "t", "p", AutomationTrigger.After(60))
        advanceUntilIdle()
        val id = repo.store.value.single().id
        vm.runNow(id)
        assertEquals(listOf(id), dispatcher.fired, "runNow 走 AutomationDispatcher 口")
        vm.deleteTask(id)
        advanceUntilIdle()
        assertTrue(repo.store.value.isEmpty(), "删除清场")
    }
}
