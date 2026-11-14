package com.mine.minechat.core.domain.prompt.macro.engine

// 宏执行环境：ST MacroEnv.types.js + MacroEnvBuilder.js 移植；原料由 MacroEnvRawContext 显式注入。
// 与 ST 差异：无全局态、变量挂 MacroEnv.variables、群组简化为恒空分支、Provider 机制不移植。

// 动态宏值（ST DynamicMacroValue 的 sealed 化）。
sealed interface DynamicMacroValue

// 字符串直值。
data class DynamicMacroStringValue(val value: String) : DynamicMacroValue

// 处理器函数。
data class DynamicMacroHandlerValue(val handler: MacroHandler) : DynamicMacroValue

// 完整定义选项（handler 可空，复刻 ST 无 handler 形态）。
data class DynamicMacroOptionsValue(val options: MacroDefinitionOptions) : DynamicMacroValue

// ST MacroEnvNames。
data class MacroEnvNames(
    val user: String = "",
    val char: String = "",
    val group: String = "",
    val groupNotMuted: String = "",
    val notChar: String = "",
)

// ST MacroEnvCharacter（角色卡字段，经 TavernMacroResolver.buildEnv 注入——已接线）；charPrompt/charInstruction/creatorNotes/version
// 已随卡字段退役（2026-11-11）：系统提示由预设承载，{{charPrompt}} 系宏不再注册。
data class MacroEnvCharacter(
    val description: String = "",
    val personality: String = "",
    val scenario: String = "",
    val persona: String = "",
    val mesExamplesRaw: String = "",
    val charDepthPrompt: String = "",
    val firstMessage: String = "",
    val alternateGreetings: List<String> = emptyList(),
)

// ST MacroEnvSystem。
data class MacroEnvSystem(val model: String = "")

// ST MacroEnvFunctions：original 为 one-shot 闭包（首调后返回 ''）；postProcess 缺省恒等。
data class MacroEnvFunctions(
    val original: (() -> String)? = null,
    val postProcess: (String) -> String = { it },
)

// ST ctx.variables.local/global 的显式载体。
data class MacroVariableStores(
    val local: MacroVariableStore = MapVariableStore(),
    val global: MacroVariableStore = MapVariableStore(),
)

// 聊天消息（引擎自有形状；可空字段复刻 JS 存在性判定语义）。
data class MacroEnvMessage(
    val mes: String = "",
    val isUser: Boolean = false,
    val isSystem: Boolean = false,
    val swipes: List<String>? = null,
    val swipeId: Int? = null,
    val sendDate: Long? = null,
)

// ST power_user.instruct 的 15 序列字段（缺省 ''）。
data class MacroEnvInstruct(
    val storyStringPrefix: String = "",
    val storyStringSuffix: String = "",
    val inputSequence: String = "",
    val inputSuffix: String = "",
    val outputSequence: String = "",
    val outputSuffix: String = "",
    val systemSequence: String = "",
    val systemSuffix: String = "",
    val firstOutputSequence: String = "",
    val lastOutputSequence: String = "",
    val stopSequence: String = "",
    val userAlignmentMessage: String = "",
    val lastSystemSequence: String = "",
    val firstInputSequence: String = "",
    val lastInputSequence: String = "",
)

// ST power_user（instruct/sysprompt 门控段）+ context 相关设置。
data class MacroEnvSettings(
    val instructEnabled: Boolean = false,
    val instruct: MacroEnvInstruct = MacroEnvInstruct(),
    val syspromptEnabled: Boolean = false,
    val syspromptContent: String = "",
    val exampleSeparator: String = "",
    val chatStart: String = "",
)

// ST MacroEnv：一次求值全程不变的环境（contentHash = cyrb53(content)；dynamicMacros 键已 lowercase）。
data class MacroEnv(
    val content: String,
    val contentHash: Long,
    val names: MacroEnvNames = MacroEnvNames(),
    val character: MacroEnvCharacter = MacroEnvCharacter(),
    val system: MacroEnvSystem = MacroEnvSystem(),
    val functions: MacroEnvFunctions = MacroEnvFunctions(),
    val dynamicMacros: Map<String, DynamicMacroValue> = emptyMap(),
    val extra: MutableMap<String, Any?> = mutableMapOf(),
    val variables: MacroVariableStores = MacroVariableStores(),
    // ---- 阶段 4 扩字段（D9/D10=B：全带默认值，调用方零改；接线为阶段 6 门面职责）----
    val messages: List<MacroEnvMessage> = emptyList(),
    val chatId: String = "",
    val maxContext: Int = 0,
    val maxResponse: Int = 0,
    val outlets: Map<String, String> = emptyMap(),
    val settings: MacroEnvSettings = MacroEnvSettings(),
    val lastGenerationType: String = "",
    val nowMillis: Long = System.currentTimeMillis(),
    val pickRerollSeed: Long? = null,
    // 本步真实可调用工具名集（已 lowercase）：{{hasTool::*}} 门禁取值源（MineChat 原生扩展）。
    // 只作布尔判定用，**不进 prompt**——文本与摆位仍归预设（见 ToolGateMacros）。
    val toolNames: Set<String> = emptySet(),
)

// ST MacroEnvRawContext：环境原料，由调用方显式携带。
data class MacroEnvRawContext(
    val content: String,
    val name1: String? = null,
    val name2: String? = null,
    val name1Override: String? = null,
    val name2Override: String? = null,
    val groupOverride: String? = null,
    val model: String = "",
    val character: MacroEnvCharacter = MacroEnvCharacter(),
    val dynamicMacros: Map<String, DynamicMacroValue>? = null,
    val postProcessFn: ((String) -> String)? = null,
    val original: String? = null,
    val variables: MacroVariableStores? = null,
    // ---- 阶段 4 扩字段（与 MacroEnv 一一对应；nowMillis=null → builder 取当前时刻）----
    val messages: List<MacroEnvMessage> = emptyList(),
    val chatId: String = "",
    val maxContext: Int = 0,
    val maxResponse: Int = 0,
    val outlets: Map<String, String> = emptyMap(),
    val settings: MacroEnvSettings = MacroEnvSettings(),
    val lastGenerationType: String = "",
    val nowMillis: Long? = null,
    val pickRerollSeed: Long? = null,
    // 本步真实可调用工具名集（{{hasTool::*}} 门禁取值源）；缺省空 = 门禁全关（未接线不撒谎）。
    val toolNames: Set<String> = emptySet(),
)

// ST MacroEnvBuilder（单例 + provider 列表 → object 直接构造）。
object MacroEnvBuilder {

    // ST buildFromRawEnv 全流程（provider 段不移植）。
    fun buildFromRawEnv(ctx: MacroEnvRawContext): MacroEnv {
        val user = ctx.name1Override ?: ctx.name1 ?: ""
        val char = ctx.name2Override ?: ctx.name2 ?: ""
        // 群组简化：groupOverride ?? (selected_group 恒空 → char / user 分支)
        val group = ctx.groupOverride ?: char
        val groupNotMuted = ctx.groupOverride ?: char
        val notChar = ctx.groupOverride ?: user
        val original = ctx.original?.let { value ->
            var substituted = false
            {
                if (substituted) "" else { substituted = true; value }
            }
        }
        val dynamic = ctx.dynamicMacros?.entries?.associate { (key, v) -> key.lowercase() to v } ?: emptyMap()
        return MacroEnv(
            content = ctx.content,
            contentHash = getStringHash(ctx.content),
            names = MacroEnvNames(user, char, group, groupNotMuted, notChar),
            character = ctx.character,
            system = MacroEnvSystem(ctx.model),
            functions = MacroEnvFunctions(original, ctx.postProcessFn ?: { it }),
            dynamicMacros = dynamic,
            variables = ctx.variables ?: MacroVariableStores(),
            messages = ctx.messages,
            chatId = ctx.chatId,
            maxContext = ctx.maxContext,
            maxResponse = ctx.maxResponse,
            outlets = ctx.outlets,
            settings = ctx.settings,
            lastGenerationType = ctx.lastGenerationType,
            nowMillis = ctx.nowMillis ?: System.currentTimeMillis(),
            pickRerollSeed = ctx.pickRerollSeed,
            toolNames = ctx.toolNames,
        )
    }

    // ST getStringHash：cyrb53 变体的 53 位字符串哈希（尾乘常量照 ST 移植）。
    fun getStringHash(str: String, seed: Int = 0): Long {
        var h1 = 0xdeadbeef.toInt() xor seed
        var h2 = 0x41c6ce57 xor seed
        for (ch in str) {
            val code = ch.code
            h1 = (h1 xor code) * 2654435761.toInt()
            h2 = (h2 xor code) * 1597334677.toInt()
        }
        h1 = (h1 xor (h1 ushr 16)) * 2246822507.toInt() xor (h2 xor (h2 ushr 13)) * 3266489909.toInt()
        h2 = (h2 xor (h2 ushr 16)) * 2246822507.toInt() xor (h1 xor (h1 ushr 13)) * 3266489909.toInt()
        return 4294967296L * (2097151L and h2.toLong()) + (h1.toLong() and 0xFFFFFFFFL)
    }
}
