package com.mine.mio.core.remote

import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.PartPatch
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

    @Test
    fun remoteCachedFlowUsesInvalidationListenerAndIgnoresStreamingDeltas() = runBlocking {
        val profile = ServerNodeProfile(id = "local", name = "Local", baseUrl = "http://127.0.0.1:1", token = "t")
        val stream = ServerEventStream(RemoteHttpClient(profile), autoStart = false)
        try {
            val modelsLoads = AtomicInteger(0)
            val toolsLoads = AtomicInteger(0)
            val modelsFlow = remoteObservedFlow(stream, InvalidateScopes.MODELS) { modelsLoads.incrementAndGet() }
            val toolsFlow = remoteObservedFlow(stream, InvalidateScopes.TOOLS) { toolsLoads.incrementAndGet() }

            modelsFlow.prewarm()
            toolsFlow.prewarm()
            withTimeout(2_000L) {
                while (modelsLoads.get() < 1 || toolsLoads.get() < 1) {
                    kotlinx.coroutines.delay(10)
                }
            }
            assertEquals(0, stream.subscriberCountForTest(), "RemoteCachedFlow must not register raw SSE subscribers")
            assertEquals(2, stream.invalidationListenerCountForTest())

            val beforeModels = modelsLoads.get()
            val beforeTools = toolsLoads.get()
            for (i in 1..100) {
                stream.dispatch(
                    ServerEventEnvelope(
                        seq = i.toLong(),
                        timestampMs = i.toLong(),
                        event = ServerEvent.DisplayPartsDelta(
                            sessionId = "s1",
                            replyId = "r1",
                            baseRev = (i - 1).toLong(),
                            rev = i.toLong(),
                            ops = listOf(PartPatch.AppendText(0, "a")),
                        ),
                    ),
                )
            }
            kotlinx.coroutines.delay(50)
            assertEquals(beforeModels, modelsLoads.get())
            assertEquals(beforeTools, toolsLoads.get())

            stream.dispatch(
                ServerEventEnvelope(
                    seq = 101L,
                    timestampMs = 101L,
                    event = ServerEvent.Invalidate(InvalidateScopes.MODELS),
                ),
            )
            withTimeout(2_000L) {
                while (modelsLoads.get() <= beforeModels) {
                    kotlinx.coroutines.delay(10)
                }
            }
            assertEquals(beforeTools, toolsLoads.get(), "Unrelated scope must not refresh")

            modelsFlow.cancel()
            toolsFlow.cancel()
            assertEquals(0, stream.invalidationListenerCountForTest())
        } finally {
            stream.close()
        }
    }
}
