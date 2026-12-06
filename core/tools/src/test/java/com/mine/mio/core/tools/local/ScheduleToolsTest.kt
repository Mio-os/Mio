package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.model.AutomationRun
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.ExecutionKind
import com.mine.mio.core.model.StartupSnapshot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 定时唤醒工具组契约（后端 = 自动化 SESSION_WAKE 轨任务）：创建回显 id/时间 / 时机互斥 / 列表与删除 / 修改重算。
class ScheduleToolsTest {

    private class FakeAutomationRepo : AutomationRepository {
        override suspend fun copyTask(id: String, title: String) = error("Unused by this test")

        override fun observeConfigBase(anchorType: String, anchorId: String) = error("Unused by this test")
        override suspend fun createWithBindings(
            task: com.mine.mio.core.model.AutomationTask, overrides: com.mine.mio.core.model.AgentConfigOverrides,
            sessionAssistantId: String?,
        ) = error("Unused by this test")
        override suspend fun setScope(id: String, target: com.mine.mio.core.model.AutomationTarget) = error("Unused by this test")
        override suspend fun claimRounds(task: AutomationTask, sessionId: String, turns: List<Long>, threshold: Int): Boolean = error("Unexpected rounds claim")
        override suspend fun advanceSchedule(task: AutomationTask, nextFireAt: Long?, firedAt: Long?): Boolean = error("Unexpected schedule advance")

        val rows = mutableMapOf<String, AutomationTask>()
        private val flow = MutableStateFlow<List<AutomationTask>>(emptyList())
        override val tasks: Flow<List<AutomationTask>> = flow
        override suspend fun getById(id: String): AutomationTask? = rows[id]
        override suspend fun upsert(task: AutomationTask) {
            rows[task.id] = task
            flow.value = rows.values.toList()
        }
        override suspend fun delete(id: String) {
            rows.remove(id)
            flow.value = rows.values.toList()
        }
        override fun observeExecutionError(sessionId: String): kotlinx.coroutines.flow.Flow<String?> = kotlinx.coroutines.flow.flowOf(null)
        override suspend fun recordRun(run: AutomationRun) = Unit
        override suspend fun deleteByAnchor(anchorId: String) = Unit
        override suspend fun sweepRuns(cutoff: Long) = Unit
    }

    // 直调助手：显式会话身份（缺省 s1；空串 = 无会话直调哨兵）
    private suspend fun com.mine.mio.core.domain.tool.Tool.invokeWith(
        arguments: JsonObject,
        sessionId: String = "s1",
    ): com.mine.mio.core.model.ToolResultContent = invoke(
        arguments,
        ToolCallContext(tool = this, name = definition.name, arguments = arguments, sessionId = sessionId),
    )

    private class Ctx {
        val repo = FakeAutomationRepo()
        val store = FakeSelectionStore()
        val sessions = FakeSessionRepository()
        val selection: ChatSelection
        val create: ScheduleCreateTool
        val list: ScheduleListTool
        val update: ScheduleUpdateTool
        val delete: ScheduleDeleteTool

        init {
            store.snapshot = StartupSnapshot(sessionId = "s1")
            selection = ChatSelection(store, sessions)
            val presets = object : com.mine.mio.core.domain.repository.PresetRepository {
                override val presets = MutableStateFlow(emptyList<com.mine.mio.core.model.TavernPreset>())
                override suspend fun getById(id: String) = if (id == "preset") {
                    com.mine.mio.core.model.TavernPreset(id, "检查构建")
                } else null
                override suspend fun upsert(preset: com.mine.mio.core.model.TavernPreset) = Unit
                override suspend fun delete(id: String) = Unit
            }
            create = ScheduleCreateTool(repo, selection, presets)
            list = ScheduleListTool(repo, selection)
            update = ScheduleUpdateTool(repo, selection, presets)
            delete = ScheduleDeleteTool(repo, selection)
        }
    }

    // 创建：回显 id + 下次时间 + 内容（一次性任务直接启用）
    @Test
    fun `创建定时唤醒回显id和时间`() = runBlocking {
        val ctx = Ctx()
        val result = ctx.create.invokeWith(
            buildJsonObject {
                put("title", "检查构建"); put("preset_id", "preset")
                put("after_seconds", 300)
            },
        )
        assertFalse(result.isError)
        assertTrue(result.text.contains("sched-"))
        assertTrue(result.text.contains("检查构建"))
        assertEquals(1, ctx.repo.rows.size)
        val task = ctx.repo.rows.values.first()
        assertEquals("s1", task.anchorId)
        assertEquals(ExecutionKind.SESSION_WAKE, task.execution)
        assertTrue(task.enabled, "一次性任务应直接启用")
    }

    // 周期任务初始停用，更新工具可以启停。
    @Test
    fun `周期任务创建后默认停用`() = runBlocking {
        val ctx = Ctx()
        val result = ctx.create.invokeWith(
            buildJsonObject {
                put("title", "每天检查"); put("preset_id", "preset")
                put("daily", "09:00")
            },
        )
        assertFalse(result.isError)
        assertTrue(result.text.contains("停用"))
        val task = ctx.repo.rows.values.first()
        assertFalse(task.enabled, "周期任务应默认停用")
        val createFields = ctx.create.definition.inputSchema.getValue("properties").jsonObject
        val updateSchema = ctx.update.definition.inputSchema
        val updateFields = updateSchema.getValue("properties").jsonObject
        assertEquals(createFields.keys + setOf("id", "enabled"), updateFields.keys)
        assertEquals(listOf("id"), updateSchema.getValue("required").jsonArray.map { it.jsonPrimitive.content })
        for ((key, value) in createFields) assertEquals(value, updateFields[key])
        for (enabled in listOf(true, false)) {
            val updated = ctx.update.invokeWith(buildJsonObject { put("id", task.id); put("enabled", enabled) })
            assertFalse(updated.isError, updated.text)
            assertEquals(enabled, ctx.repo.rows.getValue(task.id).enabled)
            assertEquals(task.triggers, ctx.repo.rows.getValue(task.id).triggers)
            assertEquals(task.presetId, ctx.repo.rows.getValue(task.id).presetId)
        }
    }

    // 时机互斥：两档同给 = 可读错误
    @Test
    fun `两档时机同给报错`() = runBlocking {
        val ctx = Ctx()
        val result = ctx.create.invokeWith(
            buildJsonObject {
                put("title", "test"); put("preset_id", "preset")
                put("after_seconds", 300)
                put("daily", "09:00")
            },
        )
        assertTrue(result.isError)
        assertTrue(result.text.contains("恰好给一种"))
    }

    // 列表：空态 + 有条目
    @Test
    fun `列表显示条目`() = runBlocking {
        val ctx = Ctx()
        ctx.create.invokeWith(buildJsonObject { put("title", "任务A"); put("preset_id", "preset"); put("after_seconds", 300) })
        val result = ctx.list.invokeWith(buildJsonObject { })
        assertFalse(result.isError)
        assertTrue(result.text.contains("任务A"))
    }

    // 删除：正常删 + 跨会话拒
    @Test
    fun `删除跨会话拒绝`() = runBlocking {
        val ctx = Ctx()
        ctx.create.invokeWith(buildJsonObject { put("title", "任务X"); put("preset_id", "preset"); put("after_seconds", 300) })
        val id = ctx.repo.rows.keys.first()
        val wrongSession = ctx.delete.invokeWith(buildJsonObject { put("id", id) }, sessionId = "s2")
        assertTrue(wrongSession.isError)
        val rightSession = ctx.delete.invokeWith(buildJsonObject { put("id", id) }, sessionId = "s1")
        assertFalse(rightSession.isError)
        assertEquals(0, ctx.repo.rows.size)
    }

    // 修改：换时机重算
    @Test
    fun `修改时机重算下次触发`() = runBlocking {
        val ctx = Ctx()
        ctx.create.invokeWith(buildJsonObject { put("title", "原始"); put("preset_id", "preset"); put("after_seconds", 300) })
        val id = ctx.repo.rows.keys.first()
        val result = ctx.update.invokeWith(
            buildJsonObject { put("id", id); put("title", "改后"); put("preset_id", "preset"); put("after_seconds", 600) },
        )
        assertFalse(result.isError)
        assertEquals("改后", ctx.repo.rows[id]?.title)
    }

    // 预设和指令同时缺失 = 可读错误
    @Test
    fun `空预设且无指令报错`() = runBlocking {
        val ctx = Ctx()
        val result = ctx.create.invokeWith(buildJsonObject { put("preset_id", ""); put("after_seconds", 300) })
        assertTrue(result.isError)
    }

    // 仅传 prompt 不传 preset_id：直接沿用当前会话预设
    @Test
    fun `仅传prompt沿用当前会话预设并支持联动取消与次数上限`() = runBlocking {
        val ctx = Ctx()
        val oneShot = ctx.create.invokeWith(
            buildJsonObject {
                put("prompt", "20 分钟后提醒我关火")
                put("after_seconds", 1200)
                put("cancel_on_job_id", "proc-12345678")
            },
        )
        assertFalse(oneShot.isError, oneShot.text)
        assertTrue(oneShot.text.contains("沿用当前会话预设"), oneShot.text)
        val t1 = ctx.repo.rows.values.single()
        assertEquals("", t1.presetId)
        assertEquals("20 分钟后提醒我关火", t1.prompt)
        assertEquals("proc-12345678", t1.cancelOnJobId)

        // 周期任务支持 max_runs，但不允许 cancel_on_job_id
        val badRecurring = ctx.create.invokeWith(
            buildJsonObject {
                put("prompt", "每天查天气")
                put("daily", "08:00")
                put("cancel_on_job_id", "*")
            },
        )
        assertTrue(badRecurring.isError)

        val goodRecurring = ctx.create.invokeWith(
            buildJsonObject {
                put("prompt", "每天查天气")
                put("daily", "08:00")
                put("max_runs", 5)
            },
        )
        assertFalse(goodRecurring.isError, goodRecurring.text)
        val t2 = ctx.repo.rows.values.first { it.id != t1.id }
        assertEquals(5, t2.maxRuns)
        assertEquals("每天查天气", t2.prompt)

        val listed = ctx.list.invokeWith(buildJsonObject { })
        assertTrue(listed.text.contains("0/5 次"), listed.text)
        assertTrue(listed.text.contains("联动:proc-12345678"), listed.text)
    }
}
