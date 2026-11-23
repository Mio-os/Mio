package com.mine.mio.core.plugin

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.test.assertFailsWith

// manifest 解析与校验契约：合法全字段 / 各类非法拒（可读中文文案）/ 未知权限 fail-closed。
class PluginManifestTest {

    private fun manifestJson(
        id: String = "weather",
        permissions: String = """["http"]""",
        tools: String = """[{"name":"weather_query","description":"查询天气"}]""",
    ) = """
        {
          "id": "$id",
          "name": "天气",
          "version": "1.0.0",
          "description": "查询全球天气",
          "permissions": $permissions,
          "tools": $tools
        }
    """.trimIndent()

    @Test
    fun `合法 manifest 解析全字段`() {
        val m = PluginManifestParser.parse(manifestJson())
        assertEquals("weather", m.id)
        assertEquals("天气", m.name)
        assertEquals(listOf("http"), m.permissions)
        assertEquals(listOf("weather_query"), m.tools.map { it.name })
    }

    @Test
    fun `未知字段容忍`() {
        val m = PluginManifestParser.parse(manifestJson().replace("\"description\"", "\"extra\": 1,\n  \"description\""))
        assertEquals("weather", m.id, "ignoreUnknownKeys：未知字段不炸")
    }

    @Test
    fun `id 非法拒`() {
        assertFailsWith<PluginException> { PluginManifestParser.parse(manifestJson(id = "Bad-Id")) }
        assertFailsWith<PluginException> { PluginManifestParser.parse(manifestJson(id = "1abc")) }
        assertFailsWith<PluginException> { PluginManifestParser.parse(manifestJson(id = "")) }
    }

    @Test
    fun `未知权限拒装——fail-closed`() {
        val e = assertFailsWith<PluginException> {
            PluginManifestParser.parse(manifestJson(permissions = """["file_system"]"""))
        }
        assertTrue(e.message!!.contains("未知权限"), "未知权限给可读文案")
    }

    @Test
    fun `工具名非法或缺描述拒`() {
        assertFailsWith<PluginException> {
            PluginManifestParser.parse(manifestJson(tools = """[{"name":"BadName","description":"x"}]"""))
        }
        assertFailsWith<PluginException> {
            PluginManifestParser.parse(manifestJson(tools = """[{"name":"t1","description":""}]"""))
        }
    }

    @Test
    fun `工具名重复拒`() {
        val e = assertFailsWith<PluginException> {
            PluginManifestParser.parse(
                manifestJson(tools = """[{"name":"t1","description":"a"},{"name":"t1","description":"b"}]"""),
            )
        }
        assertTrue(e.message!!.contains("重复"))
    }

    @Test
    fun `坏 JSON 可读错误`() {
        val e = assertFailsWith<PluginException> { PluginManifestParser.parse("{ not json") }
        assertTrue(e.message!!.contains("解析失败"))
    }

    @Test
    fun `inputSchema 透传JsonObject`() {
        val m = PluginManifestParser.parse(
            manifestJson(
                tools = """
                    [{"name":"t1","description":"d","inputSchema":{"type":"object"}}]
                """.trimIndent(),
            ),
        )
        assertEquals(setOf("type"), m.tools[0].inputSchema.keys)
        assertEquals("\"object\"", m.tools[0].inputSchema["type"].toString())
    }

    @Test
    fun `settings 解析六种类型与默认值`() {
        val m = PluginManifestParser.parse(
            """
            {
              "id": "tg",
              "name": "Telegram",
              "version": "1.0.0",
              "settings": [
                {"key": "bot_token", "label": "Bot Token", "type": "secret", "required": true},
                {"key": "assistant_id", "type": "assistant"},
                {"key": "session_id", "type": "session"},
                {"key": "mode", "type": "select", "default": "mention", "options": ["mention", "all"]},
                {"key": "enabled_flag", "type": "boolean", "default": "true"}
              ]
            }
            """.trimIndent(),
        )
        assertEquals(5, m.settings.size)
        assertEquals(PluginSettingType.SECRET, m.settings[0].type)
        assertEquals("Bot Token", m.settings[0].displayLabel)
        assertEquals("assistant_id", m.settings[1].displayLabel)
        assertEquals(PluginSettingType.ASSISTANT, m.settings[1].type)
        assertEquals(PluginSettingType.SESSION, m.settings[2].type)
        assertEquals(PluginSettingType.SELECT, m.settings[3].type)
        assertEquals(PluginSettingType.BOOLEAN, m.settings[4].type)
    }

    @Test
    fun `settings 键非法重复或 select 缺 options 均拒`() {
        assertFailsWith<PluginException> {
            PluginManifestParser.parse("""{"id":"p","name":"P","version":"1","settings":[{"key":"BadKey"}]}""")
        }
        assertFailsWith<PluginException> {
            PluginManifestParser.parse("""{"id":"p","name":"P","version":"1","settings":[{"key":"k"},{"key":"k"}]}""")
        }
        assertFailsWith<PluginException> {
            PluginManifestParser.parse("""{"id":"p","name":"P","version":"1","settings":[{"key":"m","type":"select"}]}""")
        }
    }
}
