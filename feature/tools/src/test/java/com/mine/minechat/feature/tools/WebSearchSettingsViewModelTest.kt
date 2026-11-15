package com.mine.minechat.feature.tools

import com.mine.minechat.core.domain.repository.WebSearchRepository
import com.mine.minechat.core.domain.repository.WebSearchSettingsRepository
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.model.WebSearchConnection
import com.mine.minechat.core.model.WebSearchEngine
import com.mine.minechat.core.model.WebSearchQueryResult
import com.mine.minechat.core.model.WebSearchService
import com.mine.minechat.core.model.WebSearchSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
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

        override suspend fun setServiceEnabled(id: String, enabled: Boolean) {
            writes += enabled
            if (writes.size == 1) firstWrite.await()
            val service = settings.value.services.single()
            settings.value = WebSearchSettings(listOf(service.copy(enabled = enabled)))
        }

        override suspend fun save(service: WebSearchService, creating: Boolean) = error("unused")
        override suspend fun remove(id: String) = error("unused")
    }
}
