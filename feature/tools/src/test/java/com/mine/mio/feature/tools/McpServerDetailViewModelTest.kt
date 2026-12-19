package com.mine.mio.feature.tools

import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.repository.ToolDescriptionRepository
import com.mine.mio.core.domain.repository.ToolSettingsRepository
import com.mine.mio.core.domain.tool.McpConnectionState
import com.mine.mio.core.domain.tool.McpOAuthCoordinator
import com.mine.mio.core.domain.tool.McpOAuthResult
import com.mine.mio.core.domain.tool.McpToolRegistry
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.model.McpPromptInfo
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.McpTransport
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.IOException

// McpServerDetailViewModel 契约单测（纯 JVM，五依赖全 fake）：
// 保存守卫与 URL 校验 / 并发防重入 / 乐观开关失败回滚 / 全异步路径异常收容与 Snackbar 事件。
@OptIn(ExperimentalCoroutinesApi::class)
class McpServerDetailViewModelTest {

    private val mainDispatcher = StandardTestDispatcher()
    private val warnings = mutableListOf<String>()

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
        warnings.clear()
        MineLog.install { level, tag, message, _ ->
            if (level == MineLog.Level.W) warnings += "$tag: $message"
        }
    }

    @AfterEach
    fun tearDown() {
        MineLog.reset()
        Dispatchers.resetMain()
    }

    private class FakeMcpServerRepository : McpServerRepository {
        override val servers = MutableStateFlow<List<McpServer>>(emptyList())
        val stored = mutableMapOf<String, McpServer>()
        val upserts = mutableListOf<McpServer>()
        val deletes = mutableListOf<String>()
        var getByIdError: Throwable? = null
        var upsertGate: CompletableDeferred<Unit>? = null
        var upsertError: Throwable? = null
        var deleteError: Throwable? = null
        override suspend fun getById(id: String): McpServer? {
            getByIdError?.let { throw it }
            return stored[id]
        }
        override suspend fun upsert(server: McpServer) {
            upsertGate?.await()
            upsertError?.let { throw it }
            upserts += server
            stored[server.id] = server
        }
        override suspend fun delete(id: String) {
            deleteError?.let { throw it }
            deletes += id
            stored.remove(id)
        }
    }

    private class FakeRegistry : McpToolRegistry {
        override val connectionStates = MutableStateFlow<Map<String, McpConnectionState>>(emptyMap())
        val listToolsCalls = mutableListOf<McpServer>()
        val invalidates = mutableListOf<String>()
        var listToolsResult: List<Tool> = emptyList()
        var listToolsError: Throwable? = null
        var onListTools: (suspend (McpServer) -> List<Tool>)? = null
        var onListPrompts: (suspend (McpServer) -> List<McpPromptInfo>)? = null
        var invalidateError: Throwable? = null
        override suspend fun listTools(server: McpServer): List<Tool> {
            listToolsCalls += server
            onListTools?.let { return it(server) }
            listToolsError?.let { throw it }
            return listToolsResult
        }
        override suspend fun listPrompts(server: McpServer): List<McpPromptInfo> =
            onListPrompts?.invoke(server) ?: emptyList()
        override fun cachedTools(): List<Tool> = TODO()
        override fun cachedToolCounts(): Map<String, Int> = TODO()
        override suspend fun check(server: McpServer) {
            TODO()
        }
        override fun invalidate(serverId: String) {
            invalidates += serverId
            invalidateError?.let { throw it }
        }
    }

    private class FakeDescriptionRepository : ToolDescriptionRepository {
        override val overrides = MutableStateFlow<Map<String, String>>(emptyMap())
        val setCalls = mutableListOf<Pair<String, String>>()
        var setError: Throwable? = null
        override suspend fun setOverride(toolName: String, description: String) {
            setError?.let { throw it }
            setCalls += toolName to description
        }
    }

    private class FakeToolSettingsRepository : ToolSettingsRepository {
        override val vercelGatewayApiKey = MutableStateFlow("")
        override suspend fun setVercelGatewayApiKey(apiKey: String) = Unit

        override val hanimeCookie = MutableStateFlow("")
        val setHanimeCalls = mutableListOf<String>()
        override suspend fun setHanimeCookie(cookie: String) {
            setHanimeCalls += cookie
        }
        override val mcpLongTaskServerIds = MutableStateFlow<Set<String>>(emptySet())
        val setLongTaskCalls = mutableListOf<Pair<String, Boolean>>()
        var setLongTaskError: Throwable? = null
        override suspend fun setMcpLongTask(serverId: String, enabled: Boolean) {
            setLongTaskError?.let { throw it }
            setLongTaskCalls += serverId to enabled
        }
    }

    private class FakeOAuth : McpOAuthCoordinator {
        override val authorizedServerIds = MutableStateFlow<Set<String>>(emptySet())
        override val results = MutableSharedFlow<McpOAuthResult>()
        val authServers = mutableListOf<McpServer>()
        var clearError: Throwable? = null
        override suspend fun startAuthorization(server: McpServer, wwwAuthenticate: String?): String {
            authServers += server
            return "https://auth.example.com"
        }
        override suspend fun handleCallback(uri: String): Boolean = false
        override suspend fun validAccessToken(serverId: String): String? = null
        override suspend fun refreshAccessToken(serverId: String): String? = null
        override suspend fun clearToken(serverId: String) {
            clearError?.let { throw it }
        }
    }

    private class FakeTool(override val definition: ToolDefinition) : Tool {
        override suspend fun invoke(arguments: JsonObject, call: com.mine.mio.core.domain.tool.ToolCallContext): ToolResultContent = TODO()
    }

    private fun mcpTool(name: String) = FakeTool(
        ToolDefinition(
            name = name,
            description = "desc-$name",
            inputSchema = JsonObject(emptyMap()),
            source = ToolSource.MCP,
            group = "s1",
        ),
    )

    private fun storedServer(
        id: String = "s1",
        name: String = "库内名",
        transport: McpTransport = McpTransport.SSE,
        url: String = "https://old",
        headersJson: String = """{"Authorization":"Bearer k"}""",
        enabled: Boolean = false,
    ) = McpServer(
        id = id,
        name = name,
        transport = transport,
        url = url,
        command = "cmd",
        args = listOf("-x"),
        headersJson = headersJson,
        enabled = enabled,
    )

    private fun vm(
        repo: FakeMcpServerRepository,
        registry: FakeRegistry = FakeRegistry(),
        desc: FakeDescriptionRepository = FakeDescriptionRepository(),
        settings: FakeToolSettingsRepository = FakeToolSettingsRepository(),
        oauth: FakeOAuth = FakeOAuth(),
    ) = McpServerDetailViewModel(repo, registry, desc, settings, oauth)

    private fun kotlinx.coroutines.test.TestScope.collectEvents(vm: McpServerDetailViewModel): MutableList<AppSnackbarNotice> {
        val notices = mutableListOf<AppSnackbarNotice>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { notices += it } }
        return notices
    }

    @Test
    fun `保存守卫空白名不落库合法保存六字段一致`() = runTest(mainDispatcher) {
        val repo = FakeMcpServerRepository().apply { stored["s1"] = storedServer() }
        val registry = FakeRegistry()
        val vm = vm(repo, registry)
        vm.load("s1")
        advanceUntilIdle()
        vm.onNameChange("   ")
        assertFalse(vm.onSave(), "名称空白视为保存失败")
        advanceUntilIdle()
        assertTrue(repo.upserts.isEmpty(), "失败零落库")
        assertTrue(registry.invalidates.isEmpty(), "失败零失效")
        vm.onNameChange("新名")
        vm.onTransportChange(McpTransport.HTTP)
        vm.onUrlChange("https://new")
        val headerId = vm.uiState.value.headers.single().id
        vm.onHeaderKeyChange(headerId, "k")
        vm.onHeaderValueChange(headerId, "v")
        assertTrue(vm.onSave())
        advanceUntilIdle()
        val saved = repo.upserts.single()
        assertEquals(
            McpServer(
                id = "s1",
                name = "新名",
                transport = McpTransport.HTTP,
                url = "https://new",
                command = "cmd",
                args = listOf("-x"),
                headersJson = """{"k":"v"}""",
                enabled = false,
            ),
            saved,
            "全字段与表单一致（enabled/command/args 沿 load 回填值完整保留）",
        )
        assertEquals("cmd", saved.command, "详情页保存不得抹除远端 STDIO command")
        assertEquals(listOf("-x"), saved.args, "详情页保存不得抹除远端 STDIO args")
        assertEquals(listOf("s1"), registry.invalidates, "保存即失效旧会话")
    }

    @Test
    fun `onUrlChange粘贴多行只剥换行保留空格`() = runTest(mainDispatcher) {
        val vm = vm(FakeMcpServerRepository())
        vm.onUrlChange("https://a.com\r\nx y\n")
        assertEquals("https://a.comx y", vm.uiState.value.url, "仅剥 \\n\\r，空格保留（单行语义）")
    }

    @Test
    fun `refreshTools三态成功失败与禁用守卫`() = runTest(mainDispatcher) {
        // 成功 → Connected + 工具
        val repo = FakeMcpServerRepository().apply { stored["s1"] = storedServer(enabled = true) }
        val registry = FakeRegistry().apply { listToolsResult = listOf(mcpTool("mcp_sum")) }
        val vm = vm(repo, registry)
        vm.load("s1")
        advanceUntilIdle()
        assertEquals(McpConnectionState.Connected, vm.connectionState.value)
        assertEquals(listOf("mcp_sum"), vm.tools.value.map { it.definition.name }, "发现成功填充工具清单")
        // 抛错 → Failed + 清空
        registry.listToolsError = RuntimeException("conn refused")
        vm.refreshTools()
        advanceUntilIdle()
        assertEquals(McpConnectionState.Failed, vm.connectionState.value, "拉取失败写 Failed")
        assertTrue(vm.tools.value.isEmpty(), "失败清空工具列表")
        // 禁用 → Idle 且不触网
        val repo2 = FakeMcpServerRepository().apply { stored["s2"] = storedServer(id = "s2", enabled = false) }
        val registry2 = FakeRegistry()
        val vm2 = vm(repo2, registry2)
        vm2.load("s2")
        advanceUntilIdle()
        vm2.refreshTools() // load 时禁用不自发现；手动触发同样被守卫拦下
        advanceUntilIdle()
        assertEquals(McpConnectionState.Idle, vm2.connectionState.value)
        assertTrue(registry2.listToolsCalls.isEmpty(), "禁用 server 不做网络发现")
        assertTrue(vm2.tools.value.isEmpty())
    }

    @Test
    fun `启用开关取库内形态草稿不掺入`() = runTest(mainDispatcher) {
        val repo = FakeMcpServerRepository().apply { stored["s1"] = storedServer(enabled = false) }
        val registry = FakeRegistry().apply { listToolsResult = listOf(mcpTool("mcp_t")) }
        val vm = vm(repo, registry)
        vm.load("s1")
        advanceUntilIdle()
        vm.onNameChange("草稿名") // 未保存的表单草稿
        vm.onUrlChange("https://draft")
        vm.onEnabledChange(true)
        assertTrue(vm.uiState.value.enabled, "开关即时翻转内存态")
        advanceUntilIdle()
        assertEquals(listOf(storedServer(enabled = true)), repo.upserts, "取库内已存形态只翻 enabled，草稿不掺入本次写库")
        assertEquals(listOf("s1"), registry.invalidates)
        assertEquals(listOf("s1"), registry.listToolsCalls.map { it.id }, "启用即重连发现工具")
        assertEquals(McpConnectionState.Connected, vm.connectionState.value)
        vm.onEnabledChange(false)
        advanceUntilIdle()
        assertEquals(listOf(storedServer(enabled = true), storedServer(enabled = false)), repo.upserts, "两次开关各取当时库内形态")
        assertEquals(1, registry.listToolsCalls.size, "禁用不再发现")
        assertTrue(vm.tools.value.isEmpty(), "禁用即清空工具")
        assertEquals(McpConnectionState.Idle, vm.connectionState.value, "禁用复位 Idle")
    }

    @Test
    fun `启用已删除的服务器不会重建记录`() = runTest(mainDispatcher) {
        val repo = FakeMcpServerRepository().apply { stored["s1"] = storedServer() }
        val registry = FakeRegistry()
        val vm = vm(repo, registry)
        vm.load("s1")
        advanceUntilIdle()
        repo.stored.remove("s1")
        vm.onEnabledChange(true)
        advanceUntilIdle()
        assertTrue(repo.upserts.isEmpty())
        assertTrue(registry.invalidates.isEmpty())
        assertTrue(registry.listToolsCalls.isEmpty())
    }

    @Test
    fun `load回填longTask按集合成员判定未命中保持默认`() = runTest(mainDispatcher) {
        val repo = FakeMcpServerRepository().apply {
            stored["s1"] = storedServer(id = "s1")
            stored["s2"] = storedServer(id = "s2")
        }
        val settings = FakeToolSettingsRepository().apply { mcpLongTaskServerIds.value = setOf("s1") }
        val vm = vm(repo, settings = settings)
        vm.load("s1")
        advanceUntilIdle()
        assertTrue(vm.uiState.value.longTask, "longTask 按 mcpLongTaskServerIds 成员判定（s1 在集合）")
        vm.load("s2")
        advanceUntilIdle()
        assertFalse(vm.uiState.value.longTask, "s2 不在集合 → false")
        // 未命中：新 VM 直接 load 幽灵 id → 保持默认初值
        val ghost = vm(FakeMcpServerRepository(), settings = settings)
        ghost.load("ghost")
        advanceUntilIdle()
        assertEquals(McpServerDetailUiState(), ghost.uiState.value, "getById 为 null 早退，uiState 保持默认")
        assertEquals(McpConnectionState.Idle, ghost.connectionState.value)
        assertTrue(ghost.tools.value.isEmpty())
    }

    @Test
    fun `onDelete三连落库失效与清长任务开关`() = runTest(mainDispatcher) {
        val repo = FakeMcpServerRepository().apply { stored["s1"] = storedServer() }
        val registry = FakeRegistry()
        val settings = FakeToolSettingsRepository().apply { mcpLongTaskServerIds.value = setOf("s1") }
        val vm = vm(repo, registry, settings = settings)
        vm.load("s1")
        advanceUntilIdle()
        vm.onDelete()
        advanceUntilIdle()
        assertEquals(listOf("s1"), repo.deletes)
        assertEquals(listOf("s1"), registry.invalidates, "删服务器即失效其会话缓存")
        assertEquals(listOf("s1" to false), settings.setLongTaskCalls, "顺带清掉长时任务开关残留（id 复用不带旧值）")
    }

    @Test
    fun `反例：详情页编辑脏URL与空URL实时或保存期报错并阻断写库`() = runTest(mainDispatcher) {
        val repo = FakeMcpServerRepository().apply { stored["s1"] = storedServer() }
        val registry = FakeRegistry()
        val vm = vm(repo, registry)
        val notices = collectEvents(vm)
        vm.load("s1")
        advanceUntilIdle()

        // 非空非法 URL：实时填充 urlError
        vm.onUrlChange("invalid-url")
        assertEquals(
            "MCP 服务 URL 格式无效：必须是以 http:// 或 https:// 开头的完整地址",
            vm.uiState.value.urlError,
        )
        assertFalse(vm.onSave(), "非法 URL 保存必返 false")
        advanceUntilIdle()
        assertTrue(repo.upserts.isEmpty(), "非法 URL 零落库")
        assertEquals(AppSnackbarType.Error, notices.last().type)

        // 清空 URL：输入期不抢跑，点击保存标红并拒收
        vm.onUrlChange("")
        assertNull(vm.uiState.value.urlError)
        assertFalse(vm.onSave(), "空 URL 保存必返 false")
        assertEquals("请填写 MCP 服务 URL", vm.uiState.value.urlError)
        assertEquals(AppSnackbarType.Error, notices.last().type)
        assertTrue(repo.upserts.isEmpty())

        // 合法 URL：实时清错并允许裁剪保存
        vm.onUrlChange("  https://mcp.example.com/mcp  ")
        assertNull(vm.uiState.value.urlError)
        assertTrue(vm.onSave())
        advanceUntilIdle()
        assertEquals("https://mcp.example.com/mcp", repo.upserts.single().url)
        assertEquals(AppSnackbarNotice("已保存", AppSnackbarType.Success), notices.last())
    }

    @Test
    fun `正反例：onSave并发防重入与后端异常收容不崩溃`() = runTest(mainDispatcher) {
        val gate = CompletableDeferred<Unit>()
        val repo = FakeMcpServerRepository().apply {
            stored["s1"] = storedServer()
            upsertGate = gate
        }
        val registry = FakeRegistry()
        val vm = vm(repo, registry)
        val notices = collectEvents(vm)
        vm.load("s1")
        advanceUntilIdle()

        assertTrue(vm.onSave())
        assertTrue(vm.uiState.value.saving, "在飞期间 saving = true")
        assertFalse(vm.onSave(), "并发二次点击保存必须被防重入守卫拦截")
        gate.complete(Unit)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.saving)
        assertEquals(1, repo.upserts.size)
        assertEquals(AppSnackbarType.Success, notices.last().type)

        // 后端拒收异常：捕获、记录 MineLog.w、复位 saving、回填 urlError、跳过 invalidate
        repo.upsertGate = null
        repo.upsertError = IOException("MCP 服务 URL 不可达")
        registry.invalidates.clear()
        assertTrue(vm.onSave())
        advanceUntilIdle()
        assertFalse(vm.uiState.value.saving)
        assertEquals("MCP 服务 URL 不可达", vm.uiState.value.urlError)
        assertEquals(AppSnackbarType.Error, notices.last().type)
        assertTrue(registry.invalidates.isEmpty(), "落库失败跳过 invalidate")
        assertTrue(warnings.any { it.contains("onSave upsert") })
    }

    @Test
    fun `反例：乐观开关enabled与longTask写入失败自动回滚并弹错`() = runTest(mainDispatcher) {
        val repo = FakeMcpServerRepository().apply {
            stored["s1"] = storedServer(enabled = false)
            upsertError = IOException("network down")
        }
        val settings = FakeToolSettingsRepository().apply {
            setLongTaskError = IOException("settings write failed")
        }
        val vm = vm(repo, settings = settings)
        val notices = collectEvents(vm)
        vm.load("s1")
        advanceUntilIdle()

        vm.onEnabledChange(true)
        assertTrue(vm.uiState.value.enabled, "乐观切换即时反映")
        advanceUntilIdle()
        assertFalse(vm.uiState.value.enabled, "落库失败必须回滚 enabled")
        assertEquals("network down", notices.last().message)
        assertEquals(AppSnackbarType.Error, notices.last().type)

        vm.onLongTaskChange(true)
        assertTrue(vm.uiState.value.longTask)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.longTask, "落库失败必须回滚 longTask")
        assertEquals("settings write failed", notices.last().message)
        assertEquals(AppSnackbarType.Error, notices.last().type)
        assertTrue(warnings.any { it.contains("onEnabledChange") })
        assertTrue(warnings.any { it.contains("onLongTaskChange") })
    }

    @Test
    fun `反例：load_refreshTools_forceRefresh_refreshExtras_onDelete_onClearAuth_onDescription异常全收容`() = runTest(mainDispatcher) {
        val repo = FakeMcpServerRepository().apply { stored["s1"] = storedServer(enabled = true) }
        val registry = FakeRegistry()
        val desc = FakeDescriptionRepository().apply { setError = IOException("desc error") }
        val oauth = FakeOAuth().apply { clearError = IOException("oauth clear failed") }
        val vm = vm(repo, registry, desc = desc, oauth = oauth)
        val notices = collectEvents(vm)

        // load 时 getById 抛错
        repo.getByIdError = IOException("load boom")
        vm.load("s1")
        advanceUntilIdle()
        assertEquals("load boom", notices.last().message)

        // 先正常加载
        repo.getByIdError = null
        vm.load("s1")
        advanceUntilIdle()

        // refreshTools / forceRefreshTools / refreshExtras 中 getById / invalidate 抛错
        repo.getByIdError = IOException("repo unreachable")
        registry.invalidateError = IllegalStateException("invalidate boom")
        vm.forceRefreshTools()
        advanceUntilIdle()
        assertEquals(McpConnectionState.Failed, vm.connectionState.value)
        assertEquals("repo unreachable", vm.serverStatus.value?.errorMessage)

        vm.refreshExtras()
        advanceUntilIdle()
        assertEquals("repo unreachable", vm.extrasError.value)
        assertFalse(vm.extrasLoading.value)

        // onClearAuthClick 抛错
        vm.onClearAuthClick()
        advanceUntilIdle()
        assertEquals("oauth clear failed", vm.uiState.value.oauthError)
        assertEquals(AppSnackbarType.Error, notices.last().type)

        // onDelete 抛错
        repo.deleteError = IOException("delete boom")
        vm.onDelete()
        advanceUntilIdle()
        assertEquals("delete boom", notices.last().message)

        // onDescriptionChange 防抖后抛错
        vm.onDescriptionChange("mcp_tool", "new desc")
        advanceUntilIdle()
        assertEquals("desc error", notices.last().message)
        assertNotNull(warnings.firstOrNull { it.contains("onDescriptionChange") })
    }

    @Test
    fun `正例：远端STDIO服务器load后onSave与onAuthorizeClick完整保留command与args`() = runTest(mainDispatcher) {
        val stdioServer = McpServer(
            id = "stdio-1",
            name = "LocalFS",
            transport = McpTransport.STDIO,
            url = "https://oauth.example.com",
            command = "npx",
            args = listOf("-y", "@modelcontextprotocol/server-filesystem", "/workspace"),
            headersJson = """{"X-Env":"prod"}""",
            enabled = true,
        )
        val repo = FakeMcpServerRepository().apply { stored["stdio-1"] = stdioServer }
        val oauth = FakeOAuth()
        val vm = vm(repo, oauth = oauth)

        vm.load("stdio-1")
        advanceUntilIdle()
        assertEquals("npx", vm.uiState.value.command)
        assertEquals(listOf("-y", "@modelcontextprotocol/server-filesystem", "/workspace"), vm.uiState.value.args)

        vm.onNameChange("LocalFS Updated")
        assertTrue(vm.onSave())
        advanceUntilIdle()
        val saved = repo.upserts.single()
        assertEquals(McpTransport.STDIO, saved.transport)
        assertEquals("npx", saved.command)
        assertEquals(listOf("-y", "@modelcontextprotocol/server-filesystem", "/workspace"), saved.args)

        vm.onAuthorizeClick()
        advanceUntilIdle()
        val authed = oauth.authServers.single()
        assertEquals("npx", authed.command)
        assertEquals(listOf("-y", "@modelcontextprotocol/server-filesystem", "/workspace"), authed.args)
    }

    @Test
    fun `正例：300ms内先后编辑ToolA与ToolB两份工具描述按工具名独立防抖均落盘`() = runTest(mainDispatcher) {
        val repo = FakeMcpServerRepository().apply { stored["s1"] = storedServer() }
        val desc = FakeDescriptionRepository()
        val vm = vm(repo, desc = desc)
        vm.load("s1")
        advanceUntilIdle()

        vm.onDescriptionChange("tool_a", "描述 A")
        advanceTimeBy(100)
        vm.onDescriptionChange("tool_b", "描述 B")
        advanceUntilIdle()

        assertEquals(
            mapOf("tool_a" to "描述 A", "tool_b" to "描述 B"),
            desc.setCalls.toMap(),
            "按 toolName 分键防抖：编辑 Tool B 绝不能取消 Tool A 的写入",
        )
    }

    @Test
    fun `反例：切服务器后旧refreshTools结果不得覆盖当前服务器工具清单`() = runTest(mainDispatcher) {
        val gateA = CompletableDeferred<List<Tool>>()
        val repo = FakeMcpServerRepository().apply {
            stored["s1"] = storedServer(id = "s1", enabled = true)
            stored["s2"] = storedServer(id = "s2", enabled = true)
        }
        val registry = FakeRegistry().apply {
            onListTools = { server ->
                if (server.id == "s1") gateA.await() else listOf(mcpTool("tool_b"))
            }
        }
        val vm = vm(repo, registry)

        vm.load("s1")
        advanceTimeBy(10)
        vm.load("s2")
        advanceUntilIdle()
        gateA.complete(listOf(mcpTool("stale_tool_a")))
        advanceUntilIdle()

        assertEquals("s2", vm.uiState.value.serverId)
        assertEquals(listOf("tool_b"), vm.tools.value.map { it.definition.name })
    }

    @Test
    fun `反例：同服务器并发refreshExtras旧任务finally不得把新任务extrasLoading过早清为false`() = runTest(mainDispatcher) {
        val gate1 = CompletableDeferred<List<McpPromptInfo>>()
        val gate2 = CompletableDeferred<List<McpPromptInfo>>()
        var callCount = 0
        val repo = FakeMcpServerRepository().apply { stored["s1"] = storedServer(id = "s1", enabled = true) }
        val registry = FakeRegistry().apply {
            onListPrompts = {
                callCount++
                if (callCount == 1) gate1.await() else gate2.await()
            }
        }
        val vm = vm(repo, registry)
        vm.load("s1")
        advanceUntilIdle()

        // 第一次 refreshExtras 挂起在 gate1
        vm.refreshExtras()
        runCurrent()
        assertTrue(vm.extrasLoading.value)

        // 第二次 refreshExtras 取消第一次并挂起在 gate2：旧任务的 finally 绝不能清掉 extrasLoading
        vm.refreshExtras()
        runCurrent()
        assertTrue(vm.extrasLoading.value, "新 refreshExtras 仍在途，旧任务 finally 不得把 extrasLoading 写为 false")

        gate2.complete(listOf(McpPromptInfo(name = "prompt-v2")))
        advanceUntilIdle()
        assertFalse(vm.extrasLoading.value)
        assertEquals(listOf("prompt-v2"), vm.prompts.value.map { it.name })
    }

    @Test
    fun `反例：从已启用s1切到已禁用s2清空旧工具与扩展且绝不把extrasLoading卡死在true`() = runTest(mainDispatcher) {
        val gateS1 = CompletableDeferred<List<McpPromptInfo>>()
        val repo = FakeMcpServerRepository().apply {
            stored["s1"] = storedServer(id = "s1", enabled = true)
            stored["s2"] = storedServer(id = "s2", enabled = false)
        }
        val registry = FakeRegistry().apply {
            listToolsResult = listOf(mcpTool("tool_s1"))
            onListPrompts = { gateS1.await() }
        }
        val vm = vm(repo, registry)

        vm.load("s1")
        advanceUntilIdle()
        assertEquals(listOf("tool_s1"), vm.tools.value.map { it.definition.name })
        assertEquals(McpConnectionState.Connected, vm.connectionState.value)

        // s1 正在加载扩展（extrasLoading = true）时切换到已禁用的 s2
        vm.refreshExtras()
        runCurrent()
        assertTrue(vm.extrasLoading.value)

        vm.load("s2")
        advanceUntilIdle()
        assertEquals("s2", vm.uiState.value.serverId)
        assertTrue(vm.tools.value.isEmpty(), "切到禁用 s2 必须清空 s1 的旧工具")
        assertEquals(McpConnectionState.Idle, vm.connectionState.value)
        assertTrue(vm.prompts.value.isEmpty())
        assertFalse(vm.extrasLoading.value, "切到禁用 s2 后 extrasLoading 绝不可卡死在 true")
    }
}
