package com.mine.minechat.core.domain.prompt.card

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

/**
 * 阶段 G golden 单测：读 card_golden.json（7 用例，Python 合成真实 PNG/JSON 文件后经
 * loader.load_card() 全链 + worldinfo.norm_card_entry + regex_engine.norm 生成），
 * Kotlin 走 [CharacterCardJsonParser.parse] 完整容器层（PNG 块扫描/ccv3 优先/宽容双路
 * 解码/IEND 截止/BOM/to_v3 归一）+ [CharacterCardAssetMapper] 逐字节断言：
 * 16 字段 / 内嵌书（名+条目 15 键）/ 内嵌正则（14 键 + scope/owner/preset）。
 */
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
        assertBook(id, expect["book"], parsed.book)
        assertScripts(id, expect["scripts"]!!.jsonArray, parsed.regexScripts)
    }

    private fun assertFields(id: String, e: JsonObject, f: CharacterCardFields) {
        assertEquals(e.str("name"), f.name, "$id name")
        assertEquals(e.str("description"), f.description, "$id description")
        assertEquals(e.str("personality"), f.personality, "$id personality")
        assertEquals(e.str("scenario"), f.scenario, "$id scenario")
        assertEquals(e.str("firstMessage"), f.firstMessage, "$id firstMessage")
        assertEquals(e.str("mesExamples"), f.mesExamples, "$id mesExamples")
        assertEquals(e.str("systemPrompt"), f.systemPrompt, "$id systemPrompt")
        assertEquals(
            e.str("postHistoryInstructions"), f.postHistoryInstructions,
            "$id postHistoryInstructions")
        assertEquals(e.str("creatorNotes"), f.creatorNotes, "$id creatorNotes")
        assertEquals(e.strList("alternateGreetings"), f.alternateGreetings, "$id alternateGreetings")
        assertEquals(e.strList("groupOnlyGreetings"), f.groupOnlyGreetings, "$id groupOnlyGreetings")
        assertEquals(e.str("nickname"), f.nickname, "$id nickname")
        assertEquals(e.strList("tags"), f.tags, "$id tags")
        assertEquals(e.str("creator"), f.creator, "$id creator")
        assertEquals(e.str("characterVersion"), f.characterVersion, "$id characterVersion")
        assertEquals(e.str("source"), f.source, "$id source")
    }

    private fun assertBook(id: String, e: kotlinx.serialization.json.JsonElement?, actual: ImportedBook?) {
        if (e == null || e is JsonNull) {
            assertNull(actual, "$id book 应为 null")
            return
        }
        e as JsonObject
        val book = actual ?: error("$id book 缺失")
        assertEquals(e.str("name"), book.name, "$id book.name")
        val entries = e["entries"]!!.jsonArray
        assertEquals(entries.size, book.entries.size, "$id book.entries.size")
        entries.forEachIndexed { i, el ->
            val x = el.jsonObject
            val a = book.entries[i]
            assertEquals(x.str("entryId"), a.entryId, "$id e$i entryId")
            assertEquals(x.str("title"), a.title, "$id e$i title")
            assertEquals(x.strList("keys"), a.keys, "$id e$i keys")
            assertEquals(x.strList("keysecondary"), a.keysecondary, "$id e$i keysecondary")
            assertEquals(x.str("content"), a.content, "$id e$i content")
            assertEquals(x.bool("enabled"), a.enabled, "$id e$i enabled")
            assertEquals(x.bool("constant"), a.constant, "$id e$i constant")
            assertEquals(x.bool("selective"), a.selective, "$id e$i selective")
            assertEquals(x.int("selectiveLogic"), a.selectiveLogic, "$id e$i selectiveLogic")
            assertEquals(x.int("position"), a.position.code, "$id e$i position")
            assertEquals(x.int("depth"), a.depth, "$id e$i depth")
            assertEquals(x.int("role"), a.role, "$id e$i role")
            assertEquals(x.int("sortOrder"), a.sortOrder, "$id e$i sortOrder")
            assertEquals(x.int("probability"), a.probability, "$id e$i probability")
            assertEquals(x.bool("useProbability"), a.useProbability, "$id e$i useProbability")
        }
    }

    private fun assertScripts(id: String, e: JsonArray, actual: List<com.mine.minechat.core.model.RegexScript>) {
        assertEquals(e.size, actual.size, "$id scripts.size")
        e.forEachIndexed { i, el ->
            val x = el.jsonObject
            val a = actual[i]
            assertEquals(x.str("id"), a.id, "$id s$i id")
            assertEquals(x.str("name"), a.name, "$id s$i name")
            assertEquals(x.str("findRegex"), a.findRegex, "$id s$i findRegex")
            assertEquals(x.str("replaceString"), a.replaceString, "$id s$i replaceString")
            assertEquals(x.strList("trimStrings"), a.trimStrings, "$id s$i trimStrings")
            assertEquals(
                x["placement"]!!.jsonArray.map { it.jsonPrimitive.int },
                a.placement.map { it.code }, "$id s$i placement")
            assertEquals(x.bool("disabled"), a.disabled, "$id s$i disabled")
            assertEquals(x.bool("markdownOnly"), a.markdownOnly, "$id s$i markdownOnly")
            assertEquals(x.bool("promptOnly"), a.promptOnly, "$id s$i promptOnly")
            assertEquals(x.bool("runOnEdit"), a.runOnEdit, "$id s$i runOnEdit")
            assertEquals(x.bool("substituteRegex"), a.substituteRegex, "$id s$i substituteRegex")
            assertEquals(x.intOrNull("minDepth"), a.minDepth, "$id s$i minDepth")
            assertEquals(x.intOrNull("maxDepth"), a.maxDepth, "$id s$i maxDepth")
            assertEquals(com.mine.minechat.core.model.RegexScope.SCOPED, a.scope, "$id s$i scope")
            assertNull(a.ownerAssistantId, "$id s$i owner（parse 期未赋值）")
            assertNull(a.presetId, "$id s$i presetId")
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
