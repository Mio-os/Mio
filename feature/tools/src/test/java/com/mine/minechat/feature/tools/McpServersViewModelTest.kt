package com.mine.minechat.feature.tools

import com.mine.minechat.core.domain.repository.McpServerRepository
import com.mine.minechat.core.domain.tool.McpConnectionState
import com.mine.minechat.core.domain.tool.McpToolRegistry
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.model.McpServer
import com.mine.minechat.core.model.McpTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * [McpServersViewModel] 契约单测（纯 JVM，服务器仓库与注册表全 fake）——轻量只留守卫 / 联动 / 过滤：
 * toggle 未知 id 零落库、toggle 取列表现值仅翻 enabled、upsert 落库+失效+重连三连、
 * refresh 只试连启用的 server。
 * 脚手架：Main 落 UnconfinedTestDispatcher（viewModelScope 即时执行）；
 * servers 是 WhileSubscribed stateIn——断言前用 backgroundScope 订阅打开上游。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class McpServersViewModelTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeMcpServerRepository : McpServerRepository {
        override val servers = MutableStateFlow<List<McpServer>>(emptyList())
        val upserts = mutableListOf<McpServer>()
        val deletes = mutableListOf<String>()
        override suspend fun getById(id: String): McpServer? = servers.value.firstOrNull { it.id == id }
        override suspend fun upsert(server: McpServer) {
            upserts += server
        }
        override suspend fun delete(id: String) {
            deletes += id
        }
    }

    private class FakeRegistry : McpToolRegistry {
        override val connectionStates = MutableStateFlow<Map<String, McpConnectionState>>(emptyMap())
        val checks = mutableListOf<McpServer>()
        val invalidates = mutableListOf<String>()
        override suspend fun listTools(server: McpServer): List<Tool> = emptyList()
        override fun cachedTools(): List<Tool> = emptyList()
        override fun cachedToolCounts(): Map<String, Int> = emptyMap()
        override suspend fun check(server: McpServer) {
            checks += server
        }
        override fun invalidate(serverId: String) {
            invalidates += serverId
        }
    }

    private fun server(id: String, enabled: Boolean = false) = McpServer(
        id = id,
        name = "name-$id",
        transport = McpTransport.HTTP,
        url = "https://$id",
        command = "cmd-$id",
        args = listOf("-a", "-b"),
        headersJson = """{"h":"$id"}""",
        enabled = enabled,
    )

    /** 打开 WhileSubscribed 订阅（stateIn 无订阅者时 servers.value 停在初值）。 */
    private fun kotlinx.coroutines.test.TestScope.subscribe(vm: McpServersViewModel) {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.servers.toList(mutableListOf()) }
    }

    @Test
    fun `toggle不存在id早退零落库`() = runTest {
        val repo = FakeMcpServerRepository().apply { servers.value = listOf(server("a"), server("b")) }
        val registry = FakeRegistry()
        val vm = McpServersViewModel(repo, registry)
        subscribe(vm)
        vm.toggleServer("ghost", true)
        assertTrue(repo.upserts.isEmpty(), "未知 id 不落库（列表现值是唯一事实源，不凭空造实体）")
    }

    @Test
    fun `toggle取列表现值仅翻enabled其余字段原样`() = runTest {
        val repo = FakeMcpServerRepository().apply { servers.value = listOf(server("a", enabled = true)) }
        val registry = FakeRegistry()
        val vm = McpServersViewModel(repo, registry)
        subscribe(vm)
        vm.toggleServer("a", false)
        assertEquals(
            listOf(server("a", enabled = false)),
            repo.upserts,
            "copy(enabled) 整体落库：url/headers/command/args 等字段原样透传",
        )
        assertEquals(listOf("a"), registry.invalidates, "toggle 走 upsert 通道：落库即失效缓存")
        assertTrue(registry.checks.isEmpty(), "关掉的 server 不触发重连")
    }

    @Test
    fun `upsert落库失效重连三连refresh只试连启用项`() = runTest {
        val repo = FakeMcpServerRepository()
        val registry = FakeRegistry()
        val vm = McpServersViewModel(repo, registry)
        subscribe(vm)
        val target = server("a", enabled = true)
        vm.upsert(target)
        assertEquals(listOf(target), repo.upserts)
        assertEquals(listOf("a"), registry.invalidates, "保存即失效旧会话与缓存")
        assertEquals(listOf(target), registry.checks, "保存启用配置立即重连探测")
        repo.servers.value = listOf(server("a", enabled = true), server("b", enabled = false))
        registry.checks.clear()
        vm.refresh()
        assertEquals(listOf("a"), registry.checks.map { it.id }, "refresh 只试连启用的 server（禁用项不触网）")
    }
}
