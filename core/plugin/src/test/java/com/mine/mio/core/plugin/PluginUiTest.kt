package com.mine.mio.core.plugin

import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import kotlin.test.assertFailsWith

// 插件独立页（#120 M2）契约：manifest.ui 校验 / 入口存在预检 / 开关持久化 / 资产越界守卫 / V8 invokeUiAction 往返。
class PluginUiTest {

    @TempDir
    lateinit var root: File

    private fun stagingUiPlugin(
        id: String = "board",
        entry: String = "ui/index.html",
        createEntry: Boolean = true,
        permissions: String = """[]""",
        script: String = """
            async function board_ping() { return "pong"; }
            async function saveNote(args) {
              await mio.kv.set("note", args.text);
              return { saved: await mio.kv.get("note") };
            }
            async function badHttp() {
              return await mio.http.get("https://example.com");
            }
        """.trimIndent(),
    ): File {
        val dir = File(root, "staging/$id").apply { mkdirs() }
        File(dir, "manifest.json").writeText(
            """
            {
              "id": "$id",
              "name": "便签板",
              "version": "1.0.0",
              "permissions": $permissions,
              "ui": { "title": "便签控制台", "entry": "$entry" },
              "tools": [{ "name": "board_ping", "description": "ping" }]
            }
            """.trimIndent(),
        )
        File(dir, "main.js").writeText(script)
        if (createEntry) {
            File(dir, entry).apply {
                parentFile?.mkdirs()
                writeText("<!doctype html><html><body><h1>Hi</h1></body></html>")
            }
        }
        return dir
    }

    @Test
    fun `manifest ui 路径穿越与非法前缀被拒绝`() {
        val badEntries = listOf("../escape.html", "/etc/passwd", ".data/secret.json", "ui/a\\\\b.html", "")
        for (bad in badEntries) {
            val raw = """
                {"id":"p1","name":"P","version":"1.0.0","ui":{"title":"页","entry":"$bad"},
                 "tools":[{"name":"t1","description":"d"}]}
            """.trimIndent()
            assertFailsWith<PluginException>("非法 ui.entry 应被拒绝：$bad") {
                PluginManifestParser.parse(raw)
            }
        }
    }

    @Test
    fun `入口文件缺失时预检失败`() = runBlocking {
        val m = PluginManager(File(root, "plugins"), jsEngine = NodeTestJsEngine())
        val dir = stagingUiPlugin(createEntry = false)
        assertFailsWith<PluginException> {
            m.installFrom(dir, existingToolNames = emptySet())
        }
        Unit
    }

    @Test
    fun `页面开关持久化且 resolveUiAsset 守卫越界与私有数据目录`() = runBlocking {
        val pluginsRoot = File(root, "plugins")
        val m1 = PluginManager(pluginsRoot, jsEngine = NodeTestJsEngine())
        m1.installFrom(stagingUiPlugin(), existingToolNames = emptySet())

        val installed = m1.plugins.value.single()
        assertEquals("便签控制台", installed.manifest.ui?.title)
        assertTrue(installed.uiEnabled, "安装后默认启用页面")
        assertNotNull(m1.resolveUiAsset("board", "ui/index.html"))
        assertNull(m1.resolveUiAsset("board", "../state.json"), "禁止路径穿越")
        assertNull(m1.resolveUiAsset("board", ".data/kv.json"), "禁止读取 .data 私有存储")

        m1.setUiEnabled("board", false)
        assertFalse(m1.plugins.value.single().uiEnabled)
        assertNull(m1.resolveUiAsset("board", "ui/index.html"), "关闭页面后拒绝提供资产")

        // 重新实例化管理器验证 state.json 持久化
        val m2 = PluginManager(pluginsRoot, jsEngine = NodeTestJsEngine())
        assertFalse(m2.plugins.value.single().uiEnabled, "uiEnabled 必须跨重启持久化")
    }

    @Test
    fun `invokeUiAction 经 V8 沙箱执行并复用既有权限围栏`(): Unit = runBlocking {
        val m = PluginManager(File(root, "plugins"), jsEngine = NodeTestJsEngine())
        m.installFrom(stagingUiPlugin(), existingToolNames = emptySet())

        val result = m.invokeUiAction("board", "saveNote", buildJsonObject { put("text", "hello mio") })
        assertEquals("hello mio", result.jsonObject["saved"]?.jsonPrimitive?.content)

        // 未声明 http 权限的函数调用必须被既有围栏拒绝
        assertFailsWith<Throwable> {
            m.invokeUiAction("board", "badHttp", JsonObject(emptyMap()))
        }

        // 非法函数名拒绝
        assertFailsWith<PluginException> {
            m.invokeUiAction("board", "1bad;alert()", JsonObject(emptyMap()))
        }

        // 关闭页面后拒绝执行动作
        m.setUiEnabled("board", false)
        assertFailsWith<PluginException> {
            m.invokeUiAction("board", "saveNote", buildJsonObject { put("text", "x") })
        }
    }
}
