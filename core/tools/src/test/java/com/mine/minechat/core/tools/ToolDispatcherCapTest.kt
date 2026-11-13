package com.mine.minechat.core.tools

import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 出口统一截断契约：所有工具（含 MCP）结果文本 ≤ 24K 字符。
class ToolDispatcherCapTest {

    private class FakeTool(private val result: ToolResultContent) : Tool {
        override val definition = ToolDefinition(
            name = "echo",
            description = "测试工具",
            inputSchema = JsonObject(mapOf("type" to JsonPrimitive("object"))),
            source = ToolSource.LOCAL,
        )

        override suspend fun invoke(arguments: JsonObject, call: com.mine.minechat.core.domain.tool.ToolCallContext): ToolResultContent = result
    }

    private class FakeCatalog(private vararg val tools: Tool) : ToolCatalog {
        override fun all(): List<Tool> = tools.toList()
        override fun findByName(name: String): Tool? = tools.firstOrNull { it.definition.name == name }
        override suspend fun refreshMCP(serverIds: List<String>) = Unit
    }

    private fun dispatch(result: ToolResultContent): ToolResultContent = runBlocking {
        ToolDispatcherImpl(FakeCatalog(FakeTool(result))).dispatch(
            "echo",
            JsonObject(emptyMap()),
            com.mine.minechat.core.domain.tool.TurnIdentity(sessionId = "s-test"),
        )
    }

    @Test
    fun `短结果原样通过`() {
        val result = dispatch(ToolResultContent("ok"))
        assertEquals("ok", result.text)
        assertFalse(result.isError)
    }

    @Test
    fun `超长结果保头保尾中段截断带说明`() {
        // 33K：头 20K（H）+ 中段 9K（M）+ 尾 4K（T）
        val huge = "H".repeat(20_000) + "M".repeat(9_000) + "T".repeat(4_000)
        val out = dispatch(ToolResultContent(huge))
        // 头部原样保留（截的是「回传」，不是内容本身）
        assertTrue(out.text.startsWith("H".repeat(20_000)))
        // 尾部原样保留：退出码/错误摘要/结论行住在尾部，只保头会切掉信息密度最高的一段
        assertTrue(out.text.endsWith("T".repeat(4_000)))
        // 中段换说明标记，正文 M 一字不出关
        assertTrue(out.text.contains("[...中段已截断：省略约 9000 字符"))
        assertFalse(out.text.contains("M"))
    }

    @Test
    fun `错误结果同样截断且 isError 保持`() {
        val out = dispatch(ToolResultContent("e".repeat(30_000), isError = true))
        assertTrue(out.isError)
        assertEquals(20_000, out.text.takeWhile { it == 'e' }.length)
        assertTrue(out.text.contains("已截断"))
        // 尾部同样是 e（保尾不丢错误正文）
        assertTrue(out.text.endsWith("e".repeat(4_000)))
    }

    @Test
    fun `恰好等于上限不截断`() {
        val edge = "y".repeat(24_000)
        assertEquals(edge, dispatch(ToolResultContent(edge)).text)
    }

    // 图片生成：截断只动 text，images 原样出关——钉死防手滑改成整包重建。
    @Test
    fun `图片回显 URI 原样带过不受文本截断影响`() {
        val out = dispatch(ToolResultContent("x".repeat(30_000), images = listOf("file:///upload/gen_1_abcd.png")))
        assertEquals(listOf("file:///upload/gen_1_abcd.png"), out.images)
    }
}
