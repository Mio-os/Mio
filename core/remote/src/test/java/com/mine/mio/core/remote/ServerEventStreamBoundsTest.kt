package com.mine.mio.core.remote

import com.mine.mio.core.server.api.ServerEvent
import com.mine.mio.core.server.api.ServerEventEnvelope
import com.mine.mio.core.server.api.ServerNodeProfile
import com.mine.mio.core.server.api.ServerProtocol
import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ServerEventStreamBoundsTest {
    @Test
    fun readSseLinesDeliversNormalAndEofFlushedFrames() = runTest {
        val raw = "data: {\"seq\":1}\r\n\r\ndata: {\"seq\":2}\ndata: line2"
        val received = mutableListOf<String>()
        ServerEventStream.readSseLines(Buffer().writeUtf8(raw), maxEventBytes = 1024L) {
            received += it
        }
        assertEquals(listOf("{\"seq\":1}", "{\"seq\":2}\nline2"), received)
    }

    @Test
    fun readSseLinesRejectsOversizedSingleLineWithoutOom() {
        val hugeLine = "data: " + "a".repeat(256) + "\n\n"
        assertThrows(IOException::class.java) {
            kotlinx.coroutines.runBlocking {
                ServerEventStream.readSseLines(Buffer().writeUtf8(hugeLine), maxEventBytes = 128L) {}
            }
        }
    }

    @Test
    fun readSseLinesRejectsOversizedMultiLineEventFrame() {
        val multi = buildString {
            repeat(8) { append("data: ").append("b".repeat(40)).append('\n') }
            append('\n')
        }
        assertThrows(IOException::class.java) {
            kotlinx.coroutines.runBlocking {
                ServerEventStream.readSseLines(Buffer().writeUtf8(multi), maxEventBytes = 128L) {}
            }
        }
    }

    @Test
    fun sseRunLoopAwaitsReadyProfileAndRetriesTransientGateFailure() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val receivedAuth = mutableListOf<String?>()
        server.createContext("/api/v1/events") { exchange ->
            receivedAuth += exchange.requestHeaders.getFirst("Authorization")
            exchange.responseHeaders.add("Content-Type", "text/event-stream")
            exchange.sendResponseHeaders(200, 0L)
            val env = ServerEventEnvelope(
                seq = 1L,
                timestampMs = 1L,
                event = ServerEvent.Heartbeat(serverTimeMs = 1L, resumed = true),
            )
            val frame = "data: ${ServerProtocol.json.encodeToString(ServerEventEnvelope.serializer(), env)}\n\n"
            exchange.responseBody.use {
                it.write(frame.toByteArray(Charsets.UTF_8))
                it.flush()
            }
        }
        server.start()
        val attempts = AtomicInteger(0)
        val placeholder = ServerNodeProfile(id = "local", name = "Placeholder", baseUrl = "http://127.0.0.1:1", token = "stale")
        val ready = ServerNodeProfile(
            id = "local",
            name = "Ready",
            baseUrl = "http://127.0.0.1:${server.address.port}",
            token = "real-tok",
        )
        val client = RemoteHttpClient(placeholder) {
            if (attempts.incrementAndGet() == 1) {
                throw IOException("booting")
            }
            ready
        }
        val stream = ServerEventStream(client, autoStart = true)
        try {
            val firstEvent = withTimeout(5_000L) { stream.events.first() }
            assertTrue(firstEvent.event is ServerEvent.Heartbeat)
            assertEquals("Bearer real-tok", receivedAuth.firstOrNull())
            assertTrue(attempts.get() >= 2)
        } finally {
            stream.close()
            server.stop(0)
        }
    }
}
