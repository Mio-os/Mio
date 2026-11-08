package com.mine.minechat.core.plugin

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.api.Test
import java.io.File
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertFailsWith

// 插件管理器契约：staging 安装门（预检/撞名/原子落地）/ 扫描 / 启停持久 / 卸载 / zip 暂存（含 zip-slip 守卫）。
class PluginManagerTest {

    @TempDir
    lateinit var root: File

    private fun staging(id: String = "weather", script: String = "function weather_query(a) { return 'ok'; }"): File {
        val dir = File(root, "staging/$id").apply { mkdirs() }
        File(dir, "manifest.json").writeText(
            """
            {"id":"$id","name":"天气","version":"1.0.0","permissions":["http"],
             "tools":[{"name":"weather_query","description":"查询天气"}]}
            """.trimIndent(),
        )
        File(dir, "main.js").writeText(script)
        return dir
    }

    private fun manager() = PluginManager(File(root, "plugins"))

    @Test
    fun `合法安装落地且工具面可见`() {
        val m = manager()
        val manifest = m.installFrom(staging(), existingToolNames = emptySet())
        assertEquals("weather", manifest.id)
        assertEquals(1, m.plugins.value.size)
        assertEquals(listOf("weather_query"), m.pluginTools().map { it.definition.name })
    }

    @Test
    fun `缺工具函数的脚本拒装——干跑在场检查`() {
        val m = manager()
        val e = assertFailsWith<PluginException> {
            m.installFrom(staging(script = "function not_the_declared_one(a) { return 1; }"), existingToolNames = emptySet())
        }
        assertTrue(e.message!!.contains("缺少工具函数"), "JS 契约：与工具同名的函数必须在场")
    }

    @Test
    fun `语法坏的脚本拒装`() {
        val m = manager()
        assertFailsWith<PluginException> {
            m.installFrom(staging(script = "function broken( {"), existingToolNames = emptySet())
        }
    }

    @Test
    fun `撞现役工具名拒装`() {
        val m = manager()
        val e = assertFailsWith<PluginException> {
            m.installFrom(staging(), existingToolNames = setOf("weather_query"))
        }
        assertTrue(e.message!!.contains("撞名"))
    }

    @Test
    fun `停用后工具面为空且状态跨实例持久`() {
        val m = manager()
        m.installFrom(staging(), existingToolNames = emptySet())
        m.setEnabled("weather", false)
        assertTrue(m.pluginTools().isEmpty(), "停用 = 整包下架")
        val reborn = manager() // 新实例重扫 state.json
        assertTrue(reborn.plugins.value.none { it.enabled }, "启停态落盘持久（跨实例）")
    }

    @Test
    fun `卸载删目录清状态`() {
        val m = manager()
        m.installFrom(staging(), existingToolNames = emptySet())
        m.uninstall("weather")
        assertTrue(m.plugins.value.isEmpty())
        assertTrue(!File(root, "plugins/weather").exists())
    }

    @Test
    fun `zip 暂存解包并可授权安装`() {
        val m = manager()
        val staged = m.stageFromZip(zipOf("manifest.json" to manifestText(), "main.js" to "function weather_query(a) { return 'ok'; }"), File(root, "cache"))
        assertEquals("weather", staged.manifest.id)
        val installed = m.installFrom(staged.stagingDir, existingToolNames = emptySet())
        assertEquals("weather", installed.id)
        assertTrue(!staged.stagingDir.exists(), "安装后清暂存")
    }

    @Test
    fun `zip-slip 条目拒收`() {
        val m = manager()
        val e = assertFailsWith<PluginException> {
            m.stageFromZip(zipOf("../evil.txt" to "pwn"), File(root, "cache"))
        }
        assertTrue(e.message!!.contains("越界"))
    }

    private fun manifestText() =
        """{"id":"weather","name":"天气","version":"1.0.0","tools":[{"name":"weather_query","description":"查询天气"}]}"""

    private fun zipOf(vararg entries: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
