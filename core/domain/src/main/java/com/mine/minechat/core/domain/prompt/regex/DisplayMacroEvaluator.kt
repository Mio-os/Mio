package com.mine.minechat.core.domain.prompt.regex

import com.mine.minechat.core.domain.prompt.macro.MacroChatMessage
import com.mine.minechat.core.domain.prompt.macro.TavernMacroResolver
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole

/**
 * 非管线宏上下文求值器 —— ST substituteParams 的**实时宏上下文**承载点，两个消费端：
 * ① 显示端正则通道（engine.js:444 替换串拼装产物 / :460 trimStrings 条目，经 macroEval 钩子）；
 * ② 编辑落库通道全文宏烘焙（script.js:8115 决策 A，core:domain/prompt/pipeline
 *   ChatPromptAssembler.applyEditReceipt——每次编辑新建实例、update 后 eval 全文，非显示端单实例模式）。
 *
 * 设计（方案 B「渲染前临时变换」配套件，design/功能/显示正则通道/方案.md）：
 * - 用法 = ChatScreen remember 单实例，每次重组 [update] 刷新上下文；**实例身份稳定** →
 *   作 MessageBubble 换肤 remember 键时，流式逐字只有尾泡（内容键变化）重算，
 *   上下文刷新本身不扰动全列气泡（2026-10-10 快照层落地后，缓存键改用 [contextStamp]
 *   值指纹而非实例身份——实例是否存活不再影响命中，见显示换肤快照方案 D3）；
 * - [eval] 即 [RegexEngine.run] 的 macroEval 钩子（经 [DisplayRegexTransformer] 透传）；
 * - 注入面 = 显示期可得的非组装上下文宏：{{user}}/{{char}}/{{persona}}/{{model}}
 *   + {{lastMessage}}/{{timeDiff}} 系（[TavernMacroResolver.feedChat] 全量消息）；
 *   chatId 仅作 {{pick}} 哈希种子源注入（ST 无 {{chatId}} 宏，raw 保留 = 引擎真值）。
 *
 * **线程模型（2026-10-08 显示换肤通道 v2 · D7）**：[eval] 现在会**在后台线程**被调用
 * （换肤现算搬进 Dispatchers.Default），而 [update] 仍在组合期主线程 ⇒ 旧形态（就地改
 * `MacroContext`）会撕裂。现改为：
 *  - [update] 只组装一份**不可变输入快照**（[Inputs]：几个字符串 + 消息列表引用）并整体发布
 *    （`@Volatile`），**不碰 resolver**——顺带省掉旧形态每次重组都跑的 `messages.map`；
 *  - [eval] 在自身锁内**惰性应用**最新快照（仅当与已应用快照非同一实例，且锁内只读
 *    [pending] 不回写——回写会擦掉主线程刚发布的新快照），再求值 → 跨线程读一致，
 *    且同一快照只折算一次；resolver 的可变状态（context/chat/变量仓库）全程只在锁内被触碰。
 * 语义：解析结果与旧形态一致（快照为「最新 update」，永不更旧）；换肤缓存键 = [contextStamp]
 * 值指纹（确定性宏改上下文即时重算，动态宏定格烘焙，见 DisplayRegexPartCache KDoc）。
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

    /** 不可变输入快照：只持引用，不含任何可变结构（消息列表由上层整体替换发布）。 */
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

    /** 最新待应用快照（主线程写、任意线程读；整体换引用 ⇒ 读到的一定是完整快照）。 */
    @Volatile
    private var pending: Inputs? = null

    /** 已应用快照（仅锁内访问，按实例恒等比较）。 */
    private var applied: Inputs? = null

    /**
     * 刷新显示上下文（每次重组调用；只发布快照，零 resolver 触碰、无 Compose 态、不触发重组环）。
     * [chatId] = 会话 id（{{chatId}} 宏）；[messages] = 当前时间线全量消息（选中路径）。
     * 顺算 [contextStamp]（五值摘要，见 [DisplaySkinFingerprints.macroStamp]；µs 级）——
     * 换肤缓存键不再用本实例身份，改用该值指纹（跨进程稳定 ⇒ Home 往返/重启皆命中，见快照方案 D3）。
     */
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

    /**
     * 当前确定性宏上下文的持久指纹（[DisplaySkinFingerprints.macroStamp]，五值摘要）：
     * 值指纹而非实例身份——切会话（chatId 变）/改助手名/改档案/换模型 ⇒ 变；纯重组/往返/重启 ⇒ 不变。
     * 动态宏（{{random}}/{{lastMessage}}/{{timeDiff}}）不进指纹 = 烘焙定格语义（方案档案 D3）。
     */
    @Volatile
    var contextStamp: String = ""
        private set

    /** ST substituteParams 等价：全文宏替换（无宏原样返回；未知宏 raw 保留 = 引擎语义）。 */
    fun eval(text: String): String = synchronized(lock) {
        // 惰性应用最新快照：锁内**只读** pending（绝不回写，否则会擦掉主线程刚发布的新快照）
        pending?.takeIf { it !== applied }?.let {
            applyInputs(it)
            applied = it
        }
        resolver.apply(text) ?: text
    }

    /** 快照 → resolver 注入面（仅 [eval] 锁内调用）。 */
    private fun applyInputs(inputs: Inputs) {
        resolver.context.char = inputs.assistantName
        resolver.context.user = inputs.userName
        resolver.context.persona = inputs.persona
        resolver.context.model = inputs.modelName
        resolver.context.chatId = inputs.chatId
        resolver.feedChat(inputs.messages.map { it.toMacroMessage() })
    }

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