package com.mine.minechat.core.domain.prompt.macro.engine

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals

// 词法器 golden 对拍：用 ST 官方 e2e 收割的 74 例逐字节验证 [MacroLexer] 的 tokens 与 errors。
class MacroLexerGoldenTest {

    private fun resource(name: String): String =
        requireNotNull(javaClass.classLoader.getResourceAsStream("macro-engine/$name")) { name }
            .readBytes().decodeToString()

    private val golden = Json.parseToJsonElement(resource("macro_lexer_golden.json")).jsonArray

    private val tokenNameMap: Map<String, String> =
        Json.parseToJsonElement(resource("token_name_map.json")).jsonObject
            .mapValues { it.value.jsonPrimitive.content }

    // 映射文件必须与枚举完全一致，漂移即失败。
    @Test
    fun tokenNameMapMirrorsTokenTypeEnum() {
        assertEquals(MacroTokenType.entries.associate { it.name to it.stName }, tokenNameMap)
    }

    @Test
    fun lexerGolden74Cases() {
        assertEquals(74, golden.size, "Gate L 用例数")
        for (element in golden) {
            val case = element.jsonObject
            val input = case.getValue("input").jsonPrimitive.content
            val label = "${case.getValue("suite").jsonPrimitive.content} > " +
                "${case.getValue("name").jsonPrimitive.content} input=[$input]"
            val result = MacroLexer.tokenize(input)

            val expectedTokens = case.getValue("tokens").jsonArray.map { t ->
                val o = t.jsonObject
                o.getValue("type").jsonPrimitive.content to o.getValue("text").jsonPrimitive.content
            }
            val actualTokens = result.tokens.map { tokenNameMap.getValue(it.type.name) to it.text }
            assertEquals(expectedTokens, actualTokens, "$label tokens")

            val expectedErrors = case["errors"]?.jsonArray
            if (expectedErrors != null) {
                val expected = expectedErrors.map { e ->
                    val o = e.jsonObject
                    mapOf(
                        "offset" to o.getValue("offset").jsonPrimitive.int,
                        "line" to o.getValue("line").jsonPrimitive.int,
                        "column" to o.getValue("column").jsonPrimitive.int,
                        "length" to o.getValue("length").jsonPrimitive.int,
                        "message" to o.getValue("message").jsonPrimitive.content,
                    )
                }
                val actual = result.errors.map {
                    mapOf(
                        "offset" to it.offset,
                        "line" to it.line,
                        "column" to it.column,
                        "length" to it.length,
                        "message" to it.message,
                    )
                }
                assertEquals(expected, actual, "$label errors")
            }
        }
    }
}
