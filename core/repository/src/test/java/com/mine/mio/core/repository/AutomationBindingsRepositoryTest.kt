package com.mine.mio.core.repository

import com.mine.mio.core.database.entity.AgentConfigEntity
import com.mine.mio.core.database.entity.SessionEntity
import com.mine.mio.core.domain.automation.AutomationDeliveryClaim
import com.mine.mio.core.domain.repository.AutomationCreateResult
import com.mine.mio.core.domain.repository.AutomationScopeResult
import com.mine.mio.core.domain.session.AgentConfigResolver
import com.mine.mio.core.model.AgentConfigOverrides
import com.mine.mio.core.model.AutomationAction
import com.mine.mio.core.model.AutomationKind
import com.mine.mio.core.model.AutomationRun
import com.mine.mio.core.model.AutomationTarget
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.AutomationTrigger
import com.mine.mio.core.model.ConfigScope
import com.mine.mio.core.model.ExecutionKind
import com.mine.mio.core.model.MEMORY_CONSOLIDATION_TASK_ID
import com.mine.mio.core.model.SessionConfig
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AutomationBindingsRepositoryTest {
    @Test
    fun `复制旧内置任务保留动作和稀疏绑定并清空运行状态`() = runBlocking {
        val db = AutomationRepositoryFixture()
        val id = MEMORY_CONSOLIDATION_TASK_ID
        val task = AutomationTask(id, "记忆沉淀", AutomationKind.SYSTEM, anchorType = "GLOBAL", anchorId = "")
        val overrides = AgentConfigResolver.patchField(
            AgentConfigOverrides(), "workenvId", SessionConfig(workenvId = "custom-workspace"),
        )
        db.repo.createWithBindings(task, overrides)
        val original = db.tasks.getValue(id).copy(
            triggersJson = TaskSettings(
                triggers = listOf(AutomationTrigger.Rounds(6)),
                action = AutomationAction.MEMORY_CONSOLIDATE,
            ).encode(kotlinx.serialization.json.Json),
            nextFireAt = 200,
            lastRunAt = 100,
            runCount = 3,
            consecutiveMisses = 2,
        )
        db.tasks[id] = original
        db.runRows += AutomationRun(taskId = id, startedAt = 100).toEntity()
        val cursor = com.mine.mio.core.database.entity.AutomationRoundCursorEntity(id, "s1", 99)
        db.roundCursors[id to "s1"] = cursor

        db.repo.copyTask(id, "记忆沉淀 (副本)")

        val copy = db.repo.tasks.first().single()
        assertTrue(db.repo.tasks.first().none { it.id == id }, "旧内置记忆沉淀任务不再暴露在自动化列表")
        assertEquals("记忆沉淀 (副本)", copy.title)
        assertEquals(AutomationKind.USER, copy.kind)
        assertFalse(copy.enabled)
        assertEquals(AutomationAction.MEMORY_CONSOLIDATE, copy.action)
        assertEquals(listOf(AutomationTrigger.Rounds(6)), copy.triggers)
        assertEquals(overrides, copy.bindingOverrides)
        assertEquals("global-model", copy.modelId)
        val row = db.tasks.getValue(copy.id)
        assertTrue(row.createdAt > original.createdAt)
        assertEquals(row.createdAt, row.updatedAt)
        assertEquals(original.copy(
            id = copy.id, title = copy.title, kind = AutomationKind.USER.name, enabled = false,
            triggersJson = row.triggersJson, createdAt = row.createdAt, updatedAt = row.updatedAt,
            nextFireAt = null, lastRunAt = null, runCount = 0, consecutiveMisses = 0,
        ), row)
        assertEquals(original, db.tasks.getValue(id))
        assertEquals(id, db.runRows.single().taskId)
        assertEquals(mapOf((id to "s1") to cursor), db.roundCursors)
    }

    @Test
    fun `自建任务和副本可以继续复制并独立删除`() = runBlocking {
        val db = AutomationRepositoryFixture()
        val source = AutomationTask("report", "日报", anchorType = "ASSISTANT", anchorId = "a1",
            triggers = listOf(AutomationTrigger.Every(60)))
        val overrides = AgentConfigResolver.patchField(
            AgentConfigOverrides(), "chatModelId", SessionConfig(chatModelId = "explicit-model"),
        )
        db.repo.createWithBindings(source, overrides)

        db.repo.copyTask(source.id, "日报 (副本)")
        val copy = db.repo.tasks.first().single { it.id != source.id }
        db.repo.copyTask(copy.id, "日报二号")
        val secondCopy = db.repo.tasks.first().single { it.title == "日报二号" }
        assertFalse(secondCopy.enabled)
        assertEquals(source.anchorType, secondCopy.anchorType)
        assertEquals(source.anchorId, secondCopy.anchorId)
        assertEquals(source.triggers, secondCopy.triggers)
        assertEquals(overrides, secondCopy.bindingOverrides)

        db.repo.delete(source.id)
        db.repo.delete(copy.id)
        assertEquals(secondCopy, db.repo.tasks.first().single())
        assertEquals(setOf(secondCopy.id), db.configs.keys.filter { it.first == "AUTOMATION" }.map { it.second }.toSet())
    }

    @Test
    fun `副本绑定写入失败不留下无绑定任务`() = runBlocking {
        val db = AutomationRepositoryFixture()
        val source = AutomationTask("report", "日报", anchorType = "GLOBAL", anchorId = "")
        val overrides = AgentConfigResolver.patchField(
            AgentConfigOverrides(), "chatModelId", SessionConfig(chatModelId = "explicit-model"),
        )
        db.repo.createWithBindings(source, overrides)
        db.rejectBindingUpsert = true

        assertTrue(runCatching { db.repo.copyTask(source.id, "日报 (副本)") }.exceptionOrNull() is IllegalStateException)
        assertEquals(setOf(source.id), db.tasks.keys)
    }

    @Test
    fun `指定助手跟随助手无需会话 保留同值覆盖并可重置`() = runBlocking {
        val db = AutomationRepositoryFixture()
        val task = AutomationTask("task", "日报", anchorType = "ASSISTANT", anchorId = "a1")
        val base = db.repo.observeConfigBase("ASSISTANT", "a1").first()!!
        val overrides = AgentConfigResolver.patchField(AgentConfigOverrides(), "knowledgeBaseId", base.values)
        assertEquals(AutomationCreateResult.CREATED, db.repo.createWithBindings(task, overrides))
        assertTrue(db.sessions.isEmpty())

        db.configs["ASSISTANT" to "a1"] = db.assistantRow("new-kb", "new-book")
        val saved = db.repo.getById(task.id)!!
        val runtime = AgentConfigResolver.forAutomation(saved)
        assertEquals(saved, db.repo.tasks.first().single())
        assertTrue(saved.enabled)
        assertEquals("preset", runtime.values.presetId)
        assertEquals("assistant-model", runtime.values.chatModelId)
        assertEquals("kb", runtime.values.knowledgeBaseId)
        assertEquals(db.assistant, runtime.sources["worldBookGroupIds"])
        assertEquals(listOf("new-book"), runtime.values.worldBookGroupIds)
        assertEquals("global-workspace", runtime.values.workenvId)

        db.repo.updateBinding(task.id, SessionConfig::knowledgeBaseId, null)
        assertEquals("new-kb", db.repo.getById(task.id)?.resolvedConfig?.values?.knowledgeBaseId)
        assertEquals(emptySet<String>(), db.repo.getById(task.id)?.bindingOverrides?.fields?.keys)
    }

    @Test
    fun `显式失效预设或消失会话不创建 缺默认预设允许保存`() = runBlocking {
        val db = AutomationRepositoryFixture()
        val task = AutomationTask("task", "日报", anchorType = "GLOBAL", anchorId = "")
        val invalid = AgentConfigResolver.patchField(AgentConfigOverrides(), "presetId", SessionConfig(presetId = "missing"))
        assertEquals(AutomationCreateResult.PRESET_REQUIRED, db.repo.createWithBindings(task, invalid))
        assertEquals(AutomationCreateResult.MISSING_SESSION,
            db.repo.createWithBindings(task.copy(anchorType = "SESSION", anchorId = "missing"), AgentConfigOverrides()))
        assertTrue(db.tasks.isEmpty())
        assertFalse(db.configs.keys.any { it.first == "AUTOMATION" })
        db.configs.remove("GLOBAL" to "")
        assertEquals(AutomationCreateResult.CREATED, db.repo.createWithBindings(task, AgentConfigOverrides()))
        val saved = db.repo.getById(task.id)!!
        assertTrue(saved.enabled)
        assertFalse(saved.presetBindingRequired)
    }

    @Test
    fun `公共任务与内置公开动作同样存取 全部跟随全局并兼容旧空绑定`() = runBlocking {
        val db = AutomationRepositoryFixture()
        val task = AutomationTask("custom", "记忆沉淀", anchorType = "GLOBAL", anchorId = "",
            action = AutomationAction.MEMORY_CONSOLIDATE)
        val builtin = task.copy(id = MEMORY_CONSOLIDATION_TASK_ID, kind = AutomationKind.SYSTEM)
        for (candidate in listOf(task, builtin)) {
            assertEquals(AutomationCreateResult.CREATED, db.repo.createWithBindings(candidate, AgentConfigOverrides()))
            db.configs["AUTOMATION" to candidate.id] = AgentConfigEntity("AUTOMATION", candidate.id,
                overridesJson = """{"presetId":null,"workenvId":"","worldBookGroupIds":[],"localTools":[]}""")
            val saved = db.repo.getById(candidate.id)!!
            assertEquals(candidate.action, saved.action)
            assertEquals(setOf("localTools"), saved.bindingOverrides.fields.keys)
            assertEquals(emptyList<String>(), saved.toolGroups)
            assertEquals(com.mine.mio.core.model.MEMORY_PRESET_ID, saved.presetId)
            assertEquals("global-model", saved.resolvedConfig?.values?.chatModelId)
            assertEquals("global-workspace", saved.resolvedConfig?.values?.workenvId)
        }
    }

    @Test
    fun `指定会话创建与改绑只接受选定助手的主会话`() = runBlocking {
        val db = AutomationRepositoryFixture()
        val task = AutomationTask("task", "日报", anchorType = "SESSION", anchorId = "s1")
        db.sessions["s1"] = SessionEntity("s1", "owner", "")
        db.configs["SESSION" to "s1"] = configRow(ConfigScope.SESSION, "s1").freeze(
            AgentConfigResolver.builtin.copy(values = SessionConfig(chatModelId = "session-model", presetId = "preset")),
            db.assistant,
            now = 1,
        )
        db.sessions["child"] = SessionEntity("child", "owner", "子代理", sessionType = "SUBAGENT")
        val overrides = AgentConfigResolver.patchField(
            AgentConfigOverrides(), "workenvId", SessionConfig(workenvId = "task-workspace"),
        )

        assertEquals(AutomationCreateResult.MISSING_SESSION, db.repo.createWithBindings(task, overrides, "other"))
        assertTrue(db.tasks.isEmpty())
        assertEquals(AutomationCreateResult.CREATED, db.repo.createWithBindings(task, overrides, "owner"))
        val before = db.tasks.getValue(task.id)
        val bindings = db.configs.getValue("AUTOMATION" to task.id)

        for (target in listOf(
            AutomationTarget.Session("child", "owner"),
            AutomationTarget.Session("s1", "other"),
            AutomationTarget.Session("missing", "owner"),
        )) {
            assertEquals(AutomationScopeResult.MISSING_SESSION, db.repo.setScope(task.id, target))
            assertEquals(before, db.tasks.getValue(task.id))
        }
        assertEquals(AutomationScopeResult.APPLIED, db.repo.setScope(task.id, AutomationTarget.Assistant("other")))
        assertEquals(AutomationScopeResult.APPLIED, db.repo.setScope(task.id, AutomationTarget.Session("s1", "owner")))
        val after = db.tasks.getValue(task.id)
        assertEquals(before, after.copy(updatedAt = before.updatedAt))
        assertTrue(after.updatedAt > before.updatedAt)
        assertEquals(bindings, db.configs.getValue("AUTOMATION" to task.id))
        assertEquals("session-model", db.repo.getById(task.id)?.resolvedConfig?.values?.chatModelId)
        assertEquals("session-model", db.repo.tasks.first().single().resolvedConfig?.values?.chatModelId)
    }

    @Test
    fun `time claim and host run use one transaction and refuse the same tick`() = runBlocking {
        val db = AutomationRepositoryFixture()
        db.sessions["s"] = SessionEntity("s", "a1", "")
        val task = AutomationTask("task", "日报", anchorType = "SESSION", anchorId = "s", execution = ExecutionKind.SESSION_WAKE,
            triggers = listOf(AutomationTrigger.At(100)), nextFireAt = 100)
        db.repo.createWithBindings(task, AgentConfigOverrides())
        val current = checkNotNull(db.repo.getById(task.id))
        val claim = AutomationDeliveryClaim.Scheduled(null, 101)
        val draft = AutomationRun(taskId = task.id, sessionId = "s", startedAt = 101, kernelRunId = "run1")
        db.rejectInsert = true
        var failed = false
        try {
            db.repo.begin(current, claim, draft)
        } catch (_: IllegalStateException) {
            failed = true
        }
        assertTrue(failed)
        assertEquals(100L, db.tasks.getValue(task.id).nextFireAt)
        db.rejectInsert = false
        assertEquals(1L, db.repo.begin(current, claim, draft))
        assertEquals(null, db.repo.begin(current, claim, draft))
        assertEquals(listOf("run1"), db.runRows.map { it.kernelRunId })
    }

    @Test
    fun `round claim inserts a single correlated run and advances the cursor in the same transaction`() = runBlocking {
        val db = AutomationRepositoryFixture()
        db.sessions["s"] = SessionEntity("s", "a1", "")
        val task = AutomationTask("task", "日报", anchorType = "GLOBAL", anchorId = "", execution = ExecutionKind.CHILD,
            triggers = listOf(AutomationTrigger.Rounds(2)), createdAt = 1)
        db.repo.createWithBindings(task, AgentConfigOverrides())
        val current = checkNotNull(db.repo.getById(task.id))
        val claim = AutomationDeliveryClaim.Window("s", listOf("u3", "u5"), 2)
        val draft = AutomationRun(taskId = task.id, sessionId = "s", startedAt = 10, kernelRunId = "run")
        assertEquals(1L, db.repo.begin(current, claim, draft))
        assertEquals(null, db.repo.begin(current, claim, draft))
        assertEquals(1, db.runRows.size)
        assertEquals(setOf("u3", "u5"), kotlinx.serialization.json.Json.decodeFromString<Set<String>>(db.roundCursors.getValue(task.id to "s").claimedUsers))
    }
}
