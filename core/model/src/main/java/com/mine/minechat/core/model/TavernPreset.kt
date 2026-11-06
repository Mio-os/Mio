package com.mine.minechat.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// 预设（ST preset）：组装管线的「输出配方」，决定 prompt 各槽位的顺序 / 内容 / 采样参数
data class TavernPreset(
    val id: String,
    val name: String,
    // 采样 + squash 参数包（对应 model_params_json，一次性读写）
    val modelParams: PresetModelParams = PresetModelParams(),
    // prompt_order 展开后的条目（含 marker 槽位与普通内容块），按 entryIndex 升序
    val entries: List<PresetEntry> = emptyList(),
)

// 预设条目：ST preset 的 prompts[] 单项 + prompt_order[] 的一位；身份 = identifier（不另设 id）。
// marker=true 表示结构性占位槽（世界书两槽/聊天历史/卡覆盖 main，组装期动态填入，非取 content）
data class PresetEntry(
    val entryIndex: Int,
    // ST 标识符，同时是本条目的身份：内置块 = 保留词，自建块 = 裸 UUID；同一预设内唯一
    val identifier: String,
    val name: String = "",
    val enabled: Boolean = true,
    // 消息角色：system/user/assistant（默认 system）
    val role: String = "system",
    val content: String = "",
    // 注入位置（ST injection_position，可空=不深度注入）
    val injectionPosition: Int? = null,
    val injectionDepth: Int? = null,
    val injectionOrder: Int? = null,
    // 是否覆盖系统提示词（ST system_prompt）
    val systemPrompt: Boolean = false,
    // 占位槽标记：true=组装时动态取内容
    val marker: Boolean = false,
    val forbidOverrides: Boolean = false,
    // 注入触发词（对应 injection_trigger_json）
    val injectionTrigger: List<String> = emptyList(),
    // 是否挂进 prompt_order（false=仓库里未挂载的块）
    val mounted: Boolean = true,
)

// 预设采样参数包（值对象）：字段名对齐 ST preset JSON 根键；全部可空 = 缺省不写进请求体。
// 格式模板/实用提示词 12 键不建模（导入即弃、导出不回写，用户拍板 B）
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
    @SerialName("squash_system_messages") val squashSystemMessages: Boolean? = null,
)
