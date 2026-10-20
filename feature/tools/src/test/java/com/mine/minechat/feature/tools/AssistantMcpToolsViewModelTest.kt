package com.mine.minechat.feature.tools

import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.McpServerRepository
import com.mine.minechat.core.domain.tool.McpConnectionState
import com.mine.minechat.core.domain.tool.McpToolRegistry
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.McpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * [AssistantMcpToolsViewModel] 契约单测（纯 JVM，助手仓库 / 服务器仓库 / 注册表全 fake）：
 * load 前开关是 no-op、开启写入 enabledMcpTools 并落库、重复开启 distinct 去重、
 * 关闭移除 / 关不存在的 id 列表不变。
 * 脚手架：Main 落 UnconfinedTestDispatcher（viewModelScope 即时执行，load 后立即可断言）；
 * servers 是 WhileSubscribed stateIn——断言前用 backgroundScope 订阅打开上游。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AssistantMcpToolsViewModelTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeAssistantRepository : AssistantRepository {
        override val assistants: Flow<List<Assistant>> = MutableStateFlow(emptyList())
        val stored = mutableMapOf<String, Assistant>()
        val upserts = mutableListOf<Assistant>()
        override fun assistantsSnapshot(): List<Assistant> = TODO()
        override suspend fun assistantsNow(): List<Assistant> = TODO()
        override suspend fun getById(id: String): Assistant? = stored[id]
        override suspend fun upsert(assistant: Assistant) {
            upserts += assistant
            stored[assistant.id] = assistant
        }
        override suspend fun delete(id: String) {
            TODO()
        }
        override suspend fun copy(id: String): Assistant? = TODO()
    }

    private class FakeMcpServerRepository : McpServerRepository {
        override val servers = MutableStateFlow<List<McpServer>>(emptyList())
        override suspend fun getById(id: String): McpServer? = TODO()
        override suspend fun upsert(server: McpServer) {
            TODO()
        }
        override suspend fun delete(id: String) {
            TODO()
        }
    }

    private class FakeRegistry : McpToolRegistry {
        override val connectionStates = MutableStateFlow<Map<String, McpConnectionState>>(emptyMap())
        override suspend fun listTools(server: McpServer): List<Tool> = TODO()
        override fun cachedTools(): List<Tool> = TODO()
        override fun cachedToolCounts(): Map<String, Int> = TODO()
        override suspend fun check(server: McpServer) {
            TODO()
        }
        override fun invalidate(serverId: String) {
            TODO()
        }
    }

    private fun assistant(id: String = "a1", enabledMcpTools: List<String> = emptyList()) = Assistant(
        id = id,
        name = "助手-$id",
        avatar = "",
        systemPrompt = "",
        modelId = "m1",
        enabledMcpTools = enabledMcpTools,
    )

    /** 打开 WhileSubscribed 订阅（stateIn 无订阅者时 servers.value 停在初值）。 */
    private fun kotlinx.coroutines.test.TestScope.subscribe(vm: AssistantMcpToolsViewModel) {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.servers.toList(mutableListOf()) }
    }

    @Test
    fun `load前toggle是no-op零落库`() = runTest {
        val repo = FakeAssistantRepository()
        val vm = AssistantMcpToolsViewModel(repo, FakeMcpServerRepository(), FakeRegistry())
        subscribe(vm)
        vm.onToggleServer("s1", true)
        assertTrue(repo.upserts.isEmpty(), "助手未载入：null 守卫拦下全部写路径")
        assertNull(vm.assistant.value)
    }

    @Test
    fun `load后开启勾选写入列表并落库`() = runTest {
        val repo = FakeAssistantRepository().apply { stored["a1"] = assistant() }
        val vm = AssistantMcpToolsViewModel(repo, FakeMcpServerRepository(), FakeRegistry())
        subscribe(vm)
        vm.load("a1")
        vm.onToggleServer("s1", true)
        assertEquals(listOf("s1"), vm.assistant.value?.enabledMcpTools, "勾选 = 该 server 全部工具可用（server 级）")
        assertEquals(listOf(assistant(enabledMcpTools = listOf("s1"))), repo.upserts)
    }

    @Test
    fun `已含再开启distinct只留一个`() = runTest {
        val repo = FakeAssistantRepository().apply { stored["a1"] = assistant(enabledMcpTools = listOf("s1")) }
        val vm = AssistantMcpToolsViewModel(repo, FakeMcpServerRepository(), FakeRegistry())
        subscribe(vm)
        vm.load("a1")
        vm.onToggleServer("s1", true)
        assertEquals(listOf("s1"), vm.assistant.value?.enabledMcpTools, "重复开启不叠行")
        assertEquals(listOf("s1"), repo.upserts.single().enabledMcpTools)
    }

    @Test
    fun `关闭移除勾选关不存在id列表不变`() = runTest {
        val repo = FakeAssistantRepository().apply { stored["a1"] = assistant(enabledMcpTools = listOf("s1", "s2")) }
        val vm = AssistantMcpToolsViewModel(repo, FakeMcpServerRepository(), FakeRegistry())
        subscribe(vm)
        vm.load("a1")
        vm.onToggleServer("s2", false)
        assertEquals(listOf("s1"), vm.assistant.value?.enabledMcpTools, "关闭即移除该 server")
        assertEquals(listOf("s1"), repo.upserts.single().enabledMcpTools)
        vm.onToggleServer("ghost", false)
        assertEquals(listOf("s1"), vm.assistant.value?.enabledMcpTools, "关不存在的 id：列表不变（不报错不变形）")
    }
}
