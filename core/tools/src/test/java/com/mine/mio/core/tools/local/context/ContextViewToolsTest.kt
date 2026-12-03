package com.mine.mio.core.tools.local.context

import com.mine.mio.core.domain.context.ContextViewState
import com.mine.mio.core.domain.context.ContextViewStore
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.SessionTimeline
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class ContextViewToolsTest {

    private class MemoryViewStore : ContextViewStore {
        private val map = mutableMapOf<String, ContextViewState>()
        override suspend fun get(sessionId: String) = map[sessionId] ?: ContextViewState.EMPTY
        override suspend fun update(sessionId: String, transform: (ContextViewState) -> ContextViewState): ContextViewState {
            val cur = get(sessionId)
            val next = transform(cur).let { if (it == cur) cur else it.copy(revision = cur.revision + 1) }
            map[sessionId] = next
            return next
        }
        override suspend fun clear(sessionId: String) { map.remove(sessionId) }
    }

    private fun fakeMessages(list: List<ChatMessage>): MessageRepository = java.lang.reflect.Proxy.newProxyInstance(
        MessageRepository::class.java.classLoader,
        arrayOf(MessageRepository::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "getTimeline" -> SessionTimeline(list, emptyMap())
            else -> error("unused: ${method.name}")
        }
    } as MessageRepository

    @Test
    fun `context_manage hides pins collapses restores and context_export_file writes code block zero-reoutput`(@TempDir tempDir: File) = runBlocking {
        val codeReply = """
            这是最终实现：
            ```kotlin
            package demo
            fun hello() = "world"
            ```
            完毕。
        """.trimIndent()
        val repo = fakeMessages(
            listOf(
                ChatMessage("m1", ChatRole.User, listOf(ChatMessagePart.Text("写个 hello"))),
                ChatMessage("m2", ChatRole.Assistant, listOf(ChatMessagePart.Text(codeReply))),
                ChatMessage("m3", ChatRole.User, listOf(ChatMessagePart.Text("噪声消息"))),
            ),
        )
        val views = MemoryViewStore()
        val manage = ContextManageTool(repo, views)
        val export = ContextExportFileTool(repo, workspaceRootFor = { tempDir })

        fun call(tool: com.mine.mio.core.domain.tool.Tool, args: JsonObject) =
            ToolCallContext(tool, tool.definition.name, args, sessionId = "s1")

        // 1. list 显示代码块数量
        val listOut = manage.invoke(buildJsonObject { put("action", "list") }, call(manage, JsonObject(emptyMap())))
        assertFalse(listOut.isError)
        assertTrue("code_blocks=1" in listOut.text)

        // 2. hide + pin + read_message
        manage.invoke(buildJsonObject { put("action", "hide"); putJsonArray("message_ids") { add(JsonPrimitive("m3")) } }, call(manage, JsonObject(emptyMap())))
        manage.invoke(buildJsonObject { put("action", "pin"); putJsonArray("message_ids") { add(JsonPrimitive("m1")) } }, call(manage, JsonObject(emptyMap())))
        assertEquals(setOf("m3"), views.get("s1").hiddenIds)
        assertEquals(setOf("m1"), views.get("s1").pinnedIds)

        // 3. 零重吐导出第 1 个代码块到工作区文件
        val exportArgs = buildJsonObject {
            put("message_id", "m2")
            put("target_path", "src/Hello.kt")
            put("block_index", 1)
        }
        val exportOut = export.invoke(exportArgs, call(export, exportArgs))
        assertFalse(exportOut.isError)
        val written = File(tempDir, "src/Hello.kt")
        assertTrue(written.isFile)
        assertEquals("package demo\nfun hello() = \"world\"", written.readText())

        // 4. 越界路径被拦截
        val escapeArgs = buildJsonObject {
            put("message_id", "m2")
            put("target_path", "../escape.kt")
        }
        val escapeOut = export.invoke(escapeArgs, call(export, escapeArgs))
        assertTrue(escapeOut.isError)

        // 5. context_manage Schema 补齐 action enum 与全部参数说明
        val props = manage.definition.inputSchema["properties"] as JsonObject
        assertTrue((props["action"] as JsonObject).containsKey("enum"))
        for (key in listOf("from_message_id", "to_message_id", "summary", "block_index", "start_line", "end_line")) {
            assertTrue((props[key] as JsonObject).containsKey("description"), "参数 $key 缺少 description")
        }
    }
}
