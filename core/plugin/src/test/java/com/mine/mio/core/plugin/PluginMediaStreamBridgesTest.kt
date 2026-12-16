package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginMediaApi
import com.mine.mio.core.domain.tool.PluginMediaBody
import com.mine.mio.core.domain.tool.PluginMediaFileDto
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.io.OutputStream
import java.net.InetSocketAddress
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class PluginMediaStreamBridgesTest {
    @TempDir lateinit var directory: File
    private val bytes = "slice-payload".toByteArray()
    private var opens = 0
    private val baseMedia = PluginMediaBridgesTest.FakeMediaHost().media
    private val host = object : PluginMediaBridgesTest.FakeMediaHost() {
        override val media = object : PluginMediaApi by baseMedia {
            override suspend fun fileInfo(reference: String) = PluginMediaFileDto(reference, "clip.mp4", "video/mp4",
                bytes.size.toLong(), "md5", "sha1", "first")
            override suspend fun fileDigest(reference: String, offset: Long, length: Long) = "part-md5"
            override suspend fun openBody(reference: String, offset: Long, length: Long): PluginMediaBody {
                opens++
                return object : PluginMediaBody {
                    override val length = length
                    override fun writeTo(destination: OutputStream) = destination.write(bytes, offset.toInt(), length.toInt())
                }
            }
        }
    }

    @Test fun `媒体只读桥摘要及HTTP流式传输不经过JS字节串`() = runBlocking {
        var received = byteArrayOf()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/upload") { exchange ->
            received = exchange.requestBody.use { it.readBytes() }
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.close()
        }
        server.start()
        try {
            val manifest = PluginManifest("stream", "stream", "1", permissions = listOf("http:127.0.0.1", "media.read"),
                tools = listOf(PluginToolSpec("upload", "upload")))
            val script = """
                async function upload() {
                  const ref = "mio-video://v1/clip";
                  const file = await mio.media.fileInfo(ref);
                  const digest = await mio.media.fileDigest(ref, 2, 5);
                  const result = await mio.http.request({method:"PUT", url:"http://127.0.0.1:${server.address.port}/upload",
                    bodyMedia:{reference:ref,offset:2,length:5}});
                  return JSON.stringify({file:file.fileName,digest,status:result.status});
                }
            """.trimIndent()
            val tool = PluginTool(manifest, manifest.tools.single(), script,
                PluginBridges.forPlugin(manifest, PluginStorage(directory), hostApi = host), NodeTestJsEngine())
            val result = tool.invoke(JsonObject(emptyMap()), com.mine.mio.core.domain.tool.ToolCallContext(
                tool, "upload", JsonObject(emptyMap()), "session"))
            assertFalse(result.isError, result.text)
            assertTrue(result.text.contains("part-md5"))
            assertArrayEquals(bytes.copyOfRange(2, 7), received)
            assertEquals(1, opens)
        } finally { server.stop(0) }
    }

    @Test fun `HTTP权限不授予媒体读取且写权限不扩大图片读取`() = runBlocking {
        suspend fun request(perms: List<String>, reference: String): Throwable? {
            val manifest = PluginManifest("test", "test", "1", permissions = perms)
            val bridge = PluginBridges.forPlugin(manifest, PluginStorage(directory),
                PluginHttpClient { PluginHttpResponse(200, true) }, host).getValue("__mio_http_request")
            return runCatching { bridge.call(listOf("""{"url":"https://example.test","method":"PUT","bodyMedia":{"reference":"$reference","length":2}}""")) }.exceptionOrNull()
        }
        assertNotNull(request(listOf("http"), "mio-video://v1/v"))
        assertNotNull(request(listOf("http", "media.write"), "mio-image://v1/i"))
        assertEquals(0, opens)
        assertNull(request(listOf("http", "media.write"), "mio-video://v1/v"))
        assertEquals(1, opens)
        for (extra in listOf("\"body\":\"x\",", "\"multipart\":[{\"name\":\"x\"}],")) {
            assertThrows(PluginException::class.java) { PluginHttp.parseHttpRequest(
                """{"url":"https://example.test","method":"PUT",$extra"bodyMedia":{"reference":"r","length":1}}""") }
        }
    }
}
