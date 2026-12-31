package com.mine.mio.feature.tools

import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.tool.McpConnectionState
import com.mine.mio.core.domain.tool.McpOAuthCoordinator
import com.mine.mio.core.domain.tool.McpOAuthResult
import com.mine.mio.core.domain.tool.McpToolRegistry
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.McpTransport
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.IOException

// McpServersViewModel 契约单测（纯 JVM，仓库与注册表全 fake）：守卫 / 联动 / 过滤 / 脏 URL 拦截 / 异常收容。
// 脚手架：Main 落 UnconfinedTestDispatcher；servers 为 WhileSubscribed stateIn，断言前订阅。
@OptIn(ExperimentalCoroutinesApi::class)
class McpServersViewModelTest {

    private val warnings = mutableListOf<String>()

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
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
        val upserts = mutableListOf<McpServer>()
        val deletes = mutableListOf<String>()
        var upsertGate: CompletableDeferred<Unit>? = null
        var upsertError: Throwable? = null
        var deleteError: Throwable? = null
        override suspend fun getById(id: String): McpServer? = servers.value.firstOrNull { it.id == id }
        override suspend fun upsert(server: McpServer) {
            upsertGate?.await()
            upsertError?.let { throw it }
            upserts += server
            servers.value = servers.value.filterNot { it.id == server.id } + server
        }
        override suspend fun delete(id: String) {
            deleteError?.let { throw it }
            deletes += id
            servers.value = servers.value.filterNot { it.id == id }
        }
    }

    private class FakeRegistry : McpToolRegistry {
        override val connectionStates = MutableStateFlow<Map<String, McpConnectionState>>(emptyMap())
        val checks = mutableListOf<McpServer>()
        val invalidates = mutableListOf<String>()
        var checkGate: CompletableDeferred<Unit>? = null
        var checkError: Throwable? = null
        var invalidateError: Throwable? = null
        override suspend fun listTools(server: McpServer): List<Tool> = emptyList()
        override fun cachedTools(): List<Tool> = emptyList()
        override fun cachedToolCounts(): Map<String, Int> = emptyMap()
        override suspend fun check(server: McpServer) {
            checks += server
            checkGate?.await()
            checkError?.let { throw it }
        }
        override fun invalidate(serverId: String) {
            invalidates += serverId
            invalidateError?.let { throw it }
        }
    }

    private class FakeOAuth : McpOAuthCoordinator {
        override val authorizedServerIds = MutableStateFlow<Set<String>>(emptySet())
        override val results = MutableSharedFlow<McpOAuthResult>()
        val cleared = mutableListOf<String>()
        var clearError: Throwable? = null
        override suspend fun startAuthorization(server: McpServer, wwwAuthenticate: String?): String = ""
        override suspend fun handleCallback(uri: String): Boolean = false
        override suspend fun validAccessToken(serverId: String): String? = null
        override suspend fun refreshAccessToken(serverId: String): String? = null
        override suspend fun clearToken(serverId: String) {
            cleared += serverId
            clearError?.let { throw it }
        }
    }

    private fun server(id: String, enabled: Boolean = false, url: String = "https://$id") = McpServer(
        id = id,
        name = "name-$id",
        transport = McpTransport.HTTP,
        url = url,
        command = "cmd-$id",
        args = listOf("-a", "-b"),
        headersJson = """{"h":"$id"}""",
        enabled = enabled,
    )

    // 打开 WhileSubscribed 订阅（stateIn 无订阅者时 servers.value 停在初值）。
    private fun kotlinx.coroutines.test.TestScope.subscribe(vm: McpServersViewModel): MutableList<AppSnackbarNotice> {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.servers.toList(mutableListOf()) }
        val notices = mutableListOf<AppSnackbarNotice>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { notices += it } }
        return notices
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

    @Test
    fun `反例：脏URL与空名称前置拒收零写库且不调用onSuccess`() = runTest {
        val repo = FakeMcpServerRepository()
        val registry = FakeRegistry()
        val vm = McpServersViewModel(repo, registry)
        val notices = subscribe(vm)
        var succeeded = 0

        vm.upsert(McpServer(id = "d1", name = "dirty-mcp", url = "invalid-url"), onSuccess = { succeeded++ })
        assertEquals(
            "MCP 服务 URL 格式无效：必须是以 http:// 或 https:// 开头的完整地址",
            vm.editorError.value,
        )
        assertEquals(AppSnackbarType.Error, notices.last().type)

        vm.upsert(McpServer(id = "d2", name = "   ", url = "http://127.0.0.1:3100/mcp"), onSuccess = { succeeded++ })
        assertEquals("请填写 MCP 服务名称", vm.editorError.value)

        vm.upsert(McpServer(id = "d3", name = "dirty-mcp", url = "http://bad host/mcp"), onSuccess = { succeeded++ })
        assertEquals("MCP 服务 URL 格式无效：不能包含空格或换行", vm.editorError.value)

        assertEquals(0, succeeded)
        assertTrue(repo.upserts.isEmpty(), "非法入参零落库")
        assertTrue(registry.invalidates.isEmpty())
        assertTrue(registry.checks.isEmpty())
        assertFalse(vm.editorSaving.value)

        vm.clearEditorError()
        assertNull(vm.editorError.value)
    }

    @Test
    fun `反例：后端upsert拒收时捕获异常写MineLog保留弹窗并跳过onSuccess与探测`() = runTest {
        val repo = FakeMcpServerRepository().apply {
            upsertError = IOException("MCP 服务 URL 格式无效：必须是以 http:// 或 https:// 开头的完整地址")
        }
        val registry = FakeRegistry()
        val vm = McpServersViewModel(repo, registry)
        val notices = subscribe(vm)
        var succeeded = 0

        vm.upsert(server("a", enabled = true, url = "http://127.0.0.1:3100/mcp"), onSuccess = { succeeded++ })

        assertEquals(0, succeeded, "保存失败严禁关闭弹窗")
        assertFalse(vm.editorSaving.value, "失败后复位 editorSaving")
        assertEquals("MCP 服务 URL 格式无效：必须是以 http:// 或 https:// 开头的完整地址", vm.editorError.value)
        assertEquals(1, notices.size)
        assertEquals(AppSnackbarType.Error, notices.single().type)
        assertTrue(registry.invalidates.isEmpty(), "失败跳过 invalidate")
        assertTrue(registry.checks.isEmpty(), "失败跳过 check")
        assertTrue(warnings.any { it.contains("upsert mcp server failed") }, "异常必须记录 MineLog.w")
    }

    @Test
    fun `正例：合法URL裁剪保存防并发重入并在check完成前立即触发onSuccess且容忍check不可达`() = runTest {
        val upsertGate = CompletableDeferred<Unit>()
        val checkGate = CompletableDeferred<Unit>()
        val repo = FakeMcpServerRepository().apply { this.upsertGate = upsertGate }
        val registry = FakeRegistry().apply {
            this.checkGate = checkGate
            this.checkError = IOException("connection refused")
        }
        val vm = McpServersViewModel(repo, registry)
        subscribe(vm)
        var succeeded = 0

        val draft = McpServer(
            id = "s1",
            name = "  dirty-mcp  ",
            transport = McpTransport.HTTP,
            url = "  http://127.0.0.1:3100/mcp  ",
            enabled = true,
        )
        vm.upsert(draft, onSuccess = { succeeded++ })
        assertTrue(vm.editorSaving.value, "在飞期间 editorSaving = true")
        // 并发二次提交被守卫吞掉
        vm.upsert(draft.copy(id = "s2"), onSuccess = { succeeded++ })

        // 放行 upsert，但仍阻塞 registry.check 网络探测
        upsertGate.complete(Unit)
        assertEquals(1, repo.upserts.size, "防并发重入只提交 1 次")
        assertEquals("dirty-mcp", repo.upserts.single().name)
        assertEquals("http://127.0.0.1:3100/mcp", repo.upserts.single().url)
        assertFalse(vm.editorSaving.value, "upsert 落库后即刻复位 editorSaving")
        assertEquals(1, succeeded, "onSuccess 必须在 registry.check 完成前立刻触发")
        assertNull(vm.editorError.value)

        // 放行并让不可达端点抛 IOException：不得崩溃且记录 MineLog.w
        checkGate.complete(Unit)
        assertEquals(1, registry.checks.size)
        assertTrue(warnings.any { it.contains("post-save mcp check failed") })
    }

    @Test
    fun `反例：refresh与delete捕获仓库注册表和OAuth异常不崩溃`() = runTest {
        val repo = FakeMcpServerRepository().apply {
            servers.value = listOf(server("a", enabled = true))
            deleteError = IOException("delete failed")
        }
        val registry = FakeRegistry().apply { checkError = IOException("unreachable") }
        val oauth = FakeOAuth().apply { clearError = IOException("keystore locked") }
        val vm = McpServersViewModel(repo, registry, oauth)
        val notices = subscribe(vm)

        vm.refresh()
        assertEquals(1, registry.checks.size)
        assertTrue(warnings.any { it.contains("refresh mcp server failed") })

        vm.delete("a")
        assertEquals(AppSnackbarType.Error, notices.last().type)
        assertEquals("delete failed", notices.last().message)
        assertTrue(registry.invalidates.isEmpty(), "删除失败跳过 invalidate")
        assertTrue(oauth.cleared.isEmpty(), "删除失败跳过 clearToken")

        // 删除成功后，即便 invalidate / clearToken 各自抛错也互不阻断、不崩溃
        repo.deleteError = null
        registry.invalidateError = IllegalStateException("cache broken")
        vm.delete("a")
        assertEquals(listOf("a"), repo.deletes)
        assertEquals(listOf("a"), registry.invalidates)
        assertEquals(listOf("a"), oauth.cleared)
        assertTrue(warnings.any { it.contains("invalidate deleted mcp server failed") })
        assertTrue(warnings.any { it.contains("clear oauth token after delete failed") })
    }
}
