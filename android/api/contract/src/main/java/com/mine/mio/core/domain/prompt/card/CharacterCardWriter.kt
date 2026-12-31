package com.mine.mio.core.domain.prompt.card

import com.mine.mio.core.domain.prompt.regex.StRegexWriter
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.RegexScript
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// ST 角色卡导出 writer：Assistant（+私有显示正则）→ 角色卡 V2 JSON，是 CharacterCardJsonParser 的反方向。
object CharacterCardWriter {

    private val prettyJson = Json { prettyPrint = true }

    fun toPrettyJson(
        assistant: Assistant,
        regexScripts: List<RegexScript> = emptyList(),
    ): String = prettyJson.encodeToString(JsonObject.serializer(), toJson(assistant, regexScripts))

    fun toJson(
        assistant: Assistant,
        regexScripts: List<RegexScript> = emptyList(),
    ): JsonObject = buildJsonObject {
        put("spec", "chara_card_v2")
        put("spec_version", "2.0")
        put("data", dataOf(AssistantCardMapper.toCardFields(assistant), regexScripts))
    }

    private fun dataOf(fields: CharacterCardFields, regexScripts: List<RegexScript>) =
        buildJsonObject {
            put("name", fields.name)
            put("description", fields.description)
            put("personality", fields.personality)
            put("scenario", fields.scenario)
            put("first_mes", fields.firstMessage)
            put("mes_example", fields.mesExamples)
            put("alternate_greetings", strArray(fields.alternateGreetings))
            if (regexScripts.isNotEmpty()) {
                put(
                    "extensions",
                    buildJsonObject { put("regex_scripts", StRegexWriter.toJsonArray(regexScripts)) },
                )
            }
        }

    private fun strArray(list: List<String>) = buildJsonArray { list.forEach { add(JsonPrimitive(it)) } }
}
