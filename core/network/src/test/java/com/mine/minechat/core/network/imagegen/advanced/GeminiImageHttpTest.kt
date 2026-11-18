package com.mine.minechat.core.network.imagegen.advanced

import com.mine.minechat.core.domain.repository.AdvancedImageAccess
import com.mine.minechat.core.model.generation.AdvancedImageProfile
import com.mine.minechat.core.network.debug.NetworkDebugInterceptor
import com.mine.minechat.core.network.debug.NetworkLogStore
import com.mine.minechat.core.network.http.HttpClients
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class GeminiImageHttpTest {
    @TempDir lateinit var cache: File
    @TestFactory fun responseMatrix() = listOf(200, 302, 400, 401, 403, 404, 408, 429, 500, 503).map { code ->
        DynamicTest.dynamicTest("HTTP $code") {
            val hits = AtomicInteger(); val route = AtomicReference(""); val key = AtomicReference(""); val body = AtomicReference("")
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.createContext("/") { exchange -> exchange.use {
                hits.incrementAndGet(); route.set(it.requestURI.toString()); key.set(it.requestHeaders.getFirst("x-goog-api-key"))
                body.set(it.requestBody.bufferedReader().readText())
                val reply = if (code == 200) """{"candidates":[{"content":{"parts":[{"inlineData":{"data":"$samplePng","mimeType":"image/png"}}]}}]}""" else "SECRET-FROM-REMOTE"
                if (code == 302) it.responseHeaders.set("Location", "/must-not-follow")
                if (code == 503 || code == 408) it.responseHeaders.set("Retry-After", "0")
                it.sendResponseHeaders(code, reply.length.toLong()); it.responseBody.write(reply.toByteArray())
            } }
            server.start()
            try {
                val logs = NetworkLogStore(); val adapter = GeminiImageAdapter(HttpClients(NetworkDebugInterceptor(logs)), cache)
                val profile = AdvancedImageProfile("id", "n", "http://127.0.0.1:${server.address.port}/private/v1beta", "wire")
                val result = runCatching { runBlocking { adapter.consume(AdvancedImageAccess(profile, "image-key"), "cat", "16:9") { image ->
                    ByteArrayOutputStream().also { image.writeTo(it) }.toByteArray()
                } } }
                if (code == 200) assertArrayEquals(java.util.Base64.getDecoder().decode(samplePng), result.getOrThrow())
                else assertEquals("HTTP $code", result.exceptionOrNull()?.message)
                assertEquals("/private/v1beta/models/wire:generateContent", route.get()); assertEquals("image-key", key.get())
                assertEquals(geminiImageBody("cat", "16:9").toString(), body.get()); assertEquals(1, hits.get())
                assertTrue(runBlocking { logs.entries.first().isEmpty() }); assertTrue(cache.list().orEmpty().isEmpty())
            } finally { server.stop(0) }
        }
    }
}
