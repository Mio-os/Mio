package com.mine.mio.core.remote

import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.LOCAL_NODE_ID
import com.mine.mio.core.server.api.ServerEvent
import com.mine.mio.core.server.api.ServerEventEnvelope
import com.mine.mio.core.server.api.ServerNodeProfile
import com.mine.mio.core.server.api.ServerProtocol
import com.sun.net.httpserver.HttpServer
import java.io.OutputStream
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class RemoteClientUnitTest {

    @Test
    fun `in-memory node store manages remote nodes without touching local`() = runBlocking {
        val store = InMemoryServerNodeStore()
        val p1 = ServerNodeProfile(id = "n1", name = "PC", baseUrl = "http://127.0.0.1:8765", token = "t1")
        store.upsert(p1)
        assertEquals(listOf(p1), store.nodes.value)

        store.setActiveNodeId("n1")
        assertEquals("n1", store.activeNodeId.value)

        store.delete("n1")
        assertEquals(emptyList(), store.nodes.value)
        assertEquals(LOCAL_NODE_ID, store.activeNodeId.value)
    }

    @Test
    fun `remote client rejects incompatible protocol version header`() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/v1/info") { exchange ->
            exchange.responseHeaders.add(ServerProtocol.HEADER_PROTOCOL, "99")
            val bytes = """{"nodeId":"x","name":"Future","osName":"Linux","arch":"amd64","protocolVersion":99}"""
                .toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val client = RemoteHttpClient(
                ServerNodeProfile(id = "future", name = "Future", baseUrl = "http://127.0.0.1:${server.address.port}"),
            )
            val ex = assertFailsWith<RemoteApiException> { client.probeInfo() }
            assertEquals("PROTOCOL_MISMATCH", ex.code)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `remote cached flow serves instant hot snapshot under artificial latency and refreshes on sse invalidate`() = runBlocking {
        // 模拟 150ms 云端网络延迟，验证：首次冷拉正常回包 → 二次进页 0ms 命中缓存零额外请求 → SSE Invalidate 触发静默刷新。
        val getCalls = AtomicInteger(0)
        val sseOutputs = CopyOnWriteArrayList<OutputStream>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/v1/events") { exchange ->
            exchange.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
            exchange.sendResponseHeaders(200, 0)
            val out = exchange.responseBody
            sseOutputs += out
            val beat = ServerProtocol.json.encodeToString(
                ServerEventEnvelope(0L, System.currentTimeMillis(), ServerEvent.Heartbeat(System.currentTimeMillis())),
            )
            out.write("data: $beat\n\n".toByteArray(Charsets.UTF_8))
            out.flush()
            // Keep SSE open until server stops
            try {
                Thread.sleep(10_000)
            } catch (_: InterruptedException) {
            }
        }
        server.createContext("/api/v1/items") { exchange ->
            Thread.sleep(150)
            val count = getCalls.incrementAndGet()
            val payload = if (count == 1) """["first"]""" else """["first","second"]"""
            val bytes = payload.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        val client = RemoteHttpClient(
            ServerNodeProfile(id = "delay-node", name = "DelayNode", baseUrl = "http://127.0.0.1:${server.address.port}"),
        )
        val stream = ServerEventStream(client)
        try {
            val flow = remoteObservedFlow(stream, InvalidateScopes.PROVIDERS) {
                client.get<List<String>>("/items")
            }
            // 1. 首次冷拉：等待 150ms 延迟返回真实数据
            val first = withTimeout(3_000) { flow.first() }
            assertEquals(listOf("first"), first)
            assertEquals(1, getCalls.get())

            // 2. 二次订阅（模拟重新进页）：必须 0ms 直接命中热缓存，不发第二次 HTTP 请求！
            val t0 = System.nanoTime()
            val second = withTimeout(500) { flow.first() }
            val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
            assertEquals(listOf("first"), second)
            assertEquals(1, getCalls.get(), "Second collect must hit memory cache without extra HTTP GET")
            assertTrue(elapsedMs < 50, "Expected instant hot cache hit (<50ms), took ${elapsedMs}ms")

            // 3. 服务端推送 SSE Invalidate -> 后台自动刷新缓存为最新列表
            withTimeout(2_000) {
                while (sseOutputs.isEmpty()) delay(20)
            }
            val inv = ServerProtocol.json.encodeToString(
                ServerEventEnvelope(1L, System.currentTimeMillis(), ServerEvent.Invalidate(InvalidateScopes.PROVIDERS)),
            )
            sseOutputs.forEach { out ->
                runCatching {
                    out.write("data: $inv\n\n".toByteArray(Charsets.UTF_8))
                    out.flush()
                }
            }
            val refreshed = withTimeout(3_000) { flow.first { it.size == 2 } }
            assertEquals(listOf("first", "second"), refreshed)
            assertEquals(2, getCalls.get())
        } finally {
            stream.close()
            server.stop(0)
        }
    }

    @Test
    fun `slow subscriber on ServerEventStream never blocks or drops events for live subscriber`() = runBlocking {
        val client = RemoteHttpClient(
            ServerNodeProfile(id = "local-unit", name = "LocalUnit", baseUrl = "http://127.0.0.1:1"),
        )
        val stream = ServerEventStream(client)
        try {
            val wedged = CompletableDeferred<Unit>()
            val healthy = mutableListOf<ServerEventEnvelope>()
            val done = CompletableDeferred<Unit>()

            val slowJob = launch(start = CoroutineStart.UNDISPATCHED) {
                stream.events.collect { wedged.await() }
            }
            val fastJob = launch(start = CoroutineStart.UNDISPATCHED) {
                stream.events.collect { env ->
                    healthy += env
                    if (env.event is ServerEvent.DisplayEnded) done.complete(Unit)
                }
            }

            stream.dispatch(ServerEventEnvelope(1L, 1L, ServerEvent.DisplayStarted("s1", "r1")))
            repeat(700) { idx ->
                stream.dispatch(
                    ServerEventEnvelope(
                        seq = (idx + 2).toLong(),
                        timestampMs = (idx + 2).toLong(),
                        event = ServerEvent.DisplayParts(
                            sessionId = "s1",
                            replyId = "r1",
                            parts = listOf(com.mine.mio.core.model.ChatMessagePart.Text("tok-$idx")),
                        ),
                    ),
                )
            }
            stream.dispatch(ServerEventEnvelope(702L, 702L, ServerEvent.DisplayEnded("s1", "r1")))

            withTimeout(2_000) { done.await() }
            fastJob.cancel()
            slowJob.cancel()

            assertTrue(healthy.first().event is ServerEvent.DisplayStarted)
            assertTrue(healthy.last().event is ServerEvent.DisplayEnded)
            val lastParts = healthy.mapNotNull { it.event as? ServerEvent.DisplayParts }.last()
            assertEquals("tok-699", (lastParts.parts.single() as com.mine.mio.core.model.ChatMessagePart.Text).content)
        } finally {
            stream.close()
        }
    }

    @Test
    fun `remote containerRuntime degrades 501 to empty snapshot without deadlocking combine and caches unsupported`() = runBlocking {
        val snapshotCalls = AtomicInteger(0)
        val pathCalls = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/v1/containers") { exchange ->
            val path = exchange.requestURI.path
            if (path.endsWith("/path")) {
                pathCalls.incrementAndGet()
            } else {
                snapshotCalls.incrementAndGet()
            }
            val bytes = """{"code":"NOT_IMPLEMENTED","message":"containerRuntime is not implemented"}"""
                .toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(501, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        val client = RemoteHttpClient(
            ServerNodeProfile(id = "headless", name = "Headless", baseUrl = "http://127.0.0.1:${server.address.port}"),
        )
        val stream = ServerEventStream(client, autoStart = false)
        try {
            val repo = RemoteContainerRuntimeRepository(client, stream, this)
            val statuses = withTimeout(2_000) { repo.status.first() }
            val failures = withTimeout(2_000) { repo.installFailures.first() }
            assertEquals(emptyMap(), statuses, "501 必须收口为空映射而非永不发射导致上游 combine 死锁")
            assertEquals(emptyMap(), failures)
            assertEquals(1, snapshotCalls.get())
            assertEquals("", repo.containerPath("c-1"), "已识别 501 后 containerPath 直接返回空串不发死请求")
            assertEquals(null, repo.imageInfo("c-1"), "已识别 501 后 imageInfo 直接返回 null 不抛异常")
            assertEquals(0, pathCalls.get())
        } finally {
            stream.close()
            server.stop(0)
        }
    }

    @Test
    fun `remote assistant list survives single 403 avatar and selection store updates flow immediately`() = runBlocking {
        val pluginInstallBody = java.util.concurrent.atomic.AtomicReference("")
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/v1/assistants") { exchange ->
            val path = exchange.requestURI.path
            if (path.endsWith("/asset/avatar")) {
                val bytes = """{"code":"FORBIDDEN","message":"outside root"}""".toByteArray(Charsets.UTF_8)
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(403, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            } else {
                val bytes = """[{"id":"a1","name":"助手1","avatar":"/etc/outside.png"}]""".toByteArray(Charsets.UTF_8)
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
        }
        server.createContext("/api/v1/selection") { exchange ->
            val bytes = if (exchange.requestMethod == "PUT") {
                """{"ok":true}""".toByteArray(Charsets.UTF_8)
            } else {
                """{"modelId":"m0","assistantId":"a1","sessionId":"s1","restoreLastSession":true}""".toByteArray(Charsets.UTF_8)
            }
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.createContext("/api/v1/plugins") { exchange ->
            val path = exchange.requestURI.path
            if (path.endsWith("/install")) {
                pluginInstallBody.set(exchange.requestBody.readBytes().toString(Charsets.UTF_8))
                val manifest = """{"id":"p1","name":"P1","version":"1.0.0"}"""
                val escaped = ServerProtocol.json.encodeToString(
                    com.mine.mio.core.server.api.StringValueDto.serializer(),
                    com.mine.mio.core.server.api.StringValueDto(manifest),
                )
                val bytes = escaped.toByteArray(Charsets.UTF_8)
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            } else {
                val bytes = """{"plugins":[],"broken":[]}""".toByteArray(Charsets.UTF_8)
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
        }
        server.start()
        val client = RemoteHttpClient(
            ServerNodeProfile(id = "resilience", name = "Res", baseUrl = "http://127.0.0.1:${server.address.port}"),
        )
        val stream = ServerEventStream(client, autoStart = false)
        val repoScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
        val tmpDir = java.nio.file.Files.createTempDirectory("mio-remote-test").toFile()
        try {
            val assistantRepo = RemoteAssistantRepository(client, stream, assetCacheDir = tmpDir)
            val assistants = withTimeout(2_000) { assistantRepo.assistants.first() }
            assertEquals(listOf("a1"), assistants.map { it.id }, "单个助手头像 403 绝不可拖死整个助手列表")

            val selectionStore = RemoteSelectionStore(client, stream)
            assertEquals("m0", withTimeout(2_000) { selectionStore.modelId.first() })
            selectionStore.setModelId("m2")
            assertEquals("m2", withTimeout(2_000) { selectionStore.modelId.first() }, "本地选模型必须立刻推给订阅者，不依赖 SSE")

            val pluginStore = RemotePluginStore(client, stream, tmpDir, repoScope)
            pluginStore.installFrom(tmpDir, emptySet(), removeSource = true, confirmHighRisk = true)
            assertTrue(pluginInstallBody.get().contains("\"confirmHighRisk\":true"), "必须透传 confirmHighRisk=true")
        } finally {
            repoScope.cancel()
            stream.close()
            server.stop(0)
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `remote container create immediately refreshes list without waiting for sse`() = runBlocking {
        val stored = CopyOnWriteArrayList<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/v1/containers") { exchange ->
            val bytes = if (exchange.requestMethod == "POST") {
                val created = """{"id":"c-1","name":"Python","createdAt":100,"updatedAt":100}"""
                stored += created
                created.toByteArray(Charsets.UTF_8)
            } else {
                "[${stored.joinToString(",")}]".toByteArray(Charsets.UTF_8)
            }
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(if (exchange.requestMethod == "POST") 201 else 200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        val client = RemoteHttpClient(
            ServerNodeProfile(id = "c-node", name = "Node", baseUrl = "http://127.0.0.1:${server.address.port}"),
        )
        val stream = ServerEventStream(client, autoStart = false)
        try {
            val repo = RemoteContainerRepository(client, stream)
            assertEquals(emptyList(), withTimeout(2_000) { repo.containers.first() })
            repo.create("Python")
            val updated = withTimeout(2_000) { repo.containers.first { it.isNotEmpty() } }
            assertEquals(listOf("c-1"), updated.map { it.id })
        } finally {
            stream.close()
            server.stop(0)
        }
    }

    @Test
    fun `containers and host-fs wire endpoints align with v1 contract`() = runBlocking {
        val recorded = CopyOnWriteArrayList<String>()
        val mkdirPayload = java.util.concurrent.atomic.AtomicReference("")
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/v1/") { exchange ->
            val fullPath = exchange.requestURI.rawPath + (exchange.requestURI.rawQuery?.let { "?$it" } ?: "")
            recorded += "${exchange.requestMethod} $fullPath"
            val body = when {
                fullPath.startsWith("/api/v1/host-fs/roots") ->
                    """{"osName":"Linux","defaultPath":"/tmp","roots":[{"id":"default","label":"默认","path":"/tmp","isDefault":true}]}"""
                fullPath.startsWith("/api/v1/host-fs/dirs") ->
                    """{"currentPath":"/tmp","parentPath":"/","entries":[]}"""
                fullPath.startsWith("/api/v1/host-fs/mkdir") -> {
                    mkdirPayload.set(exchange.requestBody.readBytes().toString(Charsets.UTF_8))
                    """{"value":"/tmp/sub"}"""
                }
                fullPath.startsWith("/api/v1/host-fs/resolve-dir") ->
                    """{"value":"/tmp/sub"}"""
                fullPath.startsWith("/api/v1/containers/c-1/rootfs") && exchange.requestMethod == "DELETE" ->
                    """{"accepted":true}"""
                fullPath.startsWith("/api/v1/containers/runtime") ->
                    """{"defaultContainerUrl":"https://mirror/alpine.tar.gz","statuses":{},"installFailures":{}}"""
                fullPath.startsWith("/api/v1/workspaces/sources") ->
                    """{"available":true,"instructions":[],"skills":[],"notices":[]}"""
                else -> """{"ok":true}"""
            }.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        val client = RemoteHttpClient(
            ServerNodeProfile(id = "wire-node", name = "Wire", baseUrl = "http://127.0.0.1:${server.address.port}"),
        )
        val stream = ServerEventStream(client, autoStart = false)
        try {
            val hostFs = RemoteHostFsRepository(client)
            val roots = hostFs.browseRoots("ws-1")
            assertEquals("Linux", roots.osName)
            assertEquals("/tmp", hostFs.listDirectories("ws-1", "/tmp", true).currentPath)
            assertEquals("/tmp/sub", hostFs.createDirectory("ws-1", "/tmp", "sub"))
            assertEquals("/tmp/sub", hostFs.resolveDefaultDirectory("sub"))
            assertTrue(mkdirPayload.get().contains("\"workspaceId\":\"ws-1\""))

            val runtime = RemoteContainerRuntimeRepository(client, stream, this)
            assertEquals(null, runtime.uninstall("c-1"))

            val sources = RemoteWorkspaceSourcesInspector(client)
            sources.inspect("s-1", com.mine.mio.core.model.SessionConfig())

            assertTrue(recorded.any { it == "GET /api/v1/host-fs/roots?workspaceId=ws-1" }, "recorded=$recorded")
            assertTrue(recorded.any { it.startsWith("GET /api/v1/host-fs/dirs?workspaceId=ws-1&path=") }, "recorded=$recorded")
            assertTrue(recorded.any { it == "POST /api/v1/host-fs/mkdir" }, "recorded=$recorded")
            assertTrue(recorded.any { it == "GET /api/v1/host-fs/resolve-dir?path=sub" }, "recorded=$recorded")
            assertTrue(recorded.any { it == "DELETE /api/v1/containers/c-1/rootfs" }, "recorded=$recorded")
            assertTrue(recorded.any { it == "POST /api/v1/workspaces/sources" }, "recorded=$recorded")
        } finally {
            stream.close()
            server.stop(0)
        }
    }
}
