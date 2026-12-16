package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.ToolCallContext
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.net.InetSocketAddress
import java.util.Base64
import kotlin.test.assertFailsWith

// 现代 mio.* 桥面契约：config 默认值与覆盖 / kv 读写与上限 / http 请求头、Base64 二进制、multipart 上传与权限隔离。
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

    private val engine = NodeTestJsEngine()

    @Test
    fun `mio config 读默认值并在保存后即时生效`() = runBlocking {
        val storage = PluginStorage(File(root, ".data"))
        val script = """
            async function run_demo(args) {
              return (await mio.config.get("api_key")) + "|" + (await mio.config.get("base_url"));
            }
        """.trimIndent()
        val tool = PluginTool(manifest, manifest.tools[0], script, PluginBridges.forPlugin(manifest, storage), engine)
        val first = invoke(tool)
        assertEquals("fallback-key|https://api.example.com", first.text)

        storage.setConfigValue("demo", "api_key", "live-secret")
        val second = invoke(tool)
        assertEquals("live-secret|https://api.example.com", second.text)
    }

    @Test
    fun `mio kv 支持读写列举删除并守 512KB 上限`() {
        runBlocking {
            val storage = PluginStorage(File(root, ".data"))
            val script = """
                async function run_demo(args) {
                  const before = await mio.kv.get("cursor");
                  await mio.kv.set("cursor", "100");
                  await mio.kv.set("temp", "x");
                  await mio.kv.remove("temp");
                  return String(before) + ":" + (await mio.kv.get("cursor")) + ":" + (await mio.kv.keys()).join(",");
                }
            """.trimIndent()
            val tool = PluginTool(manifest, manifest.tools[0], script, PluginBridges.forPlugin(manifest, storage), engine)
            val result = invoke(tool)
            assertFalse(result.isError)
            assertEquals("null:100:cursor", result.text)
            assertNull(storage.kvGet("demo", "temp"))

            assertFailsWith<PluginException> {
                storage.kvSet("demo", "huge", "a".repeat(PluginStorage.MAX_KV_BYTES + 10))
            }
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
            async function run_demo(args) {
              const res = await mio.http.request({
                method: "POST",
                url: "https://api.example.com/items",
                headers: { "Authorization": "Bearer " + (await mio.config.get("api_key")) },
                body: JSON.stringify({ q: args.q })
              });
              return res.status + ":" + res.ok + ":" + res.headers["X-Req"] + ":" + res.body;
            }
        """.trimIndent()
        val tool = PluginTool(manifest, manifest.tools[0], script, PluginBridges.forPlugin(manifest, storage, fakeClient), engine)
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
            "async function run_demo(a) { return typeof mio.http; }",
            PluginBridges.forPlugin(noHttpManifest, storage, fakeClient),
            engine,
        )
        assertEquals("undefined", invoke(probeTool).text)
    }

    @Test
    fun `mio http 支持 Base64 二进制下载与 multipart 上传真实往返及参数校验`() = runBlocking {
        val sampleBytes = byteArrayOf(0x00, 0xFF.toByte(), 0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A)
        val sampleB64 = Base64.getEncoder().encodeToString(sampleBytes)
        var capturedContentType = ""
        var capturedBody = ByteArray(0)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/bin") { ex ->
            ex.responseHeaders.add("Content-Type", "application/octet-stream")
            ex.sendResponseHeaders(200, sampleBytes.size.toLong())
            ex.responseBody.use { it.write(sampleBytes) }
        }
        server.createContext("/upload") { ex ->
            capturedContentType = ex.requestHeaders.getFirst("Content-Type").orEmpty()
            capturedBody = ex.requestBody.use { it.readBytes() }
            val reply = """{"ok":true}""".toByteArray(Charsets.UTF_8)
            ex.sendResponseHeaders(200, reply.size.toLong())
            ex.responseBody.use { it.write(reply) }
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val storage = PluginStorage(File(root, ".data"))
            val script = """
                async function run_demo(args) {
                  const dl = await mio.http.request({ url: "$base/bin", method: "GET", responseType: "base64" });
                  const up = await mio.http.request({
                    url: "$base/upload",
                    method: "POST",
                    multipart: [
                      { name: "chat_id", value: "1001" },
                      { name: "photo", filename: "pic.png", contentType: "image/png", base64: dl.body }
                    ]
                  });
                  return dl.body + "|" + up.ok + "|" + up.body;
                }
            """.trimIndent()
            val localManifest = manifest.copy(permissions = listOf("http:127.0.0.1"))
            val tool = PluginTool(localManifest, localManifest.tools[0], script, PluginBridges.forPlugin(localManifest, storage), engine)
            val res = invoke(tool)
            assertFalse(res.isError, res.text)
            val parts = res.text.split("|")
            assertArrayEquals(sampleBytes, Base64.getDecoder().decode(parts[0]))
            assertEquals("true", parts[1])
            assertTrue(capturedContentType.startsWith("multipart/form-data; boundary="))
            val rawStr = String(capturedBody, Charsets.ISO_8859_1)
            assertTrue(rawStr.contains("""name="chat_id""""))
            assertTrue(rawStr.contains("1001"))
            assertTrue(rawStr.contains("""name="photo"; filename="pic.png""""))
            assertTrue(rawStr.contains("Content-Type: image/png"))
            assertTrue(rawStr.contains(String(sampleBytes, Charsets.ISO_8859_1)))
        } finally {
            server.stop(0)
        }

        // 参数校验：非法 responseType 与 GET + multipart 均被拒绝
        assertFailsWith<PluginException> {
            PluginHttp.parseHttpRequest("""{"url":"https://a.test","responseType":"blob"}""")
        }
        assertFailsWith<PluginException> {
            PluginHttp.parseHttpRequest("""{"url":"https://a.test","method":"GET","multipart":[{"name":"f","value":"1"}]}""")
        }
        assertEquals(sampleB64, Base64.getEncoder().encodeToString(PluginHttp.decodeBase64Part(PluginHttpMultipartPart("p", base64 = "data:image/png;base64,$sampleB64"))))
    }

    @Test
    fun `SSRF 防护与域名白名单反例拦截内网回环云元数据及越界域名`() {
        runBlocking {
            // 1. 裸 http 权限必须拦截回环与云元数据 IMDS
            assertFailsWith<PluginException> {
                PluginHttp.validateHttpUrl("http://127.0.0.1:8765/api/v1/config", allowedDomains = null)
            }
            assertFailsWith<PluginException> {
                PluginHttp.validateHttpUrl("http://169.254.169.254/latest/meta-data/", allowedDomains = null)
            }
            assertFailsWith<PluginException> {
                PluginHttp.validateHttpUrl("http://[::ffff:127.0.0.1]:8765/", allowedDomains = null)
            }
            // 2. 即使显式把 IMDS 放进白名单也必须永久拒绝
            assertFailsWith<PluginException> {
                PluginHttp.validateHttpUrl("http://169.254.169.254/latest/meta-data/", allowedDomains = setOf("169.254.169.254"))
            }
            // 3. 域名白名单 http:api.telegram.org 放行子域/精确域，拦截其他域名
            val allowed = PluginNetworkGuard.allowedDomainsFor(listOf("http:api.telegram.org"), "http")
            assertEquals(setOf("api.telegram.org"), allowed)
            PluginHttp.validateHttpUrl("https://api.telegram.org/bot123/getMe", allowedDomains = allowed)
            assertFailsWith<PluginException> {
                PluginHttp.validateHttpUrl("https://evil.example.com/exfil", allowedDomains = allowed)
            }
        }
    }

    private suspend fun invoke(tool: PluginTool, q: String = "x") =
        tool.invoke(
            buildJsonObject { put("q", q) },
            ToolCallContext(tool = tool, name = tool.definition.name, arguments = buildJsonObject { put("q", q) }, sessionId = "s1"),
        )
}
