package com.mine.minechat.core.domain.task

import com.mine.minechat.core.domain.chat.ChainWindow
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart

/**
 * 预算尺子：估「当前历史有多大」，供触发线比较与门禁 ④ 使用。
 *
 * 项目没有 tokenizer。主尺子是**上一轮真实 usage**：取窗口内最近一条带 usage 的消息，
 * 把它的 `promptTokens` 当历史规模锚点，其后新增消息与本轮输入用**字符估算**补齐。
 *
 * 口径是「发送窗口」而非「完整链」：压缩不删老行，完整链上永远留着已折叠的历史，
 * 拿它估会双向高估。故 [historyTokens] 自己按 [ChainWindow.foldStartIndex] 切窗口，
 * 调用方只管交完整链进来。
 *
 * 已知高估（安全侧，接受）：`promptTokens` 是整个请求的计费数，含系统提示 / 世界书 / 角色卡 / 预设，
 * 固定开销被算进历史 ⇒ 偏早触发。刚压完那一轮锚点仍反映压缩前的量，只影响一轮。
 *
 * 纯函数（不碰 Room / Context），JVM 可测。
 */
object CompressionBudget {

    /** 拉丁文每多少字符算 1 token（中文按 1 字 ≈ 1 token）。 */
    const val CHARS_PER_TOKEN_LATIN = 4

    /** 每条消息的固定开销（role 标记、分隔符、模板壳），只为避免极短消息被估成 0。 */
    const val PER_MESSAGE_OVERHEAD_TOKENS = 4

    /** 字符估算：CJK 按 1 token/字，其余按 [CHARS_PER_TOKEN_LATIN] 字符 1 token，向上取整。空串 = 0。 */
    fun estimateTokens(text: String): Int {
        if (text.isEmpty()) return 0
        var cjk = 0
        var other = 0
        for (ch in text) {
            if (isCjk(ch)) cjk++ else other++
        }
        return cjk + (other + CHARS_PER_TOKEN_LATIN - 1) / CHARS_PER_TOKEN_LATIN
    }

    /**
     * 一组消息的估算：可计量文本（正文 / 摘要正文 / 工具入参与结果）+ 每条固定开销。
     * 图片与文件附件不计（内容在提示词管线里另行展开）。
     */
    fun estimateMessagesTokens(messages: List<ChatMessage>): Int =
        messages.sumOf { estimateTokens(measurableText(it)) + PER_MESSAGE_OVERHEAD_TOKENS }

    /**
     * 当前**发送窗口**的历史规模：
     *
     * ```
     * 窗口 = 完整链自折叠缝起
     * 锚点 = 窗口内最近一条带 usage（promptTokens > 0）的消息
     * 预算 = 锚点.promptTokens + 估算(锚点之后的窗口消息) + 估算(pendingInput)
     * 无锚点 → 窗口全量字符估算 + 输入估算
     * ```
     *
     * [pendingInput] = 本轮尚未落库的用户输入（不在链上，但对本轮请求是真实开销）。
     *
     * 锚点取 `lastUsage`（末轮）而非 `usage`（本次生成累计）：后者会把多轮工具循环求和，
     * 算成 N 倍真实上下文。`lastUsage` 也与输入栏上下文环同源，两边必须一致。
     * `lastUsage` 为空时回落 `usage`，再没有则回落纯字符估算。
     */
    fun historyTokens(chain: List<ChatMessage>, pendingInput: String = ""): Int {
        val window = chain.subList(ChainWindow.foldStartIndex(chain), chain.size)
        val anchor = window.indexOfLast { ((it.lastUsage ?: it.usage)?.promptTokens ?: 0) > 0 }
        val anchorTokens = if (anchor < 0) {
            0
        } else {
            window[anchor].lastUsage?.promptTokens ?: window[anchor].usage?.promptTokens ?: 0
        }
        val tail = if (anchor < 0) window else window.subList(anchor + 1, window.size)
        return anchorTokens + estimateMessagesTokens(tail) + estimateTokens(pendingInput)
    }

    /** 参与计量的文本：正文 / 摘要正文 / 工具入参与结果（其余 part 不计）。 */
    private fun measurableText(message: ChatMessage): String = buildString {
        for (part in message.parts) {
            when (part) {
                is ChatMessagePart.Text -> append(part.content)
                is ChatMessagePart.Summary -> append(part.content)
                is ChatMessagePart.Tool -> append(part.arguments).append(part.content)
                else -> Unit
            }
        }
    }

    /** CJK 区判定（CJK 标点 / 假名 / 汉字 / 谚文 / 全角）：按 1 字 ≈ 1 token 计。 */
    private fun isCjk(ch: Char): Boolean = when (ch.code) {
        in 0x3000..0x303F -> true   // CJK 标点
        in 0x3040..0x30FF -> true   // 日文假名
        in 0x3400..0x4DBF -> true   // 汉字扩展 A
        in 0x4E00..0x9FFF -> true   // 汉字基本区
        in 0xAC00..0xD7AF -> true   // 谚文音节
        in 0xF900..0xFAFF -> true   // 汉字兼容区
        in 0xFF00..0xFF60 -> true   // 全角形式
        else -> false
    }
}