package com.mine.mio.feature.tools

import com.mine.mio.core.domain.repository.ToolDescriptionRepository
import com.mine.mio.core.plugin.PluginManager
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
import org.junit.jupiter.api.io.TempDir
import java.io.File

// 插件详情 VM 契约：清单流直通（页内按 id 现取）+ 启停直达管理器 + 描述覆盖防抖落盘（对齐本地工具）。
// 卸载不在本页（2026-11-10 收口：列表三点菜单持有）。
@OptIn(ExperimentalCoroutinesApi::class)
class PluginDetailViewModelTest {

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

    private class FakeDescriptionRepo : ToolDescriptionRepository {
        override val overrides = MutableStateFlow<Map<String, String>>(emptyMap())
        val setCalls = mutableListOf<Pair<String, String>>()
        override suspend fun setOverride(toolName: String, description: String) {
            setCalls += toolName to description
        }
    }

    private fun installedManager(): PluginManager {
        val dir = File(root, "plugins/weather").apply { mkdirs() }
        File(dir, "manifest.json").writeText(
            """{"id":"weather","name":"天气","version":"1.0.0","tools":[{"name":"weather_query","description":"查询天气"}]}""",
        )
        File(dir, "main.js").writeText("function weather_query(a) { return 'ok'; }")
        return PluginManager(File(root, "plugins"))
    }

    private fun vm(repo: FakeDescriptionRepo = FakeDescriptionRepo()) =
        PluginDetailViewModel(installedManager(), repo, io = mainDispatcher)

    @Test
    fun `清单流直通页内按 id 现取`() = runTest(mainDispatcher) {
        val vm = vm()
        assertEquals("天气", vm.plugins.value.firstOrNull { it.manifest.id == "weather" }?.manifest?.name)
    }

    @Test
    fun `启停直达管理器`() = runTest(mainDispatcher) {
        val vm = vm()
        vm.setEnabled("weather", false)
        advanceUntilIdle()
        assertTrue(vm.plugins.value.none { it.enabled }, "停用即整包下架")
    }

    @Test
    fun `描述编辑即时回显并防抖落盘`() = runTest(mainDispatcher) {
        val repo = FakeDescriptionRepo()
        val vm = vm(repo)
        advanceUntilIdle()
        vm.onDescriptionChange("weather_query", "查城市天气")
        assertEquals("查城市天气", vm.overrides.value["weather_query"], "编辑即时回显（不等防抖）")
        advanceTimeBy(299)
        assertTrue(repo.setCalls.isEmpty(), "防抖窗口未满不落盘")
        advanceUntilIdle()
        assertEquals(listOf("weather_query" to "查城市天气"), repo.setCalls, "300ms 后落盘一笔（与本地工具同一张覆盖表）")
    }

    @Test
    fun `插件配置编辑即时回显并支持防抖与立即落盘`() = runTest(mainDispatcher) {
        val manager = installedManager()
        val vm = PluginDetailViewModel(manager, FakeDescriptionRepo(), io = mainDispatcher)
        vm.loadConfig("weather")
        advanceUntilIdle()

        vm.onSettingChange("weather", "api_key", "sk-1", immediate = false)
        assertEquals("sk-1", vm.configValues.value["api_key"])
        advanceTimeBy(299)
        assertTrue(manager.configValues("weather").isEmpty(), "防抖窗口未满不落盘")
        advanceUntilIdle()
        assertEquals("sk-1", manager.configValues("weather")["api_key"])

        vm.onSettingChange("weather", "auto_sync", "true", immediate = true)
        advanceUntilIdle()
        assertEquals("true", manager.configValues("weather")["auto_sync"])
    }

    @Test
    fun `正例：300ms内连改两条插件工具描述按工具名独立防抖均落盘`() = runTest(mainDispatcher) {
        val repo = FakeDescriptionRepo()
        val vm = vm(repo)
        advanceUntilIdle()
        vm.onDescriptionChange("tool_a", "A 描述")
        advanceTimeBy(100)
        vm.onDescriptionChange("tool_b", "B 描述")
        advanceUntilIdle()
        assertEquals(mapOf("tool_a" to "A 描述", "tool_b" to "B 描述"), repo.setCalls.toMap())
    }

    @Test
    fun `反例：切换插件加载配置时立即清空前一个插件的密钥值不残留`() = runTest(mainDispatcher) {
        val manager = installedManager()
        manager.setConfigValue("weather", "api_secret", "sk-weather-only")
        val vm = PluginDetailViewModel(manager, FakeDescriptionRepo(), io = mainDispatcher)
        vm.loadConfig("weather")
        advanceUntilIdle()
        assertEquals("sk-weather-only", vm.configValues.value["api_secret"])

        // 切换到另一个插件（尚未完成异步加载前即须同步清空，防止跨插件凭据串味）
        vm.loadConfig("other_plugin")
        assertTrue(vm.configValues.value.isEmpty(), "切换插件瞬间旧插件密钥必须立刻清空")
        advanceUntilIdle()
        assertTrue(vm.configValues.value.isEmpty())
    }
}
