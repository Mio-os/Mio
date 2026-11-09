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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// 插件详情 VM 契约：清单流直通（页内按 id 现取）+ 启停/卸载直达管理器。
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

    private fun installedManager(): PluginManager {
        val dir = File(root, "plugins/weather").apply { mkdirs() }
        File(dir, "manifest.json").writeText(
            """{"id":"weather","name":"天气","version":"1.0.0","tools":[{"name":"weather_query","description":"查询天气"}]}""",
        )
        File(dir, "main.js").writeText("function weather_query(a) { return 'ok'; }")
        return PluginManager(File(root, "plugins"))
    }

    @Test
    fun `清单流直通页内按 id 现取`() = runTest(mainDispatcher) {
        val vm = PluginDetailViewModel(installedManager(), io = mainDispatcher)
        assertEquals("天气", vm.plugins.value.firstOrNull { it.manifest.id == "weather" }?.manifest?.name)
    }

    @Test
    fun `启停与卸载直达管理器`() = runTest(mainDispatcher) {
        val vm = PluginDetailViewModel(installedManager(), io = mainDispatcher)
        vm.setEnabled("weather", false)
        advanceUntilIdle()
        assertTrue(vm.plugins.value.none { it.enabled }, "停用即整包下架")
        vm.uninstall("weather")
        advanceUntilIdle()
        assertTrue(vm.plugins.value.isEmpty(), "详情页卸载清场")
    }
}
