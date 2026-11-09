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

// 插件子页面 VM 契约（D10 改形 + Action Router）：按 pluginId 装载该插件全部声明页面 /
// 输入收集进实参 / 动作执行回填结果。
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

    // 装一个带两页与动作函数的插件（直写 plugins 目录 = 管理器扫描口径）。
    private fun managerWithPlugin(): PluginManager {
        val dir = File(root, "plugins/weather").apply { mkdirs() }
        File(dir, "manifest.json").writeText(
            """
            {"id":"weather","name":"天气","version":"1.0.0","permissions":["http"],
             "tools":[{"name":"weather_query","description":"查询天气"}],
             "pages":[{"id":"home","title":"查询","layout":{"type":"column","children":[
                {"type":"input","id":"city","label":"城市"},
                {"type":"button","label":"查询","action":"page_search"}]}},
                {"id":"about","title":"关于","layout":{"type":"column","children":[
                {"type":"text","value":"v1.0.0"}]}}]}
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
    fun `按 pluginId 装载该插件全部声明页面`() = runTest(mainDispatcher) {
        val vm = PluginPageViewModel(managerWithPlugin(), io = mainDispatcher)
        vm.load("weather")
        val plugin = vm.plugin.value
        assertEquals("天气", plugin?.manifest?.name, "按 pluginId 定位插件")
        assertEquals(listOf("查询", "关于"), plugin?.pages?.map { it.title }, "manifest 声明的页面全量装载")
        vm.load("ghost")
        assertNull(vm.plugin.value, "插件不存在 = null（宿主显示占位标题）")
    }

    @Test
    fun `输入收集进动作实参`() = runTest(mainDispatcher) {
        val vm = PluginPageViewModel(managerWithPlugin(), io = mainDispatcher)
        vm.load("weather")
        vm.onInput("city", "东京")
        vm.runAction("weather", "page_search")
        advanceUntilIdle()
        assertEquals("结果：东京", vm.result.value, "Action Router：输入值 → JSON 实参 → JS 函数 → 结果回填")
    }

    @Test
    fun `动作函数缺失给可读失败文本`() = runTest(mainDispatcher) {
        val vm = PluginPageViewModel(managerWithPlugin(), io = mainDispatcher)
        vm.load("weather")
        vm.runAction("weather", "no_such_fn")
        advanceUntilIdle()
        assertEquals(true, vm.result.value?.contains("执行失败"), "JS 缺函数 → 可读失败文本（不抛）")
    }
}
