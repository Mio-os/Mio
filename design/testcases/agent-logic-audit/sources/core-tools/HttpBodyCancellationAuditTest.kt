package com.mine.mio.core.tools.util

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Production callers read the body after executeCancellable returns its headers. */
class HttpBodyCancellationAuditTest {
    @Test
    fun `cancelling while response body stalls closes the call before peer resumes`() = runBlocking {
        val releaseBody = CountDownLatch(1)
        val bodyStarted = CompletableDeferred<Unit>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.requestBody.use { it.readBytes() }
            exchange.sendResponseHeaders(200, 2)
            runCatching {
                exchange.responseBody.use {
                    it.write('a'.code)
                    it.flush()
                    releaseBody.await(10, TimeUnit.SECONDS)
                    it.write('b'.code)
                }
            }
            exchange.close()
        }
        server.start()
        val client = OkHttpClient.Builder().readTimeout(10, TimeUnit.SECONDS).build()
        val call = client.newCall(Request.Builder().url("http://127.0.0.1:${server.address.port}/").build())
        val worker = launch(Dispatchers.IO) {
            runCatching {
                call.executeCancellable().use { response ->
                    val source = response.body.source()
                    source.readByte()
                    bodyStarted.complete(Unit)
                    source.readByte()
                }
            }
        }
        var stoppedWithoutPeer = false
        try {
            withTimeout(5_000) { bodyStarted.await() }
            worker.cancel()
            stoppedWithoutPeer = withTimeoutOrNull(1_000) { worker.join(); true } ?: false
        } finally {
            call.cancel()
            releaseBody.countDown()
            withTimeout(5_000) { worker.join() }
            server.stop(0)
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdownNow()
        }
        assertTrue(stoppedWithoutPeer,
            "Cancellation after headers must interrupt the stalled body; the helper detaches its cancellation Job too early")
    }
}
