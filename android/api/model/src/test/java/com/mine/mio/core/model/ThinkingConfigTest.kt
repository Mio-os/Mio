package com.mine.mio.core.model

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

// ThinkingConfig 占位符替换 / 内置默认空档中性化 / 自定义模板保留语义单测
class ThinkingConfigTest {

    private val levels = listOf(
        ThinkingLevel("关闭", ""),
        ThinkingLevel("低", "low"),
        ThinkingLevel("高", "high"),
    )

    @Test
    fun `内置默认模板在空值档位中性化返回 null`() {
        for (type in ProviderType.entries) {
            val cfg = ThinkingConfig.defaultFor(type)
            assertEquals(0, cfg.selectedIndex)
            assertNull(cfg.buildExtraBody(), "default blank level for $type must neutralize to null")
        }
        // 空白/换行/压缩格式差异的已存库旧默认模板同样中性化返回 null
        val compactGoogle = ThinkingConfig(
            template = """{"generationConfig":{"thinkingConfig":{"thinkingLevel":${'$'}think,"includeThoughts":true}}}""",
            levels = GOOGLE_THINKING_LEVELS,
            selectedIndex = 0,
        )
        assertNull(compactGoogle.buildExtraBody())
        val crlfClaude = ThinkingConfig(
            template = CLAUDE_THINKING_TEMPLATE.replace("\n", "\r\n"),
            levels = CLAUDE_THINKING_LEVELS,
            selectedIndex = 0,
        )
        assertNull(crlfClaude.buildExtraBody())
        val legacyGoogle = ThinkingConfig(
            template = """{"generationConfig":{"thinkingConfig":{"thinkingLevel":${'$'}think}}}""",
            levels = GOOGLE_THINKING_LEVELS,
            selectedIndex = 0,
        )
        assertNull(legacyGoogle.buildExtraBody())
        val legacyClaude = ThinkingConfig(
            template = "{\r\n  \"thinking\": { \"type\": \"adaptive\" },\r\n  \"output_config\": { \"effort\": ${'$'}think }\r\n}",
            levels = CLAUDE_THINKING_LEVELS,
            selectedIndex = 0,
        )
        assertNull(legacyClaude.buildExtraBody())
    }

    @Test
    fun `用户自定义模板在空值档位仍产出 JsonNull 值键保留自定义字段`() {
        val custom = ThinkingConfig(
            template = """{"custom_flag": true, "reasoning_effort": ${'$'}think}""",
            levels = levels,
            selectedIndex = 0,
        )
        val body = custom.buildExtraBody()
        assertEquals(JsonPrimitive(true), body?.get("custom_flag")?.jsonPrimitive)
        assertEquals(JsonNull, body?.get("reasoning_effort"))
    }

    @Test
    fun `非空档产出字符串值`() {
        val body = ThinkingConfig(levels = levels, selectedIndex = 1).buildExtraBody()
        assertEquals(JsonPrimitive("low"), body?.get("reasoning_effort")?.jsonPrimitive)
    }

    @Test
    fun `任意占位符名都被替换为同一值`() {
        val config = ThinkingConfig(
            template = """{"a": ${'$'}think, "b": ${'$'}whatever}""",
            levels = levels,
            selectedIndex = 2,
        )
        val body = config.buildExtraBody()
        assertEquals(JsonPrimitive("high"), body?.get("a")?.jsonPrimitive)
        assertEquals(JsonPrimitive("high"), body?.get("b")?.jsonPrimitive)
    }

    @Test
    fun `值含引号与反斜杠时正确转义`() {
        val config = ThinkingConfig(
            template = """{"k": ${'$'}think}""",
            levels = listOf(ThinkingLevel("怪值", """a"b\c""")),
            selectedIndex = 0,
        )
        val body = config.buildExtraBody()
        assertEquals("""a"b\c""", body?.get("k")?.jsonPrimitive?.content)
    }

    @Test
    fun `非法模板返回 null 不注入`() {
        val config = ThinkingConfig(template = "{oops", levels = levels, selectedIndex = 1)
        assertNull(config.buildExtraBody())
    }

    @Test
    fun `顶层非对象返回 null 不注入`() {
        val config = ThinkingConfig(template = "[1, 2]", levels = levels, selectedIndex = 1)
        assertNull(config.buildExtraBody())
    }

    @Test
    fun `选中下标越界返回 null 且预览原样回模板`() {
        val config = ThinkingConfig(levels = levels, selectedIndex = 9)
        assertNull(config.buildExtraBody())
        assertEquals(OPENAI_THINKING_TEMPLATE, config.renderBody())
    }

    @Test
    fun `预览文本 = 占位符替换后的模板原文`() {
        val config = ThinkingConfig(
            template = """{"reasoning_effort": ${'$'}think}""",
            levels = levels,
            selectedIndex = 0,
        )
        assertEquals("""{"reasoning_effort": null}""", config.renderBody())
    }

    @Test
    fun `嵌套对象模板可解析`() {
        val config = ThinkingConfig(
            template = """{"generationConfig": {"thinkingConfig": {"mode": ${'$'}think}}}""",
            levels = levels,
            selectedIndex = 2,
        )
        val nested = config.buildExtraBody()
            ?.get("generationConfig")?.jsonObject
            ?.get("thinkingConfig")?.jsonObject
        assertEquals(JsonPrimitive("high"), nested?.get("mode")?.jsonPrimitive)
    }

    // ---- 五协议默认 ----

    @Test
    fun `OpenAI 默认模板走顶层 reasoning_effort 且默认档为关闭并中性化`() {
        val cfg = ProviderType.OpenAI.defaultThinking()
        assertEquals(OPENAI_THINKING_TEMPLATE, cfg.template)
        assertEquals("关闭", cfg.selectedLabel())
        assertNull(cfg.buildExtraBody())
        assertEquals(
            JsonPrimitive("medium"),
            cfg.copy(selectedIndex = 2).buildExtraBody()?.get("reasoning_effort")?.jsonPrimitive,
        )
    }

    @Test
    fun `Gemini 六档保留极高 xhigh 且默认档中性化、非默认档产出小写枚举值`() {
        val cfg = ProviderType.Google.defaultThinking()
        assertEquals(6, cfg.levels.size)
        assertEquals(listOf("默认", "最小", "低", "中", "高", "极高"), cfg.levels.map { it.label })
        assertEquals(listOf("", "minimal", "low", "medium", "high", "xhigh"), cfg.levels.map { it.value })
        assertEquals(0, cfg.selectedIndex)
        assertTrue(cfg.levels.none { it.label == "关闭" })
        assertNull(cfg.buildExtraBody())

        val nested = cfg.copy(selectedIndex = 5).buildExtraBody()
            ?.get("generationConfig")?.jsonObject
            ?.get("thinkingConfig")?.jsonObject
        assertEquals(JsonPrimitive("xhigh"), nested?.get("thinkingLevel")?.jsonPrimitive)
        assertEquals(JsonPrimitive(true), nested?.get("includeThoughts")?.jsonPrimitive)
    }

    @Test
    fun `GeminiInteractions 默认档中性化且非默认档产出蛇形 generation_config`() {
        val cfg = ThinkingConfig.defaultFor(ProviderType.GeminiInteractions)
        assertEquals(GEMINI_INTERACTIONS_THINKING_TEMPLATE, cfg.template)
        assertEquals(listOf("", "minimal", "low", "medium", "high", "xhigh"), cfg.levels.map { it.value })
        assertNull(cfg.buildExtraBody())

        val nested = cfg.copy(selectedIndex = 3).buildExtraBody()
            ?.get("generation_config")?.jsonObject
        assertEquals(JsonPrimitive("medium"), nested?.get("thinking_level")?.jsonPrimitive)
        assertEquals(JsonPrimitive("auto"), nested?.get("thinking_summaries")?.jsonPrimitive)
    }

    @Test
    fun `Claude 默认注入 adaptive 模板，空档中性化且选中档位写入 effort 小写枚举`() {
        val cfg = ProviderType.Claude.defaultThinking()
        assertTrue(cfg.template.contains("\"adaptive\""))
        assertTrue(cfg.template.contains("\"display\": \"summarized\""))
        assertFalse(cfg.template.contains("budget_tokens"))
        assertFalse(cfg.template.contains("\"enabled\""))
        assertNull(cfg.buildExtraBody())

        val body = cfg.copy(selectedIndex = 4).buildExtraBody()!!.jsonObject
        assertEquals(JsonPrimitive("adaptive"), body["thinking"]?.jsonObject?.get("type")?.jsonPrimitive)
        assertEquals(JsonPrimitive("xhigh"), body["output_config"]?.jsonObject?.get("effort")?.jsonPrimitive)
        assertEquals(
            listOf("", "low", "medium", "high", "xhigh", "max"),
            CLAUDE_THINKING_LEVELS.map { it.value },
        )
    }
}
