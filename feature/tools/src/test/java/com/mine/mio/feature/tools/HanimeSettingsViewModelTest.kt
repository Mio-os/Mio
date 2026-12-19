package com.mine.mio.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.mine.mio.core.domain.repository.ToolSettingsRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

// HanimeSettingsViewModel 契约单测（纯 JVM，设置仓库 fake）：
// Cookie 首帧回填 + 编辑即时回显 + 500ms 防抖落盘（虚拟时钟推进防抖窗口）。
@OptIn(ExperimentalCoroutinesApi::class)
class HanimeSettingsViewModelTest {

    private val mainDispatcher = StandardTestDispatcher()

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeSettingsRepository : ToolSettingsRepository {
        override val vercelGatewayApiKey = MutableStateFlow("")
        override suspend fun setVercelGatewayApiKey(apiKey: String) = Unit

        override val hanimeCookie = MutableStateFlow("")
        val setCalls = mutableListOf<String>()
        var onSetCookie: (suspend (String) -> Unit)? = null
        override suspend fun setHanimeCookie(cookie: String) {
            onSetCookie?.invoke(cookie)
            setCalls += cookie
        }
        override val mcpLongTaskServerIds = MutableStateFlow<Set<String>>(emptySet())
        override suspend fun setMcpLongTask(serverId: String, enabled: Boolean) {
            TODO()
        }
    }

    @Test
    fun `cookie流发射即回填输入框`() = runTest(mainDispatcher) {
        val repo = FakeSettingsRepository().apply { hanimeCookie.value = "ck1" }
        val vm = HanimeSettingsViewModel(repo)
        advanceUntilIdle()
        assertEquals("ck1", vm.cookie.value, "init 读 hanimeCookie.first() 回填（进页面即见已存 Cookie）")
    }

    @Test
    fun `改后未满500ms已回显未落盘`() = runTest(mainDispatcher) {
        val repo = FakeSettingsRepository()
        val vm = HanimeSettingsViewModel(repo)
        advanceUntilIdle()
        vm.onCookieChange("ck2")
        assertEquals("ck2", vm.cookie.value, "编辑即时回显（不等防抖）")
        advanceTimeBy(499)
        assertTrue(repo.setCalls.isEmpty(), "防抖窗口未满不落盘（浏览器整串 Cookie 一并粘贴，避免每键一写）")
    }

    @Test
    fun `500ms内连改只落末值一次`() = runTest(mainDispatcher) {
        val repo = FakeSettingsRepository()
        val vm = HanimeSettingsViewModel(repo)
        advanceUntilIdle()
        vm.onCookieChange("ck-a")
        advanceTimeBy(400)
        vm.onCookieChange("ck-b")
        advanceTimeBy(400)
        assertTrue(repo.setCalls.isEmpty(), "末次编辑的 500ms 窗口未关死前零落盘（ck-a 的写任务已被取消）")
        advanceUntilIdle()
        assertEquals(listOf("ck-b"), repo.setCalls, "连改防抖：只落末值一次")
    }

    @Test
    fun `反例：用户先输入后迟到的初始Cookie流不得覆写用户输入`() = runTest(mainDispatcher) {
        val gate = CompletableDeferred<String>()
        val repo = object : ToolSettingsRepository {
            override val vercelGatewayApiKey = MutableStateFlow("")
            override suspend fun setVercelGatewayApiKey(apiKey: String) = Unit
            override val hanimeCookie: Flow<String> = flow { emit(gate.await()) }
            val setCalls = mutableListOf<String>()
            override suspend fun setHanimeCookie(cookie: String) { setCalls += cookie }
            override val mcpLongTaskServerIds = MutableStateFlow<Set<String>>(emptySet())
            override suspend fun setMcpLongTask(serverId: String, enabled: Boolean) = Unit
        }
        val vm = HanimeSettingsViewModel(repo)
        vm.onCookieChange("user-typed")
        gate.complete("stale-disk-cookie")
        advanceUntilIdle()
        assertEquals("user-typed", vm.cookie.value, "用户已输入时不得被迟到的初始流覆写")
        assertEquals(listOf("user-typed"), repo.setCalls)
    }

    @Test
    fun `正反例：onCleared在防抖期及取消在途setHanimeCookie后均可靠冲刷pendingCookie`() = runTest(mainDispatcher) {
        // 1. 防抖期内退页（ViewModelStore.clear 先取消 viewModelScope 再调 onCleared）
        val repo1 = FakeSettingsRepository()
        val store1 = ViewModelStore()
        val vm1 = ViewModelProvider(
            store1,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    HanimeSettingsViewModel(repo1, flushDispatcher = mainDispatcher) as T
            },
        )[HanimeSettingsViewModel::class.java]
        advanceUntilIdle()
        vm1.onCookieChange("ck-debounce")
        advanceTimeBy(200)
        assertTrue(repo1.setCalls.isEmpty(), "防抖窗口未满尚未写盘")
        store1.clear()
        advanceUntilIdle()
        assertEquals(listOf("ck-debounce"), repo1.setCalls, "防抖期内退页必须在 onCleared 中冲刷")

        // 2. 已进入 setHanimeCookie 在途挂起时退页：取消在途协程不得由 finally 清空 pendingCookie
        val inFlightStarted = CompletableDeferred<Unit>()
        val inFlightGate = CompletableDeferred<Unit>()
        var attempts = 0
        val repo2 = FakeSettingsRepository().apply {
            onSetCookie = {
                attempts++
                if (attempts == 1) {
                    inFlightStarted.complete(Unit)
                    inFlightGate.await()
                }
            }
        }
        val store2 = ViewModelStore()
        val vm2 = ViewModelProvider(
            store2,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    HanimeSettingsViewModel(repo2, flushDispatcher = mainDispatcher) as T
            },
        )[HanimeSettingsViewModel::class.java]
        advanceUntilIdle()
        vm2.onCookieChange("ck-inflight")
        advanceTimeBy(501)
        runCurrent()
        assertTrue(inFlightStarted.isCompleted, "第一次写入已进入在途挂起态")
        assertTrue(repo2.setCalls.isEmpty(), "第一次写入尚未完成")

        // 退页取消在途写入并触发 onCleared 冲刷
        store2.clear()
        advanceUntilIdle()
        assertEquals(listOf("ck-inflight"), repo2.setCalls, "取消在途写入后 onCleared 仍须补写 pendingCookie")
    }
}
