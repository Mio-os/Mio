package com.mine.minechat.core.domain.prompt.regex

import com.mine.minechat.core.domain.prompt.macro.MacroChatMessage
import com.mine.minechat.core.domain.prompt.macro.MacroContext
import com.mine.minechat.core.domain.prompt.macro.TavernMacroResolver
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole

/**
 * 非管线宏上下文求值器 —— ST substituteParams 的**实时宏上下文**承载点，两个消费端：
 * ① 显示端正则通道（engine.js:444 替换串拼装产物 / :460 trimStrings 条目，经 macroEval 钩子）；
 * ② 编辑落库通道全文宏烘焙（script.js:8115 决策 A，feature/chat ChatPromptAssembler.applyEditReceipt
 * ——每次编辑新建实例、update 后 eval 全文，非显示端单实例模式）。
 *
 * 设计（方案 B「渲染前临时变换」配套件，design/功能/显示正则通道/方案.md）：
 * - 用法 = ChatScreen remember 单实例，每次重组 [update] 刷新上下文；**实例身份稳定** →
 *   作 MessageBubble 换肤 remember 键时，流式逐字只有尾泡（内容键变化）重算，
 *   上下文刷新本身不扰动全列气泡；
 * - [eval] 即 [RegexEngine.run] 的 macroEval 钩子（经 [DisplayRegexTransformer] 透传）；
 * - 注入面 = 显示期可得的非组装上下文宏：{{user}}/{{char}}/{{persona}}/{{model}}
 *   + {{lastMessage}}/{{timeDiff}} 系（[TavernMacroResolver.feedChat] 全量消息）；
 *   chatId 仅作 {{pick}} 哈希种子源注入（ST 无 {{chatId}} 宏，raw 保留 = 引擎真值）。
 *
 * 与 ST 的已记录偏差：
 * - 卡字段宏（{{description}}/{{scenario}} 等）不注入——显示端不持角色卡解析产物；ST 的
 *   substituteParams 上下文含卡字段，但显示正则替换串消费卡字段宏属罕见路径（文档化）；
 * - swipes/swipeId 不注入（本 App 版本树在消息仓库侧，显示端消息列表不带滑动版本列表；
 *   {{swipes}}/{{swipeId}} 输出 '' = 引擎缺省语义）；
 * - 方案 B 存储差异：本端库储 = 原文，ST 存储 = 落库期改写文（生成 cleanUpMessage:6422 /
 *   编辑 :8100-8119）。编辑通道已落地（2026-09-16）：编辑落库 = 原文 + 全文宏烘焙（决策 A），
 *   正则 receipt **不落库**（消费端补跑默认档，落库烘焙 = 二次变换）——净可见语义 ≡ ST；
 *   runOnEdit=false 消费端偏差文档化于 design/功能/编辑落库通道/方案.md。
 */
class DisplayMacroEvaluator {

    private val context = MacroContext()
    private val resolver = TavernMacroResolver(context)

    /**
     * 刷新显示上下文（每次重组调用；字段幂等赋值 + 历史重喂，无 Compose 态、不触发重组环）。
     * [chatId] = 会话 id（{{chatId}} 宏）；[messages] = 当前时间线全量消息（选中路径）。
     */
    fun update(
        assistantName: String,
        userName: String,
        persona: String,
        modelName: String,
        chatId: String,
        messages: List<ChatMessage>,
    ) {
        context.char = assistantName
        context.user = userName
        context.persona = persona
        context.model = modelName
        context.chatId = chatId
        resolver.feedChat(messages.map { it.toMacroMessage() })
    }

    /** ST substituteParams 等价：全文宏替换（无宏原样返回；未知宏 raw 保留 = 引擎语义）。 */
    fun eval(text: String): String = resolver.apply(text) ?: text

    /**
     * ChatMessage → MacroChatMessage：role 取 OpenAI 语义（本模型 ChatRole 仅 User/Assistant），
     * content = Text parts 以 '\n' 拼接（Thinking/Tool/Image/Document 不进宏历史——ST chat.mes
     * 同构：存储文只有正文），sendDate = createdAt（{{timeDiff}}/{{idle_duration}} 系数据源）。
     */
    private fun ChatMessage.toMacroMessage() = MacroChatMessage(
        role = if (role == ChatRole.User) "user" else "assistant",
        content = parts.filterIsInstance<ChatMessagePart.Text>().joinToString("\n") { it.content },
        sendDate = createdAt,
    )
}
