package com.mine.minechat.core.domain.prompt.card

import com.mine.minechat.core.domain.prompt.regex.StRegexWriter
import com.mine.minechat.core.domain.prompt.worldbook.StLorebookWriter
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.WorldBook
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// ST 角色卡导出 writer：Assistant（+私有书/私有正则）→ 角色卡 V2 JSON，是 CharacterCardJsonParser 的反方向
// 字段落位唯一出处 = AssistantCardMapper.toCardFields；内嵌资产只带私有项，空则不落键
object CharacterCardWriter {

    private val prettyJson = Json { prettyPrint = true }

    // 完整 V2 卡 JSON 文本（prettyPrint）
    fun toPrettyJson(
        assistant: Assistant,
        book: WorldBook? = null,
        regexScripts: List<RegexScript> = emptyList(),
    ): String = prettyJson.encodeToString(JsonObject.serializer(), toJson(assistant, book, regexScripts))

    // 领域聚合 → V2 卡 JSON 树
    fun toJson(
        assistant: Assistant,
        book: WorldBook? = null,
        regexScripts: List<RegexScript> = emptyList(),
    ): JsonObject = buildJsonObject {
        put("spec", "chara_card_v2")
        put("spec_version", "2.0")
        put("data", dataOf(AssistantCardMapper.toCardFields(assistant), book, regexScripts))
    }

    private fun dataOf(fields: CharacterCardFields, book: WorldBook?, regexScripts: List<RegexScript>) =
        buildJsonObject {
            // 基础六项（name 即角色名）
            put("name", fields.name)
            put("description", fields.description)
            put("personality", fields.personality)
            put("scenario", fields.scenario)
            put("first_mes", fields.firstMessage)
            put("mes_example", fields.mesExamples)
            // 系统指令（system_prompt 落位在 AssistantCardMapper.toCardFields）
            put("system_prompt", fields.systemPrompt)
            put("post_history_instructions", fields.postHistoryInstructions)
            // 扩展项
            put("creator_notes", fields.creatorNotes)
            put("alternate_greetings", strArray(fields.alternateGreetings))
            put("group_only_greetings", strArray(fields.groupOnlyGreetings))
            put("nickname", fields.nickname)
            // 附加信息
            put("tags", strArray(fields.tags))
            put("creator", fields.creator)
            put("character_version", fields.characterVersion)
            put("source", fields.source)
            // 内嵌私有资产（空则不落键，与导入侧缺失语义对称）
            book?.let { put("character_book", StLorebookWriter.toCardBookJson(it)) }
            if (regexScripts.isNotEmpty()) {
                put(
                    "extensions",
                    buildJsonObject { put("regex_scripts", StRegexWriter.toJsonArray(regexScripts)) },
                )
            }
        }

    private fun strArray(list: List<String>) = buildJsonArray { list.forEach { add(JsonPrimitive(it)) } }
}