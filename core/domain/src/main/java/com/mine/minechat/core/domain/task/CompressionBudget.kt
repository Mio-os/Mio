package com.mine.minechat.core.domain.task

import com.mine.minechat.core.domain.chat.ChainWindow
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart

/**
 * 预算尺子（2026-09-27 上下文压缩阶段 3，方案 §6）：估「当前历史有多大」，供触发线比较与门禁 ④ 使用
 * （口径 = `design/功能/自动压缩/方案.md` §3.3）。
 *
 * 项目**没有 tokenizer，也不引**（§6）。主尺子是**上一轮真实 usage**：取时间线上最近一条带 `usage` 的消息，
 * 把它落库的 `promptTokens` 当作当前历史规模的上界锚点，本次新增（锚点之后的消息 + 本轮输入）用**字符估算**补齐。
 *
 * ⚠ **口径是「发送窗口」，不是「完整链」**（本条是落地上最容易做歪的地方）：
 * 压缩**不删老行**（§4.3），完整链上永远留着已被折叠的整段历史 ⇒ 若拿完整链估算，
 * 老行会被计入 + 锚点的 `promptTokens` 还含压缩前的历史，双向高估到离谱。
 * 故 [historyTokens] 自己按 `ChainWindow.foldStartIndex` 切出窗口（折叠缝起算），调用方只管把**完整链**交进来。
 *
 * ⚠ **`promptTokens` 会高估（§6 知情项，一期接受）**：那是**整个请求**的计费数，
 * 含系统提示 + 世界书 + 角色卡 + 预设（`OpenAiStreamFormat` 取 `prompt_tokens` / `ClaudeStreamFormat` 取
 * `input_tokens` / `GeminiStreamFormat` 取 `promptTokenCount`）⇒ 固定开销被算进历史 ⇒ **偏早触发**。
 * 方向是保守的（安全侧）；精算留给二期（用「压缩后首轮的 `promptTokens`」反推固定开销）。
 *
 * ⚠ 另一个已知的单轮高估：刚压完那一轮，窗口内最近一条带 usage 的消息是**压缩前**生成的，
 * 它的 `promptTokens` 反映的是压缩前的历史。**只影响一轮**——该轮末尾会生成一条压缩后的回复，
 * 下一轮的锚点就准了；且这一轮本来也被门禁 ③④ 拦着（无真消息可折 / 折了不值得）。
 *
 * ⚠ 纯函数（不碰 Room / Context）⇒ 直接进 `core:domain` JVM 单测，见 `CompressionBudgetTest`。
 */
object CompressionBudget {

    /** 拉丁文每多少字符算 1 token（§6：「中文 ≈1 字/token、英文 ≈4 字符/token」，只当护栏不精算）。 */
    const val CHARS_PER_TOKEN_LATIN = 4

    /**
     * 每条消息的固定开销（role 标记、分隔符、模板壳）。
     * 纯经验值，只为「一堆极短消息」时别估成 0；不追求准确（§6 护栏定位）。
     */
    const val PER_MESSAGE_OVERHEAD_TOKENS = 4

    /**
     * 字符估算：CJK 区字符 ≈1 token/字，其余按 [CHARS_PER_TOKEN_LATIN] 字符 1 token（向上取整，宁可多算）。
     * 空串 = 0。
     */
    fun estimateTokens(text: String): Int {
        if (text.isEmpty()) return 0
        var cjk = 0
        var other = 0
        for (ch in text) {
            if (isCjk(ch)) cjk++ else other++
        }
        // 向上取整：宁可多算（安全侧）——余数部分也算 1 token
        return cjk + (other + CHARS_PER_TOKEN_LATIN - 1) / CHARS_PER_TOKEN_LATIN
    }

    /**
     * 一组消息的估算：可计量文本（正文 / 摘要正文 / 工具调用与结果）+ 每条固定开销。
     * 图片与文件附件不计（内容在提示词管线里另行展开，此处只当护栏）。
     */
    fun estimateMessagesTokens(messages: List<ChatMessage>): Int =
        messages.sumOf { estimateTokens(measurableText(it)) + PER_MESSAGE_OVERHEAD_TOKENS }

    /**
     * 当前**发送窗口**的历史规模估算（§6 主尺子）：
     *
     * ```
     * 窗口 = 完整链自折叠缝起（ChainWindow）      ← 压缩后老行不算
     * 锚点 = 窗口内最近一条带 usage（promptTokens > 0）的消息
     * 预算 = 锚点.promptTokens + 估算(锚点之后的窗口消息) + 估算(pendingInput)
     * 无锚点 → 0 + 窗口全量字符估算 + 输入估算（§6「无上一轮时回落纯字符估算」）
     * ```
     *
     * [pendingInput] = 本轮尚未落库的用户输入（它不在链上，但对本轮请求是真实开销）。
     *
     * ⚠ **锚点取 `lastUsage`（末轮真实 usage），不是 `usage`**（2026-10-28 修）：`usage` 是
     * 「本次生成的累计」（多轮工具循环逐轮求和，见 `ChatMessage.usage` KDoc），拿它当锚点 ⇒
     * 一次跑了 N 轮工具的生成会被算成 N 倍真实上下文，预算虚高到离谱；而输入栏上下文环读的是
     * `lastUsage`（末轮），两边**必须同源**，否则用户看到环 100% 而压缩说「没东西可折」。
     * `lastUsage` 的口径天然贴合「下一轮要发的量」：末轮输入 + 末轮输出 ≈ 下次请求。
     * 老库无该列（`lastUsage == null`）时自然回落 `usage`，再没有就回落纯字符估算。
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

    /** 参与计量的文本：正文 / 摘要正文 / 工具名与结果（其余 part 不计，见 [estimateMessagesTokens]）。 */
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

    /** CJK 区判定（汉字 / 假名 / 谚文 / CJK 标点与兼容区）：这些按 1 字 ≈ 1 token 计。 */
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