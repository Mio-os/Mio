package com.mine.mio.core.domain.prompt.pipeline

import com.mine.mio.core.domain.prompt.memory.MemoryPools
import com.mine.mio.core.domain.prompt.preset.PresetExpander
import com.mine.mio.core.model.BlockKind
import com.mine.mio.core.model.NativeBlock
import com.mine.mio.core.model.PromptImage
import com.mine.mio.core.model.PromptVideo
import com.mine.mio.core.model.ToolCall

// 换行归一：统一 \r\n / \r → \n。
internal fun nz(t: String): String = t.replace("\r\n", "\n").replace("\r", "\n")

// 过宏的角色卡字段清单。
internal val CF_KEYS = listOf(
    "name", "description", "personality", "scenario", "first_mes", "mes_example",
)

// 角色卡管线视图，经 field/withField 以标准键名访问。
data class PipelineCard(
    val name: String = "",
    val description: String = "",
    val personality: String = "",
    val scenario: String = "",
    val firstMes: String = "",
    val mesExample: String = "",
) {
    fun field(stKey: String): String? = when (stKey) {
        "name" -> name
        "description" -> description
        "personality" -> personality
        "scenario" -> scenario
        "first_mes" -> firstMes
        "mes_example" -> mesExample
        else -> null
    }

    fun withField(stKey: String, value: String): PipelineCard = when (stKey) {
        "name" -> copy(name = value)
        "description" -> copy(description = value)
        "personality" -> copy(personality = value)
        "scenario" -> copy(scenario = value)
        "first_mes" -> copy(firstMes = value)
        "mes_example" -> copy(mesExample = value)
        else -> this
    }
}

// 历史展开后的一段 wire 消息：带工具块的 ChatMessage 拆成段序列原样透传到请求体，绝不被预设改写。
data class HistorySegment(
    val role: String,
    val text: String = "",
    val toolCalls: List<ToolCall> = emptyList(),
    val toolCallId: String? = null,
    val toolName: String? = null,
    val nativeBlocks: List<NativeBlock> = emptyList(),
    val reasoning: String = "",
    val blockOrder: List<BlockKind> = emptyList(),
)

// 历史消息：segments/reasoning/thinkingSignatures 一律透传不改写。
data class PipelineHistoryMessage(
    val role: String,
    val content: String,
    val fromCard: Boolean = false,
    val segments: List<HistorySegment> = emptyList(),
    val reasoning: String = "",
    val thinkingSignatures: List<String> = emptyList(),
    val images: List<PromptImage> = emptyList(),
    val videos: List<PromptVideo> = emptyList(),
)

// 管线消息：segments 非空的行预设只负责摆放位置，宏/squash 一律跳过。
data class PipelineMessage(
    val role: String,
    var content: String,
    var slot: String,
    val segments: List<HistorySegment> = emptyList(),
    val reasoning: String = "",
    val thinkingSignatures: List<String> = emptyList(),
    val images: List<PromptImage> = emptyList(),
    val videos: List<PromptVideo> = emptyList(),
)

// 单轨上下文编译器配置（已彻底移除世界书、发包侧正则与角色卡非空强制校验）。
data class PipelineConfig(
    val cardRequire: List<String> = emptyList(),
    val cardOverride: Map<String, String> = emptyMap(),
    val presetEnabled: Boolean = true,
    val presetOnlyEnabled: Boolean = true,
    val userName: String = "User",
    val persona: String = "",
    val model: String = "",
    val historyWrap: Map<String, String> = emptyMap(),
    // 管线级系统提示覆盖（按轮指令通道，如流程/任务指令；非空时置首条 system 消息）。
    val systemPromptOverride: String = "",
    val squashSystem: Boolean = false,
    val dropEmpty: Boolean = true,
    val memoryPools: MemoryPools = MemoryPools.EMPTY,
    val skillCatalog: String = "",
    val toolNames: Set<String> = emptySet(),
    // 开放 MacroProviderRegistry 产出的所有业务宏与插件宏键值。
    val extraMacros: Map<String, String> = emptyMap(),
)

data class PipelineResult(
    val messages: List<PipelineMessage>,
    val unresolvedMacros: List<String>,
    val trace: List<PresetExpander.PresetTrace>,
)
