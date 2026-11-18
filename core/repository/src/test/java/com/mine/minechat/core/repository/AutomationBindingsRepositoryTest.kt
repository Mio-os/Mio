package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.AgentConfigDao
import com.mine.minechat.core.database.dao.AutomationRoundCursorDao
import com.mine.minechat.core.database.dao.AutomationRunDao
import com.mine.minechat.core.database.dao.AutomationTaskDao
import com.mine.minechat.core.database.dao.PresetDao
import com.mine.minechat.core.database.dao.SessionDao
import com.mine.minechat.core.database.entity.AgentConfigEntity
import com.mine.minechat.core.database.entity.AutomationTaskEntity
import com.mine.minechat.core.database.entity.PresetEntity
import com.mine.minechat.core.database.entity.SessionEntity
import com.mine.minechat.core.domain.repository.AutomationCreateResult
import com.mine.minechat.core.domain.repository.AutomationScopeResult
import com.mine.minechat.core.domain.session.AgentConfigResolver
import com.mine.minechat.core.model.AgentConfigOverrides
import com.mine.minechat.core.model.AgentConfigScope
import com.mine.minechat.core.model.AgentConfigSource
import com.mine.minechat.core.model.AutomationAction
import com.mine.minechat.core.model.AutomationKind
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.AutomationTarget
import com.mine.minechat.core.model.ConfigScope
import com.mine.minechat.core.model.MEMORY_CONSOLIDATION_TASK_ID
import com.mine.minechat.core.model.SessionConfig
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AutomationBindingsRepositoryTest {
    @Test
    fun `指定助手跟随助手无需会话 保留同值覆盖并可重置`() = runBlocking {
        val db = Store()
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
        val db = Store()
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
        val db = Store()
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
            assertEquals("preset", saved.resolvedConfig?.values?.presetId)
            assertEquals("global-model", saved.resolvedConfig?.values?.chatModelId)
            assertEquals("global-workspace", saved.resolvedConfig?.values?.workenvId)
        }
    }

    @Test
    fun `指定会话创建与改绑只接受选定助手的主会话`() = runBlocking {
        val db = Store()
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

    private class Store {
        val assistant = AgentConfigSource(AgentConfigScope.ASSISTANT, "a1")
        val tasks = mutableMapOf<String, AutomationTaskEntity>()
        val sessions = mutableMapOf<String, SessionEntity>()
        val configs = mutableMapOf(
            ("GLOBAL" to "") to AgentConfigEntity("GLOBAL", "",
                overridesJson = """{"chatModelId":"global-model","presetId":"preset","workenvId":"global-workspace"}"""),
            ("ASSISTANT" to "a1") to assistantRow("kb", "book"),
        )
        private val preset = PresetEntity("preset", "日报预设")
        private var inTransaction = false

        val repo = AutomationRepositoryImpl(
            taskDao = dao<AutomationTaskDao> { method, args ->
                when (method) {
                    "observeAll" -> flow { emit(tasks.values.toList()) }
                    "getById" -> tasks[args[0] as String]
                    "upsert" -> {
                        check(inTransaction)
                        val row = args[0] as AutomationTaskEntity
                        tasks[row.id] = row
                        Unit
                    }
                    else -> error(method)
                }
            },
            runDao = dao<AutomationRunDao>(),
            cursors = dao<AutomationRoundCursorDao>(),
            configs = dao<AgentConfigDao> { method, args ->
                when (method) {
                    "observe" -> flow { emit(configs[(args[0] as String) to (args[1] as String)]) }
                    "observeByScope" -> flow { emit(configs.values.filter { it.scope == args[0] }) }
                    "observeAutomationSessionConfigs" -> flow { emit(configs.values.filter { it.scope == "SESSION" }) }
                    "get" -> configs[(args[0] as String) to (args[1] as String)]
                    "upsert" -> {
                        check(inTransaction)
                        val row = args[0] as AgentConfigEntity
                        configs[row.scope to row.ownerId] = row
                        Unit
                    }
                    else -> error(method)
                }
            },
            presets = dao<PresetDao> { method, args ->
                when (method) {
                    "observeAll" -> flowOf(listOf(preset))
                    "getById" -> preset.takeIf { it.id == args[0] }
                    else -> error(method)
                }
            },
            sessions = dao<SessionDao> { method, args ->
                if (method != "getById") error(method)
                check(inTransaction)
                sessions[args[0] as String]
            },
            tx = object : TransactionRunner {
                override suspend fun <R> run(block: suspend () -> R): R {
                    check(!inTransaction)
                    inTransaction = true
                    return try {
                        block()
                    } finally {
                        inTransaction = false
                    }
                }
            },
        )

        fun assistantRow(knowledge: String, book: String) = AgentConfigEntity("ASSISTANT", "a1",
            overridesJson = """{"chatModelId":"assistant-model","knowledgeBaseId":"$knowledge","worldBookGroupIds":["$book"]}""")
    }

    private companion object {
        inline fun <reified T> dao(noinline call: (String, Array<Any?>) -> Any? = { method, _ -> error(method) }): T =
            Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
                call(method.name, args ?: emptyArray())
            } as T
    }
}
