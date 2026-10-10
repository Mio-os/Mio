package com.mine.minechat.core.domain.prompt.macro

import com.mine.minechat.core.model.MessageVariable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * MVU 宿主变量宏端到端（门面 → 引擎 → [MvuVariableMacros] 三形态）。
 * 权威对照 = JS-Slash-Runner `macro_like.ts:29-118` + `variables.ts:70`：
 *  - 路径根 = 整份包装（`stat_data.…` 写法）；
 *  - `$` 前缀键深度剔除后才出宏；
 *  - get = 字符串原样/其余 JSON.stringify（miss ⇒ "null"）；
 *  - format = YAML 近似 + 换行垫「宏列」空格；quoted = 字符串值双引号；
 *  - 无变量链 ≡ 宿主「该消息无 variables ⇒ {}」（`variables.ts:70`）⇒ 一切路径 miss。
 */
class MvuVariableMacrosTest {

    private fun wrapper(statData: String): MessageVariable = MessageVariable(
        messageId = "m1",
        statData = statData,
        initializedLorebooks = """{"书1":[]}""",
    )

    private fun resolverOf(statData: String): TavernMacroResolver =
        TavernMacroResolver(MacroContext(messageVariables = wrapperJson(statData)))

    private fun wrapperJson(statData: String): JsonElement =
        Json.parseToJsonElement("""{"stat_data":$statData,"initialized_lorebooks":{"书1":[]}}""")

    // ===== get_message_variable =====

    @Test
    fun `get字符串值原样`() {
        val r = resolverOf("""{"名字":"小明"}""")
        assertEquals("小明", r.apply("{{get_message_variable::stat_data.名字}}"))
    }

    @Test
    fun `get数值与容器JSON`() {
        val r = resolverOf("""{"hp":5,"主角":{"好感度":10}}""")
        assertEquals("5", r.apply("{{get_message_variable::stat_data.hp}}"))
        assertEquals("""{"好感度":10}""", r.apply("{{get_message_variable::stat_data.主角}}"))
    }

    @Test
    fun `get容器内整数Double按JS口径`() {
        val r = resolverOf("""{"hp":5.0}""")
        assertEquals("5", r.apply("{{get_message_variable::stat_data.hp}}"))
    }

    @Test
    fun `get缺路径与空路径`() {
        val r = resolverOf("""{"hp":5}""")
        assertEquals("null", r.apply("{{get_message_variable::stat_data.不存在}}"))
        assertEquals("null", r.apply("{{get_message_variable::delta_data.x}}"))
        // 空路径 = lodash isKey('') ⇒ 字面量键 '' ⇒ 必 miss（宿主实测同判）
        assertEquals("null", r.apply("{{get_message_variable::}}"))
        // 无 :: 裸宏：宿主正则不匹配留原文；本端按空路径 miss ⇒ "null"（已记偏差）
        assertEquals("null", r.apply("{{get_message_variable}}"))
    }

    @Test
    fun `get美元键剔除`() {
        val r = resolverOf("""{"主角":{"${'$'}meta":"私账","好感度":10}}""")
        assertEquals("""{"好感度":10}""", r.apply("{{get_message_variable::stat_data.主角}}"))
    }

    @Test
    fun `get数组下标`() {
        val r = resolverOf("""{"列表":["甲","乙"]}""")
        assertEquals("乙", r.apply("{{get_message_variable::stat_data.列表[1]}}"))
    }

    @Test
    fun `get路径HTML实体unescape`() {
        val r = resolverOf("""{"a&b":1}""")
        assertEquals("1", r.apply("{{get_message_variable::stat_data.a&amp;b}}"))
    }

    @Test
    fun `get大小写不敏感`() {
        val r = resolverOf("""{"名字":"小明"}""")
        assertEquals("小明", r.apply("{{Get_Message_Variable::stat_data.名字}}"))
    }

    @Test
    fun `无变量链等于空包装一切miss`() {
        val r = TavernMacroResolver(MacroContext())
        assertEquals("null", r.apply("{{get_message_variable::stat_data.hp}}"))
    }

    // ===== format_message_variable =====

    @Test
    fun `format嵌套映射YAML`() {
        val r = resolverOf("""{"hp":5,"主角":{"好感度":10}}""")
        assertEquals(
            "hp: 5\n主角:\n  好感度: 10",
            r.apply("{{format_message_variable::stat_data}}"),
        )
    }

    @Test
    fun `format顶层字符串原样`() {
        val r = resolverOf("""{"备注":"一句话"}""")
        assertEquals("一句话", r.apply("{{format_message_variable::stat_data.备注}}"))
    }

    @Test
    fun `format换行垫宏列空格`() {
        val r = resolverOf("""{"hp":5,"主角":{"好感度":10}}""")
        // 「状态: 」前缀 4 单位（UTF-16 口径与 JS prefix.length 同源）⇒ 续行垫 4 空格
        assertEquals(
            "状态: hp: 5\n    主角:\n      好感度: 10",
            r.apply("状态: {{format_message_variable::stat_data}}"),
        )
    }

    @Test
    fun `format行首零垫与多行块字面量`() {
        val r = resolverOf("""{"备注":"行1\n行2"}""")
        assertEquals("备注: |-\n  行1\n  行2", r.apply("{{format_message_variable::stat_data}}"))
    }

    @Test
    fun `format序列`() {
        val r = resolverOf("""{"列表":[1,"b"]}""")
        assertEquals("列表:\n- 1\n- b", r.apply("{{format_message_variable::stat_data}}"))
    }

    @Test
    fun `format缺路径null`() {
        val r = resolverOf("""{"hp":5}""")
        assertEquals("null", r.apply("{{format_message_variable::stat_data.不存在}}"))
    }

    @Test
    fun `format会被误读的字符串值强制引号`() {
        val r = resolverOf("""{"编号":"0123","开关":"true","空值":"null","分数":"1.5"}""")
        assertEquals(
            "编号: \"0123\"\n开关: \"true\"\n空值: \"null\"\n分数: \"1.5\"",
            r.apply("{{format_message_variable::stat_data}}"),
        )
    }

    // ===== format_message_variable_quoted =====

    @Test
    fun `quoted字符串值双引号`() {
        val r = resolverOf("""{"名字":"小明","hp":5}""")
        assertEquals("名字: \"小明\"\nhp: 5", r.apply("{{format_message_variable_quoted::stat_data}}"))
    }

    @Test
    fun `quoted多行字符串转义`() {
        val r = resolverOf("""{"备注":"行1\n行2"}""")
        assertEquals("备注: \"行1\\n行2\"", r.apply("{{format_message_variable_quoted::stat_data}}"))
    }

    @Test
    fun `quoted与format同前缀垫片`() {
        val r = resolverOf("""{"名字":"小明"}""")
        assertEquals("前缀 名字: \"小明\"", r.apply("前缀 {{format_message_variable_quoted::stat_data}}"))
    }

    // ===== 与引擎既有语义的共存 =====

    @Test
    fun `与其余ST宏同文共存`() {
        val r = resolverOf("""{"名字":"小明"}""")
        val ctx = MacroContext(user = "测试者", messageVariables = wrapperJson("""{"名字":"小明"}"""))
        val r2 = TavernMacroResolver(ctx)
        assertEquals(
            "测试者认识小明",
            r2.apply("{{user}}认识{{get_message_variable::stat_data.名字}}"),
        )
        assertEquals("认识小明", r.apply("认识{{get_message_variable::stat_data.名字}}"))
    }
}