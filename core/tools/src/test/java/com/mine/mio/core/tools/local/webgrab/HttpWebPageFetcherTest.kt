package com.mine.mio.core.tools.local.webgrab

import com.mine.mio.core.domain.tool.ToolCallContext
import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.UnknownHostException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Dns
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HttpWebPageFetcherTest {

    @Test
    fun `fetches html, text and markdown via test-allowlisted loopback server and filters noise`() = runBlocking {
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

            // Production-default url_content & HttpWebPageFetcher MUST reject loopback SSRF
            val prodTool = httpWebGrabTools(client).single()
            val call = ToolCallContext(
                tool = prodTool,
                name = "url_content",
                arguments = buildJsonObject {},
                sessionId = "s1",
                callId = "c1",
            )
            val ssrfRes = prodTool.invoke(buildJsonObject { put("url", "$base/article") }, call)
            assertTrue(ssrfRes.isError, "默认 url_content 必须拦截 127.0.0.1 回环 SSRF：${ssrfRes.text}")
            assertTrue(ssrfRes.text.contains("SSRF"), ssrfRes.text)

            val prodFetch = HttpWebPageFetcher(client).fetch("$base/article", GrabFormat.MARKDOWN)
            assertTrue(prodFetch is GrabOutcome.Fail && prodFetch.message.contains("SSRF"), "$prodFetch")

            // Test-allowlisted fetcher exercises real HTML/Markdown extraction and 403 handling
            val testFetcher = HttpWebPageFetcher(
                client = client,
                urlChecker = { null },
                addressBlocker = { false },
            )
            val md = testFetcher.fetch("$base/article", GrabFormat.MARKDOWN) as GrabOutcome.Ok
            assertTrue(md.text.contains("# Hello Mio"), md.text)
            assertTrue(md.text.contains("[documentation]($base/docs)"), md.text)
            assertTrue(md.text.contains("`mio --version`"), md.text)
            assertFalse(md.text.contains("Ignore Nav"), md.text)
            assertFalse(md.text.contains("alert"), md.text)

            val htmlRes = testFetcher.fetch("$base/article", GrabFormat.HTML) as GrabOutcome.Ok
            assertTrue(htmlRes.text.contains("<article>"))

            val blocked = testFetcher.fetch("$base/blocked", GrabFormat.MARKDOWN)
            assertTrue(blocked is GrabOutcome.Fail && blocked.message.contains("403"), "$blocked")
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `WebGrabSsrfGuard blocks loopback, IMDS, private, mapped or compat IPv6, and unresolvable hosts while preserving 198_18 TUN Fake-IP`() {
        val blocked = listOf(
            "http://127.0.0.1:8765/api/v1/info",
            "http://localhost:8765/",
            "http://169.254.169.254/latest/meta-data/",
            "http://metadata.google.internal/computeMetadata/v1/",
            "http://metadata.goog/",
            "http://instance-data/",
            "http://0.0.0.0/",
            "http://240.0.0.1/",
            "http://10.0.0.1/",
            "http://172.16.0.1/",
            "http://192.168.1.1/",
            "http://100.64.0.1/",
            "http://[::1]/",
            "http://[fe80::1]/",
            "http://[fc00::1]/",
            "http://[::ffff:127.0.0.1]/",
            "http://[::ffff:169.254.169.254]/",
            "http://[::127.0.0.1]/",
            "http://bad host/",
            "file:///etc/passwd",
        )
        for (url in blocked) {
            assertNotNull(WebGrabSsrfGuard.checkUrl(url), "必须拦截危险或非法 URL：$url")
        }

        // Fail-closed on DNS resolution failure / empty answer (deterministic even under TUN Fake-IP proxies)
        assertNotNull(
            WebGrabSsrfGuard.checkUrl("http://unresolvable.example.test/") { throw UnknownHostException("NXDOMAIN") },
            "DNS 解析失败必须默认拒绝（fail-closed）",
        )
        assertNotNull(
            WebGrabSsrfGuard.checkUrl("http://empty-dns.example.test/") { emptyArray() },
            "DNS 返回空地址集必须默认拒绝（fail-closed）",
        )

        // Preserve 198.18.0.0/15 TUN Fake-IP for Clash/Mihomo/Surge users
        assertNull(WebGrabSsrfGuard.checkUrl("http://198.18.0.1/article"))
        assertNull(WebGrabSsrfGuard.checkUrl("https://198.19.255.254/docs"))
        assertFalse(WebGrabSsrfGuard.isBlockedAddress(InetAddress.getByName("198.18.0.1")))
        assertFalse(WebGrabSsrfGuard.isBlockedAddress(InetAddress.getByName("198.19.255.254")))
        assertTrue(WebGrabSsrfGuard.isBlockedAddress(InetAddress.getByAddress(ByteArray(16).also {
            it[12] = 127; it[15] = 1
        })), "IPv4-compatible IPv6 ::127.0.0.1 必须被拦截")
    }

    @Test
    fun `HttpWebPageFetcher blocks 302 redirect to IMDS, DNS rebinding, and oversized body above 8 MiB`() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/redir-imds") { ex ->
            ex.responseHeaders.add("Location", "http://169.254.169.254/latest/meta-data/")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        server.createContext("/huge") { ex ->
            ex.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            ex.sendResponseHeaders(200, 0) // chunked, no Content-Length header
            val chunk = ByteArray(64 * 1024) { 'a'.code.toByte() }
            ex.responseBody.use { out ->
                runCatching {
                    // Stream > 8 MiB (140 * 64 KiB = 8.75 MiB)
                    repeat(140) { out.write(chunk) }
                }
            }
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val client = OkHttpClient()

            // 1. 302 redirect to IMDS: allow only the initial test URL; redirect hop hits real WebGrabSsrfGuard.checkUrl
            val redirFetcher = HttpWebPageFetcher(
                client = client,
                urlChecker = { u -> if (u == "$base/redir-imds") null else WebGrabSsrfGuard.checkUrl(u) },
                addressBlocker = { addr -> addr.hostAddress != "127.0.0.1" && WebGrabSsrfGuard.isBlockedAddress(addr) },
            )
            val redirRes = redirFetcher.fetch("$base/redir-imds", GrabFormat.TEXT)
            assertTrue(redirRes is GrabOutcome.Fail && redirRes.message.contains("SSRF"), "302→IMDS 必须被拦截：$redirRes")

            // 2. DNS rebinding: initial URL passes urlChecker, but OkHttp DNS resolves to 127.0.0.1 -> validating Dns blocks
            val rebindClient = client.newBuilder()
                .dns(Dns { listOf(InetAddress.getByName("127.0.0.1")) })
                .build()
            val rebindFetcher = HttpWebPageFetcher(
                client = rebindClient,
                urlChecker = { null },
                addressBlocker = WebGrabSsrfGuard::isBlockedAddress,
            )
            val rebindRes = rebindFetcher.fetch("http://rebind.example.test:${server.address.port}/article", GrabFormat.TEXT)
            assertTrue(rebindRes is GrabOutcome.Fail && rebindRes.message.contains("SSRF"), "DNS 重绑定必须被拦截：$rebindRes")

            // 3. Oversized > 8 MiB chunked body must fail cleanly without OOM
            val capFetcher = HttpWebPageFetcher(
                client = client,
                urlChecker = { null },
                addressBlocker = { false },
            )
            val hugeRes = capFetcher.fetch("$base/huge", GrabFormat.HTML)
            assertTrue(hugeRes is GrabOutcome.Fail && hugeRes.message.contains("8 MiB"), "超 8 MiB 响应体必须熔断：$hugeRes")
        } finally {
            server.stop(0)
        }
    }
}
