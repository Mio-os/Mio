package com.mine.minechat.feature.automation

import com.mine.minechat.core.model.AutomationTrigger
import com.mine.minechat.core.model.ExecutionKind
import com.mine.minechat.core.model.ReturnPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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

// 编辑器 VM 契约（2026-11-09 路由化后）：新建不等库直接 Ready(null)、保存钉死 GLOBAL·ISOLATED·SILENT；
// 编辑既有任务先加载库快照（表单初值来源）再保存更新，不新增行。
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

    @Test
    fun `新建任务落库为用户任务且钉死全局锚独立轨`() = runTest(mainDispatcher) {
        val repo = AutomationViewModelTest.Repo()
        val vm = AutomationEditorViewModel(repo)
        vm.load(null)
        assertEquals(AutomationEditorState.Ready(null), vm.state.value, "新建不等库，直接 Ready(null)")
        var saved = false
        vm.save(null, "日报", "总结今天", AutomationTrigger.Daily("09:00", "Asia/Shanghai")) { saved = true }
        advanceUntilIdle()
        assertTrue(saved, "保存后回调外壳弹栈")
        val savedTask = repo.store.value.single()
        assertEquals("日报", savedTask.title)
        assertEquals("GLOBAL", savedTask.anchorType, "用户任务 M2 口径：全局锚")
        assertEquals(ExecutionKind.ISOLATED, savedTask.execution, "用户任务 M2 口径：独立轨")
        assertEquals(ReturnPolicy.SILENT, savedTask.returnPolicy)
    }

    @Test
    fun `编辑既有任务先加载快照再保存更新`() = runTest(mainDispatcher) {
        val repo = AutomationViewModelTest.Repo()
        repo.store.value = listOf(testTask("t1", title = "旧"))
        val vm = AutomationEditorViewModel(repo)
        vm.load("t1")
        advanceUntilIdle()
        val ready = vm.state.value as AutomationEditorState.Ready
        assertEquals("旧", ready.task?.title, "编辑态初值来自库快照")
        vm.save("t1", "新", "p", AutomationTrigger.After(60)) {}
        advanceUntilIdle()
        assertEquals("新", repo.store.value.single().title)
        assertEquals(1, repo.store.value.size, "编辑不新增行")
    }
}
