package com.mine.mio.server

import com.mine.mio.core.assembly.embeddedMioClientFromKoin
import com.mine.mio.core.domain.session.AgentDisplayEvent
import com.mine.mio.core.domain.session.NewChat
import com.mine.mio.core.domain.session.SendChat
import com.mine.mio.core.domain.session.SendChatResult
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.DEFAULT_ASSISTANT_ID
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.SessionPermission
import com.mine.mio.core.model.TimelineWindowRequest
import com.mine.mio.core.remote.BackendRouter
import com.mine.mio.core.remote.BackendStatus
import com.mine.mio.core.remote.InMemoryServerNodeStore
import com.mine.mio.core.server.api.LOCAL_NODE_ID
import com.mine.mio.core.server.api.ServerNodeProfile
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.io.TempDir

/**
 * Layer 2 — 真 Kotlin `BackendRouter` + `RemoteMioClient` 直连真 `mio-server-rs` 全端口联调与端到端回归：
 * 1. 验证冷启动回环就绪门闸（首帧并发请求绝不撞死占位 `127.0.0.1:8765`，待真 Rust 端口就绪后全部 200 返回）；
 * 2. 验证内建播种、工作区文件/宿主机目录、技能、会话分支/配置重置、工具目录、用量/存储/活体流全端口契约；
 * 3. 验证真实 LLM 流式对话 + 工具调用由 Rust 执行落盘后，再由 JVM Room 无损读取。
 */
class KotlinClientAgainstLiveRustTest {

    @Test
    fun `cold start loopback readiness gate seamlessly connects early kotlin requests to live rust`(@TempDir tempDir: File): Unit = runBlocking {
        val dataDir = File(tempDir, "rust-boot-data")
        val cacheDir = File(tempDir, "cache")
        val token = "cold-boot-gate-token-123456"

        val deadPlaceholder = ServerNodeProfile(
            id = LOCAL_NODE_ID,
            name = "本机 Server",
            baseUrl = "http://127.0.0.1:1",
            token = token,
        )
        val router = BackendRouter(
            localClientLazy = lazy { error("冷启动回环模式绝不应触碰 localClientLazy") },
            nodeStore = InMemoryServerNodeStore(),
            cacheRoot = cacheDir,
            httpClientProvider = ::createTestHttpClient,
        )
        router.primeLoopbackServer(deadPlaceholder)

        // 模拟 MioApp 首帧期间并发发出的 UI / 后台查询请求
        val earlyAssistants = async { router.socket.chat.assistants.assistantsNow() }
        val earlyGlobalConfig = async { router.socket.chat.config.global() }
        val earlyRuns = async { router.socket.agent.queries.runs() }
        val earlyPresets = async { router.socket.assets.presets.presets.first() }

        delay(80L)
        assertFalse(earlyAssistants.isCompleted, "Rust 启动前请求应停在门闸等待")
        assertFalse(earlyGlobalConfig.isCompleted, "Rust 启动前配置读取应停在门闸等待")
        assertFalse(earlyRuns.isCompleted, "Rust 启动前运行查询应停在门闸等待")

        LiveRustServerProcess.start(dataDir = dataDir, token = token, name = "ColdBootRust").use { rust ->
            try {
                val realProfile = ServerNodeProfile(
                    id = LOCAL_NODE_ID,
                    name = rust.nodeName,
                    baseUrl = rust.baseUrl,
                    token = rust.token,
                    lastNodeId = rust.nodeId,
                )
                val connected = router.connectLoopbackServer(realProfile).getOrThrow()
                assertEquals(BackendStatus.CONNECTED, connected.status)

                val assistants = withTimeout(10_000L) { earlyAssistants.await() }
                val globalCfg = withTimeout(10_000L) { earlyGlobalConfig.await() }
                val runs = withTimeout(10_000L) { earlyRuns.await() }
                val presets = withTimeout(10_000L) { earlyPresets.await() }

                assertTrue(assistants.isNotEmpty(), "Rust 首次启动应自动播种默认助手")
                assertNotNull(globalCfg)
                assertNotNull(runs)
                assertTrue(presets.size >= 3, "Rust 首次启动应自动播种 3 套内置预设，实得 ${presets.size}")
            } finally {
                runCatching { router.current.close() }
            }
        }
    }

    @Test
    fun `kotlin remote client exercises all core asset tool and system ports against live rust`(@TempDir tempDir: File): Unit = runBlocking {
        val dataDir = File(tempDir, "rust-ports-data")
        val cacheDir = File(tempDir, "cache")
        val hostDir = File(tempDir, "host-browse").apply { mkdirs() }
        val token = "live-rust-ports-token-123456"

        LiveRustServerProcess.start(dataDir = dataDir, token = token, name = "FullPortsRust").use { rust ->
            val router = connectRouterToRust(rust, cacheDir)
            try {
                val socket = router.socket

                // 1. WorkEnv + WorkEnvFiles + Host Directory Browse
                val env = socket.assets.workEnvs.create("LiveRustEnv")
                assertTrue(socket.assets.workEnvFiles.writeText(env.id, "docs/hello.txt", "hello rust workenv"))
                val readBack = socket.assets.workEnvFiles.readText(env.id, "docs/hello.txt")
                assertEquals("hello rust workenv", readBack?.text)
                val entries = socket.assets.workEnvFiles.listDir(env.id, "docs")
                assertNotNull(entries)
                assertTrue(entries.any { it.name == "hello.txt" })
                assertTrue(socket.assets.workEnvFiles.delete(env.id, "docs/hello.txt"))

                val roots = socket.assets.workEnvs.browseRoots()
                assertTrue(roots.roots.isNotEmpty(), "browseRoots 不应为空")
                val createdDir = socket.assets.workEnvs.createDirectory("", hostDir.absolutePath, "sub_created")
                assertNotNull(createdDir, "createDirectory 应返回新建目录路径")
                val listing = socket.assets.workEnvs.listDirectories("", hostDir.absolutePath, includeFiles = true)
                assertTrue(listing.entries.any { it.name == "sub_created" && it.isDirectory })

                // 2. Skills CRUD
                assertTrue(socket.assets.skills.create("rust-skill-e2e"))
                assertTrue(
                    socket.assets.skills.writeText(
                        "rust-skill-e2e",
                        "SKILL.md",
                        "---\nname: rust-skill-e2e\ndescription: demo skill\n---\nUse this skill.",
                    ),
                )
                assertTrue(socket.assets.skills.readText("rust-skill-e2e", "SKILL.md")?.contains("demo skill") == true)
                val skillList = socket.assets.skills.list()
                assertTrue(skillList.summaries.any { it.name == "rust-skill-e2e" })
                assertTrue(socket.assets.skills.delete("rust-skill-e2e"))

                // 3. Session lifecycle + config patch/reset + message edit/versions/window + branch
                val created = socket.chat.sessionSend.create(NewChat(assistantId = DEFAULT_ASSISTANT_ID))
                socket.chat.sessions.rename(created.id, "真 Rust 会话")
                socket.chat.sessions.setPinned(created.id, true)
                socket.chat.sessions.updateConfig(created.id) { cur ->
                    (cur ?: com.mine.mio.core.model.SessionConfig()).copy(compressTriggerPercent = 60)
                }
                val afterPatch = socket.chat.sessions.getById(created.id)
                assertEquals("真 Rust 会话", afterPatch?.title)
                assertEquals(60, afterPatch?.config?.compressTriggerPercent)
                socket.chat.sessions.resetConfigToGlobal(created.id)

                val m1 = socket.chat.messages.appendUser(
                    sessionId = created.id,
                    id = "m-live-1",
                    parts = listOf(ChatMessagePart.Text("第一版消息")),
                )
                val edited = socket.chat.messages.editMessage(m1.id, listOf(ChatMessagePart.Text("第二版消息")))
                assertEquals(m1.id, edited.id, "单轨时间线编辑应原地覆写同 ID 消息")
                assertEquals(
                    "第二版消息",
                    edited.parts.filterIsInstance<ChatMessagePart.Text>().joinToString("") { it.content },
                    "编辑后正文应更新为第二版消息",
                )
                val versions = socket.chat.messages.versionsOf(edited.id)
                assertEquals(1, versions.size, "单轨时间线发出用户消息后仅保留唯一当前版本，实得 ${versions.size}")
                val window = socket.chat.messages.getWindow(created.id, TimelineWindowRequest())
                assertTrue(window.timeline.messages.any { it.id == edited.id })

                val branchedId = socket.chat.sessionFork.branchSession(created.id)
                assertNotNull(branchedId, "branchSession 应返回分支会话 ID")
                assertNotNull(socket.chat.sessions.getById(branchedId))

                // 4. ToolCatalog + System Stats + Flow Telemetry
                val tools = socket.tools.toolCatalog.currentTools()
                assertTrue(tools.size >= 20, "Rust 工具目录应返回全部公共工具，实得 ${tools.size}")
                val usage = socket.system.usageStats.load()
                assertNotNull(usage)
                val storage = socket.system.storageStats.computeStats()
                assertNotNull(storage)
                val flowSnap = socket.system.flowTelemetry.snapshot(created.id)
                assertNotNull(flowSnap)
            } finally {
                runCatching { router.current.close() }
            }
        }
    }

    @Test
    fun `live rust executes mock llm tool turn via kotlin client and jvm reads persisted result`(@TempDir tempDir: File): Unit = runBlocking {
        val dataDir = File(tempDir, "rust-llm-shared")
        val cacheDir = File(tempDir, "cache")
        val token = "live-rust-llm-token-123456"
        val llmTurns = AtomicInteger(0)

        val mockLlm = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/v1/chat/completions") { ex ->
                val turn = llmTurns.incrementAndGet()
                val sse = if (turn == 1) {
                    val args = """{\"path\":\"rust_e2e_note.txt\",\"content\":\"written by rust kernel\"}"""
                    buildString {
                        append("""data: {"id":"c1","choices":[{"index":0,"delta":{"role":"assistant","tool_calls":[{"index":0,"id":"call_r1","type":"function","function":{"name":"workenv_write_file","arguments":"$args"}}]},"finish_reason":null}]}""")
                        append("\n\n")
                        append("""data: {"id":"c1","choices":[{"index":0,"delta":{},"finish_reason":"tool_calls"}]}""")
                        append("\n\n")
                        append("data: [DONE]\n\n")
                    }
                } else {
                    buildString {
                        append("""data: {"id":"c2","choices":[{"index":0,"delta":{"role":"assistant","content":"已用 Rust 内核完成写入！"},"finish_reason":null}]}""")
                        append("\n\n")
                        append("""data: {"id":"c2","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}""")
                        append("\n\n")
                        append("data: [DONE]\n\n")
                    }
                }.toByteArray(Charsets.UTF_8)
                ex.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
                ex.sendResponseHeaders(200, sse.size.toLong())
                ex.responseBody.use { it.write(sse) }
            }
            start()
        }

        var sessionId = ""
        try {
            val filesDir = File(dataDir, "files").apply { mkdirs() }
            val dbPath = File(dataDir, "databases/mio.db")
            LiveRustServerProcess.start(dataDir = filesDir, dbPath = dbPath, token = token, name = "LlmRustNode").use { rust ->
                val router = connectRouterToRust(rust, cacheDir)
                try {
                    val socket = router.socket
                    socket.chat.providers.upsert(
                        Provider(
                            id = "p-llm-mock",
                            name = "MockOpenAI",
                            type = ProviderType.OpenAI,
                            apiKey = "sk-mock",
                            baseUrl = "http://127.0.0.1:${mockLlm.address.port}/v1",
                            path = "/chat/completions",
                            enabled = true,
                        ),
                    )
                    socket.chat.models.upsert(
                        ModelInfo(
                            id = "m-llm-mock",
                            wireId = "mock-gpt",
                            name = "Mock GPT",
                            providerId = "p-llm-mock",
                            type = ModelType.CHAT,
                        ),
                    )
                    val env = socket.assets.workEnvs.create("RustLlmEnv")
                    val session = socket.chat.sessionSend.create(
                        NewChat(assistantId = DEFAULT_ASSISTANT_ID, modelId = "m-llm-mock"),
                    )
                    sessionId = session.id
                    socket.chat.sessions.updateConfig(sessionId) { cur ->
                        (cur ?: com.mine.mio.core.model.SessionConfig()).copy(
                            workenvId = env.id,
                            localTools = listOf("workenv_write_file"),
                        )
                    }
                    socket.agent.permissions.requestChange(sessionId, SessionPermission.FULL)
                    socket.agent.permissions.observe(sessionId).first().challengeId?.let { ch ->
                        socket.agent.permissions.confirmChange(sessionId, ch)
                    }

                    val sendRes = socket.chat.sessionSend.send(
                        SendChat(
                            sessionId = sessionId,
                            newChat = NewChat(assistantId = DEFAULT_ASSISTANT_ID, modelId = "m-llm-mock"),
                            parts = listOf(ChatMessagePart.Text("请帮我写入测试文件")),
                            requestId = "req-rust-llm-1",
                        ),
                    )
                    assertTrue(sendRes is SendChatResult.Accepted, "发送消息失败: $sendRes")

                    // 等待 Rust 完成 2 轮工具调用并落盘最终助手回复
                    val deadline = System.currentTimeMillis() + 15_000L
                    var done = false
                    while (System.currentTimeMillis() < deadline) {
                        val timeline = socket.chat.messages.getTimeline(sessionId)
                        if (timeline.messages.any { msg ->
                                msg.parts.any { it is ChatMessagePart.Text && it.content.contains("完成写入") }
                            }
                        ) {
                            done = true
                            break
                        }
                        delay(150L)
                    }
                    assertTrue(done, "等待 Rust LLM 工具回合完成超时（已执行轮次=${llmTurns.get()}）")
                } finally {
                    runCatching { router.current.close() }
                }
            }

            // 关键跨核验证：停掉 Rust 后，用 JVM 打开同一份数据库读取这次 Rust 生成的完整会话与工具消息
            HeadlessMioServer.start(
                ServerLaunchOptions(
                    dataDir = dataDir,
                    host = "127.0.0.1",
                    port = 0,
                    explicitToken = token,
                    explicitName = "JvmVerifyLlm",
                ),
            ).use { jvm ->
                val client = embeddedMioClientFromKoin(jvm.koin, nodeId = LOCAL_NODE_ID)
                val loadedSession = client.chat.sessions.getById(sessionId)
                assertNotNull(loadedSession, "JVM 应能无损读取 Rust 创建的会话（无 BaselineSource 崩溃）")
                val timeline = client.chat.messages.getTimeline(sessionId)
                assertTrue(
                    timeline.messages.any { it.id == "user_req-rust-llm-1" && it.role == ChatRole.User },
                    "Rust 落库的用户消息必须使用协议约定的 user_{requestId}，避免客户端出现双气泡: ${timeline.messages.map { it.id }}",
                )
                assertTrue(
                    timeline.messages.any { msg ->
                        msg.id == "req-rust-llm-1" &&
                            msg.parts.any { it is ChatMessagePart.Tool && it.name == "workenv_write_file" } &&
                            msg.parts.any { it is ChatMessagePart.Text && it.content.contains("完成写入") }
                    },
                    "JVM 读取到的 Rust 工具回合消息不完整: ${timeline.messages}",
                )
            }
        } finally {
            mockLlm.stop(0)
        }
    }

    @Test
    fun `live rust honors deterministic user_requestId and emits DisplayEnded on fast error`(@TempDir tempDir: File): Unit = runBlocking {
        val dataDir = File(tempDir, "fast-err-data").apply { mkdirs() }
        val filesDir = File(dataDir, "files").apply { mkdirs() }
        val dbPath = File(dataDir, "databases/mio.db")
        val cacheDir = File(tempDir, "cache").apply { mkdirs() }
        val token = "kotlin-live-rust-fast-err-token"

        LiveRustServerProcess.start(dataDir = filesDir, dbPath = dbPath, token = token, name = "FastErrRust").use { rust ->
            val router = connectRouterToRust(rust, cacheDir)
            try {
                val socket = router.socket
                // 不配置任何模型/服务商：发送后 Rust 在 resolve_turn_target 立即走 finish_with_error 快速报错
                val session = socket.chat.sessionSend.create(
                    NewChat(assistantId = DEFAULT_ASSISTANT_ID, modelId = ""),
                )
                val sid = session.id
                val reqId = "req-fast-err-001"
                val userCommitted = CompletableDeferred<String>()
                val sawFailed = CompletableDeferred<String>()
                val sawEnded = CompletableDeferred<String?>()

                val timelineJob = launch {
                    socket.agent.timelineUpdates.updates.collect { up ->
                        val msg = up.committedMessage
                        if (up.sessionId == sid && msg != null && msg.role == ChatRole.User && !userCommitted.isCompleted) {
                            userCommitted.complete(msg.id)
                        }
                    }
                }
                val displayJob = launch {
                    socket.agent.presentation.events.collect { ev ->
                        if (ev.sessionId != sid) return@collect
                        when (ev) {
                            is AgentDisplayEvent.Failed -> if (!sawFailed.isCompleted) sawFailed.complete(ev.message)
                            is AgentDisplayEvent.Ended -> if (!sawEnded.isCompleted) sawEnded.complete(ev.replyId)
                            else -> Unit
                        }
                    }
                }
                // 给 SSE 订阅留短暂就绪窗口
                delay(200L)
                val sendRes = socket.chat.sessionSend.send(
                    SendChat(
                        sessionId = sid,
                        newChat = NewChat(assistantId = DEFAULT_ASSISTANT_ID, modelId = ""),
                        parts = listOf(ChatMessagePart.Text("快速报错测试消息")),
                        requestId = reqId,
                    ),
                )
                assertTrue(sendRes is SendChatResult.Accepted && !sendRes.queued, "快速报错用例发送应被受理: $sendRes")

                withTimeout(8_000L) {
                    assertEquals("user_$reqId", userCommitted.await(), "用户落库 SSE 必须携带 user_{requestId}")
                    assertTrue(sawFailed.await().isNotBlank(), "快速报错应广播 DisplayFailed")
                    assertEquals(reqId, sawEnded.await(), "快速报错必须补发带 replyId=requestId 的 DisplayEnded，防止 UI 永久卡死")
                }

                timelineJob.cancel()
                displayJob.cancel()

                // 核实库里只有唯一 1 条 user_{requestId}，且会话已恢复空闲
                val timeline = socket.chat.messages.getTimeline(sid)
                val userIds = timeline.messages.filter { it.role == ChatRole.User }.map { it.id }
                assertEquals(listOf("user_$reqId"), userIds)
                assertFalse(socket.agent.presentation.running(sid).first(), "快速报错后会话必须恢复空闲")
            } finally {
                runCatching { router.current.close() }
            }
        }
    }
}
