package com.mine.mio.feature.tools

import com.mine.mio.core.domain.repository.WebSearchRepository
import com.mine.mio.core.domain.repository.WebSearchSettingsRepository
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.model.WebSearchConnection
import com.mine.mio.core.model.WebSearchEngine
import com.mine.mio.core.model.WebSearchQueryResult
import com.mine.mio.core.model.WebSearchService
import com.mine.mio.core.model.WebSearchSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class WebSearchSettingsViewModelTest {
    private val mainDispatcher = StandardTestDispatcher()

    @BeforeEach
    fun setUp() = Dispatchers.setMain(mainDispatcher)

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `开关即时回显 保留测试结果 连续切换按顺序落盘`() = runTest(mainDispatcher) {
        val settings = Settings()
        val vm = viewModel(settings)
        vm.load("s", null)
        advanceUntilIdle()
        vm.onTest()
        advanceUntilIdle()
        val testStatus = vm.state.value.status
        assertNotNull(testStatus)

        vm.onSetEnabled(false)
        assertFalse(vm.state.value.draft!!.enabled)
        assertFalse(vm.state.value.busy)
        assertEquals(testStatus, vm.state.value.status)
        vm.onSetEnabled(true)
        assertTrue(vm.state.value.draft!!.enabled)
        assertEquals(listOf(false), settings.writes)

        settings.firstWrite.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(false, true), settings.writes)
        assertTrue(settings.settings.value.services.single().enabled)
        assertEquals(testStatus, vm.state.value.status)
    }

    @Test
    fun `写入失败只恢复开关和发送提示`() = runTest(mainDispatcher) {
        val settings = Settings()
        val vm = viewModel(settings)
        vm.load("s", null)
        advanceUntilIdle()
        vm.onTest()
        advanceUntilIdle()
        val testStatus = vm.state.value.status

        vm.onSetEnabled(false)
        settings.firstWrite.completeExceptionally(IOException("write failed"))
        advanceUntilIdle()
        assertTrue(vm.state.value.draft!!.enabled)
        assertFalse(vm.state.value.busy)
        assertEquals(testStatus, vm.state.value.status)
        assertEquals(Unit, vm.enableErrors.first())
    }

    @Test
    fun `SearXNG 非法 URL 保存与测试前即拦截，合法带空白地址裁剪保存`() = runTest(mainDispatcher) {
        val settings = Settings()
        var searchInvoked = 0
        val vm = WebSearchSettingsViewModel(
            settings,
            WebSearchRepository { _, query, _ ->
                searchInvoked++
                WebSearchQueryResult(query)
            },
            object : ToolCatalog {
                override fun all(): List<Tool> = emptyList()
                override fun findByName(name: String): Tool? = null
                override suspend fun refreshMCP(serverIds: List<String>) = Unit
            },
        )
        vm.load(null, WebSearchEngine.SEARXNG)
        advanceUntilIdle()

        // 反例 1：空 URL 保存拦截
        vm.onSave()
        advanceUntilIdle()
        assertEquals("请填写 SearXNG 实例地址", vm.state.value.status)
        assertFalse(vm.state.value.finished)
        assertTrue(settings.saved.isEmpty())

        // 反例 2：非法 URL 保存与测试拦截（绝不发网络请求）
        vm.onEdit { it.copy(connection = it.connection.copy(instanceUrl = "invalid-url")) }
        vm.onSave()
        advanceUntilIdle()
        assertEquals(
            "SearXNG 实例地址 格式无效：必须是以 http:// 或 https:// 开头的完整地址",
            vm.state.value.status,
        )
        assertTrue(settings.saved.isEmpty())

        vm.onTest()
        advanceUntilIdle()
        assertEquals(
            "SearXNG 实例地址 格式无效：必须是以 http:// 或 https:// 开头的完整地址",
            vm.state.value.status,
        )
        assertEquals(0, searchInvoked)

        // 正例：合法带首尾空白地址保存成功并裁剪
        vm.onEdit { it.copy(connection = it.connection.copy(instanceUrl = "  https://searx.example.com  ")) }
        vm.onSave()
        advanceUntilIdle()
        assertTrue(vm.state.value.finished)
        assertNull(vm.state.value.status)
        assertEquals(1, settings.saved.size)
        assertEquals("https://searx.example.com", settings.saved.single().connection.instanceUrl)
    }

    @Test
    fun `反例：load遇网络异常显式报错而非静默伪装服务已删除`() = runTest(mainDispatcher) {
        val failingRepo = object : WebSearchSettingsRepository {
            override val settings: Flow<WebSearchSettings> = flow { throw IOException("503 upstream") }
            override suspend fun save(service: WebSearchService, creating: Boolean) = Unit
            override suspend fun setServiceEnabled(id: String, enabled: Boolean) = Unit
            override suspend fun remove(id: String) = Unit
        }
        val vm = WebSearchSettingsViewModel(
            failingRepo,
            WebSearchRepository { _, query, _ -> WebSearchQueryResult(query) },
            object : ToolCatalog {
                override fun all(): List<Tool> = emptyList()
                override fun findByName(name: String): Tool? = null
                override suspend fun refreshMCP(serverIds: List<String>) = Unit
            },
        )
        vm.load("s", null)
        advanceUntilIdle()
        assertFalse(vm.state.value.loading)
        assertNull(vm.state.value.draft)
        assertNotNull(vm.state.value.status, "网络异常必须透传可读错误状态")
        assertTrue(vm.state.value.status!!.contains("503 upstream"))
    }

    @Test
    fun `加载途中切换节点必须清除loading避免永久卡在加载态`() = runTest(mainDispatcher) {
        val gate = CompletableDeferred<WebSearchSettings>()
        val gatedRepo = object : WebSearchSettingsRepository {
            override val settings: Flow<WebSearchSettings> = flow { emit(gate.await()) }
            override suspend fun save(service: WebSearchService, creating: Boolean) = Unit
            override suspend fun setServiceEnabled(id: String, enabled: Boolean) = Unit
            override suspend fun remove(id: String) = Unit
        }
        val activeState = MutableStateFlow(com.mine.mio.core.domain.remote.ActiveServerState(activeNodeId = "node-a"))
        val nodes = object : com.mine.mio.core.domain.remote.ServerNodesController {
            override val nodes = MutableStateFlow<List<com.mine.mio.core.domain.remote.RemoteServerNode>>(emptyList())
            override val activeState = activeState
            override suspend fun probe(draft: com.mine.mio.core.domain.remote.RemoteServerNodeDraft) = Result.failure<com.mine.mio.core.domain.remote.RemoteProbeSummary>(UnsupportedOperationException())
            override suspend fun saveNode(draft: com.mine.mio.core.domain.remote.RemoteServerNodeDraft) = Result.failure<com.mine.mio.core.domain.remote.RemoteServerNode>(UnsupportedOperationException())
            override suspend fun deleteNode(id: String) = Result.success(Unit)
            override suspend fun switchToLocal() = Result.success(activeState.value)
            override suspend fun switchToNode(id: String) = Result.success(activeState.value)
        }
        val vm = WebSearchSettingsViewModel(
            gatedRepo,
            WebSearchRepository { _, query, _ -> WebSearchQueryResult(query) },
            object : ToolCatalog {
                override fun all(): List<Tool> = emptyList()
                override fun findByName(name: String): Tool? = null
                override suspend fun refreshMCP(serverIds: List<String>) = Unit
            },
            serverNodes = nodes,
        )
        vm.load("s", null)
        assertTrue(vm.state.value.loading)

        activeState.value = com.mine.mio.core.domain.remote.ActiveServerState(activeNodeId = "node-b")
        gate.complete(WebSearchSettings(emptyList()))
        advanceUntilIdle()
        assertFalse(vm.state.value.loading, "切节点中止 load 后 loading 必须及时复位")
    }

    private fun viewModel(settings: Settings) = WebSearchSettingsViewModel(
        settings, WebSearchRepository { _, query, _ -> WebSearchQueryResult(query) },
        object : ToolCatalog {
            override fun all(): List<Tool> = emptyList()
            override fun findByName(name: String): Tool? = null
            override suspend fun refreshMCP(serverIds: List<String>) = Unit
        },
    )

    private class Settings : WebSearchSettingsRepository {
        override val settings = MutableStateFlow(WebSearchSettings(listOf(
            WebSearchService("s", "brave_search", "Brave", WebSearchConnection(WebSearchEngine.BRAVE, apiKey = "test")),
        )))
        val firstWrite = CompletableDeferred<Unit>()
        val writes = mutableListOf<Boolean>()
        val saved = mutableListOf<WebSearchService>()

        override suspend fun setServiceEnabled(id: String, enabled: Boolean) {
            writes += enabled
            if (writes.size == 1) firstWrite.await()
            val service = settings.value.services.single()
            settings.value = WebSearchSettings(listOf(service.copy(enabled = enabled)))
        }

        override suspend fun save(service: WebSearchService, creating: Boolean) {
            saved += service
        }

        override suspend fun remove(id: String) = error("unused")
    }
}
