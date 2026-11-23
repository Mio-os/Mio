package com.mine.mio.feature.tools

import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.plugin.PluginManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

// 插件分区 VM 契约：zip 导入暂存 → 授权安装落地 → 启停/卸载；坏包给可读错误。
@OptIn(ExperimentalCoroutinesApi::class)
class PluginViewModelTest {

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

    private fun vm() = PluginViewModel(PluginManager(File(root, "plugins")), FakeCatalog(emptyList()), io = mainDispatcher)

    private fun pluginZip(id: String = "weather"): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(
                """
                {"id":"$id","name":"天气","version":"1.0.0","permissions":["http"],
                 "tools":[{"name":"weather_query","description":"查询天气"}]}
                """.trimIndent().toByteArray(),
            )
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("main.js"))
            zip.write("function weather_query(a) { return 'ok'; }".toByteArray())
            zip.closeEntry()
        }
        return out.toByteArray()
    }

    @Test
    fun `导入暂存后确认安装落地`() = runTest(mainDispatcher) {
        val vm = vm()
        vm.importZip(pluginZip())
        advanceUntilIdle()
        val staged = vm.staged.value
        assertNotNull(staged, "导入后进入待授权态（未落地）")
        assertTrue(!File(root, "plugins/weather").exists(), "授权前绝不落地（D6 安装门）")
        vm.confirmInstall()
        advanceUntilIdle()
        assertNull(vm.staged.value, "安装后清暂存态")
        assertEquals(1, vm.plugins.value.size, "已装清单可见")
    }

    @Test
    fun `取消安装清暂存不落地`() = runTest(mainDispatcher) {
        val vm = vm()
        vm.importZip(pluginZip())
        advanceUntilIdle()
        vm.cancelInstall()
        advanceUntilIdle()
        assertNull(vm.staged.value)
        assertTrue(vm.plugins.value.isEmpty(), "取消 = 零落地")
    }

    @Test
    fun `坏 zip 给可读错误不停在暂存态`() = runTest(mainDispatcher) {
        val vm = vm()
        vm.importZip("not a zip".toByteArray())
        advanceUntilIdle()
        assertNotNull(vm.error.value, "坏包给可读错误")
        assertNull(vm.staged.value, "错误后不留在待授权态")
        vm.dismissError()
        assertNull(vm.error.value)
    }

    @Test
    fun `撞名拒装给可读错误`() = runTest(mainDispatcher) {
        val vm = PluginViewModel(PluginManager(File(root, "plugins")), FakeCatalog(listOf("weather_query")), io = mainDispatcher)
        vm.importZip(pluginZip())
        advanceUntilIdle()
        vm.confirmInstall()
        advanceUntilIdle()
        assertNotNull(vm.error.value, "撞现役工具名 = 安装门 fail-closed 拒绝")
        assertFalse(File(root, "plugins/weather").exists())
    }

    @Test
    fun `启停与卸载直达管理器`() = runTest(mainDispatcher) {
        val vm = vm()
        vm.importZip(pluginZip())
        advanceUntilIdle()
        vm.confirmInstall()
        advanceUntilIdle()
        vm.setEnabled("weather", false)
        advanceUntilIdle()
        assertTrue(vm.plugins.value.none { it.enabled }, "停用即整包下架")
        vm.uninstall("weather")
        advanceUntilIdle()
        assertTrue(vm.plugins.value.isEmpty(), "卸载清场")
    }

    @Test
    fun `生成区候选送审安装且保留源目录`() = runTest(mainDispatcher) {
        // 生成区形态：workenv/envs/<id>/files/<插件id>/...
        val env = File(root, "workenv/envs/env1/files/weather").apply { mkdirs() }
        File(env, "manifest.json").writeText(
            """{"id":"weather","name":"天气","version":"1.0.0","tools":[{"name":"weather_query","description":"查询天气"}]}""",
        )
        File(env, "main.js").writeText("function weather_query(a) { return 'ok'; }")
        val vm = PluginViewModel(
            PluginManager(File(root, "plugins"), File(root, "workenv/envs")),
            FakeCatalog(emptyList()),
            io = mainDispatcher,
        )
        vm.scanDevPlugins()
        advanceUntilIdle()
        assertEquals(1, vm.devPlugins.value.size, "生成区扫描出候选")
        vm.stageDev(vm.devPlugins.value.first())
        vm.confirmInstall()
        advanceUntilIdle()
        assertEquals(1, vm.plugins.value.size, "安装落地")
        assertTrue(env.exists(), "生成区源目录保留（重装 = 升级）")
    }

    @Test
    fun `取消生成区安装绝不误删工作区源码`() = runTest(mainDispatcher) {
        val env = File(root, "workenv/envs/env1/files/weather").apply { mkdirs() }
        File(env, "manifest.json").writeText(
            """{"id":"weather","name":"天气","version":"1.0.0","tools":[{"name":"weather_query","description":"查询天气"}]}""",
        )
        File(env, "main.js").writeText("function weather_query(a) { return 'ok'; }")
        val vm = PluginViewModel(
            PluginManager(File(root, "plugins"), File(root, "workenv/envs")),
            FakeCatalog(emptyList()),
            io = mainDispatcher,
        )
        vm.scanDevPlugins()
        advanceUntilIdle()
        vm.stageDev(vm.devPlugins.value.first())
        vm.cancelInstall()
        advanceUntilIdle()
        assertNull(vm.staged.value)
        assertTrue(env.exists(), "keepSource=true 时取消安装不得删除工作区源码目录")
    }

    @Test
    fun `已启用同名插件重装升级不自撞名`() = runTest(mainDispatcher) {
        val manager = PluginManager(File(root, "plugins"))
        val vm = PluginViewModel(manager, FakeCatalog(listOf("weather_query")), io = mainDispatcher)
        // 先直接安装 v1，使 weather 已在册
        val v1Dir = File(root, "seed").apply { mkdirs() }
        File(v1Dir, "manifest.json").writeText(
            """{"id":"weather","name":"天气","version":"1.0.0","tools":[{"name":"weather_query","description":"查询天气"}]}""",
        )
        File(v1Dir, "main.js").writeText("function weather_query(a) { return 'v1'; }")
        manager.installFrom(v1Dir, existingToolNames = emptySet())

        // 用新 zip 重装同名插件（catalog 里已有 weather_query）
        vm.importZip(pluginZip("weather"))
        advanceUntilIdle()
        vm.confirmInstall()
        advanceUntilIdle()
        assertNull(vm.error.value, "同名插件覆盖升级不应报自撞名错误")
        assertEquals(1, vm.plugins.value.size)
    }

    private class FakeCatalog(existing: List<String>) : ToolCatalog {
        private val tool = object : Tool {
            override val definition = ToolDefinition(
                name = "existing",
                description = "",
                inputSchema = kotlinx.serialization.json.JsonObject(emptyMap()),
                source = ToolSource.LOCAL,
            )

            override suspend fun invoke(
                arguments: kotlinx.serialization.json.JsonObject,
                call: com.mine.mio.core.domain.tool.ToolCallContext,
            ): ToolResultContent = ToolResultContent("")
        }

        private val tools = existing.map { name ->
            object : Tool {
                override val definition = tool.definition.copy(name = name)
                override suspend fun invoke(
                    arguments: kotlinx.serialization.json.JsonObject,
                    call: com.mine.mio.core.domain.tool.ToolCallContext,
                ): ToolResultContent = ToolResultContent("")
            }
        }

        override fun all(): List<Tool> = tools
        override fun findByName(name: String): Tool? = tools.firstOrNull { it.definition.name == name }
        override suspend fun refreshMCP(serverIds: List<String>) = Unit
    }
}
