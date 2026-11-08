package com.mine.minechat.feature.tools

import com.mine.minechat.core.plugin.PluginManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// 插件页面 VM 契约（D10 + Action Router）：装载页面定义 / 输入收集进实参 / 动作执行回填结果。
@OptIn(ExperimentalCoroutinesApi::class)
class PluginPageViewModelTest {

    @TempDir
    lateinit var root: File

    private val mainDispatcher = StandardTestDispatcher()

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // 装一个带页面与动作函数的插件（直写 plugins 目录 = 管理器扫描口径）。
    private fun managerWithPlugin(): PluginManager {
        val dir = File(root, "plugins/weather").apply { mkdirs() }
        File(dir, "manifest.json").writeText(
            """
            {"id":"weather","name":"天气","version":"1.0.0","permissions":["http"],
             "tools":[{"name":"weather_query","description":"查询天气"}],
             "pages":[{"id":"home","title":"天气","layout":{"type":"column","children":[
                {"type":"input","id":"city","label":"城市"},
                {"type":"button","label":"查询","action":"page_search"}]}}]}
            """.trimIndent(),
        )
        File(dir, "main.js").writeText(
            """
            function weather_query(a) { return 'ok'; }
            function page_search(a) { return '结果：' + a.city; }
            """.trimIndent(),
        )
        return PluginManager(File(root, "plugins"))
    }

    @Test
    fun `装载页面定义`() = runTest(mainDispatcher) {
        val vm = PluginPageViewModel(managerWithPlugin(), io = mainDispatcher)
        vm.load("weather", "home")
        assertEquals("天气", vm.page.value?.spec?.title, "按 (pluginId, pageId) 定位页面")
        vm.load("weather", "ghost")
        assertNull(vm.page.value, "页面不存在 = null（宿主显示占位标题）")
    }

    @Test
    fun `输入收集进动作实参`() = runTest(mainDispatcher) {
        val vm = PluginPageViewModel(managerWithPlugin(), io = mainDispatcher)
        vm.load("weather", "home")
        vm.onInput("city", "东京")
        vm.runAction("weather", "page_search")
        advanceUntilIdle()
        assertEquals("结果：东京", vm.result.value, "Action Router：输入值 → JSON 实参 → JS 函数 → 结果回填")
    }

    @Test
    fun `动作函数缺失给可读失败文本`() = runTest(mainDispatcher) {
        val vm = PluginPageViewModel(managerWithPlugin(), io = mainDispatcher)
        vm.load("weather", "home")
        vm.runAction("weather", "no_such_fn")
        advanceUntilIdle()
        assertEquals(true, vm.result.value?.contains("执行失败"), "JS 缺函数 → 可读失败文本（不抛）")
    }
}
