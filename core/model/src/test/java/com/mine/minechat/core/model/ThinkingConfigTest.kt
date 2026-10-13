package com.mine.minechat.core.model

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * ThinkingConfig 占位符替换 / 片段构建语义（对齐 design/demo/think_bodyreq.html 原型）：
 * 空值档 = JsonNull（合并侧摘键）、非空 = JSON 字符串（含转义）、非法模板/越界 = null 不注入；
 * 另加 2026-10-13 起的三协议默认（模板 / 档位表 / 读取回退）。
 */
class ThinkingConfigTest {

    private val levels = listOf(
        ThinkingLevel("关闭", ""),
        ThinkingLevel("低", "low"),
        ThinkingLevel("高", "high"),
    )

    @Test
    fun `关闭档产出 JsonNull 值键`() {
        val body = ThinkingConfig(levels = levels, selectedIndex = 0).buildExtraBody()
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

    // ---- 三协议默认（2026-10-13） ----

    @Test
    fun `OpenAI 默认模板走顶层 reasoning_effort 且默认档为关闭`() {
        val cfg = ProviderType.OpenAI.defaultThinking()
        assertEquals(OPENAI_THINKING_TEMPLATE, cfg.template)
        assertEquals("关闭", cfg.selectedLabel())
        assertEquals(JsonNull, cfg.buildExtraBody()?.get("reasoning_effort"))
    }

    @Test
    fun `Gemini 默认档不发送 thinkingLevel 但恒带 includeThoughts`() {
        val cfg = ProviderType.Google.defaultThinking()
        val nested = cfg.buildExtraBody()
            ?.get("generationConfig")?.jsonObject
            ?.get("thinkingConfig")?.jsonObject
        // 默认档 = 值空 ⇒ JsonNull ⇒ 合并侧递归摘键（此处只验语义，摘键由 MergeJson 单测覆盖）
        assertEquals(JsonNull, nested?.get("thinkingLevel"))
        assertEquals(JsonPrimitive(true), nested?.get("includeThoughts"))
    }

    @Test
    fun `Gemini 五档且默认档名为默认而非关闭`() {
        val cfg = ProviderType.Google.defaultThinking()
        assertEquals(5, cfg.levels.size)
        assertEquals(listOf("默认", "最小", "低", "中", "高"), cfg.levels.map { it.label })
        assertEquals(listOf("", "minimal", "low", "medium", "high"), cfg.levels.map { it.value })
        assertEquals(0, cfg.selectedIndex)
        // 3.1 Pro 等模型不支持关思考 ⇒ 该档不能叫「关闭」（会误导用户以为能关）
        assertTrue(cfg.levels.none { it.label == "关闭" })
    }

    @Test
    fun `Gemini 选中非默认档时产出小写枚举值`() {
        val cfg = ProviderType.Google.defaultThinking().copy(selectedIndex = 3)
        val nested = cfg.buildExtraBody()
            ?.get("generationConfig")?.jsonObject
            ?.get("thinkingConfig")?.jsonObject
        assertEquals(JsonPrimitive("medium"), nested?.get("thinkingLevel")?.jsonPrimitive)
    }

    @Test
    fun `Claude 默认注入 adaptive 思考与摘要显示`() {
        // 用户口径「跟 Gemini 一样，支持最新的，老的让他自己填」：默认走 adaptive（4.6+ 形态），
        // 旧形态 type:enabled + budget_tokens 在 4.7+ 直接 400，故绝不写进默认模板。
        val cfg = ProviderType.Claude.defaultThinking()
        assertTrue(cfg.template.contains("\"adaptive\""))
        assertTrue(cfg.template.contains("\"display\": \"summarized\""))
        assertFalse(cfg.template.contains("budget_tokens"))
        assertFalse(cfg.template.contains("\"enabled\""))
    }

    @Test
    fun `Claude 默认档位渲染 JsonNull 供合并层摘键`() {
        // 「默认」档值为空 ⇒ 渲染字面 null ⇒ 本层保留 JsonNull 键，由 network 的 deepMerge 递归摘除
        // ⇒ 最终请求体不含 effort = 用模型自身默认强度（多数模型 high）。摘键行为见 MergeJsonTest。
        val cfg = ProviderType.Claude.defaultThinking()
        val body = cfg.buildExtraBody()!!.jsonObject
        assertEquals(JsonPrimitive("adaptive"), body["thinking"]?.jsonObject?.get("type")?.jsonPrimitive)
        assertEquals(JsonNull, body["output_config"]?.jsonObject?.get("effort"))
    }

    @Test
    fun `Claude 选中档位写入 effort 小写枚举`() {
        val cfg = ProviderType.Claude.defaultThinking().copy(selectedIndex = 4)
        val effort = cfg.buildExtraBody()!!.jsonObject["output_config"]?.jsonObject?.get("effort")
        assertEquals(JsonPrimitive("xhigh"), effort?.jsonPrimitive)
    }

    @Test
    fun `Claude 档位表覆盖官方 effort 枚举`() {
        // 官方枚举 low/medium/high/xhigh/max + 一档「默认」(null)，共六档。
        assertEquals(
            listOf("", "low", "medium", "high", "xhigh", "max"),
            CLAUDE_THINKING_LEVELS.map { it.value },
        )
    }

    // ---- 读取回退（唯一入口 forType） ----

    @Test
    fun `缺键时回退该协议默认`() {
        val map = emptyMap<ProviderType, ThinkingConfig>()
        assertEquals(ProviderType.Google.defaultThinking(), map.forType(ProviderType.Google))
        assertEquals(ProviderType.Claude.defaultThinking(), map.forType(ProviderType.Claude))
    }

    @Test
    fun `有配置时用配置不回落`() {
        val custom = ProviderType.OpenAI.defaultThinking().copy(selectedIndex = 3)
        val map = mapOf(ProviderType.OpenAI to custom)
        assertEquals(custom, map.forType(ProviderType.OpenAI))
    }

    @Test
    fun `协议未知按 OpenAI 口径兜底`() {
        val map = emptyMap<ProviderType, ThinkingConfig>()
        assertEquals(map.forType(ProviderType.OpenAI), map.forTypeOrDefault(null))
    }
}