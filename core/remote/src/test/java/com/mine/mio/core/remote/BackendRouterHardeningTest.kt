package com.mine.mio.core.remote

import com.mine.mio.core.server.api.LOCAL_NODE_ID
import com.mine.mio.core.server.api.ServerNodeProfile
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class BackendRouterHardeningTest {

    private fun startStubRemoteServer(
        nodeId: String,
        onInfoRequest: (() -> Unit)? = null,
        sseConnections: AtomicInteger = AtomicInteger(0),
        sessionId: String = "",
    ): HttpServer {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/v1/info") { exchange ->
            onInfoRequest?.invoke()
            val body = """{"nodeId":"$nodeId","name":"Node-$nodeId","osName":"Linux","arch":"amd64","protocolVersion":1,"capabilities":["CORE_CHAT"]}"""
                .toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/api/v1/events") { exchange ->
            sseConnections.incrementAndGet()
            exchange.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
            exchange.sendResponseHeaders(200, 0)
            try {
                exchange.responseBody.write("data: {\"seq\":0,\"timestampMs\":1,\"event\":{\"type\":\"heartbeat\",\"serverTimeMs\":1,\"resumed\":false}}\n\n".toByteArray())
                exchange.responseBody.flush()
                Thread.sleep(5_000)
            } catch (_: Throwable) {
                // client closed stream
            } finally {
                runCatching { exchange.responseBody.close() }
            }
        }
        server.createContext("/api/v1/selection") { exchange ->
            val body = """{"modelId":"m1","assistantId":"a1","sessionId":"$sessionId","restoreLastSession":true}"""
                .toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/api/v1/") { exchange ->
            val body = "[]".toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        return server
    }

    @Test
    fun `stale switchToRemote superseded by primeRemoteFromCache never overwrites newer active node`(@TempDir dir: File) = runBlocking {
        val probeEntered = CountDownLatch(1)
        val releaseProbe = CountDownLatch(1)
        val sseNodeA = AtomicInteger(0)
        val serverA = startStubRemoteServer(
            nodeId = "node-a",
            onInfoRequest = {
                probeEntered.countDown()
                releaseProbe.await(5, TimeUnit.SECONDS)
            },
            sseConnections = sseNodeA,
        )
        val serverB = startStubRemoteServer(nodeId = "node-b")
        try {
            val router = BackendRouter(
                localClientLazy = lazy { error("不应触碰 localClientLazy") },
                nodeStore = InMemoryServerNodeStore(),
                cacheRoot = dir,
            )
            val profileA = ServerNodeProfile("node-a", "A", "http://127.0.0.1:${serverA.address.port}")
            val profileB = ServerNodeProfile("node-b", "B", "http://127.0.0.1:${serverB.address.port}")

            val slowSwitch = async(Dispatchers.IO) { router.switchToRemote(profileA) }
            assertTrue(probeEntered.await(3, TimeUnit.SECONDS))

            // 在 node-a 探活期间同步切到 node-b（递增代际）
            router.primeRemoteFromCache(profileB)
            assertEquals("node-b", router.state.value.profile.id)
            assertEquals("node-b", router.current.nodeId)

            releaseProbe.countDown()
            val outcomeA = slowSwitch.await()
            assertTrue(outcomeA.isFailure, "过期代际的 switchToRemote 必须失败而非覆盖新节点")
            assertEquals("node-b", router.state.value.profile.id)
            assertEquals("node-b", router.current.nodeId)
            assertEquals(0, sseNodeA.get(), "探活后发现代际过期不得为过期节点新建 SSE 连接")

            router.current.close()
        } finally {
            serverA.stop(0)
            serverB.stop(0)
        }
    }

    @Test
    fun `probe rethrows CancellationException instead of swallowing into Result failure`(@TempDir dir: File) = runBlocking {
        val probeEntered = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/v1/info") { exchange ->
            probeEntered.countDown()
            try {
                Thread.sleep(10_000)
            } catch (_: InterruptedException) {
                // server stopped
            }
            runCatching { exchange.close() }
        }
        server.start()
        try {
            val router = BackendRouter(
                localClientLazy = lazy { error("unused") },
                nodeStore = InMemoryServerNodeStore(),
                cacheRoot = dir,
            )
            val profile = ServerNodeProfile("slow", "Slow", "http://127.0.0.1:${server.address.port}")
            val caught = AtomicReference<Throwable?>(null)
            val returnedFailure = AtomicReference<Result<*>?>(null)
            val job = launch(Dispatchers.IO) {
                try {
                    returnedFailure.set(router.probe(profile))
                } catch (c: CancellationException) {
                    caught.set(c)
                    throw c
                }
            }
            assertTrue(probeEntered.await(3, TimeUnit.SECONDS))
            job.cancelAndJoin()
            assertTrue(caught.get() is CancellationException, "probe 取消必须向上抛出 CancellationException")
            assertEquals(null, returnedFailure.get(), "probe 取消绝不可吞成 Result.failure")
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `reconnectPrimedRemote invokes onBackendSwitched unconditionally even when sessionId is blank`(@TempDir dir: File) = runBlocking {
        val server = startStubRemoteServer(nodeId = "node-empty-session", sessionId = "")
        try {
            val switchedStates = mutableListOf<ActiveBackendState>()
            val router = BackendRouter(
                localClientLazy = lazy { error("unused") },
                nodeStore = InMemoryServerNodeStore(),
                cacheRoot = dir,
                onBackendSwitched = { switchedStates += it },
            )
            val profile = ServerNodeProfile("node-empty-session", "Empty", "http://127.0.0.1:${server.address.port}")
            router.primeRemoteFromCache(profile)
            val connected = router.reconnectPrimedRemote(profile).getOrThrow()
            assertEquals(BackendStatus.CONNECTED, connected.status)
            assertEquals(1, switchedStates.size, "sessionId 为空时 reconnectPrimedRemote 仍必须无条件触发 onBackendSwitched")
            assertEquals("node-empty-session", switchedStates.single().profile.id)
            assertEquals(BackendStatus.CONNECTED, switchedStates.single().status)

            router.current.close()
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `onBackendSwitched rethrows CancellationException while isolating normal callback failure`(@TempDir dir: File) = runBlocking {
        var throwCancel = false
        val router = BackendRouter(
            localClientLazy = lazy { error("unused") },
            nodeStore = InMemoryServerNodeStore(),
            cacheRoot = dir,
            onBackendSwitched = {
                if (throwCancel) throw CancellationException("callback cancelled")
                throw IllegalStateException("non-fatal callback error")
            },
        )

        // 普通异常：记录日志且不阻断切回本机成功
        val ok = router.switchToLocal()
        assertTrue(ok.isSuccess)
        assertEquals(LOCAL_NODE_ID, ok.getOrThrow().profile.id)

        // CancellationException：必须原样向上抛出，严禁被吞
        throwCancel = true
        var cancelled = false
        try {
            router.switchToLocal()
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled, "onBackendSwitched 抛 CancellationException 必须向上传播")
    }

    @Test
    fun `superseded connectLoopbackServer closes its newly created client and keeps newer primed loopback`(@TempDir dir: File) = runBlocking {
        val server1 = startStubRemoteServer(nodeId = "loopback-1")
        try {
            val router = BackendRouter(
                localClientLazy = lazy { error("unused") },
                nodeStore = InMemoryServerNodeStore(),
                cacheRoot = dir,
            )
            val p1 = ServerNodeProfile(LOCAL_NODE_ID, "Loop1", "http://127.0.0.1:${server1.address.port}")
            val p2 = ServerNodeProfile(LOCAL_NODE_ID, "Loop2", "http://127.0.0.1:1")
            val prewarmDelayServer = startStubRemoteServer(
                nodeId = "loopback-slow",
                onInfoRequest = { Thread.sleep(150) },
            )
            try {
                val slowProfile = ServerNodeProfile(LOCAL_NODE_ID, "SlowLoop", "http://127.0.0.1:${prewarmDelayServer.address.port}")
                val job = async(Dispatchers.IO) { router.connectLoopbackServer(slowProfile) }
                delay(40)
                router.primeLoopbackServer(p2)
                val res = job.await()
                assertFalse(res.isSuccess, "被新 primeLoopbackServer 取代的 connectLoopbackServer 不得回写成功状态")
                assertEquals(BackendStatus.CONNECTING, router.state.value.status)
                assertEquals("Loop2", router.state.value.profile.name)
                router.current.close()
            } finally {
                prewarmDelayServer.stop(0)
            }
            // 正常连实端口成功
            val connected = router.connectLoopbackServer(p1).getOrThrow()
            assertEquals(BackendStatus.CONNECTED, connected.status)
            router.current.close()
        } finally {
            server1.stop(0)
        }
    }

    @Test
    fun `single-threaded dispatcher interleaving with sync prime and failLoopbackBootstrap never deadlocks`(@TempDir dir: File) = runBlocking {
        val singleThread = Executors.newSingleThreadExecutor()
        val dispatcher = singleThread.asCoroutineDispatcher()
        try {
            val router = BackendRouter(
                localClientLazy = lazy { error("unused") },
                nodeStore = InMemoryServerNodeStore(),
                cacheRoot = dir,
            )
            kotlinx.coroutines.withTimeout(3_000L) {
                kotlinx.coroutines.withContext(dispatcher) {
                    val jobs = (1..8).map { idx ->
                        launch {
                            router.primeLoopbackServer(ServerNodeProfile(LOCAL_NODE_ID, "Loop-$idx", "http://127.0.0.1:1"))
                            router.failLoopbackBootstrap(IllegalStateException("fail-$idx"))
                            router.primeRemoteFromCache(ServerNodeProfile("r-$idx", "R-$idx", "http://127.0.0.1:1"))
                            router.switchToLocal()
                        }
                    }
                    jobs.forEach { it.join() }
                }
            }
            assertEquals(BackendStatus.LOCAL, router.state.value.status)
        } finally {
            singleThread.shutdownNow()
        }
    }

    @Test
    fun `concurrent slow switchToRemote plus failing switchToRemote restores non-CONNECTING stable status`(@TempDir dir: File) = runBlocking {
        val probeEntered = CountDownLatch(1)
        val releaseProbe = CountDownLatch(1)
        val slowServer = startStubRemoteServer(
            nodeId = "slow-a",
            onInfoRequest = {
                probeEntered.countDown()
                releaseProbe.await(5, TimeUnit.SECONDS)
            },
        )
        try {
            val router = BackendRouter(
                localClientLazy = lazy { error("unused") },
                nodeStore = InMemoryServerNodeStore(),
                cacheRoot = dir,
            )
            val slowProfile = ServerNodeProfile("slow-a", "SlowA", "http://127.0.0.1:${slowServer.address.port}")
            val badProfile = ServerNodeProfile("bad-b", "BadB", "") // 立即失败

            val slowJob = async(Dispatchers.IO) { router.switchToRemote(slowProfile) }
            assertTrue(probeEntered.await(3, TimeUnit.SECONDS))
            assertEquals(BackendStatus.CONNECTING, router.state.value.status)

            // 在 slowA 处于 CONNECTING 时发起必败的 switchToRemote(badB)
            val badResult = router.switchToRemote(badProfile)
            assertTrue(badResult.isFailure)
            // 必须恢复到非 CONNECTING 稳态（LOCAL），绝不可卡死在 CONNECTING
            assertEquals(BackendStatus.LOCAL, router.state.value.status)
            assertTrue(!router.state.value.errorMessage.isNullOrBlank())

            releaseProbe.countDown()
            assertTrue(slowJob.await().isFailure, "过期代际的 slowA 必须失败")
            assertEquals(BackendStatus.LOCAL, router.state.value.status)
        } finally {
            slowServer.stop(0)
        }
    }

    @Test
    fun `cancelling switchToRemote mid-probe restores non-CONNECTING stable status`(@TempDir dir: File) = runBlocking {
        val probeEntered = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/v1/info") { exchange ->
            probeEntered.countDown()
            try {
                Thread.sleep(10_000)
            } catch (_: InterruptedException) {
                // stopped
            }
            runCatching { exchange.close() }
        }
        server.start()
        try {
            val router = BackendRouter(
                localClientLazy = lazy { error("unused") },
                nodeStore = InMemoryServerNodeStore(),
                cacheRoot = dir,
            )
            val profile = ServerNodeProfile("cancel-a", "CancelA", "http://127.0.0.1:${server.address.port}")
            val job = launch(Dispatchers.IO) { router.switchToRemote(profile) }
            assertTrue(probeEntered.await(3, TimeUnit.SECONDS))
            assertEquals(BackendStatus.CONNECTING, router.state.value.status)

            job.cancelAndJoin()
            assertEquals(BackendStatus.LOCAL, router.state.value.status, "取消 switchToRemote 后必须恢复稳态，绝不可卡死在 CONNECTING")
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `stale switch superseded during suspending nodeStore upsert never fires onBackendSwitched`(@TempDir dir: File) = runBlocking {
        val serverA = startStubRemoteServer(nodeId = "store-race-a")
        val upsertEntered = CountDownLatch(1)
        val releaseUpsert = CountDownLatch(1)
        val delegate = InMemoryServerNodeStore()
        val slowStore = object : ServerNodeStore by delegate {
            override suspend fun upsert(profile: ServerNodeProfile) {
                delegate.upsert(profile)
                if (profile.id == "store-race-a") {
                    upsertEntered.countDown()
                    kotlinx.coroutines.withContext(Dispatchers.IO) {
                        releaseUpsert.await(5, TimeUnit.SECONDS)
                    }
                }
            }
        }
        try {
            val switchedIds = java.util.concurrent.CopyOnWriteArrayList<String>()
            val router = BackendRouter(
                localClientLazy = lazy { error("unused") },
                nodeStore = slowStore,
                cacheRoot = dir,
                onBackendSwitched = { switchedIds += it.profile.id },
            )
            val profileA = ServerNodeProfile("store-race-a", "A", "http://127.0.0.1:${serverA.address.port}")
            val profileB = ServerNodeProfile("store-race-b", "B", "http://127.0.0.1:1")

            val jobA = async(Dispatchers.IO) { router.switchToRemote(profileA) }
            assertTrue(upsertEntered.await(3, TimeUnit.SECONDS))
            router.primeRemoteFromCache(profileB)
            releaseUpsert.countDown()
            jobA.await()

            assertFalse(switchedIds.contains("store-race-a"), "nodeStore.upsert 挂起期间被新切换取代后，绝不可为过期节点补发 onBackendSwitched")
            assertEquals("store-race-b", router.state.value.profile.id)
            router.current.close()
        } finally {
            releaseUpsert.countDown()
            serverA.stop(0)
        }
    }

    @Test
    fun `cancelling reconnectPrimedRemote or failing switchToRemote after primeRemoteFromCache clears and closes stale activeRemote`(@TempDir dir: File) = runBlocking {
        val probeEntered = CountDownLatch(1)
        val slowServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        slowServer.executor = Executors.newCachedThreadPool()
        slowServer.createContext("/api/v1/info") { exchange ->
            probeEntered.countDown()
            try {
                Thread.sleep(10_000)
            } catch (_: InterruptedException) {
                // server stopped
            }
            runCatching { exchange.close() }
        }
        slowServer.createContext("/api/v1/events") { exchange ->
            exchange.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
            exchange.sendResponseHeaders(200, 0)
            try {
                Thread.sleep(5_000)
            } catch (_: Throwable) {
                // closed
            } finally {
                runCatching { exchange.responseBody.close() }
            }
        }
        slowServer.start()
        try {
            val localStub = java.lang.reflect.Proxy.newProxyInstance(
                MioClient::class.java.classLoader,
                arrayOf(MioClient::class.java),
            ) { _, method, _ ->
                when (method.name) {
                    "getNodeId" -> LOCAL_NODE_ID
                    "isRemote" -> false
                    "close" -> Unit
                    "toString" -> "LocalStubMioClient"
                    else -> error("unexpected call: ${method.name}")
                }
            } as MioClient

            val switchLog = java.util.concurrent.CopyOnWriteArrayList<Pair<String, String>>()
            val registry = com.mine.mio.core.domain.remote.NodeCacheRegistry().apply {
                registerOnSwitch { prev, next -> switchLog += prev to next }
            }
            val router = BackendRouter(
                localClientLazy = lazyOf(localStub),
                nodeStore = InMemoryServerNodeStore(),
                cacheRoot = dir,
                nodeCacheRegistry = registry,
            )
            val profileA = ServerNodeProfile("prime-a", "PrimeA", "http://127.0.0.1:${slowServer.address.port}")
            val badProfileB = ServerNodeProfile("bad-b", "BadB", "")

            // Case 1: primeRemoteFromCache(A) -> reconnectPrimedRemote(A) cancelled standalone
            router.primeRemoteFromCache(profileA)
            assertEquals("prime-a", router.current.nodeId)
            assertTrue(router.current.isRemote)

            val reconnectJob = launch(Dispatchers.IO) { router.reconnectPrimedRemote(profileA) }
            assertTrue(probeEntered.await(3, TimeUnit.SECONDS))
            reconnectJob.cancelAndJoin()

            assertEquals(BackendStatus.LOCAL, router.state.value.status, "取消 reconnectPrimedRemote 后应恢复 LOCAL")
            assertEquals(LOCAL_NODE_ID, router.state.value.profile.id)
            assertEquals(LOCAL_NODE_ID, router.current.nodeId, "恢复 LOCAL 时必须同步清空并关闭过期 _activeRemote")
            assertFalse(router.current.isRemote)
            assertTrue(switchLog.contains("prime-a" to LOCAL_NODE_ID))

            // Case 2: primeRemoteFromCache(A) -> subsequent switchToRemote(badB) fails before reconnect completes
            switchLog.clear()
            router.primeRemoteFromCache(profileA)
            assertEquals("prime-a", router.current.nodeId)
            assertTrue(router.current.isRemote)

            val badRes = router.switchToRemote(badProfileB)
            assertTrue(badRes.isFailure)
            assertEquals(BackendStatus.LOCAL, router.state.value.status, "switchToRemote(badB) 失败回退 LOCAL 时必须与 _activeRemote 一致")
            assertEquals(LOCAL_NODE_ID, router.state.value.profile.id)
            assertEquals(LOCAL_NODE_ID, router.current.nodeId, "回退 LOCAL 后 current 绝不可继续指向过期的 primed(A)")
            assertFalse(router.current.isRemote)
            assertTrue(switchLog.contains("prime-a" to LOCAL_NODE_ID))
        } finally {
            slowServer.stop(0)
        }
    }
}
