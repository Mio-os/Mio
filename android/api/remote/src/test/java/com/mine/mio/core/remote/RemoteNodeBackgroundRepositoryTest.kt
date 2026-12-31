package com.mine.mio.core.remote

import com.mine.mio.core.model.NodeBackground
import com.mine.mio.core.model.NodeBackgroundSlot
import com.mine.mio.core.server.api.ServerNodeProfile
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking

class RemoteNodeBackgroundRepositoryTest {

    @Test
    fun `streaming upload caches file and rejects stale updatedAt 0 GET and out-of-order mutations`() = runBlocking {
        val tempRoot = Files.createTempDirectory("mio-bg-repo-test-").toFile()
        val cacheDir = File(tempRoot, "cache")
        val srcFile = File(tempRoot, "upload.png").apply {
            writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4))
        }
        val getReturnsStaleZero = AtomicBoolean(false)
        val putUpdatedAt = AtomicLong(1500L)
        val uploadCount = AtomicInteger(0)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/v1/node-background/image/landscape") { ex ->
            if (ex.requestMethod == "POST") {
                val received = ex.requestBody.readBytes()
                assertEquals(srcFile.length().toInt(), received.size)
                uploadCount.incrementAndGet()
                val body = """{"mode":"image","solidColor":"#101318","gradientId":"mist","imageOpacity":0.35,"showOnLockScreen":false,"hasLandscape":true,"landscapeVersion":"v2_hash","hasPortrait":false,"portraitVersion":"","updatedAt":2000}""".toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            } else {
                val bytes = srcFile.readBytes()
                ex.responseHeaders.add("Content-Type", "image/png")
                ex.sendResponseHeaders(200, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
        }
        server.createContext("/api/v1/node-background") { ex ->
            val body = if (ex.requestMethod == "PUT") {
                """{"mode":"solid","solidColor":"#999999","gradientId":"mist","imageOpacity":0.2,"showOnLockScreen":false,"hasLandscape":false,"landscapeVersion":"","hasPortrait":false,"portraitVersion":"","updatedAt":${putUpdatedAt.get()}}""".toByteArray()
            } else if (getReturnsStaleZero.get()) {
                """{"mode":"solid","solidColor":"#101318","gradientId":"mist","imageOpacity":0.3,"showOnLockScreen":false,"hasLandscape":false,"landscapeVersion":"","hasPortrait":false,"portraitVersion":"","updatedAt":0}""".toByteArray()
            } else {
                """{"mode":"image","solidColor":"#101318","gradientId":"mist","imageOpacity":0.35,"showOnLockScreen":false,"hasLandscape":true,"landscapeVersion":"v2_hash","hasPortrait":false,"portraitVersion":"","updatedAt":2000}""".toByteArray()
            }
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val client = RemoteHttpClient(
                ServerNodeProfile(
                    id = "n-bg",
                    name = "Cloud",
                    baseUrl = "http://127.0.0.1:${server.address.port}",
                    token = "mio_pat_test",
                ),
            )
            val stream = ServerEventStream(client, autoStart = false)
            try {
                val repo = RemoteNodeBackgroundRepository(client, stream, cacheDir)

                // 1. 流式上传落地新壁纸（updatedAt = 2000）
                repo.uploadNodeBackgroundImage(NodeBackgroundSlot.LANDSCAPE, srcFile.absolutePath)
                assertEquals(1, uploadCount.get())
                val uploaded = repo.nodeBackgroundSnapshot()
                assertEquals("image", uploaded.mode)
                assertEquals("v2_hash", uploaded.landscapeVersion)
                assertEquals(2000L, uploaded.updatedAt)
                assertTrue(File(uploaded.landscapePath).isFile, "uploaded wallpaper must be cached on disk")

                // 2. 反例：陈旧初始 GET（updatedAt == 0L）晚于上传返回，绝不得删新图或回滚为 solid
                getReturnsStaleZero.set(true)
                repo.backgroundFlow.refreshNow()
                val afterZeroGet = repo.nodeBackgroundSnapshot()
                assertEquals("image", afterZeroGet.mode)
                assertEquals("v2_hash", afterZeroGet.landscapeVersion)
                assertTrue(File(uploaded.landscapePath).isFile, "stale updatedAt=0 GET must not prune newer cache")

                // 3. 反例：乱序陈旧 PUT（updatedAt = 1500 < 2000）绝不得覆盖 snapshot 或删图
                putUpdatedAt.set(1500L)
                repo.updateNodeBackground(mode = "solid")
                val afterStalePut = repo.nodeBackgroundSnapshot()
                assertEquals("image", afterStalePut.mode)
                assertEquals("v2_hash", afterStalePut.landscapeVersion)
                assertTrue(File(uploaded.landscapePath).isFile, "stale mutation must not overwrite newer snapshot or cache")

                // 4. 正例：更新版本 PUT（updatedAt = 3000）正常生效并清理旧槽位文件
                putUpdatedAt.set(3000L)
                repo.updateNodeBackground(mode = "solid")
                val afterFreshPut = repo.nodeBackgroundSnapshot()
                assertEquals("solid", afterFreshPut.mode)
                assertEquals(3000L, afterFreshPut.updatedAt)
            } finally {
                stream.close()
            }
        } finally {
            server.stop(0)
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `in-flight stale refresh never overwrites newer upload in backgroundFlow or L2 disk slot`() = runBlocking {
        val tempRoot = Files.createTempDirectory("mio-bg-race-test-").toFile()
        val cacheDir = File(tempRoot, "cache")
        val srcFile = File(tempRoot, "upload.png").apply {
            writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 9, 8, 7, 6))
        }
        val getStarted = CountDownLatch(1)
        val allowGetReply = CountDownLatch(1)
        val lastDiskValue = AtomicReference<NodeBackground?>(null)
        val diskSlot = object : SwrDiskSlot<NodeBackground> {
            override fun readCached(): NodeBackground? = lastDiskValue.get()
            override fun writeCached(value: NodeBackground) {
                lastDiskValue.set(value)
            }
        }

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = java.util.concurrent.Executors.newCachedThreadPool()
        server.createContext("/api/v1/node-background") { ex ->
            getStarted.countDown()
            allowGetReply.await(5, TimeUnit.SECONDS)
            val body = """{"mode":"solid","solidColor":"#101318","gradientId":"mist","imageOpacity":0.3,"showOnLockScreen":false,"hasLandscape":false,"landscapeVersion":"","hasPortrait":false,"portraitVersion":"","updatedAt":0}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/api/v1/node-background/image/landscape") { ex ->
            ex.requestBody.readBytes()
            val body = """{"mode":"image","solidColor":"#101318","gradientId":"mist","imageOpacity":0.35,"showOnLockScreen":false,"hasLandscape":true,"landscapeVersion":"v2_race","hasPortrait":false,"portraitVersion":"","updatedAt":2000}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val client = RemoteHttpClient(
                ServerNodeProfile(
                    id = "n-race",
                    name = "Cloud",
                    baseUrl = "http://127.0.0.1:${server.address.port}",
                    token = "mio_pat_test",
                ),
            )
            val stream = ServerEventStream(client, autoStart = false)
            try {
                val repo = RemoteNodeBackgroundRepository(client, stream, cacheDir, diskSlot = diskSlot)
                val staleRefresh = async(Dispatchers.IO) { repo.backgroundFlow.refreshNow() }
                assertTrue(getStarted.await(5, TimeUnit.SECONDS), "GET must start before upload")

                // 并发上传完成并提交 updatedAt=2000
                repo.uploadNodeBackgroundImage(NodeBackgroundSlot.LANDSCAPE, srcFile.absolutePath)
                assertEquals(2000L, repo.nodeBackgroundSnapshot().updatedAt)

                // 放行在途陈旧 GET (updatedAt=0)，绝不可覆写 backgroundFlow 或 L2 diskSlot
                allowGetReply.countDown()
                staleRefresh.await()

                assertEquals(2000L, repo.nodeBackgroundSnapshot().updatedAt)
                assertEquals("image", repo.backgroundFlow.currentOrNull()?.mode)
                assertEquals(2000L, repo.backgroundFlow.currentOrNull()?.updatedAt)
                assertEquals(2000L, lastDiskValue.get()?.updatedAt)
            } finally {
                stream.close()
            }
        } finally {
            server.stop(0)
            tempRoot.deleteRecursively()
        }
    }
}
