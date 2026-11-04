package com.mine.minechat.feature.tools

import com.mine.minechat.core.domain.repository.ToolSettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * [HanimeSettingsViewModel] 契约单测（纯 JVM，设置仓库 fake）：
 * Cookie 首帧回填 + 编辑即时回显 + 500ms 防抖落盘（窗口内连改只落末值一次）。
 * 脚手架：防抖走虚拟时钟——Main 落 StandardTestDispatcher，viewModelScope 的 delay 与
 * runTest 共用同一调度器，advanceTimeBy 直接推进防抖窗口。
 * ⚠ 虚拟时钟边界（对 kotlinx-coroutines-test 1.11.0 字节码核对）：恰在目标时刻的任务不执行
 * （须严格早于目标才跑），故「未满」推 499、已满用 advanceUntilIdle 冲刷。
 */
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
        override val hanimeCookie = MutableStateFlow("")
        val setCalls = mutableListOf<String>()
        override suspend fun setHanimeCookie(cookie: String) {
            setCalls += cookie
        }
        override val mcpLongTaskServerIds = MutableStateFlow<Set<String>>(emptySet())
        override suspend fun setMcpLongTask(serverId: String, enabled: Boolean) {
            TODO()
        }
        // #67：入池/常驻开关（本测试不消费，仅补齐接口）
        override val pooledLocalGroups = MutableStateFlow<Set<String>?>(null)
        override suspend fun setPooledLocalGroups(groups: Set<String>) = Unit
        override val residentToolNames = MutableStateFlow<Set<String>?>(null)
        override suspend fun setResidentToolNames(names: Set<String>) = Unit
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
}
