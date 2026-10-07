package com.mine.minechat.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 预设（SillyTavern preset）：组装管线的「输出配方」，决定 prompt 各槽位的顺序 / 内容 / 采样参数。
 *
 * 归一化存储（见 design/功能/ST组装管线/方案.md §3.3）：
 *  - 头表 `presets`：[id] / [name] / [isDefault] / [modelParams]（值对象，存 model_params_json）；
 *  - 明细表 `preset_entries`：[entries]，对应 ST 的 prompts[] 仓库 + prompt_order[] 顺序。
 *
 * 时间戳（created_at/updated_at）属存储侧，不进领域模型（同 [Assistant] 约定）。
 */
data class TavernPreset(
    val id: String,
    val name: String,
    /** 内置默认预设标记（对齐 DefaultPresetFactory；⚠ 库里无写入方，且组装已不再据此回落）。 */
    val isDefault: Boolean = false,
    /** 采样 + format + utility 参数包（值对象，对应 model_params_json，一次性读写）。 */
    val modelParams: PresetModelParams = PresetModelParams(),
    /** prompt_order 展开后的条目（含 marker 槽位与普通内容块），按 entryIndex 升序。 */
    val entries: List<PresetEntry> = emptyList(),
)

/**
 * 预设条目：对应 ST preset 的 prompts[] 单项 + prompt_order[] 的一位。
 *
 * [entryIndex] 是它在 prompt_order 中的位置（组装时按此升序展开）；[mounted]=false 表示它在仓库里但未挂进顺序。
 * [marker]=true 表示这是占位槽（main/jailbreak/chatHistory/worldInfoBefore…），内容在组装时由角色卡/世界书/历史填入，
 * 而非取 [content]（对齐 assembler.py 的 SLOT 机制）。
 *
 * **本条目的身份 = [identifier]，不另设 id**（2026-10-07 乙案：原 `id` 字段/列是它的冗余副本，已删）：
 * 编辑器列表 key、拖拽 key、启停/挂载/卸载/删除的定位一律走它；条目表主键仍是 (preset_id, entry_index)。
 */
data class PresetEntry(
    val entryIndex: Int,
    /**
     * ST 标识符，**同时是本条目的身份**——两个命名空间同一个字段：
     * - ST 内置块 = 保留词（main / jailbreak / chatHistory / worldInfoBefore / worldInfoAfter / charDescription…）；
     * - 自建块 = 本机签发的**裸 UUID**（对齐 ST `PromptManager.handleNewPrompt` 的 `getUuidv4()`，无前缀）。
     *
     * 同一预设内唯一（导入时按 identifier 去重 = Python dict 语义；自建时签 UUID；无 identifier 编辑 UI）。
     */
    val identifier: String,
    val name: String = "",
    val enabled: Boolean = true,
    /** 消息角色：system/user/assistant（默认 system）。 */
    val role: String = "system",
    val content: String = "",
    /** 注入位置（ST injection_position，可空=不深度注入）。 */
    val injectionPosition: Int? = null,
    val injectionDepth: Int? = null,
    val injectionOrder: Int? = null,
    /** 是否覆盖系统提示词（ST system_prompt）。 */
    val systemPrompt: Boolean = false,
    /** 占位槽标记：true=组装时动态取内容（见 [PresetEntry] KDoc）。 */
    val marker: Boolean = false,
    val forbidOverrides: Boolean = false,
    /** 注入触发词（值对象，对应 injection_trigger_json）。 */
    val injectionTrigger: List<String> = emptyList(),
    /** 是否挂进 prompt_order（false=仓库里未挂载的块）。 */
    val mounted: Boolean = true,
)

/**
 * 预设采样参数包（值对象）：对应 `presets.model_params_json`，一次性读写、不拆表。
 *
 * 字段名用 [SerialName] 对齐 ST preset JSON 的根键（assembler.py §12 采样段直接读这些键），
 * 以便导入 ST 预设时无损映射、导出时可回写。全部可空 = 缺省不写进请求体（对齐 ST「未设即不发」）。
 * 根键分三段：
 *  - 采样段（temperature…openai_max_tokens / stream_openai）：组装请求体直接消费；
 *  - 模板段（[wiFormat] 等格式模板 ×5 + 实用提示词 ×7）：详情页「模板」页签编辑；
 *    管线当前仅消费 [wiFormat]（世界书 BEFORE/AFTER 包装，assembler.py SLOT 构造用），
 *    其余为 ST 往返保真存储（管线接线为后续任务）；
 *  - 配置段（[squashSystemMessages]，assembler.py 步骤 11 用）：详情页「配置」页签。
 *
 * 裁剪面（明确不做，对齐产品决策）：ST 的 seed / n / stop / openai_max_context /
 * names_behavior / continue_prefill / function_calling / media_inlining **不建模**——
 * 导入即弃、导出不回写。
 */
@Serializable
data class PresetModelParams(
    @SerialName("temperature") val temperature: Double? = null,
    @SerialName("top_p") val topP: Double? = null,
    @SerialName("top_k") val topK: Int? = null,
    @SerialName("top_a") val topA: Double? = null,
    @SerialName("min_p") val minP: Double? = null,
    @SerialName("repetition_penalty") val repetitionPenalty: Double? = null,
    @SerialName("frequency_penalty") val frequencyPenalty: Double? = null,
    @SerialName("presence_penalty") val presencePenalty: Double? = null,
    @SerialName("openai_max_tokens") val maxTokens: Int? = null,
    @SerialName("stream_openai") val stream: Boolean? = null,
    @SerialName("wi_format") val wiFormat: String? = null,
    @SerialName("squash_system_messages") val squashSystemMessages: Boolean? = null,
    // ── 格式模板（null = 未设置 → 展示/组装回落 companion DEFAULT_*）──
    @SerialName("description_format") val descriptionFormat: String? = null,
    @SerialName("persona_format") val personaFormat: String? = null,
    @SerialName("personality_format") val personalityFormat: String? = null,
    @SerialName("scenario_format") val scenarioFormat: String? = null,
    // ── 实用提示词（null = 未设置 → 回落 companion DEFAULT_*）──
    @SerialName("impersonation_prompt") val impersonationPrompt: String? = null,
    @SerialName("group_nudge_prompt") val groupNudgePrompt: String? = null,
    @SerialName("new_chat_prompt") val newChatPrompt: String? = null,
    @SerialName("new_group_chat_prompt") val newGroupChatPrompt: String? = null,
    @SerialName("new_example_chat_prompt") val newExampleChatPrompt: String? = null,
    @SerialName("continue_nudge_prompt") val continueNudgePrompt: String? = null,
    @SerialName("send_if_empty") val sendIfEmptyPrompt: String? = null,
) {
    companion object {
        // ── ST 默认模板/提示词（对齐 MR PresetModelParams companion 与 ST 源码缺省）──
        const val DEFAULT_WI_FORMAT = "{0}"
        const val DEFAULT_DESCRIPTION_FORMAT = "{{description}}"
        const val DEFAULT_PERSONA_FORMAT = "{{persona}}"
        const val DEFAULT_PERSONALITY_FORMAT = "{{personality}}"
        const val DEFAULT_SCENARIO_FORMAT = "{{scenario}}"
        const val DEFAULT_IMPERSONATION_PROMPT =
            "[Write your next reply from the point of view of {{user}}, using the chat history " +
                "so far as a guideline for the writing style of {{user}}. Don't write as {{char}} " +
                "or system. Don't describe actions of {{char}}.]"
        const val DEFAULT_GROUP_NUDGE_PROMPT = "[Write the next reply only as {{char}}.]"
        const val DEFAULT_NEW_CHAT_PROMPT = "[Start a new Chat]"
        const val DEFAULT_NEW_GROUP_CHAT_PROMPT = "[Start a new group chat. Group members: {{group}}]"
        const val DEFAULT_NEW_EXAMPLE_CHAT_PROMPT = "[Example Chat]"
        const val DEFAULT_CONTINUE_NUDGE_PROMPT =
            "[Continue your last message without repeating its original content.]"
        const val DEFAULT_SEND_IF_EMPTY = ""
    }
}
