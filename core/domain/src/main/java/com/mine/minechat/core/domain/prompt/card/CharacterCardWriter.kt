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

/**
 * ST 角色卡导出 writer：[Assistant]（+私有书/私有正则）→ 角色卡 V2 JSON，
 * [CharacterCardJsonParser] 的反方向（键名 = 其正向读取面 mapFields +
 * CharacterCardAssetMapper 内嵌资产面，保证「导出 → 再导入」往返无损）。
 *
 * 结构：`{spec, spec_version, data:{16 键 + character_book? + extensions.regex_scripts?}}`——
 * spec/spec_version 写给 ST 认容器（自家 parser 不读、原样透传；spec_version 为**字符串**
 * "2.0"——真实 ST 导出卡与 V2/V3 规范文档实证：规范以「字符串解析为浮点」判版本）；
 * data 16 键逐字镜像 mapFields。
 *
 * **字段落位**（卡导入落位的反向）唯一出处 = [AssistantCardMapper.toCardFields]（2026-10-20 收口）：
 * `system_prompt` ↔ [Assistant.mainPromptOverride]、`tags` ↔ [Assistant.cardTags]、其余同名直映
 * （[Assistant.systemPrompt] 是助手原生字段，不属卡面、不导出）。
 *
 * 内嵌资产只带**私有项**（ownerAssistantId 归属；全局引用项各自走独立导出，2026-10-02 D3 决议）：
 *  - `data.character_book` ← 私有书（卡内嵌键面，[StLorebookWriter.toCardBookJson]）；
 *    无私书不写键（单内置书语义，每助手至多一本）；
 *  - `data.extensions.regex_scripts` ← 私有脚本（[StRegexWriter]）；空则整个 extensions 不写
 *    （与 StRegexMapper.mapPresetBuiltIn 的缺失→空表对称）。
 *
 * 已知边界：头像不在 V2 JSON 键面（ST 卡图存 PNG tEXt 块），JSON-only 导出不携带头像；
 * PNG 容器导出属二期（2026-10-02 D1 决议）。
 */
object CharacterCardWriter {

    private val prettyJson = Json { prettyPrint = true }

    /** 完整 V2 卡 JSON 文本（prettyPrint，对齐 StPresetExporter 导出形态）。 */
    fun toPrettyJson(
        assistant: Assistant,
        book: WorldBook? = null,
        regexScripts: List<RegexScript> = emptyList(),
    ): String = prettyJson.encodeToString(JsonObject.serializer(), toJson(assistant, book, regexScripts))

    /** 领域聚合 → V2 卡 JSON 树（Assistant→卡字段落位经 [AssistantCardMapper.toCardFields]）。 */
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
