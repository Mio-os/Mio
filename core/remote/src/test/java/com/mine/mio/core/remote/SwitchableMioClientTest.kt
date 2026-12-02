package com.mine.mio.core.remote

import com.mine.mio.core.domain.repository.ChatStreamRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.tool.BackgroundJobCenter
import com.mine.mio.core.domain.tool.BackgroundJobSnapshot
import com.mine.mio.core.domain.tool.JobKind
import com.mine.mio.core.domain.tool.McpOAuthCoordinator
import com.mine.mio.core.domain.tool.McpOAuthResult
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.server.api.LOCAL_NODE_ID
import java.io.File
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * `SwitchablePortFactory` 与 `SwitchableMioClient` 单总插座核心契约回归测试：
 * 覆盖 suspend 转发、真实异常解包、接口默认方法、Flow 热切重订、StateFlow 同步值与热切、
 * SharedFlow 转发、一次性流（ChatStream）不重订、以及 Object 方法零触发 localClientLazy。
 */
class SwitchableMioClientTest {

    @Test
    fun `suspend calls, exception unwrapping, default methods, and Object methods work cleanly`(@TempDir dir: File) = runBlocking {
        val localTouched = AtomicInteger(0)
        val localProviders = fakeProviders(listOf(Provider(id = "p-1", name = "Local", type = ProviderType.OpenAI)))
        val failingToolCatalog = object : ToolCatalog {
            override fun all(): List<Tool> = throw IllegalStateException("boom-from-target")
            override fun findByName(name: String): Tool? = null
            override suspend fun refreshMCP(serverIds: List<String>) = Unit
        }
        val router = BackendRouter(
            localClientLazy = lazy {
                localTouched.incrementAndGet()
                stubMioClient(
                    nodeId = LOCAL_NODE_ID,
                    providers = localProviders,
                    toolCatalog = failingToolCatalog,
                )
            },
            nodeStore = InMemoryServerNodeStore(),
            cacheRoot = dir,
        )

        val socket = router.socket
        // Object 方法（toString/hashCode/equals）绝不触发 localClientLazy
        assertTrue(socket.chat.providers.toString().contains("ProviderRepository"))
        assertEquals(socket.chat.providers, socket.chat.providers)
        assertFalse(socket.chat.providers == socket.chat.models)
        assertEquals(0, localTouched.get())

        // 零参 Flow 属性返回缓存的同一实例
        assertSame(socket.chat.providers.providers, socket.chat.providers.providers)
        assertEquals(0, localTouched.get())

        // 首次业务调用触发 localClientLazy，并正确透传 suspend 方法
        assertEquals("Local", socket.chat.providers.getById("p-1")?.name)
        assertEquals(1, localTouched.get())

        // 真实业务异常原样解包抛出（不包在 InvocationTargetException 里），且接口默认方法（currentTools -> all）原生可用
        val ex = assertThrows(IllegalStateException::class.java) {
            runBlocking { socket.tools.toolCatalog.currentTools() }
        }
        assertEquals("boom-from-target", ex.message)
    }

    @Test
    fun `StateFlow and SharedFlow proxies keep synchronous value and zero-scope reactivity`(@TempDir dir: File) = runBlocking {
        val jobsState = MutableStateFlow(
            listOf(BackgroundJobSnapshot(id = "j1", command = "ls", state = "running", startedAt = 1L, kind = JobKind.SHELL)),
        )
        val oauthIds = MutableStateFlow(setOf("srv-1"))
        val oauthResults = MutableSharedFlow<McpOAuthResult>(extraBufferCapacity = 4)
        val streamInvocations = AtomicInteger(0)

        val router = BackendRouter(
            localClient = stubMioClient(
                nodeId = LOCAL_NODE_ID,
                backgroundJobs = object : BackgroundJobCenter {
                    override val jobs: StateFlow<List<BackgroundJobSnapshot>> = jobsState
                    override suspend fun readOutput(id: String) = "out-$id"
                    override fun cancel(id: String) = Unit
                },
                mcpOAuth = object : McpOAuthCoordinator {
                    override val authorizedServerIds: StateFlow<Set<String>> = oauthIds
                    override val results: SharedFlow<McpOAuthResult> = oauthResults
                    override suspend fun startAuthorization(server: McpServer, wwwAuthenticate: String?) = ""
                    override suspend fun handleCallback(uri: String) = true
                    override suspend fun validAccessToken(serverId: String): String? = null
                    override suspend fun refreshAccessToken(serverId: String): String? = null
                    override suspend fun clearToken(serverId: String) = Unit
                },
                chatStream = object : ChatStreamRepository {
                    override fun stream(request: ChatStreamRequest): Flow<ChatStreamEvent> = flow {
                        streamInvocations.incrementAndGet()
                        emit(ChatStreamEvent.TextDelta("hi"))
                        emit(ChatStreamEvent.Done())
                    }
                },
            ),
            nodeStore = InMemoryServerNodeStore(),
            cacheRoot = dir,
        )

        val socket = router.socket
        // StateFlow 零协程域同步读当前值 + 响应变更
        assertEquals("j1", socket.agent.backgroundJobs.jobs.value.single().id)
        jobsState.value = emptyList()
        assertTrue(socket.agent.backgroundJobs.jobs.value.isEmpty())
        assertEquals("out-j1", socket.agent.backgroundJobs.readOutput("j1"))
        assertSame(socket.agent.backgroundJobs.jobs, socket.agent.backgroundJobs.jobs)

        // SharedFlow 透传事件
        assertEquals(setOf("srv-1"), socket.tools.mcpOAuth.authorizedServerIds.value)
        val received = mutableListOf<McpOAuthResult>()
        val collectJob = launch {
            socket.tools.mcpOAuth.results.collect { received += it }
        }
        delay(50)
        oauthResults.emit(McpOAuthResult.Success(serverId = "srv-1"))
        withTimeout(2_000) {
            while (received.isEmpty()) delay(20)
        }
        collectJob.cancel()
        assertEquals("srv-1", received.single().serverId)

        // 一次性请求流（ChatStreamRepository.stream）直通当前节点、只执行一次
        val events = socket.system.chatStream.stream(
            ChatStreamRequest(
                provider = Provider(id = "p", name = "P", type = ProviderType.OpenAI),
                modelId = "m",
                messages = emptyList(),
            ),
        ).toList()
        assertEquals(2, events.size)
        assertEquals(1, streamInvocations.get())
    }

    private fun fakeProviders(items: List<Provider>): ProviderRepository {
        val state = MutableStateFlow(items)
        return object : ProviderRepository {
            override val providers: Flow<List<Provider>> = state
            override suspend fun getById(id: String) = state.value.firstOrNull { it.id == id }
            override suspend fun upsert(provider: Provider) = Unit
            override suspend fun delete(id: String) = Unit
            override suspend fun reorder(orderedIds: List<String>) = Unit
        }
    }

    private fun stubMioClient(
        nodeId: String,
        providers: ProviderRepository = stubPort(),
        toolCatalog: ToolCatalog = stubPort(),
        backgroundJobs: BackgroundJobCenter = stubPort(),
        mcpOAuth: McpOAuthCoordinator = stubPort(),
        chatStream: ChatStreamRepository = stubPort(),
    ): MioClient = DirectMioClient(
        nodeId = nodeId,
        isRemote = false,
        chat = MioChatPorts(
            providers = providers,
            models = stubPort(),
            assistants = stubPort(),
            sessions = stubPort(),
            messages = stubPort(),
            config = stubPort(),
            selection = stubPort(),
            sessionFork = stubPort(),
            sessionSend = stubPort(),
            sessionLifecycle = stubPort(),
        ),
        agent = MioAgentPorts(
            commands = stubPort(),
            queries = stubPort(),
            interactions = stubPort(),
            presentation = stubPort(),
            timelineUpdates = stubPort(),
            permissions = stubPort(),
            todos = stubPort(),
            sessionLogs = stubPort(),
            backgroundJobs = backgroundJobs,
        ),
        assets = MioAssetPorts(
            workEnvs = stubPort(),
            workEnvFiles = stubPort(),
            knowledgeBases = stubPort(),
            knowledgeIndex = stubPort(),
            memory = stubPort(),
            presets = stubPort(),
            worldBooks = stubPort(),
            regexes = stubPort(),
            regexGroups = stubPort(),
            skills = stubPort(),
            attachments = stubPort(),
            nodeFiles = stubPort(),
        ),
        automation = MioAutomationPorts(
            flows = stubPort(),
            flowExecutions = stubPort(),
            automations = stubPort(),
            manualAutomation = stubPort(),
            resultNotices = stubPort(),
        ),
        tools = MioToolPorts(
            mcpServers = stubPort(),
            toolSettings = stubPort(),
            toolDescriptions = stubPort(),
            webSearchSettings = stubPort(),
            webSearch = stubPort(),
            toolCatalog = toolCatalog,
            vercelGateway = stubPort(),
            mcpToolRegistry = stubPort(),
            mcpOAuth = mcpOAuth,
            permissionEnvironments = stubPort(),
            workspaceSources = stubPort(),
            plugins = stubPort(),
            pluginRuntimeStatus = stubPort(),
            linuxEnv = stubPort(),
        ),
        media = MioMediaPorts(
            library = stubPort(),
            voiceProfiles = stubPort(),
            asr = stubPort(),
            tts = stubPort(),
            geminiVoices = stubPort(),
            advancedImageProfiles = stubPort(),
            videoProfiles = stubPort(),
            imageGeneration = stubPort(),
            advancedImageGeneration = stubPort(),
            comfyDefinitions = stubPort(),
            comfyProfileTest = stubPort(),
            comfyImageJobs = stubPort(),
            videoGeneration = stubPort(),
        ),
        system = MioSystemPorts(
            userProfile = stubPort(),
            usageStats = stubPort(),
            storageStats = stubPort(),
            remoteModels = stubPort(),
            chatStream = chatStream,
            dataBackup = stubPort(),
            storageCleaner = stubPort(),
            networkLogs = stubPort(),
        ),
    )

    private inline fun <reified T : Any> stubPort(): T = Proxy.newProxyInstance(
        T::class.java.classLoader,
        arrayOf(T::class.java),
    ) { proxy, method, args ->
        when (method.name) {
            "toString" -> "Stub(${T::class.java.simpleName})"
            "hashCode" -> System.identityHashCode(proxy)
            "equals" -> proxy === args?.firstOrNull()
            else -> error("unexpected call: ${T::class.java.simpleName}.${method.name}")
        }
    } as T
}
