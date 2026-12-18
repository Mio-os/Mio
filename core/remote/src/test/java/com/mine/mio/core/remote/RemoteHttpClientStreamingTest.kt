package com.mine.mio.core.remote

import com.mine.mio.core.server.api.BoolResponseDto
import com.mine.mio.core.server.api.ServerNodeProfile
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class RemoteHttpClientStreamingTest {

    @Test
    fun `postForStream aborts promptly on coroutine cancellation instead of hanging`() = runBlocking {
        val firstChunkRead = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/v1/export") { exchange ->
            exchange.sendResponseHeaders(200, 0)
            val out = exchange.responseBody
            try {
                out.write("hello-chunk".toByteArray())
                out.flush()
                Thread.sleep(60_000)
            } catch (_: Throwable) {
                // client cancelled and closed socket
            } finally {
                runCatching { out.close() }
            }
        }
        server.start()
        try {
            val client = RemoteHttpClient(ServerNodeProfile("s1", "S1", "http://127.0.0.1:${server.address.port}"))
            val sink = ByteArrayOutputStream()
            val caught = AtomicReference<Throwable?>(null)
            val job = async(Dispatchers.IO) {
                try {
                    client.postForStream("/export", sink) { read, _ ->
                        if (read > 0) firstChunkRead.countDown()
                    }
                } catch (t: Throwable) {
                    caught.set(t)
                    throw t
                }
            }
            assertTrue(firstChunkRead.await(3, TimeUnit.SECONDS))
            val t0 = System.nanoTime()
            job.cancel()
            runCatching { job.await() }
            val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
            assertTrue(caught.get() is CancellationException, "取消流式导出必须抛出 CancellationException，实际: ${caught.get()}")
            assertTrue(elapsedMs < 2_000L, "取消必须在 2s 内立即中止底层 OkHttp 调用，实际耗时 ${elapsedMs}ms")
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `downloadToFile aborts promptly on cancellation and cleans up temp file`(@TempDir dir: File) = runBlocking {
        val serverSentFirst = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/v1/blob") { exchange ->
            exchange.sendResponseHeaders(200, 0)
            val out = exchange.responseBody
            try {
                out.write(ByteArray(8192) { 0x42 })
                out.flush()
                serverSentFirst.countDown()
                Thread.sleep(60_000)
            } catch (_: Throwable) {
                // aborted
            } finally {
                runCatching { out.close() }
            }
        }
        server.start()
        try {
            val client = RemoteHttpClient(ServerNodeProfile("s2", "S2", "http://127.0.0.1:${server.address.port}"))
            val dest = File(dir, "media.bin")
            val caught = AtomicReference<Throwable?>(null)
            val job = async(Dispatchers.IO) {
                try {
                    client.downloadToFile("/blob", dest)
                } catch (t: Throwable) {
                    caught.set(t)
                    throw t
                }
            }
            assertTrue(serverSentFirst.await(3, TimeUnit.SECONDS))
            delay(50)
            val t0 = System.nanoTime()
            job.cancel()
            runCatching { job.await() }
            val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
            assertTrue(caught.get() is CancellationException, "取消下载必须抛出 CancellationException，实际: ${caught.get()}")
            assertTrue(elapsedMs < 2_000L, "取消必须在 2s 内立即中止下载，实际耗时 ${elapsedMs}ms")
            assertFalse(dest.exists(), "取消下载不得生成目标残缺文件")
            assertTrue(dir.listFiles().orEmpty().none { it.name.startsWith(".tmp_") }, "取消下载必须清理 .tmp 临时文件")
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `postStreamForJson handles zero-byte read without premature EOF and cancels cleanly`() = runBlocking {
        val receivedBody = AtomicReference<ByteArray>(ByteArray(0))
        val stallEntered = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/v1/upload") { exchange ->
            val data = exchange.requestBody.readBytes()
            receivedBody.set(data)
            val resp = """{"ok":true}""".toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, resp.size.toLong())
            exchange.responseBody.use { it.write(resp) }
        }
        server.createContext("/api/v1/upload-stall") { exchange ->
            exchange.requestBody.readBytes()
            exchange.sendResponseHeaders(200, 0)
            stallEntered.countDown()
            try {
                Thread.sleep(60_000)
            } catch (_: Throwable) {
                // cancelled
            } finally {
                runCatching { exchange.responseBody.close() }
            }
        }
        server.start()
        try {
            val client = RemoteHttpClient(ServerNodeProfile("s3", "S3", "http://127.0.0.1:${server.address.port}"))
            // 正例：InputStream 返回 0 不得被误判为 EOF 截断
            val chunks = ArrayDeque(listOf("part1-".toByteArray(), ByteArray(0), "part2".toByteArray()))
            val zeroReturningStream = object : InputStream() {
                override fun read(): Int = -1
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    val next = chunks.removeFirstOrNull() ?: return -1
                    if (next.isEmpty()) return 0
                    val copy = next.size.coerceAtMost(len)
                    System.arraycopy(next, 0, b, off, copy)
                    return copy
                }
            }
            val ok: BoolResponseDto = client.postStreamForJson("/upload", zeroReturningStream)
            assertTrue(ok.ok)
            assertEquals("part1-part2", receivedBody.get().toString(Charsets.UTF_8))

            // 反例：响应阶段阻塞时取消协程必须迅速中止并抛 CancellationException
            val caught = AtomicReference<Throwable?>(null)
            val job = async(Dispatchers.IO) {
                try {
                    client.postStreamForJson<BoolResponseDto>("/upload-stall", "abc".byteInputStream())
                } catch (t: Throwable) {
                    caught.set(t)
                    throw t
                }
            }
            assertTrue(stallEntered.await(3, TimeUnit.SECONDS))
            val t0 = System.nanoTime()
            job.cancel()
            runCatching { job.await() }
            val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
            assertTrue(caught.get() is CancellationException, "取消流式上传必须抛出 CancellationException，实际: ${caught.get()}")
            assertTrue(elapsedMs < 2_000L, "取消流式上传必须在 2s 内中止，实际耗时 ${elapsedMs}ms")
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `cancelling postStreamForJson mid-writeTo throws IOException inside OkHttp without uncaught thread crash`() = runBlocking {
        val firstChunkWritten = CountDownLatch(1)
        val releaseSecondRead = CountDownLatch(1)
        val uncaughtErrors = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
        val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            uncaughtErrors += throwable
            prevHandler?.uncaughtException(thread, throwable)
        }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/v1/upload-mid") { exchange ->
            try {
                exchange.requestBody.readBytes()
                val resp = """{"ok":true}""".toByteArray(Charsets.UTF_8)
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, resp.size.toLong())
                exchange.responseBody.use { it.write(resp) }
            } catch (_: Throwable) {
                runCatching { exchange.close() }
            }
        }
        server.start()
        try {
            val client = RemoteHttpClient(ServerNodeProfile("s4", "S4", "http://127.0.0.1:${server.address.port}"))
            var reads = 0
            val throttledInput = object : InputStream() {
                override fun read(): Int = -1
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    reads++
                    return when (reads) {
                        1 -> {
                            val first = "chunk-1".toByteArray()
                            System.arraycopy(first, 0, b, off, first.size)
                            first.size
                        }
                        2 -> {
                            // 等待协程被取消后返回数据，触发 writeTo 内部 !ctx.isActive 检查
                            releaseSecondRead.await(5, TimeUnit.SECONDS)
                            val second = "chunk-2".toByteArray()
                            System.arraycopy(second, 0, b, off, second.size)
                            second.size
                        }
                        else -> -1
                    }
                }
            }
            val caught = AtomicReference<Throwable?>(null)
            val job = async(Dispatchers.IO) {
                try {
                    client.postStreamForJson<BoolResponseDto>("/upload-mid", throttledInput) { written ->
                        if (written > 0L) firstChunkWritten.countDown()
                    }
                } catch (t: Throwable) {
                    caught.set(t)
                    throw t
                }
            }
            assertTrue(firstChunkWritten.await(3, TimeUnit.SECONDS))
            val t0 = System.nanoTime()
            job.cancel()
            releaseSecondRead.countDown()
            runCatching { job.await() }
            val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
            // 稍等 OkHttp 分发线程收尾，验证绝无未捕获 CancellationException 导致进程崩溃
            delay(80)
            assertTrue(caught.get() is CancellationException, "取消 mid-writeTo 必须抛出 CancellationException，实际: ${caught.get()}")
            assertTrue(elapsedMs < 2_000L, "取消 mid-writeTo 必须在 2s 内中止，实际耗时 ${elapsedMs}ms")
            assertTrue(uncaughtErrors.isEmpty(), "OkHttp 线程绝不可出现未捕获异常，实际: $uncaughtErrors")
        } finally {
            releaseSecondRead.countDown()
            Thread.setDefaultUncaughtExceptionHandler(prevHandler)
            server.stop(0)
        }
    }
}
