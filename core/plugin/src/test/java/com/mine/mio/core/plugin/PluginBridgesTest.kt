package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.ToolCallContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertFailsWith

// 现代 mio.* 桥面契约：config 默认值与覆盖 / kv 读写与上限 / http 请求头与权限隔离 / 特殊字符入参。
class PluginBridgesTest {

    @TempDir
    lateinit var root: File

    private val manifest = PluginManifestParser.parse(
        """
        {
          "id": "demo",
          "name": "Demo",
          "version": "1.0.0",
          "permissions": ["http"],
          "settings": [
            {"key": "api_key", "type": "secret", "default": "fallback-key"},
            {"key": "base_url", "type": "text", "default": "https://api.example.com"}
          ],
          "tools": [{"name": "run_demo", "description": "运行演示"}]
        }
        """.trimIndent(),
    )

    @Test
    fun `mio config 读默认值并在保存后即时生效`() = runBlocking {
        val storage = PluginStorage(File(root, ".data"))
        val script = """
            function run_demo(args) {
              return mio.config.get("api_key") + "|" + mio.config.get("base_url");
            }
        """.trimIndent()
        val tool = PluginTool(manifest, manifest.tools[0], script, PluginBridges.forPlugin(manifest, storage))
        val first = invoke(tool)
        assertEquals("fallback-key|https://api.example.com", first.text)

        storage.setConfigValue("demo", "api_key", "live-secret")
        val second = invoke(tool)
        assertEquals("live-secret|https://api.example.com", second.text)
    }

    @Test
    fun `mio kv 支持读写列举删除并守 512KB 上限`() = runBlocking {
        val storage = PluginStorage(File(root, ".data"))
        val script = """
            function run_demo(args) {
              var before = mio.kv.get("cursor");
              mio.kv.set("cursor", "100");
              mio.kv.set("temp", "x");
              mio.kv.remove("temp");
              return String(before) + ":" + mio.kv.get("cursor") + ":" + mio.kv.keys().join(",");
            }
        """.trimIndent()
        val tool = PluginTool(manifest, manifest.tools[0], script, PluginBridges.forPlugin(manifest, storage))
        val result = invoke(tool)
        assertFalse(result.isError)
        assertEquals("null:100:cursor", result.text)
        assertNull(storage.kvGet("demo", "temp"))

        assertFailsWith<PluginException> {
            storage.kvSet("demo", "huge", "a".repeat(PluginStorage.MAX_KV_BYTES + 10))
        }
    }

    @Test
    fun `mio http 透传自定义请求头与结构化响应且受权限门控`() = runBlocking {
        val storage = PluginStorage(File(root, ".data"))
        storage.setConfigValue("demo", "api_key", "tok-9")
        var captured: PluginHttpRequest? = null
        val fakeClient = PluginHttpClient { req ->
            captured = req
            PluginHttpResponse(status = 201, ok = true, headers = mapOf("X-Req" to "ok"), body = """{"id":7}""")
        }
        val script = """
            function run_demo(args) {
              var res = mio.http.request({
                method: "POST",
                url: "https://api.example.com/items",
                headers: { "Authorization": "Bearer " + mio.config.get("api_key") },
                body: JSON.stringify({ q: args.q })
              });
              return res.status + ":" + res.ok + ":" + res.headers["X-Req"] + ":" + res.body;
            }
        """.trimIndent()
        val tool = PluginTool(manifest, manifest.tools[0], script, PluginBridges.forPlugin(manifest, storage, fakeClient))
        val res = invoke(tool, "hello\u2028world")
        assertFalse(res.isError, res.text)
        assertEquals("POST", captured?.method)
        assertEquals("Bearer tok-9", captured?.headers?.get("Authorization"))
        assertTrue(res.text.startsWith("201:true:ok:"))

        // 未声明 http 权限时 mio.http 必须为 undefined
        val noHttpManifest = manifest.copy(permissions = emptyList())
        val probeTool = PluginTool(
            noHttpManifest,
            noHttpManifest.tools[0],
            "function run_demo(a) { return typeof mio.http; }",
            PluginBridges.forPlugin(noHttpManifest, storage, fakeClient),
        )
        assertEquals("undefined", invoke(probeTool).text)
    }

    private suspend fun invoke(tool: PluginTool, q: String = "x") =
        tool.invoke(
            buildJsonObject { put("q", q) },
            ToolCallContext(tool = tool, name = tool.definition.name, arguments = buildJsonObject { put("q", q) }, sessionId = "s1"),
        )
}
