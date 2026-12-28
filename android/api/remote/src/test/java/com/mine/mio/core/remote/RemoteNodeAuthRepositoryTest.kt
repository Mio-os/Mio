package com.mine.mio.core.remote

import com.mine.mio.core.server.api.ServerNodeProfile
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class RemoteNodeAuthRepositoryTest {

    @Test
    fun `parses nested AuthErrorResponse envelope, keeps session on wrong password, clears on expiry and logs out`() = runBlocking {
        val seenAdminHeader = AtomicReference<String?>(null)
        val logoutHits = AtomicInteger(0)
        val sessionValid = AtomicBoolean(true)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

        server.createContext("/api/v1/auth/status") { ex ->
            val hdr = ex.requestHeaders.getFirst("X-Mio-Admin-Session")
            val isAdmin = hdr == "adm_scoped_123" && sessionValid.get()
            val principal = if (isAdmin) """"admin_session"""" else "null"
            val body = """{"authRequired":true,"authenticated":$isAdmin,"setupRequired":false,"requiresSetupCode":false,"totpEnabled":false,"adminUsername":"mine","principalKind":$principal,"nodeId":"n1","nodeName":"Cloud","webMode":true}"""
            val bytes = body.toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.createContext("/api/v1/auth/admin-session") { ex ->
            val reqText = ex.requestBody.bufferedReader().readText()
            if (reqText.contains("rate-limit-me")) {
                // 真实 Rust AuthErrorResponse 嵌套信封 + retryAfterSeconds
                val err = """{"error":{"code":"TOO_MANY_REQUESTS","message":"尝试过于频繁，请稍后再试","retryable":true},"retryAfterSeconds":45}""".toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(429, err.size.toLong())
                ex.responseBody.use { it.write(err) }
                return@createContext
            }
            sessionValid.set(true)
            val body = """{"authenticated":true,"requiresTotp":false,"adminSessionToken":"adm_scoped_123","nodeId":"n1","nodeName":"Cloud","username":"mine","remember":false}"""
            val bytes = body.toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.createContext("/api/v1/auth/logout") { ex ->
            val hdr = ex.requestHeaders.getFirst("X-Mio-Admin-Session")
            if (hdr == "adm_scoped_123") {
                logoutHits.incrementAndGet()
                sessionValid.set(false)
            }
            val bytes = """{"ok":true}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.createContext("/api/v1/auth/tokens") { ex ->
            val hdr = ex.requestHeaders.getFirst("X-Mio-Admin-Session")
            seenAdminHeader.set(hdr)
            if (hdr != "adm_scoped_123" || !sessionValid.get()) {
                val err = """{"error":{"code":"FORBIDDEN","message":"需要管理员登录会话","retryable":false}}""".toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(403, err.size.toLong())
                ex.responseBody.use { it.write(err) }
                return@createContext
            }
            if (ex.requestMethod == "POST") {
                val reqText = ex.requestBody.bufferedReader().readText()
                if (reqText.contains("WrongPwd")) {
                    val err = """{"error":{"code":"UNAUTHORIZED","message":"当前密码不正确","retryable":false}}""".toByteArray()
                    ex.responseHeaders.add("Content-Type", "application/json")
                    ex.sendResponseHeaders(401, err.size.toLong())
                    ex.responseBody.use { it.write(err) }
                    return@createContext
                }
                val body = """{"item":{"id":"tok-1","name":"主力机","prefix":"mio_pat_abcd…","createdAt":1700000000000},"token":"mio_pat_abcd_secret"}"""
                val bytes = body.toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
                return@createContext
            }
            val body = """[{"id":"tok-1","name":"主力机","prefix":"mio_pat_abcd…","createdAt":1700000000000}]"""
            val bytes = body.toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val client = RemoteHttpClient(
                ServerNodeProfile(
                    id = "cloud",
                    name = "Cloud",
                    baseUrl = "http://127.0.0.1:${server.address.port}",
                    token = "mio_pat_client_only",
                ),
            )
            val repo = RemoteNodeAuthRepository(client)
            assertFalse(repo.hasAdminSession())

            // 1. 嵌套 AuthErrorResponse 403 正确提取干净中文文案与错误码
            val forbidden = assertFailsWith<RemoteApiException> { repo.listApiTokens() }
            assertEquals(403, forbidden.statusCode)
            assertEquals("FORBIDDEN", forbidden.code)
            assertEquals("需要管理员登录会话", forbidden.message)

            // 2. 嵌套 AuthErrorResponse 429 正确解析 retryAfterSeconds
            val rateLimited = assertFailsWith<RemoteApiException> { repo.openAdminSession("mine", "rate-limit-me") }
            assertEquals(429, rateLimited.statusCode)
            assertEquals("TOO_MANY_REQUESTS", rateLimited.code)
            assertEquals("尝试过于频繁，请稍后再试", rateLimited.message)
            assertEquals(45L, rateLimited.retryAfterSeconds)

            // 3. 登录解锁成功
            val login = repo.openAdminSession("mine", "StrongPass!2026")
            assertTrue(login.authenticated)
            assertTrue(repo.hasAdminSession())

            // 4. 输错当前密码返回 401，但不得误清空已解锁的管理员会话
            val wrongPwd = assertFailsWith<RemoteApiException> {
                repo.createApiToken("主力机", "WrongPwd", 30)
            }
            assertEquals(401, wrongPwd.statusCode)
            assertEquals("当前密码不正确", wrongPwd.message)
            assertTrue(repo.hasAdminSession())

            // 5. 正确密码签发 PAT
            val created = repo.createApiToken("主力机", "StrongPass!2026", 30)
            assertEquals("mio_pat_abcd_secret", created.token)
            assertEquals("adm_scoped_123", seenAdminHeader.get())

            // 6. 服务端会话过期后，fetchStatus 自动清理失效的本地内存令牌
            sessionValid.set(false)
            val expiredStatus = repo.fetchStatus()
            assertFalse(expiredStatus.authenticated)
            assertFalse(repo.hasAdminSession())

            // 7. 重新登录后主动 logoutAdminSession 通知服务端并清空本地状态
            repo.openAdminSession("mine", "StrongPass!2026")
            assertTrue(repo.hasAdminSession())
            repo.logoutAdminSession()
            assertFalse(repo.hasAdminSession())
            assertEquals(1, logoutHits.get())
        } finally {
            server.stop(0)
        }
    }
}
