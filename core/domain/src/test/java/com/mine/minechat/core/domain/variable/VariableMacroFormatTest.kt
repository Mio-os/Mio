package com.mine.minechat.core.domain.variable

import com.mine.minechat.core.model.MessageVariable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * [VariableMacroFormat] 纯语义测试：`$` 剔除 / JSON.stringify 口径 / YAML 近似 / 包装对象。
 * 权威对照 = JS-Slash-Runner `macro_like.ts:25-27/:96-109/:53`（语义条目见方案 §3.7 修订）。
 */
class VariableMacroFormatTest {

    private fun json(text: String): JsonElement = Json.parseToJsonElement(text)

    private fun obj(vararg pairs: Pair<String, JsonElement>) = JsonObject(pairs.toMap())

    // ===== $ 前缀键深度剔除（omitDeepBy）=====

    @Test
    fun `顶层美元键剔除`() {
        val v = obj("a" to JsonPrimitive(1), "\$meta" to JsonPrimitive(2), "\$internal" to JsonPrimitive(3))
        assertEquals("""{"a":1}""", VariableMacroFormat.omitDollarPrefixed(v).toString())
    }

    @Test
    fun `嵌套对象与数组内递归剔除`() {
        val v = json("""{"a":{"${'$'}meta":1,"b":[{"${'$'}arrayMeta":2,"c":3}]}}""")
        assertEquals("""{"a":{"b":[{"c":3}]}}""", VariableMacroFormat.omitDollarPrefixed(v).toString())
    }

    @Test
    fun `数组标量与非美元下划线键不动`() {
        val v = json("""{"normal_key":[1,"x"],"weird${'$'}name":5}""")
        assertEquals("""{"normal_key":[1,"x"],"weird${'$'}name":5}""", VariableMacroFormat.omitDollarPrefixed(v).toString())
    }

    // ===== JSON.stringify 口径（get_ 宏）=====

    @Test
    fun `字符串带引号数字按JS口径`() {
        assertEquals("\"小明\"", VariableMacroFormat.jsonStringify(JsonPrimitive("小明")))
        assertEquals("2", VariableMacroFormat.jsonStringify(JsonPrimitive(2.0)))
        assertEquals("2.5", VariableMacroFormat.jsonStringify(JsonPrimitive(2.5)))
        assertEquals("-3", VariableMacroFormat.jsonStringify(JsonPrimitive(-3L)))
        assertEquals("true", VariableMacroFormat.jsonStringify(JsonPrimitive(true)))
        assertEquals("null", VariableMacroFormat.jsonStringify(JsonNull))
    }

    @Test
    fun `容器紧凑无空格`() {
        val v = json("""{"a":1,"b":[2,3],"c":{"d":"x"}}""")
        assertEquals("""{"a":1,"b":[2,3],"c":{"d":"x"}}""", VariableMacroFormat.jsonStringify(v))
    }

    @Test
    fun `容器内整数Double重打`() {
        val v = obj("hp" to JsonPrimitive(5.0), "mp" to JsonPrimitive(12.5))
        assertEquals("""{"hp":5,"mp":12.5}""", VariableMacroFormat.jsonStringify(v))
    }

    // ===== YAML 块风格近似（format_ 宏）=====

    @Test
    fun `顶层字符串原样顶层标量直打`() {
        assertEquals("行1\n行2", VariableMacroFormat.yamlFormat(JsonPrimitive("行1\n行2"), quotedStrings = false))
        assertEquals("5", VariableMacroFormat.yamlFormat(JsonPrimitive(5), false))
        assertEquals("null", VariableMacroFormat.yamlFormat(JsonNull, false))
        assertEquals("{}", VariableMacroFormat.yamlFormat(obj(), false))
        assertEquals("[]", VariableMacroFormat.yamlFormat(json("[]"), false))
    }

    @Test
    fun `嵌套映射两空格缩进`() {
        val v = json("""{"hp":5,"主角":{"好感度":10,"等级":2}}""")
        assertEquals("hp: 5\n主角:\n  好感度: 10\n  等级: 2", VariableMacroFormat.yamlFormat(v, false))
    }

    @Test
    fun `值序列与行内对象`() {
        val v = json("""{"列表":[1,"b",{"c":3}]}""")
        assertEquals("列表:\n- 1\n- b\n- c: 3", VariableMacroFormat.yamlFormat(v, false))
    }

    @Test
    fun `多行字符串块字面量`() {
        val v = json("""{"备注":"行1\n行2"}""")
        assertEquals("备注: |-\n  行1\n  行2", VariableMacroFormat.yamlFormat(v, false))
    }

    @Test
    fun `quoted变体字符串值双引号键恒明文`() {
        val v = json("""{"名字":"小明","hp":5}""")
        assertEquals("名字: \"小明\"\nhp: 5", VariableMacroFormat.yamlFormat(v, quotedStrings = true))
    }

    @Test
    fun `quoted变体嵌套多行字符串转义不块化`() {
        val v = json("""{"备注":"行1\n行2"}""")
        assertEquals("备注: \"行1\\n行2\"", VariableMacroFormat.yamlFormat(v, quotedStrings = true))
    }

    @Test
    fun `明文不安全值在非quoted也双引号`() {
        val v = json("""{"描述":"a: b","空串":"","冒号尾":"x:","编号":"0123","开关":"true","空值":"null","分数":"1.5"}""")
        assertEquals(
            "描述: \"a: b\"\n空串: \"\"\n冒号尾: \"x:\"\n编号: \"0123\"\n开关: \"true\"\n空值: \"null\"\n分数: \"1.5\"",
            VariableMacroFormat.yamlFormat(v, false),
        )
    }

    // ===== 包装对象（路径根）=====

    @Test
    fun `包装对象三键尽其所有`() {
        val v = MessageVariable(
            messageId = "m1",
            statData = """{"hp":5}""",
            displayData = "展示",
            initializedLorebooks = """{"书1":[]}""",
        )
        assertEquals(
            """{"stat_data":{"hp":5},"display_data":"展示","initialized_lorebooks":{"书1":[]}}""",
            VariableMacroFormat.wrapVariables(v).toString(),
        )
    }

    @Test
    fun `M1缺delta与schema空display缺席解析失败落null`() {
        // 真正解析不了（未闭合流式）；「垃圾{{{」会被 YAML 层读成纯标量串（合法 YAML）
        val v = MessageVariable(messageId = "m1", statData = "hp: [1, 2", initializedLorebooks = "")
        assertEquals(
            """{"stat_data":null,"initialized_lorebooks":null}""",
            VariableMacroFormat.wrapVariables(v).toString(),
        )
    }
}