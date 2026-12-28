package com.mine.mio.core.domain.prompt.macro

import com.mine.mio.core.domain.prompt.macro.engine.MacroEnvInstruct
import com.mine.mio.core.domain.prompt.memory.MemoryPools
import kotlinx.serialization.json.JsonElement

// 宏上下文：宏引擎的注入原料（键位与宏名对应，大小写不敏感）；字段用 var 供组装中途补赋值。
class MacroContext(
    var user: String = "",
    var char: String = "",
    var group: String = "",
    var groupNotMuted: String = "",
    var notChar: String = "",
    // 角色卡
    var description: String = "",
    var personality: String = "",
    var scenario: String = "",
    var persona: String = "",
    var mesExamplesRaw: String = "",
    // 状态
    var model: String = "",
    // 特殊
    var input: String = "",
    var original: String = "",
    // 阶段 6 扩展（全默认值，既有调用方零改动）
    // 角色卡 @Depth 备注（`{{charDepthPrompt}}`）。
    var charDepthPrompt: String = "",
    // 卡首条消息（`{{charFirstMessage}}/{{greeting}}`）。
    var firstMessage: String = "",
    // 卡交替问候语（`{{charFirstMessage::N}}` 索引取用）。
    var alternateGreetings: List<String> = emptyList(),
    // 上下文窗口 token 上限（`{{maxPrompt}}` = maxContext − maxResponse）。
    var maxContext: Int = 0,
    // 单次回复 token 上限。
    var maxResponse: Int = 0,
    // 聊天 id（`{{chatId}}` 系）。
    var chatId: String = "",
    // instruct 示例分隔符（`{{exampleSeparator}}`，mesExamples 格式化用）。
    var exampleSeparator: String = "",
    // instruct 对话起始头（`{{chatStart}}`）。
    var chatStart: String = "",
    // instruct 模式开关（`{{instruct*}}` 16 宏壳门控）。
    var instructEnabled: Boolean = false,
    // instruct 15 序列字段（缺省 '' → 未启用时 instruct 宏输出 ''）。
    var instruct: MacroEnvInstruct = MacroEnvInstruct(),
    // 最近生成类型（`{{lastGenerationType}}`）。
    var lastGenerationType: String = "",
    // 记忆注入池取值源（Mio 原生扩展）：组装前由 ChatPromptAssembler 查库算好，此处只作透传载体；
    // 宏引擎同步纯函数，不可在 handler 内查库。缺省 EMPTY = 六宏全空。
    var memoryPools: MemoryPools = MemoryPools.EMPTY,
    // 技能目录池取值源（{{skill}} 宏，#72 M6 L1）：同上——suspend 侧预取的「名字：描述」目录行；
    // 只承载描述不承载正文；缺省空串 = 宏展开为空（不摆位不注入）。
    var skillCatalog: String = "",
    // 本步真实可调用工具名集（{{hasTool::*}} 门禁取值源，2026-11-14）：组装时由调用方按当步工具表现取
    //（常驻 ∪ search_tools 已揭示）；缺省空集 = 门禁全关（不接线就不声明）。
    var toolNames: Set<String> = emptySet(),
    // 开放宏提供者注入的自定义键值对（经 MacroProviderRegistry 预解析后透传进宏引擎）。
    var extraMacros: Map<String, String> = emptyMap(),
)

// 宏引擎的聊天历史条目（`{{lastMessage}}` 系用）；role 取 OpenAI 语义 user/assistant/system。
// 可空/缺省语义复刻 JS 存在性判定（空 swipes ≡ 无 swipes 属性）。
data class MacroChatMessage(
    val role: String,
    val content: String,
    // 发送时间戳 epoch millis（`{{timeDiff}}/{{idle_duration}}` 系）；null ≡ 无 send_date。
    val sendDate: Long? = null,
    // 该消息的滑动版本列表；空 ≡ 无 swipes 属性。
    val swipes: List<String> = emptyList(),
    // 当前选中滑动索引（0 起）。
    val swipeId: Int = 0,
)
