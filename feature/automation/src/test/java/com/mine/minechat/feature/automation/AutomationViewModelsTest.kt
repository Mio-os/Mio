package com.mine.minechat.feature.automation

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

// 详情 VM 边界契约：任务被删后热流归 null——详情页走骨架分支，不崩、不残留旧任务。
@OptIn(ExperimentalCoroutinesApi::class)
class AutomationViewModelsTest {

    private val mainDispatcher = StandardTestDispatcher()

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `任务被删后详情热流归 null`() = runTest(mainDispatcher) {
        val repo = AutomationViewModelTest.Repo()
        repo.store.value = listOf(testTask("t1"))
        val vm = AutomationTaskViewModel(
            repo,
            FakeAssistantRepo(),
            FakeModelRepo(),
            FakePresetRepo(),
            FakeAutomationSessions(),
        )
        vm.load("t1")
        val job = launch { vm.task.collect {} }
        advanceUntilIdle()
        assertEquals("t1", vm.task.value?.id)
        repo.store.value = emptyList()
        advanceUntilIdle()
        assertNull(vm.task.value, "任务被删 = 详情页骨架兜底")
        job.cancel()
    }
    @Test
    fun `详情连续修改名称和模型不会覆盖其他配置`() = runTest(mainDispatcher) {
        val repo = AutomationViewModelTest.Repo()
        repo.store.value = listOf(testTask("t1", title = "原名称"))
        val vm = AutomationTaskViewModel(repo, FakeAssistantRepo(), FakeModelRepo(), FakePresetRepo(), FakeAutomationSessions())
        vm.load("t1")

        vm.setTitle("新名称")
        vm.saveConfig { it.copy(modelId = "m1") }
        advanceUntilIdle()

        assertEquals("新名称", repo.store.value.single().title)
        assertEquals("m1", repo.store.value.single().modelId)
    }
}
