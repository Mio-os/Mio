package com.mine.mio.core.remote

import com.mine.mio.core.server.api.ServerCapabilities
import com.mine.mio.core.server.api.ServerNodeProfile
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RemotePrewarmCapabilityGateTest {

    private fun startStubServer(
        onRequest: (String) -> Unit,
    ): HttpServer {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            val path = ex.requestURI.path
            onRequest(path)
            val body = when {
                path.endsWith("/containers/runtime") -> """{"defaultContainerUrl":"","statuses":{},"installFailures":{}}"""
                path.endsWith("/config") || path.endsWith("/user-profile") || path.endsWith("/node-background") ||
                    path.endsWith("/usage/stats") || path.endsWith("/tools/settings") ||
                    path.endsWith("/web-search/settings") || path.endsWith("/mcp/oauth") -> "{}"
                else -> "[]"
            }.toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        return server
    }

    @Test
    fun `无 linux_container 能力节点后台预热不请求 containers 与 containers runtime`() {
        val paths = CopyOnWriteArrayList<String>()
        val coreTargets = setOf("/api/v1/providers", "/api/v1/workspaces", "/api/v1/mcp-servers")
        val remainingCore = java.util.Collections.synchronizedSet(coreTargets.toMutableSet())
        val corePrewarmed = CountDownLatch(coreTargets.size)
        val server = startStubServer { path ->
            paths.add(path)
            if (remainingCore.remove(path)) corePrewarmed.countDown()
        }
        val cacheDir = Files.createTempDirectory("mio-prewarm-non-container").toFile()
        val httpClient = OkHttpClient()
        val profile = ServerNodeProfile(
            id = "pc-node",
            name = "PC",
            baseUrl = "http://127.0.0.1:${server.address.port}",
            lastCapabilities = setOf(ServerCapabilities.CORE_CHAT, ServerCapabilities.WORKSPACE),
        )
        val client = RemoteMioClientFactory.build(
            profile = profile,
            cacheRoot = cacheDir,
            httpClient = httpClient,
            prewarmNow = true,
            autoStartStream = false,
        )
        try {
            assertTrue(
                corePrewarmed.await(5, TimeUnit.SECONDS),
                "后台预热应正常命中核心列表端点，实测=$paths",
            )
            assertFalse(
                paths.any { it.endsWith("/containers") },
                "非容器节点预热不得请求 /api/v1/containers，实测路径=$paths",
            )
            assertFalse(
                paths.any { it.endsWith("/containers/runtime") },
                "非容器节点预热不得请求 /api/v1/containers/runtime，实测路径=$paths",
            )
        } finally {
            client.close()
            server.stop(0)
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun `具备 linux_container 能力节点后台预热正常请求 containers 与 containers runtime`() {
        val paths = CopyOnWriteArrayList<String>()
        val containersHit = CountDownLatch(1)
        val runtimeHit = CountDownLatch(1)
        val server = startStubServer { path ->
            paths.add(path)
            if (path.endsWith("/containers")) containersHit.countDown()
            if (path.endsWith("/containers/runtime")) runtimeHit.countDown()
        }
        val cacheDir = Files.createTempDirectory("mio-prewarm-container").toFile()
        val httpClient = OkHttpClient()
        val profile = ServerNodeProfile(
            id = "android-node",
            name = "Android",
            baseUrl = "http://127.0.0.1:${server.address.port}",
            lastCapabilities = setOf(
                ServerCapabilities.CORE_CHAT,
                ServerCapabilities.WORKSPACE,
                ServerCapabilities.LINUX_CONTAINER,
            ),
        )
        val client = RemoteMioClientFactory.build(
            profile = profile,
            cacheRoot = cacheDir,
            httpClient = httpClient,
            prewarmNow = true,
            autoStartStream = false,
        )
        try {
            assertTrue(containersHit.await(5, TimeUnit.SECONDS), "容器节点预热应请求 /containers，实测=$paths")
            assertTrue(runtimeHit.await(5, TimeUnit.SECONDS), "容器节点预热应请求 /containers/runtime，实测=$paths")
        } finally {
            client.close()
            server.stop(0)
            cacheDir.deleteRecursively()
        }
    }
}
