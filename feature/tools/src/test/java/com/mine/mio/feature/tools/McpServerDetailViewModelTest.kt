package com.mine.mio.feature.tools

import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.repository.ToolDescriptionRepository
import com.mine.mio.core.domain.repository.ToolSettingsRepository
import com.mine.mio.core.domain.tool.McpConnectionState
import com.mine.mio.core.domain.tool.McpToolRegistry
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.McpTransport
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

// McpServerDetailViewModel 契约单测（纯 JVM，四依赖全 fake）：
// 保存守卫与六字段落库 / url 单行清洗 / refreshTools 三态 / 启用开关草稿隔离 / 删除三连。
// 脚手架：Main 落 StandardTestDispatcher 虚拟时钟，advanceUntilIdle 统一冲刷。
@OptIn(ExperimentalCoroutinesApi::class)
class McpServerDetailViewModelTest {

    private val mainDispatcher = StandardTestDispatcher()

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeMcpServerRepository : McpServerRepository {
        override val servers = MutableStateFlow<List<McpServer>>(emptyList())
        val stored = mutableMapOf<String, McpServer>()
        val upserts = mutableListOf<McpServer>()
        val deletes = mutableListOf<String>()
        override suspend fun getById(id: String): McpServer? = stored[id]
        override suspend fun upsert(server: McpServer) {
            upserts += server
            stored[server.id] = server
        }
        override suspend fun delete(id: String) {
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
        override suspend fun listTools(server: McpServer): List<Tool> {
            listToolsCalls += server
            listToolsError?.let { throw it }
            return listToolsResult
        }
        override fun cachedTools(): List<Tool> = TODO()
        override fun cachedToolCounts(): Map<String, Int> = TODO()
        override suspend fun check(server: McpServer) {
            TODO()
        }
        override fun invalidate(serverId: String) {
            invalidates += serverId
        }
    }

    private class FakeDescriptionRepository : ToolDescriptionRepository {
        override val overrides = MutableStateFlow<Map<String, String>>(emptyMap())
        val setCalls = mutableListOf<Pair<String, String>>()
        override suspend fun setOverride(toolName: String, description: String) {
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
        override suspend fun setMcpLongTask(serverId: String, enabled: Boolean) {
            setLongTaskCalls += serverId to enabled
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
        settings: FakeToolSettingsRepository = FakeToolSettingsRepository(),
    ) = McpServerDetailViewModel(repo, registry, FakeDescriptionRepository(), settings)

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
                headersJson = """{"k":"v"}""",
                enabled = false,
            ),
            saved,
            "六字段与表单一致（enabled 沿 load 回填值）",
        )
        assertEquals("", saved.command, "详情页不编辑 command/args，保存回落默认空")
        assertTrue(saved.args.isEmpty())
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
        val vm = vm(repo, registry, settings)
        vm.load("s1")
        advanceUntilIdle()
        vm.onDelete()
        advanceUntilIdle()
        assertEquals(listOf("s1"), repo.deletes)
        assertEquals(listOf("s1"), registry.invalidates, "删服务器即失效其会话缓存")
        assertEquals(listOf("s1" to false), settings.setLongTaskCalls, "顺带清掉长时任务开关残留（id 复用不带旧值）")
    }
}
