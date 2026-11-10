package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.domain.prompt.memory.MemoryPools
import com.mine.minechat.core.domain.prompt.preset.PresetExpander
import com.mine.minechat.core.domain.prompt.worldbook.MergeStrategy
import com.mine.minechat.core.domain.prompt.worldbook.MergeTieBreak
import com.mine.minechat.core.domain.prompt.worldbook.WorldBookActivator
import com.mine.minechat.core.model.NativeBlock
import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.ToolCall
import com.mine.minechat.core.model.WorldInfoPosition

// 组装管线数据契约（对照 st_pipeline/assembler.py build() 输入输出形状）：
// PipelineCard=card['data']、PipelineConfig=cfg 六段合一、PipelineMessage=msgs 单项、PipelineResult=返回值。

// 换行归一（assembler nz()：ST 输出一律 \n，\r\n / \r 折成 \n）。
internal fun nz(t: String): String = t.replace("\r\n", "\n").replace("\r", "\n")

// 过宏的角色卡字段清单（assembler 步骤 3 CF 循环键，顺序一致）。
internal val CF_KEYS = listOf(
    "name", "description", "personality", "scenario", "first_mes",
    "mes_example", "system_prompt", "post_history_instructions", "creator_notes")

// 角色卡管线视图（card['data'] 单源），经 field/withField 以 ST JSON 键名访问（校验/覆盖用）。
data class PipelineCard(
    val name: String = "",
    val description: String = "",
    val personality: String = "",
    val scenario: String = "",
    // first_mes 开场白（HIST 中 from_card 的 assistant 空消息回落内容）。
    val firstMes: String = "",
    // mes_example 对话示例（dialogueExamples 槽 / {{mesExamplesRaw}} 宏）。
    val mesExample: String = "",
    // system_prompt：非空时覆盖预设 main 槽（{{charPrompt}} 宏）。
    val systemPrompt: String = "",
    // post_history_instructions：非空时写 jailbreak 槽（{{charInstruction}}/{{jailbreak}} 宏）。
    val postHistoryInstructions: String = "",
    val creatorNotes: String = "",
    val characterVersion: String = "",
) {
    // ST 键名 → 字段值；未知键 null。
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

    // 步骤 2 字段覆盖：ST 键名 → 新值；未知键原样返回。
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

// 历史展开后的一段 wire 消息：带工具块的 ChatMessage 拆成段序列原样透传到请求体，不被预设改写。
// role = assistant/tool/user；nativeBlocks 仅 assistant 段 = 协议专有块原样透传（Claude thinking 签名）。
// reasoning = 该段之前的思考原文（思考回传载荷，OpenAI reasoning_content；透传不改写）。
data class HistorySegment(
    val role: String,
    val text: String = "",
    val toolCalls: List<ToolCall> = emptyList(),
    val toolCallId: String? = null,
    val toolName: String? = null,
    val nativeBlocks: List<NativeBlock> = emptyList(),
    val reasoning: String = "",
)

// 历史消息（chat_hist['messages'] 单项；fromCard=true 的 assistant 空消息回落 first_mes）。
// content = 正文（正则/宏/展示读它）；segments 非空时请求体按段回放，预设不感知也不改写。
// reasoning/thinkingSignatures = 思考回传载荷（2026-11-10）：与 segments 同待遇，管线只透传不改写；
// reasoning = 思考原文（OpenAI reasoning_content），thinkingSignatures = Claude 思考块签名。
data class PipelineHistoryMessage(
    val role: String,
    val content: String,
    val fromCard: Boolean = false,
    // 原生 wire 段（按序）；空 = 无工具结构，走旧的单条 `role + content` 形态。
    val segments: List<HistorySegment> = emptyList(),
    val reasoning: String = "",
    val thinkingSignatures: List<String> = emptyList(),
)

// 管线消息（msgs 单项）：slot 是槽位/来源标签，content/slot 被正则、宏、squash 就地改写。
// segments 非空 = 携带原生工具结构的历史行，预设只摆放位置，正则/宏/squash 一律跳过。
// reasoning/thinkingSignatures = 思考回传载荷，同 segments 待遇：只透传、不改写、不进宏扫描。
data class PipelineMessage(
    val role: String,
    var content: String,
    var slot: String,
    val segments: List<HistorySegment> = emptyList(),
    val reasoning: String = "",
    val thinkingSignatures: List<String> = emptyList(),
)

// 采样参数（assembler 步骤 12 samp dict）；null = 该键不进请求体。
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

// 管线配置（cfg：CARD/PRESET/WORLD_INFO/REGEX/REQUEST/EXTENSION_PROMPTS 六段合一），默认值对齐 st_pipeline/配置.py。
data class PipelineConfig(
    // ===== CARD =====
    // 必填字段（Python 默认 ['name','first_mes']；客户端容忍无开场白助手时 VM 传 ["name"]）。
    val cardRequire: List<String> = listOf("name", "first_mes"),
    // 字段覆盖表（非空串覆盖卡字段；Python `if v:` truthy 判定 = 非空串）。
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
    // 执行总开关（配置.py execute=False：脚本只登记不执行；App 语义由 VM 传 true）。
    val regexExecute: Boolean = false,
    // 执行位置白名单（生产接线面传 [1,2,5] 聊天双位+世界书；空 = 不过滤）。
    val regexPlacements: List<RegexPlacement> =
        listOf(RegexPlacement.USER_INPUT, RegexPlacement.WORLD_INFO),
    val regexOnlyNames: List<String> = emptyList(),
    // ===== REQUEST / CHAT_HISTORY / EXTENSION_PROMPTS =====
    // {{user}} 宏值（Python 硬编码 'User'；MineChat 接线面传 UserProfile.name）。
    val userName: String = "User",
    // {{persona}} 宏值 = 用户设定（MineChat 接线面传 UserProfile.persona，空 = personaDescription 槽跳过）。
    val persona: String = "",
    // {{model}} 宏值（Python REQ.model）。
    val model: String = "",
    // 历史包装规则 role → 模板（{content} 占位）。
    val historyWrap: Map<String, String> = emptyMap(),
    // 扩展提示词（键见 PromptBuilder.EXT_KEYS；空白值跳过）。
    val extensionPrompts: Map<String, String> = emptyMap(),
    // 手动采样三件套（仅 usePresetSampling=false 或无预设时进结果）；null = 未设、键不进请求体。
    val manualTemperature: Double? = null,
    val manualMaxTokens: Int? = null,
    val manualStream: Boolean? = null,
    // null = 跟随预设 squash_system_messages。
    val squashSystem: Boolean? = null,
    val dropEmpty: Boolean = true,
    // 记忆注入池（{{memory_*}}/{{profile_*}} 六宏取值源，MineChat 原生扩展）；由 ChatPromptAssembler 查库后传入。
    val memoryPools: MemoryPools = MemoryPools.EMPTY,
    // 技能目录池（{{skill}} 宏取值源，#72 M6 L1）：「名字：描述」目录行，只承载描述；由 ChatPromptAssembler 查库后传入。
    val skillCatalog: String = "",
)

// 组装产物（build() 返回中 VM/golden 消费的部分）。
data class PipelineResult(
    // 最终消息（squash 后 = body['messages'] 的 role/content，另带 slot 标签）。
    val messages: List<PipelineMessage>,
    val sampling: SamplingParams,
    // 未替换宏（全文扫描、去重、排序）。
    val unresolvedMacros: List<String>,
    // 预设展开轨迹（无预设回退时为空）。
    val trace: List<PresetExpander.PresetTrace>,
)