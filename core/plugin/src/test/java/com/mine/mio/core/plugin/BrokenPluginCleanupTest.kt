package com.mine.mio.core.plugin

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

// 验证不兼容/损坏旧插件不再被静默隐藏：显式暴露在 brokenPlugins，点卸载一并清空程序目录与 .data/<id>。
class BrokenPluginCleanupTest {

    @Test
    fun `旧版未知权限插件显式进入 brokenPlugins 且 uninstall 连同私有配置一并删除`() {
        val pluginsRoot = Files.createTempDirectory("broken-plugin-test").toFile()
        val legacyDir = File(pluginsRoot, "legacy_bot").apply { mkdirs() }
        File(legacyDir, "manifest.json").writeText(
            """{"id":"legacy_bot","name":"Legacy","version":"1.0.0","permissions":["http","channel"]}""",
        )
        File(legacyDir, "main.js").writeText("function on_poll() {}")
        val legacyData = File(pluginsRoot, ".data/legacy_bot").apply { mkdirs() }
        File(legacyData, "config.json").writeText("""{"bot_token":"secret-123"}""")

        val manager = PluginManager(pluginsRoot)
        assertTrue(manager.plugins.value.isEmpty())
        assertEquals(1, manager.brokenPlugins.value.size)
        assertEquals("legacy_bot", manager.brokenPlugins.value.single().id)
        assertTrue(manager.brokenPlugins.value.single().reason.contains("channel"))

        kotlinx.coroutines.runBlocking { manager.uninstall("legacy_bot") }
        assertTrue(manager.brokenPlugins.value.isEmpty())
        assertFalse(legacyDir.exists())
        assertFalse(legacyData.exists())
    }
}
