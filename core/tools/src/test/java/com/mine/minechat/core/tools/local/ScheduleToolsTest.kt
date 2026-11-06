package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.domain.repository.ScheduleRepository
import com.mine.minechat.core.model.Schedule
import com.mine.minechat.core.model.ScheduleKind
import com.mine.minechat.core.model.StartupSnapshot
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 定时唤醒工具组契约：创建回显 id/时间 / 时机互斥 / 列表与删除 / 修改重算 / 非法输入可读错误。
class ScheduleToolsTest {

    private class FakeScheduleRepo : ScheduleRepository {
        val rows = mutableMapOf<String, Schedule>()
        override suspend fun all(): List<Schedule> = rows.values.toList()
        override suspend fun get(id: String): Schedule? = rows[id]
        override suspend fun add(schedule: Schedule) { rows[schedule.id] = schedule }
        override suspend fun update(schedule: Schedule) { rows[schedule.id] = schedule }
        override suspend fun delete(id: String) { rows.remove(id) }
        override suspend fun deleteBySession(sessionId: String) {
            rows.entries.removeAll { it.value.sessionId == sessionId }
        }
    }

    // 直调助手：显式会话身份（缺省 s1；空串 = 无会话直调哨兵）
    private suspend fun com.mine.minechat.core.domain.tool.Tool.invokeWith(
        arguments: JsonObject,
        sessionId: String = "s1",
    ): com.mine.minechat.core.model.ToolResultContent = invoke(
        arguments,
        ToolCallContext(tool = this, name = definition.name, arguments = arguments, sessionId = sessionId),
    )

    private class Ctx {
        val repo = FakeScheduleRepo()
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
            create = ScheduleCreateTool(repo, selection)
            list = ScheduleListTool(repo, selection)
            update = ScheduleUpdateTool(repo, selection)
            delete = ScheduleDeleteTool(repo, selection)
        }
    }

    @Test
    fun `创建一次性回显 id 与内容`() = runBlocking {
        val c = Ctx()
        val result = c.create.invokeWith(
            buildJsonObject { put("message", "提醒喝水"); put("after_seconds", 60) },
        )
        assertFalse(result.isError)
        assertTrue("已创建定时唤醒" in result.text && "提醒喝水" in result.text)
        val row = c.repo.rows.values.single()
        assertEquals("s1", row.sessionId)
        assertEquals(ScheduleKind.ONCE, row.kind)
        assertEquals("提醒喝水", row.message)
        assertTrue(row.runAt > System.currentTimeMillis())
    }

    @Test
    fun `时机互斥与非法可读错误`() = runBlocking {
        val c = Ctx()
        val twoForms = c.create.invokeWith(
            buildJsonObject { put("message", "x"); put("after_seconds", 60); put("daily", "08:00") },
        )
        assertTrue(twoForms.isError && "恰好给一种" in twoForms.text)
        val badCron = c.create.invokeWith(
            buildJsonObject { put("message", "x"); put("cron", "61 8 * * *") },
        )
        assertTrue(badCron.isError)
        val emptyMessage = c.create.invokeWith(buildJsonObject { put("message", " "); put("after_seconds", 60) })
        assertTrue(emptyMessage.isError && "message" in emptyMessage.text)
    }

    @Test
    fun `列表按会话隔离并按时间排序`() = runBlocking {
        val c = Ctx()
        c.create.invokeWith(buildJsonObject { put("message", "B"); put("after_seconds", 120) })
        c.create.invokeWith(buildJsonObject { put("message", "A"); put("after_seconds", 60) })
        c.repo.add(
            Schedule(
                id = "sched-other", sessionId = "s2", message = "别处", kind = ScheduleKind.ONCE,
                runAt = System.currentTimeMillis() + 5_000, createdAt = 1,
            ),
        )
        val result = c.list.invokeWith(buildJsonObject { })
        assertFalse(result.isError)
        assertTrue("当前会话定时唤醒（2 条）" in result.text)
        assertFalse("别处" in result.text)
        assertTrue(result.text.indexOf("A") < result.text.indexOf("B"))
    }

    @Test
    fun `删除只能删本会话`() = runBlocking {
        val c = Ctx()
        c.create.invokeWith(buildJsonObject { put("message", "A"); put("after_seconds", 60) })
        val id = c.repo.rows.values.single().id
        c.repo.add(Schedule(id = "sched-other", sessionId = "s2", message = "x", kind = ScheduleKind.ONCE, runAt = 0, createdAt = 1))
        val wrong = c.delete.invokeWith(buildJsonObject { put("id", "sched-other") })
        assertTrue(wrong.isError)
        val ok = c.delete.invokeWith(buildJsonObject { put("id", id) })
        assertFalse(ok.isError)
        assertTrue(c.repo.rows.isEmpty() || c.repo.rows.keys == setOf("sched-other"))
    }

    @Test
    fun `修改重算下次并保留未改字段`() = runBlocking {
        val c = Ctx()
        c.create.invokeWith(buildJsonObject { put("message", "原"); put("daily", "08:00") })
        val id = c.repo.rows.values.single().id
        val result = c.update.invokeWith(
            buildJsonObject { put("id", id); put("message", "新"); put("daily", "09:30") },
        )
        assertFalse(result.isError)
        val row = c.repo.rows.getValue(id)
        assertEquals("新", row.message)
        assertEquals("09:30", row.timeOfDay)
        assertTrue(row.runAt > System.currentTimeMillis())
    }
}
