package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.domain.prompt.preset.PresetExpander
import com.mine.minechat.core.domain.prompt.worldbook.MergeStrategy
import com.mine.minechat.core.domain.prompt.worldbook.MergeTieBreak
import com.mine.minechat.core.domain.prompt.worldbook.WorldBookActivator
import com.mine.minechat.core.model.MessageVariable
import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.WorldInfoPosition

/**
 * 组装管线数据契约（对照 st_pipeline/assembler.py build() 的输入输出 dict 形状，方案.md §4.2）：
 * [PipelineCard]=card['data']（单源）、[PipelineConfig]=cfg 六段合一、
 * [PipelineMessage]=msgs 单项、[PipelineResult]=返回值中 VM 消费的部分。
 */

/** 换行归一（assembler nz()：ST 输出一律 \n，\r\n / \r 折成 \n）。 */
internal fun nz(t: String): String = t.replace("\r\n", "\n").replace("\r", "\n")

/** 过宏的角色卡字段清单（assembler 步骤 3 CF 循环键，顺序一致）。 */
internal val CF_KEYS = listOf(
    "name", "description", "personality", "scenario", "first_mes",
    "mes_example", "system_prompt", "post_history_instructions", "creator_notes")

/**
 * 角色卡管线视图（对照 card['data'] + 顶层被消费字段；MineChat 卡单源存储，
 * 无 Python 的 data/顶层双份——校验偏差见 [PromptBuilder] KDoc 偏差 1）。
 * 经 [field]/[withField] 以 ST JSON 键名访问（校验 require / 覆盖 override 用）。
 */
data class PipelineCard(
    val name: String = "",
    val description: String = "",
    val personality: String = "",
    val scenario: String = "",
    /** first_mes 开场白（HIST 中 from_card 的 assistant 空消息回落内容）。 */
    val firstMes: String = "",
    /** mes_example 对话示例（dialogueExamples 槽 / {{mesExamplesRaw}} 宏）。 */
    val mesExample: String = "",
    /** system_prompt：非空时覆盖预设 main 槽（{{charPrompt}} 宏）。 */
    val systemPrompt: String = "",
    /** post_history_instructions：非空时写 jailbreak 槽（{{charInstruction}}/{{jailbreak}} 宏）。 */
    val postHistoryInstructions: String = "",
    val creatorNotes: String = "",
    val characterVersion: String = "",
) {
    /** ST 键名 → 字段值；未知键 null（Python d.get(k) → None 同义）。 */
    fun field(stKey: String): String? = when (stKey) {
        "name" -> name
        "description" -> description
        "personality" -> personality
        "scenario" -> scenario
        "first_mes" -> firstMes
        "mes_example" -> mesExample
        "system_prompt" -> systemPrompt
        "post_history_instructions" -> postHistoryInstructions
        "creator_notes" -> creatorNotes
        "character_version" -> characterVersion
        else -> null
    }

    /** 步骤 2 字段覆盖：ST 键名 → 新值；未知键原样返回（Python 顶层 card[k]=v 无对应，单源等价）。 */
    fun withField(stKey: String, value: String): PipelineCard = when (stKey) {
        "name" -> copy(name = value)
        "description" -> copy(description = value)
        "personality" -> copy(personality = value)
        "scenario" -> copy(scenario = value)
        "first_mes" -> copy(firstMes = value)
        "mes_example" -> copy(mesExample = value)
        "system_prompt" -> copy(systemPrompt = value)
        "post_history_instructions" -> copy(postHistoryInstructions = value)
        "creator_notes" -> copy(creatorNotes = value)
        "character_version" -> copy(characterVersion = value)
        else -> this
    }
}

/** 历史消息（对照 chat_hist['messages'] 单项；[fromCard]=true 的 assistant 空消息回落 first_mes）。 */
data class PipelineHistoryMessage(
    val role: String,
    val content: String,
    val fromCard: Boolean = false,
)

/** 管线消息（对照 msgs 单项）：slot 是槽位/来源标签；content/slot 被正则、宏、squash 就地改写（Python dict 可变语义）。 */
data class PipelineMessage(
    val role: String,
    var content: String,
    var slot: String,
)

/** 采样参数（对照 assembler 步骤 12 的 samp dict；null = 该键不进请求体，对齐「未设即不发」）。 */
data class SamplingParams(
    val temperature: Double? = null,
    val topP: Double? = null,
    val topK: Int? = null,
    val topA: Double? = null,
    val minP: Double? = null,
    val repetitionPenalty: Double? = null,
    val frequencyPenalty: Double? = null,
    val presencePenalty: Double? = null,
    val maxTokens: Int? = null,
    val stream: Boolean? = null,
)

/**
 * 管线配置（对照 cfg：CARD/PRESET/WORLD_INFO/REGEX/REQUEST/EXTENSION_PROMPTS 六段合一）。
 *
 * 默认值 = st_pipeline/配置.py 的实际配置（参考请求 9/9 逐字节所用）。注意：assembler 对
 * tie_break 缺键默认 'array_reverse'，但配置.py 显式 'uid_desc'（→ [MergeTieBreak.NATURAL]）；
 * PipelineConfig 恒全量给出，故默认取 NATURAL。NATURAL 是 ST 忠实路径：unshift 反转复刻在构建期
 * （[WorldBookLayout.join] / [WorldBookDepthGrouper]），merge 不再反转，否则 AT_DEPTH 双重反转。
 */
data class PipelineConfig(
    // ===== CARD =====
    /** 必填字段（Python 默认 ['name','first_mes']；客户端容忍无开场白助手时 VM 传 ["name"]）。 */
    val cardRequire: List<String> = listOf("name", "first_mes"),
    /** 字段覆盖表（非空串覆盖卡字段；Python `if v:` truthy 判定 = 非空串，空白串也算）。 */
    val cardOverride: Map<String, String> = emptyMap(),
    // ===== PRESET =====
    val presetEnabled: Boolean = true,
    val presetOnlyEnabled: Boolean = true,
    val usePresetSampling: Boolean = true,
    // ===== WORLD_INFO =====
    val wiStrategy: MergeStrategy = MergeStrategy.EVENLY,
    val wiAscending: Boolean = true,
    val wiTieBreak: MergeTieBreak = MergeTieBreak.NATURAL,
    val wiPositionOverrides: Map<String, WorldInfoPosition> = emptyMap(),
    val wiOnlyEnabled: Boolean = true,
    val wiDoActivation: Boolean = true,
    val wiRecursionRounds: Int = WorldBookActivator.MAX_ROUNDS,
    val wiInjectDepth: Boolean = true,
    // ===== REGEX =====
    /** 执行总开关（配置.py execute=False：脚本只登记不执行；App 语义由 VM 传 true）。 */
    val regexExecute: Boolean = false,
    /** 执行位置白名单（配置.py [1,5] = USER_INPUT + WORLD_INFO；生产接线面传 [1,2,5]
     *  聊天双位+世界书，见 ChatPromptAssembler；空 = 不过滤）。 */
    val regexPlacements: List<RegexPlacement> =
        listOf(RegexPlacement.USER_INPUT, RegexPlacement.WORLD_INFO),
    val regexOnlyNames: List<String> = emptyList(),
    // ===== REQUEST / CHAT_HISTORY / EXTENSION_PROMPTS =====
    /** {{user}} 宏值（Python 硬编码 'User'；MineChat 接线面传 UserProfile.name）。 */
    val userName: String = "User",
    /** {{persona}} 宏值 = 用户设定（Python 硬编码 ''；MineChat 接线面传 UserProfile.persona，空 = personaDescription 槽跳过）。 */
    val persona: String = "",
    /** {{model}} 宏值（Python REQ.model）。 */
    val model: String = "",
    /** 历史包装规则 role → 模板（Python chat_hist['包装规则']；{content} 占位）。 */
    val historyWrap: Map<String, String> = emptyMap(),
    /** 扩展提示词（键见 [PromptBuilder.EXT_KEYS]；空白值跳过）。 */
    val extensionPrompts: Map<String, String> = emptyMap(),
    /**
     * 手动采样三件套（REQUEST 段；仅 usePresetSampling=false 或无预设时进结果）。
     * App 语义默认 null = 未设、键不进请求体（无兜底）；配置.py 原实配为 1.0/2048/false，
     * golden 测试从 JSON 显式取参不依赖此默认，逐字节保真不受影响。
     */
    val manualTemperature: Double? = null,
    val manualMaxTokens: Int? = null,
    val manualStream: Boolean? = null,
    /** null = 跟随预设 squash_system_messages（Python REQ.squash_system 三态）。 */
    val squashSystem: Boolean? = null,
    val dropEmpty: Boolean = true,
    // ===== MVU 变量通道（T7；默认 null = 无变量链，既有调用方/golden 零改动）=====
    /**
     * MVU message 变量原料（`{{get_message_variable::stat_data.a}}` 等三宏的数据源；
     * 路径根 = `{stat_data, display_data, initialized_lorebooks}` 整份包装）。组装接线面
     * 传 `MessageVariableRepository.nearestWithData(链尾消息 id)` 的产物（D5：含自身向上）；
     * 包装构造是 core:domain 内部件（[macroContextOf] 内联消化），接线面不碰 JSON 形状。
     */
    val messageVariables: MessageVariable? = null,
)

/** 组装产物（对照 build() 返回 (body, report, msgs) 中 VM/golden 消费的部分）。 */
data class PipelineResult(
    /** 最终消息（squash 后 = body['messages'] 的 role/content，另带 slot 标签）。 */
    val messages: List<PipelineMessage>,
    val sampling: SamplingParams,
    /** 未替换宏（report['未替换宏']：全文扫描、去重、排序）。 */
    val unresolvedMacros: List<String>,
    /** 预设展开轨迹（report['预设']['展开轨迹']；无预设回退时为空）。 */
    val trace: List<PresetExpander.PresetTrace>,
)
