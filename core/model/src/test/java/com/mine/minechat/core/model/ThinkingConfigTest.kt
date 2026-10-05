package com.mine.minechat.core.model

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * ThinkingConfig 占位符替换 / 片段构建语义（对齐 design/demo/think_bodyreq.html 原型）：
 * 空值档 = JsonNull（合并侧跳过）、非空 = JSON 字符串（含转义）、非法模板/越界 = null 不注入。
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
        assertEquals(DEFAULT_THINKING_TEMPLATE, config.renderBody())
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
}
