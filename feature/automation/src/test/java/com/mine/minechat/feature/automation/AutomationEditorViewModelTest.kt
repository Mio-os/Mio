package com.mine.minechat.feature.automation

import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.model.AutomationKind
import com.mine.minechat.core.model.AutomationTrigger
import com.mine.minechat.core.model.ExecutionKind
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

// 编辑器 VM 契约（2026-11-10 收口）：新建不等库直接 Ready(null)、保存全量落库；
// 编辑既有任务先加载库快照再保存更新；SYSTEM 任务身份锁（标题/提示词/类型/范围锁死，
// 触发器与三件套可改）。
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

    private fun editorVm(repo: AutomationRepository, sessions: FakeAutomationSessions = FakeAutomationSessions()) = AutomationEditorViewModel(
        repo = repo,
        assistantRepo = FakeAssistantRepo(),
        modelRepo = FakeModelRepo(),
        presetRepo = FakePresetRepo(),
        sessions = sessions,
    )

    @Test
    fun `新建全量落库`() = runTest(mainDispatcher) {
        val repo = AutomationViewModelTest.Repo()
        val vm = editorVm(repo)
        vm.load(null)
        assertEquals(AutomationEditorState.Ready(null), vm.state.value, "新建不等库，直接 Ready(null)")
        var saved = false
        vm.save(
            existingId = null,
            title = "日报",
            execution = ExecutionKind.DELIVER,
            anchorType = "ASSISTANT",
            anchorId = "a1",
            triggers = listOf(AutomationTrigger.Daily("09:00", "Asia/Shanghai")),
            modelId = "",
            presetId = "p1",
            toolGroups = listOf("memory"),
            onSaved = { saved = true },
        )
        advanceUntilIdle()
        assertTrue(saved, "保存后回调外壳弹栈")
        val task = repo.store.value.single()
        assertEquals("日报", task.title)
        assertEquals("", task.prompt)
        assertEquals("p1", task.presetId)
        assertEquals(ExecutionKind.DELIVER, task.execution, "主线程型")
        assertEquals("ASSISTANT", task.anchorType, "指定助手锚")
        assertEquals("a1", task.anchorId)
        assertEquals(1, task.triggers.size, "触发器集合")
        assertEquals(listOf("memory"), task.toolGroups, "工具组")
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
            execution = ExecutionKind.CHILD,
            anchorType = "GLOBAL",
            anchorId = "",
            triggers = listOf(AutomationTrigger.Rounds(3)),
            modelId = "m1",
            presetId = "p1",
            toolGroups = emptyList(),
            onSaved = {},
        )
        advanceUntilIdle()
        val updated = repo.store.value.single()
        assertEquals("新", updated.title)
        assertEquals(ExecutionKind.CHILD, updated.execution)
        assertEquals(listOf(AutomationTrigger.Rounds(3)), updated.triggers, "触发器集合更新")
        assertEquals("m1", updated.modelId, "模型更新")
        assertEquals(1, repo.store.value.size, "编辑不新增行")
    }

    @Test
    fun `内置任务共享编辑配置并保留系统身份`() = runTest(mainDispatcher) {
        val repo = AutomationViewModelTest.Repo()
        val systemTask = testTask("sys", title = "记忆沉淀").copy(
            kind = AutomationKind.SYSTEM,
        )
        repo.store.value = listOf(systemTask)
        val vm = editorVm(repo)
        vm.load("sys")
        advanceUntilIdle()
        vm.save(
            existingId = "sys",
            title = "改名尝试",
            execution = ExecutionKind.DELIVER,
            anchorType = "ASSISTANT",
            anchorId = "a1",
            triggers = listOf(AutomationTrigger.Rounds(10), AutomationTrigger.Daily("03:00", "Asia/Shanghai")),
            modelId = "m9",
            presetId = "p9",
            toolGroups = listOf("memory"),
            onSaved = {},
        )
        advanceUntilIdle()
        val updated = repo.store.value.single()
        assertEquals("改名尝试", updated.title)
        assertEquals(AutomationKind.SYSTEM, updated.kind)
        assertEquals(systemTask.prompt, updated.prompt)
        assertEquals(ExecutionKind.DELIVER, updated.execution)
        assertEquals("ASSISTANT", updated.anchorType)
        assertEquals(2, updated.triggers.size, "触发器集合用户可改")
        assertEquals("m9", updated.modelId, "三件套可改")
        assertEquals("p9", updated.presetId)
    }

    @Test
    fun `session creation stamps the route target and refuses a deleted session`() = runTest(mainDispatcher) {
        val repo = AutomationViewModelTest.Repo()
        val sessions = FakeAutomationSessions(com.mine.minechat.core.model.ChatSession("s1", "Chat"))
        val vm = editorVm(repo, sessions)
        var missing = false
        fun save() = vm.save(
            existingId = null, title = "Scoped",
            execution = ExecutionKind.DELIVER, anchorType = "GLOBAL", anchorId = "wrong",
            triggers = listOf(AutomationTrigger.Rounds(5)), modelId = "", presetId = "p1",
            toolGroups = emptyList(), onSaved = {}, anchorSessionId = "s1", onMissingTarget = { missing = true },
        )
        save()
        advanceUntilIdle()
        val created = repo.store.value.single()
        assertEquals("SESSION", created.anchorType)
        assertEquals("s1", created.anchorId)

        sessions.current.value = null
        save()
        advanceUntilIdle()
        assertTrue(missing)
        assertEquals(listOf(created), repo.store.value)
    }
    @Test
    fun `cannot save a task without an existing preset`() = runTest(mainDispatcher) {
        val repo = AutomationViewModelTest.Repo()
        var invalid = false
        editorVm(repo).save(
            existingId = null, title = "配置", execution = ExecutionKind.INJECT,
            anchorType = "GLOBAL", anchorId = "", triggers = listOf(AutomationTrigger.Rounds(1)),
            modelId = "", presetId = "", toolGroups = emptyList(),
            onSaved = { error("没有绑定预设的任务不能保存") }, onInvalid = { invalid = true },
        )
        advanceUntilIdle()
        assertTrue(invalid)
        assertTrue(repo.store.value.isEmpty())
    }
    @Test
    fun `new task leaves execution scope and preset for the user`() = runTest(mainDispatcher) {
        val vm = editorVm(AutomationViewModelTest.Repo())
        vm.initializeDraft(existing = null, anchorSessionId = null)

        assertEquals("", vm.draftName)
        assertEquals("", vm.draft.anchorType)
        assertEquals("", vm.draft.presetId)
        assertTrue(vm.draft.toolGroups.isEmpty())
        assertTrue(!vm.draftExecutionSelected)
    }

    @Test
    fun `工具页修改保持新建草稿和其他参数`() = runTest(mainDispatcher) {
        val vm = editorVm(AutomationViewModelTest.Repo())
        vm.initializeDraft(existing = null, anchorSessionId = "s1")
        vm.draftName = "每轮总结"
        vm.draftExecutionSelected = true
        vm.draft = vm.draft.copy(presetId = "p1", modelId = "m1")
        vm.draftTriggers = formStateOf(listOf(AutomationTrigger.Rounds(2)))

        vm.toggleDraftTool("memory", true)
        vm.initializeDraft(existing = null, anchorSessionId = "s1")

        assertEquals("每轮总结", vm.draftName)
        assertTrue(vm.draftExecutionSelected)
        assertEquals("p1", vm.draft.presetId)
        assertEquals("m1", vm.draft.modelId)
        assertEquals("s1", vm.draft.anchorId)
        assertEquals(listOf("memory"), vm.draft.toolGroups)
        assertEquals(listOf(AutomationTrigger.Rounds(2)), buildTriggers(vm.draftTriggers).triggers)
        vm.toggleDraftTool("memory", false)
        assertTrue(vm.draft.toolGroups.isEmpty())
    }
}