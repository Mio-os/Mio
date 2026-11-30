package com.mine.mio.server

import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.domain.repository.FlowExecutionRepository
import com.mine.mio.core.domain.repository.FlowRepository
import com.mine.mio.core.domain.repository.KnowledgeBaseRepository
import com.mine.mio.core.domain.repository.KnowledgeIndexRepository
import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.RegexGroupRepository
import com.mine.mio.core.domain.repository.RegexRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionForkRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.SkillRepository
import com.mine.mio.core.domain.repository.StorageStatsRepository
import com.mine.mio.core.domain.repository.UsageStatsRepository
import com.mine.mio.core.domain.repository.WorkEnvFileRepository
import com.mine.mio.core.domain.repository.WorkEnvRepository
import com.mine.mio.core.domain.repository.WorldBookRepository
import com.mine.mio.core.domain.session.AgentCommands
import com.mine.mio.core.domain.session.AgentInteractions
import com.mine.mio.core.domain.session.AgentPresentation
import com.mine.mio.core.domain.session.AgentQueries
import com.mine.mio.core.domain.session.NewChat
import com.mine.mio.core.domain.session.RuntimeTimelineUpdates
import com.mine.mio.core.domain.session.SendChat
import com.mine.mio.core.domain.session.SendChatResult
import com.mine.mio.core.domain.session.SessionLifecycleCommands
import com.mine.mio.core.domain.session.SessionSendCommands
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.DEFAULT_ASSISTANT_ID
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.remote.BackendHandle
import com.mine.mio.core.remote.BackendRouter
import com.mine.mio.core.remote.BackendStatus
import com.mine.mio.core.remote.InMemoryServerNodeStore
import com.mine.mio.core.remote.SwitchableAgentPresentation
import com.mine.mio.core.remote.SwitchableAssistantRepository
import com.mine.mio.core.remote.SwitchableMessageRepository
import com.mine.mio.core.remote.SwitchableModelRepository
import com.mine.mio.core.remote.SwitchableProviderRepository
import com.mine.mio.core.remote.SwitchableRuntimeTimelineUpdates
import com.mine.mio.core.remote.SwitchableSessionRepository
import com.mine.mio.core.remote.SwitchableSessionSendCommands
import com.mine.mio.core.remote.SwitchableWorkEnvFileRepository
import com.mine.mio.core.remote.SwitchableWorkEnvRepository
import com.mine.mio.core.server.api.LOCAL_NODE_ID
import com.mine.mio.core.server.api.ServerNodeProfile
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.io.TempDir
import org.koin.core.Koin

/**
 * 阶段 4 P4 端到端热切换测试：
 * 启动两套完全独立的真实 Mio 节点（Local 节点 + Remote 节点，独立 SQLite/DataStore/工作区目录），
 * 通过同一套 Switchable*Repository 经 BackendRouter 执行 Local -> Remote -> Local 热切换：
 * 验证写入严格隔离（远端写入不污染本机库）、断错/错 token 切换回滚安全、切回本机原数据完好无损。
 */
class BackendRouterHotSwitchTest {

    @Test
    fun `hot switch swaps active data source cleanly without touching local db`(@TempDir tempDir: File) = runBlocking {
        val localDir = File(tempDir, "local-node")
        val remoteDir = File(tempDir, "remote-node")
        val cacheDir = File(tempDir, "client-cache")

        val localServer = HeadlessMioServer.start(
            ServerLaunchOptions(localDir, host = "127.0.0.1", port = 0, explicitToken = "local-tok", explicitName = "PhoneLocal"),
        )
        val remoteServer = HeadlessMioServer.start(
            ServerLaunchOptions(remoteDir, host = "127.0.0.1", port = 0, explicitToken = "remote-tok", explicitName = "CloudServer"),
        )
        try {
            val localHandle = backendHandleFrom(localServer.koin, LOCAL_NODE_ID)
            val nodeStore = InMemoryServerNodeStore()
            val router = BackendRouter(localHandle, nodeStore, cacheDir)

            val providers = SwitchableProviderRepository(router)
            val sessions = SwitchableSessionRepository(router)
            val messages = SwitchableMessageRepository(router)
            val workEnvs = SwitchableWorkEnvRepository(router)
            val workEnvFiles = SwitchableWorkEnvFileRepository(router)

            // 1. Write data on Local node
            providers.upsert(Provider(id = "p-local-only", name = "LocalProvider", type = ProviderType.OpenAI, apiKey = "sk-local"))
            sessions.upsert(ChatSession(id = "s-local", title = "Local Chat", assistantId = "a1"))
            messages.appendUser("s-local", "m-local-1", listOf(ChatMessagePart.Text("Only on phone")), null)
            assertEquals("LocalProvider", providers.getById("p-local-only")?.name)

            // 2. Wrong token must fail cleanly and stay on Local
            val badProfile = ServerNodeProfile(
                id = "cloud-1",
                name = "Cloud",
                baseUrl = "http://127.0.0.1:${remoteServer.actualPort()}",
                token = "wrong-token",
            )
            assertTrue(router.switchToRemote(badProfile).isFailure)
            assertEquals(BackendStatus.LOCAL, router.state.value.status)
            assertEquals("LocalProvider", providers.getById("p-local-only")?.name)

            // 3. Switch to Remote with valid token
            val remoteProfile = badProfile.copy(token = "remote-tok")
            val switched = router.switchToRemote(remoteProfile)
            assertTrue(switched.isSuccess, "Expected remote switch to succeed: ${switched.exceptionOrNull()}")
            assertEquals(BackendStatus.CONNECTED, router.state.value.status)
            assertEquals("CloudServer", router.state.value.remoteInfo?.name)

            // Local-only data is NOT visible on Remote!
            assertNull(providers.getById("p-local-only"))
            assertNull(sessions.getById("s-local"))

            // Write data while connected to Remote -> lands ONLY in remote DB & remote WorkEnv
            providers.upsert(Provider(id = "p-remote-only", name = "CloudProvider", type = ProviderType.Claude, apiKey = "sk-cloud"))
            sessions.upsert(ChatSession(id = "s-remote", title = "Cloud Chat", assistantId = "a1"))
            messages.appendUser("s-remote", "m-remote-1", listOf(ChatMessagePart.Text("Only in cloud")), null)
            val remoteEnv = workEnvs.create("CloudBox")
            assertTrue(workEnvFiles.writeText(remoteEnv.id, "cloud.txt", "from remote"))
            assertEquals("from remote", workEnvFiles.readText(remoteEnv.id, "cloud.txt")?.text)

            val remoteProviderList = providers.providers.first()
            assertTrue(remoteProviderList.any { it.id == "p-remote-only" })
            assertFalse(remoteProviderList.any { it.id == "p-local-only" })

            // 4. Hot-switch back to Local -> Local data 100% intact, zero cloud data leaked into Local!
            val back = router.switchToLocal()
            assertTrue(back.isSuccess)
            assertEquals(BackendStatus.LOCAL, router.state.value.status)
            assertEquals("LocalProvider", providers.getById("p-local-only")?.name)
            assertNull(providers.getById("p-remote-only"))
            assertEquals("Local Chat", sessions.getById("s-local")?.title)
            assertNull(sessions.getById("s-remote"))
            assertEquals(
                listOf("Only on phone"),
                messages.getTimeline("s-local").messages.flatMap { it.parts }.filterIsInstance<ChatMessagePart.Text>().map { it.content },
            )
            // Verify Remote DB STILL has its own data intact
            assertEquals("CloudProvider", remoteServer.koin.get<ProviderRepository>().getById("p-remote-only")?.name)
        } finally {
            localServer.close()
            remoteServer.close()
        }
    }

    @Test
    fun `remote presentation running and live never block combine on idle or streaming turns`(@TempDir tempDir: File) = runBlocking {
        // 模拟慢速分块流式 OpenAI 服务，验证手机端 SSE 能实时切换 generating=true 并逐块收到 DisplayParts
        val mockLlm = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        mockLlm.createContext("/v1/chat/completions") { exchange ->
            exchange.requestBody.readBytes()
            exchange.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.use { out ->
                fun push(chunk: String) {
                    out.write(chunk.toByteArray(Charsets.UTF_8))
                    out.flush()
                }
                push("data: {\"id\":\"c1\",\"choices\":[{\"index\":0,\"delta\":{\"role\":\"assistant\",\"content\":\"Hello \"},\"finish_reason\":null}]}\n\n")
                Thread.sleep(250)
                push("data: {\"id\":\"c1\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"Cloud!\"},\"finish_reason\":null}]}\n\n")
                Thread.sleep(150)
                push("data: {\"id\":\"c1\",\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n")
                push("data: [DONE]\n\n")
            }
        }
        mockLlm.start()

        val localServer = HeadlessMioServer.start(
            ServerLaunchOptions(File(tempDir, "local"), host = "127.0.0.1", port = 0, explicitToken = "l-tok", explicitName = "Local"),
        )
        val remoteServer = HeadlessMioServer.start(
            ServerLaunchOptions(File(tempDir, "remote"), host = "127.0.0.1", port = 0, explicitToken = "r-tok", explicitName = "Remote"),
        )
        try {
            val router = BackendRouter(
                localBackend = backendHandleFrom(localServer.koin, LOCAL_NODE_ID),
                nodeStore = InMemoryServerNodeStore(),
                cacheRoot = File(tempDir, "cache"),
            )
            val providers = SwitchableProviderRepository(router)
            val models = SwitchableModelRepository(router)
            val assistants = SwitchableAssistantRepository(router)
            val sendCommands = SwitchableSessionSendCommands(router)
            val presentation = SwitchableAgentPresentation(router)
            val timelineUpdates = SwitchableRuntimeTimelineUpdates(router)

            assertTrue(
                router.switchToRemote(
                    ServerNodeProfile(
                        id = "remote-stream",
                        name = "Remote",
                        baseUrl = "http://127.0.0.1:${remoteServer.actualPort()}",
                        token = "r-tok",
                    ),
                ).isSuccess,
            )

            providers.upsert(
                Provider(
                    id = "p-mock",
                    name = "Mock",
                    type = ProviderType.OpenAI,
                    baseUrl = "http://127.0.0.1:${mockLlm.address.port}/v1",
                    apiKey = "sk-test",
                    path = "/chat/completions",
                ),
            )
            models.upsert(ModelInfo(id = "m-mock", name = "mock-gpt", wireId = "mock-gpt", providerId = "p-mock", type = ModelType.CHAT))
            assistants.upsert(Assistant(id = DEFAULT_ASSISTANT_ID, name = "Stream Bot", avatar = "", modelId = "m-mock"))
            val created = sendCommands.create(NewChat(assistantId = DEFAULT_ASSISTANT_ID, modelId = "m-mock"))

            // 1. 空闲会话上 combine(running, live) 必须在 1s 内立即产出 (false, null)，绝不能被 mapNotNull 卡死
            val initialPair = withTimeout(1_000) {
                combine(presentation.running(created.id), presentation.live(created.id)) { r, l -> r to l }.first()
            }
            assertEquals(false, initialPair.first)
            assertNull(initialPair.second)

            // 2. 发起真实流式对话：验证 running 切为 true、流式分块实时送达、完成后切回 false 与 null
            val runningStates = CopyOnWriteArrayList<Boolean>()
            val liveNonNullSeen = CopyOnWriteArrayList<Boolean>()
            val streamedTexts = CopyOnWriteArrayList<String>()
            val failedErrors = CopyOnWriteArrayList<String>()
            val timelineSessions = CopyOnWriteArrayList<String>()

            val runningJob = launch(Dispatchers.Default) {
                presentation.running(created.id).collect { runningStates += it }
            }
            val liveJob = launch(Dispatchers.Default) {
                presentation.live(created.id).collect { liveNonNullSeen += (it != null) }
            }
            val eventsJob = launch(Dispatchers.Default) {
                presentation.events.collect { ev ->
                    if (ev is com.mine.mio.core.domain.session.AgentDisplayEvent.Parts && ev.sessionId == created.id) {
                        val txt = ev.parts.filterIsInstance<ChatMessagePart.Text>().joinToString("") { it.content }
                        if (txt.isNotEmpty()) streamedTexts += txt
                    }
                    if (ev is com.mine.mio.core.domain.session.AgentDisplayEvent.Failed && ev.sessionId == created.id) {
                        failedErrors += ev.message
                    }
                }
            }
            val timelineJob = launch(Dispatchers.Default) {
                timelineUpdates.updates.collect { timelineSessions += it.sessionId }
            }
            delay(150)

            val accepted = sendCommands.send(
                SendChat(
                    sessionId = created.id,
                    newChat = NewChat(assistantId = DEFAULT_ASSISTANT_ID, modelId = "m-mock"),
                    parts = listOf(ChatMessagePart.Text("hi")),
                    requestId = "req-stream-1",
                ),
            )
            assertTrue(accepted is SendChatResult.Accepted)

            // 等待流式完成并回到空闲态
            try {
                withTimeout(5_000) {
                    while (!streamedTexts.any { it.contains("Hello Cloud!") } || runningStates.lastOrNull() != false || timelineSessions.isEmpty()) {
                        delay(50)
                    }
                }
            } catch (t: Throwable) {
                val runs = router.current.agentQueries.runs()
                val tl = router.current.messages.getTimeline(created.id).messages
                throw AssertionError(
                    "Streaming timeout! runningStates=$runningStates liveNonNull=$liveNonNullSeen " +
                        "streamedTexts=$streamedTexts failedErrors=$failedErrors timelineSessions=$timelineSessions runs=$runs msgs=$tl",
                    t,
                )
            }
            runningJob.cancel()
            liveJob.cancel()
            eventsJob.cancel()
            timelineJob.cancel()

            assertTrue(runningStates.contains(true), "Expected running=true during streaming, saw $runningStates")
            assertEquals(false, runningStates.last(), "Expected running to return to false, saw $runningStates")
            assertTrue(liveNonNullSeen.contains(true), "Expected non-null AgentLiveView during streaming, saw $liveNonNullSeen")
            assertTrue(streamedTexts.any { it.contains("Hello") }, "Expected streamed parts, saw $streamedTexts")
            assertTrue(timelineSessions.contains(created.id), "Expected RuntimeTimelineUpdate for session")
        } finally {
            localServer.close()
            remoteServer.close()
            mockLlm.stop(0)
        }
    }

    private fun backendHandleFrom(koin: Koin, nodeId: String) = BackendHandle(
        nodeId = nodeId,
        isRemote = false,
        providers = koin.get<ProviderRepository>(),
        models = koin.get<ModelRepository>(),
        assistants = koin.get<AssistantRepository>(),
        sessions = koin.get<SessionRepository>(),
        messages = koin.get<MessageRepository>(),
        config = koin.get<ConfigRepository>(),
        selection = koin.get<SelectionStore>(),
        sessionFork = koin.get<SessionForkRepository>(),
        sessionSend = koin.get<SessionSendCommands>(),
        sessionLifecycle = koin.get<SessionLifecycleCommands>(),
        agentCommands = koin.get<AgentCommands>(),
        agentQueries = koin.get<AgentQueries>(),
        agentInteractions = koin.get<AgentInteractions>(),
        agentPresentation = koin.get<AgentPresentation>(),
        timelineUpdates = koin.get<RuntimeTimelineUpdates>(),
        sessionPermissions = koin.get(),
        todos = koin.get(),
        workEnvs = koin.get<WorkEnvRepository>(),
        workEnvFiles = koin.get<WorkEnvFileRepository>(),
        knowledgeBases = koin.get<KnowledgeBaseRepository>(),
        knowledgeIndex = koin.get<KnowledgeIndexRepository>(),
        memory = koin.get<MemoryRepository>(),
        presets = koin.get<PresetRepository>(),
        worldBooks = koin.get<WorldBookRepository>(),
        regexes = koin.get<RegexRepository>(),
        regexGroups = koin.get<RegexGroupRepository>(),
        skills = koin.get<SkillRepository>(),
        mcpServers = koin.get<McpServerRepository>(),
        flows = koin.get<FlowRepository>(),
        flowExecutions = koin.get<FlowExecutionRepository>(),
        automations = koin.get<AutomationRepository>(),
        manualAutomation = koin.get(),
        automationResultNotices = koin.get(),
        media = koin.get<MediaRepository>(),
        usageStats = koin.get<UsageStatsRepository>(),
        storageStats = koin.get<StorageStatsRepository>(),
        remoteModels = koin.get(),
        chatStream = koin.get(),
        linuxEnv = koin.get(),
        dataBackup = koin.get(),
        storageCleaner = koin.get(),
        attachments = koin.get(),
        nodeFiles = koin.get(),
        toolSettings = koin.get(),
        toolDescriptions = koin.get(),
        webSearchSettings = koin.get(),
        webSearch = koin.get(),
        networkLogs = koin.get(),
        sessionLogs = koin.get(),
        plugins = koin.get(),
        pluginRuntimeStatus = koin.get(),
        voiceProfiles = koin.get(),
        asr = koin.get(),
        tts = koin.get(),
        geminiVoices = koin.get(),
        advancedImageProfiles = koin.get(),
        videoProfiles = koin.get(),
        imageGeneration = koin.get(),
        advancedImageGeneration = koin.get(),
        comfyDefinitions = koin.get(),
        comfyProfileTest = koin.get(),
        comfyImageJobs = koin.get(),
        videoGeneration = koin.get(),
    )
}
