package com.mine.mio.core.tools.local.webgrab

import com.mine.mio.core.domain.tool.ToolCallContext
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress

class HttpWebPageFetcherTest {

    @Test
    fun `fetches html, text and markdown via loopback server and filters noise`() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/article") { ex ->
            val html = """
                <html>
                  <head><title>Demo</title><style>.x{color:red}</style></head>
                  <body>
                    <nav>Ignore Nav</nav>
                    <article>
                      <h1>Hello Mio</h1>
                      <p>Read <a href="/docs">documentation</a> and run <code>mio --version</code>.</p>
                      <script>alert("noise")</script>
                    </article>
                    <footer>Ignore Footer</footer>
                  </body>
                </html>
            """.trimIndent().toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            ex.sendResponseHeaders(200, html.size.toLong())
            ex.responseBody.use { it.write(html) }
        }
        server.createContext("/blocked") { ex ->
            ex.sendResponseHeaders(403, -1)
            ex.close()
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val client = OkHttpClient()
            val tool = httpWebGrabTools(client).single()
            val call = ToolCallContext(
                tool = tool,
                name = "url_content",
                arguments = buildJsonObject {},
                sessionId = "s1",
                callId = "c1",
            )

            val md = tool.invoke(buildJsonObject { put("url", "$base/article"); put("format", "markdown") }, call)
            assertFalse(md.isError, md.text)
            assertTrue(md.text.contains("# Hello Mio"), md.text)
            assertTrue(md.text.contains("[documentation]($base/docs)"), md.text)
            assertTrue(md.text.contains("`mio --version`"), md.text)
            assertFalse(md.text.contains("Ignore Nav"), md.text)
            assertFalse(md.text.contains("alert"), md.text)

            val htmlRes = tool.invoke(buildJsonObject { put("url", "$base/article"); put("format", "html") }, call)
            assertFalse(htmlRes.isError)
            assertTrue(htmlRes.text.contains("<article>"))

            val blocked = tool.invoke(buildJsonObject { put("url", "$base/blocked") }, call)
            assertTrue(blocked.isError)
            assertTrue(blocked.text.contains("403"), blocked.text)
        } finally {
            server.stop(0)
        }
    }
}
