package com.mine.minechat.core.domain.prompt.regex

import com.mine.minechat.core.model.RegexPlacement
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * StRegexMapper 行为测试：regex_scripts 数组多脚本 / 单脚本对象两种文件形态，
 * 字段归一对齐 regex_engine.py norm（runOnEdit 缺省 false、substituteRegex 数字兼容、
 * placement 未知值丢弃）。
 */
class StRegexMapperTest {

    private fun stJson(text: String) = Json.parseToJsonElement(text.trimIndent())

    @Test
    fun `single script object maps all fields`() {
        val json = stJson("""
            {"scriptName":"去思维链","findRegex":"<think>[\\s\\S]*?</think>",
             "replaceString":"","trimStrings":["。","！"],
             "placement":[1,2,5],"disabled":false,
             "markdownOnly":true,"promptOnly":false,
             "substituteRegex":1,"runOnEdit":true,
             "minDepth":2,"maxDepth":8}
        """)
        val s = StRegexMapper.mapMany(json, "回落名").single()
        assertEquals("去思维链", s.name)
        assertEquals("<think>[\\s\\S]*?</think>", s.findRegex)
        assertEquals(listOf("。", "！"), s.trimStrings)
        assertEquals(
            listOf(RegexPlacement.USER_INPUT, RegexPlacement.AI_OUTPUT, RegexPlacement.WORLD_INFO),
            s.placement,
        )
        assertTrue(s.markdownOnly)
        assertTrue(s.substituteRegex) // 数字 1 → true
        assertTrue(s.runOnEdit)
        assertEquals(2, s.minDepth)
        assertEquals(8, s.maxDepth)
    }

    @Test
    fun `defaults align with python norm when keys missing`() {
        val json = stJson("""{"name":"裸脚本","findRegex":"a"}""")
        val s = StRegexMapper.mapMany(json, "回落名").single()
        assertFalse(s.runOnEdit) // ⚠ Python bool(get) 缺省 false（≠ 模型默认 true）
        assertFalse(s.substituteRegex)
        assertFalse(s.disabled)
        assertNull(s.minDepth)
        assertNull(s.maxDepth)
        assertTrue(s.placement.isEmpty())
        assertEquals("", s.replaceString)
    }

    @Test
    fun `regex_scripts array imports many with fallback names`() {
        val json = stJson("""
            {"regex_scripts":[
              {"scriptName":"甲","findRegex":"1","placement":[0,2,99]},
              {"findRegex":"2"}]}
        """)
        val list = StRegexMapper.mapMany(json, "导入脚本")
        assertEquals(2, list.size)
        assertEquals("甲", list[0].name)
        // placement 未知值（0 废弃 / 99 非法）丢弃，只留 AI_OUTPUT
        assertEquals(listOf(RegexPlacement.AI_OUTPUT), list[0].placement)
        assertEquals("导入脚本-2", list[1].name) // 无名条目回落「回落名-序号」
        assertEquals(2, list.map { it.id }.distinct().size) // id 逐条新发
    }

    @Test
    fun `name priority scriptName over name and unknown root rejected`() {
        val both = stJson("""{"scriptName":"首选","name":"次选","findRegex":"x"}""")
        assertEquals("首选", StRegexMapper.mapMany(both, "回落名").single().name)

        val notScript = stJson("""{"foo":1,"entries":{}}""")
        assertTrue(StRegexMapper.mapMany(notScript, "回落名").isEmpty())
    }

    @Test
    fun `regexes legacy key falls back like regex_scripts`() {
        val json = stJson("""{"regexes":[{"scriptName":"旧键脚本","findRegex":"a"}]}""")
        assertEquals("旧键脚本", StRegexMapper.mapMany(json, "导入脚本").single().name)
    }

    @Test
    fun `preset built-in extraction reads extensions arrays only`() {
        val root = stJson("""
            {"name":"浴室","temperature":1.0,
             "extensions":{"regex_scripts":[
               {"scriptName":"内置甲","findRegex":"x","placement":[2]},
               {"findRegex":"y"}]}}
        """)
        val built = StRegexMapper.mapPresetBuiltIn(root, "预设正则")
        assertEquals(listOf("内置甲", "预设正则-2"), built.map { it.name })
        assertEquals(listOf(RegexPlacement.AI_OUTPUT), built[0].placement)
        // 旧键 regexes 兜底
        val legacy = stJson("""{"extensions":{"regexes":[{"scriptName":"旧","findRegex":"z"}]}}""")
        assertEquals("旧", StRegexMapper.mapPresetBuiltIn(legacy, "预设正则").single().name)
        // 无 extensions / extensions 无数组 / 其它扩展键含 name → 不误判为空脚本
        assertEquals(0, StRegexMapper.mapPresetBuiltIn(stJson("""{"name":"p"}""")).size)
        assertEquals(0, StRegexMapper.mapPresetBuiltIn(stJson("""{"extensions":{"foo":1}}""")).size)
        assertEquals(0, StRegexMapper.mapPresetBuiltIn(stJson("""{"extensions":{"name":"某扩展"}}""")).size)
    }

    @Test
    fun `writer round trip through mapper keeps all fields`() {
        val json = stJson("""
            {"scriptName":"去思维链","findRegex":"/<think>[\\s\\S]*?<\\/think>/gi",
             "replaceString":"{{match}}","trimStrings":["。"],"placement":[1,2],
             "disabled":true,"markdownOnly":true,"promptOnly":false,
             "substituteRegex":true,"runOnEdit":true,"minDepth":2,"maxDepth":8}
        """)
        val original = StRegexMapper.mapMany(json, "回落名").single()
        val reimported = StRegexMapper.mapMany(StRegexWriter.toJson(original), "回落名").single()
        assertEquals(original.copy(id = reimported.id), reimported)
    }

    @Test
    fun `group bundle round trip through writer array keeps all fields`() {
        val json = stJson("""
            {"regex_scripts":[
              {"scriptName":"甲","findRegex":"a","replaceString":"b","placement":[1,6],
               "disabled":true,"markdownOnly":true,"promptOnly":true,
               "substituteRegex":true,"runOnEdit":false,"minDepth":1,"maxDepth":9},
              {"scriptName":"乙","findRegex":"c"}]}
        """)
        val originals = StRegexMapper.mapMany(json, "导入")
        // 整组导出的根键面（VM 侧 buildJsonObject { put("regex_scripts", toJsonArray(...)) } 同款）
        val bundle = buildJsonObject { put("regex_scripts", StRegexWriter.toJsonArray(originals)) }
        val reimported = StRegexMapper.mapMany(bundle, "导入")
        assertEquals(originals.map { it.copy(id = "") }, reimported.map { it.copy(id = "") })
    }
}
