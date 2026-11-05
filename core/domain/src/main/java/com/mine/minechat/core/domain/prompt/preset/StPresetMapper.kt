package com.mine.minechat.core.domain.prompt.preset

import com.mine.minechat.core.model.PresetEntry
import com.mine.minechat.core.model.PresetModelParams
import com.mine.minechat.core.model.TavernPreset
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

// ST 预设导入 mapper：SillyTavern preset JSON → 归一化 TavernPreset（语义对齐 ST assembler.py）。
// 组选择取第一个 character_id==groupId 的组否则第一组；未挂载条目追加在挂载项之后供 UI 展示。
object StPresetMapper {

    const val DEFAULT_GROUP_ID = 100001

    fun map(root: JsonElement, presetId: String, groupId: Int = DEFAULT_GROUP_ID): TavernPreset {
        val obj = root.jsonObject
        val repo = (obj["prompts"] as? JsonArray).orEmpty()
            .mapNotNull { it as? JsonObject }
            .filter { it.strOrNull("identifier") != null }
            .associateBy { it.str("identifier") }
        val group = selectGroup(obj["prompt_order"] as? JsonArray, groupId)
        val order = (group?.get("order") as? JsonArray).orEmpty()

        val mounted = mutableListOf<PresetEntry>()
        order.forEachIndexed { idx, el ->
            val o = el as? JsonObject ?: return@forEachIndexed
            val identifier = o.strOrNull("identifier") ?: return@forEachIndexed
            val p = repo[identifier] ?: return@forEachIndexed // repo-miss：丢弃（见 KDoc 偏差）
            mounted += entryOf(
                p, identifier, entryIndex = idx, mounted = true,
                enabled = o.boolOrNull("enabled") ?: false, // Python：缺键 = 停用
            )
        }
        val orderIds = order.mapNotNull { (it as? JsonObject)?.strOrNull("identifier") }.toSet()
        val unmounted = repo.values.filter { it.str("identifier") !in orderIds }
            .mapIndexed { i, p ->
                entryOf(
                    p, p.str("identifier"), entryIndex = order.size + i, mounted = false,
                    enabled = p.boolOrNull("enabled") ?: true, // 仓库项自身开关，缺省启用
                )
            }
        return TavernPreset(
            id = presetId,
            name = obj.strOrNull("name") ?: "",
            modelParams = paramsOf(obj),
            entries = mounted + unmounted,
        )
    }

    // 组选择：第一个 character_id==groupId 的组，否则第一组（可为 null=空顺序）
    private fun selectGroup(groups: JsonArray?, groupId: Int): JsonObject? {
        val list = groups.orEmpty().mapNotNull { it as? JsonObject }
        return list.firstOrNull { it.intOrNull("character_id") == groupId } ?: list.firstOrNull()
    }

    private fun entryOf(
        p: JsonObject, identifier: String, entryIndex: Int, mounted: Boolean, enabled: Boolean,
    ) = PresetEntry(
        entryIndex = entryIndex, identifier = identifier,
        name = p.strOrNull("name") ?: identifier,
        enabled = enabled,
        role = p.strOrNull("role") ?: "system",
        content = p.strOrNull("content") ?: "",
        injectionPosition = p.intOrNull("injection_position"),
        injectionDepth = p.intOrNull("injection_depth"),
        injectionOrder = p.intOrNull("injection_order"),
        systemPrompt = p.boolOrNull("system_prompt") ?: false,
        marker = p.boolOrNull("marker") ?: false,
        forbidOverrides = p.boolOrNull("forbid_overrides") ?: false,
        injectionTrigger = (p["injection_trigger"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
        mounted = mounted,
    )

    // 采样 + 模板/实用提示词 + 配置根键 → 参数包（seed/n/stop 等裁剪面不解析，见 PresetModelParams）
    private fun paramsOf(obj: JsonObject) = PresetModelParams(
        temperature = obj.dblOrNull("temperature"),
        topP = obj.dblOrNull("top_p"),
        topK = obj.intOrNull("top_k"),
        topA = obj.dblOrNull("top_a"),
        minP = obj.dblOrNull("min_p"),
        repetitionPenalty = obj.dblOrNull("repetition_penalty"),
        frequencyPenalty = obj.dblOrNull("frequency_penalty"),
        presencePenalty = obj.dblOrNull("presence_penalty"),
        maxTokens = obj.intOrNull("openai_max_tokens"),
        stream = obj.boolOrNull("stream_openai"),
        wiFormat = obj.strOrNull("wi_format"),
        squashSystemMessages = obj.boolOrNull("squash_system_messages"),
        descriptionFormat = obj.strOrNull("description_format"),
        personaFormat = obj.strOrNull("persona_format"),
        personalityFormat = obj.strOrNull("personality_format"),
        scenarioFormat = obj.strOrNull("scenario_format"),
        impersonationPrompt = obj.strOrNull("impersonation_prompt"),
        groupNudgePrompt = obj.strOrNull("group_nudge_prompt"),
        newChatPrompt = obj.strOrNull("new_chat_prompt"),
        newGroupChatPrompt = obj.strOrNull("new_group_chat_prompt"),
        newExampleChatPrompt = obj.strOrNull("new_example_chat_prompt"),
        continueNudgePrompt = obj.strOrNull("continue_nudge_prompt"),
        sendIfEmptyPrompt = obj.strOrNull("send_if_empty"),
    )

    private fun JsonObject.str(key: String) = this[key]!!.jsonPrimitive.content
    private fun JsonObject.strOrNull(key: String) =
        (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.boolOrNull(key: String) =
        (this[key] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.intOrNull(key: String) = (this[key] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.dblOrNull(key: String) = (this[key] as? JsonPrimitive)?.doubleOrNull
}
