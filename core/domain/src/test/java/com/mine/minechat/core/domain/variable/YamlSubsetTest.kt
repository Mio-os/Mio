package com.mine.minechat.core.domain.variable

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * [YamlSubset] 的行为测试：**块结构**是重点（initvar / YAML 形补丁的实战全集），
 * 标量打字的细则在 [YamlScalars]（此处只验到「打对类型」粒度）。
 *
 * 断言一律走 `Json.parseToJsonElement` 之后的比较（键序无关），避免把 LinkedHashMap 的
 * 插入序写死进用例。
 */
class YamlSubsetTest {

    private fun yaml(text: String) = YamlSubset.parseOrNull(text.trimIndent())

    private fun obj(text: String): JsonObject = yaml(text) as JsonObject

    private fun assertParsed(expected: String, text: String) {
        val actual = yaml(text) ?: throw AssertionError("解析失败：$text")
        assertEquals(Json.parseToJsonElement(expected), actual, "原文：\n$text")
    }

    @Test
    fun `块映射与嵌套`() {
        assertParsed("""{"主角":{"好感度":0,"名字":"阿明"}}""", "主角:\n  好感度: 0\n  名字: 阿明")
    }

    @Test
    fun `值序列与键同缩进`() {
        // YAML 合法写法：序列短横线与父键同缩进
        assertParsed("""{"items":["a","b"]}""", "items:\n- a\n- b")
    }

    @Test
    fun `值序列更深缩进`() {
        assertParsed("""{"items":["a","b"]}""", "items:\n  - a\n  - b")
    }

    @Test
    fun `序列项里行内起映射`() {
        assertParsed(
            """[{"op":"delta","path":"/hp","value":2}]""",
            "- op: delta\n  path: /hp\n  value: 2",
        )
    }

    @Test
    fun `嵌套序列`() {
        assertParsed("""{"a":[[1,2],[3]]}""", "a:\n- - 1\n  - 2\n- - 3")
    }

    @Test
    fun `裸短横线后接更深块`() {
        assertParsed("""[{"x":1}]""", "-\n  x: 1")
    }

    @Test
    fun `裸标量打字`() {
        assertEquals(JsonPrimitive(5L), obj("a: 5")["a"])
        assertEquals(JsonPrimitive(-3.5), obj("a: -3.5")["a"])
        assertEquals(JsonPrimitive(true), obj("a: True")["a"])
        assertEquals(JsonNull, obj("a: null")["a"])
        assertEquals(JsonNull, obj("a: ~")["a"])
        assertEquals(JsonPrimitive(5L), obj("a: +5")["a"]) // YAML 1.2 core 收正号整数
        assertEquals(JsonPrimitive("hello world"), obj("a: hello world")["a"])
    }

    @Test
    fun `单引号与双引号`() {
        assertEquals(JsonPrimitive("it's"), obj("""a: 'it''s'""")["a"])
        assertEquals(JsonPrimitive("a\nb"), obj("""a: "a\nb"""")["a"])
        assertEquals(JsonPrimitive("水"), obj("""a: "水"""")["a"])
    }

    @Test
    fun `注释与引号内的井号`() {
        assertParsed("""{"a":"x #y","b":1}""", "a: 'x #y' # 真注释\nb: 1")
    }

    @Test
    fun `块字面量 clip 与 strip`() {
        assertEquals(JsonPrimitive("一行\n两行\n"), obj("note: |\n  一行\n  两行")["note"])
        assertEquals(JsonPrimitive("一行\n两行"), obj("note: |-\n  一行\n  两行")["note"])
    }

    @Test
    fun `流式值走 JSON5`() {
        assertParsed("""{"a":{"x":1,"y":[1,2]}}""", "a: {x: 1, y: [1, 2]}")
    }

    @Test
    fun `流式裸词补引号`() {
        // YAML 合法、JSON5 不合法的 `[a, b]`：补引号后过 JSON5
        assertParsed("""{"tags":["a","b"],"m":{"k":"v"}}""", "tags: [a, b]\nm: {k: v}")
    }

    @Test
    fun `根是流式整行`() {
        assertEquals(JsonArray(listOf(JsonPrimitive(1), JsonPrimitive(2))), yaml("[1, 2]"))
    }

    @Test
    fun `文档头尾与键内冒号`() {
        assertParsed("""{"url":"http://x"}""", "---\nurl: http://x\n...")
    }

    @Test
    fun `重复键后者覆盖`() {
        assertParsed("""{"a":2}""", "a: 1\na: 2")
    }

    @Test
    fun `制表符缩进失败`() {
        assertNull(yaml("a:\n\tb: 1"))
    }

    @Test
    fun `折叠块不支持`() {
        assertNull(yaml("note: >\n  一行"))
    }

    @Test
    fun `锚点不支持`() {
        assertNull(yaml("a: &anchor 1"))
        assertNull(yaml("a: *anchor"))
    }

    @Test
    fun `缩进错乱剩行失败`() {
        // 第二行比键浅、又不是同级 ⇒ 解析后必有剩行 ⇒ 整体 null（不静默丢内容）
        assertNull(yaml("a:\n  b: 1\n c: 2"))
    }

    @Test
    fun `多行裸标量不支持`() {
        assertNull(yaml("a: 一行\n  续行"))
    }

    @Test
    fun `空文本失败`() {
        assertNull(YamlSubset.parseOrNull("   \n\n"))
    }

    @Test
    fun `根缩进整体偏移也接受`() {
        assertParsed("""{"a":1}""", "  a: 1")
    }
}