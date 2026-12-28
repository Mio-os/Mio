package com.mine.mio.core.remote

import com.mine.mio.core.model.ProjectSkillStatus
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.ServerEvent
import com.mine.mio.core.server.api.ServerEventEnvelope
import com.mine.mio.core.server.api.ServerNodeProfile
import com.mine.mio.core.server.api.ServerProtocol
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class RemoteWorkspaceProjectSkillsTest {

    @Test
    fun `inspect trust and revoke project skills hit exact endpoints payloads and refresh workspaces`() = runBlocking {
        val listCalls = AtomicInteger(0)
        val workspaceCalls = AtomicInteger(0)
        val lastPath = AtomicReference("")
        val lastMethod = AtomicReference("")
        val lastBody = AtomicReference("")
        val revokeOk = AtomicReference(true)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()

        server.createContext("/api/v1/workspaces") { exchange ->
            val rawPath = exchange.requestURI.rawPath
            val method = exchange.requestMethod
            if (rawPath == "/api/v1/workspaces" && method == "GET") {
                val n = workspaceCalls.incrementAndGet()
                val bytes = """[{"id":"ws:1","name":"WS-$n","path":"/tmp/ws"}]""".toByteArray(Charsets.UTF_8)
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
                return@createContext
            }
            lastPath.set(rawPath)
            lastMethod.set(method)
            when {
                rawPath.endsWith("/skills") && method == "GET" -> {
                    val call = listCalls.incrementAndGet()
                    if (call == 2) {
                        val bytes = """{"code":"NOT_FOUND","message":"missing"}""".toByteArray(Charsets.UTF_8)
                        exchange.responseHeaders.add("Content-Type", "application/json")
                        exchange.sendResponseHeaders(404, bytes.size.toLong())
                        exchange.responseBody.use { it.write(bytes) }
                        return@createContext
                    }
                    val bytes = """
                        [
                          {
                            "name": "deploy-check",
                            "relPath": ".agents/skills/deploy-check/SKILL.md",
                            "dirRelPath": ".agents/skills/deploy-check",
                            "description": "Verify deploy",
                            "trusted": false,
                            "tampered": true,
                            "sha256": "new-sha",
                            "trustedSha256": "old-sha",
                            "allowedTools": ["shell_exec"],
                            "auxiliaryFiles": ["scripts/check.sh"],
                            "sizeBytes": 128,
                            "contentPreview": "# Deploy",
                            "contentTruncated": true
                          }
                        ]
                    """.trimIndent().toByteArray(Charsets.UTF_8)
                    exchange.responseHeaders.add("Content-Type", "application/json")
                    exchange.sendResponseHeaders(200, bytes.size.toLong())
                    exchange.responseBody.use { it.write(bytes) }
                }
                rawPath.endsWith("/skills/trust") && method == "POST" -> {
                    lastBody.set(exchange.requestBody.readBytes().toString(Charsets.UTF_8))
                    val bytes = """
                        {
                          "ok": true,
                          "path": ".agents/skills/deploy-check/SKILL.md",
                          "sha256": "new-sha",
                          "status": {
                            "name": "deploy-check",
                            "relPath": ".agents/skills/deploy-check/SKILL.md",
                            "dirRelPath": ".agents/skills/deploy-check",
                            "description": "Verify deploy",
                            "trusted": true,
                            "tampered": false,
                            "sha256": "new-sha",
                            "trustedSha256": "new-sha",
                            "allowedTools": ["shell_exec"],
                            "auxiliaryFiles": ["scripts/check.sh"],
                            "sizeBytes": 128,
                            "contentPreview": "# Deploy",
                            "contentTruncated": true
                          }
                        }
                    """.trimIndent().toByteArray(Charsets.UTF_8)
                    exchange.responseHeaders.add("Content-Type", "application/json")
                    exchange.sendResponseHeaders(200, bytes.size.toLong())
                    exchange.responseBody.use { it.write(bytes) }
                }
                rawPath.endsWith("/skills/revoke") && method == "POST" -> {
                    lastBody.set(exchange.requestBody.readBytes().toString(Charsets.UTF_8))
                    val code = if (revokeOk.get()) 200 else 500
                    val bytes = if (revokeOk.get()) {
                        """{"ok":true}"""
                    } else {
                        """{"code":"INTERNAL","message":"boom"}"""
                    }.toByteArray(Charsets.UTF_8)
                    exchange.responseHeaders.add("Content-Type", "application/json")
                    exchange.sendResponseHeaders(code, bytes.size.toLong())
                    exchange.responseBody.use { it.write(bytes) }
                }
                else -> exchange.sendResponseHeaders(404, 0)
            }
        }
        server.start()
        val client = RemoteHttpClient(
            ServerNodeProfile(id = "skills-node", name = "SkillsNode", baseUrl = "http://127.0.0.1:${server.address.port}"),
        )
        val stream = ServerEventStream(client, autoStart = false)
        try {
            val repo = RemoteWorkspaceRepository(client, stream)
            assertEquals("WS-1", withTimeout(2_000) { repo.workspaces.first().single().name })

            val skills = repo.inspectProjectSkills("ws:1")
            assertEquals("/api/v1/workspaces/ws%3A1/skills", lastPath.get())
            assertEquals("GET", lastMethod.get())
            val skill = skills.single()
            assertEquals("deploy-check", skill.name)
            assertTrue(skill.isTampered)
            assertEquals(listOf("shell_exec"), skill.allowedTools)
            assertEquals(listOf("scripts/check.sh"), skill.auxiliaryFiles)
            assertTrue(skill.contentTruncated)

            // 404 degrades to empty list
            assertEquals(emptyList<ProjectSkillStatus>(), repo.inspectProjectSkills("ws:1"))

            // trust POSTs exact payload, returns updated status, refreshes workspaces
            val trusted = repo.trustProjectSkill("ws:1", ".agents/skills/deploy-check/SKILL.md", "new-sha")
            assertEquals("/api/v1/workspaces/ws%3A1/skills/trust", lastPath.get())
            assertEquals("POST", lastMethod.get())
            val trustJson = ServerProtocol.json.parseToJsonElement(lastBody.get()).toString()
            assertTrue(trustJson.contains(""""path":".agents/skills/deploy-check/SKILL.md""""), "actual=$trustJson")
            assertTrue(trustJson.contains(""""sha256":"new-sha""""), "actual=$trustJson")
            assertNotNull(trusted)
            assertTrue(trusted.trusted)
            assertFalse(trusted.isTampered)
            assertEquals("WS-2", withTimeout(2_000) { repo.workspaces.first { it.single().name == "WS-2" }.single().name })

            // revoke POSTs exact payload, returns true, refreshes workspaces
            assertTrue(repo.revokeProjectSkill("ws:1", ".agents/skills/deploy-check/SKILL.md"))
            assertEquals("/api/v1/workspaces/ws%3A1/skills/revoke", lastPath.get())
            assertEquals("POST", lastMethod.get())
            val revokeJson = ServerProtocol.json.parseToJsonElement(lastBody.get()).toString()
            assertTrue(revokeJson.contains(""""path":".agents/skills/deploy-check/SKILL.md""""), "actual=$revokeJson")
            assertEquals("WS-3", withTimeout(2_000) { repo.workspaces.first { it.single().name == "WS-3" }.single().name })

            // HTTP 500 on revoke propagates error instead of silently returning false, without refreshing workspaces
            revokeOk.set(false)
            var sawRevokeErr = false
            try {
                repo.revokeProjectSkill("ws:1", ".agents/skills/deploy-check/SKILL.md")
            } catch (e: RemoteApiException) {
                sawRevokeErr = e.statusCode == 500
            }
            assertTrue(sawRevokeErr, "T2-I18: HTTP 500 on revokeProjectSkill must propagate RemoteApiException")
            assertEquals(3, workspaceCalls.get())
        } finally {
            stream.close()
            server.stop(0)
        }
    }

    @Test
    fun `trustProjectSkill returns null when response ok is false even if status payload is present`() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/v1/workspaces") { exchange ->
            val rawPath = exchange.requestURI.rawPath
            val bytes = if (rawPath.endsWith("/skills/trust")) {
                """
                {
                  "ok": false,
                  "path": ".agents/skills/demo/SKILL.md",
                  "sha256": "abc",
                  "status": {
                    "name": "demo",
                    "relPath": ".agents/skills/demo/SKILL.md",
                    "dirRelPath": ".agents/skills/demo",
                    "trusted": true,
                    "tampered": false,
                    "sha256": "abc"
                  }
                }
                """.trimIndent()
            } else {
                """[]"""
            }.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        val client = RemoteHttpClient(
            ServerNodeProfile(id = "okfalse-node", name = "OkFalseNode", baseUrl = "http://127.0.0.1:${server.address.port}"),
        )
        val stream = ServerEventStream(client, autoStart = false)
        try {
            val repo = RemoteWorkspaceRepository(client, stream)
            val result = repo.trustProjectSkill("ws-1", ".agents/skills/demo/SKILL.md", "abc")
            assertEquals(null, result, "ok=false must never return a trusted status payload")
        } finally {
            stream.close()
            server.stop(0)
        }
    }

    @Test
    fun `projectSkillsRevision increments on WORKSPACE SKILLS invalidation trust and revoke with unchanged workspaces list`() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/v1/workspaces") { exchange ->
            val rawPath = exchange.requestURI.rawPath
            val bytes = when {
                rawPath == "/api/v1/workspaces" ->
                    """[{"id":"ws-same","name":"Same","path":"/tmp/same"}]"""
                rawPath.endsWith("/skills/trust") ->
                    """{"ok":true,"path":".agents/skills/d/SKILL.md","sha256":"h1","status":{"name":"d","relPath":".agents/skills/d/SKILL.md","dirRelPath":".agents/skills/d","trusted":true,"tampered":false,"sha256":"h1"}}"""
                rawPath.endsWith("/skills/revoke") ->
                    """{"ok":true}"""
                else -> "[]"
            }.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        val client = RemoteHttpClient(
            ServerNodeProfile(id = "rev-node", name = "RevNode", baseUrl = "http://127.0.0.1:${server.address.port}"),
        )
        val stream = ServerEventStream(client, autoStart = false)
        try {
            val repo = RemoteWorkspaceRepository(client, stream)
            val seen = mutableListOf<Long>()
            val collectJob = launch {
                repo.projectSkillsRevision.collect { seen += it }
            }
            withTimeout(2_000) {
                while (seen.isEmpty()) delay(10)
            }
            assertEquals(0L, seen.first())
            val listenersDuring = stream.invalidationListenerCountForTest()
            assertTrue(listenersDuring >= 1, "expected invalidation listener registered")

            stream.dispatch(ServerEventEnvelope(1L, 1L, ServerEvent.Invalidate(InvalidateScopes.WORKSPACE)))
            withTimeout(2_000) { while (seen.last() < 1L) delay(10) }

            stream.dispatch(ServerEventEnvelope(2L, 2L, ServerEvent.Invalidate(InvalidateScopes.SKILLS)))
            withTimeout(2_000) { while (seen.last() < 2L) delay(10) }

            assertNotNull(repo.trustProjectSkill("ws-same", ".agents/skills/d/SKILL.md", "h1"))
            withTimeout(2_000) { while (seen.last() < 3L) delay(10) }

            assertTrue(repo.revokeProjectSkill("ws-same", ".agents/skills/d/SKILL.md"))
            withTimeout(2_000) { while (seen.last() < 4L) delay(10) }

            collectJob.cancelAndJoin()
            assertTrue(
                stream.invalidationListenerCountForTest() < listenersDuring,
                "cancelling projectSkillsRevision must close invalidation listener",
            )
        } finally {
            stream.close()
            server.stop(0)
        }
    }

    @Test
    fun `revokeProjectSkill rethrows CancellationException instead of swallowing it`() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/v1/workspaces") { exchange ->
            try {
                Thread.sleep(5_000)
            } catch (_: InterruptedException) {
            }
            val bytes = """{"ok":true}""".toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        val client = RemoteHttpClient(
            ServerNodeProfile(id = "cancel-node", name = "CancelNode", baseUrl = "http://127.0.0.1:${server.address.port}"),
        )
        val stream = ServerEventStream(client, autoStart = false)
        try {
            val repo = RemoteWorkspaceRepository(client, stream)
            var returnedNormally = false
            var sawCancellation = false
            val job = launch {
                try {
                    repo.revokeProjectSkill("ws-1", ".agents/skills/demo/SKILL.md")
                    returnedNormally = true
                } catch (e: CancellationException) {
                    sawCancellation = true
                    throw e
                }
            }
            delay(80)
            job.cancelAndJoin()
            assertFalse(returnedNormally, "Cancellation must not be converted into false return value")
            assertTrue(sawCancellation, "CancellationException must propagate")
        } finally {
            stream.close()
            server.stop(0)
        }
    }

    @Test
    fun `projectSkillsRevision retains uncollected background invalidations and bumps on revokeHooks`() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/v1/workspaces") { exchange ->
            val rawPath = exchange.requestURI.rawPath
            val bytes = when {
                rawPath.endsWith("/hooks/trust") && exchange.requestMethod == "DELETE" -> """{"ok":true}"""
                else -> "[]"
            }.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        val client = RemoteHttpClient(
            ServerNodeProfile(id = "bg-rev-node", name = "BgRevNode", baseUrl = "http://127.0.0.1:${server.address.port}"),
        )
        val stream = ServerEventStream(client, autoStart = false)
        try {
            val repo = RemoteWorkspaceRepository(client, stream)
            // T2-C12: SSE WORKSPACE/SKILLS arrives while NO collector is active
            assertEquals(0L, withTimeout(2_000) { repo.projectSkillsRevision.first() })
            stream.dispatch(ServerEventEnvelope(10L, 10L, ServerEvent.Invalidate(InvalidateScopes.SKILLS)))
            val afterBg = withTimeout(2_000) { repo.projectSkillsRevision.first() }
            assertTrue(afterBg >= 1L, "T2-C12: uncollected background SKILLS invalidation must bump revision, got $afterBg")

            // T2-I14: revokeHooks must also bump projectSkillsRevision
            assertTrue(repo.revokeHooks("ws-1"))
            val afterRevokeHooks = withTimeout(2_000) { repo.projectSkillsRevision.first() }
            assertTrue(
                afterRevokeHooks > afterBg,
                "T2-I14: revokeHooks must bump projectSkillsRevision ($afterRevokeHooks vs $afterBg)",
            )
        } finally {
            stream.close()
            server.stop(0)
        }
    }

    @Test
    fun `encodes workspace path segment with percent-20 and degrades HTTP 501 on inspectProjectSkills`() = runBlocking {
        val lastRawPath = AtomicReference("")
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/v1/workspaces") { exchange ->
            lastRawPath.set(exchange.requestURI.rawPath)
            val bytes = """{"code":"NOT_IMPLEMENTED","message":"old server"}""".toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(501, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        val client = RemoteHttpClient(
            ServerNodeProfile(id = "compat-node", name = "CompatNode", baseUrl = "http://127.0.0.1:${server.address.port}"),
        )
        val stream = ServerEventStream(client, autoStart = false)
        try {
            val repo = RemoteWorkspaceRepository(client, stream)
            val skills = repo.inspectProjectSkills("ws with space")
            assertEquals(emptyList<ProjectSkillStatus>(), skills)
            assertEquals(
                "/api/v1/workspaces/ws%20with%20space/skills",
                lastRawPath.get(),
                "T2-I18: path segments must use %20 instead of form +",
            )
        } finally {
            stream.close()
            server.stop(0)
        }
    }

    @Test
    fun `readProjectSkillFile fetches full text and sha256 from workspaces skills file endpoint`() = runBlocking {
        val lastPathAndQuery = AtomicReference("")
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/v1/workspaces") { exchange ->
            lastPathAndQuery.set("${exchange.requestURI.rawPath}?${exchange.requestURI.rawQuery}")
            val bytes = """{"file":"scripts/deploy.sh","content":"echo OK","sizeBytes":7,"sha256":"sha_aux_123"}"""
                .toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        val client = RemoteHttpClient(
            ServerNodeProfile(id = "file-node", name = "FileNode", baseUrl = "http://127.0.0.1:${server.address.port}"),
        )
        val stream = ServerEventStream(client, autoStart = false)
        try {
            val repo = RemoteWorkspaceRepository(client, stream)
            val res = repo.readProjectSkillFile("ws 1", ".agents/skills/demo", "scripts/deploy.sh")
            assertEquals("scripts/deploy.sh", res.file)
            assertEquals("echo OK", res.content)
            assertEquals(7L, res.sizeBytes)
            assertEquals("sha_aux_123", res.sha256)
            assertEquals(
                "/api/v1/workspaces/ws%201/skills/file?path=.agents%2Fskills%2Fdemo&file=scripts%2Fdeploy.sh",
                lastPathAndQuery.get(),
            )
        } finally {
            stream.close()
            server.stop(0)
        }
    }
}
