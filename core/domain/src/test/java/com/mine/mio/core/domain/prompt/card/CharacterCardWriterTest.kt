package com.mine.mio.core.domain.prompt.card

import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.RegexPlacement
import com.mine.mio.core.model.RegexScope
import com.mine.mio.core.model.RegexScript
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// CharacterCardWriter 往返测试：「导出 → parse 再导入」无损。
// 覆盖 7 字段键面、内嵌显示正则脚本、无私有资产整键不落、spec 容器键、prettyJson 文本路径。
class CharacterCardWriterTest {

    private val assistant = Assistant(
        id = "a1",
        name = "爱丽丝",
        avatar = "/sdcard/avatar.png",
        modelId = "m1",
        description = "角色描述",
        personality = "开朗活泼",
        scenario = "剧情背景",
        firstMessage = "你好呀！",
        mesExamples = "<START>示例对话",
        alternateGreetings = listOf("备用开场白一", "备用开场白二"),
    )

    private val scripts = listOf(
        RegexScript(
            id = "r1",
            name = "去思维链",
            scope = RegexScope.SCOPED,
            findRegex = "/<think>[\\s\\S]*?<\\/think>/gi",
            replaceString = "{{match}}",
            trimStrings = listOf("。"),
            placement = listOf(RegexPlacement.USER_INPUT, RegexPlacement.AI_OUTPUT),
            minDepth = 2,
        ),
        RegexScript(id = "r2", name = "空脚本", scope = RegexScope.SCOPED, findRegex = "x"),
    )

    private fun parse(json: JsonObject) =
        CharacterCardJsonParser.parse("爱丽丝.json", json.toString().toByteArray(Charsets.UTF_8))

    @Test
    fun `card json round-trips 7 fields through parser`() {
        val f = parse(CharacterCardWriter.toJson(assistant, scripts)).fields
        assertEquals(assistant.name, f.name)
        assertEquals(assistant.description, f.description)
        assertEquals(assistant.personality, f.personality)
        assertEquals(assistant.scenario, f.scenario)
        assertEquals(assistant.firstMessage, f.firstMessage)
        assertEquals(assistant.mesExamples, f.mesExamples)
        assertEquals(assistant.alternateGreetings, f.alternateGreetings)
    }

    @Test
    fun `embedded private scripts round-trip`() {
        val parsed = parse(CharacterCardWriter.toJson(assistant, scripts))
        assertEquals(scripts.map { it.copy(id = "") }, parsed.regexScripts.map { it.copy(id = "") })
    }

    @Test
    fun `spec keys written for st container detection`() {
        val json = CharacterCardWriter.toJson(assistant)
        assertEquals("chara_card_v2", json["spec"]?.jsonPrimitive?.content)
        assertEquals("2.0", json["spec_version"]?.jsonPrimitive?.content)
    }

    @Test
    fun `no private assets omits embedded keys entirely`() {
        val json = CharacterCardWriter.toJson(assistant)
        val data = json["data"]!!.jsonObject
        assertFalse(data.containsKey("character_book"))
        assertFalse(data.containsKey("extensions"))
        val parsed = parse(json)
        assertTrue(parsed.regexScripts.isEmpty())
    }

    @Test
    fun `pretty json text parses back the same`() {
        val text = CharacterCardWriter.toPrettyJson(assistant, scripts)
        val parsed = CharacterCardJsonParser.parse("爱丽丝.json", text.toByteArray(Charsets.UTF_8))
        assertEquals(scripts.size, parsed.regexScripts.size)
    }
}
