package com.mine.minechat.core.plugin

import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.model.ToolSource
import com.mine.minechat.core.model.ToolApprovalPolicy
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

    private fun tool(permissions: List<String> = manifest.permissions, script: String = "function weather_query(a) { return '城市：' + a.city; }") =
        PluginTool(
            manifest = manifest,
            spec = manifest.tools[0],
            script = script,
            bridges = PluginBridges.forPermissions(permissions),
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
    fun `声明 http 权限时桥可见`() {
        // 探桥在场性：脚本调 typeof（不真发网络）
        val probe = PluginSandbox().execute(
            "typeof mc_http_get;",
            bridges = PluginBridges.forPermissions(listOf("http")),
        )
        assertEquals("function", probe, "声明 http ⇒ mc_http_get 在场")
    }

    @Test
    fun `未声明 http 权限时桥不可见`() {
        val probe = PluginSandbox().execute(
            "typeof mc_http_get;",
            bridges = PluginBridges.forPermissions(emptyList()),
        )
        assertEquals("undefined", probe, "权限门：未声明 = 桥不存在")
    }

    @Test
    fun `脚本抛错转可读失败不抛异常`() = runBlocking {
        val t = tool(script = "function weather_query(a) { return missing_fn(); }")
        val result = invoke(t)
        assertTrue(result.isError)
        assertTrue(result.text.contains("执行失败"))
    }

    @Test
    fun `无返回值给占位文本`() = runBlocking {
        val t = tool(script = "function weather_query(a) { var x = 1; }")
        val result = invoke(t)
        assertFalse(result.isError)
        assertTrue(result.text.contains("无返回值"))
    }
}
