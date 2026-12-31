package com.mine.mio.core.domain.task

import com.mine.mio.core.domain.attachment.AttachmentPaths
import com.mine.mio.core.domain.attachment.filekind.DocumentPromptText
import com.mine.mio.core.domain.attachment.filekind.FileClassifier
import com.mine.mio.core.domain.attachment.filekind.FileKind
import com.mine.mio.core.domain.chat.ChainWindow
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import java.io.File

// 预算尺子：估算当前发送窗口的历史规模，供触发线比较与门禁使用
object CompressionBudget {

    // 拉丁文每多少字符算 1 token（中文按 1 字 ≈ 1 token）
    const val CHARS_PER_TOKEN_LATIN = 4

    // 每条消息的固定开销，避免极短消息被估成 0
    const val PER_MESSAGE_OVERHEAD_TOKENS = 4

    // 附件占位符的固定计额（一行占位符 + 模板开销的粗量）
    private const val PLACEHOLDER_TOKENS = 32

    // 文本附件的粗估密度：混合内容（拉丁 4 字符/token ≈ 4 字节、CJK 3 字节/字 ≈ 3 字节/token）取 3 字节
    private const val BYTES_PER_TOKEN_ROUGH = 3L

    // 字符估算：CJK 按 1 token/字，其余按 CHARS_PER_TOKEN_LATIN 字符 1 token，向上取整
    fun estimateTokens(text: String): Int {
        if (text.isEmpty()) return 0
        var cjk = 0
        var other = 0
        for (ch in text) {
            if (isCjk(ch)) cjk++ else other++
        }
        return cjk + (other + CHARS_PER_TOKEN_LATIN - 1) / CHARS_PER_TOKEN_LATIN
    }

    // 一组消息的估算：可计量文本 + 每条固定开销 + 附件计额；图片不计（vision 通道不占文本位）
    fun estimateMessagesTokens(messages: List<ChatMessage>): Int =
        messages.sumOf { estimateTokens(measurableText(it)) + PER_MESSAGE_OVERHEAD_TOKENS + attachmentTokens(it) }

    // 附件计额（2026-11-13 归一化后 Document 不再零计）：Text 型按 min(文件大小, 内联帽) 粗估，
    // 其余按占位符固定小值；未知后缀按文本方向估（宁过额触发压缩，不漏计撑爆上下文）。
    private fun attachmentTokens(message: ChatMessage): Int =
        message.parts.filterIsInstance<ChatMessagePart.Document>().sumOf { attachmentTokens(it) }

    private fun attachmentTokens(d: ChatMessagePart.Document): Int {
        val kind = FileClassifier.kindByExtension(d.fileName) ?: FileKind.Text
        if (kind != FileKind.Text) return PLACEHOLDER_TOKENS
        val path = AttachmentPaths.localPathOf(d.url) ?: return PLACEHOLDER_TOKENS
        val size = runCatching { File(path).length() }.getOrDefault(0L)
        if (size <= 0L) return PLACEHOLDER_TOKENS
        return (minOf(size, DocumentPromptText.INLINE_CAP_BYTES.toLong()) / BYTES_PER_TOKEN_ROUGH).toInt()
    }

    // 视图口径整窗估算（无锚点）：清理/折叠改写链后，锚点（改写前的实测回放）已失效，
    // 用纯字符估算重测「将要发送的窗口」。触发线比较、门禁算术与此同尺。
    fun windowEstimateTokens(chain: List<ChatMessage>, pendingInput: String = ""): Int {
        val window = chain.subList(ChainWindow.foldStartIndex(chain), chain.size)
        return estimateMessagesTokens(window) + estimateTokens(pendingInput)
    }

    // 摘要行生效时间：优先取 Summary part 自身 createdAt，回落消息 createdAt；0 表示无有效时间戳
    fun summaryTimestamp(message: ChatMessage): Long {
        val partTime = message.parts.filterIsInstance<ChatMessagePart.Summary>()
            .maxOfOrNull { it.createdAt } ?: 0L
        return if (partTime > 0L) partTime else message.createdAt
    }

    // 消息完成时间：用于判断某条回复的真实 usage 是否晚于最新摘要行（早于摘要 = 压缩前过时账单）
    fun messageTimestamp(message: ChatMessage): Long =
        message.finishedAt ?: message.createdAt

    // 当前发送窗口是否处于「刚刚压缩、尚未有更新的真实账单」态：
    // 若最新摘要行生成时间晚于某条回复的完成时间，该回复身上的 lastUsage/contextBudget 已过时。
    fun isUsageStaleAfterSummary(window: List<ChatMessage>, usageMessage: ChatMessage): Boolean {
        val head = window.firstOrNull() ?: return false
        if (head.parts.none { it is ChatMessagePart.Summary }) return false
        val summaryTime = summaryTimestamp(head)
        if (summaryTime <= 0L) return false
        val msgTime = messageTimestamp(usageMessage)
        // 旧测试夹具若消息未填时间戳（0L）且摘要也未填时间戳则不误伤；仅当摘要时间严格大于消息时间时判过时
        return summaryTime > msgTime
    }

    // 当前发送窗口的历史规模：锚点 = 窗口内最近一条「晚于最新摘要行」且带 usage 的消息（含其自身输出），
    // 其后与输入用字符估算补齐；若最新摘要之后尚无新请求账单，则退回整窗纯估算（避免沿用压缩前旧账单）。
    fun historyTokens(chain: List<ChatMessage>, pendingInput: String = ""): Int {
        val window = chain.subList(ChainWindow.foldStartIndex(chain), chain.size)
        val anchor = window.indexOfLast {
            val hasUsage = (it.stats?.contextBudget?.promptTokens ?: (it.lastUsage ?: it.usage)?.promptTokens ?: 0) > 0
            hasUsage && !isUsageStaleAfterSummary(window, it)
        }
        val anchorTokens = if (anchor < 0) {
            0
        } else {
            val anchorMsg = window[anchor]
            val checkpoint = anchorMsg.stats?.contextBudget
            if (checkpoint != null) {
                checkpoint.promptTokens + checkpoint.completionTokens +
                    (replayTokens(anchorMsg.parts) - checkpoint.coveredReplyTokens).coerceAtLeast(0)
            } else {
                val anchorUsage = anchorMsg.lastUsage ?: anchorMsg.usage
                val prompt = anchorUsage?.promptTokens ?: 0
                val output = anchorUsage?.completionTokens?.takeIf { it > 0 }
                    ?: estimateTokens(trailingOutputText(anchorMsg))
                // 旧消息没有请求覆盖位置，不能推断工具结果已被哪轮消费；仅旧记录保守补计结果。
                prompt + output + anchorMsg.parts.filterIsInstance<ChatMessagePart.Tool>().sumOf { estimateTokens(it.content) }
            }
        }
        val tail = if (anchor < 0) window else window.subList(anchor + 1, window.size)
        return anchorTokens + estimateMessagesTokens(tail) + estimateTokens(pendingInput)
    }

    /** 当前回复会再次回放的内容；按分片计量，追加结果不受相邻正文合并/空白过滤影响。 */
    fun replayTokens(parts: List<ChatMessagePart>): Int = parts.sumOf { part ->
        when (part) {
            is ChatMessagePart.Text -> estimateTokens(part.content.takeIf { it.isNotBlank() }.orEmpty())
            is ChatMessagePart.Summary -> estimateTokens(part.content)
            is ChatMessagePart.Tool -> if (com.mine.mio.core.domain.prompt.memory.StorySceneMemory.isSubmission(part)) 0
                else estimateTokens(part.arguments) + estimateTokens(part.content)
            is ChatMessagePart.A2ui -> estimateTokens(part.raw)
            is ChatMessagePart.Document -> attachmentTokens(part)
            else -> 0
        }
    }

    // 锚定消息末段输出文本（最后一个 Tool 之后的正文，用于网关未报 completionTokens 时补估而不与 lastUsage.promptTokens 重复计量）
    private fun trailingOutputText(message: ChatMessage): String {
        val lastTool = message.parts.indexOfLast { it is ChatMessagePart.Tool }
        val slice = if (lastTool < 0) message.parts else message.parts.subList(lastTool + 1, message.parts.size)
        return buildString {
            for (part in slice) {
                when (part) {
                    is ChatMessagePart.Text -> append(part.content)
                    is ChatMessagePart.Summary -> append(part.content)
                    else -> Unit
                }
            }
        }
    }

    // 参与计量的文本：正文 / 摘要正文 / 思考 / 工具入参与结果。
    // 思考计额（2026-12-07 修正）：思考回传开关开着时思考原文全量进请求（实测 473K ≈ 含思考估算 459K），
    // 不计会把整窗估小 ~1/3，让边界与门禁系统性失准；关回传的商上高估 = 保守方向（少清、多折），可接受。
    private fun measurableText(message: ChatMessage): String = buildString {
        for (part in message.parts) {
            when (part) {
                is ChatMessagePart.Text -> append(part.content)
                is ChatMessagePart.Summary -> append(part.content)
                is ChatMessagePart.Thinking -> append(part.content)
                is ChatMessagePart.Tool -> append(part.arguments).append(part.content)
                else -> Unit
            }
        }
    }

    // CJK 区判定：按 1 字 ≈ 1 token 计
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
