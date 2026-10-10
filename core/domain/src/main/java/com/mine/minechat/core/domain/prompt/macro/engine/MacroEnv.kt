package com.mine.minechat.core.domain.prompt.macro.engine

/**
 * 宏执行环境 —— ST `MacroEnv.types.js` + `MacroEnvBuilder.js` 移植（方案 §10.4/D9）。
 *
 * 结构适配（对照 ST 的差异，均记录于方案）：
 * - ST 的 name1/name2/characters/groups/getGeneratingModel 来自浏览器全局态；MineChat 无全局态 →
 *   [MacroEnvRawContext] 显式携带全部原料，由调用方（阶段 6 门面）注入；
 * - ST 变量走全局 ctx.variables；此处挂 [MacroEnv.variables]（golden harness 预置注入）；
 * - 群组简化（永久）：MineChat 无群聊 → getGroupValue 的 selected_group 恒空分支：
 *   group = groupNotMuted = groupOverride ?: char，notChar = groupOverride ?: user；
 * - Provider 机制（扩展注入口）不移植 → buildFromRawEnv 退化为直接构造；
 * - Object.freeze 不移植（Kotlin val 不可变即等价）；replaceCharacterCard 的懒 getter
 *   代理退化为 [MacroEnvRawContext.character] 直接携带（D9=B：扩字段带默认值）。
 */

/** 动态宏值（ST DynamicMacroValue = string | MacroHandler | MacroDefinitionOptions 的 sealed 化）。 */
sealed interface DynamicMacroValue

/** 字符串直值（ST：dynamicMacros 值为 string）。 */
data class DynamicMacroStringValue(val value: String) : DynamicMacroValue

/** 处理器函数（ST：值为 MacroHandler）。 */
data class DynamicMacroHandlerValue(val handler: MacroHandler) : DynamicMacroValue

/**
 * 完整定义选项（ST：值为 MacroDefinitionOptions）。
 * [MacroDefinitionOptions.handler] 可为 null —— 复刻 ST `{unnamedArgs:1}` 无 handler 形态
 * （resolveMacro → 'not defined correctly' warning）。
 */
data class DynamicMacroOptionsValue(val options: MacroDefinitionOptions) : DynamicMacroValue

/** ST MacroEnvNames。 */
data class MacroEnvNames(
    val user: String = "",
    val char: String = "",
    val group: String = "",
    val groupNotMuted: String = "",
    val notChar: String = "",
)

/** ST MacroEnvCharacter（全字段 optional；D9=B 默认 ''/[]，阶段 6 接线真实卡字段）。 */
data class MacroEnvCharacter(
    val description: String = "",
    val personality: String = "",
    val scenario: String = "",
    val persona: String = "",
    val charPrompt: String = "",
    val charInstruction: String = "",
    val mesExamplesRaw: String = "",
    val charDepthPrompt: String = "",
    val creatorNotes: String = "",
    val version: String = "",
    val firstMessage: String = "",
    val alternateGreetings: List<String> = emptyList(),
)

/** ST MacroEnvSystem。 */
data class MacroEnvSystem(val model: String = "")

/** ST MacroEnvFunctions：original 为 one-shot 闭包（首调后返回 ''）；postProcess 缺省恒等。 */
data class MacroEnvFunctions(
    val original: (() -> String)? = null,
    val postProcess: (String) -> String = { it },
)

/** ST ctx.variables.local/global 的显式载体（结构适配见文件头）。 */
data class MacroVariableStores(
    val local: MacroVariableStore = MapVariableStore(),
    val global: MacroVariableStore = MapVariableStore(),
)

/**
 * 聊天消息（引擎自有形状，ST chat 数组项的引擎视角投影；不引门面类型）。
 * 可空字段复刻 JS 存在性判定（chat-macros.js getLastMessageId / lastSwipeId 等）：
 * swipes=null ≡ 无 swipes 属性；swipeId=null ≡ swipe_id 非 number。
 */
data class MacroEnvMessage(
    val mes: String = "",
    val isUser: Boolean = false,
    val isSystem: Boolean = false,
    val swipes: List<String>? = null,
    val swipeId: Int? = null,
    val sendDate: Long? = null,
)

/** ST power_user.instruct 的 15 序列字段（D10=B：移植 instruct 宏壳，预留字段缺省 ''）。 */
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

/** ST power_user（instruct/sysprompt 门控段）+ context（example_separator/chat_start）。 */
data class MacroEnvSettings(
    val instructEnabled: Boolean = false,
    val instruct: MacroEnvInstruct = MacroEnvInstruct(),
    val syspromptEnabled: Boolean = false,
    val syspromptContent: String = "",
    val preferCharacterPrompt: Boolean = false,
    val exampleSeparator: String = "",
    val chatStart: String = "",
)

/** ST MacroEnv（contentHash = cyrb53(content)；dynamicMacros 键已 lowercase；extra 供未来扩展）。 */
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
    /** MVU message 变量包装对象（`get/format/format_quoted_message_variable` 宏的数据源；null = 无变量链）。MineChat 扩展，非 ST 字段。 */
    val messageVariables: kotlinx.serialization.json.JsonElement? = null,
)

/** ST MacroEnvRawContext（原料显式化，见文件头适配说明）。 */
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
    /** MVU message 变量包装对象（与 [MacroEnv.messageVariables] 对应）。 */
    val messageVariables: kotlinx.serialization.json.JsonElement? = null,
)

/** ST MacroEnvBuilder（单例 + provider 列表 → object 直接构造）。 */
object MacroEnvBuilder {

    /** ST buildFromRawEnv 全流程（provider 段不移植）。 */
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
            messageVariables = ctx.messageVariables,
            nowMillis = ctx.nowMillis ?: System.currentTimeMillis(),
            pickRerollSeed = ctx.pickRerollSeed,
        )
    }

    /**
     * ST utils.js getStringHash —— cyrb53 变体（bryc, public domain；ST :535-536 两处尾乘常量
     * 均为 3266489909，与 bryc 原版不同，照 ST 移植），53 位字符串哈希。
     * Math.imul = 32 位回绕乘 ≡ Kotlin Int `*`（溢出回绕同语义）；JS 无符号字面量经 .toInt()
     * 取低 32 位同位表示；`>>>` ≡ ushr；typeof 护栏强类型不可达不移植；返回值 < 2^53，
     * Long 运算与 JS double 精确同值。
     */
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
