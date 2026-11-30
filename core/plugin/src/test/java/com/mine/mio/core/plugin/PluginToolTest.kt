package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.model.ToolApprovalPolicy
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 插件工具契约：JS 函数收参回文本 / 定义面（source=PLUGIN、group=插件 id、审批默认 ASK）/
// 桥权限门（未声明 http 则桥不可见）/ 脚本错误转 ❌ 可读。
class PluginToolTest {

    private val manifest = PluginManifestParser.parse(
        """
        {"id":"weather","name":"天气","version":"1.0.0","permissions":["http"],
         "tools":[{"name":"weather_query","description":"查询天气","inputSchema":{"type":"object"}}]}
        """.trimIndent(),
    )

    private val engine = NodeTestJsEngine()

    private fun tool(permissions: List<String> = manifest.permissions, script: String = "async function weather_query(a) { return `城市：\${a.city}`; }") =
        PluginTool(
            manifest = manifest,
            spec = manifest.tools[0],
            script = script,
            bridges = PluginBridges.forPermissions(permissions),
            engine = engine,
        )

    private fun args(city: String = "东京"): JsonObject = buildJsonObject { put("city", city) }

    private suspend fun invoke(t: PluginTool) =
        t.invoke(args(), ToolCallContext(tool = t, name = t.definition.name, arguments = args(), sessionId = "s1"))

    @Test
    fun `JS 函数收参返回文本`() = runBlocking {
        val result = invoke(tool())
        assertFalse(result.isError)
        assertEquals("城市：东京", result.text)
    }

    @Test
    fun `定义面-source 为 PLUGIN 且审批默认 ASK`() {
        val d = tool().definition
        assertEquals(ToolSource.PLUGIN, d.source)
        assertEquals("weather", d.group, "group = 插件 id（搜索分组 + 插件分区判据）")
        assertEquals(ToolApprovalPolicy.ASK, d.approval, "第三方代码每调先过审批闸")
    }

    @Test
    fun `声明 http 权限时 mio_http 可见`() = runBlocking {
        val probe = engine.execute(
            script = "",
            bridges = PluginBridges.forPermissions(listOf("http")),
            preamble = PluginBridges.MIO_BRIDGE_PREAMBLE,
            entryExpression = "typeof mio.http?.request",
        )
        assertEquals("function", probe, "声明 http ⇒ mio.http.request 在场")
    }

    @Test
    fun `未声明 http 权限时 mio_http 不可见`() = runBlocking {
        val probe = engine.execute(
            script = "",
            bridges = PluginBridges.forPermissions(emptyList()),
            preamble = PluginBridges.MIO_BRIDGE_PREAMBLE,
            entryExpression = "typeof mio.http",
        )
        assertEquals("undefined", probe, "权限门：未声明 = 命名空间不存在")
    }

    @Test
    fun `脚本抛错转可读失败不抛异常`() = runBlocking {
        val t = tool(script = "async function weather_query(a) { return missing_fn(); }")
        val result = invoke(t)
        assertTrue(result.isError)
        assertTrue(result.text.contains("执行失败"))
    }

    @Test
    fun `无返回值给占位文本`() = runBlocking {
        val t = tool(script = "async function weather_query(a) { const x = 1; }")
        val result = invoke(t)
        assertFalse(result.isError)
        assertTrue(result.text.contains("无返回值"))
    }

    @Test
    fun `清单可声明工具 access、executionMode 与 timeoutMs 且审批仍强制 ASK`() {
        val metaManifest = PluginManifestParser.parse(
            """
            {"id":"reader","name":"只读","version":"1.0.0","permissions":[],
             "tools":[{"name":"read_note","description":"读笔记","inputSchema":{"type":"object"},
               "access":"read","executionMode":"parallel","timeoutMs":5000}]}
            """.trimIndent(),
        )
        val t = PluginTool(
            manifest = metaManifest,
            spec = metaManifest.tools[0],
            script = "async function read_note() { return 'ok'; }",
            bridges = PluginBridges.forPermissions(emptyList()),
            engine = engine,
        )
        assertEquals(com.mine.mio.core.model.ToolAccess.READ, t.definition.access)
        assertEquals(com.mine.mio.core.model.ToolExecutionMode.PARALLEL, t.definition.executionMode)
        assertEquals(5000L, t.definition.timeoutMs)
        assertEquals(ToolApprovalPolicy.ASK, t.definition.approval)
    }
}
