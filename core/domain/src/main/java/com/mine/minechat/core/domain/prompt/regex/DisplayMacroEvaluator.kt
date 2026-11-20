package com.mine.minechat.core.domain.prompt.regex

import com.mine.minechat.core.domain.prompt.macro.MacroChatMessage
import com.mine.minechat.core.domain.prompt.macro.TavernMacroResolver
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole

// 显示端实时宏上下文求值器：供显示正则通道与编辑落库宏烘焙调用，注入 {{user}}/{{char}}/{{lastMessage}} 等显示期宏。
// 线程安全：update 主线程发布不可变快照，eval 在锁内惰性应用最新快照后求值。
class DisplayMacroEvaluator {

    // 不可变输入快照
    private class Inputs(
        val assistantName: String,
        val userName: String,
        val persona: String,
        val modelName: String,
        val chatId: String,
        val messages: List<ChatMessage>,
    )

    private val resolver = TavernMacroResolver()
    private val lock = Any()

    // 最新待应用快照（@Volatile 整体换引用发布）
    @Volatile
    private var pending: Inputs? = null

    // 已应用快照（仅锁内访问）
    private var applied: Inputs? = null

    // 刷新显示上下文：发布新快照并顺算 contextStamp 指纹，供每次重组调用。
    fun update(
        assistantName: String,
        userName: String,
        persona: String,
        modelName: String,
        chatId: String,
        messages: List<ChatMessage>,
    ) {
        pending = Inputs(assistantName, userName, persona, modelName, chatId, messages)
        contextStamp = DisplaySkinFingerprints.macroStamp(assistantName, userName, persona, modelName, chatId)
    }

    /** Independent evaluator for preparing a specific presentation window after its page has left. */
    fun forMessages(messages: List<ChatMessage>): DisplayMacroEvaluator = DisplayMacroEvaluator().also { copy ->
        pending?.let { copy.update(it.assistantName, it.userName, it.persona, it.modelName, it.chatId, messages) }
    }

    // 确定性宏上下文的值指纹：上下文变则变，重组/重启不变；动态宏不进指纹（定格烘焙）。
    @Volatile
    var contextStamp: String = ""
        private set

    // ST substituteParams 等价：全文宏替换，未知宏原样保留。
    fun eval(text: String): String = synchronized(lock) {
        // 锁内只读 pending，惰性应用最新快照
        pending?.takeIf { it !== applied }?.let {
            applyInputs(it)
            applied = it
        }
        resolver.apply(text) ?: text
    }

    // 将快照注入 resolver（仅 eval 锁内调用）。
    private fun applyInputs(inputs: Inputs) {
        resolver.context.char = inputs.assistantName
        resolver.context.user = inputs.userName
        resolver.context.persona = inputs.persona
        resolver.context.model = inputs.modelName
        resolver.context.chatId = inputs.chatId
        resolver.feedChat(inputs.messages.map { it.toMacroMessage() })
    }

    // ChatMessage → 宏历史条目：仅正文 Text parts 进宏历史，createdAt 作时间宏数据源。
    private fun ChatMessage.toMacroMessage() = MacroChatMessage(
        role = if (role == ChatRole.User) "user" else "assistant",
        content = parts.filterIsInstance<ChatMessagePart.Text>().joinToString("\n") { it.content },
        sendDate = createdAt,
    )
}