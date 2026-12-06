package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.tool.TodoListStore
import com.mine.mio.core.model.TodoItem
import com.mine.mio.core.model.TodoPriority
import com.mine.mio.core.model.TodoStatus
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// TodoWriteTool 契约测试：整表替换回显 / 单步 in_progress 约束 / 空表清空 / 非法输入可读错误且不落库。
class TodoWriteToolTest {

    private class Fakes(val store: TodoListStore = TodoListStore()) {
        val selectionStore = FakeSelectionStore()
        val sessions = FakeSessionRepository()
    }

    private fun tool(fakes: Fakes) = TodoWriteTool(
        store = fakes.store,
        selection = ChatSelection(fakes.selectionStore, fakes.sessions),
    )

    // 直调助手：显式会话身份（缺省 s1；空串 = 无会话直调哨兵）
    private suspend fun TodoWriteTool.invokeWith(
        arguments: JsonObject,
        sessionId: String = "s1",
    ) = invoke(
        arguments,
        com.mine.mio.core.domain.tool.ToolCallContext(tool = this, name = definition.name, arguments = arguments, sessionId = sessionId),
    )

    private suspend fun TodoReadTool.invokeWith(
        arguments: JsonObject = JsonObject(emptyMap()),
        sessionId: String = "s1",
    ) = invoke(
        arguments,
        com.mine.mio.core.domain.tool.ToolCallContext(tool = this, name = definition.name, arguments = arguments, sessionId = sessionId),
    )

    private fun args(vararg items: Pair<String, String>) = buildJsonObject {
        put(
            "items",
            buildJsonArray {
                items.forEach { (text, status) ->
                    add(buildJsonObject { put("text", text); put("status", status) })
                }
            },
        )
    }

    private fun payload(items: List<TodoItem>) = buildJsonObject {
        put("items", buildJsonArray {
            items.forEach { item ->
                add(buildJsonObject {
                    put("text", item.text)
                    put("status", item.status.name)
                    put("priority", item.priority.name)
                })
            }
        })
    }

    @Test
    fun `整表替换回显勾选态`() = runBlocking {
        val fakes = Fakes().apply { selectionStore.snapshot = com.mine.mio.core.model.StartupSnapshot(sessionId = "s1") }
        val result = tool(fakes).invokeWith(
            args("写开头" to "COMPLETED", "写结尾" to "IN_PROGRESS", "校对" to "PENDING"),
        )

        assertFalse(result.isError)
        assertTrue("3 项" in result.text && "1 完成" in result.text)
        assertTrue("[x] 写开头" in result.text)
        assertTrue("[>] 写结尾" in result.text)
        assertTrue("[ ] 校对" in result.text)
        assertEquals(3, fakes.store.list("s1").value.size)
        assertEquals(TodoStatus.IN_PROGRESS, fakes.store.list("s1").value[1].status)
    }

    @Test
    fun `多项进行中正常落库并回报进行中计数`() = runBlocking {
        val fakes = Fakes().apply { selectionStore.snapshot = com.mine.mio.core.model.StartupSnapshot(sessionId = "s1") }
        val result = tool(fakes).invokeWith(args("A" to "IN_PROGRESS", "B" to "IN_PROGRESS"))

        assertFalse(result.isError, result.text)
        assertTrue("2 进行中" in result.text, result.text)
        assertEquals(listOf(TodoStatus.IN_PROGRESS, TodoStatus.IN_PROGRESS), fakes.store.list("s1").value.map { it.status })
    }

    @Test
    fun `真机清单冲突整表拒写 重开文件后可按提示修正并重提`(@TempDir dir: File) = runBlocking {
        val fakes = Fakes(TodoListStore(dir))
        val selection = ChatSelection(fakes.selectionStore, fakes.sessions)
        val write = tool(fakes)
        val read = TodoReadTool(fakes.store, selection)
        val original = listOf(
            TodoItem("测试 todo_write / todo_read 持久性", TodoStatus.IN_PROGRESS, TodoPriority.HIGH),
            TodoItem("测试 job_list 返回结构"),
            TodoItem("派遣简单子代理任务并验证报告", priority = TodoPriority.HIGH),
            TodoItem("测试 agent_list / agent_send 空闲检查"),
        )
        assertFalse(write.invokeWith(payload(original)).isError)
        assertFalse(write.invokeWith(args("另一会话" to "PENDING"), sessionId = "s2").isError)
        val originalText = read.invokeWith().text
        val originalFile = dir.resolve("s1.json").readBytes()
        val submitted = listOf(
            TodoItem("A 项", TodoStatus.IN_PROGRESS, TodoPriority.HIGH),
            TodoItem("B 项", TodoStatus.IN_PROGRESS, TodoPriority.HIGH),
            TodoItem("C 项", TodoStatus.SKIPPED, TodoPriority.LOW),
            TodoItem("D 项", TodoStatus.FAILED, TodoPriority.MEDIUM),
        )
        val result = write.invokeWith(payload(submitted))
        assertFalse(result.isError, result.text)
        assertTrue("4 项 · 0 完成 · 2 进行中 · 1 已跳过 · 1 失败" in result.text, result.text)
        val reopened = TodoListStore(dir)
        assertEquals(submitted, reopened.list("s1").value)
        assertEquals(listOf(TodoItem("另一会话")), reopened.list("s2").value)
        assertEquals(
            "当前任务清单（4 项 · 0 完成 · 2 进行中 · 1 已跳过 · 1 失败）\n[>]（高） A 项\n[>]（高） B 项\n[-] C 项\n[!] D 项",
            TodoReadTool(reopened, selection).invokeWith().text,
        )
    }

    @Test
    fun `支持多项同时进行中与全部五种状态`() = runBlocking {
        val write = tool(Fakes())
        val items = listOf(
            TodoItem("并行任务1", TodoStatus.IN_PROGRESS),
            TodoItem("并行任务2", TodoStatus.IN_PROGRESS),
            TodoItem("已完成", TodoStatus.COMPLETED),
            TodoItem("已跳过", TodoStatus.SKIPPED),
            TodoItem("失败项", TodoStatus.FAILED),
            TodoItem("待办项", TodoStatus.PENDING),
        )
        val result = write.invokeWith(payload(items))
        assertFalse(result.isError, result.text)
        assertTrue("2 进行中" in result.text, result.text)
        assertTrue("1 已跳过" in result.text, result.text)
        assertTrue("1 失败" in result.text, result.text)
    }

    @Test
    fun `空表清空`() = runBlocking {
        val fakes = Fakes().apply { selectionStore.snapshot = com.mine.mio.core.model.StartupSnapshot(sessionId = "s1") }
        tool(fakes).invokeWith(args("A" to "PENDING"))
        val result = tool(fakes).invokeWith(buildJsonObject { put("items", buildJsonArray { }) })

        assertFalse(result.isError)
        assertTrue("已清空" in result.text)
        assertTrue(fakes.store.list("s1").value.isEmpty())
    }

    @Test
    fun `缺 text 可读错误`() = runBlocking {
        val fakes = Fakes().apply { selectionStore.snapshot = com.mine.mio.core.model.StartupSnapshot(sessionId = "s1") }
        val result = tool(fakes).invokeWith(buildJsonObject { put("items", buildJsonArray { add(buildJsonObject { put("status", "PENDING") }) }) })

        assertTrue(result.isError)
        assertTrue("content 不能为空" in result.text)
    }

    @Test
    fun `content 新名与 priority 解析`() = runBlocking {
        val fakes = Fakes().apply { selectionStore.snapshot = com.mine.mio.core.model.StartupSnapshot(sessionId = "s1") }
        val write = tool(fakes)
        val itemSchema = write.definition.inputSchema.getValue("properties").jsonObject
            .getValue("items").jsonObject.getValue("items").jsonObject
        assertEquals(listOf("content"), itemSchema.getValue("required").jsonArray.map { it.jsonPrimitive.content })
        assertEquals(setOf("content", "status", "priority"), itemSchema.getValue("properties").jsonObject.keys)
        val result = write.invokeWith(
            buildJsonObject {
                put(
                    "items",
                    buildJsonArray {
                        add(buildJsonObject { put("content", "高优先事项"); put("priority", "HIGH") })
                        add(buildJsonObject { put("content", "低优先事项"); put("priority", "LOW") })
                    },
                )
            },
        )

        assertFalse(result.isError)
        val items = fakes.store.list("s1").value
        assertEquals(com.mine.mio.core.model.TodoPriority.HIGH, items[0].priority)
        assertEquals(com.mine.mio.core.model.TodoPriority.LOW, items[1].priority)
    }

    @Test
    fun `未知优先级可读错误`() = runBlocking {
        val fakes = Fakes().apply { selectionStore.snapshot = com.mine.mio.core.model.StartupSnapshot(sessionId = "s1") }
        val result = tool(fakes).invokeWith(
            buildJsonObject {
                put(
                    "items",
                    buildJsonArray { add(buildJsonObject { put("text", "A"); put("priority", "URGENT") }) },
                )
            },
        )

        assertTrue(result.isError)
        assertTrue("未知优先级" in result.text)
    }

    @Test
    fun `todo_read 回读清单与空态`() = runBlocking {
        val fakes = Fakes().apply { selectionStore.snapshot = com.mine.mio.core.model.StartupSnapshot(sessionId = "s1") }
        val read = TodoReadTool(fakes.store, ChatSelection(fakes.selectionStore, fakes.sessions))
        assertTrue("任务清单为空" in read.invokeWith(JsonObject(emptyMap())).text)

        tool(fakes).invokeWith(args("写开头" to "COMPLETED", "写结尾" to "IN_PROGRESS"))
        val out = read.invokeWith(JsonObject(emptyMap()))
        assertFalse(out.isError)
        assertTrue("[x] 写开头" in out.text && "[>] 写结尾" in out.text, out.text)
        assertTrue("2 项 · 1 完成 · 1 进行中" in out.text)
    }

    @Test
    fun `未知状态可读错误`() = runBlocking {
        val fakes = Fakes().apply { selectionStore.snapshot = com.mine.mio.core.model.StartupSnapshot(sessionId = "s1") }
        val result = tool(fakes).invokeWith(args("A" to "DONE"))

        assertTrue(result.isError)
        assertTrue("未知状态" in result.text)
    }

    @Test
    fun `无会话上下文可读错误`() = runBlocking {
        val fakes = Fakes()
        val result = tool(fakes).invokeWith(args("A" to "PENDING"), sessionId = "")

        assertTrue(result.isError)
        assertTrue("缺少会话上下文" in result.text)
        assertTrue(fakes.store.list("").value.isEmpty())
    }

    @Test
    fun `缺 items 或缺省 status 走默认 PENDING`() = runBlocking {
        val fakes = Fakes().apply { selectionStore.snapshot = com.mine.mio.core.model.StartupSnapshot(sessionId = "s1") }
        val result = tool(fakes).invokeWith(
            buildJsonObject { put("items", buildJsonArray { add(buildJsonObject { put("text", "A") }) }) },
        )

        assertFalse(result.isError)
        assertEquals(TodoStatus.PENDING, fakes.store.list("s1").value.single().status)
        val bad = tool(fakes).invokeWith(JsonObject(emptyMap()))
        assertTrue(bad.isError && "必须是数组" in bad.text)
    }
}
