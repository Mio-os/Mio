package com.mine.mio.core.tools.util

import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetSocketAddress
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CancellableHttpTest {
    @Test
    fun `body cancellation interrupts the socket and retains cancellation semantics`() = runBlocking {
        Fixture(stall = true).use { f ->
            val started = CompletableDeferred<Unit>()
            val failure = CompletableDeferred<Throwable>()
            val worker = launch(Dispatchers.IO) {
                try {
                    f.call.executeCancellable().use { response ->
                        response.body.source().readByte()
                        started.complete(Unit)
                        response.body.source().readByte()
                    }
                } catch (t: Throwable) { failure.complete(t) }
            }
            try {
                withTimeout(5000) { started.await() }
                worker.cancel()
                withTimeout(2000) { worker.join() }
                assertTrue(failure.await() is CancellationException)
                assertTrue(f.call.isCanceled())
            } finally {
                f.release.countDown()
                f.call.cancel()
                worker.join()
            }
        }
    }

    @Test
    fun `closing a partial body releases its parent without cancelling normal execution`() = runBlocking {
        Fixture(stall = true).use { f ->
            withTimeout(2000) {
                withContext(Dispatchers.IO) {
                    coroutineScope {
                        f.call.executeCancellable().use { response ->
                            assertEquals('a'.code.toByte(), response.body.source().readByte())
                        }
                    }
                }
            }
            assertFalse(f.call.isCanceled())
        }
    }

    @Test
    fun `body EOF releases the cancellation child even before explicit response close`() = runBlocking {
        Fixture().use { f ->
            var response: Response? = null
            try {
                val body = withTimeout(2000) {
                    withContext(Dispatchers.IO) {
                        coroutineScope {
                            response = f.call.executeCancellable()
                            response!!.body.source().readUtf8()
                        }
                    }
                }
                assertEquals("ab", body)
                assertFalse(f.call.isCanceled())
            } finally { response?.close() }
        }
    }

    @Test
    fun `body IO failure releases its parent before response cleanup`() = runBlocking {
        TruncatedPeer().use { f ->
            var response: Response? = null
            try {
                val failure = withTimeout(2000) {
                    withContext(Dispatchers.IO) {
                        coroutineScope {
                            response = f.call.executeCancellable()
                            runCatching { response!!.body.source().readUtf8() }.exceptionOrNull()
                        }
                    }
                }
                assertTrue(failure is IOException)
                assertFalse(f.call.isCanceled())
            } finally { response?.close() }
        }
    }

    private class Fixture(stall: Boolean = false) : AutoCloseable {
        val release = CountDownLatch(if (stall) 1 else 0)
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        private val http = OkHttpClient.Builder().readTimeout(10, TimeUnit.SECONDS).build()
        val call = http.newCall(Request.Builder().url("http://127.0.0.1:${server.address.port}/").build())

        init {
            server.createContext("/") { exchange ->
                exchange.requestBody.close()
                exchange.sendResponseHeaders(200, 2)
                runCatching {
                    exchange.responseBody.use { body ->
                        body.write('a'.code)
                        body.flush()
                        release.await(8, TimeUnit.SECONDS)
                        body.write('b'.code)
                    }
                }
                exchange.close()
            }
            server.start()
        }

        override fun close() {
            release.countDown()
            call.cancel()
            server.stop(0)
            http.connectionPool.evictAll()
            http.dispatcher.executorService.shutdownNow()
        }
    }

    // HttpServer rejects a short fixed-length close without reliably closing the peer socket.
    // This peer sends the malformed response and then closes TCP, guaranteeing an actual body IO failure.
    private class TruncatedPeer : AutoCloseable {
        private val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        private val executor = Executors.newSingleThreadExecutor()
        private val http = OkHttpClient.Builder().readTimeout(10, TimeUnit.SECONDS).build()
        val call = http.newCall(Request.Builder().url("http://127.0.0.1:${server.localPort}/").build())

        init {
            executor.submit {
                server.accept().use { socket ->
                    socket.soTimeout = 5000
                    val input = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
                    while (!input.readLine().isNullOrEmpty()) Unit
                    socket.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\na".toByteArray(Charsets.US_ASCII))
                        flush()
                    }
                }
            }
        }

        override fun close() {
            call.cancel()
            server.close()
            executor.shutdownNow()
            http.connectionPool.evictAll()
            http.dispatcher.executorService.shutdownNow()
        }
    }
}
