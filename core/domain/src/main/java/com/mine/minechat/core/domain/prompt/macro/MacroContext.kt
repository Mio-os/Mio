package com.mine.minechat.core.domain.prompt.macro

import com.mine.minechat.core.domain.prompt.macro.engine.MacroEnvInstruct
import kotlinx.serialization.json.JsonElement

/**
 * 宏上下文（门面 [TavernMacroResolver] 的注入原料；阶段 6 换芯后映射进新引擎
 * `MacroEnvRawContext`，见方案.md §4.2）。
 *
 * 字段刻意用 `var`：组装中途会补赋值（例如 `input` 在「最终宏替换」前才写入最后一条用户消息）。
 *
 * 键位与宏名对应（大小写不敏感）；阶段 6 后的语义变化：
 *  - `{{jailbreak}}` **不再是** [charInstruction] 别名——ST 新引擎无该宏注册
 *    （全 macros/ 目录仅 MacroEnvBuilder.js:103 卡字段映射一处，非宏），保留原文（R-23）；
 *  - [groupNotMuted] / [notChar] 已死——新引擎群组简化（MacroEnv.kt 头注·永久裁决）：
 *    group = groupNotMuted = groupOverride ?: char，notChar = groupOverride ?: user；
 *  - [maxPrompt] 已死——新引擎 `{{maxPrompt}}` = maxContext − maxResponse 计算值（R-21a）。
 */
class MacroContext(
    // ===== 名称 =====
    var user: String = "",
    var char: String = "",
    var group: String = "",
    var groupNotMuted: String = "",
    var notChar: String = "",
    // ===== 角色卡 =====
    var description: String = "",
    var personality: String = "",
    var scenario: String = "",
    var persona: String = "",
    var mesExamplesRaw: String = "",
    var charPrompt: String = "",
    var charInstruction: String = "",
    var creatorNotes: String = "",
    var charVersion: String = "",
    // ===== 状态 =====
    var model: String = "",
    var maxPrompt: String = "",
    // ===== 特殊 =====
    var input: String = "",
    var original: String = "",
    // ===== 阶段 6 扩展（§4.2，D9/D10=B：全默认值，既有调用方零改动）=====
    /** 角色卡 @Depth 备注（`{{charDepthPrompt}}`）。 */
    var charDepthPrompt: String = "",
    /** 卡首条消息（`{{charFirstMessage}}/{{greeting}}`）。 */
    var firstMessage: String = "",
    /** 卡交替问候语（`{{charFirstMessage::N}}` 索引取用）。 */
    var alternateGreetings: List<String> = emptyList(),
    /** 上下文窗口 token 上限（`{{maxPrompt}}` = maxContext − maxResponse，R-21a）。 */
    var maxContext: Int = 0,
    /** 单次回复 token 上限。 */
    var maxResponse: Int = 0,
    /** 聊天 id（`{{chatId}}` 系）。 */
    var chatId: String = "",
    /** instruct 示例分隔符（`{{exampleSeparator}}`，mesExamples 格式化用）。 */
    var exampleSeparator: String = "",
    /** instruct 对话起始头（`{{chatStart}}`）。 */
    var chatStart: String = "",
    /** instruct 模式开关（`{{instruct*}}` 16 宏壳门控，D10=B）。 */
    var instructEnabled: Boolean = false,
    /** instruct 15 序列字段（D10=B：缺省 '' → 未启用时 instruct 宏输出 ''）。 */
    var instruct: MacroEnvInstruct = MacroEnvInstruct(),
    /** 最近生成类型（`{{lastGenerationType}}`，打桩缺省 ''，§10.6）。 */
    var lastGenerationType: String = "",
    // ===== MVU 变量通道（T7；全默认值 ⇒ 既有调用方零改动，同阶段 6 扩字段手法）=====
    /**
     * MVU message 变量的**包装对象**（路径根 = `{stat_data, ...}` 整份，非 stat_data 本身；
     * `get/format/format_quoted_message_variable` 三宏的数据源）。null = 该会话无变量链
     * （宏按「无变量」语义输出）。由组装接线面从 `MessageVariableRepository.nearestWithData`
     * 构造注入（D5：链尾消息含自身向上）。
     */
    var messageVariables: JsonElement? = null,
)

/**
 * 宏引擎的聊天历史条目（`{{lastMessage}}` 系用）。
 * role 取 OpenAI 语义：`user` / `assistant` / `system`（新引擎映射 isUser/isSystem）。
 *
 * 阶段 6 扩展（§4.3，D9=B：全默认值，既有调用方零改动）；可空/缺省语义复刻 JS 存在性判定：
 * 映射进门面时 `swipes.ifEmpty { null }` ≡ 无 swipes 属性、`swipeId` 仅在
 * swipes 非空或非 0 时携带 ≡ swipe_id 有效（MacroEnvMessage KDoc）。
 */
data class MacroChatMessage(
    val role: String,
    val content: String,
    /** 发送时间戳 epoch millis（`{{timeDiff}}/{{idle_duration}}` 系）；null ≡ 无 send_date。 */
    val sendDate: Long? = null,
    /** 该消息的滑动版本列表；空 ≡ 无 swipes 属性。 */
    val swipes: List<String> = emptyList(),
    /** 当前选中滑动索引（0 起）。 */
    val swipeId: Int = 0,
)
