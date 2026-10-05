package com.mine.minechat.core.domain.prompt.card

import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.RegexScope
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.core.model.WorldBookEntry
import com.mine.minechat.core.model.WorldInfoPosition
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * CharacterCardWriter 往返测试：「导出 → CharacterCardJsonParser.parse 再导入」无损。
 * 覆盖点：16 字段键面（含 system_prompt←mainPromptOverride / tags←cardTags 两处落位反向）、
 * 内嵌私有书（卡内嵌键面）、内嵌私有脚本（extensions.regex_scripts）、
 * 无私有资产时 character_book/extensions 整键不落、spec 容器键、prettyJson 文本路径。
 */
class CharacterCardWriterTest {

    private val assistant = Assistant(
        id = "a1",
        name = "爱丽丝",
        avatar = "/sdcard/avatar.png",
        systemPrompt = "", // 助手原生字段，不属卡面（导出走 mainPromptOverride）
        modelId = "m1",
        description = "角色描述",
        personality = "开朗活泼",
        scenario = "剧情背景",
        firstMessage = "你好呀！",
        mesExamples = "<START>示例对话",
        nickname = "小爱",
        groupOnlyGreetings = listOf("群聊开场白"),
        alternateGreetings = listOf("备用开场白一", "备用开场白二"),
        mainPromptOverride = "主提示词覆盖",
        postHistoryInstructions = "后置指令",
        creatorNotes = "创作者备注",
        creator = "作者",
        characterVersion = "1.0",
        source = "原作",
        cardTags = listOf("女性", "奇幻"),
    )

    private val book = WorldBook(
        id = "wb1",
        name = "私有书",
        ownerAssistantId = "a1",
        entries = listOf(
            WorldBookEntry(
                entryId = "e1",
                title = "设定",
                keys = listOf("王国"),
                keysecondary = listOf("秘闻"),
                content = "正文",
                enabled = false,
                selective = true,
                selectiveLogic = 3,
                position = WorldInfoPosition.AT_DEPTH,
                depth = 2,
                role = 2,
                sortOrder = 7,
                probability = 60,
                useProbability = true,
                caseSensitive = true,
            ),
            // BEFORE=0：验证卡面 extensions.position 数字码绕开「数字 0 判 AFTER」怪癖
            WorldBookEntry(entryId = "e2", keys = listOf("k"), content = "v", position = WorldInfoPosition.BEFORE),
        ),
    )

    // scope 恒 SCOPED、owner 不写（normScript 不读归属，落库由 VM 覆写）——与解析器产物同形
    private val scripts = listOf(
        RegexScript(
            id = "r1",
            name = "去思维链",
            scope = RegexScope.SCOPED,
            findRegex = "/<think>[\\s\\S]*?<\\/think>/gi",
            replaceString = "{{match}}",
            trimStrings = listOf("。"),
            placement = listOf(RegexPlacement.USER_INPUT, RegexPlacement.AI_OUTPUT),
            markdownOnly = true,
            substituteRegex = true,
            runOnEdit = true,
            minDepth = 2,
        ),
        // 全缺省脚本：runOnEdit=false 显式写读对称（模型默认 true ≠ 导入缺省 false）
        RegexScript(id = "r2", name = "空脚本", scope = RegexScope.SCOPED, findRegex = "x", runOnEdit = false),
    )

    private fun parse(json: JsonObject) =
        CharacterCardJsonParser.parse("爱丽丝.json", json.toString().toByteArray(Charsets.UTF_8))

    @Test
    fun `card json round-trips 16 fields through parser`() {
        val f = parse(CharacterCardWriter.toJson(assistant, book, scripts)).fields
        assertEquals(assistant.name, f.name)
        assertEquals(assistant.description, f.description)
        assertEquals(assistant.personality, f.personality)
        assertEquals(assistant.scenario, f.scenario)
        assertEquals(assistant.firstMessage, f.firstMessage)
        assertEquals(assistant.mesExamples, f.mesExamples)
        // 落位反向：卡的 system_prompt ← Assistant.mainPromptOverride
        assertEquals(assistant.mainPromptOverride, f.systemPrompt)
        assertEquals(assistant.postHistoryInstructions, f.postHistoryInstructions)
        assertEquals(assistant.creatorNotes, f.creatorNotes)
        assertEquals(assistant.alternateGreetings, f.alternateGreetings)
        assertEquals(assistant.groupOnlyGreetings, f.groupOnlyGreetings)
        assertEquals(assistant.nickname, f.nickname)
        assertEquals(assistant.cardTags, f.tags)
        assertEquals(assistant.creator, f.creator)
        assertEquals(assistant.characterVersion, f.characterVersion)
        assertEquals(assistant.source, f.source)
    }

    @Test
    fun `embedded private book and scripts round-trip`() {
        val parsed = parse(CharacterCardWriter.toJson(assistant, book, scripts))
        assertEquals(book.name, parsed.book?.name)
        assertEquals(book.entries, parsed.book?.entries)
        // 脚本 id 导入期重生成（rx-下标），拉平后逐字段比对
        assertEquals(scripts.map { it.copy(id = "") }, parsed.regexScripts.map { it.copy(id = "") })
    }

    @Test
    fun `spec keys written for st container detection`() {
        val json = CharacterCardWriter.toJson(assistant)
        assertEquals("chara_card_v2", json["spec"]?.jsonPrimitive?.content)
        // ST 原生卡实证（F:\ST 四张真实卡 + sample-card）：spec_version 是字符串 "2.0"，
        // 规范以「字符串解析为浮点」判版本——数字面属格式偏差，已修
        assertEquals("2.0", json["spec_version"]?.jsonPrimitive?.content)
    }

    @Test
    fun `no private assets omits embedded keys entirely`() {
        val json = CharacterCardWriter.toJson(assistant)
        val data = json["data"]!!.jsonObject
        assertFalse(data.containsKey("character_book"))
        assertFalse(data.containsKey("extensions"))
        val parsed = parse(json)
        assertNull(parsed.book)
        assertTrue(parsed.regexScripts.isEmpty())
    }

    @Test
    fun `pretty json text parses back the same`() {
        val text = CharacterCardWriter.toPrettyJson(assistant, book, scripts)
        val parsed = CharacterCardJsonParser.parse("爱丽丝.json", text.toByteArray(Charsets.UTF_8))
        assertEquals(book.entries, parsed.book?.entries)
        assertEquals(scripts.size, parsed.regexScripts.size)
    }
}
