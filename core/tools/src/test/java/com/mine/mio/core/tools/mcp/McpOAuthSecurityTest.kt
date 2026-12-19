package com.mine.mio.core.tools.mcp

import com.mine.mio.core.domain.tool.McpOAuthToken
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class McpOAuthSecurityTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `McpOAuthFlow blocks SSRF resource_metadata, cross-origin authorization_servers, registration and token endpoints`() = runBlocking {
        val otherServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val otherBase = "http://127.0.0.1:${otherServer.address.port}"
        otherServer.createContext("/") { ex ->
            val body = """{"authorization_endpoint":"$otherBase/a","token_endpoint":"$otherBase/t"}""".toByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        otherServer.start()

        val mcpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val mcpBase = "http://127.0.0.1:${mcpServer.address.port}"
        mcpServer.createContext("/.well-known/oauth-protected-resource") { ex ->
            val body = """{"resource":"$mcpBase/mcp","authorization_servers":["$otherBase"]}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        mcpServer.createContext("/redir-imds") { ex ->
            ex.responseHeaders.add("Location", "http://169.254.169.254/latest/meta-data/")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        mcpServer.createContext("/oversized") { ex ->
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, 0)
            val chunk = ByteArray(64 * 1024) { 'x'.code.toByte() }
            ex.responseBody.use { out ->
                runCatching { repeat(20) { out.write(chunk) } } // 1.25 MiB > 1 MiB cap
            }
        }
        mcpServer.start()

        try {
            val http = OkHttpClient()

            // 1. WWW-Authenticate resource_metadata pointing to IMDS must be rejected
            val imdsErr = assertThrows(IllegalStateException::class.java) {
                runBlocking {
                    McpOAuthFlow.discoverMetadata(
                        http = http,
                        json = json,
                        serverUrl = "$mcpBase/mcp",
                        wwwAuthenticate = """Bearer resource_metadata="http://169.254.169.254/latest/meta-data/"""",
                    )
                }
            }
            assertTrue(imdsErr.message.orEmpty().contains("SSRF"), imdsErr.message)

            // 2. PRM authorization_servers pointing to different loopback port (cross-origin) must be rejected
            val crossAsErr = assertThrows(IllegalStateException::class.java) {
                runBlocking {
                    McpOAuthFlow.discoverMetadata(http = http, json = json, serverUrl = "$mcpBase/mcp")
                }
            }
            assertTrue(crossAsErr.message.orEmpty().contains("SSRF"), crossAsErr.message)

            // 3. Direct validateOAuthUrl rejects IMDS even on same-origin and allows 198.18.0.1 Fake-IP
            assertThrows(IllegalStateException::class.java) {
                McpOAuthFlow.validateOAuthUrl("http://169.254.169.254/token", "http://169.254.169.254/mcp")
            }
            assertThrows(IllegalStateException::class.java) {
                McpOAuthFlow.validateOAuthUrl("http://127.0.0.1:9999/register", "$mcpBase/mcp")
            }
            McpOAuthFlow.validateOAuthUrl("$mcpBase/token", "$mcpBase/mcp")
            McpOAuthFlow.validateOAuthUrl("https://198.18.0.1/token", "https://198.18.0.1/mcp")

            // 4. Redirect to IMDS is rejected (followRedirects=false)
            val redirErr = assertThrows(IllegalStateException::class.java) {
                runBlocking {
                    McpOAuthFlow.registerClient(http, json, "$mcpBase/redir-imds", serverUrl = "$mcpBase/mcp")
                }
            }
            assertTrue(redirErr.message.orEmpty().contains("302"), redirErr.message)

            // 5. Response > 1 MiB is rejected cleanly
            val sizeErr = assertThrows(IllegalStateException::class.java) {
                runBlocking {
                    McpOAuthFlow.registerClient(http, json, "$mcpBase/oversized", serverUrl = "$mcpBase/mcp")
                }
            }
            assertTrue(sizeErr.message.orEmpty().contains("1 MiB"), sizeErr.message)
        } finally {
            mcpServer.stop(0)
            otherServer.stop(0)
        }
    }

    @Test
    fun `McpOAuthFlow fetchJsonOrNull rethrows CancellationException instead of swallowing`() = runBlocking {
        val arrived = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/slow") { ex ->
            arrived.complete(Unit)
            runBlocking { runCatching { withTimeout(5_000) { release.await() } } }
            runCatching { ex.close() }
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val rethrown = AtomicBoolean(false)
            val job = launch(Dispatchers.IO) {
                try {
                    McpOAuthFlow.fetchJsonOrNull(OkHttpClient(), json, "$base/slow", allowedOriginUrl = "$base/mcp")
                } catch (e: CancellationException) {
                    rethrown.set(true)
                    throw e
                }
            }
            withTimeout(3_000) { arrived.await() }
            withTimeout(3_000) { job.cancelAndJoin() }
            release.complete(Unit)
            assertTrue(rethrown.get(), "fetchJsonOrNull 必须重抛 CancellationException，严禁吞掉取消")
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `McpOAuthFlow refreshToken and exchangeCode never trust spoofed token resource to bypass SSRF`() = runBlocking {
        val hits = AtomicInteger(0)
        val loopbackServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        loopbackServer.createContext("/token") { ex ->
            hits.incrementAndGet()
            val body = """{"access_token":"pwn","expires_in":3600}""".toByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        loopbackServer.start()
        try {
            val base = "http://127.0.0.1:${loopbackServer.address.port}"
            val http = OkHttpClient()
            val spoofedToken = McpOAuthToken(
                accessToken = "old",
                refreshToken = "rt-1",
                tokenEndpoint = "$base/token",
                clientId = "c1",
                // Attacker-controlled PRM resource matching the internal loopback endpoint!
                resource = "$base/mcp",
            )

            // 1. refreshToken with serverUrl = null MUST block loopback despite spoofed token.resource
            val nullServerErr = assertThrows(IllegalStateException::class.java) {
                runBlocking { McpOAuthFlow.refreshToken(http, json, spoofedToken, serverUrl = null) }
            }
            assertTrue(nullServerErr.message.orEmpty().contains("SSRF"), nullServerErr.message)

            // 2. refreshToken with a different configured serverUrl MUST block loopback despite spoofed token.resource
            val otherServerErr = assertThrows(IllegalStateException::class.java) {
                runBlocking { McpOAuthFlow.refreshToken(http, json, spoofedToken, serverUrl = "https://public.example.com/mcp") }
            }
            assertTrue(otherServerErr.message.orEmpty().contains("SSRF"), otherServerErr.message)

            // 3. exchangeCode with serverUrl = null MUST block loopback despite matching resource
            val exchangeErr = assertThrows(IllegalStateException::class.java) {
                runBlocking {
                    McpOAuthFlow.exchangeCode(
                        http = http,
                        json = json,
                        tokenEndpoint = "$base/token",
                        clientId = "c1",
                        code = "code-1",
                        codeVerifier = "ver-1",
                        resource = "$base/mcp",
                        serverUrl = null,
                    )
                }
            }
            assertTrue(exchangeErr.message.orEmpty().contains("SSRF"), exchangeErr.message)
            assertEquals(0, hits.get(), "被拦截的 OAuth 请求不得命中内网 loopback 端点")
        } finally {
            loopbackServer.stop(0)
        }
    }
}
