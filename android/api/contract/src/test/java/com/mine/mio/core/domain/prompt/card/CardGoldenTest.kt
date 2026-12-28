package com.mine.mio.core.domain.prompt.card

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.util.Base64

// golden 单测：读 card_golden.json（7 用例，Python 合成），走 CharacterCardJsonParser 完整容器层
// 逐字节断言 7 字段 / 内嵌书 / 内嵌正则，与 Python 基准对拍。
// 2026-11-11 卡字段裁剪：只对拍保留七字段（系统指令/附加信息等九项已退役）。
class CardGoldenTest {

    private val cases: JsonArray = Json.parseToJsonElement(
        javaClass.classLoader.getResourceAsStream("card/card_golden.json")!!
            .reader(Charsets.UTF_8).readText()
    ).jsonArray

    @Test
    fun `all cases match python golden`() {
        assertEquals(7, cases.size)
        for (case in cases) runCase(case.jsonObject)
    }

    private fun runCase(c: JsonObject) {
        val id = c.str("id")
        val bytes = Base64.getDecoder().decode(c.str("fileBase64"))
        val parsed = CharacterCardJsonParser.parse(c.str("fileName"), bytes)
        val expect = c["expect"]!!.jsonObject
        assertFields(id, expect["fields"]!!.jsonObject, parsed.fields)
        assertScripts(id, expect["scripts"]!!.jsonArray, parsed.regexScripts)
    }

    private fun assertFields(id: String, e: JsonObject, f: CharacterCardFields) {
        assertEquals(e.str("name"), f.name, "$id name")
        assertEquals(e.str("description"), f.description, "$id description")
        assertEquals(e.str("personality"), f.personality, "$id personality")
        assertEquals(e.str("scenario"), f.scenario, "$id scenario")
        assertEquals(e.str("firstMessage"), f.firstMessage, "$id firstMessage")
        assertEquals(e.str("mesExamples"), f.mesExamples, "$id mesExamples")
        assertEquals(e.strList("alternateGreetings"), f.alternateGreetings, "$id alternateGreetings")
    }

    private fun assertScripts(id: String, e: JsonArray, actual: List<com.mine.mio.core.model.RegexScript>) {
        val displayExpected = e.map { it.jsonObject }.filterNot { it.bool("promptOnly") && !it.bool("markdownOnly") }
        assertEquals(displayExpected.size, actual.size, "$id scripts.size")
        displayExpected.forEachIndexed { i, x ->
            val a = actual[i]
            assertEquals(x.str("id"), a.id, "$id s$i id")
            assertEquals(x.str("name"), a.name, "$id s$i name")
            assertEquals(x.str("findRegex"), a.findRegex, "$id s$i findRegex")
            assertEquals(x.str("replaceString"), a.replaceString, "$id s$i replaceString")
            assertEquals(x.strList("trimStrings"), a.trimStrings, "$id s$i trimStrings")
            assertEquals(
                x["placement"]!!.jsonArray.map { it.jsonPrimitive.int }
                    .mapNotNull { com.mine.mio.core.model.RegexPlacement.fromCode(it)?.code },
                a.placement.map { it.code }, "$id s$i placement")
            assertEquals(x.bool("disabled"), a.disabled, "$id s$i disabled")
            assertEquals(x.intOrNull("minDepth"), a.minDepth, "$id s$i minDepth")
            assertEquals(x.intOrNull("maxDepth"), a.maxDepth, "$id s$i maxDepth")
            assertEquals(com.mine.mio.core.model.RegexScope.SCOPED, a.scope, "$id s$i scope")
            assertNull(a.ownerAssistantId, "$id s$i owner（parse 期未赋值）")
        }
    }

    // ── JSON 取值助手 ──

    private fun JsonObject.str(key: String) = this[key]!!.jsonPrimitive.content
    private fun JsonObject.bool(key: String) = this[key]!!.jsonPrimitive.boolean
    private fun JsonObject.int(key: String) = this[key]!!.jsonPrimitive.int
    private fun JsonObject.intOrNull(key: String): Int? =
        (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.toInt()
    private fun JsonObject.strList(key: String) = this[key]!!.jsonArray.map { it.jsonPrimitive.content }
}
