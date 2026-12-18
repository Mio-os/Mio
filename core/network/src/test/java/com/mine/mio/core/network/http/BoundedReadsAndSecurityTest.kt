package com.mine.mio.core.network.http

import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.VoiceProtocol
import com.mine.mio.core.network.chat.ChatStreamRepositoryImpl
import com.mine.mio.core.network.debug.NetworkDebugInterceptor
import com.mine.mio.core.network.debug.NetworkLogStore
import com.mine.mio.core.network.embedding.EmbeddingRepositoryImpl
import com.mine.mio.core.network.embedding.RerankRepositoryImpl
import com.mine.mio.core.network.model.RemoteModelRepositoryImpl
import com.mine.mio.core.network.voice.AsrRepositoryImpl
import com.mine.mio.core.network.voice.MAX_ASR_RESPONSE_BYTES
import com.mine.mio.core.network.voice.TtsRepositoryImpl
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSink
import okio.BufferedSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

class BoundedReadsAndSecurityTest {

    @TempDir
    lateinit var tempDir: File

    @Test
    fun `chat stream enforces bounded SSE line length while accepting valid lines`() = runBlocking {
        val http = HttpClients(NetworkDebugInterceptor(NetworkLogStore(tempDir.resolve("logs"))))
        val repo = ChatStreamRepositoryImpl(http = http, maxSseLineBytes = 1024L)

        // Negative: single line > 1024 bytes without newline rejected cleanly as Failed (no OOM, no Done)
        val oversized = collectStream(repo, "data: " + "x".repeat(2048) + "\n\n")
        val failed = oversized.filterIsInstance<ChatStreamEvent.Failed>().singleOrNull()
        assertTrue(failed != null, "oversized SSE line must emit Failed, got: $oversized")
        assertTrue(failed!!.message.contains("长度上限"), "unexpected error: ${failed.message}")
        assertTrue(oversized.none { it is ChatStreamEvent.Done })

        // Positive: normal SSE lines within limit (even final line without trailing newline) succeed
        val valid = collectStream(
            repo,
            "data: {\"choices\":[{\"delta\":{\"content\":\"ok\"}}]}\n\ndata: [DONE]",
        )
        assertEquals(listOf("ok"), valid.filterIsInstance<ChatStreamEvent.TextDelta>().map { it.text })
        assertTrue(valid.any { it is ChatStreamEvent.Done })
        assertTrue(valid.none { it is ChatStreamEvent.Failed })
    }

    @Test
    fun `bounded read helpers reject declared and streaming oversized payloads and accept exact limit`() {
        val exact = "abcd".toResponseBody("text/plain".toMediaType())
        assertEquals("abcd", exact.readUtf8Bounded(4L, "test"))

        val streamingOver = object : ResponseBody() {
            override fun contentType(): MediaType = "text/plain".toMediaType()
            override fun contentLength(): Long = -1L
            override fun source(): BufferedSource = Buffer().writeUtf8("abcde")
        }
        assertThrows(ResponseSizeLimitException::class.java) { streamingOver.readUtf8Bounded(4L, "test") }

        val declaredOver = object : ResponseBody() {
            override fun contentType(): MediaType = "text/plain".toMediaType()
            override fun contentLength(): Long = 100L
            override fun source(): BufferedSource = Buffer().writeUtf8("a")
        }
        assertThrows(ResponseSizeLimitException::class.java) { declaredOver.readBytesBounded(10L, "test") }

        val out = ByteArrayOutputStream()
        assertThrows(ResponseSizeLimitException::class.java) {
            ByteArray(32).inputStream().copyToBounded(out, 16L, "test")
        }
    }

    @Test
    fun `bounded body caps protect embedding rerank models tts and asr clients`() {
        fun oversizedClient(declaredBytes: Long) = OkHttpClient.Builder().addInterceptor { chain ->
            val body = object : ResponseBody() {
                override fun contentType(): MediaType = "application/json".toMediaType()
                override fun contentLength(): Long = declaredBytes
                override fun source(): BufferedSource = Buffer().writeUtf8("{}")
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body).build()
        }.build()

        val provider = Provider(id = "p", name = "P", type = ProviderType.OpenAI, baseUrl = "https://api.example.com/v1", apiKey = "k")

        assertThrows(ResponseSizeLimitException::class.java) {
            runBlocking { EmbeddingRepositoryImpl.withClient(oversizedClient(EmbeddingRepositoryImpl.MAX_RESPONSE_BODY_BYTES + 1)).embed(provider, "m", listOf("hi"), null) }
        }
        assertThrows(ResponseSizeLimitException::class.java) {
            runBlocking { RerankRepositoryImpl.withClient(oversizedClient(RerankRepositoryImpl.MAX_RESPONSE_BODY_BYTES + 1)).rerank(provider, "m", "q", listOf("d"), 1) }
        }
        assertThrows(ResponseSizeLimitException::class.java) {
            runBlocking { RemoteModelRepositoryImpl.withClient(oversizedClient(RemoteModelRepositoryImpl.MAX_RESPONSE_BODY_BYTES + 1)).listModels(provider, forceRefresh = true) }
        }
        val ttsClient = oversizedClient(TtsRepositoryImpl.MAX_TTS_AUDIO_BYTES + 1)
        assertThrows(Exception::class.java) {
            runBlocking { TtsRepositoryImpl(ttsClient, ttsClient).synthesize(provider, "tts-1", "alloy", "hi", "mp3", VoiceProtocol.OpenAICompat) }
        }
        val asrClient = oversizedClient(MAX_ASR_RESPONSE_BYTES + 1)
        assertThrows(ResponseSizeLimitException::class.java) {
            runBlocking { AsrRepositoryImpl(asrClient, asrClient).transcribe(provider, "whisper-1", byteArrayOf(1, 2), "a.wav", "zh", "", VoiceProtocol.OpenAICompat) }
        }
    }

    @Test
    fun `network debug interceptor caps single request body capture cleanly without breaking outbound call`() {
        val cacheDir = tempDir.resolve("net-cap").apply { mkdirs() }
        val store = NetworkLogStore(cacheDir)
        val debug = NetworkDebugInterceptor(store, maxRequestBodyCaptureBytes = 32L)
        val client = OkHttpClient.Builder().addInterceptor(debug).build()

        ServerSocket(0, 2, InetAddress.getLoopbackAddress()).use { server ->
            val responder = thread(isDaemon = true) {
                repeat(2) {
                    runCatching {
                        server.accept().use { socket ->
                            val input = socket.getInputStream()
                            val headerBuf = ByteArrayOutputStream()
                            while (true) {
                                val b = input.read()
                                if (b < 0) break
                                headerBuf.write(b)
                                val arr = headerBuf.toByteArray()
                                val n = arr.size
                                if (n >= 4 && arr[n - 4] == '\r'.code.toByte() && arr[n - 3] == '\n'.code.toByte() &&
                                    arr[n - 2] == '\r'.code.toByte() && arr[n - 1] == '\n'.code.toByte()
                                ) break
                            }
                            socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok".toByteArray())
                            socket.getOutputStream().flush()
                        }
                    }
                }
            }

            // 1. Oversized declared Content-Length (> 32B) fails capture cleanly, request still succeeds
            val bigDeclared = Request.Builder()
                .url("http://127.0.0.1:${server.localPort}/declared")
                .post("a".repeat(64).toRequestBody("text/plain".toMediaType()))
                .build()
            client.newCall(bigDeclared).execute().use { assertEquals(200, it.code) }

            // 2. Oversized streaming body (contentLength == -1) aborts BoundedSink, cleans file, request still succeeds
            val bigStreamingBody = object : RequestBody() {
                override fun contentType() = "text/plain".toMediaType()
                override fun contentLength() = -1L
                override fun writeTo(sink: BufferedSink) {
                    sink.writeUtf8("b".repeat(64))
                }
            }
            val bigStreaming = Request.Builder()
                .url("http://127.0.0.1:${server.localPort}/streaming")
                .post(bigStreamingBody)
                .build()
            client.newCall(bigStreaming).execute().use { assertEquals(200, it.code) }

            responder.join(3_000)
        }

        val entries = store.entries.value
        assertEquals(2, entries.size)
        for (entry in entries) {
            assertNull(entry.requestBodyBytes, "oversized request must not be recorded as captured: $entry")
            assertTrue(entry.requestBodyCaptureFailed, "oversized capture must flag requestBodyCaptureFailed: $entry")
            assertEquals(200, entry.responseCode)
        }
        assertFalse(cacheDir.listFiles().orEmpty().any { it.name.endsWith(".body") }, "no bloated .body file may remain on disk")
    }

    private suspend fun collectStream(repo: ChatStreamRepositoryImpl, sseBody: String): List<ChatStreamEvent> {
        ServerSocket(0).use { server ->
            val worker = thread(isDaemon = true) {
                runCatching {
                    server.accept().use { socket ->
                        socket.getOutputStream().apply {
                            write("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nConnection: close\r\n\r\n".toByteArray())
                            write(sseBody.toByteArray())
                            flush()
                        }
                        Thread.sleep(200)
                    }
                }
            }
            val req = ChatStreamRequest(
                messages = listOf(PromptMessage("user", listOf("hi"))),
                modelId = "test-model",
                provider = Provider(id = "p1", name = "local", type = ProviderType.OpenAI, baseUrl = "http://127.0.0.1:${server.localPort}"),
            )
            val events = mutableListOf<ChatStreamEvent>()
            repo.stream(req).collect { events += it }
            worker.join(2_000)
            return events
        }
    }
}
