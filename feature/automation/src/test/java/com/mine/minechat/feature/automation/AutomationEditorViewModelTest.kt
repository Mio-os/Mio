package com.mine.minechat.feature.automation

import com.mine.minechat.core.domain.repository.AutomationCreateResult
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.domain.session.AgentConfigResolver
import com.mine.minechat.core.model.AgentConfigOverrides
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.AutomationTarget
import com.mine.minechat.core.model.AutomationTrigger
import com.mine.minechat.core.model.SessionConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AutomationEditorViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeEach
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `草稿随范围切换并保留明确覆盖 重置覆盖恢复继承`() = runTest(dispatcher) {
        val repo = DraftRepo()
        val vm = editor(repo)
        vm.initializeDraft(anchorSessionId = null)
        assertEquals("", vm.draftName)
        assertEquals("", vm.draft.anchorType)
        assertFalse(vm.draftExecutionSelected)
        vm.setScope(AutomationTarget.All)
        advanceUntilIdle()
        assertEquals("global-preset", vm.bindingConfig?.values?.presetId)

        vm.writeBinding(SessionConfig::worldBookGroupIds) { it.copy(worldBookGroupIds = listOf("chosen-book")) }
        vm.writeBinding(SessionConfig::workenvId) { it.copy(workenvId = "chosen-workspace") }
        vm.setScope(AutomationTarget.Assistant("assistant"))
        advanceUntilIdle()
        assertEquals("assistant-preset", vm.bindingConfig?.values?.presetId)
        assertEquals(listOf("chosen-book"), vm.bindingConfig?.values?.worldBookGroupIds)
        assertEquals("chosen-workspace", vm.bindingConfig?.values?.workenvId)
        vm.writeBinding(SessionConfig::worldBookGroupIds)
        assertEquals(listOf("assistant-book"), vm.bindingConfig?.values?.worldBookGroupIds)
        assertTrue(repo.writes.isEmpty(), "保存表单前只改草稿")

        fillDraft(vm)
        vm.saveDraft({ assertNull(it) }, {})
        advanceUntilIdle()
        val (task, bindings) = repo.writes.single()
        assertEquals("ASSISTANT", task.anchorType)
        assertEquals("assistant", task.anchorId)
        assertEquals(mapOf(SessionConfig::workenvId.name to JsonPrimitive("chosen-workspace")), bindings.fields)
    }

    @Test
    fun `会话新建保留范围和跨页配置 并且只提交一次`() = runTest(dispatcher) {
        val repo = DraftRepo()
        val vm = editor(repo)
        vm.initializeDraft(anchorSessionId = "session")
        advanceUntilIdle()
        fillDraft(vm)
        vm.writeBinding(SessionConfig::presetId) { it.copy(presetId = "chosen-preset") }
        vm.toggleDraftTool("memory", true)
        vm.initializeDraft(anchorSessionId = "session")

        var saved = 0
        repeat(2) { vm.saveDraft({ assertNull(it) }, { saved++ }) }
        advanceUntilIdle()
        val (task, bindings) = repo.writes.single()
        assertEquals(1, saved)
        assertEquals("每轮总结", task.title)
        assertEquals("SESSION", task.anchorType)
        assertEquals("session", task.anchorId)
        assertEquals(listOf(AutomationTrigger.Rounds(2)), task.triggers)
        val values = AgentConfigResolver.automation(Global, task.id, bindings).values
        assertEquals("chosen-preset", values.presetId)
        assertEquals(listOf("memory"), values.localTools)
    }

    @Test
    fun `显式预设失效时停留在草稿`() = runTest(dispatcher) {
        val repo = DraftRepo(AutomationCreateResult.PRESET_REQUIRED)
        val vm = editor(repo)
        vm.initializeDraft(anchorSessionId = null)
        fillDraft(vm)
        var error: Int? = null
        vm.saveDraft({ error = it }) { error("失去有效预设时不得退出") }
        advanceUntilIdle()
        assertEquals(R.string.automation_preset_required, error)
        assertEquals("每轮总结", vm.draftName.trim())
        assertFalse(vm.saving)
    }

    @Test
    fun `指定会话把归属助手交给保存校验并只将会话作为任务目标`() = runTest(dispatcher) {
        val repo = DraftRepo()
        val vm = editor(repo)
        vm.initializeDraft(anchorSessionId = null)
        fillDraft(vm)
        vm.setScope(AutomationTarget.Session("s2", "target-assistant"))
        assertTrue(repo.writes.isEmpty())

        vm.saveDraft({ assertNull(it) }, {})
        advanceUntilIdle()
        assertEquals("target-assistant", repo.expectedAssistant)
        val task = repo.writes.single().first
        assertEquals("SESSION", task.anchorType)
        assertEquals("s2", task.anchorId)
    }

    private fun editor(repo: AutomationRepository) =
        AutomationEditorViewModel(repo, FakeAssistantRepo(), FakeModelRepo(), FakePresetRepo(), FakeAutomationSessions())

    private fun fillDraft(vm: AutomationEditorViewModel) {
        vm.draftName = " 每轮总结 "
        vm.draftExecutionSelected = true
        vm.draftTriggers = formStateOf(listOf(AutomationTrigger.Rounds(2)))
        if (vm.draft.anchorType.isBlank()) vm.setScope(AutomationTarget.All)
    }

    private class DraftRepo(
        private val result: AutomationCreateResult = AutomationCreateResult.CREATED,
    ) : AutomationRepository by AutomationViewModelTest.Repo() {
        val writes = mutableListOf<Pair<AutomationTask, AgentConfigOverrides>>()
        var expectedAssistant: String? = null

        override fun observeConfigBase(anchorType: String, anchorId: String) = flowOf(
            when (anchorType) {
                "GLOBAL", "SESSION" -> Global
                "ASSISTANT" -> Global.copy(values = Global.values.copy(
                    presetId = "assistant-preset",
                    worldBookGroupIds = listOf("assistant-book"),
                ))
                else -> null
            },
        )

        override suspend fun createWithBindings(
            task: AutomationTask, overrides: AgentConfigOverrides, sessionAssistantId: String?,
        ): AutomationCreateResult {
            expectedAssistant = sessionAssistantId
            writes.add(task to overrides)
            return result
        }
    }

    private companion object {
        val Global = AgentConfigResolver.builtin.copy(values = SessionConfig(
            presetId = "global-preset",
            worldBookGroupIds = listOf("global-book"),
            workenvId = "global-workspace",
        ))
    }
}
