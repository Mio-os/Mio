package com.mine.mio.core.plugin

import kotlinx.coroutines.runBlocking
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

    private fun manager() = PluginManager(File(root, "plugins"), jsEngine = NodeTestJsEngine())

    // 生成区形态：workenv/envs/<id>/{meta.json, files/<插件id>/...}（files 根整区一插件也收）。
    private fun managerWithDevEnv(): PluginManager {
        val env = File(root, "workenv/envs/env1").apply { mkdirs() }
        File(env, "meta.json").writeText("""{"id":"env1","name":"主工作区"}""")
        val ws = File(env, "files/weather").apply { mkdirs() }
        File(ws, "manifest.json").writeText(manifestText())
        File(ws, "main.js").writeText("async function weather_query(a) { return 'ok'; }")
        return PluginManager(File(root, "plugins"), devEnvsRoot = File(root, "workenv/envs"), jsEngine = NodeTestJsEngine())
    }

    @Test
    fun `生成区扫描收候选且带 env 名`() = runBlocking {
        val m = managerWithDevEnv()
        val found = m.scanDevPlugins()
        assertEquals(1, found.size)
        assertEquals("weather", found[0].manifest.id)
        assertEquals("主工作区", found[0].envName, "env 名取 meta.json 的 name")
    }

    @Test
    fun `生成区安装保留源目录——重装即升级`() = runBlocking {
        val m = managerWithDevEnv()
        val dev = m.scanDevPlugins()[0]
        m.installFrom(dev.dir, existingToolNames = emptySet(), removeSource = false)
        assertEquals(1, m.plugins.value.size)
        assertTrue(dev.dir.exists(), "生成区源目录保留（源码真相，重装 = 升级）")
        assertEquals(1, m.plugins.value.count { it.manifest.id == "weather" })
    }

    @Test
    fun `生成区坏 manifest 跳过不炸`() = runBlocking {
        val env = File(root, "workenv/envs/env1/files/broken").apply { mkdirs() }
        File(env, "manifest.json").writeText("{ not json")
        File(env, "main.js").writeText("function x(a){return 1;}")
        val m = PluginManager(File(root, "plugins"), devEnvsRoot = File(root, "workenv/envs"))
        assertTrue(m.scanDevPlugins().isEmpty(), "坏 manifest 不进候选")
    }

    @Test
    fun `无生成区根时扫描恒空`() = runBlocking {
        val m = PluginManager(File(root, "plugins"))
        assertTrue(m.scanDevPlugins().isEmpty())
    }

    @Test
    fun `合法安装落地且工具面可见`() = runBlocking {
        val m = manager()
        val manifest = m.installFrom(staging(), existingToolNames = emptySet())
        assertEquals("weather", manifest.id)
        assertEquals(1, m.plugins.value.size)
        assertEquals(listOf("weather_query"), m.pluginTools().map { it.definition.name })
    }

    @Test
    fun `缺工具函数的脚本拒装——干跑在场检查`() = runBlocking {
        val m = manager()
        val e = assertFailsWith<PluginException> {
            m.installFrom(staging(script = "function not_the_declared_one(a) { return 1; }"), existingToolNames = emptySet())
        }
        assertTrue(e.message!!.contains("缺少工具函数"), "JS 契约：与工具同名的函数必须在场")
    }

    @Test
    fun `语法坏的脚本拒装`() = runBlocking {
        val m = manager()
        assertFailsWith<PluginException> {
            m.installFrom(staging(script = "function broken( {"), existingToolNames = emptySet())
        }
        Unit
    }

    @Test
    fun `撞现役工具名拒装`() = runBlocking {
        val m = manager()
        val e = assertFailsWith<PluginException> {
            m.installFrom(staging(), existingToolNames = setOf("weather_query"))
        }
        assertTrue(e.message!!.contains("撞名"))
    }

    @Test
    fun `停用后工具面为空且状态跨实例持久`() = runBlocking {
        val m = manager()
        m.installFrom(staging(), existingToolNames = emptySet())
        m.setEnabled("weather", false)
        assertTrue(m.pluginTools().isEmpty(), "停用 = 整包下架")
        val reborn = manager() // 新实例重扫 state.json
        assertTrue(reborn.plugins.value.none { it.enabled }, "启停态落盘持久（跨实例）")
    }

    @Test
    fun `卸载删目录清状态`() = runBlocking {
        val m = manager()
        m.installFrom(staging(), existingToolNames = emptySet())
        m.uninstall("weather")
        assertTrue(m.plugins.value.isEmpty())
        assertTrue(!File(root, "plugins/weather").exists())
    }

    @Test
    fun `zip 暂存解包并可授权安装`() = runBlocking {
        val m = manager()
        val staged = m.stageFromZip(zipOf("manifest.json" to manifestText(), "main.js" to "function weather_query(a) { return 'ok'; }"), File(root, "cache"))
        assertEquals("weather", staged.manifest.id)
        val installed = m.installFrom(staged.stagingDir, existingToolNames = emptySet(), removeSource = true)
        assertEquals("weather", installed.id)
        assertTrue(!staged.stagingDir.exists(), "安装后清暂存")
    }

    @Test
    fun `zip-slip 条目拒收`() = runBlocking {
        val m = manager()
        val e = assertFailsWith<PluginException> {
            m.stageFromZip(zipOf("../evil.txt" to "pwn"), File(root, "cache"))
        }
        assertTrue(e.message!!.contains("越界"))
    }

    @Test
    fun `同名插件覆盖升级不自撞名且保留配置与KV`() = runBlocking {
        val m = manager()
        m.installFrom(staging(), existingToolNames = emptySet(), removeSource = false)
        m.setConfigValue("weather", "api_key", "secret-123")
        m.storage.kvSet("weather", "offset", "42")

        val v2 = File(root, "staging/weather-v2").apply { mkdirs() }
        File(v2, "manifest.json").writeText(
            """{"id":"weather","name":"天气","version":"2.0.0","permissions":["http"],"tools":[{"name":"weather_query","description":"查询天气v2"}]}""",
        )
        File(v2, "main.js").writeText("function weather_query(a) { return 'v2'; }")

        // existingToolNames 含自身现役工具名 weather_query 时仍可顺利升级
        val upgraded = m.installFrom(v2, existingToolNames = setOf("weather_query", "other_tool"))
        assertEquals("2.0.0", upgraded.version)
        assertEquals("secret-123", m.configValues("weather")["api_key"], "覆盖升级不得冲掉用户配置")
        assertEquals("42", m.storage.kvGet("weather", "offset"), "覆盖升级不得冲掉插件 KV")

        // 卸载后私有数据一并清理
        m.uninstall("weather")
        assertTrue(m.configValues("weather").isEmpty())
        assertEquals(null, m.storage.kvGet("weather", "offset"))
    }

    @Test
    fun `随包 skills 目录随启停与卸载动态生效`() = runBlocking {
        val dir = staging()
        val skillDir = File(dir, "skills/weather_style").apply { mkdirs() }
        File(skillDir, "SKILL.md").writeText("---\nname: weather_style\ndescription: 天气播报风格\n---\n简洁输出")

        val m = manager()
        m.installFrom(dir, existingToolNames = emptySet())
        assertEquals(listOf("weather_style"), m.plugins.value.first().skillNames)
        assertEquals(1, m.enabledSkillDirs().size)

        m.setEnabled("weather", false)
        assertTrue(m.enabledSkillDirs().isEmpty(), "停用后随包技能下架")

        m.setEnabled("weather", true)
        assertEquals(1, m.enabledSkillDirs().size)
    }

    @Test
    fun `高危权限插件未二次确认必被拒装且确认后可成功安装`() = runBlocking {
        val dir = File(root, "staging/high-risk").apply { mkdirs() }
        File(dir, "manifest.json").writeText(
            """{"id":"hr_demo","name":"高危示例","version":"1.0.0","permissions":["providers.read"],"tools":[{"name":"hr_tool","description":"读取"}]}""",
        )
        File(dir, "main.js").writeText("function hr_tool() { return 'ok'; }")
        val m = manager()
        // 反例：默认 confirmHighRisk=false 必拦截
        assertFailsWith<PluginException> {
            m.installFrom(dir, existingToolNames = emptySet(), removeSource = false)
        }
        assertTrue(m.plugins.value.none { it.manifest.id == "hr_demo" })
        // 正例：confirmHighRisk=true 放行
        val installed = m.installFrom(dir, existingToolNames = emptySet(), removeSource = false, confirmHighRisk = true)
        assertEquals("hr_demo", installed.id)
    }

    @Test
    fun `Agent Plugins 1_0_0 标准包可直接预检与安装`() = runBlocking {
        val badDir = File(root, "staging/std-bad-schema").apply { mkdirs() }
        File(badDir, "plugin.json").writeText("""{"name":"bad_demo","version":"1.0.0"}""")
        val m = manager()
        // 反例：缺少 Agent Plugins 1.0.0 $schema 必拒装
        assertFailsWith<PluginException> {
            m.installFrom(badDir, existingToolNames = emptySet(), removeSource = false)
        }

        val dir = File(root, "staging/std-100").apply {
            resolve("com.mine.mio").mkdirs()
            resolve("skills/demo_skill").mkdirs()
        }
        File(dir, "plugin.json").writeText(
            """{"${'$'}schema":"https://agent-plugins.org/schemas/1.0.0/plugin.json","name":"std_demo","version":"1.2.3","description":"Agent Plugins 1.0.0 测试包"}""",
        )
        File(dir, "com.mine.mio/extension.json").writeText(
            """{"id":"std_demo","displayName":"标准包","permissions":["http:api.example.com"],"tools":[{"name":"std_ping","description":"ping"}]}""",
        )
        File(dir, "com.mine.mio/main.js").writeText("function std_ping() { return 'pong'; }")
        File(dir, "skills/demo_skill/SKILL.md").writeText("---\nname: demo_skill\ndescription: demo\n---\nhi")
        val manifest = m.installFrom(dir, existingToolNames = emptySet(), removeSource = false)
        assertEquals("std_demo", manifest.id)
        assertEquals("1.2.3", manifest.version)
        assertEquals(listOf("demo_skill"), m.plugins.value.first { it.manifest.id == "std_demo" }.skillNames)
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
